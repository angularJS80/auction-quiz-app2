package com.auctionquiz.app.billing

import android.util.Log
import com.auctionquiz.app.BuildConfig
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

data class BillingHttpResponse(
  val statusCode: Int,
  val body: String,
)

interface BillingHttpTransport {
  fun postJson(url: String, bearerToken: String, jsonBody: String): BillingHttpResponse
}

object DefaultBillingHttpTransport : BillingHttpTransport {
  private const val CONNECT_TIMEOUT_MS = 10_000
  private const val READ_TIMEOUT_MS = 15_000

  override fun postJson(url: String, bearerToken: String, jsonBody: String): BillingHttpResponse {
    var connection: HttpURLConnection? = null
    return try {
      connection =
        (URL(url).openConnection() as HttpURLConnection).apply {
          requestMethod = "POST"
          connectTimeout = CONNECT_TIMEOUT_MS
          readTimeout = READ_TIMEOUT_MS
          doInput = true
          doOutput = true
          setRequestProperty("Content-Type", "application/json; charset=UTF-8")
          setRequestProperty("Accept", "application/json")
          setRequestProperty("Authorization", "Bearer $bearerToken")
        }
      OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
        writer.write(jsonBody)
        writer.flush()
      }
      val statusCode = connection.responseCode
      val stream =
        if (statusCode in 200..299) {
          connection.inputStream
        } else {
          connection.errorStream ?: connection.inputStream
        }
      val body =
        stream?.use { input ->
          BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
        }.orEmpty()
      BillingHttpResponse(statusCode = statusCode, body = body)
    } finally {
      connection?.disconnect()
    }
  }
}

data class BackendIapResponse(
  val httpStatus: Int,
  val ok: Boolean,
  val alreadyProcessed: Boolean,
  val isConsumed: Boolean,
  val isAcknowledged: Boolean,
  val playFinalizeStatus: String?,
  val playFinalizeFailed: Boolean,
  val requiresAccessToken: Boolean,
  val error: String?,
  val rawJson: JSONObject?,
)

data class BillingFinalizationResult(
  val status: String,
  val purchase: BillingPurchaseItem,
  val backendSynced: Boolean,
  val granted: Boolean,
  val consumed: Boolean,
  val acknowledged: Boolean,
  val alreadyProcessed: Boolean,
  val requiresAccessToken: Boolean,
  val httpStatus: Int?,
  val error: String?,
  val grantResponse: JSONObject? = null,
  val consumeResponse: JSONObject? = null,
  val reason: String? = null,
)

class PlayBillingBackendClient(
  rawBaseUrl: String? = resolveConfiguredBaseUrl(),
  private val transport: BillingHttpTransport = DefaultBillingHttpTransport,
) {
  val baseUrl: String = normalizeBaseUrl(rawBaseUrl)

  @Volatile private var accessToken: String? = null

  fun setAccessToken(token: String?) {
    accessToken = sanitizeAccessToken(token)
  }

  fun clearAccessToken() {
    accessToken = null
  }

  fun hasAccessToken(): Boolean = !accessToken.isNullOrBlank()

  fun getAccessTokenOrNull(): String? = accessToken

  fun grantQuota(
    purchaseToken: String,
    sku: String? = null,
    productId: String? = null,
    productType: String? = null,
    orderId: String? = null,
    reason: String? = null,
    source: String = "android_app",
    overrideAccessToken: String? = null,
  ): BackendIapResponse {
    val body =
      JSONObject().apply {
        put("purchaseToken", purchaseToken.trim())
        val resolvedSku = sku?.trim()?.takeIf { it.isNotEmpty() } ?: productId?.trim()?.takeIf { it.isNotEmpty() }
        if (resolvedSku != null) {
          put("sku", resolvedSku)
          put("productId", resolvedSku)
        }
        put("productType", normalizeBackendProductType(productType))
        orderId?.trim()?.takeIf { it.isNotEmpty() }?.let { put("orderId", it) }
        reason?.trim()?.takeIf { it.isNotEmpty() }?.let { put("reason", it) }
        put("source", source.trim().ifEmpty { "android_app" })
      }
    return executePost(
      path = PATH_QUOTA_GRANT,
      payload = body,
      overrideAccessToken = overrideAccessToken,
    )
  }

  fun consumePurchase(
    purchaseToken: String,
    sku: String? = null,
    productId: String? = null,
    overrideAccessToken: String? = null,
  ): BackendIapResponse {
    val body =
      JSONObject().apply {
        put("purchaseToken", purchaseToken.trim())
        val resolvedSku = sku?.trim()?.takeIf { it.isNotEmpty() } ?: productId?.trim()?.takeIf { it.isNotEmpty() }
        if (resolvedSku != null) {
          put("sku", resolvedSku)
          put("productId", resolvedSku)
        }
      }
    return executePost(
      path = PATH_PURCHASES_CONSUME,
      payload = body,
      overrideAccessToken = overrideAccessToken,
      defaultConsumedOnOk = true,
      defaultAckOnOk = true,
    )
  }

  fun acknowledgePurchase(
    purchaseToken: String,
    sku: String? = null,
    productId: String? = null,
    productType: String? = null,
    overrideAccessToken: String? = null,
  ): BackendIapResponse {
    val body =
      JSONObject().apply {
        put("purchaseToken", purchaseToken.trim())
        val resolvedSku = sku?.trim()?.takeIf { it.isNotEmpty() } ?: productId?.trim()?.takeIf { it.isNotEmpty() }
        if (resolvedSku != null) {
          put("sku", resolvedSku)
          put("productId", resolvedSku)
        }
        put("productType", normalizeBackendProductType(productType))
      }
    return executePost(
      path = PATH_PURCHASES_ACKNOWLEDGE,
      payload = body,
      overrideAccessToken = overrideAccessToken,
      defaultConsumedOnOk = false,
      defaultAckOnOk = true,
    )
  }

  fun syncPurchase(
    purchaseToken: String,
    sku: String? = null,
    orderId: String? = null,
    productType: String? = null,
    reason: String? = null,
    source: String = "android_app",
    overrideAccessToken: String? = null,
  ): BackendIapResponse {
    val body =
      JSONObject().apply {
        put("purchaseToken", purchaseToken.trim())
        sku?.trim()?.takeIf { it.isNotEmpty() }?.let { put("sku", it) }
        orderId?.trim()?.takeIf { it.isNotEmpty() }?.let { put("orderId", it) }
        put("productType", normalizeBackendProductType(productType))
        reason?.trim()?.takeIf { it.isNotEmpty() }?.let { put("reason", it) }
        put("source", source.trim().ifEmpty { "android_app" })
      }
    return executePost(
      path = PATH_PURCHASES_SYNC,
      payload = body,
      overrideAccessToken = overrideAccessToken,
    )
  }

  private fun executePost(
    path: String,
    payload: JSONObject,
    overrideAccessToken: String? = null,
    defaultConsumedOnOk: Boolean = false,
    defaultAckOnOk: Boolean = false,
  ): BackendIapResponse {
    val token = sanitizeAccessToken(overrideAccessToken) ?: accessToken
    if (token.isNullOrBlank()) {
      return BackendIapResponse(
        httpStatus = 0,
        ok = false,
        alreadyProcessed = false,
        isConsumed = false,
        isAcknowledged = false,
        playFinalizeStatus = null,
        playFinalizeFailed = false,
        requiresAccessToken = true,
        error = "로그인이 필요합니다. 웹에서 accessToken을 전달해 주세요.",
        rawJson = null,
      )
    }

    val url = "$baseUrl$path"
    return try {
      val response = transport.postJson(url = url, bearerToken = token, jsonBody = payload.toString())
      parseResponse(
        statusCode = response.statusCode,
        rawBody = response.body,
        defaultConsumedOnOk = defaultConsumedOnOk,
        defaultAckOnOk = defaultAckOnOk,
      )
    } catch (t: Throwable) {
      Log.w(TAG, "Backend API call failed for $path", t)
      BackendIapResponse(
        httpStatus = 0,
        ok = false,
        alreadyProcessed = false,
        isConsumed = false,
        isAcknowledged = false,
        playFinalizeStatus = null,
        playFinalizeFailed = false,
        requiresAccessToken = false,
        error = t.message ?: "백엔드 API 통신 중 오류가 발생했습니다.",
        rawJson = null,
      )
    }
  }

  companion object {
    private const val TAG = "PlayBillingBackend"
    const val DEFAULT_BASE_URL = "https://auction-quiz-api.unbone80.workers.dev"
    const val PATH_QUOTA_GRANT = "/api/iap/quota/grant"
    const val PATH_PURCHASES_CONSUME = "/api/iap/purchases/consume"
    const val PATH_PURCHASES_ACKNOWLEDGE = "/api/iap/purchases/acknowledge"
    const val PATH_PURCHASES_SYNC = "/api/iap/purchases/sync"

    fun resolveConfiguredBaseUrl(): String {
      return runCatching { BuildConfig.BACKEND_API_BASE_URL }.getOrNull().orEmpty()
    }

    fun normalizeBaseUrl(raw: String?): String {
      val trimmed = raw?.trim().orEmpty().trimEnd('/')
      if (trimmed.isEmpty()) return DEFAULT_BASE_URL
      if (trimmed.equals("null", ignoreCase = true) || trimmed.equals("undefined", ignoreCase = true)) {
        return DEFAULT_BASE_URL
      }
      val parsed = runCatching { URL(trimmed) }.getOrNull() ?: return DEFAULT_BASE_URL
      val protocol = parsed.protocol.lowercase()
      if (protocol != "https" && protocol != "http") return DEFAULT_BASE_URL
      if (parsed.host.isNullOrBlank()) return DEFAULT_BASE_URL
      return trimmed
    }

    fun sanitizeAccessToken(raw: String?): String? {
      val trimmed = raw?.trim().orEmpty()
      if (
        trimmed.isEmpty() ||
          trimmed.equals("null", ignoreCase = true) ||
          trimmed.equals("undefined", ignoreCase = true)
      ) {
        return null
      }
      val withoutBearer =
        if (trimmed.startsWith("Bearer ", ignoreCase = true)) {
          trimmed.substring(7).trim()
        } else {
          trimmed
        }
      return withoutBearer.takeIf { it.isNotEmpty() }
    }

    fun normalizeBackendProductType(raw: String?): String {
      return when (raw?.trim()?.lowercase()) {
        "inapp" -> "inapp"
        "subs", "subscription", "subscriptions" -> "subscription"
        else -> "auto"
      }
    }

    internal fun parseResponse(
      statusCode: Int,
      rawBody: String,
      defaultConsumedOnOk: Boolean = false,
      defaultAckOnOk: Boolean = false,
    ): BackendIapResponse {
      val json = runCatching { if (rawBody.isBlank()) null else JSONObject(rawBody) }.getOrNull()
      val hasExplicitOkFalse = json?.has("ok") == true && !json.optBoolean("ok", true)
      val jsonError =
        json?.optString("error")?.trim()?.takeIf { it.isNotEmpty() }
          ?: if (hasExplicitOkFalse) json?.optString("message")?.trim()?.takeIf { it.isNotEmpty() } else null
      val ok = statusCode in 200..299 && !hasExplicitOkFalse && jsonError == null

      val details = json?.optJSONObject("purchaseDetails")
      val playFinalize = json?.optJSONObject("playFinalize")
      val playFinalizeStatus =
        playFinalize?.optString("status")?.trim()?.takeIf { it.isNotEmpty() }
          ?: json?.optString("playFinalizeStatus")?.trim()?.takeIf { it.isNotEmpty() }
      val finalizeUpper = playFinalizeStatus?.uppercase().orEmpty()

      val playFinalizeFailed =
        playFinalize?.optBoolean("failed", false) == true ||
          playFinalize?.optBoolean("needsRetry", false) == true ||
          playFinalize?.optBoolean("unprocessed", false) == true ||
          json?.optBoolean("needsRetry", false) == true ||
          finalizeUpper in setOf("FAILED", "ERROR", "NEEDS_RETRY", "RETRY_NEEDED", "UNPROCESSED")

      val finalizeSucceeded =
        playFinalize?.optBoolean("succeeded", false) == true ||
          finalizeUpper in setOf("SUCCEEDED", "SUCCESS", "OK", "COMPLETED")

      val consumptionState = json?.opt("consumptionState") ?: details?.opt("consumptionState")
      val explicitConsumed =
        optNullableBoolean(json, "isConsumed")
          ?: optNullableBoolean(details, "isConsumed")
          ?: optNullableBoolean(playFinalize, "consumed")
      val isConsumed =
        parseConsumedState(explicitConsumed, consumptionState) ||
          finalizeUpper == "CONSUMED" ||
          (finalizeSucceeded && playFinalize?.optString("action")?.equals("consume", ignoreCase = true) == true) ||
          (defaultConsumedOnOk && ok)

      val acknowledgementState = json?.opt("acknowledgementState") ?: details?.opt("acknowledgementState")
      val acknowledgementStatus = json?.optString("acknowledgementStatus")?.trim()?.takeIf { it.isNotEmpty() }
      val explicitAck =
        optNullableBoolean(json, "isAcknowledged")
          ?: optNullableBoolean(details, "isAcknowledged")
          ?: optNullableBoolean(playFinalize, "acknowledged")
      val isAcknowledged =
        isConsumed ||
          parseAcknowledgedState(explicitAck, acknowledgementState, acknowledgementStatus) ||
          finalizeUpper == "ACKNOWLEDGED" ||
          (finalizeSucceeded && playFinalize?.optString("action")?.equals("acknowledge", ignoreCase = true) == true) ||
          (defaultAckOnOk && ok)

      val alreadyProcessed = json?.optBoolean("alreadyProcessed", false) == true
      val requiresAccessToken = statusCode == 401
      val resolvedError =
        if (ok) {
          null
        } else {
          jsonError
            ?: playFinalize?.optString("error")?.trim()?.takeIf { it.isNotEmpty() }
            ?: playFinalize?.optString("reason")?.trim()?.takeIf { it.isNotEmpty() }
            ?: json?.optString("playFinalizeError")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "HTTP $statusCode"
        }

      return BackendIapResponse(
        httpStatus = statusCode,
        ok = ok,
        alreadyProcessed = alreadyProcessed,
        isConsumed = isConsumed,
        isAcknowledged = isAcknowledged,
        playFinalizeStatus = playFinalizeStatus,
        playFinalizeFailed = playFinalizeFailed,
        requiresAccessToken = requiresAccessToken,
        error = resolvedError,
        rawJson = json,
      )
    }

    private fun optNullableBoolean(obj: JSONObject?, key: String): Boolean? {
      if (obj == null || !obj.has(key) || obj.isNull(key)) return null
      val value = obj.opt(key) ?: return null
      return when (value) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String ->
          when (value.trim().lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
          }
        else -> null
      }
    }

    private fun parseConsumedState(explicit: Boolean?, state: Any?): Boolean {
      if (explicit == true) return true
      val num = (state as? Number)?.toInt()
      if (num == 1) return true
      val str = state?.toString()?.trim()?.uppercase().orEmpty()
      return str == "1" || str == "CONSUMED" || str == "CONSUMPTION_STATE_CONSUMED"
    }

    private fun parseAcknowledgedState(explicit: Boolean?, state: Any?, status: String?): Boolean {
      if (explicit == true) return true
      val num = (state as? Number)?.toInt()
      if (num == 1) return true
      val stateStr = state?.toString()?.trim()?.uppercase().orEmpty()
      if (stateStr == "1" || stateStr == "ACKNOWLEDGED" || stateStr == "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED") {
        return true
      }
      val statusStr = status?.trim()?.uppercase().orEmpty()
      return statusStr == "ACKNOWLEDGED" || statusStr == "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"
    }
  }
}

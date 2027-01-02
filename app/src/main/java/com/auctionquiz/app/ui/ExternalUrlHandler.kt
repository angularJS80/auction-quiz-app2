package com.auctionquiz.app.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.WebView
import java.net.URISyntaxException

enum class ExternalFallbackTarget {
  EXTERNAL_BROWSER,
  WEBVIEW_FALLBACK,
  PLAY_STORE,
  NONE,
}

data class ExternalLaunchFailure(
  val rawUrl: String,
  val targetPackage: String?,
  val action: String?,
  val reason: String,
  val fallbackTarget: ExternalFallbackTarget,
  val isKakaoTarget: Boolean,
  val isPopup: Boolean,
  val throwable: Throwable? = null,
)

/**
 * Handles external app links, `intent://` URIs (including KakaoTalk Easy Login),
 * and `S.browser_fallback_url` safely inside Android WebView with exception handling
 * and external browser fallback.
 */
object ExternalUrlHandler {

  private const val TAG = "ExternalUrlHandler"
  private const val EXTRA_BROWSER_FALLBACK_URL = "browser_fallback_url"
  private const val INTENT_SCHEME_PREFIX = "intent:"
  const val KAKAO_TALK_PACKAGE = "com.kakao.talk"

  private val KAKAO_SCHEMES = setOf("kakaotalk", "kakaokompassauth", "kakaolink")
  private val BLOCKED_SCHEMES =
    setOf("javascript", "data", "blob", "file", "content", "about", "chrome")

  private val VALID_PACKAGE_REGEX = Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$")

  private const val URI_GRANT_FLAGS_MASK =
    Intent.FLAG_GRANT_READ_URI_PERMISSION or
      Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
      Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
      Intent.FLAG_GRANT_PREFIX_URI_PERMISSION

  /**
   * Returns `true` if the URL was handled (launched externally, redirected to fallback,
   * or blocked for safety), or `false` if WebView should load it normally.
   */
  fun handleUrl(
    context: Context,
    view: WebView?,
    rawUrl: String,
    isPopup: Boolean = false,
    intentLauncher: (Intent) -> Unit = { intent -> context.startActivity(intent) },
    externalBrowserLauncher: (String) -> Boolean = { url ->
      openInExternalBrowser(context, url, intentLauncher)
    },
    fallbackLoader: (String) -> Unit = { fallback -> view?.loadUrl(fallback) },
    onFailure: ((ExternalLaunchFailure) -> Unit)? = null,
  ): Boolean {
    val url = rawUrl.trim()
    if (url.isEmpty()) return false

    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return true
    val scheme = uri.scheme?.lowercase()

    if (scheme == "http" || scheme == "https") {
      if (isPlayStoreUrl(url)) {
        val result =
          openPlayStoreDeepLink(
            context = context,
            rawUrl = url,
            intentLauncher = intentLauncher,
            externalBrowserLauncher = externalBrowserLauncher,
          )
        return result.opened
      }
      return false
    }

    if (scheme == null || scheme in BLOCKED_SCHEMES) {
      Log.w(TAG, "Blocked unsafe scheme: $scheme")
      return true
    }

    if (url.startsWith(INTENT_SCHEME_PREFIX, ignoreCase = true)) {
      return handleIntentUri(
        context = context,
        url = url,
        isPopup = isPopup,
        intentLauncher = intentLauncher,
        externalBrowserLauncher = externalBrowserLauncher,
        fallbackLoader = fallbackLoader,
        onFailure = onFailure,
      )
    }

    Log.d(TAG, "Launching external scheme: ${safeUriSummary(uri)}")
    return handleCustomSchemeUri(
      context = context,
      rawUrl = url,
      uri = uri,
      scheme = scheme,
      isPopup = isPopup,
      intentLauncher = intentLauncher,
      externalBrowserLauncher = externalBrowserLauncher,
      onFailure = onFailure,
    )
  }

  /**
   * Attempts to open a safe `http`/`https` URL in an external browser app, preventing self-loops.
   * Returns `true` if launched successfully, `false` otherwise.
   */
  fun openInExternalBrowser(
    context: Context,
    rawUrl: String,
    intentLauncher: (Intent) -> Unit = { intent -> context.startActivity(intent) },
  ): Boolean {
    if (!isSafeHttpUrl(rawUrl)) return false
    val uri = runCatching { Uri.parse(rawUrl.trim()) }.getOrNull() ?: return false
    val intent =
      Intent(Intent.ACTION_VIEW, uri).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (context !is Activity) {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }
    return try {
      val resolved = runCatching { intent.resolveActivity(context.packageManager) }.getOrNull()
      if (resolved != null && resolved.packageName == context.packageName) {
        Log.w(TAG, "Skipped external browser launch targeting self package")
        return false
      }
      intentLauncher(intent)
      Log.d(TAG, "Opened URL in external browser: ${safeUriSummary(uri)}")
      true
    } catch (e: ActivityNotFoundException) {
      Log.w(TAG, "No external browser found for: ${safeUriSummary(uri)}")
      false
    } catch (e: SecurityException) {
      Log.w(TAG, "SecurityException opening external browser: ${safeUriSummary(uri)}")
      false
    } catch (e: RuntimeException) {
      Log.w(TAG, "RuntimeException opening external browser: ${safeUriSummary(uri)}")
      false
    }
  }

  private fun handleIntentUri(
    context: Context,
    url: String,
    isPopup: Boolean,
    intentLauncher: (Intent) -> Unit,
    externalBrowserLauncher: (String) -> Boolean,
    fallbackLoader: (String) -> Unit,
    onFailure: ((ExternalLaunchFailure) -> Unit)?,
  ): Boolean {
    val parsedIntent =
      try {
        Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
      } catch (e: URISyntaxException) {
        Log.w(TAG, "Malformed intent URI")
        onFailure?.invoke(
          ExternalLaunchFailure(
            rawUrl = url,
            targetPackage = null,
            action = null,
            reason = "malformed_intent_uri",
            fallbackTarget = ExternalFallbackTarget.NONE,
            isKakaoTarget = url.contains("kakao", ignoreCase = true),
            isPopup = isPopup,
            throwable = e,
          )
        )
        return true
      } catch (e: RuntimeException) {
        Log.w(TAG, "RuntimeException parsing intent URI")
        onFailure?.invoke(
          ExternalLaunchFailure(
            rawUrl = url,
            targetPackage = null,
            action = null,
            reason = "malformed_intent_uri",
            fallbackTarget = ExternalFallbackTarget.NONE,
            isKakaoTarget = url.contains("kakao", ignoreCase = true),
            isPopup = isPopup,
            throwable = e,
          )
        )
        return true
      }

    // Standard Android/Chrome hardening against Intent Redirection from web content
    parsedIntent.addCategory(Intent.CATEGORY_BROWSABLE)
    parsedIntent.component = null
    parsedIntent.selector = null
    parsedIntent.flags = parsedIntent.flags and URI_GRANT_FLAGS_MASK.inv()
    if (context !is Activity) {
      parsedIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    val targetPackage = parsedIntent.`package`
    val targetAction = parsedIntent.action
    val dataScheme = parsedIntent.data?.scheme?.lowercase()
    val isKakao = targetPackage == KAKAO_TALK_PACKAGE || dataScheme in KAKAO_SCHEMES

    Log.d(
      TAG,
      "Parsed intent: action=$targetAction, package=$targetPackage, data=${safeUriSummary(parsedIntent.data)}",
    )
    if (targetPackage == context.packageName) {
      Log.w(TAG, "Blocked self-targeted intent URI")
      return true
    }

    val launchError: Throwable? =
      try {
        intentLauncher(parsedIntent)
        Log.d(TAG, "Launched intent successfully: package=$targetPackage")
        return true
      } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "No activity resolved for intent: package=$targetPackage, trying fallback")
        e
      } catch (e: SecurityException) {
        Log.w(TAG, "SecurityException launching intent: package=$targetPackage, trying fallback")
        e
      } catch (e: IllegalArgumentException) {
        Log.w(TAG, "IllegalArgumentException launching intent: package=$targetPackage")
        e
      } catch (e: RuntimeException) {
        Log.w(TAG, "RuntimeException launching intent: package=$targetPackage")
        e
      }

    val fallbackUrl = parsedIntent.getStringExtra(EXTRA_BROWSER_FALLBACK_URL)?.trim()
    val effectivePackage =
      targetPackage?.takeIf { VALID_PACKAGE_REGEX.matches(it) }
        ?: if (isKakao) KAKAO_TALK_PACKAGE else null

    val fallbackTarget =
      if (isSafeHttpUrl(fallbackUrl)) {
        if (externalBrowserLauncher(fallbackUrl!!)) {
          ExternalFallbackTarget.EXTERNAL_BROWSER
        } else {
          Log.d(
            TAG,
            "Loading browser_fallback_url in WebView: ${safeUriSummary(runCatching { Uri.parse(fallbackUrl) }.getOrNull())}",
          )
          fallbackLoader(fallbackUrl)
          ExternalFallbackTarget.WEBVIEW_FALLBACK
        }
      } else if (effectivePackage != null) {
        launchStoreFallback(context, effectivePackage, intentLauncher, externalBrowserLauncher)
      } else {
        ExternalFallbackTarget.NONE
      }

    val reason =
      when (launchError) {
        is ActivityNotFoundException -> "activity_not_found"
        is SecurityException -> "security_exception"
        is IllegalArgumentException -> "illegal_argument"
        else -> "intent_launch_runtime_error"
      }

    onFailure?.invoke(
      ExternalLaunchFailure(
        rawUrl = url,
        targetPackage = effectivePackage ?: targetPackage,
        action = targetAction,
        reason = reason,
        fallbackTarget = fallbackTarget,
        isKakaoTarget = isKakao,
        isPopup = isPopup,
        throwable = launchError,
      )
    )
    return true
  }

  private fun handleCustomSchemeUri(
    context: Context,
    rawUrl: String,
    uri: Uri,
    scheme: String,
    isPopup: Boolean,
    intentLauncher: (Intent) -> Unit,
    externalBrowserLauncher: (String) -> Boolean,
    onFailure: ((ExternalLaunchFailure) -> Unit)?,
  ): Boolean {
    val isKakao = scheme in KAKAO_SCHEMES
    val intent =
      Intent(Intent.ACTION_VIEW, uri).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (context !is Activity) {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }

    val launchError: Throwable? =
      try {
        intentLauncher(intent)
        return true
      } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "No activity found for external URI: ${safeUriSummary(uri)}")
        e
      } catch (e: SecurityException) {
        Log.w(TAG, "SecurityException for external URI: ${safeUriSummary(uri)}")
        e
      } catch (e: IllegalArgumentException) {
        Log.w(TAG, "IllegalArgumentException for external URI: ${safeUriSummary(uri)}")
        e
      } catch (e: RuntimeException) {
        Log.w(TAG, "RuntimeException for external URI: ${safeUriSummary(uri)}")
        e
      }

    val fallbackTarget =
      if (isKakao) {
        launchStoreFallback(context, KAKAO_TALK_PACKAGE, intentLauncher, externalBrowserLauncher)
      } else {
        ExternalFallbackTarget.NONE
      }

    val reason =
      when (launchError) {
        is ActivityNotFoundException -> "scheme_activity_not_found"
        is SecurityException -> "scheme_security_exception"
        is IllegalArgumentException -> "scheme_illegal_argument"
        else -> "scheme_launch_runtime_error"
      }

    onFailure?.invoke(
      ExternalLaunchFailure(
        rawUrl = rawUrl,
        targetPackage = if (isKakao) KAKAO_TALK_PACKAGE else null,
        action = Intent.ACTION_VIEW,
        reason = reason,
        fallbackTarget = fallbackTarget,
        isKakaoTarget = isKakao,
        isPopup = isPopup,
        throwable = launchError,
      )
    )
    return true
  }

  private fun launchStoreFallback(
    context: Context,
    packageName: String,
    intentLauncher: (Intent) -> Unit,
    externalBrowserLauncher: (String) -> Boolean,
  ): ExternalFallbackTarget {
    val marketUri = Uri.parse("market://details?id=${Uri.encode(packageName)}")
    val marketIntent =
      Intent(Intent.ACTION_VIEW, marketUri).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (context !is Activity) {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }
    val openedMarket =
      try {
        intentLauncher(marketIntent)
        Log.d(TAG, "Opening Play Store fallback for package=$packageName")
        true
      } catch (_: RuntimeException) {
        false
      }
    if (openedMarket) return ExternalFallbackTarget.PLAY_STORE

    val webStoreUrl = "https://play.google.com/store/apps/details?id=${Uri.encode(packageName)}"
    return if (externalBrowserLauncher(webStoreUrl)) {
      ExternalFallbackTarget.EXTERNAL_BROWSER
    } else {
      ExternalFallbackTarget.NONE
    }
  }

  fun isSafeHttpUrl(rawUrl: String?): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    val uri = runCatching { Uri.parse(rawUrl.trim()) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase()
    return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
  }

  const val PLAY_STORE_PACKAGE = "com.android.vending"
  private const val PLAY_STORE_HOST = "play.google.com"

  data class PlayStoreDeepLinkResult(
    val opened: Boolean,
    val url: String,
    val openedInPlayStoreApp: Boolean,
    val error: String? = null,
  )

  fun isPlayStoreUrl(rawUrl: String?): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    val uri = runCatching { Uri.parse(rawUrl.trim()) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase()
    if (scheme == "market") return true
    if (scheme != "http" && scheme != "https") return false
    val host = uri.host?.lowercase() ?: return false
    val path = uri.path.orEmpty()
    return host == PLAY_STORE_HOST && path.startsWith("/store", ignoreCase = true)
  }

  fun buildPlayStoreDeepLinkUrl(
    context: Context,
    target: String?,
    productId: String? = null,
  ): String? {
    val cleanTarget = target?.trim().orEmpty()
    val cleanSku =
      productId
        ?.trim()
        ?.takeIf { it.isNotEmpty() && !it.equals("null", true) && !it.equals("undefined", true) }
    val packageName = context.packageName

    if (isPlayStoreUrl(cleanTarget)) {
      return cleanTarget
    }

    return when (cleanTarget.lowercase()) {
      "", "subscriptions", "subscription", "subs", "manage_subscription", "manage_subscriptions" -> {
        if (cleanSku != null) {
          "https://play.google.com/store/account/subscriptions?sku=${Uri.encode(cleanSku)}&package=${Uri.encode(packageName)}"
        } else {
          "https://play.google.com/store/account/subscriptions"
        }
      }
      "orderhistory", "order_history", "orders", "purchases", "purchase_history", "budget_history" -> {
        "https://play.google.com/store/account/orderhistory"
      }
      "paymentmethods", "payment_methods", "payment", "payments" -> {
        "https://play.google.com/store/paymentmethods"
      }
      "app", "app_details", "store", "details" -> {
        "https://play.google.com/store/apps/details?id=${Uri.encode(packageName)}"
      }
      else -> null
    }
  }

  fun openPlayStoreDeepLinkTarget(
    context: Context,
    target: String?,
    productId: String? = null,
    intentLauncher: (Intent) -> Unit = { intent -> context.startActivity(intent) },
    externalBrowserLauncher: (String) -> Boolean = { url ->
      openInExternalBrowser(context, url, intentLauncher)
    },
  ): PlayStoreDeepLinkResult {
    val url = buildPlayStoreDeepLinkUrl(context, target, productId)
    if (url == null) {
      return PlayStoreDeepLinkResult(
        opened = false,
        url = "",
        openedInPlayStoreApp = false,
        error = "Unsupported Google Play deep link target: ${target.orEmpty()}",
      )
    }
    return openPlayStoreDeepLink(
      context = context,
      rawUrl = url,
      intentLauncher = intentLauncher,
      externalBrowserLauncher = externalBrowserLauncher,
    )
  }

  fun openPlayStoreDeepLink(
    context: Context,
    rawUrl: String,
    intentLauncher: (Intent) -> Unit = { intent -> context.startActivity(intent) },
    externalBrowserLauncher: (String) -> Boolean = { url ->
      openInExternalBrowser(context, url, intentLauncher)
    },
  ): PlayStoreDeepLinkResult {
    val url = rawUrl.trim()
    val uri = runCatching { Uri.parse(url) }.getOrNull()
    if (uri == null || !isPlayStoreUrl(url)) {
      return PlayStoreDeepLinkResult(
        opened = false,
        url = url,
        openedInPlayStoreApp = false,
        error = "Invalid Google Play Store URL.",
      )
    }

    val playStoreIntent =
      Intent(Intent.ACTION_VIEW, uri).apply {
        setPackage(PLAY_STORE_PACKAGE)
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (context !is Activity) {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }

    try {
      intentLauncher(playStoreIntent)
      Log.d(TAG, "Opened Play Store deep link in Play Store app: ${safeUriSummary(uri)}")
      return PlayStoreDeepLinkResult(
        opened = true,
        url = url,
        openedInPlayStoreApp = true,
      )
    } catch (e: RuntimeException) {
      Log.w(TAG, "Play Store app unavailable for deep link, falling back to browser: ${e.message}")
    }

    if (uri.scheme?.lowercase() in setOf("http", "https") && externalBrowserLauncher(url)) {
      return PlayStoreDeepLinkResult(
        opened = true,
        url = url,
        openedInPlayStoreApp = false,
      )
    }

    return PlayStoreDeepLinkResult(
      opened = false,
      url = url,
      openedInPlayStoreApp = false,
      error = "Unable to open Google Play Store deep link.",
    )
  }

  private fun safeUriSummary(uri: Uri?): String {
    if (uri == null) return "null"
    val scheme = uri.scheme.orEmpty()
    val host = uri.host.orEmpty()
    return if (host.isEmpty()) "$scheme:" else "$scheme://$host"
  }
}

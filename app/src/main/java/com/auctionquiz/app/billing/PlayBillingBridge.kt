package com.auctionquiz.app.billing

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.auctionquiz.app.bridge.QuizWebBridge
import com.auctionquiz.app.notifications.QuizNotificationHelper
import org.json.JSONArray
import org.json.JSONObject

interface BillingActionListener {
  fun onLaunchPurchase(
    productId: String,
    productType: String?,
    purchaseOptionId: String?,
    offerToken: String?,
    obfuscatedAccountId: String?,
  )
  fun onQueryProductDetails(customInappIds: List<String>?, customSubsIds: List<String>?)
  fun onConsumePurchase(purchaseToken: String)
  fun onAcknowledgePurchase(purchaseToken: String)
  fun onQueryPurchases()
}

class PlayBillingBridge(
  private val billingManager: PlayBillingManager,
  private val billingActionListener: BillingActionListener,
  private val getWebView: () -> WebView?,
) {
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile private var currentOriginAllowed: Boolean = false

  fun updateCurrentUrl(url: String?) {
    currentOriginAllowed = QuizNotificationHelper.isAllowedQuizOrigin(url)
  }

  @JavascriptInterface
  fun isBillingReady(): Boolean {
    if (!currentOriginAllowed) return false
    return billingManager.isReady()
  }

  @JavascriptInterface
  fun getConfiguredProductIds(): String {
    if (!currentOriginAllowed) return "{}"
    return JSONObject().apply {
      put("inapp", JSONArray(billingManager.inappProductIds))
      put("subs", JSONArray(billingManager.subsProductIds))
      put("hasPublicKey", billingManager.publicKey.isNotBlank())
    }.toString()
  }

  @JavascriptInterface
  fun getCachedProducts(): String {
    if (!currentOriginAllowed) return "[]"
    val products = billingManager.getCachedProductItems()
    val array = JSONArray()
    products.forEach { array.put(it.toJsonObject()) }
    return array.toString()
  }

  @JavascriptInterface
  fun queryProductDetails() {
    queryProductDetails(null, null)
  }

  @JavascriptInterface
  fun queryProductDetails(productIdsJson: String?) {
    queryProductDetails(productIdsJson, null)
  }

  @JavascriptInterface
  fun queryProductDetails(productIdsJson: String?, productType: String?) {
    if (!currentOriginAllowed) return
    val sanitizedIds = BillingConfigParser.parseProductIds(productIdsJson).takeIf { it.isNotEmpty() }
    val type = sanitizeArg(productType).lowercase().takeIf { it.isNotEmpty() }

    val customInapp =
      when (type) {
        "subs" -> null
        else -> sanitizedIds
      }
    val customSubs =
      when (type) {
        "inapp" -> null
        else -> sanitizedIds
      }

    mainHandler.post {
      if (currentOriginAllowed) {
        billingActionListener.onQueryProductDetails(customInapp, customSubs)
      }
    }
  }

  @JavascriptInterface
  fun purchase(productId: String) {
    launchInternal(productId, null, null, null, null)
  }

  @JavascriptInterface
  fun purchase(productId: String, productTypeOrOfferToken: String?) {
    val arg2 = sanitizeArg(productTypeOrOfferToken).takeIf { it.isNotEmpty() }
    if (isProductTypeToken(arg2)) {
      launchInternal(productId, normalizeProductType(arg2), null, null, null)
    } else {
      launchInternal(productId, null, null, arg2, null)
    }
  }

  @JavascriptInterface
  fun purchase(productId: String, arg2: String?, arg3: String?) {
    val clean2 = sanitizeArg(arg2).takeIf { it.isNotEmpty() }
    val clean3 = sanitizeArg(arg3).takeIf { it.isNotEmpty() }
    if (isProductTypeToken(clean2)) {
      launchInternal(productId, normalizeProductType(clean2), null, clean3, null)
    } else {
      launchInternal(productId, null, null, clean2, clean3)
    }
  }

  /**
   * Supports both:
   * - purchase(productId, productType, offerToken, obfuscatedAccountId) when arg2 is inapp/subs/subscription
   * - purchase(productId, offerToken, obfuscatedAccountId, purchaseOptionId)
   */
  @JavascriptInterface
  fun purchase(productId: String, arg2: String?, arg3: String?, arg4: String?) {
    val clean2 = sanitizeArg(arg2).takeIf { it.isNotEmpty() }
    val clean3 = sanitizeArg(arg3).takeIf { it.isNotEmpty() }
    val clean4 = sanitizeArg(arg4).takeIf { it.isNotEmpty() }
    if (isProductTypeToken(clean2)) {
      launchInternal(productId, normalizeProductType(clean2), null, clean3, clean4)
    } else {
      launchInternal(productId, null, clean4, clean2, clean3)
    }
  }

  @JavascriptInterface
  fun purchase(
    productId: String,
    productType: String?,
    purchaseOptionId: String?,
    offerToken: String?,
    obfuscatedAccountId: String?,
  ) {
    launchInternal(productId, normalizeProductType(productType), purchaseOptionId, offerToken, obfuscatedAccountId)
  }

  @JavascriptInterface
  fun purchaseWithOption(productId: String, purchaseOptionId: String?) {
    launchInternal(productId, null, purchaseOptionId, null, null)
  }

  @JavascriptInterface
  fun purchaseWithOption(productId: String, purchaseOptionId: String?, offerToken: String?) {
    launchInternal(productId, null, purchaseOptionId, offerToken, null)
  }

  @JavascriptInterface
  fun purchaseWithOption(
    productId: String,
    purchaseOptionId: String?,
    offerToken: String?,
    obfuscatedAccountId: String?,
  ) {
    launchInternal(productId, null, purchaseOptionId, offerToken, obfuscatedAccountId)
  }

  @JavascriptInterface
  fun purchaseWithOption(
    productId: String,
    productType: String?,
    purchaseOptionId: String?,
    offerToken: String?,
    obfuscatedAccountId: String?,
  ) {
    launchInternal(productId, normalizeProductType(productType), purchaseOptionId, offerToken, obfuscatedAccountId)
  }

  @JavascriptInterface
  fun buy(productId: String) {
    purchase(productId)
  }

  @JavascriptInterface
  fun buy(productId: String, productTypeOrOfferToken: String?) {
    purchase(productId, productTypeOrOfferToken)
  }

  @JavascriptInterface
  fun buy(productId: String, arg2: String?, arg3: String?) {
    purchase(productId, arg2, arg3)
  }

  @JavascriptInterface
  fun launchPurchase(productId: String, arg2: String?, arg3: String?, arg4: String?) {
    purchase(productId, arg2, arg3, arg4)
  }

  private fun launchInternal(
    productId: String,
    productType: String?,
    purchaseOptionId: String?,
    offerToken: String?,
    obfuscatedAccountId: String?,
  ) {
    if (!currentOriginAllowed) return
    val cleanPid = sanitizeArg(productId)
    val cleanType = normalizeProductType(sanitizeArg(productType))
    val cleanOptionId = sanitizeArg(purchaseOptionId).takeIf { it.isNotEmpty() }
    val cleanOfferToken = sanitizeArg(offerToken).takeIf { it.isNotEmpty() }
    val cleanAccountId = sanitizeArg(obfuscatedAccountId).takeIf { it.isNotEmpty() }
    if (cleanPid.isEmpty()) return

    mainHandler.post {
      if (currentOriginAllowed) {
        billingActionListener.onLaunchPurchase(
          productId = cleanPid,
          productType = cleanType,
          purchaseOptionId = cleanOptionId,
          offerToken = cleanOfferToken,
          obfuscatedAccountId = cleanAccountId,
        )
      }
    }
  }

  @JavascriptInterface
  fun consumePurchase(purchaseToken: String) {
    if (!currentOriginAllowed) return
    val cleanToken = sanitizeArg(purchaseToken)
    if (cleanToken.isEmpty()) return
    mainHandler.post {
      if (currentOriginAllowed) {
        billingActionListener.onConsumePurchase(cleanToken)
      }
    }
  }

  @JavascriptInterface
  fun acknowledgePurchase(purchaseToken: String) {
    if (!currentOriginAllowed) return
    val cleanToken = sanitizeArg(purchaseToken)
    if (cleanToken.isEmpty()) return
    mainHandler.post {
      if (currentOriginAllowed) {
        billingActionListener.onAcknowledgePurchase(cleanToken)
      }
    }
  }

  @JavascriptInterface
  fun queryPurchases() {
    if (!currentOriginAllowed) return
    mainHandler.post {
      if (currentOriginAllowed) {
        billingActionListener.onQueryPurchases()
      }
    }
  }

  private fun dispatchScript(script: String) {
    val runnable = {
      val webView = getWebView()
      if (webView != null && QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) {
        runCatching { webView.evaluateJavascript(script, null) }
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      runnable()
    } else {
      mainHandler.post { runnable() }
    }
  }

  fun dispatchBillingReady(isReady: Boolean) {
    val script =
      """
      (function() {
        var payload = { isReady: $isReady };
        if (!window.__AUCTION_QUIZ_BILLING__) window.__AUCTION_QUIZ_BILLING__ = {};
        window.__AUCTION_QUIZ_BILLING__.isReady = $isReady;
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-ready', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'ready', payload: payload } }));
      })();
      """.trimIndent()
    dispatchScript(script)
  }

  fun dispatchProductDetails(success: Boolean, products: List<BillingProductItem>, error: String?) {
    val array = JSONArray()
    products.forEach { array.put(it.toJsonObject()) }
    val productsJson = array.toString()
    val errorJson = if (error == null) "null" else QuizWebBridge.quoteJsonString(error)

    val script =
      """
      (function() {
        var products = $productsJson;
        var payload = { success: $success, products: products, error: $errorJson };
        if (!window.__AUCTION_QUIZ_BILLING__) window.__AUCTION_QUIZ_BILLING__ = {};
        window.__AUCTION_QUIZ_BILLING__.products = products;
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-products', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'products', payload: payload } }));
      })();
      """.trimIndent()
    dispatchScript(script)
  }

  internal fun buildPurchaseResultScript(
    status: String,
    purchase: BillingPurchaseItem?,
    error: String?,
    responseCode: Int? = null,
    reason: String? = null,
    purchases: List<BillingPurchaseItem>? = null,
    productId: String? = null,
  ): String {
    val payload =
      JSONObject().apply {
        put("status", status)
        put("purchase", purchase?.toJsonObject() ?: JSONObject.NULL)
        put("error", error ?: JSONObject.NULL)
        if (responseCode != null) put("responseCode", responseCode)
        if (reason != null) put("reason", reason)
        if (productId != null) put("productId", productId)
        if (purchases != null) {
          val array = JSONArray()
          purchases.forEach { array.put(it.toJsonObject()) }
          put("purchases", array)
        }
      }
    val payloadJson = payload.toString()

    return """
      (function() {
        var payload = $payloadJson;
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-purchase', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'purchase', payload: payload } }));
      })();
    """.trimIndent()
  }

  fun dispatchPurchaseResult(
    status: String,
    purchase: BillingPurchaseItem?,
    error: String?,
    responseCode: Int? = null,
    reason: String? = null,
    purchases: List<BillingPurchaseItem>? = null,
    productId: String? = null,
  ) {
    dispatchScript(
      buildPurchaseResultScript(
        status = status,
        purchase = purchase,
        error = error,
        responseCode = responseCode,
        reason = reason,
        purchases = purchases,
        productId = productId,
      ),
    )
  }

  fun dispatchConsumeResult(success: Boolean, purchaseToken: String, error: String?) {
    val qToken = QuizWebBridge.quoteJsonString(purchaseToken)
    val errorJson = if (error == null) "null" else QuizWebBridge.quoteJsonString(error)

    val script =
      """
      (function() {
        var payload = { success: $success, purchaseToken: $qToken, error: $errorJson };
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-consume', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'consume', payload: payload } }));
      })();
      """.trimIndent()
    dispatchScript(script)
  }

  fun dispatchAcknowledgeResult(success: Boolean, purchaseToken: String, error: String?) {
    val qToken = QuizWebBridge.quoteJsonString(purchaseToken)
    val errorJson = if (error == null) "null" else QuizWebBridge.quoteJsonString(error)

    val script =
      """
      (function() {
        var payload = { success: $success, purchaseToken: $qToken, error: $errorJson };
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-acknowledge', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'acknowledge', payload: payload } }));
      })();
      """.trimIndent()
    dispatchScript(script)
  }

  internal fun buildPurchasesListScript(
    success: Boolean,
    purchases: List<BillingPurchaseItem>,
    error: String?,
    reason: String = "query",
    productId: String? = null,
    responseCode: Int? = null,
  ): String {
    val array = JSONArray()
    purchases.forEach { array.put(it.toJsonObject()) }
    val payload =
      JSONObject().apply {
        put("success", success)
        put("purchases", array)
        put("error", error ?: JSONObject.NULL)
        put("reason", reason)
        if (productId != null) put("productId", productId)
        if (responseCode != null) put("responseCode", responseCode)
      }
    val payloadJson = payload.toString()

    return """
      (function() {
        var payload = $payloadJson;
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-purchases', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'purchases', payload: payload } }));
      })();
    """.trimIndent()
  }

  fun dispatchPurchasesList(
    success: Boolean,
    purchases: List<BillingPurchaseItem>,
    error: String?,
    reason: String = "query",
    productId: String? = null,
    responseCode: Int? = null,
  ) {
    dispatchScript(
      buildPurchasesListScript(
        success = success,
        purchases = purchases,
        error = error,
        reason = reason,
        productId = productId,
        responseCode = responseCode,
      ),
    )
  }

  companion object {
    const val JS_INTERFACE_NAME = "AuctionQuizBilling"

    private fun sanitizeArg(raw: String?): String {
      val trimmed = raw?.trim().orEmpty()
      return if (trimmed.equals("undefined", ignoreCase = true) || trimmed.equals("null", ignoreCase = true)) {
        ""
      } else {
        trimmed
      }
    }

    private fun isProductTypeToken(raw: String?): Boolean {
      val clean = sanitizeArg(raw).lowercase()
      return clean == "inapp" || clean == "subs" || clean == "subscription" || clean == "subscriptions"
    }

    private fun normalizeProductType(raw: String?): String? {
      return when (sanitizeArg(raw).lowercase()) {
        "inapp" -> "inapp"
        "subs", "subscription", "subscriptions" -> "subs"
        else -> null
      }
    }
  }
}

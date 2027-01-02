package com.auctionquiz.app.billing

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.auctionquiz.app.bridge.QuizWebBridge
import com.auctionquiz.app.notifications.QuizNotificationHelper
import com.auctionquiz.app.ui.ExternalUrlHandler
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
  fun onConsumePurchase(purchaseToken: String, productId: String? = null, accessToken: String? = null)
  fun onAcknowledgePurchase(
    purchaseToken: String,
    productId: String? = null,
    productType: String? = null,
    accessToken: String? = null,
  )
  fun onFinalizePurchase(
    purchaseToken: String,
    productId: String? = null,
    productType: String? = null,
    orderId: String? = null,
    reason: String? = null,
    accessToken: String? = null,
  ) {}
  fun onQueryPurchases()
  fun onOpenPlayStoreDeepLink(target: String, productId: String? = null): Boolean = false
}

class PlayBillingBridge(
  private val billingManager: PlayBillingManager,
  private val billingActionListener: BillingActionListener,
  private val appContext: Context? = null,
  private val getWebView: () -> WebView?,
) {
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile private var currentOriginAllowed: Boolean = false

  fun updateCurrentUrl(url: String?) {
    currentOriginAllowed = QuizNotificationHelper.isAllowedQuizOrigin(url)
  }

  @JavascriptInterface
  fun setAccessToken(accessToken: String?) {
    if (!currentOriginAllowed) return
    billingManager.setAccessToken(accessToken)
  }

  @JavascriptInterface
  fun setAuthToken(accessToken: String?) {
    setAccessToken(accessToken)
  }

  @JavascriptInterface
  fun clearAccessToken() {
    if (!currentOriginAllowed) return
    billingManager.clearAccessToken()
  }

  @JavascriptInterface
  fun hasAccessToken(): Boolean {
    if (!currentOriginAllowed) return false
    return billingManager.hasAccessToken()
  }

  @JavascriptInterface
  fun getBackendEndpoint(): String {
    if (!currentOriginAllowed) return ""
    return billingManager.backendClient.baseUrl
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
      put("backendBaseUrl", billingManager.backendClient.baseUrl)
      put("hasAccessToken", billingManager.hasAccessToken())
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
  fun getCachedPurchases(): String {
    if (!currentOriginAllowed) return "[]"
    val purchases = billingManager.getCachedPurchaseItems()
    val array = JSONArray()
    purchases.forEach { array.put(it.toJsonObject()) }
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
    consumePurchase(purchaseToken, null, null)
  }

  @JavascriptInterface
  fun consumePurchase(purchaseToken: String, productId: String?) {
    consumePurchase(purchaseToken, productId, null)
  }

  @JavascriptInterface
  fun consumePurchase(purchaseToken: String, productId: String?, accessToken: String?) {
    if (!currentOriginAllowed) return
    val cleanToken = sanitizeArg(purchaseToken)
    if (cleanToken.isEmpty()) return
    val cleanPid = sanitizeArg(productId).takeIf { it.isNotEmpty() }
    val cleanAuth = sanitizeArg(accessToken).takeIf { it.isNotEmpty() }
    mainHandler.post {
      if (currentOriginAllowed) {
        billingActionListener.onConsumePurchase(cleanToken, cleanPid, cleanAuth)
      }
    }
  }

  @JavascriptInterface
  fun acknowledgePurchase(purchaseToken: String) {
    acknowledgePurchase(purchaseToken, null, null, null)
  }

  @JavascriptInterface
  fun acknowledgePurchase(purchaseToken: String, productId: String?) {
    acknowledgePurchase(purchaseToken, productId, null, null)
  }

  @JavascriptInterface
  fun acknowledgePurchase(purchaseToken: String, productId: String?, productType: String?) {
    acknowledgePurchase(purchaseToken, productId, productType, null)
  }

  @JavascriptInterface
  fun acknowledgePurchase(
    purchaseToken: String,
    productId: String?,
    productType: String?,
    accessToken: String?,
  ) {
    if (!currentOriginAllowed) return
    val cleanToken = sanitizeArg(purchaseToken)
    if (cleanToken.isEmpty()) return
    val cleanPid = sanitizeArg(productId).takeIf { it.isNotEmpty() }
    val cleanType = normalizeProductType(sanitizeArg(productType))
    val cleanAuth = sanitizeArg(accessToken).takeIf { it.isNotEmpty() }
    mainHandler.post {
      if (currentOriginAllowed) {
        billingActionListener.onAcknowledgePurchase(cleanToken, cleanPid, cleanType, cleanAuth)
      }
    }
  }

  @JavascriptInterface
  fun finalizePurchase(purchaseToken: String) {
    finalizePurchase(purchaseToken, null, null, null, null, null)
  }

  @JavascriptInterface
  fun finalizePurchase(purchaseToken: String, productId: String?) {
    finalizePurchase(purchaseToken, productId, null, null, null, null)
  }

  @JavascriptInterface
  fun finalizePurchase(purchaseToken: String, productId: String?, productType: String?) {
    finalizePurchase(purchaseToken, productId, productType, null, null, null)
  }

  @JavascriptInterface
  fun finalizePurchase(
    purchaseToken: String,
    productId: String?,
    productType: String?,
    accessToken: String?,
  ) {
    finalizePurchase(purchaseToken, productId, productType, null, null, accessToken)
  }

  @JavascriptInterface
  fun finalizePurchase(
    purchaseToken: String,
    productId: String?,
    productType: String?,
    orderId: String?,
    reason: String?,
    accessToken: String?,
  ) {
    if (!currentOriginAllowed) return
    val cleanToken = sanitizeArg(purchaseToken)
    if (cleanToken.isEmpty()) return
    val cleanPid = sanitizeArg(productId).takeIf { it.isNotEmpty() }
    val cleanType = normalizeProductType(sanitizeArg(productType))
    val cleanOrderId = sanitizeArg(orderId).takeIf { it.isNotEmpty() }
    val cleanReason = sanitizeArg(reason).takeIf { it.isNotEmpty() }
    val cleanAuth = sanitizeArg(accessToken).takeIf { it.isNotEmpty() }
    mainHandler.post {
      if (currentOriginAllowed) {
        billingActionListener.onFinalizePurchase(
          cleanToken,
          cleanPid,
          cleanType,
          cleanOrderId,
          cleanReason,
          cleanAuth,
        )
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

  @JavascriptInterface
  fun getPlayStoreDeepLinkUrl(target: String?): String {
    return getPlayStoreDeepLinkUrl(target, null)
  }

  @JavascriptInterface
  fun getPlayStoreDeepLinkUrl(target: String?, productId: String?): String {
    if (!currentOriginAllowed) return ""
    val ctx = appContext ?: getWebView()?.context ?: return ""
    return ExternalUrlHandler.buildPlayStoreDeepLinkUrl(
      context = ctx,
      target = sanitizeArg(target),
      productId = sanitizeArg(productId).takeIf { it.isNotEmpty() },
    ).orEmpty()
  }

  @JavascriptInterface
  fun openPlayStoreSubscriptions(): Boolean {
    return openPlayStoreDeepLink("subscriptions", null)
  }

  @JavascriptInterface
  fun openPlayStoreSubscriptions(productId: String?): Boolean {
    return openPlayStoreDeepLink("subscriptions", productId)
  }

  @JavascriptInterface
  fun openPlayStoreSubscription(): Boolean {
    return openPlayStoreDeepLink("subscriptions", null)
  }

  @JavascriptInterface
  fun openPlayStoreSubscription(productId: String?): Boolean {
    return openPlayStoreDeepLink("subscriptions", productId)
  }

  @JavascriptInterface
  fun openPlayStoreOrderHistory(): Boolean {
    return openPlayStoreDeepLink("order_history", null)
  }

  @JavascriptInterface
  fun openPlayStorePaymentMethods(): Boolean {
    return openPlayStoreDeepLink("payment_methods", null)
  }

  @JavascriptInterface
  fun openPlayStoreDeepLink(target: String?): Boolean {
    return openPlayStoreDeepLink(target, null)
  }

  @JavascriptInterface
  fun openPlayStoreDeepLink(target: String?, productId: String?): Boolean {
    if (!currentOriginAllowed) return false
    val cleanTarget = sanitizeArg(target).ifEmpty { "subscriptions" }
    val cleanPid = sanitizeArg(productId).takeIf { it.isNotEmpty() }
    val resolvedUrl =
      appContext?.let {
        ExternalUrlHandler.buildPlayStoreDeepLinkUrl(it, cleanTarget, cleanPid)
      }
        ?: getWebView()?.context?.let {
          ExternalUrlHandler.buildPlayStoreDeepLinkUrl(it, cleanTarget, cleanPid)
        }
        ?: ""
    if (resolvedUrl.isEmpty()) {
      dispatchDeepLinkResult(
        success = false,
        target = cleanTarget,
        url = "",
        productId = cleanPid,
        openedInPlayStoreApp = false,
        error = "Unsupported Google Play deep link target: $cleanTarget",
      )
      return false
    }
    mainHandler.post {
      if (currentOriginAllowed) {
        billingActionListener.onOpenPlayStoreDeepLink(cleanTarget, cleanPid)
      }
    }
    return true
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
    backendSynced: Boolean? = null,
    granted: Boolean? = null,
    consumed: Boolean? = null,
    acknowledged: Boolean? = null,
    alreadyProcessed: Boolean? = null,
    requiresAccessToken: Boolean? = null,
    httpStatus: Int? = null,
    grantResponse: JSONObject? = null,
    consumeResponse: JSONObject? = null,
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
        if (backendSynced != null) put("backendSynced", backendSynced)
        if (granted != null) put("granted", granted)
        if (consumed != null) put("consumed", consumed)
        if (acknowledged != null) put("acknowledged", acknowledged)
        if (alreadyProcessed != null) put("alreadyProcessed", alreadyProcessed)
        if (requiresAccessToken != null) put("requiresAccessToken", requiresAccessToken)
        if (httpStatus != null) put("httpStatus", httpStatus)
        if (grantResponse != null) put("grantResponse", grantResponse)
        if (consumeResponse != null) put("consumeResponse", consumeResponse)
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
    backendSynced: Boolean? = null,
    granted: Boolean? = null,
    consumed: Boolean? = null,
    acknowledged: Boolean? = null,
    alreadyProcessed: Boolean? = null,
    requiresAccessToken: Boolean? = null,
    httpStatus: Int? = null,
    grantResponse: JSONObject? = null,
    consumeResponse: JSONObject? = null,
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
        backendSynced = backendSynced,
        granted = granted,
        consumed = consumed,
        acknowledged = acknowledged,
        alreadyProcessed = alreadyProcessed,
        requiresAccessToken = requiresAccessToken,
        httpStatus = httpStatus,
        grantResponse = grantResponse,
        consumeResponse = consumeResponse,
      ),
    )
  }

  fun dispatchPurchaseFinalization(
    finalization: BillingFinalizationResult,
    responseCode: Int? = null,
    purchases: List<BillingPurchaseItem>? = null,
    productId: String? = null,
  ) {
    dispatchPurchaseResult(
      status = finalization.status,
      purchase = finalization.purchase,
      error = finalization.error,
      responseCode = responseCode,
      reason = finalization.reason,
      purchases = purchases,
      productId = productId ?: finalization.purchase.productId.takeIf { it.isNotBlank() },
      backendSynced = finalization.backendSynced,
      granted = finalization.granted,
      consumed = finalization.consumed,
      acknowledged = finalization.acknowledged,
      alreadyProcessed = finalization.alreadyProcessed,
      requiresAccessToken = finalization.requiresAccessToken,
      httpStatus = finalization.httpStatus,
      grantResponse = finalization.grantResponse,
      consumeResponse = finalization.consumeResponse,
    )
  }

  internal fun buildConsumeResultScript(
    success: Boolean,
    purchaseToken: String,
    error: String?,
    consumed: Boolean? = null,
    backendSynced: Boolean? = null,
    requiresAccessToken: Boolean? = null,
    httpStatus: Int? = null,
    response: JSONObject? = null,
  ): String {
    val payload =
      JSONObject().apply {
        put("success", success)
        put("purchaseToken", purchaseToken)
        put("error", error ?: JSONObject.NULL)
        if (consumed != null) put("consumed", consumed)
        if (backendSynced != null) put("backendSynced", backendSynced)
        if (requiresAccessToken != null) put("requiresAccessToken", requiresAccessToken)
        if (httpStatus != null) put("httpStatus", httpStatus)
        if (response != null) put("response", response)
      }
    val payloadJson = payload.toString()

    return """
      (function() {
        var payload = $payloadJson;
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-consume', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'consume', payload: payload } }));
      })();
    """.trimIndent()
  }

  fun dispatchConsumeResult(
    success: Boolean,
    purchaseToken: String,
    error: String?,
    consumed: Boolean? = null,
    backendSynced: Boolean? = null,
    requiresAccessToken: Boolean? = null,
    httpStatus: Int? = null,
    response: JSONObject? = null,
  ) {
    dispatchScript(
      buildConsumeResultScript(
        success = success,
        purchaseToken = purchaseToken,
        error = error,
        consumed = consumed,
        backendSynced = backendSynced,
        requiresAccessToken = requiresAccessToken,
        httpStatus = httpStatus,
        response = response,
      ),
    )
  }

  internal fun buildAcknowledgeResultScript(
    success: Boolean,
    purchaseToken: String,
    error: String?,
    acknowledged: Boolean? = null,
    backendSynced: Boolean? = null,
    requiresAccessToken: Boolean? = null,
    httpStatus: Int? = null,
    response: JSONObject? = null,
  ): String {
    val payload =
      JSONObject().apply {
        put("success", success)
        put("purchaseToken", purchaseToken)
        put("error", error ?: JSONObject.NULL)
        if (acknowledged != null) put("acknowledged", acknowledged)
        if (backendSynced != null) put("backendSynced", backendSynced)
        if (requiresAccessToken != null) put("requiresAccessToken", requiresAccessToken)
        if (httpStatus != null) put("httpStatus", httpStatus)
        if (response != null) put("response", response)
      }
    val payloadJson = payload.toString()

    return """
      (function() {
        var payload = $payloadJson;
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-acknowledge', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'acknowledge', payload: payload } }));
      })();
    """.trimIndent()
  }

  fun dispatchAcknowledgeResult(
    success: Boolean,
    purchaseToken: String,
    error: String?,
    acknowledged: Boolean? = null,
    backendSynced: Boolean? = null,
    requiresAccessToken: Boolean? = null,
    httpStatus: Int? = null,
    response: JSONObject? = null,
  ) {
    dispatchScript(
      buildAcknowledgeResultScript(
        success = success,
        purchaseToken = purchaseToken,
        error = error,
        acknowledged = acknowledged,
        backendSynced = backendSynced,
        requiresAccessToken = requiresAccessToken,
        httpStatus = httpStatus,
        response = response,
      ),
    )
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
        if (!window.__AUCTION_QUIZ_BILLING__) window.__AUCTION_QUIZ_BILLING__ = {};
        if (payload.success) {
          window.__AUCTION_QUIZ_BILLING__.purchases = payload.purchases;
        }
        window.__AUCTION_QUIZ_BILLING__.lastPurchasesSync = payload;
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-purchases', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'purchases', payload: payload } }));
      })();
    """.trimIndent()
  }

  internal fun buildDeepLinkResultScript(
    success: Boolean,
    target: String,
    url: String,
    productId: String? = null,
    openedInPlayStoreApp: Boolean = false,
    error: String? = null,
  ): String {
    val payload =
      JSONObject().apply {
        put("success", success)
        put("target", target)
        put("url", url)
        put("openedInPlayStoreApp", openedInPlayStoreApp)
        put("error", error ?: JSONObject.NULL)
        if (productId != null) put("productId", productId)
      }
    val payloadJson = payload.toString()

    return """
      (function() {
        var payload = $payloadJson;
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-deeplink', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'deeplink', payload: payload } }));
      })();
    """.trimIndent()
  }

  fun dispatchDeepLinkResult(
    success: Boolean,
    target: String,
    url: String,
    productId: String? = null,
    openedInPlayStoreApp: Boolean = false,
    error: String? = null,
  ) {
    dispatchScript(
      buildDeepLinkResultScript(
        success = success,
        target = target,
        url = url,
        productId = productId,
        openedInPlayStoreApp = openedInPlayStoreApp,
        error = error,
      ),
    )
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

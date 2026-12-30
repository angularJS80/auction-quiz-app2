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
  fun onLaunchPurchase(productId: String, offerToken: String?, obfuscatedAccountId: String?)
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
    val type = productType?.trim()?.lowercase()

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
    purchase(productId, null, null)
  }

  @JavascriptInterface
  fun purchase(productId: String, offerToken: String?) {
    purchase(productId, offerToken, null)
  }

  @JavascriptInterface
  fun purchase(productId: String, offerToken: String?, obfuscatedAccountId: String?) {
    if (!currentOriginAllowed) return
    val cleanPid = sanitizeArg(productId)
    val cleanOfferToken = sanitizeArg(offerToken).takeIf { it.isNotEmpty() }
    val cleanAccountId = sanitizeArg(obfuscatedAccountId).takeIf { it.isNotEmpty() }
    if (cleanPid.isEmpty()) return

    mainHandler.post {
      if (currentOriginAllowed) {
        billingActionListener.onLaunchPurchase(cleanPid, cleanOfferToken, cleanAccountId)
      }
    }
  }

  @JavascriptInterface
  fun buy(productId: String) {
    purchase(productId, null, null)
  }

  @JavascriptInterface
  fun buy(productId: String, offerToken: String?) {
    purchase(productId, offerToken, null)
  }

  @JavascriptInterface
  fun launchPurchase(productId: String, offerToken: String?, obfuscatedAccountId: String?) {
    purchase(productId, offerToken, obfuscatedAccountId)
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

  fun dispatchBillingReady(isReady: Boolean) {
    val webView = getWebView() ?: return
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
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
    webView.evaluateJavascript(script, null)
  }

  fun dispatchProductDetails(success: Boolean, products: List<BillingProductItem>, error: String?) {
    val webView = getWebView() ?: return
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return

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
    webView.evaluateJavascript(script, null)
  }

  fun dispatchPurchaseResult(status: String, purchase: BillingPurchaseItem?, error: String?) {
    val webView = getWebView() ?: return
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return

    val qStatus = QuizWebBridge.quoteJsonString(status)
    val purchaseJson = purchase?.toJsonObject()?.toString() ?: "null"
    val errorJson = if (error == null) "null" else QuizWebBridge.quoteJsonString(error)

    val script =
      """
      (function() {
        var payload = { status: $qStatus, purchase: $purchaseJson, error: $errorJson };
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-purchase', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'purchase', payload: payload } }));
      })();
      """.trimIndent()
    webView.evaluateJavascript(script, null)
  }

  fun dispatchConsumeResult(success: Boolean, purchaseToken: String, error: String?) {
    val webView = getWebView() ?: return
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return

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
    webView.evaluateJavascript(script, null)
  }

  fun dispatchAcknowledgeResult(success: Boolean, purchaseToken: String, error: String?) {
    val webView = getWebView() ?: return
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return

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
    webView.evaluateJavascript(script, null)
  }

  fun dispatchPurchasesList(success: Boolean, purchases: List<BillingPurchaseItem>, error: String?) {
    val webView = getWebView() ?: return
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return

    val array = JSONArray()
    purchases.forEach { array.put(it.toJsonObject()) }
    val purchasesJson = array.toString()
    val errorJson = if (error == null) "null" else QuizWebBridge.quoteJsonString(error)

    val script =
      """
      (function() {
        var purchases = $purchasesJson;
        var payload = { success: $success, purchases: purchases, error: $errorJson };
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-purchases', { detail: payload }));
        window.dispatchEvent(new CustomEvent('auction-quiz-billing-event', { detail: { action: 'purchases', payload: payload } }));
      })();
      """.trimIndent()
    webView.evaluateJavascript(script, null)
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
  }
}

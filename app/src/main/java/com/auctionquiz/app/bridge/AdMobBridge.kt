package com.auctionquiz.app.bridge

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.auctionquiz.app.notifications.QuizNotificationHelper

interface AdEventListener {
  fun onShowInterstitial(placement: String)
  fun onShowRewarded(placement: String)
}

class AdMobBridge(
  private val adEventListener: AdEventListener,
  private val getWebView: () -> WebView?,
) {
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile private var currentOriginAllowed: Boolean = false

  fun updateCurrentUrl(url: String?) {
    currentOriginAllowed = QuizNotificationHelper.isAllowedQuizOrigin(url)
  }

  @JavascriptInterface
  fun showInterstitial(placement: String) {
    if (!currentOriginAllowed) return
    val sanitized = placement.trim().ifEmpty { "default" }
    mainHandler.post {
      if (currentOriginAllowed) {
        adEventListener.onShowInterstitial(sanitized)
      }
    }
  }

  @JavascriptInterface
  fun showRewarded(placement: String) {
    if (!currentOriginAllowed) return
    val sanitized = placement.trim().ifEmpty { "default" }
    mainHandler.post {
      if (currentOriginAllowed) {
        adEventListener.onShowRewarded(sanitized)
      }
    }
  }

  fun dispatchAdEvent(eventType: String, placement: String, status: String, error: String? = null) {
    val webView = getWebView() ?: return
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
    webView.evaluateJavascript(buildAdEventScript(eventType, placement, status, error), null)
  }

  companion object {
    const val JS_INTERFACE_NAME = "AuctionQuizAds"

    fun buildAdEventScript(
      eventType: String,
      placement: String,
      status: String,
      error: String?,
    ): String {
      val action = if (eventType == "interstitial") "auction-quiz-interstitial" else "auction-quiz-rewarded"
      val errorJson = if (error == null) "null" else QuizWebBridge.quoteJsonString(error)
      val qAction = QuizWebBridge.quoteJsonString(action)
      val qPlacement = QuizWebBridge.quoteJsonString(placement)
      val qStatus = QuizWebBridge.quoteJsonString(status)
      return """
        (function() {
          var payload = { type: $qAction, placement: $qPlacement, status: $qStatus, error: $errorJson };
          window.dispatchEvent(new CustomEvent($qAction, { detail: payload }));
          window.dispatchEvent(new CustomEvent('auction-quiz-ad-event', { detail: payload }));
        })();
      """.trimIndent()
    }
  }
}

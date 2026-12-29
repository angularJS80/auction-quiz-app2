package com.auctionquiz.app.bridge

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.auctionquiz.app.notifications.QuizNotificationHelper

interface AdEventListener {
  fun onShowInterstitial(placement: String)
  fun onShowRewarded(placement: String)
  fun onShowBanner(position: String, placement: String)
  fun onHideBanner(position: String?)
}

class AdMobBridge(
  private val adEventListener: AdEventListener,
  private val getWebView: () -> WebView?,
) {
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile private var currentOriginAllowed: Boolean = false
  @Volatile private var topBannerVisible: Boolean = false
  @Volatile private var bottomBannerVisible: Boolean = false

  fun updateCurrentUrl(url: String?) {
    currentOriginAllowed = QuizNotificationHelper.isAllowedQuizOrigin(url)
  }

  fun updateBannerVisible(position: String, visible: Boolean) {
    if (normalizePosition(position) == POSITION_BOTTOM) {
      bottomBannerVisible = visible
    } else {
      topBannerVisible = visible
    }
  }

  @JavascriptInterface
  fun showInterstitial(placement: String?) {
    if (!currentOriginAllowed) return
    val sanitized = sanitizeArg(placement).ifEmpty { "default" }
    mainHandler.post {
      if (currentOriginAllowed) {
        adEventListener.onShowInterstitial(sanitized)
      }
    }
  }

  @JavascriptInterface
  fun showRewarded(placement: String?) {
    if (!currentOriginAllowed) return
    val sanitized = sanitizeArg(placement).ifEmpty { "default" }
    mainHandler.post {
      if (currentOriginAllowed) {
        adEventListener.onShowRewarded(sanitized)
      }
    }
  }

  @JavascriptInterface
  fun showBanner() {
    showBanner(POSITION_TOP, "default")
  }

  @JavascriptInterface
  fun showBanner(positionOrPlacement: String?) {
    val trimmed = sanitizeArg(positionOrPlacement)
    val normalized = trimmed.lowercase()
    if (normalized == POSITION_TOP || normalized == POSITION_BOTTOM) {
      showBanner(normalized, "default")
    } else {
      showBanner(POSITION_TOP, trimmed.ifEmpty { "default" })
    }
  }

  @JavascriptInterface
  fun showBanner(position: String?, placement: String?) {
    if (!currentOriginAllowed) return
    val normalizedPosition = normalizePosition(position)
    val sanitizedPlacement = sanitizeArg(placement).ifEmpty { "default" }
    mainHandler.post {
      if (currentOriginAllowed) {
        adEventListener.onShowBanner(normalizedPosition, sanitizedPlacement)
      }
    }
  }

  @JavascriptInterface
  fun hideBanner() {
    hideBanner(null)
  }

  @JavascriptInterface
  fun hideBanner(position: String?) {
    if (!currentOriginAllowed) return
    val normalized =
      when (sanitizeArg(position).lowercase()) {
        POSITION_TOP -> POSITION_TOP
        POSITION_BOTTOM -> POSITION_BOTTOM
        else -> null
      }
    mainHandler.post {
      if (currentOriginAllowed) {
        adEventListener.onHideBanner(normalized)
      }
    }
  }

  @JavascriptInterface
  fun isBannerVisible(): Boolean {
    if (!currentOriginAllowed) return false
    return topBannerVisible || bottomBannerVisible
  }

  @JavascriptInterface
  fun isBannerVisible(position: String?): Boolean {
    if (!currentOriginAllowed) return false
    return when (sanitizeArg(position).lowercase()) {
      POSITION_TOP -> topBannerVisible
      POSITION_BOTTOM -> bottomBannerVisible
      else -> topBannerVisible || bottomBannerVisible
    }
  }

  fun dispatchAdEvent(
    eventType: String,
    placement: String,
    status: String,
    error: String? = null,
    position: String? = null,
  ) {
    val webView = getWebView() ?: return
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
    webView.evaluateJavascript(
      buildAdEventScript(eventType, placement, status, error, position),
      null,
    )
  }

  companion object {
    const val JS_INTERFACE_NAME = "AuctionQuizAds"
    const val POSITION_TOP = "top"
    const val POSITION_BOTTOM = "bottom"

    private fun sanitizeArg(raw: String?): String {
      val trimmed = raw?.trim().orEmpty()
      return if (trimmed.equals("undefined", ignoreCase = true) || trimmed.equals("null", ignoreCase = true)) {
        ""
      } else {
        trimmed
      }
    }

    fun normalizePosition(raw: String?): String {
      return if (sanitizeArg(raw).equals(POSITION_BOTTOM, ignoreCase = true)) {
        POSITION_BOTTOM
      } else {
        POSITION_TOP
      }
    }

    fun buildAdEventScript(
      eventType: String,
      placement: String,
      status: String,
      error: String?,
      position: String? = null,
    ): String {
      val action =
        when (eventType) {
          "interstitial" -> "auction-quiz-interstitial"
          "rewarded" -> "auction-quiz-rewarded"
          "banner" -> "auction-quiz-banner"
          else -> "auction-quiz-$eventType"
        }
      val errorJson = if (error == null) "null" else QuizWebBridge.quoteJsonString(error)
      val positionJson = if (position == null) "null" else QuizWebBridge.quoteJsonString(normalizePosition(position))
      val qAction = QuizWebBridge.quoteJsonString(action)
      val qPlacement = QuizWebBridge.quoteJsonString(placement)
      val qStatus = QuizWebBridge.quoteJsonString(status)
      return """
        (function() {
          var payload = { type: $qAction, position: $positionJson, placement: $qPlacement, status: $qStatus, error: $errorJson };
          window.dispatchEvent(new CustomEvent($qAction, { detail: payload }));
          window.dispatchEvent(new CustomEvent('auction-quiz-ad-event', { detail: payload }));
        })();
      """.trimIndent()
    }
  }
}

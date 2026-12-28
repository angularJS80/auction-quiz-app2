package com.auctionquiz.app.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.auctionquiz.app.data.DeviceIdentityStore
import com.auctionquiz.app.network.NetworkMonitor
import com.auctionquiz.app.network.NetworkStatus
import com.auctionquiz.app.notifications.PushMessage
import com.auctionquiz.app.notifications.QuizNotificationHelper

class QuizWebBridge(
  private val context: Context,
  private val identityStore: DeviceIdentityStore,
  private val onRequestNotificationPermission: () -> Unit,
  private val onOpenNotificationSettings: () -> Unit,
  private val onExitApp: () -> Unit,
  private val onReloadApp: () -> Unit,
  private val onRefreshFcmToken: () -> Unit,
  private val onSubscribeTopic: (String) -> Unit,
  private val onUnsubscribeTopic: (String) -> Unit,
) {
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile private var currentOriginAllowed: Boolean = false

  fun updateCurrentUrl(url: String?) {
    currentOriginAllowed = QuizNotificationHelper.isAllowedQuizOrigin(url)
  }

  @JavascriptInterface
  fun getAppVersion(): String {
    if (!currentOriginAllowed) return ""
    return com.auctionquiz.app.BuildConfig.VERSION_NAME
  }

  @JavascriptInterface
  fun getAppVersionCode(): Int {
    if (!currentOriginAllowed) return 0
    return com.auctionquiz.app.BuildConfig.VERSION_CODE
  }

  @JavascriptInterface
  fun getDeviceId(): String {
    if (!currentOriginAllowed) return ""
    return identityStore.getOrCreateDeviceId()
  }

  @JavascriptInterface
  fun getFcmToken(): String {
    if (!currentOriginAllowed) return ""
    return identityStore.getFcmToken().orEmpty()
  }

  @JavascriptInterface
  fun hasNotificationPermission(): Boolean {
    if (!currentOriginAllowed) return false
    return QuizNotificationHelper.hasNotificationPermission(context)
  }

  @JavascriptInterface
  fun getDeviceInfo(): String {
    if (!currentOriginAllowed) return "{}"
    val granted = QuizNotificationHelper.hasNotificationPermission(context)
    return identityStore.getDeviceInfo(granted).toJsonString()
  }

  @JavascriptInterface
  fun isNetworkAvailable(): Boolean {
    if (!currentOriginAllowed) return false
    return NetworkMonitor.getCurrentStatus(context).online
  }

  @JavascriptInterface
  fun getNetworkStatus(): String {
    if (!currentOriginAllowed) return "{}"
    return NetworkMonitor.getCurrentStatus(context).toJsonString(reason = "query")
  }

  @JavascriptInterface
  fun requestNotificationPermission() {
    if (!currentOriginAllowed) return
    mainHandler.post {
      if (currentOriginAllowed) {
        onRequestNotificationPermission()
      }
    }
  }

  @JavascriptInterface
  fun openNotificationSettings() {
    if (!currentOriginAllowed) return
    mainHandler.post {
      if (currentOriginAllowed) {
        onOpenNotificationSettings()
      }
    }
  }

  @JavascriptInterface
  fun exitApp() {
    if (!currentOriginAllowed) return
    mainHandler.post {
      if (currentOriginAllowed) {
        onExitApp()
      }
    }
  }

  @JavascriptInterface
  fun reloadApp() {
    if (!currentOriginAllowed) return
    mainHandler.post {
      if (currentOriginAllowed) {
        onReloadApp()
      }
    }
  }

  @JavascriptInterface
  fun refreshFcmToken() {
    if (!currentOriginAllowed) return
    mainHandler.post {
      if (currentOriginAllowed) {
        onRefreshFcmToken()
      }
    }
  }

  @JavascriptInterface
  fun onWebAppReady(payloadJson: String? = null) {
    if (!currentOriginAllowed) return
    mainHandler.post {
      if (currentOriginAllowed) {
        onWebAppReadyInternal(payloadJson)
      }
    }
  }

  @JavascriptInterface
  fun onWebReady(payloadJson: String? = null) {
    onWebAppReady(payloadJson)
  }

  @JavascriptInterface
  fun hideLoading() {
    onWebAppReady(null)
  }

  @Volatile private var webAppReadyInvoked = false
  var onWebAppReadyCallback: ((String?) -> Unit)? = null

  fun resetWebAppReady() {
    webAppReadyInvoked = false
  }

  private fun onWebAppReadyInternal(payloadJson: String?) {
    if (webAppReadyInvoked) return
    webAppReadyInvoked = true
    onWebAppReadyCallback?.invoke(payloadJson)
  }

  @JavascriptInterface
  fun subscribeTopic(topic: String) {
    if (!currentOriginAllowed) return
    mainHandler.post {
      if (currentOriginAllowed) {
        onSubscribeTopic(topic.trim())
      }
    }
  }

  @JavascriptInterface
  fun unsubscribeTopic(topic: String) {
    if (!currentOriginAllowed) return
    mainHandler.post {
      if (currentOriginAllowed) {
        onUnsubscribeTopic(topic.trim())
      }
    }
  }

  fun dispatchDeviceReady(webView: WebView) {
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
    val infoJson =
      identityStore
        .getDeviceInfo(QuizNotificationHelper.hasNotificationPermission(context))
        .toJsonString()
    webView.evaluateJavascript(buildDeviceReadyScript(infoJson), null)
  }

  fun dispatchPermissionChanged(webView: WebView, granted: Boolean) {
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
    val infoJson = identityStore.getDeviceInfo(granted).toJsonString()
    webView.evaluateJavascript(buildPermissionChangedScript(granted, infoJson), null)
  }

  fun dispatchFcmToken(webView: WebView, token: String) {
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
    val infoJson =
      identityStore
        .getDeviceInfo(QuizNotificationHelper.hasNotificationPermission(context))
        .toJsonString()
    webView.evaluateJavascript(buildFcmTokenScript(token, infoJson), null)
  }

  fun dispatchPushMessage(webView: WebView, message: PushMessage) {
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
    webView.evaluateJavascript(buildPushMessageScript(message.toJsonString()), null)
  }

  fun dispatchTopicResult(
    webView: WebView,
    action: String,
    topic: String,
    success: Boolean,
    error: String? = null,
  ) {
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
    webView.evaluateJavascript(buildTopicResultScript(action, topic, success, error), null)
  }

  fun injectWebReadyReceiver(webView: WebView) {
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
    webView.evaluateJavascript(buildWebReadyReceiverScript(), null)
  }

  fun dispatchWebAppReadySync(webView: WebView, payloadJson: String?) {
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
    webView.evaluateJavascript(buildWebAppReadySyncScript(payloadJson), null)
  }

  fun dispatchNetworkStatus(
    webView: WebView,
    status: NetworkStatus,
    reason: String,
    errorCode: Int? = null,
    errorDescription: String? = null,
    failingUrl: String? = null,
  ) {
    if (!QuizNotificationHelper.isAllowedQuizOrigin(webView.url)) return
    val statusJson =
      status.toJsonString(
        reason = reason,
        errorCode = errorCode,
        errorDescription = errorDescription,
        failingUrl = failingUrl,
      )
    val emitUnavailable = !status.online || reason == "web_error"
    webView.evaluateJavascript(buildNetworkStatusScript(statusJson, emitUnavailable), null)
  }

  companion object {
    const val JS_INTERFACE_NAME = "AuctionQuizApp"

    fun quoteJsonString(value: String): String {
      val sb = StringBuilder(value.length + 2)
      sb.append('"')
      for (ch in value) {
        when (ch) {
          '\\' -> sb.append("\\\\")
          '"' -> sb.append("\\\"")
          '\b' -> sb.append("\\b")
          '\u000C' -> sb.append("\\f")
          '\n' -> sb.append("\\n")
          '\r' -> sb.append("\\r")
          '\t' -> sb.append("\\t")
          else -> {
            if (ch < ' ') {
              sb.append("\\u%04x".format(ch.code))
            } else {
              sb.append(ch)
            }
          }
        }
      }
      sb.append('"')
      return sb.toString()
    }

    fun buildDeviceReadyScript(infoJson: String): String {
      return """
        (function() {
          var info = $infoJson;
          window.__AUCTION_QUIZ_DEVICE__ = info;
          window.dispatchEvent(new CustomEvent('auction-quiz-device-ready', { detail: info }));
        })();
      """.trimIndent()
    }

    fun buildPermissionChangedScript(granted: Boolean, infoJson: String): String {
      return """
        (function() {
          var payload = { granted: $granted, device: $infoJson };
          window.__AUCTION_QUIZ_DEVICE__ = payload.device;
          window.dispatchEvent(new CustomEvent('auction-quiz-permission-changed', { detail: payload }));
        })();
      """.trimIndent()
    }

    fun buildFcmTokenScript(token: String, infoJson: String): String {
      val quotedToken = quoteJsonString(token)
      return """
        (function() {
          var payload = { fcmToken: $quotedToken, device: $infoJson };
          window.__AUCTION_QUIZ_DEVICE__ = payload.device;
          window.dispatchEvent(new CustomEvent('auction-quiz-fcm-token', { detail: payload }));
        })();
      """.trimIndent()
    }

    fun buildPushMessageScript(messageJson: String): String {
      return """
        (function() {
          var payload = $messageJson;
          window.dispatchEvent(new CustomEvent('auction-quiz-push-received', { detail: payload }));
        })();
      """.trimIndent()
    }

    fun buildTopicResultScript(
      action: String,
      topic: String,
      success: Boolean,
      error: String?,
    ): String {
      val quotedAction = quoteJsonString(action)
      val quotedTopic = quoteJsonString(topic)
      val errorJson = if (error == null) "null" else quoteJsonString(error)
      return """
        (function() {
          var payload = { action: $quotedAction, topic: $quotedTopic, success: $success, error: $errorJson };
          window.dispatchEvent(new CustomEvent('auction-quiz-topic-changed', { detail: payload }));
        })();
      """.trimIndent()
    }

    fun buildNetworkStatusScript(statusJson: String, emitUnavailable: Boolean): String {
      val unavailableDispatch =
        if (emitUnavailable) {
          "\n          window.dispatchEvent(new CustomEvent('auction-quiz-network-unavailable', { detail: payload }));"
        } else {
          ""
        }
      return """
        (function() {
          var payload = $statusJson;
          window.__AUCTION_QUIZ_NETWORK__ = payload;
          window.dispatchEvent(new CustomEvent('auction-quiz-network-changed', { detail: payload }));$unavailableDispatch
        })();
      """.trimIndent()
    }

    fun buildBackPressedScript(): String {
      return """
        (function() {
          try {
            if (window.AuctionQuizBackHandler && typeof window.AuctionQuizBackHandler.onBackPressed === 'function') {
              return Boolean(window.AuctionQuizBackHandler.onBackPressed());
            }
            if (typeof window.onAndroidBackPressed === 'function') {
              return Boolean(window.onAndroidBackPressed());
            }
          } catch (e) {}
          return false;
        })();
      """.trimIndent()
    }

    fun buildWebReadyReceiverScript(): String {
      return """
        (function() {
          if (typeof window.isAuctionQuizWebReady !== 'function') {
            window.isAuctionQuizWebReady = function() {
              return Boolean(window.__AUCTION_QUIZ_WEB_READY__);
            };
          }
        })();
      """.trimIndent()
    }

    fun buildWebAppReadySyncScript(payloadJson: String?): String {
      val qRaw = quoteJsonString(payloadJson.orEmpty())
      return """
        (function() {
          if (typeof window.isAuctionQuizWebReady !== 'function') {
            window.isAuctionQuizWebReady = function() {
              return Boolean(window.__AUCTION_QUIZ_WEB_READY__);
            };
          }
          if (window.__AUCTION_QUIZ_WEB_READY__) return;
          var raw = $qRaw;
          var parsed;
          if (!raw) {
            parsed = { stage: 'ready' };
          } else {
            try {
              parsed = JSON.parse(raw);
            } catch (e) {
              parsed = { stage: 'ready', raw: raw };
            }
          }
          window.__AUCTION_QUIZ_WEB_READY__ = parsed;
          window.dispatchEvent(new CustomEvent('auction-quiz-web-ready', { detail: parsed }));
        })();
      """.trimIndent()
    }
  }
}

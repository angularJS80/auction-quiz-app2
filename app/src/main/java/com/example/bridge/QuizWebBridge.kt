package com.example.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.example.data.DeviceIdentityStore
import com.example.notifications.QuizNotificationHelper
import org.json.JSONObject

class QuizWebBridge(
  private val context: Context,
  private val identityStore: DeviceIdentityStore,
  private val onRequestNotificationPermission: () -> Unit,
) {
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile private var currentOriginAllowed: Boolean = false

  fun updateCurrentUrl(url: String?) {
    currentOriginAllowed = QuizNotificationHelper.isAllowedQuizOrigin(url)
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
  fun requestNotificationPermission() {
    if (!currentOriginAllowed) return
    mainHandler.post {
      if (currentOriginAllowed) {
        onRequestNotificationPermission()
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

  companion object {
    const val JS_INTERFACE_NAME = "AuctionQuizApp"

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
      val detail =
        JSONObject()
          .apply {
            put("granted", granted)
            put("device", JSONObject(infoJson))
          }
          .toString()
      return """
        (function() {
          var payload = $detail;
          window.__AUCTION_QUIZ_DEVICE__ = payload.device;
          window.dispatchEvent(new CustomEvent('auction-quiz-permission-changed', { detail: payload }));
        })();
      """.trimIndent()
    }
  }
}

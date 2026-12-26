package com.auctionquiz.app

import android.webkit.WebViewClient
import com.auctionquiz.app.bridge.QuizWebBridge
import com.auctionquiz.app.network.NetworkMonitor
import com.auctionquiz.app.network.NetworkStatus
import com.auctionquiz.app.notifications.QuizNotificationHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuizUrlResolverTest {

  @Test
  fun resolveSafeQuizUrl_allowsMatchingHttpsHost() {
    val url = "https://auction-quiz.unbone80.workers.dev/daily?set=5"
    assertEquals(url, QuizNotificationHelper.resolveSafeQuizUrl(url))
    assertTrue(QuizNotificationHelper.isAllowedQuizOrigin(url))
  }

  @Test
  fun resolveSafeQuizUrl_rejectsDifferentHostAndHttpAndUserInfo() {
    val evil = "https://evil.example.com/quiz"
    val insecure = "http://auction-quiz.unbone80.workers.dev/quiz"
    val userInfo = "https://auction-quiz.unbone80.workers.dev@evil.example.com/"
    val js = "javascript:alert(1)"

    assertFalse(QuizNotificationHelper.isAllowedQuizOrigin(evil))
    assertFalse(QuizNotificationHelper.isAllowedQuizOrigin(insecure))
    assertFalse(QuizNotificationHelper.isAllowedQuizOrigin(userInfo))
    assertFalse(QuizNotificationHelper.isAllowedQuizOrigin(js))

    assertEquals(QuizNotificationHelper.QUIZ_URL, QuizNotificationHelper.resolveSafeQuizUrl(evil))
    assertEquals(
      QuizNotificationHelper.QUIZ_URL,
      QuizNotificationHelper.resolveSafeQuizUrl(insecure),
    )
    assertEquals(
      QuizNotificationHelper.QUIZ_URL,
      QuizNotificationHelper.resolveSafeQuizUrl(userInfo),
    )
    assertEquals(QuizNotificationHelper.QUIZ_URL, QuizNotificationHelper.resolveSafeQuizUrl(js))
  }

  @Test
  fun resolveSafeQuizUrl_defaultsOnNullOrBlank() {
    assertFalse(QuizNotificationHelper.isAllowedQuizOrigin(null))
    assertFalse(QuizNotificationHelper.isAllowedQuizOrigin("   "))
    assertEquals(QuizNotificationHelper.QUIZ_URL, QuizNotificationHelper.resolveSafeQuizUrl(null))
    assertEquals(QuizNotificationHelper.QUIZ_URL, QuizNotificationHelper.resolveSafeQuizUrl("   "))
  }

  @Test
  fun extractTargetUrlFromData_supportsExpectedKeys() {
    assertEquals(
      "https://auction-quiz.unbone80.workers.dev/a",
      QuizNotificationHelper.extractTargetUrlFromData(
        mapOf("extra_target_url" to "https://auction-quiz.unbone80.workers.dev/a")
      ),
    )
    assertEquals(
      "https://auction-quiz.unbone80.workers.dev/b",
      QuizNotificationHelper.extractTargetUrlFromData(
        mapOf("url" to "https://auction-quiz.unbone80.workers.dev/b")
      ),
    )
    assertEquals(
      "https://auction-quiz.unbone80.workers.dev/c",
      QuizNotificationHelper.extractTargetUrlFromData(
        mapOf("link" to "https://auction-quiz.unbone80.workers.dev/c")
      ),
    )
    assertEquals(
      "https://auction-quiz.unbone80.workers.dev/d",
      QuizNotificationHelper.extractTargetUrlFromData(
        mapOf("targetUrl" to "https://auction-quiz.unbone80.workers.dev/d")
      ),
    )
  }

  @Test
  fun buildDeviceReadyScript_containsEventAndGlobalSnapshot() {
    val script = QuizWebBridge.buildDeviceReadyScript("""{"deviceId":"abc-123"}""")
    assertTrue(script.contains("window.__AUCTION_QUIZ_DEVICE__"))
    assertTrue(script.contains("auction-quiz-device-ready"))
    assertTrue(script.contains("abc-123"))
  }

  @Test
  fun buildFcmTokenScript_containsEventNameAndTokenReference() {
    val script = QuizWebBridge.buildFcmTokenScript("tok-xyz", """{"deviceId":"abc-123"}""")
    assertTrue(script.contains("window.__AUCTION_QUIZ_DEVICE__"))
    assertTrue(script.contains("auction-quiz-fcm-token"))
    assertTrue(script.contains("tok-xyz"))
  }

  @Test
  fun buildPushMessageScript_containsEventNameAndPayload() {
    val script = QuizWebBridge.buildPushMessageScript("""{"title":"오늘의 학습문제"}""")
    assertTrue(script.contains("auction-quiz-push-received"))
    assertTrue(script.contains("오늘의 학습문제"))
  }

  @Test
  fun isValidFcmTopic_acceptsValidAndRejectsInvalidNames() {
    assertTrue(QuizNotificationHelper.isValidFcmTopic("daily_quiz_0900"))
    assertTrue(QuizNotificationHelper.isValidFcmTopic("news-v1.0~test%20"))
    assertFalse(QuizNotificationHelper.isValidFcmTopic(""))
    assertFalse(QuizNotificationHelper.isValidFcmTopic("   "))
    assertFalse(QuizNotificationHelper.isValidFcmTopic("invalid topic"))
    assertFalse(QuizNotificationHelper.isValidFcmTopic("bad/topic"))
    assertFalse(QuizNotificationHelper.isValidFcmTopic("한글토픽"))
  }

  @Test
  fun buildTopicResultScript_escapesSpecialCharactersSafely() {
    val script =
      QuizWebBridge.buildTopicResultScript(
        action = "subscribe",
        topic = "daily_quiz",
        success = false,
        error = "failed: \"quota\"",
      )
    assertTrue(script.contains("auction-quiz-topic-changed"))
    assertTrue(script.contains("\"daily_quiz\""))
    assertTrue(script.contains("\\\"quota\\\""))
  }

  @Test
  fun buildBackPressedScript_checksBothWebBackCallbacks() {
    val script = QuizWebBridge.buildBackPressedScript()
    assertTrue(script.contains("window.AuctionQuizBackHandler"))
    assertTrue(script.contains("onBackPressed"))
    assertTrue(script.contains("window.onAndroidBackPressed"))
    assertTrue(script.contains("return false;"))
  }

  @Test
  fun buildNetworkStatusScript_dispatchesChangedAndUnavailableWhenRequested() {
    val offlineJson =
      NetworkStatus(online = false, networkType = "none")
        .toJsonString(
          reason = "web_error",
          errorCode = -2,
          errorDescription = "ERR_NAME_NOT_RESOLVED",
          failingUrl = "https://auction-quiz.unbone80.workers.dev/api/quiz",
        )
    val offlineScript = QuizWebBridge.buildNetworkStatusScript(offlineJson, emitUnavailable = true)
    assertTrue(offlineScript.contains("window.__AUCTION_QUIZ_NETWORK__"))
    assertTrue(offlineScript.contains("auction-quiz-network-changed"))
    assertTrue(offlineScript.contains("auction-quiz-network-unavailable"))
    assertTrue(offlineScript.contains("\"online\":false"))
    assertTrue(offlineScript.contains("\"errorCode\":-2"))

    val onlineJson =
      NetworkStatus(online = true, networkType = "wifi").toJsonString(reason = "connectivity_changed")
    val onlineScript = QuizWebBridge.buildNetworkStatusScript(onlineJson, emitUnavailable = false)
    assertTrue(onlineScript.contains("auction-quiz-network-changed"))
    assertFalse(onlineScript.contains("auction-quiz-network-unavailable"))
    assertTrue(onlineScript.contains("\"networkType\":\"wifi\""))
  }

  @Test
  fun isNetworkErrorCode_matchesConnectivityFailures() {
    assertTrue(NetworkMonitor.isNetworkErrorCode(WebViewClient.ERROR_HOST_LOOKUP))
    assertTrue(NetworkMonitor.isNetworkErrorCode(WebViewClient.ERROR_CONNECT))
    assertTrue(NetworkMonitor.isNetworkErrorCode(WebViewClient.ERROR_TIMEOUT))
    assertFalse(NetworkMonitor.isNetworkErrorCode(WebViewClient.ERROR_BAD_URL))
  }

  @Test
  fun buildWebReadyReceiverScript_definesIsAuctionQuizWebReady() {
    val script = QuizWebBridge.buildWebReadyReceiverScript()
    assertTrue(script.contains("__AUCTION_QUIZ_WEB_READY__"))
    assertTrue(script.contains("isAuctionQuizWebReady"))
  }

  @Test
  fun buildWebAppReadySyncScript_setsGlobalAndDispatchesEventSafely() {
    val script = QuizWebBridge.buildWebAppReadySyncScript("""{"stage":"quiz_ready"}""")
    assertTrue(script.contains("window.__AUCTION_QUIZ_WEB_READY__"))
    assertTrue(script.contains("isAuctionQuizWebReady"))
    assertTrue(script.contains("auction-quiz-web-ready"))
    assertTrue(script.contains("quiz_ready"))
    assertTrue(script.contains("if (window.__AUCTION_QUIZ_WEB_READY__) return;"))
  }
}

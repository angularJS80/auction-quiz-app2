package com.auctionquiz.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExternalUrlHandlerTest {

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  @Test
  fun `http and https urls remain inside webview`() {
    var launched: Intent? = null
    assertFalse(
      ExternalUrlHandler.handleUrl(
        context = context,
        view = null,
        rawUrl = "https://kauth.kakao.com/oauth/authorize",
        intentLauncher = { launched = it },
      )
    )
    assertNull(launched)
  }

  @Test
  fun `kakao intent uri is parsed with browsable hardening and launched`() {
    val kakaoIntentUrl =
      "intent:#Intent;action=com.kakao.talk.intent.action.CAPRI_LOGGED_IN_ACTIVITY;" +
        "package=com.kakao.talk;" +
        "S.browser_fallback_url=https%3A%2F%2Fkauth.kakao.com%2Foauth%2Flogin;end"
    var launched: Intent? = null

    val handled =
      ExternalUrlHandler.handleUrl(
        context = context,
        view = null,
        rawUrl = kakaoIntentUrl,
        intentLauncher = { launched = it },
      )

    assertTrue(handled)
    assertNotNull(launched)
    assertEquals("com.kakao.talk.intent.action.CAPRI_LOGGED_IN_ACTIVITY", launched?.action)
    assertEquals("com.kakao.talk", launched?.`package`)
    assertTrue(launched?.hasCategory(Intent.CATEGORY_BROWSABLE) == true)
    assertNull(launched?.component)
    assertNull(launched?.selector)
  }

  @Test
  fun `missing app loads safe browser fallback url`() {
    val kakaoIntentUrl =
      "intent://oauth#Intent;scheme=kakaotalk;package=com.kakao.talk;" +
        "S.browser_fallback_url=https%3A%2F%2Fkauth.kakao.com%2Foauth%2Flogin;end"
    var fallbackLoaded: String? = null

    val handled =
      ExternalUrlHandler.handleUrl(
        context = context,
        view = null,
        rawUrl = kakaoIntentUrl,
        intentLauncher = { throw ActivityNotFoundException("Not installed") },
        fallbackLoader = { fallbackLoaded = it },
      )

    assertTrue(handled)
    assertEquals("https://kauth.kakao.com/oauth/login", fallbackLoaded)
  }

  @Test
  fun `unsafe fallback and dangerous schemes are blocked`() {
    var launched: Intent? = null
    var fallbackLoaded: String? = null

    assertTrue(
      ExternalUrlHandler.handleUrl(
        context = context,
        view = null,
        rawUrl = "javascript:alert(1)",
        intentLauncher = { launched = it },
        fallbackLoader = { fallbackLoaded = it },
      )
    )
    assertNull(launched)
    assertNull(fallbackLoaded)

    val unsafeFallbackIntent =
      "intent://oauth#Intent;scheme=kakaotalk;package=com.kakao.talk;" +
        "S.browser_fallback_url=javascript%3Aalert(1);end"
    assertTrue(
      ExternalUrlHandler.handleUrl(
        context = context,
        view = null,
        rawUrl = unsafeFallbackIntent,
        intentLauncher = { throw ActivityNotFoundException("Not installed") },
        fallbackLoader = { fallbackLoaded = it },
      )
    )
    assertNull(fallbackLoaded)
  }

  @Test
  fun `self targeted intent uri is blocked`() {
    var launched: Intent? = null
    val selfIntentUrl =
      "intent://internal#Intent;package=${context.packageName};" +
        "component=${context.packageName}/.MainActivity;end"

    assertTrue(
      ExternalUrlHandler.handleUrl(
        context = context,
        view = null,
        rawUrl = selfIntentUrl,
        intentLauncher = { launched = it },
      )
    )
    assertNull(launched)
  }

  @Test
  fun `kakao intent failure prefers external browser fallback and reports failure`() {
    val kakaoIntentUrl =
      "intent://oauth#Intent;scheme=kakaotalk;package=com.kakao.talk;" +
        "S.browser_fallback_url=https%3A%2F%2Fkauth.kakao.com%2Foauth%2Flogin;end"
    var openedBrowserUrl: String? = null
    var webViewFallbackUrl: String? = null
    var reportedFailure: ExternalLaunchFailure? = null

    val handled =
      ExternalUrlHandler.handleUrl(
        context = context,
        view = null,
        rawUrl = kakaoIntentUrl,
        isPopup = true,
        intentLauncher = { throw ActivityNotFoundException("KakaoTalk missing") },
        externalBrowserLauncher = { url ->
          openedBrowserUrl = url
          true
        },
        fallbackLoader = { webViewFallbackUrl = it },
        onFailure = { reportedFailure = it },
      )

    assertTrue(handled)
    assertEquals("https://kauth.kakao.com/oauth/login", openedBrowserUrl)
    assertNull(webViewFallbackUrl)
    assertNotNull(reportedFailure)
    assertTrue(reportedFailure?.isKakaoTarget == true)
    assertTrue(reportedFailure?.isPopup == true)
    assertEquals(ExternalFallbackTarget.EXTERNAL_BROWSER, reportedFailure?.fallbackTarget)
    assertEquals("activity_not_found", reportedFailure?.reason)
  }

  @Test
  fun `kakao custom scheme failure falls back to play store web url and reports failure`() {
    val attemptedIntents = mutableListOf<Intent>()
    var openedBrowserUrl: String? = null
    var reportedFailure: ExternalLaunchFailure? = null

    val handled =
      ExternalUrlHandler.handleUrl(
        context = context,
        view = null,
        rawUrl = "kakaotalk://launch?token=secret",
        intentLauncher = { intent ->
          attemptedIntents.add(intent)
          throw ActivityNotFoundException("No handler")
        },
        externalBrowserLauncher = { url ->
          openedBrowserUrl = url
          true
        },
        onFailure = { reportedFailure = it },
      )

    assertTrue(handled)
    assertEquals(2, attemptedIntents.size)
    assertEquals(
      "https://play.google.com/store/apps/details?id=com.kakao.talk",
      openedBrowserUrl,
    )
    assertNotNull(reportedFailure)
    assertTrue(reportedFailure?.isKakaoTarget == true)
    assertEquals(ExternalFallbackTarget.EXTERNAL_BROWSER, reportedFailure?.fallbackTarget)
    assertEquals("scheme_activity_not_found", reportedFailure?.reason)
  }

  @Test
  fun `malformed intent uri reports failure without crashing`() {
    var reportedFailure: ExternalLaunchFailure? = null

    val handled =
      ExternalUrlHandler.handleUrl(
        context = context,
        view = null,
        rawUrl = "intent://broken#Intent;package=com.kakao.talk;i.count=notanumber;end",
        intentLauncher = { error("Should not launch") },
        onFailure = { reportedFailure = it },
      )

    assertTrue(handled)
    assertNotNull(reportedFailure)
    assertEquals("malformed_intent_uri", reportedFailure?.reason)
    assertEquals(ExternalFallbackTarget.NONE, reportedFailure?.fallbackTarget)
    assertTrue(reportedFailure?.isKakaoTarget == true)
  }

  @Test
  fun `openInExternalBrowser rejects unsafe schemes`() {
    var launched = false
    assertFalse(
      ExternalUrlHandler.openInExternalBrowser(
        context = context,
        rawUrl = "javascript:alert(1)",
        intentLauncher = { launched = true },
      )
    )
    assertFalse(launched)
  }
}

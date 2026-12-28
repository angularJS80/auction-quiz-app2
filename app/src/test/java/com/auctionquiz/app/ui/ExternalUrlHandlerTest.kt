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
  fun `normalizeWebViewUserAgent removes wv and Version markers safely`() {
    val webViewUa =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/UP1A.231005.007; wv) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.6099.144 Mobile Safari/537.36"
    val expected =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/UP1A.231005.007) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.6099.144 Mobile Safari/537.36"

    assertEquals(expected, ExternalUrlHandler.normalizeWebViewUserAgent(webViewUa))
  }

  @Test
  fun `normalizeWebViewUserAgent preserves device model containing wv and clean chrome ua`() {
    val modelWithWv =
      "Mozilla/5.0 (Linux; Android 12; SM-wv100 Build/SP1A; wv) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/110.0.0.0 Mobile Safari/537.36"
    val expectedModel =
      "Mozilla/5.0 (Linux; Android 12; SM-wv100 Build/SP1A) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/110.0.0.0 Mobile Safari/537.36"
    assertEquals(expectedModel, ExternalUrlHandler.normalizeWebViewUserAgent(modelWithWv))

    val cleanChromeUa =
      "Mozilla/5.0 (Linux; Android 10; K) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    assertEquals(cleanChromeUa, ExternalUrlHandler.normalizeWebViewUserAgent(cleanChromeUa))
    assertEquals("", ExternalUrlHandler.normalizeWebViewUserAgent(""))
  }
}

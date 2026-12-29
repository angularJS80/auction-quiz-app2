package com.auctionquiz.app.bridge

import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdMobBridgeTest {

  private class RecordingListener : AdEventListener {
    val events = mutableListOf<String>()

    override fun onShowInterstitial(placement: String) {
      events.add("showInterstitial:$placement")
    }

    override fun onShowRewarded(placement: String) {
      events.add("showRewarded:$placement")
    }

    override fun onShowBanner(position: String, placement: String) {
      events.add("showBanner:$position:$placement")
    }

    override fun onHideBanner(position: String?) {
      events.add("hideBanner:${position ?: "all"}")
    }
  }

  @Test
  fun `banner bridge dispatches independent top bottom show and hide calls`() {
    val listener = RecordingListener()
    val bridge = AdMobBridge(listener) { null }

    // Blocked before allowed origin is set
    bridge.showBanner("top", "quiz_top")
    bridge.hideBanner("top")
    shadowOf(Looper.getMainLooper()).idle()
    assertTrue(listener.events.isEmpty())

    bridge.updateCurrentUrl("https://auction-quiz.unbone80.workers.dev/daily")

    bridge.showBanner()
    bridge.showBanner("bottom")
    bridge.showBanner("quiz_header")
    bridge.showBanner("bottom", "undefined")
    bridge.hideBanner("top")
    bridge.hideBanner("bottom")
    bridge.hideBanner()
    bridge.hideBanner("null")
    shadowOf(Looper.getMainLooper()).idle()

    assertEquals(
      listOf(
        "showBanner:top:default",
        "showBanner:bottom:default",
        "showBanner:top:quiz_header",
        "showBanner:bottom:default",
        "hideBanner:top",
        "hideBanner:bottom",
        "hideBanner:all",
        "hideBanner:all",
      ),
      listener.events,
    )
  }

  @Test
  fun `isBannerVisible tracks top and bottom independently`() {
    val bridge = AdMobBridge(RecordingListener()) { null }
    bridge.updateCurrentUrl("https://auction-quiz.unbone80.workers.dev/")

    assertFalse(bridge.isBannerVisible())
    assertFalse(bridge.isBannerVisible("top"))
    assertFalse(bridge.isBannerVisible("bottom"))

    bridge.updateBannerVisible("top", true)
    assertTrue(bridge.isBannerVisible())
    assertTrue(bridge.isBannerVisible("top"))
    assertFalse(bridge.isBannerVisible("bottom"))

    bridge.updateBannerVisible("bottom", true)
    bridge.updateBannerVisible("top", false)
    assertTrue(bridge.isBannerVisible())
    assertFalse(bridge.isBannerVisible("top"))
    assertTrue(bridge.isBannerVisible("bottom"))
  }

  @Test
  fun `buildAdEventScript includes position for banners and null for fullscreen ads`() {
    val bannerScript =
      AdMobBridge.buildAdEventScript(
        eventType = "banner",
        placement = "quiz_bottom",
        status = "hidden",
        error = null,
        position = "bottom",
      )
    assertTrue(bannerScript.contains("\"type\":") || bannerScript.contains("type: \"auction-quiz-banner\""))
    assertTrue(bannerScript.contains("position: \"bottom\""))
    assertTrue(bannerScript.contains("placement: \"quiz_bottom\""))
    assertTrue(bannerScript.contains("status: \"hidden\""))
    assertTrue(bannerScript.contains("auction-quiz-ad-event"))

    val interstitialScript =
      AdMobBridge.buildAdEventScript(
        eventType = "interstitial",
        placement = "quiz_finish",
        status = "dismissed",
        error = null,
      )
    assertTrue(interstitialScript.contains("position: null"))
    assertTrue(interstitialScript.contains("auction-quiz-interstitial"))
  }
}

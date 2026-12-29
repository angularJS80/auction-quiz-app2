package com.auctionquiz.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebViewRecoveryPolicyTest {

  private val policy = WebViewRecoveryPolicy(maxAutoRecoveries = 2, windowMs = 15_000L)

  @Test
  fun `recreates immediately when app is in foreground within limit`() {
    val first = policy.decide(isForeground = true, nowMs = 10_000L, recentRecoveryTimestampsMs = emptyList())
    assertEquals(RendererRecoveryStrategy.IMMEDIATE_RECREATE, first.strategy)
    assertEquals(1, first.attemptInWindow)
    assertEquals(listOf(10_000L), first.updatedTimestampsMs)
  }

  @Test
  fun `defers recreation until resume when app is in background`() {
    val first = policy.decide(isForeground = false, nowMs = 20_000L, recentRecoveryTimestampsMs = emptyList())
    assertEquals(RendererRecoveryStrategy.DEFERRED_ON_RESUME, first.strategy)
    assertEquals(1, first.attemptInWindow)
    assertEquals(listOf(20_000L), first.updatedTimestampsMs)
  }

  @Test
  fun `falls back to error screen when max auto recoveries reached in window`() {
    val decision =
      policy.decide(
        isForeground = true,
        nowMs = 12_000L,
        recentRecoveryTimestampsMs = listOf(1_000L, 5_000L),
      )
    assertEquals(RendererRecoveryStrategy.FALLBACK_ERROR_SCREEN, decision.strategy)
    assertEquals(2, decision.attemptInWindow)
    assertEquals(listOf(1_000L, 5_000L), decision.updatedTimestampsMs)
  }

  @Test
  fun `allows recovery again after sliding window expires`() {
    val decision =
      policy.decide(
        isForeground = true,
        nowMs = 30_000L,
        recentRecoveryTimestampsMs = listOf(1_000L, 5_000L),
      )
    assertEquals(RendererRecoveryStrategy.IMMEDIATE_RECREATE, decision.strategy)
    assertEquals(1, decision.attemptInWindow)
    assertEquals(listOf(30_000L), decision.updatedTimestampsMs)
  }

  @Test
  fun `resolveRestoreUrl keeps safe http url and rejects unsafe schemes`() {
    assertEquals(
      "https://auction-quiz.unbone80.workers.dev/quiz",
      policy.resolveRestoreUrl(
        lastSafeUrl = "https://auction-quiz.unbone80.workers.dev/quiz",
        fallbackUrl = "https://auction-quiz.unbone80.workers.dev/",
      ),
    )
    assertEquals(
      "https://auction-quiz.unbone80.workers.dev/",
      policy.resolveRestoreUrl(
        lastSafeUrl = "javascript:alert(1)",
        fallbackUrl = "https://auction-quiz.unbone80.workers.dev/",
      ),
    )
    assertEquals(
      "",
      policy.resolveRestoreUrl(
        lastSafeUrl = "file:///etc/passwd",
        fallbackUrl = "intent://broken#Intent;end",
      ),
    )
  }
}

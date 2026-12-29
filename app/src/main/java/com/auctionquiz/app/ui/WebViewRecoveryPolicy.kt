package com.auctionquiz.app.ui

enum class RendererRecoveryStrategy(val analyticsKey: String) {
  IMMEDIATE_RECREATE("immediate_recreate"),
  DEFERRED_ON_RESUME("deferred_on_resume"),
  FALLBACK_ERROR_SCREEN("fallback_error_screen"),
}

data class RendererRecoveryDecision(
  val strategy: RendererRecoveryStrategy,
  val attemptInWindow: Int,
  val updatedTimestampsMs: List<Long>,
)

/**
 * Pure decision helper for handling main WebView renderer termination (`onRenderProcessGone`).
 *
 * Defers recreation while the app is backgrounded to avoid thrashing memory during external
 * app switches (e.g., KakaoTalk or browser), and caps automatic recreations inside a sliding
 * window to prevent infinite recovery loops.
 */
class WebViewRecoveryPolicy(
  private val maxAutoRecoveries: Int = DEFAULT_MAX_AUTO_RECOVERIES,
  private val windowMs: Long = DEFAULT_WINDOW_MS,
) {
  fun decide(
    isForeground: Boolean,
    nowMs: Long,
    recentRecoveryTimestampsMs: List<Long>,
  ): RendererRecoveryDecision {
    val activeWindow = recentRecoveryTimestampsMs.filter { nowMs - it in 0..windowMs }
    if (activeWindow.size >= maxAutoRecoveries) {
      return RendererRecoveryDecision(
        strategy = RendererRecoveryStrategy.FALLBACK_ERROR_SCREEN,
        attemptInWindow = activeWindow.size,
        updatedTimestampsMs = activeWindow,
      )
    }
    val nextTimestamps = activeWindow + nowMs
    val strategy =
      if (isForeground) {
        RendererRecoveryStrategy.IMMEDIATE_RECREATE
      } else {
        RendererRecoveryStrategy.DEFERRED_ON_RESUME
      }
    return RendererRecoveryDecision(
      strategy = strategy,
      attemptInWindow = nextTimestamps.size,
      updatedTimestampsMs = nextTimestamps,
    )
  }

  fun resolveRestoreUrl(lastSafeUrl: String?, fallbackUrl: String): String {
    return if (ExternalUrlHandler.isSafeHttpUrl(lastSafeUrl)) {
      lastSafeUrl!!.trim()
    } else if (ExternalUrlHandler.isSafeHttpUrl(fallbackUrl)) {
      fallbackUrl.trim()
    } else {
      DEFAULT_SAFE_EMPTY
    }
  }

  companion object {
    const val DEFAULT_MAX_AUTO_RECOVERIES = 2
    const val DEFAULT_WINDOW_MS = 15_000L
    private const val DEFAULT_SAFE_EMPTY = ""
  }
}

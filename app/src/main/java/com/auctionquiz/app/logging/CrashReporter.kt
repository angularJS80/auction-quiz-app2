package com.auctionquiz.app.logging

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import android.webkit.WebView
import com.auctionquiz.app.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.CustomKeysAndValues
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Safely reports non-fatal WebView / external app launch exceptions to Firebase Crashlytics
 * with sanitized metadata (no query strings, auth codes, tokens, cookies, or IP addresses).
 */
object CrashReporter {

  private const val TAG = "CrashReporter"
  private const val PREFS_NAME = "crashlytics_verification_prefs"
  private const val KEY_LAST_SENT_BUILD = "last_sent_build_id"

  fun sendBuildVerificationTestOnce(context: Context) {
    val buildId = "${BuildConfig.VERSION_CODE}_${BuildConfig.VERSION_NAME}_${BuildConfig.BUILD_TYPE}"
    val prefs =
      runCatching { context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
        .getOrNull() ?: return
    if (prefs.getString(KEY_LAST_SENT_BUILD, null) == buildId) {
      return
    }

    var recorded = false
    withCrashlytics(context) { crashlytics ->
      val webViewInfo = getWebViewPackageInfo()
      val keys =
        CustomKeysAndValues.Builder()
          .putString("event_source", "build_verification_test")
          .putString("build_id", buildId)
          .putString("build_type", BuildConfig.BUILD_TYPE)
          .putString("device_manufacturer", Build.MANUFACTURER.orEmpty())
          .putString("device_model", Build.MODEL.orEmpty())
          .putString("android_release", Build.VERSION.RELEASE.orEmpty())
          .putInt("android_sdk_int", Build.VERSION.SDK_INT)
          .putString("app_version_name", BuildConfig.VERSION_NAME)
          .putInt("app_version_code", BuildConfig.VERSION_CODE)
          .putString("webview_package", webViewInfo.first)
          .putString("webview_version", webViewInfo.second)
          .build()
      crashlytics.setCustomKeys(keys)
      crashlytics.log("build_verification_test buildId=$buildId")
      crashlytics.recordException(
        IllegalStateException("Crashlytics build verification test ($buildId)")
      )
      crashlytics.sendUnsentReports()
      recorded = true
    }

    if (recorded) {
      prefs.edit().putString(KEY_LAST_SENT_BUILD, buildId).apply()
      Log.i(TAG, "Sent one-time Crashlytics verification test for build=$buildId")
    }
  }

  fun recordExternalLaunchFailure(
    context: Context,
    rawUrl: String,
    targetPackage: String?,
    action: String?,
    reason: String,
    fallbackTarget: String,
    isPopup: Boolean,
    throwable: Throwable? = null,
  ) {
    val safeUri = sanitizeUri(rawUrl)
    val webViewInfo = getWebViewPackageInfo()
    val error =
      throwable
        ?: IllegalStateException(
          "External launch failed: reason=$reason scheme=${safeUri.first} package=${targetPackage.orEmpty()}"
        )

    Log.w(
      TAG,
      "External launch failure: reason=$reason uri=${safeUri.first}://${safeUri.second} " +
        "pkg=${targetPackage.orEmpty()} fallback=$fallbackTarget isPopup=$isPopup",
      error,
    )

    withCrashlytics(context) { crashlytics ->
      val keys =
        CustomKeysAndValues.Builder()
          .putString("event_source", "external_url_handler")
          .putString("failure_reason", reason)
          .putString("intent_scheme", safeUri.first)
          .putString("intent_host", safeUri.second)
          .putString("intent_package", targetPackage.orEmpty().take(100))
          .putString("intent_action", action.orEmpty().take(120))
          .putString("fallback_target", fallbackTarget)
          .putBoolean("is_popup_webview", isPopup)
          .putString("device_manufacturer", Build.MANUFACTURER.orEmpty())
          .putString("device_model", Build.MODEL.orEmpty())
          .putString("android_release", Build.VERSION.RELEASE.orEmpty())
          .putInt("android_sdk_int", Build.VERSION.SDK_INT)
          .putString("app_version_name", BuildConfig.VERSION_NAME)
          .putInt("app_version_code", BuildConfig.VERSION_CODE)
          .putString("webview_package", webViewInfo.first)
          .putString("webview_version", webViewInfo.second)
          .build()
      crashlytics.setCustomKeys(keys)
      crashlytics.log(
        "external_launch_failed reason=$reason scheme=${safeUri.first} host=${safeUri.second} " +
          "pkg=${targetPackage.orEmpty()} fallback=$fallbackTarget popup=$isPopup"
      )
      crashlytics.recordException(error)
    }
  }

  fun recordWebViewRendererCrash(
    context: Context,
    didCrash: Boolean,
    isPopup: Boolean,
    isForeground: Boolean = false,
    lastUrl: String? = null,
    recoveryStrategy: String = "fallback_error_screen",
    recoveryAttempt: Int = 0,
  ) {
    val webViewInfo = getWebViewPackageInfo()
    val safeUri = sanitizeUri(lastUrl.orEmpty())
    val memoryInfo = readMemorySnapshot(context)
    val error =
      IllegalStateException(
        "WebView renderer process gone (didCrash=$didCrash, isPopup=$isPopup, foreground=$isForeground)"
      )
    Log.e(
      TAG,
      "${error.message.orEmpty()} host=${safeUri.second} availMemMb=${memoryInfo.availMemMb} " +
        "lowMem=${memoryInfo.lowMemory} strategy=$recoveryStrategy attempt=$recoveryAttempt",
    )

    withCrashlytics(context) { crashlytics ->
      val keys =
        CustomKeysAndValues.Builder()
          .putString("event_source", "webview_renderer_gone")
          .putBoolean("did_crash", didCrash)
          .putBoolean("is_popup_webview", isPopup)
          .putBoolean("is_foreground", isForeground)
          .putString("last_url_scheme", safeUri.first)
          .putString("last_url_host", safeUri.second)
          .putLong("avail_mem_mb", memoryInfo.availMemMb)
          .putBoolean("low_memory", memoryInfo.lowMemory)
          .putInt("memory_class_mb", memoryInfo.memoryClassMb)
          .putString("recovery_strategy", recoveryStrategy)
          .putInt("recovery_attempt", recoveryAttempt)
          .putString("webview_package", webViewInfo.first)
          .putString("webview_version", webViewInfo.second)
          .putInt("android_sdk_int", Build.VERSION.SDK_INT)
          .putString("app_version_name", BuildConfig.VERSION_NAME)
          .putInt("app_version_code", BuildConfig.VERSION_CODE)
          .build()
      crashlytics.setCustomKeys(keys)
      crashlytics.log(
        "webview_renderer_gone didCrash=$didCrash popup=$isPopup fg=$isForeground " +
          "host=${safeUri.second} availMemMb=${memoryInfo.availMemMb} lowMem=${memoryInfo.lowMemory} " +
          "strategy=$recoveryStrategy attempt=$recoveryAttempt"
      )
      crashlytics.recordException(error)
    }
  }

  private data class MemorySnapshot(
    val availMemMb: Long,
    val lowMemory: Boolean,
    val memoryClassMb: Int,
  )

  private fun readMemorySnapshot(context: Context): MemorySnapshot {
    return runCatching {
      val am =
        context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE)
          as? android.app.ActivityManager
      if (am == null) {
        MemorySnapshot(availMemMb = -1L, lowMemory = false, memoryClassMb = -1)
      } else {
        val info = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        MemorySnapshot(
          availMemMb = info.availMem / (1024L * 1024L),
          lowMemory = info.lowMemory,
          memoryClassMb = am.memoryClass,
        )
      }
    }.getOrDefault(MemorySnapshot(availMemMb = -1L, lowMemory = false, memoryClassMb = -1))
  }

  fun recordSslError(
    context: Context,
    rawUrl: String?,
    primaryError: Int,
    isPopup: Boolean,
  ) {
    val safeUri = sanitizeUri(rawUrl.orEmpty())
    val error =
      IllegalStateException(
        "WebView SSL error primaryError=$primaryError host=${safeUri.second} popup=$isPopup"
      )
    Log.w(TAG, error.message.orEmpty())

    withCrashlytics(context) { crashlytics ->
      val keys =
        CustomKeysAndValues.Builder()
          .putString("event_source", "webview_ssl_error")
          .putInt("ssl_primary_error", primaryError)
          .putString("ssl_host", safeUri.second)
          .putBoolean("is_popup_webview", isPopup)
          .build()
      crashlytics.setCustomKeys(keys)
      crashlytics.log("webview_ssl_error code=$primaryError host=${safeUri.second} popup=$isPopup")
      crashlytics.recordException(error)
    }
  }

  internal fun sanitizeUri(rawUrl: String): Pair<String, String> {
    if (rawUrl.isBlank()) return "" to ""
    val uri = runCatching { Uri.parse(rawUrl.trim()) }.getOrNull() ?: return "invalid" to ""
    val scheme = uri.scheme?.lowercase().orEmpty().take(32)
    val host = uri.host.orEmpty().take(120)
    return scheme to host
  }

  private fun getWebViewPackageInfo(): Pair<String, String> {
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val pkg = WebView.getCurrentWebViewPackage()
        pkg?.packageName.orEmpty() to pkg?.versionName.orEmpty()
      } else {
        "unknown" to "unknown"
      }
    }.getOrDefault("unknown" to "unknown")
  }

  private inline fun withCrashlytics(
    context: Context,
    block: (FirebaseCrashlytics) -> Unit,
  ) {
    try {
      if (FirebaseApp.getApps(context).isEmpty()) {
        return
      }
      block(FirebaseCrashlytics.getInstance())
    } catch (e: Throwable) {
      Log.w(TAG, "Firebase Crashlytics unavailable", e)
    }
  }
}

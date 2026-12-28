package com.auctionquiz.app.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.WebView
import java.net.URISyntaxException

/**
 * Handles external app links, `intent://` URIs (including KakaoTalk Easy Login),
 * and `S.browser_fallback_url` safely inside Android WebView.
 */
object ExternalUrlHandler {

  private const val TAG = "ExternalUrlHandler"
  private const val EXTRA_BROWSER_FALLBACK_URL = "browser_fallback_url"
  private const val INTENT_SCHEME_PREFIX = "intent:"

  private val BLOCKED_SCHEMES =
    setOf("javascript", "data", "blob", "file", "content", "about", "chrome")

  private val VALID_PACKAGE_REGEX = Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$")

  private val WEBVIEW_TOKEN_REGEX = Regex(";\\s*wv(?=\\s*[);])")
  private val WEBVIEW_VERSION_TOKEN_REGEX = Regex("\\s+Version/\\d+(?:\\.\\d+)+(?=\\s+Chrome/)")

  private const val URI_GRANT_FLAGS_MASK =
    Intent.FLAG_GRANT_READ_URI_PERMISSION or
      Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
      Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
      Intent.FLAG_GRANT_PREFIX_URI_PERMISSION

  /**
   * Returns `true` if the URL was handled (launched externally, redirected to fallback,
   * or blocked for safety), or `false` if WebView should load it normally.
   */
  fun handleUrl(
    context: Context,
    view: WebView?,
    rawUrl: String,
    intentLauncher: (Intent) -> Unit = { intent -> context.startActivity(intent) },
    fallbackLoader: (String) -> Unit = { fallback -> view?.loadUrl(fallback) },
  ): Boolean {
    val url = rawUrl.trim()
    if (url.isEmpty()) return false

    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return true
    val scheme = uri.scheme?.lowercase()

    if (scheme == "http" || scheme == "https") {
      return false
    }

    if (scheme == null || scheme in BLOCKED_SCHEMES) {
      Log.w(TAG, "Blocked unsafe scheme: $scheme")
      return true
    }

    if (url.startsWith(INTENT_SCHEME_PREFIX, ignoreCase = true)) {
      return handleIntentUri(context, url, intentLauncher, fallbackLoader)
    }

    Log.d(TAG, "Launching external scheme: ${safeUriSummary(uri)}")
    return launchExternalViewUri(context, uri, intentLauncher)
  }

  private fun handleIntentUri(
    context: Context,
    url: String,
    intentLauncher: (Intent) -> Unit,
    fallbackLoader: (String) -> Unit,
  ): Boolean {
    val parsedIntent =
      try {
        Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
      } catch (_: URISyntaxException) {
        Log.w(TAG, "Malformed intent URI")
        return true
      }

    // Standard Android/Chrome hardening against Intent Redirection from web content
    parsedIntent.addCategory(Intent.CATEGORY_BROWSABLE)
    parsedIntent.component = null
    parsedIntent.selector = null
    parsedIntent.flags = parsedIntent.flags and URI_GRANT_FLAGS_MASK.inv()
    if (context !is Activity) {
      parsedIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    val targetPackage = parsedIntent.`package`
    val targetAction = parsedIntent.action
    Log.d(
      TAG,
      "Parsed intent: action=$targetAction, package=$targetPackage, data=${safeUriSummary(parsedIntent.data)}",
    )
    if (targetPackage == context.packageName) {
      Log.w(TAG, "Blocked self-targeted intent URI")
      return true
    }

    try {
      intentLauncher(parsedIntent)
      Log.d(TAG, "Launched intent successfully: package=$targetPackage")
      return true
    } catch (_: ActivityNotFoundException) {
      Log.d(TAG, "No activity resolved for intent: package=$targetPackage, trying fallback")
    } catch (_: SecurityException) {
      Log.w(TAG, "SecurityException launching intent: package=$targetPackage, trying fallback")
    }

    val fallbackUrl = parsedIntent.getStringExtra(EXTRA_BROWSER_FALLBACK_URL)?.trim()
    if (isSafeHttpUrl(fallbackUrl)) {
      Log.d(TAG, "Loading browser_fallback_url: ${safeUriSummary(runCatching { Uri.parse(fallbackUrl) }.getOrNull())}")
      fallbackLoader(fallbackUrl!!)
      return true
    }

    if (!targetPackage.isNullOrBlank() && VALID_PACKAGE_REGEX.matches(targetPackage)) {
      val marketUri = Uri.parse("market://details?id=${Uri.encode(targetPackage)}")
      Log.d(TAG, "Opening Play Store fallback for package=$targetPackage")
      launchExternalViewUri(context, marketUri, intentLauncher)
    }

    return true
  }

  private fun launchExternalViewUri(
    context: Context,
    uri: Uri,
    intentLauncher: (Intent) -> Unit,
  ): Boolean {
    val intent =
      Intent(Intent.ACTION_VIEW, uri).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (context !is Activity) {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }
    return try {
      intentLauncher(intent)
      true
    } catch (_: ActivityNotFoundException) {
      Log.d(TAG, "No activity found for external URI: ${safeUriSummary(uri)}")
      true
    } catch (_: SecurityException) {
      Log.w(TAG, "SecurityException for external URI: ${safeUriSummary(uri)}")
      true
    }
  }

  fun isSafeHttpUrl(rawUrl: String?): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    val uri = runCatching { Uri.parse(rawUrl.trim()) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase()
    return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
  }

  /**
   * Removes Android WebView-only markers (`; wv` and `Version/x.y` before `Chrome/`)
   * so OAuth providers treat the WebView as standard mobile Chrome without altering
   * device model strings or spoofing third-party app identifiers.
   */
  fun normalizeWebViewUserAgent(rawUserAgent: String): String {
    if (rawUserAgent.isBlank()) return rawUserAgent
    return rawUserAgent
      .replace(WEBVIEW_TOKEN_REGEX, "")
      .replace(WEBVIEW_VERSION_TOKEN_REGEX, "")
  }

  private fun safeUriSummary(uri: Uri?): String {
    if (uri == null) return "null"
    val scheme = uri.scheme.orEmpty()
    val host = uri.host.orEmpty()
    return if (host.isEmpty()) "$scheme:" else "$scheme://$host"
  }
}

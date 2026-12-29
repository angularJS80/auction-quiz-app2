package com.auctionquiz.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.auctionquiz.app.R
import com.auctionquiz.app.ads.AdMobManager
import com.auctionquiz.app.ads.findActivity
import com.auctionquiz.app.bridge.AdEventListener
import com.auctionquiz.app.bridge.AdMobBridge
import com.auctionquiz.app.bridge.QuizWebBridge
import com.auctionquiz.app.data.DeviceIdentityStore
import com.auctionquiz.app.logging.CrashReporter
import com.auctionquiz.app.network.NetworkMonitor
import com.auctionquiz.app.network.NetworkStatus
import com.auctionquiz.app.notifications.QuizNotificationHelper
import com.auctionquiz.app.ui.screens.JsDialogState
import com.auctionquiz.app.ui.screens.QuizWebViewScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PopupWindowEntry(
  val webView: WebView,
  val currentUrl: MutableState<String>,
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AuctionQuizApp(
  viewModel: AuctionQuizViewModel,
  onExitApp: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val launchTarget by viewModel.launchTarget.collectAsStateWithLifecycle()
  val fcmToken by viewModel.fcmToken.collectAsStateWithLifecycle()
  val pushMessage by viewModel.pushMessage.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current

  var progress by remember { mutableIntStateOf(0) }
  var isLoading by remember { mutableStateOf(true) }
  var hasLoadError by remember { mutableStateOf(false) }
  var jsDialogState by remember { mutableStateOf<JsDialogState?>(null) }
  var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
  var hasRequestedNotificationPermission by rememberSaveable { mutableStateOf(false) }
  var showNotificationPermissionPrompt by rememberSaveable { mutableStateOf(false) }
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var webViewGeneration by remember { mutableIntStateOf(0) }
  var rendererTerminated by remember { mutableStateOf(false) }
  var pendingRendererRecovery by remember { mutableStateOf(false) }
  var lastSafeUrl by remember { mutableStateOf(launchTarget.url) }
  var recentRecoveryTimestamps by remember { mutableStateOf<List<Long>>(emptyList()) }
  val recoveryPolicy = remember { WebViewRecoveryPolicy() }
  val popupWindows = remember { mutableStateListOf<PopupWindowEntry>() }
  val snackbarHostState = remember { SnackbarHostState() }
  val coroutineScope = rememberCoroutineScope()
  var pageLoaded by remember { mutableStateOf(false) }
  var webReady by remember { mutableStateOf(false) }
  var lastDispatchedPushMessageId by remember { mutableStateOf<String?>(null) }
  var lastDispatchedNetworkStatus by remember { mutableStateOf<NetworkStatus?>(null) }

  val identityStore = remember(context) { DeviceIdentityStore(context) }

  var bridgeRef by remember { mutableStateOf<QuizWebBridge?>(null) }

  val showNotice: (String) -> Unit = remember(snackbarHostState, coroutineScope) {
    { message ->
      coroutineScope.launch {
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar(
          message = message,
          duration = SnackbarDuration.Long,
        )
      }
    }
  }

  val handleExternalLaunchFailure: (ExternalLaunchFailure) -> Unit =
    remember(context, showNotice) {
      { failure ->
        CrashReporter.recordExternalLaunchFailure(
          context = context,
          rawUrl = failure.rawUrl,
          targetPackage = failure.targetPackage,
          action = failure.action,
          reason = failure.reason,
          fallbackTarget = failure.fallbackTarget.name.lowercase(),
          isPopup = failure.isPopup,
          throwable = failure.throwable,
        )
        val messageRes =
          when {
            failure.fallbackTarget == ExternalFallbackTarget.NONE ->
              R.string.external_app_launch_failed
            failure.isKakaoTarget &&
              failure.fallbackTarget == ExternalFallbackTarget.EXTERNAL_BROWSER ->
              R.string.kakao_launch_fallback_browser
            failure.isKakaoTarget -> R.string.kakao_launch_fallback_webview
            failure.fallbackTarget == ExternalFallbackTarget.EXTERNAL_BROWSER ->
              R.string.external_app_launch_fallback_browser
            else -> R.string.external_app_launch_fallback_webview
          }
        showNotice(context.getString(messageRes))
      }
    }

  val closePopupEntry: (WebView) -> Unit = remember {
    { target ->
      val index = popupWindows.indexOfFirst { it.webView === target }
      if (index >= 0) {
        popupWindows.removeAt(index)
        runCatching { target.stopLoading() }
        (target.parent as? android.view.ViewGroup)?.removeView(target)
        runCatching { target.removeAllViews() }
        target.post { runCatching { target.destroy() } }
      }
    }
  }

  val closeAllPopups: () -> Unit = remember {
    {
      popupWindows.toList().forEach { entry ->
        runCatching { entry.webView.stopLoading() }
        (entry.webView.parent as? android.view.ViewGroup)?.removeView(entry.webView)
        runCatching { entry.webView.removeAllViews() }
        entry.webView.post { runCatching { entry.webView.destroy() } }
      }
      popupWindows.clear()
    }
  }

  val recreateMainWebView: () -> Unit = {
    pendingRendererRecovery = false
    rendererTerminated = false
    hasLoadError = false
    pageLoaded = false
    webReady = false
    isLoading = true
    progress = 0
    lastDispatchedPushMessageId = null
    lastDispatchedNetworkStatus = null
    bridgeRef?.resetWebAppReady()
    closeAllPopups()
    webViewGeneration += 1
  }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        viewModel.refreshFcmToken()
      }
      webViewRef?.let { bridgeRef?.dispatchPermissionChanged(it, granted) }
    }

  val requestNotificationPermission: () -> Unit = {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      if (QuizNotificationHelper.hasNotificationPermission(context)) {
        webViewRef?.let { bridgeRef?.dispatchPermissionChanged(it, true) }
      } else {
        showNotificationPermissionPrompt = true
      }
    } else {
      webViewRef?.let { bridgeRef?.dispatchPermissionChanged(it, true) }
    }
  }

  val openNotificationSettings: () -> Unit = {
    val intent =
      Intent().apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          action = Settings.ACTION_APP_NOTIFICATION_SETTINGS
          putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
          action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
          data = Uri.fromParts("package", context.packageName, null)
        }
      }
    try {
      context.startActivity(intent)
    } catch (_: Exception) {
    }
  }

  val reloadWebApp: () -> Unit = {
    if (rendererTerminated) {
      recentRecoveryTimestamps = emptyList()
      recreateMainWebView()
    } else {
      webViewRef?.let { webView ->
        hasLoadError = false
        webReady = false
        webView.visibility = android.view.View.INVISIBLE
        bridgeRef?.resetWebAppReady()
        webView.clearCache(true)
        webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        webView.reload()
      }
    }
  }

  val adMobManager = remember { AdMobManager() }
  var adMobBridgeRef by remember { mutableStateOf<AdMobBridge?>(null) }

  val adMobBridge =
    remember(context, adMobManager) {
      AdMobBridge(
        adEventListener =
          object : AdEventListener {
            override fun onShowInterstitial(placement: String) {
              val activity = context.findActivity()
              if (activity == null) {
                adMobBridgeRef?.dispatchAdEvent(
                  "interstitial",
                  placement,
                  "failed_to_show",
                  "Host activity unavailable.",
                )
                return
              }
              adMobManager.showInterstitial(activity) { status, error ->
                adMobBridgeRef?.dispatchAdEvent("interstitial", placement, status, error)
              }
            }

            override fun onShowRewarded(placement: String) {
              val activity = context.findActivity()
              if (activity == null) {
                adMobBridgeRef?.dispatchAdEvent(
                  "rewarded",
                  placement,
                  "failed_to_show",
                  "Host activity unavailable.",
                )
                return
              }
              adMobManager.showRewarded(activity) { status, error ->
                adMobBridgeRef?.dispatchAdEvent("rewarded", placement, status, error)
              }
            }
          },
        getWebView = { webViewRef },
      ).also { adMobBridgeRef = it }
    }

  val bridge =
    remember(identityStore) {
      QuizWebBridge(
          context = context,
          identityStore = identityStore,
          onRequestNotificationPermission = requestNotificationPermission,
          onOpenNotificationSettings = openNotificationSettings,
          onExitApp = onExitApp,
          onReloadApp = reloadWebApp,
          onRefreshFcmToken = { viewModel.refreshFcmToken() },
          onSubscribeTopic = { topic ->
            viewModel.subscribeTopic(topic) { success, error ->
              webViewRef?.let { view ->
                bridgeRef?.dispatchTopicResult(view, "subscribe", topic, success, error)
              }
            }
          },
          onUnsubscribeTopic = { topic ->
            viewModel.unsubscribeTopic(topic) { success, error ->
              webViewRef?.let { view ->
                bridgeRef?.dispatchTopicResult(view, "unsubscribe", topic, success, error)
              }
            }
          },
        )
        .also {
          bridgeRef = it
          it.onWebAppReadyCallback = { payloadJson ->
            webReady = true
            webViewRef?.let { view ->
              view.visibility = android.view.View.VISIBLE
              it.dispatchWebAppReadySync(view, payloadJson)
            }
          }
        }
    }

  LaunchedEffect(Unit) {
    try {
      withContext(Dispatchers.IO) {
        CrashReporter.sendBuildVerificationTestOnce(context)
      }
    } catch (e: Throwable) {
      android.util.Log.w("AuctionQuizApp", "Crashlytics verification test skipped", e)
    }
    try {
      adMobManager.initialize(context)
    } catch (e: Throwable) {
      android.util.Log.w("AuctionQuizApp", "AdMob initialization bypassed", e)
    }
    try {
      if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
          !hasRequestedNotificationPermission &&
          !QuizNotificationHelper.hasNotificationPermission(context)
      ) {
        hasRequestedNotificationPermission = true
        requestNotificationPermission()
      }
    } catch (e: Throwable) {
      android.util.Log.w("AuctionQuizApp", "Initial permission check failed", e)
    }
  }

  val fileChooserLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      pendingFileCallback?.onReceiveValue(uris.toTypedArray())
      pendingFileCallback = null
    }

  val webView = remember(webViewGeneration) {
    val initialUrl =
      recoveryPolicy
        .resolveRestoreUrl(lastSafeUrl, launchTarget.url)
        .ifBlank { QuizNotificationHelper.QUIZ_URL }
    WebView(context)
      .apply {
        visibility = android.view.View.INVISIBLE
        settings.apply {
          javaScriptEnabled = true
          domStorageEnabled = true
          databaseEnabled = true
          javaScriptCanOpenWindowsAutomatically = true
          setSupportMultipleWindows(true)
          useWideViewPort = true
          loadWithOverviewMode = true
          setSupportZoom(true)
          builtInZoomControls = true
          displayZoomControls = false
          cacheMode = WebSettings.LOAD_DEFAULT
          mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

        addJavascriptInterface(bridge, QuizWebBridge.JS_INTERFACE_NAME)
        addJavascriptInterface(adMobBridge, AdMobBridge.JS_INTERFACE_NAME)

        webViewClient =
          object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
              if (ExternalUrlHandler.isSafeHttpUrl(url)) {
                lastSafeUrl = url!!.trim()
              }
              val parsed = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
              android.util.Log.d(
                "AuctionQuizWebView",
                "onPageStarted: ${parsed?.scheme.orEmpty()}://${parsed?.host.orEmpty()}",
              )
              bridge.updateCurrentUrl(url)
              adMobBridge.updateCurrentUrl(url)
              pageLoaded = false
              isLoading = true
              hasLoadError = false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
              if (ExternalUrlHandler.isSafeHttpUrl(url)) {
                lastSafeUrl = url!!.trim()
              }
              val parsed = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
              android.util.Log.d(
                "AuctionQuizWebView",
                "onPageFinished: ${parsed?.scheme.orEmpty()}://${parsed?.host.orEmpty()}",
              )
              view?.settings?.cacheMode = WebSettings.LOAD_DEFAULT
              bridge.updateCurrentUrl(url)
              adMobBridge.updateCurrentUrl(url)
              pageLoaded = true
              isLoading = false
              if (view != null) {
                bridge.dispatchDeviceReady(view)
                bridge.injectWebReadyReceiver(view)
                val currentNetwork = NetworkMonitor.getCurrentStatus(context)
                lastDispatchedNetworkStatus = currentNetwork
                bridge.dispatchNetworkStatus(
                  webView = view,
                  status = currentNetwork,
                  reason = "initial",
                )
              }
            }

            override fun onReceivedError(
              view: WebView?,
              request: WebResourceRequest?,
              error: WebResourceError?,
            ) {
              if (request?.isForMainFrame == true) {
                if (error?.errorCode == WebViewClient.ERROR_UNSUPPORTED_SCHEME) {
                  android.util.Log.w(
                    "AuctionQuizWebView",
                    "Ignored unsupported scheme error on ${request.url?.scheme.orEmpty()}:",
                  )
                  isLoading = false
                  return
                }
                android.util.Log.w(
                  "AuctionQuizWebView",
                  "Main frame error code=${error?.errorCode} host=${request.url?.host.orEmpty()}",
                )
                isLoading = false
                hasLoadError = true
              } else if (
                pageLoaded &&
                  view != null &&
                  error != null &&
                  NetworkMonitor.isNetworkErrorCode(error.errorCode)
              ) {
                val currentNetwork = NetworkMonitor.getCurrentStatus(context)
                val isTargetHost =
                  request?.url?.host?.equals(QuizNotificationHelper.QUIZ_HOST, ignoreCase = true) ==
                    true
                if (!currentNetwork.online || isTargetHost) {
                  lastDispatchedNetworkStatus = currentNetwork
                  bridge.dispatchNetworkStatus(
                    webView = view,
                    status = currentNetwork,
                    reason = "web_error",
                    errorCode = error.errorCode,
                    errorDescription = error.description?.toString(),
                    failingUrl = request?.url?.toString(),
                  )
                }
              }
            }

            override fun onReceivedSslError(
              view: WebView?,
              handler: SslErrorHandler?,
              error: SslError?,
            ) {
              CrashReporter.recordSslError(
                context = context,
                rawUrl = error?.url,
                primaryError = error?.primaryError ?: -1,
                isPopup = false,
              )
              handler?.cancel()
            }

            override fun onRenderProcessGone(
              view: WebView?,
              detail: RenderProcessGoneDetail?,
            ): Boolean {
              if (view !== webViewRef || rendererTerminated) {
                return true
              }
              val isForeground =
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
              val decision =
                recoveryPolicy.decide(
                  isForeground = isForeground,
                  nowMs = SystemClock.elapsedRealtime(),
                  recentRecoveryTimestampsMs = recentRecoveryTimestamps,
                )
              recentRecoveryTimestamps = decision.updatedTimestampsMs
              CrashReporter.recordWebViewRendererCrash(
                context = context,
                didCrash = detail?.didCrash() == true,
                isPopup = false,
                isForeground = isForeground,
                lastUrl = lastSafeUrl,
                recoveryStrategy = decision.strategy.analyticsKey,
                recoveryAttempt = decision.attemptInWindow,
              )
              closeAllPopups()
              rendererTerminated = true
              pageLoaded = false
              isLoading = false
              when (decision.strategy) {
                RendererRecoveryStrategy.IMMEDIATE_RECREATE -> {
                  recreateMainWebView()
                }
                RendererRecoveryStrategy.DEFERRED_ON_RESUME -> {
                  pendingRendererRecovery = true
                }
                RendererRecoveryStrategy.FALLBACK_ERROR_SCREEN -> {
                  pendingRendererRecovery = false
                  hasLoadError = true
                }
              }
              return true
            }

            override fun shouldOverrideUrlLoading(
              view: WebView?,
              request: WebResourceRequest?,
            ): Boolean {
              val uri = request?.url ?: return false
              android.util.Log.d(
                "AuctionQuizWebView",
                "shouldOverrideUrlLoading: ${uri.scheme.orEmpty()}://${uri.host.orEmpty()}",
              )
              return ExternalUrlHandler.handleUrl(
                context = context,
                view = view,
                rawUrl = uri.toString(),
                isPopup = false,
                onFailure = handleExternalLaunchFailure,
              )
            }
          }

        webChromeClient =
          object : WebChromeClient() {
            override fun onCreateWindow(
              view: WebView?,
              isDialog: Boolean,
              isUserGesture: Boolean,
              resultMsg: android.os.Message?,
            ): Boolean {
              val parent = view ?: return false
              val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
              val entry =
                createPopupWindowEntry(
                  context = parent.context,
                  onClose = closePopupEntry,
                  onOpenNestedPopup = { nested -> popupWindows.add(nested) },
                  onExternalLaunchFailure = handleExternalLaunchFailure,
                  isAppForeground = {
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                  },
                )
              popupWindows.add(entry)
              transport.webView = entry.webView
              resultMsg.sendToTarget()
              return true
            }

            override fun onCloseWindow(window: WebView?) {
              if (window != null) {
                closePopupEntry(window)
              }
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
              progress = newProgress
              if (newProgress >= 100) {
                isLoading = false
              }
            }

            override fun onJsAlert(
              view: WebView?,
              url: String?,
              message: String?,
              result: JsResult?,
            ): Boolean {
              if (result != null) {
                jsDialogState = JsDialogState(message.orEmpty(), isConfirm = false, result = result)
                return true
              }
              return super.onJsAlert(view, url, message, result)
            }

            override fun onJsConfirm(
              view: WebView?,
              url: String?,
              message: String?,
              result: JsResult?,
            ): Boolean {
              if (result != null) {
                jsDialogState = JsDialogState(message.orEmpty(), isConfirm = true, result = result)
                return true
              }
              return super.onJsConfirm(view, url, message, result)
            }

            override fun onShowFileChooser(
              webView: WebView?,
              filePathCallback: ValueCallback<Array<Uri>>?,
              fileChooserParams: FileChooserParams?,
            ): Boolean {
              pendingFileCallback?.onReceiveValue(null)
              pendingFileCallback = filePathCallback
              val mimeTypes =
                fileChooserParams?.acceptTypes?.filter { it.isNotBlank() }?.toTypedArray()
                  ?: arrayOf("*/*")
              return try {
                fileChooserLauncher.launch(if (mimeTypes.isEmpty()) arrayOf("*/*") else mimeTypes)
                true
              } catch (_: Exception) {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = null
                false
              }
            }
          }

        bridge.updateCurrentUrl(initialUrl)
        loadUrl(initialUrl)
      }
      .also { webViewRef = it }
  }

  DisposableEffect(webView) {
    onDispose {
      runCatching { webView.stopLoading() }
      runCatching { webView.removeJavascriptInterface(QuizWebBridge.JS_INTERFACE_NAME) }
      runCatching { webView.removeJavascriptInterface(AdMobBridge.JS_INTERFACE_NAME) }
      (webView.parent as? android.view.ViewGroup)?.removeView(webView)
      runCatching { webView.destroy() }
      if (webViewRef === webView) {
        webViewRef = null
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      pendingFileCallback?.onReceiveValue(null)
      pendingFileCallback = null
      closeAllPopups()
    }
  }

  var lastLoadedRequestId by remember { mutableIntStateOf(launchTarget.requestId) }

  LaunchedEffect(launchTarget.requestId, webView) {
    if (launchTarget.requestId != lastLoadedRequestId) {
      lastLoadedRequestId = launchTarget.requestId
      if (ExternalUrlHandler.isSafeHttpUrl(launchTarget.url)) {
        lastSafeUrl = launchTarget.url
      }
      if (rendererTerminated) {
        recreateMainWebView()
      } else {
        hasLoadError = false
        webReady = false
        webView.visibility = android.view.View.INVISIBLE
        bridge.resetWebAppReady()
        bridge.updateCurrentUrl(launchTarget.url)
        webView.loadUrl(launchTarget.url)
      }
    }
  }

  // Safety fallback: if onWebAppReady is not called within 6 seconds after page load, reveal WebView
  LaunchedEffect(launchTarget.requestId, pageLoaded, hasLoadError, webView) {
    if (pageLoaded && !webReady && !hasLoadError) {
      kotlinx.coroutines.delay(6000)
      if (!webReady && !hasLoadError) {
        webReady = true
        webView.visibility = android.view.View.VISIBLE
        bridge.dispatchWebAppReadySync(webView, """{"stage":"timeout"}""")
      }
    }
  }

  LaunchedEffect(fcmToken, pageLoaded, webView) {
    val token = fcmToken
    if (pageLoaded && !token.isNullOrBlank()) {
      bridge.dispatchFcmToken(webView, token)
    }
  }

  LaunchedEffect(pushMessage, pageLoaded, webView) {
    val message = pushMessage
    if (pageLoaded && message != null && message.id != lastDispatchedPushMessageId) {
      bridge.dispatchPushMessage(webView, message)
      lastDispatchedPushMessageId = message.id
    }
  }

  val backPressedDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher

  DisposableEffect(backPressedDispatcher, lifecycleOwner) {
    if (backPressedDispatcher == null) {
      onDispose {}
    } else {
      val callback =
        object : OnBackPressedCallback(true) {
          override fun handleOnBackPressed() {
            val topPopup = popupWindows.lastOrNull()?.webView
            if (topPopup != null) {
              if (topPopup.canGoBack()) {
                topPopup.goBack()
              } else {
                closePopupEntry(topPopup)
              }
              return
            }

            val currentWebView = webViewRef
            val fallbackToNative: () -> Unit = {
              val view = webViewRef
              if (!hasLoadError && view != null && view.canGoBack()) {
                view.goBack()
              } else {
                val activity = context.findActivity()
                if (activity == null || (!activity.isFinishing && !activity.isDestroyed)) {
                  isEnabled = false
                  backPressedDispatcher.onBackPressed()
                  isEnabled = true
                }
              }
            }

            if (
              currentWebView != null &&
                !hasLoadError &&
                QuizNotificationHelper.isAllowedQuizOrigin(currentWebView.url)
            ) {
              currentWebView.evaluateJavascript(QuizWebBridge.buildBackPressedScript()) { result ->
                val handledByWeb = result?.trim() == "true"
                if (!handledByWeb) {
                  fallbackToNative()
                }
              }
            } else {
              fallbackToNative()
            }
          }
        }
      backPressedDispatcher.addCallback(lifecycleOwner, callback)
      onDispose { callback.remove() }
    }
  }

  DisposableEffect(context) {
    val stopObservingNetwork =
      NetworkMonitor.observe(context) { newStatus ->
        if (newStatus != lastDispatchedNetworkStatus) {
          lastDispatchedNetworkStatus = newStatus
          val view = webViewRef
          if (pageLoaded && view != null) {
            bridge.dispatchNetworkStatus(
              webView = view,
              status = newStatus,
              reason = "connectivity_changed",
            )
          }
        }
      }
    onDispose { stopObservingNetwork() }
  }

  DisposableEffect(lifecycleOwner, webView) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> {
          if (pendingRendererRecovery) {
            recreateMainWebView()
            return@LifecycleEventObserver
          }
          if (!rendererTerminated) {
            webView.onResume()
            webView.invalidate()
          }
          popupWindows.lastOrNull()?.webView?.let { popup ->
            popup.onResume()
            popup.invalidate()
          }
          if (pageLoaded && !rendererTerminated) {
            val granted = QuizNotificationHelper.hasNotificationPermission(context)
            bridge.dispatchPermissionChanged(webView, granted)
            val currentNetwork = NetworkMonitor.getCurrentStatus(context)
            if (currentNetwork != lastDispatchedNetworkStatus) {
              lastDispatchedNetworkStatus = currentNetwork
              bridge.dispatchNetworkStatus(
                webView = webView,
                status = currentNetwork,
                reason = "connectivity_changed",
              )
            }
          }
        }
        Lifecycle.Event.ON_PAUSE -> {
          popupWindows.lastOrNull()?.webView?.onPause()
          if (!rendererTerminated) {
            webView.onPause()
          }
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  QuizWebViewScreen(
    webView = webView,
    progress = progress,
    isLoading = isLoading,
    webReady = webReady,
    hasLoadError = hasLoadError,
    jsDialogState = jsDialogState,
    showNotificationPermissionPrompt = showNotificationPermissionPrompt,
    onClearErrorAndReload = {
      if (rendererTerminated || pendingRendererRecovery) {
        recentRecoveryTimestamps = emptyList()
        recreateMainWebView()
      } else {
        hasLoadError = false
        webReady = false
        webView.visibility = android.view.View.INVISIBLE
        bridge.resetWebAppReady()
        if (webView.url.isNullOrBlank()) {
          bridge.updateCurrentUrl(QuizNotificationHelper.QUIZ_URL)
          webView.loadUrl(QuizNotificationHelper.QUIZ_URL)
        } else {
          webView.reload()
        }
      }
    },
    onDismissJsDialog = { jsDialogState = null },
    onConfirmNotificationPermission = {
      showNotificationPermissionPrompt = false
      permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    },
    onDismissNotificationPermission = {
      showNotificationPermissionPrompt = false
      webViewRef?.let { bridgeRef?.dispatchPermissionChanged(it, false) }
    },
    popupWebView = popupWindows.lastOrNull()?.webView,
    popupUrl = popupWindows.lastOrNull()?.currentUrl?.value.orEmpty(),
    onClosePopup = {
      popupWindows.lastOrNull()?.webView?.let(closePopupEntry)
    },
    onOpenPopupInBrowser = {
      val currentUrl = popupWindows.lastOrNull()?.currentUrl?.value.orEmpty()
      if (currentUrl.isNotBlank()) {
        val opened = ExternalUrlHandler.openInExternalBrowser(context, currentUrl)
        if (!opened) {
          CrashReporter.recordExternalLaunchFailure(
            context = context,
            rawUrl = currentUrl,
            targetPackage = null,
            action = Intent.ACTION_VIEW,
            reason = "manual_external_browser_failed",
            fallbackTarget = ExternalFallbackTarget.NONE.name.lowercase(),
            isPopup = true,
          )
          showNotice(context.getString(R.string.external_browser_open_failed))
        }
      }
    },
    snackbarHostState = snackbarHostState,
    modifier = modifier.fillMaxSize(),
  )
}

@SuppressLint("SetJavaScriptEnabled")
private fun createPopupWindowEntry(
  context: android.content.Context,
  onClose: (WebView) -> Unit,
  onOpenNestedPopup: (PopupWindowEntry) -> Unit,
  onExternalLaunchFailure: (ExternalLaunchFailure) -> Unit,
  isAppForeground: () -> Boolean,
): PopupWindowEntry {
  val currentUrlState = mutableStateOf("")
  val popupWebView =
    WebView(context).apply {
      settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        javaScriptCanOpenWindowsAutomatically = true
        setSupportMultipleWindows(true)
        useWideViewPort = true
        loadWithOverviewMode = true
        cacheMode = WebSettings.LOAD_DEFAULT
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
      }
      CookieManager.getInstance().setAcceptCookie(true)
      CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

      webViewClient =
        object : WebViewClient() {
          override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
          ): Boolean {
            val uri = request?.url ?: return false
            android.util.Log.d(
              "AuctionQuizWebView",
              "popup shouldOverrideUrlLoading: ${uri.scheme.orEmpty()}://${uri.host.orEmpty()}",
            )
            val handled =
              ExternalUrlHandler.handleUrl(
                context = context,
                view = view,
                rawUrl = uri.toString(),
                isPopup = true,
                onFailure = onExternalLaunchFailure,
              )
            if (!handled) {
              currentUrlState.value = uri.toString()
            }
            return handled
          }

          override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            if (!url.isNullOrBlank()) {
              currentUrlState.value = url
            }
            val parsed = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
            android.util.Log.d(
              "AuctionQuizWebView",
              "popup onPageStarted: ${parsed?.scheme.orEmpty()}://${parsed?.host.orEmpty()}",
            )
          }

          override fun onPageFinished(view: WebView?, url: String?) {
            if (!url.isNullOrBlank()) {
              currentUrlState.value = url
            }
            val parsed = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
            android.util.Log.d(
              "AuctionQuizWebView",
              "popup onPageFinished: ${parsed?.scheme.orEmpty()}://${parsed?.host.orEmpty()}",
            )
          }

          override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            if (!url.isNullOrBlank()) {
              currentUrlState.value = url
            }
          }

          override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
          ) {
            if (request?.isForMainFrame == true && error?.errorCode == WebViewClient.ERROR_UNSUPPORTED_SCHEME) {
              android.util.Log.w(
                "AuctionQuizWebView",
                "popup ignored unsupported scheme error on ${request.url?.scheme.orEmpty()}:",
              )
            }
          }

          override fun onReceivedSslError(
            view: WebView?,
            handler: SslErrorHandler?,
            error: SslError?,
          ) {
            CrashReporter.recordSslError(
              context = context,
              rawUrl = error?.url,
              primaryError = error?.primaryError ?: -1,
              isPopup = true,
            )
            handler?.cancel()
          }

          override fun onRenderProcessGone(
            view: WebView?,
            detail: RenderProcessGoneDetail?,
          ): Boolean {
            CrashReporter.recordWebViewRendererCrash(
              context = context,
              didCrash = detail?.didCrash() == true,
              isPopup = true,
              isForeground = isAppForeground(),
              lastUrl = currentUrlState.value,
              recoveryStrategy = "close_popup",
              recoveryAttempt = 0,
            )
            if (view != null) {
              onClose(view)
            }
            return true
          }
        }

      webChromeClient =
        object : WebChromeClient() {
          override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: android.os.Message?,
          ): Boolean {
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val nested =
              createPopupWindowEntry(
                context = context,
                onClose = onClose,
                onOpenNestedPopup = onOpenNestedPopup,
                onExternalLaunchFailure = onExternalLaunchFailure,
                isAppForeground = isAppForeground,
              )
            onOpenNestedPopup(nested)
            transport.webView = nested.webView
            resultMsg.sendToTarget()
            return true
          }

          override fun onCloseWindow(window: WebView?) {
            if (window != null) {
              onClose(window)
            }
          }
        }
    }
  return PopupWindowEntry(webView = popupWebView, currentUrl = currentUrlState)
}

package com.auctionquiz.app.ui

import com.auctionquiz.app.BuildConfig

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.provider.Settings
import android.view.ViewGroup
import android.view.ViewTreeObserver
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
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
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
import androidx.lifecycle.repeatOnLifecycle
import com.auctionquiz.app.R
import com.auctionquiz.app.ads.AdMobManager
import com.auctionquiz.app.ads.findActivity
import com.auctionquiz.app.billing.BillingActionListener
import com.auctionquiz.app.billing.PlayBillingBridge
import com.auctionquiz.app.billing.PlayBillingManager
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
import com.google.android.gms.ads.AdView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PopupWindowEntry(
  val webView: WebView,
  val currentUrl: MutableState<String>,
)

private data class BannerSlotState(
  val adView: AdView? = null,
  val loaded: Boolean = false,
  val placement: String = "default",
  val requestId: Int = 0,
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
  val popupWindows = remember { mutableStateListOf<PopupWindowEntry>() }
  val snackbarHostState = remember { SnackbarHostState() }
  val coroutineScope = rememberCoroutineScope()
  var pageLoaded by remember { mutableStateOf(false) }
  var webReady by remember { mutableStateOf(false) }
  var lastDispatchedPushMessageId by remember { mutableStateOf<String?>(null) }
  var lastDispatchedNetworkStatus by remember { mutableStateOf<NetworkStatus?>(null) }
  var lastDispatchedPermissionSignature by remember { mutableStateOf<String?>(null) }
  var lastKnownPermissionGranted by remember { mutableStateOf<Boolean?>(null) }

  val identityStore = remember(context) { DeviceIdentityStore(context) }

  var bridgeRef by remember { mutableStateOf<QuizWebBridge?>(null) }

  val syncNotificationStateToWeb: (Boolean) -> Unit = { forceDispatch ->
    val currentGranted = QuizNotificationHelper.hasNotificationPermission(context)
    val currentSignature = QuizNotificationHelper.buildPermissionChangeSignature(context)
    if (currentGranted && lastKnownPermissionGranted == false) {
      viewModel.refreshFcmToken()
      viewModel.syncNotificationChannels()
    }
    lastKnownPermissionGranted = currentGranted
    val view = webViewRef
    val currentBridge = bridgeRef
    if (
      pageLoaded &&
        view != null &&
        currentBridge != null &&
        (forceDispatch || currentSignature != lastDispatchedPermissionSignature)
    ) {
      lastDispatchedPermissionSignature = currentSignature
      currentBridge.dispatchPermissionChanged(view, currentGranted)
    }
  }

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
        target.stopLoading()
        (target.parent as? android.view.ViewGroup)?.removeView(target)
        target.removeAllViews()
        target.post { target.destroy() }
      }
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

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        viewModel.refreshFcmToken()
      } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val activity = context.findActivity()
        val permanentlyDenied =
          activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(
              activity,
              Manifest.permission.POST_NOTIFICATIONS,
            )
        if (permanentlyDenied) {
          coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result =
              snackbarHostState.showSnackbar(
                message = context.getString(R.string.notification_permission_settings_notice),
                actionLabel = context.getString(R.string.notification_permission_open_settings),
                duration = SnackbarDuration.Long,
              )
            if (result == SnackbarResult.ActionPerformed) {
              openNotificationSettings()
            }
          }
        }
      }
      syncNotificationStateToWeb(true)
    }

  val requestNotificationPermission: () -> Unit = {
    val promptConfig = runCatching<String> { BuildConfig.NOTIFICATION_PERMISSION_PROMPT }.getOrDefault("true")
    val promptAllowed = QuizNotificationHelper.isNotificationPermissionPromptEnabled(promptConfig)
    if (!promptAllowed) {
      syncNotificationStateToWeb(true)
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      if (QuizNotificationHelper.hasNotificationPermission(context)) {
        syncNotificationStateToWeb(true)
      } else {
        showNotificationPermissionPrompt = true
      }
    } else {
      syncNotificationStateToWeb(true)
    }
  }

  val reloadWebApp: () -> Unit = {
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

  val adMobManager = remember { AdMobManager() }
  var adMobBridgeRef by remember { mutableStateOf<AdMobBridge?>(null) }
  var topBanner by remember { mutableStateOf(BannerSlotState()) }
  var bottomBanner by remember { mutableStateOf(BannerSlotState()) }
  var availableWidthDp by remember { mutableIntStateOf(360) }

  val hideBannerPosition: (String, Boolean) -> Unit = { rawPosition, emitEvent ->
    val position = AdMobBridge.normalizePosition(rawPosition)
    val currentSlot = if (position == AdMobBridge.POSITION_BOTTOM) bottomBanner else topBanner
    val hadBanner = currentSlot.adView != null || currentSlot.loaded
    currentSlot.adView?.destroy()
    val nextSlot = BannerSlotState(requestId = currentSlot.requestId + 1)
    if (position == AdMobBridge.POSITION_BOTTOM) {
      bottomBanner = nextSlot
    } else {
      topBanner = nextSlot
    }
    adMobBridgeRef?.updateBannerVisible(position, false)
    if (emitEvent && hadBanner) {
      adMobBridgeRef?.dispatchAdEvent("banner", currentSlot.placement, "hidden", null, position)
    }
  }

  val hideBannersInternal: (String?, Boolean) -> Unit = { targetPosition, emitEvent ->
    when (targetPosition) {
      AdMobBridge.POSITION_TOP -> hideBannerPosition(AdMobBridge.POSITION_TOP, emitEvent)
      AdMobBridge.POSITION_BOTTOM -> hideBannerPosition(AdMobBridge.POSITION_BOTTOM, emitEvent)
      else -> {
        hideBannerPosition(AdMobBridge.POSITION_TOP, emitEvent)
        hideBannerPosition(AdMobBridge.POSITION_BOTTOM, emitEvent)
      }
    }
  }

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

            override fun onShowBanner(position: String, placement: String) {
              val normalizedPosition = AdMobBridge.normalizePosition(position)
              val hostContext = context.findActivity() ?: context
              val previousSlot =
                if (normalizedPosition == AdMobBridge.POSITION_BOTTOM) bottomBanner else topBanner
              previousSlot.adView?.destroy()
              val nextRequestId = previousSlot.requestId + 1
              val pendingSlot =
                BannerSlotState(
                  adView = null,
                  loaded = false,
                  placement = placement,
                  requestId = nextRequestId,
                )
              if (normalizedPosition == AdMobBridge.POSITION_BOTTOM) {
                bottomBanner = pendingSlot
              } else {
                topBanner = pendingSlot
              }
              adMobBridgeRef?.updateBannerVisible(normalizedPosition, false)

              val created =
                adMobManager.createBannerAdView(
                  context = hostContext,
                  adWidthDp = availableWidthDp,
                ) { status, error ->
                  val activeSlot =
                    if (normalizedPosition == AdMobBridge.POSITION_BOTTOM) bottomBanner else topBanner
                  if (activeSlot.requestId != nextRequestId) return@createBannerAdView

                  if (status == "failed_to_load") {
                    activeSlot.adView?.destroy()
                    val cleared = BannerSlotState(requestId = nextRequestId)
                    if (normalizedPosition == AdMobBridge.POSITION_BOTTOM) {
                      bottomBanner = cleared
                    } else {
                      topBanner = cleared
                    }
                    adMobBridgeRef?.updateBannerVisible(normalizedPosition, false)
                    adMobBridgeRef?.dispatchAdEvent(
                      eventType = "banner",
                      placement = placement,
                      status = status,
                      error = error,
                      position = normalizedPosition,
                    )
                  } else {
                    if (status == "loaded") {
                      val loadedSlot = activeSlot.copy(loaded = true)
                      if (normalizedPosition == AdMobBridge.POSITION_BOTTOM) {
                        bottomBanner = loadedSlot
                      } else {
                        topBanner = loadedSlot
                      }
                      adMobBridgeRef?.updateBannerVisible(normalizedPosition, true)
                    }
                    adMobBridgeRef?.dispatchAdEvent(
                      eventType = "banner",
                      placement = placement,
                      status = status,
                      error = error,
                      position = normalizedPosition,
                    )
                    if (status == "loaded") {
                      adMobBridgeRef?.dispatchAdEvent(
                        eventType = "banner",
                        placement = placement,
                        status = "shown",
                        error = null,
                        position = normalizedPosition,
                      )
                    }
                  }
                }

              val latestSlot =
                if (normalizedPosition == AdMobBridge.POSITION_BOTTOM) bottomBanner else topBanner
              if (latestSlot.requestId != nextRequestId) {
                created?.destroy()
                return
              }
              if (created != null) {
                val attached = latestSlot.copy(adView = created)
                if (normalizedPosition == AdMobBridge.POSITION_BOTTOM) {
                  bottomBanner = attached
                } else {
                  topBanner = attached
                }
              }
            }

            override fun onHideBanner(position: String?) {
              hideBannersInternal(position, true)
            }
          },
        getWebView = { webViewRef },
      ).also { adMobBridgeRef = it }
    }

  var playBillingBridgeRef by remember { mutableStateOf<PlayBillingBridge?>(null) }
  var hasDispatchedStartupPurchasesSync by remember { mutableStateOf(false) }

  val triggerStartupPurchasesSync: (PlayBillingManager) -> Unit = { manager ->
    if (!hasDispatchedStartupPurchasesSync && pageLoaded && manager.isReady()) {
      hasDispatchedStartupPurchasesSync = true
      manager.queryPurchases { success, purchases, error ->
        if (!success) {
          hasDispatchedStartupPurchasesSync = false
        }
        playBillingBridgeRef?.dispatchPurchasesList(
          success = success,
          purchases = purchases,
          error = error,
          reason = "startup_sync",
        )
      }
    }
  }

  lateinit var billingManagerRef: PlayBillingManager
  val billingManager =
    remember(context) {
      PlayBillingManager(
        context = context,
        onBillingReadyChanged = { isReady ->
          playBillingBridgeRef?.dispatchBillingReady(isReady)
          if (isReady) {
            triggerStartupPurchasesSync(billingManagerRef)
          }
        },
        onPurchaseEvent = { status, purchase, error ->
          playBillingBridgeRef?.dispatchPurchaseResult(status, purchase, error)
        },
        onPurchaseFinalized = { finalResult ->
          playBillingBridgeRef?.dispatchPurchaseFinalization(finalResult)
        },
        onAlreadyOwnedFinalized = { productId, responseCode, matchedPurchase, querySuccess, purchases, finalResult, error ->
          playBillingBridgeRef?.dispatchPurchasesList(
            success = querySuccess,
            purchases = purchases,
            error = if (querySuccess) null else error,
            reason = "item_already_owned",
            productId = productId,
            responseCode = responseCode,
          )
          if (finalResult != null) {
            playBillingBridgeRef?.dispatchPurchaseFinalization(
              finalization = finalResult,
              responseCode = responseCode,
              purchases = purchases,
              productId = productId,
            )
          } else {
            playBillingBridgeRef?.dispatchPurchaseResult(
              status = "already_owned",
              purchase = matchedPurchase,
              error = error,
              responseCode = responseCode,
              reason = "item_already_owned",
              purchases = purchases,
              productId = productId,
            )
          }
        },
      ).also { billingManagerRef = it }
    }

  val billingBridge =
    remember(context, billingManager) {
      PlayBillingBridge(
        billingManager = billingManager,
        billingActionListener =
          object : BillingActionListener {
            override fun onLaunchPurchase(
              productId: String,
              productType: String?,
              purchaseOptionId: String?,
              offerToken: String?,
              obfuscatedAccountId: String?,
            ) {
              val activity = context.findActivity()
              if (activity == null) {
                playBillingBridgeRef?.dispatchPurchaseResult(
                  "failed",
                  null,
                  "Host activity unavailable.",
                )
                return
              }
              billingManager.launchBillingFlow(
                activity = activity,
                productId = productId,
                productType = productType,
                purchaseOptionId = purchaseOptionId,
                offerToken = offerToken,
                obfuscatedAccountId = obfuscatedAccountId,
              ) { status, error ->
                if (status == "failed") {
                  playBillingBridgeRef?.dispatchPurchaseResult(status, null, error)
                }
              }
            }

            override fun onQueryProductDetails(
              customInappIds: List<String>?,
              customSubsIds: List<String>?,
            ) {
              billingManager.queryProductDetails(
                customInappIds = customInappIds,
                customSubsIds = customSubsIds,
              ) { success, products, error ->
                playBillingBridgeRef?.dispatchProductDetails(success, products, error)
              }
            }

            override fun onConsumePurchase(
              purchaseToken: String,
              productId: String?,
              accessToken: String?,
            ) {
              billingManager.consumePurchaseWithBackend(
                purchaseToken = purchaseToken,
                productId = productId,
                overrideAccessToken = accessToken,
              ) { success, consumed, backendSynced, requiresAccessToken, httpStatus, response, error ->
                playBillingBridgeRef?.dispatchConsumeResult(
                  success = success,
                  purchaseToken = purchaseToken,
                  error = error,
                  consumed = consumed,
                  backendSynced = backendSynced,
                  requiresAccessToken = requiresAccessToken,
                  httpStatus = httpStatus,
                  response = response,
                )
              }
            }

            override fun onAcknowledgePurchase(
              purchaseToken: String,
              productId: String?,
              productType: String?,
              accessToken: String?,
            ) {
              billingManager.acknowledgePurchaseWithBackend(
                purchaseToken = purchaseToken,
                productId = productId,
                productType = productType,
                overrideAccessToken = accessToken,
              ) { success, acknowledged, backendSynced, requiresAccessToken, httpStatus, response, error ->
                playBillingBridgeRef?.dispatchAcknowledgeResult(
                  success = success,
                  purchaseToken = purchaseToken,
                  error = error,
                  acknowledged = acknowledged,
                  backendSynced = backendSynced,
                  requiresAccessToken = requiresAccessToken,
                  httpStatus = httpStatus,
                  response = response,
                )
              }
            }

            override fun onFinalizePurchase(
              purchaseToken: String,
              productId: String?,
              productType: String?,
              orderId: String?,
              reason: String?,
              accessToken: String?,
            ) {
              billingManager.finalizePurchaseByToken(
                purchaseToken = purchaseToken,
                productId = productId,
                productType = productType,
                orderId = orderId,
                reason = reason,
                overrideAccessToken = accessToken,
              ) { finalResult ->
                playBillingBridgeRef?.dispatchPurchaseFinalization(finalResult)
              }
            }

            override fun onQueryPurchases() {
              billingManager.queryPurchases { success, purchases, error ->
                playBillingBridgeRef?.dispatchPurchasesList(success, purchases, error)
              }
            }

            override fun onOpenPlayStoreDeepLink(target: String, productId: String?): Boolean {
              val result =
                ExternalUrlHandler.openPlayStoreDeepLinkTarget(
                  context = context,
                  target = target,
                  productId = productId,
                )
              playBillingBridgeRef?.dispatchDeepLinkResult(
                success = result.opened,
                target = target,
                url = result.url,
                productId = productId,
                openedInPlayStoreApp = result.openedInPlayStoreApp,
                error = result.error,
              )
              return result.opened
            }
          },
        getWebView = { webViewRef },
        appContext = context,
      ).also { playBillingBridgeRef = it }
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
              syncNotificationStateToWeb(false)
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
      billingManager.initialize()
    } catch (e: Throwable) {
      android.util.Log.w("AuctionQuizApp", "Billing initialization bypassed", e)
    }
    try {
      val promptEnabled =
        runCatching {
          QuizNotificationHelper.isNotificationPermissionPromptEnabled(
            BuildConfig.NOTIFICATION_PERMISSION_PROMPT
          )
        }.getOrDefault(true)
      if (
        promptEnabled &&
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

  val webView = remember {
    WebView(context)
      .apply {
        layoutParams =
          ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
          )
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
        addJavascriptInterface(billingBridge, PlayBillingBridge.JS_INTERFACE_NAME)

        webViewClient =
          object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
              val parsed = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
              android.util.Log.d(
                "AuctionQuizWebView",
                "onPageStarted: ${parsed?.scheme.orEmpty()}://${parsed?.host.orEmpty()}",
              )
              bridge.updateCurrentUrl(url)
              adMobBridge.updateCurrentUrl(url)
              billingBridge.updateCurrentUrl(url)
              hasDispatchedStartupPurchasesSync = false
              pageLoaded = false
              isLoading = true
              hasLoadError = false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
              val parsed = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
              android.util.Log.d(
                "AuctionQuizWebView",
                "onPageFinished: ${parsed?.scheme.orEmpty()}://${parsed?.host.orEmpty()}",
              )
              view?.settings?.cacheMode = WebSettings.LOAD_DEFAULT
              bridge.updateCurrentUrl(url)
              adMobBridge.updateCurrentUrl(url)
              billingBridge.updateCurrentUrl(url)
              pageLoaded = true
              isLoading = false
              if (view != null) {
                lastKnownPermissionGranted =
                  QuizNotificationHelper.hasNotificationPermission(context)
                lastDispatchedPermissionSignature =
                  QuizNotificationHelper.buildPermissionChangeSignature(context)
                bridge.dispatchDeviceReady(view)
                bridge.injectWebReadyReceiver(view)
                val currentNetwork = NetworkMonitor.getCurrentStatus(context)
                lastDispatchedNetworkStatus = currentNetwork
                bridge.dispatchNetworkStatus(
                  webView = view,
                  status = currentNetwork,
                  reason = "initial",
                )
                if (billingManager.isReady()) {
                  billingBridge.dispatchBillingReady(true)
                  triggerStartupPurchasesSync(billingManager)
                }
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
              CrashReporter.recordWebViewRendererCrash(
                context = context,
                didCrash = detail?.didCrash() == true,
                isPopup = false,
              )
              isLoading = false
              hasLoadError = true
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

        bridge.updateCurrentUrl(launchTarget.url)
        loadUrl(launchTarget.url)
      }
      .also { webViewRef = it }
  }

  DisposableEffect(Unit) {
    onDispose {
      hideBannersInternal(null, false)
      billingManager.destroy()
      pendingFileCallback?.onReceiveValue(null)
      pendingFileCallback = null
      popupWindows.toList().forEach { entry ->
        entry.webView.stopLoading()
        entry.webView.removeAllViews()
        entry.webView.destroy()
      }
      popupWindows.clear()
      webView.removeJavascriptInterface(QuizWebBridge.JS_INTERFACE_NAME)
      webView.removeJavascriptInterface(AdMobBridge.JS_INTERFACE_NAME)
      webView.removeJavascriptInterface(PlayBillingBridge.JS_INTERFACE_NAME)
      webView.destroy()
      webViewRef = null
    }
  }

  var lastLoadedRequestId by remember { mutableIntStateOf(launchTarget.requestId) }

  LaunchedEffect(launchTarget.requestId) {
    if (launchTarget.requestId != lastLoadedRequestId) {
      lastLoadedRequestId = launchTarget.requestId
      hasLoadError = false
      webReady = false
      webView.visibility = android.view.View.INVISIBLE
      bridge.resetWebAppReady()
      bridge.updateCurrentUrl(launchTarget.url)
      webView.loadUrl(launchTarget.url)
    }
  }

  // Safety fallback: if onWebAppReady is not called within 6 seconds after page load, reveal WebView
  LaunchedEffect(launchTarget.requestId, pageLoaded, hasLoadError) {
    if (pageLoaded && !webReady && !hasLoadError) {
      kotlinx.coroutines.delay(6000)
      if (!webReady && !hasLoadError) {
        webReady = true
        webView.visibility = android.view.View.VISIBLE
        bridge.dispatchWebAppReadySync(webView, """{"stage":"timeout"}""")
      }
    }
  }

  LaunchedEffect(fcmToken, pageLoaded) {
    val token = fcmToken
    if (pageLoaded && !token.isNullOrBlank()) {
      bridge.dispatchFcmToken(webView, token)
    }
  }

  LaunchedEffect(pushMessage, pageLoaded) {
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

  DisposableEffect(context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
      onDispose {}
    } else {
      val receiver =
        object : BroadcastReceiver() {
          override fun onReceive(ctx: Context?, intent: Intent?) {
            syncNotificationStateToWeb(false)
          }
        }
      val filter =
        IntentFilter().apply {
          addAction(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED)
          addAction(NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED)
        }
      ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
      onDispose {
        runCatching { context.unregisterReceiver(receiver) }
      }
    }
  }

  DisposableEffect(webView) {
    val focusListener =
      ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
        if (hasFocus) {
          syncNotificationStateToWeb(false)
        }
      }
    webView.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
    onDispose {
      if (webView.viewTreeObserver.isAlive) {
        webView.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
      }
    }
  }

  LaunchedEffect(lifecycleOwner) {
    lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
      while (true) {
        delay(1000)
        syncNotificationStateToWeb(false)
      }
    }
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> {
          webView.onResume()
          webView.invalidate()
          topBanner.adView?.resume()
          bottomBanner.adView?.resume()
          popupWindows.lastOrNull()?.webView?.let { popup ->
            popup.onResume()
            popup.invalidate()
          }
          if (pageLoaded) {
            syncNotificationStateToWeb(true)
            if (billingManager.isReady()) {
              billingManager.queryPurchases { success, purchases, _ ->
                if (success && purchases.isNotEmpty()) {
                  playBillingBridgeRef?.dispatchPurchasesList(
                    success = true,
                    purchases = purchases,
                    error = null,
                    reason = "resume_sync",
                  )
                }
              }
            }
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
          topBanner.adView?.pause()
          bottomBanner.adView?.pause()
          popupWindows.lastOrNull()?.webView?.onPause()
          webView.onPause()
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
    },
    onDismissJsDialog = { jsDialogState = null },
    onConfirmNotificationPermission = {
      showNotificationPermissionPrompt = false
      permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    },
    onDismissNotificationPermission = {
      showNotificationPermissionPrompt = false
      syncNotificationStateToWeb(true)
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
    topBannerAdView = topBanner.adView,
    topBannerLoaded = topBanner.loaded,
    bottomBannerAdView = bottomBanner.adView,
    bottomBannerLoaded = bottomBanner.loaded,
    onAvailableWidthDpChanged = { availableWidthDp = it },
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
): PopupWindowEntry {
  val currentUrlState = mutableStateOf("")
  val popupWebView =
    WebView(context).apply {
      layoutParams =
        ViewGroup.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT,
        )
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

package com.example.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.NotificationPreferencesRepository
import com.example.ui.screens.JsDialogState
import com.example.ui.screens.NotificationHubScreen
import com.example.ui.screens.QuizWebViewScreen

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AuctionQuizApp(
  viewModel: AuctionQuizViewModel,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val lifecycleOwner = LocalLifecycleOwner.current

  var progress by remember { mutableIntStateOf(0) }
  var isLoading by remember { mutableStateOf(true) }
  var canGoBack by remember { mutableStateOf(false) }
  var hasLoadError by remember { mutableStateOf(false) }
  var jsDialogState by remember { mutableStateOf<JsDialogState?>(null) }
  var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

  val fileChooserLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      pendingFileCallback?.onReceiveValue(uris.toTypedArray())
      pendingFileCallback = null
    }

  val webView = remember {
    WebView(context).apply {
      settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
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

      webViewClient =
        object : WebViewClient() {
          override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            isLoading = true
            hasLoadError = false
            canGoBack = view?.canGoBack() ?: false
          }

          override fun onPageFinished(view: WebView?, url: String?) {
            isLoading = false
            canGoBack = view?.canGoBack() ?: false
          }

          override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
          ) {
            if (request?.isForMainFrame == true) {
              isLoading = false
              hasLoadError = true
            }
          }

          override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
          ): Boolean {
            val url = request?.url?.toString() ?: return false
            if (url.startsWith("http://") || url.startsWith("https://")) {
              return false
            }
            return try {
              context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
              true
            } catch (_: Exception) {
              true
            }
          }
        }

      webChromeClient =
        object : WebChromeClient() {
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

      loadUrl(NotificationPreferencesRepository.QUIZ_URL)
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      pendingFileCallback?.onReceiveValue(null)
      pendingFileCallback = null
      webView.destroy()
    }
  }

  LaunchedEffect(uiState.reloadSignal) {
    if (uiState.reloadSignal > 0) {
      hasLoadError = false
      webView.loadUrl(NotificationPreferencesRepository.QUIZ_URL)
    }
  }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      viewModel.onPermissionResult(granted)
    }

  val requestNotificationPermission: () -> Unit = {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      viewModel.onPermissionResult(true)
    }
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> {
          webView.onResume()
          viewModel.refreshPermissionState()
        }
        Lifecycle.Event.ON_PAUSE -> {
          webView.onPause()
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(uiState.snackbarMessage) {
    val message = uiState.snackbarMessage
    if (message != null) {
      snackbarHostState.showSnackbar(message)
      viewModel.clearMessage()
    }
  }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val useRail = maxWidth >= 600.dp

    Scaffold(
      contentWindowInsets = WindowInsets(0, 0, 0, 0),
      snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
      bottomBar = {
        if (!useRail) {
          NavigationBar(
            modifier = Modifier.navigationBarsPadding(),
            containerColor = MaterialTheme.colorScheme.surface,
          ) {
            NavigationBarItem(
              selected = uiState.activeDestination == AppDestination.QUIZ,
              onClick = { viewModel.selectDestination(AppDestination.QUIZ) },
              icon = {
                Icon(
                  imageVector =
                    if (uiState.activeDestination == AppDestination.QUIZ) Icons.Filled.Quiz
                    else Icons.Outlined.Quiz,
                  contentDescription = stringResource(R.string.nav_quiz),
                )
              },
              label = { Text(text = stringResource(R.string.nav_quiz)) },
              modifier = Modifier.testTag("nav_quiz_tab"),
            )
            NavigationBarItem(
              selected = uiState.activeDestination == AppDestination.ALERTS,
              onClick = { viewModel.selectDestination(AppDestination.ALERTS) },
              icon = {
                Icon(
                  imageVector =
                    if (uiState.activeDestination == AppDestination.ALERTS)
                      Icons.Filled.Notifications
                    else Icons.Outlined.Notifications,
                  contentDescription = stringResource(R.string.nav_alerts),
                )
              },
              label = { Text(text = stringResource(R.string.nav_alerts)) },
              modifier = Modifier.testTag("nav_alerts_tab"),
            )
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (useRail) {
          NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
            NavigationRailItem(
              selected = uiState.activeDestination == AppDestination.QUIZ,
              onClick = { viewModel.selectDestination(AppDestination.QUIZ) },
              icon = {
                Icon(
                  imageVector =
                    if (uiState.activeDestination == AppDestination.QUIZ) Icons.Filled.Quiz
                    else Icons.Outlined.Quiz,
                  contentDescription = stringResource(R.string.nav_quiz),
                )
              },
              label = { Text(text = stringResource(R.string.nav_quiz)) },
              modifier = Modifier.testTag("rail_quiz_tab"),
            )
            NavigationRailItem(
              selected = uiState.activeDestination == AppDestination.ALERTS,
              onClick = { viewModel.selectDestination(AppDestination.ALERTS) },
              icon = {
                Icon(
                  imageVector =
                    if (uiState.activeDestination == AppDestination.ALERTS)
                      Icons.Filled.Notifications
                    else Icons.Outlined.Notifications,
                  contentDescription = stringResource(R.string.nav_alerts),
                )
              },
              label = { Text(text = stringResource(R.string.nav_alerts)) },
              modifier = Modifier.testTag("rail_alerts_tab"),
            )
          }
        }

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
          when (uiState.activeDestination) {
            AppDestination.QUIZ -> {
              QuizWebViewScreen(
                webView = webView,
                progress = progress,
                isLoading = isLoading,
                canGoBack = canGoBack,
                hasLoadError = hasLoadError,
                jsDialogState = jsDialogState,
                showPermissionBanner =
                  !uiState.hasNotificationPermission &&
                    !uiState.settings.permissionBannerDismissed,
                isDailyAlertActive =
                  uiState.settings.isDailyAlertEnabled && uiState.hasNotificationPermission,
                onClearErrorAndReload = {
                  hasLoadError = false
                  if (webView.url.isNullOrBlank()) {
                    webView.loadUrl(NotificationPreferencesRepository.QUIZ_URL)
                  } else {
                    webView.reload()
                  }
                },
                onDismissJsDialog = { jsDialogState = null },
                onRequestNotificationPermission = requestNotificationPermission,
                onDismissPermissionBanner = { viewModel.dismissPermissionBanner() },
                onOpenAlertsTab = { viewModel.selectDestination(AppDestination.ALERTS) },
                modifier = Modifier.fillMaxSize(),
              )
            }
            AppDestination.ALERTS -> {
              NotificationHubScreen(
                uiState = uiState,
                onToggleDailyAlert = { enabled ->
                  if (enabled && !uiState.hasNotificationPermission) {
                    requestNotificationPermission()
                  }
                  viewModel.setDailyAlertEnabled(enabled)
                },
                onChangeTime = { hour, minute ->
                  if (!uiState.hasNotificationPermission) {
                    requestNotificationPermission()
                  }
                  viewModel.setAlertTime(hour, minute)
                },
                onRequestPermission = requestNotificationPermission,
                onSendTestNotification = {
                  if (!uiState.hasNotificationPermission) {
                    requestNotificationPermission()
                  } else {
                    viewModel.sendTestNotification()
                  }
                },
                onOpenQuiz = { viewModel.selectDestination(AppDestination.QUIZ) },
                modifier = Modifier.fillMaxSize(),
              )
            }
          }
        }
      }
    }
  }
}

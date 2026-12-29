package com.auctionquiz.app.ui.screens

import android.webkit.JsResult
import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.auctionquiz.app.R
import com.auctionquiz.app.ui.components.FlyingHouseBookLoadingBar
import com.google.android.gms.ads.AdView

data class JsDialogState(
  val message: String,
  val isConfirm: Boolean,
  val result: JsResult,
)

@Composable
fun QuizWebViewScreen(
  webView: WebView,
  progress: Int,
  isLoading: Boolean,
  webReady: Boolean,
  hasLoadError: Boolean,
  jsDialogState: JsDialogState?,
  showNotificationPermissionPrompt: Boolean,
  onClearErrorAndReload: () -> Unit,
  onDismissJsDialog: () -> Unit,
  onConfirmNotificationPermission: () -> Unit,
  onDismissNotificationPermission: () -> Unit,
  popupWebView: WebView? = null,
  popupUrl: String = "",
  onClosePopup: () -> Unit = {},
  onOpenPopupInBrowser: () -> Unit = {},
  topBannerAdView: AdView? = null,
  topBannerLoaded: Boolean = false,
  bottomBannerAdView: AdView? = null,
  bottomBannerLoaded: Boolean = false,
  onAvailableWidthDpChanged: (Int) -> Unit = {},
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
  modifier: Modifier = Modifier,
) {
  BoxWithConstraints(
    modifier =
      modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)
        .windowInsetsPadding(WindowInsets.safeDrawing)
  ) {
    val availableWidthDp = maxWidth.value.toInt()
    LaunchedEffect(availableWidthDp) {
      if (availableWidthDp > 0) {
        onAvailableWidthDpChanged(availableWidthDp)
      }
    }

    Column(modifier = Modifier.fillMaxSize()) {
      if (topBannerAdView != null) {
        BannerAdSlot(
          adView = topBannerAdView,
          dividerOnTop = false,
          showDivider = topBannerLoaded,
          containerTag = "admob_top_banner_container",
          adTag = "admob_top_banner_view",
        )
      }
      AndroidView(
        factory = { webView },
        modifier = Modifier.weight(1f).fillMaxWidth().testTag("auction_quiz_webview"),
      )
      if (bottomBannerAdView != null) {
        BannerAdSlot(
          adView = bottomBannerAdView,
          dividerOnTop = true,
          showDivider = bottomBannerLoaded,
          containerTag = "admob_bottom_banner_container",
          adTag = "admob_bottom_banner_view",
        )
      }
    }

    if (popupWebView != null) {
      Column(
        modifier =
          Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .testTag("auth_popup_overlay"),
      ) {
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
          Column(modifier = Modifier.fillMaxWidth()) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
              ) {
                SelectionContainer {
                  Text(
                    text = popupUrl.ifBlank { stringResource(R.string.popup_url_loading) },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier =
                      Modifier.horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("popup_current_url"),
                  )
                }
              }
              Spacer(modifier = Modifier.width(4.dp))
              IconButton(
                onClick = onOpenPopupInBrowser,
                enabled = popupUrl.startsWith("http://") || popupUrl.startsWith("https://"),
                modifier = Modifier.testTag("popup_open_browser_button"),
              ) {
                Icon(
                  imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                  contentDescription = stringResource(R.string.popup_open_in_browser_content_description),
                  modifier = Modifier.size(20.dp),
                )
              }
              IconButton(
                onClick = onClosePopup,
                modifier = Modifier.testTag("popup_close_button"),
              ) {
                Icon(
                  imageVector = Icons.Filled.Close,
                  contentDescription = stringResource(R.string.popup_close_content_description),
                  modifier = Modifier.size(22.dp),
                )
              }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          }
        }
        key(popupWebView) {
          AndroidView(
            factory = {
              (popupWebView.parent as? android.view.ViewGroup)?.removeView(popupWebView)
              popupWebView
            },
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("auth_popup_webview"),
          )
        }
      }
    }

    if (webReady && isLoading && progress in 1..99) {
      LinearProgressIndicator(
        progress = { progress / 100f },
        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(3.dp),
        color = MaterialTheme.colorScheme.secondary,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
      )
    }

    AnimatedVisibility(
      visible = !webReady && !hasLoadError,
      enter = EnterTransition.None,
      exit = fadeOut(animationSpec = tween(durationMillis = 260)),
      modifier = Modifier.fillMaxSize(),
    ) {
      StartupLoadingOverlay(
        progress = progress,
        isHtmlLoading = isLoading && progress in 1..99,
      )
    }

    if (hasLoadError) {
      Box(
        modifier =
          Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
      ) {
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = MaterialTheme.colorScheme.surface,
          tonalElevation = 2.dp,
          modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Box(
              modifier =
                Modifier.size(64.dp)
                  .clip(CircleShape)
                  .background(MaterialTheme.colorScheme.surfaceVariant),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.Outlined.WifiOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(32.dp),
              )
            }
            Text(
              text = stringResource(R.string.offline_title),
              style = MaterialTheme.typography.titleLarge,
              textAlign = TextAlign.Center,
            )
            Text(
              text = stringResource(R.string.offline_description),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
              onClick = onClearErrorAndReload,
              modifier = Modifier.fillMaxWidth().testTag("offline_retry_button"),
            ) {
              Icon(imageVector = Icons.Filled.Refresh, contentDescription = null)
              Spacer(modifier = Modifier.width(8.dp))
              Text(text = stringResource(R.string.offline_retry))
            }
          }
        }
      }
    }

    SnackbarHost(
      hostState = snackbarHostState,
      modifier =
        Modifier.align(Alignment.BottomCenter)
          .padding(horizontal = 16.dp, vertical = 12.dp)
          .testTag("app_snackbar_host"),
    )
  }

  jsDialogState?.let { dialog ->
    AlertDialog(
      onDismissRequest = {
        dialog.result.cancel()
        onDismissJsDialog()
      },
      title = { Text(text = stringResource(R.string.quiz_title)) },
      text = { Text(text = dialog.message) },
      confirmButton = {
        TextButton(
          onClick = {
            dialog.result.confirm()
            onDismissJsDialog()
          }
        ) {
          Text(text = stringResource(android.R.string.ok))
        }
      },
      dismissButton =
        if (dialog.isConfirm) {
          {
            TextButton(
              onClick = {
                dialog.result.cancel()
                onDismissJsDialog()
              }
            ) {
              Text(text = stringResource(R.string.dialog_cancel))
            }
          }
        } else {
          null
        },
    )
  }

  if (showNotificationPermissionPrompt) {
    AlertDialog(
      onDismissRequest = onDismissNotificationPermission,
      title = { Text(text = stringResource(R.string.notification_permission_title)) },
      text = { Text(text = stringResource(R.string.notification_permission_description)) },
      confirmButton = {
        TextButton(onClick = onConfirmNotificationPermission) {
          Text(text = stringResource(R.string.notification_permission_confirm))
        }
      },
      dismissButton = {
        TextButton(onClick = onDismissNotificationPermission) {
          Text(text = stringResource(R.string.notification_permission_dismiss))
        }
      },
    )
  }
}

@Composable
private fun BannerAdSlot(
  adView: AdView,
  dividerOnTop: Boolean,
  showDivider: Boolean,
  containerTag: String,
  adTag: String,
) {
  Surface(
    color = MaterialTheme.colorScheme.surface,
    tonalElevation = if (showDivider) 1.dp else 0.dp,
    modifier = Modifier.fillMaxWidth().testTag(containerTag),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      if (showDivider && dividerOnTop) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      }
      key(adView) {
        AndroidView(
          factory = {
            (adView.parent as? android.view.ViewGroup)?.removeView(adView)
            adView
          },
          modifier = Modifier.fillMaxWidth().wrapContentHeight().testTag(adTag),
        )
      }
      if (showDivider && !dividerOnTop) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      }
    }
  }
}

@Composable
private fun StartupLoadingOverlay(
  progress: Int,
  isHtmlLoading: Boolean,
  modifier: Modifier = Modifier,
) {
  val statusMessageRes =
    if (isHtmlLoading) R.string.loading_status_message else R.string.loading_preparing_message

  Box(
    modifier =
      modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)
        .testTag("startup_loading_overlay"),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
      modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
    ) {
      Text(
        text = stringResource(R.string.app_name),
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
      )

      Text(
        text = stringResource(statusMessageRes),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )

      Spacer(modifier = Modifier.height(4.dp))

      val indicatorModifier =
        Modifier.width(180.dp).height(4.dp).clip(RoundedCornerShape(percent = 50))
      if (isHtmlLoading) {
        LinearProgressIndicator(
          progress = { progress / 100f },
          modifier = indicatorModifier,
          color = MaterialTheme.colorScheme.secondary,
          trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
      } else {
        LinearProgressIndicator(
          modifier = indicatorModifier,
          color = MaterialTheme.colorScheme.secondary,
          trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
      }
    }
  }
}


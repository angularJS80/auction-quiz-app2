package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.webkit.JsResult
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.NotificationPreferencesRepository
import com.example.ui.theme.AuctionGoldBright

data class JsDialogState(
  val message: String,
  val isConfirm: Boolean,
  val result: JsResult,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuizWebViewScreen(
  webView: WebView,
  progress: Int,
  isLoading: Boolean,
  canGoBack: Boolean,
  hasLoadError: Boolean,
  jsDialogState: JsDialogState?,
  showPermissionBanner: Boolean,
  isDailyAlertActive: Boolean,
  onClearErrorAndReload: () -> Unit,
  onDismissJsDialog: () -> Unit,
  onRequestNotificationPermission: () -> Unit,
  onDismissPermissionBanner: () -> Unit,
  onOpenAlertsTab: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current

  BackHandler(enabled = canGoBack) { webView.goBack() }

  Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    TopAppBar(
      title = {
        Column {
          Text(
            text = stringResource(R.string.quiz_title),
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = stringResource(R.string.quiz_subtitle),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
          )
        }
      },
      navigationIcon = {
        if (canGoBack) {
          IconButton(
            onClick = { webView.goBack() },
            modifier = Modifier.testTag("webview_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = stringResource(R.string.action_back),
            )
          }
        }
      },
      actions = {
        IconButton(
          onClick = onClearErrorAndReload,
          modifier = Modifier.testTag("webview_refresh_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = stringResource(R.string.action_refresh),
          )
        }
        IconButton(
          onClick = {
            val intent =
              Intent(Intent.ACTION_VIEW, Uri.parse(NotificationPreferencesRepository.QUIZ_URL))
            try {
              context.startActivity(intent)
            } catch (_: Exception) {
            }
          },
          modifier = Modifier.testTag("open_external_browser_button"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
            contentDescription = stringResource(R.string.action_open_browser),
          )
        }
        IconButton(
          onClick = onOpenAlertsTab,
          modifier = Modifier.testTag("top_alerts_shortcut_button"),
        ) {
          Box {
            Icon(
              imageVector =
                if (isDailyAlertActive) Icons.Filled.NotificationsActive
                else Icons.Outlined.Notifications,
              contentDescription = stringResource(R.string.action_alerts_shortcut),
              tint =
                if (isDailyAlertActive) MaterialTheme.colorScheme.secondary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isDailyAlertActive) {
              Box(
                modifier =
                  Modifier.size(8.dp)
                    .align(Alignment.TopEnd)
                    .clip(CircleShape)
                    .background(AuctionGoldBright)
              )
            }
          }
        }
      },
      colors =
        TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.surface,
          titleContentColor = MaterialTheme.colorScheme.onSurface,
        ),
    )

    if (isLoading && progress in 1..99) {
      LinearProgressIndicator(
        progress = { progress / 100f },
        modifier = Modifier.fillMaxWidth().height(3.dp),
        color = MaterialTheme.colorScheme.secondary,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
      )
    }

    AnimatedVisibility(
      visible = showPermissionBanner,
      enter = expandVertically(),
      exit = shrinkVertically(),
    ) {
      Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.NotificationsActive,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = stringResource(R.string.banner_permission_title),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
          )
          FilledTonalButton(
            onClick = onRequestNotificationPermission,
            modifier = Modifier.testTag("banner_allow_notifications_button"),
            colors =
              ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
              ),
          ) {
            Text(text = stringResource(R.string.banner_permission_cta))
          }
          IconButton(
            onClick = onDismissPermissionBanner,
            modifier = Modifier.testTag("banner_dismiss_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Close,
              contentDescription = stringResource(R.string.banner_dismiss),
            )
          }
        }
      }
    }

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      AndroidView(
        factory = { webView },
        modifier = Modifier.fillMaxSize().testTag("auction_quiz_webview"),
      )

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
    }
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
}

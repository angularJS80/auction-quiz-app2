package com.example.ui.screens

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.NotificationPreferencesRepository
import com.example.notifications.DailyQuizScheduler
import com.example.ui.AuctionQuizUiState
import com.example.ui.AuctionQuizViewModel
import com.example.ui.theme.AuctionEmerald
import com.example.ui.theme.AuctionGoldBright
import com.example.ui.theme.AuctionNavy
import com.example.ui.theme.AuctionNavyDeep
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationHubScreen(
  uiState: AuctionQuizUiState,
  onToggleDailyAlert: (Boolean) -> Unit,
  onChangeTime: (Int, Int) -> Unit,
  onRequestPermission: () -> Unit,
  onSendTestNotification: () -> Unit,
  onOpenQuiz: () -> Unit,
  modifier: Modifier = Modifier,
) {
  BackHandler { onOpenQuiz() }

  val context = LocalContext.current
  val settings = uiState.settings
  var showTimePicker by remember { mutableStateOf(false) }
  var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

  LaunchedEffect(settings.isDailyAlertEnabled, settings.alertHour, settings.alertMinute) {
    while (true) {
      nowMillis = System.currentTimeMillis()
      delay(1000L)
    }
  }

  val nextTriggerMillis =
    remember(settings.isDailyAlertEnabled, settings.alertHour, settings.alertMinute, nowMillis) {
      if (settings.isDailyAlertEnabled) {
        DailyQuizScheduler.computeNextTriggerMillis(
          settings.alertHour,
          settings.alertMinute,
          nowMillis,
        )
      } else {
        0L
      }
    }

  val countdownText =
    remember(nextTriggerMillis, nowMillis) {
      if (nextTriggerMillis <= nowMillis) {
        "--:--:--"
      } else {
        val totalSeconds = (nextTriggerMillis - nowMillis) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        "%02d:%02d:%02d".format(hours, minutes, seconds)
      }
    }

  Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    TopAppBar(
      title = {
        Text(
          text = stringResource(R.string.nav_alerts),
          style = MaterialTheme.typography.titleLarge,
        )
      },
      colors =
        TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.surface,
          titleContentColor = MaterialTheme.colorScheme.onSurface,
        ),
    )

    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      item {
        HeroCountdownCard(
          isEnabled = settings.isDailyAlertEnabled && uiState.hasNotificationPermission,
          countdownText = countdownText,
          scheduledTimeText =
            AuctionQuizViewModel.formatTime24(settings.alertHour, settings.alertMinute),
          nextTriggerMillis = nextTriggerMillis,
          modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
        )
      }

      if (!uiState.hasNotificationPermission) {
        item {
          PermissionWarningCard(
            onRequestPermission = onRequestPermission,
            onOpenSettings = {
              val intent =
                Intent().apply {
                  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    action = Settings.ACTION_APP_NOTIFICATION_SETTINGS
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                  } else {
                    action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                    data = android.net.Uri.fromParts("package", context.packageName, null)
                  }
                }
              try {
                context.startActivity(intent)
              } catch (_: Exception) {
              }
            },
            modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
          )
        }
      }

      item {
        ScheduleControlCard(
          isEnabled = settings.isDailyAlertEnabled,
          formattedTime =
            AuctionQuizViewModel.formatTime24(settings.alertHour, settings.alertMinute),
          hasPermission = uiState.hasNotificationPermission,
          onToggle = onToggleDailyAlert,
          onOpenTimePicker = { showTimePicker = true },
          modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
        )
      }

      item {
        TestAndStatusCard(
          lastNotifiedEpochMillis = settings.lastNotifiedEpochMillis,
          hasPermission = uiState.hasNotificationPermission,
          onSendTest = onSendTestNotification,
          onOpenQuiz = onOpenQuiz,
          modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
        )
      }
    }
  }

  if (showTimePicker) {
    DailyTimePickerDialog(
      initialHour = settings.alertHour,
      initialMinute = settings.alertMinute,
      onDismiss = { showTimePicker = false },
      onConfirm = { hour, minute ->
        showTimePicker = false
        onChangeTime(hour, minute)
      },
    )
  }
}

@Composable
private fun HeroCountdownCard(
  isEnabled: Boolean,
  countdownText: String,
  scheduledTimeText: String,
  nextTriggerMillis: Long,
  modifier: Modifier = Modifier,
) {
  val dateFormatter = remember { SimpleDateFormat("M월 d일 (E)", Locale.KOREAN) }
  val nextDayLabel =
    if (nextTriggerMillis > 0L) dateFormatter.format(Date(nextTriggerMillis)) else ""

  Box(
    modifier =
      modifier
        .clip(RoundedCornerShape(24.dp))
        .background(
          Brush.linearGradient(colors = listOf(AuctionNavyDeep, AuctionNavy, Color(0xFF1E293B)))
        )
  ) {
    Canvas(modifier = Modifier.matchParentSize()) {
      drawCircle(
        color = AuctionGoldBright.copy(alpha = 0.08f),
        radius = size.minDimension * 0.55f,
        center = Offset(size.width * 0.92f, size.height * 0.15f),
      )
      drawCircle(
        color = AuctionGoldBright.copy(alpha = 0.15f),
        radius = size.minDimension * 0.38f,
        center = Offset(size.width * 0.92f, size.height * 0.15f),
        style = Stroke(width = 2.dp.toPx()),
      )
    }

    Column(
      modifier = Modifier.fillMaxWidth().padding(24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Surface(
          color = AuctionGoldBright.copy(alpha = 0.18f),
          shape = RoundedCornerShape(999.dp),
        ) {
          Text(
            text = stringResource(R.string.alerts_hero_tag),
            style = MaterialTheme.typography.labelSmall,
            color = AuctionGoldBright,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
          )
        }
        Spacer(modifier = Modifier.weight(1f))
        Icon(
          imageVector =
            if (isEnabled) Icons.Filled.NotificationsActive else Icons.Outlined.NotificationsOff,
          contentDescription = null,
          tint = if (isEnabled) AuctionGoldBright else Color.White.copy(alpha = 0.5f),
          modifier = Modifier.size(22.dp),
        )
      }

      Text(
        text =
          if (isEnabled) stringResource(R.string.alerts_countdown_label)
          else stringResource(R.string.alerts_paused_label),
        style = MaterialTheme.typography.bodyMedium,
        color = Color.White.copy(alpha = 0.78f),
      )

      Text(
        text = if (isEnabled) countdownText else "--:--:--",
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 40.sp,
        letterSpacing = 2.sp,
        color = Color.White,
        modifier = Modifier.testTag("countdown_timer_text"),
      )

      if (isEnabled && nextDayLabel.isNotEmpty()) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.Schedule,
            contentDescription = null,
            tint = AuctionGoldBright,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text =
              "${stringResource(R.string.alerts_next_schedule_prefix)} · $nextDayLabel $scheduledTimeText",
            style = MaterialTheme.typography.labelMedium,
            color = AuctionGoldBright,
          )
        }
      }
    }
  }
}

@Composable
private fun PermissionWarningCard(
  onRequestPermission: () -> Unit,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.errorContainer,
    contentColor = MaterialTheme.colorScheme.onErrorContainer,
  ) {
    Column(
      modifier = Modifier.padding(18.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.WarningAmber,
          contentDescription = null,
          modifier = Modifier.size(24.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.alerts_permission_title),
            style = MaterialTheme.typography.titleMedium,
          )
          Text(
            text = stringResource(R.string.alerts_permission_denied),
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Button(
          onClick = onRequestPermission,
          modifier = Modifier.weight(1f).testTag("request_notification_permission_button"),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError,
            ),
        ) {
          Text(text = stringResource(R.string.alerts_permission_request))
        }
        OutlinedButton(
          onClick = onOpenSettings,
          modifier = Modifier.testTag("open_notification_settings_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Settings,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = stringResource(R.string.alerts_permission_settings))
        }
      }
    }
  }
}

@Composable
private fun ScheduleControlCard(
  isEnabled: Boolean,
  formattedTime: String,
  hasPermission: Boolean,
  onToggle: (Boolean) -> Unit,
  onOpenTimePicker: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surface,
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.padding(20.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = stringResource(R.string.alerts_toggle_title),
            style = MaterialTheme.typography.titleMedium,
          )
          Text(
            text =
              if (isEnabled) stringResource(R.string.alerts_toggle_subtitle_on)
              else stringResource(R.string.alerts_toggle_subtitle_off),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = isEnabled,
          onCheckedChange = onToggle,
          modifier = Modifier.testTag("daily_alert_switch"),
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = Color.White,
              checkedTrackColor = MaterialTheme.colorScheme.secondary,
            ),
        )
      }

      HorizontalDivider(
        modifier = Modifier.padding(vertical = 16.dp),
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = stringResource(R.string.alerts_time_title),
            style = MaterialTheme.typography.titleMedium,
          )
          Text(
            text = stringResource(R.string.alerts_time_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        FilledTonalButton(
          onClick = onOpenTimePicker,
          modifier = Modifier.testTag("change_time_button"),
        ) {
          Text(
            text = formattedTime,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
          )
        }
      }

      if (hasPermission) {
        Spacer(modifier = Modifier.height(14.dp))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = AuctionEmerald,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = stringResource(R.string.alerts_permission_granted),
            style = MaterialTheme.typography.labelMedium,
            color = AuctionEmerald,
          )
        }
      }
    }
  }
}

@Composable
private fun TestAndStatusCard(
  lastNotifiedEpochMillis: Long,
  hasPermission: Boolean,
  onSendTest: () -> Unit,
  onOpenQuiz: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val dateFormatter = remember { SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREAN) }
  val lastSentText =
    if (lastNotifiedEpochMillis > 0L) {
      dateFormatter.format(Date(lastNotifiedEpochMillis))
    } else {
      stringResource(R.string.alerts_last_sent_never)
    }

  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surface,
    tonalElevation = 1.dp,
  ) {
    Column(
      modifier = Modifier.padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = stringResource(R.string.alerts_test_title),
          style = MaterialTheme.typography.titleMedium,
        )
        Text(
          text = stringResource(R.string.alerts_test_subtitle),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Button(
          onClick = onSendTest,
          modifier = Modifier.weight(1f).testTag("send_test_notification_button"),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.secondary,
              contentColor = MaterialTheme.colorScheme.onSecondary,
            ),
        ) {
          Icon(
            imageVector = Icons.Outlined.Send,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text =
              if (hasPermission) stringResource(R.string.alerts_test_button)
              else stringResource(R.string.alerts_permission_request)
          )
        }

        OutlinedButton(
          onClick = onOpenQuiz,
          modifier = Modifier.testTag("go_to_quiz_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(text = stringResource(R.string.nav_quiz))
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.alerts_last_sent_label),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = lastSentText,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.alerts_source_label),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = NotificationPreferencesRepository.QUIZ_URL.removePrefix("https://"),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.secondary,
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DailyTimePickerDialog(
  initialHour: Int,
  initialMinute: Int,
  onDismiss: () -> Unit,
  onConfirm: (Int, Int) -> Unit,
) {
  val pickerState =
    rememberTimePickerState(
      initialHour = initialHour,
      initialMinute = initialMinute,
      is24Hour = true,
    )

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(text = stringResource(R.string.dialog_time_title)) },
    text = {
      Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TimePicker(state = pickerState)
      }
    },
    confirmButton = {
      TextButton(
        onClick = { onConfirm(pickerState.hour, pickerState.minute) },
        modifier = Modifier.testTag("confirm_time_button"),
      ) {
        Text(text = stringResource(R.string.dialog_confirm))
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.testTag("cancel_time_button"),
      ) {
        Text(text = stringResource(R.string.dialog_cancel))
      }
    },
  )
}

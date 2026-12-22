package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.R
import java.net.URI

object QuizNotificationHelper {
  const val QUIZ_HOST = "auction-quiz.unbone80.workers.dev"
  const val QUIZ_URL = "https://$QUIZ_HOST"
  const val CHANNEL_ID = "auction_quiz_notifications"
  const val EXTRA_FROM_NOTIFICATION = "extra_from_notification"
  const val EXTRA_TARGET_URL = "extra_target_url"

  fun hasNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }

  fun ensureNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      if (manager.getNotificationChannel(CHANNEL_ID) == null) {
        val channel =
          NotificationChannel(
              CHANNEL_ID,
              context.getString(R.string.notification_channel_name),
              NotificationManager.IMPORTANCE_HIGH,
            )
            .apply {
              description = context.getString(R.string.notification_channel_description)
              enableVibration(true)
            }
        manager.createNotificationChannel(channel)
      }
    }
  }

  fun isAllowedQuizOrigin(rawUrl: String?): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    return try {
      val uri = URI(rawUrl.trim())
      val scheme = uri.scheme?.lowercase()
      val host = uri.host?.lowercase()
      scheme == "https" && host == QUIZ_HOST && uri.userInfo == null
    } catch (_: Exception) {
      false
    }
  }

  fun resolveSafeQuizUrl(rawUrl: String?): String {
    if (rawUrl.isNullOrBlank()) return QUIZ_URL
    val trimmed = rawUrl.trim()
    return if (isAllowedQuizOrigin(trimmed)) trimmed else QUIZ_URL
  }

  fun extractTargetUrl(intent: Intent?): String? {
    if (intent == null) return null
    val fromExtra = intent.getStringExtra(EXTRA_TARGET_URL)
    val fromNotification = intent.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false)
    val fromData = if (intent.action == Intent.ACTION_VIEW) intent.dataString else null
    val candidate = fromExtra ?: fromData
    return when {
      !candidate.isNullOrBlank() -> resolveSafeQuizUrl(candidate)
      fromNotification -> QUIZ_URL
      else -> null
    }
  }
}

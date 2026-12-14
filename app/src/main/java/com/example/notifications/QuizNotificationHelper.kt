package com.example.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.NotificationPreferencesRepository

object QuizNotificationHelper {
  const val CHANNEL_ID = "daily_auction_quiz"
  const val NOTIFICATION_ID = 5001
  const val TEST_NOTIFICATION_ID = 5002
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
      val existing = manager.getNotificationChannel(CHANNEL_ID)
      if (existing == null) {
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

  @SuppressLint("MissingPermission")
  fun showDailyQuizNotification(context: Context, isTest: Boolean = false): Boolean {
    if (!hasNotificationPermission(context)) {
      return false
    }

    ensureNotificationChannel(context)

    val launchIntent =
      Intent(context, MainActivity::class.java).apply {
        flags =
          Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_FROM_NOTIFICATION, true)
        putExtra(EXTRA_TARGET_URL, NotificationPreferencesRepository.QUIZ_URL)
      }

    val pendingIntent =
      PendingIntent.getActivity(
        context,
        if (isTest) 202 else 201,
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val title =
      if (isTest) {
        "[테스트] ${context.getString(R.string.notification_title)}"
      } else {
        context.getString(R.string.notification_title)
      }
    val body = context.getString(R.string.notification_body)

    val notification =
      NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification_quiz)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setAutoCancel(true)
        .setContentIntent(pendingIntent)
        .addAction(
          R.drawable.ic_notification_quiz,
          context.getString(R.string.notification_action_open),
          pendingIntent,
        )
        .build()

    NotificationManagerCompat.from(context)
      .notify(if (isTest) TEST_NOTIFICATION_ID else NOTIFICATION_ID, notification)
    return true
  }
}

package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.NotificationPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    val action = intent?.action ?: return
    if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
      return
    }

    val pendingResult = goAsync()
    val appContext = context.applicationContext

    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
      try {
        val repository = NotificationPreferencesRepository(appContext)
        val settings = repository.getCurrentSettings()
        if (settings.isDailyAlertEnabled) {
          DailyQuizScheduler.scheduleDailyAlarm(
            appContext,
            settings.alertHour,
            settings.alertMinute,
          )
        }
      } finally {
        pendingResult.finish()
      }
    }
  }
}

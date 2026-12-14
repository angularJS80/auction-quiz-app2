package com.example.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.util.Calendar

object DailyQuizScheduler {
  private const val ALARM_REQUEST_CODE = 5100

  fun computeNextTriggerMillis(
    hour: Int,
    minute: Int,
    nowMillis: Long = System.currentTimeMillis(),
  ): Long {
    val calendar =
      Calendar.getInstance().apply {
        timeInMillis = nowMillis
        set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        set(Calendar.MINUTE, minute.coerceIn(0, 59))
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (timeInMillis <= nowMillis) {
          add(Calendar.DAY_OF_YEAR, 1)
        }
      }
    return calendar.timeInMillis
  }

  fun scheduleDailyAlarm(context: Context, hour: Int, minute: Int): Long {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val pendingIntent = createAlarmPendingIntent(context)
    val triggerAtMillis = computeNextTriggerMillis(hour, minute)

    alarmManager.cancel(pendingIntent)
    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
    return triggerAtMillis
  }

  fun cancelDailyAlarm(context: Context) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val pendingIntent = createAlarmPendingIntent(context)
    alarmManager.cancel(pendingIntent)
    pendingIntent.cancel()
  }

  private fun createAlarmPendingIntent(context: Context): PendingIntent {
    val intent = Intent(context, DailyQuizAlarmReceiver::class.java)
    return PendingIntent.getBroadcast(
      context,
      ALARM_REQUEST_CODE,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }
}

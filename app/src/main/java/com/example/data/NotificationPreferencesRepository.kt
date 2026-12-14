package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.auctionQuizDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "auction_quiz_prefs")

data class NotificationSettings(
  val isDailyAlertEnabled: Boolean = true,
  val alertHour: Int = DEFAULT_ALERT_HOUR,
  val alertMinute: Int = DEFAULT_ALERT_MINUTE,
  val lastNotifiedEpochMillis: Long = 0L,
  val permissionBannerDismissed: Boolean = false,
) {
  companion object {
    const val DEFAULT_ALERT_HOUR = 9
    const val DEFAULT_ALERT_MINUTE = 0
  }
}

class NotificationPreferencesRepository(private val context: Context) {

  private object Keys {
    val DAILY_ALERT_ENABLED = booleanPreferencesKey("daily_alert_enabled")
    val ALERT_HOUR = intPreferencesKey("alert_hour")
    val ALERT_MINUTE = intPreferencesKey("alert_minute")
    val LAST_NOTIFIED_MILLIS = longPreferencesKey("last_notified_millis")
    val PERMISSION_BANNER_DISMISSED = booleanPreferencesKey("permission_banner_dismissed")
  }

  val settingsFlow: Flow<NotificationSettings> =
    context.auctionQuizDataStore.data
      .catch { exception ->
        if (exception is IOException) {
          emit(emptyPreferences())
        } else {
          throw exception
        }
      }
      .map { prefs ->
        NotificationSettings(
          isDailyAlertEnabled = prefs[Keys.DAILY_ALERT_ENABLED] ?: true,
          alertHour =
            (prefs[Keys.ALERT_HOUR] ?: NotificationSettings.DEFAULT_ALERT_HOUR).coerceIn(0, 23),
          alertMinute =
            (prefs[Keys.ALERT_MINUTE] ?: NotificationSettings.DEFAULT_ALERT_MINUTE).coerceIn(0, 59),
          lastNotifiedEpochMillis = prefs[Keys.LAST_NOTIFIED_MILLIS] ?: 0L,
          permissionBannerDismissed = prefs[Keys.PERMISSION_BANNER_DISMISSED] ?: false,
        )
      }

  suspend fun getCurrentSettings(): NotificationSettings = settingsFlow.first()

  suspend fun setDailyAlertEnabled(enabled: Boolean) {
    context.auctionQuizDataStore.edit { prefs -> prefs[Keys.DAILY_ALERT_ENABLED] = enabled }
  }

  suspend fun setAlertTime(hour: Int, minute: Int) {
    context.auctionQuizDataStore.edit { prefs ->
      prefs[Keys.ALERT_HOUR] = hour.coerceIn(0, 23)
      prefs[Keys.ALERT_MINUTE] = minute.coerceIn(0, 59)
    }
  }

  suspend fun recordNotifiedNow(timestampMillis: Long = System.currentTimeMillis()) {
    context.auctionQuizDataStore.edit { prefs -> prefs[Keys.LAST_NOTIFIED_MILLIS] = timestampMillis }
  }

  suspend fun setPermissionBannerDismissed(dismissed: Boolean) {
    context.auctionQuizDataStore.edit { prefs -> prefs[Keys.PERMISSION_BANNER_DISMISSED] = dismissed }
  }

  companion object {
    const val QUIZ_URL = "https://auction-quiz.unbone80.workers.dev"
  }
}

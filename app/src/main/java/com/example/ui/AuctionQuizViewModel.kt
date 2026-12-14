package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.NotificationPreferencesRepository
import com.example.data.NotificationSettings
import com.example.notifications.DailyQuizScheduler
import com.example.notifications.QuizNotificationHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppDestination {
  QUIZ,
  ALERTS,
}

data class AuctionQuizUiState(
  val settings: NotificationSettings = NotificationSettings(),
  val hasNotificationPermission: Boolean = true,
  val nextTriggerMillis: Long = 0L,
  val activeDestination: AppDestination = AppDestination.QUIZ,
  val reloadSignal: Int = 0,
  val snackbarMessage: String? = null,
)

class AuctionQuizViewModel(application: Application) : AndroidViewModel(application) {

  private val repository = NotificationPreferencesRepository(application)

  private val _uiState =
    MutableStateFlow(
      AuctionQuizUiState(
        hasNotificationPermission = QuizNotificationHelper.hasNotificationPermission(application)
      )
    )
  val uiState: StateFlow<AuctionQuizUiState> = _uiState.asStateFlow()

  init {
    QuizNotificationHelper.ensureNotificationChannel(application)
    viewModelScope.launch {
      repository.settingsFlow.collect { settings ->
        val nextTrigger =
          if (settings.isDailyAlertEnabled) {
            DailyQuizScheduler.scheduleDailyAlarm(
              application,
              settings.alertHour,
              settings.alertMinute,
            )
          } else {
            DailyQuizScheduler.cancelDailyAlarm(application)
            0L
          }
        _uiState.update { state ->
          state.copy(
            settings = settings,
            nextTriggerMillis = nextTrigger,
            hasNotificationPermission =
              QuizNotificationHelper.hasNotificationPermission(application),
          )
        }
      }
    }
  }

  fun selectDestination(destination: AppDestination) {
    _uiState.update { it.copy(activeDestination = destination) }
  }

  fun refreshPermissionState() {
    val granted = QuizNotificationHelper.hasNotificationPermission(getApplication())
    _uiState.update { it.copy(hasNotificationPermission = granted) }
  }

  fun onPermissionResult(granted: Boolean) {
    _uiState.update { it.copy(hasNotificationPermission = granted) }
    val app = getApplication<Application>()
    if (granted) {
      val current = _uiState.value.settings
      if (current.isDailyAlertEnabled) {
        val nextTrigger =
          DailyQuizScheduler.scheduleDailyAlarm(app, current.alertHour, current.alertMinute)
        _uiState.update { it.copy(nextTriggerMillis = nextTrigger) }
      }
      showMessage(app.getString(R.string.alerts_permission_granted))
    } else {
      showMessage(app.getString(R.string.alerts_permission_denied))
    }
  }

  fun setDailyAlertEnabled(enabled: Boolean) {
    viewModelScope.launch { repository.setDailyAlertEnabled(enabled) }
  }

  fun setAlertTime(hour: Int, minute: Int) {
    viewModelScope.launch {
      repository.setAlertTime(hour, minute)
      if (!_uiState.value.settings.isDailyAlertEnabled) {
        repository.setDailyAlertEnabled(true)
      }
      val formatted = formatTime24(hour, minute)
      showMessage("매일 $formatted 알림이 설정되었어요")
    }
  }

  fun dismissPermissionBanner() {
    viewModelScope.launch { repository.setPermissionBannerDismissed(true) }
  }

  fun sendTestNotification() {
    val app = getApplication<Application>()
    val posted = QuizNotificationHelper.showDailyQuizNotification(app, isTest = true)
    if (posted) {
      viewModelScope.launch { repository.recordNotifiedNow() }
      showMessage(app.getString(R.string.alerts_test_sent))
    } else {
      showMessage(app.getString(R.string.alerts_permission_denied))
    }
  }

  fun triggerQuizReload() {
    _uiState.update { it.copy(reloadSignal = it.reloadSignal + 1) }
  }

  fun handleNotificationLaunch() {
    _uiState.update {
      it.copy(activeDestination = AppDestination.QUIZ, reloadSignal = it.reloadSignal + 1)
    }
  }

  fun showMessage(message: String) {
    _uiState.update { it.copy(snackbarMessage = message) }
  }

  fun clearMessage() {
    _uiState.update { it.copy(snackbarMessage = null) }
  }

  companion object {
    fun formatTime24(hour: Int, minute: Int): String = "%02d:%02d".format(hour, minute)
  }
}

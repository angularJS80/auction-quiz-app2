package com.example.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import com.example.data.DeviceIdentityStore
import com.example.notifications.FcmTokenBus
import com.example.notifications.QuizNotificationHelper
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LaunchTarget(
  val url: String = QuizNotificationHelper.QUIZ_URL,
  val requestId: Int = 0,
)

class AuctionQuizViewModel(application: Application) : AndroidViewModel(application) {

  private val identityStore = DeviceIdentityStore(application)

  private val _launchTarget = MutableStateFlow(LaunchTarget())
  val launchTarget: StateFlow<LaunchTarget> = _launchTarget.asStateFlow()

  val fcmToken: StateFlow<String?> = FcmTokenBus.tokenFlow

  init {
    QuizNotificationHelper.ensureNotificationChannel(application)
    identityStore.getFcmToken()?.let { FcmTokenBus.publish(it) }
    refreshFcmToken()
  }

  fun openTargetUrl(url: String) {
    val safeUrl = QuizNotificationHelper.resolveSafeQuizUrl(url)
    _launchTarget.update { current -> LaunchTarget(url = safeUrl, requestId = current.requestId + 1) }
  }

  fun refreshFcmToken() {
    val app = getApplication<Application>()
    try {
      if (FirebaseApp.getApps(app).isEmpty()) {
        return
      }
      FirebaseMessaging.getInstance()
        .token
        .addOnCompleteListener { task ->
          if (!task.isSuccessful) {
            Log.w(TAG, "FCM token fetch failed", task.exception)
            return@addOnCompleteListener
          }
          val token = task.result?.trim()?.takeIf { it.isNotEmpty() } ?: return@addOnCompleteListener
          identityStore.saveFcmToken(token)
          FcmTokenBus.publish(token)
        }
    } catch (e: Exception) {
      Log.w(TAG, "Firebase Messaging unavailable", e)
    }
  }

  companion object {
    private const val TAG = "AuctionQuizViewModel"
  }
}

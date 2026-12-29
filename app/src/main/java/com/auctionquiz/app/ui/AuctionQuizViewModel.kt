package com.auctionquiz.app.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.auctionquiz.app.data.DeviceIdentityStore
import com.auctionquiz.app.notifications.FcmTopicDataSource
import com.auctionquiz.app.notifications.FcmTopicStore
import com.auctionquiz.app.notifications.FcmTokenBus
import com.auctionquiz.app.notifications.HttpFcmTopicDataSource
import com.auctionquiz.app.notifications.PushMessage
import com.auctionquiz.app.notifications.PushMessageBus
import com.auctionquiz.app.notifications.QuizNotificationHelper
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LaunchTarget(
  val url: String = QuizNotificationHelper.QUIZ_URL,
  val requestId: Int = 0,
)

class AuctionQuizViewModel(application: Application) : AndroidViewModel(application) {

  private val identityStore = DeviceIdentityStore(application)
  private val topicStore = FcmTopicStore(application)
  private val topicDataSource: FcmTopicDataSource = HttpFcmTopicDataSource()

  private val _launchTarget = MutableStateFlow(LaunchTarget())
  val launchTarget: StateFlow<LaunchTarget> = _launchTarget.asStateFlow()

  val fcmToken: StateFlow<String?> = FcmTokenBus.tokenFlow
  val pushMessage: StateFlow<PushMessage?> = PushMessageBus.messageFlow

  init {
    try {
      QuizNotificationHelper.ensureNotificationChannel(application)
    } catch (e: Throwable) {
      Log.w(TAG, "Notification channel init error", e)
    }
    try {
      identityStore.getFcmToken()?.let { FcmTokenBus.publish(it) }
      refreshFcmToken()
    } catch (e: Throwable) {
      Log.w(TAG, "FCM init error", e)
    }
    syncNotificationChannels()
  }

  fun syncNotificationChannels() {
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) { topicDataSource.fetchActiveTopics() }
      result.fold(
        onSuccess = { activeTopics ->
          topicStore.saveCachedTopics(activeTopics)
          QuizNotificationHelper.syncTopicNotificationChannels(getApplication(), activeTopics)
        },
        onFailure = { error ->
          Log.w(TAG, "Failed to sync active FCM notification channels", error)
        },
      )
    }
  }

  fun openTargetUrl(url: String) {
    val safeUrl = QuizNotificationHelper.resolveSafeQuizUrl(url)
    _launchTarget.update { current -> LaunchTarget(url = safeUrl, requestId = current.requestId + 1) }
  }

  fun handlePushMessage(message: PushMessage) {
    PushMessageBus.publish(message)
    message.targetUrl?.let(::openTargetUrl)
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
          try {
            if (!task.isSuccessful) {
              Log.w(TAG, "FCM token fetch failed", task.exception)
              return@addOnCompleteListener
            }
            val token = task.result?.trim()?.takeIf { it.isNotEmpty() } ?: return@addOnCompleteListener
            identityStore.saveFcmToken(token)
            FcmTokenBus.publish(token)
          } catch (e: Throwable) {
            Log.w(TAG, "FCM token store failed", e)
          }
        }
    } catch (e: Throwable) {
      Log.w(TAG, "Firebase Messaging unavailable", e)
    }
  }

  fun subscribeTopic(topic: String, onResult: (Boolean, String?) -> Unit) {
    updateTopicSubscription(topic = topic, subscribe = true, onResult = onResult)
  }

  fun unsubscribeTopic(topic: String, onResult: (Boolean, String?) -> Unit) {
    updateTopicSubscription(topic = topic, subscribe = false, onResult = onResult)
  }

  private fun updateTopicSubscription(
    topic: String,
    subscribe: Boolean,
    onResult: (Boolean, String?) -> Unit,
  ) {
    val sanitized = topic.trim()
    if (!QuizNotificationHelper.isValidFcmTopic(sanitized)) {
      onResult(false, "invalid_topic")
      return
    }
    val app = getApplication<Application>()
    try {
      if (FirebaseApp.getApps(app).isEmpty()) {
        onResult(false, "fcm_not_configured")
        return
      }
      val task =
        if (subscribe) {
          FirebaseMessaging.getInstance().subscribeToTopic(sanitized)
        } else {
          FirebaseMessaging.getInstance().unsubscribeFromTopic(sanitized)
        }
      task.addOnCompleteListener { result ->
        if (result.isSuccessful) {
          topicStore.setDecision(sanitized, subscribe)
          onResult(true, null)
        } else {
          Log.w(TAG, "FCM topic update failed: $sanitized (subscribe=$subscribe)", result.exception)
          onResult(false, result.exception?.message ?: "topic_update_failed")
        }
      }
    } catch (e: Exception) {
      Log.w(TAG, "Firebase Messaging unavailable for topic: $sanitized", e)
      onResult(false, e.message ?: "fcm_unavailable")
    }
  }

  companion object {
    private const val TAG = "AuctionQuizViewModel"
  }
}

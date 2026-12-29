package com.auctionquiz.app.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.auctionquiz.app.data.DeviceIdentityStore
import com.auctionquiz.app.notifications.FcmTopicDataSource
import com.auctionquiz.app.notifications.FcmTopicItem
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

data class TopicConsentPromptState(
  val pendingTopics: List<FcmTopicItem> = emptyList(),
  val isIncrementalNewTopics: Boolean = false,
  val fetchCompleted: Boolean = false,
  val fetchSucceeded: Boolean = false,
)

class AuctionQuizViewModel(application: Application) : AndroidViewModel(application) {

  private val identityStore = DeviceIdentityStore(application)
  private val topicStore = FcmTopicStore(application)
  private val topicDataSource: FcmTopicDataSource = HttpFcmTopicDataSource()

  private val _launchTarget = MutableStateFlow(LaunchTarget())
  val launchTarget: StateFlow<LaunchTarget> = _launchTarget.asStateFlow()

  private val _topicConsentPromptState = MutableStateFlow(TopicConsentPromptState())
  val topicConsentPromptState: StateFlow<TopicConsentPromptState> =
    _topicConsentPromptState.asStateFlow()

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
    checkForNewFcmTopics()
  }

  fun hasAnyConfiguredTopic(): Boolean = topicStore.hasAnyConsentedTopic()

  fun checkForNewFcmTopics() {
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) { topicDataSource.fetchActiveTopics() }
      result.fold(
        onSuccess = { activeTopics ->
          val diff = topicStore.resolveNewlyAddedTopics(activeTopics)
          if (diff.newlyAddedAutoTopics.isNotEmpty()) {
            val autoDecisions =
              diff.newlyAddedAutoTopics.associate { it.fcmTopic to it.defaultEnabled }
            topicStore.setDecisions(autoDecisions)
            diff.newlyAddedAutoTopics
              .filter { it.defaultEnabled }
              .forEach { topic -> subscribeTopicWithoutBridge(topic.fcmTopic) }
          }

          _topicConsentPromptState.value =
            TopicConsentPromptState(
              pendingTopics = diff.newlyAddedConsentTopics,
              isIncrementalNewTopics = !diff.isInitialLaunch,
              fetchCompleted = true,
              fetchSucceeded = true,
            )
        },
        onFailure = { error ->
          Log.w(TAG, "Failed to fetch active FCM topics", error)
          _topicConsentPromptState.value =
            TopicConsentPromptState(
              pendingTopics = emptyList(),
              isIncrementalNewTopics = topicStore.hasKnownTopicsSnapshot(),
              fetchCompleted = true,
              fetchSucceeded = false,
            )
        },
      )
    }
  }

  fun submitTopicConsent(
    decisions: Map<String, Boolean>,
    onComplete: (subscribedAny: Boolean) -> Unit,
  ) {
    val currentPending = _topicConsentPromptState.value.pendingTopics
    if (currentPending.isEmpty()) {
      onComplete(false)
      return
    }

    val normalized =
      currentPending.associate { topic ->
        topic.fcmTopic to (decisions[topic.fcmTopic] ?: topic.defaultEnabled)
      }
    topicStore.setDecisions(normalized)
    _topicConsentPromptState.update { it.copy(pendingTopics = emptyList()) }

    val topicsToSubscribe = normalized.filterValues { it }.keys
    topicsToSubscribe.forEach { topic -> subscribeTopicWithoutBridge(topic) }
    onComplete(topicsToSubscribe.isNotEmpty())
  }

  fun declineAllPendingTopics() {
    val currentPending = _topicConsentPromptState.value.pendingTopics
    if (currentPending.isEmpty()) return

    val declined = currentPending.associate { it.fcmTopic to false }
    topicStore.setDecisions(declined)
    _topicConsentPromptState.update { it.copy(pendingTopics = emptyList()) }
  }

  fun dismissPendingTopicsForSession() {
    _topicConsentPromptState.update { it.copy(pendingTopics = emptyList()) }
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

  private fun subscribeTopicWithoutBridge(topic: String) {
    updateTopicSubscription(topic = topic, subscribe = true) { success, error ->
      if (!success) {
        Log.w(TAG, "Background FCM topic subscribe failed: $topic ($error)")
      }
    }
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
          _topicConsentPromptState.update { state ->
            state.copy(pendingTopics = state.pendingTopics.filterNot { it.fcmTopic == sanitized })
          }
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

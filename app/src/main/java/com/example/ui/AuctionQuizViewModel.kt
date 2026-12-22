package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.example.notifications.QuizNotificationHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LaunchTarget(
  val url: String = QuizNotificationHelper.QUIZ_URL,
  val requestId: Int = 0,
)

class AuctionQuizViewModel(application: Application) : AndroidViewModel(application) {

  private val _launchTarget = MutableStateFlow(LaunchTarget())
  val launchTarget: StateFlow<LaunchTarget> = _launchTarget.asStateFlow()

  init {
    QuizNotificationHelper.ensureNotificationChannel(application)
  }

  fun openTargetUrl(url: String) {
    val safeUrl = QuizNotificationHelper.resolveSafeQuizUrl(url)
    _launchTarget.update { current -> LaunchTarget(url = safeUrl, requestId = current.requestId + 1) }
  }
}

package com.auctionquiz.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.auctionquiz.app.notifications.QuizNotificationHelper
import com.auctionquiz.app.ui.AuctionQuizApp
import com.auctionquiz.app.ui.AuctionQuizViewModel
import com.auctionquiz.app.ui.theme.AuctionQuizTheme

class MainActivity : ComponentActivity() {

  private val viewModel: AuctionQuizViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    handleLaunchIntent(intent)

    setContent {
      AuctionQuizTheme {
        AuctionQuizApp(
          viewModel = viewModel,
          onExitApp = { finishAndRemoveTask() },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleLaunchIntent(intent)
  }

  private fun handleLaunchIntent(intent: Intent?) {
    QuizNotificationHelper.extractPushMessage(intent)?.let(viewModel::handlePushMessage)
      ?: QuizNotificationHelper.extractTargetUrl(intent)?.let(viewModel::openTargetUrl)
  }
}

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
    try {
      enableEdgeToEdge()
    } catch (e: Throwable) {
      android.util.Log.w("MainActivity", "enableEdgeToEdge failed", e)
    }
    try {
      handleLaunchIntent(intent)
    } catch (e: Throwable) {
      android.util.Log.w("MainActivity", "handleLaunchIntent failed", e)
    }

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
    try {
      handleLaunchIntent(intent)
    } catch (e: Throwable) {
      android.util.Log.w("MainActivity", "handleLaunchIntent onNewIntent failed", e)
    }
  }

  private fun handleLaunchIntent(intent: Intent?) {
    try {
      QuizNotificationHelper.extractPushMessage(intent)?.let(viewModel::handlePushMessage)
        ?: QuizNotificationHelper.extractTargetUrl(intent)?.let(viewModel::openTargetUrl)
    } catch (e: Throwable) {
      android.util.Log.w("MainActivity", "extract intent target failed", e)
    }
  }
}

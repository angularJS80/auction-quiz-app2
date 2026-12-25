package com.auctionquiz.app.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object FcmTokenBus {
  private val _tokenFlow = MutableStateFlow<String?>(null)
  val tokenFlow: StateFlow<String?> = _tokenFlow.asStateFlow()

  fun publish(token: String?) {
    val sanitized = token?.trim()?.takeIf { it.isNotEmpty() } ?: return
    _tokenFlow.value = sanitized
  }
}

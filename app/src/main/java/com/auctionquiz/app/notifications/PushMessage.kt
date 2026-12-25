package com.auctionquiz.app.notifications

import java.util.UUID
import org.json.JSONObject

data class PushMessage(
  val id: String = UUID.randomUUID().toString(),
  val title: String?,
  val body: String?,
  val data: Map<String, String>,
  val targetUrl: String?,
  val source: Source,
) {
  enum class Source {
    RECEIVED,
    NOTIFICATION_TAP,
  }

  fun toJsonString(): String {
    return JSONObject()
      .apply {
        put("id", id)
        put("title", title ?: JSONObject.NULL)
        put("body", body ?: JSONObject.NULL)
        put("data", JSONObject(data))
        put("targetUrl", targetUrl ?: JSONObject.NULL)
        put("source", source.name.lowercase())
      }
      .toString()
  }
}

object PushMessageBus {
  private val _messageFlow = kotlinx.coroutines.flow.MutableStateFlow<PushMessage?>(null)
  val messageFlow: kotlinx.coroutines.flow.StateFlow<PushMessage?> = _messageFlow

  fun publish(message: PushMessage) {
    _messageFlow.value = message
  }
}

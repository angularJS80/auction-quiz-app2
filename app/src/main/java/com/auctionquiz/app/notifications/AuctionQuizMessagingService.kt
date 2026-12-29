package com.auctionquiz.app.notifications

import com.auctionquiz.app.data.DeviceIdentityStore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class AuctionQuizMessagingService : FirebaseMessagingService() {

  override fun onNewToken(token: String) {
    super.onNewToken(token)
    DeviceIdentityStore(applicationContext).saveFcmToken(token)
    FcmTokenBus.publish(token)
  }

  override fun onMessageReceived(remoteMessage: RemoteMessage) {
    super.onMessageReceived(remoteMessage)
    val data = remoteMessage.data
    val title = remoteMessage.notification?.title ?: data["title"]
    val body = remoteMessage.notification?.body ?: data["body"] ?: data["message"]
    val rawUrl = QuizNotificationHelper.extractTargetUrlFromData(data)

    PushMessageBus.publish(
      PushMessage(
        title = title,
        body = body,
        data = data,
        targetUrl = rawUrl?.let(QuizNotificationHelper::resolveSafeQuizUrl),
        source = PushMessage.Source.RECEIVED,
      )
    )

    if (title.isNullOrBlank() && body.isNullOrBlank()) {
      return
    }

    QuizNotificationHelper.showPushNotification(
      context = applicationContext,
      title = title,
      body = body,
      data = data,
      rawTargetUrl = rawUrl,
      remoteMessageFrom = remoteMessage.from,
    )
  }
}

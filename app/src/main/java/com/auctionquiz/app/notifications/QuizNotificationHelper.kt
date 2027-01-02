package com.auctionquiz.app.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.auctionquiz.app.MainActivity
import com.auctionquiz.app.R
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject

data class TopicChannelStatus(
  val fcmTopic: String,
  val channelId: String,
  val name: String,
  val enabled: Boolean,
  val importance: Int,
)

object QuizNotificationHelper {
  const val QUIZ_HOST = "auction-quiz.unbone80.workers.dev"
  const val QUIZ_URL = "https://$QUIZ_HOST"
  const val CHANNEL_ID = "auction_quiz_notifications"
  const val EXTRA_FROM_NOTIFICATION = "extra_from_notification"
  const val EXTRA_TARGET_URL = "extra_target_url"
  const val EXTRA_PUSH_TITLE = "extra_push_title"
  const val EXTRA_PUSH_BODY = "extra_push_body"
  const val EXTRA_PUSH_DATA = "extra_push_data"

  private const val KEY_URL = "url"
  private const val KEY_LINK = "link"
  private const val KEY_TARGET_URL = "targetUrl"

  private val notificationIdCounter = AtomicInteger(1000)

  fun hasNotificationPermission(context: Context): Boolean {
    return try {
      val notificationsEnabled =
        NotificationManagerCompat.from(context.applicationContext).areNotificationsEnabled()
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val runtimeGranted =
          ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        runtimeGranted && notificationsEnabled
      } else {
        notificationsEnabled
      }
    } catch (_: Throwable) {
      false
    }
  }

  fun isNotificationPermissionPromptEnabled(rawValue: String?): Boolean {
    val normalized = rawValue?.trim()?.lowercase().orEmpty()
    if (normalized.isEmpty()) return true
    return normalized !in setOf("false", "0", "no", "off", "n", "disabled")
  }

  fun getTopicChannelStatuses(context: Context): List<TopicChannelStatus> {
    val appNotificationsEnabled = hasNotificationPermission(context)
    val cachedTopics = FcmTopicStore(context).getCachedTopics().filter { it.active && isValidFcmTopic(it.fcmTopic) }
    val sortOrderByTopic = cachedTopics.mapIndexed { index, item -> item.fcmTopic to index }.toMap()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
          ?: return emptyList()
      return manager.notificationChannels
        .filter { it.id.startsWith(TOPIC_CHANNEL_PREFIX) }
        .map { channel ->
          val fcmTopic = channel.id.removePrefix(TOPIC_CHANNEL_PREFIX)
          val enabled =
            appNotificationsEnabled && channel.importance != NotificationManager.IMPORTANCE_NONE
          TopicChannelStatus(
            fcmTopic = fcmTopic,
            channelId = channel.id,
            name = channel.name?.toString().orEmpty().ifBlank { fcmTopic },
            enabled = enabled,
            importance = channel.importance,
          )
        }
        .sortedWith(
          compareBy(
            { sortOrderByTopic[it.fcmTopic] ?: Int.MAX_VALUE },
            { it.fcmTopic },
          )
        )
    }

    return cachedTopics.map { topic ->
      TopicChannelStatus(
        fcmTopic = topic.fcmTopic,
        channelId = topicChannelId(topic.fcmTopic),
        name = topic.label.ifBlank { topic.fcmTopic },
        enabled = appNotificationsEnabled,
        importance = NotificationManagerCompat.IMPORTANCE_HIGH,
      )
    }
  }

  fun buildPermissionChangeSignature(context: Context): String {
    val granted = hasNotificationPermission(context)
    val channelStates =
      getTopicChannelStatuses(context)
        .joinToString(",") { "${it.fcmTopic}:${it.enabled}:${it.importance}" }
    return "$granted|$channelStates"
  }

  private const val TOPIC_CHANNEL_PREFIX = "auction_quiz_topic_"

  fun topicChannelId(fcmTopic: String): String {
    return "$TOPIC_CHANNEL_PREFIX${fcmTopic.trim()}"
  }

  fun ensureNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      try {
        val manager =
          context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val cachedTopics = FcmTopicStore(context).getCachedTopics()
        if (cachedTopics.isNotEmpty()) {
          registerTopicChannels(manager, cachedTopics)
        } else if (manager.notificationChannels.any { it.id.startsWith(TOPIC_CHANNEL_PREFIX) }) {
          runCatching { manager.deleteNotificationChannel(CHANNEL_ID) }
        }
      } catch (e: Throwable) {
        android.util.Log.w("QuizNotificationHelper", "NotificationChannel creation failed", e)
      }
    }
  }

  fun syncTopicNotificationChannels(context: Context, topics: List<FcmTopicItem>) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      try {
        val manager =
          context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        registerTopicChannels(manager, topics)
      } catch (e: Throwable) {
        android.util.Log.w("QuizNotificationHelper", "Topic NotificationChannel sync failed", e)
      }
    }
  }

  private fun createLegacyFallbackChannel(context: Context, manager: NotificationManager) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    if (manager.getNotificationChannel(CHANNEL_ID) == null) {
      val channel =
        NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
          )
          .apply {
            description = context.getString(R.string.notification_channel_description)
            enableVibration(true)
          }
      manager.createNotificationChannel(channel)
    }
  }

  private fun registerTopicChannels(manager: NotificationManager, topics: List<FcmTopicItem>) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val activeTopics = topics.filter { it.active && isValidFcmTopic(it.fcmTopic) }
    val activeTopicSet = activeTopics.map { topicChannelId(it.fcmTopic) }.toSet()

    // Prune stale topic channels left over from older backend topic versions
    manager.notificationChannels
      .filter { it.id.startsWith(TOPIC_CHANNEL_PREFIX) && it.id !in activeTopicSet }
      .forEach { staleChannel ->
        runCatching { manager.deleteNotificationChannel(staleChannel.id) }
      }

    // Remove the legacy general channel once backend topic channels are active
    if (activeTopics.isNotEmpty()) {
      runCatching { manager.deleteNotificationChannel(CHANNEL_ID) }
    }

    activeTopics.forEach { topic ->
      val channelId = topicChannelId(topic.fcmTopic)
      val channelName = topic.label.ifBlank { topic.fcmTopic }
      val channel =
        NotificationChannel(
            channelId,
            channelName,
            NotificationManager.IMPORTANCE_HIGH,
          )
          .apply {
            if (topic.description.isNotBlank()) {
              description = topic.description
            }
            enableVibration(true)
          }
      manager.createNotificationChannel(channel)
    }
  }

  fun resolveNotificationChannelId(
    context: Context,
    remoteMessageFrom: String?,
    data: Map<String, String>,
  ): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return CHANNEL_ID
    val manager =
      context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        ?: return CHANNEL_ID

    val topicFromSender =
      remoteMessageFrom?.trim()?.takeIf { it.startsWith("/topics/") }?.removePrefix("/topics/")
    val candidates =
      listOfNotNull(
        topicFromSender,
        data["fcmTopic"],
        data["topic"],
        data["topicCode"],
        data["code"],
      )

    for (rawCandidate in candidates) {
      val trimmed = rawCandidate.trim()
      if (!isValidFcmTopic(trimmed)) continue
      val candidateChannelId = topicChannelId(trimmed)
      if (manager.getNotificationChannel(candidateChannelId) != null) {
        return candidateChannelId
      }
    }

    val cachedTopicChannel =
      FcmTopicStore(context)
        .getCachedTopics()
        .asSequence()
        .filter { it.active && isValidFcmTopic(it.fcmTopic) }
        .map { topicChannelId(it.fcmTopic) }
        .firstOrNull { manager.getNotificationChannel(it) != null }
    if (cachedTopicChannel != null) {
      return cachedTopicChannel
    }

    val existingTopicChannel =
      manager.notificationChannels.firstOrNull { it.id.startsWith(TOPIC_CHANNEL_PREFIX) }?.id
    return existingTopicChannel ?: CHANNEL_ID
  }

  @SuppressLint("MissingPermission")
  fun showPushNotification(
    context: Context,
    title: String?,
    body: String?,
    data: Map<String, String>,
    rawTargetUrl: String?,
    remoteMessageFrom: String? = null,
  ): Boolean {
    if (!hasNotificationPermission(context)) {
      return false
    }

    ensureNotificationChannel(context)
    val channelId = resolveNotificationChannelId(context, remoteMessageFrom, data)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && channelId == CHANNEL_ID) {
      (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.let {
        createLegacyFallbackChannel(context, it)
      }
    }

    val safeUrl = resolveSafeQuizUrl(rawTargetUrl)
    val resolvedTitle =
      title?.trim()?.takeIf { it.isNotEmpty() }
        ?: context.getString(R.string.default_notification_title)
    val resolvedBody = body?.trim().orEmpty()

    val launchIntent =
      Intent(context, MainActivity::class.java).apply {
        flags =
          Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_FROM_NOTIFICATION, true)
        putExtra(EXTRA_TARGET_URL, safeUrl)
        putExtra(EXTRA_PUSH_TITLE, title)
        putExtra(EXTRA_PUSH_BODY, body)
        putExtra(EXTRA_PUSH_DATA, JSONObject(data).toString())
      }

    val notificationId = notificationIdCounter.incrementAndGet()
    val pendingIntent =
      PendingIntent.getActivity(
        context,
        notificationId,
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val builder =
      NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.drawable.ic_notification_quiz)
        .setColor(ContextCompat.getColor(context, R.color.notification_accent))
        .setContentTitle(resolvedTitle)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setAutoCancel(true)
        .setContentIntent(pendingIntent)

    if (resolvedBody.isNotEmpty()) {
      builder.setContentText(resolvedBody)
      builder.setStyle(NotificationCompat.BigTextStyle().bigText(resolvedBody))
    }

    NotificationManagerCompat.from(context).notify(notificationId, builder.build())
    return true
  }

  private val FCM_TOPIC_REGEX = Regex("^[a-zA-Z0-9-_.~%]{1,900}$")

  fun isValidFcmTopic(topic: String?): Boolean {
    if (topic.isNullOrBlank()) return false
    return FCM_TOPIC_REGEX.matches(topic.trim())
  }

  fun isAllowedQuizOrigin(rawUrl: String?): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    return try {
      val uri = URI(rawUrl.trim())
      val scheme = uri.scheme?.lowercase()
      val host = uri.host?.lowercase()
      scheme == "https" && host == QUIZ_HOST && uri.userInfo == null
    } catch (_: Exception) {
      false
    }
  }

  fun resolveSafeQuizUrl(rawUrl: String?): String {
    if (rawUrl.isNullOrBlank()) return QUIZ_URL
    val trimmed = rawUrl.trim()
    return if (isAllowedQuizOrigin(trimmed)) trimmed else QUIZ_URL
  }

  fun extractTargetUrlFromData(data: Map<String, String>): String? {
    return data[EXTRA_TARGET_URL]
      ?: data[KEY_URL]
      ?: data[KEY_LINK]
      ?: data[KEY_TARGET_URL]
  }

  fun extractTargetUrl(intent: Intent?): String? {
    if (intent == null) return null
    val fromExtra =
      intent.getStringExtra(EXTRA_TARGET_URL)
        ?: intent.getStringExtra(KEY_URL)
        ?: intent.getStringExtra(KEY_LINK)
        ?: intent.getStringExtra(KEY_TARGET_URL)
    val fromNotification = intent.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false)
    val fromData = if (intent.action == Intent.ACTION_VIEW) intent.dataString else null
    val candidate = fromExtra ?: fromData
    return when {
      !candidate.isNullOrBlank() -> resolveSafeQuizUrl(candidate)
      fromNotification -> QUIZ_URL
      else -> null
    }
  }

  fun extractPushMessage(intent: Intent?): PushMessage? {
    if (intent?.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false) != true) return null
    val rawData = intent.getStringExtra(EXTRA_PUSH_DATA)
    val data = mutableMapOf<String, String>()
    try {
      val json = JSONObject(rawData ?: "{}")
      val keys = json.keys()
      while (keys.hasNext()) {
        val key = keys.next()
        data[key] = json.optString(key)
      }
    } catch (_: Exception) {
    }
    val rawTargetUrl = extractTargetUrlFromData(data) ?: intent.getStringExtra(EXTRA_TARGET_URL)
    return PushMessage(
      title = intent.getStringExtra(EXTRA_PUSH_TITLE),
      body = intent.getStringExtra(EXTRA_PUSH_BODY),
      data = data,
      targetUrl = rawTargetUrl?.let(::resolveSafeQuizUrl),
      source = PushMessage.Source.NOTIFICATION_TAP,
    )
  }
}

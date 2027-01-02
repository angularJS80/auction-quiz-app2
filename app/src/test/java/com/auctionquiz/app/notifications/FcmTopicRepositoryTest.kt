package com.auctionquiz.app.notifications

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FcmTopicRepositoryTest {

  private lateinit var context: Context
  private lateinit var store: FcmTopicStore

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    context.getSharedPreferences("auction_quiz_fcm_topics_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    store = FcmTopicStore(context)
  }

  @Test
  fun `parseResponse parses active topics sorted by sortOrder`() {
    val json =
      """
      {
        "ok": true,
        "topicRule": "FCM 토픽명은 공백 없이 영문·숫자·밑줄(_)·하이픈(-) 등([a-zA-Z0-9-_.~%]+)만 사용합니다.",
        "total": 2,
        "topics": [
          {
            "code": "today_question",
            "fcmTopic": "today_question",
            "label": "오늘의 문제 알림",
            "description": "새로운 오늘의 문제가 도착했을 때 알림을 받습니다.",
            "category": "quiz",
            "defaultEnabled": true,
            "consentRequired": true,
            "active": true,
            "sortOrder": 2
          },
          {
            "code": "comment",
            "fcmTopic": "comment",
            "label": "의견·답변 알림",
            "description": "문항에 새로운 의견·답변이 등록되었을 때 알림을 받습니다.",
            "category": "community",
            "defaultEnabled": true,
            "consentRequired": true,
            "active": true,
            "sortOrder": 1
          },
          {
            "code": "inactive_topic",
            "fcmTopic": "inactive_topic",
            "label": "비활성 알림",
            "active": false,
            "sortOrder": 3
          },
          {
            "code": "invalid_topic",
            "fcmTopic": "invalid topic with space",
            "label": "잘못된 토픽",
            "active": true,
            "sortOrder": 4
          }
        ]
      }
      """.trimIndent()

    val result = FcmTopicParser.parseResponse(json)
    assertTrue(result.isSuccess)
    val topics = result.getOrThrow()
    assertEquals(2, topics.size)
    assertEquals("comment", topics[0].fcmTopic)
    assertEquals("의견·답변 알림", topics[0].label)
    assertEquals("today_question", topics[1].fcmTopic)
    assertTrue(topics[0].defaultEnabled)
    assertTrue(topics[0].consentRequired)
  }

  @Test
  fun `parseResponse fails when ok is false`() {
    val result = FcmTopicParser.parseResponse("""{"ok":false,"topics":[]}""")
    assertTrue(result.isFailure)
  }

  @Test
  fun `store requests all topics on first launch and only newly added topics afterward`() {
    val initialTopics =
      listOf(
        FcmTopicItem(
          code = "comment",
          fcmTopic = "comment",
          label = "의견·답변 알림",
          description = "댓글 알림",
          category = "community",
          defaultEnabled = true,
          consentRequired = true,
          active = true,
          sortOrder = 1,
        ),
        FcmTopicItem(
          code = "today_question",
          fcmTopic = "today_question",
          label = "오늘의 문제 알림",
          description = "오늘의 문제",
          category = "quiz",
          defaultEnabled = true,
          consentRequired = true,
          active = true,
          sortOrder = 2,
        ),
      )

    // 1. First launch: requests consent for ALL active consentRequired topics
    val firstLaunchResult = store.resolveNewlyAddedTopics(initialTopics)
    assertTrue(firstLaunchResult.isInitialLaunch)
    assertEquals(
      listOf("comment", "today_question"),
      firstLaunchResult.newlyAddedConsentTopics.map { it.fcmTopic },
    )

    // User agrees to today_question and declines comment
    store.setDecisions(mapOf("today_question" to true, "comment" to false))
    assertTrue(store.hasAnyConsentedTopic())
    assertEquals(setOf("today_question"), store.getConsentedTopics())

    // 2. Subsequent launch with same topics -> nothing new to prompt
    val sameListResult = store.resolveNewlyAddedTopics(initialTopics)
    assertFalse(sameListResult.isInitialLaunch)
    assertTrue(sameListResult.newlyAddedConsentTopics.isEmpty())

    // 3. Backend removes one topic -> list shrank, not increased -> no prompt
    val shrunkResult = store.resolveNewlyAddedTopics(listOf(initialTopics[0]))
    assertTrue(shrunkResult.newlyAddedConsentTopics.isEmpty())

    // 4. Backend adds a brand-new topic "notice" and an auto topic "system_sync" -> prompt ONLY "notice"
    val expandedTopics =
      initialTopics +
        listOf(
          FcmTopicItem(
            code = "notice",
            fcmTopic = "notice",
            label = "공지사항 알림",
            description = "중요 공지",
            category = "system",
            defaultEnabled = true,
            consentRequired = true,
            active = true,
            sortOrder = 3,
          ),
          FcmTopicItem(
            code = "system_sync",
            fcmTopic = "system_sync",
            label = "시스템 동기화",
            description = "",
            category = "system",
            defaultEnabled = true,
            consentRequired = false,
            active = true,
            sortOrder = 4,
          ),
        )

    val expandedResult = store.resolveNewlyAddedTopics(expandedTopics)
    assertFalse(expandedResult.isInitialLaunch)
    assertEquals(listOf("notice"), expandedResult.newlyAddedConsentTopics.map { it.fcmTopic })
    assertEquals(listOf("system_sync"), expandedResult.newlyAddedAutoTopics.map { it.fcmTopic })
    assertNull(store.getDecision("notice"))

    // 5. User consents to "notice" -> marked known + consented, next launch does not prompt again
    store.setDecisions(mapOf("notice" to true))
    assertEquals(true, store.getDecision("notice"))
    assertEquals(setOf("today_question", "notice"), store.getConsentedTopics())
    assertTrue(store.resolveNewlyAddedTopics(expandedTopics).newlyAddedConsentTopics.isEmpty())
  }

  @Test
  fun `syncTopicNotificationChannels registers system channels with topic labels and routes messages`() {
    val topics =
      listOf(
        FcmTopicItem(
          code = "comment",
          fcmTopic = "comment",
          label = "의견·답변 알림",
          description = "문항에 새로운 의견·답변이 등록되었을 때 알림을 받습니다.",
          category = "community",
          defaultEnabled = true,
          consentRequired = true,
          active = true,
          sortOrder = 1,
        ),
        FcmTopicItem(
          code = "today_question",
          fcmTopic = "today_question",
          label = "오늘의 문제 알림",
          description = "새로운 오늘의 문제가 도착했을 때 알림을 받습니다.",
          category = "quiz",
          defaultEnabled = true,
          consentRequired = true,
          active = true,
          sortOrder = 2,
        ),
      )

    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.createNotificationChannel(
      android.app.NotificationChannel(
        QuizNotificationHelper.CHANNEL_ID,
        "365경매퀴즈 알림",
        NotificationManager.IMPORTANCE_HIGH,
      )
    )
    manager.createNotificationChannel(
      android.app.NotificationChannel(
        "auction_quiz_topic_old_removed",
        "이전 토픽",
        NotificationManager.IMPORTANCE_HIGH,
      )
    )

    store.saveCachedTopics(topics)
    assertEquals(2, store.getCachedTopics().size)

    QuizNotificationHelper.syncTopicNotificationChannels(context, topics)

    assertNull(manager.getNotificationChannel(QuizNotificationHelper.CHANNEL_ID))
    assertNull(manager.getNotificationChannel("auction_quiz_topic_old_removed"))

    val commentChannel = manager.getNotificationChannel("auction_quiz_topic_comment")
    assertNotNull(commentChannel)
    assertEquals("의견·답변 알림", commentChannel?.name?.toString())
    assertEquals("문항에 새로운 의견·답변이 등록되었을 때 알림을 받습니다.", commentChannel?.description)

    val todayChannel = manager.getNotificationChannel("auction_quiz_topic_today_question")
    assertNotNull(todayChannel)
    assertEquals("오늘의 문제 알림", todayChannel?.name?.toString())

    assertEquals(
      "auction_quiz_topic_comment",
      QuizNotificationHelper.resolveNotificationChannelId(context, "/topics/comment", emptyMap()),
    )
    assertEquals(
      "auction_quiz_topic_today_question",
      QuizNotificationHelper.resolveNotificationChannelId(
        context,
        null,
        mapOf("fcmTopic" to "today_question"),
      ),
    )
    assertEquals(
      "auction_quiz_topic_comment",
      QuizNotificationHelper.resolveNotificationChannelId(context, null, emptyMap()),
    )

    val statuses = QuizNotificationHelper.getTopicChannelStatuses(context)
    assertEquals(2, statuses.size)
    assertEquals(listOf("comment", "today_question"), statuses.map { it.fcmTopic })

    val signatureBefore = QuizNotificationHelper.buildPermissionChangeSignature(context)
    commentChannel?.importance = NotificationManager.IMPORTANCE_NONE
    manager.createNotificationChannel(commentChannel!!)
    val signatureAfter = QuizNotificationHelper.buildPermissionChangeSignature(context)
    assertFalse(signatureBefore == signatureAfter)
  }

  @Test
  fun `DeviceIdentityInfo serializes notificationChannels cleanly`() {
    val info =
      com.auctionquiz.app.data.DeviceIdentityInfo(
        deviceId = "dev-1",
        packageName = "com.auctionquiz.app",
        appVersion = "1.0",
        appVersionCode = 6,
        osVersion = "15",
        sdkInt = 35,
        deviceModel = "Pixel",
        fcmToken = null,
        fcmConfigured = false,
        notificationPermission = "granted",
        notificationChannels =
          listOf(
            TopicChannelStatus(
              fcmTopic = "comment",
              channelId = "auction_quiz_topic_comment",
              name = "의견·답변 알림",
              enabled = true,
              importance = NotificationManager.IMPORTANCE_HIGH,
            )
          ),
      )

    val json = org.json.JSONObject(info.toJsonString())
    val channels = json.getJSONArray("notificationChannels")
    assertEquals(1, channels.length())
    assertEquals("comment", channels.getJSONObject(0).getString("fcmTopic"))
    assertTrue(channels.getJSONObject(0).getBoolean("enabled"))
  }

  @Test
  fun `isNotificationPermissionPromptEnabled handles false variants whitespace and defaults`() {
    assertFalse(QuizNotificationHelper.isNotificationPermissionPromptEnabled("false"))
    assertFalse(QuizNotificationHelper.isNotificationPermissionPromptEnabled("FALSE"))
    assertFalse(QuizNotificationHelper.isNotificationPermissionPromptEnabled(" false \n"))
    assertFalse(QuizNotificationHelper.isNotificationPermissionPromptEnabled("0"))
    assertFalse(QuizNotificationHelper.isNotificationPermissionPromptEnabled("off"))
    assertFalse(QuizNotificationHelper.isNotificationPermissionPromptEnabled("no"))
    assertFalse(QuizNotificationHelper.isNotificationPermissionPromptEnabled("disabled"))

    assertTrue(QuizNotificationHelper.isNotificationPermissionPromptEnabled("true"))
    assertTrue(QuizNotificationHelper.isNotificationPermissionPromptEnabled("TRUE"))
    assertTrue(QuizNotificationHelper.isNotificationPermissionPromptEnabled(""))
    assertTrue(QuizNotificationHelper.isNotificationPermissionPromptEnabled("   "))
    assertTrue(QuizNotificationHelper.isNotificationPermissionPromptEnabled(null))
  }
}

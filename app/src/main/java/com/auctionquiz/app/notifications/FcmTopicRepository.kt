package com.auctionquiz.app.notifications

import android.content.Context
import android.content.SharedPreferences
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

data class FcmTopicItem(
  val code: String,
  val fcmTopic: String,
  val label: String,
  val description: String,
  val category: String,
  val defaultEnabled: Boolean,
  val consentRequired: Boolean,
  val active: Boolean,
  val sortOrder: Int,
)

object FcmTopicParser {

  fun parseResponse(rawJson: String): Result<List<FcmTopicItem>> {
    return runCatching {
      val trimmed = rawJson.trim()
      if (trimmed.isEmpty()) {
        throw IllegalArgumentException("Empty FCM topics response")
      }

      val topicsArray: JSONArray =
        if (trimmed.startsWith("[")) {
          JSONArray(trimmed)
        } else {
          val root = JSONObject(trimmed)
          if (root.has("ok") && !root.optBoolean("ok", true)) {
            throw IllegalStateException("FCM topics endpoint returned ok=false")
          }
          root.optJSONArray("topics") ?: JSONArray()
        }

      val parsed = mutableListOf<FcmTopicItem>()
      val seenTopics = HashSet<String>()

      for (index in 0 until topicsArray.length()) {
        val obj = topicsArray.optJSONObject(index) ?: continue
        val active = obj.optBoolean("active", true)
        if (!active) continue

        val rawTopic =
          obj.optString("fcmTopic").trim().ifEmpty { obj.optString("code").trim() }
        if (!QuizNotificationHelper.isValidFcmTopic(rawTopic)) continue
        if (!seenTopics.add(rawTopic)) continue

        val code = obj.optString("code").trim().ifEmpty { rawTopic }
        val label = obj.optString("label").trim().ifEmpty { code }
        val description = obj.optString("description").trim()
        val category = obj.optString("category").trim()
        val defaultEnabled = obj.optBoolean("defaultEnabled", true)
        val consentRequired = obj.optBoolean("consentRequired", true)
        val sortOrder = obj.optInt("sortOrder", index)

        parsed.add(
          FcmTopicItem(
            code = code,
            fcmTopic = rawTopic,
            label = label,
            description = description,
            category = category,
            defaultEnabled = defaultEnabled,
            consentRequired = consentRequired,
            active = active,
            sortOrder = sortOrder,
          )
        )
      }

      parsed.sortedBy { it.sortOrder }
    }
  }
}

data class NewlyAddedTopicsResult(
  val isInitialLaunch: Boolean,
  val newlyAddedConsentTopics: List<FcmTopicItem>,
  val newlyAddedAutoTopics: List<FcmTopicItem>,
)

class FcmTopicStore(context: Context) {

  private val prefs: SharedPreferences by lazy {
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  }

  @Synchronized
  fun getDecision(fcmTopic: String): Boolean? {
    val key = fcmTopic.trim()
    if (key.isEmpty()) return null
    val consented = prefs.getStringSet(KEY_CONSENTED_TOPICS, emptySet()).orEmpty()
    if (key in consented) return true
    val declined = prefs.getStringSet(KEY_DECLINED_TOPICS, emptySet()).orEmpty()
    if (key in declined) return false
    return null
  }

  @Synchronized
  fun setDecision(fcmTopic: String, consented: Boolean) {
    val key = fcmTopic.trim()
    if (key.isEmpty()) return
    setDecisions(mapOf(key to consented))
  }

  @Synchronized
  fun setDecisions(decisions: Map<String, Boolean>) {
    if (decisions.isEmpty()) return
    val consentedSet = prefs.getStringSet(KEY_CONSENTED_TOPICS, emptySet()).orEmpty().toMutableSet()
    val declinedSet = prefs.getStringSet(KEY_DECLINED_TOPICS, emptySet()).orEmpty().toMutableSet()
    val knownSet = prefs.getStringSet(KEY_KNOWN_TOPICS, emptySet()).orEmpty().toMutableSet()

    decisions.forEach { (rawTopic, agreed) ->
      val key = rawTopic.trim()
      if (key.isNotEmpty()) {
        knownSet.add(key)
        if (agreed) {
          consentedSet.add(key)
          declinedSet.remove(key)
        } else {
          declinedSet.add(key)
          consentedSet.remove(key)
        }
      }
    }

    prefs
      .edit()
      .putStringSet(KEY_CONSENTED_TOPICS, consentedSet)
      .putStringSet(KEY_DECLINED_TOPICS, declinedSet)
      .putStringSet(KEY_KNOWN_TOPICS, knownSet)
      .apply()
  }

  @Synchronized
  fun getConsentedTopics(): Set<String> {
    return prefs.getStringSet(KEY_CONSENTED_TOPICS, emptySet()).orEmpty().toSet()
  }

  @Synchronized
  fun hasAnyConsentedTopic(): Boolean {
    return prefs.getStringSet(KEY_CONSENTED_TOPICS, emptySet()).orEmpty().isNotEmpty()
  }

  @Synchronized
  fun hasAnyDecision(): Boolean {
    val consented = prefs.getStringSet(KEY_CONSENTED_TOPICS, emptySet()).orEmpty()
    val declined = prefs.getStringSet(KEY_DECLINED_TOPICS, emptySet()).orEmpty()
    return consented.isNotEmpty() || declined.isNotEmpty()
  }

  @Synchronized
  fun hasKnownTopicsSnapshot(): Boolean {
    return prefs.getBoolean(KEY_HAS_TOPICS_SNAPSHOT, false)
  }

  @Synchronized
  fun getKnownTopics(): Set<String> {
    return prefs.getStringSet(KEY_KNOWN_TOPICS, emptySet()).orEmpty().toSet()
  }

  @Synchronized
  fun markTopicsAsKnown(topics: Collection<String>, markSnapshotInitialized: Boolean = false) {
    val knownSet = prefs.getStringSet(KEY_KNOWN_TOPICS, emptySet()).orEmpty().toMutableSet()
    topics.forEach { raw ->
      val key = raw.trim()
      if (key.isNotEmpty()) {
        knownSet.add(key)
      }
    }
    prefs
      .edit()
      .putStringSet(KEY_KNOWN_TOPICS, knownSet)
      .apply {
        if (markSnapshotInitialized) {
          putBoolean(KEY_HAS_TOPICS_SNAPSHOT, true)
        }
      }
      .apply()
  }

  @Synchronized
  fun resolveNewlyAddedTopics(activeTopics: List<FcmTopicItem>): NewlyAddedTopicsResult {
    val activeOnly = activeTopics.filter { it.active }
    val isInitialLaunch = !hasAnyDecision()
    val known = getKnownTopics()
    val added = activeOnly.filter { it.fcmTopic !in known }

    if (!hasKnownTopicsSnapshot()) {
      prefs.edit().putBoolean(KEY_HAS_TOPICS_SNAPSHOT, true).apply()
    }

    if (added.isEmpty()) {
      return NewlyAddedTopicsResult(
        isInitialLaunch = isInitialLaunch,
        newlyAddedConsentTopics = emptyList(),
        newlyAddedAutoTopics = emptyList(),
      )
    }

    val alreadyDecided = added.filter { getDecision(it.fcmTopic) != null }
    if (alreadyDecided.isNotEmpty()) {
      markTopicsAsKnown(alreadyDecided.map { it.fcmTopic })
    }

    val autoTopics = added.filter { !it.consentRequired && getDecision(it.fcmTopic) == null }
    val consentTopics = added.filter { it.consentRequired && getDecision(it.fcmTopic) == null }
    return NewlyAddedTopicsResult(
      isInitialLaunch = isInitialLaunch,
      newlyAddedConsentTopics = consentTopics,
      newlyAddedAutoTopics = autoTopics,
    )
  }

  @Synchronized
  fun saveCachedTopics(topics: List<FcmTopicItem>) {
    val array = JSONArray()
    topics.forEach { item ->
      array.put(
        JSONObject().apply {
          put("code", item.code)
          put("fcmTopic", item.fcmTopic)
          put("label", item.label)
          put("description", item.description)
          put("category", item.category)
          put("defaultEnabled", item.defaultEnabled)
          put("consentRequired", item.consentRequired)
          put("active", item.active)
          put("sortOrder", item.sortOrder)
        }
      )
    }
    prefs.edit().putString(KEY_CACHED_TOPICS_JSON, array.toString()).apply()
  }

  @Synchronized
  fun getCachedTopics(): List<FcmTopicItem> {
    val raw = prefs.getString(KEY_CACHED_TOPICS_JSON, null)?.trim().orEmpty()
    if (raw.isEmpty()) return emptyList()
    return FcmTopicParser.parseResponse(raw).getOrDefault(emptyList())
  }

  companion object {
    private const val PREFS_NAME = "auction_quiz_fcm_topics_prefs"
    private const val KEY_CONSENTED_TOPICS = "consented_topics"
    private const val KEY_DECLINED_TOPICS = "declined_topics"
    private const val KEY_KNOWN_TOPICS = "known_topics"
    private const val KEY_HAS_TOPICS_SNAPSHOT = "has_topics_snapshot"
    private const val KEY_CACHED_TOPICS_JSON = "cached_topics_json"
  }
}

interface FcmTopicDataSource {
  fun fetchActiveTopics(): Result<List<FcmTopicItem>>
}

class HttpFcmTopicDataSource(
  private val endpointUrl: String = DEFAULT_TOPICS_ENDPOINT,
  private val connectTimeoutMs: Int = 8_000,
  private val readTimeoutMs: Int = 8_000,
) : FcmTopicDataSource {

  override fun fetchActiveTopics(): Result<List<FcmTopicItem>> {
    return runCatching {
      val connection =
        (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
          requestMethod = "GET"
          connectTimeout = connectTimeoutMs
          readTimeout = readTimeoutMs
          setRequestProperty("Accept", "application/json")
        }
      try {
        val statusCode = connection.responseCode
        val stream =
          if (statusCode in 200..299) {
            connection.inputStream
          } else {
            throw IllegalStateException("HTTP $statusCode fetching FCM topics")
          }
        val body =
          BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            reader.readText()
          }
        FcmTopicParser.parseResponse(body).getOrThrow()
      } finally {
        connection.disconnect()
      }
    }
  }

  companion object {
    const val DEFAULT_TOPICS_ENDPOINT =
      "https://auction-quiz-api.unbone80.workers.dev/api/fcm/topics?activeOnly=true"
  }
}

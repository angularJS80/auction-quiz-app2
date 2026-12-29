package com.auctionquiz.app.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.auctionquiz.app.BuildConfig
import com.auctionquiz.app.network.NetworkMonitor
import com.auctionquiz.app.notifications.QuizNotificationHelper
import com.auctionquiz.app.notifications.TopicChannelStatus
import com.google.firebase.FirebaseApp
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class DeviceIdentityInfo(
  val deviceId: String,
  val platform: String = "android",
  val packageName: String,
  val appVersion: String,
  val appVersionCode: Int,
  val osVersion: String,
  val sdkInt: Int,
  val deviceModel: String,
  val fcmToken: String?,
  val fcmConfigured: Boolean,
  val notificationPermission: String,
  val notificationChannels: List<TopicChannelStatus> = emptyList(),
  val isOnline: Boolean = true,
  val networkType: String = "none",
) {
  fun toJsonString(): String {
    val channelsJson =
      JSONArray().apply {
        notificationChannels.forEach { channel ->
          put(
            JSONObject().apply {
              put("fcmTopic", channel.fcmTopic)
              put("channelId", channel.channelId)
              put("name", channel.name)
              put("enabled", channel.enabled)
              put("importance", channel.importance)
            }
          )
        }
      }
    return JSONObject()
      .apply {
        put("deviceId", deviceId)
        put("platform", platform)
        put("packageName", packageName)
        put("appVersion", appVersion)
        put("appVersionCode", appVersionCode)
        put("osVersion", osVersion)
        put("sdkInt", sdkInt)
        put("deviceModel", deviceModel)
        put("fcmToken", fcmToken ?: JSONObject.NULL)
        put("fcmConfigured", fcmConfigured)
        put("notificationPermission", notificationPermission)
        put("notificationChannels", channelsJson)
        put("isOnline", isOnline)
        put("networkType", networkType)
      }
      .toString()
  }
}

class DeviceIdentityStore(private val context: Context) {

  private val prefs: SharedPreferences by lazy {
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  }

  @Synchronized
  fun getOrCreateDeviceId(): String {
    val existing = prefs.getString(KEY_DEVICE_ID, null)
    if (!existing.isNullOrBlank()) {
      return existing
    }
    val generated = UUID.randomUUID().toString()
    prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
    return generated
  }

  fun getFcmToken(): String? = prefs.getString(KEY_FCM_TOKEN, null)?.takeIf { it.isNotBlank() }

  fun saveFcmToken(token: String?) {
    val sanitized = token?.trim()?.takeIf { it.isNotEmpty() }
    prefs.edit().putString(KEY_FCM_TOKEN, sanitized).apply()
  }

  fun isFirebaseConfigured(): Boolean {
    return try {
      FirebaseApp.getApps(context).isNotEmpty()
    } catch (_: Exception) {
      false
    }
  }

  fun getDeviceInfo(hasNotificationPermission: Boolean): DeviceIdentityInfo {
    val networkStatus = NetworkMonitor.getCurrentStatus(context)
    return DeviceIdentityInfo(
      deviceId = getOrCreateDeviceId(),
      packageName = context.packageName,
      appVersion = BuildConfig.VERSION_NAME,
      appVersionCode = BuildConfig.VERSION_CODE,
      osVersion = Build.VERSION.RELEASE ?: "",
      sdkInt = Build.VERSION.SDK_INT,
      deviceModel = Build.MODEL ?: "",
      fcmToken = getFcmToken(),
      fcmConfigured = isFirebaseConfigured(),
      notificationPermission = if (hasNotificationPermission) "granted" else "denied",
      notificationChannels = QuizNotificationHelper.getTopicChannelStatuses(context),
      isOnline = networkStatus.online,
      networkType = networkStatus.networkType,
    )
  }

  companion object {
    private const val PREFS_NAME = "auction_quiz_device_prefs"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_FCM_TOKEN = "fcm_token"
  }
}

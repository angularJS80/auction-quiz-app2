package com.auctionquiz.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.webkit.WebViewClient
import com.auctionquiz.app.bridge.QuizWebBridge

data class NetworkStatus(
  val online: Boolean,
  val networkType: String,
) {
  fun toJsonString(
    reason: String,
    errorCode: Int? = null,
    errorDescription: String? = null,
    failingUrl: String? = null,
  ): String {
    val qNetworkType = QuizWebBridge.quoteJsonString(networkType)
    val qReason = QuizWebBridge.quoteJsonString(reason)
    val errorCodeJson = errorCode?.toString() ?: "null"
    val errorDescJson =
      if (errorDescription == null) "null" else QuizWebBridge.quoteJsonString(errorDescription)
    val failingUrlJson =
      if (failingUrl == null) "null" else QuizWebBridge.quoteJsonString(failingUrl)
    return """{"online":$online,"isOnline":$online,"networkType":$qNetworkType,"reason":$qReason,"errorCode":$errorCodeJson,"errorDescription":$errorDescJson,"failingUrl":$failingUrlJson}"""
  }
}

object NetworkMonitor {

  fun getCurrentStatus(context: Context): NetworkStatus {
    val cm =
      context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE)
        as? ConnectivityManager
        ?: return NetworkStatus(online = false, networkType = TYPE_NONE)

    val network = cm.activeNetwork ?: return NetworkStatus(online = false, networkType = TYPE_NONE)
    val capabilities =
      cm.getNetworkCapabilities(network)
        ?: return NetworkStatus(online = false, networkType = TYPE_NONE)

    return statusFromCapabilities(capabilities)
  }

  fun statusFromCapabilities(capabilities: NetworkCapabilities): NetworkStatus {
    val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    val isValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    val online = hasInternet && isValidated
    val networkType =
      if (!online) {
        TYPE_NONE
      } else {
        when {
          capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
          capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
          capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
          capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
          else -> "other"
        }
      }
    return NetworkStatus(online = online, networkType = networkType)
  }

  fun isNetworkErrorCode(errorCode: Int): Boolean {
    return errorCode == WebViewClient.ERROR_HOST_LOOKUP ||
      errorCode == WebViewClient.ERROR_CONNECT ||
      errorCode == WebViewClient.ERROR_TIMEOUT ||
      errorCode == WebViewClient.ERROR_IO ||
      errorCode == WebViewClient.ERROR_UNKNOWN
  }

  fun observe(
    context: Context,
    onStatusChanged: (NetworkStatus) -> Unit,
  ): () -> Unit {
    val appContext = context.applicationContext
    val cm =
      appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return {}
    val mainHandler = Handler(Looper.getMainLooper())

    val callback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          val status = getCurrentStatus(appContext)
          mainHandler.post { onStatusChanged(status) }
        }

        override fun onCapabilitiesChanged(
          network: Network,
          networkCapabilities: NetworkCapabilities,
        ) {
          val status = statusFromCapabilities(networkCapabilities)
          mainHandler.post { onStatusChanged(status) }
        }

        override fun onLost(network: Network) {
          val active = cm.activeNetwork
          val status =
            if (active == null || active == network) {
              NetworkStatus(online = false, networkType = TYPE_NONE)
            } else {
              cm.getNetworkCapabilities(active)?.let(::statusFromCapabilities)
                ?: NetworkStatus(online = false, networkType = TYPE_NONE)
            }
          mainHandler.post { onStatusChanged(status) }
        }

        override fun onUnavailable() {
          val status = NetworkStatus(online = false, networkType = TYPE_NONE)
          mainHandler.post { onStatusChanged(status) }
        }
      }

    return try {
      cm.registerDefaultNetworkCallback(callback)
      val stop: () -> Unit = {
        try {
          cm.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
        }
      }
      stop
    } catch (_: Exception) {
      {}
    }
  }

  private const val TYPE_NONE = "none"
}

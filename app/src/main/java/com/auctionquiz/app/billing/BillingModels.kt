package com.auctionquiz.app.billing

import org.json.JSONArray
import org.json.JSONObject

data class BillingProductItem(
  val productId: String,
  val title: String,
  val description: String,
  val productType: String, // "inapp" or "subs"
  val formattedPrice: String,
  val priceAmountMicros: Long,
  val priceCurrencyCode: String,
  val offerToken: String? = null,
  val originalJson: String? = null,
) {
  fun toJsonObject(): JSONObject {
    return JSONObject().apply {
      put("productId", productId)
      put("title", title)
      put("description", description)
      put("productType", productType)
      put("formattedPrice", formattedPrice)
      put("priceAmountMicros", priceAmountMicros)
      put("priceCurrencyCode", priceCurrencyCode)
      put("offerToken", offerToken ?: JSONObject.NULL)
      put("originalJson", originalJson ?: JSONObject.NULL)
    }
  }
}

data class BillingPurchaseItem(
  val orderId: String?,
  val productId: String,
  val purchaseToken: String,
  val purchaseTime: Long,
  val purchaseState: String, // "purchased", "pending", "unspecified"
  val isAcknowledged: Boolean,
  val isAutoRenewing: Boolean,
  val signature: String?,
  val originalJson: String?,
  val signatureVerified: Boolean,
) {
  fun toJsonObject(): JSONObject {
    return JSONObject().apply {
      put("orderId", orderId ?: JSONObject.NULL)
      put("productId", productId)
      put("purchaseToken", purchaseToken)
      put("purchaseTime", purchaseTime)
      put("purchaseState", purchaseState)
      put("isAcknowledged", isAcknowledged)
      put("isAutoRenewing", isAutoRenewing)
      put("signature", signature ?: JSONObject.NULL)
      put("originalJson", originalJson ?: JSONObject.NULL)
      put("signatureVerified", signatureVerified)
    }
  }
}

object BillingConfigParser {
  /**
   * Parses product IDs from either a JSON array string `["item1", "item2"]`
   * or a comma/whitespace-separated string `"item1, item2, item3"`.
   */
  fun parseProductIds(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    val trimmed = raw.trim()
    if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
      try {
        val jsonArray = JSONArray(trimmed)
        val result = mutableListOf<String>()
        for (i in 0 until jsonArray.length()) {
          val item = jsonArray.optString(i)?.trim().orEmpty()
          if (item.isNotEmpty()) {
            result.add(item)
          }
        }
        return result.distinct()
      } catch (_: Exception) {
        // Fall back to comma-separated parsing
      }
    }

    return trimmed
      .split(',', ';', '\n', '\r', ' ')
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .distinct()
  }
}

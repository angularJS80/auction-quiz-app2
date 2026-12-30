package com.auctionquiz.app.billing

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlayBillingTest {

  @Test
  fun `BillingConfigParser parses CSV string and JSON array correctly`() {
    // 1. Comma separated
    val csv = "point_100, point_500, hint_10, hint_10"
    val csvList = BillingConfigParser.parseProductIds(csv)
    assertEquals(listOf("point_100", "point_500", "hint_10"), csvList)

    // 2. JSON array string
    val jsonArray = """["pass_monthly", "pass_yearly", "pass_monthly"]"""
    val jsonList = BillingConfigParser.parseProductIds(jsonArray)
    assertEquals(listOf("pass_monthly", "pass_yearly"), jsonList)

    // 3. Null or blank
    assertTrue(BillingConfigParser.parseProductIds(null).isEmpty())
    assertTrue(BillingConfigParser.parseProductIds("   ").isEmpty())
  }

  @Test
  fun `BillingSecurity allows verification when public key is empty`() {
    // When no public key is present, verification is delegated to backend server
    assertTrue(BillingSecurity.verifyPurchase(null, "signedData", "sig"))
    assertTrue(BillingSecurity.verifyPurchase("", "signedData", "sig"))
    assertTrue(BillingSecurity.verifyPurchase("   ", "signedData", "sig"))

    // When public key is provided but data is empty, returns false
    assertFalse(BillingSecurity.verifyPurchase("abc", "", "sig"))
    assertFalse(BillingSecurity.verifyPurchase("abc", "data", null))
  }

  @Test
  fun `BillingProductItem serializes to clean JSON`() {
    val item =
      BillingProductItem(
        productId = "coin_100",
        title = "100 퀴즈 코인",
        description = "퀴즈 힌트 사용을 위한 코인",
        productType = "inapp",
        formattedPrice = "₩1,200",
        priceAmountMicros = 1200000000L,
        priceCurrencyCode = "KRW",
        offerToken = null,
      )

    val json = item.toJsonObject()
    assertEquals("coin_100", json.getString("productId"))
    assertEquals("100 퀴즈 코인", json.getString("title"))
    assertEquals("inapp", json.getString("productType"))
    assertEquals("₩1,200", json.getString("formattedPrice"))
    assertEquals("KRW", json.getString("priceCurrencyCode"))
    assertTrue(json.isNull("offerToken"))
  }

  @Test
  fun `BillingPurchaseItem serializes to clean JSON`() {
    val purchase =
      BillingPurchaseItem(
        orderId = "GPA.1234-5678",
        productId = "coin_100",
        purchaseToken = "tok_abc_123",
        purchaseTime = 1719999999L,
        purchaseState = "purchased",
        isAcknowledged = false,
        isAutoRenewing = false,
        signature = "sig_dummy",
        originalJson = """{"orderId":"GPA.1234-5678"}""",
        signatureVerified = true,
      )

    val json = purchase.toJsonObject()
    assertEquals("GPA.1234-5678", json.getString("orderId"))
    assertEquals("coin_100", json.getString("productId"))
    assertEquals("tok_abc_123", json.getString("purchaseToken"))
    assertEquals("purchased", json.getString("purchaseState"))
    assertTrue(json.getBoolean("signatureVerified"))
    assertFalse(json.getBoolean("isAcknowledged"))
  }

  private class RecordingBillingListener : BillingActionListener {
    val events = mutableListOf<String>()

    override fun onLaunchPurchase(productId: String, offerToken: String?, obfuscatedAccountId: String?) {
      events.add("purchase:$productId:${offerToken.orEmpty()}:${obfuscatedAccountId.orEmpty()}")
    }

    override fun onQueryProductDetails(customInappIds: List<String>?, customSubsIds: List<String>?) {
      events.add("query:${customInappIds?.joinToString(",")}:${customSubsIds?.joinToString(",")}")
    }

    override fun onConsumePurchase(purchaseToken: String) {
      events.add("consume:$purchaseToken")
    }

    override fun onAcknowledgePurchase(purchaseToken: String) {
      events.add("acknowledge:$purchaseToken")
    }

    override fun onQueryPurchases() {
      events.add("queryPurchases")
    }
  }

  @Test
  fun `PlayBillingBridge protects against unauthorized origins and dispatches calls on allowed origin`() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val manager = PlayBillingManager(context)
    val listener = RecordingBillingListener()
    val bridge = PlayBillingBridge(manager, listener) { null }

    // 1. Unauthorized origin calls are ignored
    bridge.purchase("coin_100")
    bridge.consumePurchase("tok_1")
    bridge.acknowledgePurchase("tok_2")
    bridge.queryPurchases()
    shadowOf(Looper.getMainLooper()).idle()
    assertTrue(listener.events.isEmpty())
    assertFalse(bridge.isBillingReady())
    assertEquals("{}", bridge.getConfiguredProductIds())

    // 2. Set allowed origin
    bridge.updateCurrentUrl("https://auction-quiz.unbone80.workers.dev/shop")
    val configured = JSONObject(bridge.getConfiguredProductIds())
    assertTrue(configured.has("inapp"))
    assertTrue(configured.has("subs"))

    bridge.purchase("coin_100", "offer_tok", "user_123")
    bridge.consumePurchase("tok_1")
    bridge.acknowledgePurchase("tok_2")
    bridge.queryPurchases()
    bridge.queryProductDetails("""["custom_item"]""")
    shadowOf(Looper.getMainLooper()).idle()

    assertEquals(
      listOf(
        "purchase:coin_100:offer_tok:user_123",
        "consume:tok_1",
        "acknowledge:tok_2",
        "queryPurchases",
        "query:custom_item:custom_item",
      ),
      listener.events,
    )
  }

  @Test
  fun `buildProductDetailsQueryGroups separates INAPP and SUBS so QueryProductDetailsParams build never throws`() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val manager = PlayBillingManager(context)

    val groups =
      manager.buildProductDetailsQueryGroups(
        inappIds = listOf("coin_100", "coin_100", "  ", "hint_10"),
        subsIds = listOf("pass_monthly", "coin_100", "pass_yearly"),
      )

    assertEquals(2, groups.size)
    assertEquals(com.android.billingclient.api.BillingClient.ProductType.INAPP, groups[0].first)
    assertEquals(2, groups[0].second.size)
    assertEquals(com.android.billingclient.api.BillingClient.ProductType.SUBS, groups[1].first)
    assertEquals(3, groups[1].second.size)

    // Verify real Play Billing 8.3.0 builder accepts every batch without throwing
    // IllegalArgumentException("All products should be of the same product type.")
    groups.forEach { (_, products) ->
      val params =
        com.android.billingclient.api.QueryProductDetailsParams.newBuilder()
          .setProductList(products)
          .build()
      assertTrue(params != null)
    }

    assertTrue(manager.buildProductDetailsQueryGroups(emptyList(), emptyList()).isEmpty())
  }

  @Test
  fun `PlayBillingBridge sanitizes undefined and null productType arguments`() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val manager = PlayBillingManager(context)
    val listener = RecordingBillingListener()
    val bridge = PlayBillingBridge(manager, listener) { null }
    bridge.updateCurrentUrl("https://auction-quiz.unbone80.workers.dev/shop")

    bridge.queryProductDetails("""["item_a"]""", "undefined")
    bridge.queryProductDetails("""["item_b"]""", "null")
    bridge.queryProductDetails("""["item_c"]""", "inapp")
    bridge.queryProductDetails("""["item_d"]""", "subs")
    shadowOf(Looper.getMainLooper()).idle()

    assertEquals(
      listOf(
        "query:item_a:item_a",
        "query:item_b:item_b",
        "query:item_c:null",
        "query:null:item_d",
      ),
      listener.events,
    )
  }
}

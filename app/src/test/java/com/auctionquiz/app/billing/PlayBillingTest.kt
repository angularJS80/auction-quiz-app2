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
  fun `BillingProductItem serializes options and purchaseOptionId to clean JSON`() {
    val option =
      BillingOfferOption(
        productType = "inapp",
        purchaseOptionId = "opt_pack_10",
        offerId = "offer_discount_10",
        offerToken = "tok_opt_10",
        formattedPrice = "₩1,200",
        priceAmountMicros = 1200000000L,
        priceCurrencyCode = "KRW",
      )
    val item =
      BillingProductItem(
        productId = "coin_100",
        title = "100 퀴즈 코인",
        description = "퀴즈 힌트 사용을 위한 코인",
        productType = "inapp",
        formattedPrice = "₩1,200",
        priceAmountMicros = 1200000000L,
        priceCurrencyCode = "KRW",
        offerToken = "tok_opt_10",
        purchaseOptionId = "opt_pack_10",
        offerId = "offer_discount_10",
        options = listOf(option),
      )

    val json = item.toJsonObject()
    assertEquals("coin_100", json.getString("productId"))
    assertEquals("100 퀴즈 코인", json.getString("title"))
    assertEquals("inapp", json.getString("productType"))
    assertEquals("₩1,200", json.getString("formattedPrice"))
    assertEquals("KRW", json.getString("priceCurrencyCode"))
    assertEquals("tok_opt_10", json.getString("offerToken"))
    assertEquals("opt_pack_10", json.getString("purchaseOptionId"))
    assertTrue(json.isNull("basePlanId"))
    assertEquals(1, json.getJSONArray("options").length())
    assertEquals(
      "opt_pack_10",
      json.getJSONArray("options").getJSONObject(0).getString("purchaseOptionId"),
    )
  }

  @Test
  fun `BillingPurchaseItem serializes selected option fields to clean JSON`() {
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
        products = listOf("coin_100"),
        quantity = 1,
        productType = "inapp",
        purchaseOptionId = "opt_pack_10",
        offerToken = "tok_opt_10",
      )

    val json = purchase.toJsonObject()
    assertEquals("GPA.1234-5678", json.getString("orderId"))
    assertEquals("coin_100", json.getString("productId"))
    assertEquals("tok_abc_123", json.getString("purchaseToken"))
    assertEquals("purchased", json.getString("purchaseState"))
    assertTrue(json.getBoolean("signatureVerified"))
    assertFalse(json.getBoolean("isAcknowledged"))
    assertEquals("inapp", json.getString("productType"))
    assertEquals("opt_pack_10", json.getString("purchaseOptionId"))
    assertEquals("tok_opt_10", json.getString("offerToken"))
    assertEquals(1, json.getInt("quantity"))
  }

  private class RecordingBillingListener : BillingActionListener {
    val events = mutableListOf<String>()

    override fun onLaunchPurchase(
      productId: String,
      productType: String?,
      purchaseOptionId: String?,
      offerToken: String?,
      obfuscatedAccountId: String?,
    ) {
      events.add(
        "purchase:$productId:${productType.orEmpty()}:${purchaseOptionId.orEmpty()}:${offerToken.orEmpty()}:${obfuscatedAccountId.orEmpty()}",
      )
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

    bridge.purchase("coin_100", "inapp", "offer_tok", "user_123")
    bridge.purchaseWithOption("quiz_magnifier", "opt_10", "offer_tok_opt")
    bridge.purchase("quiz_magnifier", "offer_tok_4", "user_456", "opt_4arg")
    bridge.purchase("quiz_pass", "offer_legacy_3", "user_789")
    bridge.consumePurchase("tok_1")
    bridge.acknowledgePurchase("tok_2")
    bridge.queryPurchases()
    bridge.queryProductDetails("""["custom_item"]""")
    shadowOf(Looper.getMainLooper()).idle()

    assertEquals(
      listOf(
        "purchase:coin_100:inapp::offer_tok:user_123",
        "purchase:quiz_magnifier::opt_10:offer_tok_opt:",
        "purchase:quiz_magnifier::opt_4arg:offer_tok_4:user_456",
        "purchase:quiz_pass:::offer_legacy_3:user_789",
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
      org.junit.Assert.assertNotNull(params)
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

  @Test
  fun `PlayBillingBridge builds already_owned and purchases sync JSON events`() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val manager = PlayBillingManager(context)
    val bridge = PlayBillingBridge(manager, RecordingBillingListener()) { null }
    val owned =
      BillingPurchaseItem(
        orderId = "GPA.9999-0001",
        productId = "quiz_magnifier",
        purchaseToken = "tok_owned_1",
        purchaseTime = 1720000000L,
        purchaseState = "purchased",
        isAcknowledged = false,
        isAutoRenewing = false,
        signature = "sig",
        originalJson = """{"orderId":"GPA.9999-0001"}""",
        signatureVerified = true,
        products = listOf("quiz_magnifier"),
        productType = "inapp",
        purchaseOptionId = "opt_default",
      )

    val purchaseScript =
      bridge.buildPurchaseResultScript(
        status = "already_owned",
        purchase = owned,
        error = "Item already owned.",
        responseCode = com.android.billingclient.api.BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED,
        reason = "item_already_owned",
        purchases = listOf(owned),
        productId = "quiz_magnifier",
      )
    assertTrue(purchaseScript.contains("auction-quiz-billing-purchase"))
    assertTrue(purchaseScript.contains("\"status\":\"already_owned\""))
    assertTrue(purchaseScript.contains("\"responseCode\":7"))
    assertTrue(purchaseScript.contains("\"reason\":\"item_already_owned\""))
    assertTrue(purchaseScript.contains("\"productId\":\"quiz_magnifier\""))
    assertTrue(purchaseScript.contains("\"purchaseToken\":\"tok_owned_1\""))

    val purchasesScript =
      bridge.buildPurchasesListScript(
        success = true,
        purchases = listOf(owned),
        error = null,
        reason = "item_already_owned",
        productId = "quiz_magnifier",
        responseCode = com.android.billingclient.api.BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED,
      )
    assertTrue(purchasesScript.contains("auction-quiz-billing-purchases"))
    assertTrue(purchasesScript.contains("\"success\":true"))
    assertTrue(purchasesScript.contains("\"reason\":\"item_already_owned\""))
    assertTrue(purchasesScript.contains("\"responseCode\":7"))
    assertTrue(purchasesScript.contains("\"productId\":\"quiz_magnifier\""))
    assertTrue(purchasesScript.contains("\"purchases\":["))
  }

  @Test
  fun `onPurchasesUpdated ITEM_ALREADY_OWNED runs queryPurchases on main thread and invokes callback`() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    var callbackInvoked = false
    var capturedCode = -1
    var capturedOnMain = false
    var capturedQuerySuccess = true
    var capturedPurchasesCount = -1
    var capturedError: String? = null
    var genericPurchaseEventCalled = false

    val manager =
      PlayBillingManager(
        context = context,
        onPurchaseEvent = { _, _, _ -> genericPurchaseEventCalled = true },
        onItemAlreadyOwned = { _, responseCode, _, querySuccess, purchases, error ->
          callbackInvoked = true
          capturedCode = responseCode
          capturedOnMain = Looper.myLooper() == Looper.getMainLooper()
          capturedQuerySuccess = querySuccess
          capturedPurchasesCount = purchases.size
          capturedError = error
        },
      )

    val alreadyOwnedResult =
      com.android.billingclient.api.BillingResult.newBuilder()
        .setResponseCode(com.android.billingclient.api.BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED)
        .setDebugMessage("Already owned")
        .build()

    // Simulate duplicate delivery (e.g. launchBillingFlow return + onPurchasesUpdated)
    var callCount = 0
    val countingManager =
      PlayBillingManager(
        context = context,
        onItemAlreadyOwned = { _, _, _, _, _, _ -> callCount++ },
      )
    countingManager.handleItemAlreadyOwned(alreadyOwnedResult, "quiz_magnifier")
    countingManager.handleItemAlreadyOwned(alreadyOwnedResult, "quiz_magnifier")
    shadowOf(Looper.getMainLooper()).idle()
    assertEquals(1, callCount)

    manager.onPurchasesUpdated(alreadyOwnedResult, null)
    shadowOf(Looper.getMainLooper()).idle()

    assertTrue(callbackInvoked)
    assertFalse(genericPurchaseEventCalled)
    assertEquals(com.android.billingclient.api.BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED, capturedCode)
    assertTrue(capturedOnMain)
    assertFalse(capturedQuerySuccess)
    assertEquals(0, capturedPurchasesCount)
    assertEquals("Play Billing is not connected.", capturedError)
  }
}

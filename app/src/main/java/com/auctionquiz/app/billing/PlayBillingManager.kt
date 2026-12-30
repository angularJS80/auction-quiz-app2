package com.auctionquiz.app.billing

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.auctionquiz.app.BuildConfig
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages Google Play BillingClient lifecycle, product queries, purchase flows,
 * consumption, and acknowledgment.
 */
class PlayBillingManager(
  private val context: Context,
  private val onBillingReadyChanged: (Boolean) -> Unit = {},
  private val onPurchaseEvent: (status: String, purchase: BillingPurchaseItem?, error: String?) -> Unit = { _, _, _ -> },
) : PurchasesUpdatedListener, BillingClientStateListener {

  private val mainHandler = Handler(Looper.getMainLooper())
  private val cachedProductDetails = ConcurrentHashMap<String, ProductDetails>()
  private val isConnected = AtomicBoolean(false)
  private val retryCount = AtomicInteger(0)
  private var isConnecting = false

  val inappProductIds: List<String> by lazy {
    val raw = runCatching { BuildConfig.PLAY_BILLING_INAPP_PRODUCT_IDS }.getOrNull()
    BillingConfigParser.parseProductIds(raw)
  }

  val subsProductIds: List<String> by lazy {
    val raw = runCatching { BuildConfig.PLAY_BILLING_SUBS_PRODUCT_IDS }.getOrNull()
    BillingConfigParser.parseProductIds(raw)
  }

  val publicKey: String by lazy {
    val raw = runCatching { BuildConfig.PLAY_BILLING_PUBLIC_KEY.trim() }.getOrDefault("")
    if (raw.equals("YOUR_PLAY_BILLING_PUBLIC_KEY", ignoreCase = true) || raw.equals("none", ignoreCase = true)) {
      ""
    } else {
      raw
    }
  }

  private val billingClient: BillingClient by lazy {
    BillingClient.newBuilder(context.applicationContext)
      .setListener(this)
      .enablePendingPurchases(
        PendingPurchasesParams.newBuilder()
          .enableOneTimeProducts()
          .build()
      )
      .enableAutoServiceReconnection()
      .build()
  }

  fun initialize() {
    startBillingConnection()
  }

  fun isReady(): Boolean = isConnected.get() && billingClient.isReady

  private fun startBillingConnection() {
    if (isConnected.get() || isConnecting) return
    isConnecting = true
    try {
      billingClient.startConnection(this)
    } catch (e: Throwable) {
      isConnecting = false
      Log.w(TAG, "Error starting Play Billing connection", e)
      scheduleConnectionRetry()
    }
  }

  override fun onBillingSetupFinished(billingResult: BillingResult) {
    isConnecting = false
    if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
      Log.i(TAG, "Google Play Billing setup successful.")
      isConnected.set(true)
      retryCount.set(0)
      mainHandler.post { onBillingReadyChanged(true) }

      // Warm up products cache for configured IDs
      queryConfiguredProductsInternal()
    } else {
      Log.w(TAG, "Google Play Billing setup failed with code: ${billingResult.responseCode} (${billingResult.debugMessage})")
      isConnected.set(false)
      mainHandler.post { onBillingReadyChanged(false) }
      scheduleConnectionRetry()
    }
  }

  override fun onBillingServiceDisconnected() {
    isConnecting = false
    isConnected.set(false)
    Log.w(TAG, "Google Play Billing service disconnected. Auto reconnection will handle recovery.")
    mainHandler.post { onBillingReadyChanged(false) }
  }

  private fun scheduleConnectionRetry() {
    val currentRetry = retryCount.incrementAndGet()
    if (currentRetry > MAX_RETRY_ATTEMPTS) {
      Log.w(TAG, "Exceeded max Play Billing connection retry attempts ($MAX_RETRY_ATTEMPTS).")
      return
    }
    val delayMs = (1000L * (1 shl (currentRetry - 1).coerceAtMost(5))).coerceAtMost(30000L)
    mainHandler.postDelayed({
      if (!isConnected.get()) {
        startBillingConnection()
      }
    }, delayMs)
  }

  override fun onPurchasesUpdated(billingResult: BillingResult, purchases: MutableList<Purchase>?) {
    when (billingResult.responseCode) {
      BillingClient.BillingResponseCode.OK -> {
        if (purchases.isNullOrEmpty()) {
          Log.i(TAG, "onPurchasesUpdated: OK with empty purchases list.")
          return
        }
        for (purchase in purchases) {
          handlePurchasedItem(purchase)
        }
      }
      BillingClient.BillingResponseCode.USER_CANCELED -> {
        Log.i(TAG, "Purchase canceled by user.")
        mainHandler.post {
          onPurchaseEvent("canceled", null, "User canceled the purchase.")
        }
      }
      else -> {
        val errorMessage = billingResult.debugMessage.ifBlank { "Billing error code ${billingResult.responseCode}" }
        Log.w(TAG, "Purchase failed: code=${billingResult.responseCode}, message=$errorMessage")
        mainHandler.post {
          onPurchaseEvent("failed", null, errorMessage)
        }
      }
    }
  }

  private fun handlePurchasedItem(purchase: Purchase) {
    val firstProductId = purchase.products.firstOrNull().orEmpty()
    val isVerified = BillingSecurity.verifyPurchase(publicKey, purchase.originalJson, purchase.signature)
    val stateString =
      when (purchase.purchaseState) {
        Purchase.PurchaseState.PURCHASED -> "purchased"
        Purchase.PurchaseState.PENDING -> "pending"
        else -> "unspecified"
      }

    val item =
      BillingPurchaseItem(
        orderId = purchase.orderId,
        productId = firstProductId,
        purchaseToken = purchase.purchaseToken,
        purchaseTime = purchase.purchaseTime,
        purchaseState = stateString,
        isAcknowledged = purchase.isAcknowledged,
        isAutoRenewing = purchase.isAutoRenewing,
        signature = purchase.signature,
        originalJson = purchase.originalJson,
        signatureVerified = isVerified,
      )

    mainHandler.post {
      onPurchaseEvent(stateString, item, if (!isVerified) "Signature verification failed" else null)
    }
  }

  private fun queryConfiguredProductsInternal() {
    queryProductDetails(
      customInappIds = inappProductIds,
      customSubsIds = subsProductIds,
      onResult = { _, _, _ -> },
    )
  }

  fun queryProductDetails(
    customInappIds: List<String>? = null,
    customSubsIds: List<String>? = null,
    onResult: (success: Boolean, products: List<BillingProductItem>, error: String?) -> Unit,
  ) {
    if (!isReady()) {
      startBillingConnection()
      onResult(false, emptyList(), "Google Play Billing is not connected yet.")
      return
    }

    val inappTargets = customInappIds ?: inappProductIds
    val subsTargets = customSubsIds ?: subsProductIds

    val productList = mutableListOf<QueryProductDetailsParams.Product>()
    inappTargets.filter { it.isNotBlank() }.forEach { id ->
      productList.add(
        QueryProductDetailsParams.Product.newBuilder()
          .setProductId(id)
          .setProductType(BillingClient.ProductType.INAPP)
          .build()
      )
    }
    subsTargets.filter { it.isNotBlank() }.forEach { id ->
      productList.add(
        QueryProductDetailsParams.Product.newBuilder()
          .setProductId(id)
          .setProductType(BillingClient.ProductType.SUBS)
          .build()
      )
    }

    if (productList.isEmpty()) {
      onResult(true, emptyList(), null)
      return
    }

    val params = QueryProductDetailsParams.newBuilder().setProductList(productList).build()

    billingClient.queryProductDetailsAsync(params) { billingResult, productDetailsResult ->
      if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
        val detailsList = productDetailsResult.productDetailsList
        val unfetchedList = productDetailsResult.unfetchedProductList
        if (unfetchedList.isNotEmpty()) {
          Log.w(
            TAG,
            "Unfetched products: " +
              unfetchedList.joinToString { "${it.productId}(status=${it.statusCode})" },
          )
        }
        val resultItems = mutableListOf<BillingProductItem>()
        for (details in detailsList) {
          cachedProductDetails[details.productId] = details
          val item = convertToBillingProductItem(details)
          resultItems.add(item)
        }
        mainHandler.post { onResult(true, resultItems, null) }
      } else {
        val msg = billingResult.debugMessage.ifBlank { "Query error code ${billingResult.responseCode}" }
        mainHandler.post { onResult(false, emptyList(), msg) }
      }
    }
  }

  private fun convertToBillingProductItem(details: ProductDetails): BillingProductItem {
    return if (details.productType == BillingClient.ProductType.SUBS) {
      val defaultOffer = details.subscriptionOfferDetails?.firstOrNull()
      val pricingPhase = defaultOffer?.pricingPhases?.pricingPhaseList?.firstOrNull()
      BillingProductItem(
        productId = details.productId,
        title = details.title,
        description = details.description,
        productType = "subs",
        formattedPrice = pricingPhase?.formattedPrice.orEmpty(),
        priceAmountMicros = pricingPhase?.priceAmountMicros ?: 0L,
        priceCurrencyCode = pricingPhase?.priceCurrencyCode.orEmpty(),
        offerToken = defaultOffer?.offerToken,
        originalJson = null,
      )
    } else {
      val offer = details.oneTimePurchaseOfferDetails
      BillingProductItem(
        productId = details.productId,
        title = details.title,
        description = details.description,
        productType = "inapp",
        formattedPrice = offer?.formattedPrice.orEmpty(),
        priceAmountMicros = offer?.priceAmountMicros ?: 0L,
        priceCurrencyCode = offer?.priceCurrencyCode.orEmpty(),
        offerToken = null,
        originalJson = null,
      )
    }
  }

  fun launchBillingFlow(
    activity: Activity,
    productId: String,
    offerToken: String? = null,
    obfuscatedAccountId: String? = null,
    onResult: (status: String, error: String?) -> Unit,
  ) {
    if (!isReady()) {
      startBillingConnection()
      onResult("failed", "Play Billing service is not ready. Please try again in a moment.")
      return
    }

    val details = cachedProductDetails[productId]
    if (details == null) {
      // Try to query this product first
      queryProductDetails(
        customInappIds = listOf(productId),
        customSubsIds = listOf(productId),
      ) { success, _, err ->
        if (success && cachedProductDetails.containsKey(productId)) {
          launchBillingFlow(activity, productId, offerToken, obfuscatedAccountId, onResult)
        } else {
          onResult("failed", err ?: "Product '$productId' not found in Google Play.")
        }
      }
      return
    }

    try {
      val productParamsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details)
      if (details.productType == BillingClient.ProductType.SUBS) {
        val resolvedOfferToken =
          offerToken?.takeIf { it.isNotBlank() }
            ?: details.subscriptionOfferDetails?.firstOrNull()?.offerToken
        if (resolvedOfferToken.isNullOrBlank()) {
          onResult("failed", "Missing required subscription offerToken for product '$productId'.")
          return
        }
        productParamsBuilder.setOfferToken(resolvedOfferToken)
      }

      val flowParamsBuilder =
        BillingFlowParams.newBuilder()
          .setProductDetailsParamsList(listOf(productParamsBuilder.build()))

      if (!obfuscatedAccountId.isNullOrBlank()) {
        flowParamsBuilder.setObfuscatedAccountId(obfuscatedAccountId.trim())
      }

      val result = billingClient.launchBillingFlow(activity, flowParamsBuilder.build())
      if (result.responseCode == BillingClient.BillingResponseCode.OK) {
        onResult("launched", null)
      } else {
        onResult("failed", result.debugMessage.ifBlank { "Launch billing error ${result.responseCode}" })
      }
    } catch (e: Exception) {
      Log.e(TAG, "launchBillingFlow exception", e)
      onResult("failed", e.message ?: "Failed to launch Google Play billing flow.")
    }
  }

  fun consumePurchase(purchaseToken: String, onResult: (Boolean, String?) -> Unit) {
    if (!isReady()) {
      onResult(false, "Play Billing is not connected.")
      return
    }
    val params = ConsumeParams.newBuilder().setPurchaseToken(purchaseToken.trim()).build()
    billingClient.consumeAsync(params) { result, _ ->
      val success = result.responseCode == BillingClient.BillingResponseCode.OK
      val error = if (success) null else result.debugMessage.ifBlank { "Consume error ${result.responseCode}" }
      mainHandler.post { onResult(success, error) }
    }
  }

  fun acknowledgePurchase(purchaseToken: String, onResult: (Boolean, String?) -> Unit) {
    if (!isReady()) {
      onResult(false, "Play Billing is not connected.")
      return
    }
    val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchaseToken.trim()).build()
    billingClient.acknowledgePurchase(params) { result ->
      val success = result.responseCode == BillingClient.BillingResponseCode.OK
      val error = if (success) null else result.debugMessage.ifBlank { "Acknowledge error ${result.responseCode}" }
      mainHandler.post { onResult(success, error) }
    }
  }

  fun queryPurchases(onResult: (Boolean, List<BillingPurchaseItem>, String?) -> Unit) {
    if (!isReady()) {
      onResult(false, emptyList(), "Play Billing is not connected.")
      return
    }

    val inappParams = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
    billingClient.queryPurchasesAsync(inappParams) { inappResult, inappPurchases ->
      val subsParams = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()
      billingClient.queryPurchasesAsync(subsParams) { subsResult, subsPurchases ->
        val totalPurchases = mutableListOf<Purchase>()
        if (inappResult.responseCode == BillingClient.BillingResponseCode.OK) {
          totalPurchases.addAll(inappPurchases)
        }
        if (subsResult.responseCode == BillingClient.BillingResponseCode.OK) {
          totalPurchases.addAll(subsPurchases)
        }

        val items = totalPurchases.map { p ->
          val pid = p.products.firstOrNull().orEmpty()
          val verified = BillingSecurity.verifyPurchase(publicKey, p.originalJson, p.signature)
          BillingPurchaseItem(
            orderId = p.orderId,
            productId = pid,
            purchaseToken = p.purchaseToken,
            purchaseTime = p.purchaseTime,
            purchaseState = if (p.purchaseState == Purchase.PurchaseState.PURCHASED) "purchased" else "pending",
            isAcknowledged = p.isAcknowledged,
            isAutoRenewing = p.isAutoRenewing,
            signature = p.signature,
            originalJson = p.originalJson,
            signatureVerified = verified,
          )
        }

        val anyOk = inappResult.responseCode == BillingClient.BillingResponseCode.OK ||
          subsResult.responseCode == BillingClient.BillingResponseCode.OK
        val error = if (anyOk) null else "Failed to query purchases."
        mainHandler.post { onResult(anyOk, items, error) }
      }
    }
  }

  fun getCachedProductItems(): List<BillingProductItem> {
    return cachedProductDetails.values.map { convertToBillingProductItem(it) }
  }

  fun destroy() {
    try {
      if (billingClient.isReady) {
        billingClient.endConnection()
      }
    } catch (_: Throwable) {
    }
  }

  companion object {
    private const val TAG = "PlayBillingManager"
    private const val MAX_RETRY_ATTEMPTS = 5
  }
}

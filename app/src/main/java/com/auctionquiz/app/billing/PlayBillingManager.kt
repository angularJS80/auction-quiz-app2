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

  fun isReady(): Boolean {
    if (!isConnected.get()) return false
    return try {
      billingClient.isReady
    } catch (t: Throwable) {
      Log.w(TAG, "Error checking BillingClient.isReady", t)
      false
    }
  }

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

  /**
   * Play Billing requires every QueryProductDetailsParams batch to contain
   * a single ProductType. Mixing INAPP and SUBS throws IllegalArgumentException.
   */
  internal fun buildProductDetailsQueryGroups(
    inappIds: List<String>,
    subsIds: List<String>,
  ): List<Pair<String, List<QueryProductDetailsParams.Product>>> {
    val groups = mutableListOf<Pair<String, List<QueryProductDetailsParams.Product>>>()
    val cleanInapp = inappIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val cleanSubs = subsIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    if (cleanInapp.isNotEmpty()) {
      val inappProducts =
        cleanInapp.map { id ->
          QueryProductDetailsParams.Product.newBuilder()
            .setProductId(id)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        }
      groups.add(BillingClient.ProductType.INAPP to inappProducts)
    }

    if (cleanSubs.isNotEmpty()) {
      val subsProducts =
        cleanSubs.map { id ->
          QueryProductDetailsParams.Product.newBuilder()
            .setProductId(id)
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        }
      groups.add(BillingClient.ProductType.SUBS to subsProducts)
    }

    return groups
  }

  fun queryProductDetails(
    customInappIds: List<String>? = null,
    customSubsIds: List<String>? = null,
    onResult: (success: Boolean, products: List<BillingProductItem>, error: String?) -> Unit,
  ) {
    if (!isReady()) {
      startBillingConnection()
      mainHandler.post {
        onResult(false, emptyList(), "Google Play Billing is not connected yet.")
      }
      return
    }

    val inappTargets = customInappIds ?: inappProductIds
    val subsTargets = customSubsIds ?: subsProductIds
    val queryGroups = buildProductDetailsQueryGroups(inappTargets, subsTargets)

    if (queryGroups.isEmpty()) {
      mainHandler.post { onResult(true, emptyList(), null) }
      return
    }

    val collectedItems = linkedMapOf<String, BillingProductItem>()
    val errors = mutableListOf<String>()
    var anySuccess = false

    fun runNext(index: Int) {
      if (index >= queryGroups.size) {
        val items = collectedItems.values.toList()
        val finalError = if (anySuccess || items.isNotEmpty()) null else errors.joinToString("; ").ifBlank { "Failed to query products." }
        mainHandler.post { onResult(anySuccess || items.isNotEmpty(), items, finalError) }
        return
      }

      if (!isReady()) {
        errors.add("Google Play Billing disconnected while querying products.")
        runNext(queryGroups.size)
        return
      }

      val (productType, products) = queryGroups[index]
      try {
        val params = QueryProductDetailsParams.newBuilder().setProductList(products).build()
        billingClient.queryProductDetailsAsync(params) { billingResult, productDetailsResult ->
          if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
            anySuccess = true
            val detailsList = productDetailsResult?.productDetailsList.orEmpty()
            val unfetchedList = productDetailsResult?.unfetchedProductList.orEmpty()
            if (unfetchedList.isNotEmpty()) {
              Log.w(
                TAG,
                "Unfetched $productType products: " +
                  unfetchedList.joinToString { "${it.productId}(status=${it.statusCode})" },
              )
            }
            for (details in detailsList) {
              cachedProductDetails[details.productId] = details
              val item = convertToBillingProductItem(details)
              collectedItems[details.productId] = item
            }
          } else {
            val msg = billingResult.debugMessage.ifBlank { "Query error code ${billingResult.responseCode}" }
            Log.w(TAG, "queryProductDetailsAsync failed for type=$productType: $msg")
            errors.add(msg)
          }
          runNext(index + 1)
        }
      } catch (t: Throwable) {
        val msg = t.message ?: "Unexpected error querying $productType products."
        Log.e(TAG, "queryProductDetailsAsync threw for type=$productType", t)
        errors.add(msg)
        runNext(index + 1)
      }
    }

    runNext(0)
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
    launchBillingFlowInternal(
      activity = activity,
      productId = productId.trim(),
      offerToken = offerToken,
      obfuscatedAccountId = obfuscatedAccountId,
      retryQueryIfMissing = true,
      onResult = onResult,
    )
  }

  private fun launchBillingFlowInternal(
    activity: Activity,
    productId: String,
    offerToken: String?,
    obfuscatedAccountId: String?,
    retryQueryIfMissing: Boolean,
    onResult: (status: String, error: String?) -> Unit,
  ) {
    if (productId.isEmpty()) {
      mainHandler.post { onResult("failed", "Product ID is empty.") }
      return
    }
    if (activity.isFinishing || activity.isDestroyed) {
      mainHandler.post { onResult("failed", "Host activity is no longer active.") }
      return
    }
    if (!isReady()) {
      startBillingConnection()
      mainHandler.post {
        onResult("failed", "Play Billing service is not ready. Please try again in a moment.")
      }
      return
    }

    val details = cachedProductDetails[productId]
    if (details == null) {
      if (!retryQueryIfMissing) {
        mainHandler.post { onResult("failed", "Product '$productId' not found in Google Play.") }
        return
      }
      // Query INAPP and SUBS separately to satisfy Play Billing's single-type batch rule.
      val queryInapp =
        if (!offerToken.isNullOrBlank()) emptyList() else listOf(productId)
      val querySubs = listOf(productId)
      queryProductDetails(
        customInappIds = queryInapp,
        customSubsIds = querySubs,
      ) { success, _, err ->
        if (success && cachedProductDetails.containsKey(productId)) {
          launchBillingFlowInternal(
            activity = activity,
            productId = productId,
            offerToken = offerToken,
            obfuscatedAccountId = obfuscatedAccountId,
            retryQueryIfMissing = false,
            onResult = onResult,
          )
        } else {
          mainHandler.post {
            onResult("failed", err ?: "Product '$productId' not found in Google Play.")
          }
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
          mainHandler.post {
            onResult("failed", "Missing required subscription offerToken for product '$productId'.")
          }
          return
        }
        productParamsBuilder.setOfferToken(resolvedOfferToken)
      }

      val flowParamsBuilder =
        BillingFlowParams.newBuilder()
          .setProductDetailsParamsList(listOf(productParamsBuilder.build()))

      if (!obfuscatedAccountId.isNullOrBlank()) {
        val sanitizedAccountId = obfuscatedAccountId.trim().take(MAX_OBFUSCATED_ACCOUNT_ID_LENGTH)
        flowParamsBuilder.setObfuscatedAccountId(sanitizedAccountId)
      }

      val result = billingClient.launchBillingFlow(activity, flowParamsBuilder.build())
      if (result.responseCode == BillingClient.BillingResponseCode.OK) {
        mainHandler.post { onResult("launched", null) }
      } else {
        val msg = result.debugMessage.ifBlank { "Launch billing error ${result.responseCode}" }
        mainHandler.post { onResult("failed", msg) }
      }
    } catch (t: Throwable) {
      Log.e(TAG, "launchBillingFlow exception", t)
      mainHandler.post {
        onResult("failed", t.message ?: "Failed to launch Google Play billing flow.")
      }
    }
  }

  fun consumePurchase(purchaseToken: String, onResult: (Boolean, String?) -> Unit) {
    if (!isReady()) {
      mainHandler.post { onResult(false, "Play Billing is not connected.") }
      return
    }
    try {
      val params = ConsumeParams.newBuilder().setPurchaseToken(purchaseToken.trim()).build()
      billingClient.consumeAsync(params) { result, _ ->
        val success = result.responseCode == BillingClient.BillingResponseCode.OK
        val error = if (success) null else result.debugMessage.ifBlank { "Consume error ${result.responseCode}" }
        mainHandler.post { onResult(success, error) }
      }
    } catch (t: Throwable) {
      Log.e(TAG, "consumePurchase exception", t)
      mainHandler.post { onResult(false, t.message ?: "Failed to consume purchase.") }
    }
  }

  fun acknowledgePurchase(purchaseToken: String, onResult: (Boolean, String?) -> Unit) {
    if (!isReady()) {
      mainHandler.post { onResult(false, "Play Billing is not connected.") }
      return
    }
    try {
      val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchaseToken.trim()).build()
      billingClient.acknowledgePurchase(params) { result ->
        val success = result.responseCode == BillingClient.BillingResponseCode.OK
        val error = if (success) null else result.debugMessage.ifBlank { "Acknowledge error ${result.responseCode}" }
        mainHandler.post { onResult(success, error) }
      }
    } catch (t: Throwable) {
      Log.e(TAG, "acknowledgePurchase exception", t)
      mainHandler.post { onResult(false, t.message ?: "Failed to acknowledge purchase.") }
    }
  }

  fun queryPurchases(onResult: (Boolean, List<BillingPurchaseItem>, String?) -> Unit) {
    if (!isReady()) {
      mainHandler.post { onResult(false, emptyList(), "Play Billing is not connected.") }
      return
    }

    fun finish(inappOk: Boolean, subsOk: Boolean, totalPurchases: List<Purchase>) {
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
      val anyOk = inappOk || subsOk
      val error = if (anyOk) null else "Failed to query purchases."
      mainHandler.post { onResult(anyOk, items, error) }
    }

    try {
      val inappParams = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
      billingClient.queryPurchasesAsync(inappParams) { inappResult, inappPurchases ->
        val totalPurchases = mutableListOf<Purchase>()
        val inappOk = inappResult.responseCode == BillingClient.BillingResponseCode.OK
        if (inappOk) {
          totalPurchases.addAll(inappPurchases)
        }
        if (!isReady()) {
          finish(inappOk, false, totalPurchases)
          return@queryPurchasesAsync
        }
        try {
          val subsParams = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()
          billingClient.queryPurchasesAsync(subsParams) { subsResult, subsPurchases ->
            val subsOk = subsResult.responseCode == BillingClient.BillingResponseCode.OK
            if (subsOk) {
              totalPurchases.addAll(subsPurchases)
            }
            finish(inappOk, subsOk, totalPurchases)
          }
        } catch (t: Throwable) {
          Log.e(TAG, "queryPurchases SUBS exception", t)
          finish(inappOk, false, totalPurchases)
        }
      }
    } catch (t: Throwable) {
      Log.e(TAG, "queryPurchases INAPP exception", t)
      mainHandler.post { onResult(false, emptyList(), t.message ?: "Failed to query purchases.") }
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
    private const val MAX_OBFUSCATED_ACCOUNT_ID_LENGTH = 64
  }
}

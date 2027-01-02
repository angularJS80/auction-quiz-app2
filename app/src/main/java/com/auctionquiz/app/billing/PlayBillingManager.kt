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
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject

/**
 * Manages Google Play BillingClient lifecycle, product queries, purchase flows,
 * consumption, acknowledgment, and backend IAP API synchronization.
 */
class PlayBillingManager(
  private val context: Context,
  private val onBillingReadyChanged: (Boolean) -> Unit = {},
  private val onPurchaseEvent: (status: String, purchase: BillingPurchaseItem?, error: String?) -> Unit = { _, _, _ -> },
  private val onItemAlreadyOwned: (
    productId: String?,
    responseCode: Int,
    matchedPurchase: BillingPurchaseItem?,
    querySuccess: Boolean,
    purchases: List<BillingPurchaseItem>,
    error: String?,
  ) -> Unit = { _, _, _, _, _, _ -> },
  internal val backendClient: PlayBillingBackendClient = PlayBillingBackendClient(),
  private val backendExecutor: Executor = Executors.newCachedThreadPool(),
  private val onPurchaseFinalized: ((BillingFinalizationResult) -> Unit)? = null,
  private val onAlreadyOwnedFinalized: ((
    productId: String?,
    responseCode: Int,
    matchedPurchase: BillingPurchaseItem?,
    querySuccess: Boolean,
    purchases: List<BillingPurchaseItem>,
    finalization: BillingFinalizationResult?,
    error: String?,
  ) -> Unit)? = null,
) : PurchasesUpdatedListener, BillingClientStateListener {

  private val mainHandler = Handler(Looper.getMainLooper())
  private val cachedProductDetails = ConcurrentHashMap<String, ProductDetails>()
  private val lastLaunchSelections = ConcurrentHashMap<String, SelectedLaunchOption>()
  @Volatile private var cachedPurchaseItems: List<BillingPurchaseItem> = emptyList()
  private val isConnected = AtomicBoolean(false)
  private val retryCount = AtomicInteger(0)
  private val alreadyOwnedInFlight = AtomicBoolean(false)
  @Volatile private var lastAttemptedProductId: String? = null
  private var isConnecting = false

  fun setAccessToken(token: String?) {
    backendClient.setAccessToken(token)
  }

  fun clearAccessToken() {
    backendClient.clearAccessToken()
  }

  fun hasAccessToken(): Boolean = backendClient.hasAccessToken()

  fun getCachedPurchaseItems(): List<BillingPurchaseItem> = cachedPurchaseItems

  private data class SelectedLaunchOption(
    val productType: String,
    val purchaseOptionId: String?,
    val offerToken: String?,
    val basePlanId: String?,
    val offerId: String?,
  )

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

      // Warm up products and owned purchases caches for configured IDs
      queryConfiguredProductsInternal()
      queryPurchases { _, _, _ -> }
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
        lastAttemptedProductId = null
        alreadyOwnedInFlight.set(false)
        if (purchases.isNullOrEmpty()) {
          Log.i(TAG, "onPurchasesUpdated: OK with empty purchases list.")
          return
        }
        for (purchase in purchases) {
          handlePurchasedItem(purchase)
        }
      }
      BillingClient.BillingResponseCode.USER_CANCELED -> {
        lastAttemptedProductId = null
        alreadyOwnedInFlight.set(false)
        Log.i(TAG, "Purchase canceled by user.")
        mainHandler.post {
          onPurchaseEvent("canceled", null, "User canceled the purchase.")
        }
      }
      BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
        Log.i(TAG, "ITEM_ALREADY_OWNED received in onPurchasesUpdated. Querying owned purchases on main thread.")
        handleItemAlreadyOwned(billingResult)
      }
      else -> {
        lastAttemptedProductId = null
        alreadyOwnedInFlight.set(false)
        val errorMessage = billingResult.debugMessage.ifBlank { "Billing error code ${billingResult.responseCode}" }
        Log.w(TAG, "Purchase failed: code=${billingResult.responseCode}, message=$errorMessage")
        mainHandler.post {
          onPurchaseEvent("failed", null, errorMessage)
        }
      }
    }
  }

  internal fun handleItemAlreadyOwned(
    billingResult: BillingResult,
    explicitProductId: String? = null,
  ) {
    if (!alreadyOwnedInFlight.compareAndSet(false, true)) {
      Log.d(TAG, "ITEM_ALREADY_OWNED handling already in flight; skipping duplicate query.")
      return
    }
    val targetProductId = explicitProductId?.takeIf { it.isNotBlank() } ?: lastAttemptedProductId
    val errorMessage = billingResult.debugMessage.ifBlank { "Item already owned." }
    mainHandler.post {
      queryPurchases { querySuccess, ownedPurchases, queryError ->
        alreadyOwnedInFlight.set(false)
        lastAttemptedProductId = null
        val matchedPurchase =
          targetProductId?.let { pid ->
            ownedPurchases.firstOrNull { it.productId == pid || pid in it.products }
          } ?: ownedPurchases.firstOrNull()
        if (targetProductId != null) {
          lastLaunchSelections.remove(targetProductId)
        }
        val finalError = if (querySuccess) errorMessage else (queryError ?: errorMessage)
        val finalizer = onAlreadyOwnedFinalized
        if (finalizer != null) {
          if (matchedPurchase != null && matchedPurchase.purchaseState == "purchased") {
            finalizePurchaseWithBackendAndPlay(
              item = matchedPurchase,
              status = "already_owned",
              reason = "item_already_owned",
              overrideAccessToken = null,
            ) { finalResult ->
              finalizer(
                targetProductId,
                billingResult.responseCode,
                finalResult.purchase,
                querySuccess,
                ownedPurchases,
                finalResult,
                finalResult.error ?: finalError,
              )
            }
          } else {
            finalizer(
              targetProductId,
              billingResult.responseCode,
              matchedPurchase,
              querySuccess,
              ownedPurchases,
              null,
              finalError,
            )
          }
        } else {
          onItemAlreadyOwned(
            targetProductId,
            billingResult.responseCode,
            matchedPurchase,
            querySuccess,
            ownedPurchases,
            finalError,
          )
        }
      }
    }
  }

  private fun handlePurchasedItem(purchase: Purchase) {
    val item = buildPurchaseItem(purchase, fallbackProductType = null)
    val finalizer = onPurchaseFinalized
    if (finalizer == null) {
      mainHandler.post {
        onPurchaseEvent(
          item.purchaseState,
          item,
          if (!item.signatureVerified) "Signature verification failed" else null,
        )
      }
      return
    }

    if (item.purchaseState != "purchased") {
      val errorMsg = if (!item.signatureVerified) "Signature verification failed" else null
      mainHandler.post {
        finalizer(
          BillingFinalizationResult(
            status = item.purchaseState,
            purchase = item,
            backendSynced = false,
            granted = false,
            consumed = false,
            acknowledged = item.isAcknowledged,
            alreadyProcessed = false,
            requiresAccessToken = false,
            httpStatus = null,
            error = errorMsg,
          ),
        )
      }
      return
    }

    finalizePurchaseWithBackendAndPlay(
      item = item,
      status = item.purchaseState,
      reason = null,
      overrideAccessToken = null,
    ) { finalResult ->
      finalizer(finalResult)
    }
  }

  private fun buildPurchaseItem(purchase: Purchase, fallbackProductType: String?): BillingPurchaseItem {
    val products = purchase.products.toList()
    val firstProductId = products.firstOrNull().orEmpty()
    val cachedDetails = cachedProductDetails[firstProductId]
    val launchSelection = lastLaunchSelections[firstProductId]
    val resolvedType =
      launchSelection?.productType
        ?: fallbackProductType
        ?: when (cachedDetails?.productType) {
          BillingClient.ProductType.SUBS -> "subs"
          BillingClient.ProductType.INAPP -> "inapp"
          else -> null
        }
    val isVerified = BillingSecurity.verifyPurchase(publicKey, purchase.originalJson, purchase.signature)
    val stateString =
      when (purchase.purchaseState) {
        Purchase.PurchaseState.PURCHASED -> "purchased"
        Purchase.PurchaseState.PENDING -> "pending"
        else -> "unspecified"
      }

    return BillingPurchaseItem(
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
      products = products,
      quantity = purchase.quantity,
      productType = resolvedType,
      purchaseOptionId = launchSelection?.purchaseOptionId,
      offerToken = launchSelection?.offerToken,
      basePlanId = launchSelection?.basePlanId,
      offerId = launchSelection?.offerId,
    )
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
            val detailsList = productDetailsResult.productDetailsList
            val unfetchedList = productDetailsResult.unfetchedProductList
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
      val offerOptions =
        details.subscriptionOfferDetails.orEmpty().map { offer ->
          val pricingPhase = offer.pricingPhases.pricingPhaseList.firstOrNull()
          BillingOfferOption(
            productType = "subs",
            purchaseOptionId = null,
            basePlanId = offer.basePlanId,
            offerId = offer.offerId,
            offerToken = offer.offerToken,
            formattedPrice = pricingPhase?.formattedPrice.orEmpty(),
            priceAmountMicros = pricingPhase?.priceAmountMicros ?: 0L,
            priceCurrencyCode = pricingPhase?.priceCurrencyCode.orEmpty(),
            offerTags = offer.offerTags?.filterNotNull().orEmpty(),
          )
        }
      val defaultOption = offerOptions.firstOrNull()
      BillingProductItem(
        productId = details.productId,
        title = details.title,
        description = details.description,
        productType = "subs",
        formattedPrice = defaultOption?.formattedPrice.orEmpty(),
        priceAmountMicros = defaultOption?.priceAmountMicros ?: 0L,
        priceCurrencyCode = defaultOption?.priceCurrencyCode.orEmpty(),
        offerToken = defaultOption?.offerToken,
        originalJson = null,
        purchaseOptionId = null,
        basePlanId = defaultOption?.basePlanId,
        offerId = defaultOption?.offerId,
        options = offerOptions,
      )
    } else {
      val rawOffers =
        details.oneTimePurchaseOfferDetailsList.orEmpty().ifEmpty {
          listOfNotNull(details.oneTimePurchaseOfferDetails)
        }
      val offerOptions =
        rawOffers.map { offer ->
          val rental = offer.rentalDetails
          BillingOfferOption(
            productType = "inapp",
            purchaseOptionId = offer.purchaseOptionId,
            basePlanId = null,
            offerId = offer.offerId,
            offerToken = offer.offerToken,
            formattedPrice = offer.formattedPrice,
            priceAmountMicros = offer.priceAmountMicros,
            priceCurrencyCode = offer.priceCurrencyCode,
            offerTags = offer.offerTags?.filterNotNull().orEmpty(),
            rentalPeriod = rental?.rentalPeriod,
            rentalExpirationPeriod = rental?.rentalExpirationPeriod,
          )
        }
      val defaultOffer = details.oneTimePurchaseOfferDetails
      val defaultOption =
        if (defaultOffer != null) {
          offerOptions.firstOrNull {
            (defaultOffer.offerToken != null && it.offerToken == defaultOffer.offerToken) ||
              (defaultOffer.purchaseOptionId != null && it.purchaseOptionId == defaultOffer.purchaseOptionId)
          } ?: offerOptions.firstOrNull()
        } else {
          offerOptions.firstOrNull()
        }
      BillingProductItem(
        productId = details.productId,
        title = details.title,
        description = details.description,
        productType = "inapp",
        formattedPrice = defaultOffer?.formattedPrice ?: defaultOption?.formattedPrice.orEmpty(),
        priceAmountMicros = defaultOffer?.priceAmountMicros ?: defaultOption?.priceAmountMicros ?: 0L,
        priceCurrencyCode = defaultOffer?.priceCurrencyCode ?: defaultOption?.priceCurrencyCode.orEmpty(),
        offerToken = defaultOffer?.offerToken ?: defaultOption?.offerToken,
        originalJson = null,
        purchaseOptionId = defaultOffer?.purchaseOptionId ?: defaultOption?.purchaseOptionId,
        basePlanId = null,
        offerId = defaultOffer?.offerId ?: defaultOption?.offerId,
        options = offerOptions,
      )
    }
  }

  fun launchBillingFlow(
    activity: Activity,
    productId: String,
    productType: String? = null,
    purchaseOptionId: String? = null,
    offerToken: String? = null,
    obfuscatedAccountId: String? = null,
    onResult: (status: String, error: String?) -> Unit,
  ) {
    launchBillingFlowInternal(
      activity = activity,
      productId = productId.trim(),
      productType = normalizeProductType(productType),
      purchaseOptionId = purchaseOptionId?.trim()?.takeIf { it.isNotEmpty() },
      offerToken = offerToken?.trim()?.takeIf { it.isNotEmpty() },
      obfuscatedAccountId = obfuscatedAccountId?.trim()?.takeIf { it.isNotEmpty() },
      retryQueryIfMissing = true,
      onResult = onResult,
    )
  }

  private fun launchBillingFlowInternal(
    activity: Activity,
    productId: String,
    productType: String?,
    purchaseOptionId: String?,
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
      // Query INAPP and SUBS separately or targeting the requested productType
      val queryInapp =
        when (productType) {
          "subs" -> emptyList()
          "inapp" -> listOf(productId)
          else -> if (!purchaseOptionId.isNullOrBlank()) listOf(productId) else if (!offerToken.isNullOrBlank()) emptyList() else listOf(productId)
        }
      val querySubs =
        when (productType) {
          "inapp" -> emptyList()
          "subs" -> listOf(productId)
          else -> listOf(productId)
        }
      queryProductDetails(
        customInappIds = queryInapp,
        customSubsIds = querySubs,
      ) { success, _, err ->
        if (success && cachedProductDetails.containsKey(productId)) {
          launchBillingFlowInternal(
            activity = activity,
            productId = productId,
            productType = productType,
            purchaseOptionId = purchaseOptionId,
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
      var resolvedOfferToken: String? = null
      var resolvedPurchaseOptionId: String? = purchaseOptionId
      var resolvedBasePlanId: String? = null
      var resolvedOfferId: String? = null
      val resolvedType =
        if (details.productType == BillingClient.ProductType.SUBS) "subs" else "inapp"

      if (details.productType == BillingClient.ProductType.SUBS) {
        val subsOffers = details.subscriptionOfferDetails.orEmpty()
        val matchedOffer =
          subsOffers.firstOrNull { !offerToken.isNullOrBlank() && it.offerToken == offerToken }
            ?: subsOffers.firstOrNull {
              !purchaseOptionId.isNullOrBlank() &&
                (it.offerId == purchaseOptionId || it.basePlanId == purchaseOptionId)
            }
            ?: subsOffers.firstOrNull()

        resolvedOfferToken = offerToken ?: matchedOffer?.offerToken?.takeIf { it.isNotBlank() }
        if (resolvedOfferToken.isNullOrBlank()) {
          mainHandler.post {
            onResult("failed", "Missing required subscription offerToken for product '$productId'.")
          }
          return
        }
        resolvedBasePlanId = matchedOffer?.basePlanId?.takeIf { it.isNotBlank() }
        resolvedOfferId = matchedOffer?.offerId?.takeIf { it.isNotBlank() }
        productParamsBuilder.setOfferToken(resolvedOfferToken)
      } else {
        val inappOffers =
          details.oneTimePurchaseOfferDetailsList.orEmpty().ifEmpty {
            listOfNotNull(details.oneTimePurchaseOfferDetails)
          }
        val matchedOffer =
          inappOffers.firstOrNull { !offerToken.isNullOrBlank() && it.offerToken == offerToken }
            ?: inappOffers.firstOrNull {
              !purchaseOptionId.isNullOrBlank() &&
                (it.purchaseOptionId == purchaseOptionId || it.offerId == purchaseOptionId)
            }
            ?: details.oneTimePurchaseOfferDetails
            ?: inappOffers.firstOrNull()

        resolvedOfferToken = offerToken ?: matchedOffer?.offerToken?.takeIf { it.isNotBlank() }
        resolvedPurchaseOptionId = matchedOffer?.purchaseOptionId?.takeIf { it.isNotBlank() } ?: purchaseOptionId
        resolvedOfferId = matchedOffer?.offerId?.takeIf { it.isNotBlank() }
        if (!resolvedOfferToken.isNullOrBlank()) {
          productParamsBuilder.setOfferToken(resolvedOfferToken)
        }
      }

      lastLaunchSelections[productId] =
        SelectedLaunchOption(
          productType = resolvedType,
          purchaseOptionId = resolvedPurchaseOptionId,
          offerToken = resolvedOfferToken,
          basePlanId = resolvedBasePlanId,
          offerId = resolvedOfferId,
        )

      val flowParamsBuilder =
        BillingFlowParams.newBuilder()
          .setProductDetailsParamsList(listOf(productParamsBuilder.build()))

      if (!obfuscatedAccountId.isNullOrBlank()) {
        val sanitizedAccountId = obfuscatedAccountId.take(MAX_OBFUSCATED_ACCOUNT_ID_LENGTH)
        flowParamsBuilder.setObfuscatedAccountId(sanitizedAccountId)
      }

      lastAttemptedProductId = productId
      alreadyOwnedInFlight.set(false)
      val result = billingClient.launchBillingFlow(activity, flowParamsBuilder.build())
      when (result.responseCode) {
        BillingClient.BillingResponseCode.OK -> {
          mainHandler.post { onResult("launched", null) }
        }
        BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
          val msg = result.debugMessage.ifBlank { "Item already owned." }
          Log.i(TAG, "ITEM_ALREADY_OWNED returned by launchBillingFlow for $productId. Querying owned purchases.")
          handleItemAlreadyOwned(result, explicitProductId = productId)
          mainHandler.post { onResult("already_owned", msg) }
        }
        else -> {
          lastLaunchSelections.remove(productId)
          lastAttemptedProductId = null
          val msg = result.debugMessage.ifBlank { "Launch billing error ${result.responseCode}" }
          mainHandler.post { onResult("failed", msg) }
        }
      }
    } catch (t: Throwable) {
      lastLaunchSelections.remove(productId)
      lastAttemptedProductId = null
      Log.e(TAG, "launchBillingFlow exception", t)
      mainHandler.post {
        onResult("failed", t.message ?: "Failed to launch Google Play billing flow.")
      }
    }
  }

  fun finalizePurchaseByToken(
    purchaseToken: String,
    productId: String? = null,
    productType: String? = null,
    orderId: String? = null,
    reason: String? = "manual_finalize",
    overrideAccessToken: String? = null,
    onResult: (BillingFinalizationResult) -> Unit,
  ) {
    val cleanToken = purchaseToken.trim()
    val normalizedType = normalizeProductType(productType)
    val item =
      BillingPurchaseItem(
        orderId = orderId?.trim()?.takeIf { it.isNotEmpty() },
        productId = productId?.trim().orEmpty(),
        purchaseToken = cleanToken,
        purchaseTime = 0L,
        purchaseState = "purchased",
        isAcknowledged = false,
        isAutoRenewing = normalizedType == "subs",
        signature = null,
        originalJson = null,
        signatureVerified = true,
        products = listOfNotNull(productId?.trim()?.takeIf { it.isNotEmpty() }),
        productType = normalizedType,
      )
    finalizePurchaseWithBackendAndPlay(
      item = item,
      status = "purchased",
      reason = reason,
      overrideAccessToken = overrideAccessToken,
      onResult = onResult,
    )
  }

  internal fun finalizePurchaseWithBackendAndPlay(
    item: BillingPurchaseItem,
    status: String,
    reason: String?,
    overrideAccessToken: String?,
    onResult: (BillingFinalizationResult) -> Unit,
  ) {
    if (!item.signatureVerified && publicKey.isNotBlank()) {
      mainHandler.post {
        onResult(
          BillingFinalizationResult(
            status = status,
            purchase = item,
            backendSynced = false,
            granted = false,
            consumed = false,
            acknowledged = item.isAcknowledged,
            alreadyProcessed = false,
            requiresAccessToken = false,
            httpStatus = null,
            error = "Signature verification failed",
            reason = reason,
          ),
        )
      }
      return
    }

    val effectiveToken = PlayBillingBackendClient.sanitizeAccessToken(overrideAccessToken) ?: backendClient.getAccessTokenOrNull()
    if (effectiveToken.isNullOrBlank()) {
      mainHandler.post {
        onResult(
          BillingFinalizationResult(
            status = status,
            purchase = item,
            backendSynced = false,
            granted = false,
            consumed = false,
            acknowledged = item.isAcknowledged,
            alreadyProcessed = false,
            requiresAccessToken = true,
            httpStatus = null,
            error = "로그인이 필요합니다. 웹에서 accessToken을 전달해 주세요.",
            reason = reason,
          ),
        )
      }
      return
    }

    backendExecutor.execute {
      val sku = item.productId.trim().takeIf { it.isNotEmpty() }
      val grantRes =
        backendClient.grantQuota(
          purchaseToken = item.purchaseToken,
          sku = sku,
          productId = sku,
          productType = item.productType,
          orderId = item.orderId,
          reason = reason,
          source = "android_app",
          overrideAccessToken = effectiveToken,
        )

      if (!grantRes.ok) {
        mainHandler.post {
          onResult(
            BillingFinalizationResult(
              status = status,
              purchase = item,
              backendSynced = false,
              granted = false,
              consumed = false,
              acknowledged = item.isAcknowledged,
              alreadyProcessed = grantRes.alreadyProcessed,
              requiresAccessToken = grantRes.requiresAccessToken,
              httpStatus = grantRes.httpStatus,
              error = grantRes.error,
              grantResponse = grantRes.rawJson,
              reason = reason,
            ),
          )
        }
        return@execute
      }

      val resolvedBackendType =
        grantRes.rawJson?.optString("productType")?.trim()?.takeIf { it.isNotEmpty() }
          ?: item.productType
      val isSubscription =
        resolvedBackendType.equals("subs", ignoreCase = true) ||
          resolvedBackendType.equals("subscription", ignoreCase = true)

      if (isSubscription) {
        if (grantRes.isAcknowledged && !grantRes.playFinalizeFailed) {
          mainHandler.post {
            onResult(
              BillingFinalizationResult(
                status = status,
                purchase = item.copy(isAcknowledged = true),
                backendSynced = true,
                granted = true,
                consumed = false,
                acknowledged = true,
                alreadyProcessed = grantRes.alreadyProcessed,
                requiresAccessToken = false,
                httpStatus = grantRes.httpStatus,
                error = null,
                grantResponse = grantRes.rawJson,
                reason = reason,
              ),
            )
          }
          return@execute
        }

        val ackRes =
          backendClient.acknowledgePurchase(
            purchaseToken = item.purchaseToken,
            sku = sku,
            productId = sku,
            productType = "subscription",
            overrideAccessToken = effectiveToken,
          )

        if (ackRes.ok && ackRes.isAcknowledged) {
          mainHandler.post {
            onResult(
              BillingFinalizationResult(
                status = status,
                purchase = item.copy(isAcknowledged = true),
                backendSynced = true,
                granted = true,
                consumed = false,
                acknowledged = true,
                alreadyProcessed = grantRes.alreadyProcessed,
                requiresAccessToken = false,
                httpStatus = ackRes.httpStatus,
                error = null,
                grantResponse = grantRes.rawJson,
                consumeResponse = ackRes.rawJson,
                reason = reason,
              ),
            )
          }
          return@execute
        }

        mainHandler.post {
          if (isReady()) {
            acknowledgePurchase(item.purchaseToken) { sdkSuccess, sdkError ->
              if (sdkSuccess) {
                backendExecutor.execute {
                  val synced =
                    backendClient.acknowledgePurchase(
                      purchaseToken = item.purchaseToken,
                      sku = sku,
                      productId = sku,
                      productType = "subscription",
                      overrideAccessToken = effectiveToken,
                    )
                  mainHandler.post {
                    onResult(
                      BillingFinalizationResult(
                        status = status,
                        purchase = item.copy(isAcknowledged = true),
                        backendSynced = synced.ok,
                        granted = true,
                        consumed = false,
                        acknowledged = true,
                        alreadyProcessed = grantRes.alreadyProcessed,
                        requiresAccessToken = synced.requiresAccessToken,
                        httpStatus = synced.httpStatus,
                        error = if (synced.ok) null else synced.error,
                        grantResponse = grantRes.rawJson,
                        consumeResponse = synced.rawJson ?: ackRes.rawJson,
                        reason = reason,
                      ),
                    )
                  }
                }
              } else {
                onResult(
                  BillingFinalizationResult(
                    status = status,
                    purchase = item,
                    backendSynced = false,
                    granted = true,
                    consumed = false,
                    acknowledged = false,
                    alreadyProcessed = grantRes.alreadyProcessed,
                    requiresAccessToken = ackRes.requiresAccessToken,
                    httpStatus = ackRes.httpStatus,
                    error = ackRes.error ?: sdkError,
                    grantResponse = grantRes.rawJson,
                    consumeResponse = ackRes.rawJson,
                    reason = reason,
                  ),
                )
              }
            }
          } else {
            onResult(
              BillingFinalizationResult(
                status = status,
                purchase = item,
                backendSynced = false,
                granted = true,
                consumed = false,
                acknowledged = false,
                alreadyProcessed = grantRes.alreadyProcessed,
                requiresAccessToken = ackRes.requiresAccessToken,
                httpStatus = ackRes.httpStatus,
                error = ackRes.error,
                grantResponse = grantRes.rawJson,
                consumeResponse = ackRes.rawJson,
                reason = reason,
              ),
            )
          }
        }
        return@execute
      }

      // One-time product (inapp): ensure Google Play consumption is finalized
      if (grantRes.isConsumed && !grantRes.playFinalizeFailed) {
        mainHandler.post {
          onResult(
            BillingFinalizationResult(
              status = status,
              purchase = item.copy(isAcknowledged = true),
              backendSynced = true,
              granted = true,
              consumed = true,
              acknowledged = true,
              alreadyProcessed = grantRes.alreadyProcessed,
              requiresAccessToken = false,
              httpStatus = grantRes.httpStatus,
              error = null,
              grantResponse = grantRes.rawJson,
              reason = reason,
            ),
          )
        }
        return@execute
      }

      val consumeRes =
        backendClient.consumePurchase(
          purchaseToken = item.purchaseToken,
          sku = sku,
          productId = sku,
          overrideAccessToken = effectiveToken,
        )

      if (consumeRes.ok && consumeRes.isConsumed) {
        mainHandler.post {
          onResult(
            BillingFinalizationResult(
              status = status,
              purchase = item.copy(isAcknowledged = true),
              backendSynced = true,
              granted = true,
              consumed = true,
              acknowledged = true,
              alreadyProcessed = grantRes.alreadyProcessed,
              requiresAccessToken = false,
              httpStatus = consumeRes.httpStatus,
              error = null,
              grantResponse = grantRes.rawJson,
              consumeResponse = consumeRes.rawJson,
              reason = reason,
            ),
          )
        }
        return@execute
      }

      mainHandler.post {
        if (isReady()) {
          consumePurchase(item.purchaseToken) { sdkSuccess, sdkError ->
            if (sdkSuccess) {
              backendExecutor.execute {
                val synced =
                  backendClient.consumePurchase(
                    purchaseToken = item.purchaseToken,
                    sku = sku,
                    productId = sku,
                    overrideAccessToken = effectiveToken,
                  )
                mainHandler.post {
                  onResult(
                    BillingFinalizationResult(
                      status = status,
                      purchase = item.copy(isAcknowledged = true),
                      backendSynced = synced.ok,
                      granted = true,
                      consumed = true,
                      acknowledged = true,
                      alreadyProcessed = grantRes.alreadyProcessed,
                      requiresAccessToken = synced.requiresAccessToken,
                      httpStatus = synced.httpStatus,
                      error = if (synced.ok) null else synced.error,
                      grantResponse = grantRes.rawJson,
                      consumeResponse = synced.rawJson ?: consumeRes.rawJson,
                      reason = reason,
                    ),
                  )
                }
              }
            } else {
              onResult(
                BillingFinalizationResult(
                  status = status,
                  purchase = item,
                  backendSynced = false,
                  granted = true,
                  consumed = false,
                  acknowledged = item.isAcknowledged,
                  alreadyProcessed = grantRes.alreadyProcessed,
                  requiresAccessToken = consumeRes.requiresAccessToken,
                  httpStatus = consumeRes.httpStatus,
                  error = consumeRes.error ?: sdkError,
                  grantResponse = grantRes.rawJson,
                  consumeResponse = consumeRes.rawJson,
                  reason = reason,
                ),
              )
            }
          }
        } else {
          onResult(
            BillingFinalizationResult(
              status = status,
              purchase = item,
              backendSynced = false,
              granted = true,
              consumed = false,
              acknowledged = item.isAcknowledged,
              alreadyProcessed = grantRes.alreadyProcessed,
              requiresAccessToken = consumeRes.requiresAccessToken,
              httpStatus = consumeRes.httpStatus,
              error = consumeRes.error,
              grantResponse = grantRes.rawJson,
              consumeResponse = consumeRes.rawJson,
              reason = reason,
            ),
          )
        }
      }
    }
  }

  fun consumePurchaseWithBackend(
    purchaseToken: String,
    productId: String? = null,
    overrideAccessToken: String? = null,
    onResult: (
      success: Boolean,
      consumed: Boolean,
      backendSynced: Boolean,
      requiresAccessToken: Boolean,
      httpStatus: Int?,
      response: JSONObject?,
      error: String?,
    ) -> Unit,
  ) {
    val cleanToken = purchaseToken.trim()
    val effectiveToken = PlayBillingBackendClient.sanitizeAccessToken(overrideAccessToken) ?: backendClient.getAccessTokenOrNull()
    if (effectiveToken.isNullOrBlank()) {
      mainHandler.post {
        onResult(false, false, false, true, null, null, "로그인이 필요합니다. 웹에서 accessToken을 전달해 주세요.")
      }
      return
    }

    backendExecutor.execute {
      val sku = productId?.trim()?.takeIf { it.isNotEmpty() }
      val res =
        backendClient.consumePurchase(
          purchaseToken = cleanToken,
          sku = sku,
          productId = sku,
          overrideAccessToken = effectiveToken,
        )

      if (res.ok && res.isConsumed) {
        mainHandler.post {
          onResult(true, true, true, false, res.httpStatus, res.rawJson, null)
        }
        return@execute
      }

      if (res.requiresAccessToken || !res.ok) {
        mainHandler.post {
          onResult(false, false, false, res.requiresAccessToken, res.httpStatus, res.rawJson, res.error)
        }
        return@execute
      }

      mainHandler.post {
        if (isReady()) {
          consumePurchase(cleanToken) { sdkSuccess, sdkError ->
            if (sdkSuccess) {
              backendExecutor.execute {
                val synced =
                  backendClient.consumePurchase(
                    purchaseToken = cleanToken,
                    sku = sku,
                    productId = sku,
                    overrideAccessToken = effectiveToken,
                  )
                mainHandler.post {
                  onResult(
                    synced.ok || sdkSuccess,
                    true,
                    synced.ok,
                    synced.requiresAccessToken,
                    synced.httpStatus,
                    synced.rawJson ?: res.rawJson,
                    if (synced.ok) null else synced.error,
                  )
                }
              }
            } else {
              onResult(false, false, false, false, res.httpStatus, res.rawJson, sdkError ?: res.error)
            }
          }
        } else {
          onResult(false, false, false, false, res.httpStatus, res.rawJson, res.error ?: "Play Billing is not connected.")
        }
      }
    }
  }

  fun acknowledgePurchaseWithBackend(
    purchaseToken: String,
    productId: String? = null,
    productType: String? = null,
    overrideAccessToken: String? = null,
    onResult: (
      success: Boolean,
      acknowledged: Boolean,
      backendSynced: Boolean,
      requiresAccessToken: Boolean,
      httpStatus: Int?,
      response: JSONObject?,
      error: String?,
    ) -> Unit,
  ) {
    val cleanToken = purchaseToken.trim()
    val effectiveToken = PlayBillingBackendClient.sanitizeAccessToken(overrideAccessToken) ?: backendClient.getAccessTokenOrNull()
    if (effectiveToken.isNullOrBlank()) {
      mainHandler.post {
        onResult(false, false, false, true, null, null, "로그인이 필요합니다. 웹에서 accessToken을 전달해 주세요.")
      }
      return
    }

    backendExecutor.execute {
      val sku = productId?.trim()?.takeIf { it.isNotEmpty() }
      val res =
        backendClient.acknowledgePurchase(
          purchaseToken = cleanToken,
          sku = sku,
          productId = sku,
          productType = productType,
          overrideAccessToken = effectiveToken,
        )

      if (res.ok && res.isAcknowledged) {
        mainHandler.post {
          onResult(true, true, true, false, res.httpStatus, res.rawJson, null)
        }
        return@execute
      }

      if (res.requiresAccessToken || !res.ok) {
        mainHandler.post {
          onResult(false, false, false, res.requiresAccessToken, res.httpStatus, res.rawJson, res.error)
        }
        return@execute
      }

      mainHandler.post {
        if (isReady()) {
          acknowledgePurchase(cleanToken) { sdkSuccess, sdkError ->
            if (sdkSuccess) {
              backendExecutor.execute {
                val synced =
                  backendClient.acknowledgePurchase(
                    purchaseToken = cleanToken,
                    sku = sku,
                    productId = sku,
                    productType = productType,
                    overrideAccessToken = effectiveToken,
                  )
                mainHandler.post {
                  onResult(
                    synced.ok || sdkSuccess,
                    true,
                    synced.ok,
                    synced.requiresAccessToken,
                    synced.httpStatus,
                    synced.rawJson ?: res.rawJson,
                    if (synced.ok) null else synced.error,
                  )
                }
              }
            } else {
              onResult(false, false, false, false, res.httpStatus, res.rawJson, sdkError ?: res.error)
            }
          }
        } else {
          onResult(false, false, false, false, res.httpStatus, res.rawJson, res.error ?: "Play Billing is not connected.")
        }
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
        val success =
          result.responseCode == BillingClient.BillingResponseCode.OK ||
            result.responseCode == BillingClient.BillingResponseCode.ITEM_NOT_OWNED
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

    fun finish(inappOk: Boolean, subsOk: Boolean, totalPurchases: List<Pair<Purchase, String>>) {
      val items = totalPurchases.map { (p, type) -> buildPurchaseItem(p, fallbackProductType = type) }
      val anyOk = inappOk || subsOk
      if (anyOk) {
        cachedPurchaseItems = items
      }
      val error = if (anyOk) null else "Failed to query purchases."
      mainHandler.post { onResult(anyOk, items, error) }
    }

    try {
      val inappParams = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
      billingClient.queryPurchasesAsync(inappParams) { inappResult, inappPurchases ->
        val totalPurchases = mutableListOf<Pair<Purchase, String>>()
        val inappOk = inappResult.responseCode == BillingClient.BillingResponseCode.OK
        if (inappOk) {
          inappPurchases.forEach { totalPurchases.add(it to "inapp") }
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
              subsPurchases.forEach { totalPurchases.add(it to "subs") }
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
    try {
      (backendExecutor as? ExecutorService)?.shutdownNow()
    } catch (_: Throwable) {
    }
  }

  companion object {
    private const val TAG = "PlayBillingManager"
    private const val MAX_RETRY_ATTEMPTS = 5
    private const val MAX_OBFUSCATED_ACCOUNT_ID_LENGTH = 64

    private fun normalizeProductType(raw: String?): String? {
      return when (raw?.trim()?.lowercase()) {
        "inapp" -> "inapp"
        "subs", "subscription", "subscriptions" -> "subs"
        else -> null
      }
    }
  }
}

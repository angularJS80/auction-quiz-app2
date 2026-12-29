package com.auctionquiz.app.ads

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.auctionquiz.app.BuildConfig
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages Google Mobile Ads SDK initialization and ad loading/presentation.
 *
 * Ad unit IDs come from BuildConfig, which Secrets Gradle Plugin populates from `.env`
 * (or Google's official test IDs in `.env.example` when `.env` is absent).
 */
class AdMobManager {
  private val initialized = AtomicBoolean(false)
  private var isInterstitialBusy = false
  private var isRewardedBusy = false

  fun initialize(context: Context) {
    if (initialized.compareAndSet(false, true)) {
      try {
        MobileAds.initialize(context.applicationContext)
      } catch (e: Throwable) {
        android.util.Log.w("AdMobManager", "Failed to initialize Google Mobile Ads SDK", e)
      }
    }
  }

  fun createBannerAdView(
    context: Context,
    adWidthDp: Int,
    onEvent: (status: String, error: String?) -> Unit,
  ): AdView? {
    val adUnitId = BuildConfig.ADMOB_BANNER_AD_UNIT_ID.trim()
    if (adUnitId.isEmpty()) {
      onEvent("failed_to_load", "Missing ADMOB_BANNER_AD_UNIT_ID.")
      return null
    }

    initialize(context)
    val resolvedWidth = adWidthDp.coerceAtLeast(320)
    val adSize =
      runCatching {
        AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, resolvedWidth)
      }.getOrDefault(AdSize.BANNER)

    return AdView(context).apply {
      setAdSize(adSize)
      this.adUnitId = adUnitId
      adListener =
        object : AdListener() {
          override fun onAdLoaded() {
            onEvent("loaded", null)
          }

          override fun onAdFailedToLoad(loadAdError: LoadAdError) {
            onEvent("failed_to_load", loadAdError.message)
          }

          override fun onAdOpened() {
            onEvent("opened", null)
          }

          override fun onAdClicked() {
            onEvent("clicked", null)
          }

          override fun onAdClosed() {
            onEvent("closed", null)
          }
        }
      loadAd(AdRequest.Builder().build())
    }
  }

  fun showInterstitial(
    activity: Activity,
    onEvent: (status: String, error: String?) -> Unit,
  ) {
    if (isInterstitialBusy) {
      onEvent("busy", "An interstitial ad request is already in progress.")
      return
    }

    val adUnitId = BuildConfig.ADMOB_INTERSTITIAL_AD_UNIT_ID.trim()
    if (adUnitId.isEmpty()) {
      onEvent("failed_to_load", "Missing ADMOB_INTERSTITIAL_AD_UNIT_ID.")
      return
    }

    initialize(activity)
    isInterstitialBusy = true

    InterstitialAd.load(
      activity,
      adUnitId,
      AdRequest.Builder().build(),
      object : InterstitialAdLoadCallback() {
        override fun onAdLoaded(interstitialAd: InterstitialAd) {
          if (activity.isFinishing || activity.isDestroyed) {
            isInterstitialBusy = false
            onEvent("failed_to_show", "Host activity is no longer active.")
            return
          }

          onEvent("loaded", null)
          interstitialAd.fullScreenContentCallback =
            object : FullScreenContentCallback() {
              override fun onAdShowedFullScreenContent() {
                onEvent("shown", null)
              }

              override fun onAdDismissedFullScreenContent() {
                isInterstitialBusy = false
                onEvent("dismissed", null)
              }

              override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                isInterstitialBusy = false
                onEvent("failed_to_show", adError.message)
              }
            }
          interstitialAd.show(activity)
        }

        override fun onAdFailedToLoad(loadAdError: LoadAdError) {
          isInterstitialBusy = false
          onEvent("failed_to_load", loadAdError.message)
        }
      },
    )
  }

  fun showRewarded(
    activity: Activity,
    onEvent: (status: String, error: String?) -> Unit,
  ) {
    if (isRewardedBusy) {
      onEvent("busy", "A rewarded ad request is already in progress.")
      return
    }

    val adUnitId = BuildConfig.ADMOB_REWARDED_AD_UNIT_ID.trim()
    if (adUnitId.isEmpty()) {
      onEvent("failed_to_load", "Missing ADMOB_REWARDED_AD_UNIT_ID.")
      return
    }

    initialize(activity)
    isRewardedBusy = true

    RewardedAd.load(
      activity,
      adUnitId,
      AdRequest.Builder().build(),
      object : RewardedAdLoadCallback() {
        override fun onAdLoaded(rewardedAd: RewardedAd) {
          if (activity.isFinishing || activity.isDestroyed) {
            isRewardedBusy = false
            onEvent("failed_to_show", "Host activity is no longer active.")
            return
          }

          onEvent("loaded", null)
          rewardedAd.fullScreenContentCallback =
            object : FullScreenContentCallback() {
              override fun onAdShowedFullScreenContent() {
                onEvent("shown", null)
              }

              override fun onAdDismissedFullScreenContent() {
                isRewardedBusy = false
                onEvent("dismissed", null)
              }

              override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                isRewardedBusy = false
                onEvent("failed_to_show", adError.message)
              }
            }
          rewardedAd.show(activity) {
            onEvent("rewarded", null)
          }
        }

        override fun onAdFailedToLoad(loadAdError: LoadAdError) {
          isRewardedBusy = false
          onEvent("failed_to_load", loadAdError.message)
        }
      },
    )
  }
}

tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }

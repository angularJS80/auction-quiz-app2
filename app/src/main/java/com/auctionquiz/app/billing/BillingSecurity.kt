package com.auctionquiz.app.billing

import android.util.Base64
import android.util.Log
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Security helper to verify Google Play in-app purchase signatures using
 * the developer's Base64 public key (if configured in secrets/BuildConfig).
 */
object BillingSecurity {
  private const val TAG = "BillingSecurity"
  private const val KEY_FACTORY_ALGORITHM = "RSA"
  private const val SIGNATURE_ALGORITHM = "SHA256withRSA"

  fun verifyPurchase(base64PublicKey: String?, signedData: String, signature: String?): Boolean {
    val keyString = base64PublicKey?.trim().orEmpty()
    if (keyString.isEmpty()) {
      // If no public key is configured on the client, verification is delegated to the backend server.
      return true
    }
    if (signedData.isEmpty() || signature.isNullOrBlank()) {
      Log.w(TAG, "Purchase verification failed: signedData or signature is empty.")
      return false
    }

    return try {
      val key = generatePublicKey(keyString)
      verify(key, signedData, signature.trim())
    } catch (e: Exception) {
      Log.e(TAG, "Purchase verification encountered exception", e)
      false
    }
  }

  private fun generatePublicKey(encodedPublicKey: String): PublicKey {
    val decodedKey = Base64.decode(encodedPublicKey, Base64.DEFAULT)
    val keyFactory = KeyFactory.getInstance(KEY_FACTORY_ALGORITHM)
    return keyFactory.generatePublic(X509EncodedKeySpec(decodedKey))
  }

  private fun verify(publicKey: PublicKey, signedData: String, signature: String): Boolean {
    val signatureBytes = Base64.decode(signature, Base64.DEFAULT)
    val sig = Signature.getInstance(SIGNATURE_ALGORITHM)
    sig.initVerify(publicKey)
    sig.update(signedData.toByteArray(Charsets.UTF_8))
    return sig.verify(signatureBytes)
  }
}

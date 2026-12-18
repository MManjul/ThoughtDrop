package com.thoughtdrop.app.billing

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest

class ProBillingManager(
    private val context: Context,
    private val onProGranted: (via: String, orderId: String?) -> Unit
) : PurchasesUpdatedListener {

    companion object {
        private const val TAG = "ProBillingManager"
        const val PRODUCT_ID_PRO_LIFETIME = "thoughtdrop_pro_lifetime"

        private val VALID_PROMO_HASHES = setOf(
            "af78dde612f20b2c3d54317c0d2dac19f617ff6b6fc802a5d304e7cf55c258c2",
            "713f4b10222e9656551c307f4511be4be8733385a8283580d2bd9139dcabbc46"
        )

        fun verifyPromoCode(rawCode: String): Boolean {
            val normalized = rawCode.trim().uppercase()
            if (normalized.isEmpty()) return false
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }
            return hex in VALID_PROMO_HASHES
        }
    }

    private val _priceLabel = MutableStateFlow<String?>("₹299 (One-Time)")
    val priceLabel: StateFlow<String?> = _priceLabel.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private var productDetails: ProductDetails? = null
    private var billingClient: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    fun connectAndQuery(onReady: (() -> Unit)? = null) {
        if (billingClient.isReady) {
            queryProductDetails()
            onReady?.invoke()
            return
        }
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    queryProductDetails()
                    restorePurchases(silent = true)
                    onReady?.invoke()
                } else {
                    Log.w(TAG, "Billing setup failed: ${result.debugMessage}")
                }
            }

            override fun onBillingServiceDisconnected() {
                Log.w(TAG, "Billing service disconnected")
            }
        })
    }

    private fun queryProductDetails() {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_ID_PRO_LIFETIME)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                )
            )
            .build()

        billingClient.queryProductDetailsAsync(params) { billingResult, list ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK && list.isNotEmpty()) {
                val details = list.first()
                productDetails = details
                details.oneTimePurchaseOfferDetails?.formattedPrice?.let { price ->
                    _priceLabel.value = "$price (One-Time)"
                }
            }
        }
    }

    fun launchPurchase(activity: Activity) {
        _statusMessage.value = null
        val details = productDetails
        if (!billingClient.isReady || details == null) {
            _statusMessage.value = "Google Play store product not available on this build yet. Use a Promo/License Code or publish to Play Console."
            connectAndQuery()
            return
        }
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .build()
                )
            )
            .build()
        billingClient.launchBillingFlow(activity, flowParams)
    }

    fun restorePurchases(silent: Boolean = false) {
        if (!billingClient.isReady) {
            if (!silent) _statusMessage.value = "Connecting to Google Play..."
            connectAndQuery { restorePurchases(silent) }
            return
        }
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        billingClient.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val valid = purchases.firstOrNull {
                    PRODUCT_ID_PRO_LIFETIME in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED
                }
                if (valid != null) {
                    acknowledgeAndGrant(valid)
                } else if (!silent) {
                    _statusMessage.value = "No previous Google Play Pro purchase found for this account."
                }
            } else if (!silent) {
                _statusMessage.value = "Could not query Play purchases: ${result.debugMessage}"
            }
        }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchases?.forEach { purchase ->
                    if (PRODUCT_ID_PRO_LIFETIME in purchase.products && purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
                        acknowledgeAndGrant(purchase)
                    }
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _statusMessage.value = "Purchase cancelled."
            }
            else -> {
                _statusMessage.value = "Purchase failed: ${result.debugMessage}"
            }
        }
    }

    private fun acknowledgeAndGrant(purchase: Purchase) {
        if (!purchase.isAcknowledged) {
            val ackParams = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            billingClient.acknowledgePurchase(ackParams) { ackResult ->
                if (ackResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    _statusMessage.value = "ThoughtDrop Pro unlocked!"
                    onProGranted("play_billing", purchase.orderId)
                }
            }
        } else {
            _statusMessage.value = "ThoughtDrop Pro restored!"
            onProGranted("play_billing", purchase.orderId)
        }
    }

    fun clearStatus() {
        _statusMessage.value = null
    }
}

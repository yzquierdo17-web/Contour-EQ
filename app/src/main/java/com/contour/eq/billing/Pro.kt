package com.contour.eq.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.contour.eq.BuildConfig

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Contour Pro: a one-time Google Play purchase ("contour_pro") that unlocks the Pro engine,
 * dynamic EQ, convolution, smart switching, Wi-Fi sync and effects inside the player.
 * GitHub builds (BuildConfig.PRO_FREE) are the developer/tester channel and are always unlocked.
 */
object Pro {
    const val PRODUCT_ID = "contour_pro"
    private const val PREFS = "contour_pro"
    private const val KEY_OWNED = "owned"

    sealed interface Store {
        data object Loading : Store
        /** Ready to sell; [price] is formatted by Google Play in the buyer's currency. */
        data class Ready(val price: String) : Store
        /** Not on sale (not published yet, no Play Store, or not signed in). */
        data class Unavailable(val reason: String) : Store
        data object Pending : Store
    }

    private val _unlocked = MutableStateFlow(BuildConfig.PRO_FREE)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()
    /** Readable from anywhere (engines, services) without a coroutine. */
    val active: Boolean get() = _unlocked.value

    private val _store = MutableStateFlow<Store>(Store.Loading)
    val store: StateFlow<Store> = _store.asStateFlow()

    private var client: BillingClient? = null
    private var details: ProductDetails? = null
    private lateinit var app: Context

    fun init(context: Context) {
        app = context.applicationContext
        if (BuildConfig.PRO_FREE) { _store.value = Store.Unavailable("Included in this build"); return }
        // Remembered purchase, so Pro works offline and before Play answers.
        if (app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_OWNED, false)) _unlocked.value = true
        connect()
    }

    private fun connect() {
        val c = BillingClient.newBuilder(app)
            .setListener { result, purchases -> if (result.responseCode == BillingClient.BillingResponseCode.OK) handle(purchases.orEmpty()) }
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build()
        client = c
        c.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                    _store.value = Store.Unavailable(result.debugMessage.ifBlank { "Google Play isn't available" })
                    return
                }
                refresh()
            }
            override fun onBillingServiceDisconnected() {}
        })
    }

    /** Checks what the user owns (also used by "Restore purchase") and loads the price. */
    fun refresh() {
        val c = client ?: return
        c.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                handle(purchases)
                if (purchases.none { PRODUCT_ID in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED }) setOwned(false)
            }
        }
        val q = QueryProductDetailsParams.newBuilder().setProductList(
            listOf(QueryProductDetailsParams.Product.newBuilder().setProductId(PRODUCT_ID).setProductType(BillingClient.ProductType.INAPP).build())
        ).build()
        c.queryProductDetailsAsync(q) { result, res ->
            val d = res.productDetailsList.firstOrNull()
            details = d
            _store.value = when {
                result.responseCode != BillingClient.BillingResponseCode.OK -> Store.Unavailable(result.debugMessage.ifBlank { "Couldn't reach Google Play" })
                d == null -> Store.Unavailable("Not on sale yet")
                else -> Store.Ready(d.oneTimePurchaseOfferDetails?.formattedPrice ?: "")
            }
        }
    }

    /** Opens Google Play's purchase sheet. */
    fun buy(activity: Activity) {
        val c = client ?: return
        val d = details ?: run { refresh(); return }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d).build()))
            .build()
        c.launchBillingFlow(activity, params)
    }

    private fun handle(purchases: List<Purchase>) {
        for (p in purchases) {
            if (PRODUCT_ID !in p.products) continue
            when (p.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> {
                    setOwned(true)
                    // Play refunds purchases that aren't acknowledged within 3 days.
                    if (!p.isAcknowledged) client?.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { r ->
                        if (r.responseCode != BillingClient.BillingResponseCode.OK) android.util.Log.w("ContourPro", "ack failed: ${r.debugMessage}")
                    }
                }
                Purchase.PurchaseState.PENDING -> _store.value = Store.Pending
                else -> {}
            }
        }
    }

    private fun setOwned(owned: Boolean) {
        if (BuildConfig.PRO_FREE) return
        _unlocked.value = owned
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_OWNED, owned).apply()
    }

    /** What Pro adds (shown on the unlock sheet). */
    val FEATURES = listOf(
        "Pro engine: crossfeed, harmonic bass, stereo width, separate game sound",
        "Dynamic EQ: tames harsh peaks only when they get loud",
        "Convolution: load impulse responses (WAV)",
        "All effects inside Contour Player",
        "Smart switching by time and genre",
        "Wi-Fi sync between your phones",
    )
}

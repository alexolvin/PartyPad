package io.github.alexolvin.partypad.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import io.github.alexolvin.partypad.config.Tunables

/**
 * The single production [BillingClientWrapper] (TZ §7 P7): the only place in
 * `app/src/main` that touches `BillingClient.newBuilder` (gate G9). All state
 * mapping stays in [TipsRepository]; this class only translates PBL callbacks.
 */
class PblBillingWrapper(private val context: Context) : BillingClientWrapper,
    PurchasesUpdatedListener, BillingClientStateListener {

    private var events: BillingClientWrapper.Events? = null

    private val client: BillingClient = BillingClient.newBuilder(context)
        .setListener(this)
        // Billing 9.x: the no-arg overload is gone; one-time products (the three
        // tips, 3.4.4) are what this app sells.
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
        )
        .build()

    private val productDetailsById = mutableMapOf<String, ProductDetails>()

    override fun setListener(events: BillingClientWrapper.Events) {
        this.events = events
    }

    override fun connect() {
        client.startConnection(this)
    }

    override fun onBillingSetupFinished(billingResult: BillingResult) {
        val ok = billingResult.responseCode == BillingClient.BillingResponseCode.OK &&
            client.isReady
        events?.onConnectionChanged(ok)
        if (ok) queryProducts()
    }

    override fun onBillingServiceDisconnected() {
        events?.onConnectionChanged(false)
    }

    override fun queryProducts() {
        val productList = Tunables.tipProductIds.map { id ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(id)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        }
        client.queryProductDetailsAsync(
            QueryProductDetailsParams.newBuilder().setProductList(productList).build()
        ) { result, details ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val loaded = details.productDetailsList
                productDetailsById.clear()
                loaded.forEach { productDetailsById[it.productId] = it }
                events?.onProductsLoaded(loaded.map { tipProductOf(it) })
            } else {
                events?.onProductsLoaded(emptyList())
            }
        }
    }

    override fun launchPurchaseFlow(activity: Activity, productId: String) {
        val ev = events ?: return
        val details = productDetailsById[productId]
        if (details == null) {
            ev.onPurchaseFinished(BillingClient.BillingResponseCode.ITEM_UNAVAILABLE, null)
            return
        }
        val result = client.launchBillingFlow(
            activity,
            BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(
                    listOf(
                        BillingFlowParams.ProductDetailsParams.newBuilder()
                            .setProductDetails(details)
                            .build(),
                    )
                )
                .build(),
        )
        // The final outcome of a launched flow arrives via onPurchasesUpdated;
        // a non-OK launch result means the flow never started.
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            ev.onPurchaseFinished(result.responseCode, null)
        }
    }

    override fun onPurchasesUpdated(billingResult: BillingResult, purchases: MutableList<Purchase>?) {
        events?.onPurchaseFinished(
            billingResult.responseCode,
            purchases?.firstOrNull()?.purchaseToken,
        )
    }

    override fun consume(purchaseToken: String) {
        client.consumeAsync(
            ConsumeParams.newBuilder().setPurchaseToken(purchaseToken).build()
        ) { result, _ -> events?.onConsumed(result.responseCode) }
    }

    override fun shutdown() {
        client.endConnection()
    }

    /** Price label comes from ProductDetails, never hardcoded (3.4.4). */
    private fun tipProductOf(details: ProductDetails): BillingClientWrapper.TipProduct =
        BillingClientWrapper.TipProduct(
            productId = details.productId,
            priceLabel = details.oneTimePurchaseOfferDetails?.formattedPrice ?: "",
        )
}
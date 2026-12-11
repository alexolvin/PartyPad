package io.github.alexolvin.partypad.billing

import android.app.Activity

/**
 * Neutral seam over Play Billing (TZ §7 P7: `TipsRepository` sits behind the
 * [BillingClientWrapper] interface; production has exactly one implementation,
 * [PblBillingWrapper] — the sole holder of `BillingClient.newBuilder`, gate G9).
 * The JVM test (T-P7-3) injects a fake implementation.
 *
 * The wrapper only translates PBL callbacks into this interface; every state
 * transition and response-code mapping lives in [TipsRepository] /
 * [TipsBillingPolicy] so the logic is testable without Android or Play.
 */
interface BillingClientWrapper {

    /** One tip offer: Play product id + the display price from ProductDetails
     *  (prices are never hardcoded, 3.4.4). */
    data class TipProduct(val productId: String, val priceLabel: String)

    /** Callbacks from the wrapper into the repository. */
    interface Events {
        /** Play Billing availability (Play present, service connected). */
        fun onConnectionChanged(available: Boolean)

        /** Product query finished; empty on failure. */
        fun onProductsLoaded(products: List<TipProduct>)

        /** Billing flow finished with a [com.android.billingclient.api.BillingClient.BillingResponseCode]
         *  and (on success) the purchase token. */
        fun onPurchaseFinished(responseCode: Int, purchaseToken: String?)

        /** `consumeAsync` finished with a response code. */
        fun onConsumed(responseCode: Int)
    }

    fun setListener(events: Events)

    /** Starts the asynchronous connection; availability arrives via
     *  [Events.onConnectionChanged]. */
    fun connect()

    /** Queries the tip product ids configured in [io.github.alexolvin.partypad.config.Tunables.tipProductIds]. */
    fun queryProducts()

    /** Launches the billing flow for [productId]; needs the host [activity]. */
    fun launchPurchaseFlow(activity: Activity, productId: String)

    /** Consumes [purchaseToken] (tips are consumable; a purchase unlocks nothing). */
    fun consume(purchaseToken: String)

    fun shutdown()
}
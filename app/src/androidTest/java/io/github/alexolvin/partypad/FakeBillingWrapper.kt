package io.github.alexolvin.partypad

import android.app.Activity
import io.github.alexolvin.partypad.billing.BillingClientWrapper

/**
 * Test [BillingClientWrapper]: no Play Billing on the instrumented device path.
 * [available] decides what `connect()` reports (T-P7-4 drives the
 * billing-unavailable state on the sideloaded build); [products] are what
 * `queryProducts()` returns.
 */
class FakeBillingWrapper(
    var available: Boolean = false,
    private val products: List<BillingClientWrapper.TipProduct> = emptyList(),
) : BillingClientWrapper {

    var connectCalls = 0
        private set
    var queryCalls = 0
        private set
    var consumedTokens = mutableListOf<String>()
        private set
    var launchedFlows = mutableListOf<String>()
        private set

    private var events: BillingClientWrapper.Events? = null

    override fun setListener(events: BillingClientWrapper.Events) {
        this.events = events
    }

    override fun connect() {
        connectCalls += 1
        events?.onConnectionChanged(available)
    }

    override fun queryProducts() {
        queryCalls += 1
        events?.onProductsLoaded(products)
    }

    override fun launchPurchaseFlow(activity: Activity, productId: String) {
        launchedFlows += productId
    }

    override fun consume(purchaseToken: String) {
        consumedTokens += purchaseToken
        events?.onConsumed(0)
    }

    override fun shutdown() = Unit
}
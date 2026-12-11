package io.github.alexolvin.partypad.billing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Tips state holder (TZ §7 P7): owns the tips UI state, applies
 * [TipsBillingPolicy] to every billing response code and drives the
 * [BillingClientWrapper]. Pure Kotlin + coroutines: the JVM test (T-P7-3)
 * constructs it with a fake wrapper and no Android runtime.
 *
 * A purchase unlocks nothing (3.4.4); on SUCCESS the token is consumed right
 * away so the tip can be given again.
 */
class TipsRepository(private val wrapper: BillingClientWrapper) : BillingClientWrapper.Events {

    data class State(
        /** Play Billing connection available (Play present, service connected). */
        val connected: Boolean = false,
        /** Offers loaded from ProductDetails (empty until the query succeeds). */
        val products: List<BillingClientWrapper.TipProduct> = emptyList(),
        /** Last billing outcome, null until the first response. */
        val outcome: TipsOutcome? = null,
        /** Token of the last successful purchase, kept until consumed. */
        val pendingToken: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    init {
        wrapper.setListener(this)
    }

    fun connect() = wrapper.connect()

    fun refreshProducts() = wrapper.queryProducts()

    fun purchase(activity: android.app.Activity, productId: String) =
        wrapper.launchPurchaseFlow(activity, productId)

    fun shutdown() = wrapper.shutdown()

    // ---- BillingClientWrapper.Events ---------------------------------------
    override fun onConnectionChanged(available: Boolean) = _state.update {
        it.copy(
            connected = available,
            outcome = if (available) null else TipsOutcome.UNAVAILABLE,
        )
    }

    override fun onProductsLoaded(products: List<BillingClientWrapper.TipProduct>) =
        _state.update { it.copy(products = products) }

    override fun onPurchaseFinished(responseCode: Int, purchaseToken: String?) {
        val outcome = TipsBillingPolicy.outcomeFor(responseCode)
        _state.update { it.copy(outcome = outcome) }
        if (outcome == TipsOutcome.SUCCESS && purchaseToken != null) {
            _state.update { it.copy(pendingToken = purchaseToken) }
            wrapper.consume(purchaseToken)
        }
    }

    override fun onConsumed(responseCode: Int) = _state.update {
        if (TipsBillingPolicy.outcomeFor(responseCode) == TipsOutcome.SUCCESS) {
            it.copy(pendingToken = null)
        } else {
            it
        }
    }
}
package io.github.alexolvin.partypad

import android.app.Activity
import com.android.billingclient.api.BillingClient
import io.github.alexolvin.partypad.billing.BillingClientWrapper
import io.github.alexolvin.partypad.billing.TipsBillingPolicy
import io.github.alexolvin.partypad.billing.TipsOutcome
import io.github.alexolvin.partypad.billing.TipsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-P7-3 (TZ §7 P7): every [BillingClient.BillingResponseCode] constant maps to
 * the expected [TipsOutcome], and [TipsRepository] applies the policy — the
 * pure-Kotlin half of the tips flow, tested without Android or Play (gate G9:
 * the mapping lives in [TipsBillingPolicy], state in [TipsRepository]).
 */
class TipsBillingTest {

    // ---- T-P7-3a: the policy table covers every PBL response code ----------

    @Test
    fun policy_successCodes() {
        assertEquals(TipsOutcome.SUCCESS, policy(BillingClient.BillingResponseCode.OK))
    }

    @Test
    fun policy_canceledCode() {
        assertEquals(TipsOutcome.CANCELED, policy(BillingClient.BillingResponseCode.USER_CANCELED))
    }

    @Test
    fun policy_unavailableCodes() {
        // Billing cannot serve this device/install: sideload without Play, no
        // account, service down or gone (3.4.4, T-P7-4).
        assertEquals(TipsOutcome.UNAVAILABLE, policy(BillingClient.BillingResponseCode.SERVICE_TIMEOUT))
        assertEquals(
            TipsOutcome.UNAVAILABLE,
            policy(BillingClient.BillingResponseCode.FEATURE_NOT_SUPPORTED),
        )
        assertEquals(
            TipsOutcome.UNAVAILABLE,
            policy(BillingClient.BillingResponseCode.SERVICE_DISCONNECTED),
        )
        assertEquals(
            TipsOutcome.UNAVAILABLE,
            policy(BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE),
        )
        assertEquals(
            TipsOutcome.UNAVAILABLE,
            policy(BillingClient.BillingResponseCode.BILLING_UNAVAILABLE),
        )
        assertEquals(
            TipsOutcome.UNAVAILABLE,
            policy(BillingClient.BillingResponseCode.ITEM_UNAVAILABLE),
        )
    }

    @Test
    fun policy_itemProblemCodes() {
        assertEquals(
            TipsOutcome.ITEM_PROBLEM,
            policy(BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED),
        )
        assertEquals(
            TipsOutcome.ITEM_PROBLEM,
            policy(BillingClient.BillingResponseCode.ITEM_NOT_OWNED),
        )
    }

    @Test
    fun policy_fatalCodes() {
        assertEquals(TipsOutcome.FATAL_ERROR, policy(BillingClient.BillingResponseCode.DEVELOPER_ERROR))
        assertEquals(TipsOutcome.FATAL_ERROR, policy(BillingClient.BillingResponseCode.ERROR))
        assertEquals(TipsOutcome.FATAL_ERROR, policy(BillingClient.BillingResponseCode.NETWORK_ERROR))
    }

    @Test
    fun policy_unknownCode_mapsToFatal() {
        // Future PBL versions may add codes; anything unmapped must surface an
        // error, never a silent success.
        assertEquals(TipsOutcome.FATAL_ERROR, policy(UNKNOWN_CODE))
    }

    // ---- T-P7-3b: TipsRepository applies the policy ------------------------

    private val wrapper = RecordingWrapper()
    private val repo = TipsRepository(wrapper)

    @Test
    fun connectionDown_marksUnavailable() {
        wrapper.available = false
        repo.connect()
        assertFalse(repo.state.value.connected)
        assertEquals(TipsOutcome.UNAVAILABLE, repo.state.value.outcome)
    }

    @Test
    fun connectionUp_clearsOutcome() {
        wrapper.available = true
        repo.connect()
        assertTrue(repo.state.value.connected)
        assertNull(repo.state.value.outcome)
    }

    @Test
    fun productsLoaded_updatesState() {
        wrapper.emitProducts(listOf(BillingClientWrapper.TipProduct("tip_small", "1.99 \u20BD")))
        assertEquals(1, repo.state.value.products.size)
        assertEquals("tip_small", repo.state.value.products[0].productId)
    }

    @Test
    fun successPurchase_consumesTokenRightAway() {
        // Tips are consumable and unlock nothing (3.4.4): SUCCESS consumes at once.
        repo.onPurchaseFinished(BillingClient.BillingResponseCode.OK, "token-1")
        assertEquals(TipsOutcome.SUCCESS, repo.state.value.outcome)
        assertEquals("token-1", repo.state.value.pendingToken)
        assertEquals(listOf("token-1"), wrapper.consumed)
    }

    @Test
    fun consumedSuccess_clearsPendingToken() {
        repo.onPurchaseFinished(BillingClient.BillingResponseCode.OK, "token-2")
        repo.onConsumed(BillingClient.BillingResponseCode.OK)
        assertNull(repo.state.value.pendingToken)
    }

    @Test
    fun canceledPurchase_doesNotConsume() {
        repo.onPurchaseFinished(BillingClient.BillingResponseCode.USER_CANCELED, null)
        assertEquals(TipsOutcome.CANCELED, repo.state.value.outcome)
        assertTrue(wrapper.consumed.isEmpty())
    }

    @Test
    fun successWithoutToken_doesNotConsume() {
        repo.onPurchaseFinished(BillingClient.BillingResponseCode.OK, null)
        assertEquals(TipsOutcome.SUCCESS, repo.state.value.outcome)
        assertNull(repo.state.value.pendingToken)
        assertTrue(wrapper.consumed.isEmpty())
    }

    private fun policy(code: Int) = TipsBillingPolicy.outcomeFor(code)

    private companion object {
        /** Not a current PBL code; must land in FATAL_ERROR (else-branch). */
        const val UNKNOWN_CODE = 999
    }

    /** JVM fake: records what the repository drives and replays callbacks. */
    private class RecordingWrapper : BillingClientWrapper {

        var available = false
        val consumed = mutableListOf<String>()
        private var events: BillingClientWrapper.Events? = null

        override fun setListener(events: BillingClientWrapper.Events) {
            this.events = events
        }

        override fun connect() {
            events?.onConnectionChanged(available)
        }

        override fun queryProducts() = Unit

        override fun launchPurchaseFlow(activity: Activity, productId: String) = Unit

        override fun consume(purchaseToken: String) {
            consumed += purchaseToken
        }

        override fun shutdown() = Unit

        fun emitProducts(products: List<BillingClientWrapper.TipProduct>) =
            events?.onProductsLoaded(products)
    }
}
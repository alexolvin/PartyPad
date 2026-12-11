package io.github.alexolvin.partypad.billing

import com.android.billingclient.api.BillingClient

/**
 * What the tips UI should show after a billing response (TZ §7 P7, T-P7-3:
 * «каждый BillingResponseCode → ожидаемое состояние UI»). The table is the
 * single place where PBL codes are interpreted; [TipsRepository] applies it and
 * the JVM test walks every constant of [BillingClient.BillingResponseCode]
 * against it.
 *
 * Rationale per group (self-disclosed in HANDOFF: the TZ references a table
 * without reproducing it):
 *  * SUCCESS — purchase completed; show the thank-you state.
 *  * CANCELED — the user backed out of the flow; stay in the idle state, no error.
 *  * UNAVAILABLE — billing cannot serve this device/install (sideload, no Play,
 *    no account, item gone): tips stay visible but disabled with an explanation
 *    (3.4.4, T-P7-4).
 *  * ITEM_PROBLEM — ownership mismatch for a consumable tip (already owned /
 *    not owned where unexpected): surface a neutral message, keep items enabled.
 *  * FATAL_ERROR — developer or generic error (also unknown codes from future
 *    PBL versions): surface an error message.
 */
enum class TipsOutcome { SUCCESS, CANCELED, UNAVAILABLE, ITEM_PROBLEM, FATAL_ERROR }

object TipsBillingPolicy {

    fun outcomeFor(code: Int): TipsOutcome = when (code) {
        BillingClient.BillingResponseCode.OK -> TipsOutcome.SUCCESS
        BillingClient.BillingResponseCode.USER_CANCELED -> TipsOutcome.CANCELED
        BillingClient.BillingResponseCode.SERVICE_TIMEOUT,
        BillingClient.BillingResponseCode.FEATURE_NOT_SUPPORTED,
        BillingClient.BillingResponseCode.SERVICE_DISCONNECTED,
        BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE,
        BillingClient.BillingResponseCode.BILLING_UNAVAILABLE,
        BillingClient.BillingResponseCode.ITEM_UNAVAILABLE -> TipsOutcome.UNAVAILABLE
        BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED,
        BillingClient.BillingResponseCode.ITEM_NOT_OWNED -> TipsOutcome.ITEM_PROBLEM
        else -> TipsOutcome.FATAL_ERROR
    }
}
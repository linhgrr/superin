package com.superin.app.billing

import android.app.Activity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** A product this build can sell, as Play's Billing Library would describe it. */
data class BillingProduct(
    val id: String,
    val title: String,
    val displayPrice: String,
)

/** One purchase record, awaiting acknowledgement until the server confirms entitlement. */
data class Purchase(
    val token: String,
    val productId: String,
    val acknowledged: Boolean,
)

/**
 * What a [BillingClient.launchPurchase] attempt resolved to. Play's own billing flow can
 * end in a cancel or a "you already own this" just as easily as a purchase, and a caller
 * that only ever sees a purchase list has no way to tell "nothing happened yet" from "the
 * user backed out" -- which is exactly the gap that left every open of the paywall after a
 * cancel looking stuck mid-flight.
 */
sealed interface PurchaseOutcome {
    data class Success(val purchases: List<Purchase>) : PurchaseOutcome
    data object Canceled : PurchaseOutcome
    data object AlreadyOwned : PurchaseOutcome

    /** [code] is Play's `BillingResponseCode`. */
    data class Failed(val code: Int) : PurchaseOutcome
}

/**
 * The seam between app code and whichever billing backend is wired in. Shaped the way
 * Play actually delivers purchases -- onto a `Flow`, not as `launchPurchase`'s return
 * value -- so the real Play Billing Library wrapper drops in later without reshaping
 * callers. [StubBillingClient] is the only implementation for now.
 */
interface BillingClient {
    val products: StateFlow<List<BillingProduct>>
    val outcomes: Flow<PurchaseOutcome>

    /** [activity] is unused by the stub but required by Play's own launchBillingFlow. */
    fun launchPurchase(activity: Activity, product: BillingProduct)
}

package com.superin.app.billing

import android.app.Activity
import com.superin.app.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** The one subscription Play sells for this app -- the server's `premium_product_id`. */
const val PREMIUM_PRODUCT_ID = "premium_monthly"

/**
 * Play's own subscription center, opened on this app's subscription: where a subscriber
 * cancels, changes payment method or resubscribes. The URL shape is the one Play documents
 * for "Manage subscription" links.
 */
const val MANAGE_SUBSCRIPTION_URL =
    "https://play.google.com/store/account/subscriptions?sku=$PREMIUM_PRODUCT_ID&package=${BuildConfig.APPLICATION_ID}"

/**
 * A product this build can sell, as Play's Billing Library would describe it.
 *
 * @param billingPeriod how often [displayPrice] is charged, as Play gives it: ISO-8601,
 *   `P1M` monthly, `P1Y` yearly, `P3M` every three months. Play policy requires the paywall
 *   to show it next to the price.
 */
data class BillingProduct(
    val id: String,
    val title: String,
    val displayPrice: String,
    val billingPeriod: String,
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
    /**
     * What Play sells, or null while that is not known yet. Empty means Play answered and
     * there is nothing to buy -- unreachable, BILLING_UNAVAILABLE, no base plan.
     */
    val products: StateFlow<List<BillingProduct>?>
    val outcomes: Flow<PurchaseOutcome>

    /** [activity] is unused by the stub but required by Play's own launchBillingFlow. */
    fun launchPurchase(activity: Activity, product: BillingProduct)

    /** Asks Play again after an empty answer -- the paywall's retry. A no-op otherwise. */
    fun refresh()

    /**
     * This Google account's completed purchases as Play holds them now, or null when Play
     * could not answer. For restore and sync; purchase *attempts* still arrive on [outcomes].
     */
    suspend fun queryPurchases(): List<Purchase>?

    /**
     * Lets Play show its own transactional messages over [activity] -- chiefly "your renewal
     * payment was declined, fix it" during a grace period or account hold. Play decides
     * whether there is anything to show. [onSubscriptionUpdated] runs when the user fixed it
     * there.
     */
    fun showInAppMessages(activity: Activity, onSubscriptionUpdated: () -> Unit)
}

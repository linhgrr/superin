package com.superin.app.billing

import android.app.Activity
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Dev stub standing in for the real Play Billing Library wrapper. Always offers one
 * product and turns every purchase attempt into an immediate, unacknowledged purchase --
 * good enough to build the rest of the billing UI against before Play is wired in.
 *
 * @param obfuscatedAccountId seam-threaded now, not dead code: the real Play wrapper
 *   reads this at [launchPurchase] time and passes it to `setObfuscatedAccountId` before
 *   calling `launchBillingFlow`, so wiring it into the constructor today means that swap
 *   costs no reshape of [AppGraph] or its caller. This stub has no purchase flow to
 *   attach it to and ignores it entirely.
 */
class StubBillingClient(private val obfuscatedAccountId: () -> String? = { null }) : BillingClient {

    private val _products = MutableStateFlow(
        listOf(
            BillingProduct(
                id = PREMIUM_PRODUCT_ID,
                title = "Premium (Monthly)",
                displayPrice = "$4.99",
                billingPeriod = "P1M",
            ),
        ),
    )
    override val products = _products.asStateFlow()

    // replay = 1: a subscriber that arrives after launchPurchase already emitted still
    // sees the latest outcome, matching how a real purchase state survives past the
    // moment it happened.
    private val _outcomes = MutableSharedFlow<PurchaseOutcome>(replay = 1)
    override val outcomes = _outcomes.asSharedFlow()

    // What this stub "sold" this process, so Restore has something to find in a debug build.
    private val bought = mutableListOf<Purchase>()

    override fun refresh() = Unit

    override suspend fun queryPurchases(): List<Purchase> = bought.toList()

    // Nothing to fix: a stub purchase never has a declined payment.
    override fun showInAppMessages(activity: Activity, onSubscriptionUpdated: () -> Unit) = Unit

    override fun launchPurchase(activity: Activity, product: BillingProduct) {
        val purchase = Purchase(token = UUID.randomUUID().toString(), productId = product.id, acknowledged = false)
        bought += purchase.copy(acknowledged = true)
        _outcomes.tryEmit(PurchaseOutcome.Success(listOf(purchase)))
    }
}

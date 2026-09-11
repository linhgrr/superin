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
 */
class StubBillingClient : BillingClient {

    private val _products = MutableStateFlow(
        listOf(BillingProduct(id = "premium_monthly", title = "Premium (Monthly)", displayPrice = "$4.99")),
    )
    override val products = _products.asStateFlow()

    // replay = 1: a subscriber that arrives after launchPurchase already emitted still
    // sees the latest purchase set, matching how a real purchase state survives past the
    // moment it happened.
    private val _purchases = MutableSharedFlow<List<Purchase>>(replay = 1)
    override val purchases = _purchases.asSharedFlow()

    override fun launchPurchase(activity: Activity, product: BillingProduct) {
        val purchase = Purchase(token = UUID.randomUUID().toString(), productId = product.id, acknowledged = false)
        _purchases.tryEmit(listOf(purchase))
    }
}

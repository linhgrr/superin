package com.superin.app.billing

import com.android.billingclient.api.BillingClient.BillingResponseCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [toPurchaseOutcome] is the one piece of [PlayBillingClient] that is plain logic rather
 * than a call into the Play Billing SDK (which has no test double) -- extracted so it gets
 * a real unit test instead of going untested along with the rest of the class.
 */
class PlayBillingClientMappingTest {

    private val purchase = Purchase(token = "token-1", productId = "premium_monthly", acknowledged = false)

    @Test
    fun `OK with purchases maps to Success`() {
        val outcome = toPurchaseOutcome(BillingResponseCode.OK, listOf(purchase))
        assertTrue(outcome is PurchaseOutcome.Success)
        assertEquals(listOf(purchase), (outcome as PurchaseOutcome.Success).purchases)
    }

    @Test
    fun `OK with nothing but a filtered-out PENDING purchase is never Success`() {
        // PENDING purchases are dropped before this function ever sees them (PlayBillingClient
        // filters purchase.purchaseState == PENDING out of the list it passes in) -- an empty
        // list on an OK response is exactly that case.
        val outcome = toPurchaseOutcome(BillingResponseCode.OK, emptyList())
        assertNull(outcome)
    }

    @Test
    fun `USER_CANCELED maps to Canceled`() {
        assertEquals(PurchaseOutcome.Canceled, toPurchaseOutcome(BillingResponseCode.USER_CANCELED, null))
    }

    @Test
    fun `ITEM_ALREADY_OWNED maps to AlreadyOwned`() {
        assertEquals(PurchaseOutcome.AlreadyOwned, toPurchaseOutcome(BillingResponseCode.ITEM_ALREADY_OWNED, null))
    }

    @Test
    fun `an arbitrary error code maps to Failed carrying that code`() {
        val outcome = toPurchaseOutcome(BillingResponseCode.DEVELOPER_ERROR, null)
        assertEquals(PurchaseOutcome.Failed(BillingResponseCode.DEVELOPER_ERROR), outcome)
    }
}

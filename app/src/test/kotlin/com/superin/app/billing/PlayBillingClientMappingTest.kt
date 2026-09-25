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
    fun `OK with nothing in it is nothing to report`() {
        // An empty update with nothing pending either: no outcome at all, so no state changes.
        val outcome = toPurchaseOutcome(BillingResponseCode.OK, emptyList())
        assertNull(outcome)
    }

    @Test
    fun `OK with only a purchase still waiting on payment maps to Pending`() {
        assertEquals(PurchaseOutcome.Pending, toPurchaseOutcome(BillingResponseCode.OK, emptyList(), hasPending = true))
    }

    @Test
    fun `a completed purchase outranks a pending one in the same update`() {
        val outcome = toPurchaseOutcome(BillingResponseCode.OK, listOf(purchase), hasPending = true)
        assertEquals(PurchaseOutcome.Success(listOf(purchase)), outcome)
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

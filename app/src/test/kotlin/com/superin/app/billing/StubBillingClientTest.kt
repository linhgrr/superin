package com.superin.app.billing

import android.app.Activity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `launchPurchase` takes a real `android.app.Activity` (the shape Play's own
 * launchBillingFlow requires), which a plain `:app:testDebugUnitTest` cannot construct --
 * `Activity()` throws "Method not mocked" under the Android stubs. Robolectric supplies
 * one; the stub itself never looks at it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class StubBillingClientTest {

    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).get()

    @Test
    fun `the stub offers a premium product`() = runTest {
        val client = StubBillingClient()
        assertEquals(1, client.products.value.size)
        assertEquals("premium_monthly", client.products.value.first().id)
    }

    @Test
    fun `launchPurchase emits a Success outcome onto the flow`() = runTest {
        val client = StubBillingClient()
        val seen = mutableListOf<PurchaseOutcome>()
        val job = launch { client.outcomes.toList(seen) }
        client.launchPurchase(activity, client.products.value.first())
        advanceUntilIdle()
        val outcome = seen.last()
        assertTrue(outcome is PurchaseOutcome.Success)
        assertTrue((outcome as PurchaseOutcome.Success).purchases.any { !it.acknowledged })
        job.cancel()
    }
}

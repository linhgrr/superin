package com.superin.app.billing

import android.app.Activity
import com.superin.app.JSON_HEADERS
import com.superin.app.platformHttp
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.UserMessage
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

private val PREMIUM_PRODUCT =
    BillingProduct(id = "premium_monthly", title = "Premium (Monthly)", displayPrice = "$4.99", billingPeriod = "P1M")

// The plan's message allowance, which every entitlement body now carries.
private const val ALLOWANCE_JSON =
    """"messages_used":0,"messages_limit":100,"messages_reset_at":"2026-10-04T00:00:00Z""""
private const val ENTITLEMENT_BODY = """{"premium_active":true,"premium_until":null,$ALLOWANCE_JSON}"""
private const val PREMIUM_PLAN_BODY =
    """{"premium_active":true,"premium_until":"2026-10-18T16:13:44.408000+00:00",$ALLOWANCE_JSON}"""
private const val FREE_PLAN_BODY = """{"premium_active":false,"premium_until":null,$ALLOWANCE_JSON}"""
private const val VERIFY_PATH = "/v1/billing/verify"
private const val ENTITLEMENT_PATH = "/v1/billing/entitlement"
private const val CLAIMED_BODY = """{"error":{"code":"purchase_already_claimed"}}"""
private const val MISMATCH_BODY = """{"error":{"code":"purchase_account_mismatch"}}"""

private val CLAIMED_MESSAGE = UserMessage(com.superin.platform.sdk.R.string.superin_error_purchase_claimed)

/**
 * A hand-rolled [BillingClient], modelled on [StubBillingClient] and its own test: a
 * `MutableStateFlow` for [products] (seeded empty when [available] is false, so
 * `BillingUiState.available` -- derived off the product list, not a flag of its own -- reads
 * false too) and a replay-1 `MutableSharedFlow` for [outcomes], the shape a subscriber that
 * arrives after a purchase already happened still needs to see it.
 *
 * @param launchOutcome what [launchPurchase] emits, overridable per test so a `subscribe`
 *   call can drive [PurchaseOutcome.Canceled] or [PurchaseOutcome.AlreadyOwned] instead of
 *   the default single unacknowledged purchase.
 */
private class FakeBillingClient(
    available: Boolean = true,
    private val launchOutcome: (BillingProduct) -> PurchaseOutcome = { product ->
        PurchaseOutcome.Success(listOf(Purchase(token = "tok", productId = product.id, acknowledged = false)))
    },
) : BillingClient {
    private val _products = MutableStateFlow<List<BillingProduct>?>(
        if (available) listOf(PREMIUM_PRODUCT) else emptyList(),
    )
    override val products = _products.asStateFlow()
    var refreshes = 0

    fun answer(products: List<BillingProduct>?) {
        _products.value = products
    }

    override fun refresh() {
        refreshes++
    }

    /** What [queryPurchases] answers -- null is Play unable to answer. */
    var queried: List<Purchase>? = emptyList()
    var queries = 0

    override suspend fun queryPurchases(): List<Purchase>? {
        queries++
        return queried
    }

    /** What the last [showInAppMessages] asked to run on a fixed payment; null if never asked. */
    var onSubscriptionUpdated: (() -> Unit)? = null

    override fun showInAppMessages(activity: Activity, onSubscriptionUpdated: () -> Unit) {
        this.onSubscriptionUpdated = onSubscriptionUpdated
    }

    private val _outcomes = MutableSharedFlow<PurchaseOutcome>(replay = 1)
    override val outcomes = _outcomes.asSharedFlow()

    fun emitPurchase(purchase: Purchase) {
        _outcomes.tryEmit(PurchaseOutcome.Success(listOf(purchase)))
    }

    fun emitOutcome(outcome: PurchaseOutcome) {
        _outcomes.tryEmit(outcome)
    }

    override fun launchPurchase(activity: Activity, product: BillingProduct) {
        _outcomes.tryEmit(launchOutcome(product))
    }
}

/**
 * `launchPurchase`'s `subscribe` test needs a real `android.app.Activity` -- see
 * [StubBillingClientTest]'s KDoc for why a plain unit test cannot construct one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BillingViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).get()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun okHttp(): PlatformHttp = platformHttp(dispatcher) { request ->
        assertEquals("/v1/billing/verify", request.url.encodedPath)
        respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
    }

    private fun claimedHttp(): PlatformHttp = platformHttp(dispatcher) {
        respond(CLAIMED_BODY, HttpStatusCode.Conflict, JSON_HEADERS)
    }

    // Simulates a dropped connection: PlatformHttp's response validator only wraps a
    // non-2xx HTTP response as ApiException, so a transport failure during the request
    // itself surfaces as a plain IOException instead.
    private fun droppedConnectionHttp(): PlatformHttp = platformHttp(dispatcher) {
        throw IOException("dropped connection")
    }

    @Test
    fun `a purchase is verified and reports success`() = runTest(dispatcher) {
        val billing = FakeBillingClient()
        var refreshed = false
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = { refreshed = true })

        billing.emitPurchase(Purchase(token = "tok", productId = "premium_monthly", acknowledged = false))
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(refreshed)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `a claimed token surfaces the claimed message, not a connection error`() = runTest(dispatcher) {
        val vm = BillingViewModel(FakeBillingClient(), BillingApi(claimedHttp()), onEntitlementChanged = {})

        vm.subscribe(activity, PREMIUM_PRODUCT)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(CLAIMED_MESSAGE, vm.uiState.value.error)
    }

    @Test
    fun `a dropped connection during verify surfaces an error instead of crashing`() = runTest(dispatcher) {
        val billing = FakeBillingClient()
        val vm = BillingViewModel(billing, BillingApi(droppedConnectionHttp()), onEntitlementChanged = {})

        // Through the purchase sheet: a failure is reported only while the user waits on it.
        vm.subscribe(activity, PREMIUM_PRODUCT)
        // Reaching this line at all is half of what this test checks: a raw IOException
        // escaping the collector (the bug this guards) would fail the test right here
        // rather than let assertNotNull below run.
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue("verify's IOException must surface as an error, not vanish", vm.uiState.value.error != null)
    }

    @Test
    fun `a signed-out account never re-reads the plan`() = runTest(dispatcher) {
        // The Shell re-reads the plan when a chat turn settles, and a turn can settle on the
        // very frame a failed token refresh signs the user out.
        var reads = 0
        val http = platformHttp(dispatcher) {
            if (it.url.encodedPath == ENTITLEMENT_PATH) reads++
            respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = BillingViewModel(FakeBillingClient(), BillingApi(http)) {}
        vm.signOut()
        dispatcher.scheduler.advanceUntilIdle()
        reads = 0

        vm.refreshEntitlement()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, reads)
        assertNull(vm.uiState.value.entitlement)
    }

    @Test
    fun `the Store asking the server re-reads the plan`() = runTest(dispatcher) {
        // A plan read inside a renewal gap said free. Every My apps tile follows the plan, so
        // a pull, a tapped tile or a plugin's 403 -- each a fresher server answer -- has to
        // re-read it, or the stale answer overrides them all until the next foreground.
        var reads = 0
        val http = platformHttp(dispatcher) {
            if (it.url.encodedPath == ENTITLEMENT_PATH) reads++
            respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val planStale = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val vm = BillingViewModel(FakeBillingClient(), BillingApi(http), planStale) {}
        dispatcher.scheduler.advanceUntilIdle()

        planStale.tryEmit(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, reads)
        assertEquals(true, vm.uiState.value.entitlement?.premiumActive)
    }

    @Test
    fun `sign out cancels verification owned by the previous account`() = runTest(dispatcher) {
        val release = CompletableDeferred<Unit>()
        var entitlementChanges = 0
        val http = platformHttp(dispatcher) {
            release.await()
            respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val billing = FakeBillingClient()
        val vm = BillingViewModel(billing, BillingApi(http)) { entitlementChanges++ }

        billing.emitPurchase(Purchase(token = "old-account", productId = "premium_monthly", acknowledged = false))
        runCurrent()
        vm.signOut()
        release.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, entitlementChanges)
        assertFalse(vm.uiState.value.inFlight)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `purchase emissions while signed out cannot be claimed by another app account`() = runTest(dispatcher) {
        var verificationCalls = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath == VERIFY_PATH) verificationCalls++
            respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val billing = FakeBillingClient()
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})
        runCurrent()

        vm.signOut()
        billing.emitPurchase(Purchase(token = "signed-out", productId = "premium_monthly", acknowledged = false))
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, verificationCalls)

        vm.signIn()
        billing.emitPurchase(Purchase(token = "signed-in", productId = "premium_monthly", acknowledged = false))
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, verificationCalls)
    }

    @Test
    fun `no play store leaves the screen unavailable rather than a dead button`() = runTest(dispatcher) {
        val vm = BillingViewModel(
            FakeBillingClient(available = false),
            BillingApi(okHttp()),
            onEntitlementChanged = {},
        )

        dispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.available)
        // Paired positive: FakeBillingClient's default (available = true) really does read
        // true, so the assertFalse above is exercising `available`'s wiring to the product
        // list rather than a value that never comes back true at all.
        val defaultClientVm = BillingViewModel(FakeBillingClient(), BillingApi(okHttp()), onEntitlementChanged = {})
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(defaultClientVm.uiState.value.available)
    }

    @Test
    fun `a canceled outcome clears in-flight without posting a verify`() = runTest(dispatcher) {
        var verifyCalls = 0
        val http = platformHttp(dispatcher) {
            verifyCalls++
            respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val billing = FakeBillingClient(launchOutcome = { PurchaseOutcome.Canceled })
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})

        vm.subscribe(activity, PREMIUM_PRODUCT)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, verifyCalls)
        assertFalse(vm.uiState.value.inFlight)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `an already-owned answer restores the purchase instead of just saying so`() = runTest(dispatcher) {
        val billing = FakeBillingClient(launchOutcome = { PurchaseOutcome.AlreadyOwned }).apply {
            queried = listOf(Purchase(token = "owned", productId = "premium_monthly", acknowledged = true))
        }
        var refreshed = false
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = { refreshed = true })

        vm.subscribe(activity, PREMIUM_PRODUCT)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, billing.queries)
        assertTrue(refreshed)
        assertFalse(vm.uiState.value.inFlight)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `a token that gets 403 or 409 from verify is not re-posted on a later emission`() = runTest(dispatcher) {
        for (status in listOf(HttpStatusCode.Forbidden to MISMATCH_BODY, HttpStatusCode.Conflict to CLAIMED_BODY)) {
            var verifyCalls = 0
            val http = platformHttp(dispatcher) {
                verifyCalls++
                respond(status.second, status.first, JSON_HEADERS)
            }
            val billing = FakeBillingClient()
            val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})
            val token = "terminal-${status.first.value}"

            billing.emitPurchase(Purchase(token = token, productId = "premium_monthly", acknowledged = false))
            dispatcher.scheduler.advanceUntilIdle()
            billing.emitPurchase(Purchase(token = token, productId = "premium_monthly", acknowledged = false))
            dispatcher.scheduler.advanceUntilIdle()

            assertEquals("status=${status.first}", 1, verifyCalls)
        }
    }

    @Test
    fun `sign out clears terminal tokens so a later account can re-post the same token`() = runTest(dispatcher) {
        var verifyCalls = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath == VERIFY_PATH) verifyCalls++
            respond(CLAIMED_BODY, HttpStatusCode.Conflict, JSON_HEADERS)
        }
        val billing = FakeBillingClient()
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})
        val token = "terminal-then-signed-out"

        billing.emitPurchase(Purchase(token = token, productId = "premium_monthly", acknowledged = false))
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, verifyCalls)

        vm.signOut()
        vm.signIn()
        billing.emitPurchase(Purchase(token = token, productId = "premium_monthly", acknowledged = false))
        dispatcher.scheduler.advanceUntilIdle()

        // Same token verifies a second time: signOut cleared terminalTokens rather than
        // letting it outlive the account it was populated for.
        assertEquals(2, verifyCalls)
    }

    @Test
    fun `signing in loads the plan the server reports`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            assertEquals(ENTITLEMENT_PATH, request.url.encodedPath)
            respond(PREMIUM_PLAN_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = BillingViewModel(FakeBillingClient(), BillingApi(http), onEntitlementChanged = {})

        vm.signIn()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, vm.uiState.value.entitlement?.premiumActive)
        assertEquals("2026-10-18T16:13:44.408000+00:00", vm.uiState.value.entitlement?.premiumUntil)
    }

    @Test
    fun `a verified purchase sets the plan from its own answer, over a read that started before it`() =
        runTest(dispatcher) {
            val slowRead = CompletableDeferred<Unit>()
            val http = platformHttp(dispatcher) { request ->
                if (request.url.encodedPath == ENTITLEMENT_PATH) {
                    slowRead.await()
                    respond(FREE_PLAN_BODY, HttpStatusCode.OK, JSON_HEADERS)
                } else {
                    respond(PREMIUM_PLAN_BODY, HttpStatusCode.OK, JSON_HEADERS)
                }
            }
            val billing = FakeBillingClient()
            val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})

            vm.signIn()
            runCurrent()
            billing.emitPurchase(Purchase(token = "tok", productId = "premium_monthly", acknowledged = false))
            runCurrent()
            slowRead.complete(Unit)
            dispatcher.scheduler.advanceUntilIdle()

            assertEquals(true, vm.uiState.value.entitlement?.premiumActive)
        }

    @Test
    fun `signing out forgets the plan`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { respond(PREMIUM_PLAN_BODY, HttpStatusCode.OK, JSON_HEADERS) }
        val vm = BillingViewModel(FakeBillingClient(), BillingApi(http), onEntitlementChanged = {})
        vm.signIn()
        dispatcher.scheduler.advanceUntilIdle()

        vm.signOut()

        assertNull(vm.uiState.value.entitlement)
    }

    @Test
    fun `a plan read still in flight at sign-out never lands`() = runTest(dispatcher) {
        val slowRead = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            slowRead.await()
            respond(PREMIUM_PLAN_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = BillingViewModel(FakeBillingClient(), BillingApi(http), onEntitlementChanged = {})

        vm.signIn()
        runCurrent()
        vm.signOut()
        slowRead.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertNull(vm.uiState.value.entitlement)
    }

    @Test
    fun `a failed plan read keeps the last known plan and shows no error`() = runTest(dispatcher) {
        var reads = 0
        val http = platformHttp(dispatcher) {
            reads++
            if (reads == 1) {
                respond(PREMIUM_PLAN_BODY, HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond("""{"error":{"code":"internal_error"}}""", HttpStatusCode.InternalServerError, JSON_HEADERS)
            }
        }
        val vm = BillingViewModel(FakeBillingClient(), BillingApi(http), onEntitlementChanged = {})
        vm.signIn()
        dispatcher.scheduler.advanceUntilIdle()

        vm.reconcile()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, reads)
        assertEquals(true, vm.uiState.value.entitlement?.premiumActive)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `the catalogue reads loading until Play answers, then available`() = runTest(dispatcher) {
        val billing = FakeBillingClient().apply { answer(null) }
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = {})
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.loading)
        assertFalse(vm.uiState.value.available)

        billing.answer(listOf(PREMIUM_PRODUCT))
        dispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.loading)
        assertTrue(vm.uiState.value.available)
    }

    @Test
    fun `an empty answer is unavailable, not loading, and retry asks Play again`() = runTest(dispatcher) {
        val billing = FakeBillingClient(available = false)
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = {})
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.loading)
        assertFalse(vm.uiState.value.available)

        vm.refreshCatalog()

        assertEquals(1, billing.refreshes)
    }

    @Test
    fun `a flow that fails to launch ends the spinner with the purchase-failed message`() = runTest(dispatcher) {
        val billing = FakeBillingClient(launchOutcome = { PurchaseOutcome.Failed(-1) })
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = {})

        vm.subscribe(activity, PREMIUM_PRODUCT)
        dispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.inFlight)
        assertEquals(UserMessage(com.superin.app.R.string.billing_purchase_failed), vm.uiState.value.error)
    }

    @Test
    fun `errorShown clears the message and leaves the rest of the state`() = runTest(dispatcher) {
        val billing = FakeBillingClient(launchOutcome = { PurchaseOutcome.Failed(-1) })
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = {})
        vm.subscribe(activity, PREMIUM_PRODUCT)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(UserMessage(com.superin.app.R.string.billing_purchase_failed), vm.uiState.value.error)

        vm.errorShown()

        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.available)
    }

    @Test
    fun `a verified purchase is not posted again on the next foreground`() = runTest(dispatcher) {
        var verifyCalls = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath == VERIFY_PATH) verifyCalls++
            respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val billing = FakeBillingClient()
        var successes = 0
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = { successes++ })

        billing.emitPurchase(Purchase(token = "tok", productId = "premium_monthly", acknowledged = false))
        dispatcher.scheduler.advanceUntilIdle()
        vm.reconcile()
        vm.reconcile()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, verifyCalls)
        assertEquals(1, successes)
    }

    @Test
    fun `a verify that failed transiently is still retried on the next foreground`() = runTest(dispatcher) {
        var verifyCalls = 0
        val http = platformHttp(dispatcher) { request ->
            val plan = request.url.encodedPath != VERIFY_PATH
            if (plan) return@platformHttp respond(FREE_PLAN_BODY, HttpStatusCode.OK, JSON_HEADERS)
            verifyCalls++
            if (verifyCalls == 1) {
                respond("""{"error":{"code":"service_unavailable"}}""", HttpStatusCode.ServiceUnavailable, JSON_HEADERS)
            } else {
                respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val billing = FakeBillingClient()
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})

        billing.emitPurchase(Purchase(token = "tok", productId = "premium_monthly", acknowledged = false))
        dispatcher.scheduler.advanceUntilIdle()
        vm.reconcile()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, verifyCalls)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `an acknowledged purchase is synced once a session, so a missed renewal still lands`() = runTest(dispatcher) {
        var verifyCalls = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath == VERIFY_PATH) verifyCalls++
            respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val billing = FakeBillingClient()
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})

        billing.emitPurchase(Purchase(token = "renewed", productId = "premium_monthly", acknowledged = true))
        dispatcher.scheduler.advanceUntilIdle()
        vm.reconcile()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, verifyCalls)
    }

    @Test
    fun `a background sync that fails shows no error`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) {
            respond("""{"error":{"code":"service_unavailable"}}""", HttpStatusCode.ServiceUnavailable, JSON_HEADERS)
        }
        val billing = FakeBillingClient()
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})

        billing.emitPurchase(Purchase(token = "tok", productId = "premium_monthly", acknowledged = true))
        dispatcher.scheduler.advanceUntilIdle()

        assertNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.inFlight)
    }

    @Test
    fun `restore re-posts a purchase already settled this session`() = runTest(dispatcher) {
        var verifyCalls = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath == VERIFY_PATH) verifyCalls++
            respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val purchase = Purchase(token = "tok", productId = "premium_monthly", acknowledged = true)
        val billing = FakeBillingClient().apply { queried = listOf(purchase) }
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})
        billing.emitPurchase(purchase)
        dispatcher.scheduler.advanceUntilIdle()

        vm.restore()
        assertTrue(vm.uiState.value.inFlight)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, verifyCalls)
        assertFalse(vm.uiState.value.inFlight)
    }

    @Test
    fun `restore with nothing on the Google account says so`() = runTest(dispatcher) {
        val vm = BillingViewModel(FakeBillingClient(), BillingApi(okHttp()), onEntitlementChanged = {})

        vm.restore()
        dispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.inFlight)
        assertEquals(UserMessage(com.superin.app.R.string.billing_nothing_to_restore), vm.uiState.value.error)
    }

    @Test
    fun `restore when Play cannot answer says purchases are unavailable`() = runTest(dispatcher) {
        val billing = FakeBillingClient().apply { queried = null }
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = {})

        vm.restore()
        dispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.inFlight)
        assertEquals(UserMessage(com.superin.app.R.string.billing_unavailable), vm.uiState.value.error)
    }

    @Test
    fun `a restore that is refused reports why`() = runTest(dispatcher) {
        val billing = FakeBillingClient().apply {
            queried = listOf(Purchase(token = "someone-elses", productId = "premium_monthly", acknowledged = true))
        }
        val vm = BillingViewModel(billing, BillingApi(claimedHttp()), onEntitlementChanged = {})

        vm.restore()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(CLAIMED_MESSAGE, vm.uiState.value.error)
        assertFalse(vm.uiState.value.inFlight)
    }

    @Test
    fun `signing in after a sign-out syncs this device's purchases, a cold start leaves it to Play`() =
        runTest(dispatcher) {
            var verifyCalls = 0
            val http = platformHttp(dispatcher) { request ->
                if (request.url.encodedPath == VERIFY_PATH) verifyCalls++
                respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
            }
            val billing = FakeBillingClient().apply {
                queried = listOf(Purchase(token = "device", productId = "premium_monthly", acknowledged = true))
            }
            val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})

            vm.signIn() // cold start: already signed in
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(0, billing.queries)

            vm.signOut()
            vm.signIn()
            dispatcher.scheduler.advanceUntilIdle()

            assertEquals(1, billing.queries)
            assertEquals(1, verifyCalls)
            assertNull(vm.uiState.value.error)
        }

    @Test
    fun `a restore re-posts a token a background sync found claimed, and reports it this time`() = runTest(dispatcher) {
        var verifyCalls = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath == VERIFY_PATH) verifyCalls++
            respond(CLAIMED_BODY, HttpStatusCode.Conflict, JSON_HEADERS)
        }
        val purchase = Purchase(token = "claimed", productId = "premium_monthly", acknowledged = true)
        val billing = FakeBillingClient().apply { queried = listOf(purchase) }
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})

        billing.emitPurchase(purchase)
        dispatcher.scheduler.advanceUntilIdle()
        assertNull(vm.uiState.value.error)

        vm.restore()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, verifyCalls)
        assertEquals(CLAIMED_MESSAGE, vm.uiState.value.error)
    }

    @Test
    fun `a restore racing the at-connect sync posts the token once`() = runTest(dispatcher) {
        var verifyCalls = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath == VERIFY_PATH) verifyCalls++
            respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val purchase = Purchase(token = "tok", productId = "premium_monthly", acknowledged = true)
        val billing = FakeBillingClient().apply { queried = listOf(purchase) }
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})

        billing.emitPurchase(purchase)
        vm.restore()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, verifyCalls)
        assertFalse(vm.uiState.value.inFlight)
    }

    @Test
    fun `an answer replayed from before this ViewModel neither restores nor repaints`() = runTest(dispatcher) {
        val billing = FakeBillingClient().apply { emitOutcome(PurchaseOutcome.AlreadyOwned) }
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = {})
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, billing.queries)
        assertFalse(vm.uiState.value.inFlight)

        billing.emitOutcome(PurchaseOutcome.Failed(-1))
        dispatcher.scheduler.advanceUntilIdle()
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `a plan the server reads as free gets the settled purchase re-posted on the next foreground`() =
        runTest(dispatcher) {
            var verifyCalls = 0
            val http = platformHttp(dispatcher) { request ->
                if (request.url.encodedPath == VERIFY_PATH) {
                    verifyCalls++
                    respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
                } else {
                    // The renewal's RTDN never arrived: the server's premium_until has passed.
                    respond(FREE_PLAN_BODY, HttpStatusCode.OK, JSON_HEADERS)
                }
            }
            val billing = FakeBillingClient()
            val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})
            billing.emitPurchase(Purchase(token = "renewed", productId = "premium_monthly", acknowledged = true))
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(1, verifyCalls)

            vm.reconcile() // reads the plan as free
            dispatcher.scheduler.advanceUntilIdle()
            vm.reconcile() // re-posts, so the server re-reads Play
            dispatcher.scheduler.advanceUntilIdle()

            assertEquals(2, verifyCalls)
        }

    @Test
    fun `a payment fixed in Play's in-app message re-posts the purchase, settled or not`() = runTest(dispatcher) {
        var verifyCalls = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath == VERIFY_PATH) verifyCalls++
            respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
        }
        val purchase = Purchase(token = "held", productId = "premium_monthly", acknowledged = true)
        val billing = FakeBillingClient().apply { queried = listOf(purchase) }
        val vm = BillingViewModel(billing, BillingApi(http), onEntitlementChanged = {})
        billing.emitPurchase(purchase)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, verifyCalls)

        vm.showInAppMessages(activity)
        val onFixed = checkNotNull(billing.onSubscriptionUpdated)
        onFixed()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, billing.queries)
        assertEquals(2, verifyCalls)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `a signed-out user is not shown Play's in-app messages`() = runTest(dispatcher) {
        val billing = FakeBillingClient()
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = {})

        vm.signOut()
        vm.showInAppMessages(activity)

        assertNull(billing.onSubscriptionUpdated)
    }

    @Test
    fun `a new Subscribe clears the last attempt's failure`() = runTest(dispatcher) {
        var outcome: PurchaseOutcome = PurchaseOutcome.Failed(-1)
        val billing = FakeBillingClient(launchOutcome = { outcome })
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = {})
        vm.subscribe(activity, PREMIUM_PRODUCT)
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.error != null)

        outcome = PurchaseOutcome.Canceled
        vm.subscribe(activity, PREMIUM_PRODUCT)

        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `a payment fixed after signing out syncs nothing`() = runTest(dispatcher) {
        val billing = FakeBillingClient().apply {
            queried = listOf(Purchase(token = "held", productId = "premium_monthly", acknowledged = true))
        }
        val vm = BillingViewModel(billing, BillingApi(okHttp()), onEntitlementChanged = {})
        vm.showInAppMessages(activity)
        val onFixed = checkNotNull(billing.onSubscriptionUpdated)

        vm.signOut()
        onFixed()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, billing.queries)
    }
}

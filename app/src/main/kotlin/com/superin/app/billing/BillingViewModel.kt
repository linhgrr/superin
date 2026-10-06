package com.superin.app.billing

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.app.R
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Everything the billing screen renders, in one value.
 *
 * [loading] and [available] derive from [BillingClient.products] rather than carrying flags
 * of their own: null there is "Play has not answered yet", empty is "nothing to buy", so a
 * second signal here would only be a second thing to keep in step with the first.
 */
data class BillingUiState(
    val products: List<BillingProduct> = emptyList(),
    val inFlight: Boolean = false,
    val loading: Boolean = true,
    val available: Boolean = false,
    val error: UserMessage? = null,
    /**
     * The caller's plan as the server last reported it, or null while that is unknown (not
     * asked yet, or the ask failed). Screens read null as free: offering the paywall to a
     * subscriber the app could not reach costs one tap, hiding it from a buyer costs a sale.
     */
    val entitlement: EntitlementOut? = null,
)

/**
 * Collects purchases off [billing] and verifies each one not yet settled against the server,
 * driving [uiState] for the Route/Screen pair Task 6 adds.
 *
 * @param onEntitlementChanged called once a purchase verifies, so whatever holds the user's
 *   entitlement can refresh. A callback rather than a dependency on that ViewModel directly
 *   -- this class has no business reaching into another VM, and the Route wires the two
 *   together (see the no-VM-to-VM rule this task's brief calls out).
 * @param planStale `StoreViewModel.planStale`: the Store just asked the server something the
 *   plan decides, so the plan is re-read to match. A Flow for the same no-VM-to-VM reason.
 */
class BillingViewModel(
    private val billing: BillingClient,
    private val api: BillingApi,
    planStale: Flow<Unit> = emptyFlow(),
    private val onEntitlementChanged: () -> Unit,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BillingUiState())
    val uiState: StateFlow<BillingUiState> = _uiState.asStateFlow()

    /**
     * Fires once each time a purchase verifies, so the Route can navigate away -- and, on a
     * paywall an Install opened, so the shell can finish that install. A
     * [SharedFlow], not a field on [uiState]: navigation is a one-shot event, and a
     * StateFlow would re-deliver its latest value on every re-subscribe -- a config
     * change would then navigate a second time off a purchase already handled. Distinct
     * from [onEntitlementChanged], which refreshes the shell's entitlement rather than
     * moving the user: the two consumers are not the same event.
     */
    private val _purchased = MutableSharedFlow<Unit>()
    val purchased: SharedFlow<Unit> = _purchased.asSharedFlow()

    /**
     * What [reconcile] re-posts from. `billing.outcomes` is a plain `Flow` -- Play delivers
     * purchases as a stream, not a queryable snapshot -- so there is nothing to re-read
     * without keeping the last emission ourselves.
     */
    private var lastPurchases: List<Purchase> = emptyList()
    private val verificationJobs = mutableSetOf<Job>()
    private var entitlementJob: Job? = null
    private var accountActive = true

    /**
     * Tokens verify has already answered with a 403 (`purchase_account_mismatch`) or 409
     * (`purchase_already_claimed`) -- both terminal for that token, unlike a 402/503 the
     * reconcile-on-resume loop should keep retrying. Without this, every reopen of the
     * paywall while an unacknowledgeable or already-claimed purchase still sits in
     * `lastPurchases` would repaint the same error.
     */
    private val terminalTokens = mutableSetOf<String>()

    /**
     * Tokens verify already accepted this session. `lastPurchases` keeps the copy Play
     * delivered at purchase time, still marked unacknowledged, so without this every
     * foreground re-posted a purchase the server had already applied -- one more Play API
     * call each time, and the success screen again if the paywall happened to be open.
     */
    private val verifiedTokens = mutableSetOf<String>()

    /**
     * One verify at a time, the settled check made under it: two callers holding the same
     * token -- a restore racing the at-connect sync, a doubled already-owned -- post it once.
     * The second waits, then finds it settled.
     */
    private val verifyLock = Mutex()

    init {
        viewModelScope.launch {
            billing.products.collect { products ->
                _uiState.update {
                    it.copy(
                        products = products.orEmpty(),
                        loading = products == null,
                        available = !products.isNullOrEmpty(),
                    )
                }
            }
        }
        viewModelScope.launch {
            billing.outcomes.collect { outcome -> handleOutcome(outcome) }
        }
        // viewModelScope, like StoreViewModel's rejection collector: it outlives a rotation and
        // a sign-out, and refreshEntitlement itself refuses a signed-out account.
        viewModelScope.launch { planStale.collect { refreshEntitlement() } }
    }

    /** The paywall's entry and its retry: asks Play again if the last answer was empty. */
    fun refreshCatalog() = billing.refresh()

    fun subscribe(activity: Activity, product: BillingProduct) {
        // A fresh attempt: the last one's failure must not sit under this one's spinner.
        _uiState.update { it.copy(inFlight = true, error = null) }
        billing.launchPurchase(activity, product)
    }

    /**
     * Re-posts every purchase not yet settled as of the last snapshot seen, and re-reads the
     * plan -- it changes off-device too (a renewal, a refund, a cancel in Play).
     */
    fun reconcile() {
        if (!accountActive) return
        launchTracked { verifyPurchases(lastPurchases, report = false) }
        refreshEntitlement()
    }

    /**
     * A sign-in after a sign-out also syncs this device's Play purchases to the account just
     * signed in, so Premium follows the Google account without a tap. Not at cold start: the
     * query Play runs when it connects already syncs then, and one made now would race that
     * connection (a second auto-reconnect fails with DEVELOPER_ERROR).
     */
    fun signIn() {
        val wasSignedOut = !accountActive
        accountActive = true
        refreshEntitlement()
        if (!wasSignedOut) return
        syncFromPlay()
    }

    /**
     * Play's own transactional messages over [activity] -- a declined renewal's "fix your
     * payment" -- asked on every foreground, as Play recommends. A payment fixed there
     * re-syncs the purchase, so the plan catches up without waiting on the RTDN.
     */
    fun showInAppMessages(activity: Activity) {
        if (!accountActive) return
        billing.showInAppMessages(activity) { if (accountActive) syncFromPlay() }
    }

    /** The snackbar showing [BillingUiState.error] has gone; forget it so it is not shown again. */
    fun errorShown() {
        _uiState.update { it.copy(error = null) }
    }

    /**
     * The paywall's "Restore purchases", and what an already-owned answer from Play runs:
     * asks Play for this Google account's purchases and posts every one again, even those
     * settled this session -- the user asked, so each outcome is reported.
     */
    fun restore() {
        if (!accountActive) return
        _uiState.update { it.copy(inFlight = true, error = null) }
        launchTracked {
            val purchases = billing.queryPurchases()
            when {
                purchases == null ->
                    _uiState.update { it.copy(inFlight = false, error = UserMessage(R.string.billing_unavailable)) }
                purchases.isEmpty() -> _uiState.update {
                    it.copy(inFlight = false, error = UserMessage(R.string.billing_nothing_to_restore))
                }
                else -> {
                    verifiedTokens.clear()
                    terminalTokens.clear()
                    lastPurchases = purchases
                    verifyPurchases(purchases, report = true)
                }
            }
        }
    }

    /** Cancels account-bound verification while leaving Play collectors reusable. */
    fun signOut() {
        accountActive = false
        verificationJobs.toList().forEach(Job::cancel)
        verificationJobs.clear()
        entitlementJob?.cancel()
        lastPurchases = emptyList()
        terminalTokens.clear()
        verifiedTokens.clear()
        _uiState.update { it.copy(inFlight = false, error = null, entitlement = null) }
    }

    /**
     * One read at a time, the newest winning: a slow answer from before a purchase must not
     * land after it. Silent on failure -- the plan is an extra on screens that work without
     * it, and the next foreground asks again. Public for the Shell, which re-reads the plan
     * after each chat turn so the message allowance it carries stays current.
     */
    fun refreshEntitlement() {
        // Like every other entry point: a signed-out account reads no plan (see signOut).
        if (!accountActive) return
        entitlementJob?.cancel()
        entitlementJob = viewModelScope.launch {
            try {
                val entitlement = api.entitlement()
                // Free on the server while Play may still hold a purchase settled this session:
                // a renewal whose RTDN never arrived. Unsettle it so the next reconcile posts it
                // again and the server re-reads Play; a token that really lapsed just 402s.
                if (!entitlement.premiumActive) verifiedTokens.clear()
                _uiState.update { it.copy(entitlement = entitlement) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last known plan; see the KDoc.
            }
        }
    }

    /**
     * Only [PurchaseOutcome.Success] verifies against the server; the others are resolved
     * entirely client-side -- Play never delivered a purchase for the backend to check.
     */
    private fun handleOutcome(outcome: PurchaseOutcome) {
        when (outcome) {
            is PurchaseOutcome.Success -> {
                if (!accountActive) return
                lastPurchases = outcome.purchases
                // Reported only while the user is waiting on Play's sheet; the same Success
                // arriving from the at-connect query is a background sync.
                val report = _uiState.value.inFlight
                launchTracked { verifyPurchases(outcome.purchases, report) }
            }
            // Silent: the user backing out of Play's sheet is not an error.
            PurchaseOutcome.Canceled -> _uiState.update { it.copy(inFlight = false) }
            // The last two answer a Subscribe tap, so only while one is in flight: `outcomes`
            // replays its latest value to a new collector, and a replayed answer must neither
            // run a restore nobody asked for nor repaint a failure from a previous visit.
            //
            // Play says this Google account already has it: the fix is a restore, not a message.
            PurchaseOutcome.AlreadyOwned -> if (_uiState.value.inFlight) restore()
            is PurchaseOutcome.Failed -> if (_uiState.value.inFlight) {
                _uiState.update { it.copy(inFlight = false, error = UserMessage(R.string.billing_purchase_failed)) }
            }
        }
    }

    /**
     * Asks Play for this Google account's purchases and posts them in the background, even a
     * token settled this session: whatever sent us here says Play's answer has changed.
     */
    private fun syncFromPlay() = launchTracked {
        val purchases = billing.queryPurchases() ?: return@launchTracked
        lastPurchases = purchases
        verifiedTokens.clear()
        verifyPurchases(purchases, report = false)
    }

    /** Account-bound work: [signOut] cancels every job started here. */
    private fun launchTracked(block: suspend () -> Unit) {
        lateinit var job: Job
        job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } finally {
                verificationJobs.remove(job)
            }
        }
        verificationJobs.add(job)
        job.start()
    }

    /**
     * Posts every purchase not settled this session -- acknowledged ones too: the server
     * re-reads each from Play, so a synced token refreshes `premium_until` (a renewal RTDN
     * missed) and binds a purchase to the account that restores it.
     *
     * [report] is whether the user is waiting on this (a purchase sheet, a restore tap). Only
     * then does a failure reach the screen; a background sync that fails is retried on the
     * next foreground instead of painting an error nobody asked for.
     *
     * Writes `error`/`inFlight` per iteration, so a multi-item emission would leave only the
     * last purchase's outcome standing. Unmodeled deliberately: Play carries one subscription
     * per emission for this app's single product, so there is nothing to aggregate.
     */
    private suspend fun verifyPurchases(purchases: List<Purchase>, report: Boolean) {
        for (purchase in purchases) {
            verifyLock.withLock {
                if (purchase.token in terminalTokens || purchase.token in verifiedTokens) return@withLock
                try {
                    val entitlement = api.verify(purchase.token)
                    verifiedTokens += purchase.token
                    // Supersedes a plan read still in flight: that answer predates this purchase.
                    entitlementJob?.cancel()
                    _uiState.update { it.copy(inFlight = false, error = null, entitlement = entitlement) }
                    onEntitlementChanged()
                    _purchased.emit(Unit)
                } catch (e: CancellationException) {
                    // Rethrown before the Exception arm below, mirroring AuthService.logout --
                    // structured concurrency needs cancellation to keep propagating.
                    throw e
                } catch (e: ApiException) {
                    // 403 (purchase_account_mismatch) and 409 (purchase_already_claimed) are
                    // terminal for this token: no retry will ever succeed, so re-posting it on
                    // every reconcile-on-resume would only repaint the same error. 402/503 stay
                    // out of this set -- those are exactly what the reconcile loop is for.
                    if (e.httpStatus == 403 || e.httpStatus == 409) {
                        terminalTokens += purchase.token
                    }
                    if (report) _uiState.update { it.copy(inFlight = false, error = e.toUserMessage()) }
                } catch (e: Exception) {
                    // Generic Exception, not just ApiException: PlatformHttp wraps only a non-2xx
                    // HTTP response as ApiException -- a dropped connection, timeout, or malformed
                    // body during api.verify() surfaces as an IOException/SerializationException/
                    // transport exception instead, and this collector runs for the life of the
                    // ViewModel, so letting one escape here would crash the app (or, past that,
                    // silently kill purchase verification for good). toUserMessage()'s `else`
                    // branch already maps anything that is not an ApiException to
                    // superin_error_network, so no second `when` belongs here (same shape as
                    // StoreViewModel.mutate/loadCatalog).
                    if (report) _uiState.update { it.copy(inFlight = false, error = e.toUserMessage()) }
                }
            }
        }
        // A restore whose every token was already settled posted nothing; it still ends.
        if (report) _uiState.update { it.copy(inFlight = false) }
    }
}

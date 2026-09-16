package com.superin.app.billing

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything the billing screen renders, in one value.
 *
 * [available] derives from [products] rather than carrying its own flag: the stub (and the
 * real Play wrapper later) reports an empty catalogue precisely when Play is unreachable or
 * BILLING_UNAVAILABLE, so a second signal here would only be a second thing to keep in step
 * with the first.
 */
data class BillingUiState(
    val products: List<BillingProduct> = emptyList(),
    val inFlight: Boolean = false,
    val available: Boolean = false,
    val error: UserMessage? = null,
)

/**
 * Collects purchases off [billing] and verifies each unacknowledged one against the server,
 * driving [uiState] for the Route/Screen pair Task 6 adds.
 *
 * @param onEntitlementChanged called once a purchase verifies, so whatever holds the user's
 *   entitlement can refresh. A callback rather than a dependency on that ViewModel directly
 *   -- this class has no business reaching into another VM, and the Route wires the two
 *   together (see the no-VM-to-VM rule this task's brief calls out).
 */
class BillingViewModel(
    private val billing: BillingClient,
    private val api: BillingApi,
    private val onEntitlementChanged: () -> Unit,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BillingUiState())
    val uiState: StateFlow<BillingUiState> = _uiState.asStateFlow()

    /**
     * Fires once each time a purchase verifies, so the Route can navigate away. A
     * [SharedFlow], not a field on [uiState]: navigation is a one-shot event, and a
     * StateFlow would re-deliver its latest value on every re-subscribe -- a config
     * change would then navigate a second time off a purchase already handled. Distinct
     * from [onEntitlementChanged], which refreshes the shell's entitlement rather than
     * moving the user: the two consumers are not the same event.
     */
    private val _purchased = MutableSharedFlow<Unit>()
    val purchased: SharedFlow<Unit> = _purchased.asSharedFlow()

    /**
     * What [reconcile] re-posts from. `billing.purchases` is a plain `Flow` -- Play delivers
     * purchases as a stream, not a queryable snapshot -- so there is nothing to re-read
     * without keeping the last emission ourselves.
     */
    private var lastPurchases: List<Purchase> = emptyList()
    private val verificationJobs = mutableSetOf<Job>()
    private var accountActive = true

    init {
        viewModelScope.launch {
            billing.products.collect { products ->
                _uiState.update { it.copy(products = products, available = products.isNotEmpty()) }
            }
        }
        viewModelScope.launch {
            billing.purchases.collect { purchases ->
                if (!accountActive) return@collect
                lastPurchases = purchases
                launchVerification(purchases)
            }
        }
    }

    fun subscribe(activity: Activity, product: BillingProduct) {
        _uiState.update { it.copy(inFlight = true) }
        billing.launchPurchase(activity, product)
    }

    /** Re-posts every purchase still unacknowledged as of the last snapshot seen. */
    fun reconcile() {
        if (!accountActive) return
        launchVerification(lastPurchases)
    }

    fun signIn() {
        accountActive = true
    }

    /** Cancels account-bound verification while leaving Play collectors reusable. */
    fun signOut() {
        accountActive = false
        verificationJobs.toList().forEach(Job::cancel)
        verificationJobs.clear()
        lastPurchases = emptyList()
        _uiState.update { it.copy(inFlight = false, error = null) }
    }

    private fun launchVerification(purchases: List<Purchase>) {
        lateinit var job: Job
        job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                verifyUnacknowledged(purchases)
            } finally {
                verificationJobs.remove(job)
            }
        }
        verificationJobs.add(job)
        job.start()
    }

    // Loops over every unacknowledged purchase in one emission and writes `error`/`inFlight`
    // per iteration, so a multi-item emission would leave only the last purchase's outcome
    // standing. Unmodeled deliberately: `purchases` carries one purchase per emission in
    // practice (see StubBillingClient/the real Play wrapper it stands in for), so there is
    // nothing today that aggregates across a batch.
    private suspend fun verifyUnacknowledged(purchases: List<Purchase>) {
        for (purchase in purchases.filterNot { it.acknowledged }) {
            try {
                api.verify(purchase.token)
                _uiState.update { it.copy(inFlight = false, error = null) }
                onEntitlementChanged()
                _purchased.emit(Unit)
            } catch (e: CancellationException) {
                // Rethrown before the Exception arm below, mirroring AuthService.logout --
                // structured concurrency needs cancellation to keep propagating.
                throw e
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
                _uiState.update { it.copy(inFlight = false, error = e.toUserMessage()) }
            }
        }
    }
}

package com.superin.app.billing

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
     * What [reconcile] re-posts from. `billing.purchases` is a plain `Flow` -- Play delivers
     * purchases as a stream, not a queryable snapshot -- so there is nothing to re-read
     * without keeping the last emission ourselves.
     */
    private var lastPurchases: List<Purchase> = emptyList()

    init {
        viewModelScope.launch {
            billing.products.collect { products ->
                _uiState.update { it.copy(products = products, available = products.isNotEmpty()) }
            }
        }
        viewModelScope.launch {
            billing.purchases.collect { purchases ->
                lastPurchases = purchases
                verifyUnacknowledged(purchases)
            }
        }
    }

    fun subscribe(activity: Activity, product: BillingProduct) {
        _uiState.update { it.copy(inFlight = true) }
        billing.launchPurchase(activity, product)
    }

    /** Re-posts every purchase still unacknowledged as of the last snapshot seen. */
    fun reconcile() {
        viewModelScope.launch { verifyUnacknowledged(lastPurchases) }
    }

    private suspend fun verifyUnacknowledged(purchases: List<Purchase>) {
        for (purchase in purchases.filterNot { it.acknowledged }) {
            try {
                api.verify(purchase.token)
                _uiState.update { it.copy(inFlight = false, error = null) }
                onEntitlementChanged()
            } catch (e: CancellationException) {
                // Rethrown before the ApiException arm below, mirroring AuthService.logout --
                // structured concurrency needs cancellation to keep propagating.
                throw e
            } catch (e: ApiException) {
                // toUserMessage() already maps purchase_already_claimed/billing_disabled (see
                // its KDoc) -- no second code->message table belongs here.
                _uiState.update { it.copy(inFlight = false, error = e.toUserMessage()) }
            }
        }
    }
}

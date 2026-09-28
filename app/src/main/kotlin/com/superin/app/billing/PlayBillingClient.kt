package com.superin.app.billing

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.InAppMessageParams
import com.android.billingclient.api.InAppMessageResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.queryPurchasesAsync
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import com.android.billingclient.api.BillingClient as GoogleBillingClient
import com.android.billingclient.api.Purchase as GooglePurchase

private const val TAG = "PlayBillingClient"
private val SUBS_QUERY = QueryPurchasesParams.newBuilder().setProductType(GoogleBillingClient.ProductType.SUBS).build()
private val TRANSACTIONAL_MESSAGES = InAppMessageParams.newBuilder()
    .addInAppMessageCategoryToShow(InAppMessageParams.InAppMessageCategoryId.TRANSACTIONAL)
    .build()

/**
 * The real [BillingClient] -- a thin wrapper around Play's own `BillingClient`, aliased to
 * `GoogleBillingClient`/`GooglePurchase` here because both this class and [Purchase] share a
 * name with a Play SDK type.
 *
 * @param userId the same account-binding seam [StubBillingClient] takes, read fresh at each
 *   [launchPurchase] call -- see that class's KDoc for why it lives on the constructor.
 */
class PlayBillingClient(context: Context, private val userId: () -> String?) : BillingClient {

    private val _products = MutableStateFlow<List<BillingProduct>?>(null)
    override val products: StateFlow<List<BillingProduct>?> = _products.asStateFlow()

    // replay = 1, matching StubBillingClient: a late subscriber still sees the latest outcome.
    private val _outcomes = MutableSharedFlow<PurchaseOutcome>(replay = 1)
    override val outcomes: SharedFlow<PurchaseOutcome> = _outcomes.asSharedFlow()

    /**
     * The one product's raw [ProductDetails], cached from the last successful
     * `queryProductDetailsAsync` so [launchPurchase] can read its offer token without a
     * second async round trip through Play.
     */
    @Volatile
    private var latestProductDetails: ProductDetails? = null

    /**
     * An in-app-message request made while not connected -- the cold-start foreground, or a
     * return after Play dropped the connection -- run once the connection is up. Weak: the
     * Activity may be gone by then. Volatile: written on main, taken on the binder thread
     * Play delivers setup results on.
     */
    @Volatile
    private var pendingInAppMessages: Pair<WeakReference<Activity>, () -> Unit>? = null

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        handlePurchaseUpdate(billingResult.responseCode, purchases)
    }

    private val stateListener = object : BillingClientStateListener {
        override fun onBillingSetupFinished(billingResult: BillingResult) {
            // DEVELOPER_ERROR while not disconnected is "a connect is already in progress" --
            // a second one collided with it -- not this connection's verdict: the connect in
            // progress reports its own next. Acting on it would drop the held request and
            // flash "unavailable". A genuine failure leaves the state DISCONNECTED.
            if (billingResult.responseCode == GoogleBillingClient.BillingResponseCode.DEVELOPER_ERROR &&
                playClient.connectionState != GoogleBillingClient.ConnectionState.DISCONNECTED
            ) {
                return
            }
            // Taken whatever the result: a failed setup must not leave it parked for some much
            // later reconnect to fire over a stale window -- the next resume asks again.
            val held = pendingInAppMessages
            pendingInAppMessages = null
            if (billingResult.responseCode != GoogleBillingClient.BillingResponseCode.OK) {
                _products.value = emptyList()
                return
            }
            queryProducts()
            queryExistingPurchases()
            held?.let { (ref, onSubscriptionUpdated) ->
                val activity = ref.get()?.takeUnless { it.isFinishing || it.isDestroyed } ?: return@let
                // Back on main: this callback runs on a binder thread, and the call reads the
                // Activity's views.
                activity.runOnUiThread { showInAppMessages(activity, onSubscriptionUpdated) }
            }
        }

        // Nothing to do: enableAutoServiceReconnection below has Play re-establish the
        // connection itself on the next call made while disconnected.
        override fun onBillingServiceDisconnected() = Unit
    }

    private val playClient: GoogleBillingClient = GoogleBillingClient.newBuilder(context)
        .setListener(purchasesUpdatedListener)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    init {
        playClient.startConnection(stateListener)
    }

    private fun queryProducts() {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PREMIUM_PRODUCT_ID)
                        .setProductType(GoogleBillingClient.ProductType.SUBS)
                        .build(),
                ),
            )
            .build()
        playClient.queryProductDetailsAsync(params) { billingResult, result ->
            if (billingResult.responseCode != GoogleBillingClient.BillingResponseCode.OK) {
                latestProductDetails = null
                _products.value = emptyList()
                return@queryProductDetailsAsync
            }
            val details = result.productDetailsList.firstOrNull()
            val product = details?.toBillingProduct()
            latestProductDetails = details.takeIf { product != null }
            _products.value = listOfNotNull(product)
        }
    }

    private fun queryExistingPurchases() {
        playClient.queryPurchasesAsync(SUBS_QUERY) { billingResult, purchases ->
            // A query is not a purchase attempt: a failure here has nothing to tell the user,
            // and must not reach the paywall as "the purchase didn't go through".
            if (billingResult.responseCode == GoogleBillingClient.BillingResponseCode.OK) {
                handlePurchaseUpdate(billingResult.responseCode, purchases)
            }
        }
    }

    override suspend fun queryPurchases(): List<Purchase>? {
        val result = playClient.queryPurchasesAsync(SUBS_QUERY)
        if (result.billingResult.responseCode != GoogleBillingClient.BillingResponseCode.OK) return null
        return result.purchasesList
            .filter { it.purchaseState == GooglePurchase.PurchaseState.PURCHASED }
            .map { it.toDomainPurchase() }
    }

    // ponytail: a PENDING purchase is dropped, not surfaced -- Play delivers one for a
    // subscription only on a prepaid plan (enablePrepaidPlans), and this app sells an
    // auto-renewing base plan. Add a Pending outcome and notice alongside a prepaid plan.
    private fun handlePurchaseUpdate(responseCode: Int, purchases: List<GooglePurchase>?) {
        val completed = purchases.orEmpty()
            .filterNot { it.purchaseState == GooglePurchase.PurchaseState.PENDING }
            .map { it.toDomainPurchase() }
        toPurchaseOutcome(responseCode, completed)?.let { _outcomes.tryEmit(it) }
    }

    override fun showInAppMessages(activity: Activity, onSubscriptionUpdated: () -> Unit) {
        // Connected only: in any other state this call reconnects on the calling thread --
        // main, from ON_RESUME. While connecting that fails with DEVELOPER_ERROR (see
        // refresh()); while disconnected it blocks main for up to 3 s on API 29+, and on
        // older APIs gives up at once and never answers. So it is held, and a dropped
        // connection is redialled asynchronously; the setup's OK runs it.
        val state = playClient.connectionState
        if (state != GoogleBillingClient.ConnectionState.CONNECTED) {
            pendingInAppMessages = WeakReference(activity) to onSubscriptionUpdated
            if (state == GoogleBillingClient.ConnectionState.DISCONNECTED) playClient.startConnection(stateListener)
            return
        }
        playClient.showInAppMessages(activity, TRANSACTIONAL_MESSAGES) { result ->
            if (result.responseCode == InAppMessageResult.InAppMessageResponseCode.SUBSCRIPTION_STATUS_UPDATED) {
                onSubscriptionUpdated()
            }
        }
    }

    override fun refresh() {
        // Only a failed answer is worth asking again; a load still in flight answers for
        // itself. startConnection, not the two queries: each query would start its own
        // auto-reconnect, and the second, finding the first still connecting, fails with
        // DEVELOPER_ERROR -- re-firing stateListener non-OK, a flash of "unavailable". One
        // connect; its OK (synchronous when already connected) runs both queries once.
        if (_products.value?.isEmpty() != true) return
        _products.value = null
        playClient.startConnection(stateListener)
    }

    override fun launchPurchase(activity: Activity, product: BillingProduct) {
        // Refuse rather than launch with a null account id: Play would still run the purchase,
        // and the server verifying it falls back to first-poster-wins for the entitlement
        // owner -- exactly the silent mis-binding this guard exists to prevent.
        val accountId = userId()
        if (accountId == null) {
            Log.w(TAG, "refusing launchPurchase for ${product.id}: no signed-in userId to bind it to")
            _outcomes.tryEmit(PurchaseOutcome.Failed(GoogleBillingClient.BillingResponseCode.ERROR))
            return
        }
        val details = latestProductDetails
        val offerToken = details?.basePlan()?.offerToken
        if (details == null || offerToken == null) {
            Log.w(TAG, "refusing launchPurchase for ${product.id}: no offer available yet")
            _outcomes.tryEmit(PurchaseOutcome.Failed(GoogleBillingClient.BillingResponseCode.ERROR))
            return
        }
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .setOfferToken(offerToken)
                        .build(),
                ),
            )
            .setObfuscatedAccountId(accountId)
            .build()
        // Not OK: the sheet never came up. Play also posts this result to the listener, so it
        // can arrive twice -- tolerated: a second Failed repaints the same message, a second
        // AlreadyOwned re-runs the restore, whose verify finds the token already settled --
        // but a paywall relying on the listener alone would spin forever the one time it didn't.
        val code = playClient.launchBillingFlow(activity, flowParams).responseCode
        if (code != GoogleBillingClient.BillingResponseCode.OK) handlePurchaseUpdate(code, null)
    }
}

/**
 * The offer this app sells: the base plan, which Play reports with a null offer id. Not
 * `firstOrNull()` -- Play does not order offers, and a trial or intro offer added later in
 * Play Console would then set both the price shown ("Free") and what gets bought. Trials are
 * ignored on purpose: Play policy requires the paywall to state a trial's terms first.
 * `single`, not `first`: a second base plan (say, yearly) under the same product would be
 * the same guess again, so two of them read as unavailable until the paywall offers a choice.
 */
// ponytail: one base plan only; add plan and offer selection, with trial disclosure, when needed.
private fun ProductDetails.basePlan(): ProductDetails.SubscriptionOfferDetails? =
    subscriptionOfferDetails?.singleOrNull { it.offerId == null }

/** Null when there is no base plan to sell, so the paywall reads unavailable, not priceless. */
internal fun ProductDetails.toBillingProduct(): BillingProduct? {
    // A base plan -- auto-renewing, prepaid or installment -- has exactly one pricing phase.
    val price = basePlan()?.pricingPhases?.pricingPhaseList?.singleOrNull() ?: return null
    // `name`, not `title`: Play's title appends the app name -- "Premium (Monthly) (Superin)".
    return BillingProduct(
        id = productId,
        title = name,
        displayPrice = price.formattedPrice,
        billingPeriod = price.billingPeriod,
    )
}

private fun GooglePurchase.toDomainPurchase(): Purchase =
    Purchase(token = purchaseToken, productId = products.firstOrNull().orEmpty(), acknowledged = isAcknowledged)

/**
 * The pure part of [PlayBillingClient]: Play's own response vocabulary, mapped to
 * [PurchaseOutcome]. [purchases] arrives already filtered of PENDING purchases (see
 * [PlayBillingClient.handlePurchaseUpdate]) and already mapped to this app's own [Purchase] --
 * that split is what keeps this function free of any Play SDK type, and so testable without
 * the Play Billing SDK's test double that does not exist.
 *
 * Returns `null` for an `OK` response with nothing left to report (a null or empty [purchases]) --
 * there is no [PurchaseOutcome] variant for "nothing happened yet", and the caller simply
 * emits nothing.
 */
fun toPurchaseOutcome(responseCode: Int, purchases: List<Purchase>?): PurchaseOutcome? = when (responseCode) {
    GoogleBillingClient.BillingResponseCode.OK ->
        purchases?.takeIf { it.isNotEmpty() }?.let { PurchaseOutcome.Success(it) }
    GoogleBillingClient.BillingResponseCode.USER_CANCELED -> PurchaseOutcome.Canceled
    GoogleBillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> PurchaseOutcome.AlreadyOwned
    else -> PurchaseOutcome.Failed(responseCode)
}

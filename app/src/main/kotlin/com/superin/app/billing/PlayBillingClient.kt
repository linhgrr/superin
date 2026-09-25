package com.superin.app.billing

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.android.billingclient.api.BillingClient as GoogleBillingClient
import com.android.billingclient.api.Purchase as GooglePurchase

private const val TAG = "PlayBillingClient"
private const val RECONNECT_BASE_DELAY_MS = 1_000L

// ponytail: fixed 15-minute ceiling, no jitter -- revisit with jitter across devices if
// synchronized reconnect storms ever show up; not an observed problem at this app's scale.
private const val RECONNECT_MAX_DELAY_MS = 15 * 60 * 1_000L

/**
 * The real [BillingClient] -- a thin wrapper around Play's own `BillingClient`, aliased to
 * `GoogleBillingClient`/`GooglePurchase` here because both this class and [Purchase] share a
 * name with a Play SDK type.
 *
 * @param userId the same account-binding seam [StubBillingClient] takes, read fresh at each
 *   [launchPurchase] call -- see that class's KDoc for why it lives on the constructor.
 */
class PlayBillingClient(context: Context, private val userId: () -> String?) : BillingClient {

    private val _products = MutableStateFlow<List<BillingProduct>>(emptyList())
    override val products: StateFlow<List<BillingProduct>> = _products.asStateFlow()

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

    /** Same lifetime as this class, matching `AppGraph.appScope`'s pattern for a non-ViewModel
     * owner of app-lifetime background work -- here, the delayed reconnect below. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Consecutive disconnects since the last successful connection; feeds [nextReconnectDelayMs]
     * and resets to 0 once `onBillingSetupFinished` reports OK again. */
    @Volatile
    private var reconnectAttempt = 0

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        handlePurchaseUpdate(billingResult.responseCode, purchases)
    }

    // Explicit type: onBillingServiceDisconnected below refers back to `stateListener` by name
    // (to hand it to a delayed startConnection), which Kotlin cannot type-infer through without
    // this annotation breaking the self-reference cycle.
    private val stateListener: BillingClientStateListener = object : BillingClientStateListener {
        override fun onBillingSetupFinished(billingResult: BillingResult) {
            if (billingResult.responseCode != GoogleBillingClient.BillingResponseCode.OK) {
                _products.value = emptyList()
                return
            }
            reconnectAttempt = 0
            queryProducts()
            queryExistingPurchases()
        }

        // Exponential backoff (see nextReconnectDelayMs) rather than an immediate retry: Play
        // Store flapping or being down for a stretch would otherwise busy-loop
        // disconnect -> reconnect -> disconnect as fast as the calls return, burning battery for
        // no gain. Scheduled off `scope` rather than run inline -- this callback fires on Play's
        // own thread and must not be blocked by `delay`.
        override fun onBillingServiceDisconnected() {
            val delayMs = nextReconnectDelayMs(reconnectAttempt)
            reconnectAttempt++
            scope.launch {
                delay(delayMs)
                playClient.startConnection(stateListener)
            }
        }
    }

    private val playClient: GoogleBillingClient = GoogleBillingClient.newBuilder(context)
        .setListener(purchasesUpdatedListener)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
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
        val params = QueryPurchasesParams.newBuilder().setProductType(GoogleBillingClient.ProductType.SUBS).build()
        playClient.queryPurchasesAsync(params) { billingResult, purchases ->
            handlePurchaseUpdate(billingResult.responseCode, purchases)
        }
    }

    private fun handlePurchaseUpdate(responseCode: Int, purchases: List<GooglePurchase>?) {
        val completed = purchases.orEmpty()
            .filterNot { it.purchaseState == GooglePurchase.PurchaseState.PENDING }
            .map { it.toDomainPurchase() }
        toPurchaseOutcome(responseCode, completed)?.let { _outcomes.tryEmit(it) }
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
        playClient.launchBillingFlow(activity, flowParams)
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
 * The other pure part of [PlayBillingClient]: how long to wait before the next reconnect
 * attempt, given how many consecutive disconnects have happened since the last successful
 * connection. Doubles from [RECONNECT_BASE_DELAY_MS] each attempt, capped at
 * [RECONNECT_MAX_DELAY_MS]. [attempt] is clamped to keep the shift in range -- this app will
 * never see 2^20 consecutive disconnects, but the function stays well-defined if it somehow did.
 */
fun nextReconnectDelayMs(attempt: Int): Long {
    val exponent = attempt.coerceIn(0, 20)
    return (RECONNECT_BASE_DELAY_MS shl exponent).coerceAtMost(RECONNECT_MAX_DELAY_MS)
}

/**
 * The pure part of [PlayBillingClient]: Play's own response vocabulary, mapped to
 * [PurchaseOutcome]. [purchases] arrives already filtered of PENDING purchases (see
 * [PlayBillingClient.handlePurchaseUpdate]) and already mapped to this app's own [Purchase] --
 * that split is what keeps this function free of any Play SDK type, and so testable without
 * the Play Billing SDK's test double that does not exist.
 *
 * Returns `null` for an `OK` response with nothing left to report (an empty [purchases],
 * which happens when every purchase in the update was PENDING) -- there is no
 * [PurchaseOutcome] variant for "nothing happened yet", and the caller simply emits nothing.
 */
fun toPurchaseOutcome(responseCode: Int, purchases: List<Purchase>?): PurchaseOutcome? = when (responseCode) {
    GoogleBillingClient.BillingResponseCode.OK ->
        purchases?.takeIf { it.isNotEmpty() }?.let { PurchaseOutcome.Success(it) }
    GoogleBillingClient.BillingResponseCode.USER_CANCELED -> PurchaseOutcome.Canceled
    GoogleBillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> PurchaseOutcome.AlreadyOwned
    else -> PurchaseOutcome.Failed(responseCode)
}

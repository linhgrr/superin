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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import com.android.billingclient.api.BillingClient as GoogleBillingClient
import com.android.billingclient.api.Purchase as GooglePurchase

private const val TAG = "PlayBillingClient"
private const val PRODUCT_ID = "premium_monthly"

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

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        handlePurchaseUpdate(billingResult.responseCode, purchases)
    }

    private val stateListener = object : BillingClientStateListener {
        override fun onBillingSetupFinished(billingResult: BillingResult) {
            if (billingResult.responseCode != GoogleBillingClient.BillingResponseCode.OK) {
                _products.value = emptyList()
                return
            }
            queryProducts()
            queryExistingPurchases()
        }

        // No backoff: a disconnect immediately retries. Play's own connection is already the
        // thing keeping this alive across the app's lifetime, and a tight reconnect loop only
        // matters if Play itself is down for good, which no client-side backoff fixes anyway.
        override fun onBillingServiceDisconnected() {
            playClient.startConnection(this)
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
                        .setProductId(PRODUCT_ID)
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
            latestProductDetails = details
            _products.value = details?.let { listOf(it.toBillingProduct()) }.orEmpty()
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
            return
        }
        val details = latestProductDetails
        val offerToken = details?.subscriptionOfferDetails?.firstOrNull()?.offerToken
        if (details == null || offerToken == null) {
            Log.w(TAG, "refusing launchPurchase for ${product.id}: no offer available yet")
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

private fun ProductDetails.toBillingProduct(): BillingProduct {
    val formattedPrice = subscriptionOfferDetails
        ?.firstOrNull()
        ?.pricingPhases
        ?.pricingPhaseList
        ?.firstOrNull()
        ?.formattedPrice
        .orEmpty()
    return BillingProduct(id = productId, title = title, displayPrice = formattedPrice)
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

package com.superin.app.billing

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.generated.VerifyIn
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody

/**
 * Talks to `/v1/billing/verify`. Errors are not handled here: PlatformHttp's response
 * validator turns a non-2xx reply into an [com.superin.platform.sdk.ApiException] carrying
 * the parsed error code (`purchase_already_claimed`, `billing_disabled`), which propagates
 * to the caller -- same shape as [com.superin.app.store.StoreApi].
 */
class BillingApi(private val http: PlatformHttp) {
    /**
     * The returned [EntitlementOut] is intentionally not this app's update path for premium
     * UI: [BillingViewModel] discards it and instead relies on the store-catalogue refresh
     * `onEntitlementChanged` triggers on a successful verify, which is what the Store/Apps
     * tabs actually render entitlement off. Do not wire premium UI off this return value.
     */
    suspend fun verify(purchaseToken: String): EntitlementOut =
        http.client.post("/v1/billing/verify") { setBody(VerifyIn(purchaseToken = purchaseToken)) }.body()
}

package com.superin.app.billing

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.generated.VerifyIn
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody

/**
 * Talks to `/v1/billing/`. Errors are not handled here: PlatformHttp's response
 * validator turns a non-2xx reply into an [com.superin.platform.sdk.ApiException] carrying
 * the parsed error code (`purchase_already_claimed`, `billing_disabled`), which propagates
 * to the caller -- same shape as [com.superin.app.store.StoreApi].
 */
class BillingApi(private val http: PlatformHttp) {
    /** The caller's plan as the server holds it right now. */
    suspend fun entitlement(): EntitlementOut = http.client.get("/v1/billing/entitlement").body()

    /** Returns the plan as it stands once this purchase is applied. */
    suspend fun verify(purchaseToken: String): EntitlementOut =
        http.client.post("/v1/billing/verify") { setBody(VerifyIn(purchaseToken = purchaseToken)) }.body()
}

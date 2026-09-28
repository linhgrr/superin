package com.superin.app.billing

import com.android.billingclient.api.productDetailsFromJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun offer(offerId: String?, price: String, period: String) = """
    {"basePlanId": "monthly", ${offerId?.let { "\"offerId\": \"$it\"," }.orEmpty()}
     "offerIdToken": "token-${offerId ?: "base"}",
     "pricingPhases": [{"formattedPrice": "$price", "billingPeriod": "$period", "priceAmountMicros": 0,
                        "priceCurrencyCode": "USD", "recurrenceMode": 1, "billingCycleCount": 0}]}
"""

private fun product(vararg offers: String) = productDetailsFromJson(
    """{"productId": "premium_monthly", "type": "subs", "name": "Premium",
        "title": "Premium (Superin)", "subscriptionOfferDetails": [${offers.joinToString(",")}]}""",
)

/** Robolectric for a real `org.json`, which ProductDetails parses with. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PlayBillingClientProductTest {

    @Test
    fun `the base plan sets the price, not a trial Play happens to list first`() {
        val details = product(offer("free-trial", "Free", "P1W"), offer(null, "$4.99", "P1M"))

        val product = details.toBillingProduct()

        assertEquals(BillingProduct("premium_monthly", "Premium", "$4.99", "P1M"), product)
    }

    @Test
    fun `no base plan to sell reads as no product`() {
        assertNull(product(offer("free-trial", "Free", "P1W")).toBillingProduct())
    }

    @Test
    fun `two base plans are not guessed between`() {
        assertNull(product(offer(null, "$4.99", "P1M"), offer(null, "$39.99", "P1Y")).toBillingProduct())
    }
}

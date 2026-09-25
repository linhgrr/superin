package com.superin.app.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [parseBillingPeriod]: Play's ISO-8601 billing periods, and null -- the bare-price fallback -- for the rest. */
class BillingPeriodTest {

    @Test
    fun `single periods parse to a count of one`() {
        assertEquals(1 to 'M', parseBillingPeriod("P1M"))
        assertEquals(1 to 'Y', parseBillingPeriod("P1Y"))
        assertEquals(1 to 'W', parseBillingPeriod("P1W"))
    }

    @Test
    fun `multi-unit periods keep their count`() {
        assertEquals(3 to 'M', parseBillingPeriod("P3M"))
        assertEquals(4 to 'W', parseBillingPeriod("P4W"))
    }

    @Test
    fun `anything else is null, so the card falls back to the bare price`() {
        for (garbage in listOf("", "monthly", "P1D", "P0M", "P1M1W", "p1m", "PM", "P99999999999M")) {
            assertNull(garbage, parseBillingPeriod(garbage))
        }
    }
}

package com.superin.apps.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

class ExpenseFormatTest {
    @Test
    fun `USD shows two decimals`() {
        assertEquals("$14.00", formatMoney("14", "USD", Locale.US))
        assertEquals("$326.50", formatMoney("326.5", "USD", Locale.US))
    }

    @Test
    fun `VND and JPY show no decimals`() {
        val vnd = formatMoney("50000", "VND", Locale.US)
        assertTrue(vnd, vnd.contains("50,000") && !vnd.contains("."))
        val jpy = formatMoney("1200", "JPY", Locale.US)
        assertTrue(jpy, jpy.contains("1,200") && !jpy.contains("."))
    }

    @Test
    fun `an exponent-form decimal still formats`() {
        assertEquals("$100.00", formatMoney("1E+2", "USD", Locale.US))
    }

    @Test
    fun `an unknown currency code falls back to the plain number and code`() {
        assertEquals("14.00 XYZ", formatMoney("14", "XYZ", Locale.US))
    }

    @Test
    fun `relative day`() {
        val today = LocalDate.of(2026, 10, 5)
        assertEquals(RelativeDay.Today, relativeDay(today, today))
        assertEquals(RelativeDay.Yesterday, relativeDay(today.minusDays(1), today))
        assertEquals(RelativeDay.Other, relativeDay(today.minusDays(2), today))
        assertEquals(RelativeDay.Other, relativeDay(today.plusDays(1), today))
    }

    @Test
    fun `every seeded category maps to its own entry, and a custom key to none`() {
        listOf("food", "transport", "shopping", "bills", "entertainment", "health", "other").forEach {
            assertEquals(it, DefaultCategory.of(it)?.key)
        }
        assertNull(DefaultCategory.of("c1a2b3c4"))
    }
}

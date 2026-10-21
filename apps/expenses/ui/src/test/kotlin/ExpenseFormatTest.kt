package com.superin.apps.expenses

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.TransformedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

class ExpenseFormatTest {
    private val vi = Locale.forLanguageTag("vi-VN")

    private fun grouped(text: String, locale: Locale): TransformedText =
        AmountGrouping(locale).filter(AnnotatedString(text))

    @Test
    fun `an amount shows its whole part grouped in the language's separators`() {
        assertEquals("2,800,000", grouped("2800000", Locale.US).text.text)
        assertEquals("2.800.000", grouped("2800000", vi).text.text)
        assertEquals("1,234.5", grouped("1234.5", Locale.US).text.text)
        assertEquals("1.234,5", grouped("1234.5", vi).text.text)
        // The comma the parsers also read as a decimal point shows as the language's.
        assertEquals("1,234.5", grouped("1234,5", Locale.US).text.text)
        assertEquals("", grouped("", Locale.US).text.text)
        assertEquals("", grouped("", vi).text.text)
        // Not an amount yet: shown as typed.
        assertEquals("12a345", grouped("12a345", Locale.US).text.text)
    }

    @Test
    fun `the cursor maps across the grouping separators both ways`() {
        for (locale in listOf(Locale.US, vi)) {
            grouped("2800000", locale).offsetMapping.let { m ->
                assertEquals(listOf(0, 2, 3, 4, 6, 7, 8, 9), (0..7).map(m::originalToTransformed))
                assertEquals(listOf(0, 1, 1, 2, 3, 4, 4, 5, 6, 7), (0..9).map(m::transformedToOriginal))
            }
            grouped("1234.5", locale).offsetMapping.let { m ->
                assertEquals(listOf(0, 2, 3, 4, 5, 6, 7), (0..6).map(m::originalToTransformed))
                assertEquals(listOf(0, 1, 1, 2, 3, 4, 5, 6), (0..7).map(m::transformedToOriginal))
            }
            grouped("", locale).offsetMapping.let { m ->
                assertEquals(0, m.originalToTransformed(0))
                assertEquals(0, m.transformedToOriginal(0))
            }
        }
    }

    @Test
    fun `the grouping's offsets stay in bounds for every cursor position`() {
        // An offset out of range crashes a TextField at runtime.
        val texts = listOf(
            "", "0", "1", "12", "123", "1234", "2800000", "1234.5", "1234.", "1234,", "12a345", "1.234.567",
            "999999999999",
        )
        for (locale in listOf(Locale.US, Locale.forLanguageTag("vi"))) {
            for (raw in texts) {
                val out = grouped(raw, locale)
                val shown = out.text.length
                for (i in 0..raw.length) {
                    assertTrue("$raw $locale o2t($i)", out.offsetMapping.originalToTransformed(i) in 0..shown)
                }
                for (j in 0..shown) {
                    assertTrue("$raw $locale t2o($j)", out.offsetMapping.transformedToOriginal(j) in 0..raw.length)
                }
                assertEquals("$raw $locale", shown, out.offsetMapping.originalToTransformed(raw.length))
            }
        }
    }

    @Test
    fun `a grouped amount is only shown, and never parses back`() {
        // Vietnamese groups with ".", and the parsers read "," as a decimal point: what the field shows is no amount,
        // so the draft keeps the digits as typed.
        for (locale in listOf(Locale.US, vi)) {
            for (typed in listOf("2800000", "1234.5", "1234")) {
                val shown = grouped(typed, locale).text.text
                assertNull(shown, BudgetDraft.parse(shown))
                assertFalse(shown, ExpenseDraft(shown, "VND", "Rent", "bills", LocalDate.of(2026, 10, 5)).isValid)
            }
        }
        assertEquals(BigDecimal("2800000"), BudgetDraft.parse("2800000"))
        assertEquals(BigDecimal("1234.5"), BudgetDraft.parse("1234.5"))
    }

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

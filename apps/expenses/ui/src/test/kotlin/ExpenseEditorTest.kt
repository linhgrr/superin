package com.superin.apps.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExpenseEditorTest {
    private val day = LocalDate.of(2026, 10, 5)

    @Test
    fun `a blank amount, a zero, three decimals or a missing title cannot be saved`() {
        val ok = ExpenseDraft("14.5", "USD", "Lunch", ExpenseCategory.Food, day)
        assertTrue(ok.isValid)
        assertFalse(ok.copy(amount = "").isValid)
        assertFalse(ok.copy(amount = "0").isValid)
        assertFalse(ok.copy(amount = "1.234").isValid)
        assertFalse(ok.copy(amount = "abc").isValid)
        assertFalse(ok.copy(title = "  ").isValid)
        assertFalse(ok.copy(title = "x".repeat(121)).isValid)
    }

    @Test
    fun `a comma decimal separator is accepted`() {
        assertEquals("14.50", ExpenseDraft("14,50", "EUR", "Café", ExpenseCategory.Food, day).toInput().amount)
        assertEquals("14.50", ExpenseDraft("14,50", "EUR", "Café", ExpenseCategory.Food, day).toUpdate().amount)
    }

    @Test
    fun `the draft becomes the wire body with a trimmed title and an ISO date`() {
        val input = ExpenseDraft("14", "USD", " Lunch ", ExpenseCategory.Food, day).toInput()
        assertEquals("14", input.amount)
        assertEquals("Lunch", input.title)
        assertEquals("food", input.category.value)
        assertEquals("2026-10-05", input.spentOn)
    }

    @Test
    fun `the default currency is the newest expense's, else the locale's, else USD`() {
        assertEquals("VND", defaultCurrency(listOf("VND", "USD"), java.util.Locale.US))
        assertEquals("USD", defaultCurrency(emptyList(), java.util.Locale.US))
        assertEquals("USD", defaultCurrency(emptyList(), java.util.Locale.ENGLISH))
    }

    @Test
    fun `an unparseable amount yields no input`() {
        assertNull(ExpenseDraft("", "USD", "x", ExpenseCategory.Food, day).toInputOrNull())
    }
}

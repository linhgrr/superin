package com.superin.apps.expenses

import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.ExpenseOut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExpenseEditorTest {
    private val day = LocalDate.of(2026, 10, 5)

    @Test
    fun `a draft keeps the category key, a custom one included`() {
        val draft = ExpenseDraft("3", "USD", "Latte", "c1a2b3c4", LocalDate.of(2026, 10, 5))
        assertEquals("c1a2b3c4", draft.toInput().category)
        assertEquals("c1a2b3c4", draft.toUpdate().category)
    }

    @Test
    fun `an expense opens on its own category, or on Other when that one is gone`() {
        val cats = listOf(CategoryOut("food", null, null, true), CategoryOut("other", null, null, true))
        val lunch = ExpenseOut("e1", "14.50", "USD", "Lunch", "food", "2026-10-05", "2026-10-05T12:00:00Z")
        assertEquals("food", ExpenseDraft.of(lunch, cats).category)
        // Deleted while the month was loaded: the server moved it to Other, and a dead key would fail Save.
        assertEquals(OTHER_KEY, ExpenseDraft.of(lunch.copy(category = "c1a2b3c4"), cats).category)
        // No categories loaded is no evidence that the key is gone.
        assertEquals("c1a2b3c4", ExpenseDraft.of(lunch.copy(category = "c1a2b3c4"), emptyList()).category)
    }

    @Test
    fun `a blank amount, a zero, three decimals or a missing title cannot be saved`() {
        val ok = ExpenseDraft("14.5", "USD", "Lunch", "food", day)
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
        assertEquals("14.50", ExpenseDraft("14,50", "EUR", "Café", "food", day).toInput().amount)
        assertEquals("14.50", ExpenseDraft("14,50", "EUR", "Café", "food", day).toUpdate().amount)
    }

    @Test
    fun `the draft becomes the wire body with a trimmed title and an ISO date`() {
        val input = ExpenseDraft("14", "USD", " Lunch ", "food", day).toInput()
        assertEquals("14", input.amount)
        assertEquals("Lunch", input.title)
        assertEquals("food", input.category)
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
        assertNull(ExpenseDraft("", "USD", "x", "food", day).toInputOrNull())
    }
}

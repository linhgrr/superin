package com.superin.apps.expenses

import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.FundOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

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

    @Test
    fun `a new expense lands in the viewed month, on its last day when that month is past`() {
        val today = LocalDate.of(2026, 10, 21)
        // An older server sends no last day: the calendar month's.
        assertEquals(today, newExpenseDay(YearMonth.of(2026, 10), null, today))
        assertEquals(LocalDate.of(2026, 9, 30), newExpenseDay(YearMonth.of(2026, 9), null, today))
        assertEquals(LocalDate.of(2024, 2, 29), newExpenseDay(YearMonth.of(2024, 2), null, today))
        assertEquals(LocalDate.of(2025, 12, 31), newExpenseDay(YearMonth.of(2025, 12), null, today))
        // A month past today's cannot be viewed; were it, the expense is still not in the future.
        assertEquals(today, newExpenseDay(YearMonth.of(2026, 11), null, today))
    }

    @Test
    fun `a new expense in a past pay month lands on that month's last day`() {
        val today = LocalDate.of(2026, 11, 20)
        // The month starting on the 15th: October's runs Oct 15 - Nov 14.
        val octoberEnds = LocalDate.of(2026, 11, 14)
        assertEquals(octoberEnds, newExpenseDay(YearMonth.of(2026, 10), octoberEnds, today))
        // The current one (Nov 15 - Dec 14) opens on today, though its key's calendar month is past.
        assertEquals(today, newExpenseDay(YearMonth.of(2026, 11), LocalDate.of(2026, 12, 14), today))
    }

    @Test
    fun `a new expense opens in the selected currency, which the dropdown offers`() {
        assertEquals("VND", newExpenseCurrency("VND", listOf("USD"), Locale.US))
        // No chip selected: the newest expense's, else the locale's.
        assertEquals("EUR", newExpenseCurrency(null, listOf("EUR"), Locale.US))
        assertEquals("USD", newExpenseCurrency(null, emptyList(), Locale.US))
        // The chips are the budgets' currencies; the dropdown lists them, the locale's and the draft's own.
        assertEquals(listOf("VND", "USD"), currencyOptions(listOf("VND"), "VND", Locale.US))
        assertEquals(listOf("USD", "VND", "EUR"), currencyOptions(listOf("USD", "VND"), "EUR", Locale.US))
    }

    @Test
    fun `an edit sends its fund, null included, and opens on the expense's own`() {
        val cats = listOf(CategoryOut("food", null, null, true))
        val lunch = ExpenseOut("e1", "14.50", "USD", "Lunch", "food", "2026-10-05", "2026-10-05T12:00:00Z")
        val fromTet = ExpenseDraft.of(lunch.copy(fund = "g1", fundName = "Tết"), cats)
        assertEquals("g1", fromTet.fund)
        assertEquals("g1", fromTet.toUpdate().fund)
        assertEquals("g1", fromTet.toInput().fund)
        // A null is sent too: it is what clears a fund (spec §1.2).
        val none = ExpenseDraft.of(lunch, cats)
        assertNull(none.fund)
        assertNull(none.toUpdate().fund)
    }

    @Test
    fun `another currency drops a fund that is not in it, and the funds offered are the expense's currency's`() {
        val funds = listOf(FundOption("g1", "Tết", "🧧", "VND"), FundOption("g2", "Trip", null, "USD"))
        assertEquals(listOf("g1"), fundsIn(funds, "VND").map { it.id })
        val draft = ExpenseDraft("1500000", "VND", "Đồ Tết", "shopping", day, fund = "g1")
        assertNull(draft.withCurrency("USD", funds).fund)
        assertEquals("USD", draft.withCurrency("USD", funds).currency)
        assertEquals("g1", draft.withCurrency("VND", funds).fund)
        // A fund deleted since stays until the currency changes: the server keeps it, and so does the draft.
        val gone = draft.copy(fund = "g9")
        assertEquals("g9", gone.withCurrency("VND", funds).fund)
        assertNull(gone.withCurrency("USD", funds).fund)
    }
}

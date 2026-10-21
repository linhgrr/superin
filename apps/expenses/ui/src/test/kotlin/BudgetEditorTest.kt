package com.superin.apps.expenses

import com.superin.apps.expenses.generated.BudgetRow
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.CurrencyBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class BudgetEditorTest {
    private val cats = listOf(
        CategoryOut("food", null, null, true),
        CategoryOut("bills", null, null, true),
        CategoryOut("other", null, null, true),
    )

    private fun budget(active: Boolean, rows: List<BudgetRow> = emptyList(), suggested: Map<String, String>? = null) =
        CurrencyBudget(
            currency = "VND",
            active = active,
            totalLimit = "0",
            totalSpent = "0",
            remaining = "0",
            rows = rows,
            suggested = suggested,
        )

    @Test
    fun `a limit is a number of at least 0 with up to two decimals`() {
        assertEquals(BigDecimal("0"), BudgetDraft.parse("0"))
        assertEquals(BigDecimal("15.5"), BudgetDraft.parse(" 15.5 "))
        // One separator only: a comma is the decimal point, so a thousands comma is no number.
        assertNull(BudgetDraft.parse("3,000.5"))
        assertEquals(BigDecimal("3000.5"), BudgetDraft.parse("3000,5"))
        assertNull(BudgetDraft.parse("-1"))
        assertNull(BudgetDraft.parse("1.234"))
        assertNull(BudgetDraft.parse(""))
        assertNull(BudgetDraft.parse("lots"))
        // The server's 12 digits: 10 before the point.
        assertNull(BudgetDraft.parse("12345678901"))
    }

    @Test
    fun `the total is the sum of every valid limit`() {
        assertEquals(BigDecimal("100.5"), BudgetDraft(mapOf("food" to "100", "other" to "0.5")).total)
        // A bad field counts as nothing until fixed.
        assertEquals(BigDecimal("100"), BudgetDraft(mapOf("food" to "100", "other" to "x")).total)
    }

    @Test
    fun `an empty or bad limit makes the draft invalid`() {
        val keys = listOf("food", "other")
        val ok = BudgetDraft(mapOf("food" to "100", "other" to "0"))
        assertTrue(ok.isValid(keys))
        assertFalse(ok.copy(limits = ok.limits + ("other" to "")).isValid(keys))
        assertFalse(ok.copy(limits = ok.limits + ("other" to "-5")).isValid(keys))
        assertFalse(ok.copy(limits = ok.limits + ("other" to "abc")).isValid(keys))
        assertFalse(BudgetDraft(emptyMap()).isValid(emptyList()))
        // The PUT's limits are plain decimal strings, never "3E+6".
        assertEquals(
            mapOf("food" to "3000000", "other" to "0.5"),
            BudgetDraft(mapOf("food" to "3000000", "other" to "0,5")).toLimits(),
        )
    }

    @Test
    fun `a category the draft does not hold yet keeps Save disabled`() {
        // A reload added coffee while the editor was open: its row is empty, so the PUT would be incomplete.
        val keys = listOf("food", "coffee", "other")
        val draft = BudgetDraft(mapOf("food" to "100", "other" to "0"))
        assertFalse(draft.isValid(keys))
        assertTrue(draft.copy(limits = draft.limits + ("coffee" to "50")).isValid(keys))
    }

    @Test
    fun `an active budget opens on its limits, an inactive one on its suggestions`() {
        val active = budget(
            active = true,
            rows = listOf(
                BudgetRow(category = "food", limit = "3000000", spent = "0"),
                BudgetRow(category = "bills", limit = "15.00", spent = "0"),
            ),
        )
        val fromActive = BudgetDraft.of(active, cats)
        assertEquals("3000000", fromActive.limits["food"])
        // Shown without trailing zeros.
        assertEquals("15", fromActive.limits["bills"])
        // A category in neither is an empty field to fill.
        assertEquals("", fromActive.limits["other"])
        assertEquals(listOf("food", "bills", "other"), fromActive.limits.keys.toList())

        val inactive = budget(active = false, suggested = mapOf("food" to "2800000", "bills" to "0"))
        val fromSuggested = BudgetDraft.of(inactive, cats)
        assertEquals("2800000", fromSuggested.limits["food"])
        assertEquals("0", fromSuggested.limits["bills"])
        assertEquals("", fromSuggested.limits["other"])
    }

    @Test
    fun `the suggested banner shows only when a suggestion is above 0`() {
        assertTrue(suggestsAnything(budget(active = false, suggested = mapOf("food" to "2800000", "bills" to "0"))))
        // Nothing spent last month: all-zero fields are no suggestion to review.
        assertFalse(suggestsAnything(budget(active = false, suggested = mapOf("food" to "0", "bills" to "0.00"))))
        assertFalse(suggestsAnything(budget(active = false)))
        // An active budget opens on its own limits, never on a suggestion.
        assertFalse(suggestsAnything(budget(active = true, suggested = mapOf("food" to "2800000"))))
    }

    @Test
    fun `bar tones are normal below 80 percent, warning from 80, over above the limit or on a 0 limit`() {
        assertEquals(BarTone.Normal, barTone("79", "100"))
        assertEquals(BarTone.Warning, barTone("80", "100"))
        assertEquals(BarTone.Warning, barTone("100", "100"))
        assertEquals(BarTone.Over, barTone("101", "100"))
        assertEquals(BarTone.Over, barTone("1", "0"))
        assertEquals(BarTone.Normal, barTone("0", "0"))
    }
}

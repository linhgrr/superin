package com.superin.apps.expenses

import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.IncomeIn
import com.superin.apps.expenses.generated.IncomeOut
import com.superin.apps.expenses.generated.MonthFigures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

class IncomeLogicTest {
    private val oct = YearMonth.of(2026, 10)
    private val today = LocalDate.of(2026, 10, 21)

    private fun income(id: String, day: String = "2026-10-05", currency: String = "VND") =
        IncomeOut(id = id, amount = "20000000", currency = currency, title = "Salary", receivedOn = day)

    private fun expense(id: String, day: String = "2026-10-05", currency: String = "VND") =
        ExpenseOut(id, "50000", currency, "Pho", "food", day, "${day}T09:00:00Z")

    private fun inactive(currency: String) = CurrencyBudget(
        currency = currency,
        active = false,
        totalLimit = "0",
        totalSpent = "0",
        remaining = "0",
        rows = emptyList(),
    )

    private fun figures(
        currency: String = "VND",
        income: String = "20000000",
        spent: String = "3000000",
        into: String = "2000000",
        left: String = "15000000",
        fundSpent: String = "0",
    ) = MonthFigures(
        currency = currency,
        income = income,
        spent = spent,
        intoFunds = into,
        left = left,
        fundSpent = fundSpent,
    )

    private fun content(
        items: List<ExpenseOut> = emptyList(),
        incomes: List<IncomeOut> = emptyList(),
        figures: List<MonthFigures>? = listOf(figures()),
        budgets: List<CurrencyBudget> = listOf(inactive("VND")),
        selected: String? = "VND",
    ) = ExpensesContent(
        oct,
        oct,
        items,
        emptyList(),
        emptyList(),
        selected,
        budgets = budgets,
        incomes = incomes,
        figures = figures,
    )

    @Test
    fun `a new income starts in the selected currency, and on a past month on its last day`() {
        assertEquals(IncomeDraft("", "VND", "", today), newIncome("VND", emptyList(), oct, null, today, Locale.US))
        assertEquals(
            LocalDate.of(2026, 9, 30),
            newIncome("VND", emptyList(), YearMonth.of(2026, 9), null, today, Locale.US).day,
        )
        // A pay month's last day when the server sends it.
        assertEquals(
            LocalDate.of(2026, 10, 14),
            newIncome("VND", emptyList(), YearMonth.of(2026, 9), LocalDate.of(2026, 10, 14), today, Locale.US).day,
        )
        // No chip: the newest expense's currency.
        assertEquals("JPY", newIncome(null, listOf("JPY"), oct, null, today, Locale.US).currency)
    }

    @Test
    fun `an income draft is valid only with a positive amount, a title and a currency`() {
        val ok = IncomeDraft("20000000", "VND", "Salary", today)
        assertTrue(ok.isValid)
        assertTrue(ok.copy(amount = "14,5").isValid)
        for (bad in listOf("", "0", "1.234", "12345678901", "abc")) assertFalse(bad, ok.copy(amount = bad).isValid)
        assertFalse(ok.copy(title = "   ").isValid)
        assertFalse(ok.copy(title = "x".repeat(121)).isValid)
        assertFalse(ok.copy(currency = "vnd").isValid)
    }

    @Test
    fun `an income opens as its draft, and the draft sends the trimmed title and the plain amount`() {
        assertEquals(IncomeDraft("20000000", "VND", "Salary", LocalDate.of(2026, 10, 5)), IncomeDraft.of(income("i1")))
        assertEquals(
            IncomeIn(amount = "14.50", currency = "USD", title = "Bonus", receivedOn = "2026-10-21"),
            IncomeDraft("14,50", "USD", "  Bonus ", today).toInput(),
        )
        // Undo sends back exactly what DELETE answered.
        assertEquals(
            IncomeIn(amount = "20000000", currency = "VND", title = "Salary", receivedOn = "2026-10-05"),
            income("i1").toInput(),
        )
    }

    @Test
    fun `an older server's month shows no income card`() {
        val older = content(items = listOf(expense("e1")), figures = null)
        assertNull(monthCardOf(older))
        assertEquals(listOf(listOf("e1")), dayRowsOf(older).values.map { rows -> rows.map { it.key } })
    }

    @Test
    fun `a month without income shows the add line`() {
        val spentOnly = figures(income = "0", into = "0", left = "-3000000")
        assertEquals(MonthCardState.Prompt, monthCardOf(content(figures = listOf(spentOnly))))
        // A currency with no figures this month (only last month's spending) reads as no income.
        assertEquals(MonthCardState.Prompt, monthCardOf(content(figures = emptyList())))
        // No currency at all: nothing to show the card for.
        assertNull(monthCardOf(content(figures = emptyList(), budgets = emptyList(), selected = null)))
    }

    @Test
    fun `a month with income shows the four figures for the selected currency`() {
        val usd = figures(currency = "USD", income = "100", spent = "40", into = "0", left = "60")
        val both = content(figures = listOf(usd, figures()), budgets = listOf(inactive("USD"), inactive("VND")))
        assertEquals(
            MonthCardState.Figures("20000000", "3000000", null, "2000000", "15000000", over = false),
            monthCardOf(both),
        )
        assertEquals(
            MonthCardState.Figures("100", "40", null, "0", "60", over = false),
            monthCardOf(both.copy(selectedCurrency = "USD")),
        )
    }

    @Test
    fun `the fund line shows only when something was paid from funds`() {
        val paid = monthCardOf(content(figures = listOf(figures(fundSpent = "1500000")))) as MonthCardState.Figures
        assertEquals("1500000", paid.fundSpent)
        val none = monthCardOf(content(figures = listOf(figures(fundSpent = "0")))) as MonthCardState.Figures
        assertNull(none.fundSpent)
    }

    @Test
    fun `a negative Left reads as over`() {
        val over = monthCardOf(content(figures = listOf(figures(left = "-250000.50")))) as MonthCardState.Figures
        assertEquals("250000.50" to true, over.left to over.over)
        val even = monthCardOf(content(figures = listOf(figures(left = "0")))) as MonthCardState.Figures
        assertEquals("0" to false, even.left to even.over)
    }

    @Test
    fun `within a day, incomes come before expenses`() {
        val month = content(
            items = listOf(expense("e2", "2026-10-09"), expense("e1")),
            incomes = listOf(income("i2", "2026-10-07"), income("i1")),
        )
        val days = dayRowsOf(month)
        assertEquals(listOf("2026-10-09", "2026-10-07", "2026-10-05"), days.keys.toList())
        assertEquals(listOf("income-i1", "e1"), days.getValue("2026-10-05").map { it.key })
    }

    @Test
    fun `two currencies show the selected one's incomes only`() {
        val month = content(
            items = listOf(expense("e1", currency = "USD")),
            incomes = listOf(income("i1", currency = "USD"), income("i2")),
            budgets = listOf(inactive("USD"), inactive("VND")),
        )
        assertEquals(listOf("income-i2"), dayRowsOf(month).values.flatten().map { it.key })
    }

    @Test
    fun `an income row's key is income- and its amount carries a plus`() {
        assertEquals("income-i1", incomeKey("i1"))
        assertEquals("income-i1", DayRow.Income(income("i1")).key)
        assertEquals("e1", DayRow.Spent(expense("e1")).key)
        assertEquals("+" + formatMoney("20000000", "VND", Locale.US), incomeAmountText("20000000", "VND", Locale.US))
    }
}

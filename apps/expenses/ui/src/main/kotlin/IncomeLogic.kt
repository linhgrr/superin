package com.superin.apps.expenses

import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.IncomeIn
import com.superin.apps.expenses.generated.IncomeOut
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** The income card's events (apps/expenses/service/tools.py `_income_card`, Phase 4 spec §5.2, audit A3 §3.6). */
internal val INCOME_EVENTS = setOf("income_logged", "income_updated")

/** An income row's glyph (ruling 13), drawn where an expense row draws its category. */
internal const val INCOME_GLYPH = "💵"

/** An income row's list key (spec §4.3): never an expense's bare id, a day, or one of the fixed keys. */
internal fun incomeKey(id: String): String = "income-$id"

/** An income's amount as its row and its card show it: "+₫20,000,000". */
internal fun incomeAmountText(amount: String, currency: String, locale: Locale): String =
    "+" + formatMoney(amount, currency, locale)

/** An amount as typed, read as both parsers read it ("," is a decimal point); null when it is not a number. */
internal fun typedAmount(text: String): BigDecimal? = text.trim().replace(',', '.').toBigDecimalOrNull()

/** The server's Amount bounds (apps/expenses/service/models.py): > 0, at most 2 decimals and 12 digits. */
internal fun BigDecimal.isAmount(): Boolean = signum() > 0 && scale() <= 2 && precision() - scale() <= 10

private val CURRENCY_CODE = Regex("^[A-Z]{3}$")

/**
 * The income sheet's fields as typed (spec §4.4). [Serializable] so [ExpensesScreen] keeps it across a rotation with a
 * plain `rememberSaveable`.
 */
internal data class IncomeDraft(
    val amount: String,
    val currency: String,
    val title: String,
    val day: LocalDate,
) : Serializable {
    // The server's bounds: an Amount, a 1..120 title, an ISO code.
    val isValid: Boolean
        get() = typedAmount(amount)?.isAmount() == true &&
            title.trim().length in 1..120 &&
            CURRENCY_CODE.matches(currency)

    /** The whole income: a PUT is a whole edit. Only for a valid draft. */
    fun toInput(): IncomeIn = IncomeIn(
        amount = typedAmount(amount)!!.toPlainString(),
        currency = currency,
        title = title.trim(),
        receivedOn = day.toString(),
    )

    companion object {
        fun of(income: IncomeOut) =
            IncomeDraft(income.amount, income.currency, income.title, LocalDate.parse(income.receivedOn))
    }
}

/**
 * A new income (spec §4.4): the ring's currency, else the newest expense's, else the locale's; today, or a past month's
 * last day ([toDay] when the server sent it), as a new expense's.
 */
internal fun newIncome(
    selected: String?,
    recent: List<String>,
    viewed: YearMonth,
    toDay: LocalDate?,
    today: LocalDate,
    locale: Locale,
): IncomeDraft = IncomeDraft("", newExpenseCurrency(selected, recent, locale), "", newExpenseDay(viewed, toDay, today))

/** The income as a restore body: Undo puts back exactly what DELETE answered. */
internal fun IncomeOut.toInput(): IncomeIn =
    IncomeIn(amount = amount, currency = currency, title = title, receivedOn = receivedOn)

/** What the month card shows for the ring's currency (spec §4.2). */
internal sealed interface MonthCardState {
    /** No income this month in that currency: the one quiet "＋ Add income" line. */
    data object Prompt : MonthCardState

    /**
     * The four lines. [fundSpent] is what funds paid for, null when nothing was (the muted line's); [left] is Left's
     * absolute value, and [over] says it is below 0 ("Over by").
     */
    data class Figures(
        val income: String,
        val spent: String,
        val fundSpent: String?,
        val intoFunds: String,
        val left: String,
        val over: Boolean,
    ) : MonthCardState
}

/**
 * The month card for [content]'s selected currency, or null for none at all: an older server sends no figures (it has
 * no /incomes), and a month with no currency has nothing to show it for (ruling 4). A currency with no figures row
 * reads as no income (ruling 7).
 */
internal fun monthCardOf(content: ExpensesContent): MonthCardState? {
    val figures = content.figures ?: return null
    val currency = content.selectedCurrency ?: return null
    val row = figures.firstOrNull { it.currency == currency }
        ?.takeIf { BigDecimal(it.income).signum() > 0 }
        ?: return MonthCardState.Prompt
    val left = BigDecimal(row.left)
    return MonthCardState.Figures(
        income = row.income,
        spent = row.spent,
        fundSpent = row.fundSpent.takeIf { BigDecimal(it).signum() > 0 },
        intoFunds = row.intoFunds,
        left = left.abs().toPlainString(),
        over = left.signum() < 0,
    )
}

/** One row of a day group (spec §4.3): an income or an expense, each with its list key. */
internal sealed interface DayRow {
    val key: String

    data class Income(val income: IncomeOut) : DayRow {
        override val key: String get() = incomeKey(income.id)
    }

    data class Spent(val expense: ExpenseOut) : DayRow {
        override val key: String get() = expense.id
    }
}

/**
 * The month's rows by day, newest day first; within a day the incomes first, then the expenses, each in the server's
 * order (spec §4.3). Of the selected currency when there are two chips (ruling 12).
 */
internal fun dayRowsOf(content: ExpensesContent): Map<String, List<DayRow>> {
    fun shown(currency: String) = content.currencies.size < 2 || currency == content.selectedCurrency
    val incomes = content.incomes.filter { shown(it.currency) }.groupBy { it.receivedOn }
    val expenses = content.items.filter { shown(it.currency) }.groupBy { it.spentOn }
    return (incomes.keys + expenses.keys).sortedDescending().associateWith { day ->
        incomes[day].orEmpty().map(DayRow::Income) + expenses[day].orEmpty().map(DayRow::Spent)
    }
}

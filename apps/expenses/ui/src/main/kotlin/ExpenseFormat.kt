package com.superin.apps.expenses

import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseOut
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Currency
import java.util.Locale

/** [amount] is the server's decimal string; [currencyCode] is ISO 4217. Never through a Double. */
internal fun formatMoney(amount: String, currencyCode: String, locale: Locale = Locale.getDefault()): String {
    val value = BigDecimal(amount)
    val currency = runCatching { Currency.getInstance(currencyCode) }.getOrNull()
        ?: return "${value.setScale(2, RoundingMode.HALF_EVEN).toPlainString()} $currencyCode"
    return NumberFormat.getCurrencyInstance(locale).apply {
        this.currency = currency
        minimumFractionDigits = currency.defaultFractionDigits
        maximumFractionDigits = currency.defaultFractionDigits
    }.format(value)
}

internal enum class RelativeDay { Today, Yesterday, Other }

internal fun relativeDay(day: LocalDate, today: LocalDate): RelativeDay = when (day) {
    today -> RelativeDay.Today
    today.minusDays(1) -> RelativeDay.Yesterday
    else -> RelativeDay.Other
}

/** The full row as a create/restore body: Undo puts back exactly what was deleted. */
internal fun ExpenseOut.toInput(): ExpenseIn = ExpenseIn(
    amount = amount,
    currency = currency,
    title = title,
    category = ExpenseIn.Category.entries.first { it.value == category.value },
    spentOn = spentOn,
)

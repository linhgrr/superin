package com.superin.apps.expenses

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseOut
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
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

/** An amount as typed: whole digits, then a "." or "," the parsers both read as the decimal point. */
private val TYPED_AMOUNT = Regex("""^(\d+)([.,]\d*)?$""")

/**
 * An amount field's digits grouped in threes with [locale]'s separator, and its decimal point as [locale]
 * writes it: "2800000" shows as "2,800,000" (en) or "2.800.000" (vi). Display only: the field's text
 * stays as typed, because Vietnamese groups with "." and the parsers read "," as a decimal point, so a
 * grouped string never parses back. Text that is not an amount yet shows as typed. A data class, so a
 * field handed an equal one does not redraw.
 */
internal data class AmountGrouping(private val locale: Locale) : VisualTransformation {
    private val symbols = DecimalFormatSymbols.getInstance(locale)

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val whole = TYPED_AMOUNT.matchEntire(raw)?.groupValues?.get(1)?.length
            ?: return TransformedText(text, OffsetMapping.Identity)
        val shown = StringBuilder()
        // Where each typed offset lands, and the typed offset each shown one stands for. A separator stands
        // for the offset of the digit after it.
        val toShown = IntArray(raw.length + 1)
        val toTyped = ArrayList<Int>(raw.length + whole / 3 + 1)
        raw.forEachIndexed { i, c ->
            if (i in 1 until whole && (whole - i) % 3 == 0) {
                shown.append(symbols.groupingSeparator)
                toTyped += i
            }
            toShown[i] = shown.length
            toTyped += i
            shown.append(if (i == whole) symbols.decimalSeparator else c)
        }
        toShown[raw.length] = shown.length
        toTyped += raw.length
        return TransformedText(
            AnnotatedString(shown.toString()),
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int) = toShown[offset]

                override fun transformedToOriginal(offset: Int) = toTyped[offset]
            },
        )
    }
}

internal enum class RelativeDay { Today, Yesterday, Other }

internal fun relativeDay(day: LocalDate, today: LocalDate): RelativeDay = when (day) {
    today -> RelativeDay.Today
    today.minusDays(1) -> RelativeDay.Yesterday
    else -> RelativeDay.Other
}

/** The full row as a create/restore body: Undo puts back exactly what was deleted, its fund included. */
internal fun ExpenseOut.toInput(): ExpenseIn = ExpenseIn(
    amount = amount,
    currency = currency,
    title = title,
    category = category,
    spentOn = spentOn,
    fund = fund,
)

package com.superin.apps.expenses

import androidx.annotation.StringRes
import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.BalanceIn
import com.superin.apps.expenses.generated.MonthNet
import java.io.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Currency
import java.util.Locale

internal const val ASSET = "asset"
internal const val DEBT = "debt"

// Spec §1.1, in chip order; apps/expenses/service/accounts.py and web expensesLogic.ts hold the same lists.
internal val ASSET_TYPES = listOf("cash", "bank", "ewallet", "savings", "investment", "property", "other")
internal val DEBT_TYPES = listOf("credit_card", "loan", "other")

internal fun typesOf(kind: String): List<String> = if (kind == DEBT) DEBT_TYPES else ASSET_TYPES

@StringRes
internal fun typeLabel(type: String): Int = when (type) {
    "cash" -> R.string.expenses_account_type_cash
    "bank" -> R.string.expenses_account_type_bank
    "ewallet" -> R.string.expenses_account_type_ewallet
    "savings" -> R.string.expenses_account_type_savings
    "investment" -> R.string.expenses_account_type_investment
    "property" -> R.string.expenses_account_type_property
    "credit_card" -> R.string.expenses_account_type_credit_card
    "loan" -> R.string.expenses_account_type_loan
    else -> R.string.expenses_account_type_other
}

/**
 * What an account's tile shows (plan 1 deviation 7): its emoji, else its type's glyph. A type this build does not
 * know reads as its kind's other, so a newer server's type never breaks a row.
 */
internal fun accountGlyph(kind: String, type: String, emoji: String? = null): String = emoji ?: when (type) {
    "cash" -> "💵"
    "bank" -> "🏦"
    "ewallet" -> "📱"
    "savings" -> "🐷"
    "investment" -> "📈"
    "property" -> "🏠"
    "credit_card" -> "💳"
    "loan" -> "🧾"
    else -> if (kind == DEBT) "📄" else "💼"
}

/** Digits, then a point and at most two more; "," is read as the point, as an amount field reads it. */
private val TYPED_BALANCE = Regex("""^\d+(\.\d{0,2})?$""")

/**
 * A typed balance as the server takes it (plan 1 deviation 2): at least 0, two decimals, 13 digits before the point,
 * written plain. Null when the text is not one.
 */
internal fun parseBalance(text: String): String? {
    val typed = text.trim().replace(',', '.')
    if (!TYPED_BALANCE.matches(typed)) return null
    val value = BigDecimal(typed)
    if (value.precision() - value.scale() > 13) return null
    return value.toPlainString()
}

/**
 * What the account sheet's fields hold, as typed. [Serializable] so [ExpensesScreen] keeps it across a rotation with
 * a plain `rememberSaveable`: every field is a String or a LocalDate.
 */
internal data class AccountDraft(
    val kind: String,
    val type: String,
    val emoji: String,
    val name: String,
    val currency: String,
    val balance: String,
    val asOf: LocalDate,
) : Serializable {
    // The server's bounds (apps/expenses/service/models.py): a 1..40 name, a balance, a type of the kind.
    val isValid: Boolean
        get() = name.trim().length in 1..40 &&
            parseBalance(balance) != null &&
            type in typesOf(kind) &&
            CURRENCY.matches(currency)

    /** The other kind: a type it does not have goes back to its default; other is in both, so it stays. */
    fun withKind(next: String): AccountDraft =
        copy(kind = next, type = type.takeIf { it in typesOf(next) } ?: defaultType(next))

    fun toInput(): AccountIn =
        AccountIn(name.trim(), emoji.ifBlank { null }, kind, type, currency, parseBalance(balance)!!, asOf.toString())

    fun toEdit(): AccountEdit = AccountEdit(name.trim(), emoji.ifBlank { null }, kind, type)

    fun toBalance(): BalanceIn = BalanceIn(parseBalance(balance)!!, asOf.toString())

    /** Whether Save sends PUT /accounts/{id}: what the server would store differs from what [seed] opened with. */
    fun detailsChanged(seed: AccountDraft): Boolean = toEdit() != seed.toEdit()

    /** Whether Save sends PUT /balance: another day, or another amount ("12" and "12.00" are one). */
    fun balanceChanged(seed: AccountDraft): Boolean {
        val now = parseBalance(balance)?.let(::BigDecimal) ?: return true
        val before = parseBalance(seed.balance)?.let(::BigDecimal) ?: return true
        return asOf != seed.asOf || now.compareTo(before) != 0
    }

    /**
     * This seed once [saved]'s details went through and its balance did not (spec §4.3): the server now holds those
     * details, so a retry re-sends only the balance, which still differs.
     */
    fun withDetailsOf(saved: AccountDraft): AccountDraft =
        copy(kind = saved.kind, type = saved.type, emoji = saved.emoji, name = saved.name)

    companion object {
        private val CURRENCY = Regex("^[A-Z]{3}$")

        fun defaultType(kind: String): String = if (kind == DEBT) "credit_card" else "bank"

        /** A new account (spec §4.3): a bank asset, or a credit-card debt, as of today. */
        fun new(kind: String, currency: String, today: LocalDate) =
            AccountDraft(kind, defaultType(kind), "", "", currency, "", today)

        /**
         * [a] as the sheet opens it: its own fields, and today as the as-of date, so Save with nothing changed sends
         * nothing and a typed balance lands today. "12000000.00" shows as "12000000".
         */
        fun of(a: AccountOut, today: LocalDate) = AccountDraft(
            a.kind,
            a.type,
            a.emoji.orEmpty(),
            a.name,
            a.currency,
            BigDecimal(a.balance).stripTrailingZeros().toPlainString(),
            today,
        )
    }
}

/** A sparkline point: [x] across 0..1 by month, [y] from 0 (the lowest net) to 1 (the highest). */
internal data class SparkPoint(val x: Float, val y: Float)

/**
 * The hero's 12 month-ends as points (spec §4.2). A month with no net yet has none, so the line starts at the first
 * point; a flat line sits at the middle.
 */
internal fun sparkline(nets: List<String?>): List<SparkPoint?> {
    val values = nets.map { it?.let(::BigDecimal) }
    val present = values.filterNotNull()
    if (present.isEmpty()) return values.map { null }
    val low = present.min()
    val span = present.max() - low
    val last = (nets.size - 1).coerceAtLeast(1)
    return values.mapIndexed { i, v ->
        v?.let {
            val y = if (span.signum() == 0) 0.5f else (it - low).divide(span, 6, RoundingMode.HALF_EVEN).toFloat()
            SparkPoint(i.toFloat() / last, y)
        }
    }
}

/**
 * The net partway through counting from [from] to [to] (spec §4.6), in thousandths of the way and rounded to
 * [currency]'s own digits, so a count never shows a figure finer than the currency. [progress] 1 is exactly [to].
 */
internal fun countedAmount(from: String, to: String, progress: Float, currency: String): String {
    if (progress >= 1f) return to
    val start = BigDecimal(from)
    val step = BigDecimal(Math.round(progress * 1000)).movePointLeft(3)
    val digits = runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)
    return (start + (BigDecimal(to) - start) * step).setScale(digits, RoundingMode.HALF_EVEN).toPlainString()
}

/**
 * A month's name as it reads mid-sentence: "vs end of September", "so với cuối tháng 9". MMMM, the format form:
 * LLLL, the standalone one, capitalises Vietnamese's "Tháng".
 */
internal fun monthInSentence(month: YearMonth, locale: Locale): String =
    DateTimeFormatter.ofPattern("MMMM", locale).format(month)

/**
 * The day the change line names when the user's month starts after the 1st (pay-period spec §2.5): the previous
 * point's own day, "Nov 14", since "end of October" would be wrong for a 14/11 value. Null for a month starting on the
 * 1st, an older server's missing start day or a point without a day: the line then names the month, as before.
 */
internal fun changeSinceDay(startDay: Int?, previous: MonthNet?, today: LocalDate, locale: Locale): String? {
    if (startDay == null || startDay == 1) return null
    val day = previous?.day?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    return periodDay(day, today, locale)
}

/** The change line's figure: a "+" before a rise; formatMoney writes a fall's minus itself. */
internal fun signedMoney(amount: String, currency: String, locale: Locale): String =
    (if (BigDecimal(amount).signum() > 0) "+" else "") + formatMoney(amount, currency, locale)

// The server lists assets first, then debts, each oldest first (spec §1.1); the view keeps that order in each group.
// Anything not an asset counts as a debt, as the server's net does.
internal fun assetAccounts(accounts: List<AccountOut>): List<AccountOut> = accounts.filter { it.kind == ASSET }

internal fun debtAccounts(accounts: List<AccountOut>): List<AccountOut> = accounts.filter { it.kind != ASSET }

/** A new account's currency (spec §4.3): the Assets view's chip, else the Spending view's, else the locale's. */
internal fun newAccountCurrency(assets: String?, spending: String?, locale: Locale): String =
    assets ?: spending ?: defaultCurrency(emptyList(), locale)

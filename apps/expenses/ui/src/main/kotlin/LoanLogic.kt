package com.superin.apps.expenses

import com.superin.apps.expenses.generated.LoanIn
import com.superin.apps.expenses.generated.LoanOut
import com.superin.apps.expenses.generated.RepayIn
import com.superin.apps.expenses.generated.Repayment
import java.io.Serializable
import java.math.BigDecimal
import java.text.BreakIterator
import java.text.Normalizer
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

// apps/expenses/service/loans.py: the person owes the user, or the user owes the person.
internal const val LENT = "lent"
internal const val BORROWED = "borrowed"

/** The due pill shows from this many days before the due date (spec §4.2: "≤ 7 days"). */
internal const val DUE_SOON_DAYS = 7L

// apps/expenses/service/models.py: a 1..60 person, a note of at most 200, at most 200 repayments.
private const val PERSON_MAX = 60
private const val NOTE_MAX = 200
internal const val REPAYMENT_CAP = 200

/** Digits, then a point and at most two more; "," is read as the point, as an amount field reads it. */
private val TYPED_LOAN_AMOUNT = Regex("""^\d+(\.\d{0,2})?$""")

private val COMBINING_MARKS = Regex("\\p{Mn}+")
private val SPACES = Regex("\\s+")

/**
 * A typed amount as the server takes it (`Amount`): above 0, two decimals, 12 digits in all, written plain. Null when
 * the text is not one.
 */
internal fun parseLoanAmount(text: String): String? {
    val typed = text.trim().replace(',', '.')
    if (!TYPED_LOAN_AMOUNT.matches(typed)) return null
    val value = BigDecimal(typed)
    if (value.signum() <= 0 || value.precision() - value.scale() > 10) return null
    return value.toPlainString()
}

/** A server amount as a field shows it: "500000.00" reads "500000". */
internal fun shownAmount(amount: String): String = BigDecimal(amount).stripTrailingZeros().toPlainString()

/** One repayment as the loan sheet holds it. */
internal data class RepaymentDraft(val amount: String, val date: LocalDate) : Serializable

/**
 * What the loan sheet's fields hold, as typed. [Serializable] so [ExpensesScreen] keeps it across a rotation with a
 * plain `rememberSaveable`, as [AccountDraft].
 */
internal data class LoanDraft(
    val direction: String,
    val person: String,
    val amount: String,
    val currency: String,
    val date: LocalDate,
    val due: LocalDate?,
    val note: String,
    val repayments: List<RepaymentDraft>,
) : Serializable {
    /** The amount less the repayments, as typed; null while any of them is not an amount. */
    val remaining: BigDecimal?
        get() {
            var left = parseLoanAmount(amount)?.let(::BigDecimal) ?: return null
            for (r in repayments) {
                val paid = parseLoanAmount(r.amount)?.let(::BigDecimal) ?: return null
                left -= paid
            }
            return left
        }

    // The server's checks (loans.py check_loan): a person, an amount, repayments that parse, none before the loan, and
    // never more repaid than lent. The pickers keep the loan's and the repayments' dates out of the future.
    val isValid: Boolean
        get() = person.trim().length in 1..PERSON_MAX &&
            note.trim().length <= NOTE_MAX &&
            (direction == LENT || direction == BORROWED) &&
            CURRENCY.matches(currency) &&
            repayments.size <= REPAYMENT_CAP &&
            repayments.none { it.date.isBefore(date) } &&
            (remaining?.signum() ?: -1) >= 0

    /** The whole loan, as POST and PUT take it: repayments oldest first, an empty note as none. */
    fun toInput(): LoanIn = LoanIn(
        person = person.trim(),
        direction = direction,
        amount = parseLoanAmount(amount)!!,
        currency = currency,
        date = date.toString(),
        due = due?.toString(),
        note = note.trim().ifEmpty { null },
        repayments = repayments
            .sortedBy { it.date }
            .map { Repayment(parseLoanAmount(it.amount)!!, it.date.toString()) },
    )

    /** "＋ Add repayment" (plan 2 deviation 10): a row for what still remains, dated today; empty when nothing does. */
    fun withRepaymentAdded(today: LocalDate): LoanDraft {
        val left = remaining?.takeIf { it.signum() > 0 }?.let { shownAmount(it.toPlainString()) }.orEmpty()
        return copy(repayments = repayments + RepaymentDraft(left, today))
    }

    fun withRepayment(index: Int, repayment: RepaymentDraft): LoanDraft =
        copy(repayments = repayments.mapIndexed { i, r -> if (i == index) repayment else r })

    fun withoutRepayment(index: Int): LoanDraft = copy(repayments = repayments.filterIndexed { i, _ -> i != index })

    companion object {
        private val CURRENCY = Regex("^[A-Z]{3}$")

        /** A new loan (spec §4.4): lent, as of today, with no due date. */
        fun new(currency: String, today: LocalDate) = LoanDraft(LENT, "", "", currency, today, null, "", emptyList())

        /** [loan] as the sheet opens it: its own fields, each amount as a field shows it. */
        fun of(loan: LoanOut) = LoanDraft(
            loan.direction,
            loan.person,
            shownAmount(loan.amount),
            loan.currency,
            LocalDate.parse(loan.date),
            loan.due?.let(LocalDate::parse),
            loan.note.orEmpty(),
            loan.repayments.map { RepaymentDraft(shownAmount(it.amount), LocalDate.parse(it.date)) },
        )
    }
}

/** A loan row's due pill (spec §4.2, plan 2 deviation 8). */
internal sealed interface DueState {
    data class DaysLeft(val days: Int) : DueState

    data object Today : DueState

    data class Overdue(val days: Int) : DueState
}

/** None for a settled loan, an undated one, or one due more than [DUE_SOON_DAYS] out. */
internal fun dueState(loan: LoanOut, today: LocalDate): DueState? {
    if (loan.settled) return null
    val due = loan.due?.let(LocalDate::parse) ?: return null
    val days = ChronoUnit.DAYS.between(today, due)
    return when {
        days < 0 -> DueState.Overdue((-days).toInt())
        days == 0L -> DueState.Today
        days <= DUE_SOON_DAYS -> DueState.DaysLeft(days.toInt())
        else -> null
    }
}

// The server lists open loans first, soonest due first, then settled ones newest first (plan 2 deviation 2).
internal fun openLoans(loans: List<LoanOut>): List<LoanOut> = loans.filterNot { it.settled }

internal fun settledLoans(loans: List<LoanOut>): List<LoanOut> = loans.filter { it.settled }

/** What has been repaid so far: the amount less what remains. */
internal fun repaidOf(loan: LoanOut): String = (BigDecimal(loan.amount) - BigDecimal(loan.remaining)).toPlainString()

/** An open loan with a repayment: its row adds "repaid X of Y" (spec §4.2). */
internal fun partlyRepaid(loan: LoanOut): Boolean = !loan.settled && loan.repayments.isNotEmpty()

/** The one-tap Repaid (spec §4.2): all that remains, as of today. */
internal fun repayAll(loan: LoanOut, today: LocalDate): RepayIn = RepayIn(loan.remaining, today.toString())

/** The loan as it stands, as PUT takes it: Undo of a Repaid puts this back (plan 2 deviation 5). */
internal fun LoanOut.toInput(): LoanIn = LoanIn(person, direction, amount, currency, date, due, note, repayments)

/**
 * A name as the SDK's `fold` reads it: no accents, đ as d, one case, single spaces. Only suggestions fold; people
 * compare exactly on the server, so "Lan" and "Làn" are two people.
 */
internal fun foldName(name: String): String =
    Normalizer.normalize(name.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
        .lowercase(Locale.ROOT)
        .trim()
        .replace(SPACES, " ")

/**
 * Up to [limit] of [people] whose name holds what is typed, ignoring case and accents (plan 2 deviation 10): none for
 * an empty field, and never the name exactly as typed.
 */
internal fun personSuggestions(people: List<String>, typed: String, limit: Int = 4): List<String> {
    val wanted = foldName(typed)
    if (wanted.isEmpty()) return emptyList()
    return people.filter { it != typed.trim() && foldName(it).contains(wanted) }.take(limit)
}

/** The row's tile (plan 2 deviation 8): the person's first character, as the locale capitalises it. */
internal fun initialOf(person: String, locale: Locale): String {
    val name = person.trim()
    if (name.isEmpty()) return name
    val characters = BreakIterator.getCharacterInstance(locale).apply { setText(name) }
    return name.substring(0, characters.next()).uppercase(locale)
}

/**
 * Days from [due] to [today]: 0 on the day, more each day after it. Counted on the device, so a push the daily quota
 * held back still reads right (plan 2 deviation 6).
 */
internal fun overdueDays(due: LocalDate, today: LocalDate): Long = ChronoUnit.DAYS.between(due, today)

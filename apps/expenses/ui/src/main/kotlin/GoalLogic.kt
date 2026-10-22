package com.superin.apps.expenses

import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.Contribution
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalOut
import java.io.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

// apps/expenses/service/models.py: a 1..40 name, at most 500 contributions.
private const val GOAL_NAME_MAX = 40
internal const val CONTRIBUTION_CAP = 500

/** What a goal with no emoji draws (spec §1.1). */
internal const val GOAL_GLYPH = "🎯"

/** The Tết chip's emoji (spec §4.3). */
internal const val TET_GLYPH = "🧧"

/**
 * Lunar New Year's Day in Vietnam, 2027 to 2036 (spec §4.3, deviation 1): Hồ Ngọc Đức's calendar at UTC+7, which puts
 * 2030's on 2 February where the Chinese calendar has the 3rd. web/src/apps/expenses/expensesLogic.ts holds the same.
 * ponytail: after the last one the chip hides; extend the table before 2036 ends.
 */
internal val TET_DAYS: List<LocalDate> = listOf(
    "2027-02-06",
    "2028-01-26",
    "2029-02-13",
    "2030-02-02",
    "2031-01-23",
    "2032-02-11",
    "2033-01-31",
    "2034-02-19",
    "2035-02-08",
    "2036-01-28",
).map(LocalDate::parse)

/** The first Tết strictly after [today] (deviation 16); null after the table's last, and the chip hides. */
internal fun nextTet(today: LocalDate): LocalDate? = TET_DAYS.firstOrNull { it.isAfter(today) }

/**
 * One contribution as the goal sheet holds it (deviation 13): typed as a positive amount, its sign set by the button
 * that added it ([out] for "− Take out"). The [note] comes from chat; the sheet never shows it, and keeps it
 * (deviation 10).
 */
internal data class ContributionDraft(
    val amount: String,
    val out: Boolean,
    val date: LocalDate,
    val note: String?,
) : Serializable {
    /** The signed amount, or null while the field is not an amount. */
    fun signed(): BigDecimal? = parseLoanAmount(amount)?.let(::BigDecimal)?.let { if (out) it.negate() else it }
}

/**
 * What the goal sheet's fields hold, as typed. [Serializable] so [ExpensesScreen] keeps it across a rotation with a
 * plain `rememberSaveable`, as [LoanDraft]. [linked] is the source toggle ("From an account"); [accountId] its pick,
 * kept while the toggle is on Manual so switching back restores it, and never sent then.
 */
internal data class GoalDraft(
    val name: String,
    val emoji: String,
    val currency: String,
    val target: String,
    val due: LocalDate?,
    val linked: Boolean,
    val accountId: String?,
    val contributions: List<ContributionDraft>,
) : Serializable {
    /**
     * Σ contributions as typed; null while any of them is not an amount. While [linked], contributions are kept but
     * ignored (spec Q15), so a half-typed row neither counts nor blocks.
     */
    val contributed: BigDecimal?
        get() {
            var sum = BigDecimal.ZERO
            for (c in contributions) sum += c.signed() ?: if (linked) continue else return null
            return sum
        }

    /** More taken out than put in (spec §1.1): Save is disabled, and the sheet says why (spec §4.3). */
    val overdrawn: Boolean
        get() = (contributed?.signum() ?: 0) < 0

    // The server's checks (goals.py check_goal): a name, a target, an account while linked, and contributions that parse
    // and never take out more than they put in. The picker keeps each contribution's date out of the future; the server
    // checks the account's currency.
    val isValid: Boolean
        get() = name.trim().length in 1..GOAL_NAME_MAX &&
            parseLoanAmount(target) != null &&
            CURRENCY.matches(currency) &&
            (!linked || accountId != null) &&
            contributions.size <= CONTRIBUTION_CAP &&
            (contributed?.signum() ?: -1) >= 0

    /**
     * The whole goal, as POST and PUT take it: contributions oldest first, each signed and with its note; an empty emoji
     * as none; Manual sends no account, so saving clears a link that no longer resolves (deviation 15). Linking keeps
     * the contributions: the server stores them and ignores them while the link holds. A row that is not an amount is
     * dropped while linked (it cannot be sent); one that parses is still sent, kept for an unlink later.
     */
    fun toInput(): GoalIn = GoalIn(
        name = name.trim(),
        emoji = emoji.trim().ifEmpty { null },
        currency = currency,
        target = parseLoanAmount(target)!!,
        due = due?.toString(),
        accountId = accountId.takeIf { linked },
        contributions = contributions
            .filter { !linked || it.signed() != null }
            .sortedBy { it.date }
            .map { Contribution(it.signed()!!.toPlainString(), it.date.toString(), it.note) },
    )

    /** The Tết chip (spec §4.3): [name], 🧧 and the next Tết. Null after the table's last, when the chip hides. */
    fun withTet(name: String, today: LocalDate): GoalDraft? =
        nextTet(today)?.let { copy(name = name, emoji = TET_GLYPH, due = it) }

    /** The source toggle: "From an account" picks the first account in the goal's currency unless one is picked. */
    fun withLinked(linked: Boolean, accounts: List<AccountOut>): GoalDraft = copy(
        linked = linked,
        accountId = if (linked) accountId ?: linkableAccounts(accounts, currency).firstOrNull()?.id else accountId,
    )

    /** A new goal's currency (only a new one has the field): a pick in the old currency cannot stay. */
    fun withCurrency(code: String, accounts: List<AccountOut>): GoalDraft {
        if (code == currency) return this
        val first = linkableAccounts(accounts, code).firstOrNull()?.id
        return copy(currency = code, accountId = first.takeIf { linked })
    }

    /** "＋ Add" or "− Take out" (spec §4.3): an empty row of that sign, dated today. */
    fun withContributionAdded(out: Boolean, today: LocalDate): GoalDraft =
        copy(contributions = contributions + ContributionDraft("", out, today, null))

    fun withContribution(index: Int, contribution: ContributionDraft): GoalDraft =
        copy(contributions = contributions.mapIndexed { i, c -> if (i == index) contribution else c })

    fun withoutContribution(index: Int): GoalDraft =
        copy(contributions = contributions.filterIndexed { i, _ -> i != index })

    companion object {
        private val CURRENCY = Regex("^[A-Z]{3}$")

        /** A new goal: no name, emoji, target or due date; Manual, in [currency]. */
        fun new(currency: String) = GoalDraft("", "", currency, "", null, false, null, emptyList())

        /**
         * [goal] as the sheet opens it: its own fields, each amount as a field shows it, each contribution's sign on
         * its row. A link the server answered as none opens on Manual (deviation 15).
         */
        fun of(goal: GoalOut) = GoalDraft(
            goal.name,
            goal.emoji.orEmpty(),
            goal.currency,
            shownAmount(goal.target),
            goal.due?.let(LocalDate::parse),
            goal.accountId != null,
            goal.accountId,
            goal.contributions.map { c ->
                val amount = BigDecimal(c.amount)
                ContributionDraft(
                    shownAmount(amount.abs().toPlainString()),
                    amount.signum() < 0,
                    LocalDate.parse(c.date),
                    c.note,
                )
            },
        )
    }
}

/** The asset accounts a goal in [currency] may follow (spec §1.1). GoalsOut lists asset accounts in every currency. */
internal fun linkableAccounts(accounts: List<AccountOut>, currency: String): List<AccountOut> =
    accounts.filter { it.kind == ASSET && it.currency == currency }

/** A goal row's one line (spec §4.2, deviation 12). */
internal sealed interface GoalLine {
    /** "Save X a month to make it by D". */
    data class Pace(val perMonth: String, val due: LocalDate) : GoalLine

    /** "N months overdue", in the error colour. */
    data class Overdue(val months: Int) : GoalLine

    /** An undated goal: "N% there". */
    data class Percent(val percent: Int) : GoalLine

    /** "Reached ✓". */
    data object Reached : GoalLine
}

internal fun goalLine(goal: GoalOut): GoalLine {
    val pace = goal.pace
    val due = goal.due?.let(LocalDate::parse)
    val overdue = goal.overdueMonths
    return when {
        goal.reached -> GoalLine.Reached
        overdue != null -> GoalLine.Overdue(overdue)
        pace != null && due != null -> GoalLine.Pace(pace.perMonth, due)
        else -> GoalLine.Percent(percentOf(goal.ratio))
    }
}

/** The ratio as a whole percent, floored as the server floors the ratio: a fund never reads 100% before it is done. */
internal fun percentOf(ratio: String): Int {
    val value = ratio.toBigDecimalOrNull() ?: return 0
    return value.movePointRight(2).setScale(0, RoundingMode.FLOOR).toInt().coerceIn(0, 100)
}

/** The bar's fill (layout only, so a Float): the server's ratio, and full once reached (deviation 12). */
internal fun fillOf(goal: GoalOut): Float = if (goal.reached) 1f else goal.ratio.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0f

/** What the goal sheet's spent line shows (spec §4.5, ruling 18): what the fund paid for, or null while it is 0. */
internal fun spentShown(goal: GoalOut?): String? = goal?.spent?.takeIf { (it.toBigDecimalOrNull()?.signum() ?: 0) > 0 }

// The server lists open goals first, soonest due first, then reached ones newest first (spec §2).
internal fun openGoals(goals: List<GoalOut>): List<GoalOut> = goals.filterNot { it.reached }

internal fun reachedGoals(goals: List<GoalOut>): List<GoalOut> = goals.filter { it.reached }

/** The pace's date is month and day within the next 12 months, and carries its year beyond them (deviation 12). */
internal fun paceShowsYear(due: LocalDate, today: LocalDate): Boolean = due.isAfter(today.plusYears(1))

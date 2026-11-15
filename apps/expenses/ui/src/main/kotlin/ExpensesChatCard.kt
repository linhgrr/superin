package com.superin.apps.expenses

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.CardAction
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class ExpenseCardEvent { Logged, Updated }

/** What expenses.log / expenses.update put in their card (apps/expenses/service/tools.py `_card`). */
internal data class ExpenseCard(
    val expenseId: String,
    val title: String,
    val amount: String,
    val currency: String,
    val categoryKey: String,
    // The user's name and emoji for it, from the card; null on a default they never renamed or on a
    // card stored before categories were the user's (the client localizes by key then).
    val categoryName: String? = null,
    val categoryEmoji: String? = null,
    val spentOn: LocalDate,
    val monthTotal: String,
    // The category's limit that month; null with no active budget or on a card from before budgets.
    val monthLimit: String? = null,
    val event: ExpenseCardEvent,
    // The platform's id for this one card (ChatCard.id); null on cards stored before it existed.
    val cardId: String? = null,
    // The user's month holding it (pay-period spec §2.6), inclusive; null on a card from before it, or a malformed one.
    val periodFrom: LocalDate? = null,
    val periodTo: LocalDate? = null,
)

/** A card's `periodFrom` and `periodTo` (pay-period spec §2.6), both or neither: a half-readable pair is none. */
private fun periodOf(params: Map<String, String>): Pair<LocalDate, LocalDate>? {
    fun day(key: String) = params[key]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val from = day("periodFrom") ?: return null
    val to = day("periodTo") ?: return null
    return from to to
}

/**
 * The month a card opens (spec §2.6): the one holding `periodFrom`, so a card under a month starting on the 15th
 * lands on the month its day belongs to; without it, [day]'s calendar month, as before. Either is a snapshot of the
 * start day then in force: [day] goes along as the anchor that settles the month the screen shows now (final review I1,
 * ExpensesViewModel.showMonth).
 */
internal fun cardMonth(params: Map<String, String>, day: LocalDate): YearMonth =
    YearMonth.from(periodOf(params)?.first ?: day)

/** Whether [today] is in the card's month: null without a readable `periodFrom`/`periodTo` (the caller then falls back). */
internal fun inPeriod(params: Map<String, String>, today: LocalDate): Boolean? {
    val period = periodOf(params)
    return inPeriod(period?.first, period?.second, today)
}

internal fun inPeriod(from: LocalDate?, to: LocalDate?, today: LocalDate): Boolean? =
    if (from == null || to == null) null else today in from..to

internal fun expenseCardOf(card: ChatCard): ExpenseCard? {
    val p = card.params.orEmpty()
    val period = periodOf(p)
    return ExpenseCard(
        expenseId = p["expenseId"] ?: return null,
        title = card.title,
        amount = p["amount"]?.takeIf { it.toBigDecimalOrNull() != null } ?: return null,
        currency = p["currency"] ?: return null,
        categoryKey = p["category"] ?: return null,
        categoryName = p["categoryName"]?.ifEmpty { null },
        categoryEmoji = p["categoryEmoji"]?.ifEmpty { null },
        spentOn = p["spentOn"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null,
        monthTotal = p["monthTotal"]?.takeIf { it.toBigDecimalOrNull() != null } ?: return null,
        // "" when no budget is active, absent on an older card: both mean no limit line.
        monthLimit = p["monthLimit"]?.takeIf { it.toBigDecimalOrNull() != null },
        event = if (p["event"] == "updated") ExpenseCardEvent.Updated else ExpenseCardEvent.Logged,
        cardId = card.id,
        periodFrom = period?.first,
        periodTo = period?.second,
    )
}

internal data class ExpenseCardUi(
    val deleted: Boolean = false,
    val pending: Boolean = false,
    val error: UserMessage? = null,
)

/**
 * One card's expense: delete it and put it back. The card's params are display data and are never
 * sent back: the expense may have been edited since the chat logged it, so Undo restores the row
 * DELETE returned, under the same id. A ViewModel, not remembered state, so that a request in
 * flight outlives the card scrolling away.
 */
internal class ExpenseCardViewModel(private val api: ExpensesApi, private val card: ExpenseCard) : ViewModel() {
    private val _state = MutableStateFlow(ExpenseCardUi())
    val state: StateFlow<ExpenseCardUi> = _state.asStateFlow()

    private var removed: ExpenseOut? = null

    fun delete() = launchGuarded {
        removed = api.delete(card.expenseId)
        _state.value = ExpenseCardUi(deleted = true)
    }

    fun undo() = launchGuarded {
        val row = removed ?: return@launchGuarded
        api.restore(row.id, row.toInput())
        removed = null
        _state.value = ExpenseCardUi()
    }

    // The pending guard, not a disabled button, absorbs a repeat tap: a write is never doubled.
    private fun launchGuarded(block: suspend () -> Unit) {
        if (_state.value.pending) return
        _state.update { it.copy(pending = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(pending = false, error = e.toUserMessage(EXPENSES_MESSAGES)) }
            }
        }
    }
}

@Composable
internal fun ExpensesChatCardRoute(card: ExpenseCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
    // Per card, not per expense: two cards about one expense are two cards (AGENTS.md).
    val vm = viewModel(key = "expenses-card:${card.cardId ?: "${card.expenseId}:${card.event}"}") {
        ExpenseCardViewModel(ExpensesApi(platform.http), card)
    }
    ExpensesChatCard(card, vm.state.collectAsStateWithLifecycle().value, LocalDate.now(), onOpen, vm::delete, vm::undo)
}

@Composable
internal fun ExpensesChatCard(
    card: ExpenseCard,
    ui: ExpenseCardUi,
    today: LocalDate,
    onOpen: (() -> Unit)?,
    onDelete: () -> Unit,
    onUndo: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(
            if (card.event ==
                ExpenseCardEvent.Updated
            ) {
                R.string.expenses_card_updated
            } else {
                R.string.expenses_card_logged
            },
        ),
        onClick = onOpen.takeUnless { ui.deleted },
        actions = if (ui.deleted) {
            { CardAction(stringResource(R.string.expenses_undo), onUndo) }
        } else {
            {
                onOpen?.let { open -> CardAction(stringResource(R.string.expenses_card_edit), open) }
                CardAction(stringResource(R.string.expenses_delete), onDelete, destructive = true)
            }
        },
    ) {
        Text(formatMoney(card.amount, card.currency, locale), style = MaterialTheme.typography.headlineSmall)
        Text(card.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val category = card.categoryName ?: defaultLabel(card.categoryKey)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            // The emoji the user gave the category, before its name; a default has none.
            Pill(listOfNotNull(card.categoryEmoji?.takeIf { it.isNotBlank() }, category).joinToString(" "))
            Pill(dayLabel(card.spentOn, today, locale))
        }
        Text(
            if (ui.deleted) stringResource(R.string.expenses_deleted) else monthLine(card, today, category, locale),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Gone with the expense: a deleted one no longer counts against the limit.
        AnimatedRow(card.monthLimit.takeUnless { ui.deleted }) { limit -> LimitLine(card, limit, locale) }
        ui.error?.let { SuperinInlineError(it) }
    }
}

/** The category's month against its limit (spec §4.2): a bar, then "326 / 400 · 74 left" or "· 26 over" in red. */
@Composable
private fun LimitLine(card: ExpenseCard, limit: String, locale: Locale) {
    val overBy = BigDecimal(card.monthTotal) - BigDecimal(limit)
    val total = formatMoney(card.monthTotal, card.currency, locale)
    val shownLimit = formatMoney(limit, card.currency, locale)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        ProgressBar(fractionOf(card.monthTotal, limit), barTone(card.monthTotal, limit).color())
        if (overBy.signum() > 0) {
            Text(
                stringResource(
                    R.string.expenses_card_budget_over,
                    total,
                    shownLimit,
                    formatMoney(overBy.toPlainString(), card.currency, locale),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        } else {
            Text(
                stringResource(
                    R.string.expenses_card_budget_left,
                    total,
                    shownLimit,
                    formatMoney(overBy.negate().toPlainString(), card.currency, locale),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** What expenses.budget_set puts in its card (apps/expenses/service/tools.py `_budget_card`). */
internal data class BudgetCard(
    val currency: String,
    val totalLimit: String,
    val totalSpent: String,
    // null when the budget was set for a past month, which has no days left.
    val dailyLeft: String?,
    val fromMonth: YearMonth,
    val categoryCount: Int,
    val cardId: String?,
    // The days of the version's current month (pay-period spec §2.6); null on an older card.
    val periodFrom: LocalDate? = null,
    val periodTo: LocalDate? = null,
)

/** A budget_set card with every field readable, else null (and the AppEntry falls back to the default card). */
internal fun budgetCardOf(card: ChatCard): BudgetCard? {
    val p = card.params.orEmpty()
    val period = periodOf(p)
    if (p["event"] != "budget_set") return null
    fun decimal(key: String) = p[key]?.takeIf { it.toBigDecimalOrNull() != null }
    return BudgetCard(
        currency = p["currency"]?.ifEmpty { null } ?: return null,
        totalLimit = decimal("totalLimit") ?: return null,
        totalSpent = decimal("totalSpent") ?: return null,
        // "" means none; anything else must be a number.
        dailyLeft = p["dailyLeft"]?.ifEmpty { null }?.let { decimal("dailyLeft") ?: return null },
        fromMonth = p["fromMonth"]?.let { runCatching { YearMonth.parse(it) }.getOrNull() } ?: return null,
        categoryCount = p["categoryCount"]?.toIntOrNull() ?: return null,
        cardId = card.id,
        periodFrom = period?.first,
        periodTo = period?.second,
    )
}

/**
 * The budget card's "From …" (spec §5.4): the period's first day when the user's month starts after the 1st, since such
 * a month has no name of its own ("From Oct 15"); else, and on an older card, `fromMonth`'s name as before. Only a
 * period of `fromMonth` itself is named, so the line never says another month than the budget's. As the web card's.
 */
internal fun budgetScopeFrom(card: BudgetCard, today: LocalDate, locale: Locale): String {
    val from = card.periodFrom
    return if (from != null && from.dayOfMonth != 1 && YearMonth.from(from) == card.fromMonth) {
        periodDay(from, today, locale)
    } else {
        DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(card.fromMonth)
    }
}

/**
 * The budget the chat just set (spec §4.2): "Budget VND", its total, from when and over how many
 * categories, a bar of what is spent, and Open, which lands on the budget editor. Nothing on it
 * writes, so it has no ViewModel.
 *
 * @param today hides "a day left" once the card's month is over: the figure was that month's.
 */
@Composable
internal fun BudgetChatCard(card: BudgetCard, today: LocalDate, onOpen: (() -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(R.string.expenses_card_budget_set),
        onClick = onOpen,
        actions = onOpen?.let { open -> { CardAction(stringResource(R.string.expenses_card_open_budget), open) } },
    ) {
        Text(
            stringResource(R.string.expenses_budget_title, card.currency),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(formatMoney(card.totalLimit, card.currency, locale), style = MaterialTheme.typography.titleMedium)
        Text(
            pluralStringResource(
                R.plurals.expenses_card_budget_scope,
                card.categoryCount,
                budgetScopeFrom(card, today, locale),
                card.categoryCount,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ProgressBar(
            fractionOf(card.totalSpent, card.totalLimit),
            barTone(card.totalSpent, card.totalLimit).color(),
        )
        val spent = formatMoney(card.totalSpent, card.currency, locale)
        val daily = card.dailyLeft?.takeIf {
            inPeriod(card.periodFrom, card.periodTo, today) ?: (YearMonth.from(today) == card.fromMonth)
        }
        Text(
            if (daily != null) {
                stringResource(R.string.expenses_card_budget_spent, spent, formatMoney(daily, card.currency, locale))
            } else {
                stringResource(R.string.expenses_card_budget_spent_only, spent)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal enum class NetWorthEvent { NetWorth, AccountCreated, BalanceSet, AccountUpdated }

/** What the account tools put in their card (apps/expenses/service/tools.py `_net_worth_card`). */
internal data class NetWorthCard(
    val currency: String,
    val net: String,
    val assetsTotal: String,
    val debtsTotal: String,
    // null without last month's point.
    val change: String?,
    // The account the write was about; null on the plain read.
    val accountName: String?,
    val accountBalance: String?,
    val event: NetWorthEvent,
    val cardId: String?,
)

/** A net-worth card with every field readable, else null (and the AppEntry falls back to the default card). */
internal fun netWorthCardOf(card: ChatCard): NetWorthCard? {
    val p = card.params.orEmpty()
    val event = when (p["event"]) {
        "net_worth" -> NetWorthEvent.NetWorth
        "account_created" -> NetWorthEvent.AccountCreated
        "balance_set" -> NetWorthEvent.BalanceSet
        "account_updated" -> NetWorthEvent.AccountUpdated
        else -> return null
    }
    fun decimal(key: String) = p[key]?.takeIf { it.toBigDecimalOrNull() != null }
    // "" means none; anything else must be a number.
    val accountBalance = p["accountBalance"]?.ifEmpty { null }?.let { decimal("accountBalance") ?: return null }
    val accountName = p["accountName"]?.ifEmpty { null }
    // A write's card names its account.
    if (event != NetWorthEvent.NetWorth && (accountName == null || accountBalance == null)) return null
    return NetWorthCard(
        currency = p["currency"]?.ifEmpty { null } ?: return null,
        net = decimal("net") ?: return null,
        assetsTotal = decimal("assetsTotal") ?: return null,
        debtsTotal = decimal("debtsTotal") ?: return null,
        change = p["change"]?.ifEmpty { null }?.let { decimal("change") ?: return null },
        accountName = accountName,
        accountBalance = accountBalance,
        event = event,
        cardId = card.id,
    )
}

/**
 * The net worth after a chat read or write (spec §5.2): for a write, "VCB: ₫12,000,000" over "Net worth ₫152,000,000";
 * for a read, the net. Then the split and "+X since last month" (plan 1 deviation 10: the card carries no month).
 * Open lands on the Assets view. Nothing on it writes, so it has no ViewModel.
 */
@Composable
internal fun NetWorthChatCard(card: NetWorthCard, onOpen: (() -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    val event = when (card.event) {
        NetWorthEvent.NetWorth -> R.string.expenses_assets_net_worth
        NetWorthEvent.AccountCreated -> R.string.expenses_card_account_created
        NetWorthEvent.BalanceSet -> R.string.expenses_card_balance_set
        NetWorthEvent.AccountUpdated -> R.string.expenses_card_account_updated
    }
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(event),
        onClick = onOpen,
        actions = onOpen?.let { open -> { CardAction(stringResource(R.string.expenses_card_open_assets), open) } },
    ) {
        val net = formatMoney(card.net, card.currency, locale)
        val account = card.accountName
        val balance = card.accountBalance
        if (account != null && balance != null) {
            val owned = formatMoney(balance, card.currency, locale)
            Text(
                stringResource(R.string.expenses_card_account_line, account, owned),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(stringResource(R.string.expenses_card_net_line, net), style = MaterialTheme.typography.titleMedium)
        } else {
            Text(net, style = MaterialTheme.typography.headlineSmall)
        }
        Text(
            stringResource(
                R.string.expenses_assets_split,
                formatMoney(card.assetsTotal, card.currency, locale),
                formatMoney(card.debtsTotal, card.currency, locale),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        card.change?.let {
            Text(
                stringResource(R.string.expenses_card_change, signedMoney(it, card.currency, locale)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal enum class LoanEvent { Added, Repaid, Updated }

/**
 * What expenses.lend, expenses.repay and expenses.loan_update put in their card (apps/expenses/service/tools.py
 * `_loan_card`).
 */
internal data class LoanCard(
    val loanId: String,
    val person: String,
    val direction: String,
    val amount: String,
    val remaining: String,
    val currency: String,
    // null without a due date.
    val due: LocalDate?,
    val event: LoanEvent,
    val cardId: String?,
)

/** A loan card with every field readable, else null (and the AppEntry falls back to the default card). */
internal fun loanCardOf(card: ChatCard): LoanCard? {
    val p = card.params.orEmpty()
    val event = when (p["event"]) {
        "loan_added" -> LoanEvent.Added
        "repaid" -> LoanEvent.Repaid
        "loan_updated" -> LoanEvent.Updated
        else -> return null
    }
    fun text(key: String) = p[key]?.ifEmpty { null }
    fun decimal(key: String) = text(key)?.takeIf { it.toBigDecimalOrNull() != null }
    // "" is no due date; anything else must be one, and the key is always there (spec §5.2: exactly 8 params).
    val due = when (val d = p["due"]) {
        null -> return null
        "" -> null
        else -> runCatching { LocalDate.parse(d) }.getOrNull() ?: return null
    }
    return LoanCard(
        loanId = text("loanId") ?: return null,
        person = text("person") ?: return null,
        direction = text("direction")?.takeIf { it == LENT || it == BORROWED } ?: return null,
        amount = decimal("amount") ?: return null,
        remaining = decimal("remaining") ?: return null,
        currency = text("currency") ?: return null,
        due = due,
        event = event,
        cardId = card.id,
    )
}

/**
 * A loan after a chat write (spec §5.2): who owes whom and what remains, "repaid X of Y" once partly repaid, and the
 * due date; a settled loan says who paid whom back. Open lands on the Assets view with the loan's sheet open. Nothing
 * on it writes, so it has no ViewModel.
 */
@Composable
internal fun LoanChatCard(card: LoanCard, onOpen: (() -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    val lent = card.direction == LENT
    val left = BigDecimal(card.remaining)
    val settled = left.signum() <= 0
    val event = when (card.event) {
        LoanEvent.Added -> R.string.expenses_card_loan_added
        LoanEvent.Repaid -> R.string.expenses_card_loan_repaid
        LoanEvent.Updated -> R.string.expenses_card_loan_updated
    }
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(event),
        onClick = onOpen,
        actions = onOpen?.let { open -> { CardAction(stringResource(R.string.expenses_card_open_assets), open) } },
    ) {
        val who = when {
            settled && lent -> R.string.expenses_loan_paid_you_back
            settled -> R.string.expenses_loan_you_paid_back
            lent -> R.string.expenses_loan_owes_you
            else -> R.string.expenses_loan_you_owe
        }
        Text(stringResource(who, card.person), style = MaterialTheme.typography.titleMedium)
        Text(
            formatMoney(if (settled) card.amount else card.remaining, card.currency, locale),
            style = MaterialTheme.typography.headlineSmall,
        )
        val repaid = BigDecimal(card.amount) - left
        if (!settled && repaid.signum() > 0) {
            Text(
                stringResource(
                    R.string.expenses_loan_repaid_of,
                    formatMoney(repaid.toPlainString(), card.currency, locale),
                    formatMoney(card.amount, card.currency, locale),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val due = card.due
        if (!settled && due != null) {
            Text(
                stringResource(R.string.expenses_card_loan_due, shortDate(due, locale)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun monthLine(card: ExpenseCard, today: LocalDate, category: String, locale: Locale): String {
    val total = formatMoney(card.monthTotal, card.currency, locale)
    val label = category.lowercase(locale)
    val from = card.periodFrom
    val to = card.periodTo
    val inMonth = inPeriod(from, to, today) ?: (YearMonth.from(card.spentOn) == YearMonth.from(today))
    return if (inMonth) {
        stringResource(R.string.expenses_card_this_month, label, total)
    } else {
        // A month starting after the 1st has no name of its own: it reads as its days, as the switcher does.
        val month = if (from != null && to != null && from.dayOfMonth != 1) {
            periodLabel(from, to, today, locale)
        } else {
            DateTimeFormatter.ofPattern("LLLL", locale).format(card.spentOn)
                .replaceFirstChar { it.titlecase(locale) }
        }
        stringResource(R.string.expenses_card_month, month, label, total)
    }
}

@Composable
private fun Pill(text: String) = Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    modifier = Modifier
        .background(SuperinTheme.colors.grayFill, PillShape)
        .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
)

@Preview(name = "Expense card, light", showBackground = true)
@Composable
private fun ExpensesChatCardLight() = ExpensesChatCardPreview()

@Preview(name = "Expense card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ExpensesChatCardDark() = ExpensesChatCardPreview()

@Composable
private fun ExpensesChatCardPreview() {
    val today = LocalDate.of(2026, 10, 5)
    val logged = ExpenseCard(
        expenseId = "1",
        title = "Lunch",
        amount = "14",
        currency = "USD",
        categoryKey = "food",
        spentOn = today,
        monthTotal = "326.50",
        event = ExpenseCardEvent.Logged,
    )
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            ExpensesChatCard(logged, ExpenseCardUi(), today, {}, {}, {})
            // Against the category's limit: near it (amber), then over it (red).
            ExpensesChatCard(logged.copy(monthLimit = "400"), ExpenseCardUi(), today, {}, {}, {})
            ExpensesChatCard(logged.copy(monthLimit = "300"), ExpenseCardUi(), today, {}, {}, {})
            ExpensesChatCard(logged.copy(event = ExpenseCardEvent.Updated), ExpenseCardUi(), today, {}, {}, {})
            ExpensesChatCard(logged, ExpenseCardUi(deleted = true), today, {}, {}, {})
            ExpensesChatCard(
                logged,
                ExpenseCardUi(deleted = true, error = UserMessage(R.string.expenses_not_found)),
                today,
                {},
                {},
                {},
            )
        }
    }
}

@Preview(name = "Budget card, light", showBackground = true)
@Composable
private fun BudgetChatCardLight() = BudgetChatCardPreview()

@Preview(name = "Budget card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun BudgetChatCardDark() = BudgetChatCardPreview()

@Composable
private fun BudgetChatCardPreview() {
    val card = BudgetCard(
        currency = "VND",
        totalLimit = "10500000",
        totalSpent = "5800000",
        dailyLeft = "174000",
        fromMonth = YearMonth.of(2026, 10),
        categoryCount = 8,
        cardId = null,
    )
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            BudgetChatCard(card, LocalDate.of(2026, 10, 5), onOpen = {})
            // Seen a month later: the per-day figure was October's, so only what was spent.
            BudgetChatCard(card, LocalDate.of(2026, 11, 2), onOpen = {})
        }
    }
}

@Preview(name = "Net-worth card, light", showBackground = true)
@Composable
private fun NetWorthChatCardLight() = NetWorthChatCardPreview()

@Preview(name = "Net-worth card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun NetWorthChatCardDark() = NetWorthChatCardPreview()

@Composable
private fun NetWorthChatCardPreview() {
    val written = NetWorthCard(
        currency = "VND",
        net = "152000000",
        assetsTotal = "160200000",
        debtsTotal = "8200000",
        change = "1200000",
        accountName = "VCB",
        accountBalance = "12000000",
        event = NetWorthEvent.BalanceSet,
        cardId = null,
    )
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            NetWorthChatCard(written, onOpen = {})
            // The plain read, in a first month: no account line, no change.
            NetWorthChatCard(
                written.copy(accountName = null, accountBalance = null, change = null, event = NetWorthEvent.NetWorth),
                onOpen = {},
            )
        }
    }
}

internal enum class GoalEvent { Created, Added, Updated }

/**
 * What expenses.fund_create, expenses.fund_add and expenses.fund_update put in their card
 * (apps/expenses/service/tools.py `_goal_card`).
 */
internal data class GoalCard(
    val goalId: String,
    val name: String,
    // null: the card draws 🎯.
    val emoji: String?,
    val progress: String,
    val target: String,
    val currency: String,
    // null without a due date.
    val due: LocalDate?,
    val event: GoalEvent,
    val cardId: String?,
)

/** A goal card with every field readable, else null (and the AppEntry falls back to the default card). */
internal fun goalCardOf(card: ChatCard): GoalCard? {
    val p = card.params.orEmpty()
    val event = when (p["event"]) {
        "goal_created" -> GoalEvent.Created
        "goal_added" -> GoalEvent.Added
        "goal_updated" -> GoalEvent.Updated
        else -> return null
    }
    fun text(key: String) = p[key]?.ifEmpty { null }
    fun decimal(key: String) = text(key)?.takeIf { it.toBigDecimalOrNull() != null }
    // "" is no emoji or no due date; both keys are always there (spec §5.2: exactly 8 params).
    val emoji = p["emoji"] ?: return null
    val due = when (val d = p["due"]) {
        null -> return null
        "" -> null
        else -> runCatching { LocalDate.parse(d) }.getOrNull() ?: return null
    }
    return GoalCard(
        goalId = text("goalId") ?: return null,
        name = text("name") ?: return null,
        emoji = emoji.ifEmpty { null },
        progress = decimal("progress") ?: return null,
        target = decimal("target")?.takeIf { BigDecimal(it).signum() > 0 } ?: return null,
        currency = text("currency") ?: return null,
        due = due,
        event = event,
        cardId = card.id,
    )
}

/** The card's bar: progress over target, clamped to 0..1. Layout only, so a Float. */
internal fun goalCardFill(card: GoalCard): Float =
    BigDecimal(card.progress).divide(BigDecimal(card.target), MathContext.DECIMAL32).toFloat().coerceIn(0f, 1f)

/** An income card's two events (audit A3 §3.6): its header reads Income logged or Income updated. */
internal enum class IncomeEvent { Logged, Updated }

/**
 * What expenses.income and expenses.income_update put in their card (apps/expenses/service/tools.py `_income_card`,
 * spec §5.2).
 */
internal data class IncomeCard(
    val incomeId: String,
    val title: String,
    val amount: String,
    val currency: String,
    val day: LocalDate,
    // The month's Left in [currency] after this income; below 0 is over.
    val left: String,
    val event: IncomeEvent,
    val cardId: String?,
)

/** An income card with every one of its seven params readable, else null (the AppEntry then draws the default). */
internal fun incomeCardOf(card: ChatCard): IncomeCard? {
    val p = card.params.orEmpty()
    val event = when (p["event"]) {
        "income_logged" -> IncomeEvent.Logged
        "income_updated" -> IncomeEvent.Updated
        else -> return null
    }
    fun text(key: String) = p[key]?.ifEmpty { null }
    fun decimal(key: String) = text(key)?.takeIf { it.toBigDecimalOrNull() != null }
    return IncomeCard(
        incomeId = text("incomeId") ?: return null,
        title = text("title") ?: return null,
        amount = decimal("amount") ?: return null,
        currency = text("currency") ?: return null,
        day = text("day")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null,
        left = decimal("left") ?: return null,
        event = event,
        cardId = card.id,
    )
}

/**
 * A fund after a chat write (spec §5.2): its emoji and name, "X / Y" and a bar. Open lands on the Funds view with the
 * fund's sheet open. Nothing on it writes, so it has no ViewModel.
 */
@Composable
internal fun GoalChatCard(card: GoalCard, onOpen: (() -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    val event = when (card.event) {
        GoalEvent.Created -> R.string.expenses_card_goal_created
        GoalEvent.Added -> R.string.expenses_card_goal_added
        GoalEvent.Updated -> R.string.expenses_card_goal_updated
    }
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(event),
        onClick = onOpen,
        actions = onOpen?.let { open -> { CardAction(stringResource(R.string.expenses_card_open_funds), open) } },
    ) {
        val title = (card.emoji ?: GOAL_GLYPH) + " " + card.name
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(
                R.string.expenses_goal_progress,
                formatMoney(card.progress, card.currency, locale),
                formatMoney(card.target, card.currency, locale),
            ),
            style = MaterialTheme.typography.bodyLarge,
        )
        GoalBar(goalCardFill(card), SuperinTheme.colors.tint, Modifier.fillMaxWidth().padding(top = Spacing.xs))
    }
}

/**
 * An income after a chat write (spec §5.2, ruling 14): its title, "+₫X" in the tint, and what is left this month, or
 * "Over by" in the error colour. Open lands on Spending with the income's sheet. Nothing on it writes: no ViewModel.
 */
@Composable
internal fun IncomeChatCard(card: IncomeCard, onOpen: (() -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(
            when (card.event) {
                IncomeEvent.Logged -> R.string.expenses_card_income_logged
                IncomeEvent.Updated -> R.string.expenses_card_income_updated
            },
        ),
        onClick = onOpen,
        actions = onOpen?.let { open -> { CardAction(stringResource(R.string.expenses_card_open_income), open) } },
    ) {
        Text(card.title, style = MaterialTheme.typography.titleMedium)
        Text(
            incomeAmountText(card.amount, card.currency, locale),
            style = MaterialTheme.typography.bodyLarge,
            color = SuperinTheme.colors.tint,
        )
        val left = BigDecimal(card.left)
        val over = left.signum() < 0
        Text(
            stringResource(
                if (over) R.string.expenses_card_income_over else R.string.expenses_card_income_left,
                formatMoney(left.abs().toPlainString(), card.currency, locale),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview(name = "Income card, light", showBackground = true)
@Composable
private fun IncomeChatCardLight() = IncomeChatCardPreview()

@Preview(name = "Income card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun IncomeChatCardDark() = IncomeChatCardPreview()

@Composable
private fun IncomeChatCardPreview() {
    val logged =
        IncomeCard("i1", "Lương", "20000000", "VND", LocalDate.of(2026, 10, 5), "17000000", IncomeEvent.Logged, null)
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            IncomeChatCard(logged, onOpen = {})
            IncomeChatCard(
                logged.copy(title = "Hoàn tiền", amount = "200000", left = "-250000", event = IncomeEvent.Updated),
                onOpen = {},
            )
        }
    }
}

@Preview(name = "Loan card, light", showBackground = true)
@Composable
private fun LoanChatCardLight() = LoanChatCardPreview()

@Preview(name = "Loan card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun LoanChatCardDark() = LoanChatCardPreview()

@Composable
private fun LoanChatCardPreview() {
    val due = LocalDate.of(2026, 10, 31)
    val added = LoanCard("l1", "Nam", LENT, "500000", "500000", "VND", due, LoanEvent.Added, null)
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            LoanChatCard(added, onOpen = {})
            // A repayment that leaves some to go, then one that settles it.
            LoanChatCard(added.copy(remaining = "300000", event = LoanEvent.Repaid), onOpen = {})
            LoanChatCard(
                added.copy(direction = BORROWED, person = "Lan", remaining = "0", event = LoanEvent.Repaid),
                onOpen = {},
            )
        }
    }
}

@Preview(name = "Goal card, light", showBackground = true)
@Composable
private fun GoalChatCardLight() = GoalChatCardPreview()

@Preview(name = "Goal card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun GoalChatCardDark() = GoalChatCardPreview()

@Composable
private fun GoalChatCardPreview() {
    val created = GoalCard("g1", "Laptop", null, "0", "20000000", "VND", null, GoalEvent.Created, null)
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            GoalChatCard(created, onOpen = {})
            GoalChatCard(
                created.copy(
                    name = "Tết",
                    emoji = TET_GLYPH,
                    progress = "3000000",
                    target = "10000000",
                    event = GoalEvent.Added,
                ),
                onOpen = {},
            )
        }
    }
}

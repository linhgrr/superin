package com.superin.apps.expenses

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppNotification
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.NotificationArg
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.DefaultChatCard
import java.io.Serializable
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** Expenses's hue (spec §1), one value for the AppEntry and its card so the two cannot drift apart. */
internal val EXPENSES_ACCENT = AppAccent.Sky

/** A net-worth card's own events (apps/expenses/service/tools.py `_net_worth_card`). */
internal val NET_WORTH_EVENTS = setOf("net_worth", "account_created", "balance_set", "account_updated")

/** A loan card's own events (apps/expenses/service/tools.py `_loan_card`). */
internal val LOAN_EVENTS = setOf("loan_added", "repaid", "loan_updated")

/** A goal card's own events (apps/expenses/service/tools.py `_goal_card`). */
internal val GOAL_EVENTS = setOf("goal_created", "goal_added", "goal_updated")

/**
 * What opens the Assets view (spec §4.5, plan 1 deviation 1, plan 2 deviation 4): [account] an account whose sheet
 * opens once it is in the loaded view, [loan] a loan's, [currency] the currency the view's first open asks for (a
 * card's or a push's). Public: the public [ExpensesRoute] takes it.
 */
data class AssetsTarget(
    val account: String?,
    val currency: String?,
    val loan: String? = null,
) : Serializable

/**
 * `view=assets`, an `account` or a `loan` param, a net-worth card's params, or a loan card's (whose loan is its
 * `loanId`); anything else opens Spending.
 */
internal fun assetsTargetOf(params: Map<String, String>): AssetsTarget? {
    val netWorthCard = params["event"] in NET_WORTH_EVENTS
    val loanCard = params["event"] in LOAN_EVENTS
    val loan = params["loan"]?.ifEmpty { null } ?: params["loanId"]?.ifEmpty { null }?.takeIf { loanCard }
    if (params["view"] != "assets" && params["account"].isNullOrEmpty() && !netWorthCard && loan == null) return null
    return AssetsTarget(
        account = params["account"]?.ifEmpty { null },
        currency = params["currency"]?.ifEmpty { null },
        loan = loan,
    )
}

/**
 * What opens the Funds view (spec §4.4): [goal] a goal whose sheet opens once it is in the loaded view. Public: the
 * public [ExpensesRoute] takes it.
 */
data class FundsTarget(val goal: String?) : Serializable

/** `view=funds`, a `goal` param, or a goal card's params (whose goal is its `goalId`); anything else opens nothing. */
internal fun fundsTargetOf(params: Map<String, String>): FundsTarget? {
    val goalCard = params["event"] in GOAL_EVENTS
    val goal = params["goal"]?.ifEmpty { null } ?: params["goalId"]?.ifEmpty { null }?.takeIf { goalCard }
    if (params["view"] != "funds" && goal == null) return null
    return FundsTarget(goal)
}

/**
 * What an income card opens (spec §5.2): Spending on [month], with [income]'s sheet once it is loaded. [day] is the
 * income's own, which corrects [month] once the start day has changed since the card (final review I1).
 */
internal data class IncomeTarget(
    val income: String,
    val month: YearMonth,
    val day: LocalDate,
)

/** An income card's params (either event: `incomeId` and `day`, parallel to an expense card's `expenseId` and `spentOn`), else null. */
internal fun incomeTargetOf(params: Map<String, String>): IncomeTarget? {
    if (params["event"] !in INCOME_EVENTS) return null
    val income = params["incomeId"]?.ifEmpty { null } ?: return null
    val day = params["day"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    return IncomeTarget(income, cardMonth(params, day), day)
}

/**
 * The due push (spec §6, plan 2 deviation 6), worded by direction and by due versus overdue against the device's
 * [today]: the server sends data only. A push missing what it needs is dropped. Its tap opens the loan's sheet.
 */
internal fun loanDueNotification(data: Map<String, String>, locale: Locale, today: LocalDate): AppNotification? {
    fun text(key: String) = data[key]?.takeIf { it.isNotBlank() }
    val loan = text("loanId") ?: return null
    val person = text("person") ?: return null
    val currency = text("currency") ?: return null
    val remaining = text("remaining")?.takeIf { it.toBigDecimalOrNull() != null } ?: return null
    val due = text("due")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    val lent = when (text("direction")) {
        LENT -> true
        BORROWED -> false
        else -> return null
    }
    val args = listOf(NotificationArg.Text(person), NotificationArg.Text(formatMoney(remaining, currency, locale)))
    val params = mapOf("view" to "assets", "loan" to loan, "currency" to currency)
    val days = overdueDays(due, today)
    if (days <= 0) {
        val body = if (lent) R.string.expenses_push_loan_due_lent else R.string.expenses_push_loan_due_borrowed
        return AppNotification(R.string.expenses_push_loan_due_title, body, bodyArgs = args, params = params)
    }
    val body = when {
        lent && days == 1L -> R.string.expenses_push_loan_overdue_lent_one
        lent -> R.string.expenses_push_loan_overdue_lent_other
        days == 1L -> R.string.expenses_push_loan_overdue_borrowed_one
        else -> R.string.expenses_push_loan_overdue_borrowed_other
    }
    return AppNotification(
        R.string.expenses_push_loan_overdue_title,
        body,
        bodyArgs = args + NotificationArg.Text(days.toString()),
        params = params,
    )
}

class ExpensesAppEntry : AppEntry {
    override val appId = "expenses"

    override val titleRes = R.string.expenses_title

    override val iconRes = R.drawable.expenses_ic_app

    override val descriptionRes = R.string.expenses_store_description

    override val accent = EXPENSES_ACCENT

    override val abilities = listOf(
        R.string.expenses_ability_log,
        R.string.expenses_ability_month,
        R.string.expenses_ability_edit,
    )

    override val prompts = listOf(
        AppPrompt(R.string.expenses_prompt_log),
        AppPrompt(R.string.expenses_prompt_food, sendNow = true),
    )

    override val dataUse = listOf(
        R.string.expenses_data_expenses,
        R.string.expenses_data_assets,
        R.string.expenses_data_push,
    )

    // One label per tool in service/tools.py; AppEntryConformanceTest checks the pair.
    override fun toolLabel(tool: String): Int? = when (tool) {
        "expenses.log" -> R.string.expenses_tool_log
        "expenses.list" -> R.string.expenses_tool_list
        "expenses.summary" -> R.string.expenses_tool_summary
        "expenses.update" -> R.string.expenses_tool_update
        "expenses.delete" -> R.string.expenses_tool_delete
        "expenses.categories" -> R.string.expenses_tool_categories
        "expenses.category_create" -> R.string.expenses_tool_category_create
        "expenses.category_update" -> R.string.expenses_tool_category_update
        "expenses.category_delete" -> R.string.expenses_tool_category_delete
        "expenses.budget" -> R.string.expenses_tool_budget
        "expenses.budget_set" -> R.string.expenses_tool_budget_set
        "expenses.budget_off" -> R.string.expenses_tool_budget_off
        "expenses.net_worth" -> R.string.expenses_tool_net_worth
        "expenses.accounts" -> R.string.expenses_tool_accounts
        "expenses.account_create" -> R.string.expenses_tool_account_create
        "expenses.account_update" -> R.string.expenses_tool_account_update
        "expenses.account_delete" -> R.string.expenses_tool_account_delete
        "expenses.balance_set" -> R.string.expenses_tool_balance_set
        "expenses.lend" -> R.string.expenses_tool_lend
        "expenses.repay" -> R.string.expenses_tool_repay
        "expenses.loans" -> R.string.expenses_tool_loans
        "expenses.loan_update" -> R.string.expenses_tool_loan_update
        "expenses.loan_delete" -> R.string.expenses_tool_loan_delete
        "expenses.fund_create" -> R.string.expenses_tool_goal_create
        "expenses.fund_add" -> R.string.expenses_tool_goal_add
        "expenses.fund_update" -> R.string.expenses_tool_goal_update
        "expenses.fund_delete" -> R.string.expenses_tool_goal_delete
        "expenses.funds" -> R.string.expenses_tool_goals
        // Before the rename: Activity rows and chat history still carry the goal names.
        "expenses.goal_create" -> R.string.expenses_tool_goal_create
        "expenses.goal_add" -> R.string.expenses_tool_goal_add
        "expenses.goal_update" -> R.string.expenses_tool_goal_update
        "expenses.goal_delete" -> R.string.expenses_tool_goal_delete
        "expenses.goals" -> R.string.expenses_tool_goals
        "expenses.income" -> R.string.expenses_tool_income
        "expenses.incomes" -> R.string.expenses_tool_incomes
        "expenses.income_update" -> R.string.expenses_tool_income_update
        "expenses.income_delete" -> R.string.expenses_tool_income_delete
        "expenses.month_start_set" -> R.string.expenses_tool_month_start_set
        else -> null
    }

    /**
     * Budget and loan pushes. The keys are `apps/expenses/service/triggers.py`'s data: the server sends numbers and
     * keys, never a sentence, and this words them in the device's language. An empty value is an absent
     * one; a push missing a number it needs is dropped rather than shown with a hole in it.
     */
    override fun notification(data: Map<String, String>, locale: Locale): AppNotification? {
        fun text(key: String) = data[key]?.takeIf { it.isNotBlank() }

        fun money(key: String): NotificationArg? {
            val amount = text(key)?.takeIf { it.toBigDecimalOrNull() != null } ?: return null
            val currency = text("currency") ?: return null
            return NotificationArg.Text(formatMoney(amount, currency, locale))
        }

        // A custom category is named by the user's own words, a default (or a vanished key) by a resource.
        fun label(key: String, name: String): NotificationArg? {
            text(name)?.let { return NotificationArg.Text(it) }
            val default = DefaultCategory.of(text(key) ?: return null) ?: DefaultCategory.Other
            return NotificationArg.Res(default.label)
        }

        fun warning(titleRes: Int, bodyRes: Int, vararg body: String): AppNotification? {
            val args = body.map { money(it) ?: return null }
            val category = label("category", "categoryName") ?: return null
            return AppNotification(titleRes, bodyRes, bodyArgs = args, titleArgs = listOf(category))
        }

        fun recap(): AppNotification? {
            val week = money("weekSpent") ?: return null
            val previous = money("previousWeekSpent") ?: return null
            val daily = money("dailyLeft")
            val near = label("nearCategory", "nearCategoryName")?.takeIf { text("nearCategory") != null }
            val percent = text("nearPercent")?.takeIf { it.toIntOrNull() != null }
            val (bodyRes, rest) = when {
                daily != null && near != null && percent != null ->
                    R.string.expenses_push_recap_body_near to listOf(daily, near, NotificationArg.Text(percent))
                daily != null -> R.string.expenses_push_recap_body_daily to listOf(daily)
                else -> R.string.expenses_push_recap_body to emptyList()
            }
            return AppNotification(
                R.string.expenses_push_recap_title,
                bodyRes,
                bodyArgs = listOf(week, previous) + rest,
            )
        }

        return when (data["type"]) {
            "expenses_budget_pace" -> warning(
                R.string.expenses_push_pace_title,
                R.string.expenses_push_pace_body,
                "projectedOver",
                "dailyLeft",
                "limit",
            )
            "expenses_budget_80" -> warning(
                R.string.expenses_push_80_title,
                R.string.expenses_push_80_body,
                "spent",
                "limit",
                "dailyLeft",
            )
            "expenses_budget_full" -> warning(
                R.string.expenses_push_full_title,
                R.string.expenses_push_full_body,
                "spent",
                "limit",
            )
            "expenses_weekly_recap" -> recap()
            "expenses_loan_due" -> loanDueNotification(data, locale, LocalDate.now())
            else -> null
        }
    }

    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val expense = expenseCardOf(card)
        val budget = if (expense == null) budgetCardOf(card) else null
        val netWorth = if (expense == null && budget == null) netWorthCardOf(card) else null
        val loan = if (expense == null && budget == null && netWorth == null) loanCardOf(card) else null
        val goal = if (expense == null && budget == null && netWorth == null && loan == null) goalCardOf(card) else null
        val income = if (listOf(expense, budget, netWorth, loan, goal).all { it == null }) incomeCardOf(card) else null
        when {
            expense != null -> ExpensesChatCardRoute(expense, platform, onOpen)
            budget != null -> BudgetChatCard(budget, LocalDate.now(), onOpen)
            netWorth != null -> NetWorthChatCard(netWorth, onOpen)
            loan != null -> LoanChatCard(loan, onOpen)
            goal != null -> GoalChatCard(goal, onOpen)
            income != null -> IncomeChatCard(income, onOpen)
            else -> DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `expenseId` and `spentOn` are Expenses' own keys, set by its chat card
        // (apps/expenses/service/tools.py `_card`); `openBudget` by its budget card (`_budget_card`);
        // `view`, `account`, `loan` and `goal` by its links and its due push, and a net-worth, a loan or a goal card's
        // own params open the Assets or the Funds view too; `incomeId` and `day` by its income card.
        // The platform never reads them.
        val income = incomeTargetOf(params)
        val spentOn = params["spentOn"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ExpensesRoute(
            viewModel { ExpensesViewModel(ExpensesApi(platform.http)) },
            viewModel { AssetsViewModel(ExpensesApi(platform.http)) },
            viewModel { FundsViewModel(ExpensesApi(platform.http)) },
            editExpenseId = params["expenseId"],
            editMonth = income?.month ?: spentOn?.let { cardMonth(params, it) },
            openBudget = params["openBudget"],
            openAssets = assetsTargetOf(params),
            openFunds = fundsTargetOf(params),
            editIncomeId = income?.income,
            editDay = income?.day ?: spentOn,
        )
    }
}

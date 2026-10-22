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
internal val NET_WORTH_EVENTS = setOf("net_worth", "account_created", "balance_set")

/**
 * What opens the Assets view (spec §4.5, plan 1 deviation 1): [account] an account whose sheet opens once it is in
 * the loaded view, [currency] the currency the view's first open asks for (a net-worth card's). Public: the
 * public [ExpensesRoute] takes it.
 */
data class AssetsTarget(val account: String?, val currency: String?) : Serializable

/** `view=assets`, an `account` param, or a net-worth card's params; anything else opens Spending. */
internal fun assetsTargetOf(params: Map<String, String>): AssetsTarget? {
    val card = params["event"] in NET_WORTH_EVENTS
    if (params["view"] != "assets" && params["account"].isNullOrEmpty() && !card) return null
    return AssetsTarget(account = params["account"]?.ifEmpty { null }, currency = params["currency"]?.ifEmpty { null })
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
        "expenses.account_create" -> R.string.expenses_tool_account_create
        "expenses.balance_set" -> R.string.expenses_tool_balance_set
        "expenses.lend" -> R.string.expenses_tool_lend
        "expenses.repay" -> R.string.expenses_tool_repay
        "expenses.loans" -> R.string.expenses_tool_loans
        else -> null
    }

    /**
     * Budget pushes. The keys are `apps/expenses/service/triggers.py`'s data: the server sends numbers and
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
            else -> null
        }
    }

    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val expense = expenseCardOf(card)
        val budget = if (expense == null) budgetCardOf(card) else null
        val netWorth = if (expense == null && budget == null) netWorthCardOf(card) else null
        when {
            expense != null -> ExpensesChatCardRoute(expense, platform, onOpen)
            budget != null -> BudgetChatCard(budget, LocalDate.now(), onOpen)
            netWorth != null -> NetWorthChatCard(netWorth, onOpen)
            else -> DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `expenseId` and `spentOn` are Expenses' own keys, set by its chat card
        // (apps/expenses/service/tools.py `_card`); `openBudget` by its budget card (`_budget_card`);
        // `view` and `account` by its links, and a net-worth card's own params open the Assets view too.
        // The platform never reads them.
        ExpensesRoute(
            viewModel { ExpensesViewModel(ExpensesApi(platform.http)) },
            viewModel { AssetsViewModel(ExpensesApi(platform.http)) },
            editExpenseId = params["expenseId"],
            editMonth = params["spentOn"]?.let { runCatching { YearMonth.from(LocalDate.parse(it)) }.getOrNull() },
            openBudget = params["openBudget"],
            openAssets = assetsTargetOf(params),
        )
    }
}

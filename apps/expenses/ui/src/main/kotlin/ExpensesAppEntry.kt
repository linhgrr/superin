package com.superin.apps.expenses

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.DefaultChatCard
import java.time.LocalDate
import java.time.YearMonth

/** Expenses's hue (spec §1), one value for the AppEntry and its card so the two cannot drift apart. */
internal val EXPENSES_ACCENT = AppAccent.Sky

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

    override val dataUse = listOf(R.string.expenses_data_expenses)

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
        else -> null
    }

    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val expense = expenseCardOf(card)
        val budget = if (expense == null) budgetCardOf(card) else null
        when {
            expense != null -> ExpensesChatCardRoute(expense, platform, onOpen)
            budget != null -> BudgetChatCard(budget, LocalDate.now(), onOpen)
            else -> DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `expenseId` and `spentOn` are Expenses' own keys, set by its chat card
        // (apps/expenses/service/tools.py `_card`); `openBudget` by its budget card (`_budget_card`).
        // The platform never reads them.
        ExpensesRoute(
            viewModel { ExpensesViewModel(ExpensesApi(platform.http)) },
            editExpenseId = params["expenseId"],
            editMonth = params["spentOn"]?.let { runCatching { YearMonth.from(LocalDate.parse(it)) }.getOrNull() },
            openBudget = params["openBudget"],
        )
    }
}

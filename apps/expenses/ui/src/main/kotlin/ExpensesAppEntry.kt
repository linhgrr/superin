package com.superin.apps.expenses

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.DefaultChatCard
import com.superin.platform.sdk.ui.LocalChromeInsets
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
        else -> null
    }

    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val expense = expenseCardOf(card)
        if (expense == null) {
            DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        } else {
            ExpensesChatCardRoute(expense, platform, onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `expenseId` and `spentOn` are Expenses' own keys, set by its chat card
        // (apps/expenses/service/tools.py `_card`); the platform never reads them.
        // F4 interim, deleted by Task 6 when Expenses draws the plugin frame: keeps this pre-frame body
        // below the shell's Back and Ask circles and its bottom content above the floating bar.
        Box(Modifier.windowInsetsPadding(LocalChromeInsets.current)) {
            ExpensesRoute(
                viewModel { ExpensesViewModel(ExpensesApi(platform.http)) },
                editExpenseId = params["expenseId"],
                editMonth = params["spentOn"]?.let { runCatching { YearMonth.from(LocalDate.parse(it)) }.getOrNull() },
            )
        }
    }
}

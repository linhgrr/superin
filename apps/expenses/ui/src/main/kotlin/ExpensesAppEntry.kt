package com.superin.apps.expenses

import androidx.compose.runtime.Composable
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext

class ExpensesAppEntry : AppEntry {
    override val appId = "expenses"

    override val titleRes = R.string.expenses_title

    override val iconRes = R.drawable.expenses_ic_app

    override val descriptionRes = R.string.expenses_store_description

    override val accent = AppAccent.Primary

    override val abilities = listOf(
        R.string.expenses_ability_list,
        R.string.expenses_ability_more,
    )

    override val prompts = listOf(
        AppPrompt(R.string.expenses_prompt_list, sendNow = true),
        AppPrompt(R.string.expenses_prompt_more),
    )

    override val dataUse = listOf(R.string.expenses_data_items)

    // One label per tool in service/tools.py; AppEntryConformanceTest checks the pair.
    override fun toolLabel(tool: String): Int? = when (tool) {
        "expenses.list" -> R.string.expenses_tool_list
        else -> null
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // Task 5 replaces this with ExpensesRoute.
    }
}

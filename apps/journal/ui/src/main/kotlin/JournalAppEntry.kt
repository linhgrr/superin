package com.superin.apps.journal

import androidx.compose.runtime.Composable
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext

class JournalAppEntry : AppEntry {
    override val appId = "journal"

    override val titleRes = R.string.journal_title

    override val iconRes = R.drawable.journal_ic_app

    override val descriptionRes = R.string.journal_store_description

    override val accent = AppAccent.Primary

    override val abilities = listOf(
        R.string.journal_ability_list,
        R.string.journal_ability_more,
    )

    override val prompts = listOf(
        AppPrompt(R.string.journal_prompt_list, sendNow = true),
        AppPrompt(R.string.journal_prompt_more),
    )

    override val dataUse = listOf(R.string.journal_data_items)

    // One label per tool in service/tools.py; AppEntryConformanceTest checks the pair.
    override fun toolLabel(tool: String): Int? = when (tool) {
        "journal.list" -> R.string.journal_tool_list
        else -> null
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // Task 4 replaces this with JournalRoute.
    }
}

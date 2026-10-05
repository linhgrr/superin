package com.superin.apps.habits

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext

class HabitsAppEntry : AppEntry {
    override val appId = "habits"

    override val titleRes = R.string.habits_title

    override val iconRes = R.drawable.habits_ic_app

    override val descriptionRes = R.string.habits_store_description

    override val accent = AppAccent.Primary

    override val abilities = listOf(
        R.string.habits_ability_list,
        R.string.habits_ability_more,
    )

    override val prompts = listOf(
        AppPrompt(R.string.habits_prompt_list, sendNow = true),
        AppPrompt(R.string.habits_prompt_more),
    )

    override val dataUse = listOf(R.string.habits_data_items)

    // One label per tool in service/tools.py; AppEntryConformanceTest checks the pair.
    override fun toolLabel(tool: String): Int? = when (tool) {
        "habits.list" -> R.string.habits_tool_list
        else -> null
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `habitId` is Habits' own key, set by its chat card (apps/habits/service/tools.py `_card`).
        HabitsRoute(viewModel { HabitsViewModel(HabitsApi(platform.http)) }, openHabitId = params["habitId"])
    }
}

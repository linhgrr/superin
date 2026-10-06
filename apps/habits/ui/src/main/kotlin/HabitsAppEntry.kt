package com.superin.apps.habits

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

/** Habits's hue (spec §1), one value for the AppEntry and its card so the two cannot drift apart. */
internal val HABITS_ACCENT = AppAccent.Orange

class HabitsAppEntry : AppEntry {
    override val appId = "habits"

    override val titleRes = R.string.habits_title

    override val iconRes = R.drawable.habits_ic_app

    override val descriptionRes = R.string.habits_store_description

    override val accent = HABITS_ACCENT

    override val abilities = listOf(
        R.string.habits_ability_check_in,
        R.string.habits_ability_streaks,
        R.string.habits_ability_create,
    )

    override val prompts = listOf(
        AppPrompt(R.string.habits_prompt_check_in, sendNow = true),
        AppPrompt(R.string.habits_prompt_start),
    )

    override val dataUse = listOf(R.string.habits_data_habits)

    // One label per tool in service/tools.py; AppEntryConformanceTest checks the pair.
    override fun toolLabel(tool: String): Int? = when (tool) {
        "habits.list" -> R.string.habits_tool_list
        "habits.create" -> R.string.habits_tool_create
        "habits.check_in" -> R.string.habits_tool_check_in
        "habits.undo_check_in" -> R.string.habits_tool_undo_check_in
        "habits.delete" -> R.string.habits_tool_delete
        else -> null
    }

    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val habit = habitCardOf(card)
        if (habit == null) {
            DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        } else {
            HabitsChatCardRoute(habit, platform, onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `habitId` is Habits' own key, set by its chat card (apps/habits/service/tools.py `_card`).
        // F4 interim, deleted by Task 7 when Habits draws the plugin frame: keeps this pre-frame body
        // below the shell's Back and Ask circles and its bottom content above the floating bar.
        Box(Modifier.windowInsetsPadding(LocalChromeInsets.current)) {
            HabitsRoute(viewModel { HabitsViewModel(HabitsApi(platform.http)) }, openHabitId = params["habitId"])
        }
    }
}

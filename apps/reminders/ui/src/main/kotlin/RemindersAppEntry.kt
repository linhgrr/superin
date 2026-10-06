package com.superin.apps.reminders

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppNotification
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.DefaultChatCard
import com.superin.platform.sdk.ui.LocalChromeInsets

/** Reminders's hue (spec §1), one value for the AppEntry and its card so the two cannot drift apart. */
internal val REMINDERS_ACCENT = AppAccent.Teal

class RemindersAppEntry : AppEntry {
    override val appId = "reminders"

    override val titleRes = R.string.reminders_title

    override val iconRes = R.drawable.reminders_ic_app

    override val descriptionRes = R.string.reminders_store_description

    override val accent = REMINDERS_ACCENT

    override val abilities = listOf(
        R.string.reminders_ability_once,
        R.string.reminders_ability_repeat,
        R.string.reminders_ability_manage,
    )

    override val prompts = listOf(
        AppPrompt(R.string.reminders_prompt_once),
        AppPrompt(R.string.reminders_prompt_repeat),
        AppPrompt(R.string.reminders_prompt_list, sendNow = true),
    )

    override val dataUse = listOf(R.string.reminders_data_items, R.string.reminders_data_push)

    override fun toolLabel(tool: String): Int? = when (tool) {
        "reminders.add" -> R.string.reminders_tool_add
        "reminders.list" -> R.string.reminders_tool_list
        "reminders.delete" -> R.string.reminders_tool_delete
        else -> null
    }

    override fun notification(data: Map<String, String>): AppNotification? {
        if (data["type"] != "reminder") return null
        // The user's own words, carried as data: the backend wrote no sentence here.
        val text = data["text"] ?: return null
        return AppNotification(
            titleRes = R.string.reminders_push_title,
            bodyRes = R.string.reminders_push_body,
            bodyArgs = listOf(text),
        )
    }

    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val reminder = reminderCardOf(card)
        if (reminder == null) {
            DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        } else {
            ReminderChatCardRoute(reminder, platform, onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `reminderId` is Reminders' own key, set by the reminders.add tool's card
        // (apps/reminders/service/tools.py): it opens that reminder's editor. The platform
        // never reads it.
        // The Route, not the Screen: the Screen is a pure function of state (see
        // RemindersScreen.kt), so it is the Route that owns the ViewModel. `viewModel { }`
        // scopes it to this plugin's NavBackStackEntry, which is right for a plugin --
        // the shell's own ViewModels are Activity-scoped for a navigation reason of
        // their own, see MainActivity.openTab.
        // F4 interim, deleted by Task 4 when Reminders draws the plugin frame: keeps this pre-frame body
        // below the shell's Back and Ask circles and its bottom content above the floating bar.
        Box(Modifier.windowInsetsPadding(LocalChromeInsets.current)) {
            RemindersRoute(
                viewModel { RemindersViewModel(RemindersApi(platform.http)) },
                editReminderId = params["reminderId"],
            )
        }
    }
}

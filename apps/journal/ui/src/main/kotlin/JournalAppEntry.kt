package com.superin.apps.journal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.DefaultChatCard
import com.superin.platform.sdk.ui.LocalChromeInsets
import java.time.LocalDate
import java.time.YearMonth

class JournalAppEntry : AppEntry {
    override val appId = "journal"

    override val titleRes = R.string.journal_title

    override val iconRes = R.drawable.journal_ic_app

    override val descriptionRes = R.string.journal_store_description

    override val accent = JOURNAL_ACCENT

    override val abilities = listOf(
        R.string.journal_ability_write,
        R.string.journal_ability_trend,
        R.string.journal_ability_edit,
    )

    override val prompts = listOf(
        AppPrompt(R.string.journal_prompt_write),
        AppPrompt(R.string.journal_prompt_month, sendNow = true),
    )

    override val dataUse = listOf(R.string.journal_data_entries)

    // One label per tool in service/tools.py; AppEntryConformanceTest checks the pair.
    override fun toolLabel(tool: String): Int? = when (tool) {
        "journal.write" -> R.string.journal_tool_write
        "journal.list" -> R.string.journal_tool_list
        "journal.update" -> R.string.journal_tool_update
        "journal.delete" -> R.string.journal_tool_delete
        else -> null
    }

    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val entry = entryCardOf(card)
        if (entry == null) {
            DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        } else {
            JournalChatCard(entry, LocalDate.now(), onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `entryId` and `day` are Journal's own keys, set by its chat card
        // (apps/journal/service/tools.py `_card`); the platform never reads them.
        // F4 interim, deleted by Task 8 when Journal draws the plugin frame: keeps this pre-frame body
        // below the shell's Back and Ask circles and its bottom content above the floating bar.
        Box(Modifier.windowInsetsPadding(LocalChromeInsets.current)) {
            JournalRoute(
                viewModel { JournalViewModel(JournalApi(platform.http)) },
                focusEntryId = params["entryId"],
                focusMonth = params["day"]?.let { runCatching { YearMonth.from(LocalDate.parse(it)) }.getOrNull() },
            )
        }
    }
}

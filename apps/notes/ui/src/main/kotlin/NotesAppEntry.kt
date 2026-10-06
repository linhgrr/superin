package com.superin.apps.notes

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

/** Notes's hue (spec §1), one value for the AppEntry and its card so the two cannot drift apart. */
internal val NOTES_ACCENT = AppAccent.Violet

class NotesAppEntry : AppEntry {
    override val appId = "notes"

    override val titleRes = R.string.notes_title

    override val iconRes = R.drawable.notes_ic_app

    override val descriptionRes = R.string.notes_store_description

    override val accent = NOTES_ACCENT

    override val abilities = listOf(R.string.notes_ability_save, R.string.notes_ability_find)

    override val prompts = listOf(
        AppPrompt(R.string.notes_prompt_save),
        AppPrompt(R.string.notes_prompt_find),
    )

    override val dataUse = listOf(R.string.notes_data_items)

    override fun toolLabel(tool: String): Int? = when (tool) {
        "notes.add" -> R.string.notes_tool_add
        "notes.search" -> R.string.notes_tool_search
        else -> null
    }

    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val note = chatNoteOf(card)
        if (note == null) {
            DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        } else {
            NoteChatCard(note, onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `noteId` is Notes' own key, set by the notes.add tool's card
        // (apps/notes/service/tools.py). The platform never reads it.
        //
        // Read straight into the Route rather than in a LaunchedEffect(params), which is
        // what AppEntry's KDoc asks of a plugin that acts on its params: this one only
        // carries the id on to a composable that tints and scrolls to that note, so
        // reading it on recomposition costs nothing -- the shell already `remember`s one
        // map instance per route (see PluginDestinations) so the value is stable.
        // F4 interim, deleted by Task 5 when Notes draws the plugin frame: keeps this pre-frame body
        // below the shell's Back and Ask circles and its bottom content above the floating bar.
        Box(Modifier.windowInsetsPadding(LocalChromeInsets.current)) {
            NotesRoute(
                viewModel { NotesViewModel(NotesApi(platform.http)) },
                noteId = params["noteId"],
            )
        }
    }
}

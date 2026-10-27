package com.superin.apps.notes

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
        "notes.list" -> R.string.notes_tool_list
        "notes.get" -> R.string.notes_tool_get
        "notes.update" -> R.string.notes_tool_update
        // A word swapped in the body is an update to the note: the same label says exactly that.
        "notes.replace" -> R.string.notes_tool_update
        "notes.delete" -> R.string.notes_tool_delete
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
        NotesRoute(
            viewModel { NotesViewModel(NotesApi(platform.http)) },
            noteId = params["noteId"],
        )
    }
}

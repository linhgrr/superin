package com.superin.apps.notes

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext

class NotesAppEntry : AppEntry {
    override val appId = "notes"

    override val titleRes = R.string.notes_title

    override val iconRes = R.drawable.notes_ic_app

    override val descriptionRes = R.string.notes_store_description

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

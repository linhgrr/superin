package com.superin.apps.notes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.StatusPill
import com.superin.platform.sdk.ui.StatusTone
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

// The server's bounds, mirrored so the user is told "too long" by a field that stops
// accepting characters rather than by a round trip that answers validation_error. Single
// source of truth is still apps/notes/service/models.py -- these are a copy on the far
// side of a network boundary, which is the one place a copy is unavoidable.
// NOTE_QUERY_MAX is the list route's `q` rather than a field of a note (it is declared in
// apps/notes/service/api.py), and lives here so all four bounds read as one set.
internal const val NOTE_TITLE_MAX = 200
internal const val NOTE_BODY_MAX = 20_000
internal const val NOTE_TAG_MAX = 40
internal const val NOTE_TAG_LIMIT = 20
internal const val NOTE_QUERY_MAX = 200

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val ScreenEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/** A row that comes and goes (the inline error, the tag pills) eases in and out with the app's motion. */
private val RowEnter = fadeIn(Motion.fast()) + expandVertically(Motion.medium(IntSize.VisibilityThreshold))
private val RowExit = fadeOut(Motion.fast()) + shrinkVertically(Motion.medium(IntSize.VisibilityThreshold))

/**
 * The tags a comma-separated field means.
 *
 * Truncating each tag at [NOTE_TAG_MAX] rather than dropping it, and cutting the list at
 * [NOTE_TAG_LIMIT] rather than refusing to save: the editor renders exactly this list back
 * as chips under the field, so what the user sees is what will be stored -- a dropped tag
 * would just vanish with no explanation. `distinct` after the truncation, because two tags
 * that differ only past the cap would be stored as one.
 */
internal fun parseTags(text: String): List<String> = text.split(',')
    .map { it.trim().take(NOTE_TAG_MAX) }
    .filter { it.isNotEmpty() }
    .distinct()
    .take(NOTE_TAG_LIMIT)

/**
 * The note editor: one sheet for creating and for editing.
 *
 * A sheet and not a destination, because `AppEntry.Content()` is a single composable with
 * no nav host of its own -- the platform owns every route string (see `AppEntry`'s KDoc),
 * so a plugin cannot push one. Its draft lives in [NotesScreen] rather than in the
 * ViewModel: which note is open and what has been typed into it are the screen's own
 * state, not the ViewModel's -- the call `ProfileScreen` makes for its delete-confirm
 * dialog, though it holds its dialog's state in a plain `remember` where a typed draft
 * needs `rememberSaveable`. That is also what lets [NotesViewModel.create] and friends
 * stay method references with an `onSuccess` continuation instead of the draft moving up
 * into the ViewModel.
 *
 * @param editing false while composing a new note -- the heading, and whether there is
 *   anything to delete.
 * @param dirty whether the fields differ from what the editor opened with, so a scrim tap,
 *   a swipe or back asks before discarding them (see [SuperinEditorSheet]). Cancel does not:
 *   that button is the user saying so. [NotesScreen] decides what counts.
 * @param error the failure standing over the list underneath, drawn here as well because
 *   the scrim hides the screen's own error row: a save that failed would otherwise report
 *   nothing at all. No retry action on it -- the Save button is the retry, which is exactly
 *   the case `SuperinInlineError`'s KDoc reserves a null `onRetry` for.
 * @param onDelete null while composing, since there is nothing stored to delete yet.
 *   Deliberately the only delete affordance in this plugin: a row-level one in a list a
 *   thumb is scrolling through is a mis-tap away from losing a note that has no undo, and
 *   inside the editor the user is already looking at what they are about to remove.
 */
@Composable
internal fun NotesEditorSheet(
    editing: Boolean,
    dirty: Boolean,
    title: String,
    body: String,
    tagText: String,
    error: UserMessage?,
    onTitleChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onTagTextChange: (String) -> Unit,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
        // No horizontal padding of its own: the inset group pads the screen margin itself.
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                // Kept: the sheet is its own window, outside the accessory's union rule (spec §2).
                .imePadding()
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            // Actions at the top, not under the fields: the body field is deliberately
            // tall, so a bottom-anchored Save is the one control a long note pushes out
            // of reach. Delete stays at the far end for the opposite reason.
            Row(ScreenEdge, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.notes_action_cancel)) }
                Text(
                    stringResource(if (editing) R.string.notes_editor_edit else R.string.notes_action_new),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm),
                )
                Button(
                    onClick = onSave,
                    // A title is the one required field (1..200 server-side), and it is
                    // also the line the list is scanned by, so an untitled note would be
                    // an unfindable one.
                    enabled = title.isNotBlank(),
                    shape = PillShape,
                ) { Text(stringResource(R.string.notes_action_save)) }
            }

            AnimatedVisibility(error != null, enter = RowEnter, exit = RowExit) {
                error?.let { SuperinInlineError(it, ScreenEdge) }
            }

            // Fields inside one inset group with no outline (spec §4 editor sheets).
            InsetGroup {
                TextField(
                    value = title,
                    onValueChange = { if (it.length <= NOTE_TITLE_MAX) onTitleChange(it) },
                    label = { Text(stringResource(R.string.notes_field_title)) },
                    singleLine = true,
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                InsetSeparator()
                TextField(
                    value = body,
                    onValueChange = { if (it.length <= NOTE_BODY_MAX) onBodyChange(it) },
                    label = { Text(stringResource(R.string.notes_field_body)) },
                    // minLines rather than a height: the field is the tallest thing here by
                    // design, and a dp would be a layout constant where the design system has
                    // none to offer.
                    minLines = 6,
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                InsetSeparator()
                TextField(
                    value = tagText,
                    onValueChange = onTagTextChange,
                    label = { Text(stringResource(R.string.notes_field_tags)) },
                    supportingText = { Text(stringResource(R.string.notes_field_tags_help)) },
                    singleLine = true,
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // The parse, rendered back. A comma-separated field is guessing until the user
            // can see where this plugin put the boundaries -- and it is also where the two
            // caps in parseTags become visible instead of silent.
            val tags = parseTags(tagText)
            AnimatedVisibility(tags.isNotEmpty(), enter = RowEnter, exit = RowExit) {
                Row(ScreenEdge, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    tags.forEach { NoteTagPill(it) }
                }
            }

            onDelete?.let { delete ->
                TextButton(
                    onClick = delete,
                    modifier = ScreenEdge.padding(top = Spacing.base),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_delete),
                        // Null, not a description: the label beside it says the same word,
                        // and the button merges both into one announcement.
                        contentDescription = null,
                    )
                    Text(stringResource(R.string.notes_action_delete), Modifier.padding(start = Spacing.sm))
                }
            }
        }
    }
}

/**
 * A tag, as the design's pill. Shared by the cards and the editor so a tag looks like the
 * same thing in both places.
 *
 * Neutral (grayFill + label, AA in both schemes) rather than Positive: a highlighted note's card
 * is tinted tint-soft, so a tint-soft pill would disappear on exactly that card.
 */
@Composable
internal fun NoteTagPill(tag: String, modifier: Modifier = Modifier) {
    // StatusPill already shortens a long tag to one line, so three of them can share a card's row.
    StatusPill(tag, StatusTone.Neutral, modifier)
}

@Preview(name = "Notes editor, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesEditorPreviewLight() = NotesEditorPreview(darkTheme = false)

@Preview(name = "Notes editor, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesEditorPreviewDark() = NotesEditorPreview(darkTheme = true)

/**
 * The branch a device only reaches on a failed save: the message inside the sheet, where
 * the screen's own error row is behind the scrim, with the draft still in the fields.
 */
@Preview(name = "Notes editor, save failed", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesEditorPreviewFailing() = NotesEditorPreview(
    darkTheme = false,
    error = UserMessage(R.string.notes_note_not_found),
)

/**
 * A new note: no heading for an existing one and no delete, which is the whole difference
 * between the two modes and not visible in any preview above.
 */
@Preview(name = "Notes editor, new note", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesEditorPreviewNew() = NotesEditorPreview(darkTheme = false, editing = false)

@Composable
private fun NotesEditorPreview(darkTheme: Boolean, editing: Boolean = true, error: UserMessage? = null) {
    SuperinTheme(darkTheme = darkTheme) {
        NotesEditorSheet(
            editing = editing,
            dirty = false,
            title = if (editing) "Standup notes" else "",
            body = if (editing) "Ship the notes plugin. Ask about the tags endpoint." else "",
            tagText = if (editing) "work, standup" else "",
            error = error,
            onTitleChange = {},
            onBodyChange = {},
            onTagTextChange = {},
            onSave = {},
            onDelete = if (editing) ({ }) else null,
            onDismiss = {},
        )
    }
}

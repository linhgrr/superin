package com.superin.apps.habits

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntSize
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing

/** The server's bound on a name (apps/habits/service/models.py `HabitName`). */
internal const val HABIT_NAME_MAX = 80

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val ScreenEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/** A row that comes and goes (the inline error) eases in and out with the app's motion. */
private val RowEnter = fadeIn(Motion.fast()) + expandVertically(Motion.medium(IntSize.VisibilityThreshold))
private val RowExit = fadeOut(Motion.fast()) + shrinkVertically(Motion.medium(IntSize.VisibilityThreshold))

/**
 * One sheet for naming a new habit and renaming one, in NotesEditorSheet's shape: the name lives in
 * [HabitsScreen], which decides what Save calls.
 *
 * @param error the failure standing over the list, drawn here because the scrim hides the screen's
 *   own snackbar. [HabitsScreen] passes it only once Save was tried.
 */
@Composable
internal fun HabitNameEditor(
    editing: Boolean,
    name: String,
    dirty: Boolean,
    error: UserMessage?,
    onNameChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val canSave = name.isNotBlank()
    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
        // No horizontal padding of its own: the inset group pads the screen margin itself.
        Column(
            Modifier
                .fillMaxWidth()
                // Kept: the sheet is its own window, outside the accessory's union rule (spec §2).
                .imePadding()
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(if (editing) R.string.habits_editor_rename else R.string.habits_editor_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = ScreenEdge.semantics { heading() },
            )
            // The field inside an inset group with no outline (spec §4 editor sheets).
            InsetGroup {
                TextField(
                    value = name,
                    onValueChange = { onNameChange(it.take(HABIT_NAME_MAX)) },
                    label = { Text(stringResource(R.string.habits_field_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (canSave) onSave() }),
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            AnimatedVisibility(error != null, enter = RowEnter, exit = RowExit) {
                error?.let { SuperinInlineError(it, ScreenEdge) }
            }
            Row(ScreenEdge.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = onSave, enabled = canSave, shape = PillShape) {
                    Text(stringResource(R.string.habits_save))
                }
            }
        }
    }
}

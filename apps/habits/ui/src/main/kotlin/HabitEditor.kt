package com.superin.apps.habits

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
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing

/** The server's bound on a name (apps/habits/service/models.py `HabitName`). */
internal const val HABIT_NAME_MAX = 80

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
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = Spacing.screenMargin)
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(if (editing) R.string.habits_editor_rename else R.string.habits_editor_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            OutlinedTextField(
                value = name,
                onValueChange = { onNameChange(it.take(HABIT_NAME_MAX)) },
                label = { Text(stringResource(R.string.habits_field_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { if (canSave) onSave() }),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { SuperinInlineError(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = onSave, enabled = canSave, shape = PillShape) {
                    Text(stringResource(R.string.habits_save))
                }
            }
        }
    }
}

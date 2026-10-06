package com.superin.apps.journal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.superin.apps.journal.generated.EntryIn
import com.superin.apps.journal.generated.EntryOut
import com.superin.apps.journal.generated.EntryUpdate
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleSegmentedControl
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The server's bound (apps/journal/service/models.py `EntryText`), in characters as Python counts them. */
private const val MAX_TEXT = 5000

/** The text field's height before it grows: room for a few lines of a day. */
private const val TEXT_MIN_LINES = 4

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val ScreenEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/** A row that comes and goes (the inline error) eases in and out with the app's motion. */
private val RowEnter = fadeIn(Motion.fast()) + expandVertically(Motion.medium(IntSize.VisibilityThreshold))
private val RowExit = fadeOut(Motion.fast()) + shrinkVertically(Motion.medium(IntSize.VisibilityThreshold))

/**
 * What the editor's fields hold, as typed. [Serializable] so [JournalScreen] keeps it across a
 * rotation with a plain `rememberSaveable`: a String, an enum and a LocalDate.
 */
internal data class EntryDraft(
    val text: String,
    val mood: Mood,
    val day: LocalDate,
) : Serializable {
    // Code points, not chars: Python counts an emoji once, where Kotlin's length counts it twice.
    val isValid: Boolean
        get() = text.trim().let { it.codePointCount(0, it.length) } in 1..MAX_TEXT

    /** Outer whitespace trimmed, as the server trims it; every character inside goes as typed. */
    fun toInput(): EntryIn = EntryIn(
        text = text.trim(),
        mood = EntryIn.Mood.entries.first { it.value == mood.wire },
        day = day.toString(),
    )

    /** Every field, so an edit is one PATCH; the server only sets what it is given. */
    fun toUpdate(): EntryUpdate = EntryUpdate(
        text = text.trim(),
        mood = EntryUpdate.Mood.entries.first { it.value == mood.wire },
        day = day.toString(),
    )

    companion object {
        fun of(entry: EntryOut) = EntryDraft(entry.text, Mood.of(entry), LocalDate.parse(entry.day))

        /** A manual entry starts on today and Okay (spec §5.4), so a mood is always picked. */
        fun blank(today: LocalDate) = EntryDraft("", Mood.Okay, today)
    }
}

/**
 * The entry editor, one sheet for writing and editing, in ExpenseEditorSheet's shape: the draft
 * lives in [JournalScreen], which decides what Save and Delete call.
 *
 * @param today the latest date the picker offers: a journal entry is about a day that has come.
 * @param error the failure standing over the list, drawn here because the scrim hides the
 *   screen's own snackbar. [JournalScreen] passes it only once Save or Delete was tried.
 * @param onDelete null for a new entry, which has nothing stored to delete.
 */
@Composable
internal fun EntryEditorSheet(
    editing: Boolean,
    draft: EntryDraft,
    onDraft: (EntryDraft) -> Unit,
    dirty: Boolean,
    today: LocalDate,
    error: UserMessage?,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var picking by rememberSaveable { mutableStateOf(false) }

    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
        // No horizontal padding of its own: the inset groups pad the screen margin themselves.
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                // Kept: the sheet is its own window, outside the accessory's union rule (spec §2).
                .imePadding()
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(if (editing) R.string.journal_editor_edit else R.string.journal_editor_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = ScreenEdge.semantics { heading() },
            )

            // The field inside an inset group with no outline (spec §4 editor sheets).
            InsetGroup {
                TextField(
                    value = draft.text,
                    onValueChange = { onDraft(draft.copy(text = it)) },
                    label = { Text(stringResource(R.string.journal_field_text)) },
                    minLines = TEXT_MIN_LINES,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text(
                stringResource(R.string.journal_field_mood),
                style = MaterialTheme.typography.labelLarge,
                modifier = ScreenEdge,
            )
            // Five equal segments on one row in both languages. Five icon chips need about 84 dp
            // each against the 62 dp a 360 dp phone leaves them, so "Bad" / "Tệ" wrapped alone.
            // ponytail: the mood glyphs leave the picker; the list's mood headings still carry them.
            // Upgrade path: a stacked glyph+label segment variant if a second caller wants glyphs.
            CapsuleSegmentedControl(
                options = Mood.entries.map { stringResource(it.label) },
                selectedIndex = draft.mood.ordinal,
                onSelect = { onDraft(draft.copy(mood = Mood.entries[it])) },
                modifier = ScreenEdge,
            )

            InsetGroup {
                Row(
                    Modifier
                        .fillMaxWidth()
                        // Role.Button: not one by shape, but it opens a picker like one.
                        .clickable(role = Role.Button) { picking = true }
                        // Inside the clickable, so the whole 48dp it reserves is the touch target.
                        .minimumInteractiveComponentSize()
                        .padding(horizontal = Spacing.base, vertical = Spacing.sm),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.journal_field_date), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        draft.day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            AnimatedVisibility(error != null, enter = RowEnter, exit = RowExit) {
                error?.let { SuperinInlineError(it, ScreenEdge) }
            }

            Row(ScreenEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                onDelete?.let { delete ->
                    TextButton(
                        onClick = delete,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.journal_delete)) }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = onSave, enabled = draft.isValid, shape = PillShape) {
                    Text(stringResource(R.string.journal_save))
                }
            }
        }
    }

    if (picking) {
        EntryDatePickerDialog(
            initial = draft.day,
            today = today,
            onDismiss = { picking = false },
            onPick = {
                onDraft(draft.copy(day = it))
                picking = false
            },
        )
    }
}

/** No date after [today] (spec §5.4), the bound the tools enforce with future_date; UTC midnights, as the picker. */
@OptIn(ExperimentalMaterial3Api::class)
internal fun notAfter(today: LocalDate): SelectableDates = object : SelectableDates {
    private val todayMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= todayMillis

    override fun isSelectableYear(year: Int) = year <= today.year
}

/** The DatePicker speaks UTC midnights, so the LocalDate goes through UTC both ways. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryDatePickerDialog(
    initial: LocalDate,
    today: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        // No future dates (spec §5.4), the same bound the tools enforce with future_date.
        selectableDates = notAfter(today),
    )
    // Confirm reuses Save, as ExpenseEditor's picker does; back or a tap outside cancels.
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let {
                        onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                },
                enabled = state.selectedDateMillis != null,
            ) { Text(stringResource(R.string.journal_save)) }
        },
    ) { DatePicker(state = state) }
}

@Preview(name = "Entry editor, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun EntryEditorPreviewLight() = EntryEditorPreview(darkTheme = false)

@Preview(name = "Entry editor, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun EntryEditorPreviewDark() = EntryEditorPreview(darkTheme = true)

/** A save that failed: the message inside the sheet, with the draft still in the fields. */
@Preview(name = "Entry editor, save failed", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun EntryEditorPreviewFailing() =
    EntryEditorPreview(darkTheme = false, error = UserMessage(R.string.journal_not_found))

@Composable
private fun EntryEditorPreview(darkTheme: Boolean, error: UserMessage? = null) {
    SuperinTheme(darkTheme = darkTheme) {
        EntryEditorSheet(
            editing = true,
            draft = EntryDraft(
                "Great day — finished the project and went for a run.",
                Mood.Great,
                LocalDate.of(2026, 10, 5),
            ),
            onDraft = {},
            dirty = false,
            today = LocalDate.of(2026, 10, 5),
            error = error,
            onSave = {},
            onDelete = {},
            onDismiss = {},
        )
    }
}

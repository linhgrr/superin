package com.superin.apps.reminders

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

// The backend 422s outside these bounds (apps/reminders/service/models.py); disabling the
// stepper's own − / + at them is the controller's call for Task 8, so a user hits a clamped
// control rather than a round trip that answers validation_error.
private const val MIN_INTERVAL = 1
private const val MAX_INTERVAL = 99
private const val MIN_MONTH_DAY = 1
private const val MAX_MONTH_DAY = 31

/**
 * The reminder editor: one sheet for creating and for editing, in the shape
 * NotesEditorSheet uses -- a full-height `ModalBottomSheet` rather than a `Dialog`, because
 * `AppEntry.Content()` is a single composable with no nav host of its own (see its KDoc).
 *
 * Its draft lives here, not in [RemindersScreen] and not in the ViewModel: every keystroke
 * and every picker choice stays local until Save, so a cancelled edit never reaches the
 * caller at all. [RepeatKind.ONCE] and [DraftProblem] are `com.superin.apps.reminders`
 * types, resolved without an import -- same package as [ReminderDraft].
 *
 * @param initial the draft to seed with -- a fresh [ReminderDraft.new] for a new reminder,
 *   or [ReminderDraft.from] an existing one. [RemindersScreen] decides which.
 * @param isNew only the heading; Save and Cancel behave identically either way, and which
 *   mutation to call on save is [RemindersScreen]'s choice, not this sheet's.
 * @param error the failure standing over the list underneath, drawn here too because the
 *   scrim hides the screen's own error row -- a save that failed would otherwise report
 *   nothing at all. The same call NotesEditorSheet makes for the identical reason.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderEditor(
    initial: ReminderDraft,
    isNew: Boolean,
    error: UserMessage? = null,
    onDismiss: () -> Unit,
    onSave: (ReminderDraft) -> Unit,
) {
    // Saved, so a rotation mid-edit keeps what was typed. Keyed on `initial` only within one
    // composition: a restored draft is kept even if the recomputed seed differs.
    var draft by rememberSaveable(initial, stateSaver = DraftSaver) { mutableStateOf(initial) }
    // One zone for this sheet, matching the one RemindersScreen resolves for toInput(): both
    // are ZoneId.systemDefault() on the same device, so problem() and the eventual toInput()
    // never disagree about which zone "now" is in.
    val zone = remember { ZoneId.systemDefault() }
    // Not `remember`: a freshly-picked ONCE date/time must be checked against the actual
    // current time on every recomposition, not the instant this sheet first opened.
    val now = ZonedDateTime.now(zone)
    val locale = LocalConfiguration.current.locales[0]
    val problem = draft.problem(now)

    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var showTimePicker by rememberSaveable { mutableStateOf(false) }

    // An implicit dismissal (scrim tap, swipe down, system back) of an edited draft asks
    // first. Cancel does not: that button is the user saying so.
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val dirty by rememberUpdatedState(draft != initial)
    val sheetState = rememberModalBottomSheetState(
        // Straight to full height: this editor has more fields than fit a half-height
        // sheet, which would open with most of them off-screen.
        skipPartiallyExpanded = true,
        // The scrim tap and the swipe both ask this before hiding. Remembered once: the
        // sheet's saved state is keyed on this lambda, so a fresh one per recomposition would
        // rebuild the sheet -- hence `dirty` read through rememberUpdatedState, not captured.
        confirmValueChange = remember {
            { value: SheetValue ->
                val veto = value == SheetValue.Hidden && dirty
                if (veto) confirmDiscard = true
                !veto
            }
        },
    )

    ModalBottomSheet(
        // Checked again because M3 1.4.0 calls this unconditionally after a hide() the veto
        // above stopped: from its own back callback, and from the dialog window's
        // touch-outside path, which neither the veto nor the BackHandler below sees.
        onDismissRequest = { if (dirty) confirmDiscard = true else onDismiss() },
        sheetState = sheetState,
    ) {
        // While dirty, back is ours, not M3's: its predictive-back callback shrinks the sheet
        // as the gesture runs and never restores it after a vetoed hide. Composed inside the
        // sheet, so it lands on the sheet dialog's own dispatcher, after M3's callback, and
        // wins. `shouldDismissOnBackPress` cannot do this: M3 1.4.0 reads it once, when the
        // dialog is built. A clean draft keeps M3's animated predictive dismissal.
        BackHandler(enabled = dirty) { confirmDiscard = true }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = Spacing.screenMargin)
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.reminders_cancel)) }
                Text(
                    stringResource(if (isNew) R.string.reminders_add else R.string.reminders_edit),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm),
                )
                Button(
                    onClick = { onSave(draft) },
                    enabled = problem == null,
                    shape = PillShape,
                ) { Text(stringResource(R.string.reminders_save)) }
            }

            error?.let { SuperinInlineError(it) }
            // EMPTY_TEXT is hidden: a pristine, just-opened form has blank text by
            // construction, and greeting the user with "Write 1-200 characters" before
            // they have touched anything reads as a rejection of nothing. Save stays
            // disabled either way -- `enabled` above uses the full `problem`, not this
            // filtered one. TEXT_TOO_LONG still shows: that one only appears once the
            // user has actually typed past the limit.
            problem?.takeIf { it != DraftProblem.EMPTY_TEXT }?.let { SuperinInlineError(UserMessage(errorRes(it))) }

            OutlinedTextField(
                value = draft.text,
                onValueChange = { draft = draft.copy(text = it) },
                label = { Text(stringResource(R.string.reminders_field_text)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            RepeatKindRow(selected = draft.kind, onSelect = { draft = draft.copy(kind = it) })

            if (draft.kind != RepeatKind.ONCE) {
                IntervalStepper(
                    kind = draft.kind,
                    interval = draft.interval,
                    onChange = { draft = draft.copy(interval = it) },
                )
            }

            if (draft.kind == RepeatKind.WEEK) {
                WeekdayRow(
                    selected = draft.weekdays,
                    locale = locale,
                    onToggle = { day -> draft = draft.copy(weekdays = draft.weekdays.toggled(day)) },
                )
            }

            if (draft.kind == RepeatKind.MONTH) {
                Text(stringResource(R.string.reminders_field_month_day), style = MaterialTheme.typography.labelLarge)
                StepperRow(
                    label = draft.monthDay.toString(),
                    canDecrease = draft.monthDay > MIN_MONTH_DAY,
                    canIncrease = draft.monthDay < MAX_MONTH_DAY,
                    onDecrease = { draft = draft.copy(monthDay = draft.monthDay - 1) },
                    onIncrease = { draft = draft.copy(monthDay = draft.monthDay + 1) },
                )
            }

            EditorFieldRow(
                label = stringResource(
                    if (draft.kind == RepeatKind.ONCE) {
                        R.string.reminders_field_date
                    } else {
                        R.string.reminders_field_start
                    },
                ),
                value = formattedDate(draft.date, locale),
                onClick = { showDatePicker = true },
            )
            EditorFieldRow(
                label = stringResource(R.string.reminders_field_time),
                value = formattedTime(draft.time, locale),
                onClick = { showTimePicker = true },
            )
        }
    }

    if (showDatePicker) {
        ReminderDatePickerDialog(
            initial = draft.date,
            onDismiss = { showDatePicker = false },
            onPick = {
                draft = draft.copy(date = it)
                showDatePicker = false
            },
        )
    }
    if (showTimePicker) {
        ReminderTimePickerDialog(
            initial = draft.time,
            onDismiss = { showTimePicker = false },
            onPick = {
                draft = draft.copy(time = it)
                showTimePicker = false
            },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            // Back or a tap outside this dialog reads as Keep editing, not as Discard.
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.reminders_discard_title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscard = false
                        onDismiss()
                    },
                ) { Text(stringResource(R.string.reminders_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text(stringResource(R.string.reminders_keep_editing))
                }
            },
        )
    }
}

/** [ReminderDraft] as primitives. Here rather than on the draft, which stays Compose-free. */
private val DraftSaver = listSaver<ReminderDraft, Any>(
    save = {
        listOf(
            it.text,
            it.kind.name,
            it.interval,
            it.weekdays.toIntArray(),
            it.monthDay,
            it.date.toString(),
            it.time.toString(),
        )
    },
    restore = {
        ReminderDraft(
            text = it[0] as String,
            kind = RepeatKind.valueOf(it[1] as String),
            interval = it[2] as Int,
            weekdays = (it[3] as IntArray).toSet(),
            monthDay = it[4] as Int,
            date = LocalDate.parse(it[5] as String),
            time = LocalTime.parse(it[6] as String),
        )
    },
)

private fun errorRes(problem: DraftProblem): Int = when (problem) {
    // "The text problems" per the brief: blank and over-length both read as one message,
    // since the field itself is where the difference is visible.
    DraftProblem.EMPTY_TEXT, DraftProblem.TEXT_TOO_LONG -> R.string.reminders_error_text
    DraftProblem.IN_PAST -> R.string.reminders_error_past
    DraftProblem.NO_WEEKDAYS -> R.string.reminders_error_weekdays
}

private fun formattedDate(date: LocalDate, locale: Locale): String =
    date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))

private fun formattedTime(time: LocalTime, locale: Locale): String =
    time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))

private fun Set<Int>.toggled(value: Int): Set<Int> = if (value in this) this - value else this + value

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepeatKindRow(selected: RepeatKind, onSelect: (RepeatKind) -> Unit) {
    val kinds = RepeatKind.entries
    val labels = mapOf(
        RepeatKind.ONCE to stringResource(R.string.reminders_repeat_once),
        RepeatKind.DAY to stringResource(R.string.reminders_repeat_day),
        RepeatKind.WEEK to stringResource(R.string.reminders_repeat_week),
        RepeatKind.MONTH to stringResource(R.string.reminders_repeat_month),
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        kinds.forEachIndexed { index, kind ->
            SegmentedButton(
                selected = selected == kind,
                onClick = { onSelect(kind) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = kinds.size),
                // No checkmark: on a phone it takes ~26dp of a ~66dp slot, enough to wrap a
                // label, and the selected container colour already marks the choice.
                icon = {},
                label = { Text(labels.getValue(kind), maxLines = 1) },
            )
        }
    }
}

@Composable
private fun IntervalStepper(kind: RepeatKind, interval: Int, onChange: (Int) -> Unit) {
    val label = when (kind) {
        RepeatKind.DAY -> stringResource(R.string.reminders_interval_days, interval)
        RepeatKind.WEEK -> stringResource(R.string.reminders_interval_weeks, interval)
        RepeatKind.MONTH -> stringResource(R.string.reminders_interval_months, interval)
        // Never rendered: the caller only shows this stepper for a repeating kind.
        RepeatKind.ONCE -> ""
    }
    StepperRow(
        label = label,
        canDecrease = interval > MIN_INTERVAL,
        canIncrease = interval < MAX_INTERVAL,
        onDecrease = { onChange(interval - 1) },
        onIncrease = { onChange(interval + 1) },
    )
}

/**
 * A `− value +` row, shared by the interval and the day-of-month fields. Each [Icon]'s
 * contentDescription is its button's accessible label: IconButton merges it in.
 */
@Composable
private fun StepperRow(
    label: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onDecrease, enabled = canDecrease) {
            Icon(
                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_remove),
                contentDescription = stringResource(R.string.reminders_decrease),
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onIncrease, enabled = canIncrease) {
            Icon(
                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_add),
                contentDescription = stringResource(R.string.reminders_increase),
            )
        }
    }
}

@Composable
private fun WeekdayRow(selected: Set<Int>, locale: Locale, onToggle: (Int) -> Unit) {
    // Wrapping, not scrolling: a scrolled row hid the weekend chips off-screen on a phone.
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        // 0 = Monday .. 6 = Sunday, the server's own numbering (see ReminderDraft's KDoc);
        // DayOfWeek.of(1) is Monday, so the same +1 offset ReminderSummary.kt uses.
        for (day in 0..6) {
            val label = DayOfWeek.of(day + 1).getDisplayName(TextStyle.SHORT, locale)
            FilterChip(
                selected = day in selected,
                onClick = { onToggle(day) },
                label = { Text(label) },
                modifier = Modifier.minimumInteractiveComponentSize(),
            )
        }
    }
}

@Composable
private fun EditorFieldRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            // Role.Button: this row is not one by shape, but it opens a picker like one.
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = Spacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
    }
}

/** The date row's picker. Confirm/dismiss reuse Save/Cancel: this sheet has no button
 *  strings of its own to spare beyond the ones the brief already lists. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderDatePickerDialog(initial: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = state.selectedDateMillis
                    if (millis != null) onPick(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                },
                enabled = state.selectedDateMillis != null,
            ) { Text(stringResource(R.string.reminders_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.reminders_cancel)) } },
    ) { DatePicker(state = state) }
}

/** The time row's picker, the same AlertDialog + TimePicker shape as Todo's
 *  DeadlinePickerDialog (`apps/todo/ui/src/main/kotlin/TodoScreen.kt`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderTimePickerDialog(initial: LocalTime, onDismiss: () -> Unit, onPick: (LocalTime) -> Unit) {
    val context = LocalContext.current
    val state = rememberTimePickerState(
        initialHour = initial.hour,
        initialMinute = initial.minute,
        is24Hour = DateFormat.is24HourFormat(context),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { TimePicker(state = state) },
        confirmButton = {
            TextButton(onClick = { onPick(LocalTime.of(state.hour, state.minute)) }) {
                Text(stringResource(R.string.reminders_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.reminders_cancel)) } },
    )
}

@Preview(name = "Reminder editor, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ReminderEditorPreviewLight() = ReminderEditorPreview(darkTheme = false)

@Preview(name = "Reminder editor, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ReminderEditorPreviewDark() = ReminderEditorPreview(darkTheme = true)

/** The branch the other two previews cannot show: the weekday chips and the interval stepper. */
@Preview(name = "Reminder editor, weekly", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ReminderEditorPreviewWeekly() = ReminderEditorPreview(darkTheme = false, kind = RepeatKind.WEEK)

@Composable
private fun ReminderEditorPreview(darkTheme: Boolean, kind: RepeatKind = RepeatKind.DAY) {
    SuperinTheme(darkTheme = darkTheme) {
        ReminderEditor(
            initial = ReminderDraft(
                text = "Stretch",
                kind = kind,
                weekdays = setOf(0, 2, 4),
                date = LocalDate.of(2026, 9, 24),
                time = LocalTime.of(7, 0),
            ),
            isNew = false,
            onDismiss = {},
            onSave = {},
        )
    }
}

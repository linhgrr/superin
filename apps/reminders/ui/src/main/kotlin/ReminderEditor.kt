package com.superin.apps.reminders

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.CapsuleSegmentedControl
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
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

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val ScreenEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/** A text that changes in place cross-fades, and its line's height eases to the new text's. */
private fun AnimatedContentTransitionScope<*>.textSwap(): ContentTransform =
    fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
        SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }

/**
 * The reminder editor: one sheet for creating and for editing, in the shape
 * NotesEditorSheet uses -- a full-height [SuperinEditorSheet] rather than a `Dialog`, because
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
    var showEndPicker by rememberSaveable { mutableStateOf(false) }
    var showTimePicker by rememberSaveable { mutableStateOf(false) }

    // An implicit dismissal (scrim tap, swipe down, system back) of an edited draft asks
    // first; SuperinEditorSheet owns how. Cancel does not: that button is the user saying so.
    SuperinEditorSheet(dirty = draft != initial, onDismiss = onDismiss) {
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
            // No spacedBy here: the rows below bring their own gap, so the gap opens and closes
            // with them instead of hopping at either end of the animation.
            Column(Modifier.fillMaxWidth()) {
                Row(ScreenEdge, verticalAlignment = Alignment.CenterVertically) {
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

                AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, ScreenEdge) }
                // EMPTY_TEXT is hidden: a pristine, just-opened form has blank text by
                // construction, and greeting the user with "Write 1-200 characters" before
                // they have touched anything reads as a rejection of nothing. Save stays
                // disabled either way -- `enabled` above uses the full `problem`, not this
                // filtered one. TEXT_TOO_LONG still shows: that one only appears once the
                // user has actually typed past the limit. Keyed on the message, so a new
                // problem cross-fades in place and one with the same words does not flicker.
                val problemMessage = problem?.takeIf { it != DraftProblem.EMPTY_TEXT }?.let(::errorRes)
                AnimatedRow(problemMessage, topGap = Spacing.md) { held ->
                    AnimatedContent(held, transitionSpec = { textSwap() }, label = "problem") { shown ->
                        SuperinInlineError(UserMessage(shown), ScreenEdge.semanticsOnlyWhen(shown == held))
                    }
                }
            }

            // Fields inside an inset group with no outline (spec §4 editor sheets).
            InsetGroup {
                TextField(
                    value = draft.text,
                    onValueChange = { draft = draft.copy(text = it) },
                    label = { Text(stringResource(R.string.reminders_field_text)) },
                    singleLine = true,
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // The repeat rule in one column, so its rows share the margin. Each row a kind brings
            // in eases in and out with it, carrying its own gap (the motion rule), so the column
            // has no spacedBy of its own.
            Column(ScreenEdge) {
                RepeatKindRow(selected = draft.kind, onSelect = { draft = draft.copy(kind = it) })
                // The last repeating kind is held through the exit, so the stepper never says "Once".
                AnimatedRow(draft.kind.takeIf { it != RepeatKind.ONCE }, topGap = Spacing.md) { kind ->
                    IntervalStepper(
                        kind = kind,
                        interval = draft.interval,
                        onChange = { draft = draft.copy(interval = it) },
                    )
                }
                AnimatedRow(draft.kind.takeIf { it == RepeatKind.WEEK }, topGap = Spacing.md) {
                    WeekdayRow(
                        selected = draft.weekdays,
                        locale = locale,
                        onToggle = { day -> draft = draft.copy(weekdays = draft.weekdays.toggled(day)) },
                    )
                }
                AnimatedRow(draft.kind.takeIf { it == RepeatKind.MONTH }, topGap = Spacing.md) {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        Text(
                            stringResource(R.string.reminders_field_month_day),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        StepperRow(
                            label = draft.monthDay.toString(),
                            canDecrease = draft.monthDay > MIN_MONTH_DAY,
                            canIncrease = draft.monthDay < MAX_MONTH_DAY,
                            onDecrease = { draft = draft.copy(monthDay = draft.monthDay - 1) },
                            onIncrease = { draft = draft.copy(monthDay = draft.monthDay + 1) },
                        )
                    }
                }
            }

            InsetGroup {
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
                // Directly under Start, so the two read as one date range (iOS Calendar's End
                // Repeat). A repeat's row only: it eases in and out with the kind, its separator
                // inside the animated part, so a one-time draft shows exactly Date and Time.
                AnimatedRow(draft.kind.takeIf { it != RepeatKind.ONCE }) {
                    Column {
                        InsetSeparator()
                        EditorFieldRow(
                            label = stringResource(R.string.reminders_field_ends),
                            value = draft.until?.let { formattedDate(it, locale) }
                                ?: stringResource(R.string.reminders_ends_never),
                            onClick = { showEndPicker = true },
                        )
                    }
                }
                InsetSeparator()
                EditorFieldRow(
                    label = stringResource(R.string.reminders_field_time),
                    value = formattedTime(draft.time, locale),
                    onClick = { showTimePicker = true },
                )
            }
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
    if (showEndPicker) {
        // The first day an end can be: the start, or today for a repeat that started in the past,
        // since an end already behind us would leave nothing to send.
        val firstEnd = maxOf(draft.date, now.toLocalDate())
        ReminderDatePickerDialog(
            // On the end, or on that first day when there is none. Never before it: a start since
            // moved past the end would otherwise open on a day the picker cannot select.
            initial = maxOf(draft.until ?: firstEnd, firstEnd),
            minDate = firstEnd,
            onClear = {
                draft = draft.copy(until = null)
                showEndPicker = false
            },
            onDismiss = { showEndPicker = false },
            onPick = {
                draft = draft.copy(until = it)
                showEndPicker = false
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
            // "" for no end: a list saver's items must be non-null.
            it.until?.toString() ?: "",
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
            // getOrNull: a state saved by a build before the end day restores with no end.
            until = (it.getOrNull(7) as? String)?.takeIf(String::isNotEmpty)?.let(LocalDate::parse),
        )
    },
)

private fun errorRes(problem: DraftProblem): Int = when (problem) {
    // "The text problems" per the brief: blank and over-length both read as one message,
    // since the field itself is where the difference is visible.
    DraftProblem.EMPTY_TEXT, DraftProblem.TEXT_TOO_LONG -> R.string.reminders_error_text
    DraftProblem.IN_PAST -> R.string.reminders_error_past
    DraftProblem.NO_WEEKDAYS -> R.string.reminders_error_weekdays
    DraftProblem.ENDS_BEFORE_START -> R.string.reminders_error_ends_before_start
}

private fun formattedDate(date: LocalDate, locale: Locale): String =
    date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))

private fun formattedTime(time: LocalTime, locale: Locale): String =
    time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))

private fun Set<Int>.toggled(value: Int): Set<Int> = if (value in this) this - value else this + value

/**
 * Once / Daily / Weekly / Monthly as one capsule segmented control (spec §4): its thumb slides to
 * the choice. Four equal segments fit a 360 dp phone in VI too, "Một lần" being the longest.
 */
@Composable
private fun RepeatKindRow(selected: RepeatKind, onSelect: (RepeatKind) -> Unit, modifier: Modifier = Modifier) {
    val labels = RepeatKind.entries.map { kind ->
        stringResource(
            when (kind) {
                RepeatKind.ONCE -> R.string.reminders_repeat_once
                RepeatKind.DAY -> R.string.reminders_repeat_day
                RepeatKind.WEEK -> R.string.reminders_repeat_week
                RepeatKind.MONTH -> R.string.reminders_repeat_month
            },
        )
    }
    CapsuleSegmentedControl(
        options = labels,
        selectedIndex = selected.ordinal,
        onSelect = { onSelect(RepeatKind.entries[it]) },
        modifier = modifier,
        role = Role.RadioButton,
    )
}

@Composable
private fun IntervalStepper(kind: RepeatKind, interval: Int, onChange: (Int) -> Unit) {
    val label = when (kind) {
        RepeatKind.DAY -> stringResource(R.string.reminders_interval_days, interval)
        RepeatKind.WEEK -> stringResource(R.string.reminders_interval_weeks, interval)
        RepeatKind.MONTH -> stringResource(R.string.reminders_interval_months, interval)
        // Never rendered: the caller holds the last repeating kind, even while the stepper exits.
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
        SwapText(label, Modifier.weight(1f), contentAlignment = Alignment.Center)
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
        // Each chip's 48 dp layout box keeps wrapped rows apart; xs adds a little air (CapsuleChip's KDoc).
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        // 0 = Monday .. 6 = Sunday, the server's own numbering (see ReminderDraft's KDoc);
        // DayOfWeek.of(1) is Monday, so the same +1 offset ReminderSummary.kt uses.
        for (day in 0..6) {
            val label = DayOfWeek.of(day + 1).getDisplayName(TextStyle.SHORT, locale)
            CapsuleChip(selected = day in selected, onClick = { onToggle(day) }, label = label)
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
            // A row of an inset group: the group's 16 dp inset, and 48 dp tall with bodyLarge.
            .padding(horizontal = Spacing.base, vertical = Spacing.md),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // "Date" for a one-off, "Starts on" for a rule: the label cross-fades as the kind changes.
        SwapText(label)
        // The value cross-fades too: Ends swaps "Never" for a date and back.
        SwapText(value, contentAlignment = Alignment.CenterEnd, color = MaterialTheme.colorScheme.primary)
    }
}

/** A bodyLarge line that cross-fades when [text] changes; only the current text is spoken. */
@Composable
private fun SwapText(
    text: String,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    color: Color = Color.Unspecified,
) {
    AnimatedContent(
        text,
        modifier,
        transitionSpec = { textSwap() },
        contentAlignment = contentAlignment,
        label = "text",
    ) { shown ->
        Text(
            shown,
            Modifier.semanticsOnlyWhen(shown == text),
            color = color,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

/**
 * The date rows' picker. Confirm/dismiss reuse Save/Cancel: this sheet has no button
 * strings of its own to spare beyond the ones the brief already lists.
 *
 * @param minDate the first selectable day (the Ends row passes the start), or null for any day.
 * @param onClear when given, a "Never" button beside Cancel that empties the field: the Ends
 *   row's way back to no end.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderDatePickerDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
    minDate: LocalDate? = null,
    onClear: (() -> Unit)? = null,
) {
    val selectable = remember(minDate) {
        if (minDate == null) {
            DatePickerDefaults.AllDates
        } else {
            val minMillis = minDate.utcMillis()
            object : SelectableDates {
                // The picker hands each day as its UTC midnight, the same frame utcMillis() uses.
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= minMillis

                override fun isSelectableYear(year: Int) = year >= minDate.year
            }
        }
    }
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.utcMillis(),
        selectableDates = selectable,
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
        dismissButton = {
            // Never first, beside Cancel, not apart on the start edge: the dialog lays its buttons
            // out in a FlowRow, where a full-width row of our own wraps Save onto a second line.
            onClear?.let { TextButton(onClick = it) { Text(stringResource(R.string.reminders_ends_clear)) } }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.reminders_cancel)) }
        },
    ) { DatePicker(state = state) }
}

/** A day as the M3 date picker counts it: its midnight in UTC. */
private fun LocalDate.utcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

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

/** The branch the other two previews cannot show: the weekday chips, the interval stepper and an end day. */
@Preview(name = "Reminder editor, weekly", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ReminderEditorPreviewWeekly() =
    ReminderEditorPreview(darkTheme = false, kind = RepeatKind.WEEK, until = LocalDate.of(2026, 10, 31))

@Composable
private fun ReminderEditorPreview(darkTheme: Boolean, kind: RepeatKind = RepeatKind.DAY, until: LocalDate? = null) {
    SuperinTheme(darkTheme = darkTheme) {
        ReminderEditor(
            initial = ReminderDraft(
                text = "Stretch",
                kind = kind,
                weekdays = setOf(0, 2, 4),
                date = LocalDate.of(2026, 9, 24),
                time = LocalTime.of(7, 0),
                until = until,
            ),
            isNew = false,
            onDismiss = {},
            onSave = {},
        )
    }
}

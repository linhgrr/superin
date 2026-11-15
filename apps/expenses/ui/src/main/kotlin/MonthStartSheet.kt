package com.superin.apps.expenses

import android.content.res.Resources
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.superin.apps.expenses.generated.ExpenseSettingsChange
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.animatedEnabled
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val MonthStartEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/** The grid's columns: a week, so the days read like a calendar page (spec §5.3). */
private const val WEEK = 7

/** The day that stands for "each month's last day": 31 falls back to it in every shorter month (spec §1, decision 3). */
internal const val LAST_DAY = 31

/** M3's disabled content alpha, as CapsuleChip's: the days and "Last day" while a Save is out. */
private const val DISABLED_ALPHA = 0.38f

/** The busy circle in Save: about a text line tall. */
private val SavingMark = 16.dp

/** A day's selection circle; its row keeps the 48 dp touch height. */
private val DayCircle = 40.dp

/**
 * The first month from [today]'s onward that is shorter than [startDay], so the sheet can name where 29, 30 or 31 falls
 * back (spec review 9): 31 on 20/11/2026 names November itself (30 days). Null for 1 to 28, which every month has.
 */
internal fun nextFallback(startDay: Int, today: LocalDate): YearMonth? {
    if (startDay <= 28) return null
    // Every fourth year at most a February is 28 days long, so this ends within four years.
    return generateSequence(YearMonth.from(today)) { it.plusMonths(1) }.first { it.lengthOfMonth() < startDay }
}

/**
 * The month holding [today] with the month starting on [startDay], first and last day, the last inclusive: a port of
 * the server's `period_of` and `period_range` (period.py, spec §1.1), for the sheet's preview only. What the screen
 * shows after Save is the server's answer.
 */
internal fun periodPreview(startDay: Int, today: LocalDate): Pair<LocalDate, LocalDate> {
    fun start(month: YearMonth) = month.atDay(minOf(startDay, month.lengthOfMonth()))
    val calendar = YearMonth.from(today)
    val key = if (today >= start(calendar)) calendar else calendar.minusMonths(1)
    return start(key) to start(key.plusMonths(1)).minusDays(1)
}

/**
 * The sheet's Save: whether it can be pressed, whether it shows busy, and whether leaving asks to discard; and whether
 * the days and "Last day" take a pick.
 */
internal data class MonthStartSaveState(
    val enabled: Boolean,
    val busy: Boolean,
    val dirty: Boolean,
    val picking: Boolean,
)

/**
 * Save while [pending] (its PUT is out, or waits behind another write): disabled and busy, and leaving the sheet does
 * not ask "Discard changes?" for a choice already on its way. The days and "Last day" take no pick then, which the
 * answer would silently drop (final review M3). The same rule as the web sheet's `monthStartSaveState`.
 */
internal fun monthStartSaveState(selected: Int, current: Int, pending: Boolean): MonthStartSaveState {
    val changed = selected != current
    return MonthStartSaveState(
        enabled = changed && !pending,
        busy = pending,
        dirty = changed && !pending,
        picking = !pending,
    )
}

/** The busy mark inside Save. */
internal const val MONTH_START_SAVING_TAG = "monthStartSaving"

/**
 * The month-start sheet (pay-period spec §5.3): a "Last day" chip, the days 1 to 31 as a calendar-like grid, a note
 * that names the fallback month for 29 to 31, and a preview of this month's days under the selection. The selection
 * lives here; Save hands it to [onSave], which PUTs it, and the screen closes the sheet once that lands.
 *
 * @param current the stored start day: the selection opens on it, and Save stays disabled while it is still selected.
 * @param today the device's day, which the note's fallback month and the preview count from.
 * @param error a failed Save, drawn here because the scrim hides the screen's snackbar.
 * @param saving whether a Save is waiting on the server: Save shows busy and the sheet leaves without asking.
 */
@Composable
internal fun MonthStartSheet(
    current: Int,
    today: LocalDate,
    error: UserMessage?,
    saving: Boolean,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var selected by rememberSaveable(current) { mutableIntStateOf(current) }
    val save = monthStartSaveState(selected, current, saving)
    SuperinEditorSheet(dirty = save.dirty, onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Row(MonthStartEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.expenses_month_start_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                Button(
                    onClick = { onSave(selected) },
                    enabled = save.enabled,
                    shape = PillShape,
                    colors = ButtonDefaults.buttonColors().animatedEnabled(save.enabled),
                ) {
                    // The standard progress circle grows in beside the label while the answer is awaited.
                    AnimatedVisibility(save.busy) {
                        CircularProgressIndicator(
                            Modifier.padding(end = Spacing.sm).size(SavingMark).testTag(MONTH_START_SAVING_TAG),
                            color = LocalContentColor.current,
                            strokeWidth = 2.dp,
                        )
                    }
                    Text(stringResource(R.string.expenses_save))
                }
            }
            CapsuleChip(
                selected = selected == LAST_DAY,
                onClick = { selected = LAST_DAY },
                label = stringResource(R.string.expenses_month_start_last_day),
                modifier = MonthStartEdge,
                singleChoice = true,
                enabled = save.picking,
            )
            DayGrid(selected, save.picking, onSelect = { selected = it })
            // The note names the concrete fallback for 29 to 31, cross-faded as the selection moves in and out of them.
            val fallback = nextFallback(selected, today)
            val note = if (fallback == null) {
                stringResource(R.string.expenses_month_start_note)
            } else {
                // The locale's standalone month name: "February", "Tháng 2" (plan review ruling).
                val name = DateTimeFormatter.ofPattern("LLLL", locale).format(fallback)
                    .replaceFirstChar { it.titlecase(locale) }
                stringResource(R.string.expenses_month_start_fallback, name, fallback.lengthOfMonth())
            }
            SwapLine(note)
            val (from, to) = periodPreview(selected, today)
            SwapLine(stringResource(R.string.expenses_month_start_preview, periodLabel(from, to, today, locale)))
            AnimatedRow(error) { SuperinInlineError(it, MonthStartEdge) }
        }
    }
}

/** The days 1 to 31, a week to a row, one of them selected; none takes a tap unless [enabled]. */
@Composable
private fun DayGrid(selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    Column(MonthStartEdge.fillMaxWidth().selectableGroup()) {
        (1..LAST_DAY).chunked(WEEK).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { day -> DayCell(day, day == selected, enabled, { onSelect(day) }, Modifier.weight(1f)) }
                // The last row's empty cells keep its days in their columns.
                repeat(WEEK - week.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * One day: a circle that fills as it is selected and empties as it is left, never snapping. The chip's colours, so 31
 * and "Last day" read as the one choice they are; disabled, its number eases to the chip's disabled alpha.
 */
@Composable
private fun DayCell(day: Int, selected: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = SuperinTheme.colors
    val fill = animatedColor(if (selected) c.tintSoft else Color.Transparent, "dayFill")
    val tone = if (selected) c.tint else c.label
    val ink = animatedColor(if (enabled) tone else tone.copy(alpha = DISABLED_ALPHA), "dayInk")
    Box(
        modifier
            .heightIn(min = 48.dp)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(DayCircle).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
            Text(day.toString(), style = MaterialTheme.typography.bodyLarge, color = ink)
        }
    }
}

/** "Month starts on 15", in the month's foot and in the budget editor; 31 reads as the sheet's "Last day" chip. */
@Composable
internal fun MonthStartRow(startDay: Int, onClick: () -> Unit) {
    SettingsRow(
        stringResource(R.string.expenses_month_start_row),
        onClick = onClick,
        value = if (startDay == LAST_DAY) {
            stringResource(R.string.expenses_month_start_last_day)
        } else {
            startDay.toString()
        },
        chevron = true,
    )
}

/**
 * The snackbar after a new start day lands: the day, 31 as the last day as the row and the chip say it, and the first
 * budget that now starts later when there is one (spec §5.3).
 */
internal fun startDaySavedText(
    change: ExpenseSettingsChange,
    resources: Resources,
    today: LocalDate,
    locale: Locale,
): String {
    val lastDay = change.startDay == LAST_DAY
    val later = change.budgetsFrom.firstOrNull()
        ?: return if (lastDay) {
            resources.getString(R.string.expenses_month_start_saved_last_day)
        } else {
            resources.getString(R.string.expenses_month_start_saved, change.startDay)
        }
    val from = periodDay(LocalDate.parse(later.fromDay), today, locale)
    return if (lastDay) {
        resources.getString(R.string.expenses_month_start_saved_last_day_budget_from, later.currency, from)
    } else {
        resources.getString(R.string.expenses_month_start_saved_budget_from, change.startDay, later.currency, from)
    }
}

/** A line under the grid that cross-fades to its next text; only the current text is spoken. */
@Composable
private fun SwapLine(text: String) {
    AnimatedContent(
        text,
        MonthStartEdge.fillMaxWidth(),
        transitionSpec = {
            fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
        },
        label = "monthStartLine",
    ) { shown ->
        Text(
            shown,
            Modifier.semanticsOnlyWhen(shown == text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview(name = "Month start, light", showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun MonthStartPreviewLight() = SuperinTheme(darkTheme = false) {
    MonthStartSheet(
        current = 15,
        today = LocalDate.of(2026, 11, 20),
        error = null,
        saving = false,
        onSave = {},
        onDismiss = {},
    )
}

@Preview(name = "Month start, dark", showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun MonthStartPreviewDark() = SuperinTheme(darkTheme = true) {
    MonthStartSheet(
        current = 31,
        today = LocalDate.of(2026, 11, 20),
        error = null,
        saving = false,
        onSave = {},
        onDismiss = {},
    )
}

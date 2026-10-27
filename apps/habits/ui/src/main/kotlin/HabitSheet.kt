package com.superin.apps.habits

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import com.superin.apps.habits.generated.HabitSummary
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinLoading
import com.superin.platform.sdk.ui.SuperinSheet
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields

/** The grid's span (spec §3.5); all of it lies inside the 84 days the stats route returns. */
private const val GRID_WEEKS = 12L

/**
 * Twelve columns of seven days, oldest first. A column is one week starting on [firstDay], and the
 * last one holds [today]. Days after today are null: nothing to draw yet.
 */
internal fun twelveWeeks(today: LocalDate, firstDay: DayOfWeek): List<List<LocalDate?>> {
    val thisWeek = today.with(TemporalAdjusters.previousOrSame(firstDay))
    return (GRID_WEEKS - 1 downTo 0L).map { back ->
        val start = thisWeek.minusWeeks(back)
        (0L..6L).map { offset -> start.plusDays(offset).takeUnless { it.isAfter(today) } }
    }
}

/**
 * A habit's detail (spec §3.5): its streak, best streak and total, the last twelve weeks, Pause or
 * Resume, Rename and Delete. Delete asks first: a habit's history cannot be brought back. Pause sits
 * above it, full width (Fable gate 2c item 4): the gentler choice a user reaching for Delete sees first.
 *
 * @param error a failed Delete or Resume standing over the list, drawn here because the scrim hides
 *   the screen's snackbar. [HabitsScreen] passes it only once one was tried.
 * @param onPause hands over to the pause sheet; [onResume] resumes at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HabitSheet(
    habit: HabitSummary,
    detail: HabitDetail,
    today: LocalDate,
    error: UserMessage?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    SuperinSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screenMargin)
                .padding(bottom = Spacing.xl),
        ) {
            Text(
                habit.name,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            val subtitle = pausedSubtitle(habit)
            AnimatedRow(subtitle, topGap = Spacing.xs) { label ->
                Crossfade(label, animationSpec = Motion.fast(), label = "sheetPaused") {
                    Text(
                        it,
                        Modifier.semanticsOnlyWhen(it == label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = SuperinTheme.colors.label2,
                    )
                }
            }
            // Stats that failed to load leave only the error: the block shrinks away, its gap with it.
            // The gaps sit inside each animated block (not spacedBy) so none hops when a block leaves.
            val statsShown = detail.stats != null || detail.error == null
            AnimatedVisibility(statsShown, enter = Motion.rowEnter, exit = Motion.rowExit) {
                // The stats land after the sheet opens: the spinner cross-fades into them. The content is
                // keyed on whether they have arrived, so a refetch after a check-in updates in place.
                AnimatedContent(
                    detail.stats,
                    Modifier.padding(top = Spacing.md),
                    transitionSpec = {
                        fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                            SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                    },
                    contentKey = { it != null },
                    label = "stats",
                ) { stats ->
                    // The outgoing child stays composed while it fades: only the one matching the current
                    // state keeps its semantics, so TalkBack never reads the spinner and the stats together.
                    Column(
                        // Spoken only while it is the current state *and* the block is staying: a block
                        // shrinking away after a failed load must not keep announcing its spinner.
                        Modifier.semanticsOnlyWhen(statsShown && (stats != null) == (detail.stats != null)),
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        if (stats != null) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                                StatTile(stats.streak, R.string.habits_stat_streak, Modifier.weight(1f))
                                StatTile(stats.bestStreak, R.string.habits_stat_best, Modifier.weight(1f))
                                StatTile(stats.total, R.string.habits_stat_total, Modifier.weight(1f))
                            }
                            SectionHeader(stringResource(R.string.habits_last_12_weeks))
                            CheckInGrid(stats.days, today)
                        } else {
                            SuperinLoading()
                        }
                    }
                }
            }
            AnimatedRow(detail.error ?: error, topGap = Spacing.md) { SuperinInlineError(it) }
            // Tonal while active, filled while paused: Resume is then the one thing to do here. The
            // outgoing button stays clickable while it fades; it checks the live state, so it does nothing.
            val livePaused by rememberUpdatedState(habit.paused)
            AnimatedContent(
                habit.paused,
                Modifier.fillMaxWidth().padding(top = Spacing.base),
                transitionSpec = { fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) },
                label = "pauseAction",
            ) { paused ->
                val current = Modifier.fillMaxWidth().semanticsOnlyWhen(paused == habit.paused)
                if (paused) {
                    Button(onClick = { if (paused == livePaused) onResume() }, current, shape = PillShape) {
                        Text(stringResource(R.string.habits_resume))
                    }
                } else {
                    FilledTonalButton(onClick = { if (paused == livePaused) onPause() }, current, shape = PillShape) {
                        Text(stringResource(R.string.habits_pause))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { confirmDelete = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.habits_delete)) }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = onRename, shape = PillShape) {
                    Text(stringResource(R.string.habits_rename))
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            // Back or a tap outside reads as Cancel.
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.habits_delete_title)) },
            text = { Text(stringResource(R.string.habits_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.habits_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.habits_cancel)) }
            },
        )
    }
}

@Composable
private fun StatTile(value: Int, @StringRes label: Int, modifier: Modifier = Modifier) {
    Column(
        modifier
            // On card (the sheet's elevatedCard), not grayFill: the label2 caption on grayFill is 4.13:1 and fails AA.
            .background(SuperinTheme.colors.card, MaterialTheme.shapes.medium)
            .padding(Spacing.md)
            // One stop for TalkBack: "12, Current streak".
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(value.toString(), style = MaterialTheme.typography.headlineSmall)
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CheckInGrid(days: List<String>, today: LocalDate) {
    val locale = LocalConfiguration.current.locales[0]
    val weeks = remember(today, locale) { twelveWeeks(today, WeekFields.of(locale).firstDayOfWeek) }
    val checked = remember(days) { days.map(LocalDate::parse).toSet() }
    // The drawn days only: the stats route's 84 can reach up to six days before the first column.
    val shown = weeks.sumOf { week -> week.count { it != null && it in checked } }
    val description = pluralStringResource(R.plurals.habits_grid_description, shown, shown)
    // One description for the whole grid: 84 squares read one by one would be noise.
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        weeks.forEach { week ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                week.forEach { day ->
                    val cell = Modifier.fillMaxWidth().aspectRatio(1f)
                    Box(
                        if (day == null) {
                            cell
                        } else {
                            cell.background(
                                if (day in checked) {
                                    SuperinTheme.colors.tint
                                } else {
                                    SuperinTheme.colors.grayFill
                                },
                                MaterialTheme.shapes.extraSmall,
                            )
                        },
                    )
                }
            }
        }
    }
}

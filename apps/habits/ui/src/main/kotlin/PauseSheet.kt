package com.superin.apps.habits

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinSheet
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import com.superin.platform.sdk.R as SdkR

/** The pause sheet's two choices: open-ended, or until a picked first day back. */
internal enum class PauseChoice { Open, Date }

private val RowMinHeight = 48.dp
private val ProgressSize = 20.dp
private val ProgressStroke = 2.dp
private val ChevronSize = 20.dp

/**
 * How long to pause [name] (plan 2c ruling 9): "Until I resume", or "Until a date…", which opens a
 * picker of the first day back. Either choice calls [onPause]; the screen closes the sheet once it lands.
 *
 * @param pending the choice whose write is in flight: both rows are disabled, and that one shows a
 *   progress indicator where its chevron would be.
 * @param error a refused pause, drawn here because the scrim hides the screen's snackbar.
 *   [HabitsScreen] passes it only once a choice was made.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PauseSheet(
    name: String,
    today: LocalDate,
    pending: PauseChoice?,
    error: UserMessage?,
    onPause: (PauseChoice, LocalDate?) -> Unit,
    onDismiss: () -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    SuperinSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = Spacing.xl)) {
            Text(
                stringResource(R.string.habits_pause_title, name),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = Spacing.screenMargin).semantics { heading() },
            )
            // What pausing keeps: the reason to pick it over Delete.
            Text(
                stringResource(R.string.habits_pause_body),
                style = MaterialTheme.typography.bodyMedium,
                color = SuperinTheme.colors.label2,
                modifier = Modifier.padding(horizontal = Spacing.screenMargin).padding(top = Spacing.xs),
            )
            InsetGroup(Modifier.padding(top = Spacing.md)) {
                ChoiceRow(
                    stringResource(R.string.habits_pause_open),
                    enabled = pending == null,
                    busy = pending == PauseChoice.Open,
                    chevron = false,
                    onClick = { onPause(PauseChoice.Open, null) },
                )
                InsetSeparator()
                ChoiceRow(
                    stringResource(R.string.habits_pause_until_date),
                    enabled = pending == null,
                    busy = pending == PauseChoice.Date,
                    chevron = true,
                    onClick = { picking = true },
                )
            }
            AnimatedRow(error, topGap = Spacing.md) {
                Box(Modifier.padding(horizontal = Spacing.screenMargin)) { SuperinInlineError(it) }
            }
        }
    }
    if (picking) {
        BackOnPickerDialog(
            today = today,
            onDismiss = { picking = false },
            onPick = {
                picking = false
                onPause(PauseChoice.Date, it)
            },
        )
    }
}

/**
 * SettingsRow's layout, plus what it lacks here: a disabled state while a pause is in flight, and a
 * trailing progress indicator on the busy row that cross-fades with its chevron.
 */
@Composable
private fun ChoiceRow(headline: String, enabled: Boolean, busy: Boolean, chevron: Boolean, onClick: () -> Unit) {
    val content = animatedColor(
        if (enabled) SuperinTheme.colors.label else SuperinTheme.colors.label.copy(alpha = DISABLED_ALPHA),
        "choiceText",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.base, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(headline, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = content)
        AnimatedContent(
            busy,
            transitionSpec = { fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) },
            contentAlignment = Alignment.CenterEnd,
            label = "choiceTrailing",
        ) { shownBusy ->
            Box(Modifier.size(ProgressSize).semanticsOnlyWhen(shownBusy == busy), Alignment.Center) {
                if (shownBusy) {
                    CircularProgressIndicator(Modifier.fillMaxSize(), strokeWidth = ProgressStroke)
                } else if (chevron) {
                    Icon(
                        painterResource(SdkR.drawable.superin_ic_chevron_right),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(ChevronSize),
                    )
                }
            }
        }
    }
}

/** M3's disabled content alpha. */
private const val DISABLED_ALPHA = 0.38f

/** The first day back is after today (the server answers habits_invalid_resume_on otherwise); UTC midnights, as the picker. */
@OptIn(ExperimentalMaterial3Api::class)
internal fun afterToday(today: LocalDate): SelectableDates = object : SelectableDates {
    private val todayMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis > todayMillis

    override fun isSelectableYear(year: Int) = year >= today.year
}

/** The DatePicker's pick, a UTC midnight, as the day it stands for: never shifted by the device's zone. */
internal fun pickedDay(utcMillis: Long): LocalDate =
    Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate()

/**
 * The first day back, from tomorrow on. Nothing is preselected, so Pause stays disabled until a day
 * is picked; back or a tap outside cancels and leaves the pause sheet open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackOnPickerDialog(today: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(
        initialDisplayedMonthMillis = today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = afterToday(today),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { state.selectedDateMillis?.let { onPick(pickedDay(it)) } },
                enabled = state.selectedDateMillis != null,
            ) { Text(stringResource(R.string.habits_pause)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.habits_cancel)) }
        },
    ) {
        DatePicker(
            state = state,
            title = {
                Text(
                    stringResource(R.string.habits_pause_back_on),
                    // M3's own title padding (DatePickerDefaults' DatePickerTitlePadding).
                    Modifier.padding(start = Spacing.xl, end = Spacing.md, top = Spacing.base),
                )
            },
        )
    }
}

@Preview(name = "Pause sheet, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun PauseSheetPreviewLight() = SuperinTheme(darkTheme = false) {
    PauseSheet("Read 20 minutes", LocalDate.of(2026, 10, 5), null, error = null, onPause = { _, _ -> }, onDismiss = {})
}

@Preview(name = "Pause sheet, in flight, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun PauseSheetPreviewDark() = SuperinTheme(darkTheme = true) {
    PauseSheet(
        "Read 20 minutes",
        LocalDate.of(2026, 10, 5),
        PauseChoice.Open,
        error = null,
        onPause = { _, _ -> },
        onDismiss = {},
    )
}

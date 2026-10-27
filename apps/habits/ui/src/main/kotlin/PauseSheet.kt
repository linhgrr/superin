package com.superin.apps.habits

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinSheet
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * How long to pause (plan 2c ruling 9): "Until I resume", or "Until a date…", which opens a picker
 * of the first day back. Either choice calls [onPause]; the screen closes the sheet once it lands.
 *
 * @param error a refused pause, drawn here because the scrim hides the screen's snackbar.
 *   [HabitsScreen] passes it only once a choice was made.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PauseSheet(today: LocalDate, error: UserMessage?, onPause: (LocalDate?) -> Unit, onDismiss: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    SuperinSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = Spacing.xl)) {
            Text(
                stringResource(R.string.habits_pause_title),
                style = MaterialTheme.typography.titleLarge,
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
                SettingsRow(stringResource(R.string.habits_pause_open), onClick = { onPause(null) })
                InsetSeparator()
                SettingsRow(
                    stringResource(R.string.habits_pause_until_date),
                    onClick = { picking = true },
                    chevron = true,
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
                onPause(it)
            },
        )
    }
}

/** The first day back is after today (the server answers habits_invalid_resume_on otherwise); UTC midnights, as the picker. */
@OptIn(ExperimentalMaterial3Api::class)
internal fun afterToday(today: LocalDate): SelectableDates = object : SelectableDates {
    private val todayMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis > todayMillis

    override fun isSelectableYear(year: Int) = year >= today.year
}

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
                onClick = {
                    state.selectedDateMillis?.let {
                        onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                },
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
    PauseSheet(LocalDate.of(2026, 10, 5), error = null, onPause = {}, onDismiss = {})
}

@Preview(name = "Pause sheet, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun PauseSheetPreviewDark() = SuperinTheme(darkTheme = true) {
    PauseSheet(LocalDate.of(2026, 10, 5), error = null, onPause = {}, onDismiss = {})
}

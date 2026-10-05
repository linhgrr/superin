package com.superin.platform.sdk.ui

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * "‹ October 2026 ›" for a screen that reads one month at a time (Expenses, Journal). The
 * caller owns the month and decides whether a later one exists; this only draws it and
 * forwards the taps.
 */
@Composable
fun MonthSwitcher(
    month: YearMonth,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    canGoNext: Boolean,
    modifier: Modifier = Modifier,
) {
    // The composition's locale, as apps/reminders/ui/src/main/kotlin/RemindersScreen.kt:124-128 reads it.
    val locale = LocalConfiguration.current.locales[0]
    // LLLL: the standalone month name, which is what a heading wants ("tháng 10", not "tháng mười của").
    val label = remember(month, locale) {
        DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(month).replaceFirstChar { it.titlecase(locale) }
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrevious) {
            Icon(painterResource(R.drawable.superin_ic_chevron_left), stringResource(R.string.superin_month_previous))
        }
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).semantics { heading() },
            textAlign = TextAlign.Center,
        )
        IconButton(onClick = onNext, enabled = canGoNext) {
            Icon(painterResource(R.drawable.superin_ic_chevron_right), stringResource(R.string.superin_month_next))
        }
    }
}

@Preview(name = "Month switcher, light", showBackground = true)
@Composable
private fun MonthSwitcherLight() = SuperinTheme { MonthSwitcher(YearMonth.of(2026, 10), {}, {}, canGoNext = false) }

@Preview(name = "Month switcher, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun MonthSwitcherDark() = SuperinTheme { MonthSwitcher(YearMonth.of(2026, 9), {}, {}, canGoNext = true) }

package com.superin.platform.sdk.ui

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedEnabled
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * "‹ October 2026 ›" in a gray capsule, for a screen that reads one month at a time (Expenses,
 * Journal). The caller owns the month and decides whether a later one exists; this only draws it
 * and forwards the taps. The capsule is 36 dp tall; the chevrons keep their 48 dp touch targets.
 *
 * @param label shown in place of the month's name, e.g. a month that runs "Oct 15 – Nov 14"; null shows the name.
 * @param onLabelClick makes the label a button; null leaves it plain text.
 * @param labelDescription what TalkBack speaks for a clickable label in place of its text, so it can say what a tap
 *   does; null speaks the text.
 */
@Composable
fun MonthSwitcher(
    month: YearMonth,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    canGoNext: Boolean,
    modifier: Modifier = Modifier,
    label: String? = null,
    onLabelClick: (() -> Unit)? = null,
    labelDescription: String? = null,
) {
    // The composition's locale, as apps/reminders/ui/src/main/kotlin/RemindersScreen.kt:124-128 reads it.
    val locale = LocalConfiguration.current.locales[0]
    // The locale's own month-and-year skeleton: "October 2026", "Tháng 10 năm 2026" -- a fixed
    // "LLLL yyyy" read "Tháng 10 2026" in Vietnamese.
    val monthName = remember(month, locale) {
        val pattern = DateFormat.getBestDateTimePattern(locale, "yMMMM")
        DateTimeFormatter.ofPattern(pattern, locale).format(month).replaceFirstChar { it.titlecase(locale) }
    }
    val shownLabel = label ?: monthName
    Box(modifier.fillMaxWidth().heightIn(min = TOUCH_TARGET), contentAlignment = Alignment.Center) {
        Row(
            Modifier.fillMaxWidth().height(CAPSULE_HEIGHT).background(SuperinTheme.colors.grayFill, PillShape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevious) {
                Icon(
                    painterResource(R.drawable.superin_ic_chevron_left),
                    stringResource(R.string.superin_month_previous),
                )
            }
            // A month change cross-fades the label, so stepping reads as a move, not a redraw. Keyed by the text, so a
            // caller's label cross-fades the same way.
            AnimatedContent(
                shownLabel,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                        SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                },
                label = "month",
            ) { shown ->
                // The outgoing label only fades on screen: one month spoken, and only it is the heading.
                val current = shown == shownLabel
                val click = onLabelClick?.takeIf { current }
                Text(
                    shown,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semanticsOnlyWhen(current)
                        .fillMaxWidth()
                        .then(if (current) Modifier.semantics { heading() } else Modifier)
                        .then(if (click != null) labelButton(click, labelDescription) else Modifier),
                    textAlign = TextAlign.Center,
                )
            }
            IconButton(
                onClick = onNext,
                enabled = canGoNext,
                colors = IconButtonDefaults.iconButtonColors().animatedEnabled(canGoNext),
            ) {
                Icon(painterResource(R.drawable.superin_ic_chevron_right), stringResource(R.string.superin_month_next))
            }
        }
    }
}

// The label as a button: a 48 dp touch target over the 36 dp capsule, as the chevrons have, and the caller's words for
// TalkBack when it gave some.
private fun labelButton(onClick: () -> Unit, description: String?): Modifier = Modifier
    .minimumInteractiveComponentSize()
    .clip(PillShape)
    .clickable(role = Role.Button, onClick = onClick)
    .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)

private val TOUCH_TARGET = 48.dp
private val CAPSULE_HEIGHT = 36.dp

@Preview(name = "Month switcher, light", showBackground = true)
@Composable
private fun MonthSwitcherLight() = SuperinTheme { MonthSwitcher(YearMonth.of(2026, 10), {}, {}, canGoNext = false) }

@Preview(name = "Month switcher, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun MonthSwitcherDark() = SuperinTheme { MonthSwitcher(YearMonth.of(2026, 9), {}, {}, canGoNext = true) }

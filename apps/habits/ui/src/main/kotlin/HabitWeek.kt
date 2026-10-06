package com.superin.apps.habits

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** The mock's 32dp dot (slide 6). Seven share a row, so each column, label included, is its touch target. */
private val DotSize = 32.dp
private val CheckSize = 18.dp
private val FlameSize = 20.dp
private val AnchorRing = 2.dp

/** The seven days a row of dots stands for, oldest first: [anchor] - 6 .. [anchor], as the server's `week`. */
internal fun weekDays(anchor: LocalDate): List<LocalDate> = (6L downTo 0L).map { anchor.minusDays(it) }

/**
 * A habit's name, streak and seven dots: the chat card's body and each screen row's (spec §3.4, §3.5).
 *
 * @param week seven booleans, oldest first, ending at [anchor], true where checked in.
 * @param anchor the last dot's day, drawn in `tint`: today on the screen, the check-in day on a card.
 * @param onToggle null draws the dots read-only (the chat card); otherwise each dot toggles its own day.
 */
@Composable
internal fun HabitBody(
    name: String,
    streak: Int,
    week: List<Boolean>,
    anchor: LocalDate,
    modifier: Modifier = Modifier,
    onToggle: ((LocalDate, Boolean) -> Unit)? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Icon(
                painterResource(R.drawable.habits_ic_app),
                contentDescription = null,
                tint = SuperinTheme.colors.tint,
                modifier = Modifier.size(FlameSize),
            )
            Text(
                pluralStringResource(R.plurals.habits_streak, streak, streak),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Row(Modifier.fillMaxWidth()) {
            weekDays(anchor).forEachIndexed { i, day ->
                DayDot(
                    day = day,
                    checked = week[i],
                    isAnchor = day == anchor,
                    locale = locale,
                    onToggle = onToggle?.let { toggle -> { on: Boolean -> toggle(day, on) } },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DayDot(
    day: LocalDate,
    checked: Boolean,
    isAnchor: Boolean,
    locale: Locale,
    onToggle: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    // A toggle eases the dot's fill rather than snapping it. The retired green identity reads as tint
    // (spec §1 derived roles): the accent is tint, its soft container tintSoft.
    val fill = animatedColor(
        when {
            checked && isAnchor -> c.tint
            checked -> c.tintSoft
            isAnchor -> c.card
            else -> c.grayFill
        },
        "dotFill",
    )
    // The unchecked anchor is a ring, so "today, not yet" reads apart from any other day. Off is the
    // tint at zero alpha, not Transparent (transparent black): the fade would pass through a darker blue.
    val ring = animatedColor(c.tint.copy(alpha = if (isAnchor && !checked) 1f else 0f), "dotRing")
    val mark = if (isAnchor) MaterialTheme.colorScheme.onPrimary else c.tint
    // A screen dot is a checkbox; a card dot only states whether its day is checked in.
    val role = if (onToggle != null) {
        Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = onToggle)
    } else {
        Modifier.semantics(mergeDescendants = true) { toggleableState = ToggleableState(checked) }
    }
    val description = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    Column(
        modifier
            .then(role)
            .semantics { contentDescription = description }
            .padding(vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        DotFace(checked, fill, ring, mark)
        Text(
            day.dayOfWeek.getDisplayName(TextStyle.NARROW, locale),
            style = MaterialTheme.typography.labelSmall,
            color = if (isAnchor) c.tint else c.label2,
            // The dot's description already names the day.
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/**
 * The dot itself. Its own composable, because inside DayDot's Column the implicit ColumnScope would
 * pick the Column overload of AnimatedVisibility, which has no business drawing in a Box.
 */
@Composable
private fun DotFace(checked: Boolean, fill: Color, ring: Color, mark: Color) {
    Box(
        Modifier.size(DotSize).clip(CircleShape).background(fill).border(AnchorRing, ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        // The check scales and fades in with the fill, rather than appearing on a finished dot.
        AnimatedVisibility(
            visible = checked,
            enter = fadeIn(Motion.fast()) + scaleIn(Motion.fast()),
            exit = fadeOut(Motion.fast()) + scaleOut(Motion.fast()),
        ) {
            Icon(
                painterResource(R.drawable.habits_ic_check),
                contentDescription = null,
                tint = mark,
                modifier = Modifier.size(CheckSize),
            )
        }
    }
}

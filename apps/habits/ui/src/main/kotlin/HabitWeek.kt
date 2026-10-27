package com.superin.apps.habits

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.superin.apps.habits.generated.HabitSummary
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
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
private val DashWidth = 14.dp
private val DashHeight = 3.dp
private val ResumeHeight = 32.dp

/** A paused row's name and streak (plan 2c ruling 9); its subtitle, dots and Resume stay at full strength. */
private const val PAUSED_ALPHA = 0.6f

/** A row of seven days none of which is paused: the default of `weekPaused`. */
internal val NOT_PAUSED: List<Boolean> = List(7) { false }

/** The seven days a row of dots stands for, oldest first: [anchor] - 6 .. [anchor], as the server's `week`. */
internal fun weekDays(anchor: LocalDate): List<LocalDate> = (6L downTo 0L).map { anchor.minusDays(it) }

/**
 * A paused habit's subtitle: "Paused · back Tue, Nov 3" with the locale's own weekday-short and
 * month-day pattern, or "Paused" while open-ended. Null while the habit is active.
 */
@Composable
internal fun pausedSubtitle(habit: HabitSummary): String? {
    if (!habit.paused) return null
    val back = habit.resumeOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?: return stringResource(R.string.habits_paused)
    val locale = LocalConfiguration.current.locales[0]
    // ICU's pattern search is not free, and every paused row asks: once per locale.
    val format = remember(locale) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEMMMd"), locale)
    }
    return stringResource(R.string.habits_paused_until, back.format(format))
}

/**
 * A habit's name, streak and seven dots: the chat card's body and each screen row's (spec §3.4, §3.5).
 *
 * @param week seven booleans, oldest first, ending at [anchor], true where checked in.
 * @param anchor the last dot's day, drawn in `tint`: today on the screen, the check-in day on a card.
 * @param weekPaused aligned with [week], true where the day was paused: drawn as a dash unless checked.
 * @param pausedLabel non-null while the habit is paused (the screen only): the name and the streak
 *   dim, the streak takes a pause glyph, and this reads under the name. The dots stay at full
 *   strength: their dashes already say "paused", and dimmed dots would read as disabled while a
 *   check-in on a paused day still counts.
 * @param onResume with [pausedLabel], a trailing Resume on the streak line.
 * @param onToggle null draws the dots read-only (the chat card); otherwise each dot toggles its own day.
 */
@Composable
internal fun HabitBody(
    name: String,
    streak: Int,
    week: List<Boolean>,
    anchor: LocalDate,
    modifier: Modifier = Modifier,
    weekPaused: List<Boolean> = NOT_PAUSED,
    pausedLabel: String? = null,
    onResume: (() -> Unit)? = null,
    onToggle: ((LocalDate, Boolean) -> Unit)? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    val paused = pausedLabel != null
    // Read in the draw phase only: the fade recomposes nothing.
    val dim = animateFloatAsState(if (paused) PAUSED_ALPHA else 1f, Motion.fast(), label = "pausedAlpha")
    val dimmed = Modifier.graphicsLayer { alpha = dim.value }
    // No spacedBy: the subtitle's gap opens and closes with it (AnimatedRow's topGap).
    Column(modifier) {
        Text(
            name,
            dimmed,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        AnimatedRow(pausedLabel, topGap = Spacing.xs) { label ->
            // "Paused" becomes "Paused · back …" (or back) by cross-fading; only the current one is spoken.
            Crossfade(label, animationSpec = Motion.fast(), label = "pausedLabel") {
                Text(
                    it,
                    Modifier.semanticsOnlyWhen(it == label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SuperinTheme.colors.label2,
                )
            }
        }
        StreakLine(streak, paused, onResume.takeIf { paused }, dimmed, Modifier.padding(top = Spacing.sm))
        Row(Modifier.padding(top = Spacing.sm).fillMaxWidth()) {
            weekDays(anchor).forEachIndexed { i, day ->
                DayDot(
                    day = day,
                    checked = week[i],
                    paused = weekPaused.getOrElse(i) { false },
                    isAnchor = day == anchor,
                    locale = locale,
                    onToggle = onToggle?.let { toggle -> { on: Boolean -> toggle(day, on) } },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** `[flame or pause] 12-day streak … Resume`: the glyph cross-fades, Resume comes and goes with the pause. */
@Composable
private fun StreakLine(
    streak: Int,
    paused: Boolean,
    onResume: (() -> Unit)?,
    dimmed: Modifier,
    modifier: Modifier = Modifier,
) {
    // Read at click time: the outgoing Resume, fading out after a resume landed, then does nothing.
    val liveResume by rememberUpdatedState(onResume)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            dimmed.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Crossfade(paused, animationSpec = Motion.fast(), label = "streakGlyph") { p ->
                Icon(
                    painterResource(if (p) R.drawable.habits_ic_pause else R.drawable.habits_ic_app),
                    contentDescription = null,
                    tint = if (p) SuperinTheme.colors.label2 else SuperinTheme.colors.tint,
                    modifier = Modifier.size(FlameSize),
                )
            }
            Text(
                pluralStringResource(R.plurals.habits_streak, streak, streak),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        // Keyed on whether it is there, not on the lambda, which is new every recomposition.
        AnimatedContent(
            onResume,
            transitionSpec = {
                fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                    SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
            },
            contentAlignment = Alignment.CenterEnd,
            contentKey = { it != null },
            label = "resume",
        ) { resume ->
            if (resume != null) {
                // Compact, so the streak line barely grows; the touch target still reaches 48 dp through
                // Compose's touch-bounds expansion (pinned by a test).
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    TextButton(
                        onClick = { liveResume?.invoke() },
                        Modifier.semanticsOnlyWhen(onResume != null).height(ResumeHeight),
                        contentPadding = PaddingValues(horizontal = Spacing.md),
                    ) { Text(stringResource(R.string.habits_resume)) }
                }
            }
        }
    }
}

@Composable
private fun DayDot(
    day: LocalDate,
    checked: Boolean,
    paused: Boolean,
    isAnchor: Boolean,
    locale: Locale,
    onToggle: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    // First of: checked, the paused dash, the today ring (Fable gate 2c item 3). A paused day keeps no
    // disc, only its dash.
    val dash = paused && !checked
    // A toggle eases the dot's fill rather than snapping it. The retired green identity reads as tint
    // (spec §1 derived roles): the accent is tint, its soft container tintSoft.
    val fill = animatedColor(
        when {
            checked && isAnchor -> c.tint
            checked -> c.tintSoft
            dash -> c.grayFill.copy(alpha = 0f)
            isAnchor -> c.card
            else -> c.grayFill
        },
        "dotFill",
    )
    // The unchecked anchor is a ring, so "today, not yet" reads apart from any other day. Off is the
    // tint at zero alpha, not Transparent (transparent black): the fade would pass through a darker blue.
    val ring = animatedColor(c.tint.copy(alpha = if (isAnchor && !checked && !dash) 1f else 0f), "dotRing")
    val mark = if (isAnchor) MaterialTheme.colorScheme.onPrimary else c.tint
    // A screen dot is a checkbox; a card dot only states whether its day is checked in.
    val role = if (onToggle != null) {
        Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = onToggle)
    } else {
        Modifier.semantics(mergeDescendants = true) { toggleableState = ToggleableState(checked) }
    }
    val date = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    val description = if (dash) stringResource(R.string.habits_dot_paused, date) else date
    Column(
        modifier
            .then(role)
            .semantics { contentDescription = description }
            .padding(vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        DotFace(checked, dash, fill, ring, mark)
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
private fun DotFace(checked: Boolean, dash: Boolean, fill: Color, ring: Color, mark: Color) {
    Box(
        Modifier.size(DotSize).clip(CircleShape).background(fill).border(AnchorRing, ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        // A paused day's short dash, in and out with the same motion as the check.
        AnimatedVisibility(
            visible = dash,
            enter = fadeIn(Motion.fast()) + scaleIn(Motion.fast()),
            exit = fadeOut(Motion.fast()) + scaleOut(Motion.fast()),
        ) {
            // label, not label2: a 3 dp mark needs the contrast.
            Box(Modifier.size(DashWidth, DashHeight).background(SuperinTheme.colors.label, CircleShape))
        }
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

package com.superin.apps.expenses

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.Contribution
import com.superin.apps.expenses.generated.GoalOut
import com.superin.apps.expenses.generated.GoalPace
import com.superin.apps.expenses.generated.GoalsOut
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinErrorRetry
import com.superin.platform.sdk.ui.SuperinSkeleton
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.rowMotion
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A goal row's emoji tile: the account rows' 40 dp. */
private val GoalTileSize = 40.dp

/** Where a row's text starts: the row's inset, the tile, the gap. The separator lines up on it. */
private val GoalTextIndent = Spacing.base + GoalTileSize + Spacing.md

private val GoalBarHeight = 6.dp

/**
 * The Funds view (spec §4.2) under the large title and the switch: the view's own state, so the user can switch back
 * while it loads or fails. Data is the open goals with no header (deviation 12), "＋ New fund", then "Reached (N)",
 * which opens onto the reached goals; with no goal, the empty state. Keys: "funds-loading", "funds-error",
 * "funds-empty", "funds-top", "goal-" and an id, "funds-add", "funds-reached"; never a Spending or an Assets key, so a
 * switch is one set of rows leaving and another arriving. A goal keeps its key from open to reached, so it moves
 * between the groups instead of being replaced. Every item moves with [rowMotion].
 *
 * @param today the device's day, which the pace's date is read against.
 * @param reachedOpen whether "Reached (N)" shows the reached goals.
 * @param onAddTet the empty state's "🧧 Tết"; null after the Tết table's last date, and the button hides.
 */
internal fun LazyListScope.fundsItems(
    state: ScreenState<GoalsOut>,
    today: LocalDate,
    locale: Locale,
    reachedOpen: Boolean,
    onRetry: () -> Unit,
    onOpen: (GoalOut) -> Unit,
    onAdd: () -> Unit,
    onAddTet: (() -> Unit)?,
    onToggleReached: () -> Unit,
) {
    val content = when (state) {
        ScreenState.Loading -> return item(key = "funds-loading") { SuperinSkeleton(rowMotion()) }
        is ScreenState.Error -> return item(key = "funds-error") {
            SuperinErrorRetry(state.message, onRetry, rowMotion().fillParentMaxHeight(FIRST_LOAD_ERROR_HEIGHT))
        }
        is ScreenState.Data -> state.value
    }
    if (content.goals.isEmpty()) {
        item(key = "funds-empty") { FundsEmpty(onAddTet, onAdd, rowMotion()) }
        return
    }
    val open = openGoals(content.goals)
    val reached = reachedGoals(content.goals)
    // A fixed gap above the first group: on the first row it would jump whenever another row became the first.
    item(key = "funds-top") { Spacer(rowMotion().height(Spacing.sm)) }
    // The open rows and the add row are one inset group, the add row its last.
    val rows = open.size + 1
    itemsIndexed(open, key = { _, g -> "goal-${g.id}" }) { i, goal ->
        GoalRow(
            goal,
            today,
            locale,
            onOpen = { onOpen(goal) },
            modifier = rowMotion().insetGroupItem(i, rows),
            separator = i > 0,
        )
    }
    item(key = "funds-add") {
        Column(rowMotion().insetGroupItem(open.size, rows)) {
            if (open.isNotEmpty()) InsetSeparator()
            // The plus is a symbol, the same in every language; the words are the resource.
            SettingsRow("＋ " + stringResource(R.string.expenses_goal_new), onClick = onAdd)
        }
    }
    if (reached.isEmpty()) return
    item(key = "funds-reached") {
        DoneToggle(
            stringResource(R.string.expenses_goals_reached, reached.size),
            reachedOpen,
            onToggleReached,
            rowMotion().padding(top = Spacing.md),
        )
    }
    if (!reachedOpen) return
    itemsIndexed(reached, key = { _, g -> "goal-${g.id}" }) { i, goal ->
        GoalRow(
            goal,
            today,
            locale,
            onOpen = { onOpen(goal) },
            modifier = rowMotion().insetGroupItem(i, reached.size),
            separator = i > 0,
        )
    }
}

/**
 * No fund yet (spec §4.2, deviation 14): "🧧 Tết" opens a new fund filled for the next Tết, "Another fund" a blank
 * one.
 */
@Composable
private fun FundsEmpty(onAddTet: (() -> Unit)?, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val tet = TET_GLYPH + " " + stringResource(R.string.expenses_goal_tet)
    IllustratedState(
        MascotPose.Present,
        title = stringResource(R.string.expenses_funds_empty_title),
        modifier = modifier,
        action = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                if (onAddTet != null) {
                    FilledTonalButton(onClick = onAddTet, shape = PillShape) { Text(tet) }
                }
                FilledTonalButton(onClick = onAdd, shape = PillShape) {
                    Text(stringResource(R.string.expenses_goal_other))
                }
            }
        },
    )
}

/**
 * One goal (spec §4.2): the emoji tile, the name, "X / Y", the bar, then one line: the pace, the months overdue in the
 * error colour, the percent of an undated goal, or "Reached ✓"; and "Linked to <account>" while the link holds. The
 * line cross-fades and its colour fades as the goal changes (spec §4.6).
 */
@Composable
private fun GoalRow(
    goal: GoalOut,
    today: LocalDate,
    locale: Locale,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    separator: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val c = SuperinTheme.colors
    val line = goalLine(goal)
    Column(modifier) {
        if (separator) InsetSeparator(startIndent = GoalTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(GoalTileSize).background(colors.secondaryContainer, MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                // Decorative: the name is the row's first line.
                Text(
                    goal.emoji ?: GOAL_GLYPH,
                    Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Column(Modifier.weight(1f).padding(start = Spacing.md)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        goal.name,
                        Modifier.weight(1f).padding(end = Spacing.sm),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(
                            R.string.expenses_goal_progress,
                            formatMoney(goal.progress, goal.currency, locale),
                            formatMoney(goal.target, goal.currency, locale),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                GoalBar(
                    fillOf(goal),
                    if (line is GoalLine.Overdue) c.red else c.tint,
                    Modifier.fillMaxWidth().padding(top = Spacing.xs),
                )
                val text = goalLineText(line, goal.currency, today, locale)
                val tone = when (line) {
                    is GoalLine.Overdue -> c.red
                    GoalLine.Reached -> c.tint
                    else -> colors.onSurfaceVariant
                }
                val shownTone = animatedColor(tone, "goalLine")
                Crossfade(text, animationSpec = Motion.fast(), label = "goalLineText") { shown ->
                    Text(
                        shown,
                        Modifier.padding(top = Spacing.xs),
                        style = MaterialTheme.typography.bodyMedium,
                        color = shownTone,
                    )
                }
                // Opens and closes as the link comes and goes (spec §4.6).
                AnimatedRow(goal.accountName) { name ->
                    Text(
                        stringResource(R.string.expenses_goal_linked_to, name),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun goalLineText(line: GoalLine, currency: String, today: LocalDate, locale: Locale): String = when (line) {
    is GoalLine.Pace -> stringResource(
        R.string.expenses_goal_pace,
        formatMoney(line.perMonth, currency, locale),
        paceDate(line.due, today, locale),
    )
    is GoalLine.Overdue -> pluralStringResource(R.plurals.expenses_goal_overdue, line.months, line.months)
    is GoalLine.Percent -> stringResource(R.string.expenses_goal_percent, line.percent)
    GoalLine.Reached -> stringResource(R.string.expenses_goal_reached)
}

/** "Feb 6" / "6 thg 2" within the next 12 months; beyond them the medium date, with its year (deviation 12). */
internal fun paceDate(due: LocalDate, today: LocalDate, locale: Locale): String = if (paceShowsYear(due, today)) {
    due.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
} else {
    shortDate(due, locale)
}

/**
 * A fund's bar (spec §4.6): it grows from 0 the first time it shows, then eases to each new value; its colour fades.
 * It animates from 0 itself, because a stock ProgressBar would start at its value. Decorative: the row's text says
 * the same.
 */
@Composable
internal fun GoalBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    // A preview draws the bar at its value: it runs no effects.
    val still = LocalInspectionMode.current
    val shown = remember { Animatable(if (still) fraction else 0f) }
    LaunchedEffect(fraction) {
        if (!still) shown.animateTo(fraction, Motion.medium())
    }
    val fill = animatedColor(color, "goalBar")
    Box(
        modifier
            .height(GoalBarHeight)
            .clip(PillShape)
            .background(SuperinTheme.colors.grayFill),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(shown.value.coerceIn(0f, 1f))
                .background(fill, PillShape),
        )
    }
}

// The 5th of October in the previews: Xe two months overdue, Laptop paced to 6 February, Quỹ khẩn cấp undated and
// linked, Tết reached.
private val PREVIEW_GOALS = listOf(
    GoalOut(
        "g1",
        "Xe",
        null,
        "VND",
        "30000000",
        "2026-08-31",
        null,
        null,
        listOf(Contribution("6000000", "2026-06-01", null)),
        "6000000",
        "0.2000",
        false,
        null,
        2,
        "0",
    ),
    GoalOut(
        "g2",
        "Laptop",
        "💻",
        "VND",
        "20000000",
        "2027-02-06",
        null,
        null,
        listOf(Contribution("3330000", "2026-10-01", null)),
        "3330000",
        "0.1665",
        false,
        GoalPace("3334000", 5),
        null,
        "0",
    ),
    GoalOut(
        "g3",
        "Quỹ khẩn cấp",
        "🛟",
        "VND",
        "50000000",
        null,
        "a1",
        "VCB Tiết kiệm",
        emptyList(),
        "12000000",
        "0.2400",
        false,
        null,
        null,
        "0",
    ),
    GoalOut(
        "g4",
        "Tết",
        "🧧",
        "VND",
        "10000000",
        "2026-09-30",
        null,
        null,
        listOf(Contribution("10000000", "2026-09-01", null)),
        "10000000",
        "1.0000",
        true,
        null,
        null,
        "0",
    ),
)

private val PREVIEW_ACCOUNTS = listOf(
    AccountOut("a1", "VCB Tiết kiệm", null, ASSET, "savings", "VND", "12000000", "2026-10-01"),
)

@Preview(name = "Funds, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun FundsPreviewLight() = FundsPreview(darkTheme = false)

@Preview(name = "Funds, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun FundsPreviewDark() = FundsPreview(darkTheme = true)

@Preview(name = "Funds, empty", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun FundsPreviewEmpty() = FundsPreview(darkTheme = false, goals = emptyList())

@Composable
private fun FundsPreview(darkTheme: Boolean, goals: List<GoalOut> = PREVIEW_GOALS) {
    val locale = LocalConfiguration.current.locales[0]
    SuperinTheme(darkTheme = darkTheme) {
        LazyColumn {
            fundsItems(
                ScreenState.Data(GoalsOut(goals, PREVIEW_ACCOUNTS)),
                LocalDate.of(2026, 10, 5),
                locale,
                reachedOpen = true,
                onRetry = {},
                onOpen = {},
                onAdd = {},
                onAddTet = {},
                onToggleReached = {},
            )
        }
    }
}

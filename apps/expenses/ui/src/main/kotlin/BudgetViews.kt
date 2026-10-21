package com.superin.apps.expenses

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.superin.apps.expenses.generated.BudgetPace
import com.superin.apps.expenses.generated.BudgetRow
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale

/** The hero ring's size and stroke (mockup month-layout.html A). */
private val RingSize = 112.dp
private val RingStroke = 10.dp

/** The smallest the amount inside the ring shrinks to before it fits: a long VND figure. */
private val RingAmountMinSize = 12.sp

internal enum class BarTone { Normal, Warning, Over }

/** Spec §3.1: primary under 80%, amber from 80%, red over; spending under a 0 limit is over. */
internal fun barTone(spent: String, limit: String): BarTone {
    val s = BigDecimal(spent)
    val l = BigDecimal(limit)
    return when {
        s > l -> BarTone.Over
        l.signum() > 0 && s.multiply(BigDecimal.TEN) >= l.multiply(BigDecimal(8)) -> BarTone.Warning
        else -> BarTone.Normal
    }
}

@Composable
internal fun BarTone.color(): Color = when (this) {
    BarTone.Normal -> MaterialTheme.colorScheme.primary
    BarTone.Warning -> SuperinTheme.colors.amber
    BarTone.Over -> MaterialTheme.colorScheme.error
}

/** spent / limit as a layout fraction in 0..1; the one place a float is right. */
internal fun fractionOf(spent: String, limit: String): Float {
    val l = BigDecimal(limit)
    if (l.signum() <= 0) return if (BigDecimal(spent).signum() > 0) 1f else 0f
    return BigDecimal(spent).divide(l, MathContext.DECIMAL32).toFloat().coerceIn(0f, 1f)
}

/**
 * A thin pill bar filled to [fraction] in [color]: the month's category bars, the budget bars and
 * the cards' bars. Width and colour both ease to a new value, never jump.
 */
@Composable
internal fun ProgressBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val width by animateFloatAsState(fraction, Motion.medium(), label = "barWidth")
    val fill = animatedColor(color, "barColor")
    Box(
        modifier
            .fillMaxWidth()
            .height(Spacing.xs)
            .background(SuperinTheme.colors.grayFill, PillShape),
    ) {
        Box(
            Modifier
                .fillMaxWidth(width)
                .fillMaxHeight()
                .background(fill, PillShape),
        )
    }
}

/** One category's line: glyph, name, [trailing] figure, and a [ProgressBar] under them. */
@Composable
internal fun CategoryBarRow(look: CategoryLook, trailing: String, fraction: Float, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryGlyph(look, tint = MaterialTheme.colorScheme.primary)
            Text(
                look.label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm),
            )
            Text(trailing, style = MaterialTheme.typography.labelLarge)
        }
        ProgressBar(fraction, color)
    }
}

/**
 * A ring of [fraction] in [tone]'s colour over a grey track, starting at twelve o'clock, with
 * [content] centred inside. The ring speaks [contentDescription] in place of what it draws, so
 * the amount inside is not read twice.
 */
@Composable
internal fun BudgetRing(
    fraction: Float,
    tone: BarTone,
    contentDescription: String,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val sweep by animateFloatAsState(fraction, Motion.medium(), label = "ringSweep")
    val color = animatedColor(tone.color(), "ringColor")
    val track = SuperinTheme.colors.grayFill
    Box(
        modifier
            .size(RingSize)
            .clearAndSetSemantics { this.contentDescription = contentDescription }
            .drawBehind {
                val stroke = RingStroke.toPx()
                val topLeft = Offset(stroke / 2, stroke / 2)
                val arc = Size(size.width - stroke, size.height - stroke)
                val style = Stroke(stroke, cap = StrokeCap.Round)
                drawArc(track, -90f, 360f, useCenter = false, topLeft = topLeft, size = arc, style = style)
                if (sweep > 0f) {
                    drawArc(color, -90f, 360f * sweep, useCenter = false, topLeft = topLeft, size = arc, style = style)
                }
            },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/**
 * The month against an active budget (spec §3.1): the ring with what is left (or how far over),
 * "spent / limit", and, in the current month only, the per-day line and the pace pill. The whole
 * card opens the budget editor.
 */
@Composable
internal fun BudgetHero(
    budget: CurrencyBudget,
    isCurrentMonth: Boolean,
    categories: List<CategoryOut>,
    locale: Locale,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val remaining = BigDecimal(budget.remaining)
    val over = remaining.signum() < 0
    val amount = formatMoney(remaining.abs().toPlainString(), budget.currency, locale)
    val limit = formatMoney(budget.totalLimit, budget.currency, locale)
    val description = stringResource(
        if (over) R.string.expenses_budget_ring_over else R.string.expenses_budget_ring_left,
        amount,
        limit,
    )
    val spentOf = stringResource(
        R.string.expenses_budget_spent_of,
        formatMoney(budget.totalSpent, budget.currency, locale),
        limit,
    )
    RaisedCard(modifier.fillMaxWidth().padding(top = Spacing.sm), onClick = onOpen) {
        Row(
            Modifier.padding(Spacing.base),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.base),
        ) {
            BudgetRing(
                fraction = fractionOf(budget.totalSpent, budget.totalLimit),
                tone = barTone(budget.totalSpent, budget.totalLimit),
                contentDescription = description,
            ) {
                // A switch between two budgets cross-fades the figure, as the total does.
                val figure = RingFigure(amount, over)
                Crossfade(figure, animationSpec = Motion.fast(), label = "ringFigure") { shown ->
                    RingFigureText(shown, Modifier.semanticsOnlyWhen(shown == figure))
                }
            }
            // No spacedBy: the rows that come and go bring their own gap.
            Column(Modifier.weight(1f)) {
                FadingText(spentOf, MaterialTheme.typography.titleSmall)
                AnimatedRow(budget.dailyLeft.takeIf { isCurrentMonth }, topGap = Spacing.xs) {
                    FadingText(
                        stringResource(R.string.expenses_budget_daily, formatMoney(it, budget.currency, locale)),
                        MaterialTheme.typography.bodyMedium,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AnimatedRow(budget.pace.takeIf { isCurrentMonth }, topGap = Spacing.sm) {
                    val text = stringResource(
                        R.string.expenses_budget_pace,
                        lookOf(it.category, categories).label,
                        formatMoney(it.over, budget.currency, locale),
                    )
                    Crossfade(text, animationSpec = Motion.fast(), label = "pace") { shown ->
                        PacePill(shown, Modifier.semanticsOnlyWhen(shown == text))
                    }
                }
            }
        }
    }
}

/** What the ring says inside: the amount, and whether it is left or over. */
private data class RingFigure(val amount: String, val over: Boolean)

@Composable
private fun RingFigureText(figure: RingFigure, modifier: Modifier = Modifier) {
    val color = if (figure.over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Column(
        modifier.padding(horizontal = RingStroke + Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(
            figure.amount,
            style = MaterialTheme.typography.titleLarge.copy(color = color),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(
                minFontSize = RingAmountMinSize,
                maxFontSize = MaterialTheme.typography.titleLarge.fontSize,
            ),
        )
        Text(
            stringResource(if (figure.over) R.string.expenses_budget_over else R.string.expenses_budget_left),
            style = MaterialTheme.typography.labelMedium,
            color = if (figure.over) color else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** [text] cross-faded when it changes (another currency's budget); only the current text is spoken. */
@Composable
private fun FadingText(text: String, style: TextStyle, color: Color = Color.Unspecified) {
    Crossfade(text, animationSpec = Motion.fast(), label = "heroText") { shown ->
        Text(shown, Modifier.semanticsOnlyWhen(shown == text), style = style, color = color)
    }
}

/** "Food: on pace to go ~$130 over", amber on a faint amber tint (spec §3.1). */
@Composable
private fun PacePill(text: String, modifier: Modifier = Modifier) {
    val amber = SuperinTheme.colors.amber
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = amber,
        modifier = modifier
            .background(amber.copy(alpha = PACE_TINT_ALPHA), PillShape)
            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
    )
}

/**
 * The pace pill's tint: the amber text's own hue. Kept this faint because light amber text on a
 * stronger tint over the white card falls under AA (0.12 gives 4.26:1, 0.06 about 4.6:1);
 * BudgetViewsTest checks the pair in both themes.
 */
internal const val PACE_TINT_ALPHA = 0.06f

/**
 * Every category against its limit, in the user's order (spec §3.1): "spent / limit", a bar in
 * the row's tone, and "Over X" under an overspent row.
 */
@Composable
internal fun BudgetCategoryCard(
    budget: CurrencyBudget,
    categories: List<CategoryOut>,
    locale: Locale,
    modifier: Modifier = Modifier,
) {
    RaisedCard(modifier.fillMaxWidth().padding(top = Spacing.base, bottom = Spacing.sm)) {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(stringResource(R.string.expenses_by_category), style = MaterialTheme.typography.titleSmall)
            // Keyed, so a row's bar eases from its own old value when a category comes or goes.
            budget.rows.forEach { row -> key(row.category) { BudgetBar(row, categories, budget.currency, locale) } }
        }
    }
}

@Composable
private fun BudgetBar(row: BudgetRow, categories: List<CategoryOut>, currency: String, locale: Locale) {
    val tone = barTone(row.spent, row.limit)
    val overBy = BigDecimal(row.spent) - BigDecimal(row.limit)
    Column {
        CategoryBarRow(
            look = lookOf(row.category, categories),
            trailing = stringResource(
                R.string.expenses_budget_spent_of,
                formatMoney(row.spent, currency, locale),
                formatMoney(row.limit, currency, locale),
            ),
            fraction = fractionOf(row.spent, row.limit),
            color = tone.color(),
        )
        AnimatedRow(overBy.takeIf { tone == BarTone.Over }, topGap = Spacing.xs) {
            Text(
                stringResource(R.string.expenses_budget_row_over, formatMoney(it.toPlainString(), currency, locale)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

private val PREVIEW_CATEGORIES = listOf(
    CategoryOut("food", "Eating out", "🍜", true),
    CategoryOut("transport", null, null, true),
    CategoryOut("bills", null, null, true),
    CategoryOut("other", null, null, true),
)

private val PREVIEW_BUDGET = CurrencyBudget(
    currency = "VND",
    active = true,
    totalLimit = "10500000",
    totalSpent = "5800000",
    remaining = "4700000",
    rows = listOf(
        BudgetRow(category = "food", limit = "3000000", spent = "2600000"),
        BudgetRow(category = "transport", limit = "1000000", spent = "400000"),
        BudgetRow(category = "bills", limit = "2000000", spent = "2300000"),
        BudgetRow(category = "other", limit = "4500000", spent = "500000"),
    ),
    fromMonth = "2026-10",
    dailyLeft = "174000",
    pace = BudgetPace(category = "food", over = "1300000"),
)

@Preview(name = "Budget hero and bars, light", showBackground = true, widthDp = 360)
@Composable
private fun BudgetViewsPreviewLight() = BudgetViewsPreview()

@Preview(name = "Budget hero and bars, dark", showBackground = true, widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun BudgetViewsPreviewDark() = BudgetViewsPreview()

@Composable
private fun BudgetViewsPreview() {
    SuperinTheme {
        Column(
            Modifier
                .background(SuperinTheme.colors.groupedBackground)
                .padding(Spacing.base),
        ) {
            BudgetHero(PREVIEW_BUDGET, isCurrentMonth = true, PREVIEW_CATEGORIES, Locale.US, onOpen = {})
            // Over: the amount in red with "over", and no pill in a past month.
            BudgetHero(
                PREVIEW_BUDGET.copy(totalSpent = "11200000", remaining = "-700000"),
                isCurrentMonth = false,
                PREVIEW_CATEGORIES,
                Locale.US,
                onOpen = {},
            )
            BudgetCategoryCard(PREVIEW_BUDGET, PREVIEW_CATEGORIES, Locale.US)
        }
    }
}

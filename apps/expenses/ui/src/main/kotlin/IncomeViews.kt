package com.superin.apps.expenses

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.util.Locale

/**
 * The month card for the ring's currency (spec §4.2): the four figures with an income this month, else the one quiet
 * "＋ Add income" line. The two states cross-fade with the height gliding; within the figures, each changed number
 * cross-fades (ruling 3).
 */
@Composable
internal fun MonthCard(
    state: MonthCardState,
    currency: String,
    locale: Locale,
    onAddIncome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        state,
        modifier,
        transitionSpec = {
            fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
        },
        contentKey = { it is MonthCardState.Figures },
        label = "monthCard",
    ) { shown ->
        // The outgoing state only fades on screen; one is read aloud.
        Box(Modifier.semanticsOnlyWhen((shown is MonthCardState.Figures) == (state is MonthCardState.Figures))) {
            when (shown) {
                MonthCardState.Prompt -> IncomePrompt(onAddIncome)
                is MonthCardState.Figures -> FiguresCard(shown, currency, locale, onAddIncome)
            }
        }
    }
}

/** No income this month: one quiet line that opens the income sheet. */
@Composable
private fun IncomePrompt(onAddIncome: () -> Unit) {
    RaisedCard(Modifier.fillMaxWidth().padding(top = Spacing.base)) {
        Text(
            stringResource(R.string.expenses_income_prompt),
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onAddIncome)
                .minimumInteractiveComponentSize()
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            style = MaterialTheme.typography.bodyMedium,
            color = SuperinTheme.colors.tint,
        )
    }
}

/** Income, Spent (with the muted fund line), Into funds and Left, then "＋ Income". */
@Composable
private fun FiguresCard(figures: MonthCardState.Figures, currency: String, locale: Locale, onAddIncome: () -> Unit) {
    RaisedCard(Modifier.fillMaxWidth().padding(top = Spacing.base)) {
        // No spacedBy: the fund line must leave no gap when it is closed, so each line carries its own.
        Column(Modifier.padding(start = Spacing.base, end = Spacing.base, top = Spacing.base)) {
            FigureLine(stringResource(R.string.expenses_figure_income), formatMoney(figures.income, currency, locale))
            FigureLine(
                stringResource(R.string.expenses_figure_spent),
                formatMoney(figures.spent, currency, locale),
                Modifier.padding(top = Spacing.sm),
            )
            // Only when funds paid for something this month (spec §4.2), so two "spent" figures never go unexplained.
            AnimatedRow(figures.fundSpent) {
                Text(
                    stringResource(R.string.expenses_figure_fund_spent, formatMoney(it, currency, locale)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FigureLine(
                stringResource(R.string.expenses_figure_into_funds),
                formatMoney(figures.intoFunds, currency, locale),
                Modifier.padding(top = Spacing.sm),
            )
            val left = formatMoney(figures.left, currency, locale)
            FigureLine(
                stringResource(R.string.expenses_figure_left),
                if (figures.over) stringResource(R.string.expenses_figure_over, left) else left,
                Modifier.padding(top = Spacing.sm),
                over = figures.over,
                emphasised = true,
            )
            TextButton(onClick = onAddIncome) { Text(stringResource(R.string.expenses_income_add)) }
        }
    }
}

/** A label left, its figure right; a changed figure cross-fades, its colour with it, and the outgoing one is not read. */
@Composable
private fun FigureLine(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    over: Boolean = false,
    emphasised: Boolean = false,
) {
    val style = if (emphasised) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge
    // Merged: one stop for "Income, $3,000", not two.
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = style)
        Crossfade(value to over, animationSpec = Motion.fast(), label = "figure") { (shown, shownOver) ->
            Text(
                shown,
                Modifier.semanticsOnlyWhen(shown == value),
                style = style,
                color = if (shownOver) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
        }
    }
}

@Preview(name = "Month card, light", showBackground = true, widthDp = 360)
@Composable
private fun MonthCardPreviewLight() = MonthCardPreview(darkTheme = false)

@Preview(name = "Month card, dark", showBackground = true, widthDp = 360)
@Composable
private fun MonthCardPreviewDark() = MonthCardPreview(darkTheme = true)

@Composable
private fun MonthCardPreview(darkTheme: Boolean) {
    val figures = MonthCardState.Figures("20000000", "3000000", "1500000", "2000000", "15000000", over = false)
    SuperinTheme(darkTheme = darkTheme) {
        Column(Modifier.padding(Spacing.base)) {
            MonthCard(figures, "VND", Locale.US, onAddIncome = {})
            MonthCard(figures.copy(fundSpent = null, left = "250000", over = true), "VND", Locale.US, onAddIncome = {})
            MonthCard(MonthCardState.Prompt, "VND", Locale.US, onAddIncome = {})
        }
    }
}

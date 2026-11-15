package com.superin.apps.expenses

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.apps.expenses.generated.BudgetRow
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedEnabled
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val BudgetSheetEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/** A limit field's width: room for "10,500,000.00" without crowding the category's name. */
private val LimitFieldWidth = 140.dp

/** The glyph's box in a limit row, so emoji and icon rows line up; the separator starts after it. */
private val LimitGlyphSize = 24.dp

/** The budget editor's fields: one limit per category key, as typed. Strings only, so rememberSaveable keeps it. */
internal data class BudgetDraft(val limits: Map<String, String>) : Serializable {
    /**
     * Every field parses, and each of [keys] (the user's current categories) has one: a category a reload
     * added while the editor was open is an empty row, and a PUT without it is incomplete.
     */
    fun isValid(keys: Collection<String>): Boolean =
        (limits.keys + keys).let { all -> all.isNotEmpty() && all.all { parse(limits[it].orEmpty()) != null } }

    /** The live Total: every limit that parses; a bad one counts as nothing until fixed. */
    val total: BigDecimal get() = limits.values.mapNotNull(::parse).fold(BigDecimal.ZERO, BigDecimal::add)

    /** The PUT's limits: plain decimal strings, never "3E+6". */
    fun toLimits(): Map<String, String> = limits.mapValues { parse(it.value)!!.toPlainString() }

    companion object {
        // The server's Limit (models.py): >= 0, 2 decimals, 12 digits.
        fun parse(text: String): BigDecimal? = text.trim().replace(',', '.').toBigDecimalOrNull()
            ?.takeIf { it.signum() >= 0 && it.scale() <= 2 && it.precision() - it.scale() <= 10 }

        /** An active budget opens on its limits; an inactive one on last month's spending (spec §3.3). */
        fun of(budget: CurrencyBudget, categories: List<CategoryOut>): BudgetDraft {
            val known = if (budget.active) {
                budget.rows.associate { it.category to it.limit }
            } else {
                budget.suggested.orEmpty()
            }
            return BudgetDraft(categories.associate { it.key to known[it.key]?.let(::shown).orEmpty() })
        }

        private fun shown(amount: String) = BigDecimal(amount).stripTrailingZeros().toPlainString()
    }
}

/** Whether an inactive budget has a suggestion worth the "Suggested from" banner: one above 0. */
internal fun suggestsAnything(budget: CurrencyBudget): Boolean =
    !budget.active && budget.suggested.orEmpty().values.any { BigDecimal(it).signum() > 0 }

/**
 * The budget editor (spec §3.3, mockup editors.html ①), in ExpenseEditorSheet's shape: the draft
 * lives in [ExpensesScreen], which decides what Save, Turn off and Manage categories do.
 *
 * @param month the month the budget applies from: the one on screen.
 * @param startDay the day the user's months start on; past the 1st, "Applies from" names [fromDay], the month's first
 *   day (pay-period spec §5.2), since the month's name alone would read as the calendar month.
 * @param fromDay the month's first day; null from a server older than the start day, which names the month.
 * @param today the device's day, which decides whether [fromDay] needs its year.
 * @param error a failed save or turn-off, drawn here because the scrim hides the screen's snackbar.
 * @param onTurnOff null when no budget is active, so there is nothing to turn off.
 * @param onMonthStart the "Month starts on" row under Manage categories: the screen closes this editor, typed limits
 *   and all, and opens the month-start sheet (pay-period spec §5.3), as it does for Manage categories.
 */
@Composable
internal fun BudgetEditorSheet(
    currency: String,
    month: YearMonth,
    startDay: Int,
    fromDay: LocalDate?,
    today: LocalDate,
    budget: CurrencyBudget,
    categories: List<CategoryOut>,
    draft: BudgetDraft,
    onDraft: (BudgetDraft) -> Unit,
    dirty: Boolean,
    error: UserMessage?,
    onSave: () -> Unit,
    onTurnOff: (() -> Unit)?,
    onManageCategories: () -> Unit,
    onMonthStart: () -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    // Mid-sentence in both of its lines: "Suggested from September", "Gợi ý từ tháng 9".
    val previousMonth = monthInSentence(month.minusMonths(1), locale)
    val valid = draft.isValid(categories.map { it.key })
    val grouping = remember(locale) { AmountGrouping(locale) }
    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
        // No spacedBy: a row that comes and goes brings its own gap, so the gap eases with it.
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                // Kept: the sheet is its own window, outside the accessory's union rule (spec §2).
                .imePadding()
                .padding(bottom = Spacing.xl),
        ) {
            Row(BudgetSheetEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.expenses_budget_title, currency),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                Button(
                    onClick = onSave,
                    enabled = valid,
                    shape = PillShape,
                    colors = ButtonDefaults.buttonColors().animatedEnabled(valid),
                ) { Text(stringResource(R.string.expenses_save)) }
            }
            Text(
                stringResource(
                    R.string.expenses_budget_applies,
                    fromDay?.takeIf { startDay != 1 }?.let { periodDay(it, today, locale) }
                        ?: DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(month),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = BudgetSheetEdge.padding(top = Spacing.xs),
            )
            // First budget for this currency: the fields hold last month's spending, to review. Nothing
            // spent last month leaves nothing to review, so no banner over all-zero fields.
            AnimatedRow(previousMonth.takeIf { suggestsAnything(budget) }, topGap = Spacing.md) {
                Text(
                    stringResource(R.string.expenses_budget_suggested, it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SuperinTheme.colors.tint,
                    modifier = BudgetSheetEdge
                        .fillMaxWidth()
                        .background(SuperinTheme.colors.tintSoft, MaterialTheme.shapes.medium)
                        .padding(Spacing.md),
                )
            }
            BudgetTotalRow(formatMoney(draft.total.toPlainString(), currency, locale))
            InsetGroup(Modifier.padding(top = Spacing.sm)) {
                categories.forEachIndexed { i, category ->
                    if (i > 0) InsetSeparator(startIndent = Spacing.base + LimitGlyphSize + Spacing.md)
                    // Last month's budget figure, as the suggestion beside it (plan 2): a fund's spending is not in it.
                    val spent = budget.previousSpent?.get(category.key)?.takeIf { BigDecimal(it).signum() > 0 }
                    LimitRow(
                        look = lookOf(category.key, categories),
                        hint = spent?.let {
                            stringResource(
                                R.string.expenses_budget_spent_hint,
                                formatMoney(it, currency, locale),
                                previousMonth,
                            )
                        },
                        value = draft.limits[category.key].orEmpty(),
                        onValue = { onDraft(draft.copy(limits = draft.limits + (category.key to it))) },
                        grouping = grouping,
                        last = i == categories.lastIndex,
                    )
                }
            }
            InsetGroup(Modifier.padding(top = Spacing.lg)) {
                SettingsRow(
                    stringResource(R.string.expenses_categories_manage),
                    onClick = onManageCategories,
                    chevron = true,
                )
                InsetSeparator()
                MonthStartRow(startDay, onMonthStart)
            }
            onTurnOff?.let { turnOff ->
                TextButton(
                    onClick = turnOff,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = BudgetSheetEdge.padding(top = Spacing.md),
                ) { Text(stringResource(R.string.expenses_budget_turn_off, currency)) }
            }
            AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, BudgetSheetEdge) }
        }
    }
}

/** "Total" and the sum of the fields, cross-faded as they change; only the current sum is spoken. */
@Composable
private fun BudgetTotalRow(total: String) {
    Row(
        BudgetSheetEdge.fillMaxWidth().padding(top = Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.expenses_budget_total),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        Crossfade(total, animationSpec = Motion.fast(), label = "budgetTotal") { shown ->
            Text(shown, Modifier.semanticsOnlyWhen(shown == total), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** One category's limit: its glyph and name, last month's spending under the name, the amount field. */
@Composable
private fun LimitRow(
    look: CategoryLook,
    hint: String?,
    value: String,
    onValue: (String) -> Unit,
    grouping: AmountGrouping,
    last: Boolean,
) {
    Row(Modifier.fillMaxWidth().padding(start = Spacing.base), verticalAlignment = Alignment.CenterVertically) {
        // Decorative: the name follows.
        Box(Modifier.size(LimitGlyphSize), contentAlignment = Alignment.Center) {
            CategoryGlyph(look, tint = MaterialTheme.colorScheme.primary)
        }
        Column(Modifier.weight(1f).padding(start = Spacing.md)) {
            Text(look.label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        TextField(
            value = value,
            onValueChange = onValue,
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(textAlign = TextAlign.End),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = if (last) ImeAction.Done else ImeAction.Next,
            ),
            visualTransformation = grouping,
            colors = insetFieldColors(),
            // The field has no label of its own: the row's name says what it is for.
            modifier = Modifier.width(LimitFieldWidth).semantics { contentDescription = look.label },
        )
    }
}

private val PREVIEW_CATEGORIES = listOf(
    CategoryOut("food", "Eating out", "🍜", true),
    CategoryOut("transport", null, null, true),
    CategoryOut("bills", null, null, true),
    CategoryOut("c1a2b3c4", "Coffee", "☕", false),
    CategoryOut("other", null, null, true),
)

// September's budgeted spending per category: each row's "Spent … in September" hint.
private val PREVIEW_SEPTEMBER = mapOf(
    "food" to "2740000",
    "bills" to "2500000",
    "transport" to "450000",
    "c1a2b3c4" to "280000",
)

private val PREVIEW_ACTIVE = CurrencyBudget(
    currency = "VND",
    active = true,
    totalLimit = "10500000",
    totalSpent = "5800000",
    remaining = "4700000",
    rows = listOf(
        BudgetRow(category = "food", limit = "3000000", spent = "2600000"),
        BudgetRow(category = "transport", limit = "1000000", spent = "400000"),
        BudgetRow(category = "bills", limit = "5000000", spent = "2500000"),
        BudgetRow(category = "c1a2b3c4", limit = "500000", spent = "300000"),
        BudgetRow(category = "other", limit = "1000000", spent = "0"),
    ),
    fromMonth = "2026-10",
    previousSpent = PREVIEW_SEPTEMBER,
)

private val PREVIEW_SUGGESTED = CurrencyBudget(
    currency = "VND",
    active = false,
    totalLimit = "0",
    totalSpent = "5800000",
    remaining = "0",
    rows = emptyList(),
    suggested = mapOf(
        "food" to "2800000",
        "transport" to "450000",
        "bills" to "2500000",
        "c1a2b3c4" to "280000",
        "other" to "0",
    ),
    previousSpent = PREVIEW_SEPTEMBER,
)

@Preview(name = "Budget editor, light", showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun BudgetEditorPreviewLight() = BudgetEditorPreview(darkTheme = false, budget = PREVIEW_ACTIVE)

@Preview(name = "Budget editor, dark", showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun BudgetEditorPreviewDark() = BudgetEditorPreview(darkTheme = true, budget = PREVIEW_ACTIVE)

/** The first budget for a currency: last month's spending, the banner, no Turn off. */
@Preview(name = "Budget editor, suggested, light", showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun BudgetEditorPreviewSuggestedLight() = BudgetEditorPreview(darkTheme = false, budget = PREVIEW_SUGGESTED)

@Preview(name = "Budget editor, suggested, dark", showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun BudgetEditorPreviewSuggestedDark() = BudgetEditorPreview(darkTheme = true, budget = PREVIEW_SUGGESTED)

@Composable
private fun BudgetEditorPreview(darkTheme: Boolean, budget: CurrencyBudget) {
    SuperinTheme(darkTheme = darkTheme) {
        BudgetEditorSheet(
            currency = budget.currency,
            month = YearMonth.of(2026, 10),
            startDay = 1,
            fromDay = LocalDate.of(2026, 10, 1),
            today = LocalDate.of(2026, 10, 21),
            budget = budget,
            categories = PREVIEW_CATEGORIES,
            draft = BudgetDraft.of(budget, PREVIEW_CATEGORIES),
            onDraft = {},
            dirty = false,
            error = null,
            onSave = {},
            onTurnOff = {}.takeIf { budget.active },
            onManageCategories = {},
            onMonthStart = {},
            onDismiss = {},
        )
    }
}

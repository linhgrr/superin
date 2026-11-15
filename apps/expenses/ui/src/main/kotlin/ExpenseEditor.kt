package com.superin.apps.expenses

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.superin.apps.expenses.generated.CategoryIn
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.ExpenseUpdate
import com.superin.apps.expenses.generated.FundOption
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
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
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Currency
import java.util.Locale

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val ScreenEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/**
 * What the editor's fields hold, as typed. [Serializable] so [ExpensesScreen] keeps it across a
 * rotation with a plain `rememberSaveable`: every field is a String, an enum or a LocalDate.
 */
internal data class ExpenseDraft(
    val amount: String,
    val currency: String,
    val title: String,
    val category: String,
    val day: LocalDate,
    // The goal that pays for it (spec §1.2), or null.
    val fund: String? = null,
) : Serializable {
    private val parsed: BigDecimal? get() = typedAmount(amount)

    // The server's bounds (apps/expenses/service/models.py): an Amount (IncomeLogic.kt isAmount); a 1..120 title.
    val isValid: Boolean
        get() = parsed?.isAmount() == true &&
            title.trim().length in 1..120 &&
            CURRENCY.matches(currency)

    fun toInputOrNull(): ExpenseIn? = if (isValid) toInput() else null

    /**
     * Every field, so an edit is one PATCH; the server only sets what it is given. `fund` goes too, null included:
     * a null is what clears it (spec §1.2, ruling 1).
     */
    fun toUpdate(): ExpenseUpdate = toInput().let {
        ExpenseUpdate(
            fund = fund,
            amount = it.amount,
            currency = it.currency,
            title = it.title,
            category = category,
            spentOn = it.spentOn,
        )
    }

    fun toInput(): ExpenseIn = ExpenseIn(
        amount = parsed!!.toPlainString(),
        currency = currency,
        title = title.trim(),
        category = category,
        spentOn = day.toString(),
        fund = fund,
    )

    /**
     * Another currency (spec §1.2, ruling 9): a fund in another currency cannot pay for the expense, so it goes, and
     * so does one deleted since. The same currency again changes nothing.
     */
    fun withCurrency(code: String, funds: List<FundOption>): ExpenseDraft = if (code == currency) {
        this
    } else {
        copy(currency = code, fund = fund?.takeIf { id -> fundsIn(funds, code).any { it.id == id } })
    }

    companion object {
        private val CURRENCY = Regex("^[A-Z]{3}$")

        /**
         * [e] as the editor opens it. A category missing from [categories] was deleted while the month
         * was loaded: the server has moved the expense to Other, so the draft says so too, a chip is
         * selected, and Save does not send a dead key. Its fund is kept as it is, a deleted one included.
         */
        fun of(e: ExpenseOut, categories: List<CategoryOut>) = ExpenseDraft(
            e.amount,
            e.currency,
            e.title,
            // An empty list is no evidence: nothing loaded says the key is gone.
            e.category.takeIf { key -> categories.isEmpty() || categories.any { it.key == key } } ?: OTHER_KEY,
            LocalDate.parse(e.spentOn),
            e.fund,
        )
    }
}

/** The user's funds an expense in [currency] may be paid from (spec §4.5), reached ones included. */
internal fun fundsIn(funds: List<FundOption>, currency: String): List<FundOption> =
    funds.filter { it.currency == currency }

/** [recent] = currencies of the loaded month, newest expense first. */
internal fun defaultCurrency(recent: List<String>, locale: Locale): String =
    recent.firstOrNull() ?: runCatching { Currency.getInstance(locale).currencyCode }.getOrNull() ?: "USD"

/**
 * A new expense's currency: the chip on screen, so the expense lands in the list being looked at; else
 * [defaultCurrency]. [selected] is null only with no chips, as on a month with no spending and no budget.
 */
internal fun newExpenseCurrency(selected: String?, recent: List<String>, locale: Locale): String =
    selected ?: defaultCurrency(recent, locale)

/**
 * The currency dropdown: the month's [currencies] (the chips, the selected one among them), the
 * locale's, and the draft's own, which an edit must still offer (spec §2.4).
 */
internal fun currencyOptions(currencies: List<String>, draftCurrency: String, locale: Locale): List<String> =
    (currencies + defaultCurrency(emptyList(), locale) + draftCurrency).distinct()

/**
 * A new expense's day: today in the current month; in a past one, its last day, so the expense lands
 * in the month on screen instead of vanishing into today's. [toDay] is that last day as the server cuts
 * the month from the user's start day (pay-period spec §5.5); null, from an older server, is the
 * calendar month's. Compared with today rather than by key: a month starting on the 15th is current
 * while its key's calendar month is past.
 */
internal fun newExpenseDay(viewed: YearMonth, toDay: LocalDate?, today: LocalDate): LocalDate =
    minOf(toDay ?: viewed.atEndOfMonth(), today)

/**
 * The expense editor, one sheet for adding and editing, in NotesEditorSheet's shape: the draft
 * lives in [ExpensesScreen], which decides what Save and Delete call.
 *
 * @param currencies the month's currencies; the dropdown adds the locale's and the draft's own.
 * @param categories the user's categories, the chips in their order.
 * @param funds every goal of the user's; the fund row offers those in the draft's currency (spec §4.5).
 * @param canAddCategory whether the chips end with "＋ Add" (the server's rollout switch).
 * @param onAddCategory creates one from the inline row; its callback gets the stored category,
 *   which the draft then selects.
 * @param today the latest date the picker offers: an expense is something already spent.
 * @param error the failure standing over the list, drawn here because the scrim hides the
 *   screen's own snackbar. [ExpensesScreen] passes it only once Save or Delete was tried.
 * @param onDelete null for a new expense, which has nothing stored to delete.
 */
@Composable
internal fun ExpenseEditorSheet(
    editing: Boolean,
    draft: ExpenseDraft,
    onDraft: (ExpenseDraft) -> Unit,
    dirty: Boolean,
    currencies: List<String>,
    categories: List<CategoryOut>,
    funds: List<FundOption>,
    canAddCategory: Boolean,
    onAddCategory: (CategoryIn, (CategoryOut) -> Unit) -> Unit,
    today: LocalDate,
    error: UserMessage?,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var picking by rememberSaveable { mutableStateOf(false) }
    // The inline "＋ Add" row: open or not, and what it holds. Sheets never stack (spec §1.5).
    var adding by rememberSaveable { mutableStateOf(false) }
    var newName by rememberSaveable { mutableStateOf("") }
    var newEmoji by rememberSaveable { mutableStateOf("") }
    // The create answers after a round trip: select the new key on the draft as it is then, not as it was.
    val currentDraft by rememberUpdatedState(draft)

    // A half-typed new category is an edit too: leaving asks before throwing it away. Only while its
    // row shows: a name left in a closed row is not on screen, so it is not the user's to lose.
    val typingCategory = adding && canAddCategory && newName.isNotBlank()
    SuperinEditorSheet(dirty = dirty || typingCategory, onDismiss = onDismiss) {
        // No horizontal padding of its own: the inset groups pad the screen margin themselves.
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                // Kept: the sheet is its own window, outside the accessory's union rule (spec §2).
                .imePadding()
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(if (editing) R.string.expenses_editor_edit else R.string.expenses_editor_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = ScreenEdge.semantics { heading() },
            )

            // Fields inside an inset group with no outline (spec §4 editor sheets).
            InsetGroup {
                TextField(
                    value = draft.amount,
                    onValueChange = { onDraft(draft.copy(amount = it)) },
                    label = { Text(stringResource(R.string.expenses_field_amount)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                    visualTransformation = remember(locale) { AmountGrouping(locale) },
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                InsetSeparator()
                CurrencyField(
                    selected = draft.currency,
                    options = currencyOptions(currencies, draft.currency, locale),
                    onSelect = { onDraft(draft.withCurrency(it, funds)) },
                )
                InsetSeparator()
                TextField(
                    value = draft.title,
                    onValueChange = { onDraft(draft.copy(title = it)) },
                    label = { Text(stringResource(R.string.expenses_field_title)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text(
                stringResource(R.string.expenses_field_category),
                style = MaterialTheme.typography.labelLarge,
                modifier = ScreenEdge,
            )
            // Wrapping, not scrolling, as ReminderEditor's weekday chips: seven never hide off-screen.
            FlowRow(
                ScreenEdge.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                // Each chip's 48 dp layout box keeps wrapped rows apart; xs adds a little air (CapsuleChip's KDoc).
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                categories.forEach { category ->
                    val look = lookOf(category.key, categories)
                    CapsuleChip(
                        selected = draft.category == category.key,
                        onClick = { onDraft(draft.copy(category = category.key)) },
                        label = look.label,
                        singleChoice = true,
                        leadingIcon = { ChipGlyph(look) },
                    )
                }
                if (canAddCategory) {
                    CapsuleChip(selected = adding, onClick = { adding = !adding }, label = addCategoryLabel())
                }
            }

            // Inside the same sheet, under the chips: a new category's emoji and name.
            AnimatedRow(Unit.takeIf { adding && canAddCategory }) {
                InsetGroup {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EmojiField(newEmoji, { newEmoji = it }, DefaultCategory.Other.icon)
                        TextField(
                            value = newName,
                            onValueChange = { newName = it },
                            label = { Text(stringResource(R.string.expenses_category_field_name)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = ImeAction.Done,
                            ),
                            colors = insetFieldColors(),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                onAddCategory(CategoryIn(newName.trim(), newEmoji.ifEmpty { null })) { created ->
                                    onDraft(currentDraft.copy(category = created.key))
                                    adding = false
                                    newName = ""
                                    newEmoji = ""
                                }
                            },
                            enabled = newName.isNotBlank(),
                            colors = ButtonDefaults.textButtonColors().animatedEnabled(newName.isNotBlank()),
                            modifier = Modifier.padding(end = Spacing.xs),
                        ) { Text(stringResource(R.string.expenses_category_add)) }
                    }
                }
            }

            // No spacedBy here: the row below brings its own gap, so the gap opens and closes
            // with it instead of hopping at either end of the animation.
            Column(Modifier.fillMaxWidth()) {
                // From a fund (spec §4.5, ruling 9): while the user has one in this currency, or the expense names one.
                // FundChips brings its own bottom gap, so the gap opens and closes with the row.
                val offered = fundsIn(funds, draft.currency)
                AnimatedRow(offered.takeIf { it.isNotEmpty() || draft.fund != null }) { shown ->
                    FundChips(shown, draft.fund, onPick = { onDraft(draft.copy(fund = it)) })
                }
                DateFieldRow(draft.day) { picking = true }
                AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, ScreenEdge) }
            }

            Row(ScreenEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                onDelete?.let { delete ->
                    TextButton(
                        onClick = delete,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.expenses_delete)) }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = onSave, enabled = draft.isValid, shape = PillShape) {
                    Text(stringResource(R.string.expenses_save))
                }
            }
        }
    }

    if (picking) {
        ExpenseDatePickerDialog(
            initial = draft.day,
            today = today,
            onDismiss = { picking = false },
            onPick = {
                onDraft(draft.copy(day = it))
                picking = false
            },
        )
    }
}

/** A sheet's date row (the expense editor's and the income sheet's): the label, then the date in the tint; a tap picks. */
@Composable
internal fun DateFieldRow(day: LocalDate, onClick: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    InsetGroup {
        Row(
            Modifier
                .fillMaxWidth()
                // Role.Button: not one by shape, but it opens a picker like one.
                .clickable(role = Role.Button, onClick = onClick)
                // Inside the clickable, so the whole 48dp it reserves is the touch target.
                .minimumInteractiveComponentSize()
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.expenses_field_date), style = MaterialTheme.typography.bodyLarge)
            Text(
                day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** A chip's leading glyph at the chip's icon size; an emoji sized to match rather than at titleMedium. */
@Composable
private fun ChipGlyph(look: CategoryLook) {
    if (look.emoji != null) {
        Text(look.emoji, style = MaterialTheme.typography.labelLarge)
    } else {
        CategoryGlyph(look, Modifier.size(FilterChipDefaults.IconSize))
    }
}

/**
 * The editor's "From a fund" row (spec §4.5, ruling 9): None, then each fund in the expense's currency, as the category
 * chips. A fund no longer offered (its goal deleted) stays as a selected "Deleted fund" chip until another chip is
 * picked, then fades out.
 */
@Composable
private fun FundChips(offered: List<FundOption>, selected: String?, onPick: (String?) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Text(
            stringResource(R.string.expenses_fund_field),
            style = MaterialTheme.typography.labelLarge,
            modifier = ScreenEdge,
        )
        // The chips swap with the currency, or when a reload adds or drops a fund: the old set fades out as the new one
        // fades in, and the row's height follows.
        AnimatedContent(
            offered,
            transitionSpec = {
                fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                    SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
            },
            label = "fundChips",
        ) { shown ->
            FlowRow(
                Modifier.semanticsOnlyWhen(shown == offered).then(ScreenEdge).fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                CapsuleChip(
                    selected = selected == null,
                    onClick = { if (shown == offered) onPick(null) },
                    label = stringResource(R.string.expenses_fund_none),
                    singleChoice = true,
                )
                shown.forEach { fund ->
                    CapsuleChip(
                        selected = selected == fund.id,
                        onClick = { if (shown == offered) onPick(fund.id) },
                        label = fund.name,
                        singleChoice = true,
                        // Decorative: the name is the chip's label.
                        leadingIcon = {
                            Text(
                                fund.emoji ?: GOAL_GLYPH,
                                Modifier.clearAndSetSemantics {},
                                style = MaterialTheme.typography.labelLarge,
                            )
                        },
                    )
                }
                // RowScope's AnimatedVisibility: it fades and narrows out, and the chips after it slide.
                AnimatedVisibility(selected != null && shown.none { it.id == selected }) {
                    CapsuleChip(
                        // Its colour fades with the shrink once another chip is picked: never two selected.
                        selected = selected != null && shown.none { it.id == selected },
                        // Already the pick: tapping it changes nothing (the server never re-checks it, ruling 3).
                        onClick = {},
                        label = stringResource(R.string.expenses_fund_deleted),
                        singleChoice = true,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CurrencyField(selected: String, options: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        TextField(
            value = selected,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.expenses_field_currency)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = insetFieldColors(),
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { code ->
                DropdownMenuItem(
                    text = { Text(code) },
                    onClick = {
                        onSelect(code)
                        expanded = false
                    },
                )
            }
        }
    }
}

/**
 * The DatePicker speaks UTC midnights, so the LocalDate goes through UTC both ways. No day after [today] unless
 * [allowFuture] (a loan's due date), and none before [earliest] when one is given (a repayment, never before its loan).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpenseDatePickerDialog(
    initial: LocalDate,
    today: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
    earliest: LocalDate? = null,
    allowFuture: Boolean = false,
) {
    val todayMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val earliestMillis = earliest?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        // An expense is money already spent; a loan's date and its repayments too. A due date is any day.
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = (allowFuture || utcTimeMillis <= todayMillis) &&
                (earliestMillis == null || utcTimeMillis >= earliestMillis)

            override fun isSelectableYear(year: Int) =
                (allowFuture || year <= today.year) && (earliest == null || year >= earliest.year)
        },
    )
    // Confirm reuses Save, as ReminderEditor's picker does; back or a tap outside cancels.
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
            ) { Text(stringResource(R.string.expenses_save)) }
        },
    ) { DatePicker(state = state) }
}

@Preview(name = "Expense editor, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpenseEditorPreviewLight() = ExpenseEditorPreview(darkTheme = false)

@Preview(name = "Expense editor, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpenseEditorPreviewDark() = ExpenseEditorPreview(darkTheme = true)

/** A save that failed: the message inside the sheet, with the draft still in the fields. */
@Preview(name = "Expense editor, save failed", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpenseEditorPreviewFailing() =
    ExpenseEditorPreview(darkTheme = false, error = UserMessage(R.string.expenses_not_found))

@Composable
private fun ExpenseEditorPreview(darkTheme: Boolean, error: UserMessage? = null) {
    SuperinTheme(darkTheme = darkTheme) {
        ExpenseEditorSheet(
            editing = true,
            draft = ExpenseDraft("14.50", "USD", "Lunch", "food", LocalDate.of(2026, 10, 5), fund = "g1"),
            onDraft = {},
            dirty = false,
            currencies = listOf("USD", "VND"),
            categories = listOf(
                CategoryOut("food", null, null, true),
                CategoryOut("c1a2b3c4", "Coffee", "☕", false),
                CategoryOut("other", null, null, true),
            ),
            funds = listOf(FundOption("g1", "Trip", null, "USD"), FundOption("g2", "Tết", "🧧", "VND")),
            canAddCategory = true,
            onAddCategory = { _, _ -> },
            today = LocalDate.of(2026, 10, 5),
            error = error,
            onSave = {},
            onDelete = {},
            onDismiss = {},
        )
    }
}

package com.superin.apps.expenses

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.ExpenseUpdate
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.io.Serializable
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Currency
import java.util.Locale

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val ScreenEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/** A row that comes and goes (the inline error) eases in and out with the app's motion. */
private val RowEnter = fadeIn(Motion.fast()) + expandVertically(Motion.medium(IntSize.VisibilityThreshold))
private val RowExit = fadeOut(Motion.fast()) + shrinkVertically(Motion.medium(IntSize.VisibilityThreshold))

/**
 * What the editor's fields hold, as typed. [Serializable] so [ExpensesScreen] keeps it across a
 * rotation with a plain `rememberSaveable`: every field is a String, an enum or a LocalDate.
 */
internal data class ExpenseDraft(
    val amount: String,
    val currency: String,
    val title: String,
    val category: ExpenseCategory,
    val day: LocalDate,
) : Serializable {
    private val parsed: BigDecimal? get() = amount.trim().replace(',', '.').toBigDecimalOrNull()

    // The server's bounds (apps/expenses/service/models.py): > 0, 2 decimals, 12 digits; a 1..120 title.
    val isValid: Boolean
        get() = parsed?.let { it.signum() > 0 && it.scale() <= 2 && it.precision() - it.scale() <= 10 } == true &&
            title.trim().length in 1..120 &&
            CURRENCY.matches(currency)

    fun toInputOrNull(): ExpenseIn? = if (isValid) toInput() else null

    /** Every field, so an edit is one PATCH; the server only sets what it is given. */
    fun toUpdate(): ExpenseUpdate = toInput().let {
        ExpenseUpdate(
            amount = it.amount,
            currency = it.currency,
            title = it.title,
            category = ExpenseUpdate.Category.entries.first { c -> c.value == category.wire },
            spentOn = it.spentOn,
        )
    }

    fun toInput(): ExpenseIn = ExpenseIn(
        amount = parsed!!.toPlainString(),
        currency = currency,
        title = title.trim(),
        category = ExpenseIn.Category.entries.first { it.value == category.wire },
        spentOn = day.toString(),
    )

    companion object {
        private val CURRENCY = Regex("^[A-Z]{3}$")

        fun of(e: ExpenseOut) = ExpenseDraft(
            e.amount,
            e.currency,
            e.title,
            ExpenseCategory.of(e.category.value),
            LocalDate.parse(e.spentOn),
        )
    }
}

/** [recent] = currencies of the loaded month, newest expense first. */
internal fun defaultCurrency(recent: List<String>, locale: Locale): String =
    recent.firstOrNull() ?: runCatching { Currency.getInstance(locale).currencyCode }.getOrNull() ?: "USD"

/**
 * The expense editor, one sheet for adding and editing, in NotesEditorSheet's shape: the draft
 * lives in [ExpensesScreen], which decides what Save and Delete call.
 *
 * @param currencies the month's currencies; the dropdown adds the locale's and the draft's own.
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
    today: LocalDate,
    error: UserMessage?,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var picking by rememberSaveable { mutableStateOf(false) }

    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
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
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                InsetSeparator()
                CurrencyField(
                    selected = draft.currency,
                    // The month's, the locale's, and the draft's own, which an edit must still offer (spec §2.4).
                    options = (currencies + defaultCurrency(emptyList(), locale) + draft.currency).distinct(),
                    onSelect = { onDraft(draft.copy(currency = it)) },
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
                ScreenEdge.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                // Kept, so two wrapped rows of capsules never touch, whatever the chip's touch box does.
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                ExpenseCategory.entries.forEach { category ->
                    CapsuleChip(
                        selected = draft.category == category,
                        onClick = { onDraft(draft.copy(category = category)) },
                        label = stringResource(category.label),
                        leadingIcon = {
                            Icon(
                                painterResource(category.icon),
                                contentDescription = null,
                                Modifier.size(FilterChipDefaults.IconSize),
                            )
                        },
                    )
                }
            }

            InsetGroup {
                Row(
                    Modifier
                        .fillMaxWidth()
                        // Role.Button: not one by shape, but it opens a picker like one.
                        .clickable(role = Role.Button) { picking = true }
                        // Inside the clickable, so the whole 48dp it reserves is the touch target.
                        .minimumInteractiveComponentSize()
                        .padding(horizontal = Spacing.base, vertical = Spacing.sm),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.expenses_field_date), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        draft.day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            AnimatedVisibility(error != null, enter = RowEnter, exit = RowExit) {
                error?.let { SuperinInlineError(it, ScreenEdge) }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurrencyField(selected: String, options: List<String>, onSelect: (String) -> Unit) {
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

/** The DatePicker speaks UTC midnights, so the LocalDate goes through UTC both ways. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpenseDatePickerDialog(
    initial: LocalDate,
    today: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
) {
    val todayMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        // No future dates: an expense is money already spent.
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= todayMillis

            override fun isSelectableYear(year: Int) = year <= today.year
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
            draft = ExpenseDraft("14.50", "USD", "Lunch", ExpenseCategory.Food, LocalDate.of(2026, 10, 5)),
            onDraft = {},
            dirty = false,
            currencies = listOf("USD", "VND"),
            today = LocalDate.of(2026, 10, 5),
            error = error,
            onSave = {},
            onDelete = {},
            onDismiss = {},
        )
    }
}

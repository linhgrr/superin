package com.superin.apps.expenses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.LocalDate

private val SheetEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/**
 * The income sheet (spec §4.4), one sheet for adding and editing: amount, currency and source, the date, then Delete and
 * Save. The draft lives in [ExpensesScreen], which decides what Save and Delete call.
 *
 * @param currencies the month's currencies; the dropdown adds the locale's and the draft's own.
 * @param today the latest date the picker offers: an income is money already received.
 * @param error the failure standing over the list, drawn here because the scrim hides the screen's own snackbar.
 *   [ExpensesScreen] passes it only once Save or Delete was tried.
 * @param onDelete null for a new income, and for one no longer in the loaded month.
 */
@Composable
internal fun IncomeSheet(
    editing: Boolean,
    draft: IncomeDraft,
    onDraft: (IncomeDraft) -> Unit,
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
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(if (editing) R.string.expenses_income_edit else R.string.expenses_income_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = SheetEdge.semantics { heading() },
            )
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
                    onSelect = { onDraft(draft.copy(currency = it)) },
                )
                InsetSeparator()
                TextField(
                    value = draft.title,
                    onValueChange = { onDraft(draft.copy(title = it)) },
                    label = { Text(stringResource(R.string.expenses_income_field_title)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // No spacedBy here: the error row brings its own gap, so it opens and closes with the row.
            Column(Modifier.fillMaxWidth()) {
                DateFieldRow(draft.day) { picking = true }
                AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, SheetEdge) }
            }
            Row(SheetEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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

@Preview(name = "Income sheet, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IncomeSheetPreviewLight() = IncomeSheetPreview(darkTheme = false)

@Preview(name = "Income sheet, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IncomeSheetPreviewDark() = IncomeSheetPreview(darkTheme = true)

@Composable
private fun IncomeSheetPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        IncomeSheet(
            editing = true,
            draft = IncomeDraft("20000000", "VND", "Lương", LocalDate.of(2026, 10, 5)),
            onDraft = {},
            dirty = false,
            currencies = listOf("VND", "USD"),
            today = LocalDate.of(2026, 10, 21),
            error = null,
            onSave = {},
            onDelete = {},
            onDismiss = {},
        )
    }
}

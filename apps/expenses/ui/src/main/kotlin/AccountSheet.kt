package com.superin.apps.expenses

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.CapsuleSegmentedControl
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
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val AccountEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/**
 * The account sheet (spec §4.3), one for adding and editing, in ExpenseEditorSheet's shape: the draft lives in
 * [ExpensesScreen], which decides what Save and Delete call.
 *
 * @param currencies offered when creating; the dropdown adds the locale's and the draft's own. An account's
 *   currency is fixed, so editing shows no currency field.
 * @param today the latest as-of date the picker offers: a balance is never from the future.
 * @param focusBalance a row's tap opens on the balance, the field most often changed.
 * @param error the Assets view's failure, drawn here because the scrim hides the screen's snackbar.
 * @param onDelete null for a new account; asks first, naming [deleteName].
 */
@Composable
internal fun AccountSheet(
    editing: Boolean,
    draft: AccountDraft,
    onDraft: (AccountDraft) -> Unit,
    dirty: Boolean,
    currencies: List<String>,
    today: LocalDate,
    focusBalance: Boolean,
    error: UserMessage?,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    deleteName: String,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var picking by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val balanceFocus = remember { FocusRequester() }
    // A row opens on its balance selected, so typing replaces the old figure instead of prepending to it.
    var balanceField by remember {
        val end = draft.balance.length
        mutableStateOf(TextFieldValue(draft.balance, if (focusBalance) TextRange(0, end) else TextRange(end)))
    }
    // The draft stays the truth: a balance it holds that the field didn't type shows with the caret at its end.
    val balanceShown = if (balanceField.text == draft.balance) {
        balanceField
    } else {
        TextFieldValue(draft.balance, TextRange(draft.balance.length))
    }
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
                stringResource(if (editing) R.string.expenses_account_edit else R.string.expenses_account_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = AccountEdge.semantics { heading() },
            )
            CapsuleSegmentedControl(
                listOf(
                    stringResource(R.string.expenses_account_kind_asset),
                    stringResource(R.string.expenses_account_kind_debt),
                ),
                selectedIndex = if (draft.kind == DEBT) 1 else 0,
                onSelect = { onDraft(draft.withKind(if (it == 1) DEBT else ASSET)) },
                modifier = AccountEdge,
                role = Role.RadioButton,
            )
            Text(
                stringResource(R.string.expenses_account_field_type),
                style = MaterialTheme.typography.labelLarge,
                modifier = AccountEdge,
            )
            // The chips swap with the kind: the old set fades out as the new one fades in.
            AnimatedContent(
                draft.kind,
                transitionSpec = {
                    fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                        SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                },
                label = "types",
            ) { kind ->
                FlowRow(
                    Modifier.semanticsOnlyWhen(kind == draft.kind).then(AccountEdge).fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    typesOf(kind).forEach { type ->
                        CapsuleChip(
                            selected = draft.type == type,
                            onClick = { onDraft(draft.copy(type = type)) },
                            label = stringResource(typeLabel(type)),
                            singleChoice = true,
                            leadingIcon = {
                                Text(accountGlyph(kind, type), style = MaterialTheme.typography.labelLarge)
                            },
                        )
                    }
                }
            }

            InsetGroup {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Empty is the type's glyph, which the placeholder shows (plan 1 deviation 7).
                    EmojiField(
                        draft.emoji,
                        { onDraft(draft.copy(emoji = it)) },
                        placeholder = {
                            Text(accountGlyph(draft.kind, draft.type), style = MaterialTheme.typography.titleLarge)
                        },
                    )
                    TextField(
                        value = draft.name,
                        onValueChange = { onDraft(draft.copy(name = it)) },
                        label = { Text(stringResource(R.string.expenses_account_field_name)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Next,
                        ),
                        colors = insetFieldColors(),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (!editing) {
                    InsetSeparator()
                    CurrencyField(
                        selected = draft.currency,
                        options = currencyOptions(currencies, draft.currency, locale),
                        onSelect = { onDraft(draft.copy(currency = it)) },
                    )
                }
                InsetSeparator()
                TextField(
                    value = balanceShown,
                    onValueChange = {
                        balanceField = it
                        if (it.text != draft.balance) onDraft(draft.copy(balance = it.text))
                    },
                    label = { Text(stringResource(R.string.expenses_account_field_balance)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    visualTransformation = remember(locale) { AmountGrouping(locale) },
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth().focusRequester(balanceFocus),
                )
            }

            // No spacedBy here: the error row brings its own gap, so it opens and closes with it.
            Column(Modifier.fillMaxWidth()) {
                InsetGroup {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            // Role.Button: not one by shape, but it opens a picker like one.
                            .clickable(role = Role.Button) { picking = true }
                            .minimumInteractiveComponentSize()
                            .padding(horizontal = Spacing.base, vertical = Spacing.sm),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.expenses_account_field_as_of),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            draft.asOf.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, AccountEdge) }
            }

            Row(AccountEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(
                        onClick = { confirming = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.expenses_account_delete)) }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = onSave, enabled = draft.isValid, shape = PillShape) {
                    Text(stringResource(R.string.expenses_save))
                }
            }
        }
        // In the sheet's content, so the field exists when focus is asked for.
        LaunchedEffect(Unit) { if (focusBalance) balanceFocus.requestFocus() }
    }

    if (picking) {
        ExpenseDatePickerDialog(
            initial = draft.asOf,
            today = today,
            onDismiss = { picking = false },
            onPick = {
                onDraft(draft.copy(asOf = it))
                picking = false
            },
        )
    }

    if (confirming && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.expenses_account_delete_title, deleteName)) },
            text = { Text(stringResource(R.string.expenses_account_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onDelete()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.expenses_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.expenses_cancel)) }
            },
        )
    }
}

@Preview(name = "Account sheet, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AccountSheetPreviewLight() = AccountSheetPreview(darkTheme = false)

@Preview(name = "Account sheet, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AccountSheetPreviewDark() = AccountSheetPreview(darkTheme = true)

/** A save that failed: the message inside the sheet, with the draft still in the fields. */
@Preview(name = "Account sheet, save failed", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AccountSheetPreviewFailing() =
    AccountSheetPreview(darkTheme = false, error = UserMessage(R.string.expenses_future_date))

@Composable
private fun AccountSheetPreview(darkTheme: Boolean, error: UserMessage? = null) {
    val today = LocalDate.of(2026, 10, 5)
    SuperinTheme(darkTheme = darkTheme) {
        AccountSheet(
            editing = false,
            draft = AccountDraft(ASSET, "bank", "", "VCB", "VND", "12000000", today),
            onDraft = {},
            dirty = false,
            currencies = listOf("VND", "USD"),
            today = today,
            focusBalance = false,
            error = error,
            onSave = {},
            onDelete = null,
            deleteName = "",
            onDismiss = {},
        )
    }
}

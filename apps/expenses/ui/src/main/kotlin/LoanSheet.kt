package com.superin.apps.expenses

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.CapsuleSegmentedControl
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import com.superin.platform.sdk.R as SdkR

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val LoanEdge = Modifier.padding(horizontal = Spacing.screenMargin)

// Which date the picker is choosing: the loan's, the due date, or (0 and up) the repayment at that index.
private const val PICK_DATE = -1
private const val PICK_DUE = -2

/**
 * The loan sheet (spec §4.4), one for adding and editing, in AccountSheet's shape: the draft lives in
 * [ExpensesScreen], which decides what Save and Delete call. Save sends the whole loan.
 *
 * @param currencies offered in the currency field, which an edit may change too (plan 2 deviation 10).
 * @param people the user's people, newest first: the person field suggests from them.
 * @param today the latest day the loan's date and a repayment's may be, and what "＋ Add repayment" dates.
 * @param error the Assets view's failure, drawn here because the scrim hides the screen's snackbar.
 * @param onSave gets the loan to save: the draft without any repayment whose row is still leaving, so a Save during
 *   that exit never sends what the user just removed.
 * @param onDelete null for a new loan; asks first, naming [deleteName].
 */
@Composable
internal fun LoanSheet(
    editing: Boolean,
    draft: LoanDraft,
    onDraft: (LoanDraft) -> Unit,
    dirty: Boolean,
    currencies: List<String>,
    people: List<String>,
    today: LocalDate,
    error: UserMessage?,
    onSave: (LoanDraft) -> Unit,
    onDelete: (() -> Unit)?,
    deleteName: String,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val dates = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    // The date being picked (PICK_DATE, PICK_DUE, or a repayment's index); null while no picker is open.
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val suggestions = remember(people, draft.person) { personSuggestions(people, draft.person) }
    // A stable id per repayment row, so a row keeps its state and animates in and out as others come and go. The rows
    // the sheet opened with take 0 until [openRows]; later ones count up from there.
    val openRows = rememberSaveable { draft.repayments.size }
    var rowKeys by rememberSaveable { mutableStateOf(List(draft.repayments.size) { it }) }
    var nextRowId by rememberSaveable { mutableIntStateOf(openRows) }
    val rowIds = if (rowKeys.size == draft.repayments.size) rowKeys else List(draft.repayments.size) { it }
    // The rows whose exit is running, by id: removing one while another is still leaving keeps both leaving.
    var leaving by remember { mutableStateOf(emptySet<Int>()) }
    // What Save validates and sends: nothing that is leaving, though its row is still drawn for the exit.
    val live = draft.copy(repayments = draft.repayments.filterIndexed { i, _ -> rowIds[i] !in leaving })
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
                stringResource(if (editing) R.string.expenses_loan_edit else R.string.expenses_loan_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = LoanEdge.semantics { heading() },
            )
            CapsuleSegmentedControl(
                listOf(
                    stringResource(R.string.expenses_loan_direction_lend),
                    stringResource(R.string.expenses_loan_direction_borrow),
                ),
                selectedIndex = if (draft.direction == BORROWED) 1 else 0,
                onSelect = { onDraft(draft.copy(direction = if (it == 1) BORROWED else LENT)) },
                modifier = LoanEdge,
                role = Role.RadioButton,
            )
            // No spacedBy: the suggestions bring their own gap, so it opens and closes with them.
            Column(Modifier.fillMaxWidth()) {
                InsetGroup {
                    TextField(
                        value = draft.person,
                        onValueChange = { onDraft(draft.copy(person = it)) },
                        label = { Text(stringResource(R.string.expenses_loan_field_person)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Next,
                        ),
                        colors = insetFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                AnimatedRow(suggestions.ifEmpty { null }, topGap = Spacing.sm) { names ->
                    FlowRow(
                        LoanEdge.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        names.forEach { name ->
                            CapsuleChip(
                                selected = false,
                                onClick = { onDraft(draft.copy(person = name)) },
                                label = name,
                            )
                        }
                    }
                }
            }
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
                // On an edit too: PUT takes the whole loan, and a loan is no account (deviation 10).
                CurrencyField(
                    selected = draft.currency,
                    options = currencyOptions(currencies, draft.currency, locale),
                    onSelect = { onDraft(draft.copy(currency = it)) },
                )
                InsetSeparator()
                TextField(
                    value = draft.note,
                    onValueChange = { onDraft(draft.copy(note = it)) },
                    label = { Text(stringResource(R.string.expenses_loan_field_note)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            InsetGroup {
                DateRow(
                    stringResource(R.string.expenses_field_date),
                    draft.date.format(dates),
                    onClick = { picking = PICK_DATE },
                )
                InsetSeparator()
                // Optional: "None" until one is picked, and a remove control once it is (deviation 10).
                DateRow(
                    stringResource(R.string.expenses_loan_field_due),
                    draft.due?.format(dates) ?: stringResource(R.string.expenses_loan_due_none),
                    onClick = { picking = PICK_DUE },
                    onClear = { onDraft(draft.copy(due = null)) }.takeIf { draft.due != null },
                    clearLabel = stringResource(R.string.expenses_loan_due_remove),
                )
            }
            Text(
                stringResource(R.string.expenses_loan_repayments),
                style = MaterialTheme.typography.labelLarge,
                modifier = LoanEdge,
            )
            // No spacedBy here: the error row brings its own gap, so it opens and closes with it.
            Column(Modifier.fillMaxWidth()) {
                // The group grows and shrinks as repayments come and go (spec §4.6).
                InsetGroup(Modifier.animateContentSize()) {
                    draft.repayments.forEachIndexed { i, r ->
                        val id = rowIds[i]
                        // Keyed: a removal never moves a row's field state onto the next row.
                        key(id) {
                            RepaymentSlot(
                                r,
                                index = i,
                                dates,
                                locale,
                                enteredAtOpen = id < openRows,
                                leaving = id in leaving,
                                onAmount = { onDraft(draft.withRepayment(i, r.copy(amount = it))) },
                                onPickDate = { picking = i },
                                // The row leaves first; the draft loses it once it is gone.
                                onRemove = { leaving = leaving + id },
                                onGone = { index ->
                                    onDraft(draft.withoutRepayment(index))
                                    rowKeys = rowIds.filterIndexed { n, _ -> n != index }
                                    leaving = leaving - id
                                },
                            )
                        }
                    }
                    if (draft.repayments.isNotEmpty()) InsetSeparator()
                    SettingsRow(
                        "＋ " + stringResource(R.string.expenses_loan_repayment_add),
                        onClick = {
                            rowKeys = rowIds + nextRowId
                            nextRowId++
                            onDraft(draft.withRepaymentAdded(today))
                        },
                    )
                }
                AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, LoanEdge) }
            }

            Row(LoanEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(
                        onClick = { confirming = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.expenses_loan_delete)) }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = { onSave(live) }, enabled = live.isValid, shape = PillShape) {
                    Text(stringResource(R.string.expenses_save))
                }
            }
        }
    }

    picking?.let { which ->
        val initial = when (which) {
            PICK_DATE -> draft.date
            PICK_DUE -> draft.due ?: today
            else -> draft.repayments.getOrNull(which)?.date ?: today
        }
        ExpenseDatePickerDialog(
            initial = initial,
            today = today,
            onDismiss = { picking = null },
            onPick = { day ->
                val next = when (which) {
                    PICK_DATE -> draft.copy(date = day)
                    PICK_DUE -> draft.copy(due = day)
                    else -> draft.repayments.getOrNull(which)?.let { draft.withRepayment(which, it.copy(date = day)) }
                }
                next?.let(onDraft)
                picking = null
            },
            // A due date may be any day; a repayment is never before its loan (spec §1.3).
            earliest = draft.date.takeIf { which >= 0 },
            allowFuture = which == PICK_DUE,
        )
    }

    if (confirming && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.expenses_loan_delete_title, deleteName)) },
            text = { Text(stringResource(R.string.expenses_loan_delete_body)) },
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

/** A labelled date that opens a picker; with [onClear], a control that takes the date off. */
@Composable
internal fun DateRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    onClear: (() -> Unit)? = null,
    clearLabel: String? = null,
) {
    // The clear control fades and grows in and out; it is held while it leaves, and the end padding eases with it.
    val held = remember { mutableStateOf(onClear) }
    if (onClear != null) held.value = onClear
    val end by animateDpAsState(if (onClear == null) Spacing.base else 0.dp, Motion.fast(), label = "dateEnd")
    Row(
        Modifier
            .fillMaxWidth()
            // Role.Button: not one by shape, but it opens a picker like one.
            .clickable(role = Role.Button, onClick = onClick)
            .minimumInteractiveComponentSize()
            .padding(start = Spacing.base, end = end),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        AnimatedVisibility(
            onClear != null,
            enter = fadeIn(Motion.fast()) + expandHorizontally(),
            exit = fadeOut(Motion.fast()) + shrinkHorizontally(),
        ) {
            IconButton(onClick = { held.value?.invoke() }) {
                Icon(painterResource(SdkR.drawable.superin_ic_close), contentDescription = clearLabel)
            }
        }
    }
}

/**
 * A repayment row that eases in when added and out when removed (spec §4.6). Removing only starts the exit
 * ([leaving]); [onGone] runs with the row's current index once it has finished, and takes the repayment off the draft.
 */
@Composable
private fun RepaymentSlot(
    repayment: RepaymentDraft,
    index: Int,
    dates: DateTimeFormatter,
    locale: Locale,
    enteredAtOpen: Boolean,
    leaving: Boolean,
    onAmount: (String) -> Unit,
    onPickDate: () -> Unit,
    onRemove: () -> Unit,
    onGone: (Int) -> Unit,
) {
    // A row the sheet opened with is there at once; one that was added grows in.
    val shown = remember { MutableTransitionState(enteredAtOpen) }
    shown.targetState = !leaving
    val currentIndex by rememberUpdatedState(index)
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(leaving, shown.currentState) {
        if (leaving && !shown.currentState) gone(currentIndex)
    }
    AnimatedVisibility(shown, enter = Motion.rowEnter, exit = Motion.rowExit) {
        Column {
            if (index > 0) InsetSeparator()
            RepaymentRow(repayment, dates, locale, onAmount, onPickDate, onRemove)
        }
    }
}

/** One repayment: its amount, its date (a picker), and a control that takes it off. */
@Composable
private fun RepaymentRow(
    repayment: RepaymentDraft,
    dates: DateTimeFormatter,
    locale: Locale,
    onAmount: (String) -> Unit,
    onPickDate: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextField(
            value = repayment.amount,
            onValueChange = onAmount,
            label = { Text(stringResource(R.string.expenses_field_amount)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            visualTransformation = remember(locale) { AmountGrouping(locale) },
            colors = insetFieldColors(),
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onPickDate) { Text(repayment.date.format(dates)) }
        IconButton(onClick = onRemove) {
            Icon(
                painterResource(SdkR.drawable.superin_ic_close),
                contentDescription = stringResource(R.string.expenses_loan_repayment_remove),
            )
        }
    }
}

@Preview(name = "Loan sheet, light", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun LoanSheetPreviewLight() = LoanSheetPreview(darkTheme = false)

@Preview(name = "Loan sheet, dark", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun LoanSheetPreviewDark() = LoanSheetPreview(darkTheme = true)

/** A save that failed: the message inside the sheet, with the draft still in the fields. */
@Preview(name = "Loan sheet, save failed", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun LoanSheetPreviewFailing() =
    LoanSheetPreview(darkTheme = false, error = UserMessage(R.string.expenses_repay_over))

@Composable
private fun LoanSheetPreview(darkTheme: Boolean, error: UserMessage? = null) {
    val today = LocalDate.of(2026, 10, 5)
    SuperinTheme(darkTheme = darkTheme) {
        LoanSheet(
            editing = true,
            draft = LoanDraft(
                LENT,
                "Nam",
                "5000000",
                "VND",
                LocalDate.of(2026, 9, 1),
                LocalDate.of(2026, 10, 31),
                "",
                listOf(RepaymentDraft("2000000", LocalDate.of(2026, 9, 20))),
            ),
            onDraft = {},
            dirty = false,
            currencies = listOf("VND", "USD"),
            people = listOf("Nam", "Lan"),
            today = today,
            error = error,
            onSave = {},
            onDelete = {},
            deleteName = "Nam",
            onDismiss = {},
        )
    }
}

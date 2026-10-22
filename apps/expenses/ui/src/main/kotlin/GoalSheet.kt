package com.superin.apps.expenses

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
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
import com.superin.apps.expenses.generated.AccountOut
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
import com.superin.platform.sdk.ui.theme.animatedEnabled
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import com.superin.platform.sdk.R as SdkR

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val GoalEdge = Modifier.padding(horizontal = Spacing.screenMargin)

// Which date the picker is choosing: the due date, or (0 and up) the contribution at that index.
private const val PICK_DUE = -1

// A contribution's sign, shown before its amount (deviation 13): symbols, the same in every language.
private const val PLUS = "＋"
private const val MINUS = "−"

/**
 * The goal sheet (spec §4.3), one for adding and editing, in LoanSheet's shape: the draft lives in [ExpensesScreen],
 * which decides what Save and Delete call. Save sends the whole goal (deviation 4).
 *
 * @param accounts every asset account; the account row offers those in the draft's currency.
 * @param currencies offered in the currency field, which only a new goal has: a goal's currency is fixed (spec §1.1).
 * @param today the latest day a contribution may be, what "＋ Add" and "− Take out" date, and what the Tết chip counts
 *   from.
 * @param error the Funds view's failure, drawn here because the scrim hides the screen's snackbar.
 * @param onSave gets the goal to save: the draft without any contribution whose row is still leaving, so a Save during
 *   that exit never sends what the user just removed.
 * @param onDelete null for a new goal; asks first, naming [deleteName].
 * @param spent what the fund has paid for (spentShown), or null to show no line (spec §4.5, ruling 18).
 */
@Composable
internal fun GoalSheet(
    editing: Boolean,
    draft: GoalDraft,
    onDraft: (GoalDraft) -> Unit,
    dirty: Boolean,
    accounts: List<AccountOut>,
    currencies: List<String>,
    today: LocalDate,
    error: UserMessage?,
    onSave: (GoalDraft) -> Unit,
    onDelete: (() -> Unit)?,
    deleteName: String,
    onDismiss: () -> Unit,
    spent: String? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    val dates = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    // The date being picked (PICK_DUE, or a contribution's index); null while no picker is open.
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    // A stable id per contribution row, exactly as LoanSheet's repayments: the rows the sheet opened with take 0 until
    // [openRows]; later ones count up from there.
    val openRows = rememberSaveable { draft.contributions.size }
    var rowKeys by rememberSaveable { mutableStateOf(List(draft.contributions.size) { it }) }
    var nextRowId by rememberSaveable { mutableIntStateOf(openRows) }
    val rowIds = if (rowKeys.size == draft.contributions.size) rowKeys else List(draft.contributions.size) { it }
    // The rows whose exit is running, by id: removing one while another is still leaving keeps both leaving.
    var leaving by remember { mutableStateOf(emptySet<Int>()) }
    // What Save validates and sends: nothing that is leaving, though its row is still drawn for the exit.
    val live = draft.copy(contributions = draft.contributions.filterIndexed { i, _ -> rowIds[i] !in leaving })

    // "＋ Add" and "− Take out" differ only in the sign the new row takes.
    fun addRow(out: Boolean) {
        rowKeys = rowIds + nextRowId
        nextRowId++
        onDraft(draft.withContributionAdded(out, today))
    }
    val tetName = stringResource(R.string.expenses_goal_tet)
    // The Tết chip, while a new goal's name is empty and the table has a Tết ahead (spec §4.3).
    val tet = draft.withTet(tetName, today).takeIf { !editing && draft.name.isBlank() }
    val linkable = linkableAccounts(accounts, draft.currency)
    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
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
                stringResource(if (editing) R.string.expenses_goal_edit else R.string.expenses_goal_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = GoalEdge.semantics { heading() },
            )
            // No spacedBy: the chip brings its own gap, so it opens and closes with it.
            Column(Modifier.fillMaxWidth()) {
                InsetGroup {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Empty is 🎯, which the placeholder shows.
                        EmojiField(
                            draft.emoji,
                            { onDraft(draft.copy(emoji = it)) },
                            placeholder = { Text(GOAL_GLYPH, style = MaterialTheme.typography.titleLarge) },
                        )
                        TextField(
                            value = draft.name,
                            onValueChange = { onDraft(draft.copy(name = it)) },
                            label = { Text(stringResource(R.string.expenses_goal_field_name)) },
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
                            onSelect = { onDraft(draft.withCurrency(it, accounts)) },
                        )
                    }
                    InsetSeparator()
                    TextField(
                        value = draft.target,
                        onValueChange = { onDraft(draft.copy(target = it)) },
                        label = { Text(stringResource(R.string.expenses_goal_field_target)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Done,
                        ),
                        visualTransformation = remember(locale) { AmountGrouping(locale) },
                        colors = insetFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                AnimatedRow(tet, topGap = Spacing.sm) { filled ->
                    Row(GoalEdge.fillMaxWidth()) {
                        CapsuleChip(
                            selected = false,
                            onClick = { onDraft(filled) },
                            label = TET_GLYPH + " " + tetName,
                        )
                    }
                }
            }
            InsetGroup {
                // Optional: "None" until one is picked, and a remove control once it is (spec §4.3).
                DateRow(
                    stringResource(R.string.expenses_goal_field_due),
                    draft.due?.format(dates) ?: stringResource(R.string.expenses_loan_due_none),
                    onClick = { picking = PICK_DUE },
                    onClear = { onDraft(draft.copy(due = null)) }.takeIf { draft.due != null },
                    clearLabel = stringResource(R.string.expenses_goal_due_remove),
                )
            }
            // No spacedBy: the blocks bring their own gap, so it opens and closes with them, not jumps.
            Column(Modifier.fillMaxWidth()) {
                CapsuleSegmentedControl(
                    listOf(
                        stringResource(R.string.expenses_goal_source_manual),
                        stringResource(R.string.expenses_goal_source_account),
                    ),
                    selectedIndex = if (draft.linked) 1 else 0,
                    onSelect = { onDraft(draft.withLinked(it == 1, accounts)) },
                    modifier = GoalEdge,
                    role = Role.RadioButton,
                )
                // From an account: the account row opens under the toggle (spec §4.6).
                AnimatedVisibility(draft.linked, enter = Motion.rowEnter, exit = Motion.rowExit) {
                    InsetGroup(Modifier.padding(top = Spacing.md)) {
                        AccountField(
                            selected = linkable.find { it.id == draft.accountId },
                            options = linkable,
                            onSelect = { onDraft(draft.copy(accountId = it.id)) },
                        )
                    }
                }
                // Manual: the contributions, which the server keeps but ignores while a link holds (spec §1.1).
                AnimatedVisibility(!draft.linked, enter = Motion.rowEnter, exit = Motion.rowExit) {
                    Column(Modifier.padding(top = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        Text(
                            stringResource(R.string.expenses_goal_contributions),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = GoalEdge,
                        )
                        // The group grows and shrinks as rows come and go (spec §4.6).
                        InsetGroup(Modifier.animateContentSize()) {
                            draft.contributions.forEachIndexed { i, c ->
                                val id = rowIds[i]
                                // Keyed: a removal never moves a row's field state onto the next row.
                                key(id) {
                                    ContributionSlot(
                                        c,
                                        index = i,
                                        dates,
                                        locale,
                                        enteredAtOpen = id < openRows,
                                        leaving = id in leaving,
                                        onAmount = { onDraft(draft.withContribution(i, c.copy(amount = it))) },
                                        onPickDate = { picking = i },
                                        // The row leaves first; the draft loses it once it is gone.
                                        onRemove = { leaving = leaving + id },
                                        onGone = { index ->
                                            onDraft(draft.withoutContribution(index))
                                            rowKeys = rowIds.filterIndexed { n, _ -> n != index }
                                            leaving = leaving - id
                                        },
                                    )
                                }
                            }
                            if (draft.contributions.isNotEmpty()) InsetSeparator()
                            SettingsRow(
                                "$PLUS " + stringResource(R.string.expenses_goal_put_in),
                                onClick = { addRow(out = false) },
                            )
                            InsetSeparator()
                            SettingsRow(
                                "$MINUS " + stringResource(R.string.expenses_goal_take_out),
                                onClick = { addRow(out = true) },
                            )
                        }
                    }
                }
                // What it paid for (spec §4.5), under either source: a linked fund reports it too (ruling 4).
                AnimatedRow(spent, topGap = Spacing.md) {
                    Text(
                        stringResource(R.string.expenses_goal_spent, formatMoney(it, draft.currency, locale)),
                        GoalEdge,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // No spacedBy here: each reason brings its own gap, so it opens and closes with it.
            Column(Modifier.fillMaxWidth()) {
                // Why Save is off (spec §4.3), above it, so it shows whichever source is picked.
                val overdrawn = stringResource(R.string.expenses_goal_overdrawn_reason)
                AnimatedRow(overdrawn.takeIf { live.overdrawn }) {
                    Text(
                        it,
                        GoalEdge,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, GoalEdge) }
            }
            Row(GoalEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(
                        onClick = { confirming = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.expenses_goal_delete)) }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onSave(live) },
                    enabled = live.isValid,
                    shape = PillShape,
                    colors = ButtonDefaults.buttonColors().animatedEnabled(live.isValid),
                ) { Text(stringResource(R.string.expenses_save)) }
            }
        }
    }

    picking?.let { which ->
        val initial = when (which) {
            PICK_DUE -> draft.due ?: today
            else -> draft.contributions.getOrNull(which)?.date ?: today
        }
        ExpenseDatePickerDialog(
            initial = initial,
            today = today,
            onDismiss = { picking = null },
            onPick = { day ->
                val next = when (which) {
                    PICK_DUE -> draft.copy(due = day)
                    else -> draft.contributions.getOrNull(which)
                        ?.let { draft.withContribution(which, it.copy(date = day)) }
                }
                next?.let(onDraft)
                picking = null
            },
            // A due date may be any day; a contribution is money already moved (spec §1.1).
            allowFuture = which == PICK_DUE,
        )
    }

    if (confirming && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.expenses_goal_delete_title, deleteName)) },
            text = { Text(stringResource(R.string.expenses_goal_delete_body)) },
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

/**
 * The linked account, picked from the asset accounts in the goal's currency (spec §4.3). With none, the row says so
 * and cannot open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountField(selected: AccountOut?, options: List<AccountOut>, onSelect: (AccountOut) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val none = stringResource(R.string.expenses_goal_no_accounts)
    ExposedDropdownMenuBox(
        expanded = expanded && options.isNotEmpty(),
        onExpandedChange = { expanded = it && options.isNotEmpty() },
    ) {
        TextField(
            value = selected?.name ?: if (options.isEmpty()) none else "",
            onValueChange = {},
            readOnly = true,
            enabled = options.isNotEmpty(),
            singleLine = true,
            label = { Text(stringResource(R.string.expenses_goal_field_account)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = insetFieldColors(),
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { account ->
                DropdownMenuItem(
                    text = { Text(account.name) },
                    onClick = {
                        onSelect(account)
                        expanded = false
                    },
                )
            }
        }
    }
}

/**
 * A contribution row that eases in when added and out when removed (spec §4.6), exactly as LoanSheet's RepaymentSlot.
 * Removing only starts the exit ([leaving]); [onGone] runs with the row's current index once it has finished.
 */
@Composable
private fun ContributionSlot(
    contribution: ContributionDraft,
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = contribution.amount,
                    onValueChange = onAmount,
                    label = { Text(stringResource(R.string.expenses_field_amount)) },
                    // The sign the button that added the row gave it (deviation 13).
                    prefix = { Text(if (contribution.out) MINUS else PLUS) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                    visualTransformation = remember(locale) { AmountGrouping(locale) },
                    colors = insetFieldColors(),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onPickDate) { Text(contribution.date.format(dates)) }
                IconButton(onClick = onRemove) {
                    Icon(
                        painterResource(SdkR.drawable.superin_ic_close),
                        contentDescription = stringResource(R.string.expenses_goal_contribution_remove),
                    )
                }
            }
        }
    }
}

@Preview(name = "Goal sheet, light", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun GoalSheetPreviewLight() = GoalSheetPreview(darkTheme = false)

@Preview(name = "Goal sheet, dark", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun GoalSheetPreviewDark() = GoalSheetPreview(darkTheme = true)

/** More taken out than put in: Save off, and the reason above it. */
@Preview(name = "Goal sheet, overdrawn", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun GoalSheetPreviewOverdrawn() = GoalSheetPreview(
    darkTheme = false,
    extra = ContributionDraft("5000000", true, LocalDate.of(2026, 10, 5), null),
)

@Composable
private fun GoalSheetPreview(darkTheme: Boolean, extra: ContributionDraft? = null) {
    val today = LocalDate.of(2026, 10, 5)
    SuperinTheme(darkTheme = darkTheme) {
        GoalSheet(
            editing = true,
            draft = GoalDraft(
                "Tết",
                TET_GLYPH,
                "VND",
                "10000000",
                LocalDate.of(2027, 2, 6),
                false,
                null,
                listOfNotNull(ContributionDraft("3330000", false, LocalDate.of(2026, 10, 1), null), extra),
            ),
            onDraft = {},
            dirty = false,
            accounts = emptyList(),
            currencies = listOf("VND"),
            today = today,
            error = null,
            onSave = {},
            onDelete = {},
            deleteName = "Tết",
            onDismiss = {},
            spent = "1500000",
        )
    }
}

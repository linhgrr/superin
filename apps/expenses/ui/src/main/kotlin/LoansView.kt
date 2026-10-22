package com.superin.apps.expenses

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.superin.apps.expenses.generated.LoanOut
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.rowMotion
import java.time.LocalDate
import java.util.Locale
import com.superin.platform.sdk.R as SdkR

/** A loan row's tile: the account rows' 40 dp. */
private val LoanTileSize = 40.dp

/** Where a row's text starts: the row's inset, the tile, the gap. The separator lines up on it. */
private val LoanTextIndent = Spacing.base + LoanTileSize + Spacing.md

/**
 * The loans card (spec §4.2, plan 2), after the Debts group: "Lent / Borrowed" over the open loans, then "＋ Lend /
 * borrow" (deviation 9), then "Done (N)", which opens onto the settled loans. With no loan at all the card is the add
 * row alone. Keys: "assets-loans", "loan-" and an id, "assets-loans-add", "assets-loans-done"; a loan keeps its key
 * from open to settled, so Repaid moves its row to the Done list instead of replacing it. Every item moves with
 * [rowMotion].
 */
internal fun LazyListScope.loanItems(
    loans: List<LoanOut>,
    today: LocalDate,
    locale: Locale,
    doneOpen: Boolean,
    onToggleDone: () -> Unit,
    onOpen: (LoanOut) -> Unit,
    onRepay: (LoanOut) -> Unit,
    onAdd: () -> Unit,
) {
    val open = openLoans(loans)
    val settled = settledLoans(loans)
    if (loans.isNotEmpty()) {
        item(key = "assets-loans") { SectionHeader(stringResource(R.string.expenses_loans_title), rowMotion()) }
    }
    // The open rows and the add row are one inset group, the add row its last.
    val rows = open.size + 1
    itemsIndexed(open, key = { _, l -> "loan-${l.id}" }) { i, loan ->
        LoanRow(
            loan,
            today,
            locale,
            onOpen = { onOpen(loan) },
            onRepay = { onRepay(loan) },
            modifier = rowMotion().insetGroupItem(i, rows),
            separator = i > 0,
        )
    }
    item(key = "assets-loans-add") {
        // Without a header above it, the add row keeps the gap a group gets.
        val gap = if (loans.isEmpty()) Spacing.xl else 0.dp
        Column(rowMotion().padding(top = gap).insetGroupItem(open.size, rows)) {
            if (open.isNotEmpty()) InsetSeparator()
            // The plus is a symbol, the same in every language; the words are the resource.
            SettingsRow("＋ " + stringResource(R.string.expenses_loan_add), onClick = onAdd)
        }
    }
    if (settled.isEmpty()) return
    item(key = "assets-loans-done") {
        DoneToggle(stringResource(R.string.expenses_loans_done, settled.size), doneOpen, onToggleDone, rowMotion())
    }
    if (!doneOpen) return
    itemsIndexed(settled, key = { _, l -> "loan-${l.id}" }) { i, loan ->
        LoanRow(
            loan,
            today,
            locale,
            onOpen = { onOpen(loan) },
            onRepay = {},
            modifier = rowMotion().insetGroupItem(i, settled.size),
            separator = i > 0,
        )
    }
}

/**
 * One loan: the person's initial, who owes whom, "repaid X of Y" once partly repaid, the due pill, what remains, and
 * the one-tap "Repaid" (spec §4.2). A settled row says who paid whom back, with the loan's amount and no button.
 */
@Composable
private fun LoanRow(
    loan: LoanOut,
    today: LocalDate,
    locale: Locale,
    onOpen: () -> Unit,
    onRepay: () -> Unit,
    modifier: Modifier = Modifier,
    separator: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier) {
        if (separator) InsetSeparator(startIndent = LoanTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(LoanTileSize).background(colors.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                // Decorative: the name is in the first line.
                Text(
                    initialOf(loan.person, locale),
                    Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Column(Modifier.weight(1f).padding(horizontal = Spacing.md)) {
                Text(
                    loanTitle(loan),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val repaidLine = stringResource(
                    R.string.expenses_loan_repaid_of,
                    formatMoney(repaidOf(loan), loan.currency, locale),
                    formatMoney(loan.amount, loan.currency, locale),
                )
                // Opens and closes with the row's state (spec §4.6), as the due pill does.
                AnimatedRow(repaidLine.takeIf { partlyRepaid(loan) }) {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                AnimatedRow(dueState(loan, today), topGap = Spacing.xs) { DuePill(it) }
            }
            Column(horizontalAlignment = Alignment.End) {
                // What remains; a settled row its whole amount. Borrowed in the error colour, as a debt (deviation 8).
                val tone = when {
                    loan.settled -> colors.onSurfaceVariant
                    loan.direction == LENT -> colors.onSurface
                    else -> colors.error
                }
                Text(
                    formatMoney(if (loan.settled) loan.amount else loan.remaining, loan.currency, locale),
                    style = MaterialTheme.typography.titleSmall,
                    color = animatedColor(tone, "loanAmount"),
                )
                AnimatedVisibility(!loan.settled, enter = Motion.rowEnter, exit = Motion.rowExit) {
                    // Says whose loan it settles: a list of bare "Repaid" buttons tells TalkBack nothing.
                    val label = stringResource(R.string.expenses_loan_repaid_for, loanTitle(loan))
                    TextButton(onClick = onRepay, modifier = Modifier.semantics { contentDescription = label }) {
                        Text(stringResource(R.string.expenses_loan_repaid))
                    }
                }
            }
        }
    }
}

/** "Nam owes you" / "You owe Lan"; once settled, "Nam paid you back" / "You paid Lan back" (deviation 8). */
@Composable
private fun loanTitle(loan: LoanOut): String {
    val lent = loan.direction == LENT
    val res = when {
        loan.settled && lent -> R.string.expenses_loan_paid_you_back
        loan.settled -> R.string.expenses_loan_you_paid_back
        lent -> R.string.expenses_loan_owes_you
        else -> R.string.expenses_loan_you_owe
    }
    return stringResource(res, loan.person)
}

@Composable
private fun dueText(state: DueState): String = when (state) {
    is DueState.DaysLeft -> pluralStringResource(R.plurals.expenses_loan_due_in, state.days, state.days)
    DueState.Today -> stringResource(R.string.expenses_loan_due_today)
    is DueState.Overdue -> pluralStringResource(R.plurals.expenses_loan_overdue, state.days, state.days)
}

/** Neutral while days are left, the tint on the day, red once overdue; the colours fade between them (spec §4.6). */
@Composable
private fun DuePill(state: DueState) {
    val c = SuperinTheme.colors
    val (container, content) = when (state) {
        is DueState.DaysLeft -> c.grayFill to c.label
        DueState.Today -> c.tintSoft to c.tint
        is DueState.Overdue -> c.redSoft to c.red
    }
    Text(
        dueText(state),
        modifier = Modifier
            .background(animatedColor(container, "duePill"), PillShape)
            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        color = animatedColor(content, "dueText"),
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
    )
}

/** "Done (N)" or "Reached (N)" ([label]), opening and closing its rows; its chevron turns with it (spec §4.6). */
@Composable
internal fun DoneToggle(label: String, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.medium(), label = "doneChevron")
    val shown = stringResource(if (open) R.string.expenses_loans_done_shown else R.string.expenses_loans_done_hidden)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.screenMargin)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = shown }
            .minimumInteractiveComponentSize()
            .padding(horizontal = Spacing.base),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(
            painterResource(SdkR.drawable.superin_ic_expand_more),
            contentDescription = null,
            modifier = Modifier.rotate(turn),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

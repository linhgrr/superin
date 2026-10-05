package com.superin.apps.expenses

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.expenses.generated.CategoryTotal
import com.superin.apps.expenses.generated.CurrencyTotal
import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.ExpenseUpdate
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.MonthSwitcher
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The editor's target while adding: a stored id is a Mongo ObjectId, never empty (NotesScreen's NEW_NOTE). */
private const val NEW_EXPENSE = ""

/** The FAB's band, as RemindersScreen: 56dp is M3's FloatingActionButton, which has no public token. */
private val FabSize = 56.dp
private val FabClearance = FabSize + Spacing.screenMargin * 2

/** A row's category tile: AppTile's 40dp list size. */
private val CategoryTileSize = 40.dp

/**
 * Integration half: collects the ViewModel and hands its methods on, so [ExpensesScreen] stays a
 * pure function of state.
 *
 * @param editExpenseId and [editMonth] come from Expenses' chat card: open that month, then that
 *   expense's editor once it is loaded.
 */
@Composable
fun ExpensesRoute(vm: ExpensesViewModel, editExpenseId: String?, editMonth: YearMonth?) {
    // A card's Edit lands here with the expense's month; jump there once per arrival. Spent in the
    // effect and saved, so recreating the Activity does not snap the user back to it.
    var pendingMonth by rememberSaveable(editMonth) { mutableStateOf(editMonth?.toString()) }
    LaunchedEffect(editMonth) {
        val month = pendingMonth
        pendingMonth = null
        if (month != null) vm.showMonth(YearMonth.parse(month)) else vm.refreshIfUnloaded()
    }
    var pendingEdit by rememberSaveable(editExpenseId) { mutableStateOf(editExpenseId) }
    ExpensesScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        today = LocalDate.now(),
        editExpenseId = pendingEdit,
        onEditConsumed = { pendingEdit = null },
        onRefresh = vm::refresh,
        onPreviousMonth = vm::previousMonth,
        onNextMonth = vm::nextMonth,
        onSelectCurrency = vm::selectCurrency,
        onCreate = vm::create,
        onUpdate = vm::update,
        onDelete = vm::delete,
        onRestore = vm::restore,
        onErrorShown = vm::errorShown,
    )
}

/**
 * Layout A (spec §2.4): the month, its total against the previous month's, the categories as
 * bars, then the expenses by day. Rows open the editor; the FAB adds one.
 *
 * @param today what "Today" and "Yesterday" mean, a new expense's date and the picker's last day.
 * @param editExpenseId an expense to open in the editor once it is in the loaded month; the
 *   Screen calls [onEditConsumed] when it has, so a later reload does not reopen it.
 */
@Composable
fun ExpensesScreen(
    // The whole ScreenState: ScreenContent below is the one place that matches on it.
    state: ScreenState<ExpensesContent>,
    today: LocalDate,
    editExpenseId: String?,
    onEditConsumed: () -> Unit,
    onRefresh: () -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectCurrency: (String) -> Unit,
    onCreate: (ExpenseIn, () -> Unit) -> Unit,
    onUpdate: (String, ExpenseUpdate, () -> Unit) -> Unit,
    onDelete: (ExpenseOut, (ExpenseOut) -> Unit) -> Unit,
    onRestore: (ExpenseOut) -> Unit,
    onErrorShown: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val data = state as? ScreenState.Data
    val items = data?.value?.items

    // The editor's own state, saved across a rotation, as NotesScreen's: which expense is open,
    // what it opened with (the dirty check) and what has been typed since.
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var seed by rememberSaveable { mutableStateOf<ExpenseDraft?>(null) }
    var draft by rememberSaveable { mutableStateOf<ExpenseDraft?>(null) }
    // Whether this editor tried a save or a delete; only then is the standing error its own.
    var actionAttempted by rememberSaveable(target) { mutableStateOf(false) }
    val inlineError = target != null && actionAttempted

    fun openEditor(expense: ExpenseOut?) {
        val start = expense?.let(ExpenseDraft::of) ?: ExpenseDraft(
            amount = "",
            currency = defaultCurrency(items.orEmpty().map { it.currency }, locale),
            title = "",
            category = ExpenseCategory.Food,
            day = today,
        )
        target = expense?.id ?: NEW_EXPENSE
        seed = start
        draft = start
    }

    // Closing forgets an attempt's failure, so it does not resurface as a snackbar; a failed
    // refresh's Retry was never shown inline and survives.
    fun closeEditor() {
        target = null
        seed = null
        draft = null
        if (actionAttempted) onErrorShown()
    }

    LaunchedEffect(editExpenseId, items) {
        val expense = items?.find { it.id == editExpenseId } ?: return@LaunchedEffect
        openEditor(expense)
        onEditConsumed()
    }

    // Delete at once, then offer Undo, as RemindersScreen; only on success.
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val deletedText = stringResource(R.string.expenses_deleted)
    val undoLabel = stringResource(R.string.expenses_undo)
    fun delete(expense: ExpenseOut) {
        actionAttempted = true
        onDelete(expense) { removed ->
            closeEditor()
            scope.launch {
                // Replace rather than queue, and Long explicitly: M3 makes an action snackbar Indefinite.
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(deletedText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestore(removed)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = Spacing.screenMargin)) {
            ScreenContent(state, onRetry = onRefresh, modifier = Modifier.weight(1f)) { content, _ ->
                MonthSwitcher(content.month, onPreviousMonth, onNextMonth, content.canGoNext)
                PullToRefreshBox(
                    isRefreshing = state.isRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    // A Column, so both branches get ColumnScope's weight (see NotesScreen).
                    Column(Modifier.fillMaxSize()) {
                        if (content.items.isEmpty()) {
                            // Scrollable, so the pull has something to dispatch to; centred.
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                IllustratedState(
                                    MascotPose.Rest,
                                    title = stringResource(R.string.expenses_empty_title),
                                    body = stringResource(R.string.expenses_empty_body),
                                )
                            }
                        } else {
                            ExpensesList(content, today, locale, onSelectCurrency, ::openEditor, Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Only over a standing month: a first load in flight shows no dead-looking FAB.
        if (state is ScreenState.Data) {
            FloatingActionButton(
                onClick = { openEditor(null) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(Spacing.screenMargin),
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_add),
                    contentDescription = stringResource(R.string.expenses_add),
                )
            }
        }

        // One host for Undo and errors, above the FAB.
        SuperinMessageSnackbar(
            data?.error.takeUnless { inlineError },
            snackbar,
            onShown = onErrorShown,
            onRetry = onRefresh.takeIf { data?.reloadFailed == true },
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = FabClearance))
    }

    val id = target
    val open = draft
    if (id != null && open != null) {
        val expense = items?.find { it.id == id }
        ExpenseEditorSheet(
            editing = id != NEW_EXPENSE,
            draft = open,
            onDraft = { draft = it },
            dirty = open != seed,
            currencies = data?.value?.currencies.orEmpty(),
            today = today,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (actionAttempted) data?.error else null,
            onSave = {
                actionAttempted = true
                if (id == NEW_EXPENSE) {
                    open.toInputOrNull()?.let { onCreate(it) { closeEditor() } }
                } else if (open.isValid) {
                    onUpdate(id, open.toUpdate()) { closeEditor() }
                }
            },
            // Only an expense still in the loaded month can be deleted and put back.
            onDelete = expense?.let { { delete(it) } },
            onDismiss = ::closeEditor,
        )
    }
}

@Composable
private fun ExpensesList(
    content: ExpensesContent,
    today: LocalDate,
    locale: Locale,
    onSelectCurrency: (String) -> Unit,
    onOpen: (ExpenseOut) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Two currencies are never summed: the list, like the total, is the selected one's. The
    // server sends the month newest day first, so grouping keeps the days in order. Totals
    // are a key too: they decide whether the month has two currencies.
    val days = remember(content.items, content.totals, content.selectedCurrency) {
        content.items
            .filter { content.currencies.size < 2 || it.currency == content.selectedCurrency }
            .groupBy { it.spentOn }
    }
    LazyColumn(
        modifier,
        // The last row scrolls clear of the FAB.
        contentPadding = PaddingValues(bottom = FabClearance),
    ) {
        item(key = "summary") { MonthSummary(content, locale, onSelectCurrency) }
        days.forEach { (day, rows) ->
            // A day is never an ObjectId, so it cannot collide with a row's key.
            item(key = day) { SectionHeader(dayLabel(LocalDate.parse(day), today, locale), Modifier.animateItem()) }
            items(rows, key = { it.id }) { ExpenseRow(it, locale, { onOpen(it) }, Modifier.animateItem()) }
        }
    }
}

@Composable
internal fun dayLabel(day: LocalDate, today: LocalDate, locale: Locale): String = when (relativeDay(day, today)) {
    RelativeDay.Today -> stringResource(R.string.expenses_today)
    RelativeDay.Yesterday -> stringResource(R.string.expenses_yesterday)
    RelativeDay.Other -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
}

/** The currency chips, the total, the comparison line and the category card. */
@Composable
private fun MonthSummary(content: ExpensesContent, locale: Locale, onSelectCurrency: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        if (content.currencies.size >= 2) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                content.currencies.forEach { code ->
                    FilterChip(
                        selected = code == content.selectedCurrency,
                        onClick = { onSelectCurrency(code) },
                        label = { Text(code) },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                }
            }
        }
        val total = content.selectedTotal ?: return@Column
        Text(formatMoney(total.total, total.currency, locale), style = MaterialTheme.typography.headlineMedium)
        content.previousTotal?.let { ComparisonLine(total, it, content.month.minusMonths(1), locale) }
        if (total.byCategory.isNotEmpty()) CategoryCard(total, locale)
    }
}

/** "↑ $96.20 vs September": hidden by the caller when the previous month has nothing in this currency. */
@Composable
private fun ComparisonLine(current: CurrencyTotal, previous: CurrencyTotal, previousMonth: YearMonth, locale: Locale) {
    val difference = BigDecimal(current.total) - BigDecimal(previous.total)
    // An unchanged month has no direction to point; "↑ $0.00" would read as a rise.
    if (difference.signum() == 0) return
    // LLLL: the standalone month name, which reads right mid-sentence in both languages.
    val monthName = DateTimeFormatter.ofPattern("LLLL", locale).format(previousMonth)
    Text(
        stringResource(
            if (difference.signum() < 0) R.string.expenses_vs_previous_down else R.string.expenses_vs_previous_up,
            formatMoney(difference.abs().toPlainString(), current.currency, locale),
            monthName,
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One row per category with spending, largest first as the server sorts them, each with an amount / max bar. */
@Composable
private fun CategoryCard(total: CurrencyTotal, locale: Locale) {
    val max = total.byCategory.maxOf { BigDecimal(it.total) }
    RaisedCard(Modifier.fillMaxWidth().padding(vertical = Spacing.sm)) {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(stringResource(R.string.expenses_by_category), style = MaterialTheme.typography.titleSmall)
            total.byCategory.forEach { CategoryBar(it, max, total.currency, locale) }
        }
    }
}

@Composable
private fun CategoryBar(row: CategoryTotal, max: BigDecimal, currency: String, locale: Locale) {
    val category = ExpenseCategory.of(row.category.value)
    // A layout fraction, not money: the one place a float is right.
    val target = if (max.signum() > 0) BigDecimal(row.total).divide(max, MathContext.DECIMAL32).toFloat() else 0f
    val fraction by animateFloatAsState(target, label = "categoryBar")
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(category.icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(category.label),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm),
            )
            Text(formatMoney(row.total, currency, locale), style = MaterialTheme.typography.labelLarge)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(Spacing.xs)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, PillShape),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary, PillShape),
            )
        }
    }
}

@Composable
private fun ExpenseRow(expense: ExpenseOut, locale: Locale, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val category = ExpenseCategory.of(expense.category.value)
    Row(
        modifier
            .fillMaxWidth()
            // The whole row opens the editor, this screen's route to editing and deleting.
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(CategoryTileSize)
                .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            // Decorative: the category's name is the row's second line.
            Icon(
                painterResource(category.icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = Spacing.md)) {
            Text(
                expense.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(category.label),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(formatMoney(expense.amount, expense.currency, locale), style = MaterialTheme.typography.titleSmall)
    }
}

private val PREVIEW_ITEMS = listOf(
    ExpenseOut("1", "14.50", "USD", "Lunch", ExpenseOut.Category.food, "2026-10-05", "2026-10-05T12:00:00Z"),
    ExpenseOut("2", "50000", "VND", "Phở", ExpenseOut.Category.food, "2026-10-05", "2026-10-05T08:00:00Z"),
    ExpenseOut("3", "312.00", "USD", "Groceries", ExpenseOut.Category.food, "2026-10-04", "2026-10-04T18:00:00Z"),
    ExpenseOut("4", "290.00", "USD", "Electricity", ExpenseOut.Category.bills, "2026-10-01", "2026-10-01T09:00:00Z"),
)

private val PREVIEW_TOTALS = listOf(
    CurrencyTotal(
        "USD",
        "616.50",
        listOf(
            CategoryTotal(CategoryTotal.Category.food, "326.50"),
            CategoryTotal(CategoryTotal.Category.bills, "290.00"),
        ),
    ),
    CurrencyTotal("VND", "50000", listOf(CategoryTotal(CategoryTotal.Category.food, "50000"))),
)

private val PREVIEW_PREVIOUS = listOf(CurrencyTotal("USD", "520.30", emptyList()))

@Preview(name = "Expenses, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpensesScreenPreviewLight() = ExpensesScreenPreview(darkTheme = false)

@Preview(name = "Expenses, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpensesScreenPreviewDark() = ExpensesScreenPreview(darkTheme = true)

@Preview(name = "Expenses, empty month", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpensesScreenPreviewEmpty() = ExpensesScreenPreview(darkTheme = false, empty = true)

@Preview(name = "Expenses, empty month, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpensesScreenPreviewEmptyDark() = ExpensesScreenPreview(darkTheme = true, empty = true)

/** A failed mutation standing over the month it failed on. */
@Preview(name = "Expenses, error over content", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpensesScreenPreviewFailing() =
    ExpensesScreenPreview(darkTheme = false, error = UserMessage(R.string.expenses_not_found))

@Preview(name = "Expenses, error over content, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpensesScreenPreviewFailingDark() =
    ExpensesScreenPreview(darkTheme = true, error = UserMessage(R.string.expenses_not_found))

@Composable
private fun ExpensesScreenPreview(darkTheme: Boolean, empty: Boolean = false, error: UserMessage? = null) {
    val october = YearMonth.of(2026, 10)
    SuperinTheme(darkTheme = darkTheme) {
        ExpensesScreen(
            state = ScreenState.Data(
                ExpensesContent(
                    month = october,
                    currentMonth = october,
                    items = if (empty) emptyList() else PREVIEW_ITEMS,
                    totals = if (empty) emptyList() else PREVIEW_TOTALS,
                    previousTotals = if (empty) emptyList() else PREVIEW_PREVIOUS,
                    selectedCurrency = if (empty) null else "USD",
                ),
                error = error,
            ),
            today = LocalDate.of(2026, 10, 5),
            editExpenseId = null,
            onEditConsumed = {},
            onRefresh = {},
            onPreviousMonth = {},
            onNextMonth = {},
            onSelectCurrency = {},
            onCreate = { _, _ -> },
            onUpdate = { _, _, _ -> },
            onDelete = { _, _ -> },
            onRestore = {},
            onErrorShown = {},
        )
    }
}

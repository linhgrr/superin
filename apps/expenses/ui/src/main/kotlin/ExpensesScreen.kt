package com.superin.apps.expenses

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.expenses.generated.AccountDeleted
import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.AssetsOut
import com.superin.apps.expenses.generated.BalanceIn
import com.superin.apps.expenses.generated.BudgetIn
import com.superin.apps.expenses.generated.BudgetPace
import com.superin.apps.expenses.generated.BudgetRow
import com.superin.apps.expenses.generated.CategoryDeleted
import com.superin.apps.expenses.generated.CategoryIn
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.CategoryTotal
import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.apps.expenses.generated.CurrencyTotal
import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.ExpenseSettingsChange
import com.superin.apps.expenses.generated.ExpenseUpdate
import com.superin.apps.expenses.generated.GoalDeleted
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalOut
import com.superin.apps.expenses.generated.GoalsOut
import com.superin.apps.expenses.generated.IncomeIn
import com.superin.apps.expenses.generated.IncomeOut
import com.superin.apps.expenses.generated.LoanDeleted
import com.superin.apps.expenses.generated.LoanIn
import com.superin.apps.expenses.generated.LoanOut
import com.superin.apps.expenses.generated.RepayIn
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.AccessoryButton
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.CapsuleSegmentedControl
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.MonthSwitcher
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinErrorRetry
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinRefreshBox
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.SuperinSkeleton
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.rowMotion
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The editor's target while adding: a stored id is a Mongo ObjectId, never empty (NotesScreen's NEW_NOTE). */
private const val NEW_EXPENSE = ""

/** The account sheet's target while adding, as [NEW_EXPENSE]. */
private const val NEW_ACCOUNT = ""

/** The loan sheet's target while adding, as [NEW_EXPENSE]. */
private const val NEW_LOAN = ""

/** The goal sheet's target while adding, as [NEW_EXPENSE]. */
private const val NEW_GOAL = ""

/** The income sheet's target while adding, as [NEW_EXPENSE]. */
private const val NEW_INCOME = ""

/** The three views under the large title (spec §4.1), in the switch's order. */
internal enum class ExpensesView { Spending, Assets, Funds }

/** The switch's place in the list, under the large title. */
private const val SWITCH_INDEX = 1

/** A failed first load's share of the viewport under the title and the switch, in either view. */
internal const val FIRST_LOAD_ERROR_HEIGHT = 0.6f

/** A row's category tile: AppTile's 40dp list size. */
private val CategoryTileSize = 40.dp

/** Where a row's text starts: the row's 16 dp inset, the category tile, the gap. The separator lines up on it. */
private val RowTextIndent = Spacing.base + CategoryTileSize + Spacing.md

/**
 * Integration half: collects both ViewModels and hands their methods on, so [ExpensesScreen] stays a
 * pure function of state.
 *
 * @param editExpenseId and [editMonth] come from Expenses' chat card: open that month, then that
 *   expense's editor once it is loaded.
 * @param openBudget comes from the budget chat card: a currency whose budget editor opens once
 *   the month is loaded.
 * @param openAssets comes from a link or the net-worth card: the Assets view, perhaps an account's sheet.
 * @param openFunds comes from a link or a goal card: the Funds view, perhaps a goal's sheet.
 * @param editIncomeId an income to open in its sheet once it is in the loaded month, from an income card; [editMonth]
 *   carries its month.
 * @param editDay the card's own day (an expense's `spentOn`, an income's `day`): [editMonth] is a snapshot of the start
 *   day then in force, so the month shown is the one holding this day now (final review I1).
 */
@Composable
fun ExpensesRoute(
    vm: ExpensesViewModel,
    assetsVm: AssetsViewModel,
    fundsVm: FundsViewModel,
    editExpenseId: String?,
    editMonth: YearMonth?,
    openBudget: String?,
    openAssets: AssetsTarget? = null,
    openFunds: FundsTarget? = null,
    editIncomeId: String? = null,
    editDay: LocalDate? = null,
) {
    // A card's Edit lands here with the expense's month; jump there once per arrival. Spent in the
    // effect and saved, so recreating the Activity does not snap the user back to it.
    var pendingMonth by rememberSaveable(editMonth, editDay) { mutableStateOf(editMonth?.toString()) }
    LaunchedEffect(editMonth, editDay) {
        val month = pendingMonth
        pendingMonth = null
        if (month != null) vm.showMonth(YearMonth.parse(month), editDay) else vm.refreshIfUnloaded()
    }
    var pendingEdit by rememberSaveable(editExpenseId) { mutableStateOf(editExpenseId) }
    var pendingIncome by rememberSaveable(editIncomeId) { mutableStateOf(editIncomeId) }
    var pendingBudget by rememberSaveable(openBudget) { mutableStateOf(openBudget) }
    // The same for the Assets view: spent once, so a rotation leaves the user where they went.
    var pendingAssets by rememberSaveable(openAssets) { mutableStateOf(openAssets) }
    var pendingFunds by rememberSaveable(openFunds) { mutableStateOf(openFunds) }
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
        onCreateCategory = vm::createCategory,
        onUpdateCategory = vm::updateCategory,
        onDeleteCategory = vm::deleteCategory,
        onRestoreCategory = vm::restoreCategory,
        onErrorShown = vm::errorShown,
        openBudget = pendingBudget,
        onOpenBudgetConsumed = { pendingBudget = null },
        onSaveBudget = vm::saveBudget,
        onTurnOffBudget = vm::turnOffBudget,
        assets = assetsVm.state.collectAsStateWithLifecycle().value,
        openAssets = pendingAssets,
        onOpenAssetsConsumed = { pendingAssets = null },
        onOpenAssets = assetsVm::open,
        onRefreshAssets = assetsVm::refresh,
        onSelectAssetsCurrency = assetsVm::selectCurrency,
        onCreateAccount = assetsVm::createAccount,
        onSaveAccount = assetsVm::saveAccount,
        onDeleteAccount = assetsVm::deleteAccount,
        onRestoreAccount = assetsVm::restoreAccount,
        onCreateLoan = assetsVm::createLoan,
        onSaveLoan = assetsVm::saveLoan,
        onRepayLoan = assetsVm::repayLoan,
        onDeleteLoan = assetsVm::deleteLoan,
        onRestoreLoan = assetsVm::restoreLoan,
        onAssetsErrorShown = assetsVm::errorShown,
        funds = fundsVm.state.collectAsStateWithLifecycle().value,
        openFunds = pendingFunds,
        onOpenFundsConsumed = { pendingFunds = null },
        onOpenFunds = fundsVm::open,
        onOpenSpending = vm::open,
        onRefreshFunds = fundsVm::refresh,
        onCreateGoal = fundsVm::createGoal,
        onSaveGoal = fundsVm::saveGoal,
        onDeleteGoal = fundsVm::deleteGoal,
        onRestoreGoal = fundsVm::restoreGoal,
        onFundsErrorShown = fundsVm::errorShown,
        editIncomeId = pendingIncome,
        onEditIncomeConsumed = { pendingIncome = null },
        onCreateIncome = vm::createIncome,
        onSaveIncome = vm::saveIncome,
        onDeleteIncome = vm::deleteIncome,
        onRestoreIncome = vm::restoreIncome,
        onSetStartDay = vm::setStartDay,
        startDaySaving = vm.startDaySaving.collectAsStateWithLifecycle().value,
    )
}

/**
 * Layout A (spec §2.4): the month, its total against the previous month's, the categories as
 * bars, then the expenses by day. Rows open the editor; the accessory adds one.
 *
 * @param today what "Today" and "Yesterday" mean, a new expense's date and the picker's last day.
 * @param editExpenseId an expense to open in the editor once it is in the loaded month; the
 *   Screen calls [onEditConsumed] when it has, so a later reload does not reopen it.
 * @param onCreateCategory creates a category, from the categories sheet or the editor's inline row,
 *   and hands back the stored one.
 * @param onDeleteCategory hands back what DELETE returned, which is what Undo sends to [onRestoreCategory].
 * @param openBudget a currency whose budget editor opens once it is in the loaded month's budgets;
 *   the Screen calls [onOpenBudgetConsumed] when it has, as with [editExpenseId].
 * @param onSaveBudget sets every category's limit from the given month onward.
 * @param onTurnOffBudget turns the budget off from the given month onward and hands back the limits DELETE
 *   returned, which Undo sends back to [onSaveBudget] for that same month.
 * @param assets the Assets view's state, from its own ViewModel.
 * @param openAssets the Assets view to show, and maybe an account to open once it is loaded; the
 *   Screen calls [onOpenAssetsConsumed] when it has taken it.
 * @param onOpenAssets the Assets view came on screen; the String is the currency its first open asks for.
 * @param onSaveAccount sends what changed: the details, the balance, or both (null when unchanged). The
 *   first callback runs once the details are stored, the second once the whole save is.
 * @param onDeleteAccount hands back what DELETE returned, which is what Undo sends to [onRestoreAccount].
 * @param onSaveLoan puts the whole loan; the one-tap Repaid's Undo sends the loan as it was through it too.
 * @param onRepayLoan the one-tap Repaid: all that remains, as of [today].
 * @param onDeleteLoan hands back what DELETE returned, which is what Undo sends to [onRestoreLoan].
 * @param funds the Funds view's state, from its own ViewModel.
 * @param openFunds the Funds view to show, and maybe a goal to open once it is loaded; the Screen calls
 *   [onOpenFundsConsumed] when it has taken it.
 * @param onOpenFunds the Funds view came on screen: it reloads quietly each time (deviation 11).
 * @param onOpenSpending the Spending view came on screen: it reloads quietly each time, so a fund made on Funds reaches
 *   the editor (ruling 10).
 * @param onSaveGoal puts the whole goal, contributions included (deviation 4).
 * @param onDeleteGoal hands back what DELETE returned, which is what Undo sends to [onRestoreGoal].
 * @param editIncomeId an income to open in its sheet once it is in the loaded month; the Screen calls
 *   [onEditIncomeConsumed] when it has, as with [editExpenseId].
 * @param onDeleteIncome hands back what DELETE returned, which is what Undo sends to [onRestoreIncome].
 * @param onSetStartDay sets the day the user's months start on and hands back the change, whose `previousStartDay` is
 *   what Undo sends back through it (pay-period spec §5.3).
 * @param startDaySaving whether that call is waiting on the server (or on a write ahead of it): the sheet's busy Save.
 */
@Composable
fun ExpensesScreen(
    // The whole ScreenState: the Spending view's items below match on it, under the title and the switch.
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
    onCreateCategory: (CategoryIn, (CategoryOut) -> Unit) -> Unit,
    onUpdateCategory: (String, CategoryIn, () -> Unit) -> Unit,
    onDeleteCategory: (String, (CategoryDeleted) -> Unit) -> Unit,
    onRestoreCategory: (CategoryDeleted) -> Unit,
    onErrorShown: () -> Unit,
    openBudget: String?,
    onOpenBudgetConsumed: () -> Unit,
    onSaveBudget: (String, Map<String, String>, YearMonth, () -> Unit) -> Unit,
    onTurnOffBudget: (String, YearMonth, (BudgetIn) -> Unit) -> Unit,
    assets: ScreenState<AssetsOut>,
    openAssets: AssetsTarget?,
    onOpenAssetsConsumed: () -> Unit,
    onOpenAssets: (String?) -> Unit,
    onRefreshAssets: () -> Unit,
    onSelectAssetsCurrency: (String) -> Unit,
    onCreateAccount: (AccountIn, () -> Unit) -> Unit,
    onSaveAccount: (
        id: String,
        edit: AccountEdit?,
        balance: BalanceIn?,
        onDetailsSaved: () -> Unit,
        onSuccess: () -> Unit,
    ) -> Unit,
    onDeleteAccount: (String, (AccountDeleted) -> Unit) -> Unit,
    onRestoreAccount: (AccountDeleted) -> Unit,
    onCreateLoan: (LoanIn, () -> Unit) -> Unit,
    onSaveLoan: (String, LoanIn, () -> Unit) -> Unit,
    onRepayLoan: (String, RepayIn, () -> Unit) -> Unit,
    onDeleteLoan: (String, (LoanDeleted) -> Unit) -> Unit,
    onRestoreLoan: (LoanDeleted) -> Unit,
    onAssetsErrorShown: () -> Unit,
    funds: ScreenState<GoalsOut>,
    openFunds: FundsTarget?,
    onOpenFundsConsumed: () -> Unit,
    onOpenFunds: () -> Unit,
    onOpenSpending: () -> Unit,
    onRefreshFunds: () -> Unit,
    onCreateGoal: (GoalIn, () -> Unit) -> Unit,
    onSaveGoal: (String, GoalIn, () -> Unit) -> Unit,
    onDeleteGoal: (String, (GoalDeleted) -> Unit) -> Unit,
    onRestoreGoal: (GoalDeleted) -> Unit,
    onFundsErrorShown: () -> Unit,
    editIncomeId: String? = null,
    onEditIncomeConsumed: () -> Unit = {},
    onCreateIncome: (IncomeIn, () -> Unit) -> Unit = { _, _ -> },
    onSaveIncome: (String, IncomeIn, () -> Unit) -> Unit = { _, _, _ -> },
    onDeleteIncome: (String, (IncomeOut) -> Unit) -> Unit = { _, _ -> },
    onRestoreIncome: (IncomeOut) -> Unit = {},
    onSetStartDay: (Int, (ExpenseSettingsChange) -> Unit) -> Unit = { _, _ -> },
    startDaySaving: Boolean = false,
) {
    val locale = LocalConfiguration.current.locales[0]
    val data = state as? ScreenState.Data
    val loaded = data?.value
    val items = loaded?.items

    // The editor's own state, saved across a rotation, as NotesScreen's: which expense is open,
    // what it opened with (the dirty check) and what has been typed since.
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var seed by rememberSaveable { mutableStateOf<ExpenseDraft?>(null) }
    var draft by rememberSaveable { mutableStateOf<ExpenseDraft?>(null) }
    // Whether this editor tried a save or a delete; only then is the standing error its own.
    var actionAttempted by rememberSaveable(target) { mutableStateOf(false) }
    // The categories sheet, and whether it tried a write: only then is the standing error its own.
    var managing by rememberSaveable { mutableStateOf(false) }
    var categoryAttempted by rememberSaveable(managing) { mutableStateOf(false) }
    // The budget editor: whose budget, what it opened with, what has been typed, and whether it
    // tried a save or a turn-off.
    var budgetFor by rememberSaveable { mutableStateOf<String?>(null) }
    var budgetSeed by rememberSaveable { mutableStateOf<BudgetDraft?>(null) }
    var budgetDraft by rememberSaveable { mutableStateOf<BudgetDraft?>(null) }
    var budgetAttempted by rememberSaveable(budgetFor) { mutableStateOf(false) }
    // Which view shows (spec §4.1): Spending unless a card or a link asks for Assets. Saved across a rotation.
    var view by rememberSaveable { mutableStateOf(ExpensesView.Spending) }
    val assetsData = assets as? ScreenState.Data
    val assetsLoaded = assetsData?.value
    // The account sheet: which account (NEW_ACCOUNT while adding), what it opened with, what has been typed,
    // whether it tried a save or a delete, and whether it opens on the balance.
    var accountFor by rememberSaveable { mutableStateOf<String?>(null) }
    var accountSeed by rememberSaveable { mutableStateOf<AccountDraft?>(null) }
    var accountDraft by rememberSaveable { mutableStateOf<AccountDraft?>(null) }
    var accountAttempted by rememberSaveable(accountFor) { mutableStateOf(false) }
    var focusBalance by rememberSaveable { mutableStateOf(false) }
    // A card's or a link's account, held until the Assets view has loaded.
    var pendingAccount by rememberSaveable { mutableStateOf<String?>(null) }
    // The loan sheet, as the account sheet: which loan (NEW_LOAN while adding), what it opened with, what has been
    // typed, and whether it tried a save or a delete.
    var loanFor by rememberSaveable { mutableStateOf<String?>(null) }
    var loanSeed by rememberSaveable { mutableStateOf<LoanDraft?>(null) }
    var loanDraft by rememberSaveable { mutableStateOf<LoanDraft?>(null) }
    var loanAttempted by rememberSaveable(loanFor) { mutableStateOf(false) }
    // Whether "Done (N)" shows the settled loans; collapsed until the user opens it (spec §4.2).
    var doneOpen by rememberSaveable { mutableStateOf(false) }
    // A card's, a link's or a push's loan, held until the Assets view has loaded.
    var pendingLoan by rememberSaveable { mutableStateOf<String?>(null) }
    val fundsData = funds as? ScreenState.Data
    val fundsLoaded = fundsData?.value
    // The goal sheet, as the loan sheet: which goal (NEW_GOAL while adding), what it opened with, what has been typed,
    // and whether it tried a save or a delete.
    var goalFor by rememberSaveable { mutableStateOf<String?>(null) }
    var goalSeed by rememberSaveable { mutableStateOf<GoalDraft?>(null) }
    var goalDraft by rememberSaveable { mutableStateOf<GoalDraft?>(null) }
    var goalAttempted by rememberSaveable(goalFor) { mutableStateOf(false) }
    // Whether "Reached (N)" shows the reached funds; collapsed until the user opens it (spec §4.2).
    var reachedOpen by rememberSaveable { mutableStateOf(false) }
    // A card's or a link's goal, held until the Funds view has loaded.
    var pendingGoal by rememberSaveable { mutableStateOf<String?>(null) }
    // The income sheet (spec §4.4), as the expense editor's: which income (NEW_INCOME while adding), what it opened with,
    // what has been typed, and whether it tried a save or a delete.
    var incomeFor by rememberSaveable { mutableStateOf<String?>(null) }
    var incomeSeed by rememberSaveable { mutableStateOf<IncomeDraft?>(null) }
    var incomeDraft by rememberSaveable { mutableStateOf<IncomeDraft?>(null) }
    var incomeAttempted by rememberSaveable(incomeFor) { mutableStateOf(false) }
    // The month-start sheet (pay-period spec §5.3), and whether it tried a Save. Its selection lives in the sheet.
    var monthStartOpen by rememberSaveable { mutableStateOf(false) }
    var monthStartAttempted by rememberSaveable(monthStartOpen) { mutableStateOf(false) }
    val inlineError = (monthStartOpen && monthStartAttempted) ||
        (target != null && actionAttempted) ||
        (managing && categoryAttempted) ||
        (budgetFor != null && budgetAttempted) ||
        (incomeFor != null && incomeAttempted)

    // Closing forgets a failed Save's error, so it does not resurface as a snackbar.
    fun closeMonthStart() {
        monthStartOpen = false
        if (monthStartAttempted) onErrorShown()
    }

    // Closing forgets an attempt's failure, as closeEditor does.
    fun closeIncome() {
        incomeFor = null
        incomeSeed = null
        incomeDraft = null
        if (incomeAttempted) onErrorShown()
    }

    fun openEditor(expense: ExpenseOut?) {
        if (incomeFor != null) closeIncome()
        val start = expense?.let { ExpenseDraft.of(it, loaded?.categories.orEmpty()) } ?: ExpenseDraft(
            amount = "",
            currency = newExpenseCurrency(loaded?.selectedCurrency, items.orEmpty().map { it.currency }, locale),
            title = "",
            category = loaded?.categories?.firstOrNull()?.key ?: OTHER_KEY,
            // Into the month on screen: a past month's expense would otherwise land today, out of sight.
            day = loaded?.let { newExpenseDay(it.month, it.toDay, today) } ?: today,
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

    // The same for the categories sheet.
    fun closeCategories() {
        managing = false
        if (categoryAttempted) onErrorShown()
    }

    // And for the budget editor.
    fun closeBudget() {
        budgetFor = null
        budgetSeed = null
        budgetDraft = null
        if (budgetAttempted) onErrorShown()
    }

    // And for the account sheet, whose failures are the Assets view's.
    fun closeAccount() {
        accountFor = null
        accountSeed = null
        accountDraft = null
        focusBalance = false
        if (accountAttempted) onAssetsErrorShown()
    }

    // And for the loan sheet, whose failures are the Assets view's too.
    fun closeLoan() {
        loanFor = null
        loanSeed = null
        loanDraft = null
        if (loanAttempted) onAssetsErrorShown()
    }

    // And for the goal sheet, whose failures are the Funds view's.
    fun closeGoal() {
        goalFor = null
        goalSeed = null
        goalDraft = null
        if (goalAttempted) onFundsErrorShown()
    }

    fun openBudgetEditor(currency: String) {
        val month = loaded ?: return
        val budget = month.budgets.find { it.currency == currency } ?: return
        // Sheets never stack: the budget editor replaces whichever one is open.
        if (monthStartOpen) closeMonthStart()
        if (incomeFor != null) closeIncome()
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (accountFor != null) closeAccount()
        if (loanFor != null) closeLoan()
        if (goalFor != null) closeGoal()
        val start = BudgetDraft.of(budget, month.categories)
        budgetFor = currency
        budgetSeed = start
        budgetDraft = start
    }

    fun openAccountSheet(account: AccountOut?, kind: String = ASSET) {
        // Sheets never stack.
        if (monthStartOpen) closeMonthStart()
        if (incomeFor != null) closeIncome()
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (loanFor != null) closeLoan()
        if (goalFor != null) closeGoal()
        val start = account?.let { AccountDraft.of(it, today) } ?: AccountDraft.new(
            kind,
            newAccountCurrency(assetsLoaded?.currency, loaded?.selectedCurrency, locale),
            today,
        )
        accountFor = account?.id ?: NEW_ACCOUNT
        accountSeed = start
        accountDraft = start
        // A row opens on its balance, the field most often changed (spec §4.3).
        focusBalance = account != null
    }

    fun openLoanSheet(loan: LoanOut?) {
        // Sheets never stack.
        if (monthStartOpen) closeMonthStart()
        if (incomeFor != null) closeIncome()
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (accountFor != null) closeAccount()
        if (goalFor != null) closeGoal()
        val start = loan?.let(LoanDraft::of) ?: LoanDraft.new(
            newAccountCurrency(assetsLoaded?.currency, loaded?.selectedCurrency, locale),
            today,
        )
        loanFor = loan?.id ?: NEW_LOAN
        loanSeed = start
        loanDraft = start
    }

    // A new goal's currency: the funds' own first, else the Spending view's, else the locale's.
    fun newGoal() = GoalDraft.new(
        newAccountCurrency(fundsLoaded?.goals?.firstOrNull()?.currency, loaded?.selectedCurrency, locale),
    )

    // The goals as they are now: a row leaving the list still holds the handler it was composed with, whose own
    // `fundsLoaded` is the list from before it left.
    val liveGoals = rememberUpdatedState(fundsLoaded?.goals)

    /**
     * [goal]'s sheet, or a new goal's, which [start] may fill (the empty state's Tết). A goal the loaded view no longer
     * holds opens nothing: a row animating out keeps its old tap, as AssetsViewModel.repayLoan guards its Repaid.
     */
    fun openGoalSheet(goal: GoalOut?, start: GoalDraft? = null) {
        if (goal != null && liveGoals.value?.none { it.id == goal.id } != false) return
        // Sheets never stack.
        if (monthStartOpen) closeMonthStart()
        if (incomeFor != null) closeIncome()
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (accountFor != null) closeAccount()
        if (loanFor != null) closeLoan()
        val seedNow = goal?.let(GoalDraft::of) ?: newGoal()
        goalFor = goal?.id ?: NEW_GOAL
        // The empty state's Tết button opens a clean sheet: its fill is the seed, so dismissing asks nothing.
        goalSeed = start ?: seedNow
        goalDraft = start ?: seedNow
    }

    // The incomes as they are now: a row fading out after a delete keeps the tap it was composed with.
    val liveIncomes = rememberUpdatedState(loaded?.incomes)

    fun openIncomeSheet(income: IncomeOut?) {
        if (income != null && liveIncomes.value?.none { it.id == income.id } != false) return
        val month = loaded ?: return
        // Sheets never stack: the income sheet replaces whichever one is open.
        if (monthStartOpen) closeMonthStart()
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (accountFor != null) closeAccount()
        if (loanFor != null) closeLoan()
        if (goalFor != null) closeGoal()
        // A new one in the ring's currency, dated into the month on screen (spec §4.4).
        val start = income?.let(IncomeDraft::of)
            ?: newIncome(
                month.selectedCurrency,
                month.items.map { it.currency },
                month.month,
                month.toDay,
                today,
                locale,
            )
        incomeFor = income?.id ?: NEW_INCOME
        incomeSeed = start
        incomeDraft = start
    }

    // From the foot of the month, the switcher's label or the budget editor (pay-period spec §5.3).
    fun openMonthStart() {
        if (loaded == null) return
        // Sheets never stack: the editor's row drops its typed limits, as its Manage categories does.
        if (incomeFor != null) closeIncome()
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (accountFor != null) closeAccount()
        if (loanFor != null) closeLoan()
        if (goalFor != null) closeGoal()
        monthStartOpen = true
    }

    LaunchedEffect(editExpenseId, items) {
        val expense = items?.find { it.id == editExpenseId } ?: return@LaunchedEffect
        // Sheets never stack: a card's Edit replaces the categories sheet or the budget editor.
        if (monthStartOpen) closeMonthStart()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (accountFor != null) closeAccount()
        if (loanFor != null) closeLoan()
        if (goalFor != null) closeGoal()
        view = ExpensesView.Spending
        openEditor(expense)
        onEditConsumed()
    }

    // An income card's Open: that income's sheet, over its month, once it is loaded; then never again.
    LaunchedEffect(editIncomeId, loaded?.incomes) {
        val income = loaded?.incomes?.find { it.id == editIncomeId } ?: return@LaunchedEffect
        view = ExpensesView.Spending
        openIncomeSheet(income)
        onEditIncomeConsumed()
    }

    // The budget card's Open: that currency's editor, over that currency's month, once it is loaded.
    LaunchedEffect(openBudget, loaded?.budgets) {
        val currency = openBudget?.takeIf { c -> loaded?.budgets?.any { it.currency == c } == true }
            ?: return@LaunchedEffect
        view = ExpensesView.Spending
        onSelectCurrency(currency)
        openBudgetEditor(currency)
        onOpenBudgetConsumed()
    }

    // A reload can drop the open currency (no spending this month or last, its budget turned off
    // elsewhere). The editor then has nothing to draw, so it closes instead of standing invisible
    // and keeping later errors out of the snackbar.
    val budgetGone = budgetFor != null && loaded != null && loaded.budgets.none { it.currency == budgetFor }
    LaunchedEffect(budgetGone) { if (budgetGone) closeBudget() }

    // A card or a link asks for the Assets view (plan 1 deviation 1): show it, ask for the card's currency on the
    // view's first open, and hold its account until the view has loaded.
    LaunchedEffect(openAssets) {
        val asked = openAssets ?: return@LaunchedEffect
        // Sheets never stack: arriving on Assets closes whichever Spending sheet is open.
        if (monthStartOpen) closeMonthStart()
        if (incomeFor != null) closeIncome()
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (goalFor != null) closeGoal()
        view = ExpensesView.Assets
        onOpenAssets(asked.currency)
        pendingAccount = asked.account
        pendingLoan = asked.loan
        onOpenAssetsConsumed()
    }
    // The Assets view loads when it shows: a tap on the switch, or a view restored after process death. The first
    // open asks for the Spending view's currency (spec §4.2); a card's, asked above, went first.
    // The key, not the live state: a card's effect may have changed the view before this one first runs.
    val shownView = view
    LaunchedEffect(shownView) {
        when (shownView) {
            ExpensesView.Assets -> onOpenAssets(loaded?.selectedCurrency)
            // Each time it shows, quietly over what stands: a balance set elsewhere moves a linked fund (deviation 11).
            ExpensesView.Funds -> onOpenFunds()
            // Each time it shows again, quietly: a fund made, renamed or deleted on Funds (ruling 10).
            ExpensesView.Spending -> onOpenSpending()
        }
    }
    // Spent once the view has loaded, found or not: an account gone since the link was made is ignored (spec §4.5).
    LaunchedEffect(pendingAccount, assetsLoaded?.accounts) {
        val id = pendingAccount ?: return@LaunchedEffect
        val accounts = assetsLoaded?.accounts ?: return@LaunchedEffect
        pendingAccount = null
        accounts.find { it.id == id }?.let { openAccountSheet(it) }
    }
    // A reload can drop the open account (deleted elsewhere, or the view moved to another currency): the sheet
    // closes, as the budget editor does.
    val openAccountId = accountFor?.takeIf { it != NEW_ACCOUNT }
    val accountGone = openAccountId != null &&
        assetsLoaded != null &&
        assetsLoaded.accounts.none { it.id == openAccountId }
    LaunchedEffect(accountGone) { if (accountGone) closeAccount() }
    // The same for a loan (spec §4.5): its sheet opens once it is among the loaded view's loans; a gone one is ignored.
    LaunchedEffect(pendingLoan, assetsLoaded?.loans) {
        val id = pendingLoan ?: return@LaunchedEffect
        val loans = assetsLoaded?.loans ?: return@LaunchedEffect
        pendingLoan = null
        loans.find { it.id == id }?.let { openLoanSheet(it) }
    }
    val openLoanId = loanFor?.takeIf { it != NEW_LOAN }
    val loanGone = openLoanId != null && assetsLoaded != null && assetsLoaded.loans.none { it.id == openLoanId }
    LaunchedEffect(loanGone) { if (loanGone) closeLoan() }

    // A card or a link asks for the Funds view (spec §4.4): show it, load it, and hold its goal until it has loaded.
    LaunchedEffect(openFunds) {
        val asked = openFunds ?: return@LaunchedEffect
        // Sheets never stack: arriving on Funds closes whichever sheet is open, a goal's too (it may be another's).
        if (monthStartOpen) closeMonthStart()
        if (incomeFor != null) closeIncome()
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (accountFor != null) closeAccount()
        if (loanFor != null) closeLoan()
        if (goalFor != null) closeGoal()
        view = ExpensesView.Funds
        onOpenFunds()
        pendingGoal = asked.goal
        onOpenFundsConsumed()
    }
    // Spent once the view has loaded, found or not: a goal gone since the card was made is ignored (spec §4.4).
    LaunchedEffect(pendingGoal, fundsLoaded?.goals) {
        val id = pendingGoal ?: return@LaunchedEffect
        val goals = fundsLoaded?.goals ?: return@LaunchedEffect
        pendingGoal = null
        goals.find { it.id == id }?.let { openGoalSheet(it) }
    }
    // A reload can drop the open goal (deleted in chat): the sheet closes, as the loan sheet does.
    val openGoalId = goalFor?.takeIf { it != NEW_GOAL }
    val goalGone = openGoalId != null && fundsLoaded != null && fundsLoaded.goals.none { it.id == openGoalId }
    LaunchedEffect(goalGone) { if (goalGone) closeGoal() }

    // The one list both views share. A tap on the switch needs it on screen, so the title and the switch stay where
    // they are; a card or a link can change the view with the list scrolled past them, and the new view then starts
    // at its top. The first value is the restored one, not a change.
    val listState = rememberLazyListState()
    LaunchedEffect(listState) {
        snapshotFlow { view }.drop(1).collect {
            if (listState.firstVisibleItemIndex > SWITCH_INDEX) listState.scrollToItem(0)
        }
    }
    // Two currencies are never summed: the list, like the total, is the selected one's. The server sends the month
    // newest day first, so grouping keeps the days in order.
    val days = remember(loaded) { loaded?.let(::dayRowsOf).orEmpty() }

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

    // As an expense: gone at once, then Undo restores exactly what DELETE returned; only on success.
    val incomeDeletedText = stringResource(R.string.expenses_income_deleted)
    fun deleteIncome(id: String) {
        incomeAttempted = true
        onDeleteIncome(id) { removed ->
            closeIncome()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(incomeDeletedText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestoreIncome(removed)
            }
        }
    }

    // The whole income; closed only once the write landed, so a failed save keeps the draft in the fields.
    fun saveIncome(id: String, open: IncomeDraft) {
        incomeAttempted = true
        if (!open.isValid) return
        if (id == NEW_INCOME) {
            onCreateIncome(open.toInput()) { closeIncome() }
        } else {
            onSaveIncome(id, open.toInput()) { closeIncome() }
        }
    }

    // Deleting a category closes the sheet first: its scrim would hide the Undo. The texts are
    // read here, in composition, and the count filled in by the callback from what DELETE moved.
    val resources = LocalResources.current
    val categoryDeletedText = stringResource(R.string.expenses_category_deleted)
    val otherName = lookOf(OTHER_KEY, loaded?.categories.orEmpty()).label
    fun deleteCategory(category: CategoryOut) {
        categoryAttempted = true
        onDeleteCategory(category.key) { deleted ->
            managing = false
            val moved = deleted.movedExpenseIds.size
            val text = if (moved == 0) {
                categoryDeletedText
            } else {
                resources.getQuantityString(R.plurals.expenses_category_moved, moved, moved, otherName)
            }
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(text, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestoreCategory(deleted)
            }
        }
    }

    // Turning a budget off closes the editor first, as deleting a category does; Undo puts back
    // exactly the limits DELETE returned, in [month], the one turned off: the user may have stepped
    // to another month before tapping Undo, and that month's own budget must not change.
    fun turnOffBudget(currency: String, month: YearMonth) {
        budgetAttempted = true
        onTurnOffBudget(currency, month) { removed ->
            closeBudget()
            val text = resources.getString(R.string.expenses_budget_turned_off, currency)
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(text, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onSaveBudget(currency, removed.limits, month) {}
            }
        }
    }

    // Deleting an account closes its sheet first, as deleting a category does; Undo restores exactly what
    // DELETE returned, history included.
    val accountDeletedText = stringResource(R.string.expenses_account_deleted)
    fun deleteAccount(id: String) {
        accountAttempted = true
        onDeleteAccount(id) { removed ->
            closeAccount()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(accountDeletedText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestoreAccount(removed)
            }
        }
    }

    fun saveAccount(id: String, open: AccountDraft) {
        accountAttempted = true
        val seedNow = accountSeed ?: return
        if (!open.isValid) return
        if (id == NEW_ACCOUNT) {
            onCreateAccount(open.toInput()) { closeAccount() }
        } else {
            // Only what changed (spec §4.3). Details that went through on a try whose balance failed become the
            // seed's, so the retry re-sends only what still differs from what the server holds.
            onSaveAccount(
                id,
                open.toEdit().takeIf { open.detailsChanged(seedNow) },
                open.toBalance().takeIf { open.balanceChanged(seedNow) },
                // Only while this account's sheet is still the open one.
                { if (accountFor == id) accountSeed = accountSeed?.withDetailsOf(open) },
                { closeAccount() },
            )
        }
    }

    // Deleting a loan closes its sheet first, as deleting an account does; Undo restores exactly what DELETE returned.
    val loanDeletedText = stringResource(R.string.expenses_loan_deleted)
    fun deleteLoan(id: String) {
        loanAttempted = true
        onDeleteLoan(id) { removed ->
            closeLoan()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(loanDeletedText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestoreLoan(removed)
            }
        }
    }

    fun saveLoan(id: String, open: LoanDraft) {
        loanAttempted = true
        if (!open.isValid) return
        when {
            id == NEW_LOAN -> onCreateLoan(open.toInput()) { closeLoan() }
            // Nothing changed: nothing to send.
            open == loanSeed -> closeLoan()
            else -> onSaveLoan(id, open.toInput()) { closeLoan() }
        }
    }

    // The one-tap Repaid (spec §4.2): all that remains, as of today. Undo puts the loan back as it was (deviation 5).
    val repaidText = stringResource(R.string.expenses_loan_marked_repaid)
    fun repay(loan: LoanOut) {
        val before = loan.toInput()
        onRepayLoan(loan.id, repayAll(loan, today)) {
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(repaidText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onSaveLoan(loan.id, before) {}
            }
        }
    }

    // Deleting a goal closes its sheet first, as deleting a loan does; Undo restores exactly what DELETE returned.
    val goalDeletedText = stringResource(R.string.expenses_goal_deleted)
    fun deleteGoal(id: String) {
        goalAttempted = true
        onDeleteGoal(id) { removed ->
            closeGoal()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(goalDeletedText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestoreGoal(removed)
            }
        }
    }

    fun saveGoal(id: String, open: GoalDraft) {
        goalAttempted = true
        if (!open.isValid) return
        when {
            id == NEW_GOAL -> onCreateGoal(open.toInput()) { closeGoal() }
            // Nothing that would be sent changed (a toggle there and back): nothing to send.
            open.toInput() == goalSeed?.takeIf { it.isValid }?.toInput() -> closeGoal()
            else -> onSaveGoal(id, open.toInput()) { closeGoal() }
        }
    }
    val tetName = stringResource(R.string.expenses_goal_tet)

    // A new start day re-cuts every month, the Assets view's too (spec decisions 1 and 4); that view reloads only when
    // unloaded, so a loaded one is refreshed here. Read live: the answer lands compositions after the tap.
    val assetsShown = rememberUpdatedState(assetsLoaded != null)
    fun recutAssets() {
        if (assetsShown.value) onRefreshAssets()
    }

    // Closed once the PUT landed, as the other sheets close on success; a failure stays inside it (spec §5.3). Then the
    // snackbar says the new day, and the first budget that now starts later when there is one; Undo PUTs the day the
    // answer says it replaced.
    fun setStartDay(day: Int) {
        monthStartAttempted = true
        onSetStartDay(day) { change ->
            closeMonthStart()
            recutAssets()
            val text = startDaySavedText(change, resources, today, locale)
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(text, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onSetStartDay(change.previousStartDay) { recutAssets() }
            }
        }
    }

    // No imePadding: the accessory rides the keyboard by the union rule (spec §2). The scaffold
    // hosts the one snackbar, Undo and errors alike, above the accessory.
    SuperinScaffold(
        snackbarHostState = snackbar,
        accessory = {
            // The accessory follows the view (plan 1 deviation 8): its label cross-fades, and the outgoing one is
            // not spoken. Present from the start, enabled once its view has loaded.
            Crossfade(view, animationSpec = Motion.fast(), label = "accessory") { shown ->
                when (shown) {
                    ExpensesView.Spending -> AccessoryButton(
                        com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                        label = stringResource(R.string.expenses_add),
                        onClick = { openEditor(null) },
                        modifier = Modifier.semanticsOnlyWhen(shown == view),
                        enabled = state is ScreenState.Data,
                    )
                    ExpensesView.Assets -> AccessoryButton(
                        com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                        label = stringResource(R.string.expenses_account_add),
                        onClick = { openAccountSheet(null) },
                        modifier = Modifier.semanticsOnlyWhen(shown == view),
                        enabled = assets is ScreenState.Data,
                    )
                    ExpensesView.Funds -> AccessoryButton(
                        com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                        label = stringResource(R.string.expenses_goal_new),
                        onClick = { openGoalSheet(null) },
                        modifier = Modifier.semanticsOnlyWhen(shown == view),
                        enabled = funds is ScreenState.Data,
                    )
                }
            }
        },
    ) { padding ->
        // One list for all three views, as the Store's All | Installed (spec §4.6): the large title and the switch
        // are fixed items that never move, and the switch changes only the items under them, which leave and arrive
        // with rowMotion while the capsule glides. The pull refreshes the view on screen.
        ExpensesViews(
            view = view,
            onView = { view = it },
            padding = padding,
            refreshing = when (view) {
                ExpensesView.Spending -> state.isRefreshing
                ExpensesView.Assets -> assets.isRefreshing
                ExpensesView.Funds -> funds.isRefreshing
            },
            onRefresh = when (view) {
                ExpensesView.Spending -> onRefresh
                ExpensesView.Assets -> onRefreshAssets
                ExpensesView.Funds -> onRefreshFunds
            },
            listState = listState,
        ) {
            when (view) {
                ExpensesView.Spending -> spendingItems(
                    state,
                    days,
                    today,
                    locale,
                    onRetry = onRefresh,
                    onPreviousMonth = onPreviousMonth,
                    onNextMonth = onNextMonth,
                    onSelectCurrency = onSelectCurrency,
                    onOpen = ::openEditor,
                    onManage = { managing = true },
                    onMonthStart = ::openMonthStart,
                    onOpenBudget = ::openBudgetEditor,
                    onAddIncome = { openIncomeSheet(null) },
                    onOpenIncome = ::openIncomeSheet,
                )
                ExpensesView.Assets -> assetsItems(
                    assets,
                    today,
                    locale,
                    doneOpen = doneOpen,
                    onRetry = onRefreshAssets,
                    onSelectCurrency = onSelectAssetsCurrency,
                    onOpenAccount = { openAccountSheet(it) },
                    onAdd = { kind -> openAccountSheet(null, kind) },
                    onToggleDone = { doneOpen = !doneOpen },
                    onOpenLoan = ::openLoanSheet,
                    onRepay = ::repay,
                    onAddLoan = { openLoanSheet(null) },
                )
                ExpensesView.Funds -> fundsItems(
                    funds,
                    today,
                    locale,
                    reachedOpen = reachedOpen,
                    onRetry = onRefreshFunds,
                    onOpen = { openGoalSheet(it) },
                    onAdd = { openGoalSheet(null) },
                    // Hidden after the Tết table's last date (deviation 14).
                    onAddTet = newGoal().withTet(tetName, today)?.let { start -> { openGoalSheet(null, start) } },
                    onToggleReached = { reachedOpen = !reachedOpen },
                )
            }
        }
    }
    SuperinMessageSnackbar(
        data?.error.takeUnless { inlineError },
        snackbar,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )
    // The Assets view's failures share the one snackbar; one a sheet of its tried shows inside that sheet instead.
    SuperinMessageSnackbar(
        assetsData?.error.takeUnless { (accountFor != null && accountAttempted) || (loanFor != null && loanAttempted) },
        snackbar,
        onShown = onAssetsErrorShown,
        onRetry = onRefreshAssets.takeIf { assetsData?.reloadFailed == true },
    )
    // The Funds view's failures share it too; one the goal sheet tried shows inside the sheet instead.
    SuperinMessageSnackbar(
        fundsData?.error.takeUnless { goalFor != null && goalAttempted },
        snackbar,
        onShown = onFundsErrorShown,
        onRetry = onRefreshFunds.takeIf { fundsData?.reloadFailed == true },
    )

    val id = target
    val open = draft
    if (id != null && open != null) {
        val expense = items?.find { it.id == id }
        // Keyed by expense: another expense never inherits this one's add row, date picker or fund chips.
        key(id) {
            ExpenseEditorSheet(
                editing = id != NEW_EXPENSE,
                draft = open,
                onDraft = { draft = it },
                dirty = open != seed,
                currencies = loaded?.currencies.orEmpty(),
                categories = loaded?.categories.orEmpty(),
                funds = loaded?.funds.orEmpty(),
                canAddCategory = loaded?.customCategories == true,
                // A failed create shows inside this sheet, as a failed save does.
                onAddCategory = { input, done ->
                    actionAttempted = true
                    onCreateCategory(input, done)
                },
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

    val incomeId = incomeFor
    val incomeOpen = incomeDraft
    if (incomeId != null && incomeOpen != null) {
        val income = loaded?.incomes?.find { it.id == incomeId }
        // Keyed by income: another income never inherits this one's date picker.
        key(incomeId) {
            IncomeSheet(
                editing = incomeId != NEW_INCOME,
                draft = incomeOpen,
                onDraft = { incomeDraft = it },
                dirty = incomeOpen != incomeSeed,
                currencies = loaded?.currencies.orEmpty(),
                today = today,
                // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
                error = if (incomeAttempted) data?.error else null,
                onSave = { saveIncome(incomeId, incomeOpen) },
                // Only an income still in the loaded month can be deleted and put back.
                onDelete = income?.let { { deleteIncome(it.id) } },
                onDismiss = ::closeIncome,
            )
        }
    }

    val budgetCurrency = budgetFor
    val budgetOpen = budgetDraft
    val budgetShown = loaded?.budgets?.find { it.currency == budgetCurrency }
    if (loaded != null && budgetCurrency != null && budgetOpen != null && budgetShown != null) {
        BudgetEditorSheet(
            currency = budgetCurrency,
            month = loaded.month,
            startDay = loaded.startDay,
            fromDay = loaded.fromDay,
            today = today,
            budget = budgetShown,
            categories = loaded.categories,
            draft = budgetOpen,
            onDraft = { budgetDraft = it },
            dirty = budgetOpen != budgetSeed,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (budgetAttempted) data?.error else null,
            onSave = {
                budgetAttempted = true
                if (budgetOpen.isValid(loaded.categories.map { it.key })) {
                    onSaveBudget(budgetCurrency, budgetOpen.toLimits(), loaded.month) { closeBudget() }
                }
            },
            onTurnOff = { turnOffBudget(budgetCurrency, loaded.month) }.takeIf { budgetShown.active },
            // Sheets never stack: the categories sheet takes this one's place (plan 2 deviation 4).
            onManageCategories = {
                closeBudget()
                managing = true
            },
            // The same hand-off to the month-start sheet (pay-period spec §5.3): openMonthStart closes this one.
            onMonthStart = ::openMonthStart,
            onDismiss = ::closeBudget,
        )
    }

    if (monthStartOpen && loaded != null) {
        MonthStartSheet(
            current = loaded.startDay,
            today = today,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (monthStartAttempted) data?.error else null,
            saving = startDaySaving,
            onSave = ::setStartDay,
            onDismiss = ::closeMonthStart,
        )
    }

    if (managing && loaded != null) {
        CategoriesSheet(
            categories = loaded.categories,
            canAdd = loaded.customCategories,
            error = if (categoryAttempted) data?.error else null,
            onCreate = { input, done ->
                categoryAttempted = true
                onCreateCategory(input) { done() }
            },
            onUpdate = { key, input, done ->
                categoryAttempted = true
                onUpdateCategory(key, input, done)
            },
            onDelete = ::deleteCategory,
            onDismiss = ::closeCategories,
            budgetActive = loaded.budgets.any { it.active },
            // A failed write's error stays on the page that tried it, not on the next one.
            onPageChange = {
                if (categoryAttempted) {
                    onErrorShown()
                    categoryAttempted = false
                }
            },
        )
    }

    val accountId = accountFor
    val accountOpen = accountDraft
    if (accountId != null && accountOpen != null) {
        AccountSheet(
            editing = accountId != NEW_ACCOUNT,
            draft = accountOpen,
            onDraft = { accountDraft = it },
            dirty = accountOpen != accountSeed,
            // The Assets view's currencies, then the Spending view's: a new account is most likely in one of them.
            currencies = assetsLoaded?.currencies.orEmpty() + loaded?.currencies.orEmpty(),
            today = today,
            focusBalance = focusBalance,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (accountAttempted) assetsData?.error else null,
            onSave = { saveAccount(accountId, accountOpen) },
            onDelete = { deleteAccount(accountId) }.takeIf { accountId != NEW_ACCOUNT },
            deleteName = accountSeed?.name.orEmpty(),
            onDismiss = ::closeAccount,
        )
    }

    val loanId = loanFor
    val loanOpen = loanDraft
    if (loanId != null && loanOpen != null) {
        LoanSheet(
            editing = loanId != NEW_LOAN,
            draft = loanOpen,
            onDraft = { loanDraft = it },
            dirty = loanOpen != loanSeed,
            // The Assets view's currencies, then the Spending view's, as the account sheet offers them.
            currencies = assetsLoaded?.currencies.orEmpty() + loaded?.currencies.orEmpty(),
            people = assetsLoaded?.people.orEmpty(),
            today = today,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (loanAttempted) assetsData?.error else null,
            // The sheet's draft less the repayments still leaving it, not the screen's own.
            onSave = { saveLoan(loanId, it) },
            onDelete = { deleteLoan(loanId) }.takeIf { loanId != NEW_LOAN },
            deleteName = loanSeed?.person.orEmpty(),
            onDismiss = ::closeLoan,
        )
    }

    val goalId = goalFor
    val goalOpen = goalDraft
    if (goalId != null && goalOpen != null) {
        // Keyed by goal: another goal never inherits this one's rows, picker or delete prompt.
        key(goalId) {
            GoalSheet(
                editing = goalId != NEW_GOAL,
                draft = goalOpen,
                onDraft = { goalDraft = it },
                dirty = goalOpen != goalSeed,
                accounts = fundsLoaded?.accounts.orEmpty(),
                // The funds' currencies, then the Spending view's, as the loan sheet offers them.
                currencies = fundsLoaded?.goals.orEmpty().map { it.currency } + loaded?.currencies.orEmpty(),
                today = today,
                // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
                error = if (goalAttempted) fundsData?.error else null,
                // The sheet's draft less the contributions still leaving it, not the screen's own.
                onSave = { saveGoal(goalId, it) },
                onDelete = { deleteGoal(goalId) }.takeIf { goalId != NEW_GOAL },
                deleteName = goalSeed?.name.orEmpty(),
                onDismiss = ::closeGoal,
                spent = spentShown(fundsLoaded?.goals?.find { it.id == goalId }),
            )
        }
    }
}

/**
 * Both views as one LazyColumn under the floating chrome (spec §2, §4.1), as the Store's list: the large title and the
 * switch are its first two items and never move; [content] adds the view's own items under them. One list, so the
 * title scrolls away with the rows and every row moves with [rowMotion].
 */
@Composable
internal fun ExpensesViews(
    view: ExpensesView,
    onView: (ExpensesView) -> Unit,
    padding: PaddingValues,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    SuperinRefreshBox(refreshing, onRefresh, padding.calculateTopPadding(), Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = padding) {
            item(key = "title") { LargeTitle(stringResource(R.string.expenses_title)) }
            // An item, so it scrolls away with the title (plan 1 deviation 8).
            item(key = "switch") { ViewSwitch(view, onView) }
            content()
        }
    }
}

/**
 * The Spending view under the title and the switch: the first load's skeleton or its retry, else the month capsule,
 * then the empty state, or the summary and the days as inset groups. Its keys are never the Assets view's, so a switch
 * is one set of rows leaving and another arriving.
 */
private fun LazyListScope.spendingItems(
    state: ScreenState<ExpensesContent>,
    days: Map<String, List<DayRow>>,
    today: LocalDate,
    locale: Locale,
    onRetry: () -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectCurrency: (String) -> Unit,
    onOpen: (ExpenseOut) -> Unit,
    onManage: () -> Unit,
    onMonthStart: () -> Unit,
    onOpenBudget: (String) -> Unit,
    onAddIncome: () -> Unit,
    onOpenIncome: (IncomeOut) -> Unit,
) {
    val content = when (state) {
        ScreenState.Loading -> return item(key = "spending-loading") { SuperinSkeleton(rowMotion()) }
        is ScreenState.Error -> return item(key = "spending-error") {
            SuperinErrorRetry(state.message, onRetry, rowMotion().fillParentMaxHeight(FIRST_LOAD_ERROR_HEIGHT))
        }
        is ScreenState.Data -> state.value
    }
    // Empty only with nothing to show at all: a month with a budget, or last month's spending to
    // suggest one from, keeps its summary even before its first expense.
    val empty = content.items.isEmpty() && content.budgets.isEmpty() && content.incomes.isEmpty()
    item(key = "month") {
        // There on an empty month too: one the user can step back from.
        // Keyed by what the label reads, not the whole month: its equals walks up to 500 rows.
        val label = remember(content.startDay, content.fromDay, content.toDay, today, locale) {
            content.switcherLabel(today, locale)
        }
        MonthSwitcher(
            content.month,
            onPreviousMonth,
            onNextMonth,
            content.canGoNext,
            rowMotion().padding(horizontal = Spacing.screenMargin),
            label = label,
            // The range is the shortcut to the day it starts on (spec §5.3); the month's name stays plain text.
            onLabelClick = label?.let { onMonthStart },
            labelDescription = label?.let { stringResource(R.string.expenses_month_start_label_cd, it) },
        )
    }
    if (empty) {
        item(key = "empty") {
            // An item, so the pull reaches it through the list and it fades with the rows; centred
            // in the viewport, as the shell's empty states are. The way into the categories sheet
            // is the page's foot, inside it: a separate item after a viewport-high one stayed half
            // under the accessory on a device.
            Column(rowMotion().fillParentMaxHeight()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    IllustratedState(
                        MascotPose.Rest,
                        title = stringResource(R.string.expenses_empty_title),
                        body = stringResource(R.string.expenses_empty_body),
                    )
                }
                MonthFoot(content.startDay, onManage, onMonthStart)
            }
        }
        return
    }
    item(key = "summary") {
        MonthSummary(
            content,
            locale,
            onSelectCurrency,
            onOpenBudget,
            rowMotion().padding(horizontal = Spacing.screenMargin),
        )
    }
    // Ruling 1: between the hero and By category. Its own item, so it comes and goes with item motion (spec §4.1);
    // none from an older server or for a month with no currency (ruling 4).
    val card = monthCardOf(content)
    val cardCurrency = content.selectedCurrency
    if (card != null && cardCurrency != null) {
        item(key = "month-card") {
            MonthCard(
                card,
                cardCurrency,
                locale,
                onAddIncome,
                rowMotion().padding(horizontal = Spacing.screenMargin),
            )
        }
    }
    item(key = "by-category") {
        CategoryBreakdown(content, locale, rowMotion().padding(horizontal = Spacing.screenMargin))
    }
    days.forEach { (day, rows) ->
        // A day is never an ObjectId, an `income-` key or one of the keys above, so it cannot collide.
        item(key = day) { SectionHeader(dayLabel(LocalDate.parse(day), today, locale), rowMotion()) }
        itemsIndexed(rows, key = { _, row -> row.key }) { i, row ->
            val placed = rowMotion().insetGroupItem(i, rows.size)
            when (row) {
                is DayRow.Income -> IncomeRow(
                    income = row.income,
                    locale = locale,
                    onOpen = { onOpenIncome(row.income) },
                    modifier = placed,
                    separator = i > 0,
                )
                is DayRow.Spent -> ExpenseRow(
                    expense = row.expense,
                    categories = content.categories,
                    locale = locale,
                    onOpen = { onOpen(row.expense) },
                    modifier = placed,
                    separator = i > 0,
                )
            }
        }
    }
    // Last, after the days: the way into the categories sheet (spec 1.5) and the month-start sheet. An empty month has
    // them inside its empty item.
    item(key = "manage") { MonthFoot(content.startDay, onManage, onMonthStart, rowMotion()) }
}

/**
 * The foot of the month, full or empty: the way into the categories sheet (spec 1.5), then the day the month starts on
 * (pay-period spec §5.3), there for a user who never budgets too.
 */
@Composable
private fun MonthFoot(startDay: Int, onManage: () -> Unit, onMonthStart: () -> Unit, modifier: Modifier = Modifier) {
    InsetGroup(modifier.padding(top = Spacing.xl, bottom = Spacing.base)) {
        SettingsRow(stringResource(R.string.expenses_categories_manage), onClick = onManage, chevron = true)
        InsetSeparator()
        MonthStartRow(startDay, onMonthStart)
    }
}

/** "Spending | Assets | Funds" under the large title (spec §4.1): each view draws it with its own segment selected. */
@Composable
internal fun ViewSwitch(view: ExpensesView, onView: (ExpensesView) -> Unit, modifier: Modifier = Modifier) {
    CapsuleSegmentedControl(
        listOf(
            stringResource(R.string.expenses_view_spending),
            stringResource(R.string.expenses_view_assets),
            stringResource(R.string.expenses_view_funds),
        ),
        selectedIndex = view.ordinal,
        onSelect = { onView(ExpensesView.entries[it]) },
        modifier = modifier.padding(horizontal = Spacing.screenMargin, vertical = Spacing.xs),
    )
}

/** A chip per currency, only when there are two or more; each view has its own (spec §4.2). */
@Composable
internal fun CurrencyChips(currencies: List<String>, selected: String?, onSelect: (String) -> Unit) {
    AnimatedRow(currencies.takeIf { it.size >= 2 }) { codes ->
        Row(
            Modifier
                .fillMaxWidth()
                .selectableGroup()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            codes.forEach { code ->
                CapsuleChip(code == selected, onClick = { onSelect(code) }, label = code, singleChoice = true)
            }
        }
    }
}

@Composable
internal fun dayLabel(day: LocalDate, today: LocalDate, locale: Locale): String = when (relativeDay(day, today)) {
    RelativeDay.Today -> stringResource(R.string.expenses_today)
    RelativeDay.Yesterday -> stringResource(R.string.expenses_yesterday)
    RelativeDay.Other -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
}

/**
 * The currency chips, then the hero: the ring with an active budget (spec §3.1), else the total, the comparison line
 * and "Set a budget". "By category" is its own item (ruling 1).
 */
@Composable
private fun MonthSummary(
    content: ExpensesContent,
    locale: Locale,
    onSelectCurrency: (String) -> Unit,
    onOpenBudget: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // No spacedBy: a hidden piece must leave no gap, so each piece carries its own spacing.
    Column(modifier) {
        CurrencyChips(content.currencies, content.selectedCurrency, onSelectCurrency)
        val budget = content.selectedBudget
        // A month with a budget but no spending yet still has a hero: its total is 0.
        val total = content.selectedTotal
            ?: CurrencyTotal(currency = budget?.currency ?: return@Column, total = "0", byCategory = emptyList())
        val active = budget?.takeIf { it.active }
        // Swaps the two heroes with a cross-fade; within one, the ring and the bars ease to new numbers.
        AnimatedContent(
            active,
            transitionSpec = {
                fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                    SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
            },
            contentKey = { it != null },
            label = "hero",
        ) { shown ->
            // The outgoing hero only fades on screen; one is read aloud.
            Column(Modifier.semanticsOnlyWhen((shown != null) == (active != null))) {
                if (shown != null) {
                    BudgetHero(
                        shown,
                        content.isCurrentMonth,
                        content.categories,
                        locale,
                        onOpen = { onOpenBudget(shown.currency) },
                    )
                } else {
                    // An outgoing total hero offers nothing while the ring fades in.
                    TotalHero(content, total, budget?.takeUnless { it.active }, locale, onOpenBudget)
                }
            }
        }
    }
}

/**
 * Today's hero (spec §3.1, no active budget): the total, the comparison line and "Set a budget" when
 * [budget] (inactive) offers one.
 */
@Composable
private fun TotalHero(
    content: ExpensesContent,
    total: CurrencyTotal,
    budget: CurrencyBudget?,
    locale: Locale,
    onOpenBudget: (String) -> Unit,
) {
    // No spacedBy: a hidden piece must leave no gap, so each piece carries its own spacing.
    Column {
        val current = formatMoney(total.total, total.currency, locale)
        // The spec's 34 Bold total (§4): the Large Title tier. A currency switch cross-fades it; the
        // outgoing figure only fades on screen, so one total is spoken.
        Crossfade(current, animationSpec = Motion.fast(), label = "total") { shown ->
            Text(shown, Modifier.semanticsOnlyWhen(shown == current), style = MaterialTheme.typography.displaySmall)
        }
        val comparison = content.previousTotal?.let { comparisonText(total, it, content.month.minusMonths(1), locale) }
        // The line fades between texts and in and out as the previous month gives it a direction.
        AnimatedContent(
            comparison,
            transitionSpec = {
                fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                    SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
            },
            label = "comparison",
        ) { shown ->
            if (shown != null) {
                Text(
                    shown,
                    Modifier.padding(top = Spacing.sm).semanticsOnlyWhen(shown == comparison),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Opens the editor on last month's spending; only for a currency the server can budget.
        AnimatedRow(budget, topGap = Spacing.md) {
            FilledTonalButton(onClick = { onOpenBudget(it.currency) }, shape = PillShape) {
                Text(stringResource(R.string.expenses_budget_set))
            }
        }
    }
}

/**
 * "By category" for the ring's currency (ruling 1): the budget's bars with an active budget, else one bar per category
 * with spending. Its own item, under the month card; the two cross-fade as the hero's do.
 */
@Composable
private fun CategoryBreakdown(content: ExpensesContent, locale: Locale, modifier: Modifier = Modifier) {
    val active = content.selectedBudget?.takeIf { it.active }
    AnimatedContent(
        active,
        modifier,
        transitionSpec = {
            fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
        },
        contentKey = { it != null },
        label = "byCategory",
    ) { shown ->
        Column(Modifier.semanticsOnlyWhen((shown != null) == (active != null))) {
            if (shown != null) {
                BudgetCategoryCard(shown, content.categories, locale)
            } else {
                AnimatedRow(content.selectedTotal?.takeIf { it.byCategory.isNotEmpty() }) {
                    CategoryCard(it, content.categories, locale)
                }
            }
        }
    }
}

/**
 * "↑ $96.20 vs September", or null when there is nothing to say: an unchanged month has no
 * direction to point, and "↑ $0.00" would read as a rise.
 */
@Composable
private fun comparisonText(
    current: CurrencyTotal,
    previous: CurrencyTotal,
    previousMonth: YearMonth,
    locale: Locale,
): String? {
    val difference = BigDecimal(current.total) - BigDecimal(previous.total)
    if (difference.signum() == 0) return null
    return stringResource(
        if (difference.signum() < 0) R.string.expenses_vs_previous_down else R.string.expenses_vs_previous_up,
        formatMoney(difference.abs().toPlainString(), current.currency, locale),
        monthInSentence(previousMonth, locale),
    )
}

/** One row per category with spending, largest first as the server sorts them, each with an amount / max bar. */
@Composable
private fun CategoryCard(total: CurrencyTotal, categories: List<CategoryOut>, locale: Locale) {
    val max = total.byCategory.maxOfOrNull { BigDecimal(it.total) } ?: BigDecimal.ZERO
    RaisedCard(Modifier.fillMaxWidth().padding(top = Spacing.base, bottom = Spacing.sm)) {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(stringResource(R.string.expenses_by_category), style = MaterialTheme.typography.titleSmall)
            total.byCategory.forEach { CategoryBar(it, categories, max, total.currency, locale) }
        }
    }
}

@Composable
private fun CategoryBar(
    row: CategoryTotal,
    categories: List<CategoryOut>,
    max: BigDecimal,
    currency: String,
    locale: Locale,
) {
    // Against the month's largest category: no limit to measure against without a budget.
    CategoryBarRow(
        look = lookOf(row.category, categories),
        trailing = formatMoney(row.total, currency, locale),
        fraction = fractionOf(row.total, max.toPlainString()),
        color = MaterialTheme.colorScheme.primary,
    )
}

/** One expense: a row of its day's inset group, opening the editor. */
@Composable
private fun ExpenseRow(
    expense: ExpenseOut,
    categories: List<CategoryOut>,
    locale: Locale,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    separator: Boolean = false,
) {
    val look = lookOf(expense.category, categories)
    Column(modifier) {
        if (separator) InsetSeparator(startIndent = RowTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                // The whole row opens the editor, this screen's route to editing and deleting.
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(CategoryTileSize)
                    .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                // Decorative: the category's name is the row's second line.
                CategoryGlyph(look, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Column(Modifier.weight(1f).padding(horizontal = Spacing.md)) {
                Text(
                    expense.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    look.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Paid from a fund (spec §4.5): its own line, opening and closing as a reload adds or drops it.
                AnimatedRow(fundMark(expense)) {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(formatMoney(expense.amount, expense.currency, locale), style = MaterialTheme.typography.titleSmall)
        }
    }
}

/**
 * One income (spec §4.3): a row of its day's inset group, the income glyph in the category tile's place, the title,
 * and "+₫X" in the tint (ruling 2). No category pill. The whole row opens the income sheet.
 */
@Composable
private fun IncomeRow(
    income: IncomeOut,
    locale: Locale,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    separator: Boolean = false,
) {
    Column(modifier) {
        if (separator) InsetSeparator(startIndent = RowTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(CategoryTileSize)
                    .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                // Decorative: the "+" amount says it is money in.
                Text(INCOME_GLYPH, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium)
            }
            Text(
                income.title,
                Modifier.weight(1f).padding(horizontal = Spacing.md),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                incomeAmountText(income.amount, income.currency, locale),
                style = MaterialTheme.typography.titleSmall,
                color = SuperinTheme.colors.tint,
            )
        }
    }
}

/** The row's fund line (ruling 14): the fund's name, or "from a fund" once its goal is gone; null for no fund. */
@Composable
private fun fundMark(expense: ExpenseOut): String? {
    if (expense.fund == null) return null
    val name = expense.fundName ?: return stringResource(R.string.expenses_from_a_fund)
    return stringResource(R.string.expenses_from_fund, name)
}

private val PREVIEW_ITEMS = listOf(
    ExpenseOut("1", "14.50", "USD", "Lunch", "food", "2026-10-05", "2026-10-05T12:00:00Z"),
    ExpenseOut("2", "50000", "VND", "Phở", "food", "2026-10-05", "2026-10-05T08:00:00Z"),
    // Paid from a fund: its row shows "from the Holidays fund" (spec §4.5).
    ExpenseOut(
        "3",
        "312.00",
        "USD",
        "Groceries",
        "food",
        "2026-10-04",
        "2026-10-04T18:00:00Z",
        fund = "g1",
        fundName = "Holidays",
    ),
    ExpenseOut("4", "290.00", "USD", "Electricity", "bills", "2026-10-01", "2026-10-01T09:00:00Z"),
)

private val PREVIEW_TOTALS = listOf(
    CurrencyTotal(
        "USD",
        "616.50",
        listOf(
            CategoryTotal("food", "326.50"),
            CategoryTotal("bills", "290.00"),
        ),
    ),
    CurrencyTotal("VND", "50000", listOf(CategoryTotal("food", "50000"))),
)

// Food renamed with an emoji, a custom category, and Other: how a user's own list reads.
private val PREVIEW_CATEGORIES = listOf(
    CategoryOut("food", "Eating out", "🍜", true),
    CategoryOut("bills", null, null, true),
    CategoryOut("c1a2b3c4", "Coffee", "☕", false),
    CategoryOut("other", null, null, true),
)

private val PREVIEW_PREVIOUS = listOf(CurrencyTotal("USD", "520.30", emptyList()))

// USD's October against $1,000: food near its limit (amber), bills over (red), the rest calm.
private val PREVIEW_BUDGET = CurrencyBudget(
    currency = "USD",
    active = true,
    totalLimit = "1000",
    totalSpent = "616.50",
    remaining = "383.50",
    rows = listOf(
        BudgetRow(category = "food", limit = "400", spent = "326.50"),
        BudgetRow(category = "bills", limit = "250", spent = "290.00"),
        BudgetRow(category = "c1a2b3c4", limit = "50", spent = "0"),
        BudgetRow(category = "other", limit = "300", spent = "0"),
    ),
    fromMonth = "2026-10",
    dailyLeft = "14.20",
    pace = BudgetPace(category = "food", over = "130.00"),
)

private val PREVIEW_OVER = PREVIEW_BUDGET.copy(
    totalLimit = "550",
    remaining = "-66.50",
    rows = listOf(
        BudgetRow(category = "food", limit = "300", spent = "326.50"),
        BudgetRow(category = "bills", limit = "250", spent = "290.00"),
        BudgetRow(category = "c1a2b3c4", limit = "0", spent = "0"),
        BudgetRow(category = "other", limit = "0", spent = "0"),
    ),
    dailyLeft = "0",
)

/** What the server sends a currency with spending and no budget: last month's spending, ceiled. */
private fun previewSuggested(total: CurrencyTotal) = CurrencyBudget(
    currency = total.currency,
    active = false,
    totalLimit = "0",
    totalSpent = total.total,
    remaining = "0",
    rows = emptyList(),
    suggested = total.byCategory.associate { it.category to it.total },
)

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

@Preview(name = "Expenses, budget", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpensesScreenPreviewBudget() = ExpensesScreenPreview(darkTheme = false, budget = PREVIEW_BUDGET)

@Preview(name = "Expenses, budget, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpensesScreenPreviewBudgetDark() = ExpensesScreenPreview(darkTheme = true, budget = PREVIEW_BUDGET)

@Preview(name = "Expenses, over budget", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpensesScreenPreviewOver() = ExpensesScreenPreview(darkTheme = false, budget = PREVIEW_OVER)

@Preview(name = "Expenses, over budget, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ExpensesScreenPreviewOverDark() = ExpensesScreenPreview(darkTheme = true, budget = PREVIEW_OVER)

/**
 * [budget] replaces USD's: an active one draws the ring and the budget bars. Without it, every
 * currency has no budget, so the plain previews above show today's hero with "Set a budget".
 */
@Composable
private fun ExpensesScreenPreview(
    darkTheme: Boolean,
    empty: Boolean = false,
    error: UserMessage? = null,
    budget: CurrencyBudget? = null,
) {
    val october = YearMonth.of(2026, 10)
    val totals = if (empty) emptyList() else PREVIEW_TOTALS
    SuperinTheme(darkTheme = darkTheme) {
        ExpensesScreen(
            state = ScreenState.Data(
                ExpensesContent(
                    month = october,
                    currentMonth = october,
                    items = if (empty) emptyList() else PREVIEW_ITEMS,
                    totals = totals,
                    previousTotals = if (empty) emptyList() else PREVIEW_PREVIOUS,
                    selectedCurrency = if (empty) null else "USD",
                    categories = PREVIEW_CATEGORIES,
                    customCategories = true,
                    budgets = totals.map { if (it.currency == budget?.currency) budget else previewSuggested(it) },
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
            onCreateCategory = { _, _ -> },
            onUpdateCategory = { _, _, _ -> },
            onDeleteCategory = { _, _ -> },
            onRestoreCategory = {},
            onErrorShown = {},
            openBudget = null,
            onOpenBudgetConsumed = {},
            onSaveBudget = { _, _, _, _ -> },
            onTurnOffBudget = { _, _, _ -> },
            assets = ScreenState.Loading,
            openAssets = null,
            onOpenAssetsConsumed = {},
            onOpenAssets = {},
            onRefreshAssets = {},
            onSelectAssetsCurrency = {},
            onCreateAccount = { _, _ -> },
            onSaveAccount = { _, _, _, _, _ -> },
            onDeleteAccount = { _, _ -> },
            onRestoreAccount = {},
            onCreateLoan = { _, _ -> },
            onSaveLoan = { _, _, _ -> },
            onRepayLoan = { _, _, _ -> },
            onDeleteLoan = { _, _ -> },
            onRestoreLoan = {},
            onAssetsErrorShown = {},
            funds = ScreenState.Loading,
            openFunds = null,
            onOpenFundsConsumed = {},
            onOpenFunds = {},
            onOpenSpending = {},
            onRefreshFunds = {},
            onCreateGoal = { _, _ -> },
            onSaveGoal = { _, _, _ -> },
            onDeleteGoal = { _, _ -> },
            onRestoreGoal = {},
            onFundsErrorShown = {},
        )
    }
}

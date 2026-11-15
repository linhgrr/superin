package com.superin.apps.expenses

import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.apps.expenses.generated.AccountDeleted
import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.AssetsOut
import com.superin.apps.expenses.generated.BalanceIn
import com.superin.apps.expenses.generated.BudgetFrom
import com.superin.apps.expenses.generated.BudgetIn
import com.superin.apps.expenses.generated.BudgetRow
import com.superin.apps.expenses.generated.CategoryDeleted
import com.superin.apps.expenses.generated.CategoryIn
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.CategoryTotal
import com.superin.apps.expenses.generated.Contribution
import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.apps.expenses.generated.CurrencyTotal
import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.ExpenseSettingsChange
import com.superin.apps.expenses.generated.ExpenseUpdate
import com.superin.apps.expenses.generated.FundOption
import com.superin.apps.expenses.generated.GoalDeleted
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalOut
import com.superin.apps.expenses.generated.GoalPace
import com.superin.apps.expenses.generated.GoalsOut
import com.superin.apps.expenses.generated.IncomeIn
import com.superin.apps.expenses.generated.IncomeOut
import com.superin.apps.expenses.generated.LoanDeleted
import com.superin.apps.expenses.generated.LoanIn
import com.superin.apps.expenses.generated.LoanOut
import com.superin.apps.expenses.generated.MonthFigures
import com.superin.apps.expenses.generated.MonthNet
import com.superin.apps.expenses.generated.RepayIn
import com.superin.apps.expenses.generated.Repayment
import com.superin.apps.expenses.generated.SnapshotRow
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import com.superin.platform.sdk.R as SdkR

private val TODAY = LocalDate.of(2026, 10, 5)
private val OCTOBER = YearMonth.of(2026, 10)

private fun expense(
    id: String,
    amount: String,
    title: String,
    day: String = "2026-10-05",
    category: String = "food",
    currency: String = "USD",
) = ExpenseOut(id, amount, currency, title, category, day, createdAt = "${day}T09:00:00Z")

private fun total(currency: String, total: String, vararg byCategory: Pair<String, String>) =
    CurrencyTotal(currency, total, byCategory.map { (category, sum) -> CategoryTotal(category, sum) })

// One USD month in the server's order (newest day first, largest category first):
// food 14.50 + 312.00 = 326.50, bills 290.00, 616.50 in all.
private val LUNCH = expense("e1", "14.50", "Lunch")
private val GROCERIES = expense("e2", "312.00", "Groceries", day = "2026-10-04")
private val POWER = expense("e3", "290.00", "Electricity", day = "2026-10-01", category = "bills")

// The user's funds (plan 2): two in USD, the month's currency, and one in VND.
private val TRIP_FUND = FundOption("f1", "Trip", null, "USD")
private val CAR_FUND = FundOption("f2", "Car", "🚗", "USD")
private val TET_FUND = FundOption("f3", "Tết", "🧧", "VND")
private val USD_ITEMS = listOf(LUNCH, GROCERIES, POWER)
private val USD = total(
    "USD",
    "616.50",
    "food" to "326.50",
    "bills" to "290.00",
)

// Phase 4: a USD salary on the 5th, and the month's four figures; $16.50 of the $616.50 was paid from a fund.
private val SALARY =
    IncomeOut(id = "i1", amount = "3000.00", currency = "USD", title = "Salary", receivedOn = "2026-10-05")
private val FIGURES = MonthFigures(
    currency = "USD",
    income = "3000.00",
    spent = "600.00",
    intoFunds = "200.00",
    left = "2200.00",
    fundSpent = "16.50",
)

private val CATS = listOf(
    CategoryOut("food", null, null, true),
    CategoryOut("bills", null, null, true),
    CategoryOut("c1a2b3c4", "Coffee", "☕", false),
    CategoryOut("other", null, null, true),
)

private fun content(
    items: List<ExpenseOut> = USD_ITEMS,
    totals: List<CurrencyTotal> = listOf(USD),
    previous: List<CurrencyTotal> = emptyList(),
    selected: String? = "USD",
    categories: List<CategoryOut> = CATS,
    custom: Boolean = true,
    // A chip per spent currency, as the server lists them; by default none has a budget on.
    budgets: List<CurrencyBudget> = totals.map {
        CurrencyBudget(
            currency = it.currency,
            active = false,
            totalLimit = "0",
            totalSpent = it.total,
            remaining = "0",
            rows = emptyList(),
        )
    },
    funds: List<FundOption> = emptyList(),
    incomes: List<IncomeOut> = emptyList(),
    // Null: an older server's month, so every existing test keeps its layout.
    figures: List<MonthFigures>? = null,
) = ExpensesContent(
    OCTOBER,
    OCTOBER,
    items,
    totals,
    previous,
    selected,
    categories,
    custom,
    budgets,
    funds,
    incomes = incomes,
    figures = figures,
)

// USD for October at $1,000: food 326.50 of 400, bills 290 of 250; Coffee and Other at 0 and 350.
private val USD_BUDGET = CurrencyBudget(
    currency = "USD",
    active = true,
    totalLimit = "1000",
    totalSpent = "616.50",
    remaining = "383.50",
    rows = listOf(
        BudgetRow(category = "food", limit = "400", spent = "326.50"),
        BudgetRow(category = "bills", limit = "250", spent = "290.00"),
        BudgetRow(category = "c1a2b3c4", limit = "0", spent = "0"),
        BudgetRow(category = "other", limit = "350", spent = "0"),
    ),
    fromMonth = "2026-10",
    dailyLeft = "14.20",
)

// No budget yet: last month's spending, ceiled, as the editor's starting point.
private val USD_SUGGESTED = CurrencyBudget(
    currency = "USD",
    active = false,
    totalLimit = "0",
    totalSpent = "616.50",
    remaining = "0",
    rows = emptyList(),
    suggested = mapOf("food" to "330", "bills" to "290", "c1a2b3c4" to "0", "other" to "0"),
    // September's budget figures: a fund paid $20.00 of its $320.00 of food, so the hint reads $300.00.
    previousSpent = mapOf("food" to "300.00", "bills" to "296.50"),
)

private val SEPTEMBER = listOf(total("USD", "616.50", "food" to "320.00", "bills" to "296.50"))

// One USD view: 12,000.50 + 300 in assets, 800 owed, 1,200 up on September's 10,300.50.
private val VCB = AccountOut("a1", "VCB", null, "asset", "bank", "USD", "12000.50", "2026-10-01")
private val CASH = AccountOut("a2", "Cash", "💰", "asset", "cash", "USD", "300", "2026-10-05")
private val VISA = AccountOut("a3", "Visa", null, "debt", "credit_card", "USD", "800", "2026-09-28")

private fun monthEnds(vararg last: String): List<MonthNet> {
    val nets = List<String?>(12 - last.size) { null } + last
    return nets.mapIndexed { i, net -> MonthNet(YearMonth.of(2025, 11).plusMonths(i.toLong()).toString(), net) }
}

private fun assetsOf(accounts: List<AccountOut> = listOf(VCB, CASH, VISA), loans: List<LoanOut> = emptyList()) =
    AssetsOut(
        currencies = if (accounts.isEmpty()) emptyList() else listOf("USD"),
        currency = if (accounts.isEmpty()) null else "USD",
        net = if (accounts.isEmpty()) "0" else "11500.50",
        assetsTotal = if (accounts.isEmpty()) "0" else "12300.50",
        debtsTotal = if (accounts.isEmpty()) "0" else "800",
        changeVsLastMonth = if (accounts.isEmpty()) null else "1200",
        months = if (accounts.isEmpty()) monthEnds() else monthEnds("9800", "10300.50", "11500.50"),
        accounts = accounts,
        loans = loans,
        people = loans.map { it.person },
    )

// Loans in the server's order, TODAY being 5 October: Hùng 3 days overdue, Lan due today, Nam in 3 days with 150 of
// 500 repaid; Mai settled. None of their amounts is an account's, so each text is one row's.
private val HUNG =
    LoanOut("l3", "Hùng", "lent", "50", "USD", "2026-09-01", "2026-10-02", null, emptyList(), "50", false)
private val LAN =
    LoanOut("l2", "Lan", "borrowed", "1000", "USD", "2026-09-20", "2026-10-05", null, emptyList(), "1000", false)
private val NAM = LoanOut(
    "l1",
    "Nam",
    "lent",
    "500",
    "USD",
    "2026-09-28",
    "2026-10-08",
    "rent",
    listOf(Repayment("150", "2026-10-01")),
    "350",
    false,
)
private val MAI = LoanOut(
    "l4",
    "Mai",
    "lent",
    "80",
    "USD",
    "2026-08-01",
    null,
    null,
    listOf(Repayment("80", "2026-09-01")),
    "0",
    true,
)
private val LOANS = listOf(HUNG, LAN, NAM, MAI)

private const val HERO = "Net worth. $11,500.50. +$1,200.00 vs end of September. Assets $12,300.50 · Debts $800.00"

// What landing on the Assets view looks like from here: the Route hands the Screen a target.
private val ON_ASSETS = AssetsTarget(account = null, currency = null)

// Funds in the server's order, TODAY being 5 October: Trip 2 months overdue, Laptop paced to 31 December, Rainy day
// undated and linked to VCB; Tết reached. None of their amounts is another row's.
private val TRIP = GoalOut(
    "g-trip",
    "Trip",
    "🏖️",
    "USD",
    "500",
    "2026-08-31",
    null,
    null,
    listOf(Contribution("100", "2026-07-01", null)),
    "100",
    "0.2000",
    false,
    null,
    2,
    "0",
)
private val LAPTOP = GoalOut(
    "g-laptop",
    "Laptop",
    null,
    "USD",
    "1000",
    "2026-12-31",
    null,
    null,
    listOf(Contribution("300", "2026-10-01", "pay"), Contribution("-50", "2026-10-03", null)),
    "250",
    "0.2500",
    false,
    GoalPace("250", 3),
    null,
    "0",
)
private val RAINY = GoalOut(
    "g-rainy",
    "Rainy day",
    "🛟",
    "USD",
    "6000",
    null,
    "a1",
    "VCB",
    emptyList(),
    "1200",
    "0.2000",
    false,
    null,
    null,
    "0",
)
private val TET = GoalOut(
    "g-tet",
    "Tết",
    "🧧",
    "USD",
    "2000",
    "2026-09-30",
    null,
    null,
    listOf(Contribution("2000", "2026-09-01", null)),
    "2000",
    "1.0000",
    true,
    null,
    null,
    "0",
)
private val GOALS = listOf(TRIP, LAPTOP, RAINY, TET)

private fun fundsOf(goals: List<GoalOut> = GOALS) = GoalsOut(goals, listOf(VCB))

// What landing on the Funds view looks like from here.
private val ON_FUNDS = FundsTarget(goal = null)

/** The real screen from a state literal, as NotesScreenUnderTest: no ViewModel, no transport. */
@Composable
private fun ExpensesScreenUnderTest(
    state: ScreenState<ExpensesContent>,
    // The comment keeps ktlint from collapsing these parameters onto one line.
    editExpenseId: String? = null,
    onEditConsumed: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onPreviousMonth: () -> Unit = {},
    onSelectCurrency: (String) -> Unit = {},
    onCreate: (ExpenseIn, () -> Unit) -> Unit = { _, _ -> },
    onUpdate: (String, ExpenseUpdate, () -> Unit) -> Unit = { _, _, _ -> },
    onDelete: (ExpenseOut, (ExpenseOut) -> Unit) -> Unit = { _, _ -> },
    onRestore: (ExpenseOut) -> Unit = {},
    onCreateCategory: (CategoryIn, (CategoryOut) -> Unit) -> Unit = { _, _ -> },
    onUpdateCategory: (String, CategoryIn, () -> Unit) -> Unit = { _, _, _ -> },
    onDeleteCategory: (String, (CategoryDeleted) -> Unit) -> Unit = { _, _ -> },
    onRestoreCategory: (CategoryDeleted) -> Unit = {},
    onErrorShown: () -> Unit = {},
    openBudget: String? = null,
    onOpenBudgetConsumed: () -> Unit = {},
    onSaveBudget: (String, Map<String, String>, YearMonth, () -> Unit) -> Unit = { _, _, _, _ -> },
    onTurnOffBudget: (String, YearMonth, (BudgetIn) -> Unit) -> Unit = { _, _, _ -> },
    assets: ScreenState<AssetsOut> = ScreenState.Loading,
    openAssets: AssetsTarget? = null,
    onOpenAssetsConsumed: () -> Unit = {},
    onOpenAssets: (String?) -> Unit = {},
    onRefreshAssets: () -> Unit = {},
    onSelectAssetsCurrency: (String) -> Unit = {},
    onCreateAccount: (AccountIn, () -> Unit) -> Unit = { _, _ -> },
    onSaveAccount: (String, AccountEdit?, BalanceIn?, () -> Unit, () -> Unit) -> Unit = { _, _, _, _, _ -> },
    onDeleteAccount: (String, (AccountDeleted) -> Unit) -> Unit = { _, _ -> },
    onRestoreAccount: (AccountDeleted) -> Unit = {},
    onCreateLoan: (LoanIn, () -> Unit) -> Unit = { _, _ -> },
    onSaveLoan: (String, LoanIn, () -> Unit) -> Unit = { _, _, _ -> },
    onRepayLoan: (String, RepayIn, () -> Unit) -> Unit = { _, _, _ -> },
    onDeleteLoan: (String, (LoanDeleted) -> Unit) -> Unit = { _, _ -> },
    onRestoreLoan: (LoanDeleted) -> Unit = {},
    onAssetsErrorShown: () -> Unit = {},
    funds: ScreenState<GoalsOut> = ScreenState.Loading,
    openFunds: FundsTarget? = null,
    onOpenFundsConsumed: () -> Unit = {},
    onOpenFunds: () -> Unit = {},
    onOpenSpending: () -> Unit = {},
    onRefreshFunds: () -> Unit = {},
    onCreateGoal: (GoalIn, () -> Unit) -> Unit = { _, _ -> },
    onSaveGoal: (String, GoalIn, () -> Unit) -> Unit = { _, _, _ -> },
    onDeleteGoal: (String, (GoalDeleted) -> Unit) -> Unit = { _, _ -> },
    onRestoreGoal: (GoalDeleted) -> Unit = {},
    onFundsErrorShown: () -> Unit = {},
    editIncomeId: String? = null,
    onEditIncomeConsumed: () -> Unit = {},
    onCreateIncome: (IncomeIn, () -> Unit) -> Unit = { _, _ -> },
    onSaveIncome: (String, IncomeIn, () -> Unit) -> Unit = { _, _, _ -> },
    onDeleteIncome: (String, (IncomeOut) -> Unit) -> Unit = { _, _ -> },
    onRestoreIncome: (IncomeOut) -> Unit = {},
    onSetStartDay: (Int, (ExpenseSettingsChange) -> Unit) -> Unit = { _, _ -> },
    chrome: WindowInsets = WindowInsets(0, 0, 0, 0),
) {
    CompositionLocalProvider(LocalChromeInsets provides chrome) {
        SuperinTheme {
            ExpensesScreen(
                state = state,
                today = TODAY,
                editExpenseId = editExpenseId,
                onEditConsumed = onEditConsumed,
                onRefresh = onRefresh,
                onPreviousMonth = onPreviousMonth,
                onNextMonth = {},
                onSelectCurrency = onSelectCurrency,
                onCreate = onCreate,
                onUpdate = onUpdate,
                onDelete = onDelete,
                onRestore = onRestore,
                onCreateCategory = onCreateCategory,
                onUpdateCategory = onUpdateCategory,
                onDeleteCategory = onDeleteCategory,
                onRestoreCategory = onRestoreCategory,
                onErrorShown = onErrorShown,
                openBudget = openBudget,
                onOpenBudgetConsumed = onOpenBudgetConsumed,
                onSaveBudget = onSaveBudget,
                onTurnOffBudget = onTurnOffBudget,
                assets = assets,
                openAssets = openAssets,
                onOpenAssetsConsumed = onOpenAssetsConsumed,
                onOpenAssets = onOpenAssets,
                onRefreshAssets = onRefreshAssets,
                onSelectAssetsCurrency = onSelectAssetsCurrency,
                onCreateAccount = onCreateAccount,
                onSaveAccount = onSaveAccount,
                onDeleteAccount = onDeleteAccount,
                onRestoreAccount = onRestoreAccount,
                onCreateLoan = onCreateLoan,
                onSaveLoan = onSaveLoan,
                onRepayLoan = onRepayLoan,
                onDeleteLoan = onDeleteLoan,
                onRestoreLoan = onRestoreLoan,
                onAssetsErrorShown = onAssetsErrorShown,
                funds = funds,
                openFunds = openFunds,
                onOpenFundsConsumed = onOpenFundsConsumed,
                onOpenFunds = onOpenFunds,
                onOpenSpending = onOpenSpending,
                onRefreshFunds = onRefreshFunds,
                onCreateGoal = onCreateGoal,
                onSaveGoal = onSaveGoal,
                onDeleteGoal = onDeleteGoal,
                onRestoreGoal = onRestoreGoal,
                onFundsErrorShown = onFundsErrorShown,
                editIncomeId = editIncomeId,
                onEditIncomeConsumed = onEditIncomeConsumed,
                onCreateIncome = onCreateIncome,
                onSaveIncome = onSaveIncome,
                onDeleteIncome = onDeleteIncome,
                onRestoreIncome = onRestoreIncome,
                onSetStartDay = onSetStartDay,
            )
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Plain Application: resources only. en-rUS pins "$616.50", "September" and "Oct 1"; the
// height lets a three-day month lay out below the summary without scrolling the list.
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class ExpensesScreenTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun top(text: String, substring: Boolean = false): Dp = compose.onAllNodesWithText(
        text,
        substring = substring,
        ignoreCase = true,
    ).onFirst().getUnclippedBoundsInRoot().top

    private fun saveButton() = compose.onNodeWithText(string(R.string.expenses_save)).performScrollTo()

    @Test
    fun `shows the month, the total and the category bars largest first`() {
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content())) }

        compose.onNodeWithText("October 2026").assertIsDisplayed()
        compose.onNodeWithText("$616.50").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_by_category)).assertIsDisplayed()
        compose.onNodeWithText("$326.50").assertIsDisplayed()
        compose.onAllNodesWithText("Food").onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("Bills").onFirst().assertIsDisplayed()
        // $326.50 is only the food bar's; the first $290.00 is the bills bar's, above the Electricity row.
        assertTrue(top("$326.50") < top("$290.00"))
        assertTrue(top("Food") < top("Bills"))
    }

    @Test
    fun `a month that starts after the 1st shows its days in the switcher in place of the month's name`() {
        val days = content().copy(fromDay = LocalDate.of(2026, 10, 1), toDay = LocalDate.of(2026, 10, 31))
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Data(days))
        compose.setContent { ExpensesScreenUnderTest(state) }
        // Starting on the 1st keeps the month's name, the server's days notwithstanding.
        compose.onNodeWithText("October 2026").assertIsDisplayed()

        val payday = days.copy(startDay = 15, fromDay = LocalDate.of(2026, 10, 15), toDay = LocalDate.of(2026, 11, 14))
        state = ScreenState.Data(payday)

        compose.onNode(hasText("Oct 15 – Nov 14") and isHeading()).assertIsDisplayed()
        compose.onNodeWithText("October 2026").assertDoesNotExist()
    }

    @Test
    fun `the comparison line shows the difference with the previous month, and is absent without one`() {
        var state by mutableStateOf<ScreenState<ExpensesContent>>(
            ScreenState.Data(content(previous = listOf(total("USD", "520.30")))),
        )
        compose.setContent { ExpensesScreenUnderTest(state) }

        compose.onNodeWithText("↑ $96.20 vs September").assertIsDisplayed()

        state = ScreenState.Data(content(previous = listOf(total("USD", "700.00"))))
        compose.onNodeWithText("↓ $83.50 vs September").assertIsDisplayed()

        // A previous month in another currency is no comparison for this one.
        state = ScreenState.Data(content(previous = listOf(total("VND", "50000"))))
        compose.onAllNodesWithText("vs", substring = true).assertCountEquals(0)

        state = ScreenState.Data(content())
        compose.onAllNodesWithText("vs", substring = true).assertCountEquals(0)

        // An unchanged month points nowhere: no "↑ $0.00".
        state = ScreenState.Data(content(previous = listOf(total("USD", "616.50"))))
        compose.onAllNodesWithText("vs", substring = true).assertCountEquals(0)
    }

    @Test
    fun `currency chips appear only when the month has two currencies, and tapping one selects it`() {
        val pho = expense("e4", "50000", "Phở", currency = "VND")
        val vnd = total("VND", "50000", "food" to "50000")
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Data(content()))
        var selected: String? = null
        compose.setContent { ExpensesScreenUnderTest(state, onSelectCurrency = { selected = it }) }

        compose.onNodeWithText("USD").assertDoesNotExist()

        state = ScreenState.Data(content(items = listOf(pho) + USD_ITEMS, totals = listOf(USD, vnd)))
        compose.onNodeWithText("USD").assertIsDisplayed()
        // Only the selected currency's rows are listed.
        compose.onNodeWithText("Lunch").assertIsDisplayed()
        compose.onNodeWithText("Phở").assertDoesNotExist()

        compose.onNodeWithText("VND").performClick()
        assertEquals("VND", selected)
    }

    @Test
    fun `items are grouped under Today, Yesterday and a date`() {
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content())) }

        val today = top(string(R.string.expenses_today))
        val yesterday = top(string(R.string.expenses_yesterday))
        val october1 = top("Oct 1", substring = true)
        // Each header sits right above its own day's row.
        assertTrue(today < top("Lunch"))
        assertTrue(top("Lunch") < yesterday)
        assertTrue(yesterday < top("Groceries"))
        assertTrue(top("Groceries") < october1)
        assertTrue(october1 < top("Electricity"))
    }

    @Test
    fun `an empty month shows the empty state and still allows adding`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(items = emptyList(), totals = emptyList(), selected = null)),
            )
        }

        compose.onNodeWithText(string(R.string.expenses_empty_title)).assertIsDisplayed()
        // Still a month the user can step back from.
        compose.onNodeWithText("October 2026").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_add)).performClick()
        compose.onNodeWithText(string(R.string.expenses_editor_new)).assertIsDisplayed()
    }

    @Test
    fun `next month is disabled on the current month`() {
        var previous = 0
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content()), onPreviousMonth = { previous++ })
        }

        compose.onNodeWithContentDescription(string(SdkR.string.superin_month_next)).assertIsNotEnabled()
        compose.onNodeWithContentDescription(string(SdkR.string.superin_month_previous)).performClick()
        assertEquals(1, previous)
    }

    @Test
    fun `tapping a row opens the editor filled with that expense, and Save calls onUpdate with the edited fields`() {
        var updated: Pair<String, ExpenseUpdate>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                onUpdate = { id, body, onSuccess ->
                    updated = id to body
                    onSuccess()
                },
            )
        }

        compose.onNodeWithText("Lunch").performClick()
        compose.onNodeWithText(string(R.string.expenses_editor_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("14.50")).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Lunch")).performTextReplacement("Team lunch")
        saveButton().performClick()

        val body = ExpenseUpdate(
            fund = null,
            amount = "14.50",
            currency = "USD",
            title = "Team lunch",
            category = "food",
            spentOn = "2026-10-05",
        )
        assertEquals("e1" to body, updated)
        // Closed by onSuccess.
        compose.onNodeWithText(string(R.string.expenses_editor_edit)).assertDoesNotExist()
    }

    @Test
    fun `the add button opens a blank editor whose Save stays disabled until amount and title are valid`() {
        var created: ExpenseIn? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                onCreate = { input, onSuccess ->
                    created = input
                    onSuccess()
                },
            )
        }

        compose.onNodeWithText(string(R.string.expenses_add)).performClick()
        // The date row opens a picker, so it is a full touch target.
        compose.onNodeWithText(string(R.string.expenses_field_date)).assertHeightIsAtLeast(48.dp)
        saveButton().assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.expenses_field_amount)).performTextInput("14")
        saveButton().assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.expenses_field_title)).performTextInput("Lunch")
        saveButton().assertIsEnabled().performClick()

        // USD is the month's newest expense's currency; today and the first category are the defaults.
        assertEquals(ExpenseIn("14", "USD", "Lunch", "food", "2026-10-05", fund = null), created)
        compose.onNodeWithText(string(R.string.expenses_editor_new)).assertDoesNotExist()
    }

    @Test
    fun `a save that fails keeps the sheet open and shows the error inside it`() {
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Data(content()))
        compose.setContent {
            // Never calls onSuccess, which is what a failed update looks like from here.
            ExpensesScreenUnderTest(state, onUpdate = { _, _, _ -> })
        }
        val errorIcon = string(SdkR.string.superin_cd_error)

        compose.onNodeWithText("Lunch").performClick()
        saveButton().performClick()
        // What the ViewModel's failing() emits: the month stands, carrying the message.
        state = ScreenState.Data(content(), error = UserMessage(R.string.expenses_not_found))

        compose.onNodeWithText(string(R.string.expenses_editor_edit)).assertIsDisplayed()
        compose.onAllNodesWithContentDescription(errorIcon, useUnmergedTree = true).assertCountEquals(1)
        // Once, inside the sheet: the snackbar behind the scrim steps aside.
        compose.onAllNodesWithText(string(R.string.expenses_not_found)).assertCountEquals(1)
    }

    @Test
    fun `deleting from the editor, the snackbar's Undo calls onRestore with the row DELETE returned`() {
        var deleted: ExpenseOut? = null
        var restored: ExpenseOut? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                onDelete = { expense, onSuccess ->
                    deleted = expense
                    onSuccess(expense.copy(amount = "20.00"))
                },
                onRestore = { restored = it },
            )
        }

        compose.onNodeWithText("Groceries").performClick()
        compose.onNodeWithText(string(R.string.expenses_delete)).performScrollTo().performClick()

        assertEquals(GROCERIES, deleted)
        compose.onNodeWithText(string(R.string.expenses_editor_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(GROCERIES.copy(amount = "20.00"), restored)
    }

    @Test
    fun `editExpenseId opens that expense's editor once it is loaded, and only once`() {
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Loading)
        // What ExpensesRoute does with the id: hand it down until the Screen consumes it.
        var pending by mutableStateOf<String?>("e2")
        var consumed = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                state,
                editExpenseId = pending,
                onEditConsumed = {
                    consumed++
                    pending = null
                },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_editor_edit)).assertDoesNotExist()

        state = ScreenState.Data(content())
        compose.onNode(hasSetTextAction() and hasText("Groceries")).assertIsDisplayed()
        assertEquals(1, consumed)

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        // A reload delivers a fresh list; the card's edit has been spent.
        state = ScreenState.Data(content(items = USD_ITEMS.reversed()))
        compose.onNodeWithText(string(R.string.expenses_editor_edit)).assertDoesNotExist()
        assertEquals(1, consumed)
    }

    @Test
    fun `the first load failing shows the error with Retry`() {
        var refreshed = 0
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Error(UserMessage(R.string.expenses_not_found)), onRefresh = {
                refreshed++
            })
        }

        compose.onNodeWithText(string(R.string.expenses_not_found)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_add)).assertIsNotEnabled()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).performClick()
        assertEquals(1, refreshed)
    }

    @Test
    fun `a renamed category with an emoji shows its name and emoji in the bars and the rows`() {
        val renamed = listOf(CategoryOut("food", "Eating out", "🍜", true)) + CATS.drop(1)
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content(categories = renamed))) }
        compose.onAllNodesWithText("Eating out", useUnmergedTree = true).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("🍜", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }

    @Test
    fun `an expense whose key is missing from the list reads as Other`() {
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content(items = listOf(GROCERIES.copy(category = "gone")))))
        }
        compose.onAllNodesWithText("Other", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }

    @Test
    fun `an expense whose category was deleted opens on Other, and Save sends Other`() {
        var updated: ExpenseUpdate? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(items = listOf(GROCERIES.copy(category = "gone")))),
                onUpdate = { _, body, _ -> updated = body },
            )
        }
        compose.onNodeWithText("Groceries").performClick()
        compose.onNode(hasText("Other") and isSelected()).assertExists()
        saveButton().performClick()
        assertEquals(OTHER_KEY, updated?.category)
    }

    @Test
    fun `the editor's chips are the user's categories, and Add creates one inline and selects it`() {
        var created: CategoryIn? = null
        var saved: ExpenseIn? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                onCreate = { input, _ -> saved = input },
                onCreateCategory = { input, done ->
                    created = input
                    done(CategoryOut("c9", "Pets", null, false))
                },
            )
        }
        val nameField = hasSetTextAction() and hasText(string(R.string.expenses_category_field_name))
        compose.onNodeWithText(string(R.string.expenses_add)).performClick()
        compose.onNodeWithText("Coffee", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("＋ " + string(R.string.expenses_category_add), useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        compose.onNode(nameField).performTextInput("Pets")
        compose.onNodeWithText(string(R.string.expenses_category_add)).performClick()
        assertEquals(CategoryIn(name = "Pets", emoji = null), created)
        // The row closes once the category exists...
        compose.onNode(nameField).assertDoesNotExist()

        // ...and the expense is saved under it.
        compose.onNodeWithText(string(R.string.expenses_field_amount)).performTextInput("3")
        compose.onNodeWithText(string(R.string.expenses_field_title)).performTextInput("Kibble")
        saveButton().performClick()
        assertEquals("c9", saved?.category)
    }

    @Test
    fun `a name left in the closed inline Add row does not make leaving ask`() {
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content())) }
        val addChip = "＋ " + string(R.string.expenses_category_add)
        compose.onNodeWithText(string(R.string.expenses_add)).performClick()
        compose.onNodeWithText(addChip, useUnmergedTree = true).performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText(string(R.string.expenses_category_field_name)))
            .performTextInput("Pe")
        // Closing the row hides the half-typed name; the expense itself is untouched.
        compose.onNodeWithText(addChip, useUnmergedTree = true).performClick()

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        compose.onNodeWithText(string(SdkR.string.superin_discard_title)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_editor_new)).assertDoesNotExist()
    }

    @Test
    fun `a failed save's error stays on its page of the categories sheet`() {
        val limit = UserMessage(R.string.expenses_category_limit)
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Data(content()))
        compose.setContent {
            ExpensesScreenUnderTest(
                state,
                // What a failed create looks like from here: no callback, an error on the state.
                onCreateCategory = { _, _ -> state = ScreenState.Data(content(), error = limit) },
                onErrorShown = { state = ScreenState.Data(content()) },
            )
        }
        // To the list's end, so the row clears the accessory floating over the list's foot.
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.onNodeWithText(string(R.string.expenses_categories_manage)).performClick()
        compose.onNodeWithText("＋ " + string(R.string.expenses_category_add)).performClick()
        compose.onNode(hasSetTextAction() and hasText(string(R.string.expenses_category_field_name)))
            .performTextInput("Pets")
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_limit)).assertIsDisplayed()

        compose.onNodeWithContentDescription(string(SdkR.string.superin_cd_back)).performClick()
        compose.onNodeWithText("Coffee", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_edit)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_category_limit)).assertDoesNotExist()
    }

    @Test
    fun `the inline Add is absent while new categories are not allowed`() {
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content(custom = false))) }
        compose.onNodeWithText(string(R.string.expenses_add)).performClick()
        compose.onNodeWithText("Coffee", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("＋ " + string(R.string.expenses_category_add), useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun `Manage categories opens the sheet, deleting closes it, and Undo sends what DELETE returned`() {
        val gone = CategoryDeleted(
            id = "a".repeat(24),
            position = 2,
            category = CATS[2],
            movedExpenseIds = listOf("e1"),
            movedLimits = emptyList(),
        )
        var restored: CategoryDeleted? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                onDeleteCategory = { _, done -> done(gone) },
                onRestoreCategory = { restored = it },
            )
        }
        // To the list's end, so the row clears the accessory floating over the list's foot.
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.onNodeWithText(string(R.string.expenses_categories_manage)).performClick()
        compose.onNodeWithText("Coffee", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_delete)).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()
        compose.onNodeWithText(string(R.string.expenses_categories_title)).assertDoesNotExist()
        compose.onNodeWithText("Moved 1 expense to Other").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(gone, restored)
    }

    @Test
    fun `an empty month still offers Manage categories`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(items = emptyList(), totals = emptyList(), selected = null)),
            )
        }
        compose.onNode(hasScrollToIndexAction())
            .performScrollToNode(hasText(string(R.string.expenses_categories_manage)))
        compose.onNodeWithText(string(R.string.expenses_categories_manage)).assertIsDisplayed()
    }

    /** The shell's bottom chrome in these tests: a navigation bar plus the floating tab bar. */
    private val shellChrome = WindowInsets(bottom = 100.dp)

    /** Thirty expenses on one day: a month longer than the 1000 dp window. */
    private fun longMonth(): ScreenState<ExpensesContent> {
        val items = List(30) { expense("x$it", "1.00", "Item $it") }
        return ScreenState.Data(
            content(
                items = items,
                totals = listOf(
                    total(
                        "USD",
                        "30.00",
                        "food" to "30.00",
                    ),
                ),
            ),
        )
    }

    @Test
    fun `the large title is the list's first item`() {
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content())) }

        compose.onNode(hasScrollToIndexAction()).onChildren().onFirst()
            .assert(hasText(string(R.string.expenses_title)) and isHeading())
    }

    @Test
    fun `the last expense scrolls clear of the tab bar and the accessory`() {
        compose.setContent { ExpensesScreenUnderTest(longMonth(), chrome = shellChrome) }
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val accessory = compose.onNodeWithText(string(R.string.expenses_add)).getUnclippedBoundsInRoot()
        val last = compose.onNodeWithText("Item 29").getUnclippedBoundsInRoot()
        assertTrue(
            "last expense ends at ${last.bottom}, accessory starts at ${accessory.top}",
            last.bottom <= accessory.top,
        )
    }

    @Test
    fun `an empty month's Manage categories scrolls clear of the accessory`() {
        // The device defect: on an empty month the row stayed half under "Add expense" at max scroll.
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(items = emptyList(), totals = emptyList(), selected = null)),
                chrome = shellChrome,
            )
        }
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val accessory = compose.onNodeWithText(string(R.string.expenses_add)).getUnclippedBoundsInRoot()
        compose.onNodeWithText(string(R.string.expenses_categories_manage)).assertIsDisplayed()
        // The foot's last row since the month-start row joined it (pay-period spec §5.3).
        val last = compose.onNodeWithText(string(R.string.expenses_month_start_row))
        last.assertIsDisplayed()
        val row = last.getUnclippedBoundsInRoot()
        assertTrue(
            "foot ends at ${row.bottom}, accessory starts at ${accessory.top}",
            row.bottom <= accessory.top,
        )
        // Still the empty state above it, on the same page.
        compose.onNodeWithText(string(R.string.expenses_empty_title)).assertIsDisplayed()
    }

    @Test
    fun `the accessory sits on the shell's chrome once, with no imePadding under it`() {
        // Spec §2: the accessory's bottom is ime.union(chrome) -- with no keyboard, the chrome alone.
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content()), chrome = shellChrome) }

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val accessory = compose.onNodeWithText(string(R.string.expenses_add)).getUnclippedBoundsInRoot()
        assertEquals((root.bottom - 100.dp - Spacing.sm).value, accessory.bottom.value, 1f)
    }

    @Test
    fun `a currency switch cross-fades the total but exposes one total at a time`() {
        val pho = expense("e4", "50000", "Phở", currency = "VND")
        // A month's VND total no row repeats; its one category bar does, hence onFirst below.
        val vnd = total("VND", "75000", "food" to "75000")
        val both = listOf(pho) + USD_ITEMS
        var state by mutableStateOf<ScreenState<ExpensesContent>>(
            ScreenState.Data(content(items = both, totals = listOf(USD, vnd))),
        )
        compose.setContent { ExpensesScreenUnderTest(state) }
        compose.onNodeWithText("$616.50").assertExists()
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread {
            state =
                ScreenState.Data(content(items = both, totals = listOf(USD, vnd), selected = "VND"))
        }
        // One frame composes the new total; reading the tree lays it out; the next starts the fade.
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("$616.50").assertExists()
        compose.mainClock.advanceTimeByFrame()

        // Mid-fade the old total is still drawn but no longer spoken.
        compose.onAllNodesWithText(formatMoney("75000", "VND", Locale.US)).onFirst().assertExists()
        compose.onNodeWithText("$616.50").assertDoesNotExist()
    }

    private fun budgetTitle(currency: String = "USD") = "Budget $currency"

    /** The hero, by its ring's description: tapping it opens the budget editor. */
    private fun openActiveBudget() = compose.onNodeWithContentDescription("$383.50 left of $1,000.00").performClick()

    @Test
    fun `the editor offers the funds in the expense's currency, and Save sends the one picked`() {
        var updated: ExpenseUpdate? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(funds = listOf(TRIP_FUND, CAR_FUND, TET_FUND))),
                onUpdate = { _, body, _ -> updated = body },
            )
        }

        compose.onNodeWithText("Lunch").performClick()
        compose.onNodeWithText(string(R.string.expenses_fund_field)).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(string(R.string.expenses_fund_none)) and isSelected()).assertExists()
        // USD's funds only: Tết is VND.
        compose.onNodeWithText("Car").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Tết").assertDoesNotExist()
        compose.onNodeWithText("Trip").performScrollTo().performClick()
        saveButton().performClick()

        assertEquals("f1", updated?.fund)
    }

    @Test
    fun `no fund row shows without a fund in the expense's currency`() {
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content(funds = listOf(TET_FUND)))) }

        compose.onNodeWithText("Lunch").performClick()
        compose.onNodeWithText(string(R.string.expenses_editor_edit)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_fund_field)).assertDoesNotExist()
    }

    @Test
    fun `a fund whose goal is gone keeps its chip until None is picked`() {
        var updated: ExpenseUpdate? = null
        val items = listOf(LUNCH.copy(fund = "gone"), GROCERIES, POWER)
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(items = items, funds = listOf(TRIP_FUND))),
                onUpdate = { _, body, _ -> updated = body },
            )
        }

        compose.onNodeWithText("Lunch").performClick()
        val deleted = string(R.string.expenses_fund_deleted)
        compose.onNode(hasText(deleted) and isSelected()).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_fund_none)).performScrollTo().performClick()
        // It fades out once another chip is picked.
        compose.onNodeWithText(deleted).assertDoesNotExist()
        saveButton().performClick()

        // A sent null is what clears it (spec §1.2).
        val cleared = ExpenseUpdate(
            fund = null,
            amount = "14.50",
            currency = "USD",
            title = "Lunch",
            category = "food",
            spentOn = "2026-10-05",
        )
        assertEquals(cleared, updated)
    }

    @Test
    fun `a fund's expense says which fund paid for it, or that a fund did once its goal is gone`() {
        val items = listOf(LUNCH.copy(fund = "f1", fundName = "Trip"), GROCERIES.copy(fund = "gone"), POWER)
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content(items = items))) }

        compose.onNodeWithText("from the Trip fund").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_from_a_fund)).assertIsDisplayed()
    }

    @Test
    fun `Spending asks for a quiet reload each time it shows again`() {
        var opened = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf()),
                onOpenSpending = { opened++ },
            )
        }
        compose.waitForIdle()
        // The first showing asks too; the ViewModel drops it before its first load (ExpensesViewModel.open).
        assertEquals(1, opened)

        compose.onNodeWithText(string(R.string.expenses_view_funds)).performClick()
        compose.onNodeWithText(string(R.string.expenses_view_spending)).performClick()
        compose.onNodeWithText("Lunch").assertIsDisplayed()

        assertEquals(2, opened)
    }

    @Test
    fun `changing a fund expense's currency drops its fund, and Save sends the null`() {
        var updated: ExpenseUpdate? = null
        val vnd = total("VND", "50000", "food" to "50000")
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(
                    content(
                        items = listOf(LUNCH.copy(fund = "f1", fundName = "Trip"), GROCERIES, POWER),
                        totals = listOf(USD, vnd),
                        funds = listOf(TRIP_FUND, CAR_FUND),
                    ),
                ),
                onUpdate = { _, body, _ -> updated = body },
            )
        }

        compose.onNodeWithText("Lunch").performClick()
        compose.onNode(hasText(string(R.string.expenses_field_currency))).performClick()
        compose.onNode(hasText("VND") and hasAnyAncestor(isPopup())).performClick()
        saveButton().performClick()

        assertEquals("VND", updated?.currency)
        assertNull(updated?.fund)
    }

    @Test
    fun `a fund that has paid for something says so in its sheet`() {
        val paid = LAPTOP.copy(spent = "12.50")
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf(listOf(paid))),
                openFunds = FundsTarget(goal = "g-laptop"),
            )
        }

        compose.onNodeWithText("Spent from this fund $12.50").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `without an active budget the month offers Set a budget, which opens the editor on the suggestions`() {
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content(previous = SEPTEMBER, budgets = listOf(USD_SUGGESTED))))
        }
        // Today's hero stays: the month's total.
        compose.onNodeWithText("$616.50").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_budget_set)).performClick()

        compose.onNodeWithText(budgetTitle()).assertIsDisplayed()
        compose.onNodeWithText("Suggested from September — review, then Save", useUnmergedTree = true)
            .assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("330")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("290")).assertExists()
        // The hint is last month's budgeted spending in that category, not its whole total (plan 2).
        compose.onNodeWithText("Spent $300.00 in September", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Spent $320.00 in September", useUnmergedTree = true).assertDoesNotExist()
        // Nothing to turn off yet.
        compose.onNodeWithText("Turn off budget USD").assertDoesNotExist()
    }

    @Test
    fun `saving the budget editor calls onSaveBudget with every limit and closes it`() {
        var saved: Triple<String, Map<String, String>, YearMonth>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(budgets = listOf(USD_BUDGET))),
                onSaveBudget = { currency, limits, month, onSuccess ->
                    saved = Triple(currency, limits, month)
                    onSuccess()
                },
            )
        }
        openActiveBudget()
        compose.onNodeWithText(budgetTitle()).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("400")).performTextReplacement("450")
        // The live Total follows the fields.
        compose.onNodeWithText("$1,050.00", useUnmergedTree = true).assertExists()
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()

        val limits = mapOf("food" to "450", "bills" to "250", "c1a2b3c4" to "0", "other" to "350")
        assertEquals(Triple("USD", limits, OCTOBER), saved)
        compose.onNodeWithText(budgetTitle()).assertDoesNotExist()
    }

    @Test
    fun `turning a budget off closes the editor and its Undo saves the returned limits back`() {
        val returned = BudgetIn(limits = mapOf("food" to "400", "bills" to "250", "c1a2b3c4" to "0", "other" to "350"))
        var turnedOff: Pair<String, YearMonth>? = null
        var saved: Triple<String, Map<String, String>, YearMonth>? = null
        var state by mutableStateOf<ScreenState<ExpensesContent>>(
            ScreenState.Data(content(budgets = listOf(USD_BUDGET))),
        )
        compose.setContent {
            ExpensesScreenUnderTest(
                state,
                onTurnOffBudget = { currency, month, onOff ->
                    turnedOff = currency to month
                    onOff(returned)
                },
                onSaveBudget = { currency, limits, month, _ -> saved = Triple(currency, limits, month) },
            )
        }
        openActiveBudget()
        compose.onNodeWithText("Turn off budget USD").performScrollTo().performClick()

        // DELETE and Undo both use the month the user acted in.
        assertEquals("USD" to OCTOBER, turnedOff)
        compose.onNodeWithText(budgetTitle()).assertDoesNotExist()
        compose.onNodeWithText("Budget USD turned off").assertIsDisplayed()
        // The user steps back to September before Undo: the limits go back to October, where they were.
        state = ScreenState.Data(content(budgets = listOf(USD_SUGGESTED)).copy(month = OCTOBER.minusMonths(1)))
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(Triple("USD", returned.limits, OCTOBER), saved)
    }

    @Test
    fun `a budget save that fails keeps the editor open and shows the error inside it`() {
        var state by mutableStateOf<ScreenState<ExpensesContent>>(
            ScreenState.Data(content(budgets = listOf(USD_BUDGET))),
        )
        compose.setContent {
            // Never calls onSuccess, which is what a failed PUT looks like from here.
            ExpensesScreenUnderTest(state, onSaveBudget = { _, _, _, _ -> })
        }
        openActiveBudget()
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()
        state = ScreenState.Data(
            content(budgets = listOf(USD_BUDGET)),
            error = UserMessage(R.string.expenses_budget_incomplete),
        )

        compose.onNodeWithText(budgetTitle()).assertIsDisplayed()
        compose.onAllNodesWithContentDescription(string(SdkR.string.superin_cd_error), useUnmergedTree = true)
            .assertCountEquals(1)
        // Once, inside the sheet: the snackbar behind the scrim steps aside.
        compose.onAllNodesWithText(string(R.string.expenses_budget_incomplete)).assertCountEquals(1)
    }

    @Test
    fun `an editor whose currency leaves the budgets closes, and a later error reaches the snackbar`() {
        var state by mutableStateOf<ScreenState<ExpensesContent>>(
            ScreenState.Data(content(budgets = listOf(USD_BUDGET))),
        )
        compose.setContent { ExpensesScreenUnderTest(state, onSaveBudget = { _, _, _, _ -> }) }
        openActiveBudget()
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()

        // A reload where USD is gone: no spending this month or last, its budget off elsewhere.
        state = ScreenState.Data(content(items = emptyList(), totals = emptyList(), selected = null))
        compose.onNodeWithText(budgetTitle()).assertDoesNotExist()
        state = ScreenState.Data(
            content(items = emptyList(), totals = emptyList(), selected = null),
            error = UserMessage(R.string.expenses_not_found),
        )
        compose.onNodeWithText(string(R.string.expenses_not_found)).assertIsDisplayed()
    }

    @Test
    fun `openBudget opens that currency's editor once the month is loaded, and only once`() {
        val vnd = USD_SUGGESTED.copy(currency = "VND", totalSpent = "0")
        val loaded = content(budgets = listOf(USD_BUDGET, vnd))
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Loading)
        var pending by mutableStateOf<String?>("VND")
        var consumed = 0
        var selected: String? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                state,
                openBudget = pending,
                onOpenBudgetConsumed = {
                    consumed++
                    pending = null
                },
                onSelectCurrency = { selected = it },
            )
        }
        compose.onNodeWithText(budgetTitle("VND")).assertDoesNotExist()

        state = ScreenState.Data(loaded)
        compose.onNodeWithText(budgetTitle("VND")).assertIsDisplayed()
        assertEquals(1, consumed)
        assertEquals("VND", selected)

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        // A reload delivers fresh budgets; the card's Open has been spent.
        state = ScreenState.Data(loaded.copy(budgets = listOf(USD_BUDGET, vnd.copy(totalSpent = "1"))))
        compose.onNodeWithText(budgetTitle("VND")).assertDoesNotExist()
        assertEquals(1, consumed)
    }

    @Test
    fun `Manage categories in the budget editor swaps it for the categories sheet`() {
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content(budgets = listOf(USD_BUDGET)))) }
        openActiveBudget()
        // The sheet's own row, not the one at the foot of the month behind it.
        compose.onNode(
            hasText(string(R.string.expenses_categories_manage)) and !hasAnyAncestor(hasScrollToIndexAction()),
        ).performScrollTo().performClick()

        compose.onNodeWithText(budgetTitle()).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_categories_title)).assertIsDisplayed()
    }

    @Test
    fun `a month with budgets but no expenses shows the summary, not the empty state`() {
        val noSpending = content(
            items = emptyList(),
            totals = emptyList(),
            previous = SEPTEMBER,
            budgets = listOf(USD_SUGGESTED.copy(totalSpent = "0")),
        )
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(noSpending)) }

        compose.onNodeWithText(string(R.string.expenses_empty_title)).assertDoesNotExist()
        compose.onNodeWithText("$0.00").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_budget_set)).assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction())
            .performScrollToNode(hasText(string(R.string.expenses_categories_manage)))
        compose.onNodeWithText(string(R.string.expenses_categories_manage)).assertIsDisplayed()
    }

    private fun open(name: String) = compose.onNodeWithText(name).performClick()

    /** Down to the list's end, so the loans card clears the accessory floating over the list's foot. */
    private fun toEnd() =
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }

    @Test
    fun `the switch swaps to Assets, which asks for the Spending view's currency, and back`() {
        val asked = mutableListOf<String?>()
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                onOpenAssets = { asked += it },
            )
        }

        compose.onNodeWithText(string(R.string.expenses_view_assets)).performClick()

        compose.onNodeWithContentDescription(HERO).assertIsDisplayed()
        assertEquals(listOf<String?>("USD"), asked)
        compose.onNodeWithText("Lunch").assertDoesNotExist()
        // The accessory follows the view.
        compose.onNodeWithText(string(R.string.expenses_account_add)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_add)).assertDoesNotExist()

        compose.onNodeWithText(string(R.string.expenses_view_spending)).performClick()
        compose.onNodeWithText("Lunch").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_add)).assertIsDisplayed()
    }

    @Test
    fun `the title and the switch stay in place while the switch swaps the rows under them`() {
        // The Store's All | Installed (owner, 2026-10-22): a segment changes the rows, never the page.
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content()), assets = ScreenState.Data(assetsOf()))
        }
        val title = string(R.string.expenses_title)
        val spending = string(R.string.expenses_view_spending)
        val assets = string(R.string.expenses_view_assets)
        val place = { label: String -> compose.onNode(hasText(label) and isSelected()).getUnclippedBoundsInRoot() }
        val titleAt = compose.onNodeWithText(title).getUnclippedBoundsInRoot()
        val switchAt = place(spending)

        // Mid-swap, not only once it settles: the old page slide put both back in place at its end.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText(assets).performClick()
        compose.mainClock.advanceTimeBy(100)
        assertEquals(titleAt, compose.onNodeWithText(title).getUnclippedBoundsInRoot())
        assertEquals(switchAt.top, place(assets).top)
        // Only the arriving view is read, even while the leaving rows fade.
        compose.onNodeWithContentDescription(HERO).assertExists()
        compose.onNodeWithText("Lunch").assertDoesNotExist()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription(HERO).assertIsDisplayed()
        assertEquals(titleAt, compose.onNodeWithText(title).getUnclippedBoundsInRoot())

        compose.onNodeWithText(spending).performClick()
        compose.onNodeWithText("Lunch").assertIsDisplayed()
        assertEquals(titleAt, compose.onNodeWithText(title).getUnclippedBoundsInRoot())
        assertEquals(switchAt, place(spending))
    }

    @Test
    fun `while the first month loads, the switch is there and leads to Assets`() {
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Loading, assets = ScreenState.Data(assetsOf()))
        }

        compose.onNodeWithText(string(R.string.expenses_view_assets)).performClick()

        compose.onNodeWithContentDescription(HERO).assertIsDisplayed()
    }

    @Test
    fun `the hero reads the net, the change and the split, and each kind lists its accounts`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
            )
        }

        compose.onNodeWithContentDescription(HERO).assertIsDisplayed()
        val rows = listOf("VCB", "updated Oct 1", "$12,000.50", "Cash", "$300.00", "Visa", "updated Sep 28", "$800.00")
        for (text in rows) compose.onNodeWithText(text).assertIsDisplayed()
        // Assets first, then debts, each in the server's order.
        assertTrue(top("VCB") < top("Cash"))
        assertTrue(top("Cash") < top("Visa"))
    }

    @Test
    @Config(qualifiers = "vi-rVN-h1000dp")
    fun `in Vietnamese the change line keeps tháng lowercase mid-sentence`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
            )
        }

        compose.onNode(hasContentDescription("so với cuối tháng 9", substring = true)).assertIsDisplayed()
        // The row's date, also mid-sentence: the locale's short month, lowercase too.
        compose.onNodeWithText("cập nhật 1 thg 10").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "vi-rVN-h1000dp")
    fun `in Vietnamese the comparison line keeps tháng lowercase mid-sentence`() {
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content(previous = listOf(total("USD", "520.30")))))
        }

        compose.onNodeWithText("so với tháng 9", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "vi-rVN-h1000dp")
    fun `in Vietnamese the budget editor keeps tháng lowercase mid-sentence`() {
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content(previous = SEPTEMBER, budgets = listOf(USD_SUGGESTED))))
        }
        compose.onNodeWithText(string(R.string.expenses_budget_set)).performClick()

        compose.onNodeWithText("Gợi ý từ tháng 9", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("trong tháng 9", substring = true, useUnmergedTree = true).onFirst().assertExists()
    }

    @Test
    fun `a two-currency Assets view shows its chips and a negative net, and one currency shows none`() {
        val owing = AssetsOut(
            currencies = listOf("USD", "VND"),
            currency = "USD",
            net = "-500",
            assetsTotal = "300",
            debtsTotal = "800",
            changeVsLastMonth = null,
            months = monthEnds("-500"),
            accounts = listOf(CASH, VISA),
            loans = emptyList(),
            people = emptyList(),
        )
        var assets by mutableStateOf<ScreenState<AssetsOut>>(ScreenState.Data(owing))
        var picked: String? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = assets,
                openAssets = ON_ASSETS,
                onSelectAssetsCurrency = { picked = it },
            )
        }

        compose.onNodeWithText("USD").assertIsDisplayed()
        compose.onNodeWithText("VND").performClick()
        assertEquals("VND", picked)
        // Below zero, and still the hero's plain net: the hero speaks it whole (its colour is not reachable here).
        compose.onNodeWithContentDescription("Net worth. -$500.00. Assets $300.00 · Debts $800.00").assertIsDisplayed()

        assets = ScreenState.Data(owing.copy(currencies = listOf("USD")))
        compose.onNodeWithText("USD").assertDoesNotExist()
        compose.onNodeWithText("VND").assertDoesNotExist()
    }

    @Test
    fun `arriving on Assets closes whichever Spending sheet is open`() {
        var target by mutableStateOf<AssetsTarget?>(null)
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = target,
                onOpenAssetsConsumed = { target = null },
            )
        }
        val spending = string(R.string.expenses_view_spending)
        // Each Spending sheet in turn: the expense editor, the budget editor, the categories sheet.
        val sheets = listOf(
            string(R.string.expenses_editor_edit) to { open("Lunch") },
            "Budget USD" to { open(string(R.string.expenses_budget_set)) },
            string(R.string.expenses_categories_title) to {
                compose.onNode(hasScrollToIndexAction())
                    .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
                open(string(R.string.expenses_categories_manage))
            },
        )
        for ((title, openSheet) in sheets) {
            openSheet()
            compose.onNodeWithText(title).assertIsDisplayed()

            target = ON_ASSETS

            compose.onNodeWithContentDescription(HERO).assertIsDisplayed()
            compose.onNodeWithText(title).assertDoesNotExist()
            open(spending)
        }
    }

    @Test
    fun `an empty Assets view offers an asset or a debt, and Debt opens the sheet on a credit card`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(emptyList())),
                openAssets = ON_ASSETS,
            )
        }

        compose.onNodeWithText(string(R.string.expenses_assets_empty_title)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_assets_empty_debt)).performClick()

        compose.onNodeWithText(string(R.string.expenses_account_new)).assertIsDisplayed()
        compose.onNode(hasText(string(R.string.expenses_account_kind_debt)) and isSelected()).assertIsDisplayed()
        compose.onNode(hasText(string(R.string.expenses_account_type_credit_card)) and isSelected()).assertIsDisplayed()
    }

    @Test
    fun `tapping a row opens its sheet on the balance, and Save sends only the new balance`() {
        var saved: Triple<String, AccountEdit?, BalanceIn?>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
                onSaveAccount = { id, edit, balance, _, onSuccess ->
                    saved = Triple(id, edit, balance)
                    onSuccess()
                },
            )
        }

        open("VCB")
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertIsDisplayed()
        // An account's currency is fixed: no field for it.
        compose.onNodeWithText(string(R.string.expenses_field_currency)).assertDoesNotExist()
        val balance = compose.onNodeWithText(string(R.string.expenses_account_field_balance))
        balance.assertIsFocused()
        balance.performTextReplacement("13000")
        saveButton().performClick()

        assertEquals(Triple("a1", null, BalanceIn("13000", "2026-10-05")), saved)
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertDoesNotExist()
    }

    @Test
    fun `a retry after the details saved and the balance failed sends only the balance`() {
        val sent = mutableListOf<Pair<AccountEdit?, BalanceIn?>>()
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
                // The details go through and the balance fails, every time: onSuccess never runs.
                onSaveAccount = { _, edit, balance, onDetailsSaved, _ ->
                    sent += edit to balance
                    if (edit != null) onDetailsSaved()
                },
            )
        }

        open("VCB")
        compose.onNodeWithText(string(R.string.expenses_account_field_name)).performTextReplacement("VCB Gold")
        compose.onNodeWithText(string(R.string.expenses_account_field_balance)).performTextReplacement("13000")
        saveButton().performClick()
        saveButton().performClick()

        val balance = BalanceIn("13000", "2026-10-05")
        assertEquals(listOf(AccountEdit("VCB Gold", null, "asset", "bank") to balance, null to balance), sent)
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertIsDisplayed()
    }

    @Test
    fun `deleting an account asks first, closes the sheet, and Undo restores what DELETE returned`() {
        val gone = AccountDeleted(
            id = "a1",
            account = VCB,
            createdAt = "2026-09-01T08:00:00Z",
            snapshots = listOf(SnapshotRow("2026-10-01", "12000.50")),
        )
        var deleted: String? = null
        var restored: AccountDeleted? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
                onDeleteAccount = { id, onDeleted ->
                    deleted = id
                    onDeleted(gone)
                },
                onRestoreAccount = { restored = it },
            )
        }

        open("VCB")
        compose.onNodeWithText(string(R.string.expenses_account_delete)).performScrollTo().performClick()
        assertNull(deleted)
        compose.onNodeWithText("Delete “VCB”?").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()

        assertEquals("a1", deleted)
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_account_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(gone, restored)
    }

    @Test
    fun `a card's account opens its sheet once the view has loaded, and a gone one is ignored`() {
        var assets by mutableStateOf<ScreenState<AssetsOut>>(ScreenState.Loading)
        // What ExpensesRoute does with the target: hand it down until the Screen consumes it.
        var target by mutableStateOf<AssetsTarget?>(AssetsTarget(account = "a3", currency = "EUR"))
        val asked = mutableListOf<String?>()
        var consumed = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = assets,
                openAssets = target,
                onOpenAssets = { asked += it },
                onOpenAssetsConsumed = {
                    consumed++
                    target = null
                },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertDoesNotExist()
        // The card's currency goes first; the Spending view's, asked as the view shows, comes after it.
        assertEquals(listOf<String?>("EUR", "USD"), asked)

        assets = ScreenState.Data(assetsOf())
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Visa")).assertIsDisplayed()
        assertEquals(1, consumed)

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        target = AssetsTarget(account = "gone", currency = null)
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertDoesNotExist()
        assertEquals(2, consumed)
    }

    @Test
    fun `a failed account save keeps the sheet open and shows the error inside it`() {
        var assets by mutableStateOf<ScreenState<AssetsOut>>(ScreenState.Data(assetsOf()))
        compose.setContent {
            // Never calls onSuccess, which is what a failed save looks like from here.
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = assets,
                openAssets = ON_ASSETS,
                onSaveAccount = { _, _, _, _, _ -> },
            )
        }

        open("VCB")
        compose.onNodeWithText(string(R.string.expenses_account_field_balance)).performTextReplacement("13000")
        saveButton().performClick()
        assets = ScreenState.Data(assetsOf(), error = UserMessage(R.string.expenses_future_date))

        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertIsDisplayed()
        // Once, inside the sheet: the snackbar behind the scrim steps aside.
        compose.onAllNodesWithText(string(R.string.expenses_future_date)).assertCountEquals(1)
    }

    @Test
    fun `on Assets the accessory adds an account in the view's currency`() {
        var created: AccountIn? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
                onCreateAccount = { input, onSuccess ->
                    created = input
                    onSuccess()
                },
            )
        }

        compose.onNodeWithText(string(R.string.expenses_account_add)).performClick()
        compose.onNodeWithText(string(R.string.expenses_account_new)).assertIsDisplayed()
        saveButton().assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.expenses_account_field_name)).performTextInput("Savings")
        compose.onNodeWithText(string(R.string.expenses_account_field_balance)).performTextInput("5000")
        saveButton().assertIsEnabled().performClick()

        assertEquals(AccountIn("Savings", null, "asset", "bank", "USD", "5000", "2026-10-05"), created)
        compose.onNodeWithText(string(R.string.expenses_account_new)).assertDoesNotExist()
    }

    @Test
    fun `the loans card lists open loans with their due pills, and Done opens onto the settled ones`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(loans = LOANS)),
                openAssets = ON_ASSETS,
            )
        }
        toEnd()

        val rows = listOf(
            string(R.string.expenses_loans_title),
            "Hùng owes you",
            "3 days overdue",
            "You owe Lan",
            "today",
            "$1,000.00",
            "Nam owes you",
            "$350.00",
            "repaid $150.00 of $500.00",
            "3 days left",
        )
        for (text in rows) compose.onNodeWithText(text).assertIsDisplayed()
        // Open ones by due date, as the server lists them.
        assertTrue(top("Hùng owes you") < top("You owe Lan"))
        assertTrue(top("You owe Lan") < top("Nam owes you"))
        compose.onAllNodesWithText(string(R.string.expenses_loan_repaid)).assertCountEquals(3)
        compose.onNodeWithText("Mai paid you back").assertDoesNotExist()

        compose.onNodeWithText("Done (1)").performClick()
        toEnd()

        compose.onNodeWithText("Mai paid you back").assertIsDisplayed()
        // A settled loan offers no Repaid.
        compose.onAllNodesWithText(string(R.string.expenses_loan_repaid)).assertCountEquals(3)
    }

    @Test
    fun `Repaid records what remains as of today, and Undo puts the loan back as it was`() {
        var repaid: Pair<String, RepayIn>? = null
        var saved: Pair<String, LoanIn>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(loans = listOf(NAM))),
                openAssets = ON_ASSETS,
                onRepayLoan = { id, input, onSuccess ->
                    repaid = id to input
                    onSuccess()
                },
                onSaveLoan = { id, input, _ -> saved = id to input },
            )
        }
        toEnd()

        // TalkBack hears whose loan the button settles.
        compose.onNodeWithContentDescription("Nam owes you: Repaid").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_loan_repaid)).performClick()

        assertEquals("l1" to RepayIn("350", "2026-10-05"), repaid)
        compose.onNodeWithText(string(R.string.expenses_loan_marked_repaid)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals("l1" to NAM.toInput(), saved)
    }

    @Test
    fun `tapping a loan opens its sheet, and Save puts the whole loan`() {
        var saved: Pair<String, LoanIn>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(loans = listOf(NAM))),
                openAssets = ON_ASSETS,
                onSaveLoan = { id, input, onSuccess ->
                    saved = id to input
                    onSuccess()
                },
            )
        }
        toEnd()

        open("Nam owes you")
        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("rent")).performTextReplacement("rent, October")
        saveButton().performClick()

        assertEquals("l1" to NAM.toInput().copy(note = "rent, October"), saved)
        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertDoesNotExist()
    }

    @Test
    fun `deleting a loan asks first, closes the sheet, and Undo restores what DELETE returned`() {
        val gone = LoanDeleted(id = "l1", loan = NAM, createdAt = "2026-09-28T08:00:00Z")
        var deleted: String? = null
        var restored: LoanDeleted? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(loans = listOf(NAM))),
                openAssets = ON_ASSETS,
                onDeleteLoan = { id, onDeleted ->
                    deleted = id
                    onDeleted(gone)
                },
                onRestoreLoan = { restored = it },
            )
        }
        toEnd()

        open("Nam owes you")
        compose.onNodeWithText(string(R.string.expenses_loan_delete)).performScrollTo().performClick()
        assertNull(deleted)
        compose.onNodeWithText("Delete the loan with “Nam”?").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()

        assertEquals("l1", deleted)
        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_loan_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(gone, restored)
    }

    @Test
    fun `a link's loan opens its sheet once the view has loaded, and a gone one is ignored`() {
        var assets by mutableStateOf<ScreenState<AssetsOut>>(ScreenState.Loading)
        var target by mutableStateOf<AssetsTarget?>(AssetsTarget(account = null, currency = "USD", loan = "l1"))
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = assets,
                openAssets = target,
                onOpenAssetsConsumed = { target = null },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertDoesNotExist()

        assets = ScreenState.Data(assetsOf(loans = listOf(NAM)))
        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Nam")).assertIsDisplayed()

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        target = AssetsTarget(account = null, currency = null, loan = "gone")
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertDoesNotExist()
    }

    @Test
    fun `an empty Assets view offers lending too, which opens a new loan`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(emptyList())),
                openAssets = ON_ASSETS,
            )
        }

        compose.onNodeWithText(string(R.string.expenses_loan_add)).performClick()

        compose.onNodeWithText(string(R.string.expenses_loan_new)).assertIsDisplayed()
        compose.onNode(hasText(string(R.string.expenses_loan_direction_lend)) and isSelected()).assertIsDisplayed()
    }

    @Test
    fun `with no loan the loans card is its add row alone, and it adds a loan in the view's currency`() {
        var created: LoanIn? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
                onCreateLoan = { input, onSuccess ->
                    created = input
                    onSuccess()
                },
            )
        }
        toEnd()
        compose.onNodeWithText(string(R.string.expenses_loans_title)).assertDoesNotExist()

        compose.onNodeWithText("＋ " + string(R.string.expenses_loan_add)).performClick()
        compose.onNodeWithText(string(R.string.expenses_loan_field_person)).performTextInput("Sam")
        compose.onNodeWithText(string(R.string.expenses_field_amount)).performTextInput("20")
        saveButton().performClick()

        assertEquals(LoanIn("Sam", "lent", "20", "USD", "2026-10-05", null, null, emptyList()), created)
        compose.onNodeWithText(string(R.string.expenses_loan_new)).assertDoesNotExist()
    }

    @Test
    fun `the switch has three segments, and Funds asks for its funds each time it shows`() {
        var opened = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                funds = ScreenState.Data(fundsOf()),
                onOpenFunds = { opened++ },
            )
        }

        compose.onNodeWithText(string(R.string.expenses_view_funds)).performClick()
        compose.onNodeWithText("Laptop").assertIsDisplayed()
        compose.onNodeWithText("Lunch").assertDoesNotExist()
        // The accessory follows the view.
        compose.onNodeWithText(string(R.string.expenses_goal_new)).assertIsDisplayed()
        assertEquals(1, opened)

        compose.onNodeWithText(string(R.string.expenses_view_assets)).performClick()
        compose.onNodeWithContentDescription(HERO).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_view_funds)).performClick()
        compose.onNodeWithText("Laptop").assertIsDisplayed()
        assertEquals(2, opened)
    }

    @Test
    fun `the funds list keeps the server's order, ends with New fund, and Reached opens onto the reached ones`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf()),
                openFunds = ON_FUNDS,
            )
        }
        toEnd()

        val rows = listOf(
            "Trip",
            "$100.00 / $500.00",
            "2 months overdue",
            "Laptop",
            "$250.00 / $1,000.00",
            "Save $250.00 a month to make it by Dec 31",
            "Rainy day",
            "20% there",
            "Linked to VCB",
            "＋ " + string(R.string.expenses_goal_new),
        )
        for (text in rows) compose.onNodeWithText(text).assertIsDisplayed()
        assertTrue(top("Trip") < top("Laptop"))
        assertTrue(top("Laptop") < top("Rainy day"))
        assertTrue(top("Rainy day") < top("＋ " + string(R.string.expenses_goal_new)))
        compose.onNodeWithText("Tết").assertDoesNotExist()

        compose.onNodeWithText("Reached (1)").performClick()
        toEnd()

        compose.onNodeWithText("Tết").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_goal_reached)).assertIsDisplayed()
    }

    @Test
    fun `the empty Funds view offers Tết, which opens a new fund filled for the next Tết`() {
        var created: GoalIn? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf(emptyList())),
                openFunds = ON_FUNDS,
                onCreateGoal = { input, onSuccess ->
                    created = input
                    onSuccess()
                },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_funds_empty_title)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_goal_other)).assertIsDisplayed()

        compose.onNodeWithText("$TET_GLYPH Tết").performClick()
        // A node only the opened sheet has: "New fund" is also the accessory's label.
        compose.onNodeWithText(string(R.string.expenses_goal_source_manual)).assertIsDisplayed()
        compose.onNodeWithText("Feb 6, 2027").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_goal_field_target)).performTextInput("2000")
        saveButton().performClick()

        // The Spending view's currency, as the first fund has none to follow.
        assertEquals(GoalIn("Tết", TET_GLYPH, "USD", "2000", "2027-02-06", null, emptyList()), created)
        compose.onNodeWithText(string(R.string.expenses_goal_field_target)).assertDoesNotExist()
    }

    @Test
    fun `tapping a fund opens its sheet, and Save puts the whole fund`() {
        var saved: Pair<String, GoalIn>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf(listOf(LAPTOP))),
                openFunds = ON_FUNDS,
                onSaveGoal = { id, input, onSuccess ->
                    saved = id to input
                    onSuccess()
                },
            )
        }

        open("Laptop")
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Laptop")).performTextReplacement("New laptop")
        saveButton().performClick()

        val expected = GoalIn(
            "New laptop",
            null,
            "USD",
            "1000",
            "2026-12-31",
            null,
            listOf(Contribution("300", "2026-10-01", "pay"), Contribution("-50", "2026-10-03", null)),
        )
        assertEquals("g-laptop" to expected, saved)
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
    }

    @Test
    fun `a fund saved unchanged closes without a request`() {
        var saves = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf(listOf(LAPTOP))),
                openFunds = ON_FUNDS,
                onSaveGoal = { _, _, _ -> saves++ },
            )
        }

        open("Laptop")
        saveButton().performClick()

        assertEquals(0, saves)
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
    }

    @Test
    fun `deleting a fund asks first, closes the sheet, and Undo restores what DELETE returned`() {
        val gone = GoalDeleted(id = "g-laptop", goal = LAPTOP, createdAt = "2026-10-01T08:00:00Z")
        var deleted: String? = null
        var restored: GoalDeleted? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf(listOf(LAPTOP))),
                openFunds = ON_FUNDS,
                onDeleteGoal = { id, onDeleted ->
                    deleted = id
                    onDeleted(gone)
                },
                onRestoreGoal = { restored = it },
            )
        }

        open("Laptop")
        compose.onNodeWithText(string(R.string.expenses_goal_delete)).performScrollTo().performClick()
        assertNull(deleted)
        compose.onNodeWithText("Delete “Laptop”?").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()

        assertEquals("g-laptop", deleted)
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_goal_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(gone, restored)
    }

    @Test
    fun `a card's goal opens its sheet once Funds has loaded, and a gone one is ignored`() {
        var funds by mutableStateOf<ScreenState<GoalsOut>>(ScreenState.Loading)
        var target by mutableStateOf<FundsTarget?>(FundsTarget(goal = "g-laptop"))
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = funds,
                openFunds = target,
                onOpenFundsConsumed = { target = null },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()

        funds = ScreenState.Data(fundsOf(listOf(LAPTOP)))
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Laptop")).assertIsDisplayed()

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        target = FundsTarget(goal = "gone")
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
    }

    @Test
    fun `a fund removed by a reload never flashes its sheet open`() {
        var funds by mutableStateOf<ScreenState<GoalsOut>>(ScreenState.Data(fundsOf(listOf(LAPTOP, RAINY))))
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content()), funds = funds, openFunds = ON_FUNDS)
        }
        compose.onNodeWithText("Laptop").assertIsDisplayed()

        // The guard in `openGoalSheet` (a gone fund opens nothing) is not UI-testable: the removed row leaves the
        // semantics tree in the same frame, so no tap can reach its handler. This covers the outcome instead: a fund
        // deleted in chat while the list shows never has a sheet open, in any frame.
        compose.mainClock.autoAdvance = false
        funds = ScreenState.Data(fundsOf(listOf(RAINY)))
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Laptop").assertDoesNotExist()
        // Frame by frame: a sheet that opened and was closed again a frame later (the gone-fund effect) would show
        // in one of them, which a check after the clock settles would miss.
        repeat(4) {
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
    }

    @Test
    fun `the month card shows the four figures and the fund line, between the hero and By category`() {
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES))))
        }

        for (text in listOf("$3,000.00", "$600.00", "$200.00", "$2,200.00", "not counting $16.50 from funds")) {
            compose.onNodeWithText(text).assertIsDisplayed()
        }
        compose.onNodeWithText(string(R.string.expenses_figure_into_funds)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_income_add)).assertIsDisplayed()
        // Ruling 1: the hero, then the month card, then By category.
        assertTrue(top("$616.50") < top(string(R.string.expenses_figure_income)))
        assertTrue(top(string(R.string.expenses_figure_left)) < top(string(R.string.expenses_by_category)))
    }

    @Test
    fun `the fund line is absent when funds paid for nothing, and a negative Left reads Over by`() {
        var state by mutableStateOf<ScreenState<ExpensesContent>>(
            ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES.copy(fundSpent = "0")))),
        )
        compose.setContent { ExpensesScreenUnderTest(state) }

        compose.onNodeWithText("not counting", substring = true).assertDoesNotExist()
        state = ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES.copy(left = "-150.00"))))
        compose.onNodeWithText("Over by $150.00").assertIsDisplayed()
        compose.onNodeWithText("$2,200.00").assertDoesNotExist()
    }

    @Test
    fun `a month with only an income shows its card and row, not the empty state`() {
        val state = ScreenState.Data(
            content(
                items = emptyList(),
                totals = emptyList(),
                budgets = emptyList(),
                incomes = listOf(SALARY),
                figures = listOf(FIGURES),
            ),
        )
        compose.setContent { ExpensesScreenUnderTest(state) }

        compose.onNodeWithText(string(R.string.expenses_empty_title)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_figure_income)).assertIsDisplayed()
        compose.onNodeWithText("Salary").assertIsDisplayed()
    }

    @Test
    fun `the add line opens a new income whose Save creates it, and an older server shows no card`() {
        var created: IncomeIn? = null
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Data(content()))
        compose.setContent {
            ExpensesScreenUnderTest(state, onCreateIncome = { input, onSuccess ->
                created = input
                onSuccess()
            })
        }
        // figures null: a server older than Phase 4, which has no /incomes.
        compose.onNodeWithText(string(R.string.expenses_income_prompt)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_income_add)).assertDoesNotExist()

        val none = FIGURES.copy(income = "0", intoFunds = "0", left = "-600.00")
        state = ScreenState.Data(content(figures = listOf(none)))
        compose.onNodeWithText(string(R.string.expenses_income_prompt)).performClick()
        compose.onNodeWithText(string(R.string.expenses_income_new)).assertIsDisplayed()
        saveButton().assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.expenses_field_amount)).performTextInput("3000")
        compose.onNodeWithText(string(R.string.expenses_income_field_title)).performTextInput("Salary")
        saveButton().assertIsEnabled().performClick()

        // The chip's currency and today, the month on screen being the current one.
        assertEquals(IncomeIn(amount = "3000", currency = "USD", title = "Salary", receivedOn = "2026-10-05"), created)
        compose.onNodeWithText(string(R.string.expenses_income_new)).assertDoesNotExist()
    }

    @Test
    fun `an income row reads plus its amount, and its sheet's Save puts the whole income`() {
        var saved: Pair<String, IncomeIn>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES))),
                onSaveIncome = { id, input, onSuccess ->
                    saved = id to input
                    onSuccess()
                },
            )
        }

        compose.onNodeWithText("+$3,000.00").assertIsDisplayed()
        compose.onNodeWithText("Salary").performClick()
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Salary")).performTextReplacement("October salary")
        saveButton().performClick()

        val body = IncomeIn(amount = "3000.00", currency = "USD", title = "October salary", receivedOn = "2026-10-05")
        assertEquals("i1" to body, saved)
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertDoesNotExist()
    }

    @Test
    fun `deleting an income closes its sheet, and Undo restores what DELETE returned`() {
        var deleted: String? = null
        var restored: IncomeOut? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES))),
                onDeleteIncome = { id, onDeleted ->
                    deleted = id
                    onDeleted(SALARY.copy(title = "Salary (Oct)"))
                },
                onRestoreIncome = { restored = it },
            )
        }

        compose.onNodeWithText("Salary").performClick()
        compose.onNodeWithText(string(R.string.expenses_delete)).performScrollTo().performClick()

        assertEquals("i1", deleted)
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_income_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(SALARY.copy(title = "Salary (Oct)"), restored)
    }

    @Test
    fun `arriving on Funds closes the income sheet, so sheets never stack`() {
        var funds by mutableStateOf<FundsTarget?>(null)
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES))),
                openFunds = funds,
            )
        }
        compose.onNodeWithText("Salary").performClick()
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertIsDisplayed()

        funds = FundsTarget(null)
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertDoesNotExist()
    }

    @Test
    fun `within a day the income row sits above the expenses`() {
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES))))
        }

        // Both on 5 October: the income first, then Lunch.
        assertTrue(top("Salary") < top("Lunch"))
    }

    @Test
    fun `editIncomeId opens that income's sheet once it is loaded, and only once`() {
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Loading)
        var pending by mutableStateOf<String?>("i1")
        var consumed = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                state,
                editIncomeId = pending,
                onEditIncomeConsumed = {
                    consumed++
                    pending = null
                },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertDoesNotExist()

        state = ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES)))
        compose.onNode(hasSetTextAction() and hasText("Salary")).assertIsDisplayed()
        assertEquals(1, consumed)

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        // A reload delivers a fresh month; the card's sheet has been spent.
        state = ScreenState.Data(content(incomes = listOf(SALARY.copy(amount = "3100.00")), figures = listOf(FIGURES)))
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertDoesNotExist()
        assertEquals(1, consumed)
    }

    // The day the month starts on (pay-period spec §5.3).

    private fun monthStartTitle() = compose.onNodeWithText(string(R.string.expenses_month_start_title))

    /** What PUT /settings answers for 1 -> 15 on 5 October; [budgetsFrom] are the budgets that now start later. */
    private fun startDayChange(budgetsFrom: List<BudgetFrom> = emptyList()) = ExpenseSettingsChange(
        startDay = 15,
        previousStartDay = 1,
        currentMonth = "2026-09",
        fromDay = "2026-09-15",
        toDay = "2026-10-14",
        budgetsFrom = budgetsFrom,
    )

    /** The foot's row, past the days and clear of the accessory. */
    private fun footMonthStartRow() = compose.onNode(
        hasText(string(R.string.expenses_month_start_row)) and hasAnyAncestor(hasScrollToIndexAction()),
    )

    @Test
    fun `the foot of a full month offers the day the month starts on, after Manage categories, and opens the sheet`() {
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content().copy(startDay = 15))) }
        toEnd()

        assertTrue(
            footMonthStartRow().getUnclippedBoundsInRoot().top >
                top(string(R.string.expenses_categories_manage)),
        )
        compose.onNodeWithText("15", useUnmergedTree = true).assertIsDisplayed()
        footMonthStartRow().performClick()

        monthStartTitle().assertIsDisplayed()
    }

    @Test
    fun `an empty month offers the month-start row too, and 31 reads as Last day`() {
        val empty = content(items = emptyList(), totals = emptyList(), selected = null).copy(startDay = 31)
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(empty)) }
        toEnd()
        footMonthStartRow().assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_month_start_last_day), useUnmergedTree = true)
            .assertIsDisplayed()
        footMonthStartRow().performClick()

        monthStartTitle().assertIsDisplayed()
    }

    @Test
    fun `the budget editor's month-start row closes the editor, then opens the sheet`() {
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content(budgets = listOf(USD_BUDGET)))) }
        openActiveBudget()
        compose.onNode(hasSetTextAction() and hasText("400")).performTextReplacement("450")
        // The sheet's own row, not the one at the foot of the month behind it.
        compose.onNode(
            hasText(string(R.string.expenses_month_start_row)) and !hasAnyAncestor(hasScrollToIndexAction()),
        ).performScrollTo().performClick()

        // No "Discard changes?" in between: the typed limits go, as Manage categories drops them.
        compose.onNodeWithText(budgetTitle()).assertDoesNotExist()
        monthStartTitle().assertIsDisplayed()
    }

    @Test
    fun `the switcher's range opens the sheet and says so, and the month's name is not a button`() {
        val payday = content().copy(
            startDay = 15,
            fromDay = LocalDate.of(2026, 10, 15),
            toDay = LocalDate.of(2026, 11, 14),
        )
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Data(content()))
        compose.setContent { ExpensesScreenUnderTest(state) }
        compose.onNodeWithText("October 2026").assertHasNoClickAction()

        state = ScreenState.Data(payday)
        compose.onNodeWithContentDescription("Oct 15 – Nov 14, change the day your month starts")
            .assertHasClickAction()
            .performClick()

        monthStartTitle().assertIsDisplayed()
    }

    @Test
    fun `Save closes the sheet, sends the day, and the snackbar's Undo sends the day the change replaced`() {
        val sent = mutableListOf<Int>()
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                onSetStartDay = { day, done ->
                    sent += day
                    if (day == 15) done(startDayChange())
                },
            )
        }
        toEnd()
        footMonthStartRow().performClick()
        compose.onNodeWithText("15").performClick()
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()

        monthStartTitle().assertDoesNotExist()
        compose.onNodeWithText("Your month now starts on day 15").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()

        assertEquals(listOf(15, 1), sent)
    }

    @Test
    fun `a budget that now starts later is named in the snackbar`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                onSetStartDay = { _, done -> done(startDayChange(listOf(BudgetFrom("VND", "2026-10-15")))) },
            )
        }
        toEnd()
        footMonthStartRow().performClick()
        compose.onNodeWithText("15").performClick()
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()

        compose.onNodeWithText("Your month now starts on day 15. VND budget applies from Oct 15").assertIsDisplayed()
    }

    /** Through the foot's row to the sheet, 15 tapped, Save. */
    private fun saveDay15() {
        toEnd()
        footMonthStartRow().performClick()
        compose.onNodeWithText("15").performClick()
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()
    }

    /** The PUT's answer for [day], from the 1st or back to it. */
    private fun changeTo(day: Int) = startDayChange().copy(startDay = day, previousStartDay = if (day == 1) 15 else 1)

    @Test
    fun `a new start day refreshes a loaded Assets view, after Save and after Undo`() {
        var refreshes = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                onRefreshAssets = { refreshes++ },
                onSetStartDay = { day, done -> done(changeTo(day)) },
            )
        }
        saveDay15()
        assertEquals(1, refreshes)

        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        compose.waitForIdle()
        assertEquals(2, refreshes)
    }

    @Test
    fun `an Assets view never loaded is left to load on its first open`() {
        var refreshes = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                onRefreshAssets = { refreshes++ },
                onSetStartDay = { day, done -> done(changeTo(day)) },
            )
        }
        saveDay15()

        compose.onNodeWithText("Your month now starts on day 15").assertIsDisplayed()
        assertEquals(0, refreshes)
    }

    @Test
    fun `a failed Save keeps the sheet open with the error inside it, and no snackbar`() {
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Data(content()))
        compose.setContent {
            // Never calls done, which is what a failed PUT looks like from here.
            ExpensesScreenUnderTest(state, onSetStartDay = { _, _ -> })
        }
        saveDay15()
        state = ScreenState.Data(content(), error = UserMessage(R.string.expenses_bad_day))

        monthStartTitle().assertIsDisplayed()
        compose.onAllNodesWithContentDescription(string(SdkR.string.superin_cd_error), useUnmergedTree = true)
            .assertCountEquals(1)
        // Once, inside the sheet: the snackbar behind the scrim steps aside.
        compose.onAllNodesWithText(string(R.string.expenses_bad_day)).assertCountEquals(1)
        compose.onNodeWithText("Your month now starts on day 15").assertDoesNotExist()
    }

    @Test
    fun `the last day is said as the last day in the snackbar`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                onSetStartDay = { day, done -> done(changeTo(day)) },
            )
        }
        toEnd()
        footMonthStartRow().performClick()
        compose.onNodeWithText(string(R.string.expenses_month_start_last_day)).performClick()
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()

        compose.onNodeWithText("Your month now starts on the last day").assertIsDisplayed()
    }
}

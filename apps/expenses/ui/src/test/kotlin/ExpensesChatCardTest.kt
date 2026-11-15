package com.superin.apps.expenses

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

private val TODAY = LocalDate.of(2026, 10, 5)

private val LUNCH = ExpenseCard(
    expenseId = "e1",
    title = "Lunch",
    amount = "14",
    currency = "USD",
    categoryKey = "food",
    spentOn = TODAY,
    monthTotal = "326.50",
    event = ExpenseCardEvent.Logged,
)

private const val RESTORED_E1 =
    """{"id":"e1","amount":"14","currency":"USD","title":"Lunch","category":"food","spent_on":"2026-10-05","created_at":"2026-10-05T08:00:00Z"}"""

// What DELETE answers: the row as the user last edited it (the card says 14), which is what Undo must restore.
private const val DELETED_E1 =
    """{"id":"e1","amount":"20","currency":"USD","title":"Lunch","category":"food","spent_on":"2026-10-05","created_at":"2026-10-05T08:00:00Z"}"""

private const val NOT_FOUND = """{"error":{"code":"expenses_not_found","params":{},"request_id":"r"}}"""

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// en-rUS pins "$14.00", "September" and the English strings; the height lets the three loan cards lay out at once.
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class ExpensesChatCardTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun show(
        card: ExpenseCard,
        ui: ExpenseCardUi = ExpenseCardUi(),
        onOpen: (() -> Unit)? = {},
        onUndo: () -> Unit = {},
    ) = compose.setContent { SuperinTheme { ExpensesChatCard(card, ui, TODAY, onOpen, {}, onUndo) } }

    @Test
    fun `params parse into the card, and a card missing a key or with a bad date falls back to null`() {
        val params = mapOf(
            "expenseId" to "e1",
            "amount" to "14",
            "currency" to "USD",
            "category" to "food",
            "spentOn" to "2026-10-05",
            "monthTotal" to "326.50",
            "event" to "updated",
        )
        val card = ChatCard(appId = "expenses", title = "Lunch", params = params)

        assertEquals(LUNCH.copy(event = ExpenseCardEvent.Updated), expenseCardOf(card))
        assertEquals(ExpenseCardEvent.Logged, expenseCardOf(card.copy(params = params - "event"))?.event)
        for (key in params.keys - "event") {
            assertNull(key, expenseCardOf(card.copy(params = params - key)))
        }
        assertNull(expenseCardOf(card.copy(params = params + ("spentOn" to "yesterday"))))
        assertNull(expenseCardOf(card.copy(params = params + ("amount" to "lots"))))
        assertNull(expenseCardOf(card.copy(params = null)))
    }

    @Test
    fun `shows the amount, title, category and day pills and the month line like the mock`() {
        show(LUNCH)
        for (text in listOf("$14.00", "Lunch", "Food", "Today", "This month on food: $326.50", "Expense logged")) {
            compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun `a card from an earlier month says that month`() {
        show(LUNCH.copy(spentOn = LocalDate.of(2026, 9, 28)))
        compose.onNodeWithText("September on food: $326.50", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the updated event reads Expense updated`() {
        show(LUNCH.copy(event = ExpenseCardEvent.Updated))
        compose.onNodeWithText("Expense updated", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `Edit and the card itself call onOpen`() {
        var opened = 0
        show(LUNCH, onOpen = { opened++ })
        compose.onNodeWithText(string(R.string.expenses_card_edit)).performClick()
        compose.onNodeWithText("Lunch", useUnmergedTree = true).performClick()
        assertEquals(2, opened)
    }

    @Test
    fun `a deleted card shows Undo only and ignores taps`() {
        var opened = 0
        var undone = 0
        show(LUNCH, ExpenseCardUi(deleted = true), onOpen = { opened++ }, onUndo = { undone++ })
        compose.onNodeWithText(string(R.string.expenses_deleted), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_card_edit)).assertDoesNotExist()
        compose.onNodeWithText("Lunch", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(0, opened)
        assertEquals(1, undone)
    }

    @Test
    fun `an error shows inline`() {
        show(LUNCH, ExpenseCardUi(error = UserMessage(R.string.expenses_not_found)))
        compose.onNodeWithText(string(R.string.expenses_not_found), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `Undo POSTs restore with the row DELETE returned, not the card's snapshot`() = runTest(dispatcher) {
        val calls = mutableListOf<String>()
        var posted: String? = null
        val http = platformHttp(dispatcher) { request ->
            calls += "${request.method.value} ${request.url.encodedPath}"
            if (request.method == HttpMethod.Delete) {
                respond(DELETED_E1, HttpStatusCode.OK, JSON_HEADERS)
            } else {
                posted = (request.body as TextContent).text
                respond(RESTORED_E1, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = ExpenseCardViewModel(ExpensesApi(http), LUNCH)

        vm.delete()
        advanceUntilIdle()
        assertEquals(ExpenseCardUi(deleted = true), vm.state.value)
        vm.undo()
        advanceUntilIdle()

        assertEquals(ExpenseCardUi(), vm.state.value)
        assertEquals(
            listOf("DELETE /v1/apps/expenses/expenses/e1", "POST /v1/apps/expenses/expenses/e1/restore"),
            calls,
        )
        assertEquals(
            """{"amount":"20","currency":"USD","title":"Lunch","category":"food","spent_on":"2026-10-05","fund":null}""",
            posted,
        )
    }

    @Test
    fun `a double tap on Delete or Undo sends one request`() = runTest(dispatcher) {
        val calls = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            calls += request.method.value
            if (request.method == HttpMethod.Delete) {
                respond(DELETED_E1, HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(RESTORED_E1, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = ExpenseCardViewModel(ExpensesApi(http), LUNCH)

        vm.delete()
        vm.delete()
        advanceUntilIdle()
        vm.undo()
        vm.undo()
        advanceUntilIdle()

        assertEquals(listOf("DELETE", "POST"), calls)
    }

    @Test
    fun `a failed delete shows the plugin's message inline and keeps the actions`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { respond(NOT_FOUND, HttpStatusCode.NotFound, JSON_HEADERS) }
        val vm = ExpenseCardViewModel(ExpensesApi(http), LUNCH)

        vm.delete()
        advanceUntilIdle()

        assertEquals(ExpenseCardUi(error = UserMessage(R.string.expenses_not_found)), vm.state.value)
    }

    @Test
    fun `an Undo past the 30-day window says so inline and the card stays deleted`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Delete) {
                respond(DELETED_E1, HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(NOT_FOUND, HttpStatusCode.NotFound, JSON_HEADERS)
            }
        }
        val vm = ExpenseCardViewModel(ExpensesApi(http), LUNCH)

        vm.delete()
        advanceUntilIdle()
        vm.undo()
        advanceUntilIdle()

        assertEquals(ExpenseCardUi(deleted = true, error = UserMessage(R.string.expenses_not_found)), vm.state.value)
        assertFalse(vm.state.value.pending)
    }

    @Test
    fun `AppEntry ChatCard falls back to DefaultChatCard for params it cannot parse`() {
        val http = platformHttp(dispatcher) { respond("", HttpStatusCode.NoContent) }
        val card = ChatCard(appId = "expenses", title = "Lunch", params = mapOf("expenseId" to "e1"))
        compose.setContent { SuperinTheme { ExpensesAppEntry().ChatCard(card, PlatformContext(http), null) } }
        compose.onNodeWithText("Lunch", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_card_edit)).assertDoesNotExist()
    }

    @Test
    fun `a card carries the category's own name and emoji, and an older card without them still parses`() {
        val base = mapOf(
            "expenseId" to "e1",
            "amount" to "14",
            "currency" to "USD",
            "category" to "c1a2b3c4",
            "spentOn" to "2026-10-05",
            "monthTotal" to "14",
            "event" to "logged",
        )
        val card = ChatCard(
            appId = "expenses",
            title = "Latte",
            params =
            base + mapOf("categoryName" to "Coffee", "categoryEmoji" to "☕"),
        )
        val named = expenseCardOf(card)!!
        assertEquals(
            Triple("c1a2b3c4", "Coffee", "☕"),
            Triple(named.categoryKey, named.categoryName, named.categoryEmoji),
        )
        val blank = expenseCardOf(card.copy(params = base + mapOf("categoryName" to "", "categoryEmoji" to "")))!!
        assertNull(blank.categoryName)
        assertNull(blank.categoryEmoji)
        assertNull(expenseCardOf(card.copy(params = base))!!.categoryName)
    }

    @Test
    fun `a renamed category's card shows its name`() {
        show(LUNCH.copy(categoryName = "Eating out"))
        compose.onNodeWithText("Eating out", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the category pill leads with the category's emoji, and a blank emoji is left out`() {
        var card by mutableStateOf(LUNCH.copy(categoryKey = "c1a2b3c4", categoryName = "Cà phê", categoryEmoji = "☕"))
        compose.setContent { SuperinTheme { ExpensesChatCard(card, ExpenseCardUi(), TODAY, {}, {}, {}) } }
        compose.onNodeWithText("☕ Cà phê", useUnmergedTree = true).assertIsDisplayed()
        // The month line names the category without the emoji.
        compose.onNodeWithText("This month on cà phê: $326.50", useUnmergedTree = true).assertIsDisplayed()

        card = LUNCH.copy(categoryName = "Eating out", categoryEmoji = " ")
        compose.onNodeWithText("Eating out", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a card with a month limit shows the limit line, left or over`() {
        var card by mutableStateOf(LUNCH.copy(monthLimit = "400"))
        compose.setContent { SuperinTheme { ExpensesChatCard(card, ExpenseCardUi(), TODAY, {}, {}, {}) } }
        // The month line stays; the limit line comes under it.
        compose.onNodeWithText("This month on food: $326.50", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("$326.50 / $400.00 · $73.50 left", useUnmergedTree = true).assertIsDisplayed()

        card = LUNCH.copy(monthLimit = "300")
        compose.onNodeWithText("$326.50 / $300.00 · $26.50 over", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a card from before budgets has no limit line`() {
        val params = mapOf(
            "expenseId" to "e1",
            "amount" to "14",
            "currency" to "USD",
            "category" to "food",
            "spentOn" to "2026-10-05",
            "monthTotal" to "326.50",
        )
        val card = ChatCard(appId = "expenses", title = "Lunch", params = params)
        // No key at all (an old card) and "" (no active budget) both mean no limit.
        assertNull(expenseCardOf(card)!!.monthLimit)
        assertNull(expenseCardOf(card.copy(params = params + ("monthLimit" to "")))!!.monthLimit)
        assertEquals("400", expenseCardOf(card.copy(params = params + ("monthLimit" to "400")))!!.monthLimit)

        show(LUNCH)
        compose.onNodeWithText(" / ", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `a budget card parses its params and an expense card is not a budget card`() {
        val params = mapOf(
            "currency" to "VND",
            "totalLimit" to "10500000",
            "totalSpent" to "5800000",
            "dailyLeft" to "390000",
            "fromMonth" to "2026-10",
            "categoryCount" to "8",
            "openBudget" to "VND",
            "event" to "budget_set",
        )
        val card = ChatCard(appId = "expenses", title = "VND", params = params, id = "c1")
        assertEquals(
            BudgetCard(
                currency = "VND",
                totalLimit = "10500000",
                totalSpent = "5800000",
                dailyLeft = "390000",
                fromMonth = YearMonth.of(2026, 10),
                categoryCount = 8,
                cardId = "c1",
            ),
            budgetCardOf(card),
        )
        // A past month's card has no per-day figure.
        assertNull(budgetCardOf(card.copy(params = params + ("dailyLeft" to "")))!!.dailyLeft)
        for (key in params.keys - "dailyLeft" - "openBudget") {
            assertNull(key, budgetCardOf(card.copy(params = params - key)))
        }
        assertNull(budgetCardOf(card.copy(params = params + ("fromMonth" to "October"))))
        assertNull(budgetCardOf(card.copy(params = params + ("categoryCount" to "many"))))
        assertNull(budgetCardOf(card.copy(params = params + ("totalLimit" to "lots"))))

        val expense = ChatCard(
            appId = "expenses",
            title = "Lunch",
            params = mapOf(
                "expenseId" to "e1",
                "amount" to "14",
                "currency" to "USD",
                "category" to "food",
                "spentOn" to "2026-10-05",
                "monthTotal" to "326.50",
                "monthLimit" to "400",
                "event" to "logged",
            ),
        )
        assertNull(budgetCardOf(expense))
    }

    @Test
    fun `the budget card shows the total, the scope and the per-day line, and Open opens the budget`() {
        val budget = BudgetCard(
            currency = "USD",
            totalLimit = "1000",
            totalSpent = "616.50",
            dailyLeft = "14.20",
            fromMonth = YearMonth.of(2026, 10),
            categoryCount = 4,
            cardId = "c1",
        )
        var opened = 0
        compose.setContent { SuperinTheme { BudgetChatCard(budget, TODAY, onOpen = { opened++ }) } }

        val texts = listOf(
            "Budget set",
            "Budget USD",
            "$1,000.00",
            "From October 2026 · 4 categories",
            "Spent $616.50 · $14.20 a day left",
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_card_open_budget)).performClick()
        assertEquals(1, opened)
        // Nothing on this card writes.
        compose.onNodeWithText(string(R.string.expenses_delete)).assertDoesNotExist()
    }

    @Test
    fun `a net-worth card parses its params, and another Expenses card is not one`() {
        val params = mapOf(
            "currency" to "VND",
            "net" to "10000000",
            "assetsTotal" to "12000000",
            "debtsTotal" to "2000000",
            "change" to "1000000",
            "accountName" to "VCB",
            "accountBalance" to "12000000",
            "event" to "balance_set",
        )
        val card = ChatCard(appId = "expenses", title = "VND", params = params, id = "c1")
        assertEquals(
            NetWorthCard(
                currency = "VND",
                net = "10000000",
                assetsTotal = "12000000",
                debtsTotal = "2000000",
                change = "1000000",
                accountName = "VCB",
                accountBalance = "12000000",
                event = NetWorthEvent.BalanceSet,
                cardId = "c1",
            ),
            netWorthCardOf(card),
        )
        // No point a month ago: no change line.
        assertNull(netWorthCardOf(card.copy(params = params + ("change" to "")))!!.change)
        for (key in params.keys - "change") {
            assertNull(key, netWorthCardOf(card.copy(params = params - key)))
        }
        assertNull(netWorthCardOf(card.copy(params = params + ("net" to "lots"))))
        // The plain read names no account.
        val read = netWorthCardOf(
            card.copy(params = params + mapOf("event" to "net_worth", "accountName" to "", "accountBalance" to "")),
        )
        assertEquals(NetWorthEvent.NetWorth to null, read?.event to read?.accountName)
        assertEquals(
            NetWorthEvent.AccountUpdated,
            netWorthCardOf(card.copy(params = params + ("event" to "account_updated")))?.event,
        )
        // An edit's card names its account, as every write's does.
        val unnamed = params + mapOf("event" to "account_updated", "accountName" to "")
        assertNull(netWorthCardOf(card.copy(params = unnamed)))
        // An event this build does not know: the default card, never a crash.
        assertNull(netWorthCardOf(card.copy(params = params + ("event" to "account_archived"))))
        val budget = mapOf(
            "currency" to "VND",
            "totalLimit" to "1",
            "totalSpent" to "0",
            "dailyLeft" to "",
            "fromMonth" to "2026-10",
            "categoryCount" to "1",
            "openBudget" to "VND",
            "event" to "budget_set",
        )
        assertNull(netWorthCardOf(card.copy(params = budget)))
        assertNull(netWorthCardOf(card.copy(params = null)))
    }

    @Test
    fun `the balance card shows the account line and the net, and Open opens Assets`() {
        val card = NetWorthCard("USD", "10000", "12000", "2000", "1000", "VCB", "12000", NetWorthEvent.BalanceSet, "c1")
        var opened = 0
        compose.setContent { SuperinTheme { NetWorthChatCard(card, onOpen = { opened++ }) } }

        val texts = listOf(
            "Balance updated",
            "VCB: $12,000.00",
            "Net worth $10,000.00",
            "Assets $12,000.00 · Debts $2,000.00",
            "+$1,000.00 since last month",
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_card_open_assets)).performClick()
        assertEquals(1, opened)
        // Nothing on this card writes.
        compose.onNodeWithText(string(R.string.expenses_delete)).assertDoesNotExist()
    }

    @Test
    fun `the net-worth card shows the net, the split and the change`() {
        val read = NetWorthCard("USD", "10000", "12000", "2000", "-500", null, null, NetWorthEvent.NetWorth, "c1")
        val first = read.copy(net = "300", assetsTotal = "300", debtsTotal = "0", change = null)
        compose.setContent {
            SuperinTheme {
                Column {
                    NetWorthChatCard(read, onOpen = {})
                    NetWorthChatCard(first, onOpen = {})
                }
            }
        }

        val texts = listOf(
            "$10,000.00",
            "Assets $12,000.00 · Debts $2,000.00",
            "-$500.00 since last month",
            "$300.00",
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        // A first month has no point to compare with.
        compose.onAllNodesWithText("since last month", substring = true, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `a loan card parses its params, and another Expenses card is not one`() {
        val params = mapOf(
            "loanId" to "l1",
            "person" to "Nam",
            "direction" to "lent",
            "amount" to "500000",
            "remaining" to "300000",
            "currency" to "VND",
            "due" to "2026-10-31",
            "event" to "repaid",
        )
        val card = ChatCard(appId = "expenses", title = "Nam", params = params, id = "c1")
        assertEquals(
            LoanCard("l1", "Nam", LENT, "500000", "300000", "VND", LocalDate.of(2026, 10, 31), LoanEvent.Repaid, "c1"),
            loanCardOf(card),
        )
        // No due date: none on the card.
        assertNull(loanCardOf(card.copy(params = params + ("due" to "")))!!.due)
        for (key in params.keys) assertNull(key, loanCardOf(card.copy(params = params - key)))
        assertNull(loanCardOf(card.copy(params = params + ("direction" to "gave"))))
        assertNull(loanCardOf(card.copy(params = params + ("remaining" to "lots"))))
        assertNull(loanCardOf(card.copy(params = params + ("due" to "soon"))))
        assertNull(loanCardOf(card.copy(params = params + ("event" to "balance_set"))))
        assertEquals(LoanEvent.Updated, loanCardOf(card.copy(params = params + ("event" to "loan_updated")))?.event)
        assertNull(loanCardOf(card.copy(params = params + ("event" to "loan_archived"))))
        assertNull(loanCardOf(card.copy(params = null)))
    }

    @Test
    fun `the loan card says who owes whom, what remains of what and when it is due, and Open opens it`() {
        val added = LoanCard("l1", "Nam", LENT, "500", "500", "USD", LocalDate.of(2026, 10, 31), LoanEvent.Added, "c1")
        val partly = LoanCard("l2", "Lan", BORROWED, "1000", "400", "USD", null, LoanEvent.Repaid, "c2")
        val settled = LoanCard("l3", "Mai", LENT, "80", "0", "USD", LocalDate.of(2026, 10, 1), LoanEvent.Repaid, "c3")
        var opened = 0
        compose.setContent {
            SuperinTheme {
                Column {
                    LoanChatCard(added, onOpen = { opened++ })
                    LoanChatCard(partly, onOpen = null)
                    LoanChatCard(settled, onOpen = null)
                }
            }
        }

        val texts = listOf(
            "Loan recorded",
            "Nam owes you",
            "$500.00",
            "Due Oct 31",
            "You owe Lan",
            "$400.00",
            "repaid $600.00 of $1,000.00",
            "Mai paid you back",
            "$80.00",
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("Repayment recorded", useUnmergedTree = true).assertCountEquals(2)
        // A settled loan has no due line.
        compose.onNodeWithText("Due Oct 1", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_card_open_assets)).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `a goal card parses its params, and another Expenses card is not one`() {
        val params = mapOf(
            "goalId" to "g1",
            "name" to "Tết",
            "emoji" to "🧧",
            "progress" to "2000000",
            "target" to "10000000",
            "currency" to "VND",
            "due" to "2027-02-06",
            "event" to "goal_added",
        )
        val card = ChatCard(appId = "expenses", title = "Tết", params = params, id = "c1")
        assertEquals(
            GoalCard(
                "g1",
                "Tết",
                "🧧",
                "2000000",
                "10000000",
                "VND",
                LocalDate.of(2027, 2, 6),
                GoalEvent.Added,
                "c1",
            ),
            goalCardOf(card),
        )
        assertEquals(0.2f, goalCardFill(goalCardOf(card)!!), 0.0001f)
        // No emoji, no due date: none on the card.
        val bare = goalCardOf(card.copy(params = params + ("emoji" to "") + ("due" to "")))!!
        assertNull(bare.emoji)
        assertNull(bare.due)
        for (key in params.keys) assertNull(key, goalCardOf(card.copy(params = params - key)))
        assertNull(goalCardOf(card.copy(params = params + ("target" to "0"))))
        assertNull(goalCardOf(card.copy(params = params + ("progress" to "lots"))))
        assertNull(goalCardOf(card.copy(params = params + ("due" to "soon"))))
        assertNull(goalCardOf(card.copy(params = params + ("event" to "repaid"))))
        assertEquals(GoalEvent.Updated, goalCardOf(card.copy(params = params + ("event" to "goal_updated")))?.event)
        assertNull(goalCardOf(card.copy(params = params + ("event" to "goal_archived"))))
        assertNull(goalCardOf(card.copy(params = null)))
    }

    @Test
    fun `an edit's card says what was changed, on the same card as its sibling event`() {
        val loan = LoanCard("l1", "Nam", LENT, "500", "500", "USD", null, LoanEvent.Updated, "c1")
        val account =
            NetWorthCard("USD", "10000", "12000", "2000", null, "VCB", "12000", NetWorthEvent.AccountUpdated, "c2")
        val goal = GoalCard("g1", "Trip", null, "200", "1000", "USD", null, GoalEvent.Updated, "c3")
        compose.setContent {
            SuperinTheme {
                Column {
                    LoanChatCard(loan, onOpen = null)
                    NetWorthChatCard(account, onOpen = null)
                    GoalChatCard(goal, onOpen = null)
                }
            }
        }

        val texts = listOf(
            string(R.string.expenses_card_loan_updated),
            "Nam owes you",
            string(R.string.expenses_card_account_updated),
            "VCB: $12,000.00",
            string(R.string.expenses_card_goal_updated),
            "🎯 Trip",
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_card_loan_added), useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_card_balance_set), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `an income card parses its seven params, and another Expenses card is not one`() {
        val params = mapOf(
            "incomeId" to "i1",
            "title" to "Lương",
            "amount" to "20000000",
            "currency" to "VND",
            "day" to "2026-10-21",
            "left" to "-250000",
            "event" to "income_logged",
        )
        val card = ChatCard(appId = "expenses", title = "Lương", params = params, id = "c1")
        assertEquals(
            IncomeCard(
                "i1",
                "Lương",
                "20000000",
                "VND",
                LocalDate.of(2026, 10, 21),
                "-250000",
                IncomeEvent.Logged,
                "c1",
            ),
            incomeCardOf(card),
        )
        assertEquals(
            IncomeEvent.Updated,
            incomeCardOf(card.copy(params = params + ("event" to "income_updated")))?.event,
        )
        for (key in params.keys) assertNull(key, incomeCardOf(card.copy(params = params - key)))
        assertNull(incomeCardOf(card.copy(params = params + ("day" to "21/10"))))
        assertNull(incomeCardOf(card.copy(params = params + ("left" to "lots"))))
        assertNull(incomeCardOf(card.copy(params = params + ("event" to "goal_added"))))
        assertNull(incomeCardOf(card.copy(params = null)))
        // No other Expenses card reads it as its own.
        assertNull(expenseCardOf(card))
        assertNull(budgetCardOf(card))
        assertNull(netWorthCardOf(card))
        assertNull(loanCardOf(card))
        assertNull(goalCardOf(card))
    }

    @Test
    fun `the goal card shows the fund, what is saved of what, and Open opens it`() {
        val created = GoalCard("g1", "Laptop", null, "0", "2000", "USD", null, GoalEvent.Created, "c1")
        val added = GoalCard("g2", "Trip", "🏖️", "300", "1200", "USD", null, GoalEvent.Added, "c2")
        var opened = 0
        compose.setContent {
            SuperinTheme {
                Column {
                    GoalChatCard(created, onOpen = { opened++ })
                    GoalChatCard(added, onOpen = null)
                }
            }
        }

        val texts =
            listOf("Fund created", "🎯 Laptop", "$0.00 / $2,000.00", "Fund updated", "🏖️ Trip", "$300.00 / $1,200.00")
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_card_open_funds)).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `the income card shows the title, the plus amount and what is left, and Open opens it`() {
        val logged =
            IncomeCard("i1", "Salary", "3000", "USD", LocalDate.of(2026, 10, 5), "2200", IncomeEvent.Logged, "c1")
        val over = IncomeCard("i2", "Refund", "20", "USD", LocalDate.of(2026, 10, 6), "-150", IncomeEvent.Logged, "c2")
        var opened = 0
        compose.setContent {
            SuperinTheme {
                Column {
                    IncomeChatCard(logged, onOpen = { opened++ })
                    IncomeChatCard(over, onOpen = null)
                }
            }
        }

        compose.onAllNodesWithText(string(R.string.expenses_card_income_logged)).assertCountEquals(2)
        val texts = listOf(
            "Salary",
            "+$3,000.00",
            "Left this month: $2,200.00",
            "Refund",
            "+$20.00",
            "Over by $150.00 this month",
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        // Only the first card has Open.
        compose.onNodeWithText(string(R.string.expenses_card_open_income)).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `the updated income event reads Income updated`() {
        val updated =
            IncomeCard("i1", "Salary", "3200", "USD", LocalDate.of(2026, 10, 5), "2400", IncomeEvent.Updated, "c1")
        compose.setContent { SuperinTheme { IncomeChatCard(updated, onOpen = null) } }
        compose.onNodeWithText("Income updated", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText(string(R.string.expenses_card_income_logged)).assertCountEquals(0)
    }

    private val period = mapOf("periodFrom" to "2026-10-15", "periodTo" to "2026-11-14")
    private val novemberLunch = LUNCH.copy(
        spentOn = LocalDate.of(2026, 11, 14),
        periodFrom = LocalDate.of(2026, 10, 15),
        periodTo = LocalDate.of(2026, 11, 14),
    )

    private fun showOn(card: ExpenseCard, today: LocalDate) =
        compose.setContent { SuperinTheme { ExpensesChatCard(card, ExpenseCardUi(), today, {}, {}, {}) } }

    @Test
    fun `a card's month and whether today is in it come from its period, else from the calendar`() {
        assertEquals(YearMonth.of(2026, 10), cardMonth(period, LocalDate.of(2026, 11, 14)))
        assertEquals(YearMonth.of(2026, 11), cardMonth(emptyMap(), LocalDate.of(2026, 11, 14)))
        val garbled = period + ("periodFrom" to "x")
        assertEquals(YearMonth.of(2026, 11), cardMonth(garbled, LocalDate.of(2026, 11, 14)))
        assertEquals(true, inPeriod(period, LocalDate.of(2026, 11, 14)))
        assertEquals(false, inPeriod(period, LocalDate.of(2026, 11, 15)))
        assertEquals(false, inPeriod(period, LocalDate.of(2026, 10, 14)))
        assertNull(inPeriod(emptyMap(), LocalDate.of(2026, 11, 14)))
        assertNull(inPeriod(period - "periodTo", LocalDate.of(2026, 11, 14)))
    }

    @Test
    fun `an expense card reads its period params, and none on an older card`() {
        val params = mapOf(
            "expenseId" to "e1",
            "amount" to "14",
            "currency" to "USD",
            "category" to "food",
            "spentOn" to "2026-11-14",
            "monthTotal" to "326.50",
        )
        val card = ChatCard(appId = "expenses", title = "Lunch", params = params + period)

        assertEquals(LocalDate.of(2026, 10, 15), expenseCardOf(card)?.periodFrom)
        assertEquals(LocalDate.of(2026, 11, 14), expenseCardOf(card)?.periodTo)
        assertNull(expenseCardOf(card.copy(params = params))?.periodFrom)
    }

    @Test
    fun `an expense in the user's month reads this month while today is in it`() {
        showOn(novemberLunch, LocalDate.of(2026, 11, 10))

        compose.onNodeWithText("This month on food: $326.50", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `an expense in a past user's month reads as its days`() {
        showOn(novemberLunch, LocalDate.of(2026, 11, 20))

        compose.onNodeWithText("Oct 15 – Nov 14 on food: $326.50", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `an expense card without a period keeps the calendar month wording`() {
        showOn(LUNCH.copy(spentOn = LocalDate.of(2026, 9, 20)), TODAY)

        compose.onNodeWithText("September on food: $326.50", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the budget card shows the per-day line only while today is in its period`() {
        val budget = BudgetCard(
            currency = "USD",
            totalLimit = "1000",
            totalSpent = "616.50",
            dailyLeft = "14.20",
            fromMonth = YearMonth.of(2026, 10),
            categoryCount = 4,
            cardId = "c1",
            periodFrom = LocalDate.of(2026, 10, 15),
            periodTo = LocalDate.of(2026, 11, 14),
        )
        var today by mutableStateOf(LocalDate.of(2026, 11, 10))
        compose.setContent { SuperinTheme { BudgetChatCard(budget, today, onOpen = null) } }

        // fromMonth is October, yet 10/11 is in the 15/10 to 14/11 month: the line stays.
        compose.onNodeWithText("Spent $616.50 · $14.20 a day left", useUnmergedTree = true).assertIsDisplayed()
        today = LocalDate.of(2026, 11, 15)
        compose.waitForIdle()
        compose.onNodeWithText("Spent $616.50", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("Spent $616.50 · $14.20 a day left").assertCountEquals(0)
    }

    private fun scopeBudget(periodFrom: String?, periodTo: String?) = BudgetCard(
        currency = "USD",
        totalLimit = "1000",
        totalSpent = "616.50",
        dailyLeft = null,
        fromMonth = YearMonth.of(2026, 10),
        categoryCount = 4,
        cardId = "c1",
        periodFrom = periodFrom?.let(LocalDate::parse),
        periodTo = periodTo?.let(LocalDate::parse),
    )

    @Test
    fun `the budget card's from line names the period's first day when the month starts after the 1st`() {
        val budget = scopeBudget("2026-10-15", "2026-11-14")
        compose.setContent { SuperinTheme { BudgetChatCard(budget, TODAY, onOpen = null) } }

        compose.onNodeWithText("From Oct 15 · 4 categories", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the budget card's from line is the month's name when the period starts on the 1st`() {
        val budget = scopeBudget("2026-10-01", "2026-10-31")
        compose.setContent { SuperinTheme { BudgetChatCard(budget, TODAY, onOpen = null) } }

        compose.onNodeWithText("From October 2026 · 4 categories", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the budget card's from line keeps the calendar name when the period is of another month`() {
        val budget = scopeBudget("2026-11-15", "2026-12-14")
        compose.setContent { SuperinTheme { BudgetChatCard(budget, TODAY, onOpen = null) } }

        compose.onNodeWithText("From October 2026 · 4 categories", useUnmergedTree = true).assertIsDisplayed()
    }
}

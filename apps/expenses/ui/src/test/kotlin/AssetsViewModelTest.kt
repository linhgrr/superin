package com.superin.apps.expenses

import com.superin.apps.expenses.generated.AccountDeleted
import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AssetsOut
import com.superin.apps.expenses.generated.BalanceIn
import com.superin.apps.expenses.generated.LoanDeleted
import com.superin.apps.expenses.generated.LoanIn
import com.superin.apps.expenses.generated.RepayIn
import com.superin.apps.expenses.generated.Repayment
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.ScreenState
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

private val VCB_ID = "a".repeat(24)
private const val ASSETS = "/v1/apps/expenses/assets"
private const val ACCOUNTS = "/v1/apps/expenses/accounts"
private val NAM_ID = "b".repeat(24)
private const val LOANS = "/v1/apps/expenses/loans"

// A loan as the server answers it: 500,000 lent to Nam, 200,000 repaid.
private val LOAN =
    """{"id":"$NAM_ID","person":"Nam","direction":"lent","amount":"500000","currency":"VND","date":"2026-10-01",""" +
        """"due":"2026-10-08","note":null,"repayments":[{"amount":"200000","date":"2026-10-03"}],""" +
        """"remaining":"300000","settled":false}"""

// What DELETE /loans/{id} answers.
private val LOAN_DELETED = """{"id":"$NAM_ID","loan":$LOAN,"created_at":"2026-10-01T08:00:00Z"}"""

private fun account(currency: String) =
    """{"id":"$VCB_ID","name":"VCB","emoji":null,"kind":"asset","type":"bank","currency":"$currency",""" +
        """"balance":"12000","balance_date":"2026-10-01"}"""

// The twelve month-ends, 2025-11 to 2026-10; only October has a point.
private val MONTHS = (0L..11L).joinToString(",") { i ->
    val m = YearMonth.of(2025, 11).plusMonths(i)
    """{"month":"$m","net":${if (i == 11L) "\"12000\"" else "null"}}"""
}

/** One currency's view, in the currency asked for (USD when none is), holding [loans] (JSON objects, comma-joined). */
private fun assets(currency: String, loans: String = "") =
    """{"currencies":["USD","VND"],"currency":"$currency","net":"12000","assets_total":"12000","debts_total":"0",""" +
        """"change_vs_last_month":null,"months":[$MONTHS],"accounts":[${account(currency)}],"loans":[$loans],""" +
        """"people":[]}"""

// The same loan once its last 300,000 was repaid.
private val LOAN_SETTLED =
    LOAN.replace(""""remaining":"300000","settled":false""", """"remaining":"0","settled":true""")

// What DELETE answers: the account and its whole history, oldest first.
private val DELETED =
    """{"id":"$VCB_ID","account":${account("USD")},"created_at":"2026-09-01T08:00:00Z",""" +
        """"snapshots":[{"date":"2026-09-01","balance":"10000"},{"date":"2026-10-01","balance":"12000"}]}"""

@OptIn(ExperimentalCoroutinesApi::class)
class AssetsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = { LocalDate.of(2026, 10, 5) }

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    private fun data(vm: AssetsViewModel): ScreenState.Data<AssetsOut> {
        val state = vm.state.value
        check(state is ScreenState.Data) { "expected Data, was $state" }
        return state
    }

    /** Answers every GET in the currency it asks for and every write with [writeAnswer]; logs each request as
     *  "METHOD path?query body". */
    private class Server(val writeAnswer: String = account("USD"), val loans: String = LOAN) {
        val log = mutableListOf<String>()
        val gets get() = log.filter { it.startsWith("GET") }
        val writes get() = log.filterNot { it.startsWith("GET") }
    }

    private fun vmOver(server: Server): AssetsViewModel {
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            val query = request.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
            server.log += "${request.method.value} ${request.url.encodedPath}$query $body".trim()
            val loans = request.url.encodedPath.startsWith(LOANS)
            val answer = when (request.method) {
                HttpMethod.Get -> assets(request.url.parameters["currency"] ?: "USD", server.loans)
                HttpMethod.Delete -> if (loans) LOAN_DELETED else DELETED
                else -> if (loans) LOAN else server.writeAnswer // restore, like every other write, answers the row
            }
            respond(answer, HttpStatusCode.OK, JSON_HEADERS)
        }
        return AssetsViewModel(ExpensesApi(http), clock)
    }

    @Test
    fun `the first open asks for the Spending view's currency and sends the device's day`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)

        vm.open("VND")
        idle()
        vm.open("USD")
        idle()

        assertEquals(listOf("GET $ASSETS?currency=VND&today=2026-10-05"), server.log)
        assertEquals("VND", data(vm).value.currency)
        assertEquals(12, data(vm).value.months.size)
    }

    @Test
    fun `a chosen currency is asked for on every reload`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open(null)
        idle()

        vm.selectCurrency("VND")
        idle()
        vm.refresh()
        idle()

        assertEquals(
            listOf(
                "GET $ASSETS?today=2026-10-05",
                "GET $ASSETS?currency=VND&today=2026-10-05",
                "GET $ASSETS?currency=VND&today=2026-10-05",
            ),
            server.log,
        )
        assertEquals("VND", data(vm).value.currency)
    }

    @Test
    fun `creating an account posts it, then shows its currency`() = runTest(dispatcher) {
        val server = Server(writeAnswer = account("EUR"))
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var created = false

        vm.createAccount(AccountIn("Cash", null, "asset", "cash", "EUR", "20", "2026-10-05")) { created = true }
        idle()

        assertEquals(
            listOf(
                "GET $ASSETS?currency=USD&today=2026-10-05",
                """POST $ACCOUNTS {"name":"Cash","emoji":null,"kind":"asset","type":"cash","currency":"EUR",""" +
                    """"balance":"20","as_of":"2026-10-05"}""",
                "GET $ASSETS?currency=EUR&today=2026-10-05",
            ),
            server.log,
        )
        assertTrue(created)
        assertEquals("EUR", data(vm).value.currency)
    }

    @Test
    fun `saving sends only what changed, be it the details, the balance, or both`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        val edit = AccountEdit("VCB Gold", null, "asset", "bank")
        val balance = BalanceIn("13000", "2026-10-05")
        val details = """PUT $ACCOUNTS/$VCB_ID {"name":"VCB Gold","emoji":null,"kind":"asset","type":"bank"}"""
        val newBalance = """PUT $ACCOUNTS/$VCB_ID/balance {"balance":"13000","as_of":"2026-10-05"}"""

        vm.saveAccount(VCB_ID, edit, null)
        idle()
        assertEquals(listOf(details), server.writes)

        vm.saveAccount(VCB_ID, null, balance)
        idle()
        assertEquals(listOf(details, newBalance), server.writes)

        vm.saveAccount(VCB_ID, edit, balance)
        idle()
        assertEquals(listOf(details, newBalance, details, newBalance), server.writes)
        assertEquals(4, server.gets.size) // the first load, then one reload per save
    }

    @Test
    fun `a save with nothing changed sends nothing and still succeeds`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var done = false

        vm.saveAccount(VCB_ID, null, null) { done = true }
        idle()

        assertTrue(done)
        assertEquals(listOf("GET $ASSETS?currency=USD&today=2026-10-05"), server.log)
    }

    @Test
    fun `deleting hands back what DELETE returned, and restoring sends exactly that`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var got: AccountDeleted? = null

        vm.deleteAccount(VCB_ID) { got = it }
        idle()
        assertEquals(listOf("2026-09-01", "2026-10-01"), got?.snapshots?.map { it.date })

        vm.restoreAccount(got!!)
        idle()
        assertEquals(listOf("DELETE $ACCOUNTS/$VCB_ID", "POST $ACCOUNTS/$VCB_ID/restore $DELETED"), server.writes)
        assertEquals(3, server.gets.size)
    }

    @Test
    fun `a failed save keeps the view and carries the plugin message, and runs no callback`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(assets("USD"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"expenses_future_date","params":{},"request_id":"r"}}""",
                    HttpStatusCode.UnprocessableEntity,
                    JSON_HEADERS,
                )
            }
        }
        val vm = AssetsViewModel(ExpensesApi(http), clock)
        vm.open("USD")
        idle()
        var done = false

        vm.saveAccount(VCB_ID, null, BalanceIn("1", "2026-10-09")) { done = true }
        idle()

        val state = data(vm)
        assertEquals(listOf(VCB_ID), state.value.accounts.map { it.id })
        assertEquals(UserMessage(R.string.expenses_future_date), state.error)
        assertFalse(done)
    }

    @Test
    fun `a save whose balance fails after its details went through reports them and reloads the row`() =
        runTest(dispatcher) {
            val writes = mutableListOf<String>()
            var gets = 0
            val http = platformHttp(dispatcher) { request ->
                when {
                    request.method == HttpMethod.Get -> {
                        gets++
                        // Once the details PUT went through, the server holds the new name.
                        val page = assets("USD")
                        val stored = if ("details" in writes) page.replace("\"VCB\"", "\"VCB Gold\"") else page
                        respond(stored, HttpStatusCode.OK, JSON_HEADERS)
                    }
                    request.url.encodedPath.endsWith("/balance") -> {
                        writes += "balance"
                        respond(
                            """{"error":{"code":"expenses_future_date","params":{},"request_id":"r"}}""",
                            HttpStatusCode.UnprocessableEntity,
                            JSON_HEADERS,
                        )
                    }
                    else -> {
                        writes += "details"
                        respond(account("USD"), HttpStatusCode.OK, JSON_HEADERS)
                    }
                }
            }
            val vm = AssetsViewModel(ExpensesApi(http), clock)
            vm.open("USD")
            idle()
            val events = mutableListOf<String>()

            vm.saveAccount(
                VCB_ID,
                AccountEdit("VCB Gold", null, "asset", "bank"),
                BalanceIn("1", "2026-10-09"),
                onDetailsSaved = { events += "details saved" },
                onSuccess = { events += "done" },
            )
            idle()

            assertEquals(listOf("details", "balance"), writes)
            assertEquals(listOf("details saved"), events)
            // The row shows the stored details, and the failure stands for the sheet to show.
            assertEquals(2, gets)
            assertEquals(listOf("VCB Gold"), data(vm).value.accounts.map { it.name })
            assertEquals(UserMessage(R.string.expenses_future_date), data(vm).error)
        }

    @Test
    fun `a first load that fails is Error, and open retries it`() = runTest(dispatcher) {
        var fail = true
        val http = platformHttp(dispatcher) {
            if (fail) {
                respond(
                    """{"error":{"code":"internal_error","params":{}}}""",
                    HttpStatusCode.InternalServerError,
                    JSON_HEADERS,
                )
            } else {
                respond(assets("USD"), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = AssetsViewModel(ExpensesApi(http), clock)

        vm.open(null)
        idle()
        assertTrue(vm.state.value is ScreenState.Error)

        fail = false
        vm.open(null)
        idle()
        assertEquals("USD", data(vm).value.currency)
    }

    @Test
    fun `creating a loan posts it whole, then shows its currency`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var created = false

        vm.createLoan(LoanIn("Nam", "lent", "500000", "VND", "2026-10-05", null, null, emptyList())) { created = true }
        idle()

        assertEquals(
            listOf(
                "GET $ASSETS?currency=USD&today=2026-10-05",
                """POST $LOANS {"person":"Nam","direction":"lent","amount":"500000","currency":"VND",""" +
                    """"date":"2026-10-05","due":null,"note":null,"repayments":[]}""",
                "GET $ASSETS?currency=VND&today=2026-10-05",
            ),
            server.log,
        )
        assertTrue(created)
        assertEquals("VND", data(vm).value.currency)
    }

    @Test
    fun `saving a loan puts it whole, repayments included, and the view follows its currency`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        val loan = LoanIn(
            "Nam",
            "lent",
            "500000",
            "VND",
            "2026-10-01",
            "2026-10-08",
            "rent",
            listOf(Repayment("200000", "2026-10-03")),
        )

        vm.saveLoan(NAM_ID, loan)
        idle()

        assertEquals(
            listOf(
                """PUT $LOANS/$NAM_ID {"person":"Nam","direction":"lent","amount":"500000","currency":"VND",""" +
                    """"date":"2026-10-01","due":"2026-10-08","note":"rent",""" +
                    """"repayments":[{"amount":"200000","date":"2026-10-03"}]}""",
            ),
            server.writes,
        )
        assertEquals("VND", data(vm).value.currency)
    }

    @Test
    fun `repaying posts the amount and the day, then reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var done = false

        vm.repayLoan(NAM_ID, RepayIn("300000", "2026-10-05")) { done = true }
        idle()

        assertEquals(listOf("""POST $LOANS/$NAM_ID/repay {"amount":"300000","date":"2026-10-05"}"""), server.writes)
        assertTrue(done)
        assertEquals(2, server.gets.size)
    }

    @Test
    fun `a second Repaid tap while the write or its reload is pending sends nothing`() = runTest(dispatcher) {
        val writes = mutableListOf<String>()
        var gets = 0
        // The reload after the write is held open, as a slow network would.
        val reloadGate = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                if (++gets > 1) reloadGate.await()
                respond(assets("USD", LOAN), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                writes += request.url.encodedPath
                respond(LOAN, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = AssetsViewModel(ExpensesApi(http), clock)
        vm.open("USD")
        idle()
        val repay = RepayIn("300000", "2026-10-05")

        vm.repayLoan(NAM_ID, repay)
        vm.repayLoan(NAM_ID, repay)
        // The write has gone and the reload is in flight: the row still shows Repaid.
        dispatcher.scheduler.runCurrent()
        vm.repayLoan(NAM_ID, repay)
        reloadGate.complete(Unit)
        idle()

        assertEquals(1, writes.size)
    }

    @Test
    fun `a Repaid for a loan that is already settled sends nothing`() = runTest(dispatcher) {
        val server = Server(loans = LOAN_SETTLED)
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var done = false

        // A row still leaving the list holds the Repaid of its old remainder; the view has moved on.
        vm.repayLoan(NAM_ID, RepayIn("300000", "2026-10-05")) { done = true }
        // A loan the view never held is no better.
        vm.repayLoan("c".repeat(24), RepayIn("300000", "2026-10-05"))
        // Nor is a remainder that is no longer the loan's.
        vm.repayLoan(NAM_ID, RepayIn("100000", "2026-10-05"))
        idle()

        assertEquals(emptyList<String>(), server.writes)
        assertFalse(done)
        assertEquals(1, server.gets.size)
    }

    @Test
    fun `a Repaid compares the remainder as a number`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()

        vm.repayLoan(NAM_ID, RepayIn("300000.00", "2026-10-05"))
        idle()

        assertEquals(1, server.writes.size)
    }

    @Test
    fun `a repayment over what remains carries the plugin message and runs no callback`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(assets("USD", LOAN), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"expenses_repay_over","params":{},"request_id":"r"}}""",
                    HttpStatusCode.UnprocessableEntity,
                    JSON_HEADERS,
                )
            }
        }
        val vm = AssetsViewModel(ExpensesApi(http), clock)
        vm.open("USD")
        idle()
        var done = false

        // The view's remainder, which the server (the loan changed elsewhere) still refuses.
        vm.repayLoan(NAM_ID, RepayIn("300000", "2026-10-05")) { done = true }
        idle()

        assertEquals(UserMessage(R.string.expenses_repay_over), data(vm).error)
        assertFalse(done)
    }

    @Test
    fun `deleting a loan hands back what DELETE returned, and restoring sends exactly that`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var got: LoanDeleted? = null

        vm.deleteLoan(NAM_ID) { got = it }
        idle()
        assertEquals(listOf("2026-10-03"), got?.loan?.repayments?.map { it.date })

        vm.restoreLoan(got!!)
        idle()
        assertEquals(listOf("DELETE $LOANS/$NAM_ID", "POST $LOANS/$NAM_ID/restore $LOAN_DELETED"), server.writes)
        assertEquals(3, server.gets.size)
    }

    @Test
    fun `the three loan errors each carry their own message`() {
        assertEquals(UserMessage(R.string.expenses_repay_over), EXPENSES_MESSAGES["expenses_repay_over"])
        assertEquals(UserMessage(R.string.expenses_repay_before_loan), EXPENSES_MESSAGES["expenses_repay_before_loan"])
        assertEquals(UserMessage(R.string.expenses_repayments_full), EXPENSES_MESSAGES["expenses_repayments_full"])
    }
}

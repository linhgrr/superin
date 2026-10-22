package com.superin.apps.expenses

import com.superin.apps.expenses.generated.Contribution
import com.superin.apps.expenses.generated.GoalDeleted
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalsOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.ScreenState
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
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

private val TET_ID = "c".repeat(24)
private const val GOALS = "/v1/apps/expenses/goals"

// A fund as the server answers it: 1,000,000 of 10,000,000 put in for Tết, due 6 February.
private val GOAL =
    """{"id":"$TET_ID","name":"Tết","emoji":"🧧","currency":"VND","target":"10000000","due":"2027-02-06",""" +
        """"account_id":null,"account_name":null,""" +
        """"contributions":[{"amount":"1000000","date":"2026-10-03","note":null}],""" +
        """"progress":"1000000","ratio":"0.1000","reached":false,""" +
        """"pace":{"per_month":"1800000","months_left":5},"overdue_months":null,"spent":"0"}"""

// What GET /goals answers.
private val PAGE = """{"goals":[$GOAL],"accounts":[]}"""

// What DELETE /goals/{id} answers.
private val GOAL_DELETED = """{"id":"$TET_ID","goal":$GOAL,"created_at":"2026-10-01T08:00:00Z"}"""

// The fund as the sheet saves it: two contributions, the second a withdrawal.
private val TET_IN = GoalIn(
    "Tết",
    "🧧",
    "VND",
    "10000000",
    "2027-02-06",
    null,
    listOf(Contribution("1000000", "2026-10-03", null), Contribution("-200000", "2026-10-05", null)),
)
private val TET_JSON =
    """{"name":"Tết","emoji":"🧧","currency":"VND","target":"10000000","due":"2027-02-06","account_id":null,""" +
        """"contributions":[{"amount":"1000000","date":"2026-10-03","note":null},""" +
        """{"amount":"-200000","date":"2026-10-05","note":null}]}"""

@OptIn(ExperimentalCoroutinesApi::class)
class FundsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = { LocalDate.of(2026, 10, 5) }

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    private fun data(vm: FundsViewModel): ScreenState.Data<GoalsOut> {
        val state = vm.state.value
        check(state is ScreenState.Data) { "expected Data, was $state" }
        return state
    }

    /** Answers every GET with PAGE, DELETE with GOAL_DELETED and every other write with GOAL; logs each request as
     *  "METHOD path?query body". */
    private class Server {
        val log = mutableListOf<String>()
        val gets get() = log.filter { it.startsWith("GET") }
        val writes get() = log.filterNot { it.startsWith("GET") }
    }

    private fun vmOver(server: Server): FundsViewModel {
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            val query = request.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
            server.log += "${request.method.value} ${request.url.encodedPath}$query $body".trim()
            val answer = when (request.method) {
                HttpMethod.Get -> PAGE
                HttpMethod.Delete -> GOAL_DELETED
                else -> GOAL
            }
            respond(answer, HttpStatusCode.OK, JSON_HEADERS)
        }
        return FundsViewModel(ExpensesApi(http), clock)
    }

    @Test
    fun `the first open loads the funds with the device's day`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)

        vm.open()
        idle()

        assertEquals(listOf("GET $GOALS?today=2026-10-05"), server.log)
        val goal = data(vm).value.goals.single()
        assertEquals(listOf("Tết", "1000000", "1800000"), listOf(goal.name, goal.progress, goal.pace?.perMonth))
        assertEquals(5, goal.pace?.monthsLeft)
    }

    @Test
    fun `a return to Funds reloads quietly over the list, once while a load is in flight`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open()
        idle()

        vm.open()
        // Quiet: the list stands, without the refresh indicator.
        assertFalse(data(vm).refreshing)
        vm.open()
        idle()

        assertEquals(2, server.gets.size)
        assertEquals(TET_ID, data(vm).value.goals.single().id)
    }

    @Test
    fun `creating a fund posts it whole, then reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open()
        idle()
        var created = false

        vm.createGoal(TET_IN) { created = true }
        idle()

        assertEquals(listOf("POST $GOALS $TET_JSON"), server.writes)
        assertEquals(2, server.gets.size)
        assertTrue(created)
    }

    @Test
    fun `saving a fund puts it whole, contributions included, then reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open()
        idle()
        var saved = false

        vm.saveGoal(TET_ID, TET_IN) { saved = true }
        idle()

        assertEquals(listOf("PUT $GOALS/$TET_ID $TET_JSON"), server.writes)
        assertEquals(2, server.gets.size)
        assertTrue(saved)
    }

    @Test
    fun `a second Save while the first is pending sends nothing`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open()
        idle()

        vm.saveGoal(TET_ID, TET_IN)
        vm.saveGoal(TET_ID, TET_IN)
        idle()

        assertEquals(1, server.writes.size)
    }

    @Test
    fun `deleting a fund hands back what DELETE returned, and restoring sends exactly that`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open()
        idle()
        var got: GoalDeleted? = null

        vm.deleteGoal(TET_ID) { got = it }
        idle()
        assertEquals(listOf("2026-10-03"), got?.goal?.contributions?.map { it.date })

        vm.restoreGoal(got!!)
        idle()
        assertEquals(listOf("DELETE $GOALS/$TET_ID", "POST $GOALS/$TET_ID/restore $GOAL_DELETED"), server.writes)
        assertEquals(3, server.gets.size)
    }

    @Test
    fun `a failed save keeps the list and carries the plugin message, and runs no callback`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(PAGE, HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"expenses_goal_overdrawn","params":{},"request_id":"r"}}""",
                    HttpStatusCode.UnprocessableEntity,
                    JSON_HEADERS,
                )
            }
        }
        val vm = FundsViewModel(ExpensesApi(http), clock)
        vm.open()
        idle()
        var done = false

        vm.saveGoal(TET_ID, TET_IN) { done = true }
        idle()

        assertEquals(UserMessage(R.string.expenses_goal_overdrawn), data(vm).error)
        assertEquals(TET_ID, data(vm).value.goals.single().id)
        assertFalse(done)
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
                respond(PAGE, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = FundsViewModel(ExpensesApi(http), clock)

        vm.open()
        idle()
        assertTrue(vm.state.value is ScreenState.Error)

        fail = false
        vm.open()
        idle()
        assertEquals(1, data(vm).value.goals.size)
    }

    @Test
    fun `the six fund errors each carry their own message`() {
        val codes = mapOf(
            "expenses_goal_limit" to R.string.expenses_goal_limit,
            "expenses_contributions_full" to R.string.expenses_contributions_full,
            "expenses_goal_overdrawn" to R.string.expenses_goal_overdrawn,
            "expenses_goal_account" to R.string.expenses_goal_account,
            "expenses_goal_linked" to R.string.expenses_goal_linked,
            "expenses_goal_currency" to R.string.expenses_goal_currency,
        )
        codes.forEach { (code, res) -> assertEquals(code, UserMessage(res), EXPENSES_MESSAGES[code]) }
    }
}

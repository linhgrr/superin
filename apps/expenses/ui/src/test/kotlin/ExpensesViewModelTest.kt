package com.superin.apps.expenses

import com.superin.apps.expenses.generated.BudgetIn
import com.superin.apps.expenses.generated.CategoryDeleted
import com.superin.apps.expenses.generated.CategoryIn
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.ExpenseUpdate
import com.superin.apps.expenses.generated.FundOption
import com.superin.apps.expenses.generated.IncomeIn
import com.superin.apps.expenses.generated.IncomeOut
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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

private fun row(
    id: String,
    amount: String,
    currency: String = "USD",
    day: String = "2026-10-05",
    category: String = "food",
) = """{"id":"$id","amount":"$amount","currency":"$currency","title":"T$id","category":"$category",""" +
    """"spent_on":"$day","created_at":"2026-10-05T00:00:00Z"}"""

private const val CATEGORIES_JSON =
    """[{"key":"food","name":null,"emoji":null,"is_default":true},""" +
        """{"key":"c1a2b3c4","name":"Coffee","emoji":"☕","is_default":false},""" +
        """{"key":"other","name":null,"emoji":null,"is_default":true}]"""

private fun month(
    items: List<String>,
    totals: String = "[]",
    previous: String = "[]",
    custom: Boolean = true,
    budgets: String = "[]",
    tail: String = "",
) = """{"items":[${items.joinToString(",")}],"totals":$totals,"previous_totals":$previous,""" +
    """"categories":$CATEGORIES_JSON,"custom_categories":$custom,"budgets":$budgets$tail}"""

/** A budget with food limited to [limit] and [spent] spent; an inactive one carries only `suggested`. */
private fun budget(currency: String, active: Boolean = false, limit: String = "3000000", spent: String = "0") =
    if (active) {
        """{"currency":"$currency","active":true,"from_month":"2026-10","total_limit":"$limit",""" +
            """"total_spent":"$spent","remaining":"$limit","rows":[{"category":"food","limit":"$limit",""" +
            """"spent":"$spent"}]}"""
    } else {
        """{"currency":"$currency","active":false,"total_limit":"0","total_spent":"$spent","remaining":"0",""" +
            """"rows":[],"suggested":{"food":"$spent"}}"""
    }

private fun income(id: String, amount: String, currency: String = "VND", day: String = "2026-10-05") =
    """{"id":"$id","amount":"$amount","currency":"$currency","title":"Salary","received_on":"$day"}"""

private fun figuresOf(currency: String, income: String, left: String = income) =
    """{"currency":"$currency","income":"$income","spent":"0","into_funds":"0","left":"$left","fund_spent":"0"}"""

/** What this server adds to an income-only VND month. */
private val INCOME_TAIL = ""","incomes":[${income("i1", "20000000")}],"figures":[${figuresOf("VND", "20000000")}]"""

private val INCOME_ONLY_MONTH = month(emptyList(), budgets = "[${budget("VND")}]", tail = INCOME_TAIL)

private const val INCOME_IN = """{"amount":"20000000","currency":"VND","title":"Salary","received_on":"2026-10-05"}"""

/** What this server adds to a month: its key, its days with the month starting on the 15th, and the current key. */
private fun period(month: String, current: String): String {
    val from = YearMonth.parse(month).atDay(15)
    return ""","month":"$month","from_day":"$from","to_day":"${from.plusMonths(1).minusDays(1)}",""" +
        """"start_day":15,"current_month":"$current""""
}

private fun total(currency: String, amount: String) =
    """{"currency":"$currency","total":"$amount","by_category":[{"category":"food","total":"$amount"}]}"""

private const val EXPENSES = "/v1/apps/expenses/expenses"

private val GONE_ID = "b".repeat(24)

// Answers both DELETE (CategoryDeleted) and restore (CategoryOut): the client ignores unknown keys.
private val CATEGORY_WRITE =
    """{"id":"${"a".repeat(24)}","position":1,"key":"c1a2b3c4","name":"Coffee","emoji":"☕","is_default":false,""" +
        """"category":{"key":"c1a2b3c4","name":"Coffee","emoji":"☕","is_default":false},""" +
        """"moved_expense_ids":["$GONE_ID"],"moved_limits":[]}"""

@OptIn(ExperimentalCoroutinesApi::class)
class ExpensesViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val oct = YearMonth.of(2026, 10)
    private val clock = { LocalDate.of(2026, 10, 5) }

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    private fun data(vm: ExpensesViewModel): ScreenState.Data<ExpensesContent> {
        val state = vm.state.value
        check(state is ScreenState.Data) { "expected Data, was $state" }
        return state
    }

    private fun content(vm: ExpensesViewModel) = data(vm).value

    /**
     * Answers GET ?month=YYYY-MM from [months] (an unknown month is empty) and records every request. A GET without a
     * month answers [current]'s, as the server answers the user's current month.
     */
    private class Server(val months: Map<String, String> = emptyMap(), var current: String = "2026-10") {
        val log = mutableListOf<String>()
        val gets get() = log.filter { it.startsWith("GET") }
    }

    private fun vmOver(
        server: Server,
        writeAnswer: String = row("x", "1"),
        today: () -> LocalDate = clock,
    ): ExpensesViewModel {
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            val query = request.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
            server.log += "${request.method.value} ${request.url.encodedPath}$query $body".trim()
            val answer = if (request.method == HttpMethod.Get) {
                server.months[request.url.parameters["month"] ?: server.current] ?: month(emptyList())
            } else {
                writeAnswer
            }
            respond(answer, HttpStatusCode.OK, JSON_HEADERS)
        }
        return ExpensesViewModel(ExpensesApi(http), today)
    }

    @Test
    fun `an older server's month, which names none, is the injected clock's`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)

        vm.refresh()
        idle()

        assertEquals("GET $EXPENSES?today=2026-10-05", server.gets.single())
        assertEquals(oct, content(vm).month)
        assertEquals(oct, content(vm).currentMonth)
        assertEquals(1, content(vm).startDay)
        assertNull(content(vm).fromDay)
        assertFalse(content(vm).canGoNext)
    }

    @Test
    fun `the first load sends no month, and the server's month and current month seed the state`() =
        runTest(dispatcher) {
            val server = Server(mapOf("2026-10" to month(emptyList(), tail = period("2026-10", "2026-10"))))
            val vm = vmOver(server)

            vm.refresh()
            idle()

            assertEquals("GET $EXPENSES?today=2026-10-05", server.gets.single())
            assertEquals(oct, content(vm).month)
            assertEquals(oct, content(vm).currentMonth)
            assertEquals(15, content(vm).startDay)
            assertEquals(LocalDate.of(2026, 10, 15), content(vm).fromDay)
            assertEquals(LocalDate.of(2026, 11, 14), content(vm).toDay)
        }

    @Test
    fun `a pay month that started last calendar month is the current one`() = runTest(dispatcher) {
        // October 5th with the month starting on the 15th: the current month is September's (Sep 15 - Oct 14).
        val server = Server(
            mapOf("2026-09" to month(emptyList(), tail = period("2026-09", "2026-09"))),
            current = "2026-09",
        )
        val vm = vmOver(server)

        vm.refresh()
        idle()

        assertEquals(YearMonth.of(2026, 9), content(vm).month)
        assertTrue(content(vm).isCurrentMonth)
        assertFalse(content(vm).canGoNext)
    }

    @Test
    fun `nextMonth from the current month asks for nothing`() = runTest(dispatcher) {
        val server = Server(mapOf("2026-10" to month(emptyList(), tail = period("2026-10", "2026-10"))))
        val vm = vmOver(server)
        vm.refresh()
        idle()

        vm.nextMonth()
        idle()

        assertEquals(1, server.gets.size)
        assertEquals(oct, content(vm).month)
    }

    @Test
    fun `nextMonth asks for nothing while the shown month is the current one, even when it lags the calendar`() =
        runTest(dispatcher) {
            // Start day 15 on 2026-11-10: the user's current month is still 2026-10.
            val server = Server(mapOf("2026-10" to month(emptyList(), tail = period("2026-10", "2026-10"))))
            val vm = vmOver(server, today = { LocalDate.of(2026, 11, 10) })
            vm.refresh()
            idle()

            vm.nextMonth()
            idle()

            assertEquals(1, server.gets.size)
            assertEquals(oct, content(vm).month)
        }

    @Test
    fun `previousMonth steps the key back from the server's month`() = runTest(dispatcher) {
        val server = Server(
            mapOf(
                "2026-10" to month(emptyList(), tail = period("2026-10", "2026-10")),
                "2026-09" to month(emptyList(), tail = period("2026-09", "2026-10")),
            ),
        )
        val vm = vmOver(server)
        vm.refresh()
        idle()

        vm.previousMonth()
        idle()

        assertEquals("GET $EXPENSES?month=2026-09&today=2026-10-05", server.gets.last())
        assertEquals(YearMonth.of(2026, 9), content(vm).month)
        assertEquals(LocalDate.of(2026, 9, 15), content(vm).fromDay)
        assertTrue(content(vm).canGoNext)
    }

    @Test
    fun `showMonth asks for a month up to today's calendar one, and the answer clamps it to the current month`() =
        runTest(dispatcher) {
            val server = Server(
                mapOf(
                    "2026-10" to month(emptyList(), tail = period("2026-10", "2026-09")),
                    "2026-09" to month(emptyList(), tail = period("2026-09", "2026-09")),
                ),
                current = "2026-09",
            )
            val vm = vmOver(server)
            vm.refresh()
            idle()

            // A card dated October 5th names 2026-10, which has not begun for a month starting on the 15th. November
            // is past even today's calendar month, so it is never asked for.
            vm.showMonth(YearMonth.of(2026, 11))
            idle()

            assertEquals(
                listOf(
                    "GET $EXPENSES?today=2026-10-05",
                    "GET $EXPENSES?month=2026-10&today=2026-10-05",
                    "GET $EXPENSES?month=2026-09&today=2026-10-05",
                ),
                server.gets,
            )
            assertEquals(YearMonth.of(2026, 9), content(vm).month)
        }

    @Test
    fun `a card's month that began after the screen loaded is shown, not clamped to the stale current month`() =
        runTest(dispatcher) {
            // Loaded on October 14th, the last day of Sep 15 - Oct 14; the card comes on the 16th, in Oct 15 - Nov 14.
            var now = LocalDate.of(2026, 10, 14)
            val server = Server(
                mapOf(
                    "2026-09" to month(emptyList(), tail = period("2026-09", "2026-09")),
                    "2026-10" to month(emptyList(), tail = period("2026-10", "2026-10")),
                ),
                current = "2026-09",
            )
            val vm = vmOver(server, today = { now })
            vm.refresh()
            idle()
            now = LocalDate.of(2026, 10, 16)

            vm.showMonth(oct)
            idle()

            assertEquals("GET $EXPENSES?month=2026-10&today=2026-10-16", server.gets.last())
            assertEquals(oct, content(vm).month)
            assertEquals(oct, content(vm).currentMonth)
        }

    @Test
    fun `a card's month asked before any load is loaded as given, then clamped to the server's current month`() =
        runTest(dispatcher) {
            val server = Server(
                mapOf(
                    "2026-10" to month(emptyList(), tail = period("2026-10", "2026-09")),
                    "2026-09" to month(emptyList(), tail = period("2026-09", "2026-09")),
                ),
                current = "2026-09",
            )
            val vm = vmOver(server)

            vm.showMonth(oct)
            idle()

            assertEquals(
                listOf("GET $EXPENSES?month=2026-10&today=2026-10-05", "GET $EXPENSES?month=2026-09&today=2026-10-05"),
                server.gets,
            )
            assertEquals(YearMonth.of(2026, 9), content(vm).month)
        }

    // Final review I1: a card's key is a snapshot of the start day then in force; its day says which month holds it now.

    /** A month with its own days, for a start day other than the 15th [period] draws. */
    private fun days(key: String, from: String, to: String, current: String, start: Int) = month(
        emptyList(),
        tail = ""","month":"$key","from_day":"$from","to_day":"$to","start_day":$start,"current_month":"$current"""",
    )

    private val nov16 = { LocalDate.of(2026, 11, 16) }
    private val nov10 = LocalDate.of(2026, 11, 10)

    @Test
    fun `a card's day before the answer's first day re-asks the month before, and lands there`() = runTest(dispatcher) {
        // An older card (no periodFrom) for 10/11 names 2026-11; under day 15 that is 15/11 - 14/12.
        val server = Server(
            mapOf(
                "2026-11" to month(emptyList(), tail = period("2026-11", "2026-11")),
                "2026-10" to month(listOf(row("e1", "5", day = "2026-11-10")), tail = period("2026-10", "2026-11")),
            ),
            current = "2026-11",
        )
        val vm = vmOver(server, today = nov16)

        vm.showMonth(YearMonth.of(2026, 11), anchor = nov10)
        idle()

        assertEquals(
            listOf("GET $EXPENSES?month=2026-11&today=2026-11-16", "GET $EXPENSES?month=2026-10&today=2026-11-16"),
            server.gets,
        )
        assertEquals(oct, content(vm).month)
        assertEquals("e1", content(vm).items.single().id)
    }

    @Test
    fun `a card's day after the answer's last day re-asks the month after, up to the current one`() =
        runTest(dispatcher) {
            // Minted under day 15 (periodFrom 15/10), read under day 1: 2026-10 is 1/10 - 31/10, and 10/11 is November's.
            val server = Server(
                mapOf(
                    "2026-10" to days("2026-10", "2026-10-01", "2026-10-31", "2026-11", 1),
                    "2026-11" to days("2026-11", "2026-11-01", "2026-11-30", "2026-11", 1),
                ),
                current = "2026-11",
            )
            val vm = vmOver(server, today = nov16)

            vm.showMonth(oct, anchor = nov10)
            idle()

            assertEquals(
                listOf("GET $EXPENSES?month=2026-10&today=2026-11-16", "GET $EXPENSES?month=2026-11&today=2026-11-16"),
                server.gets,
            )
            assertEquals(YearMonth.of(2026, 11), content(vm).month)
        }

    @Test
    fun `a card's day after the current month's last day re-asks nothing`() = runTest(dispatcher) {
        // Not a real card (no expense is in the future), but the step must never pass the current month.
        val server = Server(
            mapOf("2026-11" to days("2026-11", "2026-11-01", "2026-11-30", "2026-11", 1)),
            current = "2026-11",
        )
        val vm = vmOver(server, today = nov16)

        vm.showMonth(YearMonth.of(2026, 11), anchor = LocalDate.of(2026, 12, 2))
        idle()

        assertEquals(1, server.gets.size)
        assertEquals(YearMonth.of(2026, 11), content(vm).month)
    }

    @Test
    fun `a card's day inside the answer's days asks once`() = runTest(dispatcher) {
        val server =
            Server(mapOf("2026-10" to month(emptyList(), tail = period("2026-10", "2026-11"))), current = "2026-11")
        val vm = vmOver(server, today = nov16)

        vm.showMonth(oct, anchor = nov10)
        idle()

        assertEquals(listOf("GET $EXPENSES?month=2026-10&today=2026-11-16"), server.gets)
        assertEquals(oct, content(vm).month)
    }

    @Test
    fun `an older server's answer has no days, so a card's day is not checked and the month is asked once`() =
        runTest(dispatcher) {
            val server = Server(mapOf("2026-11" to month(emptyList())), current = "2026-11")
            val vm = vmOver(server, today = nov16)

            vm.showMonth(YearMonth.of(2026, 11), anchor = LocalDate.of(2026, 10, 3))
            idle()

            assertEquals(1, server.gets.size)
            assertEquals(YearMonth.of(2026, 11), content(vm).month)
        }

    @Test
    fun `a card for the month on screen whose day is outside it still re-asks`() = runTest(dispatcher) {
        val server = Server(
            mapOf(
                "2026-11" to month(emptyList(), tail = period("2026-11", "2026-11")),
                "2026-10" to month(emptyList(), tail = period("2026-10", "2026-11")),
            ),
            current = "2026-11",
        )
        val vm = vmOver(server, today = nov16)
        vm.refresh()
        idle()

        vm.showMonth(YearMonth.of(2026, 11), anchor = nov10)
        idle()

        assertEquals(oct, content(vm).month)
        // Then a plain step does not carry the card's day along.
        vm.nextMonth()
        idle()
        assertEquals(YearMonth.of(2026, 11), content(vm).month)
    }

    @Test
    fun `a card for the month on screen whose day is inside it asks for nothing`() = runTest(dispatcher) {
        val server =
            Server(mapOf("2026-11" to month(emptyList(), tail = period("2026-11", "2026-11"))), current = "2026-11")
        val vm = vmOver(server, today = nov16)
        vm.refresh()
        idle()

        vm.showMonth(YearMonth.of(2026, 11), anchor = LocalDate.of(2026, 11, 15))
        idle()

        assertEquals(1, server.gets.size)
    }

    @Test
    fun `a card's key past the current month and a day outside the answer still makes two GETs at most`() =
        runTest(dispatcher) {
            // Day 15 on 16/10: 2026-11 has not begun; its answer is 15/11 - 14/12, and 20/10 is before it.
            val server = Server(
                mapOf(
                    "2026-11" to month(emptyList(), tail = period("2026-11", "2026-10")),
                    "2026-10" to month(emptyList(), tail = period("2026-10", "2026-10")),
                ),
                current = "2026-10",
            )
            val vm = vmOver(server, today = { LocalDate.of(2026, 10, 20) })

            vm.showMonth(YearMonth.of(2026, 11), anchor = LocalDate.of(2026, 10, 20))
            idle()

            assertEquals(2, server.gets.size)
            assertEquals(oct, content(vm).month)
        }

    @Test
    fun `the selected currency defaults to the one with the most expenses`() = runTest(dispatcher) {
        val server = Server(
            mapOf(
                "2026-10" to month(
                    listOf(row("1", "50000", "VND"), row("2", "20000", "VND"), row("3", "5")),
                    totals = "[${total("USD", "5")},${total("VND", "70000")}]",
                    budgets = "[${budget("USD", spent = "5")},${budget("VND", spent = "70000")}]",
                ),
            ),
        )
        val vm = vmOver(server)

        vm.refresh()
        idle()

        assertEquals("VND", content(vm).selectedCurrency)
        assertEquals(listOf("USD", "VND"), content(vm).currencies)
        assertEquals("70000", content(vm).selectedTotal?.total)
    }

    @Test
    fun `a chosen currency survives a reload when the month still has it, and falls back when it does not`() =
        runTest(dispatcher) {
            val both = month(
                listOf(row("1", "50000", "VND"), row("2", "20000", "VND"), row("3", "5")),
                totals = "[${total("USD", "5")},${total("VND", "70000")}]",
                budgets = "[${budget("USD", spent = "5")},${budget("VND", spent = "70000")}]",
            )
            val vndOnly = month(
                listOf(row("4", "10", "VND", "2026-09-01")),
                totals = "[${total("VND", "10")}]",
                budgets = "[${budget("VND", spent = "10")}]",
            )
            val vm = vmOver(Server(mapOf("2026-10" to both, "2026-09" to vndOnly)))
            vm.refresh()
            idle()

            vm.selectCurrency("USD")
            vm.refresh()
            idle()
            assertEquals("USD", content(vm).selectedCurrency)

            vm.previousMonth()
            idle()
            assertEquals("VND", content(vm).selectedCurrency)
        }

    @Test
    fun `an empty month has no selected currency`() = runTest(dispatcher) {
        val vm = vmOver(Server())

        vm.refresh()
        idle()

        assertNull(content(vm).selectedCurrency)
        assertNull(content(vm).selectedTotal)
    }

    @Test
    fun `previousMonth then nextMonth navigates, and nextMonth never passes the current month`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.refresh()
        idle()

        vm.previousMonth()
        idle()
        vm.nextMonth()
        idle()
        vm.nextMonth()
        idle()

        assertEquals(
            listOf(
                "GET $EXPENSES?today=2026-10-05",
                "GET $EXPENSES?month=2026-09&today=2026-10-05",
                "GET $EXPENSES?month=2026-10&today=2026-10-05",
            ),
            server.gets,
        )
    }

    @Test
    fun `showMonth clamps a future month to the current one`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.refresh()
        idle()

        vm.showMonth(YearMonth.of(2027, 1))
        idle()

        assertEquals(oct, content(vm).month)
        assertEquals(1, server.gets.size)
    }

    @Test
    fun `create posts and then reloads the month, so totals are the server's`() = runTest(dispatcher) {
        val reloaded = month(listOf(row("1", "14.00")), totals = "[${total("USD", "14.00")}]")
        val server = Server(mapOf("2026-10" to reloaded))
        val vm = vmOver(server, writeAnswer = row("1", "14.00"))
        var done = 0

        vm.create(ExpenseIn("14.00", "USD", "Lunch", "food", "2026-10-05", fund = null)) { done++ }
        idle()

        val post = server.log.single { it.startsWith("POST") }
        assertTrue(post, post.contains(""""amount":"14.00""""))
        assertTrue(server.log.last().startsWith("GET"))
        assertEquals("14.00", content(vm).selectedTotal?.total)
        assertEquals(1, done)
    }

    @Test
    fun `delete then restore puts the same row back under its id`() = runTest(dispatcher) {
        val bills = row("id1", "14.00", category = "bills")
        // What the server answers for DELETE: the row as last edited, which is not what `expense` holds.
        val edited = row("id1", "20.00", category = "bills")
        var deleted = false
        val log = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            log += "${request.method.value} ${request.url.encodedPath} $body".trim()
            when {
                request.method == HttpMethod.Delete -> deleted = true
                request.method == HttpMethod.Post -> deleted = false
            }
            val answer = when (request.method) {
                HttpMethod.Get -> month(if (deleted) emptyList() else listOf(bills))
                HttpMethod.Delete -> edited
                else -> bills
            }
            respond(answer, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()
        val expense = content(vm).items.single()

        var removed: ExpenseOut? = null
        vm.delete(expense) { removed = it }
        idle()
        assertTrue(content(vm).items.isEmpty())
        vm.restore(removed!!)
        idle()

        assertTrue(log.any { it.startsWith("DELETE $EXPENSES/id1") })
        val restore = log.single { it.contains("/id1/restore") }
        assertTrue(restore, restore.startsWith("POST"))
        listOf(
            "amount\":\"20.00",
            "currency\":\"USD",
            "title\":\"Tid1",
            "category\":\"bills",
            "spent_on\":\"2026-10-05",
        )
            .forEach { assertTrue("$it in $restore", restore.contains(it)) }
        assertEquals(listOf("id1"), content(vm).items.map { it.id })
    }

    @Test
    fun `a failed month switch leaves the month matching what is on screen`() = runTest(dispatcher) {
        val gets = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            val m = request.url.parameters["month"] ?: "2026-10"
            gets += m
            if (m == "2026-10") {
                respond(month(listOf(row("1", "1"))), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"internal_error","params":{}}}""",
                    HttpStatusCode.InternalServerError,
                    JSON_HEADERS,
                )
            }
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()

        vm.previousMonth()
        idle()
        assertEquals(oct, content(vm).month)
        vm.previousMonth()
        idle()

        assertEquals(listOf("2026-10", "2026-09", "2026-09"), gets)
    }

    @Test
    fun `a mutation is never cancelled by a month switch, and the newest month wins`() = runTest(dispatcher) {
        val held = CompletableDeferred<Unit>()
        var posts = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                posts++
                held.await()
                respond(row("1", "1"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                val m = request.url.parameters["month"]
                respond(month(listOf(row("in-$m", "1", day = "$m-01"))), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()
        var done = 0

        vm.create(ExpenseIn("1", "USD", "T", "food", "2026-10-05", fund = null)) { done++ }
        dispatcher.scheduler.runCurrent()
        vm.showMonth(YearMonth.of(2026, 9))
        idle()
        held.complete(Unit)
        idle()

        assertEquals(1, done)
        assertEquals(1, posts)
        assertEquals(YearMonth.of(2026, 9), content(vm).month)
        assertEquals(listOf("in-2026-09"), content(vm).items.map { it.id })
    }

    @Test
    fun `a second write while one is in flight is ignored, so a double tap records one expense`() =
        runTest(dispatcher) {
            val held = CompletableDeferred<Unit>()
            var posts = 0
            val http = platformHttp(dispatcher) { request ->
                if (request.method == HttpMethod.Post) {
                    posts++
                    held.await()
                    respond(row("1", "14.00"), HttpStatusCode.OK, JSON_HEADERS)
                } else {
                    respond(month(emptyList()), HttpStatusCode.OK, JSON_HEADERS)
                }
            }
            val vm = ExpensesViewModel(ExpensesApi(http), clock)
            vm.refresh()
            idle()
            val lunch = ExpenseIn("14.00", "USD", "Lunch", "food", "2026-10-05", fund = null)
            var done = 0

            vm.create(lunch) { done++ }
            dispatcher.scheduler.runCurrent()
            vm.create(lunch) { done++ }
            idle()
            held.complete(Unit)
            idle()

            assertEquals(1, posts)
            assertEquals(1, done)
            // Released once it lands: the next write goes through.
            vm.create(lunch) { done++ }
            idle()
            assertEquals(2, posts)
        }

    @Test
    fun `a failed mutation keeps the list and carries the plugin message`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(month(listOf(row("1", "14.00"))), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"expenses_not_found","params":{},"request_id":"r"}}""",
                    HttpStatusCode.NotFound,
                    JSON_HEADERS,
                )
            }
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()
        var done = false

        vm.update("1", ExpenseUpdate(fund = null, title = "New")) { done = true }
        idle()

        val state = data(vm)
        assertEquals(listOf("1"), state.value.items.map { it.id })
        assertEquals(UserMessage(R.string.expenses_not_found), state.error)
        assertFalse(done)
    }

    @Test
    fun `a first load that fails is Error, and refreshIfUnloaded retries it`() = runTest(dispatcher) {
        var fail = true
        val http = platformHttp(dispatcher) {
            if (fail) {
                respond(
                    """{"error":{"code":"internal_error","params":{}}}""",
                    HttpStatusCode.InternalServerError,
                    JSON_HEADERS,
                )
            } else {
                respond(month(listOf(row("1", "1"))), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)

        vm.refresh()
        idle()
        assertTrue(vm.state.value is ScreenState.Error)

        fail = false
        vm.refreshIfUnloaded()
        idle()
        assertEquals(listOf("1"), content(vm).items.map { it.id })
    }

    @Test
    fun `a month switch that lands after a newer one is dropped`() = runTest(dispatcher) {
        val held = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) { request ->
            val m = request.url.parameters["month"]
            if (m == "2026-09") held.await()
            respond(month(listOf(row("in-$m", "1", day = "$m-01"))), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()

        vm.showMonth(YearMonth.of(2026, 9))
        dispatcher.scheduler.runCurrent()
        vm.showMonth(YearMonth.of(2026, 8))
        idle()
        held.complete(Unit)
        idle()

        assertEquals(YearMonth.of(2026, 8), content(vm).month)
        assertEquals(listOf("in-2026-08"), content(vm).items.map { it.id })
    }

    @Test
    fun `the month carries the user's categories and whether new ones are allowed`() = runTest(dispatcher) {
        val vm = vmOver(Server(mapOf("2026-10" to month(emptyList(), custom = false))))
        vm.refresh()
        idle()
        assertEquals(listOf("food", "c1a2b3c4", "other"), content(vm).categories.map { it.key })
        assertFalse(content(vm).customCategories)
    }

    @Test
    fun `deleting a category hands back what DELETE returned, and restoring sends exactly that`() =
        runTest(dispatcher) {
            val server = Server()
            val vm = vmOver(server, writeAnswer = CATEGORY_WRITE)
            vm.refresh()
            idle()
            var got: CategoryDeleted? = null
            vm.deleteCategory("c1a2b3c4") { got = it }
            idle()
            assertEquals(listOf(GONE_ID), got?.movedExpenseIds)
            vm.restoreCategory(got!!)
            idle()
            val restore = server.log.single { it.startsWith("POST /v1/apps/expenses/categories/c1a2b3c4/restore") }
            assertTrue(restore.contains("\"moved_expense_ids\":[\"$GONE_ID\"]"))
            assertEquals(3, server.gets.size) // the first load, then one reload per write
        }

    @Test
    fun `creating a category hands the new row to onCreated, then the month reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server, writeAnswer = """{"key":"c9","name":"Pets","emoji":"🐶","is_default":false}""")
        vm.refresh()
        idle()
        var created: CategoryOut? = null
        vm.createCategory(CategoryIn(name = "Pets", emoji = "🐶")) { created = it }
        idle()
        assertEquals("c9", created?.key)
        assertTrue(
            server.log.any {
                it.startsWith("POST /v1/apps/expenses/categories ") &&
                    it.contains("\"name\":\"Pets\"")
            },
        )
        assertEquals(2, server.gets.size)
    }

    @Test
    fun `editing sends both fields, nulls included, so a reset reaches the server`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server, writeAnswer = """{"key":"food","name":null,"emoji":null,"is_default":true}""")
        vm.refresh()
        idle()
        vm.updateCategory("food", CategoryIn(name = null, emoji = null))
        idle()
        assertTrue(server.log.contains("PUT /v1/apps/expenses/categories/food {\"name\":null,\"emoji\":null}"))
    }

    @Test
    fun `the month read sends the device's day and carries the budgets`() = runTest(dispatcher) {
        val server = Server(
            mapOf("2026-10" to month(emptyList(), budgets = "[${budget("VND", active = true, spent = "500000")}]")),
        )
        val vm = vmOver(server)

        vm.refresh()
        idle()

        assertEquals("GET $EXPENSES?today=2026-10-05", server.gets.single())
        assertEquals("VND", content(vm).budgets.single().currency)
        assertEquals("VND", content(vm).selectedCurrency)
        assertEquals("3000000", content(vm).selectedBudget?.totalLimit)
    }

    @Test
    fun `the start day is read, and a new one PUT with the device's day`() = runTest(dispatcher) {
        val log = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            log += "${request.method.value} ${request.url.encodedPath}?${request.url.encodedQuery} $body".trim()
            val answer = if (request.method == HttpMethod.Get) {
                """{"start_day":1}"""
            } else {
                """{"start_day":15,"previous_start_day":1,"current_month":"2026-09","from_day":"2026-09-15",""" +
                    """"to_day":"2026-10-14","budgets_from":[{"currency":"VND","from_day":"2026-10-15"}]}"""
            }
            respond(answer, HttpStatusCode.OK, JSON_HEADERS)
        }
        val api = ExpensesApi(http)

        val read = api.settings()
        val change = api.putSettings(15, LocalDate.of(2026, 10, 5))

        assertEquals(1, read.startDay)
        assertEquals(
            listOf(
                "GET /v1/apps/expenses/settings?",
                """PUT /v1/apps/expenses/settings?today=2026-10-05 {"start_day":15}""",
            ),
            log,
        )
        assertEquals("2026-09", change.currentMonth)
        assertEquals("2026-10-15", change.budgetsFrom.single().fromDay)
    }

    @Test
    fun `setStartDay PUTs the day, hands back the change, and reloads the current month the server names`() =
        runTest(dispatcher) {
            val change = """{"start_day":15,"previous_start_day":1,"current_month":"2026-09",""" +
                """"from_day":"2026-09-15","to_day":"2026-10-14","budgets_from":[]}"""
            val server = Server(mapOf("2026-09" to month(emptyList(), tail = period("2026-09", "2026-09"))))
            val vm = vmOver(server, writeAnswer = change)
            vm.refresh()
            idle()
            var got: Int? = null

            vm.setStartDay(15) { got = it.previousStartDay }
            // October 5th with the month now starting on the 15th: the server's current month is September's.
            server.current = "2026-09"
            idle()

            // No month on the reload: 2026-10 names other days now, and the server picks the current one.
            assertEquals(
                listOf(
                    "GET $EXPENSES?today=2026-10-05",
                    """PUT /v1/apps/expenses/settings?today=2026-10-05 {"start_day":15}""",
                    "GET $EXPENSES?today=2026-10-05",
                ),
                server.log,
            )
            assertEquals(1, got)
            assertEquals(YearMonth.of(2026, 9), content(vm).month)
            assertEquals(15, content(vm).startDay)
        }

    @Test
    fun `a failed start-day PUT never calls onDone and carries the error`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(month(emptyList()), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"expenses_bad_day","params":{},"request_id":"r"}}""",
                    HttpStatusCode.UnprocessableEntity,
                    JSON_HEADERS,
                )
            }
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()
        var done = false

        vm.setStartDay(15) { done = true }
        idle()

        assertFalse(done)
        assertEquals(UserMessage(R.string.expenses_bad_day), data(vm).error)
    }

    @Test
    fun `a start day saved while another write is in flight waits for it, and a double tap PUTs once`() =
        runTest(dispatcher) {
            val held = CompletableDeferred<Unit>()
            val log = mutableListOf<String>()
            val change = """{"start_day":15,"previous_start_day":1,"current_month":"2026-10",""" +
                """"from_day":null,"to_day":null,"budgets_from":[]}"""
            val http = platformHttp(dispatcher) { request ->
                log += request.method.value
                when (request.method) {
                    HttpMethod.Post -> {
                        held.await()
                        respond(row("1", "14.00"), HttpStatusCode.OK, JSON_HEADERS)
                    }
                    HttpMethod.Put -> respond(change, HttpStatusCode.OK, JSON_HEADERS)
                    else -> respond(month(emptyList()), HttpStatusCode.OK, JSON_HEADERS)
                }
            }
            val vm = ExpensesViewModel(ExpensesApi(http), clock)
            vm.refresh()
            idle()
            var done = 0

            vm.create(ExpenseIn("14.00", "USD", "Lunch", "food", "2026-10-05", fund = null))
            dispatcher.scheduler.runCurrent()
            vm.setStartDay(15) { done++ }
            vm.setStartDay(15) { done++ }
            idle()
            // Not dropped: it waits behind the expense.
            assertEquals(listOf("GET", "POST"), log)

            held.complete(Unit)
            idle()

            assertEquals(1, log.count { it == "PUT" })
            assertTrue(log.indexOf("PUT") > log.indexOf("POST"))
            assertEquals(1, done)
        }

    @Test
    fun `startDaySaving covers the wait for an in-flight write and the PUT, and ends with the answer`() =
        runTest(dispatcher) {
            val held = CompletableDeferred<Unit>()
            val change = """{"start_day":15,"previous_start_day":1,"current_month":"2026-10",""" +
                """"from_day":null,"to_day":null,"budgets_from":[]}"""
            val http = platformHttp(dispatcher) { request ->
                when (request.method) {
                    HttpMethod.Post -> {
                        held.await()
                        respond(row("1", "14.00"), HttpStatusCode.OK, JSON_HEADERS)
                    }
                    HttpMethod.Put -> respond(change, HttpStatusCode.OK, JSON_HEADERS)
                    else -> respond(month(emptyList()), HttpStatusCode.OK, JSON_HEADERS)
                }
            }
            val vm = ExpensesViewModel(ExpensesApi(http), clock)
            vm.refresh()
            idle()
            assertFalse(vm.startDaySaving.value)

            vm.create(ExpenseIn("14.00", "USD", "Lunch", "food", "2026-10-05", fund = null))
            dispatcher.scheduler.runCurrent()
            vm.setStartDay(15)
            dispatcher.scheduler.runCurrent()
            // Waiting behind the expense already counts as saving.
            assertTrue(vm.startDaySaving.value)

            held.complete(Unit)
            idle()
            assertFalse(vm.startDaySaving.value)
        }

    @Test
    fun `startDaySaving ends when the PUT fails`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when (request.method) {
                HttpMethod.Put -> respond("""{"detail":"bad"}""", HttpStatusCode.UnprocessableEntity, JSON_HEADERS)
                else -> respond(month(emptyList()), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()

        vm.setStartDay(15)
        idle()

        assertFalse(vm.startDaySaving.value)
    }

    @Test
    fun `saving a budget PUTs every limit for the viewed month, then the month reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server, writeAnswer = budget("VND", active = true))
        vm.refresh()
        idle()
        vm.previousMonth()
        idle()
        val getsBefore = server.gets.size
        var saved = false

        vm.saveBudget("VND", mapOf("food" to "3000000", "other" to "0"), YearMonth.of(2026, 9)) { saved = true }
        idle()

        assertEquals(
            listOf(
                "PUT /v1/apps/expenses/budgets/VND?month=2026-09 " +
                    """{"limits":{"food":"3000000","other":"0"}}""",
            ),
            server.log.filter { it.startsWith("PUT") },
        )
        assertTrue(saved)
        assertEquals(getsBefore + 1, server.gets.size)
        assertEquals("GET $EXPENSES?month=2026-09&today=2026-10-05", server.log.last())
    }

    @Test
    fun `turning a budget off hands back what DELETE returned, and saving that puts it back`() = runTest(dispatcher) {
        val removedJson = """{"limits":{"food":"3000000"}}"""
        val log = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            log += "${request.method.value} ${request.url.encodedPath}?${request.url.encodedQuery} $body".trim()
            val answer = when (request.method) {
                HttpMethod.Get -> month(emptyList())
                HttpMethod.Delete -> removedJson
                else -> budget("VND", active = true)
            }
            respond(answer, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()

        var removed: BudgetIn? = null
        val month = content(vm).month
        vm.turnOffBudget("VND", month) { removed = it }
        idle()
        assertEquals(mapOf("food" to "3000000"), removed?.limits)
        vm.saveBudget("VND", removed!!.limits, month)
        idle()

        assertEquals(
            listOf(
                "DELETE /v1/apps/expenses/budgets/VND?month=2026-10",
                "PUT /v1/apps/expenses/budgets/VND?month=2026-10 $removedJson",
            ),
            log.filter { it.startsWith("DELETE") || it.startsWith("PUT") },
        )
    }

    @Test
    fun `undo saves to the month the budget was turned off in`() = runTest(dispatcher) {
        val removedJson = """{"limits":{"food":"3000000"}}"""
        val log = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            log += "${request.method.value} ${request.url.encodedPath}?${request.url.encodedQuery} $body".trim()
            val answer = when (request.method) {
                HttpMethod.Get -> month(emptyList())
                HttpMethod.Delete -> removedJson
                else -> budget("VND", active = true)
            }
            respond(answer, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()

        var removed: BudgetIn? = null
        // One month for both: the one the user turned the budget off in.
        val turnedOffIn = content(vm).month
        vm.turnOffBudget("VND", turnedOffIn) { removed = it }
        idle()
        // The user steps back a month before tapping Undo; September's own budget must not change.
        vm.previousMonth()
        idle()
        assertEquals(YearMonth.of(2026, 9), content(vm).month)
        vm.saveBudget("VND", removed!!.limits, turnedOffIn)
        idle()

        assertEquals(
            listOf(
                "DELETE /v1/apps/expenses/budgets/VND?month=2026-10",
                "PUT /v1/apps/expenses/budgets/VND?month=2026-10 $removedJson",
            ),
            log.filter { it.startsWith("DELETE") || it.startsWith("PUT") },
        )
    }

    @Test
    fun `currencies come from the budgets, so a currency spent only last month still has a chip`() =
        runTest(dispatcher) {
            val vm = vmOver(
                Server(
                    mapOf(
                        "2026-10" to month(
                            listOf(row("1", "5")),
                            totals = "[${total("USD", "5")}]",
                            budgets = "[${budget("USD", spent = "5")},${budget("VND", spent = "70000")}]",
                        ),
                    ),
                ),
            )

            vm.refresh()
            idle()

            assertEquals(listOf("USD", "VND"), content(vm).currencies)
            assertEquals("USD", content(vm).selectedCurrency)
        }

    @Test
    fun `the month carries the user's funds, none from an older server`() = runTest(dispatcher) {
        val funds = """[{"id":"g1","name":"Tết","emoji":"🧧","currency":"VND"}]"""
        val withFunds = month(emptyList()).dropLast(1) + ""","funds":$funds}"""
        val vm = vmOver(Server(mapOf("2026-10" to withFunds)))
        vm.refresh()
        idle()
        assertEquals(listOf(FundOption("g1", "Tết", "🧧", "VND")), content(vm).funds)

        // A server from before plan 2 sends no `funds`.
        val older = vmOver(Server())
        older.refresh()
        idle()
        assertTrue(content(older).funds.isEmpty())
    }

    @Test
    fun `a return to Spending reloads quietly, and nothing before the first load`() = runTest(dispatcher) {
        val held = CompletableDeferred<Unit>()
        var gets = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                gets++
                // Only the reload open() starts is held, so it is genuinely in flight when the second open() comes.
                if (gets == 2) held.await()
            }
            respond(month(emptyList()), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        // Before the first load, which the Route starts, open() asks for nothing.
        vm.open()
        idle()
        assertEquals(0, gets)
        vm.refresh()
        idle()

        vm.open()
        dispatcher.scheduler.runCurrent()
        // Quiet: the month stands, without the refresh indicator, while the reload is held in flight.
        assertFalse(data(vm).refreshing)
        assertEquals(2, gets)
        // A second open while that load runs is dropped: it would otherwise cancel it and ask again.
        vm.open()
        dispatcher.scheduler.runCurrent()
        assertEquals(2, gets)
        held.complete(Unit)
        idle()

        assertEquals(2, gets)
    }

    @Test
    fun `an edit always sends fund, null included`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.refresh()
        idle()
        val lunch = ExpenseDraft("14", "USD", "Lunch", "food", LocalDate.of(2026, 10, 5))

        vm.update("e1", lunch.toUpdate())
        idle()
        vm.update("e1", lunch.copy(fund = "g1").toUpdate())
        idle()

        // An omitted fund is kept by the server (spec §1.2): only a sent null clears it.
        val patches = server.log.filter { it.startsWith("PATCH") }
        assertTrue(patches[0], patches[0].contains(""""fund":null"""))
        assertTrue(patches[1], patches[1].contains(""""fund":"g1""""))
    }

    @Test
    fun `a restore sends the deleted row's fund back`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.refresh()
        idle()
        val tet = ExpenseOut(
            "e9",
            "1500000",
            "VND",
            "Đồ Tết",
            "shopping",
            "2026-10-05",
            "2026-10-05T00:00:00Z",
            fund = "g1",
            fundName = "Tết",
        )

        vm.restore(tet)
        idle()

        val restore = server.log.single { it.startsWith("POST $EXPENSES/e9/restore") }
        assertTrue(restore, restore.contains(""""fund":"g1""""))
        assertFalse(restore, restore.contains("fund_name"))
    }

    @Test
    fun `a fund that cannot pay for the expense carries its own message`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(month(listOf(row("1", "14.00"))), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"expenses_bad_fund","params":{},"request_id":"r"}}""",
                    HttpStatusCode.UnprocessableEntity,
                    JSON_HEADERS,
                )
            }
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()

        vm.update("1", ExpenseUpdate(fund = "g1"))
        idle()

        assertEquals(UserMessage(R.string.expenses_bad_fund), data(vm).error)
    }

    @Test
    fun `the month carries incomes and figures, none from an older server`() = runTest(dispatcher) {
        val vm = vmOver(Server(mapOf("2026-10" to INCOME_ONLY_MONTH)))
        vm.refresh()
        idle()
        assertEquals(listOf("i1"), content(vm).incomes.map { it.id })
        assertEquals("20000000", content(vm).figures?.single()?.left)

        // A server from before Phase 4 sends neither: no incomes, and figures stay null (no month card).
        val older = vmOver(Server(mapOf("2026-10" to month(emptyList(), budgets = "[${budget("VND")}]"))))
        older.refresh()
        idle()
        assertEquals(emptyList<IncomeOut>(), content(older).incomes)
        assertNull(content(older).figures)
    }

    @Test
    fun `an income-only month selects its currency`() = runTest(dispatcher) {
        val vm = vmOver(Server(mapOf("2026-10" to INCOME_ONLY_MONTH)))
        vm.refresh()
        idle()
        assertEquals("VND", content(vm).selectedCurrency)
        assertEquals(listOf("VND"), content(vm).currencies)
    }

    @Test
    fun `an income-only month selects its income's currency over a fund's`() = runTest(dispatcher) {
        val budgets = "[${budget("USD")},${budget("VND")}]"
        val vm = vmOver(Server(mapOf("2026-10" to month(emptyList(), budgets = budgets, tail = INCOME_TAIL))))
        vm.refresh()
        idle()
        assertEquals("VND", content(vm).selectedCurrency)
    }

    @Test
    fun `creating an income POSTs it, then the month reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server, writeAnswer = income("i1", "20000000"))
        vm.refresh()
        idle()
        var done = false

        vm.createIncome(IncomeIn("20000000", "VND", "Salary", "2026-10-05")) { done = true }
        idle()

        assertTrue(done)
        assertTrue(server.log.contains("POST /v1/apps/expenses/incomes $INCOME_IN"))
        assertEquals(2, server.gets.size)
    }

    @Test
    fun `saving an income PUTs the whole income, then the month reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server, writeAnswer = income("i1", "20000000"))
        vm.refresh()
        idle()

        vm.saveIncome("i1", IncomeIn("20000000", "VND", "Salary", "2026-10-05"))
        idle()

        assertTrue(server.log.contains("PUT /v1/apps/expenses/incomes/i1 $INCOME_IN"))
        assertEquals(2, server.gets.size)
    }

    @Test
    fun `deleting an income hands back what DELETE returned, and restoring sends exactly that`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server, writeAnswer = income("i1", "20000000"))
        vm.refresh()
        idle()
        var got: IncomeOut? = null

        vm.deleteIncome("i1") { got = it }
        idle()
        assertEquals("i1", got?.id)
        vm.restoreIncome(got!!)
        idle()

        assertTrue(server.log.contains("DELETE /v1/apps/expenses/incomes/i1"))
        assertTrue(server.log.contains("POST /v1/apps/expenses/incomes/i1/restore $INCOME_IN"))
        assertEquals(3, server.gets.size)
    }
}

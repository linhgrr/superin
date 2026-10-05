package com.superin.apps.journal

import com.superin.apps.journal.generated.EntryIn
import com.superin.apps.journal.generated.EntryOut
import com.superin.apps.journal.generated.EntryUpdate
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

private fun row(id: String, day: String = "2026-10-05", mood: String = "good", text: String = "T$id") =
    """{"id":"$id","text":"$text","mood":"$mood","day":"$day",""" +
        """"created_at":"${day}T09:00:00Z","updated_at":"${day}T09:00:00Z"}"""

private fun month(vararg items: String) = """{"items":[${items.joinToString(",")}]}"""

private const val ENTRIES = "/v1/apps/journal/entries"
private const val NOT_FOUND = """{"error":{"code":"journal_not_found","params":{},"request_id":"r"}}"""
private const val INTERNAL = """{"error":{"code":"internal_error","params":{}}}"""

private val RUN = EntryIn(text = "Ran 5k", mood = EntryIn.Mood.great, day = "2026-10-05")

@OptIn(ExperimentalCoroutinesApi::class)
class JournalViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val oct = YearMonth.of(2026, 10)
    private val sep = YearMonth.of(2026, 9)
    private val clock = { LocalDate.of(2026, 10, 5) }

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    private fun data(vm: JournalViewModel): ScreenState.Data<JournalContent> {
        val state = vm.state.value
        check(state is ScreenState.Data) { "expected Data, was $state" }
        return state
    }

    private fun content(vm: JournalViewModel) = data(vm).value

    /** Answers GET ?month=YYYY-MM from [months] (an unknown month is empty) and records every request. */
    private class Server(val months: Map<String, String> = emptyMap()) {
        val log = mutableListOf<String>()
        val gets get() = log.filter { it.startsWith("GET") }
    }

    private fun vmOver(server: Server, writeAnswer: String = row("x")): JournalViewModel {
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            val query = request.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
            server.log += "${request.method.value} ${request.url.encodedPath}$query $body".trim()
            val answer = if (request.method == HttpMethod.Get) {
                server.months[request.url.parameters["month"]] ?: month()
            } else {
                writeAnswer
            }
            respond(answer, HttpStatusCode.OK, JSON_HEADERS)
        }
        return JournalViewModel(JournalApi(http), clock)
    }

    @Test
    fun `first load reads the current month from the injected clock`() = runTest(dispatcher) {
        val server = Server(mapOf("2026-10" to month(row("1"))))
        val vm = vmOver(server)

        vm.refresh()
        idle()

        assertTrue(server.gets.single().contains("month=2026-10"))
        assertEquals(oct, content(vm).month)
        assertEquals(listOf("1"), content(vm).entries.map { it.id })
        assertFalse(content(vm).canGoNext)
    }

    @Test
    fun `previousMonth then nextMonth navigates, and nextMonth never passes the current month`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.refresh()
        idle()

        vm.previousMonth()
        idle()
        assertTrue(content(vm).canGoNext)
        vm.nextMonth()
        idle()
        vm.nextMonth()
        idle()

        assertEquals(
            listOf("2026-10", "2026-09", "2026-10"),
            server.gets.map { it.substringAfter("month=").take(7) },
        )
    }

    @Test
    fun `showMonth clamps a future month to the current one`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)

        vm.showMonth(YearMonth.of(2027, 1))
        idle()

        assertEquals(oct, content(vm).month)
        assertTrue(server.gets.single().contains("month=2026-10"))
    }

    @Test
    fun `showMonth of the month on screen does not reload it`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.refresh()
        idle()

        vm.showMonth(oct)
        idle()

        assertEquals(1, server.gets.size)
    }

    @Test
    fun `create posts the entry and then reloads the month`() = runTest(dispatcher) {
        val server = Server(mapOf("2026-10" to month(row("1", mood = "great", text = "Ran 5k"))))
        val vm = vmOver(server, writeAnswer = row("1", mood = "great", text = "Ran 5k"))
        var done = 0

        vm.create(RUN) { done++ }
        idle()

        val post = server.log.single { it.startsWith("POST") }
        assertEquals("""POST $ENTRIES {"text":"Ran 5k","mood":"great","day":"2026-10-05"}""", post)
        assertTrue(server.log.last().startsWith("GET"))
        assertEquals(listOf("Ran 5k"), content(vm).entries.map { it.text })
        assertEquals(1, done)
    }

    @Test
    fun `update patches the entry and then reloads the month`() = runTest(dispatcher) {
        val server = Server(mapOf("2026-10" to month(row("1", mood = "great"))))
        val vm = vmOver(server, writeAnswer = row("1", mood = "great"))
        var done = 0

        vm.update("1", EntryUpdate(mood = EntryUpdate.Mood.great)) { done++ }
        idle()

        val patch = server.log.single { it.startsWith("PATCH") }
        assertTrue(patch, patch.startsWith("PATCH $ENTRIES/1 ") && patch.contains(""""mood":"great""""))
        assertTrue(server.log.last().startsWith("GET"))
        assertEquals(EntryOut.Mood.great, content(vm).entries.single().mood)
        assertEquals(1, done)
    }

    @Test
    fun `delete then restore puts back the row DELETE returned, its times included, under its id`() =
        runTest(dispatcher) {
            val stored = row("id1", day = "2026-10-04")
            // What the server answers for DELETE: the row as last edited, which is not what `entry` holds.
            val edited = """{"id":"id1","text":"Edited","mood":"great","day":"2026-10-04",""" +
                """"created_at":"2026-10-04T21:00:00Z","updated_at":"2026-10-05T08:00:00Z"}"""
            var deleted = false
            val log = mutableListOf<String>()
            val http = platformHttp(dispatcher) { request ->
                val body = request.body.toByteArray().decodeToString()
                log += "${request.method.value} ${request.url.encodedPath} $body".trim()
                when (request.method) {
                    HttpMethod.Delete -> deleted = true
                    HttpMethod.Post -> deleted = false
                }
                val answer = when (request.method) {
                    HttpMethod.Get -> if (deleted) month() else month(stored)
                    HttpMethod.Delete -> edited
                    else -> stored
                }
                respond(answer, HttpStatusCode.OK, JSON_HEADERS)
            }
            val vm = JournalViewModel(JournalApi(http), clock)
            vm.refresh()
            idle()
            val entry = content(vm).entries.single()

            var removed: EntryOut? = null
            vm.delete(entry) { removed = it }
            idle()
            assertTrue(content(vm).entries.isEmpty())
            val gone = checkNotNull(removed) { "onDeleted was not called" }
            vm.restore(gone)
            idle()

            assertTrue(log.any { it.startsWith("DELETE $ENTRIES/id1") })
            assertEquals(
                "POST $ENTRIES/id1/restore " +
                    """{"text":"Edited","mood":"great","day":"2026-10-04",""" +
                    """"created_at":"2026-10-04T21:00:00Z","updated_at":"2026-10-05T08:00:00Z"}""",
                log.single { it.contains("/id1/restore") },
            )
            assertEquals(listOf("id1"), content(vm).entries.map { it.id })
        }

    @Test
    fun `a failed month switch leaves the month matching what is on screen`() = runTest(dispatcher) {
        val gets = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            val m = request.url.parameters["month"]!!
            gets += m
            if (m == "2026-10") {
                respond(month(row("1")), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(INTERNAL, HttpStatusCode.InternalServerError, JSON_HEADERS)
            }
        }
        val vm = JournalViewModel(JournalApi(http), clock)
        vm.refresh()
        idle()

        vm.previousMonth()
        idle()
        assertEquals(oct, content(vm).month)
        // Still one step back from October, not two: the month stayed with what is shown.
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
                respond(row("1"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                val m = request.url.parameters["month"]
                respond(month(row("in-$m", day = "$m-01")), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = JournalViewModel(JournalApi(http), clock)
        vm.refresh()
        idle()
        var done = 0

        vm.create(RUN) { done++ }
        dispatcher.scheduler.runCurrent()
        vm.showMonth(sep)
        idle()
        held.complete(Unit)
        idle()

        assertEquals(1, done)
        assertEquals(1, posts)
        assertEquals(sep, content(vm).month)
        assertEquals(listOf("in-2026-09"), content(vm).entries.map { it.id })
    }

    @Test
    fun `a second write while one is in flight is ignored, so a double tap saves one entry`() = runTest(dispatcher) {
        val held = CompletableDeferred<Unit>()
        var posts = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                posts++
                held.await()
                respond(row("1"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(month(), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = JournalViewModel(JournalApi(http), clock)
        vm.refresh()
        idle()
        var done = 0

        vm.create(RUN) { done++ }
        dispatcher.scheduler.runCurrent()
        vm.create(RUN) { done++ }
        idle()
        held.complete(Unit)
        idle()

        assertEquals(1, posts)
        assertEquals(1, done)
        // Released once it lands: the next write goes through.
        vm.create(RUN) { done++ }
        idle()
        assertEquals(2, posts)
    }

    @Test
    fun `a failed write releases the guard, so the next write goes through`() = runTest(dispatcher) {
        var posts = 0
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method != HttpMethod.Post -> respond(month(), HttpStatusCode.OK, JSON_HEADERS)
                ++posts == 1 -> respond(INTERNAL, HttpStatusCode.InternalServerError, JSON_HEADERS)
                else -> respond(row("1"), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = JournalViewModel(JournalApi(http), clock)
        vm.refresh()
        idle()
        var done = 0

        vm.create(RUN) { done++ }
        idle()
        assertEquals(0, done)
        vm.create(RUN) { done++ }
        idle()

        assertEquals(2, posts)
        assertEquals(1, done)
    }

    @Test
    fun `a failed mutation keeps the list and carries the plugin message`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(month(row("1")), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(NOT_FOUND, HttpStatusCode.NotFound, JSON_HEADERS)
            }
        }
        val vm = JournalViewModel(JournalApi(http), clock)
        vm.refresh()
        idle()
        var done = false

        vm.update("1", EntryUpdate(text = "New")) { done = true }
        idle()

        val state = data(vm)
        assertEquals(listOf("1"), state.value.entries.map { it.id })
        assertEquals(UserMessage(R.string.journal_not_found), state.error)
        assertFalse(done)
    }

    @Test
    fun `an error a write raised survives a month load that lands after it`() = runTest(dispatcher) {
        val held = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Patch -> respond(NOT_FOUND, HttpStatusCode.NotFound, JSON_HEADERS)
                request.url.parameters["month"] == "2026-09" -> {
                    held.await()
                    respond(month(row("s1", day = "2026-09-30")), HttpStatusCode.OK, JSON_HEADERS)
                }
                else -> respond(month(row("1")), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = JournalViewModel(JournalApi(http), clock)
        vm.refresh()
        idle()

        vm.previousMonth()
        dispatcher.scheduler.runCurrent()
        vm.update("1", EntryUpdate(mood = EntryUpdate.Mood.great))
        idle()
        held.complete(Unit)
        idle()

        val state = data(vm)
        assertEquals(sep, state.value.month)
        assertEquals(UserMessage(R.string.journal_not_found), state.error)
    }

    @Test
    fun `a first load that fails is Error, and refreshIfUnloaded retries it`() = runTest(dispatcher) {
        var fail = true
        val http = platformHttp(dispatcher) {
            if (fail) {
                respond(INTERNAL, HttpStatusCode.InternalServerError, JSON_HEADERS)
            } else {
                respond(month(row("1")), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = JournalViewModel(JournalApi(http), clock)

        vm.refresh()
        idle()
        assertTrue(vm.state.value is ScreenState.Error)

        fail = false
        vm.refreshIfUnloaded()
        idle()
        assertEquals(listOf("1"), content(vm).entries.map { it.id })
    }

    @Test
    fun `a month switch that lands after a newer one is dropped`() = runTest(dispatcher) {
        val held = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) { request ->
            val m = request.url.parameters["month"]
            if (m == "2026-09") held.await()
            respond(month(row("in-$m", day = "$m-01")), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = JournalViewModel(JournalApi(http), clock)
        vm.refresh()
        idle()

        vm.showMonth(sep)
        dispatcher.scheduler.runCurrent()
        vm.showMonth(YearMonth.of(2026, 8))
        idle()
        held.complete(Unit)
        idle()

        assertEquals(YearMonth.of(2026, 8), content(vm).month)
        assertEquals(listOf("in-2026-08"), content(vm).entries.map { it.id })
    }

    @Test
    fun `a write's reload cancels an older GET of the same month, so pre-write data never lands last`() =
        runTest(dispatcher) {
            val held = CompletableDeferred<Unit>()
            var gets = 0
            val http = platformHttp(dispatcher) { request ->
                if (request.method == HttpMethod.Get) {
                    if (++gets == 1) {
                        held.await()
                        respond(month(row("old")), HttpStatusCode.OK, JSON_HEADERS)
                    } else {
                        respond(month(row("new")), HttpStatusCode.OK, JSON_HEADERS)
                    }
                } else {
                    respond(row("new"), HttpStatusCode.OK, JSON_HEADERS)
                }
            }
            val vm = JournalViewModel(JournalApi(http), clock)
            vm.refresh()
            dispatcher.scheduler.runCurrent()

            vm.create(RUN)
            idle()
            assertEquals(listOf("new"), content(vm).entries.map { it.id })
            held.complete(Unit)
            idle()

            assertEquals(listOf("new"), content(vm).entries.map { it.id })
        }
}

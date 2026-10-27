package com.superin.apps.habits

import com.superin.apps.habits.generated.HabitStats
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

private const val HABITS = "/v1/apps/habits/habits"
private const val NOT_FOUND = """{"error":{"code":"habits_not_found","params":{},"request_id":"r"}}"""
private const val STATS = """{"streak":3,"best_streak":5,"total":9,"days":["2026-10-04","2026-10-05"]}"""

/**
 * A HabitSummary as the server writes it; [week] is seven 0/1 digits, oldest first. A [paused] habit
 * is paused from today, back on [resumeOn] (null: until resumed).
 */
private fun habit(
    id: String,
    streak: Int = 0,
    week: String = "0000000",
    name: String = "Habit $id",
    paused: Boolean = false,
    resumeOn: String? = null,
) = """{"id":"$id","name":"$name","streak":$streak,"checked_today":${week.last() == '1'},""" +
    """"week":${week.map { it == '1' }},"paused":$paused,"resume_on":${resumeOn?.let { "\"$it\"" }},""" +
    """"week_paused":${List(7) { paused && it == 6 }}}"""

private fun rows(vararg habits: String) = habits.joinToString(",", "[", "]")

@OptIn(ExperimentalCoroutinesApi::class)
class HabitsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private var today = LocalDate.of(2026, 10, 5)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    private fun data(vm: HabitsViewModel): ScreenState.Data<HabitsContent> {
        val state = vm.state.value
        check(state is ScreenState.Data) { "expected Data, was $state" }
        return state
    }

    private fun content(vm: HabitsViewModel) = data(vm).value

    /**
     * A fake Habits backend over the real HabitsApi. GET /habits answers [listed], stats answer
     * STATS, DELETE of a habit answers 204, every other write answers [write]. A method in
     * [failing] answers habits_not_found. A request of [hold]'s method waits for its gate. Every
     * request is logged as "METHOD path?query body", the path relative to /v1/apps/habits/habits.
     */
    private inner class Backend {
        var listed = rows(habit("h1"))
        var write = habit("h1")
        var failing = emptySet<HttpMethod>()
        var failCode = "habits_not_found"
        var hold: Pair<HttpMethod, CompletableDeferred<Unit>>? = null
        val log = mutableListOf<String>()

        fun vm(): HabitsViewModel {
            val http = platformHttp(dispatcher) { request ->
                val path = request.url.encodedPath.removePrefix(HABITS)
                val query = request.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
                val body = request.body.toByteArray().decodeToString()
                log += "${request.method.value} $path$query $body".trim()
                // Read before any hold, so a held request answers what was true when it was sent.
                val (status, answer) = when {
                    request.method in failing ->
                        HttpStatusCode.NotFound to NOT_FOUND.replace("habits_not_found", failCode)
                    request.method == HttpMethod.Get && path.isEmpty() -> HttpStatusCode.OK to listed
                    path.endsWith("/stats") -> HttpStatusCode.OK to STATS
                    request.method == HttpMethod.Delete && "/checkins/" !in path -> HttpStatusCode.NoContent to ""
                    else -> HttpStatusCode.OK to write
                }
                hold?.let { (method, gate) -> if (request.method == method) gate.await() }
                respond(answer, status, JSON_HEADERS)
            }
            return HabitsViewModel(HabitsApi(http)) { today }
        }
    }

    @Test
    fun `the list is read for the injected today`() = runTest(dispatcher) {
        val backend = Backend().apply { listed = rows(habit("h1", 3, "0011111"), habit("h2")) }
        val vm = backend.vm()

        vm.refresh()
        idle()

        assertEquals(listOf("GET ?today=2026-10-05"), backend.log)
        assertEquals(today, content(vm).today)
        assertEquals(listOf("h1", "h2"), content(vm).habits.map { it.id })
        assertEquals(1, content(vm).doneToday)
    }

    @Test
    fun `toggling a day checks it in or out on that day, then reloads`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.vm()
        vm.refresh()
        idle()

        vm.toggle("h1", today.minusDays(1), true)
        idle()
        vm.toggle("h1", today.minusDays(1), false)
        idle()

        assertEquals(
            listOf(
                "GET ?today=2026-10-05",
                "PUT /h1/checkins/2026-10-04?today=2026-10-05",
                "GET ?today=2026-10-05",
                "DELETE /h1/checkins/2026-10-04?today=2026-10-05",
                "GET ?today=2026-10-05",
            ),
            backend.log,
        )
    }

    @Test
    fun `a write's answer is on screen before its reload lands`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.vm()
        vm.refresh()
        idle()
        val reload = CompletableDeferred<Unit>()
        backend.hold = HttpMethod.Get to reload
        backend.write = habit("h1", 4, "0111111")
        backend.listed = rows(habit("h1", 4, "0111111"))

        vm.toggle("h1", today, true)
        idle()
        assertEquals(4, content(vm).habits.single().streak)
        assertTrue(content(vm).habits.single().checkedToday)

        reload.complete(Unit)
        idle()
        assertEquals(4, content(vm).habits.single().streak)
    }

    @Test
    fun `a write in flight survives a refresh, and its own reload has the last word`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.vm()
        vm.refresh()
        idle()
        val put = CompletableDeferred<Unit>()
        backend.hold = HttpMethod.Put to put
        backend.write = habit("h1", 1, "0000001")

        vm.toggle("h1", today, true)
        dispatcher.scheduler.runCurrent()
        vm.refresh()
        idle()
        backend.listed = rows(habit("h1", 1, "0000001"))
        put.complete(Unit)
        idle()

        assertEquals(listOf("GET", "PUT", "GET", "GET"), backend.log.map { it.substringBefore(' ') })
        assertTrue(content(vm).habits.single().checkedToday)
    }

    @Test
    fun `a second write on a habit while one is in flight is dropped, another habit's is not`() = runTest(dispatcher) {
        val backend = Backend().apply { listed = rows(habit("h1"), habit("h2")) }
        val vm = backend.vm()
        vm.refresh()
        idle()
        val put = CompletableDeferred<Unit>()
        backend.hold = HttpMethod.Put to put

        vm.toggle("h1", today, true)
        dispatcher.scheduler.runCurrent()
        vm.toggle("h1", today.minusDays(1), true)
        vm.toggle("h2", today, true)
        dispatcher.scheduler.runCurrent()
        put.complete(Unit)
        idle()

        assertEquals(
            listOf("PUT /h1/checkins/2026-10-05", "PUT /h2/checkins/2026-10-05"),
            backend.log.filter { it.startsWith("PUT") }.map { it.substringBefore('?') },
        )
        // Released once it lands: the next write on h1 goes through.
        backend.hold = null
        vm.toggle("h1", today.minusDays(1), true)
        idle()
        assertEquals(3, backend.log.count { it.startsWith("PUT") })
    }

    @Test
    fun `create sends the name for today, adds the habit, and a double tap creates one`() = runTest(dispatcher) {
        val backend = Backend().apply { listed = "[]" }
        val vm = backend.vm()
        vm.refresh()
        idle()
        backend.write = habit("h9", name = "Read")
        backend.listed = rows(habit("h9", name = "Read"))
        var done = 0

        vm.create("Read") { done++ }
        vm.create("Read") { done++ }
        idle()

        assertEquals(
            listOf("POST ?today=2026-10-05 {\"name\":\"Read\"}"),
            backend.log.filter { it.startsWith("POST") },
        )
        assertEquals(listOf("h9"), content(vm).habits.map { it.id })
        assertEquals(1, done)
    }

    @Test
    fun `a failed write keeps the list, carries the plugin message and frees the habit for a retry`() =
        runTest(dispatcher) {
            val backend = Backend()
            val vm = backend.vm()
            vm.refresh()
            idle()
            backend.failing = setOf(HttpMethod.Patch)
            var done = 0

            vm.rename("h1", "Read more") { done++ }
            idle()

            assertEquals(listOf("h1"), content(vm).habits.map { it.id })
            assertEquals(UserMessage(R.string.habits_not_found), data(vm).error)
            assertEquals(0, done)
            backend.failing = emptySet()
            vm.rename("h1", "Read more") { done++ }
            idle()
            assertEquals(1, done)
        }

    @Test
    fun `an error a write raised while a reload was in flight survives that reload`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.vm()
        vm.refresh()
        idle()
        val get = CompletableDeferred<Unit>()
        backend.hold = HttpMethod.Get to get
        backend.failing = setOf(HttpMethod.Put)

        vm.refresh()
        dispatcher.scheduler.runCurrent()
        vm.toggle("h1", today, true)
        idle()
        get.complete(Unit)
        idle()

        assertEquals(UserMessage(R.string.habits_not_found), data(vm).error)
        assertEquals(listOf("h1"), content(vm).habits.map { it.id })
    }

    @Test
    fun `a first load that fails is Error, and refreshIfUnloaded retries it`() = runTest(dispatcher) {
        val backend = Backend().apply { failing = setOf(HttpMethod.Get) }
        val vm = backend.vm()

        vm.refreshIfUnloaded()
        idle()
        assertTrue(vm.state.value is ScreenState.Error)

        backend.failing = emptySet()
        vm.refreshIfUnloaded()
        idle()
        assertEquals(listOf("h1"), content(vm).habits.map { it.id })
    }

    @Test
    fun `refreshIfUnloaded leaves a loaded list alone until the date changes`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.vm()
        vm.refreshIfUnloaded()
        idle()

        vm.refreshIfUnloaded()
        idle()
        today = today.plusDays(1)
        vm.refreshIfUnloaded()
        idle()

        assertEquals(listOf("GET ?today=2026-10-05", "GET ?today=2026-10-06"), backend.log)
        assertEquals(LocalDate.of(2026, 10, 6), content(vm).today)
    }

    @Test
    fun `opening a habit loads its stats for today, and closing it forgets them`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.vm()
        vm.refresh()
        idle()

        vm.openHabit("h1")
        assertEquals(HabitDetail("h1"), content(vm).detail)
        idle()

        assertEquals("GET /h1/stats?today=2026-10-05", backend.log.last())
        val stats = HabitStats(streak = 3, bestStreak = 5, total = 9, days = listOf("2026-10-04", "2026-10-05"))
        assertEquals(HabitDetail("h1", stats = stats), content(vm).detail)
        vm.closeHabit()
        assertNull(content(vm).detail)
    }

    @Test
    fun `stats that fail to load are the sheet's error, not the list's`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.vm()
        vm.refresh()
        idle()
        backend.failing = setOf(HttpMethod.Get)

        vm.openHabit("h1")
        idle()

        assertEquals(HabitDetail("h1", error = UserMessage(R.string.habits_not_found)), content(vm).detail)
        assertNull(data(vm).error)
    }

    @Test
    fun `a reload keeps an open sheet while its habit is listed and drops it once the habit is gone`() =
        runTest(dispatcher) {
            val backend = Backend()
            val vm = backend.vm()
            vm.refresh()
            idle()
            vm.openHabit("h1")
            idle()

            vm.refresh()
            idle()
            assertEquals("h1", content(vm).detail?.habitId)

            backend.listed = "[]"
            vm.refresh()
            idle()
            assertNull(content(vm).detail)
        }

    @Test
    fun `deleting a habit drops its row and its sheet`() = runTest(dispatcher) {
        val backend = Backend().apply { listed = rows(habit("h1"), habit("h2")) }
        val vm = backend.vm()
        vm.refresh()
        idle()
        vm.openHabit("h1")
        idle()
        backend.listed = rows(habit("h2"))

        vm.delete("h1")
        idle()

        assertTrue(backend.log.contains("DELETE /h1"))
        assertEquals(listOf("h2"), content(vm).habits.map { it.id })
        assertNull(content(vm).detail)
    }

    @Test
    fun `pausing sends paused and the day back for today, and the row shows the answer`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.vm()
        vm.refresh()
        idle()
        backend.write = habit("h1", paused = true, resumeOn = "2026-11-03")
        backend.listed = rows(habit("h1", paused = true, resumeOn = "2026-11-03"))
        var done = 0

        vm.pause("h1", LocalDate.of(2026, 11, 3)) { done++ }
        idle()

        assertEquals(
            listOf("PATCH /h1?today=2026-10-05 {\"paused\":true,\"resume_on\":\"2026-11-03\"}"),
            backend.log.filter { it.startsWith("PATCH") },
        )
        val row = content(vm).habits.single()
        assertTrue(row.paused)
        assertEquals("2026-11-03", row.resumeOn)
        assertEquals(1, done)
    }

    @Test
    fun `pausing with no day back sends paused alone, and resuming sends paused false`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.vm()
        vm.refresh()
        idle()

        vm.pause("h1", null)
        idle()
        vm.resume("h1")
        idle()

        assertEquals(
            listOf("PATCH /h1?today=2026-10-05 {\"paused\":true}", "PATCH /h1?today=2026-10-05 {\"paused\":false}"),
            backend.log.filter { it.startsWith("PATCH") },
        )
        assertFalse(content(vm).habits.single().paused)
    }

    @Test
    fun `a resume the server refuses as not paused says so`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.vm()
        vm.refresh()
        idle()
        backend.failing = setOf(HttpMethod.Patch)
        backend.failCode = "habits_not_paused"

        vm.resume("h1")
        idle()

        assertEquals(UserMessage(R.string.habits_not_paused), data(vm).error)
    }

    @Test
    fun `the done-today count leaves paused habits out of both numbers`() = runTest(dispatcher) {
        val backend = Backend().apply {
            listed = rows(habit("h1", week = "0000001"), habit("h2"), habit("h3", week = "0000001", paused = true))
        }
        val vm = backend.vm()

        vm.refresh()
        idle()

        assertEquals(1, content(vm).doneToday)
        assertEquals(2, content(vm).activeCount)
    }

    @Test
    fun `a reload that lands after a newer one is dropped`() = runTest(dispatcher) {
        val backend = Backend().apply { listed = rows(habit("old")) }
        val vm = backend.vm()
        val first = CompletableDeferred<Unit>()
        backend.hold = HttpMethod.Get to first

        vm.refresh()
        dispatcher.scheduler.runCurrent()
        backend.hold = null
        backend.listed = rows(habit("new"))
        vm.refresh()
        idle()
        first.complete(Unit)
        idle()

        assertEquals(listOf("new"), content(vm).habits.map { it.id })
    }
}

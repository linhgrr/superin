package com.superin.apps.reminders

import com.superin.apps.reminders.generated.ReminderIn
import com.superin.platform.sdk.ui.ScreenState
import io.ktor.client.engine.mock.respond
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

@OptIn(ExperimentalCoroutinesApi::class)
class RemindersViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun data(vm: RemindersViewModel) = vm.state.value as ScreenState.Data<RemindersContent>

    private fun reminderJson(id: String, nextFireAt: String) =
        """{"id":"$id","text":"Shower $id","at":"$nextFireAt","repeat":null,"next_fire_at":"$nextFireAt"}"""

    @Test
    fun `refresh loads the reminder list from a real json response`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/v1/apps/reminders/reminders", request.url.encodedPath)
            respond("""{"items":[${reminderJson("1", "2026-09-25T00:00:00Z")}]}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = RemindersViewModel(RemindersApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("1"), data(vm).value.items.map { it.id })
    }

    @Test
    fun `refreshIfUnloaded loads once, then not again over a loaded list`() = runTest(dispatcher) {
        var listCalls = 0
        val http = platformHttp(dispatcher) {
            listCalls++
            respond("""{"items":[]}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = RemindersViewModel(RemindersApi(http))

        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()
        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, listCalls)
    }

    @Test
    fun `create appends the new reminder and keeps the list sorted by next fire time`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get -> respond(
                    """{"items":[${reminderJson("1", "2026-09-26T00:00:00Z")}]}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Post -> respond(
                    // Fires before "1" -- a naive append-at-the-end would misorder this.
                    reminderJson("2", "2026-09-25T00:00:00Z"),
                    HttpStatusCode.Created,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = RemindersViewModel(RemindersApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        var onSuccessCalled = false

        vm.create(ReminderIn(text = "Shower 2", at = "2026-09-25T00:00:00Z")) { onSuccessCalled = true }
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("2", "1"), data(vm).value.items.map { it.id })
        assertTrue(onSuccessCalled)
    }

    @Test
    fun `create does not invoke onSuccess when the request fails`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) {
            respond(
                """{"error":{"code":"internal_error","params":{}}}""",
                HttpStatusCode.InternalServerError,
                JSON_HEADERS,
            )
        }
        val vm = RemindersViewModel(RemindersApi(http))
        var onSuccessCalled = false

        vm.create(ReminderIn(text = "Shower")) { onSuccessCalled = true }
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(onSuccessCalled.not())
    }

    @Test
    fun `update replaces the reminder in place and re-sorts on its new fire time`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get -> respond(
                    """{"items":[${reminderJson(
                        "1",
                        "2026-09-25T00:00:00Z",
                    )},${reminderJson("2", "2026-09-26T00:00:00Z")}]}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Put && request.url.encodedPath == "/v1/apps/reminders/reminders/2" ->
                    // "2" now fires before "1".
                    respond(reminderJson("2", "2026-09-24T00:00:00Z"), HttpStatusCode.OK, JSON_HEADERS)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = RemindersViewModel(RemindersApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        var onSuccessCalled = false

        vm.update("2", ReminderIn(text = "Shower 2 later", at = "2026-09-24T00:00:00Z")) { onSuccessCalled = true }
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("2", "1"), data(vm).value.items.map { it.id })
        assertTrue(onSuccessCalled)
    }

    @Test
    fun `restore puts a deleted reminder back under its own id, in fire-time order`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get -> respond(
                    """{"items":[${reminderJson("1", "2026-09-26T00:00:00Z")}]}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Post &&
                    request.url.encodedPath == "/v1/apps/reminders/reminders/2/restore" ->
                    respond(reminderJson("2", "2026-09-25T00:00:00Z"), HttpStatusCode.OK, JSON_HEADERS)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = RemindersViewModel(RemindersApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.restore("2", ReminderIn(text = "Shower 2", at = "2026-09-25T00:00:00Z"))
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("2", "1"), data(vm).value.items.map { it.id })
    }

    @Test
    fun `delete removes the reminder from the list`() = runTest(dispatcher) {
        var deleted = false
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get -> respond(
                    """{"items":[${reminderJson(
                        "1",
                        "2026-09-25T00:00:00Z",
                    )},${reminderJson("2", "2026-09-26T00:00:00Z")}]}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Delete && request.url.encodedPath == "/v1/apps/reminders/reminders/2" -> {
                    deleted = true
                    respond("", HttpStatusCode.NoContent)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = RemindersViewModel(RemindersApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        var onSuccessCalled = false
        vm.delete("2") { onSuccessCalled = true }
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(deleted)
        assertEquals(listOf("1"), data(vm).value.items.map { it.id })
        // What the screen's Undo snackbar waits on: shown only for a delete that landed.
        assertTrue(onSuccessCalled)
    }

    @Test
    fun `a stale refresh cannot overwrite a delete that finishes first`() = runTest(dispatcher) {
        val releaseRefresh = CompletableDeferred<Unit>()
        var listCalls = 0
        var deleted = false
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get -> {
                    listCalls++
                    if (listCalls == 2) releaseRefresh.await()
                    respond(
                        """{"items":[${reminderJson(
                            "1",
                            "2026-09-25T00:00:00Z",
                        )},${reminderJson("2", "2026-09-26T00:00:00Z")}]}""",
                        HttpStatusCode.OK,
                        JSON_HEADERS,
                    )
                }
                request.method == HttpMethod.Delete && request.url.encodedPath == "/v1/apps/reminders/reminders/2" -> {
                    deleted = true
                    respond("", HttpStatusCode.NoContent)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = RemindersViewModel(RemindersApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        // The second refresh's GET is held open (listCalls == 2) while a delete lands and
        // completes first -- the stale GET must not resurrect the row it removed.
        vm.refresh()
        runCurrent()
        vm.delete("2")
        runCurrent()
        releaseRefresh.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(deleted)
        assertEquals(listOf("1"), data(vm).value.items.map { it.id })
    }

    @Test
    fun `a 404 reminders_not_found on delete surfaces Reminders' own message without losing the list`() =
        runTest(dispatcher) {
            val http = platformHttp(dispatcher) { request ->
                when {
                    request.method == HttpMethod.Get -> respond(
                        """{"items":[${reminderJson("1", "2026-09-25T00:00:00Z")}]}""",
                        HttpStatusCode.OK,
                        JSON_HEADERS,
                    )
                    request.method == HttpMethod.Delete -> respond(
                        """{"error":{"code":"reminders_not_found","params":{}}}""",
                        HttpStatusCode.NotFound,
                        JSON_HEADERS,
                    )
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }
            val vm = RemindersViewModel(RemindersApi(http))
            vm.refresh()
            dispatcher.scheduler.advanceUntilIdle()

            var onSuccessCalled = false
            vm.delete("1") { onSuccessCalled = true }
            dispatcher.scheduler.advanceUntilIdle()

            // No Undo for a delete that never happened.
            assertTrue(onSuccessCalled.not())
            // List intact, error attached -- not blanked to ScreenState.Error.
            assertEquals(listOf("1"), data(vm).value.items.map { it.id })
            assertEquals(R.string.reminders_not_found, data(vm).error!!.res)
            // An action's failure is not a reload: the snackbar must not offer Retry.
            assertFalse(data(vm).reloadFailed)

            vm.errorShown()
            assertNull(data(vm).error)
            assertEquals(listOf("1"), data(vm).value.items.map { it.id })
        }

    @Test
    fun `a failed refresh over a loaded list is a reload failure`() = runTest(dispatcher) {
        var call = 0
        val http = platformHttp(dispatcher) {
            call++
            if (call == 1) {
                respond(
                    """{"items":[${reminderJson("1", "2026-09-25T00:00:00Z")}]}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            } else {
                respond("", HttpStatusCode.InternalServerError)
            }
        }
        val vm = RemindersViewModel(RemindersApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(data(vm).reloadFailed)
        assertEquals(listOf("1"), data(vm).value.items.map { it.id })
    }
}

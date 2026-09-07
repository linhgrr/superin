package com.superin.apps.todo

import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.platform.sdk.ui.ScreenState
import io.ktor.client.engine.mock.respond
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TodoViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // The three old flows (tasks/hasMore/error) collapsed into one `state`; these two read
    // it back as whichever branch a test expects, rather than every test casting inline.
    private fun data(vm: TodoViewModel) = vm.state.value as ScreenState.Data<TodoContent>

    private fun error(vm: TodoViewModel) = vm.state.value as ScreenState.Error

    @Test
    fun `refresh loads the task list from a real json response`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/v1/apps/todo/tasks", request.url.encodedPath)
            respond(
                """{"items":[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}],"next_cursor":null}""",
                HttpStatusCode.OK,
                JSON_HEADERS,
            )
        }
        val vm = TodoViewModel(TodoApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, data(vm).value.tasks.size)
        assertEquals("Mua sua", data(vm).value.tasks.single().title)
        assertNull(data(vm).error)
    }

    @Test
    fun `add posts a new task then reloads the list`() = runTest(dispatcher) {
        var created = false
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/apps/todo/tasks" -> {
                    created = true
                    respond(
                        """{"id":"1","title":"Mua sua","done":false,"created_at":"now"}""",
                        HttpStatusCode.Created,
                        JSON_HEADERS,
                    )
                }
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    if (created) {
                        """{"items":[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}],"next_cursor":null}"""
                    } else {
                        """{"items":[],"next_cursor":null}"""
                    },
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))

        vm.add("Mua sua")
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(created)
        assertEquals(1, data(vm).value.tasks.size)
        assertNull(data(vm).error)
    }

    @Test
    fun `add invokes onSuccess only after create and reload succeed`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"id":"1","title":"Mua sua","done":false,"created_at":"now"}""",
                    HttpStatusCode.Created,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        var onSuccessCalled = false

        vm.add("Mua sua") { onSuccessCalled = true }
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(onSuccessCalled)
    }

    @Test
    fun `add does not invoke onSuccess when create fails`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) {
            respond(
                """{"error":{"code":"internal_error","params":{}}}""",
                HttpStatusCode.InternalServerError,
                JSON_HEADERS,
            )
        }
        val vm = TodoViewModel(TodoApi(http))
        var onSuccessCalled = false

        vm.add("Mua sua") { onSuccessCalled = true }
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(onSuccessCalled.not())
        // Nothing had loaded before this add, so failing() has no Data to attach the error
        // to and the state becomes Error outright -- see ScreenState.failing.
        // A plain JVM unit test cannot render string resources, so this compares the resource
        // id the "internal_error" code maps to, never rendered text.
        assertEquals(com.superin.platform.sdk.R.string.superin_error_server_down, error(vm).message.res)
    }

    @Test
    fun `toggle marks a task done then reloads the list`() = runTest(dispatcher) {
        var done = false
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Patch && request.url.encodedPath == "/v1/apps/todo/tasks/1" -> {
                    done = true
                    respond(
                        """{"id":"1","title":"Mua sua","done":true,"created_at":"now"}""",
                        HttpStatusCode.OK,
                        JSON_HEADERS,
                    )
                }
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":$done,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))

        vm.toggle(TodoTaskOut(id = "1", title = "Mua sua", done = false, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(done)
        assertEquals(true, data(vm).value.tasks.single().done)
    }

    @Test
    fun `a failed toggle over a loaded list surfaces the error without losing the list`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Patch && request.url.encodedPath == "/v1/apps/todo/tasks/1" -> respond(
                    """{"error":{"code":"todo_task_not_found","params":{}}}""",
                    HttpStatusCode.NotFound,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.toggle(TodoTaskOut(id = "1", title = "Mua sua", done = false, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        // "error line, list intact" is two clauses. A catch that only guards the second
        // (e.g. `if (it is ScreenState.Data) it else it.failing(...)`, dropping the message
        // rather than attaching it) would leave the list assertion alone green while
        // silently swallowing the failure -- this is the row that catches exactly that.
        assertEquals("Mua sua", data(vm).value.tasks.single().title)
        assertEquals(R.string.todo_task_not_found, data(vm).error!!.res)
    }

    @Test
    fun `remove deletes a task then reloads the list`() = runTest(dispatcher) {
        var deleted = false
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Delete && request.url.encodedPath == "/v1/apps/todo/tasks/1" -> {
                    deleted = true
                    respond("", HttpStatusCode.NoContent)
                }
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    if (deleted) {
                        """{"items":[],"next_cursor":null}"""
                    } else {
                        """{"items":[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}],"next_cursor":null}"""
                    },
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))

        vm.remove(TodoTaskOut(id = "1", title = "Mua sua", done = false, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(deleted)
        assertEquals(0, data(vm).value.tasks.size)
    }

    @Test
    fun `refresh surfaces a 403 app_not_installed as an error`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) {
            respond(
                """{"error":{"code":"app_not_installed","params":{"app_id":"todo"}}}""",
                HttpStatusCode.Forbidden,
                JSON_HEADERS,
            )
        }
        val vm = TodoViewModel(TodoApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        // PlatformHttp's response validator turns the 403 into an ApiException carrying the
        // parsed error code, rather than the response being silently swallowed and treated as
        // an empty task list. Assert the resource id, not rendered text — see above. This is
        // the first-ever load, so there is nothing to keep and the state is Error, not a
        // Data with nothing in it.
        assertEquals(com.superin.platform.sdk.R.string.superin_error_app_not_installed, error(vm).message.res)
    }

    @Test
    fun `toggle surfaces a 404 todo_task_not_found through Todo's own message`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Patch && request.url.encodedPath == "/v1/apps/todo/tasks/missing" ->
                    respond(
                        """{"error":{"code":"todo_task_not_found","params":{}}}""",
                        HttpStatusCode.NotFound,
                        JSON_HEADERS,
                    )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))

        vm.toggle(TodoTaskOut(id = "missing", title = "Ghost", done = false, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        // Todo's own code, so Todo's own resource -- the SDK never learns a plugin's codes and
        // would have fallen back to a bare "Server error (404)". A plain JVM unit test cannot
        // render string resources, so this compares the id, never text.
        assertEquals(R.string.todo_task_not_found, error(vm).message.res)
    }

    @Test
    fun `loadMore appends the next page and stops when the cursor runs out`() = runTest(dispatcher) {
        var call = 0
        val http = platformHttp(dispatcher) { request ->
            call++
            val cursor = request.url.parameters["cursor"]
            when (cursor) {
                null -> respond(
                    """{"items":[{"id":"1","title":"a","done":false,"created_at":"2026-09-02T10:00:02+00:00"}],"next_cursor":"c1"}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                "c1" -> respond(
                    """{"items":[{"id":"2","title":"b","done":false,"created_at":"2026-09-02T10:00:01+00:00"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> error("unexpected cursor $cursor")
            }
        }
        val vm = TodoViewModel(TodoApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("1"), data(vm).value.tasks.map { it.id })
        assertTrue(data(vm).value.hasMore)

        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()
        // Appended, not replaced — the bug a first-page-only client would have.
        assertEquals(listOf("1", "2"), data(vm).value.tasks.map { it.id })
        assertEquals(false, data(vm).value.hasMore)

        // With no cursor left, loadMore is a no-op rather than a repeat request.
        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, call)
    }
}

package com.superin.apps.todo

import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.platform.sdk.ui.ScreenState
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun `refreshIfUnloaded loads once, then not again over a loaded list`() = runTest(dispatcher) {
        // TodoAppEntry builds this ViewModel with `viewModel { }`, so it is scoped to the
        // NavBackStackEntry and survives a configuration change while the composition around
        // it is rebuilt -- which is what the second call here is. Unguarded it costs a
        // request and paints a pull indicator over a list nobody asked to reload.
        var listCalls = 0
        val http = platformHttp(dispatcher) {
            listCalls++
            respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = TodoViewModel(TodoApi(http))

        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()
        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, listCalls)
    }

    @Test
    fun `refreshIfUnloaded loads again after a load that failed`() = runTest(dispatcher) {
        // ScreenState.Error is "a first load that produced nothing to keep" -- equally
        // unloaded. Asking only about Loading would leave a screen opened offline stuck on
        // its error with nothing but the user's own tap to retry, because the effect that
        // used to reload on every entry no longer does.
        var listCalls = 0
        val http = platformHttp(dispatcher) {
            listCalls++
            if (listCalls == 1) {
                respond("", HttpStatusCode.ServiceUnavailable)
            } else {
                respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = TodoViewModel(TodoApi(http))

        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()
        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, listCalls)
    }

    @Test
    fun `refresh loads the task list from a real json response`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/v1/apps/todo/tasks", request.url.encodedPath)
            respond(
                """{"items":[{"id":"1","title":"Mua sua","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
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
    fun `adding a task keeps the pages already loaded`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            val cursor = request.url.parameters["cursor"]
            when {
                request.method == HttpMethod.Get && cursor == null -> respond(
                    """{"items":[{"id":"1","title":"a","done":false,"due_at":null,"created_at":"now"}],"next_cursor":"c1"}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Get && cursor == "c1" -> respond(
                    """{"items":[{"id":"2","title":"b","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Post -> respond(
                    """{"id":"3","title":"c","done":false,"due_at":null,"created_at":"later"}""",
                    HttpStatusCode.Created,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()

        vm.add("c")
        dispatcher.scheduler.advanceUntilIdle()

        val titles = data(vm).value.tasks.map { it.title }
        assertTrue("lost a loaded page: $titles", titles.containsAll(listOf("a", "b")))
    }

    @Test
    fun `a stale refresh cannot overwrite a mutation that finishes first`() = runTest(dispatcher) {
        val releaseRefresh = CompletableDeferred<Unit>()
        var listCalls = 0
        val http = platformHttp(dispatcher) { request ->
            when (request.method) {
                HttpMethod.Get -> {
                    listCalls++
                    if (listCalls == 2) releaseRefresh.await()
                    respond(
                        """{"items":[{"id":"1","title":"old","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
                        HttpStatusCode.OK,
                        JSON_HEADERS,
                    )
                }
                HttpMethod.Post -> respond(
                    """{"id":"2","title":"new","done":false,"due_at":null,"created_at":"later"}""",
                    HttpStatusCode.Created,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.refresh()
        runCurrent()
        vm.add("new")
        runCurrent()
        releaseRefresh.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("new", "old"), data(vm).value.tasks.map { it.title })
    }

    @Test
    fun `a new task appears at the head of the list, matching the server's newest-first order`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"id":"2","title":"Mua banh","done":false,"due_at":null,"created_at":"later"}""",
                    HttpStatusCode.Created,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.add("Mua banh")
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("Mua banh", "Mua sua"), data(vm).value.tasks.map { it.title })
    }

    @Test
    fun `toggling a task on page two updates it in place`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            val cursor = request.url.parameters["cursor"]
            when {
                request.method == HttpMethod.Get && cursor == null -> respond(
                    """{"items":[{"id":"1","title":"a","done":false,"due_at":null,"created_at":"now"}],"next_cursor":"c1"}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Get && cursor == "c1" -> respond(
                    """{"items":[{"id":"2","title":"b","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Patch && request.url.encodedPath == "/v1/apps/todo/tasks/2" -> respond(
                    """{"id":"2","title":"b","done":true,"due_at":null,"created_at":"now"}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()

        vm.toggle(TodoTaskOut(id = "2", title = "b", done = false, dueAt = null, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        // A reload of page one would drop "b" (page two) entirely instead of showing it toggled.
        assertEquals(listOf("a" to false, "b" to true), data(vm).value.tasks.map { it.title to it.done })
    }

    @Test
    fun `removing a task on page two makes it disappear`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            val cursor = request.url.parameters["cursor"]
            when {
                request.method == HttpMethod.Get && cursor == null -> respond(
                    """{"items":[{"id":"1","title":"a","done":false,"due_at":null,"created_at":"now"}],"next_cursor":"c1"}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Get && cursor == "c1" -> respond(
                    """{"items":[{"id":"2","title":"b","done":false,"due_at":null,"created_at":"now"},""" +
                        """{"id":"3","title":"c","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Delete && request.url.encodedPath == "/v1/apps/todo/tasks/3" ->
                    respond("", HttpStatusCode.NoContent)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()

        vm.remove(TodoTaskOut(id = "3", title = "c", done = false, dueAt = null, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        // "b" (page two's other task) surviving is what distinguishes this from a reload that
        // would coincidentally also drop "c" -- a reload loses "b" too, which this test catches.
        assertEquals(listOf("a", "b"), data(vm).value.tasks.map { it.title })
    }

    @Test
    fun `add invokes onSuccess only after create succeeds`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"items":[],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"id":"1","title":"Mua sua","done":false,"due_at":null,"created_at":"now"}""",
                    HttpStatusCode.Created,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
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
    fun `toggle marks a task done in place`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Patch && request.url.encodedPath == "/v1/apps/todo/tasks/1" -> respond(
                    """{"id":"1","title":"Mua sua","done":true,"due_at":null,"created_at":"now"}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.toggle(TodoTaskOut(id = "1", title = "Mua sua", done = false, dueAt = null, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, data(vm).value.tasks.single().done)
    }

    @Test
    fun `setting and clearing a deadline send due_at and update the task in place`() = runTest(dispatcher) {
        val dueAt = "2026-09-14T10:45:00Z"
        val patchBodies = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get -> respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Patch -> {
                    val body = (request.body as TextContent).text
                    patchBodies += body
                    val responseDueAt = if (Json.parseToJsonElement(body).jsonObject["due_at"] == JsonNull) {
                        "null"
                    } else {
                        "\"$dueAt\""
                    }
                    respond(
                        """{"id":"1","title":"Mua sua","done":false,"due_at":$responseDueAt,"created_at":"now"}""",
                        HttpStatusCode.OK,
                        JSON_HEADERS,
                    )
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        val task = data(vm).value.tasks.single()

        vm.setDueAt(task, dueAt)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(dueAt, data(vm).value.tasks.single().dueAt)

        vm.setDueAt(data(vm).value.tasks.single(), null)
        dispatcher.scheduler.advanceUntilIdle()
        assertNull(data(vm).value.tasks.single().dueAt)
        assertEquals(dueAt, Json.parseToJsonElement(patchBodies[0]).jsonObject.getValue("due_at").jsonPrimitive.content)
        assertEquals(JsonNull, Json.parseToJsonElement(patchBodies[1]).jsonObject.getValue("due_at"))
    }

    @Test
    fun `a failed toggle over a loaded list surfaces the error without losing the list`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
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

        vm.toggle(TodoTaskOut(id = "1", title = "Mua sua", done = false, dueAt = null, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        // "error line, list intact" is two clauses. A catch that only guards the second
        // (e.g. `if (it is ScreenState.Data) it else it.failing(...)`, dropping the message
        // rather than attaching it) would leave the list assertion alone green while
        // silently swallowing the failure -- this is the row that catches exactly that.
        assertEquals("Mua sua", data(vm).value.tasks.single().title)
        assertEquals(R.string.todo_task_not_found, data(vm).error!!.res)
        // An action's failure is not a reload: the snackbar must not offer Retry.
        assertFalse(data(vm).reloadFailed)

        vm.errorShown()
        assertNull(data(vm).error)
        assertEquals("Mua sua", data(vm).value.tasks.single().title)
    }

    @Test
    fun `a failed refresh over a loaded list is a reload failure`() = runTest(dispatcher) {
        var call = 0
        val http = platformHttp(dispatcher) {
            call++
            if (call == 1) {
                respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            } else {
                respond("", HttpStatusCode.InternalServerError)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(data(vm).reloadFailed)
        assertNotNull(data(vm).error)
    }

    @Test
    fun `a failed add over a loaded list is an action failure, not a reload failure`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            } else {
                respond("", HttpStatusCode.InternalServerError)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.add("Mua banh")
        dispatcher.scheduler.advanceUntilIdle()

        assertNotNull(data(vm).error)
        assertFalse(data(vm).reloadFailed)
    }

    @Test
    fun `a failed loadMore over a loaded list is an action failure, not a reload failure`() = runTest(dispatcher) {
        var call = 0
        val http = platformHttp(dispatcher) {
            call++
            if (call == 1) {
                respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":false,"due_at":null,"created_at":"now"}],"next_cursor":"c1"}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            } else {
                respond("", HttpStatusCode.InternalServerError)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()

        assertNotNull(data(vm).error)
        assertFalse(data(vm).reloadFailed)
    }

    @Test
    fun `remove deletes a task from the list`() = runTest(dispatcher) {
        var deleted = false
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/apps/todo/tasks" -> respond(
                    """{"items":[{"id":"1","title":"Mua sua","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Delete && request.url.encodedPath == "/v1/apps/todo/tasks/1" -> {
                    deleted = true
                    respond("", HttpStatusCode.NoContent)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.remove(TodoTaskOut(id = "1", title = "Mua sua", done = false, dueAt = null, createdAt = "now"))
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

        vm.toggle(TodoTaskOut(id = "missing", title = "Ghost", done = false, dueAt = null, createdAt = "now"))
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
                    """{"items":[{"id":"1","title":"a","done":false,"due_at":null,"created_at":"2026-09-02T10:00:02+00:00"}],"next_cursor":"c1"}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                "c1" -> respond(
                    """{"items":[{"id":"2","title":"b","done":false,"due_at":null,"created_at":"2026-09-02T10:00:01+00:00"}],"next_cursor":null}""",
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

    @Test
    fun `a page response whose cursor chain a refresh replaced is dropped`() = runTest(dispatcher) {
        // Not merged: the refreshed first page is what the user is looking at, and
        // appending a page from the superseded chain leaves a hole -- page two missing
        // for the session, and the next Load more skipping it.
        val loadMoreGate = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) { request ->
            val cursor = request.url.parameters["cursor"]
            when (cursor) {
                null -> respond(
                    """{"items":[{"id":"1","title":"a","done":false,"due_at":null,"created_at":"now"}],"next_cursor":"c2"}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                "c2" -> respond(
                    """{"items":[{"id":"2","title":"b","done":false,"due_at":null,"created_at":"now"}],"next_cursor":"c3"}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                "c3" -> {
                    // Held back so the refresh issued right after this request goes out
                    // gets to land first and reset the cursor chain before this response
                    // arrives.
                    loadMoreGate.await()
                    respond(
                        """{"items":[{"id":"3","title":"c","done":false,"due_at":null,"created_at":"now"}],"next_cursor":"c4"}""",
                        HttpStatusCode.OK,
                        JSON_HEADERS,
                    )
                }
                else -> error("unexpected cursor $cursor")
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()
        // Setup checkpoint, before the race: both pages loaded and the cursor sits at
        // "c3" -- a guard that mis-fires on this ordinary load-more too (not only the
        // racy one below) shows up right here instead of hiding behind the race.
        assertEquals(listOf("1", "2"), data(vm).value.tasks.map { it.id })
        assertTrue(data(vm).value.hasMore)

        // loadMore's request goes out and parks on the gate before the refresh even starts.
        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()
        // The refresh's own request has no gate, so it lands fully -- resetting the cursor
        // chain -- while loadMore's response is still held back.
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        loadMoreGate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("1"), data(vm).value.tasks.map { it.id })
        assertTrue(data(vm).value.hasMore)
    }
}

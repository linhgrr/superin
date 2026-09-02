package com.superin.apps.todo

import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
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

// Real serialization + real HTTP wire format, driven by a Ktor MockEngine through the real
// PlatformHttp/TodoApiImpl (see StoreViewModelTest.kt in :app, which this mirrors) instead of a
// hand-built client that only claimed to mirror PlatformHttp's config.
private val JSON_HEADERS = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

// MockEngine dispatches request handling on its own dispatcher by default (a real,
// non-virtual dispatcher). Pinning it to the same TestDispatcher used by runTest keeps the
// whole request/response round trip on virtual time, so advanceUntilIdle() is deterministic
// instead of racing a real background thread.
private fun platformHttp(dispatcher: CoroutineDispatcher, handler: MockRequestHandler): PlatformHttp {
    val engine = MockEngine(
        MockEngineConfig().apply {
            addHandler(handler)
            this.dispatcher = dispatcher
        },
    )
    return PlatformHttp(baseUrl = "http://localhost", deviceId = "test-device-id", engine = engine)
}

@OptIn(ExperimentalCoroutinesApi::class)
class TodoViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `refresh loads the task list from a real json response`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/v1/apps/todo/tasks", request.url.encodedPath)
            respond(
                """[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}]""",
                HttpStatusCode.OK,
                JSON_HEADERS,
            )
        }
        val vm = TodoViewModel(TodoApiImpl(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, vm.tasks.value.size)
        assertEquals("Mua sua", vm.tasks.value.single().title)
        assertNull(vm.error.value)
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
                        """[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}]"""
                    } else {
                        "[]"
                    },
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApiImpl(http))

        vm.add("Mua sua")
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(created)
        assertEquals(1, vm.tasks.value.size)
        assertNull(vm.error.value)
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
                    """[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}]""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApiImpl(http))
        var onSuccessCalled = false

        vm.add("Mua sua") { onSuccessCalled = true }
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(onSuccessCalled)
    }

    @Test
    fun `add does not invoke onSuccess when create fails`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) {
            respond("""{"error":{"code":"internal_error","params":{}}}""", HttpStatusCode.InternalServerError, JSON_HEADERS)
        }
        val vm = TodoViewModel(TodoApiImpl(http))
        var onSuccessCalled = false

        vm.add("Mua sua") { onSuccessCalled = true }
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(onSuccessCalled.not())
        assertEquals("Máy chủ đang gặp sự cố.", vm.error.value)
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
                    """[{"id":"1","title":"Mua sua","done":$done,"created_at":"now"}]""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApiImpl(http))

        vm.toggle(TodoTaskOut(id = "1", title = "Mua sua", done = false, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(done)
        assertEquals(true, vm.tasks.value.single().done)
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
                    if (deleted) "[]" else """[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}]""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApiImpl(http))

        vm.remove(TodoTaskOut(id = "1", title = "Mua sua", done = false, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(deleted)
        assertEquals(0, vm.tasks.value.size)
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
        val vm = TodoViewModel(TodoApiImpl(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        // PlatformHttp's response validator turns the 403 into an ApiException carrying the
        // parsed error code, rather than the response being silently swallowed and treated as
        // an empty task list.
        assertEquals("Ứng dụng chưa được cài đặt.", vm.error.value)
        assertEquals(0, vm.tasks.value.size)
    }

    @Test
    fun `toggle surfaces a 404 task_not_found as the mapped not-found message`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Patch && request.url.encodedPath == "/v1/apps/todo/tasks/missing" ->
                    respond(
                        """{"error":{"code":"task_not_found","params":{}}}""",
                        HttpStatusCode.NotFound,
                        JSON_HEADERS,
                    )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApiImpl(http))

        vm.toggle(TodoTaskOut(id = "missing", title = "Ghost", done = false, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        // Asserts the mapped Vietnamese message from ErrorMessages.kt, not the raw
        // ApiException text — that's the whole point of the shared mapping.
        assertEquals("Không tìm thấy.", vm.error.value)
    }
}

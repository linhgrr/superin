package com.superin.apps.todo

import com.superin.apps.todo.generated.TodoTaskOut
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// Real serialization + real HTTP wire format, driven by a Ktor MockEngine through the real
// TodoApiImpl (see StoreViewModelTest.kt in :app, which this mirrors). TodoApiImpl exposes an
// internal(client: HttpClient) constructor precisely so this test can exercise the production
// class instead of a hand-mocked TodoApi.
private val JSON_HEADERS = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

// MockEngine dispatches request handling on its own dispatcher by default (a real,
// non-virtual dispatcher). Pinning it to the same TestDispatcher used by runTest keeps the
// whole request/response round trip on virtual time, so advanceUntilIdle() is deterministic
// instead of racing a real background thread.
private fun httpClient(dispatcher: CoroutineDispatcher, handler: MockRequestHandler): HttpClient =
    HttpClient(MockEngine) {
        // Mirrors PlatformHttp's client config exactly (expectSuccess included) so this test
        // exercises the same non-2xx-throws behavior the real client has.
        expectSuccess = true
        engine {
            addHandler(handler)
            this.dispatcher = dispatcher
        }
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        defaultRequest {
            url("http://localhost")
            contentType(ContentType.Application.Json)
        }
    }

@OptIn(ExperimentalCoroutinesApi::class)
class TodoViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `refresh loads the task list from a real json response`() = runTest(dispatcher) {
        val client = httpClient(dispatcher) { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/v1/apps/todo/tasks", request.url.encodedPath)
            respond(
                """[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}]""",
                HttpStatusCode.OK,
                JSON_HEADERS,
            )
        }
        val vm = TodoViewModel(TodoApiImpl(client))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, vm.tasks.value.size)
        assertEquals("Mua sua", vm.tasks.value.single().title)
        assertNull(vm.error.value)
    }

    @Test
    fun `add posts a new task then reloads the list`() = runTest(dispatcher) {
        var created = false
        val client = httpClient(dispatcher) { request ->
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
        val vm = TodoViewModel(TodoApiImpl(client))

        vm.add("Mua sua")
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(created)
        assertEquals(1, vm.tasks.value.size)
        assertNull(vm.error.value)
    }

    @Test
    fun `toggle marks a task done then reloads the list`() = runTest(dispatcher) {
        var done = false
        val client = httpClient(dispatcher) { request ->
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
        val vm = TodoViewModel(TodoApiImpl(client))

        vm.toggle(TodoTaskOut(id = "1", title = "Mua sua", done = false, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(done)
        assertEquals(true, vm.tasks.value.single().done)
    }

    @Test
    fun `remove deletes a task then reloads the list`() = runTest(dispatcher) {
        var deleted = false
        val client = httpClient(dispatcher) { request ->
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
        val vm = TodoViewModel(TodoApiImpl(client))

        vm.remove(TodoTaskOut(id = "1", title = "Mua sua", done = false, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(deleted)
        assertEquals(0, vm.tasks.value.size)
    }

    @Test
    fun `refresh surfaces a 403 app_not_installed as an error`() = runTest(dispatcher) {
        val client = httpClient(dispatcher) {
            respond(
                """{"detail":{"code":"app_not_installed"}}""",
                HttpStatusCode.Forbidden,
                JSON_HEADERS,
            )
        }
        val vm = TodoViewModel(TodoApiImpl(client))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        // With expectSuccess = true (PlatformHttp), a 403 raises a Ktor ResponseException
        // rather than being silently swallowed and treated as an empty task list.
        assertEquals("Ứng dụng chưa được cài đặt.", vm.error.value)
        assertEquals(0, vm.tasks.value.size)
    }

    @Test
    fun `toggle surfaces a 404 task_not_found as the mapped not-found message`() = runTest(dispatcher) {
        val client = httpClient(dispatcher) { request ->
            when {
                request.method == HttpMethod.Patch && request.url.encodedPath == "/v1/apps/todo/tasks/missing" ->
                    respond(
                        """{"detail":"task_not_found"}""",
                        HttpStatusCode.NotFound,
                        JSON_HEADERS,
                    )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApiImpl(client))

        vm.toggle(TodoTaskOut(id = "missing", title = "Ghost", done = false, createdAt = "now"))
        dispatcher.scheduler.advanceUntilIdle()

        // Asserts the mapped Vietnamese message from ErrorMessages.kt, not the raw
        // ResponseException text — that's the whole point of the shared mapping.
        assertEquals("Không tìm thấy.", vm.error.value)
    }
}

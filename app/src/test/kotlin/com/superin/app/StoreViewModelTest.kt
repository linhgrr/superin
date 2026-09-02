package com.superin.app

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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// Real serialization + real HTTP wire format, driven by a Ktor MockEngine instead of a
// hand-mocked StoreApi. StoreApiImpl exposes an internal(client: HttpClient) constructor
// (see PlatformApiImpl.kt) precisely so this test can exercise the production class.
private val JSON_HEADERS = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

private const val LIST_BODY_NOT_INSTALLED =
    """[{"id":"todo","name":"todo","description":"","icon":"x","premium":false,"installed":false}]"""
private const val LIST_BODY_INSTALLED =
    """[{"id":"todo","name":"todo","description":"","icon":"x","premium":false,"installed":true}]"""

// MockEngine dispatches request handling on its own dispatcher by default (a real,
// non-virtual dispatcher). Pinning it to the same TestDispatcher used by runTest keeps
// the whole request/response round trip on virtual time, so advanceUntilIdle() is
// deterministic instead of racing a real background thread.
private fun httpClient(dispatcher: CoroutineDispatcher, handler: MockRequestHandler): HttpClient =
    HttpClient(MockEngine) {
        // Mirrors PlatformHttp's client config exactly (expectSuccess included) so this
        // test exercises the same non-2xx-throws behavior the real client has.
        expectSuccess = true
        engine {
            addHandler(handler)
            this.dispatcher = dispatcher
        }
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        defaultRequest { url("http://localhost") }
    }

@OptIn(ExperimentalCoroutinesApi::class)
class StoreViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `refresh loads catalog from real json response`() = runTest(dispatcher) {
        val client = httpClient(dispatcher) { request ->
            assertEquals("/v1/store/apps", request.url.encodedPath)
            respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = StoreViewModel(StoreApiImpl(client))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state is StoreState.Data)
        assertEquals(false, (state as StoreState.Data).apps.single().installed)
    }

    @Test
    fun `refresh surfaces a server error as StoreState Error`() = runTest(dispatcher) {
        val client = httpClient(dispatcher) {
            respond("not json", HttpStatusCode.InternalServerError, JSON_HEADERS)
        }
        val vm = StoreViewModel(StoreApiImpl(client))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.state.value is StoreState.Error)
    }

    @Test
    fun `install surfaces a non-2xx status as StoreState Error`() = runTest(dispatcher) {
        val client = httpClient(dispatcher) { request ->
            when {
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/store/apps/todo/install" ->
                    respond("""{"detail":"unknown_app"}""", HttpStatusCode.NotFound, JSON_HEADERS)
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/store/apps" -> respond(
                    LIST_BODY_NOT_INSTALLED,
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = StoreViewModel(StoreApiImpl(client))

        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        // With expectSuccess = true (PlatformHttp), a 404 raises a Ktor ResponseException
        // rather than being silently swallowed and treated as a successful install.
        val state = vm.state.value
        assertTrue("expected StoreState.Error but was $state", state is StoreState.Error)
    }

    @Test
    fun `install posts to the server then refreshes the catalog`() = runTest(dispatcher) {
        var installCalled = false
        val client = httpClient(dispatcher) { request ->
            when {
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/store/apps/todo/install" -> {
                    installCalled = true
                    respond("", HttpStatusCode.NoContent)
                }
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/store/apps" -> respond(
                    if (installCalled) LIST_BODY_INSTALLED else LIST_BODY_NOT_INSTALLED,
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = StoreViewModel(StoreApiImpl(client))

        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(installCalled)
        val state = vm.state.value as StoreState.Data
        assertEquals(true, state.apps.single().installed)
    }
}

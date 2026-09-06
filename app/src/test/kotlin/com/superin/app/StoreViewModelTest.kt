package com.superin.app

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

private const val LIST_BODY_NOT_INSTALLED =
    """[{"id":"todo","name":"todo","description":"","icon":"x","premium":false,"installed":false}]"""
private const val LIST_BODY_INSTALLED =
    """[{"id":"todo","name":"todo","description":"","icon":"x","premium":false,"installed":true}]"""

@OptIn(ExperimentalCoroutinesApi::class)
class StoreViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `refresh loads catalog from real json response`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            assertEquals("/v1/store/apps", request.url.encodedPath)
            respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = StoreViewModel(StoreApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state is StoreState.Data)
        assertEquals(false, (state as StoreState.Data).apps.single().installed)
    }

    @Test
    fun `refresh surfaces a server error as StoreState Error`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) {
            respond("not json", HttpStatusCode.InternalServerError, JSON_HEADERS)
        }
        val vm = StoreViewModel(StoreApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.state.value is StoreState.Error)
    }

    @Test
    fun `install surfaces a non-2xx status as StoreState Error`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/store/apps/todo/install" ->
                    respond(
                        """{"error":{"code":"unknown_app","params":{}}}""",
                        HttpStatusCode.NotFound,
                        JSON_HEADERS,
                    )
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/store/apps" -> respond(
                    LIST_BODY_NOT_INSTALLED,
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = StoreViewModel(StoreApi(http))

        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        // PlatformHttp's response validator turns the 404 into an ApiException carrying the
        // parsed error code, rather than the response being silently swallowed and treated as
        // a successful install.
        val state = vm.state.value
        assertTrue("expected StoreState.Error but was $state", state is StoreState.Error)
        // The fixture above carries a real `unknown_app` envelope, not just a bare 404 — assert
        // the resource id toUserMessage() maps it to, so that fixture is actually load-bearing.
        // A plain JVM unit test cannot render string resources, so this compares the id, never
        // rendered text.
        assertEquals(
            com.superin.platform.sdk.R.string.superin_error_unknown_app,
            (state as StoreState.Error).message.res,
        )
    }

    @Test
    fun `install posts to the server then refreshes the catalog`() = runTest(dispatcher) {
        var installCalled = false
        val http = platformHttp(dispatcher) { request ->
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
        val vm = StoreViewModel(StoreApi(http))

        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(installCalled)
        val state = vm.state.value as StoreState.Data
        assertEquals(true, state.apps.single().installed)
    }

    @Test
    fun `a second install of the same app while one is in flight is ignored`() = runTest(dispatcher) {
        var installCalls = 0
        val http = platformHttp(dispatcher) { request ->
            when {
                request.url.encodedPath == "/v1/store/apps/todo/install" -> {
                    installCalls++
                    respond("", HttpStatusCode.NoContent)
                }
                else -> respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = StoreViewModel(StoreApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.install("todo")
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        // Two taps, one request: otherwise the two responses race and the
        // list can settle on the pre-install state.
        assertEquals(1, installCalls)
    }

    @Test
    fun `installing one app does not block installing another`() = runTest(dispatcher) {
        // The guard must be per app id, not a global lock, or the UI feels broken.
        val installs = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath.endsWith("/install")) {
                installs += request.url.encodedPath
                respond("", HttpStatusCode.NoContent)
            } else {
                respond(
                    """[{"id":"todo","name":"todo","description":"","icon":"x","premium":false,"installed":false},{"id":"notes","name":"notes","description":"","icon":"x","premium":false,"installed":false}]""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            }
        }
        val vm = StoreViewModel(StoreApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.install("todo")
        vm.install("notes")
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, installs.size)
    }

    @Test
    fun `pending exposes the app id while its install is in flight`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath.endsWith("/install")) {
                respond("", HttpStatusCode.NoContent)
            } else {
                respond("[]", HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = StoreViewModel(StoreApi(http))

        vm.install("todo")
        // Before the coroutine completes, the UI needs to know to disable the button.
        assertTrue("todo" in vm.pending.value)
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.pending.value.isEmpty())
    }

    @Test
    fun `overlapping refreshes do not stack`() = runTest(dispatcher) {
        var listCalls = 0
        val http = platformHttp(dispatcher) {
            listCalls++
            respond("[]", HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = StoreViewModel(StoreApi(http))

        vm.refresh()
        vm.refresh()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        // The newest refresh wins; the earlier ones are cancelled rather
        // than all three landing in an arbitrary order.
        assertEquals(1, listCalls)
    }

    @Test
    fun `entitledAppIds is null until the catalog answers, then holds the installed ids`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { respond(LIST_BODY_INSTALLED, HttpStatusCode.OK, JSON_HEADERS) }
        val vm = StoreViewModel(StoreApi(http))

        // Null, not emptySet: routeForCard falls back when entitlement is unknown, and
        // conflating the two would treat every app as uninstalled while the request is
        // merely in flight.
        assertNull(vm.entitledAppIds.value)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(setOf("todo"), vm.entitledAppIds.value)
    }

    @Test
    fun `entitledAppIds excludes an app that is in the catalog but not installed`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS) }
        val vm = StoreViewModel(StoreApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        // Empty, not null: the catalog answered, and it said nothing is entitled.
        assertEquals(emptySet<String>(), vm.entitledAppIds.value)
    }

    @Test
    fun `entitledAppIds stays null when the catalog request fails`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { respond("", HttpStatusCode.InternalServerError, JSON_HEADERS) }
        val vm = StoreViewModel(StoreApi(http))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.state.value is StoreState.Error)
        assertNull(vm.entitledAppIds.value)
    }
}

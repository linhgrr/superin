package com.superin.platform.sdk

import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

private val JSON = headersOf(HttpHeaders.ContentType, "application/json")

// A plugin route -- where server/main.py mounts every plugin router, and the only prefix
// whose entitlement refusal is about an app rather than about the host's own store call.
private const val PLUGIN_PATH = "/v1/apps/todo/tasks"

class PlatformHttpTest {
    @Test
    fun `attaches the bearer access token on every request`() {
        var seenAuth: String? = null
        val http = platformHttp(store = InMemoryTokenStore(TokenPair("acc", "ref"))) { req ->
            seenAuth = req.headers[HttpHeaders.Authorization]
            respond("{}", HttpStatusCode.OK, JSON)
        }
        kotlinx.coroutines.runBlocking { http.client.get("/whatever") }
        assertEquals("Bearer acc", seenAuth)
    }

    @Test
    fun `attaches a JSON content type to every request`() {
        var seenContentType: String? = null
        val http = platformHttp(store = InMemoryTokenStore(TokenPair("a", "r"))) { req ->
            seenContentType = req.headers[HttpHeaders.ContentType]
            respond("{}", HttpStatusCode.OK, JSON)
        }
        kotlinx.coroutines.runBlocking { http.client.get("/whatever") }
        assertEquals("application/json", seenContentType)
    }

    @Test(expected = ApiException::class)
    fun `raises instead of returning a non-2xx response`() {
        val http = platformHttp(store = InMemoryTokenStore(TokenPair("a", "r"))) {
            respond("", HttpStatusCode.InternalServerError)
        }
        kotlinx.coroutines.runBlocking { http.client.get("/whatever") }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `refreshes on 401 then retries the original request`() = runTest {
        val store = InMemoryTokenStore(TokenPair("stale", "refresh-1"))
        var refreshCalls = 0
        val authHeaders = mutableListOf<String?>()
        val http = platformHttp(store = store, dispatcher = StandardTestDispatcher(testScheduler)) { req ->
            when {
                req.url.encodedPath.endsWith("/v1/auth/refresh") -> {
                    refreshCalls++
                    respond("""{"access_token":"fresh","refresh_token":"refresh-2"}""", HttpStatusCode.OK, JSON)
                }
                else -> {
                    authHeaders += req.headers[HttpHeaders.Authorization]
                    if (authHeaders.last() == "Bearer stale") {
                        respond(
                            """{"error":{"code":"invalid_token"}}""",
                            HttpStatusCode.Unauthorized,
                            headersOf(HttpHeaders.WWWAuthenticate, "Bearer"),
                        )
                    } else {
                        respond("{}", HttpStatusCode.OK, JSON)
                    }
                }
            }
        }
        http.client.get("/protected")
        assertEquals(1, refreshCalls)
        assertEquals(listOf("Bearer stale", "Bearer fresh"), authHeaders)
        assertEquals("fresh", store.load()?.accessToken)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test(expected = ApiException::class)
    fun `clears the store and surfaces the error when refresh fails`() = runTest {
        val store = InMemoryTokenStore(TokenPair("stale", "reused"))
        val http = platformHttp(store = store, dispatcher = StandardTestDispatcher(testScheduler)) { req ->
            if (req.url.encodedPath.endsWith("/v1/auth/refresh")) {
                respond(
                    """{"error":{"code":"token_reuse_detected"}}""",
                    HttpStatusCode.Unauthorized,
                    headersOf(HttpHeaders.WWWAuthenticate, "Bearer"),
                )
            } else {
                respond(
                    """{"error":{"code":"invalid_token"}}""",
                    HttpStatusCode.Unauthorized,
                    headersOf(HttpHeaders.WWWAuthenticate, "Bearer"),
                )
            }
        }
        try {
            http.client.get("/protected")
        } finally {
            assertFalse(store.isSignedIn.value) // store cleared on the failed refresh
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `an entitlement refusal on a plugin route signals the host, on either code`() = runTest {
        // Both codes are the server -- the authority, since it re-reads the UserApp row and
        // live premium state on every plugin request -- telling this client its own picture
        // is stale. `app_not_installed` is an uninstall the client has not seen (its own,
        // or another device's); `premium_required` is a subscription that lapsed under it.
        assertEquals(1, signalsFor("app_not_installed", HttpStatusCode.Forbidden, PLUGIN_PATH))
        assertEquals(1, signalsFor("premium_required", HttpStatusCode.Forbidden, PLUGIN_PATH))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the same refusal on the host's own store route signals nothing`() = runTest {
        // `POST /v1/store/apps/{id}/install` answers `premium_required` when the user taps
        // Install on a premium app they have not bought, and the Store offers that tap with
        // only a badge to warn them. Signalling there made the host reload its catalogue,
        // and a reload clears the inline error -- so the one tap that most needs an
        // explanation showed a spinner and nothing else. A failed install also cannot have
        // changed what the catalogue says.
        assertEquals(0, signalsFor("premium_required", HttpStatusCode.Forbidden, "/v1/store/apps/notes/install"))
        assertEquals(0, signalsFor("app_not_installed", HttpStatusCode.Forbidden, "/v1/store/apps/notes/install"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `an error that says nothing about entitlement signals nothing`() = runTest {
        // Branching on the code and not the status is what keeps this narrow: 403 also
        // carries plain `forbidden`, and without the distinction every rate limit and
        // every backend hiccup would turn one failed request into two.
        assertEquals(0, signalsFor("rate_limited", HttpStatusCode.TooManyRequests, PLUGIN_PATH))
        assertEquals(0, signalsFor("forbidden", HttpStatusCode.Forbidden, PLUGIN_PATH))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun TestScope.signalsFor(code: String, status: HttpStatusCode, path: String): Int {
        val http = platformHttp(
            store = InMemoryTokenStore(TokenPair("a", "r")),
            dispatcher = StandardTestDispatcher(testScheduler),
        ) {
            respond("""{"error":{"code":"$code"}}""", status, JSON)
        }
        var signals = 0
        // Subscribed before the request goes out: the flow replays nothing, so a signal
        // emitted while no one is collecting is gone rather than queued for whoever
        // subscribes next -- which is the property that keeps a late subscriber from being
        // told about a rejection that has already been reconciled.
        val collector = launch { http.entitlementRejected.collect { signals++ } }
        testScheduler.runCurrent()
        try {
            http.client.get(path)
        } catch (expected: ApiException) {
            // Thrown as before -- the signal is emitted on the way to throwing, so every
            // existing caller still sees the failure it already handled.
        }
        testScheduler.advanceUntilIdle()
        collector.cancel()
        return signals
    }

    private fun platformHttp(
        store: TokenStore,
        dispatcher: CoroutineDispatcher? = null,
        handler: MockRequestHandler,
    ): PlatformHttp {
        val engine = MockEngine(
            MockEngineConfig().apply {
                addHandler(handler)
                if (dispatcher != null) this.dispatcher = dispatcher
            },
        )
        return PlatformHttp(baseUrl = "http://localhost", tokenStore = store, engine = engine)
    }
}

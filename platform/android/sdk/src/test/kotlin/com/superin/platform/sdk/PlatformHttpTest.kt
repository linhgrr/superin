package com.superin.platform.sdk

import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private val JSON = headersOf(HttpHeaders.ContentType, "application/json")

// A plugin route -- where server/main.py mounts every plugin router, and the only prefix
// whose entitlement refusal is about an app rather than about the host's own store call.
private const val PLUGIN_PATH = "/v1/apps/todo/tasks"

// The shape that makes a cross-account replay matter rather than merely leak: a write
// the previous account asked for, landing on whoever is signed in now.
private const val MUTATION_PATH = "/v1/apps/todo/tasks/1/done"

private fun MockRequestHandleScope.unauthorized() = respond(
    """{"error":{"code":"invalid_token"}}""",
    HttpStatusCode.Unauthorized,
    headersOf(HttpHeaders.WWWAuthenticate, "Bearer"),
)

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
    fun `temporary refresh failure keeps the session for a later retry`() = runTest {
        val pair = TokenPair("stale", "refresh")
        val store = InMemoryTokenStore(pair)
        val http = platformHttp(store, StandardTestDispatcher(testScheduler)) { req ->
            if (req.url.encodedPath.endsWith("/v1/auth/refresh")) {
                respond("", HttpStatusCode.ServiceUnavailable)
            } else {
                respond(
                    """{"error":{"code":"invalid_token"}}""",
                    HttpStatusCode.Unauthorized,
                    headersOf(HttpHeaders.WWWAuthenticate, "Bearer"),
                )
            }
        }

        runCatching { http.client.get("/protected") }

        assertEquals(pair, store.load())
        assertTrue(store.isSignedIn.value)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test(expected = ApiException::class)
    fun `a stale request fails without overwriting or replaying against a switched account`() = runTest {
        val old = TokenPair("old-access", "old-refresh")
        val newer = TokenPair("new-access", "new-refresh")
        val store = InMemoryTokenStore(old)
        val http = platformHttp(store, StandardTestDispatcher(testScheduler)) { req ->
            when {
                req.url.encodedPath.endsWith("/v1/auth/refresh") -> {
                    store.save(newer)
                    respond(
                        """{"access_token":"refreshed-old","refresh_token":"refreshed-old-r"}""",
                        HttpStatusCode.OK,
                        JSON,
                    )
                }
                req.headers[HttpHeaders.Authorization] == "Bearer old-access" ->
                    respond(
                        """{"error":{"code":"invalid_token"}}""",
                        HttpStatusCode.Unauthorized,
                        headersOf(HttpHeaders.WWWAuthenticate, "Bearer"),
                    )
                else -> respond("{}", HttpStatusCode.OK, JSON)
            }
        }

        try {
            http.client.get("/protected")
        } finally {
            // Retrying the old account's request with the new account's token could apply
            // a mutation to the wrong user. Preserve the new session, but fail this request.
            assertEquals(newer, store.load())
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a request signed by one account is never retried as the account that replaced it`() = runTest {
        // The switch lands BEFORE the 401 comes back, which is the case the "during
        // refresh" test above does not reach: by the time Auth asks for a refresh the
        // store holds B in good standing, so refreshing succeeds and the retry would
        // carry B's bearer on a write A asked for.
        val store = InMemoryTokenStore(TokenPair("a-access", "a-refresh"))
        val sent = mutableListOf<String?>()
        var refreshCalls = 0
        val http = platformHttp(store, StandardTestDispatcher(testScheduler)) { req ->
            if (req.url.encodedPath.endsWith("/v1/auth/refresh")) {
                refreshCalls++
                respond("""{"access_token":"b-access-2","refresh_token":"b-refresh-2"}""", HttpStatusCode.OK, JSON)
            } else {
                sent += req.headers[HttpHeaders.Authorization]
                // Sign out, sign in as B, all while this write is on the wire.
                store.clear()
                store.save(TokenPair("b-access", "b-refresh"))
                unauthorized()
            }
        }

        var failure: Throwable? = null
        try {
            http.client.get(MUTATION_PATH)
        } catch (e: ApiException) {
            failure = e
        }

        assertTrue(failure is ApiException)
        assertEquals(401, (failure as ApiException).httpStatus)
        // B never saw A's write, and B's refresh token was not spent building a retry
        // that could not be sent anyway.
        assertEquals(listOf("Bearer a-access"), sent)
        assertEquals(0, refreshCalls)
        assertEquals(TokenPair("b-access", "b-refresh"), store.load())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a 401 that reuses another coroutine's refresh is still not replayed cross-account`() = runTest {
        // Ktor's AuthTokenHolder has a version optimisation: a second 401 whose old
        // tokens no longer match the holder's current value skips `refreshTokens`
        // altogether and reuses whatever the first refresh produced (verified against
        // the installed 3.5.2 bytecode). A guard that lived only in that callback would
        // therefore miss exactly this interleaving, which is why the binding is checked
        // on every send instead.
        val store = InMemoryTokenStore(TokenPair("a-access", "a-refresh"))
        val holdA = CompletableDeferred<Unit>()
        val holdRefresh = CompletableDeferred<Unit>()
        val sent = mutableListOf<String>()
        var refreshCalls = 0
        val http = platformHttp(store, StandardTestDispatcher(testScheduler)) { req ->
            val auth = req.headers[HttpHeaders.Authorization]
            if (req.url.encodedPath.endsWith("/v1/auth/refresh")) {
                refreshCalls++
                holdRefresh.await()
                respond("""{"access_token":"b-access-2","refresh_token":"b-refresh-2"}""", HttpStatusCode.OK, JSON)
            } else {
                sent += "${req.url.encodedPath} $auth"
                if (auth == "Bearer a-access") holdA.await()
                if (auth == "Bearer b-access-2") respond("{}", HttpStatusCode.OK, JSON) else unauthorized()
            }
        }

        var a: Result<HttpResponse>? = null
        launch { a = runCatching { http.client.get(MUTATION_PATH) } }
        testScheduler.advanceUntilIdle() // A is on the wire under its own session
        store.clear()
        store.save(TokenPair("b-access", "b-refresh"))
        launch { runCatching { http.client.get(PLUGIN_PATH) } }
        testScheduler.advanceUntilIdle() // B 401s and its refresh is in flight
        holdA.complete(Unit) // A's 401 arrives while that refresh is still running
        testScheduler.advanceUntilIdle()
        holdRefresh.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(1, refreshCalls) // A never got a refresh of its own -- it reused B's
        assertTrue(a?.exceptionOrNull() is ApiException)
        assertEquals(
            listOf(
                "$MUTATION_PATH Bearer a-access",
                "$PLUGIN_PATH Bearer b-access",
                "$PLUGIN_PATH Bearer b-access-2",
            ),
            sent,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `rotation inside one session still refreshes, retries and is re-read per request`() = runTest {
        // Rotation is not a session change -- compareAndSet keeps the same sessionId --
        // so the binding must let every one of these through. The second 401 is the part
        // that would break if the binding were on the token rather than the session, and
        // the third request is the one that proves `cacheTokens = false` still holds: it
        // carries the *rotated* access token without a 401 to prompt it.
        val store = InMemoryTokenStore(TokenPair("access-1", "refresh-1"))
        val sent = mutableListOf<String?>()
        var issued = 1
        var accepted = "access-2"
        val http = platformHttp(store, StandardTestDispatcher(testScheduler)) { req ->
            if (req.url.encodedPath.endsWith("/v1/auth/refresh")) {
                issued++
                respond(
                    """{"access_token":"access-$issued","refresh_token":"refresh-$issued"}""",
                    HttpStatusCode.OK,
                    JSON,
                )
            } else {
                val auth = req.headers[HttpHeaders.Authorization]
                sent += auth
                if (auth == "Bearer $accepted") respond("{}", HttpStatusCode.OK, JSON) else unauthorized()
            }
        }

        http.client.get(PLUGIN_PATH)
        accepted = "access-3" // the backend expires the pair the first refresh just issued
        http.client.get(MUTATION_PATH)
        http.client.get(PLUGIN_PATH)

        assertEquals(
            listOf("Bearer access-1", "Bearer access-2", "Bearer access-2", "Bearer access-3", "Bearer access-3"),
            sent,
        )
        assertEquals(TokenPair("access-3", "refresh-3"), store.load())
        assertTrue(store.isSignedIn.value)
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

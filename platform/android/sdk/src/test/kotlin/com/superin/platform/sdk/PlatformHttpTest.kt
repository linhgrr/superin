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
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

private val JSON = headersOf(HttpHeaders.ContentType, "application/json")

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

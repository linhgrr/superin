package com.superin.app.auth

import com.superin.app.JSON_HEADERS
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthServiceTest {
    @Test
    fun `signInWithGoogle posts id token and device id then saves the pair`() = runBlocking {
        var seenPath: String? = null
        var seenDevice: String? = null
        var seenBody: String? = null
        val store = InMemoryTokenStore()
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine { req ->
                seenPath = req.url.encodedPath
                seenDevice = req.headers["X-Device-Id"]
                seenBody = (req.body as io.ktor.http.content.TextContent).text
                respond("""{"access_token":"acc","refresh_token":"ref"}""", HttpStatusCode.OK, JSON_HEADERS)
            },
        )
        authService(http, store).signInWithGoogle("google-id-token", deviceId = "dev-1")

        assertEquals("/v1/auth/google", seenPath)
        assertEquals("dev-1", seenDevice)
        assertTrue(seenBody!!.contains("google-id-token"))
        assertEquals("acc", store.load()?.accessToken)
        assertTrue(store.isSignedIn.value)
    }

    @Test
    fun `logout posts the refresh token and clears the store`() = runBlocking {
        var seenPath: String? = null
        val store = InMemoryTokenStore(com.superin.platform.sdk.generated.TokenPair("acc", "ref"))
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine { req ->
                seenPath = req.url.encodedPath
                respond("", HttpStatusCode.NoContent)
            },
        )
        authService(http, store).logout()

        assertEquals("/v1/auth/logout", seenPath)
        assertFalse(store.isSignedIn.value)
    }

    @Test
    fun `a successful deleteAccount ends the session`() = runBlocking {
        // The counterpart to the test below, and the half that was missing: without it,
        // a deleteAccount that never cleared the store would leave the app holding a
        // live-looking session for an account the server has already destroyed -- so
        // every screen stays up until the next request 401s.
        val store = InMemoryTokenStore(TokenPair("acc", "ref"))
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine { respond("", HttpStatusCode.NoContent) },
        )

        authService(http, store).deleteAccount()

        assertFalse(store.isSignedIn.value)
        assertEquals(null, store.load())
    }

    @Test
    fun `a failed deleteAccount leaves the session intact`() = runBlocking {
        // 500, not 401: a 401 is PlatformHttp's refresh-then-sign-out path, which clears
        // the store regardless of what this method does.
        var seen: Pair<HttpMethod, String>? = null
        val store = InMemoryTokenStore(TokenPair("acc", "ref"))
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine { req ->
                seen = req.method to req.url.encodedPath
                respond("""{"error":{"code":"internal_error"}}""", HttpStatusCode.InternalServerError, JSON_HEADERS)
            },
        )

        // The account is still there, so the caller has to be able to say so -- and the
        // user has to be left with a session to try again with.
        assertTrue(runCatching { authService(http, store).deleteAccount() }.isFailure)
        assertEquals(HttpMethod.Delete to "/v1/account", seen)
        assertTrue(store.isSignedIn.value)
    }

    @Test
    fun `logout clears the store even when the server call fails`() = runBlocking {
        val store = InMemoryTokenStore(com.superin.platform.sdk.generated.TokenPair("acc", "ref"))
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine { respond("", HttpStatusCode.Unauthorized) },
        )
        authService(http, store).logout()

        assertFalse(store.isSignedIn.value)
        assertEquals(null, store.load())
    }

    @Test
    fun `logout cannot clear an account switched in flight`() = runBlocking {
        val old = TokenPair("old", "old-r")
        val newer = TokenPair("new", "new-r")
        val store = InMemoryTokenStore(old)
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine {
                store.save(newer)
                respond("", HttpStatusCode.NoContent)
            },
        )

        authService(http, store).logout()

        assertEquals(newer, store.load())
    }

    @Test
    fun `logout clears its session when that sessions token rotates in flight`() = runBlocking {
        val store = InMemoryTokenStore(TokenPair("old", "old-r"))
        val session = checkNotNull(store.snapshot())
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine {
                assertTrue(store.compareAndSet(session, TokenPair("rotated", "rotated-r")))
                respond("", HttpStatusCode.NoContent)
            },
        )

        authService(http, store).logout()

        assertNull(store.load())
    }

    @Test
    fun `successful sign-in invokes the push registration hook after saving tokens`() = runBlocking {
        val store = InMemoryTokenStore()
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine {
                respond("""{"access_token":"acc","refresh_token":"ref"}""", HttpStatusCode.OK, JSON_HEADERS)
            },
        )
        var hookSawSignedInStore = false

        authService(
            http = http,
            store = store,
            onSignedIn = { hookSawSignedInStore = store.isSignedIn.value },
        ).signInWithGoogle("google-id-token", deviceId = null)

        assertTrue(hookSawSignedInStore)
    }

    @Test
    fun `logout invokes device unregistration before clearing the session`() = runBlocking {
        val store = InMemoryTokenStore(TokenPair("acc", "ref"))
        val events = mutableListOf<String>()
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine {
                events += "server logout"
                respond("", HttpStatusCode.NoContent)
            },
        )

        authService(
            http = http,
            store = store,
            beforeLogout = {
                assertTrue(store.isSignedIn.value)
                events += "device unregister"
            },
        ).logout()

        assertEquals(listOf("device unregister", "server logout"), events)
        assertFalse(store.isSignedIn.value)
    }

    private fun authService(
        http: PlatformHttp,
        store: InMemoryTokenStore,
        onSignedIn: () -> Unit = {},
        beforeLogout: suspend () -> Unit = {},
    ): AuthService = AuthService(
        http = http,
        tokenStore = store,
        onSignedIn = onSignedIn,
        beforeLogout = beforeLogout,
    )
}

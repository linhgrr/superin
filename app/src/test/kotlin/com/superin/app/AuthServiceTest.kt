package com.superin.app

import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.TokenPair

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private val JSON = headersOf(HttpHeaders.ContentType, "application/json")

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
                respond("""{"access_token":"acc","refresh_token":"ref"}""", HttpStatusCode.OK, JSON)
            },
        )
        AuthService(http, store).signInWithGoogle("google-id-token", deviceId = "dev-1")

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
        AuthService(http, store).logout()

        assertEquals("/v1/auth/logout", seenPath)
        assertFalse(store.isSignedIn.value)
    }

    @Test
    fun `logout clears the store even when the server call fails`() = runBlocking {
        val store = InMemoryTokenStore(com.superin.platform.sdk.generated.TokenPair("acc", "ref"))
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine { respond("", HttpStatusCode.Unauthorized) },
        )
        AuthService(http, store).logout()

        assertFalse(store.isSignedIn.value)
        assertEquals(null, store.load())
    }
}

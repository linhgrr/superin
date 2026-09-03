package com.superin.platform.sdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

// Exercises the real PlatformHttp over a MockEngine, injected as an instance via PlatformHttp's
// `engine` parameter (see PlatformHttp.kt), instead of a hand-built "mirror" client.
//
// Before this test existed, nothing anywhere asserted PlatformHttp attaches X-Device-Id, and the
// contentType(...) / expectSuccess = true lines were pinned only by two independently
// hand-built Ktor clients in StoreViewModelTest / TodoViewModelTest that claimed to mirror
// PlatformHttp but had already drifted from each other (one omitted contentType entirely).
// Testing the real class closes all of that at once.
class PlatformHttpTest {
    @Test
    fun `attaches the X-Device-Id header with the configured value`() {
        var seenDeviceId: String? = null
        val http = platformHttp(deviceId = "test-device-id") { request ->
            seenDeviceId = request.headers["X-Device-Id"]
            respond("{}", HttpStatusCode.OK)
        }

        runBlocking { http.client.get("/whatever") }

        assertEquals("test-device-id", seenDeviceId)
    }

    @Test
    fun `attaches a JSON content type to every request`() {
        var seenContentType: String? = null
        val http = platformHttp { request ->
            seenContentType = request.headers[HttpHeaders.ContentType]
            respond("{}", HttpStatusCode.OK)
        }

        runBlocking { http.client.get("/whatever") }

        assertEquals("application/json", seenContentType)
    }

    @Test(expected = ApiException::class)
    fun `raises instead of returning a non-2xx response`() {
        // PlatformHttp's response validator (see ApiErrorTest.kt) turns a Ktor
        // ResponseException into an ApiException carrying the parsed error code
        // before it ever reaches a caller.
        val http = platformHttp { respond("", HttpStatusCode.InternalServerError) }

        runBlocking { http.client.get("/whatever") }
    }

    private fun platformHttp(deviceId: String = "device-id", handler: MockRequestHandler): PlatformHttp =
        PlatformHttp(baseUrl = "http://localhost", deviceId = deviceId, engine = MockEngine(handler))
}

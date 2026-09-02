package com.superin.platform.sdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

// Uses org.junit (JUnit 4.13.2, already a testImplementation dependency of this module) rather
// than kotlin.test: the latter is not on this project's classpath in any module, and the global
// constraint here is "no new dependency should be necessary" — org.junit.Assert.assertThrows,
// present since JUnit 4.13, is the established-library way to capture a thrown exception's
// fields instead of hand-rolling a try/catch helper. See PlatformHttpTest.kt for the same style.
private val JSON = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

private fun httpReturning(status: HttpStatusCode, body: String): PlatformHttp =
    PlatformHttp(
        baseUrl = "http://test",
        deviceId = "dev-1",
        engine = MockEngine { respond(body, status, JSON) },
    )

class ApiErrorTest {
    @Test
    fun `non-2xx becomes an ApiException carrying the parsed code and params`() {
        val http = httpReturning(
            HttpStatusCode.TooManyRequests,
            """{"error":{"code":"rate_limited","params":{"limit":50},"request_id":"r-1"}}""",
        )

        val thrown = assertThrows(ApiException::class.java) {
            runBlocking { http.client.get("/v1/anything") }
        }

        assertEquals("rate_limited", thrown.error.code)
        assertEquals(50, thrown.error.paramInt("limit"))
        assertEquals("r-1", thrown.error.requestId)
        assertEquals(429, thrown.httpStatus)
    }

    @Test
    fun `an unparseable error body still yields an ApiException with the status`() {
        // A proxy or gateway can return HTML. Losing the status here would turn
        // every infrastructure failure into an indistinguishable "connection error".
        val http = httpReturning(HttpStatusCode.BadGateway, "<html>502 Bad Gateway</html>")

        val thrown = assertThrows(ApiException::class.java) {
            runBlocking { http.client.get("/v1/anything") }
        }

        assertEquals(UNKNOWN_ERROR_CODE, thrown.error.code)
        assertEquals(502, thrown.httpStatus)
    }

    @Test
    fun `a structured param survives without a typed model for it`() {
        val http = httpReturning(
            HttpStatusCode.UnprocessableEntity,
            """{"error":{"code":"validation_error","params":{"fields":[{"loc":["body","n"]}]}}}""",
        )

        val thrown = assertThrows(ApiException::class.java) {
            runBlocking { http.client.get("/v1/anything") }
        }

        assertEquals("validation_error", thrown.error.code)
    }

    @Test
    fun `a successful response is untouched by the validator`() {
        val http = PlatformHttp(
            baseUrl = "http://test",
            deviceId = "dev-1",
            engine = MockEngine { respond("""{"ok":true}""", HttpStatusCode.OK, JSON) },
        )

        val status = runBlocking { http.client.get("/v1/anything").status.value }

        assertEquals(200, status)
    }

    @Test
    fun `messages are chosen by code, not by http status`() {
        // The bug this task fixes: 403 used to mean "app not installed" and
        // nothing else, so any other 403 showed a wrong message.
        assertEquals(
            "Ứng dụng chưa được cài đặt.",
            ApiException(ApiError("app_not_installed"), 403).toUserMessage(),
        )
        assertEquals(
            "Không có quyền truy cập.",
            ApiException(ApiError("forbidden"), 403).toUserMessage(),
        )
    }

    @Test
    fun `an unmapped code falls back to the status without crashing`() {
        assertEquals(
            "Lỗi máy chủ (418).",
            ApiException(ApiError("some_future_code"), 418).toUserMessage(),
        )
    }
}

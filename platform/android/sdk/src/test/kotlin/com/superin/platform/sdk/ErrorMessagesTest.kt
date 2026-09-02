package com.superin.platform.sdk

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Test

// Exercises toUserMessage() against a real Ktor ResponseException, produced the same way
// PlatformHttp produces one (expectSuccess = true against a MockEngine), rather than
// hand-constructing a ResponseException subclass.
class ErrorMessagesTest {
    private fun clientRespondingWith(status: HttpStatusCode): HttpClient =
        HttpClient(MockEngine) {
            expectSuccess = true
            engine { addHandler { respond("", status) } }
        }

    private fun messageFor(status: HttpStatusCode): String = runBlocking {
        try {
            clientRespondingWith(status).get("http://localhost/x")
            error("expected a ResponseException for status $status")
        } catch (e: Exception) {
            e.toUserMessage()
        }
    }

    @Test
    fun `403 maps to app not installed message`() {
        assertEquals("Ứng dụng chưa được cài đặt.", messageFor(HttpStatusCode.Forbidden))
    }

    @Test
    fun `404 maps to not found message`() {
        assertEquals("Không tìm thấy.", messageFor(HttpStatusCode.NotFound))
    }

    @Test
    fun `other server error maps to a generic message with the status code`() {
        assertEquals("Lỗi máy chủ (500).", messageFor(HttpStatusCode.InternalServerError))
    }

    @Test
    fun `a non-response throwable maps to a generic connection error`() {
        assertEquals("Lỗi kết nối.", RuntimeException("boom").toUserMessage())
    }

    @Test
    fun `a serialization failure maps to its own message instead of a generic connection error`() {
        assertEquals(
            "Lỗi xử lý dữ liệu từ máy chủ.",
            SerializationException("unexpected JSON shape").toUserMessage(),
        )
    }
}

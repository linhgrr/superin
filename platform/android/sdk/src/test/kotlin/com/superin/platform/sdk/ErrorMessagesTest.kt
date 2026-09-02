package com.superin.platform.sdk

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Test

// Code-branch coverage of toUserMessage() for ApiException — including the "same status,
// different code" cases the mapping exists to distinguish — lives partly in ApiErrorTest.kt,
// exercised against the real PlatformHttp response validator. This file owns the complete,
// table-driven pass over every arm of the `when (error.code)` in ErrorMessages.kt, plus the two
// branches that aren't specific to the platform envelope: a throwable that never went through
// PlatformHttp at all, and a body that fails to deserialize into the expected DTO shape.
class ErrorMessagesTest {
    @Test
    fun `every mapped error code renders its associated Vietnamese message`() {
        // One entry per code the `when` in ErrorMessages.kt matches on — including both aliases
        // of a shared message (missing_device_id/unauthorized, task_not_found/not_found,
        // internal_error/not_ready, validation_error/bad_request) — so renaming, removing, or
        // merging any single arm fails here instead of silently regressing to the `else`
        // fallback for one specific code.
        val expectedMessageByCode = mapOf(
            "missing_device_id" to "Chưa xác định được thiết bị.",
            "unauthorized" to "Chưa xác định được thiết bị.",
            "app_not_installed" to "Ứng dụng chưa được cài đặt.",
            "forbidden" to "Không có quyền truy cập.",
            "unknown_app" to "Không tìm thấy ứng dụng.",
            "task_not_found" to "Không tìm thấy.",
            "not_found" to "Không tìm thấy.",
            "rate_limited" to "Bạn đã dùng hết lượt, thử lại sau.",
            "invalid_cursor" to "Danh sách đã thay đổi, hãy tải lại.",
            "validation_error" to "Dữ liệu không hợp lệ.",
            "bad_request" to "Dữ liệu không hợp lệ.",
            "internal_error" to "Máy chủ đang gặp sự cố.",
            "not_ready" to "Máy chủ đang gặp sự cố.",
        )

        expectedMessageByCode.forEach { (code, expectedMessage) ->
            assertEquals(
                "code '$code'",
                expectedMessage,
                ApiException(ApiError(code), 500).toUserMessage(),
            )
        }
    }

    @Test
    fun `an unmapped code falls back to the status without crashing`() {
        assertEquals(
            "Lỗi máy chủ (418).",
            ApiException(ApiError("some_future_code"), 418).toUserMessage(),
        )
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

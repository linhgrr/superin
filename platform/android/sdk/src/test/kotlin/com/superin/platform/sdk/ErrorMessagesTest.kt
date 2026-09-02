package com.superin.platform.sdk

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Test

// Code-branch coverage of toUserMessage() for ApiException — including the "same status,
// different code" cases the mapping exists to distinguish — lives in ApiErrorTest.kt, exercised
// against the real PlatformHttp response validator. This file covers the two branches that
// aren't specific to the platform envelope: a throwable that never went through PlatformHttp at
// all, and a body that fails to deserialize into the expected DTO shape.
class ErrorMessagesTest {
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

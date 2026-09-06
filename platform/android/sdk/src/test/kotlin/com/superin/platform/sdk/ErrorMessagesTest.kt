package com.superin.platform.sdk

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Uses org.junit (JUnit 4.13.2), matching every other test in this module (see ApiErrorTest.kt):
// kotlin.test is not on this project's classpath.
//
// Code-branch coverage of toUserMessage() for ApiException — including the "same status,
// different code" cases the mapping exists to distinguish — lives partly in ApiErrorTest.kt,
// exercised against the real PlatformHttp response validator. This file owns the complete,
// table-driven pass over every arm of the `when (error.code)` in ErrorMessages.kt, plus the two
// branches that aren't specific to the platform envelope: a throwable that never went through
// PlatformHttp at all, and a body that fails to deserialize into the expected DTO shape.
class ErrorMessagesTest {
    @Test
    fun `every mapped error code resolves to its own resource id`() {
        // One entry per code the `when` in ErrorMessages.kt matches on — including both aliases
        // of a shared message (missing_device_id/unauthorized, task_not_found/not_found,
        // internal_error/not_ready, validation_error/bad_request) — so renaming, removing, or
        // merging any single arm fails here instead of silently regressing to the `else`
        // fallback for one specific code.
        val expectedResByCode = mapOf(
            "missing_device_id" to R.string.superin_error_device,
            "unauthorized" to R.string.superin_error_device,
            "app_not_installed" to R.string.superin_error_app_not_installed,
            "forbidden" to R.string.superin_error_forbidden,
            "unknown_app" to R.string.superin_error_unknown_app,
            "task_not_found" to R.string.superin_error_not_found,
            "not_found" to R.string.superin_error_not_found,
            "rate_limited" to R.string.superin_error_rate_limited,
            "quota_exceeded" to R.string.superin_error_quota_exceeded,
            "invalid_cursor" to R.string.superin_error_invalid_cursor,
            "validation_error" to R.string.superin_error_invalid_input,
            "bad_request" to R.string.superin_error_invalid_input,
            "conflict" to R.string.superin_error_conflict,
            "internal_error" to R.string.superin_error_server_down,
            "not_ready" to R.string.superin_error_server_down,
            "service_unavailable" to R.string.superin_error_server_down,
        )

        expectedResByCode.forEach { (code, expectedRes) ->
            assertEquals(
                "code '$code'",
                expectedRes,
                ApiException(ApiError(code), 500).toUserMessage().res,
            )
        }
    }

    @Test
    fun `distinct codes on the same status map to distinct resources`() {
        // The whole reason 2a made the client parse the body.
        val notInstalled = ApiException(ApiError("app_not_installed"), 403).toUserMessage()
        val forbidden = ApiException(ApiError("forbidden"), 403).toUserMessage()
        assertTrue(notInstalled.res != forbidden.res)
    }

    @Test
    fun `an unmapped code falls back and carries the status as an argument`() {
        val message = ApiException(ApiError("some_future_code"), 418).toUserMessage()
        assertEquals(R.string.superin_error_server, message.res)
        assertEquals(listOf<Any>(418), message.args)
    }

    @Test
    fun `a non-response throwable maps to a generic connection error`() {
        assertEquals(R.string.superin_error_network, RuntimeException("boom").toUserMessage().res)
    }

    @Test
    fun `a serialization failure keeps its own bucket`() {
        assertEquals(
            R.string.superin_error_parse,
            SerializationException("unexpected JSON shape").toUserMessage().res,
        )
    }

    @Test
    fun `no message carries prose from the SDK`() {
        // Guards the R47 reversal: a String return type is how Vietnamese
        // prose got into the SDK in the first place.
        val message = ApiException(ApiError("rate_limited"), 429).toUserMessage()
        assertTrue(message.res != 0)
    }
}

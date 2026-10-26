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
        // One entry per code the `when` in ErrorMessages.kt matches on -- including every
        // alias of a shared message -- so renaming, removing, or merging any single arm fails
        // here instead of silently regressing to the `else` fallback for one specific code.
        // server/tests/test_error_codes.py separately pins the set of arms to the backend's
        // PLATFORM_ERROR_CODES; this test pins which resource each arm resolves to.
        val expectedResByCode = mapOf(
            "missing_token" to R.string.superin_error_session_expired,
            "invalid_token" to R.string.superin_error_session_expired,
            "token_reuse_detected" to R.string.superin_error_session_expired,
            "unauthorized" to R.string.superin_error_session_expired,
            "invalid_google_token" to R.string.superin_error_google_sign_in,
            "app_not_installed" to R.string.superin_error_app_not_installed,
            "premium_required" to R.string.superin_error_premium_required,
            "forbidden" to R.string.superin_error_forbidden,
            "unknown_app" to R.string.superin_error_unknown_app,
            "not_found" to R.string.superin_error_not_found,
            "conversation_not_found" to R.string.superin_error_not_found,
            "rate_limited" to R.string.superin_error_rate_limited,
            "quota_exceeded" to R.string.superin_error_quota_exceeded,
            "invalid_cursor" to R.string.superin_error_invalid_cursor,
            "validation_error" to R.string.superin_error_invalid_input,
            "bad_request" to R.string.superin_error_invalid_input,
            "invalid_answer" to R.string.superin_error_invalid_input,
            "conflict" to R.string.superin_error_conflict,
            "billing_disabled" to R.string.superin_error_billing_unavailable,
            "purchase_already_claimed" to R.string.superin_error_purchase_claimed,
            "purchase_verification_failed" to R.string.superin_error_purchase_verification_failed,
            "purchase_account_mismatch" to R.string.superin_error_purchase_account_mismatch,
            "internal_error" to R.string.superin_error_server_down,
            "not_ready" to R.string.superin_error_server_down,
            "service_unavailable" to R.string.superin_error_server_down,
            "method_not_allowed" to R.string.superin_error_server,
            "http_error" to R.string.superin_error_server,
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
    fun `a plugin's own code resolves through the map the plugin passes`() {
        // The SDK never learns a plugin's codes; the plugin hands over its own map. The
        // stand-in resource id only has to be something the SDK would never pick itself.
        val pluginMessages = mapOf("todo_task_not_found" to UserMessage(12345))
        assertEquals(12345, ApiException(ApiError("todo_task_not_found"), 404).toUserMessage(pluginMessages).res)
    }

    @Test
    fun `a plugin map cannot reword a platform code`() {
        // Consulted only after the platform arms: a plugin that lists app_not_installed
        // must not be able to change what the shell says about it.
        val pluginMessages = mapOf("app_not_installed" to UserMessage(12345))
        assertEquals(
            R.string.superin_error_app_not_installed,
            ApiException(ApiError("app_not_installed"), 403).toUserMessage(pluginMessages).res,
        )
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
        // Guards the return type: a `String` here is how Vietnamese prose got
        // into the SDK in the first place, readable in exactly one locale.
        val message = ApiException(ApiError("rate_limited"), 429).toUserMessage()
        assertTrue(message.res != 0)
    }
}

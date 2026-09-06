package com.superin.platform.sdk

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import kotlinx.serialization.SerializationException

/**
 * A user-facing message as a string resource plus its format arguments.
 *
 * Not a `String`: the SDK has no business holding prose in one language
 * (this reverses sub-project 1's ruling R47, which was right for a
 * single-language app and wrong once i18n exists). Not a bare
 * `@StringRes Int` either, because the fallback message carries the HTTP
 * status and a resource id alone cannot express an argument.
 */
data class UserMessage(@StringRes val res: Int, val args: List<Any> = emptyList())

@Composable
fun UserMessage.resolve(): String = stringResource(res, *args.toTypedArray())

/**
 * Maps a Throwable caught around a PlatformHttp call to a [UserMessage].
 *
 * Branching is on the backend's error `code`, not the HTTP status: one status
 * covers several distinct failures (403 is both "app not installed" and a
 * genuine permission denial; 429 is a rate limit or an exhausted quota), so a
 * status-based mapping is guaranteed to show a wrong message eventually.
 *
 * The `when` below is exactly the platform's own vocabulary (`PLATFORM_ERROR_CODES`
 * in server/errors.py; server/tests/test_error_codes.py pins the two together), so
 * this file can never learn a plugin's code. A plugin's codes start with its app id
 * and it owns their messages: it passes them as [pluginMessages], consulted only for
 * a code the platform does not know -- a plugin cannot reword `app_not_installed`.
 *
 * A SerializationException (Ktor's JsonConvertException extends it) keeps its
 * own branch: in a Pydantic -> OpenAPI -> Kotlin pipeline, a response that
 * does not match the generated DTO is a distinct and likely failure, not a
 * dropped connection.
 */
fun Throwable.toUserMessage(pluginMessages: Map<String, UserMessage> = emptyMap()): UserMessage = when (this) {
    is ApiException -> when (error.code) {
        // PlatformHttp refreshes on 401 and signs the user out when that fails, so
        // these reach a screen only in the gap between the two.
        "missing_token", "invalid_token", "token_reuse_detected", "unauthorized" ->
            UserMessage(R.string.superin_error_session_expired)
        "invalid_google_token" -> UserMessage(R.string.superin_error_google_sign_in)
        "app_not_installed" -> UserMessage(R.string.superin_error_app_not_installed)
        "premium_required" -> UserMessage(R.string.superin_error_premium_required)
        "forbidden" -> UserMessage(R.string.superin_error_forbidden)
        "unknown_app" -> UserMessage(R.string.superin_error_unknown_app)
        "not_found", "conversation_not_found" -> UserMessage(R.string.superin_error_not_found)
        "rate_limited" -> UserMessage(R.string.superin_error_rate_limited)
        "quota_exceeded" -> UserMessage(R.string.superin_error_quota_exceeded)
        "invalid_cursor" -> UserMessage(R.string.superin_error_invalid_cursor)
        "validation_error", "bad_request" -> UserMessage(R.string.superin_error_invalid_input)
        "conflict" -> UserMessage(R.string.superin_error_conflict)
        "billing_disabled" -> UserMessage(R.string.superin_error_billing_unavailable)
        "purchase_verification_failed" -> UserMessage(R.string.superin_error_purchase_failed)
        // service_unavailable is a reachable-but-degraded backend: a DB outage
        // (server/errors.py) or an unconfigured LLM provider (server/agent/api.py).
        // Same message as internal_error/not_ready -- all three mean "not us, try
        // again shortly" and the user has no different action to take.
        "internal_error", "not_ready", "service_unavailable" ->
            UserMessage(R.string.superin_error_server_down)
        // Framework fallbacks a correct client never triggers (wrong method, a
        // status the envelope has no name for). Named here so the vocabulary test
        // sees them handled; the status is the only useful thing to show.
        "method_not_allowed", "http_error" -> UserMessage(R.string.superin_error_server, listOf(httpStatus))
        else -> pluginMessages[error.code] ?: UserMessage(R.string.superin_error_server, listOf(httpStatus))
    }
    is SerializationException -> UserMessage(R.string.superin_error_parse)
    else -> UserMessage(R.string.superin_error_network)
}

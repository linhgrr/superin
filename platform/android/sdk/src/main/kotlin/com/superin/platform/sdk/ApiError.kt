package com.superin.platform.sdk

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** Code used when an error response cannot be parsed as the platform envelope. */
const val UNKNOWN_ERROR_CODE: String = "unknown_error"

/**
 * The backend's error payload: a stable machine `code` plus structured `params`.
 *
 * Hand-written rather than generated, which is the exception to this project's
 * codegen rule and deliberate: `params` holds heterogeneous JSON, and
 * openapi-generator renders an open map as Map<String, kotlin.Any>, which has
 * no kotlinx serializer. server/tests/test_errors.py pins these field names
 * against the Pydantic model in server/errors.py so the two cannot drift.
 *
 * The backend never sends prose (spec section 4b) — turning a code into text is
 * the client's job, in [toUserMessage].
 */
@Serializable
data class ApiError(
    val code: String,
    val params: Map<String, JsonElement> = emptyMap(),
    @SerialName("request_id") val requestId: String? = null,
) {
    fun paramInt(name: String): Int? = paramString(name)?.toIntOrNull()

    // JsonNull is itself a JsonPrimitive whose `content` is the literal string "null", so a
    // plain `as? JsonPrimitive)?.content` would render a JSON null param as the text "null"
    // instead of absent. paramInt inherits this fix rather than repeating it.
    fun paramString(name: String): String? =
        (params[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
}

@Serializable
internal data class ErrorEnvelope(val error: ApiError)

/**
 * A non-2xx response from the platform backend, with the error payload already
 * parsed. Thrown by [PlatformHttp]'s response validator, so no caller has to
 * remember to read the body — which is exactly what used to go wrong: the
 * backend emitted codes and every client branched on HTTP status instead.
 */
class ApiException(
    val error: ApiError,
    val httpStatus: Int,
) : Exception("${error.code} (HTTP $httpStatus)")

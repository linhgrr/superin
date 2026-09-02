package com.superin.platform.sdk

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

// Shared rather than a second `Json { ... }` instance inline below: two instances is how
// ignoreUnknownKeys ends up set on one and not the other. Both ContentNegotiation (for
// response bodies) and the error-envelope decoding in HttpResponseValidator below use this
// same instance.
internal val PlatformJson = Json { ignoreUnknownKeys = true }

// `engine` is injectable as an already-configured HttpClientEngine instance (not merely a
// factory) so tests can hand in a MockEngine whose dispatcher is pinned to their
// StandardTestDispatcher — that pinning is what makes advanceUntilIdle() deterministic.
// Production callers get the real OkHttp engine for free via the default.
class PlatformHttp(baseUrl: String, deviceId: String, engine: HttpClientEngine = OkHttp.create()) {
    val client: HttpClient = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) {
            json(PlatformJson)
        }
        defaultRequest {
            url(baseUrl)
            headers.append("X-Device-Id", deviceId)
            contentType(ContentType.Application.Json)
        }
        HttpResponseValidator {
            handleResponseExceptionWithRequest { cause, _ ->
                val response = (cause as? ResponseException)?.response
                    ?: return@handleResponseExceptionWithRequest
                // ResponseException has already cached the body text, so reading
                // it here is safe. runCatching covers a non-JSON body (an HTML
                // page from a proxy) and a JSON body in some other shape; either
                // way the HTTP status is preserved.
                val error = runCatching {
                    PlatformJson.decodeFromString<ErrorEnvelope>(response.bodyAsText()).error
                }.getOrElse { ApiError(code = UNKNOWN_ERROR_CODE) }
                throw ApiException(error, response.status.value)
            }
        }
    }
}

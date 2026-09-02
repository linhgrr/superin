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
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

// Shared rather than a second `Json { ... }` instance inline below: two instances is how
// ignoreUnknownKeys ends up set on one and not the other. Both ContentNegotiation (for
// response bodies) and the error-envelope decoding in HttpResponseValidator below use this
// same instance.
internal val PlatformJson = Json { ignoreUnknownKeys = true }

/**
 * Runs [decode] (which reads and parses the error body), falling back to [UNKNOWN_ERROR_CODE]
 * for anything that isn't the expected envelope shape (a non-JSON body, e.g. an HTML page from
 * a proxy, or JSON in some other shape) — but rethrowing [CancellationException] rather than
 * folding it into that fallback.
 *
 * This is its own function, rather than an inline `runCatching`, specifically so a cancelled
 * coroutine is unit-testable in isolation: `decode` is a suspend call (reading the response
 * body), and a caller whose coroutine is cancelled while it runs must see that cancellation
 * propagate, not an [ApiException]. `runCatching` catches `Throwable` — `CancellationException`
 * included — so using it here would convert a cancelled request into an ordinary error and
 * defeat the `catch (e: CancellationException) { throw e }` clauses both `TodoViewModel` and
 * `StoreViewModel` rely on to keep structured concurrency intact. See [ApiErrorTest] for the
 * regression test.
 */
internal suspend fun decodeApiErrorOrUnknown(decode: suspend () -> ApiError): ApiError =
    try {
        decode()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ApiError(code = UNKNOWN_ERROR_CODE)
    }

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
                // ResponseException has already cached the body text, so reading it here is
                // safe (no second network round trip).
                val error = decodeApiErrorOrUnknown {
                    PlatformJson.decodeFromString<ErrorEnvelope>(response.bodyAsText()).error
                }
                throw ApiException(error, response.status.value)
            }
        }
    }
}

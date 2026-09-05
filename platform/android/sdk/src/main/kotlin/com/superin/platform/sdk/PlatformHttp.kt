package com.superin.platform.sdk

import com.superin.platform.sdk.generated.RefreshIn
import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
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
class PlatformHttp(
    baseUrl: String,
    tokenStore: TokenStore,
    engine: HttpClientEngine = OkHttp.create(),
) {
    // Public accessor rather than making PlatformJson itself public: ChatApi (in :app) needs
    // the same ignoreUnknownKeys instance to decode each SSE `data:` line, and reusing it is
    // what stops that setting from being configured in one place and not the other. Not a
    // mutation guard -- a kotlinx Json is immutable once built, so nothing could reconfigure
    // it. The point is API surface: a public top-level PlatformJson is something every plugin
    // may then depend on, which turns its configuration into a compatibility promise to them.
    // Behind an accessor it stays an implementation detail of this client.
    val json: Json get() = PlatformJson

    val client: HttpClient = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) { json(PlatformJson) }
        install(Auth) {
            bearer {
                loadTokens {
                    tokenStore.load()?.let { BearerTokens(it.accessToken, it.refreshToken) }
                }
                // Attach proactively — the backend gates every plugin/store call, so
                // waiting for a 401 challenge on the first request only wastes a round trip.
                sendWithoutRequest { true }
                refreshTokens {
                    val current = tokenStore.load()?.refreshToken
                        ?: return@refreshTokens null
                    // `client` here is the plugin's non-authenticating client; markAsRefresh…
                    // stops this call from itself triggering another refresh. expectSuccess is
                    // disabled for it so a 401 (reuse/expired) returns a response to inspect
                    // rather than throwing inside the refresh callback.
                    val resp = client.post("/v1/auth/refresh") {
                        markAsRefreshTokenRequest()
                        expectSuccess = false
                        contentType(ContentType.Application.Json)
                        setBody(RefreshIn(refreshToken = current))
                    }
                    if (resp.status.isSuccess()) {
                        val pair = resp.body<TokenPair>()
                        tokenStore.save(pair)
                        BearerTokens(pair.accessToken, pair.refreshToken)
                    } else {
                        tokenStore.clear()
                        null
                    }
                }
            }
        }
        defaultRequest {
            url(baseUrl)
            contentType(ContentType.Application.Json)
        }
        HttpResponseValidator {
            handleResponseExceptionWithRequest { cause, _ ->
                val response = (cause as? ResponseException)?.response
                    ?: return@handleResponseExceptionWithRequest
                val error = decodeApiErrorOrUnknown {
                    PlatformJson.decodeFromString<ErrorEnvelope>(response.bodyAsText()).error
                }
                throw ApiException(error, response.status.value)
            }
        }
    }
}

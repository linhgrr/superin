package com.superin.platform.sdk

import com.superin.platform.sdk.generated.RefreshIn
import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.HttpSendPipeline
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.AttributeKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

// Shared rather than a second `Json { ... }` instance inline below: two instances is how
// ignoreUnknownKeys ends up set on one and not the other. Both ContentNegotiation (for
// response bodies) and the error-envelope decoding in HttpResponseValidator below use this
// same instance.
internal val PlatformJson = Json { ignoreUnknownKeys = true }

/**
 * The two platform codes that mean "this user is not entitled to this app".
 *
 * Named rather than inline so `server/tests/test_error_codes.py` can pin them against
 * `PLATFORM_ERROR_CODES`. `ErrorMessages.kt` states each of these in a `when` that the
 * same test already parses, but a `when` maps each code to a *different* message and so
 * cannot read a set -- which leaves this the only copy a rename could silently disarm.
 * The signal below failing quietly is worse than a wrong message: a wrong message is
 * visible, a missing reconciliation is not.
 */
internal val ENTITLEMENT_CODES = setOf("app_not_installed", "premium_required")

/**
 * Where a plugin's own routes are mounted (`server/main.py`), and therefore the only
 * requests whose entitlement refusal is about an app rather than about the host's own
 * store call. Matched positively: a `!startsWith("/v1/store/")` would let the next host
 * route that can return one of these codes re-open the bug this closes.
 */
private const val PLUGIN_ROUTE_PREFIX = "/v1/apps/"

/**
 * The signed-in session a request was created under, stamped on its first send.
 *
 * Ktor's `Auth` plugin answers a 401 by refreshing and re-sending, and it attaches
 * whatever token the store holds *at that moment*. "That moment" can belong to a
 * different account: sign out and back in while a mutation is in flight and the retry
 * applies that mutation to the new user. Binding the session to the request is what
 * makes the retry able to notice.
 *
 * Copied onto the retry for free -- `HttpRequestBuilder.takeFrom` copies attributes,
 * which is how `Auth` builds the second attempt -- so the stamp is the *original*
 * session, not a re-read of the current one.
 */
private val RequestSessionKey = AttributeKey<Long>("SuperinRequestSession")

/**
 * Stands in for "no session at all" so an unauthenticated request still binds to
 * something. Distinct from every real id: [InMemoryTokenStore] counts up from 0.
 */
private const val NO_SESSION = -1L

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
internal suspend fun decodeApiErrorOrUnknown(decode: suspend () -> ApiError): ApiError = try {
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

    private val _entitlementRejected = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Fires when the backend refuses a call because this user is not entitled to the app
     * it was for -- `app_not_installed` or `premium_required`.
     *
     * The server is the authority on entitlement (`server/entitlements.py` re-reads the
     * `UserApp` row and live premium state on every plugin request), so either code is the
     * authority telling the client its own picture is stale. Nothing acted on that before:
     * both codes were mapped to a string and shown. A host that reloads its catalogue here
     * heals every way the two can disagree at once -- an uninstall this device has not seen
     * yet, one done on another device, and a premium subscription that lapsed.
     *
     * Host-only in practice, though `PlatformContext` hands every plugin this whole client:
     * a plugin has no catalogue to reconcile, and the one that reads this is `:app`. Stated
     * because being reachable from a plugin makes it a compatibility promise either way --
     * the same argument the `json` accessor above makes for itself.
     *
     * Declared above the alias below because that alias calls `asSharedFlow()` in its own
     * initialiser and Kotlin initialises properties in declaration order. Not because of
     * [client]: `client`'s initialiser only registers a handler that captures `this`, and
     * the backing property is read when a *response* arrives, long after construction.
     *
     * `extraBufferCapacity = 1` with no replay: a subscriber that is mid-reload must not
     * lose the next signal, and a subscriber that arrives later must not be told about a
     * rejection that has already been reconciled. `tryEmit` never suspends the request
     * that is on its way to throwing, and drops the signal only when one is already
     * buffered -- which is the case where a reload is coming anyway.
     */
    val entitlementRejected: SharedFlow<Unit> = _entitlementRejected.asSharedFlow()

    val client: HttpClient = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) { json(PlatformJson) }
        // Refuses to put one account's request on the wire under another account's
        // bearer. In the send pipeline and nowhere else, because that is the one thing
        // `HttpSend`'s DefaultSender runs for *every* attempt -- the refresh callback
        // below is a weaker place to check on its own, since Ktor skips it entirely
        // when a second 401 arrives while a refresh is already running and reuses that
        // refresh's tokens (`AuthTokenHolder.setToken`). A guard that lives only in the
        // callback therefore misses exactly the concurrent case.
        //
        // First send stamps, later sends compare: a retry that finds the store on a
        // different session fails here instead of being sent. `invalid_token`/401 is
        // the truthful code -- the session that made this request is gone -- and it
        // maps to "session expired", which is what happened. Nothing is written to the
        // store, so the account that just signed in keeps its session.
        install("SessionBinding") {
            sendPipeline.intercept(HttpSendPipeline.State) {
                val current = tokenStore.snapshot()?.sessionId ?: NO_SESSION
                when (context.attributes.getOrNull(RequestSessionKey)) {
                    null -> context.attributes.put(RequestSessionKey, current)
                    current -> Unit
                    else -> throw ApiException(ApiError(code = "invalid_token"), 401)
                }
            }
        }
        install(Auth) {
            bearer {
                // TokenStore is the session authority. Avoid a second cache whose lifetime
                // can cross logout and a subsequent sign-in in the same process.
                cacheTokens = false
                loadTokens {
                    tokenStore.load()?.let { BearerTokens(it.accessToken, it.refreshToken) }
                }
                // Attach proactively — the backend gates every plugin/store call, so
                // waiting for a 401 challenge on the first request only wastes a round trip.
                sendWithoutRequest { true }
                refreshTokens {
                    val snapshot = tokenStore.snapshot() ?: return@refreshTokens null
                    // The failing request belongs to an account that is no longer
                    // signed in. SessionBinding above would refuse to send the retry
                    // anyway; refusing here too is what stops this call from spending
                    // -- and rotating away -- the *new* account's refresh token to
                    // build a retry that can never go out.
                    val boundSession = response.call.request.attributes.getOrNull(RequestSessionKey)
                    if (boundSession != null && boundSession != snapshot.sessionId) return@refreshTokens null
                    val current = snapshot.tokens.refreshToken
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
                        if (tokenStore.compareAndSet(snapshot, pair)) {
                            BearerTokens(pair.accessToken, pair.refreshToken)
                        } else {
                            null
                        }
                    } else {
                        // A temporary backend failure does not invalidate the session. Only
                        // an authoritative 401 may clear the exact pair that attempted refresh.
                        if (resp.status.value == 401) tokenStore.compareAndSet(snapshot, null)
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
            handleResponseExceptionWithRequest { cause, request ->
                val response = (cause as? ResponseException)?.response
                    ?: return@handleResponseExceptionWithRequest
                val error = decodeApiErrorOrUnknown {
                    PlatformJson.decodeFromString<ErrorEnvelope>(response.bodyAsText()).error
                }
                // Signalled here rather than at each caller's `catch`: this validator is
                // the one funnel every request from the host and from every plugin passes
                // through, and a plugin cannot reach the host's catalogue anyway (the
                // isolation rule forbids it a dependency on `:app`). Same shape as the 401
                // handling above -- the platform reacting to an authoritative statement
                // from the server, not a screen deciding what an error means.
                //
                // Restricted to plugin routes, and that restriction is load-bearing: the
                // host's own `POST /v1/store/apps/{id}/install` answers `premium_required`
                // when the user taps Install on a premium app they have not bought
                // (`server/store.py` -> `require_app_entitlement`), which the Store offers
                // with only a badge to warn them. Signalling there made the host reload its
                // catalogue, and a reload clears the inline error -- so the one tap that
                // most needs an explanation showed a spinner and nothing else. A failed
                // install also cannot have changed what the catalogue says.
                if (request.url.encodedPath.startsWith(PLUGIN_ROUTE_PREFIX) && error.code in ENTITLEMENT_CODES) {
                    _entitlementRejected.tryEmit(Unit)
                }
                throw ApiException(error, response.status.value)
            }
        }
    }
}

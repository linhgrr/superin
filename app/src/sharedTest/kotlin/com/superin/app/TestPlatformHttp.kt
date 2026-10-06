package com.superin.app

import com.superin.app.store.NotificationApi
import com.superin.app.store.NotificationsViewModel
import com.superin.app.store.StoreApi
import com.superin.app.store.StoreViewModel
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.emptyFlow

// Real serialization + real HTTP wire format, driven by a Ktor MockEngine through the real
// PlatformHttp/StoreApi (see PlatformHttp's `engine` constructor parameter) instead of a
// hand-built client that only claimed to mirror PlatformHttp's config.
internal val JSON_HEADERS = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

/**
 * Shared by every `:app` test that needs a real [PlatformHttp] over a fake transport.
 *
 * MockEngine dispatches request handling on its own dispatcher by default (a real,
 * non-virtual dispatcher). Pinning it to the same TestDispatcher the test drives keeps
 * the whole request/response round trip on virtual time, so advanceUntilIdle() and the
 * Compose test clock are deterministic instead of racing a real background thread.
 *
 * Lives under `src/sharedTest` and is added as an extra `kotlin.srcDir` to both `test`
 * and `androidTest` (see `app/build.gradle.kts`) so **within `:app`** the JVM suite and
 * the instrumented suite compile the one file rather than two copies that can drift apart
 * -- `internal` is per-compilation, and `androidTest` is not a friend of `test`, so a
 * shared directory is the only way both reach [platformHttp] without a second definition
 * of it. A near-identical copy still lives at `apps/todo/ui/src/test/kotlin/TestPlatformHttp.kt`
 * -- a different module, so no `srcDir` here reaches it -- and is out of scope for this
 * one to touch. The instrumented suite passes a real [CoroutineDispatcher] here, since
 * there is no virtual clock on a device to pin the mock engine to.
 */
/**
 * A [StoreViewModel] over [http], for the tests that do not exercise the entitlement signal.
 *
 * The signal's flow has no default on the production constructor -- a default there would be
 * a source-compatibility shim for tests, paid for by every future caller being able to forget
 * to wire it. This helper puts that cost where it belongs, and collapses `StoreApi(http)` in
 * the same move. The tests that DO exercise the signal call the constructor directly with a
 * real flow, which is where being explicit earns something.
 */
internal fun storeViewModel(http: PlatformHttp): StoreViewModel = StoreViewModel(StoreApi(http), emptyFlow())

internal fun notificationsViewModel(http: PlatformHttp): NotificationsViewModel =
    NotificationsViewModel(NotificationApi(http))

internal fun platformHttp(dispatcher: CoroutineDispatcher, handler: MockRequestHandler): PlatformHttp = PlatformHttp(
    baseUrl = "http://localhost",
    tokenStore = InMemoryTokenStore(TokenPair("test-access", "test-refresh")),
    engine = MockEngine(
        MockEngineConfig().apply {
            addHandler(handler)
            this.dispatcher = dispatcher
        },
    ),
)

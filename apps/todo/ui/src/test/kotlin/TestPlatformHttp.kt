package com.superin.apps.todo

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

// Real serialization + real HTTP wire format, driven by a Ktor MockEngine through the real
// PlatformHttp/TodoApi (see PlatformHttp's `engine` constructor parameter) instead of a
// hand-built client that only claimed to mirror PlatformHttp's config.
internal val JSON_HEADERS = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

/**
 * Shared by every Todo test that needs a real [PlatformHttp] over a fake transport --
 * mirrors `:app`'s `TestPlatformHttp.kt`, which `TodoViewModelTest` used to duplicate as a
 * private helper of its own before `TodoScreenTest` needed the same thing.
 *
 * MockEngine dispatches request handling on its own dispatcher by default (a real,
 * non-virtual dispatcher). Pinning it to the same TestDispatcher the test drives keeps
 * the whole request/response round trip on virtual time, so advanceUntilIdle() and the
 * Compose test clock are deterministic instead of racing a real background thread.
 */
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

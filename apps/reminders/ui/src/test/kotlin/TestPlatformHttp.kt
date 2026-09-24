package com.superin.apps.reminders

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

internal val JSON_HEADERS = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

/**
 * A real [PlatformHttp] over a fake transport, shared by every test in this module.
 *
 * The seam is the transport, not the API: tests drive the real [RemindersApi] and the real
 * serialization over a Ktor MockEngine rather than an interface plus a hand-rolled fake,
 * so they cover the wire format too. `superin.plugin-ui` puts ktor-client-mock on every
 * plugin's test classpath for exactly this.
 *
 * MockEngine dispatches request handling on its own dispatcher by default (a real,
 * non-virtual one). Pinning it to the TestDispatcher the test drives keeps the whole
 * round trip on virtual time, so advanceUntilIdle() and the Compose test clock are
 * deterministic instead of racing a background thread.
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

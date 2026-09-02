package com.superin.platform.sdk

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

// `engine` is injectable as an already-configured HttpClientEngine instance (not merely a
// factory) so tests can hand in a MockEngine whose dispatcher is pinned to their
// StandardTestDispatcher — that pinning is what makes advanceUntilIdle() deterministic.
// Production callers get the real OkHttp engine for free via the default.
class PlatformHttp(baseUrl: String, deviceId: String, engine: HttpClientEngine = OkHttp.create()) {
    val client: HttpClient = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
        defaultRequest {
            url(baseUrl)
            headers.append("X-Device-Id", deviceId)
            contentType(ContentType.Application.Json)
        }
    }
}

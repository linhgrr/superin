package com.superin.app.activity

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.ActivityPage
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter

class ActivityApi(http: PlatformHttp) {
    private val client = http.client

    suspend fun activity(cursor: String? = null, limit: Int? = null): ActivityPage = client.get("/v1/activity") {
        cursor?.let { parameter("cursor", it) }
        limit?.let { parameter("limit", it) }
    }.body()
}

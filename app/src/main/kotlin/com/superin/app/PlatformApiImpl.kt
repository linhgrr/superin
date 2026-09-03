package com.superin.app

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.StoreAppOut
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post

class StoreApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    suspend fun listApps(): List<StoreAppOut> =
        client.get("/v1/store/apps").body()

    suspend fun install(appId: String) {
        client.post("/v1/store/apps/$appId/install")
    }

    suspend fun uninstall(appId: String) {
        client.delete("/v1/store/apps/$appId/install")
    }
}

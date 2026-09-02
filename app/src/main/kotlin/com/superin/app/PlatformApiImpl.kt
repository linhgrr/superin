package com.superin.app

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.StoreAppOut
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post

interface StoreApi {
    suspend fun listApps(): List<StoreAppOut>
    suspend fun install(appId: String)
    suspend fun uninstall(appId: String)
}

class StoreApiImpl internal constructor(private val client: HttpClient) : StoreApi {
    constructor(http: PlatformHttp) : this(http.client)

    override suspend fun listApps(): List<StoreAppOut> =
        client.get("/v1/store/apps").body()

    override suspend fun install(appId: String) {
        client.post("/v1/store/apps/$appId/install")
    }

    override suspend fun uninstall(appId: String) {
        client.delete("/v1/store/apps/$appId/install")
    }
}

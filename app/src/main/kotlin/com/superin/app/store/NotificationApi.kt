package com.superin.app.store

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.NotificationPrefIn
import com.superin.platform.sdk.generated.NotificationPrefsOut
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.setBody

class NotificationApi(http: PlatformHttp) {
    private val client = http.client

    suspend fun prefs(): NotificationPrefsOut = client.get("/v1/notifications/prefs").body()

    suspend fun setPref(appId: String, enabled: Boolean) {
        client.put("/v1/notifications/prefs/$appId") { setBody(NotificationPrefIn(enabled = enabled)) }
    }
}

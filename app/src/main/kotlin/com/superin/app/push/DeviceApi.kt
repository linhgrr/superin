package com.superin.app.push

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.DeviceRegisterIn
import com.superin.platform.sdk.generated.DeviceUnregisterIn
import io.ktor.client.request.post
import io.ktor.client.request.setBody

interface DeviceRegistrationApi {
    suspend fun register(fcmToken: String)

    suspend fun unregister(fcmToken: String)
}

class DeviceApi(http: PlatformHttp) : DeviceRegistrationApi {
    private val client = http.client

    override suspend fun register(fcmToken: String) {
        client.post("/v1/devices") {
            setBody(
                DeviceRegisterIn(
                    fcmToken = fcmToken,
                    platform = "android",
                    locale = java.util.Locale.getDefault().toLanguageTag(),
                    timezone = java.util.TimeZone.getDefault().id,
                ),
            )
        }
    }

    override suspend fun unregister(fcmToken: String) {
        client.post("/v1/devices/unregister") {
            setBody(DeviceUnregisterIn(fcmToken = fcmToken))
        }
    }
}

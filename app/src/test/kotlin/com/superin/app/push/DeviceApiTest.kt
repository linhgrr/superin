package com.superin.app.push

import com.superin.app.platformHttp
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceApiTest {
    private val dispatcher = StandardTestDispatcher()

    @Test
    fun `register posts the Android token`() = runTest(dispatcher) {
        var request: HttpRequestData? = null
        val api = DeviceApi(
            platformHttp(dispatcher) {
                request = it
                respond("", HttpStatusCode.NoContent)
            },
        )

        api.register("fcm-token")

        assertEquals(HttpMethod.Post, request!!.method)
        assertEquals("/v1/devices", request!!.url.encodedPath)
        val body = Json.parseToJsonElement((request!!.body as TextContent).text).jsonObject
        assertEquals("fcm-token", body.getValue("fcm_token").jsonPrimitive.content)
        // platform defaults to "android" on both client and server, so kotlinx omits it
        // from the wire (encodeDefaults is off); the backend fills the same default in.
        assertFalse(body.containsKey("platform"))
    }

    @Test
    fun `register sends the device locale and timezone`() = runTest(dispatcher) {
        val savedLocale = java.util.Locale.getDefault()
        val savedZone = java.util.TimeZone.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("vi-VN"))
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Ho_Chi_Minh"))
            var request: HttpRequestData? = null
            val api = DeviceApi(
                platformHttp(dispatcher) {
                    request = it
                    respond("", HttpStatusCode.NoContent)
                },
            )

            api.register("fcm-token")

            val body = Json.parseToJsonElement((request!!.body as TextContent).text).jsonObject
            assertEquals("vi-VN", body.getValue("locale").jsonPrimitive.content)
            assertEquals("Asia/Ho_Chi_Minh", body.getValue("timezone").jsonPrimitive.content)
        } finally {
            java.util.Locale.setDefault(savedLocale)
            java.util.TimeZone.setDefault(savedZone)
        }
    }

    @Test
    fun `unregister posts the token`() = runTest(dispatcher) {
        var request: HttpRequestData? = null
        val api = DeviceApi(
            platformHttp(dispatcher) {
                request = it
                respond("", HttpStatusCode.NoContent)
            },
        )

        api.unregister("old-token")

        assertEquals(HttpMethod.Post, request!!.method)
        assertEquals("/v1/devices/unregister", request!!.url.encodedPath)
        val body = Json.parseToJsonElement((request!!.body as TextContent).text).jsonObject
        assertEquals("old-token", body.getValue("fcm_token").jsonPrimitive.content)
    }
}

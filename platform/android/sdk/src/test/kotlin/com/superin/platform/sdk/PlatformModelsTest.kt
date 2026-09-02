package com.superin.platform.sdk

import com.superin.platform.sdk.generated.StoreAppOut
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class PlatformModelsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `decode StoreAppOut from server payload`() {
        val payload = """
            {"id":"todo","name":"Todo","description":"d","icon":"✅",
             "premium":false,"installed":true,"extra_future_field":1}
        """.trimIndent()
        val app = json.decodeFromString<StoreAppOut>(payload)
        assertEquals("todo", app.id)
        assertEquals(true, app.installed)
    }
}

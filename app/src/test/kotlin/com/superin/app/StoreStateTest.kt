package com.superin.app

import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun app(id: String, installed: Boolean) =
    StoreAppOut(id = id, name = id, description = "", icon = "x", premium = false, installed = installed)

class StoreStateTest {
    @Test
    fun `installed apps are unknown while the store list is still loading`() {
        // Loading must yield null, not emptyList() -- "not answered yet" and "the
        // user installed nothing" are different facts, and routeForCard's fallback
        // depends on being able to tell them apart.
        assertNull(installedApps(StoreState.Loading))
    }

    @Test
    fun `installed apps are unknown when the store request failed`() {
        assertNull(
            installedApps(StoreState.Error(UserMessage(com.superin.platform.sdk.R.string.superin_error_server_down))),
        )
    }

    @Test
    fun `installed apps are the installed subset of a loaded catalog`() {
        val data = StoreState.Data(listOf(app("todo", installed = true), app("notes", installed = false)))
        assertEquals(listOf(app("todo", installed = true)), installedApps(data))
    }
}

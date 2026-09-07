package com.superin.platform.sdk

import androidx.compose.runtime.Composable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeEntry(override val appId: String) : AppEntry {
    // Any resource id: nothing here resolves it, and validate() has no opinion
    // on the title or the icon -- the type system already stops a plugin omitting
    // either.
    override val titleRes = android.R.string.untitled

    override val iconRes = android.R.drawable.ic_menu_help

    @Composable
    override fun Content(platform: PlatformContext) = Unit
}

class AppRegistryTest {
    @Test
    fun `route is namespaced under the app id`() {
        assertEquals("apps/todo", AppRegistry.routeOf("todo"))
    }

    @Test
    fun `a namespaced route cannot equal a shell route`() {
        listOf("chat", "store", "apps", "settings").forEach { shellRoute ->
            assertTrue(AppRegistry.routeOf(shellRoute) != shellRoute)
        }
    }

    @Test
    fun `duplicate app ids fail loudly instead of one silently winning`() {
        val error = assertThrows(IllegalStateException::class.java) {
            AppRegistry.validate(listOf(FakeEntry("todo"), FakeEntry("todo")))
        }
        assertTrue(error.message!!.contains("todo"))
    }

    @Test
    fun `distinct app ids validate and come back sorted`() {
        val entries = AppRegistry.validate(listOf(FakeEntry("todo"), FakeEntry("expense")))
        assertEquals(listOf("expense", "todo"), entries.map { it.appId })
    }

    @Test
    fun `a blank app id is rejected`() {
        assertThrows(IllegalStateException::class.java) {
            AppRegistry.validate(listOf(FakeEntry(" ")))
        }
    }
}

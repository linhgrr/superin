package com.superin.apps.todo

import com.superin.platform.sdk.AppRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoEntryDiscoveryTest {
    @Test
    fun `service loader discovers todo entry`() {
        val entries = AppRegistry.load()
        assertTrue(entries.any { it.appId == "todo" })
    }

    @Test
    fun `the discovered entry can name itself`() {
        // The shell titles a plugin route from the Store catalogue and falls back
        // to this. Unwired (or wired to another plugin's resource) it would show
        // the wrong name, or none, exactly when the Store is unreachable.
        val todo = AppRegistry.load().first { it.appId == "todo" }
        assertEquals(R.string.todo_title, todo.titleRes)
    }

    @Test
    fun `the discovered entry ships its own icon`() {
        // First in appIconOf's order, ahead of the catalogue's emoji, so an unwired id
        // -- or one pointing at a drawable from another module -- is what every tile
        // showing this app would draw.
        val todo = AppRegistry.load().first { it.appId == "todo" }
        assertEquals(R.drawable.todo_ic_app, todo.iconRes)
    }
}

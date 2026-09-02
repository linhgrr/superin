package com.superin.apps.todo

import com.superin.platform.sdk.AppRegistry
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoEntryDiscoveryTest {
    @Test
    fun `service loader discovers todo entry`() {
        val entries = AppRegistry.load()
        assertTrue(entries.any { it.appId == "todo" && it.rootRoute == "todo" })
    }
}

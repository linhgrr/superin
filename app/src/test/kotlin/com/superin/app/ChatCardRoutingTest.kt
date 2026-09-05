package com.superin.app

import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.generated.ChatCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatCardRoutingTest {
    @Test
    fun `a card routes to its plugin's namespaced route`() {
        assertEquals("apps/todo", routeForCard(ChatCard(appId = "todo", title = "t"), setOf("todo")))
    }

    @Test
    fun `a card for an app that is not installed is not tappable`() {
        // An uninstalled app has no registered destination, so navigating
        // would throw. The card renders as plain text instead.
        assertNull(routeForCard(ChatCard(appId = "ghost", title = "t"), setOf("todo")))
    }

    @Test
    fun `the route matches what the registry would produce`() {
        // Guards against this file growing its own copy of the naming rule.
        assertEquals(
            AppRegistry.routeOf("todo"),
            routeForCard(ChatCard(appId = "todo", title = "t"), setOf("todo")),
        )
    }
}

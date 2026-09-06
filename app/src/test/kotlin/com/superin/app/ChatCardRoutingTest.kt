package com.superin.app

import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.generated.ChatCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatCardRoutingTest {
    @Test
    fun `a card is tappable when the entitled set contains its app`() {
        assertEquals(
            "apps/todo",
            routeForCard(
                ChatCard(appId = "todo", title = "t"),
                entitledAppIds = setOf("todo"),
                bundledAppIds = setOf("todo"),
            ),
        )
    }

    @Test
    fun `a card is not tappable once uninstalled, even though its app is still bundled`() {
        // R-T10a: the entitled set is known (the Store list loaded) and does not
        // contain "todo" -- e.g. the user just tapped Uninstall in the Store tab.
        // The app's code is still bundled in this build, but that must not make
        // a stale card tappable: bundling is a build-time fact, not the user's
        // per-app entitlement.
        assertNull(
            routeForCard(
                ChatCard(appId = "todo", title = "t"),
                entitledAppIds = emptySet(),
                bundledAppIds = setOf("todo"),
            ),
        )
    }

    @Test
    fun `an unknown entitled set falls back to the bundled set`() {
        // entitledAppIds == null means "not loaded yet" (Store request still in
        // flight, or it failed) -- not the same as "nothing is installed". A
        // store outage must not silently kill every card, so behaviour falls
        // back to today's build-membership check.
        assertEquals(
            "apps/todo",
            routeForCard(ChatCard(appId = "todo", title = "t"), entitledAppIds = null, bundledAppIds = setOf("todo")),
        )
    }

    @Test
    fun `an unknown entitled set still rejects an app that isn't bundled either`() {
        assertNull(
            routeForCard(ChatCard(appId = "ghost", title = "t"), entitledAppIds = null, bundledAppIds = setOf("todo")),
        )
    }

    @Test
    fun `an entitled app this build never bundled is still not tappable`() {
        // R-T10b: bundling is a hard precondition, not something entitlement can
        // substitute for. MainActivity registers a nav destination only for
        // bundledAppIds (AppRegistry.load()'s ServiceLoader entries), so a route to
        // an app that is entitled server-side but absent from this specific build
        // has no destination and navigate() would throw -- e.g. a staged server
        // rollout entitles "newapp" before this client's next release bundles its UI.
        assertNull(
            routeForCard(
                ChatCard(appId = "newapp", title = "t"),
                entitledAppIds = setOf("newapp"),
                bundledAppIds = setOf("todo"),
            ),
        )
    }

    @Test
    fun `an installed app this build bundles routes to its destination`() {
        assertEquals(AppRegistry.routeOf("todo"), routeForApp("todo", bundledAppIds = setOf("todo")))
    }

    @Test
    fun `an installed app this build never bundled has no destination`() {
        // The Apps tab lists what the server says is installed, so this is the case
        // that used to crash: navigate() on a route MainActivity never registered.
        assertNull(routeForApp("newapp", bundledAppIds = setOf("todo")))
    }

    @Test
    fun `the route matches what the registry would produce`() {
        // Does not by itself prove routeForCard delegates to AppRegistry.routeOf
        // rather than reformatting the same string inline -- today's format
        // happens to be identical either way, so this can't distinguish the two.
        // What it does guard: if AppRegistry.routeOf's format ever changes, this
        // test fails unless routeForCard's route is updated too, which is the
        // real protection delegation buys.
        assertEquals(
            AppRegistry.routeOf("todo"),
            routeForCard(
                ChatCard(appId = "todo", title = "t"),
                entitledAppIds = setOf("todo"),
                bundledAppIds = setOf("todo"),
            ),
        )
    }
}

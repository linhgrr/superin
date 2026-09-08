package com.superin.app

import com.superin.app.store.StoreContent
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.ScreenState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatCardRoutingTest {
    private fun catalog(vararg apps: StoreAppOut) = ScreenState.Data(StoreContent(apps.toList()))

    private fun app(id: String, name: String) = StoreAppOut(
        id = id,
        name = name,
        icon = "x",
        premium = false,
        installed = true,
    )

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
        // The entitled set is known (the Store list loaded) and does not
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
        // Bundling is a hard precondition, not something entitlement can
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
    fun `a card carries its params into the route`() {
        // What the whole params contract is for: the card opens the task the tool
        // just created, not Todo's list. The platform never reads "taskId" -- it is
        // Todo's own key (apps/todo/service/tools.py).
        val route = routeForCard(
            ChatCard(appId = "todo", title = "t", params = mapOf("taskId" to "abc")),
            entitledAppIds = setOf("todo"),
            bundledAppIds = setOf("todo"),
        )
        assertEquals(mapOf("taskId" to "abc"), AppRegistry.decodeParams(route!!.substringAfter("=")))
    }

    @Test
    fun `a card with no params routes exactly as it did before params existed`() {
        // The generated DTO leaves an optional field null, and MainActivity's tab
        // navigation compares route strings -- an empty query would not be equal.
        assertEquals(
            AppRegistry.routeOf("todo"),
            routeForCard(
                ChatCard(appId = "todo", title = "t"),
                entitledAppIds = setOf("todo"),
                bundledAppIds = setOf("todo"),
            ),
        )
    }

    @Test
    fun `params never make an unbundled or unentitled card tappable`() {
        // The two guards run before the route is built, so params cannot smuggle
        // a card past them.
        val card = ChatCard(appId = "todo", title = "t", params = mapOf("taskId" to "abc"))
        assertNull(routeForCard(card, entitledAppIds = emptySet(), bundledAppIds = setOf("todo")))
        assertNull(routeForCard(card, entitledAppIds = setOf("todo"), bundledAppIds = emptySet()))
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

    @Test
    fun `a plugin route takes its title from the catalog`() {
        assertEquals(
            "Việc cần làm",
            appTitleForRoute("apps/todo", catalog(app("todo", "Việc cần làm"))),
        )
    }

    @Test
    fun `a shell route has no plugin title`() {
        assertNull(appTitleForRoute("chat", catalog(app("todo", "Việc cần làm"))))
    }

    @Test
    fun `an unloaded catalog yields no title rather than a wrong one`() {
        assertNull(appTitleForRoute("apps/todo", ScreenState.Loading))
    }

    @Test
    fun `a failed catalog yields no title, so the shell falls back to the entry's own`() {
        // Loading is transient; Error is not. Whatever this returns is what the
        // title bar shows for the rest of the session, which is why MainActivity
        // pairs it with `?: stringResource(entry.titleRes)` rather than rendering
        // the null.
        assertNull(
            appTitleForRoute("apps/todo", ScreenState.Error(UserMessage(android.R.string.untitled))),
        )
    }

    @Test
    fun `a route for an app not in the catalog yields no title`() {
        assertNull(appTitleForRoute("apps/notes", catalog(app("todo", "Việc cần làm"))))
    }
}

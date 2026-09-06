package com.superin.platform.sdk

import androidx.compose.runtime.Composable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeEntry(override val appId: String) : AppEntry {
    // Any resource id will do: these tests are about id validation and ordering,
    // and this module ships no strings of its own to point at.
    override val descriptionRes = 0

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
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
    fun `a route with no params is unchanged by the params overload`() {
        // Load-bearing: MainActivity's tab navigation and launchSingleTop compare
        // route strings, so an empty map must not append an empty query.
        assertEquals(AppRegistry.routeOf("todo"), AppRegistry.routeOf("todo", emptyMap()))
    }

    @Test
    fun `params round-trip through the route's single argument`() {
        // The characters that break a naive encoding: `=` and `&` inside a *value*
        // get read as more query structure (this is the bug the first version
        // shipped -- see encodeParams' comment), a space is where `+`-vs-`%20`
        // disagreements show up, and non-ASCII is the case a Vietnamese or
        // Japanese title hits immediately.
        val params = mapOf(
            "taskId" to "68bc0f1e2a",
            "note" to "a=b&c=d",
            "title" to "mua sữa cho mèo",
            "blank" to "",
        )
        val route = AppRegistry.routeOf("todo", params)
        val encoded = route.substringAfter("?${AppRegistry.PARAMS_ARG}=")

        assertEquals(params, AppRegistry.decodeParams(encoded))
        // The property that makes the round trip hold through a NavHost too:
        // nothing in the token is touched by a URL decoder, so it does not matter
        // how many times the navigation library decodes it on the way.
        assertTrue(
            "not URL-opaque: $encoded",
            encoded.all { it.isLetterOrDigit() || it == '-' || it == '_' },
        )
    }

    @Test
    fun `a missing, blank or unreadable params argument decodes to an empty map`() {
        // Null is what the shell passes for a plugin opened from the Apps tab.
        // The last one is a hand-typed or truncated deep link: a user-supplied
        // string reaching a decoder must not crash the screen it opens.
        assertEquals(emptyMap<String, String>(), AppRegistry.decodeParams(null))
        assertEquals(emptyMap<String, String>(), AppRegistry.decodeParams(""))
        assertEquals(emptyMap<String, String>(), AppRegistry.decodeParams("!!not base64!!"))
    }

    @Test
    fun `a blank app id is rejected`() {
        assertThrows(IllegalStateException::class.java) {
            AppRegistry.validate(listOf(FakeEntry(" ")))
        }
    }
}

package com.superin.app.ui

import androidx.compose.runtime.Composable
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [appIconOf]'s three branches.
 *
 * A plain unit test, in `:app`, over a stub entry: the resolver never needs to know
 * that the todo plugin is the app that happens to ship a drawable today, and
 * `:platform-sdk`'s tests and `:apps-todo-ui`'s stay mutually ignorant. That the
 * todo plugin actually wires its `iconRes` is `TodoEntryDiscoveryTest`'s business,
 * next to the resource it names.
 */
class AppIconTest {

    private val generic = com.superin.platform.sdk.R.drawable.superin_ic_extension

    // A stand-in for a plugin's own R.drawable.<app_id>_ic_app: the resolver only ever
    // passes the id through, so any int proves the same thing a real one would.
    private val ownDrawable = 0x7f0800ff

    // Only `iconRes` is read here. Nothing composes this, so Content stays empty and
    // the other resource ids never have to resolve.
    private fun entry(icon: Int) = object : AppEntry {
        override val appId = "todo"
        override val titleRes = 0
        override val iconRes = icon
        override val descriptionRes = 0

        @Composable
        override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
    }

    @Test
    fun `a bundled plugin's own drawable wins over the catalogue's emoji`() {
        // The rule that inverts the title's: the catalogue wins for the name, the
        // plugin wins for the icon, because only the plugin ships a real asset.
        assertEquals(
            AppIcon.Drawable(ownDrawable),
            appIconOf("todo", bundled = mapOf("todo" to entry(ownDrawable)), emoji = "✅"),
        )
    }

    @Test
    fun `an app this build does not bundle falls back to the catalogue's emoji`() {
        // The Store lists apps that are not on this classpath. The emoji the server
        // sent is the only picture that exists for one of those.
        assertEquals(
            AppIcon.Emoji("📝"),
            appIconOf("notes", bundled = mapOf("todo" to entry(ownDrawable)), emoji = "📝"),
        )
    }

    @Test
    fun `an app with neither gets the generic mini-app symbol, never a blank tile`() {
        // StoreAppOut.icon is a non-null String, so "" is how "the catalogue has no
        // emoji either" actually arrives.
        assertEquals(
            AppIcon.Drawable(generic),
            appIconOf("notes", bundled = mapOf("todo" to entry(ownDrawable)), emoji = ""),
        )
        // Null is the chat card's shape of the same fact: no catalogue entry at all,
        // because the Store request has not landed yet.
        assertEquals(
            AppIcon.Drawable(generic),
            appIconOf("notes", bundled = mapOf("todo" to entry(ownDrawable)), emoji = null),
        )
    }
}

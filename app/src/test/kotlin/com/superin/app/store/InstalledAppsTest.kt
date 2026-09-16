package com.superin.app.store

import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.ScreenState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun app(id: String, installed: Boolean, entitled: Boolean = installed) =
    StoreAppOut(id = id, name = id, icon = "x", premium = false, installed = installed, entitled = entitled)

/**
 * The two sets the catalogue is read as, and the fact that they are not the same set.
 *
 * `installed` is what the user can *manage* -- the Apps tab's list, and the only place an
 * app can be uninstalled from. `entitled` is what they can *open*, which the server
 * decides and can withdraw at any time. Collapsing them made a lapsed premium install
 * vanish from the one tab that could remove it.
 */
class InstalledAppsTest {
    @Test
    fun `entitled apps are unknown while the store list is still loading`() {
        // Loading must yield null, not emptyList() -- "not answered yet" and "the
        // user installed nothing" are different facts, and routeForCard's fallback
        // depends on being able to tell them apart.
        assertNull(entitledApps(ScreenState.Loading))
    }

    @Test
    fun `entitled apps are unknown when the store request failed`() {
        assertNull(
            entitledApps(ScreenState.Error(UserMessage(com.superin.platform.sdk.R.string.superin_error_server_down))),
        )
    }

    @Test
    fun `entitled apps are the installed subset of a loaded catalog`() {
        val data = ScreenState.Data(
            StoreContent(listOf(app("todo", installed = true), app("notes", installed = false))),
        )
        assertEquals(listOf(app("todo", installed = true)), entitledApps(data))
    }

    @Test
    fun `an installed premium app stops being entitled once it expires`() {
        val data = ScreenState.Data(
            StoreContent(listOf(app("notes", installed = true, entitled = false))),
        )

        assertEquals(emptyList<StoreAppOut>(), entitledApps(data))
    }

    @Test
    fun `but it stays in the installed set, which is the one the Apps tab manages`() {
        // The counterpart to the test above, and the whole point of keeping two
        // predicates: an app the user cannot open is still an app they own a row for,
        // and the Apps tab is the only place that row can be deleted from.
        val locked = app("notes", installed = true, entitled = false)
        val content = StoreContent(listOf(locked, app("wallet", installed = false)))

        assertEquals(listOf(locked), content.installed())
        assertEquals(emptyList<StoreAppOut>(), content.entitled())
    }
}

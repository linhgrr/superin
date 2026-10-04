package com.superin.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.PlatformContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The wiring between a card's params and the plugin that receives them, exercised
 * through a real NavHost.
 *
 * `AppRegistryTest` proves the encoding round-trips and `ChatCardRoutingTest` proves
 * a card produces the right route string, but neither can see the step in between:
 * registering `routePatternOf` and pulling `PARAMS_ARG` back off the
 * `NavBackStackEntry`. Get that wrong -- register `routeOf` instead of the pattern,
 * read the wrong argument name -- and navigation either throws or silently hands the
 * plugin an empty map. Both are invisible to every pure-logic test in this module,
 * which is the same gap the Store and Apps screen tests exist to close.
 *
 * Calls `pluginDestinations`, the shell's real registration, rather than relisting it
 * here. An earlier version of this test mirrored those lines by hand and so could not
 * fail when the shell drifted from them. Only `MainActivity` itself is left out,
 * because building the real Activity means standing up the whole graph -- an HTTP
 * client and a device id this test never touches (see StoreScreenTest).
 *
 * What this cannot reach: the `remember(raw)` in `pluginDestinations` exists so a
 * plugin gets one map instance per route rather than a fresh one per recomposition.
 * The destination composes exactly once here and nothing a test can touch from
 * outside invalidates that scope, so dropping the `remember` leaves this file green.
 * Adding a seam to the shell purely to observe it would cost more than it proves --
 * the KDoc on `AppEntry.Content` is the contract, and review is what holds it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PluginRouteParamsTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    /** One entry per composition of the plugin, in order. */
    private val received = mutableListOf<Map<String, String>>()

    private inner class FakeEntry : AppEntry {
        override val appId = "fake"

        // Real resources: the shell's top bar renders the title, and the icon has to
        // resolve if anything ever draws it. The other two are never read here.
        override val titleRes = R.string.app_name
        override val iconRes = com.superin.platform.sdk.R.drawable.superin_ic_extension
        override val descriptionRes = 0

        @Composable
        override fun Content(platform: PlatformContext, params: Map<String, String>) {
            received += params
        }
    }

    /** Drives the shell's own plugin registration inside a real NavHost. */
    private fun show(startRoute: String) {
        val entry = FakeEntry()
        val platform = PlatformContext(platformHttp(dispatcher) { error("no request expected") })
        compose.setContent {
            val nav = rememberNavController()
            NavHost(nav, startDestination = "home") {
                composable("home") { }
                pluginDestinations(
                    entries = listOf(entry),
                    platform = platform,
                    onBack = {},
                    onAskSuperin = {},
                )
            }
            // In a LaunchedEffect, not in the composition body: navigating is an
            // effect, and inline it would run again on every recomposition.
            LaunchedEffect(Unit) { nav.navigate(startRoute) }
        }
        compose.waitForIdle()
    }

    @Test
    fun `a card's params arrive at the plugin that was opened`() {
        val params = mapOf("taskId" to "abc123", "note" to "a=b&c=d")

        show(AppRegistry.routeOf("fake", params))

        assertEquals(params, received.first())
    }

    @Test
    fun `the plugin's top bar is titled by the entry's own name`() {
        show(AppRegistry.routeOf("fake"))

        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.app_name)).assertIsDisplayed()
    }

    @Test
    fun `opening a plugin with no params hands it an empty map, not a crash`() {
        // The Apps tab's case: the shell navigates to the bare route, and the
        // pattern's optional argument has to absorb that rather than fail to match.
        show(AppRegistry.routeOf("fake"))

        assertEquals(emptyMap<String, String>(), received.first())
    }
}

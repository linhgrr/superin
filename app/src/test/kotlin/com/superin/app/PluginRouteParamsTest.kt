package com.superin.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import org.robolectric.annotation.Config

/**
 * The wiring between a card's params and the plugin that receives them, exercised
 * through a real NavHost.
 *
 * `AppRegistryTest` proves the encoding round-trips and `ChatCardRoutingTest` proves
 * a card produces the right route string, but neither can see the step in between:
 * `MainActivity` registering `routePatternOf` and pulling `PARAMS_ARG` back off the
 * `NavBackStackEntry`. Get that wrong -- register `routeOf` instead of the pattern,
 * read the wrong argument name -- and navigation either throws or silently hands the
 * plugin an empty map. Both are invisible to every pure-logic test in this module,
 * which is the same gap the Store and Apps screen tests exist to close.
 *
 * Mirrors MainActivity's registration rather than launching MainActivity itself: the
 * real Activity builds AppGraph, which needs AndroidKeyStore (see StoreScreenTest).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PluginRouteParamsTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    private val received = mutableListOf<Map<String, String>>()

    private inner class FakeEntry : AppEntry {
        override val appId = "fake"
        override val descriptionRes = 0

        @Composable
        override fun Content(platform: PlatformContext, params: Map<String, String>) {
            received += params
        }
    }

    /** The same three lines MainActivity's `entries.forEach` runs. */
    private fun show(startRoute: String) {
        val entry = FakeEntry()
        compose.setContent {
            val nav = rememberNavController()
            NavHost(nav, startDestination = "home") {
                composable("home") { }
                composable(AppRegistry.routePatternOf(entry.appId)) { backStackEntry ->
                    entry.Content(
                        PlatformContext(platformHttp(dispatcher) { error("no request expected") }),
                        AppRegistry.decodeParams(backStackEntry.arguments?.getString(AppRegistry.PARAMS_ARG)),
                    )
                }
            }
            nav.navigate(startRoute)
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
    fun `opening a plugin with no params hands it an empty map, not a crash`() {
        // The Apps tab's case: MainActivity navigates to the bare route, and the
        // pattern's optional argument has to absorb that rather than fail to match.
        show(AppRegistry.routeOf("fake"))

        assertEquals(emptyMap<String, String>(), received.first())
    }
}

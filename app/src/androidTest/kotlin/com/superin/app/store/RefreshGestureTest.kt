package com.superin.app.store

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.superin.app.JSON_HEADERS
import com.superin.app.R
import com.superin.app.TestAppEntry
import com.superin.app.activity.ActivityApi
import com.superin.app.activity.ActivityViewModel
import com.superin.app.activity.latest
import com.superin.app.notificationsViewModel
import com.superin.app.platformHttp
import com.superin.app.pluginDestinations
import com.superin.app.storeViewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

private const val WAIT_MS = 5_000L

@Composable
private fun TestPluginHost(entry: AppEntry, http: PlatformHttp) {
    val navController = rememberNavController()
    NavHost(navController, startDestination = AppRegistry.routeOf(entry.appId)) {
        pluginDestinations(
            entries = listOf(entry),
            platform = PlatformContext(http),
            onBack = {},
            onAskSuperin = {},
        )
    }
}

/**
 * The chain a JVM test can't reach: a real finger drag through `PullToRefreshBox`, down
 * through `StoreViewModel` or a test plugin's real `refresh()`, out over a real
 * `PlatformHttp`/`MockEngine` round trip, landing as a second GET. Each screen's own
 * indicator behaviour is already covered on the JVM -- this file asserts the one link
 * none of those tests can exercise: that the gesture itself, not just the ViewModel
 * method, is what a user's thumb reaches.
 *
 * `platformHttp(Dispatchers.IO) { ... }`, not a `TestDispatcher`: there is no virtual clock
 * on a device, so the ViewModel's coroutines and the mock engine both run on a real one.
 *
 * Method names are underscored for the same dex-version reason as
 * `PullToRefreshGestureTest`; the JVM suite keeps its sentence names.
 */
@RunWith(AndroidJUnit4::class)
class RefreshGestureTest {

    @get:Rule
    val compose = createComposeRule()

    // Resolved through the target app's own context, not RuntimeEnvironment (that's the
    // Robolectric-only accessor the JVM screen tests use) -- res/values-vi translates
    // these, and the label a hermetic test asserts on must not depend on a literal.
    private fun string(@StringRes id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    /**
     * `swipeDown()`'s default start/end span the target node's *own* height, which is
     * short for a list sitting under a TopAppBar and other header content -- Store's
     * list measured ~116dp tall, too short to cross material3's pull threshold, and a
     * swipe that never crosses it never calls `onRefresh` at all. A fixed, generously
     * long absolute distance instead, so every screen's own header size stays out of
     * the question this file is asking. In dp, not raw pixels -- `TouchInjectionScope`
     * is a `Density`, and a pixel constant is a different physical distance on every
     * device. `startY` a couple dp in rather than exactly 0 -- the node's own top edge is
     * sensitive to bounds rounding.
     */
    private fun SemanticsNodeInteraction.performPullDown() = performTouchInput {
        swipeDown(startY = 2.dp.toPx(), endY = 300.dp.toPx(), durationMillis = 300)
    }

    @Test
    fun swiping_down_the_Store_catalogue_reloads_it() {
        // Asserted on the request count and not on an indicator: the indicator is already
        // covered on the JVM, and what has never been executed is the path from a real
        // drag to a real reload.
        val requests = AtomicInteger(0)
        val apps = """[{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":false}]"""
        val http = platformHttp(Dispatchers.IO) {
            requests.incrementAndGet()
            respond(apps, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)
        val notifications = notificationsViewModel(
            platformHttp(Dispatchers.IO) { respond("""{"prefs":[]}""", HttpStatusCode.OK, JSON_HEADERS) },
        )
        compose.setContent {
            SuperinTheme {
                StoreRoute(
                    vm,
                    notifications,
                    bundled = emptyMap(),
                    snackbarHostState = SnackbarHostState(),
                    onOpenApp = {},
                    onPrompt = { _, _ -> },
                    onToggleNotifications = { _, _ -> },
                )
            }
        }
        vm.refresh()
        compose.waitUntil(WAIT_MS) { requests.get() >= 1 }

        compose.onNode(hasScrollAction().and(hasAnyDescendant(hasText("Todo")))).performPullDown()
        compose.waitUntil(WAIT_MS) { requests.get() >= 2 }
    }

    @Test
    fun swiping_down_the_empty_Apps_tab_reloads_it() {
        // The case task 4's verticalScroll exists for, on the branch that has no list to
        // scroll. Serve a catalogue with nothing installed so the empty branch renders.
        val requests = AtomicInteger(0)
        val http = platformHttp(Dispatchers.IO) {
            requests.incrementAndGet()
            respond("[]", HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)
        val notifications = notificationsViewModel(
            platformHttp(Dispatchers.IO) { respond("""{"prefs":[]}""", HttpStatusCode.OK, JSON_HEADERS) },
        )
        // Its own client, so the activity reads the tab makes on entry and on pull never count
        // as the catalogue reload this test waits for.
        val activity = ActivityViewModel(
            ActivityApi(
                platformHttp(Dispatchers.IO) {
                    respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, JSON_HEADERS)
                },
            ),
        )
        compose.setContent {
            SuperinTheme {
                val activityState by activity.state.collectAsStateWithLifecycle()
                AppsRoute(
                    vm,
                    notifications,
                    latestActivity = activityState.latest,
                    onRefreshActivity = activity::refresh,
                    bundled = emptyMap(),
                    snackbarHostState = SnackbarHostState(),
                    onOpenApp = {},
                    onBrowseStore = {},
                    onPrompt = { _, _ -> },
                    onToggleNotifications = { _, _ -> },
                    onOpenActivity = {},
                )
            }
        }
        vm.refresh()
        compose.waitUntil(WAIT_MS) { requests.get() >= 1 }

        // By the empty-state text itself, not by hasScrollAction(): selecting on the
        // mechanism means a mutation that removes verticalScroll kills the test at node
        // lookup (no node has ScrollBy left) rather than at the refresh, which only
        // proves "no verticalScroll -> no scroll semantics" -- already asserted
        // structurally in task 4. Touch dispatches up the tree, so a swipe starting on
        // this Text still reaches the parent's verticalScroll and the box's nested-scroll
        // connection, which is the behaviour this test exists to prove.
        compose.onNode(hasText(string(R.string.apps_empty_title))).performPullDown()
        compose.waitUntil(WAIT_MS) { requests.get() >= 2 }
    }

    @Test
    fun swiping_down_a_plugin_list_reloads_it() {
        // The plugin boundary, using a shell-owned AppEntry so this suite is independent
        // of the plugins present in the build.
        val requests = AtomicInteger(0)
        val http = platformHttp(Dispatchers.IO) {
            requests.incrementAndGet()
            respond("Test item", HttpStatusCode.OK, JSON_HEADERS)
        }
        val entry = TestAppEntry()
        compose.setContent { SuperinTheme { TestPluginHost(entry, http) } }
        compose.waitUntil(WAIT_MS) { requests.get() >= 1 }

        compose.onNode(hasScrollAction().and(hasAnyDescendant(hasText("Test item")))).performPullDown()
        compose.waitUntil(WAIT_MS) { requests.get() >= 2 }
    }

    @Test
    fun swiping_down_an_empty_plugin_list_reloads_it() {
        // The shared fake keeps an explicit empty branch so the scrollable surface gets
        // the same functional check as its populated list.
        val requests = AtomicInteger(0)
        val http = platformHttp(Dispatchers.IO) {
            requests.incrementAndGet()
            respond("", HttpStatusCode.OK, JSON_HEADERS)
        }
        val entry = TestAppEntry()
        compose.setContent { SuperinTheme { TestPluginHost(entry, http) } }
        compose.waitUntil(WAIT_MS) { requests.get() >= 1 }

        // Same reasoning as the Apps empty case: select by the empty-state text, not by
        // hasScrollAction(), so a dropped verticalScroll kills this test at the refresh
        // that never arrives, not at a node lookup that finds nothing.
        compose.onNode(hasText(string(R.string.apps_empty_title))).performPullDown()
        compose.waitUntil(WAIT_MS) { requests.get() >= 2 }
    }
}

package com.superin.app.ui

import androidx.annotation.StringRes
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.superin.app.JSON_HEADERS
import com.superin.app.R
import com.superin.app.StoreApi
import com.superin.app.StoreViewModel
import com.superin.app.platformHttp
import com.superin.apps.todo.TodoApi
import com.superin.apps.todo.TodoScreen
import com.superin.apps.todo.TodoViewModel
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import com.superin.apps.todo.R as TodoR

private const val WAIT_MS = 5_000L

/**
 * The chain a JVM test can't reach: a real finger drag through `PullToRefreshBox`, down
 * through `StoreViewModel`/`TodoViewModel`'s real `refresh()`, out over a real
 * `PlatformHttp`/`MockEngine` round trip, landing as a second GET. Every screen's own
 * indicator behaviour is already covered on the JVM (`StoreScreenTest`, `AppsScreenTest`,
 * `TodoScreenTest`) -- this file asserts the one link none of them can exercise: that the
 * gesture itself, not just the ViewModel method, is what a user's thumb reaches.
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
        val vm = StoreViewModel(StoreApi(http))
        compose.setContent { SuperinTheme { StoreScreen(vm, bundled = emptyMap()) {} } }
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
        val vm = StoreViewModel(StoreApi(http))
        compose.setContent {
            SuperinTheme { AppsScreen(vm, bundled = emptyMap(), onOpenApp = {}, onBrowseStore = {}) }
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
        compose.onNode(hasText(string(R.string.apps_empty))).performPullDown()
        compose.waitUntil(WAIT_MS) { requests.get() >= 2 }
    }

    @Test
    fun swiping_down_the_Todo_list_reloads_it() {
        // The plugin surface, and the shape tools/new_app.py stamps.
        val requests = AtomicInteger(0)
        val body = """{"items":[{"id":"1","title":"Mua sua","done":false,"created_at":"now"}],"next_cursor":null}"""
        val http = platformHttp(Dispatchers.IO) {
            requests.incrementAndGet()
            respond(body, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = TodoViewModel(TodoApi(http))
        // TodoScreen calls vm.refresh() from its own LaunchedEffect(Unit), so the first
        // load needs no priming -- count from here.
        compose.setContent { SuperinTheme { TodoScreen(vm) } }
        compose.waitUntil(WAIT_MS) { requests.get() >= 1 }

        compose.onNode(hasScrollAction().and(hasAnyDescendant(hasText("Mua sua")))).performPullDown()
        compose.waitUntil(WAIT_MS) { requests.get() >= 2 }
    }

    @Test
    fun swiping_down_an_empty_Todo_list_reloads_it() {
        // Todo's own empty branch, so task 6's verticalScroll gets the same functional
        // check Apps' does rather than only the structural one.
        val requests = AtomicInteger(0)
        val http = platformHttp(Dispatchers.IO) {
            requests.incrementAndGet()
            respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = TodoViewModel(TodoApi(http))
        compose.setContent { SuperinTheme { TodoScreen(vm) } }
        compose.waitUntil(WAIT_MS) { requests.get() >= 1 }

        // Same reasoning as the Apps empty case: select by the empty-state text, not by
        // hasScrollAction(), so a dropped verticalScroll kills this test at the refresh
        // that never arrives, not at a node lookup that finds nothing.
        compose.onNode(hasText(string(TodoR.string.todo_empty))).performPullDown()
        compose.waitUntil(WAIT_MS) { requests.get() >= 2 }
    }
}

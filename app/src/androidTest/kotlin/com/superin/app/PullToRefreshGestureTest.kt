package com.superin.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * The material3 contract the whole pull-to-refresh design rests on, executed on a real
 * device for the first time -- every other test in this repo runs on the JVM, and none of
 * them performs a finger drag. No app code involved: these three cases are about
 * `PullToRefreshBox` alone.
 *
 * Method names are underscored, not this repo's usual backtick sentence: D8 picks its dex
 * file version from `minSdk` (26), and a space in a method name is rejected below dex
 * version 040 regardless of the device the test actually runs on -- the JVM suite is
 * unaffected and keeps its sentence names.
 *
 * `androidx.compose.ui.test.junit4.createComposeRule()`, not the `.v2` overload used by
 * every Robolectric screen test in this repo -- there is no virtual clock to share with on
 * a device, so `waitForIdle()` replaces `advanceUntilIdle()`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
class PullToRefreshGestureTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun a_drag_down_a_scrollable_child_fires_the_refresh() {
        // The base case. If this fails, nothing else in this file means anything and
        // pull-to-refresh is not usable on this material3 version at all.
        val fired = AtomicInteger(0)
        compose.setContent {
            SuperinTheme {
                PullToRefreshBox(isRefreshing = false, onRefresh = { fired.incrementAndGet() }) {
                    LazyColumn(Modifier.fillMaxSize().testTag("child")) {
                        items(50) { Text("Row $it") }
                    }
                }
            }
        }

        compose.onNodeWithTag("child").performTouchInput { swipeDown() }
        compose.waitForIdle()

        assertEquals(1, fired.get())
    }

    @Test
    fun a_drag_down_a_non_scrollable_child_fires_nothing() {
        // The negative control, and the reason Apps' and Todo's empty branches were
        // touched at all: PullToRefreshModifierNode implements NestedScrollConnection
        // and exposes no pointer input, so a child that dispatches no scroll events
        // swallows the pull silently.
        val fired = AtomicInteger(0)
        compose.setContent {
            SuperinTheme {
                PullToRefreshBox(isRefreshing = false, onRefresh = { fired.incrementAndGet() }) {
                    Box(Modifier.fillMaxSize().testTag("child")) {
                        Text("static content")
                    }
                }
            }
        }

        compose.onNodeWithTag("child").performTouchInput { swipeDown() }
        compose.waitForIdle()

        assertEquals(0, fired.get())
    }

    @Test
    fun a_drag_down_a_verticalScroll_child_with_nothing_to_scroll_still_fires_the_refresh() {
        // The fix the previous case justifies -- and the case easiest to get wrong,
        // because a verticalScroll with zero scroll range still has to dispatch its
        // pre-scroll to the parent connection before discovering it has nowhere to go.
        val fired = AtomicInteger(0)
        compose.setContent {
            SuperinTheme {
                PullToRefreshBox(isRefreshing = false, onRefresh = { fired.incrementAndGet() }) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("child")) {
                        Text("one short line, nowhere near a scrollable height")
                    }
                }
            }
        }

        compose.onNodeWithTag("child").performTouchInput { swipeDown() }
        compose.waitForIdle()

        assertEquals(1, fired.get())
    }
}

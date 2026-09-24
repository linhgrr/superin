package com.superin.apps.reminders

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private const val EMPTY_PAGE = "{\"items\":[],\"next_cursor\":null}"

/**
 * The one row of the platform's behaviour table that a plugin cannot get right by
 * accident: a first load still in flight must read as a spinner, never as an empty
 * list. A screen that starts from an empty payload and asks `if (items.isEmpty())`
 * tells a user with data that they have none for as long as the request takes, and
 * for good if it fails -- which is why the platform draws Loading and Error itself
 * and runs this screen's slot only for Data.
 *
 * Plugin discovery is deliberately not tested here: :app's AppEntryConformanceTest
 * covers every bundled plugin at once, and a per-plugin copy is the duplication it
 * replaced.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Plain Application: this test needs Resources and nothing the real app builds in
// onCreate(), so a failure there would otherwise surface as a broken screen test.
@Config(application = android.app.Application::class)
class RemindersScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // Resolved rather than hard-coded: values-vi/ translates these, and the label a
    // hermetic test asserts on must not depend on the JVM's default locale.
    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `a first load in flight is a spinner, not an empty list`() {
        val hang = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            // Never answers while the assertions below run.
            hang.await()
            respond(EMPTY_PAGE, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = RemindersViewModel(RemindersApi(http))
        // The Route: this test is about the wiring from a real ViewModel to the screen,
        // which is exactly what the Route owns. RemindersScreen itself needs no ViewModel,
        // and is covered from state literals by its previews.
        compose.setContent { SuperinTheme { RemindersRoute(vm) } }

        // Asserts the spinner rendered, not merely that the empty line did not: a
        // blank screen would pass the second assertion on its own.
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.onNodeWithText(string(R.string.reminders_empty)).assertDoesNotExist()
    }
}

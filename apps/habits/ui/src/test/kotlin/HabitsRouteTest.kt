package com.superin.apps.habits

import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

private fun row(id: String) = """{"id":"$id","name":"Habit $id","streak":0,"checked_today":false,""" +
    """"week":[false,false,false,false,false,false,false],"paused":false,"resume_on":null,"week_paused":[false,false,false,false,false,false,false]}"""

/** The real [HabitsRoute] over a real ViewModel and API on a fake transport (ExpensesRouteTest's shape). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class HabitsRouteTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a card's habit is opened once, not again when the Activity is recreated`() {
        val statsReads = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            val path = request.url.encodedPath
            if (path.endsWith("/stats")) statsReads += path
            val body = if (path.endsWith("/stats")) {
                """{"streak":0,"best_streak":0,"total":0,"days":[]}"""
            } else {
                "[${row("h1")},${row("h2")}]"
            }
            respond(body, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = HabitsViewModel(HabitsApi(http)) { LocalDate.of(2026, 10, 5) }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { SuperinTheme { HabitsRoute(vm, openHabitId = "h2") } }
        compose.waitForIdle()
        dispatcher.scheduler.advanceUntilIdle()
        compose.waitForIdle()
        assertEquals(1, statsReads.size)

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        dispatcher.scheduler.advanceUntilIdle()
        compose.waitForIdle()

        assertEquals(1, statsReads.size)
    }
}

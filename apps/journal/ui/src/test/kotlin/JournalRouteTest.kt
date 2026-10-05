package com.superin.apps.journal

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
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
import java.time.YearMonth

private fun row(n: Int): String {
    val day = LocalDate.of(2026, 9, 31 - n)
    return """{"id":"s$n","text":"entry $n","mood":"okay","day":"$day",""" +
        """"created_at":"${day}T09:00:00Z","updated_at":"${day}T09:00:00Z"}"""
}

// Thirty September entries, newest first, so "entry 30" (the 1st) starts far below the fold.
private val SEPTEMBER_PAGE = (1..30).joinToString(",", prefix = """{"items":[""", postfix = "]}") { row(it) }
private const val EMPTY_PAGE = """{"items":[]}"""

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class JournalRouteTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun settle() {
        compose.waitForIdle()
        dispatcher.scheduler.advanceUntilIdle()
        compose.waitForIdle()
    }

    /** A ViewModel over a server with entries in September only; [months] records each GET's month. */
    private fun vmOver(months: MutableList<String?>): JournalViewModel {
        val http = platformHttp(dispatcher) { request ->
            val month = request.url.parameters["month"]
            months += month
            respond(if (month == "2026-09") SEPTEMBER_PAGE else EMPTY_PAGE, HttpStatusCode.OK, JSON_HEADERS)
        }
        return JournalViewModel(JournalApi(http)) { LocalDate.of(2026, 10, 5) }
    }

    @Test
    fun `a card's month is applied once, not again when the Activity is recreated`() {
        val months = mutableListOf<String?>()
        val vm = vmOver(months)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SuperinTheme { JournalRoute(vm, focusEntryId = null, focusMonth = YearMonth.of(2026, 9)) }
        }
        settle()
        assertEquals(listOf<String?>("2026-09"), months)

        // The user leaves the card's month; a rotation must not snap them back to it.
        compose.runOnIdle { vm.nextMonth() }
        dispatcher.scheduler.advanceUntilIdle()
        restoration.emulateSavedInstanceStateRestore()
        settle()

        assertEquals(listOf<String?>("2026-09", "2026-10"), months)
    }

    @Test
    fun `a card's entry is scrolled to once, not again when the Activity is recreated`() {
        val vm = vmOver(mutableListOf())
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SuperinTheme { JournalRoute(vm, focusEntryId = "s30", focusMonth = YearMonth.of(2026, 9)) }
        }
        settle()
        compose.onNodeWithText("entry 30").assertIsDisplayed()

        // The user scrolls back up; a rotation must not pull them down to the card's entry again.
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        settle()
        compose.onAllNodesWithText("entry 30").assertCountEquals(0)
        restoration.emulateSavedInstanceStateRestore()
        settle()

        compose.onAllNodesWithText("entry 30").assertCountEquals(0)
    }
}

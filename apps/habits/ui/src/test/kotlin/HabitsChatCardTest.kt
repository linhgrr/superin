package com.superin.apps.habits

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val NAME = "Drink 8 glasses of water"
private val MONDAY = LocalDate.of(2026, 10, 5)

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class HabitsChatCardTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private val resources get() = RuntimeEnvironment.getApplication().resources

    private fun string(id: Int) = resources.getString(id)

    /** What habits.check_in / habits.create put in `params` (apps/habits/service/tools.py `_card`). */
    private fun cardParams(event: String = "checked_in", week: String = "1111111", day: String = "2026-10-05") =
        mapOf("habitId" to "h1", "day" to day, "streak" to "12", "week" to week, "event" to event)

    private fun chatCard(params: Map<String, String>) = ChatCard(appId = "habits", title = NAME, params = params)

    private fun card(params: Map<String, String> = cardParams()) = checkNotNull(habitCardOf(chatCard(params)))

    private val dateFormat
        get() = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(resources.configuration.locales[0])

    private fun dot(day: LocalDate) = compose.onNodeWithContentDescription(dateFormat.format(day))

    private fun show(card: HabitCard, today: LocalDate = MONDAY) {
        compose.setContent {
            SuperinTheme {
                HabitsChatCard(card, HabitCardUi(card.streak, card.week), today, onToggle = {}, onOpen = {})
            }
        }
    }

    @Test
    fun `params become the card, every event parses, and anything malformed is not Habits' to draw`() {
        assertEquals(
            HabitCard("h1", NAME, MONDAY, 12, List(7) { true }, HabitCardEvent.CheckedIn),
            habitCardOf(chatCard(cardParams())),
        )
        assertEquals(HabitCardEvent.Created, habitCardOf(chatCard(cardParams(event = "created")))?.event)
        assertEquals(HabitCardEvent.Renamed, habitCardOf(chatCard(cardParams(event = "renamed")))?.event)
        assertEquals("c1", habitCardOf(chatCard(cardParams()).copy(id = "c1"))?.cardId)
        listOf(
            cardParams() - "habitId",
            // An event this build does not know: the default card, never a crash.
            cardParams(event = "archived"),
            cardParams(week = "111111"),
            cardParams(week = "11111x1"),
            cardParams(day = "yesterday"),
            cardParams() + ("streak" to "many"),
        ).forEach { assertNull(it.toString(), habitCardOf(chatCard(it))) }
    }

    @Test
    fun `paused and resumed events parse, and a missing week_paused reads as all false`() {
        val paused = habitCardOf(chatCard(cardParams(event = "paused") + ("week_paused" to "0000011")))
        assertEquals(HabitCardEvent.Paused, paused?.event)
        assertEquals(List(5) { false } + listOf(true, true), paused?.weekPaused)
        assertEquals(HabitCardEvent.Resumed, habitCardOf(chatCard(cardParams(event = "resumed")))?.event)
        assertEquals(List(7) { false }, habitCardOf(chatCard(cardParams()))?.weekPaused)
        // Present but malformed is as malformed as a bad week: not Habits' to draw.
        assertNull(habitCardOf(chatCard(cardParams() + ("week_paused" to "00011"))))
    }

    @Test
    fun `a paused card says so and draws its paused days as dashes, a checked one as checked`() {
        show(card(cardParams(event = "paused", week = "1111101") + ("week_paused" to "0000011")))

        compose.onNodeWithText(string(R.string.habits_card_paused), useUnmergedTree = true).assertIsDisplayed()
        dot(MONDAY).assertIsOn()
        compose.onNodeWithContentDescription(
            resources.getString(R.string.habits_dot_paused, dateFormat.format(MONDAY.minusDays(1))),
        ).assertIsOff()
    }

    @Test
    fun `a resumed card says so`() {
        show(card(cardParams(event = "resumed")))

        compose.onNodeWithText(string(R.string.habits_card_resumed), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a check-in card says so, shows the streak and the dots ending on its day, and offers Undo`() {
        show(card(cardParams(week = "1111101")))

        compose.onNodeWithText(string(R.string.habits_card_checked_in), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(NAME, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(resources.getQuantityString(R.plurals.habits_streak, 12, 12), useUnmergedTree = true)
            .assertIsDisplayed()
        dot(MONDAY).assertIsOn()
        dot(MONDAY.minusDays(1)).assertIsOff()
        compose.onNodeWithText(string(R.string.habits_undo)).assertIsDisplayed()
    }

    @Test
    fun `the dots end on the card's own day across a week and month boundary`() {
        show(card(cardParams(day = "2026-10-01", week = "1000001")))

        dot(LocalDate.of(2026, 9, 25)).assertIsOn()
        dot(LocalDate.of(2026, 9, 26)).assertIsOff()
        dot(LocalDate.of(2026, 10, 1)).assertIsOn()
        dot(LocalDate.of(2026, 10, 2)).assertDoesNotExist()
    }

    @Test
    fun `a created card offers Check in`() {
        show(card(cardParams(event = "created", week = "0000000")))

        compose.onNodeWithText(string(R.string.habits_card_created), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.habits_check_in)).assertIsDisplayed()
    }

    @Test
    fun `a renamed card says the habit was renamed and keeps its streak`() {
        show(card(cardParams(event = "renamed", week = "1111101")))

        compose.onNodeWithText(string(R.string.habits_card_renamed), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(NAME, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(resources.getQuantityString(R.plurals.habits_streak, 12, 12), useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun `a paused card offers no Undo or Check in`() {
        show(card(cardParams(event = "paused")))

        compose.onNodeWithText(string(R.string.habits_undo)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.habits_check_in)).assertDoesNotExist()
    }

    @Test
    fun `a renamed card offers no Undo or Check in`() {
        show(card(cardParams(event = "renamed")))

        compose.onNodeWithText(string(R.string.habits_undo)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.habits_check_in)).assertDoesNotExist()
    }

    @Test
    fun `a card six days old still offers Undo`() {
        show(card(cardParams(day = "2026-09-29")))

        compose.onNodeWithText(string(R.string.habits_undo)).assertIsDisplayed()
    }

    @Test
    fun `a card older than the 7-day window offers no action, which the server would refuse`() {
        show(card(cardParams(day = "2026-09-28")))

        compose.onNodeWithText(string(R.string.habits_undo)).assertDoesNotExist()
    }

    @Test
    fun `Undo removes the check-in on the card's day, then the card offers Check in with the new streak`() =
        runTest(dispatcher) {
            val requests = mutableListOf<String>()
            val http = platformHttp(dispatcher) { request ->
                requests += "${request.method.value} ${request.url.encodedPath}?${request.url.encodedQuery}"
                val on = request.method == HttpMethod.Put
                respond(
                    """{"id":"h1","name":"$NAME","streak":${if (on) 12 else 11},"checked_today":$on,""" +
                        """"week":[true,true,true,true,true,true,$on],"paused":false,"resume_on":null,"week_paused":[false,false,false,false,false,false,false]}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            }
            val vm = HabitCardViewModel(HabitsApi(http), card()) { MONDAY }

            vm.toggle()
            advanceUntilIdle()

            assertEquals(listOf("DELETE /v1/apps/habits/habits/h1/checkins/2026-10-05?today=2026-10-05"), requests)
            assertEquals(HabitCardUi(11, List(6) { true } + false), vm.state.value)
            assertFalse(vm.state.value.checked)

            vm.toggle()
            advanceUntilIdle()
            assertEquals("PUT /v1/apps/habits/habits/h1/checkins/2026-10-05?today=2026-10-05", requests.last())
            assertTrue(vm.state.value.checked)
        }

    @Test
    fun `after an action an older card draws the server's week, shifted to end on the card's day`() =
        runTest(dispatcher) {
            // The server's week ends Wednesday Oct 7: Oct 1 … Oct 7, with Monday Oct 5 now undone.
            val http = platformHttp(dispatcher) {
                respond(
                    """{"id":"h1","name":"$NAME","streak":0,"checked_today":false,""" +
                        """"week":[true,false,true,true,false,false,false],"paused":false,"resume_on":null,"week_paused":[false,false,false,false,false,false,false]}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            }
            // The card's week ends Monday Oct 5: Sep 29 … Oct 5, all checked when it was made.
            val vm = HabitCardViewModel(HabitsApi(http), card()) { MONDAY.plusDays(2) }

            vm.toggle()
            advanceUntilIdle()

            // Sep 29 and Sep 30 are older than the server's week, so they keep the card's dots.
            assertEquals(listOf(true, true, true, false, true, true, false), vm.state.value.week)
        }

    @Test
    fun `a failed Undo keeps the check-in and says why`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) {
            respond(
                """{"error":{"code":"habits_not_found","params":{},"request_id":"r"}}""",
                HttpStatusCode.NotFound,
                JSON_HEADERS,
            )
        }
        val vm = HabitCardViewModel(HabitsApi(http), card()) { MONDAY }

        vm.toggle()
        advanceUntilIdle()

        assertTrue(vm.state.value.checked)
        assertFalse(vm.state.value.pending)
        assertEquals(UserMessage(R.string.habits_not_found), vm.state.value.error)
    }

    @Test
    fun `a toggle tapped while the request is in flight sends nothing more and disables the action`() =
        runTest(dispatcher) {
            val requests = mutableListOf<String>()
            val gate = CompletableDeferred<Unit>()
            val http = platformHttp(dispatcher) { request ->
                requests += "${request.method.value} ${request.url.encodedPath}?${request.url.encodedQuery}"
                gate.await()
                respond(
                    """{"id":"h1","name":"$NAME","streak":12,"checked_today":true,""" +
                        """"week":[true,true,true,true,true,true,true],"paused":false,"resume_on":null,"week_paused":[false,false,false,false,false,false,false]}""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            }
            val card = card(cardParams(week = "1111110"))
            val vm = HabitCardViewModel(HabitsApi(http), card) { MONDAY }
            compose.setContent {
                SuperinTheme {
                    HabitsChatCard(card, vm.state.collectAsState().value, MONDAY, onToggle = vm::toggle, onOpen = {})
                }
            }

            vm.toggle()
            vm.toggle()
            advanceUntilIdle()
            compose.waitForIdle()

            compose.onNodeWithText(string(R.string.habits_check_in)).assertIsNotEnabled()
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(1, requests.size)
            assertTrue(vm.state.value.checked)
        }

    @Test
    fun `AppEntry ChatCard falls back to DefaultChatCard for params it cannot parse`() {
        val http = platformHttp(dispatcher) { respond("", HttpStatusCode.NoContent) }
        val card = chatCard(mapOf("habitId" to "h1"))
        compose.setContent { SuperinTheme { HabitsAppEntry().ChatCard(card, PlatformContext(http), null) } }
        compose.onNodeWithText(NAME, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.habits_undo)).assertDoesNotExist()
    }
}

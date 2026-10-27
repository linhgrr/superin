package com.superin.apps.reminders

import android.text.format.DateUtils
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.Repeat
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val WEEKLY_R1 =
    """{"id":"r1","text":"Đi tắm","at":null,"repeat":{"every":"week","time":"07:00","start":"2026-09-01","tz":"Asia/Ho_Chi_Minh","interval":2,"weekdays":[0,2]},"next_fire_at":"2026-09-25T00:00:00Z"}"""

private val CREATED_R2 = WEEKLY_R1.replaceFirst("\"id\":\"r1\"", "\"id\":\"r2\"")

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class RemindersChatCardTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `params become the card, a repeat included`() {
        val card = ChatCard(
            appId = "reminders",
            title = "Đi tắm",
            params = mapOf(
                "reminderId" to "r1",
                "nextFireAt" to "1789291800000",
                "every" to "week",
                "interval" to "2",
                "time" to "07:00",
                "weekdays" to "0,2",
            ),
        )
        assertEquals(
            ReminderCard(
                "r1",
                "Đi tắm",
                1_789_291_800_000,
                CardRepeat(Repeat.Every.week, 2, listOf(0, 2), null, "07:00"),
            ),
            reminderCardOf(card),
        )
        assertNull(reminderCardOf(ChatCard(appId = "reminders", title = "x", params = emptyMap())))
        assertNull(reminderCardOf(ChatCard(appId = "reminders", title = "x", params = mapOf("reminderId" to "r1"))))
    }

    @Test
    fun `the event param tells a changed reminder from a new one, and an old or unknown one reads as new`() {
        val params = mapOf("reminderId" to "r1", "nextFireAt" to "1789291800000")
        fun eventOf(extra: Map<String, String>) =
            reminderCardOf(ChatCard(appId = "reminders", title = "Đi tắm", params = params + extra))?.event

        assertEquals(ReminderCardEvent.Updated, eventOf(mapOf("event" to "updated")))
        assertEquals(ReminderCardEvent.Added, eventOf(mapOf("event" to "added")))
        // A card stored before the param existed.
        assertEquals(ReminderCardEvent.Added, eventOf(emptyMap()))
        // An event this build does not know still draws the card.
        assertEquals(ReminderCardEvent.Added, eventOf(mapOf("event" to "snoozed")))
    }

    @Test
    fun `an updated card's headline says the reminder was updated`() {
        val card = ReminderCard("r1", "Đi tắm", 1_789_291_800_000, null, ReminderCardEvent.Updated)
        compose.setContent {
            SuperinTheme {
                ReminderChatCard(card, ReminderCardUi("r1"), card.nextFireAt, onEdit = {}, onDelete = {}, onUndo = {})
            }
        }
        compose.onNodeWithText(string(R.string.reminders_card_updated), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_card_set), useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.reminders_card_edit)).assertIsDisplayed()
    }

    @Test
    fun `the card shows when it fires next and how it repeats`() {
        val now = 1_789_200_000_000L
        val card = ReminderCard(
            "r1",
            "Đi tắm",
            1_789_291_800_000,
            CardRepeat(Repeat.Every.day, 1, emptyList(), null, "07:00"),
        )
        compose.setContent {
            SuperinTheme { ReminderChatCard(card, ReminderCardUi("r1"), now, onEdit = {}, onDelete = {}, onUndo = {}) }
        }
        val context = RuntimeEnvironment.getApplication()
        val relativeDay =
            DateUtils.getRelativeTimeSpanString(
                card.nextFireAt,
                now,
                DateUtils.DAY_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_ALL,
            )
        val expectedWhen = context.getString(
            R.string.reminders_card_when,
            relativeDay,
            DateUtils.formatDateTime(context, card.nextFireAt, DateUtils.FORMAT_SHOW_TIME),
        )
        compose.onNodeWithText(expectedWhen, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_card_set), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_card_edit)).assertIsDisplayed()
    }

    @Test
    fun `the until param becomes the card's end and is shown on its repeat line`() {
        val params = mapOf(
            "reminderId" to "r1",
            "nextFireAt" to "1789291800000",
            "every" to "day",
            "time" to "07:00",
            "until" to "2026-10-31",
        )
        val card = reminderCardOf(ChatCard(appId = "reminders", title = "Đi tắm", params = params))!!
        assertEquals(LocalDate.of(2026, 10, 31), card.repeat?.until)
        // A card from before the param, or one whose until does not parse, reads as a repeat with no end.
        fun untilOf(params: Map<String, String>) =
            reminderCardOf(ChatCard(appId = "reminders", title = "x", params = params))!!.repeat?.until
        assertNull(untilOf(params - "until"))
        assertNull(untilOf(params + ("until" to "soon")))

        val now = 1_789_200_000_000L
        compose.setContent {
            SuperinTheme { ReminderChatCard(card, ReminderCardUi("r1"), now, onEdit = {}, onDelete = {}, onUndo = {}) }
        }
        val resources = RuntimeEnvironment.getApplication().resources
        val locale = resources.configuration.locales[0]
        val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        val line = repeatSummary(
            resources,
            Repeat.Every.day,
            1,
            emptyList(),
            null,
            "07:00",
            locale,
            LocalDate.of(2026, 10, 31),
            today,
        )
        assertTrue(line, line.endsWith(" until Oct 31"))
        compose.onNodeWithText(line, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a moment already past shows its date, not a relative span`() {
        val card = ReminderCard("r1", "Đi tắm", 1_789_291_800_000, null)
        val now = card.nextFireAt + 3 * DateUtils.DAY_IN_MILLIS
        compose.setContent {
            SuperinTheme { ReminderChatCard(card, ReminderCardUi("r1"), now, onEdit = {}, onDelete = {}, onUndo = {}) }
        }
        val context = RuntimeEnvironment.getApplication()
        val expectedWhen = context.getString(
            R.string.reminders_card_when,
            DateUtils.formatDateTime(
                context,
                card.nextFireAt,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL,
            ),
            DateUtils.formatDateTime(context, card.nextFireAt, DateUtils.FORMAT_SHOW_TIME),
        )
        compose.onNodeWithText(expectedWhen, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a deleted card offers Undo and nothing else`() {
        val card = ReminderCard("r1", "Đi tắm", 1_789_291_800_000, null)
        var undone = 0
        compose.setContent {
            SuperinTheme {
                ReminderChatCard(
                    card,
                    ReminderCardUi("r1", deleted = true, canUndo = true),
                    0L,
                    onEdit = {},
                    onDelete = {},
                    onUndo = { undone++ },
                )
            }
        }
        compose.onNodeWithText(string(R.string.reminders_deleted), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_card_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.reminders_undo)).performClick()
        assertEquals(1, undone)
    }

    @Test
    fun `delete keeps the reminder so Undo can put it back exactly, under its own id`() = runTest(dispatcher) {
        val calls = mutableListOf<String>()
        var posted: String? = null
        val http = platformHttp(dispatcher) { request ->
            calls += "${request.method.value} ${request.url.encodedPath}"
            when (request.method) {
                HttpMethod.Get -> respond("""{"items":[$WEEKLY_R1]}""", HttpStatusCode.OK, JSON_HEADERS)
                HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
                else -> {
                    posted = (request.body as TextContent).text
                    respond(WEEKLY_R1, HttpStatusCode.OK, JSON_HEADERS)
                }
            }
        }
        val vm = ReminderCardViewModel(RemindersApi(http), "r1")

        vm.delete()
        advanceUntilIdle()
        assertTrue(vm.state.value.deleted && vm.state.value.canUndo)
        vm.undo()
        advanceUntilIdle()

        assertEquals(ReminderCardUi(id = "r1"), vm.state.value)
        assertEquals(
            listOf(
                "GET /v1/apps/reminders/reminders",
                "DELETE /v1/apps/reminders/reminders/r1",
                "POST /v1/apps/reminders/reminders/r1/restore",
            ),
            calls,
        )
        val body = posted!!
        assertTrue(body, body.contains("\"start\":\"2026-09-01\"") && body.contains("\"tz\":\"Asia/Ho_Chi_Minh\""))
        assertTrue(body, body.contains("\"every\":\"week\"") && body.contains("\"interval\":2"))
    }

    @Test
    fun `deleting a reminder that is already gone says so without an Undo`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { respond("""{"items":[]}""", HttpStatusCode.OK, JSON_HEADERS) }
        val vm = ReminderCardViewModel(RemindersApi(http), "r1")

        vm.delete()
        advanceUntilIdle()

        assertTrue(vm.state.value.deleted)
        assertFalse(vm.state.value.canUndo)
    }

    @Test
    fun `a failed delete leaves the card live with an error`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when (request.method) {
                HttpMethod.Get -> respond("""{"items":[$WEEKLY_R1]}""", HttpStatusCode.OK, JSON_HEADERS)
                else -> respond("", HttpStatusCode.InternalServerError)
            }
        }
        val vm = ReminderCardViewModel(RemindersApi(http), "r1")

        vm.delete()
        advanceUntilIdle()

        assertFalse(vm.state.value.deleted)
        assertFalse(vm.state.value.pending)
        assertNotNull(vm.state.value.error)
    }

    @Test
    fun `a failed undo stays deleted and can be tried again`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when (request.method) {
                HttpMethod.Get -> respond("""{"items":[$WEEKLY_R1]}""", HttpStatusCode.OK, JSON_HEADERS)
                HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
                else -> respond("", HttpStatusCode.InternalServerError)
            }
        }
        val vm = ReminderCardViewModel(RemindersApi(http), "r1")

        vm.delete()
        advanceUntilIdle()
        vm.undo()
        advanceUntilIdle()

        assertTrue(vm.state.value.deleted)
        assertTrue(vm.state.value.canUndo)
        assertNotNull(vm.state.value.error)
    }
}

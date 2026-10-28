package com.superin.app.chat

import androidx.compose.runtime.Composable
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.ChatAnswer
import com.superin.platform.sdk.generated.ChatAsk
import com.superin.platform.sdk.generated.ChatAskOption
import com.superin.platform.sdk.generated.StoreAppOut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ChatPresentationTest {
    // Parameters named apart from the members they feed (see R1's AccentOfTest ruling):
    // `override val prompts = prompts` would leave the initializer's resolution ambiguous.
    private fun entry(
        id: String,
        examplePrompts: List<AppPrompt> = listOf(AppPrompt(1), AppPrompt(2, sendNow = true)),
        labels: Map<String, Int> = emptyMap(),
    ) = object : AppEntry {
        override val appId = id
        override val titleRes = 0
        override val iconRes = 0
        override val descriptionRes = 0
        override val prompts = examplePrompts
        override fun toolLabel(tool: String): Int? = labels[tool]

        @Composable
        override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
    }

    private fun app(id: String, installed: Boolean = true) =
        StoreAppOut(id = id, name = id, icon = "", premium = false, installed = installed)

    @Test fun `parts of day split at five, noon and six`() {
        assertEquals(PartOfDay.Evening, partOfDay(4))
        assertEquals(PartOfDay.Morning, partOfDay(5))
        assertEquals(PartOfDay.Morning, partOfDay(11))
        assertEquals(PartOfDay.Afternoon, partOfDay(12))
        assertEquals(PartOfDay.Afternoon, partOfDay(17))
        assertEquals(PartOfDay.Evening, partOfDay(18))
        assertEquals(PartOfDay.Evening, partOfDay(0))
    }

    @Test fun `idle reads ready, with no count`() {
        assertEquals(ChatStatus.Ready, chatStatus(ChatUiState()))
    }

    @Test fun `streaming with nothing running reads thinking`() {
        val state = ChatUiState(
            messages = listOf(
                ChatMessage("hi", fromUser = true),
                ChatMessage("", fromUser = false, steps = listOf(ToolStep("todo.add", ok = true))),
            ),
            streaming = true,
        )
        assertEquals(ChatStatus.Thinking, chatStatus(state))
    }

    @Test fun `a running step names its tool`() {
        val state = ChatUiState(
            messages = listOf(
                ChatMessage("hi", fromUser = true),
                ChatMessage(
                    "",
                    fromUser = false,
                    steps = listOf(ToolStep("todo.add", ok = true), ToolStep("reminders.add")),
                ),
            ),
            streaming = true,
        )
        assertEquals(ChatStatus.Using("reminders.add"), chatStatus(state))
    }

    @Test fun `a tool belongs to the longest app id it is prefixed by, in either spelling`() {
        assertEquals("todo", appIdOfTool("todo.add", listOf("todo", "notes")))
        assertEquals("todo", appIdOfTool("todo__add", listOf("todo")))
        assertEquals("my.notes", appIdOfTool("my.notes.add", listOf("my", "my.notes")))
        // The server's wire name turns every dot into `__`, the app id's own included.
        assertEquals("my.notes", appIdOfTool("my__notes__add", listOf("my", "my.notes")))
        assertNull(appIdOfTool("todolist.add", listOf("todo")))
        assertNull(appIdOfTool("web_search", listOf("todo")))
    }

    @Test fun `the wire spelling reads as the readable one`() {
        assertEquals("todo.add", readableToolName("todo__add"))
        assertEquals("todo.add", readableToolName("todo.add"))
        assertEquals("web_search", readableToolName("web_search"))
        assertEquals("my.notes.add", readableToolName("my__notes__add"))
        assertEquals("todo.set_done", readableToolName("todo__set_done"))
        assertEquals("todo.set__x", readableToolName("todo.set__x"))
    }

    @Test fun `a step reads its plugin's label, then the app's name, then the raw tool`() {
        val bundled = mapOf("todo" to entry("todo", labels = mapOf("todo.add" to 42)))
        assertEquals(StepLabel.Known(42), stepLabel("todo__add", bundled, emptyList()))
        assertEquals(StepLabel.UsedApp("todo"), stepLabel("todo.archive", bundled, emptyList()))
        assertEquals(StepLabel.UsedApp("calendar"), stepLabel("calendar.add", bundled, listOf("calendar")))
        assertEquals(StepLabel.Raw("web_search"), stepLabel("web_search", bundled, listOf("calendar")))
    }

    @Test fun `the trash tools read as platform steps before any app lookup`() {
        val list = stepLabel("trash__list", emptyMap(), listOf("trash"))
        assertEquals(StepLabel.Known(R.string.chat_step_trash_list), list)
        val restore = stepLabel("trash.restore", emptyMap(), emptyList())
        assertEquals(StepLabel.Known(R.string.chat_step_trash_restore), restore)
    }

    @Test fun `the trash is one named subject for every one of its tools`() {
        assertEquals("trash", appIdOfTool("trash__restore", listOf("todo")))
        assertEquals("trash", appIdOfTool("trash.list", emptyList()))
        val steps = listOf(ToolStep("trash.list"), ToolStep("todo.add"), ToolStep("trash.restore"))
        assertEquals(listOf("trash", "todo"), appsUsed(steps, listOf("todo")))
    }

    @Test fun `apps used are distinct and in order of first use`() {
        val steps =
            listOf(ToolStep("reminders.add"), ToolStep("todo.add"), ToolStep("reminders.list"), ToolStep("web_search"))
        assertEquals(listOf("reminders", "todo", "web_search"), appsUsed(steps, listOf("todo", "reminders")))
    }

    @Test fun `history buckets follow calendar days in the given zone`() {
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val now = ZonedDateTime.of(2026, 10, 3, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 10, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(HistoryBucket.Today, historyBucket(at(3, 0), now, zone))
        assertEquals(HistoryBucket.Yesterday, historyBucket(at(2, 23), now, zone))
        assertEquals(HistoryBucket.Previous7Days, historyBucket(at(1, 12), now, zone))
        assertEquals(
            HistoryBucket.Previous7Days,
            historyBucket(ZonedDateTime.of(2026, 9, 26, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), now, zone),
        )
        assertEquals(
            HistoryBucket.Older,
            historyBucket(ZonedDateTime.of(2026, 9, 25, 23, 0, 0, 0, zone).toInstant().toEpochMilli(), now, zone),
        )
        // A server clock a little ahead of this device's still reads as today.
        assertEquals(HistoryBucket.Today, historyBucket(now + 60_000, now, zone))
    }

    @Test fun `grouping keeps bucket order and the rows' own order`() {
        val zone = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 10, 3, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        val day = 86_400_000L
        val rows = listOf(
            ConversationRow("a", null, now - 1_000),
            ConversationRow("b", null, now - 2_000),
            ConversationRow("c", null, now - 30 * day),
            ConversationRow("d", null, now - day),
        )
        val groups = groupHistory(rows, now, zone)
        assertEquals(listOf(HistoryBucket.Today, HistoryBucket.Yesterday, HistoryBucket.Older), groups.map { it.first })
        assertEquals(listOf("a", "b"), groups[0].second.map { it.id })
    }

    @Test fun `one installed app gets no cross-app prompt`() {
        val result = suggestions(listOf(entry("todo")), dayOfYear = 0, crossApp = listOf(AppPrompt(100)))
        assertEquals(listOf<String?>("todo"), result.map { it.appId })
    }

    @Test fun `two installed apps lead with a cross-app prompt, rotated by day`() {
        val cross = listOf(AppPrompt(100, sendNow = true), AppPrompt(101, sendNow = true))
        val installed = listOf(entry("todo"), entry("notes"))
        assertEquals(100, suggestions(installed, dayOfYear = 0, crossApp = cross).first().textRes)
        assertEquals(101, suggestions(installed, dayOfYear = 1, crossApp = cross).first().textRes)
        assertNull(suggestions(installed, dayOfYear = 0, crossApp = cross).first().appId)
    }

    @Test fun `each app's prompt rotates by day, and the list never passes four`() {
        val installed = listOf(entry("a"), entry("b"), entry("c"), entry("d"), entry("e"))
        val day0 = suggestions(installed, dayOfYear = 0, crossApp = listOf(AppPrompt(100)))
        val day1 = suggestions(installed, dayOfYear = 1, crossApp = listOf(AppPrompt(100)))
        assertEquals(4, day0.size)
        assertNotEquals(day0.drop(1).map { it.appId }, day1.drop(1).map { it.appId })
        // Day 0: the app list starts at "a", each app on its first prompt (id 1).
        // Day 1: the list starts at "b", each app on its second prompt (id 2).
        assertEquals("a", day0[1].appId)
        assertEquals(1, day0[1].textRes)
        assertEquals("b", day1[1].appId)
        assertEquals(2, day1[1].textRes)
    }

    @Test fun `installed entries are the entitled bundled apps in catalogue order, unknown while the catalogue is`() {
        val bundled = mapOf("todo" to entry("todo"), "notes" to entry("notes"))
        val apps = listOf(app("notes"), app("calendar"), app("todo"))
        assertEquals(
            listOf("notes", "todo"),
            installedEntries(setOf("todo", "notes", "calendar"), bundled, apps)!!.map {
                it.appId
            },
        )
        assertNull(installedEntries(null, bundled, apps))
    }

    @Test fun `installable apps are bundled, not installed, catalogue order, at most two`() {
        val bundled = mapOf(
            "todo" to entry("todo"),
            "notes" to entry("notes"),
            "reminders" to entry("reminders"),
            "x" to entry("x"),
        )
        val apps =
            listOf(
                app("todo"),
                app("notes", installed = false),
                app("calendar", installed = false),
                app("reminders", installed = false),
                app("x", installed = false),
            )
        assertEquals(listOf("notes", "reminders"), installableEntries(bundled, apps).map { it.id })
    }

    private val asking = ChatMessage(
        "Ghi 14 bang tien nao?",
        fromUser = false,
        id = "m2",
        displayKey = "a",
        ask = ChatAsk("Ghi 14 bang tien nao?", listOf(ChatAskOption("VND", "VND"), ChatAskOption("USD", "USD"))),
    )

    private fun said(text: String, answer: ChatAnswer? = null) =
        ChatMessage(text, fromUser = true, displayKey = "u-$text", answer = answer)

    @Test fun `a waiting step does not read as running`() {
        val state = ChatUiState(
            messages = listOf(
                ChatMessage("hi", fromUser = true),
                ChatMessage("", fromUser = false, steps = listOf(ToolStep("todo.delete", waiting = true))),
            ),
            streaming = true,
        )
        assertEquals(ChatStatus.Thinking, chatStatus(state))
    }

    @Test fun `an ask that is the latest message is open`() {
        assertEquals(mapOf("a" to AskState.Open), askStates(listOf(said("lunch 14"), asking)))
    }

    @Test fun `an ask the next user message answers is answered with its values`() {
        val states = askStates(listOf(asking, said("USD", ChatAnswer(to = "m2", propertyValues = listOf("USD")))))
        assertEquals(AskState.Answered(listOf("USD")), states["a"])
    }

    @Test fun `a typed reply, another ask's answer or a newer turn closes an ask`() {
        val nexts = listOf(
            said("usd di"),
            said("USD", ChatAnswer(to = "m9", propertyValues = listOf("USD"))),
            ChatMessage("", fromUser = false, id = "m3", displayKey = "r"),
        )
        nexts.forEach { assertEquals(AskState.Closed, askStates(listOf(asking, it))["a"]) }
    }

    @Test fun `an ask without a stored id is not drawn yet`() {
        assertEquals(emptyMap<String, AskState>(), askStates(listOf(asking.copy(id = null))))
    }
}

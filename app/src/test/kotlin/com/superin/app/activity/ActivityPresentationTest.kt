package com.superin.app.activity

import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.generated.ActivityOut
import com.superin.platform.sdk.generated.ChatCard
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ActivityPresentationTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    private fun row(id: String, createdAt: String, card: ChatCard? = null, conversationId: String = "c1") = ActivityOut(
        id = id,
        appId = "todo",
        tool = "todo.add",
        card = card,
        conversationId = conversationId,
        createdAt = createdAt,
    )

    @Test fun `rows group by local calendar day, newest day first, order kept`() {
        val rows = listOf(
            row("a", "2026-10-04T08:00:00+07:00"),
            row("b", "2026-10-04T00:30:00+07:00"),
            row("c", "2026-10-03T23:59:00+07:00"),
        )
        val days = activityDays(rows, zone)
        assertEquals(listOf(LocalDate.of(2026, 10, 4), LocalDate.of(2026, 10, 3)), days.map { it.first })
        assertEquals(listOf("a", "b"), days[0].second.map { it.id })
        assertEquals(listOf("c"), days[1].second.map { it.id })
    }

    @Test fun `a routable card opens its route`() {
        val card = ChatCard(appId = "todo", title = "Milk", params = mapOf("taskId" to "t1"))
        val target =
            activityTarget(row("a", EPOCH, card), entitledAppIds = setOf("todo"), bundledAppIds = setOf("todo"))
        assertEquals(ActivityTarget.Route(AppRegistry.routeOf("todo", mapOf("taskId" to "t1"))), target)
    }

    @Test fun `no card, an unbundled app or a lapsed entitlement opens the conversation`() {
        val card = ChatCard(appId = "todo", title = "Milk")
        assertEquals(ActivityTarget.Conversation("c1"), activityTarget(row("a", EPOCH), setOf("todo"), setOf("todo")))
        assertEquals(
            ActivityTarget.Conversation("c1"),
            activityTarget(row("a", EPOCH, card), setOf("todo"), emptySet()),
        )
        assertEquals(
            ActivityTarget.Conversation("c1"),
            activityTarget(row("a", EPOCH, card), emptySet(), setOf("todo")),
        )
    }

    private companion object {
        const val EPOCH = "1970-01-01T00:00:00Z"
    }
}

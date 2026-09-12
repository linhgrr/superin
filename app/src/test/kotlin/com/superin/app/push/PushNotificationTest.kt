package com.superin.app.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PushNotificationTest {
    @Test
    fun `notification fields and todo id map to the presentation model`() {
        val notification = PushMessage(
            title = "Todo due",
            body = "Buy milk",
            data = mapOf("todo_id" to "42"),
        ).toPushNotification()

        assertEquals("Todo due", notification.title)
        assertEquals("Buy milk", notification.body)
        assertEquals("42", notification.deepLinkTaskId)
    }

    @Test
    fun `data title and body are fallbacks for data-only messages`() {
        val notification = PushMessage(
            title = null,
            body = null,
            data = mapOf("title" to "Data title", "body" to "Data body"),
        ).toPushNotification()

        assertEquals("Data title", notification.title)
        assertEquals("Data body", notification.body)
        assertNull(notification.deepLinkTaskId)
    }

    @Test
    fun `missing optional fields remain absent`() {
        val notification = PushMessage(title = null, body = null, data = emptyMap()).toPushNotification()

        assertNull(notification.title)
        assertNull(notification.body)
        assertNull(notification.deepLinkTaskId)
    }
}

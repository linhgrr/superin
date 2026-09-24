package com.superin.apps.reminders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `notification()` decides which pushes this plugin claims and how it renders them.
 * A push arrives as an untyped `Map<String, String>` (`server/push.py`'s payload, decoded
 * by the FCM SDK), so a wrong key or a wrong type here fails silently in production --
 * the notification is simply dropped -- which is why it is pinned by a plain unit test
 * rather than left to the Compose/Robolectric layer.
 */
class RemindersAppEntryTest {
    private val entry = RemindersAppEntry()

    @Test
    fun `a reminder push resolves to the reminder title and the user's own text`() {
        val notification = entry.notification(mapOf("type" to "reminder", "text" to "Đi tắm"))

        requireNotNull(notification)
        assertEquals(R.string.reminders_push_title, notification.titleRes)
        assertEquals(R.string.reminders_push_body, notification.bodyRes)
        assertEquals(listOf("Đi tắm"), notification.bodyArgs)
        assertTrue(notification.params.isEmpty())
    }

    @Test
    fun `a push of another type is not this plugin's`() {
        assertNull(entry.notification(mapOf("type" to "todo_due", "text" to "Đi tắm")))
    }

    @Test
    fun `a reminder push with no text is dropped rather than shown blank`() {
        assertNull(entry.notification(mapOf("type" to "reminder")))
    }
}

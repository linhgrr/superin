package com.superin.app.push

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.google.firebase.messaging.RemoteMessage
import com.superin.app.R
import com.superin.platform.sdk.AppRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PushNotificationTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Before fun setUp() {
        // The presenter suppresses notifications without POST_NOTIFICATIONS on API 33+,
        // the default Robolectric SDK here; grant it so show() actually posts.
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager.cancelAll()
    }

    @After fun tearDown() = manager.cancelAll()

    @Test
    fun `remote message data passes through unchanged`() {
        val data = mapOf("type" to "todo_due", "todo_id" to "42", "title" to "Buy milk")
        val message = RemoteMessage.Builder("test").setData(data).build()

        assertEquals(data, message.toPushMessage().data)
    }

    @Test
    fun `todo due presentation is localized and carries the plugin route`() {
        val todoId = "42"
        val taskTitle = "Buy milk"

        val data = mapOf("app_id" to "todo", "type" to "todo_due", "todo_id" to todoId, "title" to taskTitle)
        show(data)

        val notification = notification()
        val pluginNotification = AppRegistry.load().single { it.appId == "todo" }.notification(data)!!
        assertEquals(context.getString(pluginNotification.titleRes), notification.title())
        assertEquals(context.getString(pluginNotification.bodyRes, taskTitle), notification.body())
        assertEquals(
            AppRegistry.routeOf("todo", mapOf("taskId" to todoId)),
            shadowOf(notification.contentIntent).savedIntent
                .getStringExtra(NotificationPresenter.EXTRA_DEEP_LINK_ROUTE),
        )
    }

    @Test
    fun `unknown notification type uses fallback content without a deep link`() {
        show(mapOf("type" to "future_type", "title" to "Ignored"))

        assertFallback(notification())
    }

    @Test
    fun `missing notification type uses fallback content without a deep link`() {
        show(mapOf("title" to "Ignored"))

        assertFallback(notification())
    }

    @Test
    fun `agent message renders verbatim title and body and opens chat`() {
        show(mapOf("type" to "agent_message", "title" to "Reminder", "body" to "Buy milk is due soon"))

        val notification = notification()
        assertEquals("Reminder", notification.title())
        assertEquals("Buy milk is due soon", notification.body())
        assertEquals(
            "chat",
            shadowOf(notification.contentIntent).savedIntent
                .getStringExtra(NotificationPresenter.EXTRA_DEEP_LINK_ROUTE),
        )
    }

    @Test
    fun `agent message with a blank title uses the fallback title`() {
        show(mapOf("type" to "agent_message", "title" to "", "body" to "some body"))

        assertEquals(context.getString(R.string.push_notification_fallback_title), notification().title())
    }

    private fun show(data: Map<String, String>) = NotificationPresenter(context).show(PushMessage(data))

    private fun notification(): Notification = shadowOf(manager).allNotifications.single()

    private fun Notification.title(): String? = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()

    private fun Notification.body(): String? = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    private fun assertFallback(notification: Notification) {
        assertEquals(context.getString(R.string.push_notification_fallback_title), notification.title())
        assertNull(notification.body())
        assertFalse(
            shadowOf(notification.contentIntent).savedIntent.hasExtra(NotificationPresenter.EXTRA_DEEP_LINK_ROUTE),
        )
    }
}

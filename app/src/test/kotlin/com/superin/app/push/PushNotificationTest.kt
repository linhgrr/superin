package com.superin.app.push

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.compose.runtime.Composable
import com.google.firebase.messaging.RemoteMessage
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppNotification
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.NotificationArg
import com.superin.platform.sdk.PlatformContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale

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
        val pluginNotification = AppRegistry.load().single { it.appId == "todo" }.notification(data, locale())!!
        assertEquals(context.getString(pluginNotification.titleRes), notification.title())
        assertEquals(context.getString(pluginNotification.bodyRes, taskTitle), notification.body())
        assertEquals(
            AppRegistry.routeOf("todo", mapOf("taskId" to todoId)),
            shadowOf(notification.contentIntent).savedIntent
                .getStringExtra(NotificationPresenter.EXTRA_DEEP_LINK_ROUTE),
        )
    }

    @Test
    fun `an Expenses budget push is localized and opens Expenses`() {
        show(
            mapOf(
                "app_id" to "expenses",
                "type" to "expenses_budget_pace",
                "currency" to "USD",
                "category" to "food",
                "categoryName" to "",
                "projectedOver" to "300",
                "dailyLeft" to "25.50",
                "limit" to "2000",
            ),
        )

        val notification = notification()
        assertEquals("Food is going fast", notification.title())
        assertEquals(
            AppRegistry.routeOf("expenses", emptyMap()),
            shadowOf(notification.contentIntent).savedIntent
                .getStringExtra(NotificationPresenter.EXTRA_DEEP_LINK_ROUTE),
        )
    }

    @Test
    fun `a plugin push resolves its own strings inside the title and body`() {
        val entry = ArgsEntry()

        NotificationPresenter(context, listOf(entry)).show(PushMessage(mapOf("app_id" to "args", "type" to "args")))

        val label = context.getString(R.string.push_channel_name)
        val notification = notification()
        assertEquals(context.getString(R.string.apps_uninstall_title, label), notification.title())
        assertEquals(context.getString(R.string.profile_plan_detail, "Food", label), notification.body())
        assertTrue(notification.title().orEmpty().contains(label))
        assertTrue(notification.body().orEmpty().contains(label))
        assertEquals(locale(), entry.locale)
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

    private fun locale(): Locale = context.resources.configuration.locales[0]

    /** A plugin whose push names one of its own strings in both the title and the body. */
    private class ArgsEntry : AppEntry {
        var locale: Locale? = null
        override val appId = "args"
        override val titleRes = R.string.push_notification_fallback_title
        override val iconRes = com.superin.platform.sdk.R.drawable.superin_ic_chat
        override val descriptionRes = R.string.push_channel_description

        override fun notification(data: Map<String, String>, locale: Locale): AppNotification {
            this.locale = locale
            return AppNotification(
                titleRes = R.string.apps_uninstall_title,
                bodyRes = R.string.profile_plan_detail,
                bodyArgs = listOf(NotificationArg.Text("Food"), NotificationArg.Res(R.string.push_channel_name)),
                titleArgs = listOf(NotificationArg.Res(R.string.push_channel_name)),
            )
        }

        @Composable
        override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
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

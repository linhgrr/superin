package com.superin.app.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.superin.app.MainActivity
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.NotificationArg
import java.util.concurrent.atomic.AtomicInteger

class NotificationPresenter(private val context: Context, entries: List<AppEntry> = AppRegistry.load()) {
    private val entriesById = entries.associateBy { it.appId }
    private data class Content(
        val title: String,
        val body: String?,
        val deepLinkRoute: String?,
        val bigText: Boolean = false,
    )

    fun ensureChannel() {
        runCatching {
            val channel = NotificationChannel(
                context.getString(R.string.push_channel_id),
                context.getString(R.string.push_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.push_channel_description)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    @SuppressLint("MissingPermission")
    fun show(message: PushMessage) {
        if (!canPostNotifications()) return

        runCatching {
            val content = resolve(message.data)
            val channelId = context.getString(R.string.push_channel_id)
            ensureChannel()

            val notificationId = nextNotificationId.getAndIncrement()
            val contentIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                content.deepLinkRoute?.let { putExtra(EXTRA_DEEP_LINK_ROUTE, it) }
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                contentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(com.superin.platform.sdk.R.drawable.superin_ic_chat)
                .setContentTitle(content.title)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            content.body?.takeIf { it.isNotBlank() }?.let(builder::setContentText)
            if (content.bigText) {
                content.body?.takeIf { it.isNotBlank() }?.let {
                    builder.setStyle(NotificationCompat.BigTextStyle().bigText(it))
                }
            }

            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        }
    }

    private fun canPostNotifications(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

    private fun resolve(data: Map<String, String>): Content = when (data["type"]) {
        "agent_message" -> Content(
            title = data["title"].orEmpty().ifBlank { fallbackTitle() },
            body = data["body"], // already localized by the agent; shown verbatim
            deepLinkRoute = "chat", // the composed path always opens Chat
            bigText = true,
        )
        else -> resolvePlugin(data) ?: Content(title = fallbackTitle(), body = null, deepLinkRoute = null)
    }

    private fun resolvePlugin(data: Map<String, String>): Content? {
        val appId = data["app_id"] ?: return null
        val locale = context.resources.configuration.locales[0]
        val notification = entriesById[appId]?.notification(data, locale) ?: return null
        return Content(
            title = context.getString(notification.titleRes, *resolve(notification.titleArgs)),
            body = context.getString(notification.bodyRes, *resolve(notification.bodyArgs)),
            deepLinkRoute = AppRegistry.routeOf(appId, notification.params),
        )
    }

    private fun resolve(args: List<NotificationArg>): Array<String> = args.map { arg ->
        when (arg) {
            is NotificationArg.Text -> arg.value
            is NotificationArg.Res -> context.getString(arg.id)
        }
    }.toTypedArray()

    private fun fallbackTitle(): String = context.getString(R.string.push_notification_fallback_title)

    companion object {
        const val EXTRA_DEEP_LINK_ROUTE = "com.superin.app.extra.DEEP_LINK_ROUTE"

        private val nextNotificationId = AtomicInteger(1)
    }
}

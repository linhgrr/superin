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
import java.util.concurrent.atomic.AtomicInteger

class NotificationPresenter(private val context: Context) {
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
    fun show(notification: PushNotification) {
        if (!canPostNotifications()) return

        runCatching {
            val channelId = context.getString(R.string.push_channel_id)
            ensureChannel()

            val notificationId = nextNotificationId.getAndIncrement()
            val contentIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                notification.deepLinkTaskId?.let { putExtra(EXTRA_DEEP_LINK_TASK_ID, it) }
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                contentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(com.superin.platform.sdk.R.drawable.superin_ic_chat)
                .setContentTitle(notification.title?.takeIf { it.isNotBlank() } ?: fallbackTitle())
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            notification.body?.takeIf { it.isNotBlank() }?.let(builder::setContentText)

            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        }
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun fallbackTitle(): String = context.getString(R.string.push_notification_fallback_title)

    companion object {
        const val EXTRA_DEEP_LINK_TASK_ID = "com.superin.app.extra.TODO_ID"

        private val nextNotificationId = AtomicInteger(1)
    }
}

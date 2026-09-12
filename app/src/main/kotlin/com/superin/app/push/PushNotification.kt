package com.superin.app.push

import com.google.firebase.messaging.RemoteMessage

data class PushMessage(
    val title: String?,
    val body: String?,
    val data: Map<String, String>,
)

data class PushNotification(
    val title: String?,
    val body: String?,
    val deepLinkTaskId: String?,
)

fun PushMessage.toPushNotification(): PushNotification = PushNotification(
    title = title ?: data["title"],
    body = body ?: data["body"],
    deepLinkTaskId = data["todo_id"],
)

fun RemoteMessage.toPushNotification(): PushNotification = PushMessage(
    title = notification?.title,
    body = notification?.body,
    data = data,
).toPushNotification()

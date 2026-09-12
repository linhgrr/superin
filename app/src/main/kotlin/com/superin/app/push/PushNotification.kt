package com.superin.app.push

import com.google.firebase.messaging.RemoteMessage

data class PushMessage(val data: Map<String, String>)

fun RemoteMessage.toPushMessage(): PushMessage = PushMessage(data = data)

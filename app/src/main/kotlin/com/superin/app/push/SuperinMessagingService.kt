package com.superin.app.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.superin.app.SuperinApp

class SuperinMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        (application as SuperinApp).graph.pushRegistrar.register(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        NotificationPresenter(this).show(message.toPushNotification())
    }
}

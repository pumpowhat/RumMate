package com.group6.roommate.feature.notification

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Receives FCM data messages. The server sends data only, so this runs in the foreground and
 * the background alike and the app decides how each push looks.
 */
@AndroidEntryPoint
internal class RmMessagingService : FirebaseMessagingService() {
    @Inject lateinit var hub: PushHub

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // firebase-messaging 26 reports tokens through onRegistered and deprecates onNewToken;
    // both are handled, and registering the same token twice is a no-op on the server.
    override fun onRegistered(token: String) {
        scope.launch { hub.syncToken(token) }
    }

    @Deprecated("Replaced by onRegistered in firebase-messaging 26")
    override fun onNewToken(token: String) {
        scope.launch { hub.syncToken(token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val target = NotificationTarget.fromPush(message.data) ?: return
        hub.onPush(target)
        // The chat is already on screen: the message shows up there.
        if (target.category == NotificationCategory.Chat && hub.activeChatRoom.value == target.roomId) return
        PushNotifier.show(this, target)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

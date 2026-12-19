package com.group6.roommate.feature.notification

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.group6.roommate.BuildConfig
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What a push carries, and what a tap on its notification opens. [data] holds the item ids
 * (`expenseId`, `paymentId`, …) the server put in the push.
 */
internal data class NotificationTarget(
    val roomId: String,
    val roomName: String,
    val type: String,
    val category: NotificationCategory?,
    val title: String,
    val body: String,
    val notificationId: String?,
    val data: Map<String, String>,
) {
    fun toBundle() = Bundle().apply {
        putString(KEY_ROOM_ID, roomId)
        putString(KEY_ROOM_NAME, roomName)
        putString(KEY_TYPE, type)
        putString(KEY_CATEGORY, category?.key)
        putString(KEY_TITLE, title)
        putString(KEY_BODY, body)
        putString(KEY_NOTIFICATION_ID, notificationId)
        data.forEach { (key, value) -> putString(DATA_PREFIX + key, value) }
    }

    companion object {
        private const val KEY_ROOM_ID = "roomId"
        private const val KEY_ROOM_NAME = "roomName"
        private const val KEY_TYPE = "type"
        private const val KEY_CATEGORY = "category"
        private const val KEY_TITLE = "title"
        private const val KEY_BODY = "body"
        private const val KEY_NOTIFICATION_ID = "notificationId"
        private const val DATA_PREFIX = "data."
        private val reserved = setOf(KEY_ROOM_ID, KEY_ROOM_NAME, KEY_TYPE, KEY_CATEGORY, KEY_TITLE, KEY_BODY, KEY_NOTIFICATION_ID)
        const val EXTRA = "com.group6.roommate.NOTIFICATION"

        /** From an FCM data message; null when it is not one of ours. */
        fun fromPush(data: Map<String, String>): NotificationTarget? {
            val roomId = data[KEY_ROOM_ID]?.takeIf { it.isNotBlank() } ?: return null
            val type = data[KEY_TYPE] ?: return null
            return NotificationTarget(
                roomId = roomId,
                roomName = data[KEY_ROOM_NAME].orEmpty(),
                type = type,
                category = NotificationCategory.of(data[KEY_CATEGORY]),
                title = data[KEY_TITLE].orEmpty(),
                body = data[KEY_BODY].orEmpty(),
                notificationId = data[KEY_NOTIFICATION_ID]?.takeIf { it.isNotBlank() },
                data = data.filterKeys { it !in reserved },
            )
        }

        /** From a tapped notification's intent. */
        fun fromIntent(intent: Intent?): NotificationTarget? {
            val bundle = intent?.getBundleExtra(EXTRA) ?: return null
            val roomId = bundle.getString(KEY_ROOM_ID) ?: return null
            return NotificationTarget(
                roomId = roomId,
                roomName = bundle.getString(KEY_ROOM_NAME).orEmpty(),
                type = bundle.getString(KEY_TYPE).orEmpty(),
                category = NotificationCategory.of(bundle.getString(KEY_CATEGORY)),
                title = bundle.getString(KEY_TITLE).orEmpty(),
                body = bundle.getString(KEY_BODY).orEmpty(),
                notificationId = bundle.getString(KEY_NOTIFICATION_ID),
                data = bundle.keySet().filter { it.startsWith(DATA_PREFIX) }
                    .associate { it.removePrefix(DATA_PREFIX) to bundle.getString(it).orEmpty() },
            )
        }
    }
}

/** Stops pushes to this phone; called before signing out, while the session still works. */
internal interface DeviceRegistration {
    suspend fun unregister()
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class NotificationModule {
    @Binds
    abstract fun deviceRegistration(hub: PushHub): DeviceRegistration
}

/**
 * App-wide notification state: pushes that arrive while the app runs (so badges refresh at
 * once), the chat room on screen (so its messages are not also shown as notifications), the
 * notification the user tapped, and this phone's FCM token on the server.
 */
@Singleton
internal class PushHub @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tokens: TokenStore,
    private val repository: NotificationsRepository,
) : DeviceRegistration {
    private val received = MutableSharedFlow<NotificationTarget>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val pushes = received.asSharedFlow()

    private val chatOnScreen = MutableStateFlow<String?>(null)
    val activeChatRoom = chatOnScreen.asStateFlow()

    /** The notification permission was asked in this app run; Android itself limits re-asking. */
    @Volatile var permissionAsked = false

    private val opened = MutableStateFlow<NotificationTarget?>(null)
    /** The notification the user tapped, until the screen it points to takes it. */
    val pendingTarget = opened.asStateFlow()

    fun onPush(target: NotificationTarget) {
        received.tryEmit(target)
    }

    fun setChatOnScreen(roomId: String?) {
        chatOnScreen.value = roomId
    }

    fun open(target: NotificationTarget) {
        opened.value = target
    }

    /** Takes the tapped notification once its room is open, so it is handled only once. */
    fun consume(target: NotificationTarget) {
        opened.compareAndSet(target, null)
    }

    /** Sends this phone's FCM token to the server for the signed-in user. */
    suspend fun syncToken(token: String? = null) {
        if (tokens.current() == null || !firebaseReady(context)) return
        val current = token ?: currentToken() ?: return
        val result = repository.registerDevice(current)
        if (result !is ApiResult.Success) Log.w(TAG, "Device registration failed: $result")
    }

    override suspend fun unregister() {
        if (!firebaseReady(context)) return
        // Offline, signing out must not wait on Firebase or the server.
        withTimeoutOrNull(5_000) {
            currentToken()?.let { repository.removeDevice(it) }
        }
    }

    // getToken() is deprecated in firebase-messaging 26 in favour of register() + onRegistered, but
    // it is still the only call that returns the token, which the server needs to remove it.
    @Suppress("DEPRECATION")
    private suspend fun currentToken(): String? = suspendCancellableCoroutine { continuation ->
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            continuation.resume(if (task.isSuccessful) task.result else null)
        }
    }

    companion object {
        private const val TAG = "RoomMatePush"

        /**
         * Starts Firebase from the values Gradle read out of google-services.json. Without that
         * file the app runs with pushes off; badges and the inbox still work over REST and Socket.IO.
         */
        fun firebaseReady(context: Context): Boolean {
            if (FirebaseApp.getApps(context).isNotEmpty()) return true
            if (BuildConfig.FIREBASE_APP_ID.isBlank()) return false
            return try {
                val options = FirebaseOptions.Builder()
                    .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                    .setApiKey(BuildConfig.FIREBASE_API_KEY)
                    .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                    .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                    .build()
                FirebaseApp.initializeApp(context, options)
                true
            } catch (error: IllegalStateException) {
                Log.w(TAG, "Firebase init failed", error)
                false
            }
        }
    }
}

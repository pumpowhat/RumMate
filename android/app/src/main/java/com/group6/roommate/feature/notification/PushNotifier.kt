package com.group6.roommate.feature.notification

import android.Manifest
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
import com.group6.roommate.MainActivity
import com.group6.roommate.R

/**
 * Shows pushes in the status bar, one Android channel per tab so people can mute, say, chat
 * but keep payment requests. A room's chat messages share one notification that updates.
 */
internal object PushNotifier {
    private const val CHAT_TAG = "chat:"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val channels = listOf(
            Triple(NotificationCategory.Chat, R.string.notification_channel_chat, NotificationManager.IMPORTANCE_HIGH),
            Triple(NotificationCategory.Expenses, R.string.notification_channel_expenses, NotificationManager.IMPORTANCE_HIGH),
            Triple(NotificationCategory.Chores, R.string.notification_channel_chores, NotificationManager.IMPORTANCE_DEFAULT),
            Triple(NotificationCategory.Home, R.string.notification_channel_home, NotificationManager.IMPORTANCE_DEFAULT),
            Triple(NotificationCategory.Room, R.string.notification_channel_room, NotificationManager.IMPORTANCE_HIGH),
        )
        manager.createNotificationChannels(
            channels.map { (category, name, importance) ->
                NotificationChannel(category.key, context.getString(name), importance)
            },
        )
    }

    fun show(context: Context, target: NotificationTarget) {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val category = target.category ?: NotificationCategory.Home
        val chat = category == NotificationCategory.Chat
        val tag = if (chat) CHAT_TAG + target.roomId else target.notificationId ?: target.type + target.data
        val open = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(NotificationTarget.EXTRA, target.toBundle())
        val pending = PendingIntent.getActivity(
            context,
            tag.hashCode(),
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (chat && target.roomName.isNotBlank()) "${target.title} · ${target.roomName}" else target.title
        val notification = NotificationCompat.Builder(context, category.key)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(target.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(target.body))
            .setSubText(if (chat) null else target.roomName.ifBlank { null })
            .setCategory(if (chat) NotificationCompat.CATEGORY_MESSAGE else NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(tag, 0, notification)
        } catch (_: SecurityException) {
            // The permission was revoked between the check and the call.
        }
    }

    /** Clears a room's chat notification once its chat is on screen. */
    fun cancelChat(context: Context, roomId: String) {
        NotificationManagerCompat.from(context).cancel(CHAT_TAG + roomId, 0)
    }
}

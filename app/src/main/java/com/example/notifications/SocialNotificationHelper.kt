package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.friends.CallSettingsStore
import com.example.friends.CallType

/**
 * Posts Android system notifications for incoming audio/video calls, encrypted chat messages,
 * and assigned tasks / assigned alarmed tasks.
 * Respects Android 13+ POST_NOTIFICATIONS runtime permission and user preferences in
 * [NotificationSettingsStore] and [CallSettingsStore].
 */
object SocialNotificationHelper {
    const val EXTRA_OPEN_CHAT_FRIEND_UID = "extra_open_chat_friend_uid"
    const val EXTRA_OPEN_CALL_ID = "extra_open_call_id"

    private const val CHANNEL_CALLS = "tasksync_incoming_calls_v1"
    private const val CHANNEL_CHATS = "tasksync_chat_messages_v1"
    private const val CHANNEL_ASSIGNED_TASKS = "tasksync_assigned_tasks_v1"

    private const val CALL_NOTIF_BASE_ID = 4200
    private const val CHAT_NOTIF_BASE_ID = 5200
    private const val ASSIGNED_TASK_NOTIF_BASE_ID = 6200

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        if (manager.getNotificationChannel(CHANNEL_CALLS) == null) {
            val ringtoneUri = Uri.parse("android.resource://${context.packageName}/${R.raw.incoming_call_tune}")
            val audioAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val callChannel = NotificationChannel(
                CHANNEL_CALLS,
                "Incoming Calls",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts for incoming audio and video calls from chats"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 500, 600)
                setSound(ringtoneUri, audioAttrs)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(callChannel)
        }

        if (manager.getNotificationChannel(CHANNEL_CHATS) == null) {
            val chatChannel = NotificationChannel(
                CHANNEL_CHATS,
                "Chat Messages",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications when chats send you encrypted messages or media"
                enableVibration(true)
            }
            manager.createNotificationChannel(chatChannel)
        }

        if (manager.getNotificationChannel(CHANNEL_ASSIGNED_TASKS) == null) {
            val taskChannel = NotificationChannel(
                CHANNEL_ASSIGNED_TASKS,
                "Assigned Tasks & Alarms",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications when contacts assign you tasks or alarmed tasks"
                enableVibration(true)
                setShowBadge(false)
            }
            manager.createNotificationChannel(taskChannel)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun openSystemNotificationSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun showIncomingCallNotification(
        context: Context,
        callId: String,
        callerName: String,
        callType: CallType
    ) {
        val prefs = NotificationSettingsStore.load(context)
        val commPrefs = CallSettingsStore.loadCommunicationPreferences(context)
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_CALL_ID, callId)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            CALL_NOTIF_BASE_ID + (callId.hashCode() and 0x3FF),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val typeLabel = if (callType == CallType.VIDEO) "Incoming video call" else "Incoming voice call"
        val builder = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(callerName)
            .setContentText(typeLabel)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setSilent(!prefs.soundEnabled && !commPrefs.vibrateOnIncomingCall)
            .setAutoCancel(true)
            .setOngoing(true)
            .setContentIntent(pendingIntent)

        if (!commPrefs.vibrateOnIncomingCall) {
            builder.setVibrate(longArrayOf(0L))
        }
        val notification = builder.build()

        runCatching {
            NotificationManagerCompat.from(context).notify(
                CALL_NOTIF_BASE_ID + (callId.hashCode() and 0x3FF),
                notification
            )
        }
    }

    fun cancelCallNotification(context: Context, callId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(
                CALL_NOTIF_BASE_ID + (callId.hashCode() and 0x3FF)
            )
        }
    }

    fun showChatMessageNotification(
        context: Context,
        friendUid: String,
        senderName: String,
        messageType: String
    ) {
        val prefs = NotificationSettingsStore.load(context)
        if (!prefs.chatMessageAlerts) return
        if (friendUid in prefs.mutedChatUids) return
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_CHAT_FRIEND_UID, friendUid)
        }
        val notifId = CHAT_NOTIF_BASE_ID + (friendUid.hashCode() and 0x3FF)
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val body = if (!prefs.showMessagePreview) {
            "New encrypted message"
        } else {
            when (messageType.uppercase()) {
                "IMAGE" -> "Sent you an encrypted photo"
                "VIDEO" -> "Sent you an encrypted video"
                "AUDIO" -> "Sent you an encrypted audio clip"
                "DOCUMENT" -> "Sent you an encrypted document"
                else -> "Sent you a new encrypted message"
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_CHATS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(senderName)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setSilent(!prefs.soundEnabled && !prefs.vibrationEnabled)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (prefs.soundEnabled && !prefs.customSoundUri.isNullOrBlank()) {
            runCatching { builder.setSound(Uri.parse(prefs.customSoundUri)) }
        }
        if (!prefs.vibrationEnabled) {
            builder.setVibrate(longArrayOf(0L))
        }
        val notification = builder.build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notifId, notification)
        }
    }

    fun cancelChatNotification(context: Context, friendUid: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(
                CHAT_NOTIF_BASE_ID + (friendUid.hashCode() and 0x3FF)
            )
        }
    }

    fun showAssignedTaskNotification(
        context: Context,
        shareId: String,
        senderName: String,
        taskTitle: String,
        isAlarmedTask: Boolean
    ) {
        val prefs = NotificationSettingsStore.load(context)
        if (isAlarmedTask && !prefs.assignedAlarmedTaskAlerts) return
        if (!isAlarmedTask && !prefs.assignedTaskAlerts) return
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val notifId = ASSIGNED_TASK_NOTIF_BASE_ID + (shareId.hashCode() and 0x3FF)
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val heading = if (isAlarmedTask) {
            "Assigned Alarmed Task from $senderName"
        } else {
            "Assigned Task from $senderName"
        }
        val body = if (prefs.showMessagePreview && taskTitle.isNotBlank()) {
            taskTitle
        } else if (isAlarmedTask) {
            "Tap to view and arm your assigned alarmed task"
        } else {
            "Tap to view your assigned task"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ASSIGNED_TASKS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(heading)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setSilent(!prefs.soundEnabled && !prefs.vibrationEnabled)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (prefs.soundEnabled && !prefs.customSoundUri.isNullOrBlank()) {
            runCatching { builder.setSound(Uri.parse(prefs.customSoundUri)) }
        }
        if (!prefs.vibrationEnabled) {
            builder.setVibrate(longArrayOf(0L))
        }
        val notification = builder.build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notifId, notification)
        }
    }
}

package com.example.notifications

import android.Manifest
import android.app.Notification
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
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.friends.CallSettingsStore
import com.example.friends.CallType

/**
 * Posts Android system notifications for incoming audio/video calls (with Answer/Decline CallStyle
 * actions and full-screen lockscreen alerts), missed calls, and encrypted chat messages.
 * Respects Android 13+ POST_NOTIFICATIONS runtime permission and user preferences in
 * [NotificationSettingsStore] and [CallSettingsStore].
 */
object SocialNotificationHelper {
    const val EXTRA_OPEN_CHAT_FRIEND_UID = "extra_open_chat_friend_uid"
    const val EXTRA_OPEN_CHAT_ID = "extra_open_chat_id"
    const val EXTRA_OPEN_CALL_ID = "extra_open_call_id"
    const val EXTRA_AUTO_ANSWER_CALL = "extra_auto_answer_call"
    const val EXTRA_CALLER_UID = "extra_caller_uid"
    const val EXTRA_CALLER_NAME = "extra_caller_name"
    const val EXTRA_CALL_TYPE = "extra_call_type"

    private const val LEGACY_CHANNEL_CALLS_V1 = "tasksync_incoming_calls_v1"
    const val CHANNEL_CALLS = "tasksync_incoming_calls_v2"
    const val CHANNEL_MISSED_CALLS = "tasksync_missed_calls_v1"
    const val CHANNEL_CHATS = "tasksync_chat_messages_v1"
    private const val CHANNEL_ASSIGNED_TASKS = "tasksync_assigned_tasks_v1"

    private const val CALL_NOTIF_BASE_ID = 4200
    private const val MISSED_CALL_NOTIF_BASE_ID = 4700
    private const val CHAT_NOTIF_BASE_ID = 5200
    private const val ASSIGNED_TASK_NOTIF_BASE_ID = 6200
    private const val INCOMING_CALL_TIMEOUT_MS = 45_000L

    fun callNotificationId(callId: String): Int =
        CALL_NOTIF_BASE_ID + (callId.hashCode() and 0x1FF)

    fun missedCallNotificationId(callId: String): Int =
        MISSED_CALL_NOTIF_BASE_ID + (callId.hashCode() and 0x1FF)

    fun chatNotificationId(friendUid: String): Int =
        CHAT_NOTIF_BASE_ID + (friendUid.hashCode() and 0x3FF)

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_CALLS_V1) }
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

        if (manager.getNotificationChannel(CHANNEL_MISSED_CALLS) == null) {
            val missedChannel = NotificationChannel(
                CHANNEL_MISSED_CALLS,
                "Missed Calls",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifications for unanswered or cancelled audio and video calls"
                enableVibration(true)
            }
            manager.createNotificationChannel(missedChannel)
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
                "Assigned Tasks",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications for task reminders"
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

    /**
     * Builds an Android-compliant incoming call notification with Answer and Decline actions
     * (using [NotificationCompat.CallStyle.forIncomingCall] on supported APIs) and a full-screen
     * intent so calls can be answered from lockscreen or when the app UI is closed.
     */
    fun buildIncomingCallNotification(
        context: Context,
        callId: String,
        callerUid: String = "",
        callerName: String,
        callType: CallType,
        isUnknownCaller: Boolean = false
    ): Notification? {
        val prefs = NotificationSettingsStore.load(context)
        val commPrefs = CallSettingsStore.loadCommunicationPreferences(context)
        if (!prefs.incomingCallAlerts || !commPrefs.allowIncomingCalls) return null
        if (!hasNotificationPermission(context)) return null
        ensureChannels(context)

        val silencedUnknown = isUnknownCaller && commPrefs.silenceUnknownCallers
        val baseReqCode = callNotificationId(callId) * 4

        val openCallIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_CALL_ID, callId)
            putExtra(EXTRA_AUTO_ANSWER_CALL, false)
            putExtra(EXTRA_CALLER_UID, callerUid)
            putExtra(EXTRA_CALLER_NAME, callerName)
            putExtra(EXTRA_CALL_TYPE, callType.name)
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            baseReqCode + 1,
            openCallIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val answerIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_CALL_ID, callId)
            putExtra(EXTRA_AUTO_ANSWER_CALL, true)
            putExtra(EXTRA_CALLER_UID, callerUid)
            putExtra(EXTRA_CALLER_NAME, callerName)
            putExtra(EXTRA_CALL_TYPE, callType.name)
        }
        val answerPendingIntent = PendingIntent.getActivity(
            context,
            baseReqCode + 2,
            answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val declineIntent = Intent(context, IncomingCallActionReceiver::class.java).apply {
            action = IncomingCallActionReceiver.ACTION_DECLINE_CALL
            putExtra(EXTRA_OPEN_CALL_ID, callId)
            putExtra(EXTRA_CALLER_UID, callerUid)
            putExtra(EXTRA_CALLER_NAME, callerName)
            putExtra(EXTRA_CALL_TYPE, callType.name)
        }
        val declinePendingIntent = PendingIntent.getBroadcast(
            context,
            baseReqCode + 3,
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val typeLabel = when {
            silencedUnknown && callType == CallType.VIDEO -> "Silenced unknown video call"
            silencedUnknown -> "Silenced unknown voice call"
            callType == CallType.VIDEO -> "Incoming video call"
            else -> "Incoming voice call"
        }

        val callerPerson = Person.Builder()
            .setName(callerName.ifBlank { "MediaChat Caller" })
            .setImportant(true)
            .build()

        val callStyle = NotificationCompat.CallStyle.forIncomingCall(
            callerPerson,
            declinePendingIntent,
            answerPendingIntent
        ).setIsVideo(callType == CallType.VIDEO)

        val silentAlert = silencedUnknown || (!prefs.soundEnabled && !commPrefs.vibrateOnIncomingCall)
        val builder = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(callerName.ifBlank { "MediaChat Caller" })
            .setContentText(typeLabel)
            .setStyle(callStyle)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSilent(silentAlert)
            .setAutoCancel(false)
            .setOngoing(true)
            .setTimeoutAfter(INCOMING_CALL_TIMEOUT_MS)
            .setContentIntent(openPendingIntent)

        if (!silencedUnknown) {
            builder.setFullScreenIntent(openPendingIntent, true)
        }
        if (silencedUnknown || !commPrefs.vibrateOnIncomingCall) {
            builder.setVibrate(longArrayOf(0L))
        }
        return builder.build()
    }

    fun showIncomingCallNotification(
        context: Context,
        callId: String,
        callerName: String,
        callType: CallType,
        callerUid: String = "",
        isUnknownCaller: Boolean = false
    ) {
        val notification = buildIncomingCallNotification(
            context = context,
            callId = callId,
            callerUid = callerUid,
            callerName = callerName,
            callType = callType,
            isUnknownCaller = isUnknownCaller
        ) ?: return

        runCatching {
            NotificationManagerCompat.from(context).notify(
                callNotificationId(callId),
                notification
            )
        }
    }

    fun cancelCallNotification(context: Context, callId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(callNotificationId(callId))
        }
    }

    fun showMissedCallNotification(
        context: Context,
        callId: String,
        callerUid: String,
        callerName: String,
        callType: CallType
    ) {
        val prefs = NotificationSettingsStore.load(context)
        val commPrefs = CallSettingsStore.loadCommunicationPreferences(context)
        if (!prefs.incomingCallAlerts || !commPrefs.allowIncomingCalls) return
        if (!hasNotificationPermission(context)) return
        if (!PushRoutingStateStore.markMissedCallNotifiedIfNew(context, callId)) return
        ensureChannels(context)

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (callerUid.isNotBlank()) {
                putExtra(EXTRA_OPEN_CHAT_FRIEND_UID, callerUid)
            }
        }
        val notifId = missedCallNotificationId(callId)
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val body = if (callType == CallType.VIDEO) {
            "Missed video call"
        } else {
            "Missed voice call"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_MISSED_CALLS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(callerName.ifBlank { "MediaChat" })
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notifId, notification)
        }
    }

    fun showChatMessageNotification(
        context: Context,
        friendUid: String,
        senderName: String,
        messageType: String,
        messagePreview: String? = null,
        chatId: String? = null
    ) {
        val prefs = NotificationSettingsStore.load(context)
        if (!prefs.chatMessageAlerts) return
        if (friendUid in prefs.mutedChatUids) return
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_CHAT_FRIEND_UID, friendUid)
            if (!chatId.isNullOrBlank()) {
                putExtra(EXTRA_OPEN_CHAT_ID, chatId)
            }
        }
        val notifId = chatNotificationId(friendUid)
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cleanPreview = messagePreview?.trim().orEmpty()
        val body = if (!prefs.showMessagePreview) {
            "New encrypted message"
        } else if (cleanPreview.isNotEmpty()) {
            cleanPreview.take(140)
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
            .setContentTitle(senderName.ifBlank { "MediaChat" })
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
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
            NotificationManagerCompat.from(context).cancel(chatNotificationId(friendUid))
        }
    }

    fun cancelAllSocialNotifications(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancelAll()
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
            "Assigned Task from $senderName"
        } else {
            "Assigned Task from $senderName"
        }
        val body = if (prefs.showMessagePreview && taskTitle.isNotBlank()) {
            taskTitle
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

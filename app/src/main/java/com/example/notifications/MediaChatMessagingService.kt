package com.example.notifications

import android.content.Context
import android.util.Log
import com.example.friends.CallSettingsStore
import com.example.friends.CallType
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Receives high-priority data-only Firebase Cloud Messaging (FCM) payloads for incoming
 * chat messages and audio/video call signaling when the MediaChat UI is in the background
 * or closed (swiped from recents).
 *
 * NOTE: On Android, once a user explicitly "Force Stops" an app from System Settings, the OS
 * suppresses all background services and FCM deliveries until the user manually launches the app
 * again. This service handles every background/closed-app state permitted by Android.
 */
class MediaChatMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        if (token.isBlank()) return
        val signedInUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
        if (signedInUid.isNullOrBlank()) return
        serviceScope.launch {
            FcmTokenManager.syncCurrentTokenForSignedInUser(applicationContext, explicitToken = token)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        if (message.data.isEmpty()) return
        handleIncomingFcmData(
            context = applicationContext,
            data = message.data,
            nowMillis = System.currentTimeMillis()
        )
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "MediaChatFcmSvc"
        const val TYPE_CHAT_MESSAGE = "CHAT_MESSAGE"
        const val TYPE_INCOMING_CALL = "INCOMING_CALL"
        const val TYPE_CALL_CANCELLED = "CALL_CANCELLED"
        const val TYPE_CALL_ENDED = "CALL_ENDED"
        const val TYPE_CALL_DECLINED = "CALL_DECLINED"
        const val TYPE_MISSED_CALL = "MISSED_CALL"
        private const val STALE_CALL_THRESHOLD_MS = 50_000L

        /**
         * Pure, unit-testable FCM payload router shared between [onMessageReceived] and Robolectric tests.
         * Returns a short result code describing what action was taken.
         */
        fun handleIncomingFcmData(
            context: Context,
            data: Map<String, String>,
            nowMillis: Long = System.currentTimeMillis(),
            signedInUidOverride: String? = null
        ): String {
            val appCtx = context.applicationContext
            val activeUid = signedInUidOverride
                ?: runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
                ?: PushRoutingStateStore.getActiveSignedInUid(appCtx)

            if (activeUid.isNullOrBlank()) {
                Log.d(TAG, "Ignoring FCM payload because no active user session exists.")
                return "IGNORED_SIGNED_OUT"
            }

            val payloadType = data["type"]?.trim()?.uppercase().orEmpty()
            return when (payloadType) {
                TYPE_CHAT_MESSAGE -> handleChatMessagePush(appCtx, activeUid, data, nowMillis)
                TYPE_INCOMING_CALL -> handleIncomingCallPush(appCtx, activeUid, data, nowMillis)
                TYPE_CALL_CANCELLED, TYPE_CALL_ENDED, TYPE_CALL_DECLINED, TYPE_MISSED_CALL ->
                    handleCallLifecyclePush(appCtx, activeUid, payloadType, data)
                else -> "IGNORED_UNKNOWN_TYPE"
            }
        }

        private fun handleChatMessagePush(
            context: Context,
            activeUid: String,
            data: Map<String, String>,
            nowMillis: Long
        ): String {
            val recipientUid = data["recipientUid"]?.trim().orEmpty()
            if (recipientUid.isNotEmpty() && recipientUid != activeUid) {
                return "IGNORED_WRONG_RECIPIENT"
            }
            val senderUid = data["senderUid"]?.trim().orEmpty()
            if (senderUid.isBlank() || senderUid == activeUid) {
                return "IGNORED_INVALID_SENDER"
            }
            if (PushRoutingStateStore.isUserBlocked(context, activeUid, senderUid)) {
                return "IGNORED_BLOCKED_SENDER"
            }
            val chatId = data["chatId"]?.trim().orEmpty().ifBlank {
                if (activeUid < senderUid) "${activeUid}_$senderUid" else "${senderUid}_$activeUid"
            }
            if (PushRoutingStateStore.isAppUiInForeground &&
                PushRoutingStateStore.foregroundActiveChatId == chatId
            ) {
                return "SUPPRESSED_OPEN_CHAT"
            }

            val messageId = data["messageId"]?.trim()?.takeIf { it.isNotEmpty() }
            val ts = data["timestampMillis"]?.toLongOrNull() ?: nowMillis
            if (!PushRoutingStateStore.markMessageNotifiedIfNew(context, activeUid, chatId, messageId, ts)) {
                return "IGNORED_DUPLICATE_MESSAGE"
            }

            val prefs = NotificationSettingsStore.load(context)
            if (!prefs.chatMessageAlerts) return "IGNORED_ALERTS_DISABLED"
            if (senderUid in prefs.mutedChatUids) return "IGNORED_MUTED_CHAT"

            val senderName = data["senderName"]?.trim()?.ifBlank { "MediaChat" } ?: "MediaChat"
            val messageType = data["messageType"]?.trim()?.ifBlank { "TEXT" } ?: "TEXT"
            val preview = data["preview"]?.trim()?.takeIf { it.isNotEmpty() }

            SocialNotificationHelper.showChatMessageNotification(
                context = context,
                friendUid = senderUid,
                senderName = senderName,
                messageType = messageType,
                messagePreview = preview,
                chatId = chatId
            )
            return "NOTIFIED_CHAT"
        }

        private fun handleIncomingCallPush(
            context: Context,
            activeUid: String,
            data: Map<String, String>,
            nowMillis: Long
        ): String {
            val calleeUid = data["calleeUid"]?.trim().orEmpty()
            if (calleeUid.isNotEmpty() && calleeUid != activeUid) {
                return "IGNORED_WRONG_CALLEE"
            }
            val callId = data["callId"]?.trim().orEmpty()
            val callerUid = data["callerUid"]?.trim().orEmpty()
            if (callId.isBlank() || callerUid.isBlank() || callerUid == activeUid) {
                return "IGNORED_INVALID_CALL"
            }
            if (PushRoutingStateStore.isUserBlocked(context, activeUid, callerUid)) {
                return "IGNORED_BLOCKED_CALLER"
            }

            val notifPrefs = NotificationSettingsStore.load(context)
            val commPrefs = CallSettingsStore.loadCommunicationPreferences(context)
            if (!notifPrefs.incomingCallAlerts || !commPrefs.allowIncomingCalls) {
                return "IGNORED_CALL_ALERTS_DISABLED"
            }

            val callerName = data["callerName"]?.trim()?.ifBlank { "MediaChat Caller" } ?: "MediaChat Caller"
            val callType = runCatching {
                CallType.valueOf(data["callType"]?.trim()?.uppercase() ?: "AUDIO")
            }.getOrDefault(CallType.AUDIO)

            val createdAtMillis = data["createdAtMillis"]?.toLongOrNull() ?: 0L
            if (createdAtMillis > 0L && (nowMillis - createdAtMillis) > STALE_CALL_THRESHOLD_MS) {
                PushRoutingStateStore.markCallTerminated(context, callId, nowMillis)
                SocialNotificationHelper.showMissedCallNotification(
                    context = context,
                    callId = callId,
                    callerUid = callerUid,
                    callerName = callerName,
                    callType = callType
                )
                return "STALE_CALL_MISSED"
            }

            if (!PushRoutingStateStore.markIncomingCallNotifiedIfNew(context, callId, nowMillis)) {
                return "IGNORED_DUPLICATE_CALL"
            }

            val isUnknownCaller = !PushRoutingStateStore.isKnownFriend(context, activeUid, callerUid)
            IncomingCallRingingService.startRinging(
                context = context,
                callId = callId,
                callerUid = callerUid,
                callerName = callerName,
                callType = callType,
                isUnknownCaller = isUnknownCaller
            )
            return if (isUnknownCaller && commPrefs.silenceUnknownCallers) {
                "NOTIFIED_CALL_SILENCED_UNKNOWN"
            } else {
                "NOTIFIED_CALL"
            }
        }

        private fun handleCallLifecyclePush(
            context: Context,
            activeUid: String,
            payloadType: String,
            data: Map<String, String>
        ): String {
            val calleeUid = data["calleeUid"]?.trim().orEmpty()
            if (calleeUid.isNotEmpty() && calleeUid != activeUid) {
                return "IGNORED_WRONG_CALLEE"
            }
            val callId = data["callId"]?.trim().orEmpty()
            if (callId.isBlank()) return "IGNORED_INVALID_CALL"

            PushRoutingStateStore.markCallTerminated(context, callId)
            IncomingCallRingingService.stopRinging(context, callId)
            SocialNotificationHelper.cancelCallNotification(context, callId)

            if (payloadType == TYPE_CALL_CANCELLED || payloadType == TYPE_MISSED_CALL) {
                val callerUid = data["callerUid"]?.trim().orEmpty()
                if (!PushRoutingStateStore.isUserBlocked(context, activeUid, callerUid)) {
                    val callerName = data["callerName"]?.trim()?.ifBlank { "MediaChat Caller" } ?: "MediaChat Caller"
                    val callType = runCatching {
                        CallType.valueOf(data["callType"]?.trim()?.uppercase() ?: "AUDIO")
                    }.getOrDefault(CallType.AUDIO)
                    SocialNotificationHelper.showMissedCallNotification(
                        context = context,
                        callId = callId,
                        callerUid = callerUid,
                        callerName = callerName,
                        callType = callType
                    )
                }
                return "HANDLED_MISSED_CALL"
            }
            return "HANDLED_CALL_ENDED"
        }
    }
}

package com.example.notifications

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.TaskSyncRepository
import com.example.friends.CallSettingsStore
import com.example.friends.CallType
import com.example.settings.AppSettingsStore
import com.example.settings.BackgroundDataPolicy
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager fallback sync that checks Firestore for unread chat messages and
 * active ringing calls whenever the app UI is closed, deduplicating cleanly against FCM
 * via [PushRoutingStateStore].
 *
 * Note: For instant sub-second closed-app push notifications (including incoming calls),
 * deploy the Firebase Cloud Functions dispatcher in `functions/index.js`.
 */
class BackgroundNotificationSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val appCtx = applicationContext
        // Skip while the app UI is already open in foreground (live Firestore observers handle it)
        if (PushRoutingStateStore.isAppUiInForeground) {
            return Result.success()
        }
        val uid = Firebase.auth.currentUser?.uid ?: return Result.success()
        val activeUid = PushRoutingStateStore.getActiveSignedInUid(appCtx)
        if (!activeUid.isNullOrBlank() && activeUid != uid) {
            return Result.success()
        }

        return try {
            val db = TaskSyncRepository.createConfiguredFirestore(appCtx)
            val nowMs = System.currentTimeMillis()
            val appSettings = AppSettingsStore.ensureLoaded(appCtx)
            val allowNonEssentialBg = BackgroundDataPolicy.isNonEssentialBackgroundDataAllowed(appCtx, appSettings)

            // 1. Check unread chat summaries ONLY when Background Data is allowed and not OS-restricted.
            if (allowNonEssentialBg) {
                val lastReadMap = runCatching {
                    val readSnap = db.collection("users")
                        .document(uid)
                        .collection("chat_reads")
                        .get()
                        .await()
                    readSnap.documents.associate { doc ->
                        val chatId = doc.getString("chatId").orEmpty().ifBlank { doc.id }
                        val ts = doc.getLong("lastReadAtMillis") ?: 0L
                        chatId to ts
                    }
                }.getOrDefault(emptyMap())

                val chatsSnap = db.collection("friend_chats")
                    .whereArrayContains("participants", uid)
                    .get()
                    .await()

                for (doc in chatsSnap.documents) {
                    val chatId = doc.getString("chatId").orEmpty().ifBlank { doc.id }
                    val senderUid = doc.getString("lastMessageSenderUid").orEmpty()
                    val senderName = doc.getString("lastMessageSenderName").orEmpty().ifBlank { "Chat" }
                    val lastMessageAt = doc.getLong("lastMessageAtMillis") ?: 0L
                    val lastMessageType = doc.getString("lastMessageType").orEmpty().ifBlank { "TEXT" }

                    if (senderUid.isBlank() || senderUid == uid || lastMessageAt <= 0L) continue
                    if (lastMessageType.equals("DELETED", ignoreCase = true)) continue
                    if (PushRoutingStateStore.isUserBlocked(appCtx, uid, senderUid)) continue

                    val lastRead = lastReadMap[chatId] ?: 0L
                    if (lastMessageAt <= lastRead) continue

                    val shouldNotify = PushRoutingStateStore.markMessageNotifiedIfNew(
                        context = appCtx,
                        userId = uid,
                        chatId = chatId,
                        messageId = null,
                        timestampMillis = lastMessageAt
                    )
                    if (shouldNotify) {
                        SocialNotificationHelper.showChatMessageNotification(
                            context = appCtx,
                            friendUid = senderUid,
                            senderName = senderName,
                            messageType = lastMessageType,
                            chatId = chatId
                        )
                    }
                }
            }

            // 2. Essential exception: check active ringing incoming calls when incoming calls are enabled
            // so restricting non-essential background data does not break incoming call alerts.
            val commPrefs = CallSettingsStore.loadCommunicationPreferences(appCtx)
            if (!commPrefs.allowIncomingCalls) {
                return Result.success()
            }

            val callsSnap = db.collection("friend_calls")
                .whereEqualTo("calleeUid", uid)
                .whereEqualTo("status", "RINGING")
                .get()
                .await()

            for (doc in callsSnap.documents) {
                val callId = doc.id
                val callerUid = doc.getString("callerUid").orEmpty()
                val callerName = doc.getString("callerName").orEmpty().ifBlank { "MediaChat Caller" }
                val callType = runCatching {
                    CallType.valueOf(doc.getString("callType").orEmpty().uppercase())
                }.getOrDefault(CallType.AUDIO)
                val createdAtMs = doc.getTimestamp("createdAt")?.toDate()?.time ?: nowMs

                if (callerUid.isBlank() || callerUid == uid) continue
                if (PushRoutingStateStore.isUserBlocked(appCtx, uid, callerUid)) continue

                if (nowMs - createdAtMs > 50_000L) {
                    if (!PushRoutingStateStore.isCallTerminated(appCtx, callId, nowMs)) {
                        PushRoutingStateStore.markCallTerminated(appCtx, callId, nowMs)
                        SocialNotificationHelper.showMissedCallNotification(
                            context = appCtx,
                            callId = callId,
                            callerUid = callerUid,
                            callerName = callerName,
                            callType = callType
                        )
                    }
                    continue
                }

                if (PushRoutingStateStore.markIncomingCallNotifiedIfNew(appCtx, callId, nowMs)) {
                    val isUnknown = !PushRoutingStateStore.isKnownFriend(appCtx, uid, callerUid)
                    IncomingCallRingingService.startRinging(
                        context = appCtx,
                        callId = callId,
                        callerUid = callerUid,
                        callerName = callerName,
                        callType = callType,
                        isUnknownCaller = isUnknown
                    )
                }
            }

            Result.success()
        } catch (err: Exception) {
            Log.w(TAG, "Background notification sync skipped: ${err.message}")
            Result.success()
        }
    }

    companion object {
        private const val TAG = "BgNotifSyncWorker"
        private const val UNIQUE_WORK_NAME = "mediachat_bg_notification_sync"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<BackgroundNotificationSyncWorker>(
                15,
                TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()
            runCatching {
                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            }
        }

        fun cancel(context: Context) {
            runCatching {
                WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
            }
        }
    }
}

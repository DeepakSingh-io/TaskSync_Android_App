package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.MainActivity
import com.example.data.TaskSyncRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Handles incoming call notification actions (Decline, Answer, Cancel) even when the app UI
 * is closed or removed from recents.
 */
class IncomingCallActionReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "IncomingCallActionRcv"
        const val ACTION_DECLINE_CALL = "com.example.notifications.ACTION_DECLINE_CALL"
        const val ACTION_ANSWER_CALL = "com.example.notifications.ACTION_ANSWER_CALL"
        const val ACTION_CANCEL_CALL = "com.example.notifications.ACTION_CANCEL_CALL"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appCtx = context.applicationContext
        val callId = intent.getStringExtra(SocialNotificationHelper.EXTRA_OPEN_CALL_ID).orEmpty()
        if (callId.isBlank()) return

        when (action) {
            ACTION_DECLINE_CALL -> {
                PushRoutingStateStore.markCallTerminated(appCtx, callId)
                IncomingCallRingingService.stopRinging(appCtx, callId)
                SocialNotificationHelper.cancelCallNotification(appCtx, callId)

                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        if (Firebase.auth.currentUser != null) {
                            withTimeoutOrNull(4_000L) {
                                val db = TaskSyncRepository.createConfiguredFirestore(appCtx)
                                db.collection("friend_calls")
                                    .document(callId)
                                    .update(
                                        mapOf(
                                            "status" to "DECLINED",
                                            "endedAtMillis" to System.currentTimeMillis(),
                                            "updatedAt" to FieldValue.serverTimestamp()
                                        )
                                    )
                                    .await()
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Decline Firestore sync failed for $callId: ${e.message}")
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            ACTION_ANSWER_CALL -> {
                IncomingCallRingingService.stopRinging(appCtx, callId)
                SocialNotificationHelper.cancelCallNotification(appCtx, callId)
                val callerUid = intent.getStringExtra(SocialNotificationHelper.EXTRA_CALLER_UID).orEmpty()
                val callerName = intent.getStringExtra(SocialNotificationHelper.EXTRA_CALLER_NAME).orEmpty()
                val callTypeRaw = intent.getStringExtra(SocialNotificationHelper.EXTRA_CALL_TYPE).orEmpty()
                val openIntent = Intent(appCtx, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(SocialNotificationHelper.EXTRA_OPEN_CALL_ID, callId)
                    putExtra(SocialNotificationHelper.EXTRA_AUTO_ANSWER_CALL, true)
                    putExtra(SocialNotificationHelper.EXTRA_CALLER_UID, callerUid)
                    putExtra(SocialNotificationHelper.EXTRA_CALLER_NAME, callerName)
                    putExtra(SocialNotificationHelper.EXTRA_CALL_TYPE, callTypeRaw)
                }
                val started = runCatching { appCtx.startActivity(openIntent) }
                    .onFailure { err ->
                        Log.w(TAG, "Background activity launch blocked for ACTION_ANSWER_CALL ($callId): ${err.message}")
                    }
                    .isSuccess
                if (!started) {
                    val parsedType = runCatching { com.example.friends.CallType.valueOf(callTypeRaw) }
                        .getOrDefault(com.example.friends.CallType.AUDIO)
                    SocialNotificationHelper.showIncomingCallNotification(
                        context = appCtx,
                        callId = callId,
                        callerName = callerName,
                        callType = parsedType,
                        callerUid = callerUid
                    )
                }
            }
            ACTION_CANCEL_CALL -> {
                PushRoutingStateStore.markCallTerminated(appCtx, callId)
                IncomingCallRingingService.stopRinging(appCtx, callId)
                SocialNotificationHelper.cancelCallNotification(appCtx, callId)
            }
        }
    }
}

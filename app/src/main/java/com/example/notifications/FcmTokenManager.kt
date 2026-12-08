package com.example.notifications

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.data.TaskSyncRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.util.UUID

/**
 * Manages Firebase Cloud Messaging (FCM) device registration tokens in Firestore under
 * `/users/{uid}/fcm_tokens/{deviceId}` so backend push dispatchers can deliver reliable
 * high-priority chat message and incoming call payloads while the app UI is closed.
 */
object FcmTokenManager {
    private const val TAG = "FcmTokenManager"
    private const val PREFS_NAME = "mediachat_fcm_device"
    private const val KEY_DEVICE_ID = "fcm_device_id"
    private const val KEY_LAST_TOKEN = "fcm_last_token"

    fun getOrCreateDeviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val created = "dev_${UUID.randomUUID().toString().replace("-", "").take(24)}"
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    suspend fun syncCurrentTokenForSignedInUser(context: Context, explicitToken: String? = null) {
        val appCtx = context.applicationContext
        val uid = Firebase.auth.currentUser?.uid ?: return
        PushRoutingStateStore.setActiveSignedInUid(appCtx, uid)
        try {
            val token = explicitToken?.takeIf { it.isNotBlank() }
                ?: FirebaseMessaging.getInstance().token.await()
            if (token.isBlank()) return
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_TOKEN, token)
                .apply()

            val deviceId = getOrCreateDeviceId(appCtx)
            val db = TaskSyncRepository.createConfiguredFirestore(appCtx)
            val payload = mapOf(
                "token" to token.take(512),
                "platform" to "ANDROID",
                "appVersionCode" to BuildConfig.VERSION_CODE,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("users")
                .document(uid)
                .collection("fcm_tokens")
                .document(deviceId)
                .set(payload)
                .await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "FCM token sync deferred/skipped: ${e.message}")
        }
    }

    /**
     * Best-effort removal of this device's FCM token from Firestore before sign-out.
     * Caller MUST bound this with a short timeout so offline logout never waits.
     */
    suspend fun unregisterCurrentDeviceTokenBestEffort(context: Context, userId: String) {
        if (userId.isBlank()) return
        val appCtx = context.applicationContext
        val deviceId = getOrCreateDeviceId(appCtx)
        runCatching {
            val db = TaskSyncRepository.createConfiguredFirestore(appCtx)
            db.collection("users")
                .document(userId)
                .collection("fcm_tokens")
                .document(deviceId)
                .delete()
                .await()
        }.onFailure { err ->
            Log.w(TAG, "Could not delete remote FCM token before sign-out: ${err.message}")
        }
    }
}

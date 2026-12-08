package com.example.auth

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

/**
 * Tracks whether a local offline logout requires deferred server/push cleanup once network
 * connectivity returns. Stores NO passwords, tokens, emails, or user PII.
 */
object LogoutCleanupStore {
    private const val PREFS_NAME = "mediachat_logout_cleanup"
    private const val KEY_PENDING_FCM_RESET = "pending_fcm_token_reset"
    private const val KEY_LOGOUT_TIMESTAMP = "last_logout_timestamp"

    fun markPendingCleanup(context: Context, timestampMillis: Long = System.currentTimeMillis()) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PENDING_FCM_RESET, true)
            .putLong(KEY_LOGOUT_TIMESTAMP, timestampMillis)
            .apply()
    }

    fun isCleanupPending(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PENDING_FCM_RESET, false)

    fun clearPendingCleanup(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PENDING_FCM_RESET, false)
            .apply()
    }

    fun isNetworkConnected(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun scheduleDeferredCleanup(context: Context) {
        markPendingCleanup(context)
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<PendingLogoutCleanupWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }.onFailure { err ->
            Log.w(TAG, "Unable to schedule deferred logout cleanup worker: ${err.message}")
        }
    }

    const val WORK_NAME = "mediachat_deferred_logout_cleanup"
    private const val TAG = "LogoutCleanupStore"
}

/**
 * WorkManager worker that executes deferred server-side push/session cleanup when connectivity
 * returns after an offline logout.
 *
 * - If the device is still signed out, rotates/invalidates the device FCM registration token via
 *   [FirebaseMessaging.deleteToken] so the logged-out device cannot receive push notifications
 *   intended for the previous account.
 * - If a user has since signed back in, skips destructive token deletion because [FcmTokenManager]
 *   already owns and binds the active session's token.
 * - Never deletes any user account or cloud data.
 */
class PendingLogoutCleanupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!LogoutCleanupStore.isCleanupPending(applicationContext)) {
            return Result.success()
        }

        // If a user signed in again before this worker ran, the new session manages its own FCM token.
        if (Firebase.auth.currentUser != null) {
            LogoutCleanupStore.clearPendingCleanup(applicationContext)
            return Result.success()
        }

        return try {
            FirebaseMessaging.getInstance().deleteToken().await()
            LogoutCleanupStore.clearPendingCleanup(applicationContext)
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "Deferred FCM token reset failed, will retry when online: ${e.message}")
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "PendingLogoutCleanup"
    }
}

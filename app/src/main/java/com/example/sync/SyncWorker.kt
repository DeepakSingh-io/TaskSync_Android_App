package com.example.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.R
import com.example.data.TaskSyncRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

class SyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = SyncSchedulePrefs(applicationContext)
        val user = Firebase.auth.currentUser
        if (user == null) {
            prefs.recordRunResult("Skipped (not signed in)")
            return Result.success()
        }

        val db = TaskSyncRepository.createConfiguredFirestore(applicationContext)
        val repo = TaskSyncRepository(db)
        val syncResult = repo.waitForPendingWritesSync(timeoutMillis = 15_000L)

        val statusMessage = syncResult.fold(
            onSuccess = { flushed ->
                if (flushed) "Scheduled cloud sync completed" else "Sync queued — waiting for network"
            },
            onFailure = { err ->
                "Sync failed: ${err.localizedMessage ?: "network error"}"
            }
        )
        prefs.recordRunResult(statusMessage)
        postSummaryNotification(statusMessage)
        return Result.success()
    }

    private fun postSummaryNotification(message: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_SYNC_STATUS,
                "Scheduled Sync Status",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            manager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_SYNC_STATUS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("TaskSync Scheduled Sync")
            .setContentText(message)
            .setAutoCancel(true)
            .build()

        manager.notify(NOTIFICATION_ID_SYNC, notification)
    }

    private companion object {
        const val CHANNEL_SYNC_STATUS = "tasksync_scheduled_sync_status"
        const val NOTIFICATION_ID_SYNC = 4202
    }
}

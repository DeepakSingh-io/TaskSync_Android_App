package com.example.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Manages system notifications for background APK update checks, pop-up MediaChat
 * download progress with Cancel action, ready-to-install prompts, and installation results.
 */
object UpdateNotificationHelper {

    const val EXTRA_OPEN_APP_UPDATES = "extra_open_app_updates"
    const val ACTION_CANCEL_UPDATE_DOWNLOAD = "com.aistudio.tasksync.ACTION_CANCEL_UPDATE_DOWNLOAD"

    private const val CHANNEL_UPDATES = "mediachat_app_updates_v2"
    const val DOWNLOAD_NOTIFICATION_ID = 7301
    private const val STATUS_NOTIFICATION_ID = 7302

    @Volatile
    private var cachedLogoBitmap: Bitmap? = null

    private fun loadMediaChatLogo(context: Context): Bitmap? {
        cachedLogoBitmap?.takeIf { !it.isRecycled }?.let { return it }
        val decoded = runCatching {
            BitmapFactory.decodeResource(context.resources, R.drawable.ic_mediachat_logo_1795735632346)
                ?: BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher)
        }.getOrNull()
        if (decoded != null) {
            cachedLogoBitmap = decoded
        }
        return decoded
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_UPDATES) == null) {
            val channel = NotificationChannel(
                CHANNEL_UPDATES,
                "App Updates",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Pop-up download progress and verified update notifications for MediaChat"
                setShowBadge(true)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun canNotify(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun openUpdatesPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context.applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_APP_UPDATES, true)
        }
        return PendingIntent.getActivity(
            context.applicationContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelDownloadPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context.applicationContext, UpdateDownloadCancelReceiver::class.java).apply {
            action = ACTION_CANCEL_UPDATE_DOWNLOAD
            setPackage(context.packageName)
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            DOWNLOAD_NOTIFICATION_ID + 10,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun buildDownloadProgressNotification(
        context: Context,
        versionName: String,
        progressPercent: Int,
        indeterminate: Boolean,
        statusDetail: String
    ): Notification {
        ensureChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("MediaChat Update v$versionName")
            .setContentText(statusDetail)
            .setSubText("Downloading")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            .setContentIntent(openUpdatesPendingIntent(context, DOWNLOAD_NOTIFICATION_ID))
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelDownloadPendingIntent(context)
            )
        loadMediaChatLogo(context)?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    fun showDownloadProgress(
        context: Context,
        versionName: String,
        progressPercent: Int,
        indeterminate: Boolean,
        statusDetail: String
    ) {
        if (!canNotify(context)) return
        val notif = buildDownloadProgressNotification(
            context = context,
            versionName = versionName,
            progressPercent = progressPercent,
            indeterminate = indeterminate,
            statusDetail = statusDetail
        )
        runCatching {
            NotificationManagerCompat.from(context).notify(DOWNLOAD_NOTIFICATION_ID, notif)
        }
    }

    fun cancelDownloadNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(DOWNLOAD_NOTIFICATION_ID)
        }
    }

    fun showUpdateAvailableNotification(
        context: Context,
        versionName: String,
        isMandatory: Boolean
    ) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val title = if (isMandatory) {
            "Required Update: MediaChat v$versionName"
        } else {
            "Update Available: MediaChat v$versionName"
        }
        val body = if (isMandatory) {
            "A mandatory release is available. Tap to download and install."
        } else {
            "A newer signed release is available. Tap to review and update."
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openUpdatesPendingIntent(context, STATUS_NOTIFICATION_ID))
        loadMediaChatLogo(context)?.let { builder.setLargeIcon(it) }
        runCatching {
            NotificationManagerCompat.from(context).notify(STATUS_NOTIFICATION_ID, builder.build())
        }
    }

    fun showReadyToInstallNotification(context: Context, versionName: String) {
        cancelDownloadNotification(context)
        if (!canNotify(context)) return
        ensureChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("MediaChat v$versionName Ready to Install")
            .setContentText("Signature & SHA-256 verified. Tap to install update.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openUpdatesPendingIntent(context, STATUS_NOTIFICATION_ID + 1))
        loadMediaChatLogo(context)?.let { builder.setLargeIcon(it) }
        runCatching {
            NotificationManagerCompat.from(context).notify(STATUS_NOTIFICATION_ID, builder.build())
        }
    }

    fun showDownloadFailedNotification(context: Context, message: String) {
        cancelDownloadNotification(context)
        if (!canNotify(context)) return
        ensureChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("MediaChat Update Failed")
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openUpdatesPendingIntent(context, STATUS_NOTIFICATION_ID + 2))
        loadMediaChatLogo(context)?.let { builder.setLargeIcon(it) }
        runCatching {
            NotificationManagerCompat.from(context).notify(STATUS_NOTIFICATION_ID, builder.build())
        }
    }
}

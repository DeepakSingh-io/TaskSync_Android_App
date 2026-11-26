package com.example.friends

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.notifications.SocialNotificationHelper

/**
 * Play-policy-compliant Foreground Service (foregroundServiceType="microphone") that keeps
 * an active WebRTC voice/video call alive when the user minimizes the call inside the app,
 * switches to another app, or locks the screen.
 */
class OngoingCallService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_END_CALL -> {
                val callId = intent.getStringExtra(EXTRA_CALL_ID)
                onEndCallRequested?.invoke(callId)
                stopSelfSafe()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopSelfSafe()
                return START_NOT_STICKY
            }
            else -> {
                val callId = intent?.getStringExtra(EXTRA_CALL_ID).orEmpty()
                val peerName = intent?.getStringExtra(EXTRA_PEER_NAME).orEmpty().ifBlank { "Chat" }
                val isVideo = intent?.getBooleanExtra(EXTRA_IS_VIDEO, false) ?: false
                val isRecording = intent?.getBooleanExtra(EXTRA_IS_RECORDING, false) ?: false
                ensureChannel()
                val notification = buildNotification(callId, peerName, isVideo, isRecording)
                val started = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val hasCamera = ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                        val serviceType = if (isVideo && hasCamera) {
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                        } else {
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        }
                        startForeground(
                            NOTIFICATION_ID,
                            notification,
                            serviceType
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                    true
                }.getOrElse { err ->
                    Log.w(TAG, "Unable to promote OngoingCallService to foreground", err)
                    false
                }
                if (!started) {
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }
    }

    private fun stopSelfSafe() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Ongoing Calls",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps active audio and video calls connected in the background"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        callId: String,
        peerName: String,
        isVideo: Boolean,
        isRecording: Boolean
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(SocialNotificationHelper.EXTRA_OPEN_CALL_ID, callId)
        }
        val openPending = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val endIntent = Intent(this, OngoingCallService::class.java).apply {
            action = ACTION_END_CALL
            putExtra(EXTRA_CALL_ID, callId)
        }
        val endPending = PendingIntent.getService(
            this,
            NOTIFICATION_ID + 1,
            endIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val baseType = if (isVideo) "Video call in progress" else "Voice call in progress"
        val contentText = if (isRecording) "$baseType • Recording audio" else "$baseType • Tap to return"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(peerName)
            .setContentText(contentText)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(true)
            .setContentIntent(openPending)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cut Call",
                endPending
            )
            .build()
    }

    companion object {
        private const val TAG = "OngoingCallService"
        private const val CHANNEL_ID = "tasksync_ongoing_call_v1"
        private const val NOTIFICATION_ID = 4399

        const val ACTION_START_OR_UPDATE = "com.example.action.ONGOING_CALL_START"
        const val ACTION_STOP = "com.example.action.ONGOING_CALL_STOP"
        const val ACTION_END_CALL = "com.example.action.ONGOING_CALL_END"

        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_PEER_NAME = "extra_peer_name"
        const val EXTRA_IS_VIDEO = "extra_is_video"
        const val EXTRA_IS_RECORDING = "extra_is_recording"

        @Volatile
        var onEndCallRequested: ((String?) -> Unit)? = null

        fun startOrUpdate(
            context: Context,
            callId: String,
            peerName: String,
            isVideo: Boolean,
            isRecording: Boolean
        ) {
            val intent = Intent(context, OngoingCallService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_PEER_NAME, peerName)
                putExtra(EXTRA_IS_VIDEO, isVideo)
                putExtra(EXTRA_IS_RECORDING, isRecording)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { err ->
                Log.w(TAG, "startForegroundService failed", err)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, OngoingCallService::class.java))
            }
        }
    }
}

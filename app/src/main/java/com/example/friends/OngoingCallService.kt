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
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.notifications.SocialNotificationHelper

/**
 * Play-policy-compliant Foreground Service (foregroundServiceType="microphone|camera") that keeps
 * WebRTC audio & video calls alive and connected when:
 * - The user switches to another app or locks the screen
 * - The call is still ringing/connecting in the background
 * - The user swipes/closes the Activity from Recents (android:stopWithTask="false")
 *
 * Holds a PARTIAL_WAKE_LOCK and low-latency WifiLock strictly for the duration of the call so
 * Android Doze and Wi-Fi power saving never stall ICE/DTLS/SRTP audio packets.
 */
class OngoingCallService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var lastCallId: String = ""
    @Volatile
    private var lastPeerName: String = "Chat"
    @Volatile
    private var lastIsVideo: Boolean = false
    @Volatile
    private var lastIsRecording: Boolean = false
    @Volatile
    private var lastIsMuted: Boolean = false
    @Volatile
    private var lastStatusLabel: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_END_CALL -> {
                val callId = intent.getStringExtra(EXTRA_CALL_ID) ?: lastCallId
                onEndCallRequested?.invoke(callId)
                stopSelfSafe()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_MUTE -> {
                onToggleMuteRequested?.invoke()
                return START_STICKY
            }
            ACTION_STOP -> {
                stopSelfSafe()
                return START_NOT_STICKY
            }
            else -> {
                val callId = intent?.getStringExtra(EXTRA_CALL_ID)?.takeIf { it.isNotBlank() } ?: lastCallId
                val peerName = intent?.getStringExtra(EXTRA_PEER_NAME)?.takeIf { it.isNotBlank() } ?: lastPeerName
                val isVideo = intent?.getBooleanExtra(EXTRA_IS_VIDEO, lastIsVideo) ?: lastIsVideo
                val isRecording = intent?.getBooleanExtra(EXTRA_IS_RECORDING, lastIsRecording) ?: lastIsRecording
                val isMuted = intent?.getBooleanExtra(EXTRA_IS_MUTED, lastIsMuted) ?: lastIsMuted
                val statusLabel = intent?.getStringExtra(EXTRA_STATUS_LABEL) ?: lastStatusLabel

                lastCallId = callId
                lastPeerName = peerName
                lastIsVideo = isVideo
                lastIsRecording = isRecording
                lastIsMuted = isMuted
                lastStatusLabel = statusLabel

                acquireCallLocks()
                ensureChannel()
                val notification = buildNotification(
                    callId = callId,
                    peerName = peerName,
                    isVideo = isVideo,
                    isRecording = isRecording,
                    isMuted = isMuted,
                    statusLabel = statusLabel
                )
                val started = startForegroundWithSafeType(notification, isVideo)
                if (!started) {
                    releaseCallLocks()
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Deliberately do NOT stop the foreground call service when the user closes/swipes the UI task.
        // The call stays live in the background until either side ends it or the user taps Cut Call.
        Log.d(TAG, "Task removed while OngoingCallService active; keeping call alive")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releaseCallLocks()
        super.onDestroy()
    }

    private fun startForegroundWithSafeType(notification: Notification, isVideo: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return runCatching {
                startForeground(NOTIFICATION_ID, notification)
                true
            }.getOrElse { err ->
                Log.w(TAG, "Unable to promote OngoingCallService to foreground", err)
                false
            }
        }

        val hasCamera = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasMic) {
            Log.w(TAG, "RECORD_AUDIO not granted; cannot promote microphone foreground service")
            return false
        }

        // Try microphone|camera for video calls first; if Android 14+ rejects camera FGS from background,
        // automatically fall back to microphone-only so the call NEVER drops or stalls.
        if (isVideo && hasCamera) {
            val videoStarted = runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                )
                true
            }.getOrElse { err ->
                Log.w(TAG, "Camera+Mic FGS start rejected (likely background); falling back to Mic FGS", err)
                false
            }
            if (videoStarted) return true
        }

        return runCatching {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
            true
        }.getOrElse { err ->
            Log.w(TAG, "Unable to promote OngoingCallService to microphone foreground", err)
            false
        }
    }

    private fun acquireCallLocks() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "MediaChat:OngoingCallWakeLock"
                )?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld != true) {
                wakeLock?.acquire(2L * 60L * 60L * 1000L) // 2 hour safety ceiling
            }
        }
        runCatching {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(lockMode, "MediaChat:OngoingCallWifiLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld != true) {
                wifiLock?.acquire()
            }
        }
    }

    private fun releaseCallLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun stopSelfSafe() {
        releaseCallLocks()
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
        isRecording: Boolean,
        isMuted: Boolean,
        statusLabel: String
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

        val muteIntent = Intent(this, OngoingCallService::class.java).apply {
            action = ACTION_TOGGLE_MUTE
        }
        val mutePending = PendingIntent.getService(
            this,
            NOTIFICATION_ID + 2,
            muteIntent,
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

        val baseType = when {
            statusLabel.isNotBlank() -> statusLabel
            isVideo -> "Video call in progress"
            else -> "Voice call in progress"
        }
        val contentText = buildString {
            append(baseType)
            if (isMuted) append(" • Muted")
            if (isRecording) append(" • Recording")
            append(" • Tap to return")
        }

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
                if (isMuted) android.R.drawable.ic_lock_silent_mode_off else android.R.drawable.ic_btn_speak_now,
                if (isMuted) "Unmute" else "Mute",
                mutePending
            )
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
        const val ACTION_TOGGLE_MUTE = "com.example.action.ONGOING_CALL_MUTE"

        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_PEER_NAME = "extra_peer_name"
        const val EXTRA_IS_VIDEO = "extra_is_video"
        const val EXTRA_IS_RECORDING = "extra_is_recording"
        const val EXTRA_IS_MUTED = "extra_is_muted"
        const val EXTRA_STATUS_LABEL = "extra_status_label"

        @Volatile
        var onEndCallRequested: ((String?) -> Unit)? = null

        @Volatile
        var onToggleMuteRequested: (() -> Unit)? = null

        fun startOrUpdate(
            context: Context,
            callId: String,
            peerName: String,
            isVideo: Boolean,
            isRecording: Boolean,
            isMuted: Boolean = false,
            statusLabel: String = ""
        ) {
            val intent = Intent(context, OngoingCallService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_PEER_NAME, peerName)
                putExtra(EXTRA_IS_VIDEO, isVideo)
                putExtra(EXTRA_IS_RECORDING, isRecording)
                putExtra(EXTRA_IS_MUTED, isMuted)
                putExtra(EXTRA_STATUS_LABEL, statusLabel)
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

package com.example.notifications

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.TaskSyncRepository
import com.example.friends.CallSettingsStore
import com.example.friends.CallType
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Background-safe ringing & timeout coordinator for incoming audio/video calls delivered via FCM
 * when the app UI is closed or backgrounded.
 *
 * - Posts the high-priority CallStyle notification with Answer & Decline actions.
 * - Plays the incoming ringtone and vibration according to [NotificationSettingsStore] and
 *   [CallSettingsStore] (including Silence Unknown Calls).
 * - Watches `friend_calls/{callId}` while ringing so caller cancellation or acceptance on another
 *   surface stops ringing immediately.
 * - Enforces a strict 45-second timeout and posts a deduplicated Missed Call notification if unanswered.
 */
class IncomingCallRingingService : Service() {

    companion object {
        private const val TAG = "IncomingCallRingingSvc"
        const val ACTION_START_RINGING = "com.example.notifications.ACTION_START_RINGING"
        const val ACTION_STOP_RINGING = "com.example.notifications.ACTION_STOP_RINGING"
        const val EXTRA_IS_UNKNOWN_CALLER = "extra_is_unknown_caller"
        const val RING_TIMEOUT_MS = 45_000L

        fun startRinging(
            context: Context,
            callId: String,
            callerUid: String,
            callerName: String,
            callType: CallType,
            isUnknownCaller: Boolean
        ) {
            val appCtx = context.applicationContext
            // Always post the high-priority CallStyle notification immediately so even if Android
            // throttles background service start, the user still sees Answer/Decline immediately.
            SocialNotificationHelper.showIncomingCallNotification(
                context = appCtx,
                callId = callId,
                callerName = callerName,
                callType = callType,
                callerUid = callerUid,
                isUnknownCaller = isUnknownCaller
            )
            val intent = Intent(appCtx, IncomingCallRingingService::class.java).apply {
                action = ACTION_START_RINGING
                putExtra(SocialNotificationHelper.EXTRA_OPEN_CALL_ID, callId)
                putExtra(SocialNotificationHelper.EXTRA_CALLER_UID, callerUid)
                putExtra(SocialNotificationHelper.EXTRA_CALLER_NAME, callerName)
                putExtra(SocialNotificationHelper.EXTRA_CALL_TYPE, callType.name)
                putExtra(EXTRA_IS_UNKNOWN_CALLER, isUnknownCaller)
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }.onFailure { err ->
                Log.w(TAG, "Background ringing FGS deferred by OS (notification still posted): ${err.message}")
            }
        }

        fun stopRinging(context: Context, callId: String? = null) {
            val appCtx = context.applicationContext
            if (!callId.isNullOrBlank()) {
                SocialNotificationHelper.cancelCallNotification(appCtx, callId)
            }
            runCatching {
                appCtx.stopService(Intent(appCtx, IncomingCallRingingService::class.java))
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeCallId: String? = null
    private var activeCallerUid: String = ""
    private var activeCallerName: String = "MediaChat"
    private var activeCallType: CallType = CallType.AUDIO
    private var ringtonePlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var timeoutJob: Job? = null
    private var callDocListener: ListenerRegistration? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_RINGING -> {
                val targetId = intent.getStringExtra(SocialNotificationHelper.EXTRA_OPEN_CALL_ID)
                if (targetId.isNullOrBlank() || targetId == activeCallId) {
                    stopRingingAndSelf(cancelNotification = true)
                }
                return START_NOT_STICKY
            }
            ACTION_START_RINGING -> {
                val callId = intent.getStringExtra(SocialNotificationHelper.EXTRA_OPEN_CALL_ID).orEmpty()
                if (callId.isBlank() || PushRoutingStateStore.isCallTerminated(applicationContext, callId)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val callerUid = intent.getStringExtra(SocialNotificationHelper.EXTRA_CALLER_UID).orEmpty()
                val callerName = intent.getStringExtra(SocialNotificationHelper.EXTRA_CALLER_NAME)
                    ?.ifBlank { "MediaChat Caller" } ?: "MediaChat Caller"
                val callType = runCatching {
                    CallType.valueOf(intent.getStringExtra(SocialNotificationHelper.EXTRA_CALL_TYPE) ?: "AUDIO")
                }.getOrDefault(CallType.AUDIO)
                val isUnknown = intent.getBooleanExtra(EXTRA_IS_UNKNOWN_CALLER, false)

                val promoted = promoteToShortForeground(
                    callId = callId,
                    callerUid = callerUid,
                    callerName = callerName,
                    callType = callType,
                    isUnknownCaller = isUnknown
                )
                if (!promoted) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startRingingSession(callId, callerUid, callerName, callType, isUnknown)
            }
            else -> {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        stopRingingAndSelf(cancelNotification = false)
    }

    private fun promoteToShortForeground(
        callId: String,
        callerUid: String,
        callerName: String,
        callType: CallType,
        isUnknownCaller: Boolean
    ): Boolean {
        val notification = SocialNotificationHelper.buildIncomingCallNotification(
            context = applicationContext,
            callId = callId,
            callerUid = callerUid,
            callerName = callerName,
            callType = callType,
            isUnknownCaller = isUnknownCaller
        ) ?: return false

        return runCatching {
            val notifId = SocialNotificationHelper.callNotificationId(callId)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(notifId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            } else {
                startForeground(notifId, notification)
            }
            true
        }.onFailure { err ->
            Log.w(TAG, "Unable to promote IncomingCallRingingService to foreground: ${err.message}")
        }.getOrDefault(false)
    }

    private fun startRingingSession(
        callId: String,
        callerUid: String,
        callerName: String,
        callType: CallType,
        isUnknownCaller: Boolean
    ) {
        if (activeCallId == callId) return
        stopPlaybackAndListeners()

        activeCallId = callId
        activeCallerUid = callerUid
        activeCallerName = callerName
        activeCallType = callType

        acquireShortWakeLock()

        val prefs = NotificationSettingsStore.load(applicationContext)
        val commPrefs = CallSettingsStore.loadCommunicationPreferences(applicationContext)
        val silencedUnknown = isUnknownCaller && commPrefs.silenceUnknownCallers

        if (!silencedUnknown && prefs.soundEnabled) {
            startRingtoneAudio()
        }
        if (!silencedUnknown && commPrefs.vibrateOnIncomingCall) {
            startVibration()
        }

        attachCallCancellationObserver(callId)

        timeoutJob = serviceScope.launch {
            delay(RING_TIMEOUT_MS)
            val timedOutId = activeCallId ?: return@launch
            if (!PushRoutingStateStore.isCallTerminated(applicationContext, timedOutId)) {
                PushRoutingStateStore.markCallTerminated(applicationContext, timedOutId)
                SocialNotificationHelper.cancelCallNotification(applicationContext, timedOutId)
                SocialNotificationHelper.showMissedCallNotification(
                    context = applicationContext,
                    callId = timedOutId,
                    callerUid = activeCallerUid,
                    callerName = activeCallerName,
                    callType = activeCallType
                )
            }
            stopRingingAndSelf(cancelNotification = true)
        }
    }

    private fun attachCallCancellationObserver(callId: String) {
        if (Firebase.auth.currentUser == null) return
        runCatching {
            val db = TaskSyncRepository.createConfiguredFirestore(applicationContext)
            callDocListener = db.collection("friend_calls")
                .document(callId)
                .addSnapshotListener { snap, err ->
                    if (err != null) return@addSnapshotListener
                    if (snap == null || !snap.exists()) {
                        handleRemoteCallEnded(callId, showMissed = true)
                        return@addSnapshotListener
                    }
                    val status = snap.getString("status")?.uppercase() ?: return@addSnapshotListener
                    when (status) {
                        "ACTIVE" -> {
                            // Answered elsewhere or in MainActivity -> stop ringing silently
                            PushRoutingStateStore.markCallTerminated(applicationContext, callId)
                            stopRingingAndSelf(cancelNotification = true)
                        }
                        "DECLINED" -> {
                            PushRoutingStateStore.markCallTerminated(applicationContext, callId)
                            stopRingingAndSelf(cancelNotification = true)
                        }
                        "ENDED" -> {
                            val wasAnswered = snap.getBoolean("answered") == true
                            handleRemoteCallEnded(callId, showMissed = !wasAnswered)
                        }
                    }
                }
        }
    }

    private fun handleRemoteCallEnded(callId: String, showMissed: Boolean) {
        PushRoutingStateStore.markCallTerminated(applicationContext, callId)
        SocialNotificationHelper.cancelCallNotification(applicationContext, callId)
        if (showMissed) {
            SocialNotificationHelper.showMissedCallNotification(
                context = applicationContext,
                callId = callId,
                callerUid = activeCallerUid,
                callerName = activeCallerName,
                callType = activeCallType
            )
        }
        stopRingingAndSelf(cancelNotification = true)
    }

    private fun startRingtoneAudio() {
        runCatching {
            val uri = Uri.parse("android.resource://$packageName/${R.raw.incoming_call_tune}")
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(applicationContext, uri)
                isLooping = true
                prepare()
                start()
            }
            ringtonePlayer = player
        }.onFailure { err ->
            Log.w(TAG, "Unable to play incoming call tune: ${err.message}")
        }
    }

    private fun startVibration() {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            vibrator = vib
            val pattern = longArrayOf(0, 700, 600, 700)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(pattern, 0)
            }
        }
    }

    private fun acquireShortWakeLock() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (wakeLock?.isHeld == true) return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MediaChat:IncomingCallRing").apply {
                setReferenceCounted(false)
                acquire(RING_TIMEOUT_MS + 5_000L)
            }
        }
    }

    private fun stopPlaybackAndListeners() {
        timeoutJob?.cancel()
        timeoutJob = null
        callDocListener?.remove()
        callDocListener = null
        runCatching {
            ringtonePlayer?.stop()
            ringtonePlayer?.release()
        }
        ringtonePlayer = null
        runCatching { vibrator?.cancel() }
        vibrator = null
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun stopRingingAndSelf(cancelNotification: Boolean) {
        val currentId = activeCallId
        activeCallId = null
        stopPlaybackAndListeners()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(if (cancelNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(cancelNotification)
            }
        }
        if (cancelNotification && !currentId.isNullOrBlank()) {
            SocialNotificationHelper.cancelCallNotification(applicationContext, currentId)
        }
        stopSelf()
    }

    override fun onDestroy() {
        stopPlaybackAndListeners()
        serviceScope.cancel()
        super.onDestroy()
    }
}

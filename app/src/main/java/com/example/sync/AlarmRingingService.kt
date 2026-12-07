package com.example.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.settings.AppSettingsStore
import com.example.settings.MissedAlarmAction

class AlarmRingingService : Service() {

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var currentSnoozeTaskTitle: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var missedAlarmRunnable: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISMISS -> {
                stopAlarmAndSelf()
                return START_NOT_STICKY
            }
            ACTION_SNOOZE -> {
                val snoozeTitle = intent.getStringExtra(EXTRA_SNOOZE_TASK_TITLE) ?: currentSnoozeTaskTitle
                val snoozeMin = AppSettingsStore.current(applicationContext).snoozeDurationMinutes.coerceIn(1, 60)
                SyncAlarmScheduler.scheduleSnooze(
                    context = applicationContext,
                    delayMillis = snoozeMin * 60_000L,
                    alarmTitle = snoozeTitle
                )
                stopAlarmAndSelf()
                return START_NOT_STICKY
            }
            ACTION_START_RINGING -> {
                val toneUriStr = intent.getStringExtra(EXTRA_TONE_URI)
                val title = intent.getStringExtra(EXTRA_ALARM_TITLE)
                    ?.takeIf { it.isNotBlank() }
                    ?: "MediaChat Alarm"
                val subtitle = intent.getStringExtra(EXTRA_ALARM_SUBTITLE)
                    ?.takeIf { it.isNotBlank() }
                    ?: "Scheduled alarm triggered. Tap Dismiss or Snooze."
                currentSnoozeTaskTitle = intent.getStringExtra(EXTRA_SNOOZE_TASK_TITLE)

                val appSettings = AppSettingsStore.current(applicationContext)
                startForegroundAlarmNotification(title, subtitle, currentSnoozeTaskTitle, appSettings.snoozeDurationMinutes)
                startAlarmAudio(toneUriStr)
                startAlarmVibration()
                scheduleMissedAlarmTimeout(appSettings.missedAlarmAction, appSettings.snoozeDurationMinutes)
            }
            else -> {
                stopAlarmAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundAlarmNotification(
        title: String,
        subtitle: String,
        snoozeTaskTitle: String?,
        snoozeMinutes: Int
    ) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ALARM_RINGING,
                "MediaChat Alarms",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Rings for scheduled alarms."
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            5100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = PendingIntent.getService(
            this,
            5101,
            Intent(this, AlarmRingingService::class.java).apply { action = ACTION_DISMISS },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = PendingIntent.getService(
            this,
            5102,
            Intent(this, AlarmRingingService::class.java).apply {
                action = ACTION_SNOOZE
                if (!snoozeTaskTitle.isNullOrBlank()) {
                    putExtra(EXTRA_SNOOZE_TASK_TITLE, snoozeTaskTitle)
                }
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ALARM_RINGING)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Dismiss", dismissIntent)
            .addAction(0, "Snooze ${snoozeMinutes}m", snoozeIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID_ALARM,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID_ALARM, notification)
        }
    }

    private fun startAlarmAudio(toneUriStr: String?) {
        stopAudio()
        val chosenUri = toneUriStr?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        val fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val playUri: (Uri) -> Boolean = { uri ->
            runCatching {
                val player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(applicationContext, uri)
                    isLooping = true
                    prepare()
                    start()
                }
                mediaPlayer = player
                true
            }.getOrDefault(false)
        }

        if (chosenUri == null || !playUri(chosenUri)) {
            if (fallbackUri != null) {
                playUri(fallbackUri)
            }
        }
    }

    private fun startAlarmVibration() {
        val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator = vib
        val pattern = longArrayOf(0, 600, 400)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
        } else {
            @Suppress("DEPRECATION")
            vib.vibrate(pattern, 0)
        }
    }

    private fun stopAudio() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
    }

    private fun scheduleMissedAlarmTimeout(action: MissedAlarmAction, snoozeMinutes: Int) {
        missedAlarmRunnable?.let { mainHandler.removeCallbacks(it) }
        missedAlarmRunnable = null
        if (action == MissedAlarmAction.KEEP_RINGING) return

        val runnable = Runnable {
            when (action) {
                MissedAlarmAction.AUTO_SNOOZE -> {
                    SyncAlarmScheduler.scheduleSnooze(
                        context = applicationContext,
                        delayMillis = snoozeMinutes.coerceIn(1, 60) * 60_000L,
                        alarmTitle = currentSnoozeTaskTitle
                    )
                    stopAlarmAndSelf()
                }
                MissedAlarmAction.SILENT_NOTIFICATION -> {
                    stopAudio()
                    runCatching { vibrator?.cancel() }
                    vibrator = null
                }
                MissedAlarmAction.KEEP_RINGING -> Unit
            }
        }
        missedAlarmRunnable = runnable
        mainHandler.postDelayed(runnable, 120_000L)
    }

    private fun stopAlarmAndSelf() {
        missedAlarmRunnable?.let { mainHandler.removeCallbacks(it) }
        missedAlarmRunnable = null
        stopAudio()
        runCatching { vibrator?.cancel() }
        vibrator = null
        currentSnoozeTaskTitle = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        missedAlarmRunnable?.let { mainHandler.removeCallbacks(it) }
        missedAlarmRunnable = null
        stopAudio()
        runCatching { vibrator?.cancel() }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_RINGING = "com.aistudio.tasksync.ACTION_START_RINGING"
        const val ACTION_DISMISS = "com.aistudio.tasksync.ACTION_DISMISS"
        const val ACTION_SNOOZE = "com.aistudio.tasksync.ACTION_SNOOZE"
        const val EXTRA_TONE_URI = "extra_tone_uri"
        const val EXTRA_ALARM_TITLE = "extra_alarm_title"
        const val EXTRA_ALARM_SUBTITLE = "extra_alarm_subtitle"
        const val EXTRA_SNOOZE_TASK_TITLE = "extra_snooze_task_title"
        private const val CHANNEL_ALARM_RINGING = "tasksync_alarm_ringing_channel"
        private const val NOTIFICATION_ID_ALARM = 4201
    }
}

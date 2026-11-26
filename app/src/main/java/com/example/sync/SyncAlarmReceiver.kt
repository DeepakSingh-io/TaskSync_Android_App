package com.example.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.notifications.NotificationSettingsStore

class SyncAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val prefs = SyncSchedulePrefs(context)
        val config = prefs.load()
        val notifPrefs = NotificationSettingsStore.load(context)

        when (action) {
            SyncAlarmScheduler.ACTION_TASK_REMINDER_ALARM -> {
                val taskTitle = intent.getStringExtra(SyncAlarmScheduler.EXTRA_TASK_TITLE)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: "Scheduled Task"
                val taskId = intent.getStringExtra(SyncAlarmScheduler.EXTRA_TASK_ID).orEmpty()
                if (taskId.isNotBlank()) {
                    // Mark one-shot task alarm as consumed
                    context.applicationContext
                        .getSharedPreferences("tasksync_task_alarms", Context.MODE_PRIVATE)
                        .edit()
                        .remove(taskId)
                        .apply()
                }
                if (notifPrefs.taskAlarmsEnabled) {
                    val serviceIntent = Intent(context.applicationContext, AlarmRingingService::class.java).apply {
                        this.action = AlarmRingingService.ACTION_START_RINGING
                        putExtra(AlarmRingingService.EXTRA_TONE_URI, config.toneUri)
                        putExtra(AlarmRingingService.EXTRA_ALARM_TITLE, "Task Reminder: $taskTitle")
                        putExtra(
                            AlarmRingingService.EXTRA_ALARM_SUBTITLE,
                            "It's time for your scheduled task. Tap Dismiss or Snooze."
                        )
                        putExtra(AlarmRingingService.EXTRA_SNOOZE_TASK_TITLE, taskTitle)
                    }
                    ContextCompat.startForegroundService(context.applicationContext, serviceIntent)
                }
            }

            SyncAlarmScheduler.ACTION_SCHEDULED_SYNC_ALARM -> {
                val isSnooze = intent.getBooleanExtra(SyncAlarmScheduler.EXTRA_IS_SNOOZE, false)

                // 1. Enqueue background cloud sync via WorkManager
                val workRequest = OneTimeWorkRequestBuilder<SyncWorker>().build()
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    "tasksync_scheduled_sync",
                    ExistingWorkPolicy.REPLACE,
                    workRequest
                )

                // 2. Start Foreground Alarm Ringing Service
                val shouldRing = intent.getBooleanExtra(SyncAlarmScheduler.EXTRA_RING_ALARM, true)
                if (shouldRing && notifPrefs.taskAlarmsEnabled) {
                    val serviceIntent = Intent(context.applicationContext, AlarmRingingService::class.java).apply {
                        this.action = AlarmRingingService.ACTION_START_RINGING
                        putExtra(AlarmRingingService.EXTRA_TONE_URI, config.toneUri)
                        putExtra(AlarmRingingService.EXTRA_ALARM_TITLE, "TaskSync Alarm")
                        putExtra(
                            AlarmRingingService.EXTRA_ALARM_SUBTITLE,
                            "Scheduled alarm ringing. Tap Dismiss or Snooze."
                        )
                    }
                    ContextCompat.startForegroundService(context.applicationContext, serviceIntent)
                }

                // 3. Auto-reschedule if Daily, Weekly, or custom Minutes/Hours/Day repeat is active
                if (!isSnooze && config.enabled) {
                    when (config.repeatMode) {
                        SyncRepeatMode.ONCE -> {
                            prefs.save(config.copy(enabled = false))
                        }
                        SyncRepeatMode.DAILY -> {
                            val nextTrigger = System.currentTimeMillis() + 24L * 60L * 60_000L
                            SyncAlarmScheduler.scheduleSync(context, config.copy(triggerAtMillis = nextTrigger))
                        }
                        SyncRepeatMode.WEEKLY -> {
                            val nextTrigger = System.currentTimeMillis() + 7L * 24L * 60L * 60_000L
                            SyncAlarmScheduler.scheduleSync(context, config.copy(triggerAtMillis = nextTrigger))
                        }
                        SyncRepeatMode.EVERY_N_DAYS -> {
                            val count = config.clampedIntervalValue().toLong()
                            val deltaMs = when (config.repeatIntervalUnit) {
                                SyncRepeatUnit.MINUTES -> count * 60_000L
                                SyncRepeatUnit.HOURS -> count * 60L * 60_000L
                                SyncRepeatUnit.DAYS -> count * 24L * 60L * 60_000L
                            }
                            val nextTrigger = System.currentTimeMillis() + deltaMs
                            SyncAlarmScheduler.scheduleSync(context, config.copy(triggerAtMillis = nextTrigger))
                        }
                    }
                }
            }
        }
    }
}

package com.example.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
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
                val alarmId = intent.getStringExtra(SyncAlarmScheduler.EXTRA_ALARM_ID).orEmpty()
                val alarmItem = if (alarmId.isNotBlank()) prefs.getAlarm(alarmId) else null

                // 1. Start Foreground Alarm Ringing Service
                val shouldRing = intent.getBooleanExtra(SyncAlarmScheduler.EXTRA_RING_ALARM, true)
                val resolvedToneUri = alarmItem?.toneUri ?: config.toneUri
                if (shouldRing && notifPrefs.taskAlarmsEnabled) {
                    val serviceIntent = Intent(context.applicationContext, AlarmRingingService::class.java).apply {
                        this.action = AlarmRingingService.ACTION_START_RINGING
                        putExtra(AlarmRingingService.EXTRA_TONE_URI, resolvedToneUri)
                        putExtra(AlarmRingingService.EXTRA_ALARM_TITLE, "MediaChat Alarm")
                        putExtra(
                            AlarmRingingService.EXTRA_ALARM_SUBTITLE,
                            "Scheduled alarm ringing. Tap Dismiss or Snooze."
                        )
                    }
                    ContextCompat.startForegroundService(context.applicationContext, serviceIntent)
                }

                // 2. Auto-reschedule multi-alarm entry if Daily, Weekly, or Custom repeat is active
                if (!isSnooze && alarmItem != null && alarmItem.enabled) {
                    val now = System.currentTimeMillis()
                    when (alarmItem.repeatMode) {
                        SyncRepeatMode.ONCE -> {
                            prefs.upsertAlarm(alarmItem.copy(enabled = false))
                        }
                        SyncRepeatMode.DAILY -> {
                            var nextTrigger = alarmItem.triggerAtMillis + 24L * 60L * 60_000L
                            while (nextTrigger <= now) {
                                nextTrigger += 24L * 60L * 60_000L
                            }
                            SyncAlarmScheduler.scheduleAlarm(
                                context,
                                alarmItem.copy(triggerAtMillis = nextTrigger)
                            )
                        }
                        SyncRepeatMode.WEEKLY -> {
                            var nextTrigger = alarmItem.triggerAtMillis + 7L * 24L * 60L * 60_000L
                            while (nextTrigger <= now) {
                                nextTrigger += 7L * 24L * 60L * 60_000L
                            }
                            SyncAlarmScheduler.scheduleAlarm(
                                context,
                                alarmItem.copy(triggerAtMillis = nextTrigger)
                            )
                        }
                        SyncRepeatMode.EVERY_N_DAYS -> {
                            val anchor = alarmItem.effectiveAnchorMillis()
                            val nextTrigger = SyncScheduleConfig.computeNextCustomOccurrence(
                                anchorMillis = anchor,
                                count = alarmItem.clampedIntervalValue(),
                                unit = alarmItem.repeatIntervalUnit,
                                nowMillis = now + 1_000L
                            )
                            SyncAlarmScheduler.scheduleAlarm(
                                context,
                                alarmItem.copy(
                                    triggerAtMillis = nextTrigger,
                                    anchorTriggerMillis = anchor
                                )
                            )
                        }
                    }
                } else if (!isSnooze && alarmId.isBlank() && config.enabled) {
                    // Legacy single-alarm fallback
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
                            val anchor = config.effectiveAnchorMillis()
                            val nextTrigger = SyncScheduleConfig.computeNextCustomOccurrence(
                                anchorMillis = anchor,
                                count = config.clampedIntervalValue(),
                                unit = config.repeatIntervalUnit,
                                nowMillis = System.currentTimeMillis() + 1_000L
                            )
                            SyncAlarmScheduler.scheduleSync(
                                context,
                                config.copy(
                                    triggerAtMillis = nextTrigger,
                                    anchorTriggerMillis = anchor
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

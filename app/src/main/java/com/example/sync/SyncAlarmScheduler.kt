package com.example.sync

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

object SyncAlarmScheduler {

    const val ACTION_SCHEDULED_SYNC_ALARM = "com.aistudio.tasksync.ACTION_SCHEDULED_SYNC_ALARM"
    const val ACTION_TASK_REMINDER_ALARM = "com.aistudio.tasksync.ACTION_TASK_REMINDER_ALARM"
    const val EXTRA_RING_ALARM = "extra_ring_alarm"
    const val EXTRA_IS_SNOOZE = "extra_is_snooze"
    const val EXTRA_ALARM_ID = "extra_alarm_id"
    const val EXTRA_TASK_ID = "extra_task_id"
    const val EXTRA_TASK_TITLE = "extra_task_title"

    private const val REQUEST_CODE_MAIN = 4101
    private const val REQUEST_CODE_SNOOZE = 4102
    private const val TASK_ALARM_PREFS = "tasksync_task_alarms"

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return alarmManager.canScheduleExactAlarms()
    }

    /**
     * Schedules an individual alarm with a deterministic PendingIntent requestCode derived from [alarm.id],
     * allowing unlimited concurrent alarms at different times.
     */
    fun scheduleAlarm(context: Context, alarm: ScheduledAlarmItem): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = alarm.triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val pendingIntent = buildAlarmPendingIntent(
            context = context,
            alarmId = alarm.id,
            ringAlarm = alarm.ringAlarm
        )
        val exactUsed = setAlarmCompat(alarmManager, triggerAt, pendingIntent, context)
        SyncSchedulePrefs(context).upsertAlarm(
            alarm.copy(enabled = true, triggerAtMillis = triggerAt)
        )
        return exactUsed
    }

    /** Disables an individual alarm without deleting it from All Alarms. */
    fun disableAlarm(context: Context, alarmId: String): List<ScheduledAlarmItem> {
        if (alarmId.isBlank()) return SyncSchedulePrefs(context).loadAlarms()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildAlarmPendingIntent(context, alarmId, ringAlarm = true))
        val prefs = SyncSchedulePrefs(context)
        val existing = prefs.getAlarm(alarmId)
        return if (existing != null) {
            prefs.upsertAlarm(existing.copy(enabled = false))
        } else {
            prefs.loadAlarms()
        }
    }

    /** Permanently deletes an individual alarm and cancels its pending OS schedule. */
    fun deleteAlarm(context: Context, alarmId: String): List<ScheduledAlarmItem> {
        if (alarmId.isBlank()) return SyncSchedulePrefs(context).loadAlarms()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildAlarmPendingIntent(context, alarmId, ringAlarm = true))
        if (alarmId == "legacy_alarm_1") {
            alarmManager.cancel(buildSyncPendingIntent(context, REQUEST_CODE_MAIN, ringAlarm = false, isSnooze = false))
        }
        return SyncSchedulePrefs(context).removeAlarm(alarmId)
    }

    fun scheduleSync(context: Context, config: SyncScheduleConfig): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = config.triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val pendingIntent = buildSyncPendingIntent(
            context = context,
            requestCode = REQUEST_CODE_MAIN,
            ringAlarm = config.ringAlarm,
            isSnooze = false
        )

        val exactUsed = setAlarmCompat(alarmManager, triggerAt, pendingIntent, context)
        SyncSchedulePrefs(context).save(config.copy(enabled = true, triggerAtMillis = triggerAt))
        return exactUsed
    }

    fun scheduleTaskAlarm(
        context: Context,
        taskId: String,
        taskTitle: String,
        triggerAtMillis: Long
    ): Boolean {
        if (taskId.isBlank() || triggerAtMillis <= System.currentTimeMillis()) return false
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = buildTaskPendingIntent(context, taskId, taskTitle)
        val exactUsed = setAlarmCompat(alarmManager, triggerAtMillis, pendingIntent, context)
        context.applicationContext
            .getSharedPreferences(TASK_ALARM_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(taskId, triggerAtMillis)
            .apply()
        return exactUsed
    }

    fun cancelTaskAlarm(context: Context, taskId: String) {
        if (taskId.isBlank()) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildTaskPendingIntent(context, taskId, ""))
        context.applicationContext
            .getSharedPreferences(TASK_ALARM_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(taskId)
            .apply()
    }

    fun isTaskAlarmArmed(context: Context, taskId: String): Boolean {
        if (taskId.isBlank()) return false
        val trigger = context.applicationContext
            .getSharedPreferences(TASK_ALARM_PREFS, Context.MODE_PRIVATE)
            .getLong(taskId, 0L)
        return trigger > System.currentTimeMillis()
    }

    fun getArmedTaskAlarmIds(context: Context): Set<String> {
        val now = System.currentTimeMillis()
        val all = context.applicationContext
            .getSharedPreferences(TASK_ALARM_PREFS, Context.MODE_PRIVATE)
            .all
        return all.entries
            .filter { (_, v) -> (v as? Long ?: 0L) > now }
            .map { it.key }
            .toSet()
    }

    fun scheduleSnooze(
        context: Context,
        delayMillis: Long = 5 * 60_000L,
        alarmTitle: String? = null
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = System.currentTimeMillis() + delayMillis
        val intent = Intent(context.applicationContext, SyncAlarmReceiver::class.java).apply {
            action = if (alarmTitle.isNullOrBlank()) ACTION_SCHEDULED_SYNC_ALARM else ACTION_TASK_REMINDER_ALARM
            putExtra(EXTRA_RING_ALARM, true)
            putExtra(EXTRA_IS_SNOOZE, true)
            if (!alarmTitle.isNullOrBlank()) {
                putExtra(EXTRA_TASK_TITLE, alarmTitle)
            }
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context.applicationContext,
            REQUEST_CODE_SNOOZE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        setAlarmCompat(alarmManager, triggerAt, pendingIntent, context)
    }

    fun cancelScheduledSync(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildSyncPendingIntent(context, REQUEST_CODE_MAIN, ringAlarm = false, isSnooze = false))
        alarmManager.cancel(buildSyncPendingIntent(context, REQUEST_CODE_SNOOZE, ringAlarm = true, isSnooze = true))
        val prefs = SyncSchedulePrefs(context)
        prefs.save(prefs.load().copy(enabled = false))
    }

    private fun setAlarmCompat(
        alarmManager: AlarmManager,
        triggerAt: Long,
        pendingIntent: PendingIntent,
        context: Context
    ): Boolean {
        return if (canScheduleExactAlarms(context)) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            true
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            false
        }
    }

    private fun buildAlarmPendingIntent(
        context: Context,
        alarmId: String,
        ringAlarm: Boolean
    ): PendingIntent {
        val requestCode = 50_000 + (alarmId.hashCode() and 0x0FFF_FFFF) % 400_000
        val intent = Intent(context.applicationContext, SyncAlarmReceiver::class.java).apply {
            action = ACTION_SCHEDULED_SYNC_ALARM
            putExtra(EXTRA_ALARM_ID, alarmId)
            putExtra(EXTRA_RING_ALARM, ringAlarm)
            putExtra(EXTRA_IS_SNOOZE, false)
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildSyncPendingIntent(
        context: Context,
        requestCode: Int,
        ringAlarm: Boolean,
        isSnooze: Boolean
    ): PendingIntent {
        val intent = Intent(context.applicationContext, SyncAlarmReceiver::class.java).apply {
            action = ACTION_SCHEDULED_SYNC_ALARM
            putExtra(EXTRA_RING_ALARM, ringAlarm)
            putExtra(EXTRA_IS_SNOOZE, isSnooze)
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildTaskPendingIntent(
        context: Context,
        taskId: String,
        taskTitle: String
    ): PendingIntent {
        val requestCode = 10_000 + (taskId.hashCode() and 0x0FFF_FFFF) % 800_000
        val intent = Intent(context.applicationContext, SyncAlarmReceiver::class.java).apply {
            action = ACTION_TASK_REMINDER_ALARM
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_TASK_TITLE, taskTitle)
            putExtra(EXTRA_RING_ALARM, true)
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

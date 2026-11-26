package com.example.notifications

import android.content.Context

data class NotificationPreferences(
    val chatMessageAlerts: Boolean = true,
    val incomingCallAlerts: Boolean = true,
    val taskAlarmsEnabled: Boolean = true,
    val showMessagePreview: Boolean = true,
    val soundAndVibration: Boolean = true
) {
    val activeCategoryCount: Int
        get() = listOf(chatMessageAlerts, incomingCallAlerts, taskAlarmsEnabled).count { it }
}

/**
 * Persists user-configured notification preferences locally in SharedPreferences
 * and is consulted by [SocialNotificationHelper] and [com.example.sync.SyncAlarmReceiver].
 */
object NotificationSettingsStore {
    private const val PREFS_NAME = "task_sync_notification_settings"
    private const val KEY_CHAT_ALERTS = "notif_chat_alerts"
    private const val KEY_CALL_ALERTS = "notif_call_alerts"
    private const val KEY_TASK_ALARMS = "notif_task_alarms"
    private const val KEY_SHOW_PREVIEW = "notif_show_preview"
    private const val KEY_SOUND_VIBRATION = "notif_sound_vibration"
    private const val KEY_LAST_UPDATE_CHECK = "app_last_update_check_millis"

    fun load(context: Context): NotificationPreferences {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return NotificationPreferences(
            chatMessageAlerts = prefs.getBoolean(KEY_CHAT_ALERTS, true),
            incomingCallAlerts = prefs.getBoolean(KEY_CALL_ALERTS, true),
            taskAlarmsEnabled = prefs.getBoolean(KEY_TASK_ALARMS, true),
            showMessagePreview = prefs.getBoolean(KEY_SHOW_PREVIEW, true),
            soundAndVibration = prefs.getBoolean(KEY_SOUND_VIBRATION, true)
        )
    }

    fun save(context: Context, settings: NotificationPreferences) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_CHAT_ALERTS, settings.chatMessageAlerts)
            .putBoolean(KEY_CALL_ALERTS, settings.incomingCallAlerts)
            .putBoolean(KEY_TASK_ALARMS, settings.taskAlarmsEnabled)
            .putBoolean(KEY_SHOW_PREVIEW, settings.showMessagePreview)
            .putBoolean(KEY_SOUND_VIBRATION, settings.soundAndVibration)
            .apply()
    }

    fun loadLastUpdateCheckMillis(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_LAST_UPDATE_CHECK, 0L)
    }

    fun saveLastUpdateCheckMillis(context: Context, timestampMillis: Long) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_LAST_UPDATE_CHECK, timestampMillis).apply()
    }
}

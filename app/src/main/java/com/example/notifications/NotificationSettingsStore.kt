package com.example.notifications

import android.content.Context
import org.json.JSONObject

data class NotificationPreferences(
    val chatMessageAlerts: Boolean = true,
    val incomingCallAlerts: Boolean = true,
    val taskAlarmsEnabled: Boolean = true,
    val assignedAlarmedTaskAlerts: Boolean = true,
    val assignedTaskAlerts: Boolean = true,
    val showMessagePreview: Boolean = true,
    val soundEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val customSoundUri: String? = null,
    val customSoundTitle: String = "Default System Tone",
    val mutedChatUids: Set<String> = emptySet()
) {
    /** Preserves compatibility with callers checking combined sound & vibration flag. */
    val soundAndVibration: Boolean
        get() = soundEnabled || vibrationEnabled

    val activeCategoryCount: Int
        get() = listOf(
            chatMessageAlerts,
            taskAlarmsEnabled,
            assignedAlarmedTaskAlerts,
            assignedTaskAlerts
        ).count { it }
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
    private const val KEY_ASSIGNED_ALARMED_TASKS = "notif_assigned_alarmed_tasks"
    private const val KEY_ASSIGNED_TASKS = "notif_assigned_tasks"
    private const val KEY_SHOW_PREVIEW = "notif_show_preview"
    private const val KEY_SOUND_VIBRATION = "notif_sound_vibration"
    private const val KEY_SOUND_ENABLED = "notif_sound_enabled"
    private const val KEY_VIBRATION_ENABLED = "notif_vibration_enabled"
    private const val KEY_CUSTOM_SOUND_URI = "notif_custom_sound_uri"
    private const val KEY_CUSTOM_SOUND_TITLE = "notif_custom_sound_title"
    private const val KEY_MUTED_CHAT_UIDS = "notif_muted_chat_uids"
    private const val KEY_LAST_UPDATE_CHECK = "app_last_update_check_millis"
    private const val KEY_LAST_NOTIFIED_CHATS_PREFIX = "notif_last_chat_ts_"
    private const val KEY_NOTIFIED_SHARED_IDS_PREFIX = "notif_shared_ids_"

    fun load(context: Context): NotificationPreferences {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val legacySoundVib = prefs.getBoolean(KEY_SOUND_VIBRATION, true)
        return NotificationPreferences(
            chatMessageAlerts = prefs.getBoolean(KEY_CHAT_ALERTS, true),
            incomingCallAlerts = prefs.getBoolean(KEY_CALL_ALERTS, true),
            taskAlarmsEnabled = prefs.getBoolean(KEY_TASK_ALARMS, true),
            assignedAlarmedTaskAlerts = prefs.getBoolean(KEY_ASSIGNED_ALARMED_TASKS, true),
            assignedTaskAlerts = prefs.getBoolean(KEY_ASSIGNED_TASKS, true),
            showMessagePreview = prefs.getBoolean(KEY_SHOW_PREVIEW, true),
            soundEnabled = if (prefs.contains(KEY_SOUND_ENABLED)) {
                prefs.getBoolean(KEY_SOUND_ENABLED, legacySoundVib)
            } else legacySoundVib,
            vibrationEnabled = if (prefs.contains(KEY_VIBRATION_ENABLED)) {
                prefs.getBoolean(KEY_VIBRATION_ENABLED, legacySoundVib)
            } else legacySoundVib,
            customSoundUri = prefs.getString(KEY_CUSTOM_SOUND_URI, null)?.takeIf { it.isNotBlank() },
            customSoundTitle = prefs.getString(KEY_CUSTOM_SOUND_TITLE, null)?.takeIf { it.isNotBlank() }
                ?: "Default System Tone",
            mutedChatUids = prefs.getStringSet(KEY_MUTED_CHAT_UIDS, emptySet())?.toSet() ?: emptySet()
        )
    }

    fun save(context: Context, settings: NotificationPreferences) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_CHAT_ALERTS, settings.chatMessageAlerts)
            .putBoolean(KEY_CALL_ALERTS, settings.incomingCallAlerts)
            .putBoolean(KEY_TASK_ALARMS, settings.taskAlarmsEnabled)
            .putBoolean(KEY_ASSIGNED_ALARMED_TASKS, settings.assignedAlarmedTaskAlerts)
            .putBoolean(KEY_ASSIGNED_TASKS, settings.assignedTaskAlerts)
            .putBoolean(KEY_SHOW_PREVIEW, settings.showMessagePreview)
            .putBoolean(KEY_SOUND_VIBRATION, settings.soundEnabled || settings.vibrationEnabled)
            .putBoolean(KEY_SOUND_ENABLED, settings.soundEnabled)
            .putBoolean(KEY_VIBRATION_ENABLED, settings.vibrationEnabled)
            .putString(KEY_CUSTOM_SOUND_URI, settings.customSoundUri)
            .putString(KEY_CUSTOM_SOUND_TITLE, settings.customSoundTitle)
            .putStringSet(KEY_MUTED_CHAT_UIDS, settings.mutedChatUids.toSet())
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

    fun loadLastNotifiedChatTimestamps(context: Context, userId: String): MutableMap<String, Long> {
        if (userId.isBlank()) return mutableMapOf()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("$KEY_LAST_NOTIFIED_CHATS_PREFIX$userId", null) ?: return mutableMapOf()
        val result = mutableMapOf<String, Long>()
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val chatId = keys.next()
                val ts = obj.optLong(chatId, 0L)
                if (chatId.isNotBlank() && ts > 0L) {
                    result[chatId] = ts
                }
            }
        }
        return result
    }

    fun saveLastNotifiedChatTimestamps(context: Context, userId: String, map: Map<String, Long>) {
        if (userId.isBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val merged = loadLastNotifiedChatTimestamps(context, userId)
        map.forEach { (chatId, ts) ->
            if (chatId.isNotBlank() && ts > 0L) {
                val existing = merged[chatId] ?: 0L
                if (ts > existing) {
                    merged[chatId] = ts
                }
            }
        }
        val obj = JSONObject()
        merged.forEach { (chatId, ts) -> obj.put(chatId, ts) }
        prefs.edit().putString("$KEY_LAST_NOTIFIED_CHATS_PREFIX$userId", obj.toString()).apply()
    }

    fun markChatNotifiedUpTo(context: Context, userId: String, chatId: String, timestampMillis: Long) {
        if (userId.isBlank() || chatId.isBlank() || timestampMillis <= 0L) return
        saveLastNotifiedChatTimestamps(context, userId, mapOf(chatId to timestampMillis))
    }

    fun loadNotifiedSharedItemIds(context: Context, userId: String): MutableSet<String> {
        if (userId.isBlank()) return mutableSetOf()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet("$KEY_NOTIFIED_SHARED_IDS_PREFIX$userId", emptySet())
            ?.toMutableSet()
            ?: mutableSetOf()
    }

    fun saveNotifiedSharedItemIds(context: Context, userId: String, ids: Set<String>) {
        if (userId.isBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val bounded = if (ids.size > 300) ids.toList().takeLast(300).toSet() else ids.toSet()
        prefs.edit().putStringSet("$KEY_NOTIFIED_SHARED_IDS_PREFIX$userId", bounded).apply()
    }
}

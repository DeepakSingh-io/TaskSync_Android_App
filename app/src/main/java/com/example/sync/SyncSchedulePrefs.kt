package com.example.sync

import android.content.Context

enum class SyncRepeatMode(val label: String) {
    ONCE("Once"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    EVERY_N_DAYS("Custom");

    companion object {
        fun fromRaw(raw: String?): SyncRepeatMode =
            entries.firstOrNull { it.name == raw } ?: ONCE
    }
}

enum class SyncRepeatUnit(val label: String, val singular: String, val plural: String, val shortSuffix: String, val maxCount: Int) {
    MINUTES("Minutes", "min", "mins", "m", 999),
    HOURS("Hours", "hour", "hours", "h", 168),
    DAYS("Day", "day", "days", "d", 365);

    companion object {
        fun fromRaw(raw: String?): SyncRepeatUnit =
            entries.firstOrNull { it.name == raw } ?: DAYS
    }
}

data class SyncScheduleConfig(
    val enabled: Boolean = false,
    val triggerAtMillis: Long = 0L,
    val repeatMode: SyncRepeatMode = SyncRepeatMode.ONCE,
    val repeatIntervalDays: Int = DEFAULT_INTERVAL_VALUE,
    val repeatIntervalUnit: SyncRepeatUnit = SyncRepeatUnit.DAYS,
    val ringAlarm: Boolean = true,
    val toneUri: String? = null,
    val toneTitle: String = DEFAULT_TONE_TITLE,
    val lastScheduledRunMillis: Long? = null,
    val lastScheduledStatus: String? = null
) {
    fun clampedIntervalValue(): Int = repeatIntervalDays.coerceIn(1, repeatIntervalUnit.maxCount)

    fun repeatShortChipLabel(): String = "Every ${clampedIntervalValue()}${repeatIntervalUnit.shortSuffix}"

    fun repeatDisplayLabel(): String = when (repeatMode) {
        SyncRepeatMode.ONCE -> "Once"
        SyncRepeatMode.DAILY -> "Daily"
        SyncRepeatMode.WEEKLY -> "Weekly"
        SyncRepeatMode.EVERY_N_DAYS -> {
            val count = clampedIntervalValue()
            val unitWord = if (count == 1) repeatIntervalUnit.singular else repeatIntervalUnit.plural
            "Every $count $unitWord"
        }
    }

    companion object {
        const val DEFAULT_INTERVAL_DAYS = 2
        const val DEFAULT_INTERVAL_VALUE = 2
        const val DEFAULT_TONE_TITLE = "Default Audio"
    }
}

class SyncSchedulePrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "tasksync_schedule_prefs",
        Context.MODE_PRIVATE
    )

    fun load(): SyncScheduleConfig {
        val unit = SyncRepeatUnit.fromRaw(prefs.getString(KEY_REPEAT_INTERVAL_UNIT, SyncRepeatUnit.DAYS.name))
        val rawToneUri = prefs.getString(KEY_TONE_URI, null)?.takeIf { it.isNotBlank() }
        val storedTitle = prefs.getString(KEY_TONE_TITLE, null)
        val resolvedTitle = when {
            rawToneUri == null -> SyncScheduleConfig.DEFAULT_TONE_TITLE
            !storedTitle.isNullOrBlank() -> storedTitle
            else -> "System Tone"
        }
        return SyncScheduleConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            triggerAtMillis = prefs.getLong(KEY_TRIGGER_AT, 0L),
            repeatMode = SyncRepeatMode.fromRaw(prefs.getString(KEY_REPEAT, SyncRepeatMode.ONCE.name)),
            repeatIntervalDays = prefs.getInt(KEY_REPEAT_INTERVAL_DAYS, SyncScheduleConfig.DEFAULT_INTERVAL_VALUE)
                .coerceIn(1, unit.maxCount),
            repeatIntervalUnit = unit,
            ringAlarm = true,
            toneUri = rawToneUri,
            toneTitle = resolvedTitle,
            lastScheduledRunMillis = prefs.getLong(KEY_LAST_RUN, 0L).takeIf { it > 0L },
            lastScheduledStatus = prefs.getString(KEY_LAST_STATUS, null)
        )
    }

    fun save(config: SyncScheduleConfig) {
        val clamped = config.clampedIntervalValue()
        prefs.edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putLong(KEY_TRIGGER_AT, config.triggerAtMillis)
            .putString(KEY_REPEAT, config.repeatMode.name)
            .putInt(KEY_REPEAT_INTERVAL_DAYS, clamped)
            .putString(KEY_REPEAT_INTERVAL_UNIT, config.repeatIntervalUnit.name)
            .putBoolean(KEY_RING_ALARM, true)
            .putString(KEY_TONE_URI, config.toneUri)
            .putString(KEY_TONE_TITLE, config.toneTitle)
            .apply()
    }

    fun recordRunResult(status: String) {
        prefs.edit()
            .putLong(KEY_LAST_RUN, System.currentTimeMillis())
            .putString(KEY_LAST_STATUS, status)
            .apply()
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_TRIGGER_AT = "trigger_at"
        const val KEY_REPEAT = "repeat_mode"
        const val KEY_REPEAT_INTERVAL_DAYS = "repeat_interval_days"
        const val KEY_REPEAT_INTERVAL_UNIT = "repeat_interval_unit"
        const val KEY_RING_ALARM = "ring_alarm"
        const val KEY_TONE_URI = "tone_uri"
        const val KEY_TONE_TITLE = "tone_title"
        const val KEY_LAST_RUN = "last_run"
        const val KEY_LAST_STATUS = "last_status"
    }
}


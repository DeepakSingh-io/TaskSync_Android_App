package com.example.sync

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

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

enum class SyncRepeatUnit(
    val label: String,
    val singular: String,
    val plural: String,
    val shortSuffix: String,
    val maxCount: Int
) {
    MINUTES("Minutes", "min", "mins", "m", 999),
    HOURS("Hours", "hour", "hours", "h", 168),
    DAYS("Day", "day", "days", "d", 365);

    companion object {
        fun fromRaw(raw: String?): SyncRepeatUnit =
            entries.firstOrNull { it.name == raw } ?: DAYS
    }
}

data class ScheduledAlarmItem(
    val id: String = UUID.randomUUID().toString(),
    val enabled: Boolean = true,
    val triggerAtMillis: Long = 0L,
    val anchorTriggerMillis: Long = 0L,
    val repeatMode: SyncRepeatMode = SyncRepeatMode.ONCE,
    val repeatIntervalDays: Int = SyncScheduleConfig.DEFAULT_INTERVAL_VALUE,
    val repeatIntervalUnit: SyncRepeatUnit = SyncRepeatUnit.DAYS,
    val ringAlarm: Boolean = true,
    val toneUri: String? = null,
    val toneTitle: String = SyncScheduleConfig.DEFAULT_TONE_TITLE,
    val dateOnlyCustom: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    fun clampedIntervalValue(): Int = repeatIntervalDays.coerceIn(1, repeatIntervalUnit.maxCount)

    fun effectiveAnchorMillis(): Long =
        if (anchorTriggerMillis > 0L) anchorTriggerMillis else triggerAtMillis

    fun repeatDisplayLabel(): String = when (repeatMode) {
        SyncRepeatMode.ONCE -> "Once"
        SyncRepeatMode.DAILY -> "Daily"
        SyncRepeatMode.WEEKLY -> "Weekly"
        SyncRepeatMode.EVERY_N_DAYS -> {
            val count = clampedIntervalValue()
            val unitWord = if (count == 1) repeatIntervalUnit.singular else repeatIntervalUnit.plural
            "Custom • Every $count $unitWord"
        }
    }
}

data class SyncScheduleConfig(
    val enabled: Boolean = false,
    val triggerAtMillis: Long = 0L,
    val anchorTriggerMillis: Long = 0L,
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

    fun effectiveAnchorMillis(): Long =
        if (anchorTriggerMillis > 0L) anchorTriggerMillis else triggerAtMillis

    fun repeatShortChipLabel(): String = SyncRepeatMode.EVERY_N_DAYS.label

    fun repeatDisplayLabel(): String = when (repeatMode) {
        SyncRepeatMode.ONCE -> "Once"
        SyncRepeatMode.DAILY -> "Daily"
        SyncRepeatMode.WEEKLY -> "Weekly"
        SyncRepeatMode.EVERY_N_DAYS -> {
            val count = clampedIntervalValue()
            val unitWord = if (count == 1) repeatIntervalUnit.singular else repeatIntervalUnit.plural
            "Custom • Every $count $unitWord"
        }
    }

    companion object {
        const val DEFAULT_INTERVAL_DAYS = 1
        const val DEFAULT_INTERVAL_VALUE = 1
        const val DEFAULT_TONE_TITLE = "Default Audio"

        /**
         * Computes the next future occurrence strictly anchored to [anchorMillis] + k * (count unit).
         * Supports [anchorMillis] in the past so Custom repeat rings every selected period from
         * the selected start date/time with zero drift.
         */
        fun computeNextCustomOccurrence(
            anchorMillis: Long,
            count: Int,
            unit: SyncRepeatUnit,
            nowMillis: Long = System.currentTimeMillis()
        ): Long {
            val safeCount = count.coerceIn(1, unit.maxCount)
            if (anchorMillis > nowMillis) return anchorMillis

            return when (unit) {
                SyncRepeatUnit.MINUTES -> {
                    val periodMs = safeCount.toLong() * 60_000L
                    val steps = ((nowMillis - anchorMillis) / periodMs) + 1L
                    anchorMillis + steps * periodMs
                }

                SyncRepeatUnit.HOURS -> {
                    val periodMs = safeCount.toLong() * 60L * 60_000L
                    val steps = ((nowMillis - anchorMillis) / periodMs) + 1L
                    anchorMillis + steps * periodMs
                }

                SyncRepeatUnit.DAYS -> {
                    val approxDayMs = 24L * 60L * 60_000L
                    val approxStepDays = (((nowMillis - anchorMillis) / (safeCount.toLong() * approxDayMs))
                        .toInt() - 1)
                        .coerceAtLeast(0)
                    val cal = Calendar.getInstance().apply {
                        timeInMillis = anchorMillis
                        if (approxStepDays > 0) {
                            add(Calendar.DAY_OF_YEAR, approxStepDays * safeCount)
                        }
                    }
                    while (cal.timeInMillis <= nowMillis) {
                        cal.add(Calendar.DAY_OF_YEAR, safeCount)
                    }
                    cal.timeInMillis
                }
            }
        }

        /**
         * Returns an existing alarm that conflicts with the candidate timing, or null if unique.
         * Users may create multiple alarms, but never two alarms on the same timing.
         */
        fun findConflictingAlarm(
            existingAlarms: List<ScheduledAlarmItem>,
            candidateTriggerMillis: Long,
            candidateRepeatMode: SyncRepeatMode,
            candidateIntervalValue: Int,
            candidateUnit: SyncRepeatUnit,
            excludeId: String? = null
        ): ScheduledAlarmItem? {
            val candMinuteEpoch = candidateTriggerMillis / 60_000L
            val candCal = Calendar.getInstance().apply { timeInMillis = candidateTriggerMillis }
            val candHour = candCal.get(Calendar.HOUR_OF_DAY)
            val candMin = candCal.get(Calendar.MINUTE)
            val candDow = candCal.get(Calendar.DAY_OF_WEEK)

            return existingAlarms.firstOrNull { existing ->
                if (excludeId != null && existing.id == excludeId) return@firstOrNull false
                if (existing.triggerAtMillis <= 0L) return@firstOrNull false

                val exMinuteEpoch = existing.triggerAtMillis / 60_000L
                if (exMinuteEpoch == candMinuteEpoch) return@firstOrNull true

                val exCal = Calendar.getInstance().apply { timeInMillis = existing.triggerAtMillis }
                val sameClockTime = exCal.get(Calendar.HOUR_OF_DAY) == candHour &&
                    exCal.get(Calendar.MINUTE) == candMin
                if (!sameClockTime) return@firstOrNull false

                when {
                    existing.repeatMode == SyncRepeatMode.DAILY ||
                        candidateRepeatMode == SyncRepeatMode.DAILY -> true
                    existing.repeatMode == SyncRepeatMode.WEEKLY &&
                        candidateRepeatMode == SyncRepeatMode.WEEKLY &&
                        exCal.get(Calendar.DAY_OF_WEEK) == candDow -> true
                    existing.repeatMode == SyncRepeatMode.EVERY_N_DAYS &&
                        candidateRepeatMode == SyncRepeatMode.EVERY_N_DAYS &&
                        existing.repeatIntervalUnit == candidateUnit &&
                        existing.clampedIntervalValue() == candidateIntervalValue -> {
                        if (candidateUnit == SyncRepeatUnit.DAYS) {
                            val dayDiff = kotlin.math.abs(
                                (exMinuteEpoch / (60L * 24L)) - (candMinuteEpoch / (60L * 24L))
                            )
                            dayDiff % candidateIntervalValue.coerceAtLeast(1).toLong() == 0L
                        } else {
                            true
                        }
                    }
                    else -> false
                }
            }
        }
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
        val triggerAt = prefs.getLong(KEY_TRIGGER_AT, 0L)
        val anchorAt = prefs.getLong(KEY_ANCHOR_TRIGGER_AT, 0L).takeIf { it > 0L } ?: triggerAt
        return SyncScheduleConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            triggerAtMillis = triggerAt,
            anchorTriggerMillis = anchorAt,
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
        val anchorToSave = if (config.anchorTriggerMillis > 0L) {
            config.anchorTriggerMillis
        } else {
            config.triggerAtMillis
        }
        prefs.edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putLong(KEY_TRIGGER_AT, config.triggerAtMillis)
            .putLong(KEY_ANCHOR_TRIGGER_AT, anchorToSave)
            .putString(KEY_REPEAT, config.repeatMode.name)
            .putInt(KEY_REPEAT_INTERVAL_DAYS, clamped)
            .putString(KEY_REPEAT_INTERVAL_UNIT, config.repeatIntervalUnit.name)
            .putBoolean(KEY_RING_ALARM, true)
            .putString(KEY_TONE_URI, config.toneUri)
            .putString(KEY_TONE_TITLE, config.toneTitle)
            .apply()
    }

    fun loadAlarms(): List<ScheduledAlarmItem> {
        val raw = prefs.getString(KEY_ALARMS_JSON, null)
        if (raw == null) {
            // One-time migration from legacy single-alarm slot if active
            val legacy = load()
            if (legacy.enabled && legacy.triggerAtMillis > 0L) {
                val migrated = ScheduledAlarmItem(
                    id = "legacy_alarm_1",
                    enabled = true,
                    triggerAtMillis = legacy.triggerAtMillis,
                    anchorTriggerMillis = legacy.effectiveAnchorMillis(),
                    repeatMode = legacy.repeatMode,
                    repeatIntervalDays = legacy.clampedIntervalValue(),
                    repeatIntervalUnit = legacy.repeatIntervalUnit,
                    ringAlarm = true,
                    toneUri = legacy.toneUri,
                    toneTitle = legacy.toneTitle,
                    dateOnlyCustom = legacy.repeatMode == SyncRepeatMode.EVERY_N_DAYS &&
                        legacy.repeatIntervalUnit == SyncRepeatUnit.DAYS,
                    createdAtMillis = System.currentTimeMillis()
                )
                saveAlarms(listOf(migrated))
                return listOf(migrated)
            }
            return emptyList()
        }
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isEmpty()) continue
                    val unit = SyncRepeatUnit.fromRaw(obj.optString("repeatIntervalUnit", SyncRepeatUnit.DAYS.name))
                    val rawTone = obj.optString("toneUri", "").takeIf { it.isNotBlank() }
                    val toneTitle = obj.optString("toneTitle", "")
                        .takeIf { it.isNotBlank() }
                        ?: if (rawTone == null) SyncScheduleConfig.DEFAULT_TONE_TITLE else "System Tone"
                    val trigger = obj.optLong("triggerAtMillis", 0L)
                    val anchor = obj.optLong("anchorTriggerMillis", 0L).takeIf { it > 0L } ?: trigger
                    add(
                        ScheduledAlarmItem(
                            id = id,
                            enabled = obj.optBoolean("enabled", true),
                            triggerAtMillis = trigger,
                            anchorTriggerMillis = anchor,
                            repeatMode = SyncRepeatMode.fromRaw(obj.optString("repeatMode", SyncRepeatMode.ONCE.name)),
                            repeatIntervalDays = obj.optInt("repeatIntervalDays", 1).coerceIn(1, unit.maxCount),
                            repeatIntervalUnit = unit,
                            ringAlarm = obj.optBoolean("ringAlarm", true),
                            toneUri = rawTone,
                            toneTitle = toneTitle,
                            dateOnlyCustom = obj.optBoolean("dateOnlyCustom", false),
                            createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis())
                        )
                    )
                }
            }.sortedWith(compareByDescending<ScheduledAlarmItem> { it.enabled }.thenBy { it.triggerAtMillis })
        }.getOrDefault(emptyList())
    }

    fun saveAlarms(alarms: List<ScheduledAlarmItem>) {
        val arr = JSONArray()
        alarms.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("enabled", item.enabled)
                    put("triggerAtMillis", item.triggerAtMillis)
                    put("anchorTriggerMillis", item.effectiveAnchorMillis())
                    put("repeatMode", item.repeatMode.name)
                    put("repeatIntervalDays", item.clampedIntervalValue())
                    put("repeatIntervalUnit", item.repeatIntervalUnit.name)
                    put("ringAlarm", item.ringAlarm)
                    put("toneUri", item.toneUri ?: "")
                    put("toneTitle", item.toneTitle)
                    put("dateOnlyCustom", item.dateOnlyCustom)
                    put("createdAtMillis", item.createdAtMillis)
                }
            )
        }
        prefs.edit().putString(KEY_ALARMS_JSON, arr.toString()).apply()
    }

    fun getAlarm(alarmId: String): ScheduledAlarmItem? =
        loadAlarms().firstOrNull { it.id == alarmId }

    fun upsertAlarm(alarm: ScheduledAlarmItem): List<ScheduledAlarmItem> {
        val existing = loadAlarms().filterNot { it.id == alarm.id }
        val updated = (existing + alarm).sortedWith(
            compareByDescending<ScheduledAlarmItem> { it.enabled }.thenBy { it.triggerAtMillis }
        )
        saveAlarms(updated)
        return updated
    }

    fun removeAlarm(alarmId: String): List<ScheduledAlarmItem> {
        val updated = loadAlarms().filterNot { it.id == alarmId }
        saveAlarms(updated)
        return updated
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
        const val KEY_ANCHOR_TRIGGER_AT = "anchor_trigger_at"
        const val KEY_REPEAT = "repeat_mode"
        const val KEY_REPEAT_INTERVAL_DAYS = "repeat_interval_days"
        const val KEY_REPEAT_INTERVAL_UNIT = "repeat_interval_unit"
        const val KEY_RING_ALARM = "ring_alarm"
        const val KEY_TONE_URI = "tone_uri"
        const val KEY_TONE_TITLE = "tone_title"
        const val KEY_LAST_RUN = "last_run"
        const val KEY_LAST_STATUS = "last_status"
        const val KEY_ALARMS_JSON = "scheduled_alarms_json_v1"
    }
}

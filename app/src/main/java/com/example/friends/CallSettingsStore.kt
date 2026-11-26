package com.example.friends

import android.content.Context

/**
 * User-configurable video call resolution preset.
 * Defaults to [LOW] so cloud-relayed and mobile video calls stay fast and reliable.
 */
enum class CallVideoResolution(
    val label: String,
    val shortLabel: String,
    val subtitle: String,
    val captureWidth: Int,
    val captureHeight: Int,
    val captureFps: Int,
    val maxBitrateBps: Int,
    val minBitrateBps: Int,
    val cloudMaxDim: Int,
    val cloudJpegQuality: Int,
    val cloudIntervalMs: Long
) {
    LOW(
        label = "Low",
        shortLabel = "Low",
        subtitle = "320×240 • 15 fps • Default for Cloud Video & low data",
        captureWidth = 320,
        captureHeight = 240,
        captureFps = 15,
        maxBitrateBps = 250_000,
        minBitrateBps = 80_000,
        cloudMaxDim = 160,
        cloudJpegQuality = 42,
        cloudIntervalMs = 420L
    ),
    MEDIUM(
        label = "Medium",
        shortLabel = "Medium",
        subtitle = "640×480 • 20 fps • Balanced clarity & speed",
        captureWidth = 640,
        captureHeight = 480,
        captureFps = 20,
        maxBitrateBps = 650_000,
        minBitrateBps = 150_000,
        cloudMaxDim = 240,
        cloudJpegQuality = 52,
        cloudIntervalMs = 520L
    ),
    HIGH(
        label = "High",
        shortLabel = "High",
        subtitle = "1280×720 • 24 fps • Sharpest HD video on fast Wi-Fi",
        captureWidth = 1280,
        captureHeight = 720,
        captureFps = 24,
        maxBitrateBps = 1_500_000,
        minBitrateBps = 300_000,
        cloudMaxDim = 320,
        cloudJpegQuality = 60,
        cloudIntervalMs = 650L
    );

    companion object {
        fun fromRaw(raw: String?): CallVideoResolution =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: LOW
    }
}

object CallSettingsStore {
    private const val PREFS_NAME = "task_sync_call_settings"
    private const val KEY_VIDEO_RESOLUTION = "call_video_resolution"

    fun loadVideoResolution(context: Context): CallVideoResolution {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return CallVideoResolution.fromRaw(prefs.getString(KEY_VIDEO_RESOLUTION, CallVideoResolution.LOW.name))
    }

    fun saveVideoResolution(context: Context, resolution: CallVideoResolution) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_VIDEO_RESOLUTION, resolution.name).apply()
    }
}

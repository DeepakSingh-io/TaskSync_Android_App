package com.example.friends

import android.content.Context

/**
 * User-configurable video call resolution preset.
 * Tuned for smooth, low-latency hardware-accelerated WebRTC streaming across Wi-Fi and cellular.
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
    val preferSmoothFramerate: Boolean
) {
    LOW(
        label = "Data Saver",
        shortLabel = "Data Saver",
        subtitle = "480×360 • 24 fps • Smooth video using lower mobile data",
        captureWidth = 480,
        captureHeight = 360,
        captureFps = 24,
        maxBitrateBps = 450_000,
        minBitrateBps = 80_000,
        preferSmoothFramerate = true
    ),
    MEDIUM(
        label = "Standard",
        shortLabel = "Standard",
        subtitle = "640×480 • 24 fps • Smooth balanced clarity & battery",
        captureWidth = 640,
        captureHeight = 480,
        captureFps = 24,
        maxBitrateBps = 800_000,
        minBitrateBps = 120_000,
        preferSmoothFramerate = true
    ),
    HIGH(
        label = "High Quality",
        shortLabel = "High Quality",
        subtitle = "1280×720 • 30 fps • Fluid HD video on fast Wi-Fi",
        captureWidth = 1280,
        captureHeight = 720,
        captureFps = 30,
        maxBitrateBps = 2_000_000,
        minBitrateBps = 300_000,
        preferSmoothFramerate = false
    ),
    AUTO(
        label = "Auto",
        shortLabel = "Auto",
        subtitle = "Adaptive 24 fps • Prioritizes smooth motion across networks",
        captureWidth = 640,
        captureHeight = 480,
        captureFps = 24,
        maxBitrateBps = 950_000,
        minBitrateBps = 100_000,
        preferSmoothFramerate = true
    );

    companion object {
        fun fromRaw(raw: String?): CallVideoResolution =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MEDIUM
    }
}

enum class MediaShareQuality(val label: String, val subtitle: String, val jpegQuality: Int) {
    DATA_SAVER("Data Saver", "Fast uploads, smallest file size", 62),
    STANDARD("Standard", "Balanced clarity & speed (Recommended)", 80),
    HIGH("High Quality", "Sharpest photos and media details", 92);

    companion object {
        fun fromRaw(raw: String?): MediaShareQuality =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: STANDARD
    }
}

data class CommunicationPreferences(
    val noiseCancellationDefault: Boolean = true,
    val startAudioOnSpeaker: Boolean = true,
    val startVideoWithCameraEnabled: Boolean = true,
    val allowIncomingCalls: Boolean = true,
    val vibrateOnIncomingCall: Boolean = true
)

object CallSettingsStore {
    private const val PREFS_NAME = "task_sync_call_settings"
    private const val KEY_VIDEO_RESOLUTION = "call_video_resolution"
    private const val KEY_NOISE_CANCEL = "call_noise_cancel_default"
    private const val KEY_START_SPEAKER = "call_start_audio_speaker"
    private const val KEY_START_VIDEO_CAMERA = "call_start_video_camera"
    private const val KEY_ALLOW_INCOMING = "call_allow_incoming"
    private const val KEY_VIBRATE_INCOMING = "call_vibrate_incoming"

    // Legacy keys removed from UI and purged on save
    private const val LEGACY_KEY_SILENCE_UNKNOWN = "call_silence_unknown"
    private const val LEGACY_KEY_MEDIA_SHARE_QUALITY = "media_share_quality"
    private const val LEGACY_KEY_AUTO_COMPRESS_VID = "media_auto_compress_video"
    private const val LEGACY_KEY_PRESERVE_NAMES = "media_preserve_filenames"

    fun loadVideoResolution(context: Context): CallVideoResolution {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return CallVideoResolution.fromRaw(prefs.getString(KEY_VIDEO_RESOLUTION, CallVideoResolution.MEDIUM.name))
    }

    fun saveVideoResolution(context: Context, resolution: CallVideoResolution) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_VIDEO_RESOLUTION, resolution.name).apply()
    }

    fun loadCommunicationPreferences(context: Context): CommunicationPreferences {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return CommunicationPreferences(
            noiseCancellationDefault = prefs.getBoolean(KEY_NOISE_CANCEL, true),
            startAudioOnSpeaker = prefs.getBoolean(KEY_START_SPEAKER, true),
            startVideoWithCameraEnabled = prefs.getBoolean(KEY_START_VIDEO_CAMERA, true),
            allowIncomingCalls = prefs.getBoolean(KEY_ALLOW_INCOMING, true),
            vibrateOnIncomingCall = prefs.getBoolean(KEY_VIBRATE_INCOMING, true)
        )
    }

    fun saveCommunicationPreferences(context: Context, value: CommunicationPreferences) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_NOISE_CANCEL, value.noiseCancellationDefault)
            .putBoolean(KEY_START_SPEAKER, value.startAudioOnSpeaker)
            .putBoolean(KEY_START_VIDEO_CAMERA, value.startVideoWithCameraEnabled)
            .putBoolean(KEY_ALLOW_INCOMING, value.allowIncomingCalls)
            .putBoolean(KEY_VIBRATE_INCOMING, value.vibrateOnIncomingCall)
            .remove(LEGACY_KEY_SILENCE_UNKNOWN)
            .remove(LEGACY_KEY_MEDIA_SHARE_QUALITY)
            .remove(LEGACY_KEY_AUTO_COMPRESS_VID)
            .remove(LEGACY_KEY_PRESERVE_NAMES)
            .apply()
    }
}

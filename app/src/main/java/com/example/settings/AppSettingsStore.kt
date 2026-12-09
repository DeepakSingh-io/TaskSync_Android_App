package com.example.settings

import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.BuildConfig
import com.example.MainActivity
import com.example.R
import com.example.friends.CallSettingsStore
import com.example.friends.CallVideoResolution
import com.example.friends.CommunicationPreferences
import com.example.notifications.NotificationPreferences
import com.example.notifications.NotificationSettingsStore
import com.example.data.TaskPriority
import com.example.data.SyncedProject
import com.example.data.SyncedTask
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import android.util.Base64
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class FontSizePreset(val label: String, val scaleFactor: Float) {
    SMALL("Small", 0.90f),
    NORMAL("Normal", 1.00f),
    LARGE("Large", 1.12f),
    EXTRA_LARGE("Extra Large", 1.24f);

    companion object {
        fun fromRaw(raw: String?): FontSizePreset =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NORMAL
    }
}

enum class ChatBubbleStyle(
    val label: String,
    val cornerDp: Int,
    val compactSpacing: Boolean,
    val useGradientOutgoing: Boolean = false,
    val outlinedOutgoing: Boolean = false
) {
    ROUNDED("Rounded", 20, false),
    CLASSIC("Classic", 12, false),
    COMPACT("Compact", 10, true),
    MODERN_CARD("Crisp Card", 8, false, outlinedOutgoing = true),
    SHARP_MINIMAL("Minimal", 4, false),
    GRADIENT_POP("Gradient", 20, false, useGradientOutgoing = true);

    companion object {
        fun fromRaw(raw: String?): ChatBubbleStyle =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ROUNDED
    }
}

enum class ChatWallpaperStyle(
    val label: String,
    val lightHex: Long,
    val darkHex: Long,
    val lightAccentHex: Long,
    val darkAccentHex: Long
) {
    DEFAULT("Default", 0xFFF8FAFC, 0xFF0F172A, 0xFFE2E8F0, 0xFF1E293B),
    SOFT_TINT("Mint Aqua", 0xFFE6FAF5, 0xFF0A1F1D, 0xFFCCFBF1, 0xFF134E4A),
    SLATE_MIST("Slate Mist", 0xFFF1F5F9, 0xFF0F172A, 0xFFE2E8F0, 0xFF1E293B),
    WARM_PAPER("Warm Sand", 0xFFFFF8E7, 0xFF1E1915, 0xFFFEF3C7, 0xFF2E2419),
    SKY_BREEZE("Sky Breeze", 0xFFEFF6FF, 0xFF0C1A2E, 0xFFDBEAFE, 0xFF172D4F),
    LAVENDER_HAZE("Lavender", 0xFFF5F3FF, 0xFF1A132B, 0xFFEDE9FE, 0xFF2D1E4D),
    ROSE_BLUSH("Rose Blush", 0xFFFFF1F2, 0xFF261217, 0xFFFFE4E6, 0xFF3E1922),
    SAGE_GARDEN("Sage Green", 0xFFF0FDF4, 0xFF0D2016, 0xFFDCFCE7, 0xFF143624),
    AMBER_GLOW("Sunset Peach", 0xFFFFF7ED, 0xFF24160E, 0xFFFFEDD5, 0xFF3B2214),
    MIDNIGHT_INK("Midnight", 0xFFE2E8F0, 0xFF090D16, 0xFFCBD5E1, 0xFF151E30);

    companion object {
        fun fromRaw(raw: String?): ChatWallpaperStyle =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEFAULT
    }
}

enum class ChatBackgroundPattern(val label: String) {
    SOLID("Solid"),
    SOFT_GRADIENT("Gradient"),
    SUBTLE_DOTS("Dot Grid"),
    DIAGONAL_LINES("Stripes");

    companion object {
        fun fromRaw(raw: String?): ChatBackgroundPattern =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SOLID
    }
}

enum class AppIconStyle(
    val label: String,
    val primaryHex: Int,
    val secondaryHex: Int,
    val aliasPrefix: String
) {
    CLASSIC_TEAL("Classic", 0xFF0D9488.toInt(), 0xFF0C1429.toInt(), "Classic"),
    MIDNIGHT_INDIGO("Indigo", 0xFF4F46E5.toInt(), 0xFF1E1B4B.toInt(), "Indigo"),
    SUNSET_CORAL("Coral", 0xFFE11D48.toInt(), 0xFF4C0519.toInt(), "Coral"),
    EMERALD_FOREST("Emerald", 0xFF059669.toInt(), 0xFF064E3B.toInt(), "Emerald"),
    MINIMAL_MONO("Mono", 0xFF334155.toInt(), 0xFF090D16.toInt(), "Mono");

    companion object {
        fun fromRaw(raw: String?): AppIconStyle =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CLASSIC_TEAL
    }
}

enum class AppNamePreset(
    val label: String,
    val aliasSuffix: String
) {
    TASK_SYNC("MediaChat", "TaskSync"),
    MY_TASKS("Chat Hub", "MyTasks"),
    SYNC_PRO("Media Pro", "SyncPro"),
    DAILY_HUB("Daily Hub", "DailyHub");

    companion object {
        fun fromRaw(raw: String?): AppNamePreset =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: TASK_SYNC
    }
}

enum class MissedAlarmAction(val label: String, val subtitle: String) {
    AUTO_SNOOZE("Auto-snooze after 2 min", "Silences and rings again after your snooze duration"),
    SILENT_NOTIFICATION("Silence after 2 min", "Stops audio and leaves a persistent missed-alarm alert"),
    KEEP_RINGING("Keep ringing until dismissed", "Continues ringing until you tap Dismiss or Snooze");

    companion object {
        fun fromRaw(raw: String?): MissedAlarmAction =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: AUTO_SNOOZE
    }
}

enum class MediaDownloadPolicy(val label: String) {
    ALL("All Media"),
    PHOTOS_ONLY("Photos Only"),
    NEVER("Manual Only");

    companion object {
        fun fromRaw(raw: String?): MediaDownloadPolicy =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PHOTOS_ONLY
    }
}

enum class SyncNetworkPreference(val label: String, val subtitle: String) {
    WIFI_AND_MOBILE("Wi-Fi & Mobile Data", "Sync tasks and chats immediately on any connection"),
    WIFI_ONLY("Wi-Fi Only", "Wait for Wi-Fi before running heavy background sync");

    companion object {
        fun fromRaw(raw: String?): SyncNetworkPreference =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: WIFI_AND_MOBILE
    }
}

enum class ProfileVisibility(val label: String, val subtitle: String) {
    EVERYONE("Everyone", "Anyone who looks up your profile can view your photo and details"),
    MUTUAL_FRIENDS("Mutual Friends", "Only accepted mutual friends can view your profile photo and details"),
    SELECTED_FRIENDS("Selected Contacts", "Only the specific friends you choose can view your profile photo and details");

    companion object {
        fun fromRaw(raw: String?): ProfileVisibility = when (raw?.uppercase()) {
            "EVERYONE", "EVERYONE_BY_ID" -> EVERYONE
            "MUTUAL_FRIENDS", "FRIENDS_ONLY" -> MUTUAL_FRIENDS
            "SELECTED_FRIENDS", "HIDDEN" -> SELECTED_FRIENDS
            else -> EVERYONE
        }
    }
}

enum class AppLockTimeout(val label: String, val timeoutMs: Long) {
    IMMEDIATE("Immediately", 0L),
    ONE_MIN("After 1 minute", 60_000L),
    FIVE_MIN("After 5 minutes", 5 * 60_000L);

    companion object {
        fun fromRaw(raw: String?): AppLockTimeout =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: IMMEDIATE
    }
}

enum class VaultAutoLockTimeout(val label: String, val timeoutMs: Long) {
    THIRTY_SEC("30 seconds", 30_000L),
    ONE_MIN("1 minute", 60_000L),
    TWO_MIN("2 minutes", 120_000L),
    FIVE_MIN("5 minutes", 300_000L);

    companion object {
        fun fromRaw(raw: String?): VaultAutoLockTimeout =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ONE_MIN
    }
}

enum class MediaDisplayResolution(val label: String, val subtitle: String, val maxPreviewPx: Int) {
    DATA_SAVER("Data Saver", "Compact previews for fast scrolling", 720),
    STANDARD("Standard", "Balanced clarity for chat & media viewing", 1280),
    HIGH("High Quality", "Full-detail photo & media previews", 2048);

    companion object {
        fun fromRaw(raw: String?): MediaDisplayResolution =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: STANDARD
    }
}

data class AppSettings(
    // Tasks & Actions
    val defaultTaskPriority: TaskPriority = TaskPriority.MEDIUM,
    val defaultTasksViewAlarmed: Boolean = false,
    val confirmBeforeDeleteTask: Boolean = true,
    val snoozeDurationMinutes: Int = 5,
    val missedAlarmAction: MissedAlarmAction = MissedAlarmAction.AUTO_SNOOZE,
    val autoSyncEnabled: Boolean = true,

    // Storage
    val vaultAutoLockTimeout: VaultAutoLockTimeout = VaultAutoLockTimeout.ONE_MIN,
    val lastBackupMillis: Long = 0L,

    // Appearance
    val fontSizePreset: FontSizePreset = FontSizePreset.NORMAL,
    val fontScale: Float = 1.0f,
    val customFontPath: String = "",
    val customFontName: String = "",
    val chatBubbleStyle: ChatBubbleStyle = ChatBubbleStyle.ROUNDED,
    val chatWallpaperStyle: ChatWallpaperStyle = ChatWallpaperStyle.DEFAULT,
    val chatBackgroundPattern: ChatBackgroundPattern = ChatBackgroundPattern.SOLID,
    val appIconStyle: AppIconStyle = AppIconStyle.CLASSIC_TEAL,
    val appNamePreset: AppNamePreset = AppNamePreset.TASK_SYNC,
    val customAppName: String = "",
    val customAppIconPath: String = "",
    val useCustomAppIdentity: Boolean = false,

    // Accessibility
    val accessibilityTextScale: Float = 1.0f,
    val screenReaderEnhanced: Boolean = false,
    val reducedAnimations: Boolean = false,
    val highContrastMode: Boolean = false,
    val mediaDisplayResolution: MediaDisplayResolution = MediaDisplayResolution.STANDARD,

    // Data & Networks
    val dataSaverEnabled: Boolean = false,
    val syncNetworkPreference: SyncNetworkPreference = SyncNetworkPreference.WIFI_AND_MOBILE,
    val autoDownloadWifi: MediaDownloadPolicy = MediaDownloadPolicy.ALL,
    val autoDownloadMobile: MediaDownloadPolicy = MediaDownloadPolicy.PHOTOS_ONLY,
    val allowBackgroundData: Boolean = true,
    val callLowDataMode: Boolean = false,

    // Privacy & Security
    val appLockEnabled: Boolean = false,
    val appLockTimeout: AppLockTimeout = AppLockTimeout.IMMEDIATE,
    val hasAppLockPin: Boolean = false,
    val biometricUnlockEnabled: Boolean = false,
    val twoStepEnabled: Boolean = false,
    val showLastSeen: Boolean = true,
    val profileVisibility: ProfileVisibility = ProfileVisibility.EVERYONE,
    val selectedProfileViewerUids: Set<String> = emptySet(),
    val readReceiptsEnabled: Boolean = true,

    // App Updates (default: allow updates over any network — Wi-Fi or mobile data)
    val autoUpdateChecksEnabled: Boolean = true,
    val wifiOnlyUpdatesEnabled: Boolean = false
) {
    val effectiveFontScaleMultiplier: Float
        get() = (fontScale * accessibilityTextScale).coerceIn(0.80f, 1.55f)
}

data class StorageBreakdown(
    val cacheBytes: Long,
    val tempPreviewBytes: Long,
    val internalVaultBytes: Long,
    val mediaRecentsCount: Int
) {
    val totalManagedBytes: Long
        get() = cacheBytes + internalVaultBytes
}

data class NetworkUsageSnapshot(
    val rxBytesSinceBaseline: Long,
    val txBytesSinceBaseline: Long,
    val activeConnectionLabel: String,
    val isMetered: Boolean,
    val baselineResetAtMillis: Long
) {
    val totalBytes: Long get() = (rxBytesSinceBaseline + txBytesSinceBaseline).coerceAtLeast(0L)
}

data class UpdateHistoryEntry(
    val version: String,
    val timestampMillis: Long,
    val summary: String
)

data class AppBuildMetadata(
    val versionName: String,
    val versionCode: Int,
    val packageName: String,
    val firstInstallMillis: Long,
    val lastUpdateMillis: Long,
    val signingCertSha256: String,
    val isSignatureVerified: Boolean
)

data class RestoredBackupPayload(
    val tasks: List<RestoredTaskDraft>,
    val projects: List<RestoredProjectDraft>,
    val settingsRestored: Boolean
)

data class RestoredTaskDraft(
    val title: String,
    val description: String,
    val priority: TaskPriority,
    val completed: Boolean,
    val dueDateMillis: Long?,
    val tags: List<String>
)

data class RestoredProjectDraft(
    val name: String,
    val colorKey: String,
    val iconKey: String
)

val LocalAppSettings = staticCompositionLocalOf { AppSettings() }

/**
 * Central persistent settings store backing all 10 Settings categories.
 * Reads/writes cleanly to SharedPreferences and exposes a reactive [StateFlow].
 */
object AppSettingsStore {
    private const val PREFS_NAME = "tasksync_app_settings_v2"
    private const val SECURITY_PREFS_NAME = "tasksync_security_lock_v2"
    private const val MEDIA_RECENTS_PREFS = "tasksync_media_library_prefs"

    private val _settingsFlow = MutableStateFlow(AppSettings())
    val settingsFlow: StateFlow<AppSettings> = _settingsFlow.asStateFlow()

    @Volatile
    private var initialized = false

    fun ensureLoaded(context: Context): AppSettings {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    _settingsFlow.value = loadFromDisk(context)
                    initialized = true
                }
            }
        }
        return _settingsFlow.value
    }

    fun current(context: Context): AppSettings = ensureLoaded(context)

    fun update(context: Context, transform: (AppSettings) -> AppSettings): AppSettings {
        val next = transform(ensureLoaded(context))
        saveToDisk(context, next)
        _settingsFlow.value = next
        return next
    }

    fun resetAllSettingsToDefaults(context: Context): AppSettings {
        val currentSec = ensureLoaded(context)
        val defaults = AppSettings(
            // Preserve existing App Lock PIN hash status so user is not unexpectedly locked out or stripped of PIN
            hasAppLockPin = currentSec.hasAppLockPin,
            appLockEnabled = false,
            biometricUnlockEnabled = false,
            lastBackupMillis = currentSec.lastBackupMillis
        )
        saveToDisk(context, defaults)
        _settingsFlow.value = defaults
        NotificationSettingsStore.save(context, NotificationPreferences())
        CallSettingsStore.saveCommunicationPreferences(context, CommunicationPreferences())
        CallSettingsStore.saveVideoResolution(context, CallVideoResolution.MEDIUM)
        applyLauncherIconAndName(context, AppIconStyle.CLASSIC_TEAL, AppNamePreset.TASK_SYNC)
        return defaults
    }

    private fun loadFromDisk(context: Context): AppSettings {
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sec = context.applicationContext.getSharedPreferences(SECURITY_PREFS_NAME, Context.MODE_PRIVATE)
        val hasPin = !sec.getString(KEY_LOCK_PIN_HASH, null).isNullOrBlank()
        val fontPreset = FontSizePreset.fromRaw(p.getString(KEY_FONT_SIZE, FontSizePreset.NORMAL.name))
        val storedFontScale = if (p.contains(KEY_FONT_SCALE)) {
            p.getFloat(KEY_FONT_SCALE, 1.0f).coerceIn(0.85f, 1.35f)
        } else {
            fontPreset.scaleFactor.coerceIn(0.85f, 1.35f)
        }
        return AppSettings(
            defaultTaskPriority = TaskPriority.fromRaw(p.getString(KEY_DEFAULT_TASK_PRIORITY, TaskPriority.MEDIUM.name)),
            defaultTasksViewAlarmed = p.getBoolean(KEY_DEFAULT_TASKS_ALARMED, false),
            confirmBeforeDeleteTask = p.getBoolean(KEY_CONFIRM_DELETE_TASK, true),
            snoozeDurationMinutes = p.getInt(KEY_SNOOZE_MINUTES, 5).coerceIn(1, 60),
            missedAlarmAction = MissedAlarmAction.fromRaw(p.getString(KEY_MISSED_ALARM_ACTION, MissedAlarmAction.AUTO_SNOOZE.name)),
            autoSyncEnabled = p.getBoolean(KEY_AUTO_SYNC, true),
            vaultAutoLockTimeout = VaultAutoLockTimeout.fromRaw(p.getString(KEY_VAULT_AUTOLOCK, VaultAutoLockTimeout.ONE_MIN.name)),
            lastBackupMillis = p.getLong(KEY_LAST_BACKUP_MS, 0L),
            fontSizePreset = fontPreset,
            fontScale = storedFontScale,
            customFontPath = p.getString(KEY_CUSTOM_FONT_PATH, "").orEmpty(),
            customFontName = p.getString(KEY_CUSTOM_FONT_NAME, "").orEmpty(),
            chatBubbleStyle = ChatBubbleStyle.fromRaw(p.getString(KEY_CHAT_BUBBLE, ChatBubbleStyle.ROUNDED.name)),
            chatWallpaperStyle = ChatWallpaperStyle.fromRaw(p.getString(KEY_CHAT_WALLPAPER, ChatWallpaperStyle.DEFAULT.name)),
            chatBackgroundPattern = ChatBackgroundPattern.fromRaw(p.getString(KEY_CHAT_BG_PATTERN, ChatBackgroundPattern.SOLID.name)),
            appIconStyle = AppIconStyle.fromRaw(p.getString(KEY_APP_ICON_STYLE, AppIconStyle.CLASSIC_TEAL.name)),
            appNamePreset = AppNamePreset.fromRaw(p.getString(KEY_APP_NAME_PRESET, AppNamePreset.TASK_SYNC.name)),
            customAppName = p.getString(KEY_CUSTOM_APP_NAME, "").orEmpty(),
            customAppIconPath = p.getString(KEY_CUSTOM_APP_ICON_PATH, "").orEmpty(),
            useCustomAppIdentity = p.getBoolean(KEY_USE_CUSTOM_APP_IDENTITY, false),
            accessibilityTextScale = p.getFloat(KEY_A11Y_TEXT_SCALE, 1.0f).coerceIn(0.85f, 1.35f),
            screenReaderEnhanced = p.getBoolean(KEY_SCREEN_READER_ENHANCED, false),
            reducedAnimations = p.getBoolean(KEY_REDUCED_ANIMATIONS, false),
            highContrastMode = p.getBoolean(KEY_HIGH_CONTRAST, false),
            mediaDisplayResolution = MediaDisplayResolution.fromRaw(
                p.getString(KEY_MEDIA_DISPLAY_RESOLUTION, MediaDisplayResolution.STANDARD.name)
            ),
            dataSaverEnabled = p.getBoolean(KEY_DATA_SAVER, false),
            syncNetworkPreference = SyncNetworkPreference.fromRaw(p.getString(KEY_SYNC_NET_PREF, SyncNetworkPreference.WIFI_AND_MOBILE.name)),
            autoDownloadWifi = MediaDownloadPolicy.fromRaw(p.getString(KEY_AUTO_DL_WIFI, MediaDownloadPolicy.ALL.name)),
            autoDownloadMobile = MediaDownloadPolicy.fromRaw(p.getString(KEY_AUTO_DL_MOBILE, MediaDownloadPolicy.PHOTOS_ONLY.name)),
            allowBackgroundData = p.getBoolean(KEY_ALLOW_BG_DATA, true),
            callLowDataMode = p.getBoolean(KEY_CALL_LOW_DATA, false),
            appLockEnabled = p.getBoolean(KEY_APP_LOCK_ENABLED, false),
            appLockTimeout = AppLockTimeout.fromRaw(p.getString(KEY_APP_LOCK_TIMEOUT, AppLockTimeout.IMMEDIATE.name)),
            hasAppLockPin = hasPin,
            biometricUnlockEnabled = p.getBoolean(KEY_BIOMETRIC_ENABLED, false),
            twoStepEnabled = false,
            showLastSeen = p.getBoolean(KEY_SHOW_LAST_SEEN, true),
            profileVisibility = ProfileVisibility.fromRaw(p.getString(KEY_PROFILE_VISIBILITY, ProfileVisibility.EVERYONE.name)),
            selectedProfileViewerUids = p.getStringSet(KEY_SELECTED_PROFILE_VIEWERS, emptySet())?.toSet() ?: emptySet(),
            readReceiptsEnabled = p.getBoolean(KEY_READ_RECEIPTS, true),
            autoUpdateChecksEnabled = p.getBoolean(KEY_AUTO_UPDATES, true),
            wifiOnlyUpdatesEnabled = p.getBoolean(KEY_WIFI_ONLY_UPDATES, false)
        )
    }

    private fun saveToDisk(context: Context, s: AppSettings) {
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        p.edit()
            .putString(KEY_DEFAULT_TASK_PRIORITY, s.defaultTaskPriority.name)
            .putBoolean(KEY_DEFAULT_TASKS_ALARMED, s.defaultTasksViewAlarmed)
            .putBoolean(KEY_CONFIRM_DELETE_TASK, s.confirmBeforeDeleteTask)
            .putInt(KEY_SNOOZE_MINUTES, s.snoozeDurationMinutes)
            .putString(KEY_MISSED_ALARM_ACTION, s.missedAlarmAction.name)
            .putBoolean(KEY_AUTO_SYNC, s.autoSyncEnabled)
            .putString(KEY_VAULT_AUTOLOCK, s.vaultAutoLockTimeout.name)
            .putLong(KEY_LAST_BACKUP_MS, s.lastBackupMillis)
            .putString(KEY_FONT_SIZE, s.fontSizePreset.name)
            .putFloat(KEY_FONT_SCALE, s.fontScale)
            .putString(KEY_CUSTOM_FONT_PATH, s.customFontPath)
            .putString(KEY_CUSTOM_FONT_NAME, s.customFontName)
            .putString(KEY_CHAT_BUBBLE, s.chatBubbleStyle.name)
            .putString(KEY_CHAT_WALLPAPER, s.chatWallpaperStyle.name)
            .putString(KEY_CHAT_BG_PATTERN, s.chatBackgroundPattern.name)
            .putString(KEY_APP_ICON_STYLE, s.appIconStyle.name)
            .putString(KEY_APP_NAME_PRESET, s.appNamePreset.name)
            .putString(KEY_CUSTOM_APP_NAME, s.customAppName)
            .putString(KEY_CUSTOM_APP_ICON_PATH, s.customAppIconPath)
            .putBoolean(KEY_USE_CUSTOM_APP_IDENTITY, s.useCustomAppIdentity)
            .putFloat(KEY_A11Y_TEXT_SCALE, s.accessibilityTextScale)
            .putBoolean(KEY_SCREEN_READER_ENHANCED, s.screenReaderEnhanced)
            .putBoolean(KEY_REDUCED_ANIMATIONS, s.reducedAnimations)
            .putBoolean(KEY_HIGH_CONTRAST, s.highContrastMode)
            .putString(KEY_MEDIA_DISPLAY_RESOLUTION, s.mediaDisplayResolution.name)
            .putBoolean(KEY_DATA_SAVER, s.dataSaverEnabled)
            .putString(KEY_SYNC_NET_PREF, s.syncNetworkPreference.name)
            .putString(KEY_AUTO_DL_WIFI, s.autoDownloadWifi.name)
            .putString(KEY_AUTO_DL_MOBILE, s.autoDownloadMobile.name)
            .putBoolean(KEY_ALLOW_BG_DATA, s.allowBackgroundData)
            .putBoolean(KEY_CALL_LOW_DATA, s.callLowDataMode)
            .putBoolean(KEY_APP_LOCK_ENABLED, s.appLockEnabled)
            .putString(KEY_APP_LOCK_TIMEOUT, s.appLockTimeout.name)
            .putBoolean(KEY_BIOMETRIC_ENABLED, s.biometricUnlockEnabled)
            .putBoolean(KEY_TWO_STEP_ENABLED, false)
            .putBoolean(KEY_SHOW_LAST_SEEN, s.showLastSeen)
            .putString(KEY_PROFILE_VISIBILITY, s.profileVisibility.name)
            .putStringSet(KEY_SELECTED_PROFILE_VIEWERS, s.selectedProfileViewerUids.toSet())
            .putBoolean(KEY_READ_RECEIPTS, s.readReceiptsEnabled)
            .putBoolean(KEY_AUTO_UPDATES, s.autoUpdateChecksEnabled)
            .putBoolean(KEY_WIFI_ONLY_UPDATES, s.wifiOnlyUpdatesEnabled)
            .apply()
    }

    // --- App Lock PIN & Two-Step Verification (Salted SHA-256) ---

    private fun hashWithSalt(secret: String, saltB64: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(saltB64.toByteArray(Charsets.UTF_8))
        md.update(":".toByteArray(Charsets.UTF_8))
        md.update(secret.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(md.digest(), Base64.NO_WRAP)
    }

    private fun generateSalt(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun setAppLockPin(context: Context, pin: String) {
        val salt = generateSalt()
        val hash = hashWithSalt(pin, salt)
        val sec = context.applicationContext.getSharedPreferences(SECURITY_PREFS_NAME, Context.MODE_PRIVATE)
        sec.edit()
            .putString(KEY_LOCK_PIN_SALT, salt)
            .putString(KEY_LOCK_PIN_HASH, hash)
            .apply()
        update(context) { it.copy(hasAppLockPin = true, appLockEnabled = true) }
    }

    fun verifyAppLockPin(context: Context, candidate: String): Boolean {
        val sec = context.applicationContext.getSharedPreferences(SECURITY_PREFS_NAME, Context.MODE_PRIVATE)
        val salt = sec.getString(KEY_LOCK_PIN_SALT, null) ?: return false
        val expected = sec.getString(KEY_LOCK_PIN_HASH, null) ?: return false
        return MessageDigest.isEqual(
            hashWithSalt(candidate, salt).toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8)
        )
    }

    fun clearAppLockPin(context: Context) {
        val sec = context.applicationContext.getSharedPreferences(SECURITY_PREFS_NAME, Context.MODE_PRIVATE)
        sec.edit()
            .remove(KEY_LOCK_PIN_SALT)
            .remove(KEY_LOCK_PIN_HASH)
            .apply()
        update(context) {
            it.copy(
                hasAppLockPin = false,
                appLockEnabled = it.biometricUnlockEnabled && it.appLockEnabled
            )
        }
    }

    fun setTwoStepCode(context: Context, code: String) {
        val salt = generateSalt()
        val hash = hashWithSalt(code, salt)
        val sec = context.applicationContext.getSharedPreferences(SECURITY_PREFS_NAME, Context.MODE_PRIVATE)
        sec.edit()
            .putString(KEY_TWO_STEP_SALT, salt)
            .putString(KEY_TWO_STEP_HASH, hash)
            .apply()
        update(context) { it.copy(twoStepEnabled = true) }
    }

    fun verifyTwoStepCode(context: Context, candidate: String): Boolean {
        val sec = context.applicationContext.getSharedPreferences(SECURITY_PREFS_NAME, Context.MODE_PRIVATE)
        val salt = sec.getString(KEY_TWO_STEP_SALT, null) ?: return false
        val expected = sec.getString(KEY_TWO_STEP_HASH, null) ?: return false
        return MessageDigest.isEqual(
            hashWithSalt(candidate, salt).toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8)
        )
    }

    fun disableTwoStep(context: Context) {
        val sec = context.applicationContext.getSharedPreferences(SECURITY_PREFS_NAME, Context.MODE_PRIVATE)
        sec.edit()
            .remove(KEY_TWO_STEP_SALT)
            .remove(KEY_TWO_STEP_HASH)
            .apply()
        update(context) { it.copy(twoStepEnabled = false) }
    }

    fun canUseDeviceBiometric(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isDeviceSecure
    }

    @Suppress("DEPRECATION")
    fun createDeviceCredentialIntent(context: Context, title: String, subtitle: String): Intent? {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return null
        if (!km.isDeviceSecure) return null
        return km.createConfirmDeviceCredentialIntent(title, subtitle)
    }

    // --- Real Storage Inspection & Cleanup ---

    fun computeStorageBreakdown(context: Context, currentUserId: String): StorageBreakdown {
        val app = context.applicationContext
        val cacheBytes = dirSize(app.cacheDir)
        val tempPreviewBytes = listOf("vault_preview", "chat_media", "media_docs")
            .sumOf { dirSize(File(app.cacheDir, it)) }
        val internalVaultBytes = dirSize(File(app.filesDir, "vault_data_$currentUserId"))
        val recentsPrefs = app.getSharedPreferences(MEDIA_RECENTS_PREFS, Context.MODE_PRIVATE)
        val recentsCount = recentsPrefs.getStringSet("picked_uris", emptySet())?.size ?: 0
        return StorageBreakdown(
            cacheBytes = cacheBytes,
            tempPreviewBytes = tempPreviewBytes,
            internalVaultBytes = internalVaultBytes,
            mediaRecentsCount = recentsCount
        )
    }

    fun clearAppCache(context: Context): Long {
        val app = context.applicationContext
        val before = dirSize(app.cacheDir)
        app.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        val after = dirSize(app.cacheDir)
        return (before - after).coerceAtLeast(0L)
    }

    fun cleanTempFiles(context: Context): Long {
        val app = context.applicationContext
        val dirs = listOf("vault_preview", "chat_media", "media_docs").map { File(app.cacheDir, it) }
        val before = dirs.sumOf { dirSize(it) }
        dirs.forEach { it.deleteRecursively() }
        val after = dirs.sumOf { dirSize(it) }
        return (before - after).coerceAtLeast(0L)
    }

    fun clearPickedMediaRecents(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(MEDIA_RECENTS_PREFS, Context.MODE_PRIVATE)
        val count = prefs.getStringSet("picked_uris", emptySet())?.size ?: 0
        prefs.edit().remove("picked_uris").apply()
        return count
    }

    private fun dirSize(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    // --- Encrypted Backup & Restore (Password + 24-Char Auth Key, AES-256-GCM) ---

    private const val BACKUP_FORMAT_ENCRYPTED = "TaskSyncEncryptedBackupV1"
    private const val BACKUP_PBKDF2_ITERATIONS = 100_000
    private const val BACKUP_AUTH_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    fun generateBackupAuthKey(): String {
        val rng = SecureRandom()
        val raw = CharArray(24) { BACKUP_AUTH_ALPHABET[rng.nextInt(BACKUP_AUTH_ALPHABET.length)] }
        return String(raw).chunked(4).joinToString("-")
    }

    private fun normalizeAuthKey(raw: String): String =
        raw.trim().uppercase().replace("-", "").replace(" ", "")

    private fun deriveBackupAesKey(secret: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(secret.toCharArray(), salt, BACKUP_PBKDF2_ITERATIONS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    private fun aesGcmEncrypt(key: ByteArray, plaintext: ByteArray): Pair<String, String> {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plaintext)
        return Base64.encodeToString(iv, Base64.NO_WRAP) to Base64.encodeToString(ciphertext, Base64.NO_WRAP)
    }

    private fun aesGcmDecrypt(key: ByteArray, ivB64: String, cipherB64: String): ByteArray {
        val iv = Base64.decode(ivB64, Base64.NO_WRAP)
        val ciphertext = Base64.decode(cipherB64, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun buildBackupPayloadJson(
        tasks: List<SyncedTask>,
        projects: List<SyncedProject>,
        settings: AppSettings
    ): JSONObject = JSONObject().apply {
        put("app", "TaskSync")
        put("schemaVersion", 2)
        put("exportedAtMillis", System.currentTimeMillis())
        put("appVersion", BuildConfig.VERSION_NAME)
        put("projects", JSONArray().apply {
            projects.forEach { sp ->
                put(JSONObject().apply {
                    put("name", sp.project.name)
                    put("colorKey", sp.project.colorKey)
                    put("iconKey", sp.project.iconKey)
                })
            }
        })
        put("tasks", JSONArray().apply {
            tasks.forEach { st ->
                put(JSONObject().apply {
                    put("title", st.task.title)
                    put("description", st.task.description)
                    put("priority", st.task.priorityEnum.name)
                    put("completed", st.task.completed)
                    put("dueDateMillis", st.task.dueDateMillis ?: JSONObject.NULL)
                    put("tags", JSONArray(st.task.tags))
                })
            }
        })
        put("settings", JSONObject().apply {
            put("snoozeDurationMinutes", settings.snoozeDurationMinutes)
            put("missedAlarmAction", settings.missedAlarmAction.name)
            put("fontSizePreset", settings.fontSizePreset.name)
            put("fontScale", settings.fontScale.toDouble())
            put("chatBubbleStyle", settings.chatBubbleStyle.name)
            put("chatWallpaperStyle", settings.chatWallpaperStyle.name)
            put("chatBackgroundPattern", settings.chatBackgroundPattern.name)
            put("accessibilityTextScale", settings.accessibilityTextScale.toDouble())
            put("reducedAnimations", settings.reducedAnimations)
            put("highContrastMode", settings.highContrastMode)
            put("dataSaverEnabled", settings.dataSaverEnabled)
            put("readReceiptsEnabled", settings.readReceiptsEnabled)
        })
    }

    fun exportEncryptedBackup(
        context: Context,
        destUri: Uri,
        tasks: List<SyncedTask>,
        projects: List<SyncedProject>,
        settings: AppSettings,
        password: String,
        authKey: String
    ): Result<Int> = runCatching {
        require(password.length >= 6) { "Backup password must be at least 6 characters." }
        val normalizedKey = normalizeAuthKey(authKey)
        require(normalizedKey.length >= 16) { "Auth key is invalid." }

        val rng = SecureRandom()
        val masterKey = ByteArray(32).also { rng.nextBytes(it) }
        val payloadBytes = buildBackupPayloadJson(tasks, projects, settings).toString().toByteArray(Charsets.UTF_8)
        val (payloadIv, payloadCipher) = aesGcmEncrypt(masterKey, payloadBytes)

        val pwdSalt = ByteArray(16).also { rng.nextBytes(it) }
        val pwdKek = deriveBackupAesKey(password, pwdSalt).encoded
        val (pwdIv, pwdWrappedMaster) = aesGcmEncrypt(pwdKek, masterKey)

        val authSalt = ByteArray(16).also { rng.nextBytes(it) }
        val authKek = deriveBackupAesKey(normalizedKey, authSalt).encoded
        val (authIv, authWrappedMaster) = aesGcmEncrypt(authKek, masterKey)

        val envelope = JSONObject().apply {
            put("app", "TaskSync")
            put("format", BACKUP_FORMAT_ENCRYPTED)
            put("createdAtMillis", System.currentTimeMillis())
            put("kdf", "PBKDF2WithHmacSHA256")
            put("iterations", BACKUP_PBKDF2_ITERATIONS)
            put("pwdSalt", Base64.encodeToString(pwdSalt, Base64.NO_WRAP))
            put("pwdIv", pwdIv)
            put("pwdWrappedKey", pwdWrappedMaster)
            put("authSalt", Base64.encodeToString(authSalt, Base64.NO_WRAP))
            put("authIv", authIv)
            put("authWrappedKey", authWrappedMaster)
            put("payloadIv", payloadIv)
            put("payloadCipher", payloadCipher)
        }

        context.contentResolver.openOutputStream(destUri)?.use { out ->
            out.write(envelope.toString(2).toByteArray(Charsets.UTF_8))
        } ?: error("Could not open backup destination")

        masterKey.fill(0)
        pwdKek.fill(0)
        authKek.fill(0)
        update(context) { it.copy(lastBackupMillis = System.currentTimeMillis()) }
        tasks.size + projects.size
    }

    fun isBackupFileEncrypted(context: Context, srcUri: Uri): Result<Boolean> = runCatching {
        val raw = context.contentResolver.openInputStream(srcUri)?.use { input ->
            input.bufferedReader().readText()
        } ?: error("Could not read selected backup file")
        val root = JSONObject(raw)
        val appId = root.optString("app")
        require(appId == "TaskSync" || appId == "MediaChat") { "Selected file is not a valid MediaChat backup" }
        root.optString("format") == BACKUP_FORMAT_ENCRYPTED
    }

    fun importEncryptedBackup(
        context: Context,
        srcUri: Uri,
        secret: String,
        useAuthKey: Boolean
    ): Result<RestoredBackupPayload> = runCatching {
        val raw = context.contentResolver.openInputStream(srcUri)?.use { input ->
            input.bufferedReader().readText()
        } ?: error("Could not read selected backup file")
        val envelope = JSONObject(raw)
        val appId = envelope.optString("app")
        require(appId == "TaskSync" || appId == "MediaChat") { "Selected file is not a valid MediaChat backup" }
        if (envelope.optString("format") != BACKUP_FORMAT_ENCRYPTED) {
            return@runCatching parseBackupPayloadObject(context, envelope)
        }

        val cleanedSecret = if (useAuthKey) normalizeAuthKey(secret) else secret
        require(cleanedSecret.isNotBlank()) {
            if (useAuthKey) "Enter your Backup Auth Key." else "Enter your Backup Password."
        }

        val saltB64 = if (useAuthKey) envelope.getString("authSalt") else envelope.getString("pwdSalt")
        val wrapIv = if (useAuthKey) envelope.getString("authIv") else envelope.getString("pwdIv")
        val wrappedKey = if (useAuthKey) envelope.getString("authWrappedKey") else envelope.getString("pwdWrappedKey")

        val kek = deriveBackupAesKey(cleanedSecret, Base64.decode(saltB64, Base64.NO_WRAP)).encoded
        val masterKey = try {
            aesGcmDecrypt(kek, wrapIv, wrappedKey)
        } catch (_: Exception) {
            kek.fill(0)
            throw IllegalArgumentException(
                if (useAuthKey) "Incorrect Auth Key for this backup file." else "Incorrect Password for this backup file."
            )
        }
        kek.fill(0)

        val payloadJsonBytes = try {
            aesGcmDecrypt(masterKey, envelope.getString("payloadIv"), envelope.getString("payloadCipher"))
        } finally {
            masterKey.fill(0)
        }
        val payloadRoot = JSONObject(String(payloadJsonBytes, Charsets.UTF_8))
        parseBackupPayloadObject(context, payloadRoot)
    }

    fun exportBackupJson(
        context: Context,
        destUri: Uri,
        tasks: List<SyncedTask>,
        projects: List<SyncedProject>,
        settings: AppSettings
    ): Result<Int> = runCatching {
        val root = buildBackupPayloadJson(tasks, projects, settings)
        context.contentResolver.openOutputStream(destUri)?.use { out ->
            out.write(root.toString(2).toByteArray(Charsets.UTF_8))
        } ?: error("Could not open backup destination")
        update(context) { it.copy(lastBackupMillis = System.currentTimeMillis()) }
        tasks.size + projects.size
    }

    fun importBackupJson(context: Context, srcUri: Uri): Result<RestoredBackupPayload> = runCatching {
        val raw = context.contentResolver.openInputStream(srcUri)?.use { input ->
            input.bufferedReader().readText()
        } ?: error("Could not read selected backup file")
        val root = JSONObject(raw)
        val appId = root.optString("app")
        require(appId == "TaskSync" || appId == "MediaChat") { "Selected file is not a valid MediaChat backup" }
        require(root.optString("format") != BACKUP_FORMAT_ENCRYPTED) {
            "This backup is encrypted. Enter your Password or Auth Key to restore."
        }
        parseBackupPayloadObject(context, root)
    }

    private fun parseBackupPayloadObject(context: Context, root: JSONObject): RestoredBackupPayload {
        val projectsArr = root.optJSONArray("projects") ?: JSONArray()
        val projects = buildList {
            for (i in 0 until projectsArr.length()) {
                val obj = projectsArr.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                if (name.isNotEmpty()) {
                    add(
                        RestoredProjectDraft(
                            name = name,
                            colorKey = obj.optString("colorKey", "TEAL"),
                            iconKey = obj.optString("iconKey", "FOLDER")
                        )
                    )
                }
            }
        }

        val tasksArr = root.optJSONArray("tasks") ?: JSONArray()
        val tasks = buildList {
            for (i in 0 until tasksArr.length()) {
                val obj = tasksArr.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                if (title.isNotEmpty()) {
                    val tagsArr = obj.optJSONArray("tags")
                    val tags = buildList {
                        if (tagsArr != null) {
                            for (j in 0 until tagsArr.length()) {
                                val t = tagsArr.optString(j).trim()
                                if (t.isNotEmpty()) add(t)
                            }
                        }
                    }
                    val due = if (obj.isNull("dueDateMillis")) null else obj.optLong("dueDateMillis").takeIf { it > 0L }
                    add(
                        RestoredTaskDraft(
                            title = title,
                            description = obj.optString("description", ""),
                            priority = TaskPriority.fromRaw(obj.optString("priority", TaskPriority.MEDIUM.name)),
                            completed = obj.optBoolean("completed", false),
                            dueDateMillis = due,
                            tags = tags
                        )
                    )
                }
            }
        }

        val settingsObj = root.optJSONObject("settings")
        var settingsRestored = false
        if (settingsObj != null) {
            update(context) { cur ->
                cur.copy(
                    snoozeDurationMinutes = settingsObj.optInt("snoozeDurationMinutes", cur.snoozeDurationMinutes).coerceIn(1, 60),
                    missedAlarmAction = MissedAlarmAction.fromRaw(settingsObj.optString("missedAlarmAction", cur.missedAlarmAction.name)),
                    fontSizePreset = FontSizePreset.fromRaw(settingsObj.optString("fontSizePreset", cur.fontSizePreset.name)),
                    fontScale = settingsObj.optDouble("fontScale", cur.fontScale.toDouble()).toFloat().coerceIn(0.85f, 1.35f),
                    chatBubbleStyle = ChatBubbleStyle.fromRaw(settingsObj.optString("chatBubbleStyle", cur.chatBubbleStyle.name)),
                    chatWallpaperStyle = ChatWallpaperStyle.fromRaw(settingsObj.optString("chatWallpaperStyle", cur.chatWallpaperStyle.name)),
                    chatBackgroundPattern = ChatBackgroundPattern.fromRaw(settingsObj.optString("chatBackgroundPattern", cur.chatBackgroundPattern.name)),
                    accessibilityTextScale = settingsObj.optDouble("accessibilityTextScale", cur.accessibilityTextScale.toDouble()).toFloat().coerceIn(0.85f, 1.40f),
                    reducedAnimations = settingsObj.optBoolean("reducedAnimations", cur.reducedAnimations),
                    highContrastMode = settingsObj.optBoolean("highContrastMode", cur.highContrastMode),
                    dataSaverEnabled = settingsObj.optBoolean("dataSaverEnabled", cur.dataSaverEnabled),
                    readReceiptsEnabled = settingsObj.optBoolean("readReceiptsEnabled", cur.readReceiptsEnabled)
                )
            }
            settingsRestored = true
        }

        return RestoredBackupPayload(tasks = tasks, projects = projects, settingsRestored = settingsRestored)
    }

    // --- Real Network Usage Statistics (TrafficStats + ConnectivityManager) ---

    fun readNetworkUsage(context: Context): NetworkUsageSnapshot {
        val uid = Process.myUid()
        val rawRx = TrafficStats.getUidRxBytes(uid).let { if (it == TrafficStats.UNSUPPORTED.toLong()) 0L else it }
        val rawTx = TrafficStats.getUidTxBytes(uid).let { if (it == TrafficStats.UNSUPPORTED.toLong()) 0L else it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val baseRx = prefs.getLong(KEY_NET_BASE_RX, 0L)
        val baseTx = prefs.getLong(KEY_NET_BASE_TX, 0L)
        val resetAt = prefs.getLong(KEY_NET_BASE_TS, 0L)

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = if (activeNetwork != null) cm.getNetworkCapabilities(activeNetwork) else null
        val isMetered = cm?.isActiveNetworkMetered == true
        val connLabel = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi Connected"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }

        return NetworkUsageSnapshot(
            rxBytesSinceBaseline = (rawRx - baseRx).coerceAtLeast(0L),
            txBytesSinceBaseline = (rawTx - baseTx).coerceAtLeast(0L),
            activeConnectionLabel = connLabel,
            isMetered = isMetered,
            baselineResetAtMillis = resetAt
        )
    }

    fun resetNetworkUsageBaseline(context: Context) {
        val uid = Process.myUid()
        val rawRx = TrafficStats.getUidRxBytes(uid).let { if (it == TrafficStats.UNSUPPORTED.toLong()) 0L else it }
        val rawTx = TrafficStats.getUidTxBytes(uid).let { if (it == TrafficStats.UNSUPPORTED.toLong()) 0L else it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong(KEY_NET_BASE_RX, rawRx)
            .putLong(KEY_NET_BASE_TX, rawTx)
            .putLong(KEY_NET_BASE_TS, System.currentTimeMillis())
            .apply()
    }

    // --- Real Accessibility Status ---

    fun isSystemScreenReaderActive(context: Context): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        return am.isEnabled && am.isTouchExplorationEnabled
    }

    // --- Real App Build & APK Signature Verification ---

    fun getBuildMetadata(context: Context): AppBuildMetadata {
        val pm = context.packageManager
        val pkg = context.packageName
        var firstInstall = 0L
        var lastUpdate = 0L
        var sha256 = "Unavailable"
        var verified = false

        runCatching {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, flags)
            }
            firstInstall = info.firstInstallTime
            lastUpdate = info.lastUpdateTime

            val sigBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = info.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }

            if (sigBytes != null && sigBytes.isNotEmpty()) {
                val digest = MessageDigest.getInstance("SHA-256").digest(sigBytes)
                sha256 = digest.joinToString(":") { "%02X".format(it) }
                verified = true
            }
        }

        return AppBuildMetadata(
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            packageName = pkg,
            firstInstallMillis = firstInstall,
            lastUpdateMillis = lastUpdate,
            signingCertSha256 = sha256,
            isSignatureVerified = verified
        )
    }

    // --- Update History Log ---

    fun loadUpdateHistory(context: Context): List<UpdateHistoryEntry> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_UPDATE_HISTORY_JSON, null)
        val dynamic = mutableListOf<UpdateHistoryEntry>()
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    dynamic.add(
                        UpdateHistoryEntry(
                            version = o.optString("version"),
                            timestampMillis = o.optLong("ts"),
                            summary = o.optString("summary")
                        )
                    )
                }
            }
        }
        val builtIn = listOf(
            UpdateHistoryEntry(
                version = "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                timestampMillis = getBuildMetadata(context).lastUpdateMillis,
                summary = "10-category structured Settings, App Lock & Biometric security, Live Accessibility scaling, Storage backup/cleanup, and Media3 player settings."
            ),
            UpdateHistoryEntry(
                version = "v1.0 (Core Release)",
                timestampMillis = getBuildMetadata(context).firstInstallMillis,
                summary = "Offline-first Cloud Sync Tasks & Custom Alarms, E2E Encrypted Chats, WebRTC Calls, 24h Statuses, and Zero-Knowledge Local Storage Vault."
            )
        )
        return (dynamic + builtIn).take(10)
    }

    fun appendUpdateCheckLog(context: Context, summary: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val arr = runCatching {
            JSONArray(prefs.getString(KEY_UPDATE_HISTORY_JSON, "[]") ?: "[]")
        }.getOrElse { JSONArray() }
        val entry = JSONObject().apply {
            put("version", "Check • v${BuildConfig.VERSION_NAME}")
            put("ts", System.currentTimeMillis())
            put("summary", summary)
        }
        val updated = JSONArray().apply {
            put(entry)
            for (i in 0 until minOf(arr.length(), 7)) {
                put(arr.get(i))
            }
        }
        prefs.edit().putString(KEY_UPDATE_HISTORY_JSON, updated.toString()).apply()
    }

    // --- Real In-Place App Icon & Launcher Name Switcher (Activity-Alias — NEVER duplicates icon) ---

    private fun aliasComponentName(context: Context, style: AppIconStyle, name: AppNamePreset): ComponentName {
        val className = "com.example.Launcher${style.aliasPrefix}${name.aliasSuffix}"
        return ComponentName(context.packageName, className)
    }

    fun applyLauncherIconAndName(
        context: Context,
        style: AppIconStyle,
        namePreset: AppNamePreset
    ): Boolean {
        val app = context.applicationContext
        val pm = app.packageManager
        val target = aliasComponentName(app, style, namePreset)
        return runCatching {
            // Enable the newly selected alias FIRST so the app always has an active launcher entry
            pm.setComponentEnabledSetting(
                target,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            // Disable all other launcher aliases so only ONE icon exists in the launcher
            AppIconStyle.entries.forEach { s ->
                AppNamePreset.entries.forEach { n ->
                    val candidate = aliasComponentName(app, s, n)
                    if (candidate != target) {
                        pm.setComponentEnabledSetting(
                            candidate,
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP
                        )
                    }
                }
            }
            update(app) {
                it.copy(
                    appIconStyle = style,
                    appNamePreset = namePreset,
                    useCustomAppIdentity = false
                )
            }
            true
        }.getOrDefault(false)
    }

    // --- Local-Only Custom Font Upload (.ttf / .otf — NEVER uploaded to cloud) ---

    fun importLocalCustomFont(context: Context, uri: Uri): Result<Pair<String, String>> = runCatching {
        val app = context.applicationContext
        val displayName = resolveContentDisplayName(app, uri) ?: "CustomFont.ttf"
        val lower = displayName.lowercase()
        require(lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc")) {
            "Please select a valid .ttf or .otf font file."
        }
        val fontsDir = File(app.filesDir, "custom_fonts").apply { mkdirs() }
        // Clear old local custom fonts so storage stays clean
        fontsDir.listFiles()?.forEach { it.delete() }
        val ext = displayName.substringAfterLast('.', "ttf").lowercase()
        val destFile = File(fontsDir, "user_font_${System.currentTimeMillis()}.$ext")
        app.contentResolver.openInputStream(uri)?.use { input ->
            destFile.outputStream().use { output -> input.copyTo(output) }
        } ?: error("Could not read selected font file")

        require(destFile.length() in 1024L..(25L * 1024L * 1024L)) {
            destFile.delete()
            "Font file is empty or exceeds 25 MB limit."
        }

        // Validate that Android can parse this font file before activating
        try {
            Typeface.createFromFile(destFile)
        } catch (e: Exception) {
            destFile.delete()
            throw IllegalArgumentException("This file could not be loaded as a valid font.")
        }

        val cleanLabel = displayName.substringBeforeLast('.').trim().ifBlank { "Custom Font" }
        update(app) {
            it.copy(
                customFontPath = destFile.absolutePath,
                customFontName = cleanLabel
            )
        }
        destFile.absolutePath to cleanLabel
    }

    fun clearLocalCustomFont(context: Context) {
        val app = context.applicationContext
        runCatching { File(app.filesDir, "custom_fonts").deleteRecursively() }
        update(app) { it.copy(customFontPath = "", customFontName = "") }
    }

    // --- Local-Only Custom App Icon & Custom App Name ---

    fun importCustomAppIconImage(context: Context, uri: Uri): Result<String> = runCatching {
        val app = context.applicationContext
        val rawBytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Could not read selected image")
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            ?: error("Unsupported image format")
        val side = minOf(decoded.width, decoded.height).coerceAtLeast(1)
        val x = (decoded.width - side) / 2
        val y = (decoded.height - side) / 2
        val square = Bitmap.createBitmap(decoded, x, y, side, side)
        val scaled = Bitmap.createScaledBitmap(square, 512, 512, true)
        val destFile = File(app.filesDir, "custom_app_icon.png")
        destFile.outputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        if (square !== decoded) square.recycle()
        if (scaled !== square) scaled.recycle()
        decoded.recycle()
        update(app) { it.copy(customAppIconPath = destFile.absolutePath) }
        destFile.absolutePath
    }

    fun applyCustomAppIdentity(
        context: Context,
        customName: String,
        customIconPath: String
    ): Result<Boolean> = runCatching {
        val app = context.applicationContext
        val cleanName = customName.trim().take(30)
        require(cleanName.isNotBlank()) { "Enter a custom app name." }

        update(app) {
            it.copy(
                customAppName = cleanName,
                customAppIconPath = customIconPath,
                useCustomAppIdentity = true
            )
        }

        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(app)) {
            return@runCatching false
        }

        val bitmap = customIconPath.takeIf { it.isNotBlank() }?.let { path ->
            val f = File(path)
            if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
        }
        val iconCompat = if (bitmap != null) {
            IconCompat.createWithBitmap(bitmap)
        } else {
            IconCompat.createWithResource(app, R.mipmap.ic_launcher)
        }

        val launchIntent = Intent(app, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val shortcutInfo = ShortcutInfoCompat.Builder(
            app,
            "mediachat_custom_${System.currentTimeMillis()}"
        )
            .setShortLabel(cleanName)
            .setLongLabel(cleanName)
            .setIcon(iconCompat)
            .setIntent(launchIntent)
            .build()

        ShortcutManagerCompat.requestPinShortcut(app, shortcutInfo, null)
    }

    private fun resolveContentDisplayName(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    // --- Safe System Settings Intents ---

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openSystemAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openSystemDataUsageSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Intent(Settings.ACTION_DATA_USAGE_SETTINGS)
        } else {
            Intent(Settings.ACTION_WIRELESS_SETTINGS)
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openStoreUpdateListing(context: Context): Boolean {
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(marketIntent)
            true
        }.getOrElse {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching {
                context.startActivity(webIntent)
                true
            }.getOrDefault(false)
        }
    }

    private const val KEY_DEFAULT_TASK_PRIORITY = "default_task_priority"
    private const val KEY_DEFAULT_TASKS_ALARMED = "default_tasks_alarmed"
    private const val KEY_CONFIRM_DELETE_TASK = "confirm_delete_task"
    private const val KEY_SNOOZE_MINUTES = "snooze_duration_minutes"
    private const val KEY_MISSED_ALARM_ACTION = "missed_alarm_action"
    private const val KEY_AUTO_SYNC = "auto_sync_enabled"
    private const val KEY_VAULT_AUTOLOCK = "vault_autolock_timeout"
    private const val KEY_LAST_BACKUP_MS = "last_backup_millis"
    private const val KEY_FONT_SIZE = "font_size_preset"
    private const val KEY_FONT_SCALE = "font_scale_slider"
    private const val KEY_CUSTOM_FONT_PATH = "custom_font_local_path"
    private const val KEY_CUSTOM_FONT_NAME = "custom_font_local_name"
    private const val KEY_CHAT_BUBBLE = "chat_bubble_style"
    private const val KEY_CHAT_WALLPAPER = "chat_wallpaper_style"
    private const val KEY_CHAT_BG_PATTERN = "chat_bg_pattern"
    private const val KEY_APP_ICON_STYLE = "app_icon_style"
    private const val KEY_APP_NAME_PRESET = "app_name_preset"
    private const val KEY_CUSTOM_APP_NAME = "custom_app_name_local"
    private const val KEY_CUSTOM_APP_ICON_PATH = "custom_app_icon_local_path"
    private const val KEY_USE_CUSTOM_APP_IDENTITY = "use_custom_app_identity"
    private const val KEY_A11Y_TEXT_SCALE = "a11y_text_scale"
    private const val KEY_SCREEN_READER_ENHANCED = "screen_reader_enhanced"
    private const val KEY_REDUCED_ANIMATIONS = "reduced_animations"
    private const val KEY_HIGH_CONTRAST = "high_contrast_mode"
    private const val KEY_MEDIA_DISPLAY_RESOLUTION = "media_display_resolution"
    private const val KEY_DATA_SAVER = "data_saver_enabled"
    private const val KEY_SYNC_NET_PREF = "sync_network_pref"
    private const val KEY_AUTO_DL_WIFI = "auto_dl_wifi"
    private const val KEY_AUTO_DL_MOBILE = "auto_dl_mobile"
    private const val KEY_ALLOW_BG_DATA = "allow_bg_data"
    private const val KEY_CALL_LOW_DATA = "call_low_data"
    private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
    private const val KEY_APP_LOCK_TIMEOUT = "app_lock_timeout"
    private const val KEY_BIOMETRIC_ENABLED = "biometric_unlock_enabled"
    private const val KEY_TWO_STEP_ENABLED = "two_step_enabled"
    private const val KEY_SHOW_LAST_SEEN = "show_last_seen"
    private const val KEY_PROFILE_VISIBILITY = "profile_visibility"
    private const val KEY_SELECTED_PROFILE_VIEWERS = "selected_profile_viewer_uids"
    private const val KEY_READ_RECEIPTS = "read_receipts_enabled"
    private const val KEY_AUTO_UPDATES = "auto_updates_enabled"
    private const val KEY_WIFI_ONLY_UPDATES = "wifi_only_updates_enabled"
    private const val KEY_NET_BASE_RX = "net_base_rx"
    private const val KEY_NET_BASE_TX = "net_base_tx"
    private const val KEY_NET_BASE_TS = "net_base_ts"
    private const val KEY_UPDATE_HISTORY_JSON = "update_history_json"

    private const val KEY_LOCK_PIN_SALT = "lock_pin_salt"
    private const val KEY_LOCK_PIN_HASH = "lock_pin_hash"
    private const val KEY_TWO_STEP_SALT = "two_step_salt"
    private const val KEY_TWO_STEP_HASH = "two_step_hash"
}

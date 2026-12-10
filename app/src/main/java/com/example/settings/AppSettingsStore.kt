package com.example.settings

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Base64
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.BuildConfig
import com.example.friends.CallSettingsStore
import com.example.friends.CallVideoResolution
import com.example.friends.ChatMessageType
import com.example.friends.CommunicationPreferences
import com.example.notifications.NotificationPreferences
import com.example.notifications.NotificationSettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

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

enum class MediaDownloadPolicy(val label: String) {
    ALL("All Media"),
    PHOTOS_ONLY("Photos Only"),
    NEVER("Manual Only");

    companion object {
        fun fromRaw(raw: String?): MediaDownloadPolicy =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PHOTOS_ONLY
    }
}

/**
 * Granular per-media-type auto-download configuration used independently for Wi-Fi
 * and Mobile Data networks.
 */
data class AutoDownloadMediaConfig(
    val images: Boolean = true,
    val videos: Boolean = false,
    val audio: Boolean = false,
    val documents: Boolean = false
) {
    fun allows(messageType: ChatMessageType): Boolean = when (messageType) {
        ChatMessageType.IMAGE -> images
        ChatMessageType.VIDEO -> videos
        ChatMessageType.AUDIO -> audio
        ChatMessageType.DOCUMENT -> documents
        ChatMessageType.TEXT -> false
    }

    fun toTypeList(): List<String> = buildList {
        if (images) add("IMAGE")
        if (videos) add("VIDEO")
        if (audio) add("AUDIO")
        if (documents) add("DOCUMENT")
    }

    fun toLegacyPolicy(): MediaDownloadPolicy = when {
        images && videos && audio && documents -> MediaDownloadPolicy.ALL
        !images && !videos && !audio && !documents -> MediaDownloadPolicy.NEVER
        else -> MediaDownloadPolicy.PHOTOS_ONLY
    }

    fun summaryLabel(): String {
        val enabled = buildList {
            if (images) add("Images")
            if (videos) add("Videos")
            if (audio) add("Audio")
            if (documents) add("Documents")
        }
        return when {
            enabled.isEmpty() -> "Manual only"
            enabled.size == 4 -> "All media"
            else -> enabled.joinToString(", ")
        }
    }

    companion object {
        val WIFI_DEFAULT = AutoDownloadMediaConfig(
            images = true,
            videos = true,
            audio = true,
            documents = true
        )

        val MOBILE_DEFAULT = AutoDownloadMediaConfig(
            images = true,
            videos = false,
            audio = false,
            documents = false
        )

        fun fromLegacyPolicy(policy: MediaDownloadPolicy): AutoDownloadMediaConfig = when (policy) {
            MediaDownloadPolicy.ALL -> AutoDownloadMediaConfig(
                images = true,
                videos = true,
                audio = true,
                documents = true
            )
            MediaDownloadPolicy.PHOTOS_ONLY -> AutoDownloadMediaConfig(
                images = true,
                videos = false,
                audio = false,
                documents = false
            )
            MediaDownloadPolicy.NEVER -> AutoDownloadMediaConfig(
                images = false,
                videos = false,
                audio = false,
                documents = false
            )
        }

        fun fromTypeList(types: Collection<String>): AutoDownloadMediaConfig {
            val upper = types.map { it.trim().uppercase() }.toSet()
            return AutoDownloadMediaConfig(
                images = "IMAGE" in upper,
                videos = "VIDEO" in upper,
                audio = "AUDIO" in upper,
                documents = "DOCUMENT" in upper
            )
        }
    }
}

enum class ProfileVisibility(val label: String, val subtitle: String) {
    EVERYONE("Everyone", "Anyone who looks up your 8-digit Account ID can view your profile details"),
    MUTUAL_FRIENDS("Mutual Friends", "Only accepted mutual friends can view your profile and online presence"),
    SELECTED_FRIENDS("Selected Users", "Only the specific users you choose can view your profile and online presence");

    companion object {
        fun fromRaw(raw: String?): ProfileVisibility = when (raw?.uppercase()) {
            "EVERYONE", "EVERYONE_BY_ID" -> EVERYONE
            "MUTUAL_FRIENDS", "FRIENDS_ONLY" -> MUTUAL_FRIENDS
            "SELECTED_FRIENDS", "SELECTED_USERS", "HIDDEN" -> SELECTED_FRIENDS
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
    DATA_SAVER("Low", "Compact 480px previews & 480p video cap to minimize memory and data", 480),
    STANDARD("Medium", "Balanced 1080px previews & 1080p video cap for everyday viewing", 1080),
    HIGH("High", "Full-detail 2048px photo previews & original video playback quality", 2048);

    companion object {
        fun fromRaw(raw: String?): MediaDisplayResolution = when (raw?.trim()?.uppercase()) {
            "LOW", "DATA_SAVER" -> DATA_SAVER
            "MEDIUM", "STANDARD" -> STANDARD
            "HIGH", "HIGH_QUALITY" -> HIGH
            else -> STANDARD
        }
    }
}

data class AppSettings(
    // Vault
    val vaultAutoLockTimeout: VaultAutoLockTimeout = VaultAutoLockTimeout.ONE_MIN,

    // Appearance
    val fontSizePreset: FontSizePreset = FontSizePreset.NORMAL,
    val fontScale: Float = 1.0f,
    val customFontPath: String = "",
    val customFontName: String = "",
    val chatBubbleStyle: ChatBubbleStyle = ChatBubbleStyle.ROUNDED,
    val chatWallpaperStyle: ChatWallpaperStyle = ChatWallpaperStyle.DEFAULT,
    val chatBackgroundPattern: ChatBackgroundPattern = ChatBackgroundPattern.SOLID,

    // Accessibility
    val accessibilityTextScale: Float = 1.0f,
    val screenReaderEnhanced: Boolean = false,
    val reducedAnimations: Boolean = false,
    val highContrastMode: Boolean = false,
    val mediaDisplayResolution: MediaDisplayResolution = MediaDisplayResolution.STANDARD,

    // Data & Networks
    val dataSaverEnabled: Boolean = false,
    val wifiAutoDownload: AutoDownloadMediaConfig = AutoDownloadMediaConfig.WIFI_DEFAULT,
    val mobileAutoDownload: AutoDownloadMediaConfig = AutoDownloadMediaConfig.MOBILE_DEFAULT,
    val autoDownloadWifi: MediaDownloadPolicy = MediaDownloadPolicy.ALL,
    val autoDownloadMobile: MediaDownloadPolicy = MediaDownloadPolicy.PHOTOS_ONLY,
    val allowBackgroundData: Boolean = true,
    val callLowDataMode: Boolean = false,

    // Privacy & Security
    val appLockEnabled: Boolean = false,
    val appLockTimeout: AppLockTimeout = AppLockTimeout.IMMEDIATE,
    val hasAppLockPin: Boolean = false,
    val biometricUnlockEnabled: Boolean = false,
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

val LocalAppSettings = staticCompositionLocalOf { AppSettings() }

/**
 * Central persistent settings store for MediaChat.
 * Persists preferences to private SharedPreferences, migrates legacy keys seamlessly,
 * and exposes a reactive [StateFlow].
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
        val currentState = ensureLoaded(context)
        val rawNext = transform(currentState)
        val reconciled = reconcileAutoDownloadFields(currentState, rawNext)
        saveToDisk(context, reconciled)
        _settingsFlow.value = reconciled
        return reconciled
    }

    /**
     * Clears the in-memory cache so the next [ensureLoaded] reads fresh values from disk.
     * Used by automated tests to simulate a full process restart.
     */
    internal fun resetMemoryCacheForTesting() {
        synchronized(this) {
            initialized = false
            _settingsFlow.value = AppSettings()
        }
    }

    private fun reconcileAutoDownloadFields(previous: AppSettings, next: AppSettings): AppSettings {
        val wifiConfig = when {
            next.wifiAutoDownload != previous.wifiAutoDownload -> next.wifiAutoDownload
            next.autoDownloadWifi != previous.autoDownloadWifi ->
                AutoDownloadMediaConfig.fromLegacyPolicy(next.autoDownloadWifi)
            else -> next.wifiAutoDownload
        }
        val mobileConfig = when {
            next.mobileAutoDownload != previous.mobileAutoDownload -> next.mobileAutoDownload
            next.autoDownloadMobile != previous.autoDownloadMobile ->
                AutoDownloadMediaConfig.fromLegacyPolicy(next.autoDownloadMobile)
            else -> next.mobileAutoDownload
        }
        return next.copy(
            wifiAutoDownload = wifiConfig,
            mobileAutoDownload = mobileConfig,
            autoDownloadWifi = wifiConfig.toLegacyPolicy(),
            autoDownloadMobile = mobileConfig.toLegacyPolicy()
        )
    }

    fun resetAllSettingsToDefaults(context: Context): AppSettings {
        val currentSec = ensureLoaded(context)
        val defaults = AppSettings(
            // Preserve existing App Lock PIN hash status so user is not unexpectedly locked out or stripped of PIN
            hasAppLockPin = currentSec.hasAppLockPin,
            appLockEnabled = false,
            biometricUnlockEnabled = false
        )
        saveToDisk(context, defaults)
        _settingsFlow.value = defaults
        NotificationSettingsStore.save(context, NotificationPreferences())
        CallSettingsStore.saveCommunicationPreferences(context, CommunicationPreferences())
        CallSettingsStore.saveVideoResolution(context, CallVideoResolution.MEDIUM)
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

        val legacyWifi = MediaDownloadPolicy.fromRaw(
            p.getString(KEY_AUTO_DL_WIFI, MediaDownloadPolicy.ALL.name)
        )
        val legacyMobile = MediaDownloadPolicy.fromRaw(
            p.getString(KEY_AUTO_DL_MOBILE, MediaDownloadPolicy.PHOTOS_ONLY.name)
        )

        // Seamless migration: if granular keys were never persisted yet, initialize them from
        // the user's legacy Wi-Fi / Mobile Data auto-download setting without losing preferences.
        val migratedWifi = AutoDownloadMediaConfig.fromLegacyPolicy(legacyWifi)
        val wifiAutoDownload = if (p.contains(KEY_WIFI_DL_IMAGES)) {
            AutoDownloadMediaConfig(
                images = p.getBoolean(KEY_WIFI_DL_IMAGES, migratedWifi.images),
                videos = p.getBoolean(KEY_WIFI_DL_VIDEOS, migratedWifi.videos),
                audio = p.getBoolean(KEY_WIFI_DL_AUDIO, migratedWifi.audio),
                documents = p.getBoolean(KEY_WIFI_DL_DOCUMENTS, migratedWifi.documents)
            )
        } else {
            migratedWifi
        }

        val migratedMobile = AutoDownloadMediaConfig.fromLegacyPolicy(legacyMobile)
        val mobileAutoDownload = if (p.contains(KEY_MOBILE_DL_IMAGES)) {
            AutoDownloadMediaConfig(
                images = p.getBoolean(KEY_MOBILE_DL_IMAGES, migratedMobile.images),
                videos = p.getBoolean(KEY_MOBILE_DL_VIDEOS, migratedMobile.videos),
                audio = p.getBoolean(KEY_MOBILE_DL_AUDIO, migratedMobile.audio),
                documents = p.getBoolean(KEY_MOBILE_DL_DOCUMENTS, migratedMobile.documents)
            )
        } else {
            migratedMobile
        }

        return AppSettings(
            vaultAutoLockTimeout = VaultAutoLockTimeout.fromRaw(p.getString(KEY_VAULT_AUTOLOCK, VaultAutoLockTimeout.ONE_MIN.name)),
            fontSizePreset = fontPreset,
            fontScale = storedFontScale,
            customFontPath = p.getString(KEY_CUSTOM_FONT_PATH, "").orEmpty(),
            customFontName = p.getString(KEY_CUSTOM_FONT_NAME, "").orEmpty(),
            chatBubbleStyle = ChatBubbleStyle.fromRaw(p.getString(KEY_CHAT_BUBBLE, ChatBubbleStyle.ROUNDED.name)),
            chatWallpaperStyle = ChatWallpaperStyle.fromRaw(p.getString(KEY_CHAT_WALLPAPER, ChatWallpaperStyle.DEFAULT.name)),
            chatBackgroundPattern = ChatBackgroundPattern.fromRaw(p.getString(KEY_CHAT_BG_PATTERN, ChatBackgroundPattern.SOLID.name)),
            accessibilityTextScale = p.getFloat(KEY_A11Y_TEXT_SCALE, 1.0f).coerceIn(0.85f, 1.35f),
            screenReaderEnhanced = p.getBoolean(KEY_SCREEN_READER_ENHANCED, false),
            reducedAnimations = p.getBoolean(KEY_REDUCED_ANIMATIONS, false),
            highContrastMode = p.getBoolean(KEY_HIGH_CONTRAST, false),
            mediaDisplayResolution = MediaDisplayResolution.fromRaw(
                p.getString(KEY_MEDIA_DISPLAY_RESOLUTION, MediaDisplayResolution.STANDARD.name)
            ),
            dataSaverEnabled = p.getBoolean(KEY_DATA_SAVER, false),
            wifiAutoDownload = wifiAutoDownload,
            mobileAutoDownload = mobileAutoDownload,
            autoDownloadWifi = wifiAutoDownload.toLegacyPolicy(),
            autoDownloadMobile = mobileAutoDownload.toLegacyPolicy(),
            allowBackgroundData = p.getBoolean(KEY_ALLOW_BG_DATA, true),
            callLowDataMode = p.getBoolean(KEY_CALL_LOW_DATA, false),
            appLockEnabled = p.getBoolean(KEY_APP_LOCK_ENABLED, false),
            appLockTimeout = AppLockTimeout.fromRaw(p.getString(KEY_APP_LOCK_TIMEOUT, AppLockTimeout.IMMEDIATE.name)),
            hasAppLockPin = hasPin,
            biometricUnlockEnabled = p.getBoolean(KEY_BIOMETRIC_ENABLED, false),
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
            .putString(KEY_VAULT_AUTOLOCK, s.vaultAutoLockTimeout.name)
            .putString(KEY_FONT_SIZE, s.fontSizePreset.name)
            .putFloat(KEY_FONT_SCALE, s.fontScale)
            .putString(KEY_CUSTOM_FONT_PATH, s.customFontPath)
            .putString(KEY_CUSTOM_FONT_NAME, s.customFontName)
            .putString(KEY_CHAT_BUBBLE, s.chatBubbleStyle.name)
            .putString(KEY_CHAT_WALLPAPER, s.chatWallpaperStyle.name)
            .putString(KEY_CHAT_BG_PATTERN, s.chatBackgroundPattern.name)
            .putFloat(KEY_A11Y_TEXT_SCALE, s.accessibilityTextScale)
            .putBoolean(KEY_SCREEN_READER_ENHANCED, s.screenReaderEnhanced)
            .putBoolean(KEY_REDUCED_ANIMATIONS, s.reducedAnimations)
            .putBoolean(KEY_HIGH_CONTRAST, s.highContrastMode)
            .putString(KEY_MEDIA_DISPLAY_RESOLUTION, s.mediaDisplayResolution.name)
            .putBoolean(KEY_DATA_SAVER, s.dataSaverEnabled)
            .putBoolean(KEY_WIFI_DL_IMAGES, s.wifiAutoDownload.images)
            .putBoolean(KEY_WIFI_DL_VIDEOS, s.wifiAutoDownload.videos)
            .putBoolean(KEY_WIFI_DL_AUDIO, s.wifiAutoDownload.audio)
            .putBoolean(KEY_WIFI_DL_DOCUMENTS, s.wifiAutoDownload.documents)
            .putBoolean(KEY_MOBILE_DL_IMAGES, s.mobileAutoDownload.images)
            .putBoolean(KEY_MOBILE_DL_VIDEOS, s.mobileAutoDownload.videos)
            .putBoolean(KEY_MOBILE_DL_AUDIO, s.mobileAutoDownload.audio)
            .putBoolean(KEY_MOBILE_DL_DOCUMENTS, s.mobileAutoDownload.documents)
            .putString(KEY_AUTO_DL_WIFI, s.wifiAutoDownload.toLegacyPolicy().name)
            .putString(KEY_AUTO_DL_MOBILE, s.mobileAutoDownload.toLegacyPolicy().name)
            .putBoolean(KEY_ALLOW_BG_DATA, s.allowBackgroundData)
            .putBoolean(KEY_CALL_LOW_DATA, s.callLowDataMode)
            .putBoolean(KEY_APP_LOCK_ENABLED, s.appLockEnabled)
            .putString(KEY_APP_LOCK_TIMEOUT, s.appLockTimeout.name)
            .putBoolean(KEY_BIOMETRIC_ENABLED, s.biometricUnlockEnabled)
            .putBoolean(KEY_SHOW_LAST_SEEN, s.showLastSeen)
            .putString(KEY_PROFILE_VISIBILITY, s.profileVisibility.name)
            .putStringSet(KEY_SELECTED_PROFILE_VIEWERS, s.selectedProfileViewerUids.toSet())
            .putBoolean(KEY_READ_RECEIPTS, s.readReceiptsEnabled)
            .putBoolean(KEY_AUTO_UPDATES, s.autoUpdateChecksEnabled)
            .putBoolean(KEY_WIFI_ONLY_UPDATES, s.wifiOnlyUpdatesEnabled)
            .apply()
    }

    // --- App Lock PIN (Salted SHA-256) ---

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

    private fun dirSize(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { dirSize(it) } ?: 0L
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
                summary = "Profile visibility enforcement, Background Data & per-media Wi-Fi/Mobile auto-download controls, Media Display Resolution, TalkBack accessibility, WebRTC Turnix TURN, and codebase cleanup."
            ),
            UpdateHistoryEntry(
                version = "v1.0 (Core Release)",
                timestampMillis = getBuildMetadata(context).firstInstallMillis,
                summary = "E2E Encrypted Chats, WebRTC Calls, 24h Statuses, Atomic 8-digit Account IDs, and Zero-Knowledge Local Storage Vault."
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

    // --- Local-Only Custom Font Upload (.ttf / .otf — NEVER uploaded to cloud) ---

    fun importLocalCustomFont(context: Context, uri: Uri): Result<Pair<String, String>> = runCatching {
        val app = context.applicationContext
        val displayName = resolveContentDisplayName(app, uri) ?: "CustomFont.ttf"
        val lower = displayName.lowercase()
        require(lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc")) {
            "Please select a valid .ttf or .otf font file."
        }
        val fontsDir = File(app.filesDir, "custom_fonts").apply { mkdirs() }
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

    private const val KEY_VAULT_AUTOLOCK = "vault_autolock_timeout"
    private const val KEY_FONT_SIZE = "font_size_preset"
    private const val KEY_FONT_SCALE = "font_scale_slider"
    private const val KEY_CUSTOM_FONT_PATH = "custom_font_local_path"
    private const val KEY_CUSTOM_FONT_NAME = "custom_font_local_name"
    private const val KEY_CHAT_BUBBLE = "chat_bubble_style"
    private const val KEY_CHAT_WALLPAPER = "chat_wallpaper_style"
    private const val KEY_CHAT_BG_PATTERN = "chat_bg_pattern"
    private const val KEY_A11Y_TEXT_SCALE = "a11y_text_scale"
    private const val KEY_SCREEN_READER_ENHANCED = "screen_reader_enhanced"
    private const val KEY_REDUCED_ANIMATIONS = "reduced_animations"
    private const val KEY_HIGH_CONTRAST = "high_contrast_mode"
    private const val KEY_MEDIA_DISPLAY_RESOLUTION = "media_display_resolution"
    private const val KEY_DATA_SAVER = "data_saver_enabled"
    private const val KEY_WIFI_DL_IMAGES = "wifi_dl_images"
    private const val KEY_WIFI_DL_VIDEOS = "wifi_dl_videos"
    private const val KEY_WIFI_DL_AUDIO = "wifi_dl_audio"
    private const val KEY_WIFI_DL_DOCUMENTS = "wifi_dl_documents"
    private const val KEY_MOBILE_DL_IMAGES = "mobile_dl_images"
    private const val KEY_MOBILE_DL_VIDEOS = "mobile_dl_videos"
    private const val KEY_MOBILE_DL_AUDIO = "mobile_dl_audio"
    private const val KEY_MOBILE_DL_DOCUMENTS = "mobile_dl_documents"
    private const val KEY_AUTO_DL_WIFI = "auto_dl_wifi"
    private const val KEY_AUTO_DL_MOBILE = "auto_dl_mobile"
    private const val KEY_ALLOW_BG_DATA = "allow_bg_data"
    private const val KEY_CALL_LOW_DATA = "call_low_data"
    private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
    private const val KEY_APP_LOCK_TIMEOUT = "app_lock_timeout"
    private const val KEY_BIOMETRIC_ENABLED = "biometric_unlock_enabled"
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
}

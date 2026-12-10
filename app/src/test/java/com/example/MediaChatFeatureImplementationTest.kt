package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.friends.ChatMessageType
import com.example.friends.DecryptedChatMessage
import com.example.friends.MessageDeliveryStatus
import com.example.friends.UserDirectoryEntry
import com.example.friends.UserPresence
import com.example.settings.ActiveNetworkKind
import com.example.settings.AppSettings
import com.example.settings.AppSettingsStore
import com.example.settings.AutoDownloadMediaConfig
import com.example.settings.BackgroundDataPolicy
import com.example.settings.DeviceNetworkState
import com.example.settings.MediaAutoDownloadPolicy
import com.example.settings.MediaDisplayResolution
import com.example.settings.MediaDownloadPolicy
import com.example.settings.MediaResolutionPolicy
import com.example.settings.ProfileVisibility
import com.example.settings.ProfileVisibilityPolicy
import com.example.ui.AccessibilityDescriptions
import com.example.vault.VaultCategory
import com.example.vault.VaultFileItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaChatFeatureImplementationTest {

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("tasksync_app_settings_v2", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        AppSettingsStore.resetMemoryCacheForTesting()
        BackgroundDataPolicy.networkStateProvider = BackgroundDataPolicy::readDeviceNetworkState
    }

    @After
    fun tearDown() {
        BackgroundDataPolicy.networkStateProvider = BackgroundDataPolicy::readDeviceNetworkState
        AppSettingsStore.resetMemoryCacheForTesting()
    }

    // -------------------------------------------------------------------------
    // A. Profile Visibility (Everyone / Mutual Friends / Selected Users)
    // -------------------------------------------------------------------------

    @Test
    fun profileVisibility_enforcesEveryoneMutualAndSelectedUsersRules() {
        val owner = "uid_owner"
        val friendAllowed = "uid_friend_1"
        val friendNotSelected = "uid_friend_2"
        val stranger = "uid_stranger"

        // Everyone: owner, friends, and strangers can view
        assertTrue(
            ProfileVisibilityPolicy.canViewProfile(
                viewerUid = stranger,
                targetUid = owner,
                visibility = ProfileVisibility.EVERYONE,
                isMutualFriend = false,
                selectedViewerUids = emptyList()
            )
        )

        // Mutual Friends: owner & mutual friend allowed; stranger denied
        assertTrue(
            ProfileVisibilityPolicy.canViewProfile(
                viewerUid = owner,
                targetUid = owner,
                visibility = ProfileVisibility.MUTUAL_FRIENDS,
                isMutualFriend = false,
                selectedViewerUids = emptyList()
            )
        )
        assertTrue(
            ProfileVisibilityPolicy.canViewProfile(
                viewerUid = friendAllowed,
                targetUid = owner,
                visibility = ProfileVisibility.MUTUAL_FRIENDS,
                isMutualFriend = true,
                selectedViewerUids = emptyList()
            )
        )
        assertFalse(
            ProfileVisibilityPolicy.canViewProfile(
                viewerUid = stranger,
                targetUid = owner,
                visibility = ProfileVisibility.MUTUAL_FRIENDS,
                isMutualFriend = false,
                selectedViewerUids = emptyList()
            )
        )

        // Selected Users: only owner & specifically chosen UIDs allowed
        val selected = listOf(friendAllowed)
        assertTrue(
            ProfileVisibilityPolicy.canViewProfile(
                viewerUid = owner,
                targetUid = owner,
                visibility = ProfileVisibility.SELECTED_FRIENDS,
                isMutualFriend = false,
                selectedViewerUids = selected
            )
        )
        assertTrue(
            ProfileVisibilityPolicy.canViewProfile(
                viewerUid = friendAllowed,
                targetUid = owner,
                visibility = ProfileVisibility.SELECTED_FRIENDS,
                isMutualFriend = true,
                selectedViewerUids = selected
            )
        )
        assertFalse(
            ProfileVisibilityPolicy.canViewProfile(
                viewerUid = friendNotSelected,
                targetUid = owner,
                visibility = ProfileVisibility.SELECTED_FRIENDS,
                isMutualFriend = true,
                selectedViewerUids = selected
            )
        )
        assertFalse(
            ProfileVisibilityPolicy.canViewProfile(
                viewerUid = stranger,
                targetUid = owner,
                visibility = ProfileVisibility.SELECTED_FRIENDS,
                isMutualFriend = false,
                selectedViewerUids = selected
            )
        )
    }

    @Test
    fun profileVisibility_directoryAndPresenceChecksFilterUnauthorizedViewers() {
        val entry = UserDirectoryEntry(
            handle = "12345678",
            uid = "uid_owner",
            displayName = "Owner",
            profileVisibility = ProfileVisibility.SELECTED_FRIENDS.name,
            selectedProfileViewerUids = listOf("uid_chosen")
        )
        assertTrue(ProfileVisibilityPolicy.canViewDirectoryEntry("uid_owner", entry, isMutualFriend = false))
        assertTrue(ProfileVisibilityPolicy.canViewDirectoryEntry("uid_chosen", entry, isMutualFriend = true))
        assertFalse(ProfileVisibilityPolicy.canViewDirectoryEntry("uid_other_friend", entry, isMutualFriend = true))

        val presenceViewers = ProfileVisibilityPolicy.computePresenceViewerUids(
            ownerUid = "uid_owner",
            visibility = ProfileVisibility.SELECTED_FRIENDS,
            friendUids = listOf("uid_chosen", "uid_other_friend"),
            selectedViewerUids = listOf("uid_chosen", "uid_owner", " ")
        )
        assertEquals(listOf("uid_owner", "uid_chosen"), presenceViewers)

        val presence = UserPresence(
            uid = "uid_owner",
            online = true,
            profileVisibility = ProfileVisibility.SELECTED_FRIENDS.name,
            viewerUids = presenceViewers
        )
        assertTrue(ProfileVisibilityPolicy.canViewPresence("uid_chosen", presence, isMutualFriend = true))
        assertFalse(ProfileVisibilityPolicy.canViewPresence("uid_other_friend", presence, isMutualFriend = true))
    }

    // -------------------------------------------------------------------------
    // B. Background Data Policy
    // -------------------------------------------------------------------------

    @Test
    fun backgroundDataPolicy_respectsToggleOfflineAndAndroidDataSaver() {
        val allowedSettings = AppSettings(allowBackgroundData = true)
        val restrictedSettings = AppSettings(allowBackgroundData = false)

        val wifiState = DeviceNetworkState(ActiveNetworkKind.WIFI_OR_UNMETERED, isAndroidBackgroundDataRestricted = false)
        val mobileNormal = DeviceNetworkState(ActiveNetworkKind.MOBILE_OR_METERED, isAndroidBackgroundDataRestricted = false)
        val mobileAndroidSaver = DeviceNetworkState(ActiveNetworkKind.MOBILE_OR_METERED, isAndroidBackgroundDataRestricted = true)
        val offlineState = DeviceNetworkState(ActiveNetworkKind.OFFLINE, isAndroidBackgroundDataRestricted = false)

        assertTrue(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(allowedSettings, wifiState))
        assertTrue(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(allowedSettings, mobileNormal))
        assertFalse(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(allowedSettings, mobileAndroidSaver))
        assertFalse(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(allowedSettings, offlineState))

        // When user turns Background Data OFF, non-essential background work is blocked on every network
        assertFalse(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(restrictedSettings, wifiState))
        assertFalse(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(restrictedSettings, mobileNormal))
    }

    // -------------------------------------------------------------------------
    // C. Screen Reader / TalkBack Accessibility Descriptions
    // -------------------------------------------------------------------------

    @Test
    fun accessibilityDescriptions_generatesClearChatAndVaultSpokenSummaries() {
        val photoMsg = DecryptedChatMessage(
            id = "m1",
            chatId = "chat_owner_friend",
            senderUid = "uid_friend",
            senderName = "Maya",
            plaintext = "Sunset at the beach",
            encryptionMode = "AES-256-GCM",
            timestampMillis = 1_700_000_000_000L,
            isMine = false,
            deliveryStatus = MessageDeliveryStatus.DELIVERED,
            messageType = ChatMessageType.IMAGE,
            attachmentName = "beach.jpg",
            attachmentSizeBytes = 204_800L
        )
        val notDownloaded = AccessibilityDescriptions.chatMessageSummary(
            message = photoMsg,
            timeText = "6:45 PM",
            isDownloaded = false,
            downloadProgressPercent = null
        )
        assertTrue(notDownloaded.contains("Maya"))
        assertTrue(notDownloaded.contains("Photo beach.jpg"))
        assertTrue(notDownloaded.contains("not downloaded, double tap to download"))
        assertTrue(notDownloaded.contains("Caption: Sunset at the beach"))

        val downloaded = AccessibilityDescriptions.chatMessageSummary(
            message = photoMsg,
            timeText = "6:45 PM",
            isDownloaded = true,
            downloadProgressPercent = null
        )
        assertTrue(downloaded.contains("downloaded, double tap to open"))

        val vaultItem = VaultFileItem(
            id = "v1",
            originalName = "passport.pdf",
            mimeType = "application/pdf",
            category = VaultCategory.DOCUMENTS,
            sizeBytes = 512_000L,
            encryptedFileName = "v1.enc",
            addedAtMillis = 1_700_000_000_000L
        )
        val vaultSummary = AccessibilityDescriptions.vaultFileSummary(vaultItem, selected = true)
        assertTrue(vaultSummary.startsWith("Selected."))
        assertTrue(vaultSummary.contains("passport.pdf"))
        assertTrue(vaultSummary.contains("encrypted in private Vault"))
    }

    // -------------------------------------------------------------------------
    // D. Media Display Resolution (Low / Medium / High)
    // -------------------------------------------------------------------------

    @Test
    fun mediaDisplayResolution_mapsLowMediumHighAndLegacyRawValuesCorrectly() {
        assertEquals("Low", MediaDisplayResolution.DATA_SAVER.label)
        assertEquals("Medium", MediaDisplayResolution.STANDARD.label)
        assertEquals("High", MediaDisplayResolution.HIGH.label)

        assertEquals(MediaDisplayResolution.DATA_SAVER, MediaDisplayResolution.fromRaw("LOW"))
        assertEquals(MediaDisplayResolution.DATA_SAVER, MediaDisplayResolution.fromRaw("DATA_SAVER"))
        assertEquals(MediaDisplayResolution.STANDARD, MediaDisplayResolution.fromRaw("MEDIUM"))
        assertEquals(MediaDisplayResolution.STANDARD, MediaDisplayResolution.fromRaw("STANDARD"))
        assertEquals(MediaDisplayResolution.HIGH, MediaDisplayResolution.fromRaw("HIGH"))

        assertEquals(480, MediaResolutionPolicy.imagePreviewMaxPx(MediaDisplayResolution.DATA_SAVER))
        assertEquals(1080, MediaResolutionPolicy.imagePreviewMaxPx(MediaDisplayResolution.STANDARD))
        assertEquals(2048, MediaResolutionPolicy.imagePreviewMaxPx(MediaDisplayResolution.HIGH))

        assertEquals(360, MediaResolutionPolicy.videoThumbnailMaxPx(MediaDisplayResolution.DATA_SAVER))
        assertEquals(720, MediaResolutionPolicy.videoThumbnailMaxPx(MediaDisplayResolution.STANDARD))
        assertEquals(1280, MediaResolutionPolicy.videoThumbnailMaxPx(MediaDisplayResolution.HIGH))

        assertEquals(480 to 854, MediaResolutionPolicy.maxVideoPlaybackDimensions(MediaDisplayResolution.DATA_SAVER))
        assertEquals(1080 to 1920, MediaResolutionPolicy.maxVideoPlaybackDimensions(MediaDisplayResolution.STANDARD))
        assertNull(MediaResolutionPolicy.maxVideoPlaybackDimensions(MediaDisplayResolution.HIGH))
    }

    // -------------------------------------------------------------------------
    // E & F. Wi-Fi & Mobile Data Granular Auto-Download
    // -------------------------------------------------------------------------

    @Test
    fun mediaAutoDownloadPolicy_enforcesIndependentPerMediaTypeOnWifiAndMobileData() {
        val settings = AppSettings(
            dataSaverEnabled = false,
            wifiAutoDownload = AutoDownloadMediaConfig(
                images = true,
                videos = false,
                audio = true,
                documents = false
            ),
            mobileAutoDownload = AutoDownloadMediaConfig(
                images = false,
                videos = false,
                audio = true,
                documents = true
            )
        )

        val wifi = DeviceNetworkState(ActiveNetworkKind.WIFI_OR_UNMETERED, isAndroidBackgroundDataRestricted = false)
        val mobile = DeviceNetworkState(ActiveNetworkKind.MOBILE_OR_METERED, isAndroidBackgroundDataRestricted = false)
        val mobileRestricted = DeviceNetworkState(ActiveNetworkKind.MOBILE_OR_METERED, isAndroidBackgroundDataRestricted = true)
        val offline = DeviceNetworkState(ActiveNetworkKind.OFFLINE, isAndroidBackgroundDataRestricted = false)

        // Wi-Fi checks
        assertTrue(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.IMAGE, wifi))
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.VIDEO, wifi))
        assertTrue(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.AUDIO, wifi))
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.DOCUMENT, wifi))
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.TEXT, wifi))

        // Mobile Data checks (independent from Wi-Fi)
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.IMAGE, mobile))
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.VIDEO, mobile))
        assertTrue(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.AUDIO, mobile))
        assertTrue(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.DOCUMENT, mobile))

        // Android OS Data Saver blocks mobile auto-download even for enabled media types
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.AUDIO, mobileRestricted))
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.DOCUMENT, mobileRestricted))

        // In-app Data Saver blocks mobile auto-download but preserves Wi-Fi preferences
        val dataSaverOn = settings.copy(dataSaverEnabled = true)
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(dataSaverOn, ChatMessageType.AUDIO, mobile))
        assertTrue(MediaAutoDownloadPolicy.evaluateAutoDownload(dataSaverOn, ChatMessageType.IMAGE, wifi))

        // Offline blocks all automatic downloads
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(settings, ChatMessageType.IMAGE, offline))
    }

    // -------------------------------------------------------------------------
    // Settings Persistence & Legacy Migration
    // -------------------------------------------------------------------------

    @Test
    fun appSettingsStore_persistsAndRestoresAllNewSettingsAcrossSimulatedRestart() {
        val customWifi = AutoDownloadMediaConfig(images = true, videos = false, audio = true, documents = true)
        val customMobile = AutoDownloadMediaConfig(images = false, videos = false, audio = true, documents = false)

        AppSettingsStore.update(context) {
            it.copy(
                profileVisibility = ProfileVisibility.SELECTED_FRIENDS,
                selectedProfileViewerUids = setOf("uid_alpha", "uid_beta"),
                allowBackgroundData = false,
                screenReaderEnhanced = true,
                mediaDisplayResolution = MediaDisplayResolution.DATA_SAVER,
                wifiAutoDownload = customWifi,
                mobileAutoDownload = customMobile
            )
        }

        // Simulate full process restart by clearing in-memory cache
        AppSettingsStore.resetMemoryCacheForTesting()
        val restored = AppSettingsStore.ensureLoaded(context)

        assertEquals(ProfileVisibility.SELECTED_FRIENDS, restored.profileVisibility)
        assertEquals(setOf("uid_alpha", "uid_beta"), restored.selectedProfileViewerUids)
        assertFalse(restored.allowBackgroundData)
        assertTrue(restored.screenReaderEnhanced)
        assertEquals(MediaDisplayResolution.DATA_SAVER, restored.mediaDisplayResolution)
        assertEquals(customWifi, restored.wifiAutoDownload)
        assertEquals(customMobile, restored.mobileAutoDownload)
    }

    @Test
    fun appSettingsStore_migratesLegacyAutoDownloadPoliciesWithoutLosingPreferences() {
        val prefs = context.getSharedPreferences("tasksync_app_settings_v2", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("auto_dl_wifi", MediaDownloadPolicy.PHOTOS_ONLY.name)
            .putString("auto_dl_mobile", MediaDownloadPolicy.NEVER.name)
            .putString("profile_visibility", "SELECTED_USERS")
            .putString("media_display_resolution", "LOW")
            .commit()

        AppSettingsStore.resetMemoryCacheForTesting()
        val migrated = AppSettingsStore.ensureLoaded(context)

        assertEquals(
            AutoDownloadMediaConfig(images = true, videos = false, audio = false, documents = false),
            migrated.wifiAutoDownload
        )
        assertEquals(
            AutoDownloadMediaConfig(images = false, videos = false, audio = false, documents = false),
            migrated.mobileAutoDownload
        )
        assertEquals(ProfileVisibility.SELECTED_FRIENDS, migrated.profileVisibility)
        assertEquals(MediaDisplayResolution.DATA_SAVER, migrated.mediaDisplayResolution)
    }
}

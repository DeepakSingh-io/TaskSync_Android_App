package com.example

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.friends.CallAudioRoute
import com.example.friends.CallAudioRoutingPolicy
import com.example.friends.CallSettingsStore
import com.example.friends.CallType
import com.example.friends.ChatMessageType
import com.example.friends.CommunicationPreferences
import com.example.friends.DecryptedChatMessage
import com.example.friends.MessageDeliveryStatus
import com.example.notifications.NotificationPreferences
import com.example.notifications.NotificationSettingsStore
import com.example.notifications.SocialNotificationHelper
import com.example.settings.ActiveNetworkKind
import com.example.settings.AppSettings
import com.example.settings.AppSettingsStore
import com.example.settings.BackgroundDataPolicy
import com.example.settings.DeviceNetworkState
import com.example.settings.MediaAutoDownloadPolicy
import com.example.settings.MediaDisplayBounds
import com.example.ui.AccessibilityDescriptions
import com.example.vault.VaultCategory
import com.example.vault.VaultFileItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaChatFeatureImplementationTest {

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        listOf(
            "tasksync_app_settings_v2",
            "task_sync_call_settings",
            "task_sync_notification_settings"
        ).forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        AppSettingsStore.resetMemoryCacheForTesting()
        BackgroundDataPolicy.networkStateProvider = BackgroundDataPolicy::readDeviceNetworkState
    }

    @After
    fun tearDown() {
        BackgroundDataPolicy.networkStateProvider = BackgroundDataPolicy::readDeviceNetworkState
        AppSettingsStore.resetMemoryCacheForTesting()
    }

    // -------------------------------------------------------------------------
    // 1. Calls Settings: Audio Speaker Routing + Headset Respect + Video Camera + Alerts
    // -------------------------------------------------------------------------

    @Test
    fun callPreferences_haveExpectedDefaultsAndPersistCleanly() {
        val defaults = CallSettingsStore.loadCommunicationPreferences(context)
        assertTrue(defaults.startAudioOnSpeaker)
        assertTrue(defaults.startVideoWithCameraEnabled)
        assertTrue(defaults.allowIncomingCalls)
        assertTrue(defaults.vibrateOnIncomingCall)

        val notifDefaults = NotificationSettingsStore.load(context)
        assertTrue(notifDefaults.incomingCallAlerts)

        CallSettingsStore.saveCommunicationPreferences(
            context,
            defaults.copy(
                startAudioOnSpeaker = false,
                startVideoWithCameraEnabled = false,
                allowIncomingCalls = false
            )
        )
        val restored = CallSettingsStore.loadCommunicationPreferences(context)
        assertFalse(restored.startAudioOnSpeaker)
        assertFalse(restored.startVideoWithCameraEnabled)
        assertFalse(restored.allowIncomingCalls)
    }

    @Test
    fun callAudioRoutingPolicy_defaultsAudioCallsToSpeaker_andRespectsBluetoothAndWiredHeadsets() {
        val internalOnly = listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val withBluetoothSco = internalOnly + AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        val withBleHeadset = internalOnly + AudioDeviceInfo.TYPE_BLE_HEADSET
        val withWiredHeadset = internalOnly + AudioDeviceInfo.TYPE_WIRED_HEADSET
        val withUsbHeadset = internalOnly + AudioDeviceInfo.TYPE_USB_HEADSET

        // Audio call with speaker ON (default) and no external device -> speakerphone
        assertTrue(
            CallAudioRoutingPolicy.resolveInitialSpeakerOn(
                isVideoCall = false,
                startAudioOnSpeaker = true,
                availableDeviceTypes = internalOnly
            )
        )
        assertEquals(
            CallAudioRoute.SPEAKER,
            CallAudioRoutingPolicy.resolveTargetRoute(
                speakerOn = true,
                userManuallyOverrodeSpeaker = false,
                availableDeviceTypes = internalOnly
            )
        )

        // Audio call with speaker OFF and no external device -> earpiece
        assertFalse(
            CallAudioRoutingPolicy.resolveInitialSpeakerOn(
                isVideoCall = false,
                startAudioOnSpeaker = false,
                availableDeviceTypes = internalOnly
            )
        )
        assertEquals(
            CallAudioRoute.EARPIECE,
            CallAudioRoutingPolicy.resolveTargetRoute(
                speakerOn = false,
                userManuallyOverrodeSpeaker = false,
                availableDeviceTypes = internalOnly
            )
        )

        // Bluetooth SCO, BLE headset, wired headset, USB headset -> NEVER force speakerphone
        listOf(withBluetoothSco, withBleHeadset, withWiredHeadset, withUsbHeadset).forEach { devices ->
            assertFalse(
                CallAudioRoutingPolicy.resolveInitialSpeakerOn(
                    isVideoCall = false,
                    startAudioOnSpeaker = true,
                    availableDeviceTypes = devices
                )
            )
            assertFalse(
                CallAudioRoutingPolicy.resolveInitialSpeakerOn(
                    isVideoCall = true,
                    startAudioOnSpeaker = true,
                    availableDeviceTypes = devices
                )
            )
            assertEquals(
                CallAudioRoute.EXTERNAL_HEADSET,
                CallAudioRoutingPolicy.resolveTargetRoute(
                    speakerOn = true,
                    userManuallyOverrodeSpeaker = false,
                    availableDeviceTypes = devices
                )
            )
        }

        // Explicit manual user tap on in-call speaker button overrides external headset when requested
        assertEquals(
            CallAudioRoute.SPEAKER,
            CallAudioRoutingPolicy.resolveTargetRoute(
                speakerOn = true,
                userManuallyOverrodeSpeaker = true,
                availableDeviceTypes = withBluetoothSco
            )
        )
    }

    @Test
    fun incomingCallAlerts_buildsCallStyleNotificationWhenEnabledAndSuppressesWhenDisabled() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Default ON -> builds notification
        val enabledNotif = SocialNotificationHelper.buildIncomingCallNotification(
            context = context,
            callId = "call_alert_1",
            callerUid = "uid_caller",
            callerName = "Maya",
            callType = CallType.AUDIO
        )
        assertNotNull(enabledNotif)

        // Turning off incoming call alerts suppresses notification
        NotificationSettingsStore.save(
            context,
            NotificationPreferences(incomingCallAlerts = false)
        )
        val disabledNotif = SocialNotificationHelper.buildIncomingCallNotification(
            context = context,
            callId = "call_alert_2",
            callerUid = "uid_caller",
            callerName = "Maya",
            callType = CallType.VIDEO
        )
        assertNull(disabledNotif)
    }

    // -------------------------------------------------------------------------
    // 2. Accessibility: Open Android Accessibility Settings Intent
    // -------------------------------------------------------------------------

    @Test
    fun openSystemAccessibilitySettings_launchesIntentWhenResolvable_andHandlesUnresolvableGracefully() {
        val shadowPm = shadowOf(context.packageManager)

        // Unresolvable device (no handler registered) -> returns false without throwing
        assertFalse(AppSettingsStore.openSystemAccessibilitySettings(context))

        // Register Android Accessibility Settings activity handler (with CATEGORY_DEFAULT for resolveActivity)
        val component = ComponentName("com.android.settings", "com.android.settings.Settings\$AccessibilitySettingsActivity")
        val filter = IntentFilter(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        shadowPm.addActivityIfNotPresent(component)
        shadowPm.addIntentFilterForActivity(component, filter)

        assertTrue(AppSettingsStore.openSystemAccessibilitySettings(context))
        val launched = shadowOf(context).nextStartedActivity
        assertNotNull(launched)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, launched.action)
    }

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
    // 3. Data & Networks: Data Saver Behavior, Persistence & Legacy Key Cleanup
    // -------------------------------------------------------------------------

    @Test
    fun dataSaver_enforcesBackgroundDataAutoDownloadAndMediaDisplayBounds() {
        val normal = AppSettings(dataSaverEnabled = false)
        val saver = AppSettings(dataSaverEnabled = true)

        val wifi = DeviceNetworkState(ActiveNetworkKind.WIFI_OR_UNMETERED, isAndroidBackgroundDataRestricted = false)
        val mobile = DeviceNetworkState(ActiveNetworkKind.MOBILE_OR_METERED, isAndroidBackgroundDataRestricted = false)
        val mobileOsSaver = DeviceNetworkState(ActiveNetworkKind.MOBILE_OR_METERED, isAndroidBackgroundDataRestricted = true)
        val offline = DeviceNetworkState(ActiveNetworkKind.OFFLINE, isAndroidBackgroundDataRestricted = false)

        // Background data policy respects offline, Android OS Data Saver, and app Data Saver on mobile
        assertTrue(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(normal, wifi))
        assertTrue(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(normal, mobile))
        assertFalse(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(normal, mobileOsSaver))
        assertFalse(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(normal, offline))
        assertTrue(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(saver, wifi))
        assertFalse(BackgroundDataPolicy.evaluateNonEssentialBackgroundData(saver, mobile))

        // Auto-download policy: Wi-Fi allowed; mobile paused when Data Saver ON or OS Data Saver ON
        assertTrue(MediaAutoDownloadPolicy.evaluateAutoDownload(normal, ChatMessageType.IMAGE, wifi))
        assertTrue(MediaAutoDownloadPolicy.evaluateAutoDownload(normal, ChatMessageType.VIDEO, wifi))
        assertTrue(MediaAutoDownloadPolicy.evaluateAutoDownload(normal, ChatMessageType.IMAGE, mobile))
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(normal, ChatMessageType.VIDEO, mobile))
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(saver, ChatMessageType.IMAGE, mobile))
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(normal, ChatMessageType.IMAGE, mobileOsSaver))
        assertTrue(MediaAutoDownloadPolicy.evaluateAutoDownload(saver, ChatMessageType.IMAGE, wifi))
        assertFalse(MediaAutoDownloadPolicy.evaluateAutoDownload(normal, ChatMessageType.IMAGE, offline))

        // Media display bounds scale down when Data Saver is enabled
        assertEquals(640, MediaDisplayBounds.imagePreviewMaxPx(dataSaverEnabled = true))
        assertEquals(1080, MediaDisplayBounds.imagePreviewMaxPx(dataSaverEnabled = false))
        assertEquals(360, MediaDisplayBounds.videoThumbnailMaxPx(dataSaverEnabled = true))
        assertEquals(720, MediaDisplayBounds.videoThumbnailMaxPx(dataSaverEnabled = false))
        assertEquals(480 to 854, MediaDisplayBounds.maxVideoPlaybackDimensions(dataSaverEnabled = true))
        assertNull(MediaDisplayBounds.maxVideoPlaybackDimensions(dataSaverEnabled = false))
    }

    @Test
    fun appSettingsStore_persistsDataSaverAndPurgesRemovedLegacyKeys() {
        val prefs = context.getSharedPreferences("tasksync_app_settings_v2", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("profile_visibility", "SELECTED_USERS")
            .putString("media_display_resolution", "LOW")
            .putBoolean("allow_bg_data", false)
            .putBoolean("call_low_data", true)
            .putBoolean("screen_reader_enhanced", true)
            .putString("auto_dl_wifi", "PHOTOS_ONLY")
            .putString("auto_dl_mobile", "NEVER")
            .commit()

        AppSettingsStore.resetMemoryCacheForTesting()
        AppSettingsStore.update(context) { it.copy(dataSaverEnabled = true) }

        // Simulate full process restart
        AppSettingsStore.resetMemoryCacheForTesting()
        val restored = AppSettingsStore.ensureLoaded(context)
        assertTrue(restored.dataSaverEnabled)

        // Removed legacy preference keys must be cleaned up on save
        assertFalse(prefs.contains("profile_visibility"))
        assertFalse(prefs.contains("media_display_resolution"))
        assertFalse(prefs.contains("allow_bg_data"))
        assertFalse(prefs.contains("call_low_data"))
        assertFalse(prefs.contains("screen_reader_enhanced"))
        assertFalse(prefs.contains("auto_dl_wifi"))
        assertFalse(prefs.contains("auto_dl_mobile"))
    }
}

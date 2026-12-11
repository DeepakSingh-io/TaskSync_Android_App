package com.example

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.friends.CallVideoResolution
import com.example.friends.CommunicationPreferences
import com.example.settings.AppSettings
import com.example.ui.SettingsAccessibilityPage
import com.example.ui.SettingsCallsPage
import com.example.ui.SettingsDataNetworksPage
import com.example.ui.SettingsPrivacySecurityPage
import com.example.ui.VaultUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsScreenCleanupRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun callsSettings_showsUpgradedDefaultsAndRemovesSilenceUnknownCallers() {
        composeRule.setContent {
            MaterialTheme {
                SettingsCallsPage(
                    communicationPreferences = CommunicationPreferences(),
                    incomingCallAlertsEnabled = true,
                    onUpdateCommunicationPreferences = {},
                    onToggleIncomingCallAlerts = {},
                    onFeedback = {},
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Start audio calls on speaker").assertIsDisplayed()
        composeRule.onNodeWithText("Start video calls with camera ON").assertIsDisplayed()
        composeRule.onNodeWithText("Incoming call alerts").assertIsDisplayed()

        // Default toggles are ON
        composeRule.onNodeWithTag("calls_start_speaker_switch").assertIsOn()
        composeRule.onNodeWithTag("calls_start_camera_on_switch").assertIsOn()
        composeRule.onNodeWithTag("calls_incoming_alerts_switch").assertIsOn()

        // Removed setting is completely absent
        composeRule.onAllNodesWithText("Silence Unknown", substring = true, ignoreCase = true)
            .assertCountEquals(0)
    }

    @Test
    fun accessibilitySettings_showsTextOnlySystemLinkAndRemovesMediaSettings() {
        composeRule.setContent {
            MaterialTheme {
                SettingsAccessibilityPage(
                    appSettings = AppSettings(),
                    onUpdateSettings = {},
                    onRequestResetAllSettings = {},
                    onFeedback = {},
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNode(
            hasTestTag("a11y_open_android_accessibility_settings") and hasClickAction()
        ).assertExists()
        composeRule.onNodeWithText("Open Android Accessibility Settings").assertIsDisplayed()

        // Removed settings are completely absent
        composeRule.onAllNodesWithText("Auto-Compress Chat Media", substring = true, ignoreCase = true)
            .assertCountEquals(0)
        composeRule.onAllNodesWithText("Media Display Resolution", substring = true, ignoreCase = true)
            .assertCountEquals(0)
        composeRule.onAllNodesWithText("Screen Reader Compatibility", substring = true, ignoreCase = true)
            .assertCountEquals(0)
    }

    @Test
    fun dataAndNetworksSettings_showsDataSaverCompressMediaAndVideoResolution() {
        composeRule.setContent {
            MaterialTheme {
                SettingsDataNetworksPage(
                    appSettings = AppSettings(),
                    callVideoResolution = CallVideoResolution.AUTO,
                    onUpdateSettings = {},
                    onSelectCallVideoResolution = {},
                    onFeedback = {},
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("net_data_saver_switch").assertIsDisplayed()
        composeRule.onNodeWithText("Compress Media").assertIsDisplayed()
        composeRule.onNodeWithTag("net_compress_media_switch").assertIsDisplayed()
        composeRule.onNodeWithText("Video Call Resolution", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("call_res_auto").assertIsDisplayed()
        composeRule.onNodeWithTag("call_res_low").assertExists()

        // Removed Data & Networks settings stay absent
        listOf(
            "Background Data",
            "Wi-Fi Auto-Download",
            "Mobile Data Auto-Download",
            "Media Upload Preferences",
            "Use Less Data for Calls",
            "Reset Network Statistics",
            "Android Data Usage Settings"
        ).forEach { removed ->
            composeRule.onAllNodesWithText(removed, substring = true, ignoreCase = true)
                .assertCountEquals(0)
        }
    }

    @Test
    fun privacyAndSecuritySettings_removesProfileVisibilityIdTokenAndAllowedDevices() {
        composeRule.setContent {
            MaterialTheme {
                SettingsPrivacySecurityPage(
                    chatPublicKeyB64 = "test_key",
                    showOnlineStatus = true,
                    blockedUsersCount = 0,
                    appSettings = AppSettings(),
                    vaultState = VaultUiState(),
                    onToggleShowOnlineStatus = {},
                    onOpenPrivateVault = {},
                    onLockVaultNow = {},
                    onOpenBlockedUsers = {},
                    onUpdateSettings = {},
                    onOpenPrivacyPolicy = {},
                    onFeedback = {},
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodes(hasText("Profile Visibility", substring = true, ignoreCase = true))
            .assertCountEquals(0)
        composeRule.onAllNodes(hasText("ID Token", substring = true, ignoreCase = true))
            .assertCountEquals(0)
        composeRule.onAllNodes(hasTestTag("firebase_id_token_card"))
            .assertCountEquals(0)
        composeRule.onAllNodes(hasTestTag("active_sessions_card"))
            .assertCountEquals(0)
        composeRule.onAllNodes(hasText("Active Sessions", substring = true, ignoreCase = true))
            .assertCountEquals(0)
    }
}

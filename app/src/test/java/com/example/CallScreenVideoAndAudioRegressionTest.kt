package com.example

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.friends.CallSession
import com.example.friends.CallStatus
import com.example.friends.CallType
import com.example.friends.LiveCallUiState
import com.example.friends.WebRtcConnectionStatus
import com.example.ui.CallScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class CallScreenVideoAndAudioRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun audioCallScreen_preservesAudioControlsWithoutVideoButtons() {
        val audioCall = CallSession(
            id = "audio_call_1",
            callerUid = "uid_caller",
            callerName = "Alex",
            callerHandle = "12345678",
            calleeUid = "uid_callee",
            calleeName = "Jordan",
            calleeHandle = "87654321",
            participants = listOf("uid_caller", "uid_callee"),
            callType = CallType.AUDIO.name,
            status = CallStatus.ACTIVE.name
        )

        composeRule.setContent {
            MaterialTheme {
                CallScreen(
                    call = audioCall,
                    currentUserId = "uid_caller",
                    peerAvatarBase64 = null,
                    liveState = LiveCallUiState(
                        callId = audioCall.id,
                        hasAudioPermission = true,
                        hasCameraPermission = false,
                        connectionStatus = WebRtcConnectionStatus.CONNECTED,
                        elapsedSeconds = 42
                    ),
                    webRtcManager = null,
                    onPermissionsUpdated = {},
                    onAccept = {},
                    onDecline = {},
                    onEnd = {},
                    onMinimize = {},
                    onToggleMute = {},
                    onToggleSpeaker = {},
                    onToggleCamera = {},
                    onSwitchCamera = {},
                    onToggleNoiseCancellation = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("call_mute_button").assertIsDisplayed()
        composeRule.onNodeWithTag("call_speaker_button").assertIsDisplayed()
        composeRule.onNodeWithTag("call_record_button").assertIsDisplayed()
        composeRule.onNodeWithTag("call_end_button").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("call_camera_toggle_button").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("call_camera_flip_button").fetchSemanticsNodes().size)
    }

    @Test
    fun videoCallScreen_rendersVideoControlsAndRespectsFlipAvailability() {
        val videoCall = CallSession(
            id = "video_call_1",
            callerUid = "uid_caller",
            callerName = "Alex",
            callerHandle = "12345678",
            calleeUid = "uid_callee",
            calleeName = "Jordan",
            calleeHandle = "87654321",
            participants = listOf("uid_caller", "uid_callee"),
            callType = CallType.VIDEO.name,
            status = CallStatus.ACTIVE.name
        )

        composeRule.setContent {
            MaterialTheme {
                CallScreen(
                    call = videoCall,
                    currentUserId = "uid_caller",
                    peerAvatarBase64 = null,
                    liveState = LiveCallUiState(
                        callId = videoCall.id,
                        hasAudioPermission = true,
                        hasCameraPermission = true,
                        isCameraEnabled = true,
                        canSwitchCamera = false,
                        cameraError = "Camera is busy in another app",
                        connectionStatus = WebRtcConnectionStatus.CONNECTED,
                        elapsedSeconds = 15
                    ),
                    webRtcManager = null,
                    onPermissionsUpdated = {},
                    onAccept = {},
                    onDecline = {},
                    onEnd = {},
                    onMinimize = {},
                    onToggleMute = {},
                    onToggleSpeaker = {},
                    onToggleCamera = {},
                    onSwitchCamera = {},
                    onToggleNoiseCancellation = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("call_mute_button").assertIsDisplayed()
        composeRule.onNodeWithTag("call_speaker_button").assertIsDisplayed()
        composeRule.onNodeWithTag("call_camera_toggle_button").assertIsDisplayed()
        composeRule.onNodeWithTag("call_camera_flip_button").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithTag("call_connection_notice_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Camera is busy in another app").assertIsDisplayed()
    }

    @Test
    fun incomingVideoCall_acceptsImmediatelyWhenPermissionsGranted() {
        val incomingVideoCall = CallSession(
            id = "video_call_incoming_ok",
            callerUid = "uid_caller",
            callerName = "Alex",
            callerHandle = "12345678",
            calleeUid = "uid_callee",
            calleeName = "Jordan",
            calleeHandle = "87654321",
            participants = listOf("uid_caller", "uid_callee"),
            callType = CallType.VIDEO.name,
            status = CallStatus.RINGING.name
        )
        var acceptedId: String? = null

        composeRule.setContent {
            MaterialTheme {
                CallScreen(
                    call = incomingVideoCall,
                    currentUserId = "uid_callee",
                    peerAvatarBase64 = null,
                    liveState = LiveCallUiState(
                        callId = incomingVideoCall.id,
                        hasAudioPermission = true,
                        hasCameraPermission = true,
                        isCameraEnabled = true
                    ),
                    webRtcManager = null,
                    onPermissionsUpdated = {},
                    onAccept = { acceptedId = it },
                    onDecline = {},
                    onEnd = {},
                    onMinimize = {},
                    onToggleMute = {},
                    onToggleSpeaker = {},
                    onToggleCamera = {},
                    onSwitchCamera = {},
                    onToggleNoiseCancellation = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("call_accept_button").assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals("video_call_incoming_ok", acceptedId)
    }

    @Test
    fun incomingVideoCall_blocksPrematureAcceptWhenAudioPermissionMissing() {
        val incomingVideoCall = CallSession(
            id = "video_call_incoming_needs_perm",
            callerUid = "uid_caller",
            callerName = "Alex",
            callerHandle = "12345678",
            calleeUid = "uid_callee",
            calleeName = "Jordan",
            calleeHandle = "87654321",
            participants = listOf("uid_caller", "uid_callee"),
            callType = CallType.VIDEO.name,
            status = CallStatus.RINGING.name
        )
        var acceptedId: String? = null

        composeRule.setContent {
            MaterialTheme {
                CallScreen(
                    call = incomingVideoCall,
                    currentUserId = "uid_callee",
                    peerAvatarBase64 = null,
                    liveState = LiveCallUiState(
                        callId = incomingVideoCall.id,
                        hasAudioPermission = false,
                        hasCameraPermission = false,
                        isCameraEnabled = true
                    ),
                    webRtcManager = null,
                    onPermissionsUpdated = {},
                    onAccept = { acceptedId = it },
                    onDecline = {},
                    onEnd = {},
                    onMinimize = {},
                    onToggleMute = {},
                    onToggleSpeaker = {},
                    onToggleCamera = {},
                    onSwitchCamera = {},
                    onToggleNoiseCancellation = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("call_accept_button").performClick()
        assertNull("Accept must wait for runtime RECORD_AUDIO permission before marking call ACTIVE", acceptedId)
    }
}

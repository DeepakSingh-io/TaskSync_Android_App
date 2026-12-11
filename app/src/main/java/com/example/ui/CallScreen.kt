package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.friends.CallSession
import com.example.friends.CallStatus
import com.example.friends.CallType
import com.example.friends.LiveCallUiState
import com.example.friends.WebRtcCallManager
import com.example.friends.WebRtcConnectionStatus
import com.example.friends.WebRtcVideoTextureView
import com.example.security.SecurityHardeningHelper
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private const val CALL_UI_TAG = "CallScreen"

private tailrec fun Context.findCallActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findCallActivity()
    else -> null
}

/**
 * Full-screen WebRTC Audio/Video Call UI backed by persistent LiveCallController state.
 *
 * - Strictly consumes all pointer events and dismisses IME keyboard + focus on entry so taps
 *   never leak through to underlying chat screens (no ghost keyboard or delete menus).
 * - Supports full-screen visuals for EACH person's video: tap the PiP preview (or the Swap icon)
 *   to switch between peer full-screen and self full-screen, and tap the video canvas (or
 *   Fullscreen button) to toggle unobstructed immersive full-screen mode.
 */
@Composable
fun CallScreen(
    call: CallSession,
    currentUserId: String,
    peerAvatarBase64: String?,
    liveState: LiveCallUiState,
    webRtcManager: WebRtcCallManager?,
    onPermissionsUpdated: () -> Unit,
    onAccept: (String) -> Unit,
    onDecline: (String) -> Unit,
    onEnd: (String) -> Unit,
    onMinimize: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleCamera: () -> Unit,
    onSwitchCamera: () -> Unit,
    onToggleNoiseCancellation: () -> Unit,
    onToggleRecording: () -> Unit = {},
    onCameraPermissionDenied: () -> Unit = {},
    autoAnswerCall: Boolean = false,
    onAutoAnswerConsumed: () -> Unit = {},
    resolvedPeerName: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findCallActivity() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val isIncoming = call.calleeUid == currentUserId
    val isVideoCall = call.callTypeEnum == CallType.VIDEO
    val isRinging = call.statusEnum == CallStatus.RINGING
    val isActive = call.statusEnum == CallStatus.ACTIVE

    val peerName = resolvedPeerName?.takeIf { it.isNotBlank() }
        ?: if (isIncoming) call.callerName else call.calleeName
    val peerHandle = if (isIncoming) call.callerHandle else call.calleeHandle

    var remoteFirstFrameRendered by remember(call.id) { mutableStateOf(false) }
    var localFirstFrameRendered by remember(call.id) { mutableStateOf(false) }
    var isLocalVideoPrimary by remember(call.id) { mutableStateOf(false) }
    var isImmersiveFullScreen by remember(call.id) { mutableStateOf(false) }
    var waitingPermissionForAutoAnswer by remember(call.id) { mutableStateOf(false) }
    var waitingPermissionForAccept by remember(call.id) { mutableStateOf(false) }
    var pendingEnableCameraAfterPermission by remember(call.id) { mutableStateOf(false) }

    DisposableEffect(call.id) {
        Log.i(CALL_UI_TAG, "CallScreen entered (callId=${call.id}, video=$isVideoCall, incoming=$isIncoming, status=${call.statusEnum})")
        onDispose {
            Log.i(CALL_UI_TAG, "CallScreen disposed (callId=${call.id})")
        }
    }

    // Immediately dismiss any open chat keyboard & clear text focus so underlying screens never react
    LaunchedEffect(call.id) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onPermissionsUpdated()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val cameraResult = results[Manifest.permission.CAMERA]
        if (cameraResult == false && isVideoCall) {
            pendingEnableCameraAfterPermission = false
            onCameraPermissionDenied()
        } else {
            onPermissionsUpdated()
            if (pendingEnableCameraAfterPermission && cameraResult == true && isVideoCall && !liveState.isCameraEnabled) {
                pendingEnableCameraAfterPermission = false
                onToggleCamera()
            } else {
                pendingEnableCameraAfterPermission = false
            }
        }
        if (waitingPermissionForAutoAnswer) {
            waitingPermissionForAutoAnswer = false
            val micGranted = results[Manifest.permission.RECORD_AUDIO] == true || liveState.hasAudioPermission
            onAutoAnswerConsumed()
            if (micGranted && isIncoming && isRinging) {
                onAccept(call.id)
            }
        }
        if (waitingPermissionForAccept) {
            waitingPermissionForAccept = false
            val micGranted = results[Manifest.permission.RECORD_AUDIO] == true || liveState.hasAudioPermission
            if (micGranted && isIncoming && isRinging) {
                onAccept(call.id)
            }
        }
    }

    // Handle Answer action tapped from closed-app / lockscreen notification
    LaunchedEffect(call.id, autoAnswerCall, isIncoming, isRinging) {
        if (autoAnswerCall && isIncoming && isRinging) {
            val needed = buildList {
                if (!liveState.hasAudioPermission) add(Manifest.permission.RECORD_AUDIO)
                if (isVideoCall && liveState.isCameraEnabled && !liveState.hasCameraPermission) {
                    add(Manifest.permission.CAMERA)
                }
            }
            if (needed.isEmpty()) {
                onAutoAnswerConsumed()
                onAccept(call.id)
            } else {
                waitingPermissionForAutoAnswer = true
                AppLockGuard.beginExternalFlow()
                permissionLauncher.launch(needed.toTypedArray())
            }
        }
    }

    // Request audio permission for audio calls, and audio + camera when video calls start with camera ON
    LaunchedEffect(call.id, isVideoCall, isActive, isIncoming) {
        if (!isIncoming || isActive) {
            val needed = buildList {
                if (!liveState.hasAudioPermission) add(Manifest.permission.RECORD_AUDIO)
                if (isVideoCall && liveState.isCameraEnabled && !liveState.hasCameraPermission) {
                    add(Manifest.permission.CAMERA)
                }
            }
            if (needed.isNotEmpty()) {
                AppLockGuard.beginExternalFlow()
                permissionLauncher.launch(needed.toTypedArray())
            }
        }
    }

    // Explicitly clear any inherited FLAG_SECURE (e.g., from EncryptedChatScreen mounted underneath)
    // during video calls so SurfaceView/TextureView GPU composition is never blanked to black;
    // keep FLAG_SECURE enabled on audio calls and restore the prior window flag on dispose.
    DisposableEffect(activity, isVideoCall) {
        val window = activity?.window
        val hadSecureFlag = window != null &&
            (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (isVideoCall) {
            SecurityHardeningHelper.setSecureScreen(activity, false)
        } else {
            SecurityHardeningHelper.setSecureScreen(activity, true)
        }
        onDispose { SecurityHardeningHelper.setSecureScreen(activity, hadSecureFlag) }
    }

    // Back exits immersive full-screen first, otherwise minimizes the call cleanly
    BackHandler {
        if (isImmersiveFullScreen) {
            isImmersiveFullScreen = false
        } else {
            onMinimize()
        }
    }

    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF0A1F24),
            Color(0xFF0C1429),
            Color(0xFF08101C)
        )
    )

    val eglContext = webRtcManager?.eglBase?.eglBaseContext
    val canShowRemoteVideo = isVideoCall && isActive && liveState.webRtcStarted && webRtcManager != null && eglContext != null
    val canShowLocalVideo = isVideoCall &&
        webRtcManager != null &&
        eglContext != null &&
        liveState.isCameraEnabled &&
        liveState.hasCameraPermission &&
        (liveState.webRtcStarted || liveState.hasLocalVideo)

    // Determine which video is currently full-screen (primary) and which is in the PiP window.
    // Keep local video on the primary surface until remote video is ready so RINGING -> ACTIVE
    // never tears down and recreates SurfaceViewRenderer while Turnix ICE loads.
    val primaryShowsLocal = isVideoCall && (
        (isLocalVideoPrimary && canShowLocalVideo) ||
            (!canShowRemoteVideo && canShowLocalVideo)
        )
    val primaryShowsRemote = !primaryShowsLocal && canShowRemoteVideo
    val pipShowsLocal = !primaryShowsLocal && canShowLocalVideo
    val pipShowsRemote = primaryShowsLocal && canShowRemoteVideo

    val hasAnyVideoOnPrimary = primaryShowsLocal || primaryShowsRemote
    val hasLiveRemoteVideo = liveState.hasRemoteVideoFrames || remoteFirstFrameRendered
    val hasLiveLocalVideo = liveState.hasLocalVideoFrames || localFirstFrameRendered
    val hasLivePrimaryVideo = if (primaryShowsLocal) hasLiveLocalVideo else hasLiveRemoteVideo
    val activeVideoCanFullscreen = isVideoCall && hasAnyVideoOnPrimary

    // Keep first-frame UI flags synced if remote peer turns off camera or local camera turns off
    LaunchedEffect(liveState.hasRemoteVideoFrames) {
        if (!liveState.hasRemoteVideoFrames) {
            remoteFirstFrameRendered = false
        }
    }
    LaunchedEffect(liveState.isCameraEnabled, liveState.hasLocalVideoFrames) {
        if (!liveState.isCameraEnabled || !liveState.hasLocalVideoFrames) {
            localFirstFrameRendered = false
        }
    }

    // CRITICAL: Primary SurfaceViewRenderer uses setZOrderMediaOverlay(false) so it renders behind
    // the Activity window. MainActivity inherits an opaque windowBackground; make the window
    // background transparent while full-screen video is mounted so DecorView never covers video,
    // and restore the original Drawable immediately on dispose.
    DisposableEffect(activity, isVideoCall, hasAnyVideoOnPrimary) {
        val window = activity?.window
        if (window != null && isVideoCall && hasAnyVideoOnPrimary) {
            val previousBackground = window.decorView.background
            window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            Log.i(CALL_UI_TAG, "Set transparent window background for primary SurfaceViewRenderer")
            onDispose {
                window.setBackgroundDrawable(previousBackground)
                Log.i(CALL_UI_TAG, "Restored original window background after video surface")
            }
        } else {
            onDispose { }
        }
    }

    LaunchedEffect(
        primaryShowsLocal,
        primaryShowsRemote,
        pipShowsLocal,
        pipShowsRemote,
        hasLiveLocalVideo,
        hasLiveRemoteVideo,
        liveState.webRtcStarted
    ) {
        Log.i(
            CALL_UI_TAG,
            "Video routing: primaryLocal=$primaryShowsLocal primaryRemote=$primaryShowsRemote pipLocal=$pipShowsLocal pipRemote=$pipShowsRemote liveLocal=$hasLiveLocalVideo liveRemote=$hasLiveRemoteVideo webRtcStarted=${liveState.webRtcStarted}"
        )
    }

    // Root Box consumes ALL touch events via pointerInput so ZERO clicks leak to underlying chat UI.
    // CRITICAL: When primary video uses SurfaceViewRenderer (isMediaOverlay = false), the Activity
    // window pixels MUST be Color.Transparent over the video region—any opaque background covers
    // the SurfaceFlinger video layer and makes video invisible!
    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (hasAnyVideoOnPrimary) {
                    Modifier.background(Color.Transparent)
                } else {
                    Modifier.background(bgBrush)
                }
            )
            .pointerInput(activeVideoCanFullscreen) {
                detectTapGestures(
                    onTap = {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        if (activeVideoCanFullscreen) {
                            isImmersiveFullScreen = !isImmersiveFullScreen
                        }
                    }
                )
            }
    ) {
        // FULL-SCREEN PRIMARY VIDEO SURFACE (Single stable SurfaceViewRenderer per call so
        // swapping local/remote updates sinks cleanly with zero EGL teardown races).
        if (hasAnyVideoOnPrimary && webRtcManager != null && eglContext != null) {
            key("primary_surface_${call.id}") {
                WebRtcSurfaceRendererView(
                    eglContext = eglContext,
                    sourceKey = if (primaryShowsLocal) "local" else "remote",
                    mirror = if (primaryShowsLocal) liveState.isFrontCamera else false,
                    onAttach = { sink ->
                        if (primaryShowsLocal) {
                            webRtcManager.attachLocalSink(sink)
                        } else {
                            webRtcManager.attachRemoteSink(sink)
                        }
                    },
                    onDetach = { sink ->
                        webRtcManager.detachLocalSink(sink)
                        webRtcManager.detachRemoteSink(sink)
                    },
                    onFirstFrame = {
                        if (primaryShowsLocal) {
                            localFirstFrameRendered = true
                        } else {
                            remoteFirstFrameRendered = true
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Smooth backdrop while the primary video source (local camera warmup or remote negotiation)
        // has not delivered its first frame yet; disappears immediately once live frames arrive so
        // the user never sees a raw black SurfaceView void.
        if (hasAnyVideoOnPrimary && !hasLivePrimaryVideo) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgBrush)
            )
        }

        // Subtle gradient scrim only when controls are visible over live video
        if (hasAnyVideoOnPrimary && hasLivePrimaryVideo && !isImmersiveFullScreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.50f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.65f)
                            )
                        )
                    )
            )
        }

        // PICTURE-IN-PICTURE (PiP) VIDEO CARD — True TextureView (WebRtcVideoTextureView) so it
        // cleanly floats above the primary SurfaceViewRenderer with rounded corners on all API levels.
        if ((pipShowsLocal || pipShowsRemote) && webRtcManager != null && eglContext != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = if (isImmersiveFullScreen) 16.dp else 72.dp, end = 16.dp)
                    .size(width = 116.dp, height = 166.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0A1020))
                    .border(1.5.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
                    .clickable {
                        isLocalVideoPrimary = !isLocalVideoPrimary
                    }
                    .testTag("call_pip_swap_button")
            ) {
                key("pip_texture_${call.id}") {
                    WebRtcPipTextureView(
                        eglContext = eglContext,
                        sourceKey = if (pipShowsLocal) "local" else "remote",
                        mirror = if (pipShowsLocal) liveState.isFrontCamera else false,
                        onAttach = { sink ->
                            if (pipShowsLocal) {
                                webRtcManager.attachLocalSink(sink)
                            } else {
                                webRtcManager.attachRemoteSink(sink)
                            }
                        },
                        onDetach = { sink ->
                            webRtcManager.detachLocalSink(sink)
                            webRtcManager.detachRemoteSink(sink)
                        },
                        onFirstFrame = {
                            if (pipShowsRemote) {
                                remoteFirstFrameRendered = true
                            } else if (pipShowsLocal) {
                                localFirstFrameRendered = true
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Bottom label badge on PiP indicating who it is + tap-to-fullscreen icon
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.58f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (pipShowsLocal) "You" else peerName.substringBefore(" "),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Filled.Fullscreen,
                        contentDescription = "Full screen this video",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        // Minimal floating bar shown ONLY in Immersive Full-Screen mode
        AnimatedVisibility(
            visible = isImmersiveFullScreen && activeVideoCanFullscreen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 18.dp)
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.62f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (primaryShowsLocal) "You (Full Screen)" else "$peerName (Full Screen)",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                    if (canShowLocalVideo && canShowRemoteVideo) {
                        IconButton(
                            onClick = { isLocalVideoPrimary = !isLocalVideoPrimary },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SwapHoriz,
                                contentDescription = "Switch full-screen person",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { isImmersiveFullScreen = false },
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("call_exit_fullscreen_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FullscreenExit,
                            contentDescription = "Show call controls",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Standard Call Controls & Identity Overlay (hidden during Immersive Full-Screen)
        AnimatedVisibility(
            visible = !isImmersiveFullScreen || !activeVideoCanFullscreen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                // Top Row: Minimize (left) + Status Pill (center) + Fullscreen Toggle (right for video)
                Box(modifier = Modifier.fillMaxWidth()) {
                    Surface(
                        onClick = onMinimize,
                        color = Color.White.copy(alpha = 0.14f),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .size(44.dp)
                            .testTag("call_minimize_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = "Minimize call and use other features",
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    // Call-Type-Accurate Encrypted Status Pill
                    Surface(
                        color = Color.White.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = null,
                                tint = if (liveState.connectionStatus == WebRtcConnectionStatus.CONNECTED) {
                                    Color(0xFF4ADE80)
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (isActive) {
                                    liveState.connectionStatus.labelFor(isVideoCall)
                                } else if (isVideoCall) {
                                    "Encrypted Video Call"
                                } else {
                                    "Encrypted Audio Call"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White
                            )
                        }
                    }

                    if (activeVideoCanFullscreen) {
                        Surface(
                            onClick = { isImmersiveFullScreen = true },
                            color = Color.White.copy(alpha = 0.14f),
                            shape = CircleShape,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .size(44.dp)
                                .testTag("call_enter_fullscreen_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.Fullscreen,
                                    contentDescription = "Full screen video",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }

                // Active status chip: Video Quality
                if (isActive && isVideoCall) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val qualityText = "Video • ${liveState.videoResolution.shortLabel}"
                        Surface(
                            color = Color(0xFF1E3A8A).copy(alpha = 0.74f),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, Color(0xFF93C5FD).copy(alpha = 0.55f)),
                            modifier = Modifier.testTag("call_video_quality_badge")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Videocam,
                                    contentDescription = null,
                                    tint = Color(0xFFBFDBFE),
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = qualityText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }

                // Active recording indicator pill for audio calls
                if (isActive && !isVideoCall && liveState.isRecording) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        color = Color(0xFF991B1B).copy(alpha = 0.82f),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, Color(0xFFFCA5A5).copy(alpha = 0.6f)),
                        modifier = Modifier.testTag("call_recording_badge")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FiberManualRecord,
                                contentDescription = null,
                                tint = Color(0xFFF87171),
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = "REC • ${formatCallDuration(liveState.recordingElapsedSeconds)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Peer Avatar & Identity (centered for audio calls or while waiting for primary remote video frames)
                val showCenterAvatar = !isVideoCall ||
                    (!primaryShowsLocal && (!isActive || !hasLiveRemoteVideo))
                if (showCenterAvatar) {
                    Spacer(modifier = Modifier.weight(0.35f))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(124.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.24f))
                    ) {
                        UserAvatar(
                            name = peerName,
                            avatarBase64 = peerAvatarBase64,
                            size = 102.dp,
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                Text(
                    text = if (primaryShowsLocal && isActive) "You • $peerName" else peerName,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = peerHandle,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.72f)
                )
                Spacer(modifier = Modifier.height(8.dp))

                val statusLabel = when {
                    isIncoming && isRinging -> if (isVideoCall) "Incoming video call…" else "Incoming audio call…"
                    !isIncoming && isRinging -> if (isVideoCall) "Calling video…" else "Calling audio…"
                    isActive && liveState.connectionStatus == WebRtcConnectionStatus.CONNECTED ->
                        formatCallDuration(liveState.elapsedSeconds)
                    isActive ->
                        "${liveState.connectionStatus.labelFor(isVideoCall)} (${formatCallDuration(liveState.elapsedSeconds)})"
                    else -> call.statusEnum.name
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isActive) Color(0xFF4ADE80) else Color.White.copy(alpha = 0.9f),
                    fontWeight = FontWeight.Medium
                )

                if (isVideoCall && isActive && !primaryShowsLocal && !hasLiveRemoteVideo) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (liveState.connectionStatus == WebRtcConnectionStatus.CONNECTED) {
                            "Waiting for peer video • Camera may be paused"
                        } else {
                            "Connecting video stream…"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center
                    )
                }

                val noticeText = liveState.connectionNotice?.takeIf { it.isNotBlank() }
                    ?: liveState.cameraError?.takeIf { it.isNotBlank() && isVideoCall }
                if (!noticeText.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        color = Color(0xFF7C2D12).copy(alpha = 0.86f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Color(0xFFFDBA74).copy(alpha = 0.55f)),
                        modifier = Modifier.testTag("call_connection_notice_banner")
                    ) {
                        Text(
                            text = noticeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }

                // Missing permission prompt (strictly scoped to call type)
                val missingAudio = !liveState.hasAudioPermission
                val missingCamera = isVideoCall && !liveState.hasCameraPermission
                if ((!isIncoming || isActive) && (missingAudio || missingCamera)) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(
                        color = Color.White.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Text(
                                text = if (missingCamera && missingAudio) {
                                    "Allow Microphone & Camera for live video calling"
                                } else if (missingCamera) {
                                    "Allow Camera to share your video"
                                } else {
                                    "Allow Microphone for live two-way audio calling"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = {
                                        val req = buildList {
                                            if (missingAudio) add(Manifest.permission.RECORD_AUDIO)
                                            if (missingCamera) add(Manifest.permission.CAMERA)
                                        }
                                        AppLockGuard.beginExternalFlow()
                                        permissionLauncher.launch(req.toTypedArray())
                                    }
                                ) {
                                    Text("Grant Permission")
                                }
                                Surface(
                                    onClick = {
                                        AppLockGuard.beginExternalFlow()
                                        runCatching {
                                            val settingsIntent = Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.packageName, null)
                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            context.startActivity(settingsIntent)
                                        }
                                    },
                                    color = Color.White.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(20.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f))
                                ) {
                                    Text(
                                        text = "Settings",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                // Bottom Call Controls
                if (isIncoming && isRinging) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 24.dp)
                    ) {
                        CallActionCircle(
                            icon = Icons.Filled.CallEnd,
                            label = "Cut",
                            containerColor = Color(0xFFDC2626),
                            contentColor = Color.White,
                            testTag = "call_decline_button",
                            onClick = { onDecline(call.id) }
                        )
                        CallActionCircle(
                            icon = if (isVideoCall) Icons.Filled.Videocam else Icons.Filled.Call,
                            label = "Accept",
                            containerColor = Color(0xFF16A34A),
                            contentColor = Color.White,
                            testTag = "call_accept_button",
                            onClick = {
                                val needed = buildList {
                                    if (!liveState.hasAudioPermission) add(Manifest.permission.RECORD_AUDIO)
                                    if (isVideoCall && liveState.isCameraEnabled && !liveState.hasCameraPermission) {
                                        add(Manifest.permission.CAMERA)
                                    }
                                }
                                if (needed.isEmpty()) {
                                    onAccept(call.id)
                                } else {
                                    waitingPermissionForAccept = true
                                    AppLockGuard.beginExternalFlow()
                                    permissionLauncher.launch(needed.toTypedArray())
                                }
                            }
                        )
                    }
                } else {
                    Surface(
                        color = Color(0xFF111827).copy(alpha = 0.88f),
                        shape = RoundedCornerShape(28.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 14.dp, horizontal = 10.dp)
                        ) {
                            // Row 1: Primary audio/video controls
                            Row(
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                CallToggleCircle(
                                    icon = if (liveState.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                                    label = if (liveState.isMuted) "Unmute" else "Mute",
                                    active = liveState.isMuted,
                                    testTag = "call_mute_button",
                                    onClick = onToggleMute
                                )
                                CallToggleCircle(
                                    icon = Icons.Filled.VolumeUp,
                                    label = "Speaker",
                                    active = liveState.isSpeakerOn,
                                    testTag = "call_speaker_button",
                                    onClick = onToggleSpeaker
                                )
                                if (isVideoCall) {
                                    CallToggleCircle(
                                        icon = if (liveState.isCameraEnabled) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                                        label = if (liveState.isCameraEnabled) "Video On" else "Video Off",
                                        active = !liveState.isCameraEnabled,
                                        testTag = "call_camera_toggle_button",
                                        onClick = {
                                            if (!liveState.isCameraEnabled && !liveState.hasCameraPermission) {
                                                pendingEnableCameraAfterPermission = true
                                                AppLockGuard.beginExternalFlow()
                                                permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                                            } else {
                                                onToggleCamera()
                                            }
                                        }
                                    )
                                    CallToggleCircle(
                                        icon = Icons.Filled.Cameraswitch,
                                        label = "Flip",
                                        active = false,
                                        enabled = liveState.isCameraEnabled &&
                                            liveState.hasCameraPermission &&
                                            liveState.canSwitchCamera,
                                        testTag = "call_camera_flip_button",
                                        onClick = onSwitchCamera
                                    )
                                } else {
                                    CallToggleCircle(
                                        icon = if (liveState.isRecording) Icons.Filled.StopCircle else Icons.Filled.FiberManualRecord,
                                        label = if (liveState.isRecording) "Recording" else "Record",
                                        active = liveState.isRecording,
                                        testTag = "call_record_button",
                                        onClick = onToggleRecording
                                    )
                                }
                            }

                            // Row 2: Cut button (+ Switch view for video calls)
                            Row(
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                CallActionCircle(
                                    icon = Icons.Filled.CallEnd,
                                    label = "Cut Call",
                                    containerColor = Color(0xFFDC2626),
                                    contentColor = Color.White,
                                    testTag = "call_end_button",
                                    onClick = { onEnd(call.id) }
                                )
                                if (isVideoCall && canShowLocalVideo && canShowRemoteVideo) {
                                    CallToggleCircle(
                                        icon = Icons.Filled.SwapHoriz,
                                        label = "Switch",
                                        active = isLocalVideoPrimary,
                                        testTag = "call_swap_video_button",
                                        onClick = { isLocalVideoPrimary = !isLocalVideoPrimary }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact floating top bar shown when a call is minimized so the user can freely use
 * Tasks, Alarms, Chats, Storage Vault, or Settings while staying connected on the call.
 */
@Composable
fun FloatingOngoingCallBar(
    call: CallSession,
    currentUserId: String,
    liveState: LiveCallUiState,
    onExpand: () -> Unit,
    onToggleMute: () -> Unit,
    onCut: () -> Unit,
    resolvedPeerName: String? = null,
    modifier: Modifier = Modifier
) {
    val isIncoming = call.calleeUid == currentUserId
    val peerName = resolvedPeerName?.takeIf { it.isNotBlank() }
        ?: if (isIncoming) call.callerName else call.calleeName
    val isVideo = call.callTypeEnum == CallType.VIDEO
    val isActive = call.statusEnum == CallStatus.ACTIVE

    val subtitle = when {
        !isActive && isIncoming -> if (isVideo) "Incoming video call • Tap to open" else "Incoming audio call • Tap to open"
        !isActive -> if (isVideo) "Calling video… • Tap to return" else "Calling audio… • Tap to return"
        liveState.connectionStatus == WebRtcConnectionStatus.CONNECTED ->
            "${if (isVideo) "Video" else "Audio"} • ${formatCallDuration(liveState.elapsedSeconds)} • Tap to return"
        else -> "${liveState.connectionStatus.labelFor(isVideo)} • Tap to return"
    }

    Surface(
        color = Color(0xFF0F766E),
        contentColor = Color.White,
        shadowElevation = 6.dp,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onExpand)
            .testTag("floating_ongoing_call_bar")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.18f))
            ) {
                Icon(
                    imageVector = if (isVideo) Icons.Filled.Videocam else Icons.Filled.Call,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = peerName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.9f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isActive) {
                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (liveState.isMuted) Color.White else Color.White.copy(alpha = 0.16f)
                        )
                        .testTag("floating_call_mute_button")
                ) {
                    Icon(
                        imageVector = if (liveState.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                        contentDescription = if (liveState.isMuted) "Unmute" else "Mute",
                        tint = if (liveState.isMuted) Color(0xFF0F172A) else Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            IconButton(
                onClick = onCut,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFDC2626))
                    .testTag("floating_call_cut_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.CallEnd,
                    contentDescription = "Cut call",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Official WebRTC SurfaceViewRenderer wrapper for Jetpack Compose.
 *
 * Keeps ONE stable SurfaceViewRenderer per call session (initialized inside AndroidView factory)
 * and cleanly switches sinks via [sourceKey] + clearImage() without tearing down EGL surfaces.
 */
@Composable
private fun WebRtcSurfaceRendererView(
    eglContext: EglBase.Context,
    sourceKey: String,
    mirror: Boolean,
    onAttach: (VideoSink) -> Unit,
    onDetach: (VideoSink) -> Unit,
    onFirstFrame: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val latestAttach by rememberUpdatedState(onAttach)
    val latestDetach by rememberUpdatedState(onDetach)
    val latestFirstFrame by rememberUpdatedState(onFirstFrame)
    var rendererRef by remember(eglContext) { mutableStateOf<SurfaceViewRenderer?>(null) }
    var lastSourceKey by remember(eglContext) { mutableStateOf<String?>(null) }
    val releasedFlag = remember(eglContext) { AtomicBoolean(false) }
    val sourceFirstFrameReported = remember(eglContext) { AtomicBoolean(false) }
    val activeSourceKey = remember(eglContext) { AtomicReference(sourceKey) }

    // Per-source VideoSink proxy so switching sourceKey ("local" <-> "remote") on the single
    // retained SurfaceViewRenderer always reports first frame for the new source (since
    // SurfaceViewRenderer.RendererEvents.onFirstFrameRendered only fires once per init()).
    val sinkProxy = remember(eglContext) {
        object : VideoSink {
            override fun onFrame(frame: VideoFrame) {
                val view = rendererRef
                if (view == null || releasedFlag.get()) return
                view.onFrame(frame)
                if (sourceFirstFrameReported.compareAndSet(false, true)) {
                    Log.i(
                        CALL_UI_TAG,
                        "SurfaceViewRenderer first frame for source=${activeSourceKey.get()} (${frame.rotatedWidth}x${frame.rotatedHeight}, view=${view.width}x${view.height})"
                    )
                    latestFirstFrame?.let { cb -> mainHandler.post { cb() } }
                }
            }
        }
    }

    fun releaseRendererOnce(view: SurfaceViewRenderer?, reason: String) {
        if (view == null || !releasedFlag.compareAndSet(false, true)) return
        Log.i(CALL_UI_TAG, "SurfaceViewRenderer release ($reason, size=${view.width}x${view.height}, vis=${view.visibility})")
        latestDetach(sinkProxy)
        runCatching { view.release() }
    }

    DisposableEffect(rendererRef, sourceKey) {
        val current = rendererRef
        if (current != null && !releasedFlag.get()) {
            val isSourceSwitch = lastSourceKey != null && lastSourceKey != sourceKey
            lastSourceKey = sourceKey
            activeSourceKey.set(sourceKey)
            sourceFirstFrameReported.set(false)
            if (isSourceSwitch) {
                runCatching { current.clearImage() }
            }
            current.setMirror(mirror)
            Log.i(CALL_UI_TAG, "SurfaceViewRenderer attach source=$sourceKey switch=$isSourceSwitch mirror=$mirror size=${current.width}x${current.height} vis=${current.visibility}")
            latestAttach(sinkProxy)
        }
        onDispose {
            if (current != null) {
                Log.d(CALL_UI_TAG, "SurfaceViewRenderer detach source=$sourceKey")
                latestDetach(sinkProxy)
            }
        }
    }

    LaunchedEffect(rendererRef, mirror) {
        if (!releasedFlag.get()) {
            rendererRef?.setMirror(mirror)
        }
    }

    DisposableEffect(eglContext) {
        onDispose {
            val current = rendererRef
            rendererRef = null
            releaseRendererOnce(current, "DisposableEffect")
        }
    }

    AndroidView(
        factory = { viewContext ->
            SurfaceViewRenderer(viewContext).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setZOrderMediaOverlay(false)
                setEnableHardwareScaler(true)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        Log.i(CALL_UI_TAG, "SurfaceViewRenderer surfaceCreated(size=${width}x${height}, vis=$visibility)")
                    }

                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                        Log.d(CALL_UI_TAG, "SurfaceViewRenderer surfaceChanged(${width}x${height}, format=$format)")
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        Log.i(CALL_UI_TAG, "SurfaceViewRenderer surfaceDestroyed")
                    }
                })
                addOnLayoutChangeListener { v, l, t, r, b, oldL, oldT, oldR, oldB ->
                    val newW = r - l
                    val newH = b - t
                    if (newW != (oldR - oldL) || newH != (oldB - oldT)) {
                        Log.d(CALL_UI_TAG, "SurfaceViewRenderer layout=${newW}x${newH} vis=${v.visibility == View.VISIBLE}")
                    }
                }
                Log.i(CALL_UI_TAG, "SurfaceViewRenderer init(mirror=$mirror)")
                init(
                    eglContext,
                    object : RendererCommon.RendererEvents {
                        override fun onFirstFrameRendered() {
                            Log.i(CALL_UI_TAG, "SurfaceViewRenderer onFirstFrameRendered(size=${width}x${height})")
                            latestFirstFrame?.let { cb -> mainHandler.post { cb() } }
                        }

                        override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
                            Log.d(CALL_UI_TAG, "SurfaceViewRenderer frameResolution=${videoWidth}x${videoHeight} rot=$rotation")
                        }
                    }
                )
                setMirror(mirror)
                rendererRef = this
            }
        },
        update = { view ->
            if (!releasedFlag.get()) {
                view.setMirror(mirror)
            }
        },
        onRelease = { view ->
            if (rendererRef === view) {
                rendererRef = null
            }
            releaseRendererOnce(view, "AndroidView.onRelease")
        },
        modifier = modifier
    )
}

/**
 * True TextureView-backed PiP video renderer ([WebRtcVideoTextureView]) that composites cleanly
 * inside Compose above the primary SurfaceViewRenderer with rounded corners on all Android versions.
 */
@Composable
private fun WebRtcPipTextureView(
    eglContext: EglBase.Context,
    sourceKey: String,
    mirror: Boolean,
    onAttach: (VideoSink) -> Unit,
    onDetach: (VideoSink) -> Unit,
    onFirstFrame: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val latestAttach by rememberUpdatedState(onAttach)
    val latestDetach by rememberUpdatedState(onDetach)
    val latestFirstFrame by rememberUpdatedState(onFirstFrame)
    var textureViewRef by remember(eglContext) { mutableStateOf<WebRtcVideoTextureView?>(null) }
    var lastSourceKey by remember(eglContext) { mutableStateOf<String?>(null) }
    val releasedFlag = remember(eglContext) { AtomicBoolean(false) }

    fun releaseTextureOnce(view: WebRtcVideoTextureView?, reason: String) {
        if (view == null || !releasedFlag.compareAndSet(false, true)) return
        Log.i(CALL_UI_TAG, "PipTextureView release ($reason, frames=${view.getRenderedFrameCount()}, size=${view.width}x${view.height})")
        latestDetach(view)
        runCatching { view.release() }
    }

    DisposableEffect(textureViewRef, sourceKey) {
        val current = textureViewRef
        if (current != null && !releasedFlag.get()) {
            val isSourceSwitch = lastSourceKey != null && lastSourceKey != sourceKey
            lastSourceKey = sourceKey
            current.resetForSourceSwitch(mirror = mirror, clearExistingFrame = isSourceSwitch)
            Log.i(CALL_UI_TAG, "PipTextureView attach source=$sourceKey switch=$isSourceSwitch mirror=$mirror size=${current.width}x${current.height} vis=${current.visibility}")
            latestAttach(current)
        }
        onDispose {
            if (current != null) {
                Log.d(CALL_UI_TAG, "PipTextureView detach source=$sourceKey")
                latestDetach(current)
            }
        }
    }

    LaunchedEffect(textureViewRef, mirror) {
        if (!releasedFlag.get()) {
            textureViewRef?.setMirror(mirror)
        }
    }

    DisposableEffect(eglContext) {
        onDispose {
            val current = textureViewRef
            textureViewRef = null
            releaseTextureOnce(current, "DisposableEffect")
        }
    }

    AndroidView(
        factory = { viewContext ->
            WebRtcVideoTextureView(viewContext).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                init(
                    sharedContext = eglContext,
                    mirror = mirror,
                    opaque = true,
                    onFirstFrame = {
                        Log.i(CALL_UI_TAG, "PipTextureView onFirstFrame(size=${width}x${height})")
                        latestFirstFrame?.invoke()
                    }
                )
                textureViewRef = this
            }
        },
        update = { view ->
            if (!releasedFlag.get()) {
                view.setMirror(mirror)
            }
        },
        onRelease = { view ->
            if (textureViewRef === view) {
                textureViewRef = null
            }
            releaseTextureOnce(view, "AndroidView.onRelease")
        },
        modifier = modifier
    )
}

@Composable
private fun CallActionCircle(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(60.dp)
                .clip(CircleShape)
                .background(containerColor)
                .testTag(testTag)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(28.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.88f)
        )
    }
}

@Composable
private fun CallToggleCircle(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    activeBgColor: Color = Color.White,
    activeFgColor: Color = Color(0xFF0C1429),
    testTag: String,
    onClick: () -> Unit
) {
    val contentAlpha = if (enabled) 1f else 0.42f
    val bg = (if (active) activeBgColor else Color.White.copy(alpha = 0.16f)).copy(
        alpha = if (enabled) (if (active) 1f else 0.16f) else 0.08f
    )
    val fg = (if (active) activeFgColor else Color.White).copy(alpha = contentAlpha)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(bg)
                .testTag(testTag)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.84f * contentAlpha)
        )
    }
}

private fun formatCallDuration(totalSeconds: Int): String {
    val mins = totalSeconds / 60
    val secs = totalSeconds % 60
    return "%02d:%02d".format(mins, secs)
}

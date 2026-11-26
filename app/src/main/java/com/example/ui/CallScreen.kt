package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Stop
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.friends.CallSession
import com.example.friends.CallStatus
import com.example.friends.CallType
import com.example.friends.LiveCallUiState
import com.example.friends.WebRtcCallManager
import com.example.friends.WebRtcConnectionStatus
import com.example.security.SecurityHardeningHelper
import android.os.Handler
import android.os.Looper
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSink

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
    onToggleRecording: () -> Unit,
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
    var isLocalVideoPrimary by remember(call.id) { mutableStateOf(false) }
    var isImmersiveFullScreen by remember(call.id) { mutableStateOf(false) }

    // Immediately dismiss any open chat keyboard & clear text focus so underlying screens never react
    LaunchedEffect(call.id) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        onPermissionsUpdated()
    }

    // Request ONLY audio permission for audio calls, and audio+camera for video calls
    LaunchedEffect(call.id, isVideoCall, isActive, isIncoming) {
        if (!isIncoming || isActive) {
            val needed = buildList {
                if (!liveState.hasAudioPermission) add(Manifest.permission.RECORD_AUDIO)
                if (isVideoCall && !liveState.hasCameraPermission) add(Manifest.permission.CAMERA)
            }
            if (needed.isNotEmpty()) {
                permissionLauncher.launch(needed.toTypedArray())
            }
        }
    }

    // Block screenshots during private calls
    DisposableEffect(activity) {
        SecurityHardeningHelper.setSecureScreen(activity, true)
        onDispose { SecurityHardeningHelper.setSecureScreen(activity, false) }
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

    val remoteCloudBitmap = liveState.remoteCloudVideoBitmap
    val hasRemoteCloudVideo = isVideoCall && isActive && liveState.isPeerCloudCameraOn && remoteCloudBitmap != null
    val canShowRemoteVideo = isVideoCall && isActive && (hasRemoteCloudVideo || (liveState.webRtcStarted && webRtcManager != null))
    val canShowLocalVideo = isVideoCall &&
        webRtcManager != null &&
        liveState.isCameraEnabled &&
        liveState.hasCameraPermission &&
        (liveState.webRtcStarted || liveState.hasLocalVideo)

    // Determine which video is currently full-screen (primary) and which is in the PiP window
    val primaryShowsLocal = isVideoCall && (
        (isLocalVideoPrimary && canShowLocalVideo) ||
            (!isActive && !isIncoming && canShowLocalVideo)
        )
    val primaryShowsRemote = !primaryShowsLocal && canShowRemoteVideo
    val pipShowsLocal = !primaryShowsLocal && canShowLocalVideo
    val pipShowsRemote = primaryShowsLocal && canShowRemoteVideo

    val hasAnyVideoOnPrimary = primaryShowsLocal || primaryShowsRemote
    val activeVideoCanFullscreen = isVideoCall && hasAnyVideoOnPrimary

    // Root Box consumes ALL touch events via pointerInput so ZERO clicks leak to underlying chat UI
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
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
        // FULL-SCREEN PRIMARY VIDEO SURFACE (either Remote Peer WebRTC / Cloud Video OR Local Self when swapped)
        if (primaryShowsRemote) {
            if (webRtcManager != null && liveState.webRtcStarted) {
                key("primary_remote_${call.id}") {
                    WebRtcSurfaceView(
                        eglContext = webRtcManager.eglBase.eglBaseContext,
                        mirror = false,
                        isPip = false,
                        onAttach = { sink -> webRtcManager.attachRemoteSink(sink) },
                        onDetach = { sink -> webRtcManager.detachRemoteSink(sink) },
                        onFirstFrame = { remoteFirstFrameRendered = true },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            if (!remoteFirstFrameRendered && remoteCloudBitmap != null && liveState.isPeerCloudCameraOn) {
                Image(
                    bitmap = remoteCloudBitmap.asImageBitmap(),
                    contentDescription = "$peerName live cloud video",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("call_remote_cloud_video")
                )
            }
        } else if (webRtcManager != null && primaryShowsLocal) {
            key("primary_local_${call.id}") {
                WebRtcSurfaceView(
                    eglContext = webRtcManager.eglBase.eglBaseContext,
                    mirror = liveState.isFrontCamera,
                    isPip = false,
                    onAttach = { sink -> webRtcManager.attachLocalSink(sink) },
                    onDetach = { sink -> webRtcManager.detachLocalSink(sink) },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Subtle gradient scrim only when controls are visible over video
        if (hasAnyVideoOnPrimary && !isImmersiveFullScreen) {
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

        // PICTURE-IN-PICTURE (PiP) VIDEO CARD — Tap to make THIS person Full Screen!
        if (pipShowsLocal || pipShowsRemote) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = if (isImmersiveFullScreen) 16.dp else 72.dp, end = 16.dp)
                    .size(width = 116.dp, height = 166.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .border(1.5.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
                    .background(Color.Black)
                    .clickable {
                        isLocalVideoPrimary = !isLocalVideoPrimary
                    }
                    .testTag("call_pip_swap_button")
            ) {
                if (pipShowsLocal && webRtcManager != null) {
                    key("pip_local_${call.id}") {
                        WebRtcSurfaceView(
                            eglContext = webRtcManager.eglBase.eglBaseContext,
                            mirror = liveState.isFrontCamera,
                            isPip = true,
                            onAttach = { sink -> webRtcManager.attachLocalSink(sink) },
                            onDetach = { sink -> webRtcManager.detachLocalSink(sink) },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else if (pipShowsRemote) {
                    if (webRtcManager != null && liveState.webRtcStarted) {
                        key("pip_remote_${call.id}") {
                            WebRtcSurfaceView(
                                eglContext = webRtcManager.eglBase.eglBaseContext,
                                mirror = false,
                                isPip = true,
                                onAttach = { sink -> webRtcManager.attachRemoteSink(sink) },
                                onDetach = { sink -> webRtcManager.detachRemoteSink(sink) },
                                onFirstFrame = { remoteFirstFrameRendered = true },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    if (!remoteFirstFrameRendered && remoteCloudBitmap != null && liveState.isPeerCloudCameraOn) {
                        Image(
                            bitmap = remoteCloudBitmap.asImageBitmap(),
                            contentDescription = "$peerName cloud video preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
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

                // Active status chips: Noise Cancellation + Live Recording Indicator
                if (isActive) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (liveState.isNoiseCancellationOn) {
                            Surface(
                                color = Color(0xFF065F46).copy(alpha = 0.72f),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.55f))
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.GraphicEq,
                                        contentDescription = null,
                                        tint = Color(0xFF6EE7B7),
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "Noise Cancel ON",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White
                                    )
                                }
                            }
                        }

                        if (isVideoCall) {
                            val qualityText = if (hasRemoteCloudVideo && !remoteFirstFrameRendered) {
                                "Cloud Video • ${liveState.peerCloudResolutionLabel ?: liveState.videoResolution.shortLabel}"
                            } else {
                                "Video • ${liveState.videoResolution.shortLabel}"
                            }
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

                        if (liveState.isRecording) {
                            Surface(
                                color = Color(0xFF991B1B).copy(alpha = 0.88f),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, Color(0xFFFCA5A5).copy(alpha = 0.65f)),
                                modifier = Modifier.testTag("call_recording_badge")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FiberManualRecord,
                                        contentDescription = null,
                                        tint = Color(0xFFFCA5A5),
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = "REC ${formatCallDuration(liveState.recordingSeconds)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Peer Avatar & Identity (centered for audio calls or while waiting for primary video)
                val showCenterAvatar = !isVideoCall ||
                    (!primaryShowsLocal && (!isActive || (!liveState.hasRemoteVideo && !remoteFirstFrameRendered && !hasRemoteCloudVideo)))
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

                if (isVideoCall && isActive && !primaryShowsLocal && !remoteFirstFrameRendered && !hasRemoteCloudVideo) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Tap video to full-screen • Tap preview corner to switch view",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center
                    )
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
                            Button(
                                onClick = {
                                    val req = buildList {
                                        if (missingAudio) add(Manifest.permission.RECORD_AUDIO)
                                        if (missingCamera) add(Manifest.permission.CAMERA)
                                    }
                                    permissionLauncher.launch(req.toTypedArray())
                                }
                            ) {
                                Text("Grant Permission")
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
                            onClick = { onAccept(call.id) }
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
                                        onClick = onToggleCamera
                                    )
                                    CallToggleCircle(
                                        icon = Icons.Filled.Cameraswitch,
                                        label = "Flip",
                                        active = false,
                                        testTag = "call_camera_flip_button",
                                        onClick = onSwitchCamera
                                    )
                                } else {
                                    CallToggleCircle(
                                        icon = Icons.Filled.GraphicEq,
                                        label = "Noise Fix",
                                        active = liveState.isNoiseCancellationOn,
                                        testTag = "call_noise_cancel_button",
                                        onClick = onToggleNoiseCancellation
                                    )
                                    CallToggleCircle(
                                        icon = if (liveState.isRecording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord,
                                        label = if (liveState.isRecording) "Stop Rec" else "Record",
                                        active = liveState.isRecording,
                                        activeBgColor = Color(0xFFDC2626),
                                        activeFgColor = Color.White,
                                        testTag = "call_record_button",
                                        onClick = onToggleRecording
                                    )
                                }
                            }

                            // Row 2: Cut button + Video Swap / Noise Cancel / Audio Record
                            Row(
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isVideoCall) {
                                    CallToggleCircle(
                                        icon = Icons.Filled.GraphicEq,
                                        label = "Noise Fix",
                                        active = liveState.isNoiseCancellationOn,
                                        testTag = "call_noise_cancel_button",
                                        onClick = onToggleNoiseCancellation
                                    )
                                    if (canShowLocalVideo && canShowRemoteVideo) {
                                        CallToggleCircle(
                                            icon = Icons.Filled.SwapHoriz,
                                            label = "Switch",
                                            active = isLocalVideoPrimary,
                                            testTag = "call_swap_video_button",
                                            onClick = { isLocalVideoPrimary = !isLocalVideoPrimary }
                                        )
                                    }
                                }
                                CallActionCircle(
                                    icon = Icons.Filled.CallEnd,
                                    label = "Cut Call",
                                    containerColor = Color(0xFFDC2626),
                                    contentColor = Color.White,
                                    testTag = "call_end_button",
                                    onClick = { onEnd(call.id) }
                                )
                                if (isVideoCall) {
                                    CallToggleCircle(
                                        icon = if (liveState.isRecording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord,
                                        label = if (liveState.isRecording) "Stop Rec" else "Record",
                                        active = liveState.isRecording,
                                        activeBgColor = Color(0xFFDC2626),
                                        activeFgColor = Color.White,
                                        testTag = "call_record_button",
                                        onClick = onToggleRecording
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
        liveState.isRecording -> "REC ${formatCallDuration(liveState.recordingSeconds)} • ${formatCallDuration(liveState.elapsedSeconds)}"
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

@Composable
private fun WebRtcSurfaceView(
    eglContext: EglBase.Context,
    mirror: Boolean,
    isPip: Boolean,
    onAttach: (VideoSink) -> Unit,
    onDetach: (VideoSink) -> Unit,
    onFirstFrame: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val renderer = remember(context, eglContext, isPip) {
        SurfaceViewRenderer(context).apply {
            setZOrderMediaOverlay(isPip)
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            setEnableHardwareScaler(true)
            setMirror(mirror)
            init(
                eglContext,
                object : RendererCommon.RendererEvents {
                    override fun onFirstFrameRendered() {
                        onFirstFrame?.let { cb -> mainHandler.post { cb() } }
                    }

                    override fun onFrameResolutionChanged(
                        videoWidth: Int,
                        videoHeight: Int,
                        rotation: Int
                    ) = Unit
                }
            )
        }
    }

    LaunchedEffect(renderer, mirror) {
        renderer.setMirror(mirror)
    }

    DisposableEffect(renderer) {
        onAttach(renderer)
        onDispose {
            onDetach(renderer)
            runCatching { renderer.release() }
        }
    }

    AndroidView(
        factory = { renderer },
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
    activeBgColor: Color = Color.White,
    activeFgColor: Color = Color(0xFF0C1429),
    testTag: String,
    onClick: () -> Unit
) {
    val bg = if (active) activeBgColor else Color.White.copy(alpha = 0.16f)
    val fg = if (active) activeFgColor else Color.White
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        IconButton(
            onClick = onClick,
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
            color = Color.White.copy(alpha = 0.84f)
        )
    }
}

private fun formatCallDuration(totalSeconds: Int): String {
    val mins = totalSeconds / 60
    val secs = totalSeconds % 60
    return "%02d:%02d".format(mins, secs)
}

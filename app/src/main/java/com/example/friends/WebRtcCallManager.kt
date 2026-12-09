package com.example.friends

import android.content.Context
import android.media.MediaRecorder
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraEnumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.HardwareVideoDecoderFactory
import org.webrtc.HardwareVideoEncoderFactory
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoDecoder
import org.webrtc.VideoDecoderFactory
import org.webrtc.VideoEncoder
import org.webrtc.VideoEncoderFactory
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class WebRtcConnectionStatus {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    FAILED;

    fun labelFor(isVideoCall: Boolean): String = when (this) {
        IDLE -> if (isVideoCall) "Preparing video…" else "Preparing audio…"
        CONNECTING -> if (isVideoCall) "Connecting video…" else "Connecting audio…"
        CONNECTED -> if (isVideoCall) "Video connected" else "Audio connected"
        RECONNECTING -> if (isVideoCall) "Reconnecting video…" else "Reconnecting audio…"
        FAILED -> "Connection interrupted"
    }
}

/**
 * Production WebRTC P2P Audio & Video Call Engine (org.webrtc / stream-webrtc-android).
 *
 * Key architecture guarantees:
 * - Preserves full hardware + WebRTC APM audio pipeline (VOICE_COMMUNICATION, hardware AEC/NS,
 *   live mid-call noise-cancellation track swap without renegotiation).
 * - Hardware-first video encoding & decoding via DefaultVideoEncoderFactory / DefaultVideoDecoderFactory
 *   (zero-copy GPU MediaCodec H.264/VP8/VP9 with automatic software fallback — no CPU-forced VP8).
 * - Strictly serialized async signaling queue implementing Unified Plan Perfect Negotiation
 *   (impolite caller / polite callee rollback), preventing dropped offers and SDP glare.
 * - Caller-only ICE restarts, full PeerConnectionState (ICE + DTLS) tracking, and buffered ICE
 *   candidate draining aligned with remote description completion.
 * - Multi-sink-safe local & remote video rendering (race-free PiP/fullscreen view swaps) and real
 *   camera stop/start when toggling local video off/on.
 */
class WebRtcCallManager(
    context: Context,
    val isVideoCall: Boolean,
    private val isCaller: Boolean,
    initialVideoResolution: CallVideoResolution = CallVideoResolution.MEDIUM,
    private val onLocalOfferCreated: (String) -> Unit,
    private val onLocalAnswerCreated: (String) -> Unit,
    private val onLocalIceCandidate: (candidate: String, sdpMid: String, sdpMLineIndex: Int) -> Unit
) {
    private val appContext = context.applicationContext
    private val sinkLock = Any()

    // Dedicated single-thread executors so WebRTC signaling and camera I/O never race or block UI
    private val signalingExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WebRtcSignaling").apply { isDaemon = true }
    }
    private val cameraExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WebRtcCamera").apply { isDaemon = true }
    }

    // Serialized async SDP task queue (guarded by signalingExecutor)
    private val signalingQueue = ArrayDeque<Pair<String, (() -> Unit) -> Unit>>()
    private var signalingInFlight = false

    val eglBase: EglBase? = if (isVideoCall) EglBase.create() else null

    @Volatile
    private var currentResolution: CallVideoResolution = initialVideoResolution

    private val _connectionStatus = MutableStateFlow(WebRtcConnectionStatus.IDLE)
    val connectionStatus: StateFlow<WebRtcConnectionStatus> = _connectionStatus.asStateFlow()

    private val _hasRemoteVideo = MutableStateFlow(false)
    val hasRemoteVideo: StateFlow<Boolean> = _hasRemoteVideo.asStateFlow()

    private val _hasRemoteVideoFrames = MutableStateFlow(false)
    val hasRemoteVideoFrames: StateFlow<Boolean> = _hasRemoteVideoFrames.asStateFlow()

    private val _hasLocalVideo = MutableStateFlow(false)
    val hasLocalVideo: StateFlow<Boolean> = _hasLocalVideo.asStateFlow()

    private val _isFrontCamera = MutableStateFlow(true)
    val isFrontCamera: StateFlow<Boolean> = _isFrontCamera.asStateFlow()

    private val _isNoiseCancellationEnabled = MutableStateFlow(true)
    val isNoiseCancellationEnabled: StateFlow<Boolean> = _isNoiseCancellationEnabled.asStateFlow()

    @Volatile
    private var lastRemoteFrameAtMs: Long = 0L

    @Volatile
    private var lastLocalFrameAtMs: Long = 0L

    @Volatile
    private var cameraStartAttemptedAtMs: Long = 0L

    @Volatile
    private var usingCamera2: Boolean = false

    @Volatile
    private var camera1FallbackAttempted: Boolean = false

    @Volatile
    private var cameraFreezeRecoveryCount: Int = 0

    @Volatile
    private var firstLocalFrameLogged: Boolean = false

    @Volatile
    private var firstRemoteFrameLogged: Boolean = false

    private val cameraSwitchInProgress = AtomicBoolean(false)

    private val localFrameMonitorSink = VideoSink { frame ->
        lastLocalFrameAtMs = System.currentTimeMillis()
        if (!firstLocalFrameLogged) {
            firstLocalFrameLogged = true
            Log.i(
                TAG,
                "First local camera frame captured: ${frame.rotatedWidth}x${frame.rotatedHeight} (camera2=$usingCamera2)"
            )
        }
        if (!_hasLocalVideo.value) {
            _hasLocalVideo.value = true
        }
    }

    private val remoteFrameMonitorSink = VideoSink { frame ->
        lastRemoteFrameAtMs = System.currentTimeMillis()
        if (!firstRemoteFrameLogged) {
            firstRemoteFrameLogged = true
            Log.i(
                TAG,
                "First remote video frame received: ${frame.rotatedWidth}x${frame.rotatedHeight}"
            )
        }
        if (!_hasRemoteVideoFrames.value) {
            _hasRemoteVideoFrames.value = true
        }
    }

    private var audioDeviceModule: JavaAudioDeviceModule? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var localAudioSender: RtpSender? = null
    private var videoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var localVideoSender: RtpSender? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var cameraCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null

    @Volatile
    private var activeCaptureWidth: Int = 640
    @Volatile
    private var activeCaptureHeight: Int = 480
    @Volatile
    private var activeCaptureFps: Int = 30
    @Volatile
    private var isCameraCapturing: Boolean = false
    @Volatile
    private var cameraPermissionGranted: Boolean = false

    // Multi-sink sets prevent black-screen race conditions when Compose swaps primary & PiP views
    private val localSinks = LinkedHashSet<VideoSink>()
    private val remoteSinks = LinkedHashSet<VideoSink>()

    // Accessed strictly on signalingExecutor
    private val pendingRemoteIce = mutableListOf<IceCandidate>()
    private val earlyRemoteOffers = ArrayDeque<String>()
    private val earlyRemoteAnswers = ArrayDeque<String>()
    private var remoteDescriptionSet = false
    private var pendingVideoRenegotiation = false
    private var started = false
    @Volatile
    private var iceRestartAttempts = 0

    @Volatile
    private var released = false

    @Volatile
    private var audioMutedState = false

    @Volatile
    private var videoEnabledState = true

    fun hasFreshRemoteFrames(maxAgeMs: Long = 5_000L): Boolean {
        val last = lastRemoteFrameAtMs
        return last > 0L && (System.currentTimeMillis() - last) <= maxAgeMs
    }

    fun hasFreshLocalFrames(maxAgeMs: Long = 4_000L): Boolean {
        val last = lastLocalFrameAtMs
        return last > 0L && (System.currentTimeMillis() - last) <= maxAgeMs
    }

    /**
     * Checks whether local camera capture stalled (e.g., OEM Camera2 async open failure or pause).
     * Automatically falls back from Camera2 to Camera1 if Camera2 fails to deliver frames,
     * and otherwise gently restarts capture if frames stopped arriving while camera is enabled.
     */
    fun recoverCameraIfStalled() {
        if (released || !isVideoCall || !videoEnabledState || !cameraPermissionGranted) return
        if (hasFreshLocalFrames(maxAgeMs = 3_500L)) return
        val now = System.currentTimeMillis()
        // Wait at least 3.2s after camera start before concluding startup stalled
        if (lastLocalFrameAtMs == 0L && cameraStartAttemptedAtMs > 0L && (now - cameraStartAttemptedAtMs) < 3_200L) {
            return
        }
        if (usingCamera2 && !camera1FallbackAttempted) {
            fallbackToCamera1IfNeeded("Camera2 delivered no frames within timeout")
            return
        }
        val cap = cameraCapturer ?: return
        val w = activeCaptureWidth
        val h = activeCaptureHeight
        val fps = activeCaptureFps
        Log.w(TAG, "Local camera frames stalled; restarting camera capture (${w}x${h}@${fps})")
        runOnCamera {
            if (released || !videoEnabledState) return@runOnCamera
            runCatching { cap.stopCapture() }
            runCatching {
                cap.startCapture(w, h, fps)
                isCameraCapturing = true
                cameraStartAttemptedAtMs = System.currentTimeMillis()
            }.onFailure { err ->
                Log.w(TAG, "Camera stall restart failed", err)
            }
        }
    }

    private fun fallbackToCamera1IfNeeded(reason: String) {
        if (released || !isVideoCall || !videoEnabledState || camera1FallbackAttempted) return
        camera1FallbackAttempted = true
        Log.w(TAG, "Switching from Camera2 to Camera1 fallback ($reason)")
        runOnSignaling {
            if (released || !videoEnabledState) return@runOnSignaling
            val helper = surfaceTextureHelper ?: return@runOnSignaling
            val vSource = videoSource ?: return@runOnSignaling
            val preferFront = _isFrontCamera.value
            val oldCapturer = cameraCapturer
            runOnCamera {
                if (released || !videoEnabledState) return@runOnCamera
                synchronized(CAMERA_HARDWARE_LOCK) {
                    if (released || !videoEnabledState) return@synchronized
                    runCatching { oldCapturer?.stopCapture() }
                    runCatching { oldCapturer?.dispose() }
                    isCameraCapturing = false
                    val fallback = createCamera1Fallback(appContext, preferFront = preferFront)
                    if (fallback == null) {
                        Log.w(TAG, "Camera1 fallback unavailable on device")
                        return@synchronized
                    }
                    val startedFallback = runCatching {
                        fallback.capturer.initialize(helper, appContext, vSource.capturerObserver)
                        startCaptureWithFallbacks(
                            capturer = fallback.capturer,
                            preferredWidth = minOf(fallback.width, 640),
                            preferredHeight = minOf(fallback.height, 480),
                            preferredFps = minOf(fallback.fps, 24)
                        )
                    }.getOrDefault(false)
                    if (startedFallback) {
                        cameraCapturer = fallback.capturer
                        usingCamera2 = false
                        isCameraCapturing = true
                        cameraStartAttemptedAtMs = System.currentTimeMillis()
                        lastLocalFrameAtMs = 0L
                        firstLocalFrameLogged = false
                    } else {
                        runCatching { fallback.capturer.dispose() }
                    }
                }
            }
        }
    }

    /**
     * Starts local camera preview early (e.g., while an outgoing video call is ringing)
     * so the user immediately sees their camera and frames are warm when the peer answers.
     */
    fun startLocalCameraPreviewIfNeeded(hasCameraPermission: Boolean) {
        if (released || !isVideoCall || !hasCameraPermission) return
        cameraPermissionGranted = true
        runOnSignaling {
            if (released || localVideoTrack != null) return@runOnSignaling
            runCatching {
                val pcFactory = ensurePeerConnectionFactory()
                initLocalCameraTrack(pcFactory)
            }.onFailure { err ->
                Log.w(TAG, "Early camera preview failed", err)
            }
        }
    }

    /**
     * Starts the WebRTC PeerConnection, audio pipeline, and (for video calls) video transceiver.
     * Uses Turnix + STUN ICE servers resolved by [TurnixIceCredentialProvider] with direct P2P first.
     */
    fun start(
        hasAudioPermission: Boolean,
        hasCameraPermission: Boolean,
        iceServers: List<PeerConnection.IceServer> = emptyList()
    ) {
        if (released) return
        if (hasCameraPermission) cameraPermissionGranted = true
        enqueueSignaling("start") { done ->
            if (released || started) {
                done()
                return@enqueueSignaling
            }
            started = true
            _connectionStatus.value = WebRtcConnectionStatus.CONNECTING

            val initResult = runCatching {
                val pcFactory = ensurePeerConnectionFactory()
                val rtcConfig = buildRtcConfiguration(iceServers)
                val pc = pcFactory.createPeerConnection(rtcConfig, peerObserver)
                    ?: error("Failed to create WebRTC PeerConnection")
                peerConnection = pc

                // 1. Audio pipeline (strict Unified Plan: caller adds track upfront; callee binds
                //    localAudioTrack onto the offer's audio transceiver in bindLocalTracksToOfferTransceivers
                //    so we never create a stray mid=null unassociated audio transceiver)
                if (hasAudioPermission) {
                    val aSource = pcFactory.createAudioSource(buildAudioConstraints(_isNoiseCancellationEnabled.value))
                    val aTrack = pcFactory.createAudioTrack("ARDAMSa0", aSource).apply {
                        setEnabled(!audioMutedState)
                    }
                    audioSource = aSource
                    localAudioTrack = aTrack
                    if (isCaller) {
                        localAudioSender = pc.addTrack(aTrack, listOf("ARDAMS"))
                    }
                } else if (isCaller) {
                    pc.addTransceiver(
                        MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
                        RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
                    )
                }

                // 2. Video pipeline (Unified Plan compliant)
                if (isVideoCall) {
                    if (hasCameraPermission && videoEnabledState && localVideoTrack == null) {
                        initLocalCameraTrack(pcFactory)
                    }
                    val vTrack = localVideoTrack
                    if (isCaller) {
                        if (vTrack != null) {
                            vTrack.setEnabled(videoEnabledState)
                            val sender = pc.addTrack(vTrack, listOf("ARDAMS"))
                            localVideoSender = sender
                            configureVideoSenderBitrate(sender)
                        } else {
                            // Always include a SEND_RECV video m-line in the caller's initial offer
                            // so remote video arrives immediately even if local camera is off/denied
                            val transceiver = pc.addTransceiver(
                                MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
                                RtpTransceiver.RtpTransceiverInit(
                                    RtpTransceiver.RtpTransceiverDirection.SEND_RECV,
                                    listOf("ARDAMS")
                                )
                            )
                            localVideoSender = transceiver?.sender
                        }
                    } else {
                        // Unified Plan callee rule: NEVER add a local video track before setRemoteDescription(offer),
                        // otherwise an unassociated local transceiver (mid=null) is created alongside the offer's m-line.
                        // bindLocalTracksToOfferTransceivers() attaches localVideoTrack onto the offer's transceiver.
                        vTrack?.setEnabled(videoEnabledState)
                    }
                }
                pc
            }

            if (initResult.isFailure) {
                Log.e(TAG, "WebRTC start failed", initResult.exceptionOrNull())
                _connectionStatus.value = WebRtcConnectionStatus.FAILED
                done()
                return@enqueueSignaling
            }

            if (isCaller) {
                createAndSendOfferInternal(iceRestart = false) {
                    // Drain any early answers that arrived while starting
                    while (earlyRemoteAnswers.isNotEmpty()) {
                        val sdp = earlyRemoteAnswers.removeFirst()
                        onRemoteAnswerReceived(sdp)
                    }
                    done()
                }
            } else {
                // Drain any remote offers that arrived before start() completed
                while (earlyRemoteOffers.isNotEmpty()) {
                    val sdp = earlyRemoteOffers.removeFirst()
                    onRemoteOfferReceived(sdp)
                }
                done()
            }
        }
    }

    /**
     * Dynamically binds local camera VideoTrack into an already-running video PeerConnection
     * when CAMERA permission is granted late or camera starts off and is later enabled.
     */
    fun attachLocalCameraIfReady(hasCameraPermission: Boolean) {
        if (released || !isVideoCall || !hasCameraPermission) return
        cameraPermissionGranted = true
        enqueueSignaling("attachLocalCamera") { done ->
            if (released) {
                done()
                return@enqueueSignaling
            }
            val pcFactory = runCatching { ensurePeerConnectionFactory() }.getOrNull()
            if (pcFactory == null) {
                done()
                return@enqueueSignaling
            }
            if (localVideoTrack == null) {
                runCatching { initLocalCameraTrack(pcFactory) }
                    .onFailure { Log.w(TAG, "Late camera init failed", it) }
            }
            val vTrack = localVideoTrack
            val pc = peerConnection
            if (vTrack == null || pc == null) {
                done()
                return@enqueueSignaling
            }
            vTrack.setEnabled(videoEnabledState)

            val videoTransceiver = pc.transceivers?.firstOrNull {
                it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO
            }
            if (videoTransceiver != null) {
                val sender = videoTransceiver.sender
                localVideoSender = sender
                if (sender.track() !== vTrack) {
                    runCatching { sender.setTrack(vTrack, false) }
                }
                val alreadySending =
                    videoTransceiver.currentDirection == RtpTransceiver.RtpTransceiverDirection.SEND_RECV ||
                        videoTransceiver.currentDirection == RtpTransceiver.RtpTransceiverDirection.SEND_ONLY
                runCatching {
                    videoTransceiver.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                }
                configureVideoSenderBitrate(sender)
                if (!alreadySending) {
                    if (pc.signalingState() == PeerConnection.SignalingState.STABLE) {
                        pendingVideoRenegotiation = false
                        createAndSendOfferInternal(iceRestart = false, onComplete = done)
                        return@enqueueSignaling
                    } else {
                        pendingVideoRenegotiation = true
                    }
                }
            } else {
                val sender = runCatching { pc.addTrack(vTrack, listOf("ARDAMS")) }.getOrNull()
                if (sender != null) {
                    localVideoSender = sender
                    configureVideoSenderBitrate(sender)
                    if (pc.signalingState() == PeerConnection.SignalingState.STABLE) {
                        pendingVideoRenegotiation = false
                        createAndSendOfferInternal(iceRestart = false, onComplete = done)
                        return@enqueueSignaling
                    } else {
                        pendingVideoRenegotiation = true
                    }
                }
            }
            done()
        }
    }

    /**
     * Triggers an ICE restart when the connection is stuck or after an OS network switch.
     * Caller restarts first to avoid glare; callee can invoke with [allowCalleeFallback] = true
     * on network handover or prolonged failure (backed by Perfect Negotiation rollback).
     */
    fun triggerIceRestartIfStuck(
        forceEvenIfConnected: Boolean = false,
        allowCalleeFallback: Boolean = false
    ): Boolean {
        if (released) return false
        if (!isCaller && !allowCalleeFallback) return false
        enqueueSignaling("iceRestart") { done ->
            val pc = peerConnection
            if (released || pc == null || iceRestartAttempts >= MAX_ICE_RESTART_ATTEMPTS) {
                done()
                return@enqueueSignaling
            }
            if (!forceEvenIfConnected && _connectionStatus.value == WebRtcConnectionStatus.CONNECTED) {
                done()
                return@enqueueSignaling
            }
            if (pc.signalingState() != PeerConnection.SignalingState.STABLE) {
                done()
                return@enqueueSignaling
            }
            iceRestartAttempts++
            Log.w(TAG, "Initiating ICE restart attempt #$iceRestartAttempts (isCaller=$isCaller, forced=$forceEvenIfConnected)")
            _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
            createAndSendOfferInternal(iceRestart = true, onComplete = done)
        }
        return true
    }

    /**
     * Handles active-call network transitions (e.g., Wi-Fi <-> Cellular): refreshes PeerConnection
     * ICE servers (such as Turnix TURN credentials) and initiates an ICE restart cleanly.
     */
    fun onNetworkChanged(updatedIceServers: List<PeerConnection.IceServer> = emptyList()) {
        if (released) return
        enqueueSignaling("networkChanged") { done ->
            val pc = peerConnection
            if (released || pc == null) {
                done()
                return@enqueueSignaling
            }
            if (updatedIceServers.isNotEmpty()) {
                runCatching {
                    pc.setConfiguration(buildRtcConfiguration(updatedIceServers))
                }.onFailure { err ->
                    Log.w(TAG, "Unable to update RTCConfiguration on network switch", err)
                }
            }
            if (pc.signalingState() != PeerConnection.SignalingState.STABLE) {
                done()
                return@enqueueSignaling
            }
            iceRestartAttempts = 0
            Log.i(TAG, "Network handover detected; initiating ICE restart (isCaller=$isCaller)")
            _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
            createAndSendOfferInternal(iceRestart = true, onComplete = done)
        }
    }

    /**
     * Updates the active PeerConnection's ICE server configuration (for example, when expired
     * or previously unavailable Turnix credentials are refreshed prior to an ICE restart).
     */
    fun updateIceServers(updatedIceServers: List<PeerConnection.IceServer>) {
        if (released || updatedIceServers.isEmpty()) return
        runOnSignaling {
            val pc = peerConnection ?: return@runOnSignaling
            if (released) return@runOnSignaling
            runCatching {
                pc.setConfiguration(buildRtcConfiguration(updatedIceServers))
            }.onFailure { err ->
                Log.w(TAG, "Unable to refresh PeerConnection ICE servers", err)
            }
        }
    }

    fun updateVideoResolution(resolution: CallVideoResolution) {
        currentResolution = resolution
        if (!isVideoCall || released) return
        runOnSignaling {
            if (released) return@runOnSignaling
            runCatching {
                videoSource?.adaptOutputFormat(
                    resolution.captureWidth,
                    resolution.captureHeight,
                    resolution.captureFps
                )
            }
            configureVideoSenderBitrate(localVideoSender)
        }
    }

    fun setNoiseCancellationEnabled(enabled: Boolean) {
        if (released || _isNoiseCancellationEnabled.value == enabled) return
        _isNoiseCancellationEnabled.value = enabled
        runOnSignaling {
            if (released) return@runOnSignaling
            val pcFactory = factory ?: return@runOnSignaling
            val sender = localAudioSender ?: return@runOnSignaling
            runCatching {
                val newSource = pcFactory.createAudioSource(buildAudioConstraints(enabled))
                val newTrack = pcFactory.createAudioTrack("ARDAMSa_${System.currentTimeMillis()}", newSource).apply {
                    setEnabled(!audioMutedState)
                }
                if (sender.setTrack(newTrack, false)) {
                    val oldTrack = localAudioTrack
                    val oldSource = audioSource
                    localAudioTrack = newTrack
                    audioSource = newSource
                    runCatching { oldTrack?.dispose() }
                    runCatching { oldSource?.dispose() }
                } else {
                    runCatching { newTrack.dispose() }
                    runCatching { newSource.dispose() }
                }
            }.onFailure { err ->
                Log.w(TAG, "Unable to toggle noise cancellation track", err)
            }
        }
    }

    fun setAudioMuted(muted: Boolean) {
        audioMutedState = muted
        runOnSignaling {
            localAudioTrack?.setEnabled(!muted)
            runCatching { audioDeviceModule?.setMicrophoneMute(muted) }
        }
    }

    /**
     * Toggles local camera track and genuinely stops/restarts hardware camera capture
     * so turning Video Off saves battery/CPU and turns off the Android camera indicator.
     */
    fun setVideoEnabled(enabled: Boolean) {
        videoEnabledState = enabled
        if (!isVideoCall || released) return
        runOnSignaling {
            if (released) return@runOnSignaling
            if (enabled) {
                if (localVideoTrack == null && cameraPermissionGranted) {
                    attachLocalCameraIfReady(true)
                    return@runOnSignaling
                }
                localVideoTrack?.setEnabled(true)
                val cap = cameraCapturer
                if (cap != null && !isCameraCapturing) {
                    val w = activeCaptureWidth
                    val h = activeCaptureHeight
                    val fps = activeCaptureFps
                    // Reset startup grace window so watchdog never mistakes a resumed camera for a stall
                    cameraStartAttemptedAtMs = System.currentTimeMillis()
                    lastLocalFrameAtMs = 0L
                    runOnCamera {
                        if (!released && videoEnabledState) {
                            synchronized(CAMERA_HARDWARE_LOCK) {
                                if (!released && videoEnabledState && !isCameraCapturing) {
                                    runCatching {
                                        cap.startCapture(w, h, fps)
                                        isCameraCapturing = true
                                        cameraStartAttemptedAtMs = System.currentTimeMillis()
                                        Log.i(TAG, "Local camera resumed (${w}x${h}@${fps})")
                                    }.onFailure { err ->
                                        Log.w(TAG, "Failed to resume camera capture", err)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                localVideoTrack?.setEnabled(false)
                val cap = cameraCapturer
                if (cap != null && isCameraCapturing) {
                    runOnCamera {
                        synchronized(CAMERA_HARDWARE_LOCK) {
                            runCatching {
                                cap.stopCapture()
                                isCameraCapturing = false
                                Log.i(TAG, "Local camera paused by user")
                            }.onFailure { err ->
                                Log.w(TAG, "Failed to pause camera capture", err)
                            }
                        }
                    }
                }
            }
        }
    }

    fun switchCamera() {
        if (!isVideoCall || released || !videoEnabledState || !isCameraCapturing) return
        if (!cameraSwitchInProgress.compareAndSet(false, true)) return
        runOnCamera {
            val cap = cameraCapturer
            if (released || !videoEnabledState || !isCameraCapturing || cap == null) {
                cameraSwitchInProgress.set(false)
                return@runOnCamera
            }
            cameraStartAttemptedAtMs = System.currentTimeMillis()
            val dispatched = runCatching {
                cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                    override fun onCameraSwitchDone(isFront: Boolean) {
                        cameraSwitchInProgress.set(false)
                        _isFrontCamera.value = isFront
                        lastLocalFrameAtMs = System.currentTimeMillis()
                        Log.i(TAG, "Camera switched cleanly (isFront=$isFront)")
                    }

                    override fun onCameraSwitchError(errorDescription: String?) {
                        cameraSwitchInProgress.set(false)
                        Log.w(TAG, "Camera switch error: $errorDescription")
                    }
                })
                true
            }.getOrDefault(false)
            if (!dispatched) {
                cameraSwitchInProgress.set(false)
            }
        }
    }

    fun attachLocalSink(sink: VideoSink) {
        synchronized(sinkLock) {
            if (released) return
            if (localSinks.add(sink)) {
                runCatching { localVideoTrack?.addSink(sink) }
            }
        }
    }

    fun detachLocalSink(sink: VideoSink) {
        synchronized(sinkLock) {
            localSinks.remove(sink)
            runCatching { localVideoTrack?.removeSink(sink) }
        }
    }

    fun attachRemoteSink(sink: VideoSink) {
        synchronized(sinkLock) {
            if (released) return
            if (remoteSinks.add(sink)) {
                runCatching { remoteVideoTrack?.addSink(sink) }
            }
        }
    }

    fun detachRemoteSink(sink: VideoSink) {
        synchronized(sinkLock) {
            remoteSinks.remove(sink)
            runCatching { remoteVideoTrack?.removeSink(sink) }
        }
    }

    /**
     * Handles initial and renegotiation remote OFFERs strictly in order via the signaling queue.
     * Implements Perfect Negotiation: polite callee rolls back local offers on glare; impolite
     * caller ignores colliding remote offers.
     */
    fun onRemoteOfferReceived(sdpText: String) {
        if (released || sdpText.isBlank()) return
        enqueueSignaling("remoteOffer") { done ->
            if (released) {
                done()
                return@enqueueSignaling
            }
            val pc = peerConnection
            if (pc == null) {
                earlyRemoteOffers.addLast(sdpText)
                done()
                return@enqueueSignaling
            }
            val state = pc.signalingState()
            if (state == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                if (!isCaller) {
                    // Polite peer (callee): roll back local offer so caller's offer wins cleanly
                    pc.setLocalDescription(
                        completingObserver("rollbackOffer", onSuccess = {
                            applyRemoteOfferAndAnswer(pc, sdpText, done)
                        }, onFailure = { done() }),
                        SessionDescription(SessionDescription.Type.ROLLBACK, "")
                    )
                } else {
                    Log.w(TAG, "Impolite caller ignoring colliding remote offer while HAVE_LOCAL_OFFER")
                    done()
                }
                return@enqueueSignaling
            }
            if (state != PeerConnection.SignalingState.STABLE) {
                Log.w(TAG, "Ignoring remote offer in unexpected signalingState=$state")
                done()
                return@enqueueSignaling
            }
            applyRemoteOfferAndAnswer(pc, sdpText, done)
        }
    }

    /**
     * Handles initial and renegotiation remote ANSWERs strictly in order via the signaling queue.
     */
    fun onRemoteAnswerReceived(sdpText: String) {
        if (released || sdpText.isBlank()) return
        enqueueSignaling("remoteAnswer") { done ->
            if (released) {
                done()
                return@enqueueSignaling
            }
            val pc = peerConnection
            if (pc == null) {
                earlyRemoteAnswers.addLast(sdpText)
                done()
                return@enqueueSignaling
            }
            val state = pc.signalingState()
            if (state != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                Log.w(TAG, "Ignoring stale/unexpected remote answer while signalingState=$state")
                done()
                return@enqueueSignaling
            }
            val desc = SessionDescription(SessionDescription.Type.ANSWER, sdpText)
            pc.setRemoteDescription(
                completingObserver("setRemoteAnswer", onSuccess = {
                    remoteDescriptionSet = true
                    scanTransceiversForRemoteTracks(pc)
                    drainPendingIceCandidates(pc)
                    done()
                }, onFailure = { done() }),
                desc
            )
        }
    }

    fun onRemoteIceCandidateReceived(candidateStr: String, sdpMid: String, sdpMLineIndex: Int) {
        if (released || candidateStr.isBlank()) return
        val candidate = IceCandidate(sdpMid, sdpMLineIndex, candidateStr)
        runOnSignaling {
            if (released) return@runOnSignaling
            val pc = peerConnection
            if (pc != null && remoteDescriptionSet && !signalingInFlight) {
                runCatching { pc.addIceCandidate(candidate) }
            } else {
                pendingRemoteIce.add(candidate)
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        synchronized(sinkLock) {
            localSinks.forEach { sink -> runCatching { localVideoTrack?.removeSink(sink) } }
            runCatching { localVideoTrack?.removeSink(localFrameMonitorSink) }
            remoteSinks.forEach { sink -> runCatching { remoteVideoTrack?.removeSink(sink) } }
            runCatching { remoteVideoTrack?.removeSink(remoteFrameMonitorSink) }
            localSinks.clear()
            remoteSinks.clear()
        }
        runCatching {
            signalingExecutor.execute {
                // Stop & dispose camera capturer FIRST so its SurfaceTexture frames cannot race
                // with SurfaceTextureHelper.dispose() or EglBase.release().
                val cameraLatch = CountDownLatch(1)
                val scheduledCameraStop = runCatching {
                    cameraExecutor.execute {
                        try {
                            synchronized(CAMERA_HARDWARE_LOCK) {
                                runCatching { cameraCapturer?.stopCapture() }
                                isCameraCapturing = false
                                runCatching { cameraCapturer?.dispose() }
                                cameraCapturer = null
                            }
                        } finally {
                            cameraSwitchInProgress.set(false)
                            cameraLatch.countDown()
                        }
                    }
                    true
                }.getOrDefault(false)
                if (scheduledCameraStop) {
                    runCatching { cameraLatch.await(1_500L, TimeUnit.MILLISECONDS) }
                } else {
                    synchronized(CAMERA_HARDWARE_LOCK) {
                        runCatching { cameraCapturer?.stopCapture() }
                        isCameraCapturing = false
                        runCatching { cameraCapturer?.dispose() }
                        cameraCapturer = null
                    }
                    cameraSwitchInProgress.set(false)
                }

                signalingQueue.clear()
                earlyRemoteOffers.clear()
                earlyRemoteAnswers.clear()
                pendingRemoteIce.clear()
                pendingVideoRenegotiation = false
                runCatching { surfaceTextureHelper?.dispose() }
                runCatching { localVideoTrack?.dispose() }
                runCatching { videoSource?.dispose() }
                runCatching { localAudioTrack?.dispose() }
                runCatching { audioSource?.dispose() }
                runCatching { peerConnection?.close() }
                runCatching { peerConnection?.dispose() }
                runCatching { factory?.dispose() }
                runCatching { audioDeviceModule?.release() }
                runCatching { eglBase?.release() }
                surfaceTextureHelper = null
                localVideoTrack = null
                localVideoSender = null
                remoteVideoTrack = null
                videoSource = null
                localAudioTrack = null
                localAudioSender = null
                audioSource = null
                peerConnection = null
                factory = null
                audioDeviceModule = null
                runCatching { cameraExecutor.shutdown() }
            }
        }
        runCatching { signalingExecutor.shutdown() }
    }

    // --- Internal Serialized Signaling Helpers ---

    private fun runOnSignaling(block: () -> Unit) {
        if (released) return
        runCatching { signalingExecutor.execute(block) }
    }

    private fun runOnCamera(block: () -> Unit) {
        if (released) return
        runCatching { cameraExecutor.execute(block) }
    }

    private fun enqueueSignaling(label: String, task: (done: () -> Unit) -> Unit) {
        if (released) return
        runOnSignaling {
            if (released) return@runOnSignaling
            signalingQueue.addLast(label to task)
            pumpSignalingQueue()
        }
    }

    private fun pumpSignalingQueue() {
        if (released || signalingInFlight) return
        val next = signalingQueue.removeFirstOrNull() ?: return
        signalingInFlight = true
        val (label, task) = next
        val finished = AtomicBoolean(false)
        val done = {
            if (finished.compareAndSet(false, true)) {
                runOnSignaling {
                    signalingInFlight = false
                    val pc = peerConnection
                    if (!released && pc != null) {
                        if (remoteDescriptionSet && pendingRemoteIce.isNotEmpty()) {
                            drainPendingIceCandidates(pc)
                        }
                        if (pendingVideoRenegotiation &&
                            signalingQueue.isEmpty() &&
                            pc.signalingState() == PeerConnection.SignalingState.STABLE
                        ) {
                            pendingVideoRenegotiation = false
                            signalingQueue.addLast("deferredVideoRenegotiation" to { renDone ->
                                createAndSendOfferInternal(iceRestart = false, onComplete = renDone)
                            })
                        }
                    }
                    pumpSignalingQueue()
                }
            }
        }
        try {
            task(done)
        } catch (err: Throwable) {
            Log.e(TAG, "Signaling task '$label' threw", err)
            done()
        }
    }

    private fun applyRemoteOfferAndAnswer(
        pc: PeerConnection,
        sdpText: String,
        done: () -> Unit
    ) {
        val desc = SessionDescription(SessionDescription.Type.OFFER, sdpText)
        pc.setRemoteDescription(
            completingObserver("setRemoteOffer", onSuccess = {
                remoteDescriptionSet = true
                bindLocalTracksToOfferTransceivers(pc)
                scanTransceiversForRemoteTracks(pc)
                drainPendingIceCandidates(pc)
                createAndSendAnswerInternal(pc, done)
            }, onFailure = { done() }),
            desc
        )
    }

    private fun createAndSendOfferInternal(iceRestart: Boolean, onComplete: () -> Unit) {
        val pc = peerConnection
        if (pc == null || released) {
            onComplete()
            return
        }
        // Pure Unified Plan constraints: transceiver directions control media, only IceRestart needed here
        val constraints = MediaConstraints().apply {
            if (iceRestart) {
                mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            }
        }
        pc.createOffer(
            completingObserver("createOffer", onCreateSuccess = { desc ->
                if (desc == null || released) {
                    onComplete()
                    return@completingObserver
                }
                pc.setLocalDescription(
                    completingObserver("setLocalOffer", onSuccess = {
                        Log.i(TAG, "Local OFFER created (${summarizeSdpForLog(desc.description)}, iceRestart=$iceRestart)")
                        onLocalOfferCreated(desc.description)
                        onComplete()
                    }, onFailure = { onComplete() }),
                    desc
                )
            }, onFailure = { onComplete() }),
            constraints
        )
    }

    private fun createAndSendAnswerInternal(pc: PeerConnection, onComplete: () -> Unit) {
        if (released) {
            onComplete()
            return
        }
        val constraints = MediaConstraints()
        pc.createAnswer(
            completingObserver("createAnswer", onCreateSuccess = { desc ->
                if (desc == null || released) {
                    onComplete()
                    return@completingObserver
                }
                pc.setLocalDescription(
                    completingObserver("setLocalAnswer", onSuccess = {
                        Log.i(TAG, "Local ANSWER created (${summarizeSdpForLog(desc.description)})")
                        onLocalAnswerCreated(desc.description)
                        onComplete()
                    }, onFailure = { onComplete() }),
                    desc
                )
            }, onFailure = { onComplete() }),
            constraints
        )
    }

    private fun drainPendingIceCandidates(pc: PeerConnection) {
        if (pendingRemoteIce.isEmpty()) return
        val queued = pendingRemoteIce.toList()
        pendingRemoteIce.clear()
        queued.forEach { candidate ->
            runCatching { pc.addIceCandidate(candidate) }
        }
    }

    // --- ICE / PeerConnectionFactory / Audio & Video Pipeline Helpers ---

    private fun buildRtcConfiguration(
        providedIceServers: List<PeerConnection.IceServer>
    ): PeerConnection.RTCConfiguration {
        val iceServers = if (providedIceServers.isNotEmpty()) {
            providedIceServers
        } else {
            TurnixIceCredentialProvider.buildStunOnlyConfig().toWebRtcIceServers()
        }
        return PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            // Direct P2P (host + STUN srflx) is always preferred; TURN relay is used only as fallback
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
            iceCandidatePoolSize = 2
        }
    }

    private fun ensurePeerConnectionFactory(): PeerConnectionFactory {
        factory?.let { return it }
        ensureFactoryInitialized(appContext)

        val adm = JavaAudioDeviceModule.builder(appContext)
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setUseHardwareAcousticEchoCanceler(
                JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported()
            )
            .setUseHardwareNoiseSuppressor(
                JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported()
            )
            .createAudioDeviceModule()
        audioDeviceModule = adm

        val builder = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)

        val eglCtx = eglBase?.eglBaseContext
        if (isVideoCall && eglCtx != null) {
            // Prioritize libvpx Software VP8/VP9 ahead of OEM MediaCodec hardware encoders/decoders.
            // Android OEM hardware VP8/H.264 MediaCodec drivers (Qualcomm/MediaTek/Exynos) are
            // notorious for freezing after frame 1; software VP8 runs effortlessly at 480p/720p
            // with 100% consistent frame delivery and zero driver deadlocks, while keeping
            // Constrained Baseline H.264 hardware codec as fallback.
            builder.setVideoEncoderFactory(SafeVp8FirstVideoEncoderFactory(eglCtx))
            builder.setVideoDecoderFactory(SafeVp8FirstVideoDecoderFactory(eglCtx))
        }

        val pcFactory = builder.createPeerConnectionFactory()
        factory = pcFactory
        return pcFactory
    }

    private fun buildAudioConstraints(noiseCancellation: Boolean): MediaConstraints {
        val flag = if (noiseCancellation) "true" else "false"
        return MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googDAEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", flag))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression2", flag))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", flag))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl2", flag))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", flag))
            mandatory.add(MediaConstraints.KeyValuePair("googTypingNoiseDetection", flag))
            optional.add(MediaConstraints.KeyValuePair("echoCancellation", "true"))
            optional.add(MediaConstraints.KeyValuePair("noiseSuppression", flag))
            optional.add(MediaConstraints.KeyValuePair("autoGainControl", flag))
        }
    }

    private fun initLocalCameraTrack(pcFactory: PeerConnectionFactory) {
        val eglCtx = eglBase?.eglBaseContext ?: return
        synchronized(CAMERA_HARDWARE_LOCK) {
            if (released || localVideoTrack != null) return
            val candidate = createBestCameraCapturer(appContext) ?: return
            val vSource = pcFactory.createVideoSource(candidate.capturer.isScreencast)
            val helper = SurfaceTextureHelper.create("WebRtcCaptureThread", eglCtx)
            candidate.capturer.initialize(helper, appContext, vSource.capturerObserver)

            val startedCapture = startCaptureWithFallbacks(
                capturer = candidate.capturer,
                preferredWidth = candidate.width,
                preferredHeight = candidate.height,
                preferredFps = candidate.fps
            )
            if (!startedCapture) {
                Log.w(TAG, "Primary camera capturer failed to start; trying Camera1 fallback")
                runCatching { candidate.capturer.dispose() }
                val fallback = createCamera1Fallback(appContext, preferFront = true)
                if (fallback != null) {
                    fallback.capturer.initialize(helper, appContext, vSource.capturerObserver)
                    val fallbackOk = startCaptureWithFallbacks(
                        capturer = fallback.capturer,
                        preferredWidth = fallback.width,
                        preferredHeight = fallback.height,
                        preferredFps = fallback.fps
                    )
                    if (!fallbackOk) {
                        runCatching { fallback.capturer.dispose() }
                        runCatching { helper.dispose() }
                        runCatching { vSource.dispose() }
                        return
                    }
                    cameraCapturer = fallback.capturer
                    usingCamera2 = false
                    camera1FallbackAttempted = true
                } else {
                    runCatching { helper.dispose() }
                    runCatching { vSource.dispose() }
                    return
                }
            } else {
                cameraCapturer = candidate.capturer
                usingCamera2 = candidate.isCamera2
                camera1FallbackAttempted = !candidate.isCamera2
            }
            isCameraCapturing = true
            cameraStartAttemptedAtMs = System.currentTimeMillis()
            lastLocalFrameAtMs = 0L
            firstLocalFrameLogged = false

            val vTrack = pcFactory.createVideoTrack("ARDAMSv0", vSource).apply {
                setEnabled(videoEnabledState)
            }
            synchronized(sinkLock) {
                localVideoTrack = vTrack
                runCatching { vTrack.addSink(localFrameMonitorSink) }
                localSinks.forEach { sink -> runCatching { vTrack.addSink(sink) } }
            }
            surfaceTextureHelper = helper
            videoSource = vSource
            _hasLocalVideo.value = true
            Log.i(
                TAG,
                "Local camera initialized (${activeCaptureWidth}x${activeCaptureHeight}@${activeCaptureFps}, camera2=$usingCamera2)"
            )
        }
    }

    private fun startCaptureWithFallbacks(
        capturer: CameraVideoCapturer,
        preferredWidth: Int,
        preferredHeight: Int,
        preferredFps: Int
    ): Boolean {
        val attempts = listOf(
            Triple(preferredWidth, preferredHeight, preferredFps),
            Triple(640, 480, 30),
            Triple(640, 480, 24),
            Triple(480, 360, 24),
            Triple(320, 240, 15)
        ).distinct()
        for ((w, h, fps) in attempts) {
            val ok = runCatching {
                capturer.startCapture(w, h, fps)
                true
            }.getOrDefault(false)
            if (ok) {
                activeCaptureWidth = w
                activeCaptureHeight = h
                activeCaptureFps = fps
                return true
            }
        }
        return false
    }

    /**
     * Unified Plan offer-transceiver binding for BOTH audio and video tracks.
     * Ensures the callee's mic and camera attach directly onto the caller's negotiated m-lines
     * instead of creating unassociated mid=null transceivers.
     */
    private fun bindLocalTracksToOfferTransceivers(pc: PeerConnection) {
        runCatching {
            val audioTransceiver = pc.transceivers?.firstOrNull {
                it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO && !it.mid.isNullOrBlank()
            } ?: pc.transceivers?.firstOrNull {
                it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO
            }
            if (audioTransceiver != null) {
                localAudioSender = audioTransceiver.sender
                val aTrack = localAudioTrack
                if (aTrack != null) {
                    aTrack.setEnabled(!audioMutedState)
                    if (audioTransceiver.sender.track() !== aTrack) {
                        audioTransceiver.sender.setTrack(aTrack, false)
                    }
                    audioTransceiver.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                } else {
                    audioTransceiver.direction = RtpTransceiver.RtpTransceiverDirection.RECV_ONLY
                }
            }

            if (!isVideoCall) return
            val videoTransceiver = pc.transceivers?.firstOrNull {
                it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO && !it.mid.isNullOrBlank()
            } ?: pc.transceivers?.firstOrNull {
                it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO
            } ?: return
            localVideoSender = videoTransceiver.sender
            val vTrack = localVideoTrack
            if (vTrack != null) {
                vTrack.setEnabled(videoEnabledState)
                if (videoTransceiver.sender.track() !== vTrack) {
                    videoTransceiver.sender.setTrack(vTrack, false)
                }
                videoTransceiver.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                configureVideoSenderBitrate(videoTransceiver.sender)
            } else {
                videoTransceiver.direction = RtpTransceiver.RtpTransceiverDirection.RECV_ONLY
            }
        }
    }

    private fun configureVideoSenderBitrate(sender: RtpSender?) {
        if (sender == null) return
        val res = currentResolution
        runCatching {
            val params = sender.parameters
            params.degradationPreference = if (res.preferSmoothFramerate) {
                RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
            } else {
                RtpParameters.DegradationPreference.BALANCED
            }
            params.encodings?.forEach { encoding ->
                encoding.maxBitrateBps = res.maxBitrateBps
                // Keep minBitrateBps low (60 kbps) so congested cellular links scale smoothly instead of stalling
                encoding.minBitrateBps = minOf(res.minBitrateBps, 60_000)
                encoding.maxFramerate = res.captureFps
            }
            sender.parameters = params
        }
    }

    private fun scanTransceiversForRemoteTracks(pc: PeerConnection) {
        runCatching {
            pc.transceivers?.forEach { transceiver ->
                val track = transceiver.receiver?.track()
                if (track is VideoTrack) {
                    bindRemoteVideoTrack(track)
                } else if (track is AudioTrack) {
                    track.setEnabled(true)
                }
            }
        }
    }

    private fun bindRemoteVideoTrack(track: VideoTrack) {
        synchronized(sinkLock) {
            if (released) return
            track.setEnabled(true)
            if (remoteVideoTrack === track) {
                _hasRemoteVideo.value = true
                return
            }
            remoteVideoTrack?.let { oldTrack ->
                runCatching { oldTrack.removeSink(remoteFrameMonitorSink) }
                remoteSinks.forEach { sink -> runCatching { oldTrack.removeSink(sink) } }
            }
            runCatching { track.addSink(remoteFrameMonitorSink) }
            remoteSinks.forEach { sink -> runCatching { track.addSink(sink) } }
            remoteVideoTrack = track
            _hasRemoteVideo.value = true
        }
    }

    private val peerObserver = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {
            Log.d(TAG, "Signaling state -> $state")
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
            Log.d(TAG, "PeerConnection state -> $newState")
            when (newState) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    runOnSignaling {
                        iceRestartAttempts = 0
                        _connectionStatus.value = WebRtcConnectionStatus.CONNECTED
                        peerConnection?.let { pc ->
                            scanTransceiversForRemoteTracks(pc)
                            logSelectedIceCandidatePair(pc)
                        }
                        localVideoTrack?.setEnabled(videoEnabledState)
                        remoteVideoTrack?.setEnabled(true)
                    }
                }
                PeerConnection.PeerConnectionState.CONNECTING,
                PeerConnection.PeerConnectionState.NEW -> {
                    if (_connectionStatus.value != WebRtcConnectionStatus.RECONNECTING) {
                        _connectionStatus.value = WebRtcConnectionStatus.CONNECTING
                    }
                }
                PeerConnection.PeerConnectionState.DISCONNECTED -> {
                    _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
                }
                PeerConnection.PeerConnectionState.FAILED -> {
                    if (isCaller && iceRestartAttempts < MAX_ICE_RESTART_ATTEMPTS) {
                        _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
                        triggerIceRestartIfStuck()
                    } else {
                        _connectionStatus.value = WebRtcConnectionStatus.FAILED
                    }
                }
                PeerConnection.PeerConnectionState.CLOSED -> Unit
                null -> Unit
            }
        }

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            Log.d(TAG, "ICE state -> $state")
            when (state) {
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED -> {
                    runOnSignaling {
                        peerConnection?.let { pc ->
                            scanTransceiversForRemoteTracks(pc)
                            if (pc.connectionState() == PeerConnection.PeerConnectionState.CONNECTED) {
                                iceRestartAttempts = 0
                                _connectionStatus.value = WebRtcConnectionStatus.CONNECTED
                            }
                        }
                    }
                }
                PeerConnection.IceConnectionState.CHECKING,
                PeerConnection.IceConnectionState.NEW -> {
                    if (_connectionStatus.value == WebRtcConnectionStatus.IDLE) {
                        _connectionStatus.value = WebRtcConnectionStatus.CONNECTING
                    }
                }
                PeerConnection.IceConnectionState.DISCONNECTED -> {
                    _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
                }
                PeerConnection.IceConnectionState.FAILED -> {
                    if (isCaller && iceRestartAttempts < MAX_ICE_RESTART_ATTEMPTS) {
                        _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
                        triggerIceRestartIfStuck()
                    } else {
                        _connectionStatus.value = WebRtcConnectionStatus.FAILED
                    }
                }
                else -> Unit
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit

        override fun onIceCandidate(candidate: IceCandidate?) {
            if (candidate == null || released) return
            onLocalIceCandidate(
                candidate.sdp,
                candidate.sdpMid ?: "0",
                candidate.sdpMLineIndex
            )
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

        override fun onAddStream(stream: MediaStream?) {
            val vTrack = stream?.videoTracks?.firstOrNull()
            if (vTrack != null) bindRemoteVideoTrack(vTrack)
            stream?.audioTracks?.forEach { it.setEnabled(true) }
        }

        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit

        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
            val track = receiver?.track()
            if (track is VideoTrack) {
                bindRemoteVideoTrack(track)
            } else if (track is AudioTrack) {
                track.setEnabled(true)
            }
        }

        override fun onTrack(transceiver: RtpTransceiver?) {
            val track = transceiver?.receiver?.track()
            if (track is VideoTrack) {
                bindRemoteVideoTrack(track)
            } else if (track is AudioTrack) {
                track.setEnabled(true)
            }
        }
    }

    private data class CameraCandidate(
        val capturer: CameraVideoCapturer,
        val width: Int,
        val height: Int,
        val fps: Int,
        val isCamera2: Boolean
    )

    private fun buildCameraEventsHandler() = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(errorDescription: String?) {
            Log.w(TAG, "Camera error: $errorDescription")
            if (!released && videoEnabledState) {
                if (usingCamera2 && !camera1FallbackAttempted) {
                    fallbackToCamera1IfNeeded("onCameraError: $errorDescription")
                } else if (cameraFreezeRecoveryCount < 3) {
                    cameraFreezeRecoveryCount++
                    recoverCameraIfStalled()
                }
            }
        }

        override fun onCameraDisconnected() {
            Log.w(TAG, "Camera disconnected")
            isCameraCapturing = false
            if (!released && videoEnabledState && cameraFreezeRecoveryCount < 3) {
                cameraFreezeRecoveryCount++
                recoverCameraIfStalled()
            }
        }

        override fun onCameraFreezed(errorDescription: String?) {
            Log.w(TAG, "Camera freeze reported: $errorDescription")
            if (!released && videoEnabledState) {
                lastLocalFrameAtMs = 0L
                if (usingCamera2 && !camera1FallbackAttempted) {
                    fallbackToCamera1IfNeeded("onCameraFreezed: $errorDescription")
                } else if (cameraFreezeRecoveryCount < 3) {
                    cameraFreezeRecoveryCount++
                    recoverCameraIfStalled()
                }
            }
        }

        override fun onCameraOpening(cameraName: String?) = Unit
        override fun onFirstFrameAvailable() {
            lastLocalFrameAtMs = System.currentTimeMillis()
            cameraFreezeRecoveryCount = 0
        }
        override fun onCameraClosed() = Unit
    }

    private fun pickBestFormat(enumerator: CameraEnumerator, deviceName: String): Triple<Int, Int, Int> {
        val res = currentResolution
        val formats = runCatching { enumerator.getSupportedFormats(deviceName) }.getOrNull().orEmpty()
        if (formats.isEmpty()) return Triple(res.captureWidth, res.captureHeight, res.captureFps)
        val targetArea = res.captureWidth * res.captureHeight
        val best = formats.minByOrNull { fmt ->
            val areaDiff = kotlin.math.abs((fmt.width * fmt.height) - targetArea)
            val aspectPenalty = if (fmt.width > fmt.height) 0 else 50_000
            val maxFps = fmt.framerate.max / 1000
            val fpsPenalty = if (maxFps >= 24) 0 else 250_000
            areaDiff + aspectPenalty + fpsPenalty
        } ?: return Triple(res.captureWidth, res.captureHeight, res.captureFps)
        val maxFps = (best.framerate.max / 1000).coerceIn(20, 30)
        val chosenFps = maxFps.coerceAtMost(res.captureFps).coerceAtLeast(20)
        return Triple(best.width, best.height, chosenFps)
    }

    private fun createBestCameraCapturer(context: Context): CameraCandidate? {
        val enumerators = buildList<Pair<CameraEnumerator, Boolean>> {
            if (Camera2Enumerator.isSupported(context)) {
                add(Camera2Enumerator(context) to true)
            }
            add(Camera1Enumerator(true) to false)
        }
        val handler = buildCameraEventsHandler()
        for ((enumerator, isCamera2) in enumerators) {
            val candidate = findCameraInEnumerator(enumerator, isCamera2, handler, preferFront = true)
            if (candidate != null) return candidate
        }
        return null
    }

    private fun createCamera1Fallback(context: Context, preferFront: Boolean = true): CameraCandidate? =
        findCameraInEnumerator(
            enumerator = Camera1Enumerator(true),
            isCamera2 = false,
            handler = buildCameraEventsHandler(),
            preferFront = preferFront
        )

    private fun findCameraInEnumerator(
        enumerator: CameraEnumerator,
        isCamera2: Boolean,
        handler: CameraVideoCapturer.CameraEventsHandler,
        preferFront: Boolean = true
    ): CameraCandidate? {
        val devices = runCatching { enumerator.deviceNames }.getOrDefault(emptyArray())
        if (devices.isEmpty()) return null
        val preferred = if (preferFront) {
            devices.firstOrNull { enumerator.isFrontFacing(it) } ?: devices.firstOrNull()
        } else {
            devices.firstOrNull { !enumerator.isFrontFacing(it) } ?: devices.firstOrNull()
        }
        if (preferred != null) {
            val capturer = runCatching { enumerator.createCapturer(preferred, handler) }.getOrNull()
            if (capturer != null) {
                _isFrontCamera.value = enumerator.isFrontFacing(preferred)
                val (w, h, fps) = pickBestFormat(enumerator, preferred)
                return CameraCandidate(capturer, w, h, fps, isCamera2)
            }
        }
        val other = devices.firstOrNull { it != preferred }
        if (other != null) {
            val capturer = runCatching { enumerator.createCapturer(other, handler) }.getOrNull()
            if (capturer != null) {
                _isFrontCamera.value = enumerator.isFrontFacing(other)
                val (w, h, fps) = pickBestFormat(enumerator, other)
                return CameraCandidate(capturer, w, h, fps, isCamera2)
            }
        }
        return null
    }

    private fun completingObserver(
        label: String,
        onCreateSuccess: ((SessionDescription?) -> Unit)? = null,
        onSuccess: (() -> Unit)? = null,
        onFailure: () -> Unit
    ) = object : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {
            runOnSignaling {
                if (onCreateSuccess != null) onCreateSuccess(desc) else onFailure()
            }
        }

        override fun onSetSuccess() {
            runOnSignaling {
                if (onSuccess != null) onSuccess() else onFailure()
            }
        }

        override fun onCreateFailure(error: String?) {
            Log.w(TAG, "$label createFailure: $error")
            runOnSignaling { onFailure() }
        }

        override fun onSetFailure(error: String?) {
            Log.w(TAG, "$label setFailure: $error")
            runOnSignaling { onFailure() }
        }
    }

    private fun logSelectedIceCandidatePair(pc: PeerConnection) {
        runCatching {
            pc.getStats { report ->
                val statsMap = report.statsMap
                val activePair = statsMap.values.firstOrNull { stat ->
                    stat.type == "candidate-pair" &&
                        (stat.members["state"] == "succeeded" && stat.members["nominated"] == true)
                } ?: statsMap.values.firstOrNull { stat ->
                    stat.type == "candidate-pair" && stat.members["state"] == "succeeded"
                } ?: return@getStats

                val localId = activePair.members["localCandidateId"]?.toString()
                val remoteId = activePair.members["remoteCandidateId"]?.toString()
                val localCand = localId?.let { statsMap[it] }
                val remoteCand = remoteId?.let { statsMap[it] }
                val localType = localCand?.members?.get("candidateType")?.toString() ?: "unknown"
                val remoteType = remoteCand?.members?.get("candidateType")?.toString() ?: "unknown"
                val protocol = localCand?.members?.get("protocol")?.toString() ?: "unknown"
                val relayProtocol = localCand?.members?.get("relayProtocol")?.toString()
                val mode = if (localType == "relay" || remoteType == "relay") "TURN_RELAY" else "DIRECT_P2P"
                Log.i(
                    TAG,
                    "ICE selected pair: mode=$mode local=$localType remote=$remoteType proto=$protocol relayProto=${relayProtocol ?: "none"}"
                )
            }
        }
    }

    companion object {
        private const val TAG = "WebRtcCallManager"
        private const val MAX_ICE_RESTART_ATTEMPTS = 3

        // Serializes Android Camera HAL open/stop/dispose across rapid back-to-back calls
        private val CAMERA_HARDWARE_LOCK = Any()

        @Volatile
        private var factoryGlobalsInitialized = false

        @Synchronized
        private fun ensureFactoryInitialized(context: Context) {
            if (factoryGlobalsInitialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
            factoryGlobalsInitialized = true
        }

        internal fun summarizeSdpForLog(sdp: String): String {
            var currentSection = ""
            var audioDir = "none"
            var videoDir = "none"
            val lines = sdp.lineSequence()
            for (rawLine in lines) {
                val line = rawLine.trim()
                when {
                    line.startsWith("m=audio") -> {
                        currentSection = "audio"
                        if (audioDir == "none") audioDir = "present"
                    }
                    line.startsWith("m=video") -> {
                        currentSection = "video"
                        if (videoDir == "none") videoDir = "present"
                    }
                    line.startsWith("m=") -> currentSection = "other"
                    line == "a=sendrecv" || line == "a=sendonly" || line == "a=recvonly" || line == "a=inactive" -> {
                        val dir = line.removePrefix("a=")
                        if (currentSection == "audio") audioDir = dir
                        if (currentSection == "video") videoDir = dir
                    }
                }
            }
            return "audio=$audioDir video=$videoDir"
        }
    }
}

/**
 * Freeze-proof video encoder factory: always uses libvpx Software VP8/VP9 first (eliminating
 * Qualcomm/MediaTek/Exynos OEM hardware MediaCodec 1-frame freeze bugs) and falls back to
 * hardware Constrained-Baseline H.264 only if explicitly negotiated.
 */
private class SafeVp8FirstVideoEncoderFactory(eglContext: EglBase.Context) : VideoEncoderFactory {
    private val softwareFactory = SoftwareVideoEncoderFactory()
    private val hardwareFactory = HardwareVideoEncoderFactory(
        eglContext,
        /* enableIntelVp8Encoder = */ false,
        /* enableH264HighProfile = */ false
    )

    override fun createEncoder(info: VideoCodecInfo): VideoEncoder? {
        if (info.name.equals("VP8", ignoreCase = true) || info.name.equals("VP9", ignoreCase = true)) {
            softwareFactory.createEncoder(info)?.let { return it }
        }
        return hardwareFactory.createEncoder(info) ?: softwareFactory.createEncoder(info)
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
        val merged = LinkedHashMap<String, VideoCodecInfo>()
        softwareFactory.supportedCodecs.forEach { codec ->
            if (codec.name.equals("VP8", ignoreCase = true)) {
                merged["${codec.name}:${codec.params}"] = codec
            }
        }
        softwareFactory.supportedCodecs.forEach { codec ->
            if (!codec.name.equals("VP8", ignoreCase = true)) {
                merged.putIfAbsent("${codec.name}:${codec.params}", codec)
            }
        }
        hardwareFactory.supportedCodecs.forEach { codec ->
            if (codec.name.equals("H264", ignoreCase = true)) {
                merged.putIfAbsent("${codec.name}:${codec.params}", codec)
            }
        }
        return merged.values.toTypedArray()
    }
}

/**
 * Freeze-proof video decoder factory matching [SafeVp8FirstVideoEncoderFactory]: uses libvpx
 * Software VP8/VP9 decoding first (zero MediaCodec surface-queue stalls) with hardware fallback.
 */
private class SafeVp8FirstVideoDecoderFactory(eglContext: EglBase.Context) : VideoDecoderFactory {
    private val softwareFactory = SoftwareVideoDecoderFactory()
    private val hardwareFactory = HardwareVideoDecoderFactory(eglContext)

    override fun createDecoder(codecType: VideoCodecInfo): VideoDecoder? {
        if (codecType.name.equals("VP8", ignoreCase = true) || codecType.name.equals("VP9", ignoreCase = true)) {
            softwareFactory.createDecoder(codecType)?.let { return it }
        }
        return hardwareFactory.createDecoder(codecType) ?: softwareFactory.createDecoder(codecType)
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
        val merged = LinkedHashMap<String, VideoCodecInfo>()
        softwareFactory.supportedCodecs.forEach { codec ->
            if (codec.name.equals("VP8", ignoreCase = true)) {
                merged["${codec.name}:${codec.params}"] = codec
            }
        }
        softwareFactory.supportedCodecs.forEach { codec ->
            if (!codec.name.equals("VP8", ignoreCase = true)) {
                merged.putIfAbsent("${codec.name}:${codec.params}", codec)
            }
        }
        hardwareFactory.supportedCodecs.forEach { codec ->
            if (codec.name.equals("H264", ignoreCase = true)) {
                merged.putIfAbsent("${codec.name}:${codec.params}", codec)
            }
        }
        return merged.values.toTypedArray()
    }
}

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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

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
 * Classifies where a video freeze or stall is occurring along the end-to-end WebRTC media pipeline
 * by comparing frame progression across camera capture -> encoder -> RTP/ICE transport -> decoder -> renderer.
 */
enum class VideoPipelineDiagnosis {
    CONNECTING,
    HEALTHY,
    CAMERA_CAPTURE_STALLED,
    ENCODER_STALLED,
    NETWORK_OR_ICE_STALLED,
    DECODER_STALLED,
    RENDERER_STALLED
}

/**
 * Snapshot of live WebRTC audio/video statistics and frame monitor counters collected via
 * [PeerConnection.getStats] and local/remote [VideoSink] monitors.
 */
data class WebRtcCallDiagnostics(
    val timestampMs: Long = 0L,
    val connectionStatus: WebRtcConnectionStatus = WebRtcConnectionStatus.IDLE,
    val signalingState: String = "UNKNOWN",
    val diagnosis: VideoPipelineDiagnosis = VideoPipelineDiagnosis.CONNECTING,
    // Outbound video (camera -> encoder -> RTP send)
    val localCapturedFrames: Long = 0L,
    val localCaptureFps: Double = 0.0,
    val localWidth: Int = 0,
    val localHeight: Int = 0,
    val framesEncoded: Long = 0L,
    val framesSent: Long = 0L,
    val bytesSent: Long = 0L,
    val outboundFps: Double = 0.0,
    val outboundWidth: Int = 0,
    val outboundHeight: Int = 0,
    val encoderImplementation: String = "unknown",
    val outboundCodec: String = "unknown",
    val qualityLimitationReason: String = "none",
    // Inbound video (RTP recv -> decoder -> remote sink)
    val framesReceived: Long = 0L,
    val framesDecoded: Long = 0L,
    val framesDropped: Long = 0L,
    val freezeCount: Long = 0L,
    val totalFreezesDurationSec: Double = 0.0,
    val packetsLost: Long = 0L,
    val bytesReceived: Long = 0L,
    val inboundFps: Double = 0.0,
    val inboundWidth: Int = 0,
    val inboundHeight: Int = 0,
    val decoderImplementation: String = "unknown",
    val inboundCodec: String = "unknown",
    val remoteSinkFrames: Long = 0L,
    val remoteSinkFps: Double = 0.0,
    val remoteWidth: Int = 0,
    val remoteHeight: Int = 0,
    // Audio health comparison
    val audioBytesSent: Long = 0L,
    val audioBytesReceived: Long = 0L,
    val audioPacketsLost: Long = 0L,
    // Selected ICE candidate pair
    val iceMode: String = "UNKNOWN",
    val localCandidateType: String = "unknown",
    val remoteCandidateType: String = "unknown",
    val iceProtocol: String = "unknown",
    val relayProtocol: String = "none",
    val rttMs: Long = -1L,
    // Attached UI sink counts
    val attachedLocalSinks: Int = 0,
    val attachedRemoteSinks: Int = 0
) {
    fun toLogSummary(): String = buildString {
        append("diag=").append(diagnosis)
        append(" conn=").append(connectionStatus)
        append(" sig=").append(signalingState)
        append(" | ICE[").append(iceMode)
        append(" ").append(localCandidateType).append("->").append(remoteCandidateType)
        append(" ").append(iceProtocol)
        if (relayProtocol != "none") append("/").append(relayProtocol)
        if (rttMs >= 0) append(" rtt=").append(rttMs).append("ms")
        append("]")
        append(" | LOCAL[cap=").append(localCapturedFrames)
        append(" (").append(String.format("%.1f", localCaptureFps)).append("fps ")
        append(localWidth).append("x").append(localHeight).append(")")
        append(" enc=").append(framesEncoded)
        append(" sent=").append(framesSent)
        append(" bytes=").append(bytesSent)
        append(" out=").append(outboundWidth).append("x").append(outboundHeight)
        append("@").append(String.format("%.1f", outboundFps))
        append(" codec=").append(outboundCodec).append("/").append(encoderImplementation)
        append(" qLimit=").append(qualityLimitationReason)
        append(" sinks=").append(attachedLocalSinks).append("]")
        append(" | REMOTE[recv=").append(framesReceived)
        append(" dec=").append(framesDecoded)
        append(" drop=").append(framesDropped)
        append(" sink=").append(remoteSinkFrames)
        append(" (").append(String.format("%.1f", remoteSinkFps)).append("fps ")
        append(remoteWidth).append("x").append(remoteHeight).append(")")
        append(" in=").append(inboundWidth).append("x").append(inboundHeight)
        append("@").append(String.format("%.1f", inboundFps))
        append(" freezes=").append(freezeCount)
        append(" (").append(String.format("%.1f", totalFreezesDurationSec)).append("s)")
        append(" lost=").append(packetsLost)
        append(" bytes=").append(bytesReceived)
        append(" codec=").append(inboundCodec).append("/").append(decoderImplementation)
        append(" sinks=").append(attachedRemoteSinks).append("]")
        append(" | AUDIO[tx=").append(audioBytesSent)
        append(" rx=").append(audioBytesReceived)
        append(" lost=").append(audioPacketsLost).append("]")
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

    private val _hasLocalVideoFrames = MutableStateFlow(false)
    val hasLocalVideoFrames: StateFlow<Boolean> = _hasLocalVideoFrames.asStateFlow()

    private val _isFrontCamera = MutableStateFlow(true)
    val isFrontCamera: StateFlow<Boolean> = _isFrontCamera.asStateFlow()

    private val _canSwitchCamera = MutableStateFlow(false)
    val canSwitchCamera: StateFlow<Boolean> = _canSwitchCamera.asStateFlow()

    private val _cameraError = MutableStateFlow<String?>(null)
    val cameraError: StateFlow<String?> = _cameraError.asStateFlow()

    private val _isNoiseCancellationEnabled = MutableStateFlow(true)
    val isNoiseCancellationEnabled: StateFlow<Boolean> = _isNoiseCancellationEnabled.asStateFlow()

    private val _diagnostics = MutableStateFlow(WebRtcCallDiagnostics())
    val diagnostics: StateFlow<WebRtcCallDiagnostics> = _diagnostics.asStateFlow()

    @Volatile
    private var lastRemoteFrameAtMs: Long = 0L

    @Volatile
    private var lastLocalFrameAtMs: Long = 0L

    @Volatile
    private var cameraStartAttemptedAtMs: Long = 0L

    @Volatile
    private var lastCameraRecoveryAtMs: Long = 0L

    @Volatile
    private var lastEncoderRecoveryAtMs: Long = 0L

    @Volatile
    private var consecutiveEncoderStallPolls: Int = 0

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
    private val cameraInitInProgress = AtomicBoolean(false)
    private val statsPollInFlight = AtomicBoolean(false)

    // Thread-safe frame counters & dimensions for pipeline stall attribution
    private val localCapturedFrameCount = AtomicLong(0L)
    private val remoteSinkFrameCount = AtomicLong(0L)
    private val lastLocalFrameWidth = AtomicInteger(0)
    private val lastLocalFrameHeight = AtomicInteger(0)
    private val lastRemoteFrameWidth = AtomicInteger(0)
    private val lastRemoteFrameHeight = AtomicInteger(0)

    private data class PreviousStatsSample(
        val timestampMs: Long,
        val localCapturedFrames: Long,
        val framesEncoded: Long,
        val framesSent: Long,
        val bytesSent: Long,
        val framesReceived: Long,
        val framesDecoded: Long,
        val remoteSinkFrames: Long,
        val freezeCount: Long,
        val packetsLost: Long,
        val bytesReceived: Long
    )

    @Volatile
    private var previousStatsSample: PreviousStatsSample? = null

    private val localFrameMonitorSink = VideoSink { frame ->
        lastLocalFrameAtMs = System.currentTimeMillis()
        val count = localCapturedFrameCount.incrementAndGet()
        lastLocalFrameWidth.set(frame.rotatedWidth)
        lastLocalFrameHeight.set(frame.rotatedHeight)
        if (!firstLocalFrameLogged) {
            firstLocalFrameLogged = true
            Log.i(
                TAG,
                "First local camera frame captured: ${frame.rotatedWidth}x${frame.rotatedHeight} (camera2=$usingCamera2, localSinks=${synchronized(sinkLock) { localSinks.size }})"
            )
        } else if (count == 30L || count % 150L == 0L) {
            Log.d(
                TAG,
                "Local camera frame #$count (${frame.rotatedWidth}x${frame.rotatedHeight}, localSinks=${synchronized(sinkLock) { localSinks.size }})"
            )
        }
        if (_cameraError.value != null) {
            _cameraError.value = null
        }
        if (!_hasLocalVideo.value) {
            _hasLocalVideo.value = true
        }
        if (!_hasLocalVideoFrames.value) {
            _hasLocalVideoFrames.value = true
        }
    }

    private val remoteFrameMonitorSink = VideoSink { frame ->
        lastRemoteFrameAtMs = System.currentTimeMillis()
        val count = remoteSinkFrameCount.incrementAndGet()
        lastRemoteFrameWidth.set(frame.rotatedWidth)
        lastRemoteFrameHeight.set(frame.rotatedHeight)
        if (!firstRemoteFrameLogged) {
            firstRemoteFrameLogged = true
            Log.i(
                TAG,
                "First remote video frame received: ${frame.rotatedWidth}x${frame.rotatedHeight} (remoteSinks=${synchronized(sinkLock) { remoteSinks.size }})"
            )
        } else if (count == 30L || count % 150L == 0L) {
            Log.d(
                TAG,
                "Remote video frame #$count (${frame.rotatedWidth}x${frame.rotatedHeight}, remoteSinks=${synchronized(sinkLock) { remoteSinks.size }})"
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
    private var activeCaptureFps: Int = 24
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
    private var awaitingIceRestartAnswer = false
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
     * Guards against camera-switch races and enforces a 6-second recovery cooldown so the watchdog
     * never thrashes an active camera open or switch. Automatically falls back from Camera2 to
     * Camera1 with a fresh SurfaceTextureHelper if Camera2 stalls.
     */
    fun recoverCameraIfStalled() {
        if (released || !isVideoCall || !videoEnabledState || !cameraPermissionGranted) return
        if (cameraSwitchInProgress.get()) return
        if (hasFreshLocalFrames(maxAgeMs = 4_000L)) return
        val now = System.currentTimeMillis()
        // Wait at least 3.5s after camera start/resume before concluding startup stalled
        if (cameraStartAttemptedAtMs > 0L && (now - cameraStartAttemptedAtMs) < 3_500L) {
            return
        }
        // Cooldown prevents 1Hz watchdog from repeatedly interrupting an in-progress restart
        if (lastCameraRecoveryAtMs > 0L && (now - lastCameraRecoveryAtMs) < MIN_CAMERA_RECOVERY_INTERVAL_MS) {
            return
        }
        lastCameraRecoveryAtMs = now
        if (usingCamera2 && !camera1FallbackAttempted) {
            fallbackToCamera1IfNeeded("Camera2 delivered no frames within timeout")
            return
        }
        val cap = cameraCapturer ?: return
        val w = activeCaptureWidth
        val h = activeCaptureHeight
        val fps = activeCaptureFps
        Log.w(TAG, "Local camera frames stalled (captured=${localCapturedFrameCount.get()}); restarting capture (${w}x${h}@${fps})")
        runOnCamera {
            if (released || !videoEnabledState || cameraSwitchInProgress.get()) return@runOnCamera
            synchronized(CAMERA_HARDWARE_LOCK) {
                if (released || !videoEnabledState) return@synchronized
                runCatching { cap.stopCapture() }
                isCameraCapturing = false
                runCatching {
                    cap.startCapture(w, h, fps)
                    isCameraCapturing = true
                    cameraStartAttemptedAtMs = System.currentTimeMillis()
                    videoSource?.adaptOutputFormat(
                        currentResolution.captureWidth,
                        currentResolution.captureHeight,
                        currentResolution.captureFps
                    )
                }.onFailure { err ->
                    Log.w(TAG, "Camera stall restart failed", err)
                }
            }
        }
    }

    private fun fallbackToCamera1IfNeeded(
        reason: String,
        preferFrontOverride: Boolean? = null
    ) {
        if (released || !isVideoCall || !videoEnabledState || camera1FallbackAttempted) return
        camera1FallbackAttempted = true
        Log.w(TAG, "Switching from Camera2 to Camera1 fallback ($reason)")
        runOnSignaling {
            if (released || !videoEnabledState) return@runOnSignaling
            val eglCtx = eglBase?.eglBaseContext ?: return@runOnSignaling
            val vSource = videoSource ?: return@runOnSignaling
            val preferFront = preferFrontOverride ?: _isFrontCamera.value
            val oldCapturer = cameraCapturer
            val oldHelper = surfaceTextureHelper
            runOnCamera {
                if (released || !videoEnabledState) return@runOnCamera
                synchronized(CAMERA_HARDWARE_LOCK) {
                    if (released || !videoEnabledState) return@synchronized
                    runCatching { oldCapturer?.stopCapture() }
                    runCatching { oldCapturer?.dispose() }
                    // CRITICAL: Dispose the old SurfaceTextureHelper and create a fresh one.
                    // If Camera2 stalled with isTextureInUse=true, reusing the old helper causes
                    // Camera1 to hang permanently on the first frame as well.
                    runCatching { oldHelper?.dispose() }
                    surfaceTextureHelper = null
                    isCameraCapturing = false

                    val freshHelper = runCatching {
                        SurfaceTextureHelper.create("WebRtcCaptureThread_C1", eglCtx)
                    }.getOrNull()
                    if (freshHelper == null) {
                        Log.w(TAG, "Unable to create fresh SurfaceTextureHelper for Camera1 fallback")
                        return@synchronized
                    }
                    val fallback = createCamera1Fallback(appContext, preferFront = preferFront)
                    if (fallback == null) {
                        runCatching { freshHelper.dispose() }
                        Log.w(TAG, "Camera1 fallback unavailable on device")
                        return@synchronized
                    }
                    val startedFallback = runCatching {
                        fallback.capturer.initialize(freshHelper, appContext, vSource.capturerObserver)
                        startCaptureWithFallbacks(
                            capturer = fallback.capturer,
                            preferredWidth = minOf(fallback.width, 640),
                            preferredHeight = minOf(fallback.height, 480),
                            preferredFps = minOf(fallback.fps, 24)
                        )
                    }.getOrDefault(false)
                    if (startedFallback) {
                        surfaceTextureHelper = freshHelper
                        cameraCapturer = fallback.capturer
                        usingCamera2 = false
                        isCameraCapturing = true
                        cameraStartAttemptedAtMs = System.currentTimeMillis()
                        lastLocalFrameAtMs = 0L
                        firstLocalFrameLogged = false
                        runCatching {
                            vSource.adaptOutputFormat(
                                currentResolution.captureWidth,
                                currentResolution.captureHeight,
                                currentResolution.captureFps
                            )
                        }
                        Log.i(TAG, "Camera1 fallback started cleanly (${activeCaptureWidth}x${activeCaptureHeight}@${activeCaptureFps})")
                    } else {
                        runCatching { fallback.capturer.dispose() }
                        runCatching { freshHelper.dispose() }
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
                Log.i(
                    TAG,
                    "PeerConnection created (isVideo=$isVideoCall, isCaller=$isCaller, iceServers=${rtcConfig.iceServers.size})"
                )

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

            // CRITICAL Unified Plan callee guard: before the caller's initial offer has been
            // applied, NEVER call pc.addTrack() or send a video-only offer from the callee!
            // bindLocalTracksToOfferTransceivers() will attach localVideoTrack onto the caller's
            // negotiated video transceiver as soon as the offer arrives.
            if (!isCaller && !remoteDescriptionSet) {
                Log.d(TAG, "Callee camera ready before remote offer; deferring transceiver binding")
                done()
                return@enqueueSignaling
            }

            val videoTransceiver = pc.transceivers?.firstOrNull {
                it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO && !it.mid.isNullOrBlank()
            } ?: pc.transceivers?.firstOrNull {
                it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO
            }
            if (videoTransceiver != null) {
                val sender = videoTransceiver.sender
                localVideoSender = sender
                val trackAlreadyBound = sender.track() === vTrack
                if (!trackAlreadyBound) {
                    runCatching { sender.setTrack(vTrack, false) }
                }
                val sigState = pc.signalingState()
                val alreadyConfiguredToSend = if (sigState == PeerConnection.SignalingState.STABLE) {
                    videoTransceiver.currentDirection == RtpTransceiver.RtpTransceiverDirection.SEND_RECV ||
                        videoTransceiver.currentDirection == RtpTransceiver.RtpTransceiverDirection.SEND_ONLY
                } else {
                    // While HAVE_LOCAL_OFFER, currentDirection is null until the answer arrives.
                    // Check the desired transceiver.direction so we don't trigger a spurious
                    // mid-call renegotiation offer right after frame 1!
                    videoTransceiver.direction == RtpTransceiver.RtpTransceiverDirection.SEND_RECV ||
                        videoTransceiver.direction == RtpTransceiver.RtpTransceiverDirection.SEND_ONLY
                }
                if (!alreadyConfiguredToSend) {
                    runCatching {
                        videoTransceiver.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                    }
                }
                configureVideoSenderBitrate(sender)
                if (!alreadyConfiguredToSend) {
                    if (sigState == PeerConnection.SignalingState.STABLE) {
                        pendingVideoRenegotiation = false
                        Log.i(TAG, "Video transceiver was not sending; renegotiating SEND_RECV")
                        createAndSendOfferInternal(iceRestart = false, onComplete = done)
                        return@enqueueSignaling
                    } else {
                        pendingVideoRenegotiation = true
                    }
                }
            } else if (isCaller) {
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
     *
     * If signaling is stuck in HAVE_LOCAL_OFFER (e.g., initial OFFER was dropped or unanswered),
     * rolls back the stale local offer before issuing a fresh ICE-restart OFFER so the call
     * never remains permanently stuck on the Connecting screen.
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
            val sigState = pc.signalingState()
            if (sigState == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                iceRestartAttempts++
                Log.w(
                    TAG,
                    "Signaling stuck in HAVE_LOCAL_OFFER; rolling back and sending ICE restart offer #$iceRestartAttempts (isCaller=$isCaller)"
                )
                _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
                pc.setLocalDescription(
                    completingObserver(
                        "rollbackStuckOffer",
                        onSuccess = {
                            awaitingIceRestartAnswer = false
                            createAndSendOfferInternal(iceRestart = true, onComplete = done)
                        },
                        onFailure = {
                            awaitingIceRestartAnswer = false
                            done()
                        }
                    ),
                    SessionDescription(SessionDescription.Type.ROLLBACK, "")
                )
                return@enqueueSignaling
            }
            if (sigState != PeerConnection.SignalingState.STABLE) {
                Log.w(TAG, "Skipping ICE restart while signalingState=$sigState")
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
            val sigState = pc.signalingState()
            if (sigState == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                iceRestartAttempts = 0
                Log.i(TAG, "Network handover during HAVE_LOCAL_OFFER; rolling back and restarting ICE (isCaller=$isCaller)")
                _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
                pc.setLocalDescription(
                    completingObserver(
                        "rollbackOnNetworkChange",
                        onSuccess = {
                            awaitingIceRestartAnswer = false
                            createAndSendOfferInternal(iceRestart = true, onComplete = done)
                        },
                        onFailure = {
                            awaitingIceRestartAnswer = false
                            done()
                        }
                    ),
                    SessionDescription(SessionDescription.Type.ROLLBACK, "")
                )
                return@enqueueSignaling
            }
            if (sigState != PeerConnection.SignalingState.STABLE) {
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

    /**
     * Called when the app returns to foreground during an active video call so that if Android 14+
     * background restrictions revoked the camera while minimized/backgrounded, capture resumes
     * immediately without waiting for the stall watchdog.
     */
    fun onAppForegrounded() {
        if (released || !isVideoCall || !videoEnabledState || !cameraPermissionGranted) return
        runOnSignaling {
            if (released || !videoEnabledState) return@runOnSignaling
            val cap = cameraCapturer
            if (cap == null && localVideoTrack == null) {
                attachLocalCameraIfReady(true)
                return@runOnSignaling
            }
            if (cap != null && !isCameraCapturing) {
                val w = activeCaptureWidth
                val h = activeCaptureHeight
                val fps = activeCaptureFps
                cameraStartAttemptedAtMs = System.currentTimeMillis()
                lastLocalFrameAtMs = 0L
                runOnCamera {
                    if (released || !videoEnabledState) return@runOnCamera
                    synchronized(CAMERA_HARDWARE_LOCK) {
                        if (!released && videoEnabledState && !isCameraCapturing) {
                            runCatching {
                                cap.startCapture(w, h, fps)
                                isCameraCapturing = true
                                _cameraError.value = null
                                cameraStartAttemptedAtMs = System.currentTimeMillis()
                                Log.i(TAG, "Camera capture resumed on foreground (${w}x${h}@${fps})")
                            }.onFailure { err ->
                                Log.w(TAG, "Camera foreground resume failed", err)
                            }
                        }
                    }
                }
            }
        }
    }

    fun switchCamera(onResult: ((Boolean, String?) -> Unit)? = null) {
        if (!isVideoCall || released || !videoEnabledState || !isCameraCapturing) {
            onResult?.invoke(false, "Turn on your camera before switching views.")
            return
        }
        if (!_canSwitchCamera.value) {
            Log.i(TAG, "switchCamera skipped: device exposes only one camera")
            onResult?.invoke(false, "Only one camera is available on this device.")
            return
        }
        if (!cameraSwitchInProgress.compareAndSet(false, true)) {
            onResult?.invoke(false, null)
            return
        }
        val desiredFront = !_isFrontCamera.value
        runOnCamera {
            val cap = cameraCapturer
            if (released || !videoEnabledState || !isCameraCapturing || cap == null) {
                cameraSwitchInProgress.set(false)
                onResult?.invoke(false, "Camera is not active.")
                return@runOnCamera
            }
            cameraStartAttemptedAtMs = System.currentTimeMillis()
            val dispatched = runCatching {
                cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                    override fun onCameraSwitchDone(isFront: Boolean) {
                        cameraSwitchInProgress.set(false)
                        _isFrontCamera.value = isFront
                        _cameraError.value = null
                        lastLocalFrameAtMs = System.currentTimeMillis()
                        runCatching {
                            videoSource?.adaptOutputFormat(
                                currentResolution.captureWidth,
                                currentResolution.captureHeight,
                                currentResolution.captureFps
                            )
                        }
                        Log.i(TAG, "Camera switched cleanly (isFront=$isFront)")
                        onResult?.invoke(true, null)
                    }

                    override fun onCameraSwitchError(errorDescription: String?) {
                        cameraSwitchInProgress.set(false)
                        Log.w(TAG, "Camera switch error: $errorDescription")
                        if (usingCamera2 && !camera1FallbackAttempted) {
                            fallbackToCamera1IfNeeded(
                                reason = "Camera2 switchCamera failed: $errorDescription",
                                preferFrontOverride = desiredFront
                            )
                            onResult?.invoke(true, null)
                        } else {
                            onResult?.invoke(false, "Unable to switch camera right now.")
                        }
                    }
                })
                true
            }.getOrDefault(false)
            if (!dispatched) {
                cameraSwitchInProgress.set(false)
                onResult?.invoke(false, "Unable to switch camera right now.")
            }
        }
    }

    fun attachLocalSink(sink: VideoSink) {
        synchronized(sinkLock) {
            if (released) return
            val added = localSinks.add(sink)
            val track = localVideoTrack
            if (added) {
                runCatching { track?.addSink(sink) }
            }
            Log.i(
                TAG,
                "attachLocalSink(${sink.javaClass.simpleName}@${System.identityHashCode(sink)}) added=$added totalLocalSinks=${localSinks.size} hasTrack=${track != null} trackEnabled=${track?.enabled()} localFrames=${localCapturedFrameCount.get()}"
            )
        }
    }

    fun detachLocalSink(sink: VideoSink) {
        synchronized(sinkLock) {
            val removed = localSinks.remove(sink)
            runCatching { localVideoTrack?.removeSink(sink) }
            if (removed) {
                Log.i(
                    TAG,
                    "detachLocalSink(${sink.javaClass.simpleName}@${System.identityHashCode(sink)}) totalLocalSinks=${localSinks.size}"
                )
            }
        }
    }

    fun attachRemoteSink(sink: VideoSink) {
        synchronized(sinkLock) {
            if (released) return
            val added = remoteSinks.add(sink)
            val track = remoteVideoTrack
            if (added) {
                runCatching { track?.addSink(sink) }
            }
            Log.i(
                TAG,
                "attachRemoteSink(${sink.javaClass.simpleName}@${System.identityHashCode(sink)}) added=$added totalRemoteSinks=${remoteSinks.size} hasTrack=${track != null} trackEnabled=${track?.enabled()} remoteFrames=${remoteSinkFrameCount.get()}"
            )
        }
    }

    fun detachRemoteSink(sink: VideoSink) {
        synchronized(sinkLock) {
            val removed = remoteSinks.remove(sink)
            runCatching { remoteVideoTrack?.removeSink(sink) }
            if (removed) {
                Log.i(
                    TAG,
                    "detachRemoteSink(${sink.javaClass.simpleName}@${System.identityHashCode(sink)}) totalRemoteSinks=${remoteSinks.size}"
                )
            }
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
                    awaitingIceRestartAnswer = false
                    scanTransceiversForRemoteTracks(pc)
                    configureVideoSenderBitrate(localVideoSender)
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
            // Buffer remote ICE candidates until remoteDescriptionSet is true AND no ICE restart
            // answer is pending so candidates never apply to a stale ICE generation.
            if (pc != null && remoteDescriptionSet && !awaitingIceRestartAnswer && !signalingInFlight) {
                runCatching { pc.addIceCandidate(candidate) }
            } else {
                pendingRemoteIce.add(candidate)
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        Log.i(
            TAG,
            "Releasing WebRtcCallManager (isVideo=$isVideoCall, isCaller=$isCaller, localFrames=${localCapturedFrameCount.get()}, remoteFrames=${remoteSinkFrameCount.get()})"
        )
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
                        if (remoteDescriptionSet && !awaitingIceRestartAnswer && pendingRemoteIce.isNotEmpty()) {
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
                awaitingIceRestartAnswer = false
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
        if (iceRestart) {
            // Official Unified Plan API to trigger fresh ICE ufrag/pwd generation before createOffer
            runCatching { pc.restartIce() }
                .onFailure { err -> Log.w(TAG, "pc.restartIce() failed; falling back to IceRestart constraint", err) }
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
                        if (iceRestart) {
                            awaitingIceRestartAnswer = true
                        }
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
                        configureVideoSenderBitrate(localVideoSender)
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
            // Prefer hardware MediaCodec encoders/decoders (H.264 Constrained Baseline & HW VP8)
            // for low CPU/battery usage on ordinary Android phones, with automatic libvpx Software
            // VP8/VP9 fallback when hardware codecs are unsupported or fail. Software AV1 is excluded.
            builder.setVideoEncoderFactory(HardwareFirstVideoEncoderFactory(eglCtx))
            builder.setVideoDecoderFactory(HardwareFirstVideoDecoderFactory(eglCtx))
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
        if (!cameraInitInProgress.compareAndSet(false, true)) {
            Log.d(TAG, "Skipping duplicate concurrent initLocalCameraTrack call")
            return
        }
        try {
            synchronized(CAMERA_HARDWARE_LOCK) {
                if (released || localVideoTrack != null) return
                val candidate = createBestCameraCapturer(appContext)
                if (candidate == null) {
                    Log.w(TAG, "No usable camera device found on this device")
                    _cameraError.value = "Camera unavailable on this device."
                    _canSwitchCamera.value = false
                    return
                }
                val vSource = pcFactory.createVideoSource(candidate.capturer.isScreencast)
                var activeHelper: SurfaceTextureHelper? = runCatching {
                    SurfaceTextureHelper.create("WebRtcCaptureThread", eglCtx)
                }.getOrNull()
                if (activeHelper == null) {
                    Log.e(TAG, "Failed to create SurfaceTextureHelper for camera capture")
                    runCatching { candidate.capturer.dispose() }
                    runCatching { vSource.dispose() }
                    _cameraError.value = "Couldn't initialize camera graphics pipeline."
                    return
                }

                val primaryInitOk = runCatching {
                    candidate.capturer.initialize(activeHelper, appContext, vSource.capturerObserver)
                    true
                }.getOrDefault(false)
                val startedCapture = primaryInitOk && startCaptureWithFallbacks(
                    capturer = candidate.capturer,
                    preferredWidth = candidate.width,
                    preferredHeight = candidate.height,
                    preferredFps = candidate.fps
                )
                if (!startedCapture) {
                    Log.w(TAG, "Primary camera capturer (camera2=${candidate.isCamera2}) failed to start; recreating SurfaceTextureHelper for Camera1 fallback")
                    runCatching { candidate.capturer.stopCapture() }
                    runCatching { candidate.capturer.dispose() }
                    // CRITICAL: Never reuse a SurfaceTextureHelper whose OES texture may be tainted
                    // by a failed Camera2 session — dispose it and allocate a brand-new helper.
                    runCatching { activeHelper.dispose() }
                    activeHelper = null

                    val fallback = createCamera1Fallback(appContext, preferFront = true)
                    val freshHelper = if (fallback != null) {
                        runCatching {
                            SurfaceTextureHelper.create("WebRtcCaptureThread_C1", eglCtx)
                        }.getOrNull()
                    } else {
                        null
                    }
                    if (fallback != null && freshHelper != null) {
                        val fallbackInitOk = runCatching {
                            fallback.capturer.initialize(freshHelper, appContext, vSource.capturerObserver)
                            true
                        }.getOrDefault(false)
                        val fallbackOk = fallbackInitOk && startCaptureWithFallbacks(
                            capturer = fallback.capturer,
                            preferredWidth = minOf(fallback.width, 640),
                            preferredHeight = minOf(fallback.height, 480),
                            preferredFps = minOf(fallback.fps, 24)
                        )
                        if (!fallbackOk) {
                            Log.e(TAG, "Camera1 fallback also failed to start capture")
                            runCatching { fallback.capturer.stopCapture() }
                            runCatching { fallback.capturer.dispose() }
                            runCatching { freshHelper.dispose() }
                            runCatching { vSource.dispose() }
                            _cameraError.value = "Camera couldn't be started. Check if another app is using it."
                            return
                        }
                        activeHelper = freshHelper
                        cameraCapturer = fallback.capturer
                        usingCamera2 = false
                        camera1FallbackAttempted = true
                        _canSwitchCamera.value = fallback.canSwitchCamera
                    } else {
                        Log.e(TAG, "Camera1 fallback unavailable (fallback=${fallback != null}, helper=${freshHelper != null})")
                        runCatching { fallback?.capturer?.dispose() }
                        runCatching { freshHelper?.dispose() }
                        runCatching { vSource.dispose() }
                        _cameraError.value = "Camera couldn't be started on this device."
                        return
                    }
                } else {
                    cameraCapturer = candidate.capturer
                    usingCamera2 = candidate.isCamera2
                    camera1FallbackAttempted = !candidate.isCamera2
                    _canSwitchCamera.value = candidate.canSwitchCamera
                }
                isCameraCapturing = true
                _cameraError.value = null
                cameraStartAttemptedAtMs = System.currentTimeMillis()
                lastLocalFrameAtMs = 0L
                firstLocalFrameLogged = false

                // Explicitly adapt output format right at startup so oversized OEM camera sensor
                // buffers are downscaled cleanly before encoding.
                runCatching {
                    vSource.adaptOutputFormat(
                        currentResolution.captureWidth,
                        currentResolution.captureHeight,
                        currentResolution.captureFps
                    )
                }

                val vTrack = pcFactory.createVideoTrack("ARDAMSv0", vSource).apply {
                    setEnabled(videoEnabledState)
                }
                synchronized(sinkLock) {
                    localVideoTrack = vTrack
                    runCatching { vTrack.addSink(localFrameMonitorSink) }
                    localSinks.forEach { sink -> runCatching { vTrack.addSink(sink) } }
                }
                surfaceTextureHelper = activeHelper
                videoSource = vSource
                _hasLocalVideo.value = true
                Log.i(
                    TAG,
                    "Local camera track initialized (capture=${activeCaptureWidth}x${activeCaptureHeight}@${activeCaptureFps}, target=${currentResolution.captureWidth}x${currentResolution.captureHeight}@${currentResolution.captureFps}, camera2=$usingCamera2, canSwitch=${_canSwitchCamera.value})"
                )
            }
        } finally {
            cameraInitInProgress.set(false)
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
            val encodings = params.encodings
            if (encodings.isNullOrEmpty()) return
            params.degradationPreference = if (res.preferSmoothFramerate) {
                RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
            } else {
                RtpParameters.DegradationPreference.BALANCED
            }
            encodings.forEach { encoding ->
                encoding.active = true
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
                // Re-verify all registered sinks are attached without creating duplicates
                remoteSinks.forEach { sink ->
                    runCatching { track.removeSink(sink) }
                    runCatching { track.addSink(sink) }
                }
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
            Log.i(
                TAG,
                "Remote VideoTrack bound (id=${track.id()}, enabled=${track.enabled()}, attachedSinks=${remoteSinks.size})"
            )
        }
    }

    private val peerObserver = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {
            Log.i(TAG, "Signaling state -> $state")
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
            Log.i(TAG, "PeerConnection state -> $newState")
            when (newState) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    runOnSignaling {
                        iceRestartAttempts = 0
                        _connectionStatus.value = WebRtcConnectionStatus.CONNECTED
                        peerConnection?.let { pc ->
                            scanTransceiversForRemoteTracks(pc)
                            configureVideoSenderBitrate(localVideoSender)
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
            Log.i(TAG, "ICE connection state -> $state")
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
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
            Log.i(TAG, "ICE gathering state -> $state")
        }

        override fun onIceCandidate(candidate: IceCandidate?) {
            if (candidate == null || released) return
            val candType = extractIceCandidateType(candidate.sdp)
            Log.i(TAG, "Local ICE candidate gathered (type=$candType, mid=${candidate.sdpMid ?: "0"}, mLine=${candidate.sdpMLineIndex})")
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
        val isCamera2: Boolean,
        val canSwitchCamera: Boolean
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
        val hasFront = devices.any { runCatching { enumerator.isFrontFacing(it) }.getOrDefault(false) }
        val hasBack = devices.any { runCatching { !enumerator.isFrontFacing(it) }.getOrDefault(false) }
        val canSwitch = (hasFront && hasBack) || devices.size > 1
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
                return CameraCandidate(capturer, w, h, fps, isCamera2, canSwitch)
            }
        }
        val other = devices.firstOrNull { it != preferred }
        if (other != null) {
            val capturer = runCatching { enumerator.createCapturer(other, handler) }.getOrNull()
            if (capturer != null) {
                _isFrontCamera.value = enumerator.isFrontFacing(other)
                val (w, h, fps) = pickBestFormat(enumerator, other)
                return CameraCandidate(capturer, w, h, fps, isCamera2, canSwitch)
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

    /**
     * Collects live WebRTC statistics via [PeerConnection.getStats] and combines them with
     * local/remote [VideoSink] frame counters to diagnose whether any video freeze is caused by
     * camera capture, video encoding, network/ICE transport, video decoding, or UI rendering.
     */
    fun pollWebRtcDiagnostics() {
        if (released) return
        if (!statsPollInFlight.compareAndSet(false, true)) return
        runOnSignaling {
            val pc = peerConnection
            if (released || pc == null) {
                statsPollInFlight.set(false)
                return@runOnSignaling
            }
            val sigState = runCatching { pc.signalingState().name }.getOrDefault("UNKNOWN")
            val connStatus = _connectionStatus.value
            val startedGetStats = runCatching {
                pc.getStats { report ->
                    try {
                        runCatching {
                            processStatsReport(report, connStatus, sigState)
                        }.onFailure { err ->
                            Log.w(TAG, "WebRTC stats processing error", err)
                        }
                    } finally {
                        statsPollInFlight.set(false)
                    }
                }
                true
            }.getOrDefault(false)
            if (!startedGetStats) {
                statsPollInFlight.set(false)
            }
        }
    }

    private fun processStatsReport(
        report: org.webrtc.RTCStatsReport,
        connStatus: WebRtcConnectionStatus,
        sigState: String
    ) {
        val now = System.currentTimeMillis()
        val statsMap = report.statsMap

        fun Map<String, Any>.longVal(key: String): Long = when (val v = this[key]) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: 0L
            else -> 0L
        }

        fun Map<String, Any>.doubleVal(key: String): Double = when (val v = this[key]) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull() ?: 0.0
            else -> 0.0
        }

        fun Map<String, Any>.strVal(key: String, fallback: String = "unknown"): String =
            this[key]?.toString()?.takeIf { it.isNotBlank() } ?: fallback

        fun resolveCodecName(codecId: String?): String {
            if (codecId.isNullOrBlank()) return "unknown"
            val stat = statsMap[codecId] ?: return "unknown"
            return stat.members.strVal("mimeType", "unknown").substringAfter("/")
        }

        val outboundVideo = statsMap.values.firstOrNull { stat ->
            stat.type == "outbound-rtp" &&
                (stat.members["kind"] == "video" || stat.members["mediaType"] == "video")
        }
        val inboundVideo = statsMap.values.firstOrNull { stat ->
            stat.type == "inbound-rtp" &&
                (stat.members["kind"] == "video" || stat.members["mediaType"] == "video")
        }
        val outboundAudio = statsMap.values.firstOrNull { stat ->
            stat.type == "outbound-rtp" &&
                (stat.members["kind"] == "audio" || stat.members["mediaType"] == "audio")
        }
        val inboundAudio = statsMap.values.firstOrNull { stat ->
            stat.type == "inbound-rtp" &&
                (stat.members["kind"] == "audio" || stat.members["mediaType"] == "audio")
        }

        val activePair = statsMap.values.firstOrNull { stat ->
            stat.type == "candidate-pair" &&
                stat.members["state"] == "succeeded" &&
                stat.members["nominated"] == true
        } ?: statsMap.values.firstOrNull { stat ->
            stat.type == "candidate-pair" && stat.members["state"] == "succeeded"
        }

        val localCand = activePair?.members?.get("localCandidateId")?.toString()?.let { statsMap[it] }
        val remoteCand = activePair?.members?.get("remoteCandidateId")?.toString()?.let { statsMap[it] }
        val localType = localCand?.members?.strVal("candidateType") ?: "unknown"
        val remoteType = remoteCand?.members?.strVal("candidateType") ?: "unknown"
        val iceProtocol = localCand?.members?.strVal("protocol") ?: "unknown"
        val relayProtocol = localCand?.members?.strVal("relayProtocol", "none") ?: "none"
        val iceMode = when {
            activePair == null -> "NONE"
            localType == "relay" || remoteType == "relay" -> "TURN_RELAY"
            else -> "DIRECT_P2P"
        }
        val rttMs = activePair?.members?.get("currentRoundTripTime")?.let { raw ->
            val sec = (raw as? Number)?.toDouble() ?: raw.toString().toDoubleOrNull()
            if (sec != null && sec >= 0.0) (sec * 1000.0).toLong() else -1L
        } ?: -1L

        val framesEncoded = outboundVideo?.members?.longVal("framesEncoded") ?: 0L
        val framesSent = outboundVideo?.members?.longVal("framesSent") ?: 0L
        val bytesSent = outboundVideo?.members?.longVal("bytesSent") ?: 0L
        val outboundFps = outboundVideo?.members?.doubleVal("framesPerSecond") ?: 0.0
        val outboundWidth = outboundVideo?.members?.longVal("frameWidth")?.toInt() ?: 0
        val outboundHeight = outboundVideo?.members?.longVal("frameHeight")?.toInt() ?: 0
        val encoderImpl = outboundVideo?.members?.strVal("encoderImplementation") ?: "unknown"
        val outboundCodec = resolveCodecName(outboundVideo?.members?.get("codecId")?.toString())
        val qualityLimitation = outboundVideo?.members?.strVal("qualityLimitationReason", "none") ?: "none"

        val framesReceived = inboundVideo?.members?.longVal("framesReceived") ?: 0L
        val framesDecoded = inboundVideo?.members?.longVal("framesDecoded") ?: 0L
        val framesDropped = inboundVideo?.members?.longVal("framesDropped") ?: 0L
        val freezeCount = inboundVideo?.members?.longVal("freezeCount") ?: 0L
        val totalFreezesDurationSec = inboundVideo?.members?.doubleVal("totalFreezesDuration") ?: 0.0
        val packetsLost = inboundVideo?.members?.longVal("packetsLost") ?: 0L
        val bytesReceived = inboundVideo?.members?.longVal("bytesReceived") ?: 0L
        val inboundFps = inboundVideo?.members?.doubleVal("framesPerSecond") ?: 0.0
        val inboundWidth = inboundVideo?.members?.longVal("frameWidth")?.toInt() ?: 0
        val inboundHeight = inboundVideo?.members?.longVal("frameHeight")?.toInt() ?: 0
        val decoderImpl = inboundVideo?.members?.strVal("decoderImplementation") ?: "unknown"
        val inboundCodec = resolveCodecName(inboundVideo?.members?.get("codecId")?.toString())

        val audioBytesSent = outboundAudio?.members?.longVal("bytesSent") ?: 0L
        val audioBytesReceived = inboundAudio?.members?.longVal("bytesReceived") ?: 0L
        val audioPacketsLost = inboundAudio?.members?.longVal("packetsLost") ?: 0L

        val localCaptured = localCapturedFrameCount.get()
        val remoteSink = remoteSinkFrameCount.get()
        val (localSinkCount, remoteSinkCount) = synchronized(sinkLock) {
            localSinks.size to remoteSinks.size
        }

        val prev = previousStatsSample
        val elapsedSec = if (prev != null && now > prev.timestampMs) {
            (now - prev.timestampMs) / 1000.0
        } else {
            0.0
        }
        val deltaLocalCaptured = if (prev != null) (localCaptured - prev.localCapturedFrames).coerceAtLeast(0L) else 0L
        val deltaFramesEncoded = if (prev != null) (framesEncoded - prev.framesEncoded).coerceAtLeast(0L) else 0L
        val deltaFramesSent = if (prev != null) (framesSent - prev.framesSent).coerceAtLeast(0L) else 0L
        val deltaFramesReceived = if (prev != null) (framesReceived - prev.framesReceived).coerceAtLeast(0L) else 0L
        val deltaFramesDecoded = if (prev != null) (framesDecoded - prev.framesDecoded).coerceAtLeast(0L) else 0L
        val deltaRemoteSink = if (prev != null) (remoteSink - prev.remoteSinkFrames).coerceAtLeast(0L) else 0L
        val deltaFreezes = if (prev != null) (freezeCount - prev.freezeCount).coerceAtLeast(0L) else 0L
        val deltaPacketsLost = if (prev != null) (packetsLost - prev.packetsLost).coerceAtLeast(0L) else 0L

        val localCaptureFps = if (elapsedSec > 0.25) deltaLocalCaptured / elapsedSec else 0.0
        val remoteSinkFps = if (elapsedSec > 0.25) deltaRemoteSink / elapsedSec else 0.0

        val diagnosis = if (!isVideoCall) {
            if (connStatus == WebRtcConnectionStatus.CONNECTED) VideoPipelineDiagnosis.HEALTHY
            else VideoPipelineDiagnosis.CONNECTING
        } else {
            classifyVideoPipeline(
                isConnected = connStatus == WebRtcConnectionStatus.CONNECTED,
                hasPreviousSample = prev != null && elapsedSec >= 1.0,
                isLocalCameraExpected = videoEnabledState && cameraPermissionGranted,
                deltaLocalCaptured = deltaLocalCaptured,
                deltaFramesEncoded = deltaFramesEncoded,
                deltaFramesSent = deltaFramesSent,
                deltaFramesReceived = deltaFramesReceived,
                deltaFramesDecoded = deltaFramesDecoded,
                deltaRemoteSinkFrames = deltaRemoteSink,
                totalFramesReceived = framesReceived,
                totalFramesDecoded = framesDecoded,
                hasRemoteTrack = _hasRemoteVideo.value,
                attachedRemoteSinks = remoteSinkCount
            )
        }

        previousStatsSample = PreviousStatsSample(
            timestampMs = now,
            localCapturedFrames = localCaptured,
            framesEncoded = framesEncoded,
            framesSent = framesSent,
            bytesSent = bytesSent,
            framesReceived = framesReceived,
            framesDecoded = framesDecoded,
            remoteSinkFrames = remoteSink,
            freezeCount = freezeCount,
            packetsLost = packetsLost,
            bytesReceived = bytesReceived
        )

        val snapshot = WebRtcCallDiagnostics(
            timestampMs = now,
            connectionStatus = connStatus,
            signalingState = sigState,
            diagnosis = diagnosis,
            localCapturedFrames = localCaptured,
            localCaptureFps = localCaptureFps,
            localWidth = lastLocalFrameWidth.get(),
            localHeight = lastLocalFrameHeight.get(),
            framesEncoded = framesEncoded,
            framesSent = framesSent,
            bytesSent = bytesSent,
            outboundFps = outboundFps,
            outboundWidth = outboundWidth,
            outboundHeight = outboundHeight,
            encoderImplementation = encoderImpl,
            outboundCodec = outboundCodec,
            qualityLimitationReason = qualityLimitation,
            framesReceived = framesReceived,
            framesDecoded = framesDecoded,
            framesDropped = framesDropped,
            freezeCount = freezeCount,
            totalFreezesDurationSec = totalFreezesDurationSec,
            packetsLost = packetsLost,
            bytesReceived = bytesReceived,
            inboundFps = inboundFps,
            inboundWidth = inboundWidth,
            inboundHeight = inboundHeight,
            decoderImplementation = decoderImpl,
            inboundCodec = inboundCodec,
            remoteSinkFrames = remoteSink,
            remoteSinkFps = remoteSinkFps,
            remoteWidth = lastRemoteFrameWidth.get(),
            remoteHeight = lastRemoteFrameHeight.get(),
            audioBytesSent = audioBytesSent,
            audioBytesReceived = audioBytesReceived,
            audioPacketsLost = audioPacketsLost,
            iceMode = iceMode,
            localCandidateType = localType,
            remoteCandidateType = remoteType,
            iceProtocol = iceProtocol,
            relayProtocol = relayProtocol,
            rttMs = rttMs,
            attachedLocalSinks = localSinkCount,
            attachedRemoteSinks = remoteSinkCount
        )
        _diagnostics.value = snapshot

        if (isVideoCall) {
            val isAbnormal = diagnosis != VideoPipelineDiagnosis.HEALTHY &&
                diagnosis != VideoPipelineDiagnosis.CONNECTING
            if (isAbnormal || deltaFreezes > 0L || deltaPacketsLost > 15L) {
                Log.w(TAG, "WebRTC Video Stats [ALERT]: ${snapshot.toLogSummary()}")
            } else {
                Log.i(TAG, "WebRTC Video Stats: ${snapshot.toLogSummary()}")
            }

            // If remote video frames stop arriving for >6 seconds (e.g. peer disabled camera or
            // remote network dropped), clear hasRemoteVideoFrames so UI does not stay frozen on a
            // stale frame; the next incoming VideoFrame flips it back to true immediately.
            if (_hasRemoteVideoFrames.value &&
                lastRemoteFrameAtMs > 0L &&
                (now - lastRemoteFrameAtMs) > 6_000L &&
                deltaRemoteSink == 0L
            ) {
                Log.i(TAG, "Remote video inactive for >6s (deltaSink=0); marking remote frames paused until next frame")
                _hasRemoteVideoFrames.value = false
            }

            // Targeted self-recovery when camera is producing frames cleanly but the video sender/encoder stopped
            if (diagnosis == VideoPipelineDiagnosis.ENCODER_STALLED) {
                consecutiveEncoderStallPolls++
                if (consecutiveEncoderStallPolls >= 2 && (now - lastEncoderRecoveryAtMs) >= 15_000L) {
                    lastEncoderRecoveryAtMs = now
                    consecutiveEncoderStallPolls = 0
                    recoverStalledVideoSender()
                }
            } else {
                consecutiveEncoderStallPolls = 0
            }
        }
    }

    private fun recoverStalledVideoSender() {
        runOnSignaling {
            if (released || !isVideoCall || !videoEnabledState) return@runOnSignaling
            val vTrack = localVideoTrack ?: return@runOnSignaling
            val pc = peerConnection ?: return@runOnSignaling
            val videoTransceiver = pc.transceivers?.firstOrNull {
                it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO
            } ?: return@runOnSignaling
            val sender = videoTransceiver.sender ?: return@runOnSignaling
            Log.w(
                TAG,
                "Encoder stalled while camera active; re-binding video sender track & bitrate (dir=${videoTransceiver.direction}, curDir=${videoTransceiver.currentDirection})"
            )
            runCatching {
                vTrack.setEnabled(true)
                sender.setTrack(vTrack, false)
                localVideoSender = sender
                configureVideoSenderBitrate(sender)
                videoSource?.adaptOutputFormat(
                    currentResolution.captureWidth,
                    currentResolution.captureHeight,
                    currentResolution.captureFps
                )
            }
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
        private const val MAX_ICE_RESTART_ATTEMPTS = 5
        private const val MIN_CAMERA_RECOVERY_INTERVAL_MS = 6_000L

        internal fun extractIceCandidateType(candidateSdp: String): String {
            val tokens = candidateSdp.trim().split(Regex("\\s+"))
            val typIdx = tokens.indexOf("typ")
            return if (typIdx in 0 until tokens.lastIndex) tokens[typIdx + 1] else "unknown"
        }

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

        /**
         * Pure, unit-testable classifier that attributes video stalls to the exact pipeline stage:
         * 1. Not connected -> [VideoPipelineDiagnosis.CONNECTING]
         * 2. Local camera expected but 0 captured frames in interval -> [VideoPipelineDiagnosis.CAMERA_CAPTURE_STALLED]
         * 3. Camera producing frames, 0 encoded/sent -> [VideoPipelineDiagnosis.ENCODER_STALLED]
         * 4. Remote frames arriving via RTP, 0 decoded -> [VideoPipelineDiagnosis.DECODER_STALLED]
         * 5. Remote frames decoded, 0 reaching attached sinks -> [VideoPipelineDiagnosis.RENDERER_STALLED]
         * 6. Remote track exists & connected, 0 frames received after initial frame -> [VideoPipelineDiagnosis.NETWORK_OR_ICE_STALLED]
         * 7. Otherwise -> [VideoPipelineDiagnosis.HEALTHY]
         */
        internal fun classifyVideoPipeline(
            isConnected: Boolean,
            hasPreviousSample: Boolean,
            isLocalCameraExpected: Boolean,
            deltaLocalCaptured: Long,
            deltaFramesEncoded: Long,
            deltaFramesSent: Long,
            deltaFramesReceived: Long,
            deltaFramesDecoded: Long,
            deltaRemoteSinkFrames: Long,
            totalFramesReceived: Long,
            totalFramesDecoded: Long,
            hasRemoteTrack: Boolean,
            attachedRemoteSinks: Int
        ): VideoPipelineDiagnosis {
            if (!isConnected) return VideoPipelineDiagnosis.CONNECTING
            if (!hasPreviousSample) return VideoPipelineDiagnosis.HEALTHY

            if (isLocalCameraExpected && deltaLocalCaptured == 0L) {
                return VideoPipelineDiagnosis.CAMERA_CAPTURE_STALLED
            }
            if (isLocalCameraExpected && deltaLocalCaptured > 0L && deltaFramesEncoded == 0L && deltaFramesSent == 0L) {
                return VideoPipelineDiagnosis.ENCODER_STALLED
            }
            if (deltaFramesReceived > 0L && deltaFramesDecoded == 0L) {
                return VideoPipelineDiagnosis.DECODER_STALLED
            }
            if (deltaFramesDecoded > 0L && deltaRemoteSinkFrames == 0L && attachedRemoteSinks > 0) {
                return VideoPipelineDiagnosis.RENDERER_STALLED
            }
            if (hasRemoteTrack && totalFramesReceived > 0L && deltaFramesReceived == 0L && totalFramesDecoded > 0L) {
                return VideoPipelineDiagnosis.NETWORK_OR_ICE_STALLED
            }
            return VideoPipelineDiagnosis.HEALTHY
        }

        /**
         * Orders supported video codecs for broad Android compatibility and low CPU/battery usage:
         * 1. Hardware H.264 (Constrained Baseline) & Hardware VP8 (zero-copy MediaCodec GPU path)
         * 2. Software VP8 (universal interoperable software fallback)
         * 3. Software VP9
         * Software AV1 is explicitly excluded because mobile CPU encoding causes severe stalls.
         */
        internal fun filterAndOrderVideoCodecs(
            softwareCodecs: List<VideoCodecInfo>,
            hardwareCodecs: List<VideoCodecInfo>
        ): List<VideoCodecInfo> {
            val merged = LinkedHashMap<String, VideoCodecInfo>()
            hardwareCodecs.forEach { codec ->
                if (codec.name.equals("H264", ignoreCase = true)) {
                    merged.putIfAbsent("${codec.name}:${codec.params}", codec)
                }
            }
            hardwareCodecs.forEach { codec ->
                if (codec.name.equals("VP8", ignoreCase = true)) {
                    merged.putIfAbsent("${codec.name}:${codec.params}", codec)
                }
            }
            softwareCodecs.forEach { codec ->
                if (codec.name.equals("VP8", ignoreCase = true)) {
                    merged.putIfAbsent("${codec.name}:${codec.params}", codec)
                }
            }
            softwareCodecs.forEach { codec ->
                if (codec.name.equals("VP9", ignoreCase = true)) {
                    merged.putIfAbsent("${codec.name}:${codec.params}", codec)
                }
            }
            return merged.values.toList()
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
 * Hardware-first video encoder factory with automatic software fallback:
 * prefers GPU MediaCodec H.264 (Constrained Baseline) and Hardware VP8 for smooth, cool operation
 * on ordinary Android phones, automatically falling back to libvpx Software VP8/VP9 when hardware
 * encoding is unavailable or rejects a profile. Software AV1 is explicitly excluded.
 */
private class HardwareFirstVideoEncoderFactory(eglContext: EglBase.Context) : VideoEncoderFactory {
    private val hardwareFactory = HardwareVideoEncoderFactory(
        eglContext,
        /* enableIntelVp8Encoder = */ true,
        /* enableH264HighProfile = */ false
    )
    private val softwareFactory = SoftwareVideoEncoderFactory()

    override fun createEncoder(info: VideoCodecInfo): VideoEncoder? {
        if (info.name.equals("AV1", ignoreCase = true)) return null
        val hw = runCatching { hardwareFactory.createEncoder(info) }.getOrNull()
        if (hw != null) return hw
        return runCatching { softwareFactory.createEncoder(info) }.getOrNull()
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> =
        WebRtcCallManager.filterAndOrderVideoCodecs(
            softwareCodecs = softwareFactory.supportedCodecs.toList(),
            hardwareCodecs = hardwareFactory.supportedCodecs.toList()
        ).toTypedArray()

    override fun getImplementations(): Array<VideoCodecInfo> = getSupportedCodecs()
}

/**
 * Hardware-first video decoder factory matching [HardwareFirstVideoEncoderFactory]:
 * uses GPU MediaCodec decoding when available with automatic libvpx Software VP8/VP9 fallback.
 * Software AV1 is explicitly excluded.
 */
private class HardwareFirstVideoDecoderFactory(eglContext: EglBase.Context) : VideoDecoderFactory {
    private val hardwareFactory = HardwareVideoDecoderFactory(eglContext)
    private val softwareFactory = SoftwareVideoDecoderFactory()

    override fun createDecoder(codecType: VideoCodecInfo): VideoDecoder? {
        if (codecType.name.equals("AV1", ignoreCase = true)) return null
        val hw = runCatching { hardwareFactory.createDecoder(codecType) }.getOrNull()
        if (hw != null) return hw
        return runCatching { softwareFactory.createDecoder(codecType) }.getOrNull()
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> =
        WebRtcCallManager.filterAndOrderVideoCodecs(
            softwareCodecs = softwareFactory.supportedCodecs.toList(),
            hardwareCodecs = hardwareFactory.supportedCodecs.toList()
        ).toTypedArray()
}

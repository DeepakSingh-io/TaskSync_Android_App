package com.example.friends

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.MediaRecorder
import android.util.Base64
import android.util.Log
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
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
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
 * Stability-first composite VideoEncoderFactory:
 * - Uses Software VP8 (libvpx) first for VP8 so Android chipset MediaCodec VP8 encoder hangs
 *   (freezing after the first keyframe until a camera switch) NEVER happen.
 * - Uses Hardware H.264 Baseline (high profile disabled) with automatic software fallback for
 *   non-VP8 codecs.
 */
private class ResilientVideoEncoderFactory(
    eglContext: EglBase.Context
) : VideoEncoderFactory {
    private val hwFactory = DefaultVideoEncoderFactory(eglContext, false, false)
    private val swFactory = SoftwareVideoEncoderFactory()

    override fun createEncoder(info: VideoCodecInfo): VideoEncoder? {
        if (info.name.equals("VP8", ignoreCase = true)) {
            val sw = runCatching { swFactory.createEncoder(info) }.getOrNull()
            if (sw != null) return sw
        }
        val hw = runCatching { hwFactory.createEncoder(info) }.getOrNull()
        if (hw != null) return hw
        return runCatching { swFactory.createEncoder(info) }.getOrNull()
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
        val merged = LinkedHashMap<String, VideoCodecInfo>()
        runCatching { swFactory.supportedCodecs }.getOrDefault(emptyArray()).forEach { codec ->
            if (codec.name.equals("VP8", ignoreCase = true)) {
                merged.putIfAbsent("${codec.name}_${codec.params}", codec)
            }
        }
        runCatching { hwFactory.supportedCodecs }.getOrDefault(emptyArray()).forEach { codec ->
            merged.putIfAbsent("${codec.name}_${codec.params}", codec)
        }
        runCatching { swFactory.supportedCodecs }.getOrDefault(emptyArray()).forEach { codec ->
            merged.putIfAbsent("${codec.name}_${codec.params}", codec)
        }
        return merged.values.toTypedArray()
    }
}

/**
 * Stability-first composite VideoDecoderFactory:
 * - Uses Software VP8 (libvpx) first for VP8 so hardware VP8 MediaCodec decoder stalls
 *   (freezing remote video on one frame until surface/camera switches) NEVER happen.
 * - Uses Hardware decoders first for H.264/VP9 with automatic software fallback.
 */
private class ResilientVideoDecoderFactory(
    eglContext: EglBase.Context
) : VideoDecoderFactory {
    private val hwFactory = DefaultVideoDecoderFactory(eglContext)
    private val swFactory = SoftwareVideoDecoderFactory()

    override fun createDecoder(codecType: VideoCodecInfo): VideoDecoder? {
        if (codecType.name.equals("VP8", ignoreCase = true)) {
            val sw = runCatching { swFactory.createDecoder(codecType) }.getOrNull()
            if (sw != null) return sw
        }
        val hw = runCatching { hwFactory.createDecoder(codecType) }.getOrNull()
        if (hw != null) return hw
        return runCatching { swFactory.createDecoder(codecType) }.getOrNull()
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
        val merged = LinkedHashMap<String, VideoCodecInfo>()
        runCatching { swFactory.supportedCodecs }.getOrDefault(emptyArray()).forEach { codec ->
            if (codec.name.equals("VP8", ignoreCase = true)) {
                merged.putIfAbsent("${codec.name}_${codec.params}", codec)
            }
        }
        runCatching { hwFactory.supportedCodecs }.getOrDefault(emptyArray()).forEach { codec ->
            merged.putIfAbsent("${codec.name}_${codec.params}", codec)
        }
        runCatching { swFactory.supportedCodecs }.getOrDefault(emptyArray()).forEach { codec ->
            merged.putIfAbsent("${codec.name}_${codec.params}", codec)
        }
        return merged.values.toTypedArray()
    }
}

/**
 * Real-time WebRTC P2P Audio & Video Call Engine (org.webrtc / stream-webrtc-android).
 *
 * Engineered for reliable cross-device video calling:
 * - Correct Unified Plan callee transceiver binding (never creates orphan video m-lines on answerer).
 * - Automatic VP8 SDP prioritization + hardware/software fallback codecs to prevent black video frames.
 * - Real device camera format negotiation (queries supported resolutions/FPS + Camera2 -> Camera1 fallback).
 * - Multi-endpoint STUN + TURN relay servers (UDP/TCP/TLS) + automatic ICE restart on failure.
 * - Dynamic late camera binding with automatic SDP renegotiation when Camera permission is granted late.
 * - Hardware + software Noise Cancellation, Acoustic Echo Cancellation, and WAV audio recording.
 */
class WebRtcCallManager(
    context: Context,
    val isVideoCall: Boolean,
    private val isCaller: Boolean,
    initialVideoResolution: CallVideoResolution = CallVideoResolution.AUTO,
    private val onLocalOfferCreated: (String) -> Unit,
    private val onLocalAnswerCreated: (String) -> Unit,
    private val onLocalIceCandidate: (candidate: String, sdpMid: String, sdpMLineIndex: Int) -> Unit,
    private val onCloudVideoFrameReady: ((frameBase64: String) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val sinkLock = Any()

    @Volatile
    private var currentResolution: CallVideoResolution = initialVideoResolution

    @Volatile
    private var lastCloudFrameAtMs: Long = 0L

    private val isEncodingCloudFrame = AtomicBoolean(false)
    private val cloudFrameExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "CloudVideoEncoder").apply { isDaemon = true }
    }

    private val cloudCaptureSink = VideoSink { frame ->
        handleLocalFrameForCloudRelay(frame)
    }

    val eglBase: EglBase = EglBase.create()
    private val callAudioRecorder = CallAudioRecorder(appContext)

    private val _connectionStatus = MutableStateFlow(WebRtcConnectionStatus.IDLE)
    val connectionStatus: StateFlow<WebRtcConnectionStatus> = _connectionStatus.asStateFlow()

    private val _hasRemoteVideo = MutableStateFlow(false)
    val hasRemoteVideo: StateFlow<Boolean> = _hasRemoteVideo.asStateFlow()

    private val _hasRemoteVideoFrames = MutableStateFlow(false)
    val hasRemoteVideoFrames: StateFlow<Boolean> = _hasRemoteVideoFrames.asStateFlow()

    @Volatile
    private var lastRemoteFrameAtMs: Long = 0L

    @Volatile
    private var lastLocalFrameAtMs: Long = 0L

    @Volatile
    private var cameraStartedAtMs: Long = 0L

    @Volatile
    private var activeCaptureWidth: Int = 640

    @Volatile
    private var activeCaptureHeight: Int = 480

    @Volatile
    private var activeCaptureFps: Int = 24

    @Volatile
    private var usingCamera1Fallback: Boolean = false

    @Volatile
    private var lastCameraRecoveryAtMs: Long = 0L

    @Volatile
    private var lastRemoteUnstallAtMs: Long = 0L

    private val isRecoveringCamera = AtomicBoolean(false)
    private val cameraRecoveryExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "CameraRecoveryWorker").apply { isDaemon = true }
    }

    private val remoteFrameMonitorSink = VideoSink { _ ->
        lastRemoteFrameAtMs = System.currentTimeMillis()
        if (!_hasRemoteVideoFrames.value) {
            _hasRemoteVideoFrames.value = true
        }
    }

    private val localFrameMonitorSink = VideoSink { _ ->
        lastLocalFrameAtMs = System.currentTimeMillis()
    }

    private val _hasLocalVideo = MutableStateFlow(false)
    val hasLocalVideo: StateFlow<Boolean> = _hasLocalVideo.asStateFlow()

    private val _isFrontCamera = MutableStateFlow(true)
    val isFrontCamera: StateFlow<Boolean> = _isFrontCamera.asStateFlow()

    private val _isNoiseCancellationEnabled = MutableStateFlow(true)
    val isNoiseCancellationEnabled: StateFlow<Boolean> = _isNoiseCancellationEnabled.asStateFlow()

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

    private var localSink: VideoSink? = null
    private var remoteSink: VideoSink? = null

    private val pendingRemoteIce = CopyOnWriteArrayList<IceCandidate>()

    @Volatile
    private var pendingRemoteOfferSdp: String? = null

    @Volatile
    private var pendingRemoteAnswerSdp: String? = null

    @Volatile
    private var cloudRelayEnabled = false

    @Volatile
    private var remoteDescriptionSet = false

    @Volatile
    private var released = false

    @Volatile
    private var audioMutedState = false

    @Volatile
    private var videoEnabledState = true

    @Volatile
    private var iceRestartAttempts = 0

    val isRecordingAudio: Boolean
        get() = callAudioRecorder.isRecording

    /**
     * Enables or disables Firestore cloud video frame capture.
     * Kept OFF by default so P2P WebRTC video never suffers GPU->CPU toI420() stalls on the
     * camera capture thread; enabled only as a fallback if P2P ICE fails to deliver frames.
     */
    fun setCloudRelayEnabled(enabled: Boolean) {
        if (released || !isVideoCall || onCloudVideoFrameReady == null) return
        synchronized(sinkLock) {
            if (cloudRelayEnabled == enabled) return
            cloudRelayEnabled = enabled
            val vTrack = localVideoTrack ?: return
            if (enabled) {
                runCatching { vTrack.addSink(cloudCaptureSink) }
            } else {
                runCatching { vTrack.removeSink(cloudCaptureSink) }
            }
        }
    }

    fun isLocalCameraStalled(thresholdMs: Long = 3_500L): Boolean {
        if (released || !isVideoCall || !videoEnabledState || localVideoTrack == null) return false
        val now = System.currentTimeMillis()
        val ref = maxOf(lastLocalFrameAtMs, cameraStartedAtMs)
        return ref > 0L && (now - ref) > thresholdMs
    }

    fun isRemoteVideoStalled(thresholdMs: Long = 4_500L): Boolean {
        if (released || !isVideoCall) return false
        val now = System.currentTimeMillis()
        if (lastRemoteFrameAtMs <= 0L) return true
        return (now - lastRemoteFrameAtMs) > thresholdMs
    }

    /**
     * Automatically recovers a frozen Android Camera2/Camera1 capturer without forcing the user
     * to manually switch cameras. If Camera2 freezes on this device, seamlessly migrates to
     * Camera1 on the same VideoSource so the WebRTC stream continues uninterrupted.
     */
    fun recoverFrozenCamera(reason: String = "watchdog") {
        if (released || !isVideoCall || !videoEnabledState) return
        val now = System.currentTimeMillis()
        if (now - lastCameraRecoveryAtMs < 4_000L) return
        if (!isRecoveringCamera.compareAndSet(false, true)) return
        lastCameraRecoveryAtMs = now
        runCatching {
            cameraRecoveryExecutor.execute {
                try {
                    if (released || !videoEnabledState) return@execute
                    Log.w(TAG, "Auto-recovering frozen camera ($reason, usingCamera1=$usingCamera1Fallback)")
                    val vSource = videoSource
                    val helper = surfaceTextureHelper
                    val currentCap = cameraCapturer
                    if (currentCap != null && !usingCamera1Fallback && vSource != null && helper != null) {
                        // Switch from stalled Camera2 to ultra-reliable Camera1 on the same VideoSource
                        runCatching { currentCap.stopCapture() }
                        runCatching { currentCap.dispose() }
                        val fallback = createCamera1Fallback(appContext, preferFront = _isFrontCamera.value)
                        if (fallback != null && !released) {
                            fallback.capturer.initialize(helper, appContext, vSource.capturerObserver)
                            startCaptureWithFallbacks(
                                capturer = fallback.capturer,
                                preferredWidth = fallback.width,
                                preferredHeight = fallback.height,
                                preferredFps = fallback.fps
                            )
                            cameraCapturer = fallback.capturer
                            usingCamera1Fallback = true
                            cameraStartedAtMs = System.currentTimeMillis()
                            return@execute
                        }
                    }
                    // Restart existing capturer cleanly
                    if (currentCap != null && !released) {
                        runCatching { currentCap.stopCapture() }
                        Thread.sleep(120L)
                        if (!released) {
                            startCaptureWithFallbacks(
                                capturer = currentCap,
                                preferredWidth = activeCaptureWidth,
                                preferredHeight = activeCaptureHeight,
                                preferredFps = activeCaptureFps
                            )
                            cameraStartedAtMs = System.currentTimeMillis()
                        }
                    }
                } catch (err: Throwable) {
                    Log.w(TAG, "Camera auto-recovery failed: ${err.message}")
                } finally {
                    isRecoveringCamera.set(false)
                }
            }
        }.onFailure {
            isRecoveringCamera.set(false)
        }
    }

    /**
     * Gently nudges the remote video track and sink if remote video frames pause while ICE is connected,
     * and re-triggers bitrate/keyframe negotiation if needed without disconnecting the call.
     */
    fun nudgeRemoteVideoIfStalled() {
        if (released || !isVideoCall) return
        val now = System.currentTimeMillis()
        if (now - lastRemoteUnstallAtMs < 5_000L) return
        lastRemoteUnstallAtMs = now
        Log.w(TAG, "Remote video stalled — nudging remote sink & video sender")
        synchronized(sinkLock) {
            val rTrack = remoteVideoTrack
            if (rTrack != null) {
                runCatching { rTrack.setEnabled(true) }
                remoteSink?.let { sink ->
                    runCatching { rTrack.removeSink(sink) }
                    runCatching { rTrack.addSink(sink) }
                }
            }
        }
        peerConnection?.let { pc ->
            scanTransceiversForRemoteTracks(pc)
            configureVideoSenderBitrate(localVideoSender)
        }
    }

    fun hasFreshRemoteFrames(maxAgeMs: Long = 4_500L): Boolean {
        val last = lastRemoteFrameAtMs
        return last > 0L && (System.currentTimeMillis() - last) <= maxAgeMs
    }

    fun hasFreshLocalFrames(maxAgeMs: Long = 3_500L): Boolean {
        val last = lastLocalFrameAtMs
        return last > 0L && (System.currentTimeMillis() - last) <= maxAgeMs
    }

    fun recoverCameraIfStalled(force: Boolean = false) {
        if (force || isLocalCameraStalled()) {
            recoverFrozenCamera(if (force) "forced" else "watchdog")
        }
    }

    /**
     * Called by the LiveCallController watchdog when ICE stays stuck in CONNECTING or
     * RECONNECTING (for example after backgrounding or Wi-Fi/cellular handoff).
     */
    @Synchronized
    fun triggerIceRestartIfStuck(forceEvenIfConnected: Boolean = false): Boolean {
        if (released) return false
        val pc = peerConnection ?: return false
        if (iceRestartAttempts >= 3) return false
        val status = _connectionStatus.value
        if (!forceEvenIfConnected && status == WebRtcConnectionStatus.CONNECTED) return false
        if (pc.signalingState() != PeerConnection.SignalingState.STABLE) return false
        iceRestartAttempts++
        Log.w(TAG, "ICE watchdog triggering restart attempt #$iceRestartAttempts (isCaller=$isCaller)")
        _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
        createAndSendOffer(iceRestart = true)
        return true
    }

    /**
     * Starts local camera preview early (e.g. while an outgoing video call is ringing)
     * so the user immediately sees their own camera and frames are ready immediately on answer.
     */
    @Synchronized
    fun startLocalCameraPreviewIfNeeded(hasCameraPermission: Boolean) {
        if (released || !isVideoCall || !hasCameraPermission || localVideoTrack != null) return
        runCatching {
            val pcFactory = ensurePeerConnectionFactory()
            initLocalCameraTrack(pcFactory)
        }.onFailure { err ->
            Log.w(TAG, "Early camera preview failed", err)
        }
    }

    /**
     * Dynamically binds the local camera VideoTrack into an already-running video PeerConnection
     * if CAMERA permission was granted after the call became ACTIVE, and renegotiates if needed.
     */
    @Synchronized
    fun attachLocalCameraIfReady(hasCameraPermission: Boolean) {
        if (released || !isVideoCall || !hasCameraPermission) return
        runCatching {
            val pcFactory = ensurePeerConnectionFactory()
            if (localVideoTrack == null) {
                initLocalCameraTrack(pcFactory)
            }
            val vTrack = localVideoTrack ?: return
            vTrack.setEnabled(videoEnabledState)

            val pc = peerConnection ?: return
            val videoTransceiver = pc.transceivers?.firstOrNull {
                it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO
            }
            if (videoTransceiver != null) {
                val sender = videoTransceiver.sender
                localVideoSender = sender
                if (sender.track() !== vTrack) {
                    sender.setTrack(vTrack, false)
                }
                val needsRenegotiation =
                    videoTransceiver.currentDirection != RtpTransceiver.RtpTransceiverDirection.SEND_RECV &&
                        videoTransceiver.currentDirection != RtpTransceiver.RtpTransceiverDirection.SEND_ONLY
                runCatching {
                    videoTransceiver.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                }
                configureVideoSenderBitrate(sender)
                if (needsRenegotiation && pc.signalingState() == PeerConnection.SignalingState.STABLE) {
                    createAndSendOffer(iceRestart = false)
                }
            } else {
                val sender = pc.addTrack(vTrack, listOf("ARDAMS"))
                localVideoSender = sender
                configureVideoSenderBitrate(sender)
                if (pc.signalingState() == PeerConnection.SignalingState.STABLE) {
                    createAndSendOffer(iceRestart = false)
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Late camera attachment failed", err)
        }
    }

    @Synchronized
    fun start(hasAudioPermission: Boolean, hasCameraPermission: Boolean) {
        if (released || peerConnection != null) return
        _connectionStatus.value = WebRtcConnectionStatus.CONNECTING

        runCatching {
            val pcFactory = ensurePeerConnectionFactory()

            val iceServers = listOf(
                // Fast Google STUN servers for immediate direct P2P hole punching
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun3.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun4.l.google.com:19302").createIceServer(),
                // Reliable TURN relay fallback (UDP + TCP + TLS 443) for symmetric NAT / cellular networks
                PeerConnection.IceServer.builder("turn:openrelay.metered.ca:80")
                    .setUsername("openrelayproject")
                    .setPassword("openrelayproject")
                    .createIceServer(),
                PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443")
                    .setUsername("openrelayproject")
                    .setPassword("openrelayproject")
                    .createIceServer(),
                PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443?transport=tcp")
                    .setUsername("openrelayproject")
                    .setPassword("openrelayproject")
                    .createIceServer(),
                PeerConnection.IceServer.builder("turns:openrelay.metered.ca:443?transport=tcp")
                    .setUsername("openrelayproject")
                    .setPassword("openrelayproject")
                    .createIceServer()
            )
            val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
                iceTransportsType = PeerConnection.IceTransportsType.ALL
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
                iceCandidatePoolSize = 2
            }

            val pc = pcFactory.createPeerConnection(rtcConfig, peerObserver)
                ?: error("Failed to create WebRTC PeerConnection")
            peerConnection = pc

            // Attach local microphone audio track with full background noise cancellation
            if (hasAudioPermission) {
                val aSource = pcFactory.createAudioSource(buildAudioConstraints(_isNoiseCancellationEnabled.value))
                val aTrack = pcFactory.createAudioTrack("ARDAMSa0", aSource).apply {
                    setEnabled(!audioMutedState)
                }
                audioSource = aSource
                localAudioTrack = aTrack
                localAudioSender = pc.addTrack(aTrack, listOf("ARDAMS"))
            } else if (isCaller) {
                pc.addTransceiver(
                    MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
                    RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
                )
            }

            // Prepare local camera video track for video calls.
            // CRITICAL Unified Plan rule:
            // - Caller creates the SEND_RECV video m-line in its offer.
            // - Callee MUST NOT create an unassociated addTransceiver before setRemoteDescription(offer),
            //   otherwise Unified Plan leaves callee's sender orphaned on an unnegotiated m-line!
            if (isVideoCall) {
                if (hasCameraPermission && localVideoTrack == null) {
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
                    // Callee (Unified Plan): NEVER call pc.addTrack() before setRemoteDescription(offer)!
                    // Adding a local video track before setRemoteDescription creates an unassociated
                    // local transceiver (mid=null), while setRemoteDescription creates a SECOND video
                    // transceiver from the caller's offer — leaving callee's camera orphaned.
                    // Instead, keep localVideoTrack ready and bind it directly onto the offer's
                    // associated video transceiver inside bindLocalVideoToOfferTransceiver().
                    vTrack?.setEnabled(videoEnabledState)
                }
            }

            if (isCaller) {
                createAndSendOffer(iceRestart = false)
            } else {
                // Process any remote OFFER that arrived before peerConnection finished starting
                val queuedOffer = pendingRemoteOfferSdp
                if (!queuedOffer.isNullOrBlank()) {
                    pendingRemoteOfferSdp = null
                    onRemoteOfferReceived(queuedOffer)
                }
            }
            val queuedAnswer = pendingRemoteAnswerSdp
            if (!queuedAnswer.isNullOrBlank()) {
                pendingRemoteAnswerSdp = null
                onRemoteAnswerReceived(queuedAnswer)
            }
        }.onFailure { err ->
            Log.e(TAG, "WebRTC start failed", err)
            _connectionStatus.value = WebRtcConnectionStatus.FAILED
        }
    }

    fun updateVideoResolution(resolution: CallVideoResolution) {
        currentResolution = resolution
        if (!isVideoCall || released) return
        runCatching {
            videoSource?.adaptOutputFormat(
                resolution.captureWidth,
                resolution.captureHeight,
                resolution.captureFps
            )
        }
        configureVideoSenderBitrate(localVideoSender)
    }

    private fun configureVideoSenderBitrate(sender: RtpSender?) {
        if (sender == null) return
        val res = currentResolution
        runCatching {
            val params = sender.parameters
            params.degradationPreference = RtpParameters.DegradationPreference.BALANCED
            params.encodings?.forEach { encoding ->
                encoding.maxBitrateBps = res.maxBitrateBps
                encoding.minBitrateBps = res.minBitrateBps
                encoding.maxFramerate = res.captureFps
            }
            sender.parameters = params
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
            .setSamplesReadyCallback { samples ->
                callAudioRecorder.onAudioSamples(
                    audioFormat = samples.audioFormat,
                    channels = samples.channelCount,
                    sampleRate = samples.sampleRate,
                    data = samples.data
                )
            }
            .createAudioDeviceModule()
        audioDeviceModule = adm

        val encoderFactory = ResilientVideoEncoderFactory(eglBase.eglBaseContext)
        val decoderFactory = ResilientVideoDecoderFactory(eglBase.eglBaseContext)
        val pcFactory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
        factory = pcFactory
        return pcFactory
    }

    private fun initLocalCameraTrack(pcFactory: PeerConnectionFactory) {
        val candidate = createBestCameraCapturer(appContext) ?: return
        val vSource = pcFactory.createVideoSource(candidate.capturer.isScreencast)
        val helper = SurfaceTextureHelper.create("WebRtcCaptureThread", eglBase.eglBaseContext)
        candidate.capturer.initialize(helper, appContext, vSource.capturerObserver)

        val started = startCaptureWithFallbacks(
            capturer = candidate.capturer,
            preferredWidth = candidate.width,
            preferredHeight = candidate.height,
            preferredFps = candidate.fps
        )
        if (!started) {
            Log.w(TAG, "Primary camera capturer failed to start; trying Camera1 fallback")
            runCatching { candidate.capturer.dispose() }
            val fallback = createCamera1Fallback(appContext, preferFront = true)
            if (fallback != null) {
                fallback.capturer.initialize(helper, appContext, vSource.capturerObserver)
                startCaptureWithFallbacks(
                    capturer = fallback.capturer,
                    preferredWidth = fallback.width,
                    preferredHeight = fallback.height,
                    preferredFps = fallback.fps
                )
                cameraCapturer = fallback.capturer
                usingCamera1Fallback = true
            } else {
                runCatching { helper.dispose() }
                runCatching { vSource.dispose() }
                return
            }
        } else {
            cameraCapturer = candidate.capturer
            usingCamera1Fallback = candidate.isCamera1
        }
        cameraStartedAtMs = System.currentTimeMillis()

        // Normalize output dimensions using user's Call Video Resolution setting
        val res = currentResolution
        runCatching { vSource.adaptOutputFormat(res.captureWidth, res.captureHeight, res.captureFps) }

        val vTrack = pcFactory.createVideoTrack("ARDAMSv0", vSource).apply {
            setEnabled(videoEnabledState)
        }
        synchronized(sinkLock) {
            localVideoTrack = vTrack
            vTrack.addSink(localFrameMonitorSink)
            localSink?.let { vTrack.addSink(it) }
            if (cloudRelayEnabled && onCloudVideoFrameReady != null) {
                vTrack.addSink(cloudCaptureSink)
            }
        }
        surfaceTextureHelper = helper
        videoSource = vSource
        _hasLocalVideo.value = true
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
            Triple(640, 480, 15),
            Triple(480, 360, 15),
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

    fun setNoiseCancellationEnabled(enabled: Boolean) {
        if (released || _isNoiseCancellationEnabled.value == enabled) return
        _isNoiseCancellationEnabled.value = enabled

        val pcFactory = factory ?: return
        val sender = localAudioSender ?: return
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

    fun startAudioRecording(peerName: String): Result<File> {
        if (released) return Result.failure(IllegalStateException("Call is no longer active"))
        return callAudioRecorder.start(
            peerName = peerName,
            callType = if (isVideoCall) CallType.VIDEO else CallType.AUDIO
        )
    }

    fun stopAudioRecording(): CallRecordingItem? = callAudioRecorder.stop()

    fun attachLocalSink(sink: VideoSink) {
        synchronized(sinkLock) {
            if (localSink === sink) return
            localSink?.let { prev -> runCatching { localVideoTrack?.removeSink(prev) } }
            localSink = sink
            localVideoTrack?.addSink(sink)
        }
    }

    fun detachLocalSink(sink: VideoSink) {
        synchronized(sinkLock) {
            runCatching { localVideoTrack?.removeSink(sink) }
            if (localSink === sink) localSink = null
        }
    }

    fun attachRemoteSink(sink: VideoSink) {
        synchronized(sinkLock) {
            if (remoteSink === sink) return
            remoteSink?.let { prev -> runCatching { remoteVideoTrack?.removeSink(prev) } }
            remoteSink = sink
            remoteVideoTrack?.addSink(sink)
        }
    }

    fun detachRemoteSink(sink: VideoSink) {
        synchronized(sinkLock) {
            runCatching { remoteVideoTrack?.removeSink(sink) }
            if (remoteSink === sink) remoteSink = null
        }
    }

    fun setAudioMuted(muted: Boolean) {
        audioMutedState = muted
        localAudioTrack?.setEnabled(!muted)
        runCatching { audioDeviceModule?.setMicrophoneMute(muted) }
    }

    fun setVideoEnabled(enabled: Boolean) {
        videoEnabledState = enabled
        localVideoTrack?.setEnabled(enabled)
    }

    fun switchCamera() {
        cameraCapturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFront: Boolean) {
                _isFrontCamera.value = isFront
                cameraStartedAtMs = System.currentTimeMillis()
                val res = currentResolution
                runCatching { videoSource?.adaptOutputFormat(res.captureWidth, res.captureHeight, res.captureFps) }
            }

            override fun onCameraSwitchError(errorDescription: String?) {
                Log.w(TAG, "Camera switch error: $errorDescription")
                recoverFrozenCamera("switch_error")
            }
        })
    }

    /**
     * Handles both the initial remote OFFER and any mid-call renegotiation OFFER (e.g. ICE restart
     * or late camera permission grant). Queues early offers and cleanly resolves offer glare.
     */
    fun onRemoteOfferReceived(sdpText: String) {
        if (released) return
        val pc = peerConnection
        if (pc == null) {
            pendingRemoteOfferSdp = sdpText
            return
        }
        val state = pc.signalingState()
        if (state == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
            if (!isCaller) {
                // Polite peer (callee) rolls back its local offer so remote offer always wins
                pc.setLocalDescription(object : SimpleSdpObserver("rollbackOffer") {
                    override fun onSetSuccess() {
                        applyRemoteOfferAndAnswer(pc, sdpText)
                    }
                }, SessionDescription(SessionDescription.Type.ROLLBACK, ""))
            } else {
                Log.w(TAG, "Ignoring remote offer glare on impolite caller while HAVE_LOCAL_OFFER")
            }
            return
        }
        if (state != PeerConnection.SignalingState.STABLE) {
            Log.w(TAG, "Queuing remote offer while signalingState=$state")
            pendingRemoteOfferSdp = sdpText
            return
        }
        applyRemoteOfferAndAnswer(pc, sdpText)
    }

    private fun applyRemoteOfferAndAnswer(pc: PeerConnection, sdpText: String) {
        val desc = SessionDescription(SessionDescription.Type.OFFER, sdpText)
        pc.setRemoteDescription(object : SimpleSdpObserver("setRemoteOffer") {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                // Bind local video track directly onto the offer's negotiated video transceiver
                // so the ANSWER SDP ALWAYS carries a=sendrecv on the matching video m-line!
                if (isVideoCall) {
                    bindLocalVideoToOfferTransceiver(pc)
                }
                scanTransceiversForRemoteTracks(pc)
                drainPendingIceCandidates()
                createAndSendAnswer()
            }
        }, desc)
    }

    private fun bindLocalVideoToOfferTransceiver(pc: PeerConnection) {
        runCatching {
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

    /**
     * Handles both the initial remote ANSWER and renegotiation ANSWERs.
     */
    fun onRemoteAnswerReceived(sdpText: String) {
        if (released) return
        val pc = peerConnection
        if (pc == null) {
            pendingRemoteAnswerSdp = sdpText
            return
        }
        val state = pc.signalingState()
        if (state != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
            Log.w(TAG, "Queuing remote answer while signalingState=$state")
            pendingRemoteAnswerSdp = sdpText
            return
        }
        val desc = SessionDescription(SessionDescription.Type.ANSWER, sdpText)
        pc.setRemoteDescription(object : SimpleSdpObserver("setRemoteAnswer") {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                scanTransceiversForRemoteTracks(pc)
                drainPendingIceCandidates()
            }
        }, desc)
    }

    fun onRemoteIceCandidateReceived(candidateStr: String, sdpMid: String, sdpMLineIndex: Int) {
        if (released) return
        val candidate = IceCandidate(sdpMid, sdpMLineIndex, candidateStr)
        val pc = peerConnection
        if (pc != null && remoteDescriptionSet) {
            runCatching { pc.addIceCandidate(candidate) }
        } else {
            pendingRemoteIce.add(candidate)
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

    private fun createAndSendOffer(iceRestart: Boolean) {
        val pc = peerConnection ?: return
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", if (isVideoCall) "true" else "false"))
            if (iceRestart) {
                mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            }
        }
        pc.createOffer(object : SimpleSdpObserver("createOffer") {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (desc == null || released) return
                val patched = if (isVideoCall) {
                    SessionDescription(desc.type, preferVideoCodec(desc.description, "VP8"))
                } else {
                    desc
                }
                pc.setLocalDescription(object : SimpleSdpObserver("setLocalOffer") {
                    override fun onSetSuccess() {
                        onLocalOfferCreated(patched.description)
                        val queuedAnswer = pendingRemoteAnswerSdp
                        if (!queuedAnswer.isNullOrBlank()) {
                            pendingRemoteAnswerSdp = null
                            onRemoteAnswerReceived(queuedAnswer)
                        }
                    }
                }, patched)
            }
        }, constraints)
    }

    private fun createAndSendAnswer() {
        val pc = peerConnection ?: return
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", if (isVideoCall) "true" else "false"))
        }
        pc.createAnswer(object : SimpleSdpObserver("createAnswer") {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (desc == null || released) return
                val patched = if (isVideoCall) {
                    SessionDescription(desc.type, preferVideoCodec(desc.description, "VP8"))
                } else {
                    desc
                }
                pc.setLocalDescription(object : SimpleSdpObserver("setLocalAnswer") {
                    override fun onSetSuccess() {
                        onLocalAnswerCreated(patched.description)
                    }
                }, patched)
            }
        }, constraints)
    }

    private fun drainPendingIceCandidates() {
        val pc = peerConnection ?: return
        val queued = pendingRemoteIce.toList()
        pendingRemoteIce.clear()
        queued.forEach { candidate ->
            runCatching { pc.addIceCandidate(candidate) }
        }
    }

    private val peerObserver = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            Log.d(TAG, "ICE state -> $state")
            when (state) {
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED -> {
                    iceRestartAttempts = 0
                    _connectionStatus.value = WebRtcConnectionStatus.CONNECTED
                    peerConnection?.let { scanTransceiversForRemoteTracks(it) }
                    localVideoTrack?.setEnabled(videoEnabledState)
                    remoteVideoTrack?.setEnabled(true)
                }
                PeerConnection.IceConnectionState.CHECKING,
                PeerConnection.IceConnectionState.NEW -> {
                    _connectionStatus.value = WebRtcConnectionStatus.CONNECTING
                }
                PeerConnection.IceConnectionState.DISCONNECTED -> {
                    _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
                }
                PeerConnection.IceConnectionState.FAILED -> {
                    _connectionStatus.value = WebRtcConnectionStatus.FAILED
                    if (isCaller && iceRestartAttempts < 2 &&
                        peerConnection?.signalingState() == PeerConnection.SignalingState.STABLE
                    ) {
                        iceRestartAttempts++
                        Log.w(TAG, "ICE failed — initiating automatic ICE restart attempt #$iceRestartAttempts")
                        _connectionStatus.value = WebRtcConnectionStatus.RECONNECTING
                        createAndSendOffer(iceRestart = true)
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
            if (vTrack != null) {
                bindRemoteVideoTrack(vTrack)
            }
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

    private fun bindRemoteVideoTrack(track: VideoTrack) {
        synchronized(sinkLock) {
            if (released) return
            track.setEnabled(true)
            if (remoteVideoTrack === track) {
                runCatching { track.removeSink(remoteFrameMonitorSink) }
                runCatching { track.addSink(remoteFrameMonitorSink) }
                remoteSink?.let { sink ->
                    runCatching { track.removeSink(sink) }
                    runCatching { track.addSink(sink) }
                }
                _hasRemoteVideo.value = true
                return
            }
            runCatching { remoteVideoTrack?.removeSink(remoteFrameMonitorSink) }
            runCatching { track.addSink(remoteFrameMonitorSink) }
            remoteSink?.let { sink ->
                runCatching { remoteVideoTrack?.removeSink(sink) }
                runCatching { track.addSink(sink) }
            }
            remoteVideoTrack = track
            _hasRemoteVideo.value = true
        }
    }

    private data class CameraCandidate(
        val capturer: CameraVideoCapturer,
        val width: Int,
        val height: Int,
        val fps: Int,
        val isCamera1: Boolean = false
    )

    private fun buildCameraEventsHandler() = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(errorDescription: String?) {
            Log.w(TAG, "Camera error: $errorDescription")
            recoverFrozenCamera("camera_error")
        }

        override fun onCameraDisconnected() {
            Log.w(TAG, "Camera disconnected")
            recoverFrozenCamera("camera_disconnected")
        }

        override fun onCameraFreezed(errorDescription: String?) {
            Log.w(TAG, "Camera frozen: $errorDescription — auto-recovering")
            recoverFrozenCamera("camera_freezed")
        }

        override fun onCameraOpening(cameraName: String?) = Unit
        override fun onFirstFrameAvailable() {
            lastLocalFrameAtMs = System.currentTimeMillis()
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

    private fun handleLocalFrameForCloudRelay(frame: VideoFrame) {
        if (!cloudRelayEnabled) return
        val callback = onCloudVideoFrameReady ?: return
        if (released || !isVideoCall || !videoEnabledState || peerConnection == null) return
        val res = currentResolution
        val now = System.currentTimeMillis()
        if (now - lastCloudFrameAtMs < res.cloudIntervalMs) return
        if (!isEncodingCloudFrame.compareAndSet(false, true)) return
        lastCloudFrameAtMs = now

        val rotation = frame.rotation
        val mirrorFront = _isFrontCamera.value
        val i420 = runCatching { frame.buffer.toI420() }.getOrNull()
        if (i420 == null) {
            isEncodingCloudFrame.set(false)
            return
        }
        val width = i420.width
        val height = i420.height
        val nv21 = try {
            i420ToNv21(i420)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { i420.release() }
        }
        if (nv21 == null || width <= 0 || height <= 0) {
            isEncodingCloudFrame.set(false)
            return
        }

        runCatching {
            cloudFrameExecutor.execute {
                try {
                    if (released || !videoEnabledState) return@execute
                    val b64 = encodeNv21ToCompactJpegBase64(
                        nv21 = nv21,
                        width = width,
                        height = height,
                        rotationDegrees = rotation,
                        mirrorHorizontal = mirrorFront,
                        maxDim = res.cloudMaxDim,
                        jpegQuality = res.cloudJpegQuality
                    )
                    if (!b64.isNullOrBlank() && b64.length <= 85_000 && !released) {
                        callback(b64)
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Cloud video frame encoding skipped: ${e.message}")
                } finally {
                    isEncodingCloudFrame.set(false)
                }
            }
        }.onFailure {
            isEncodingCloudFrame.set(false)
        }
    }

    private fun i420ToNv21(i420: VideoFrame.I420Buffer): ByteArray {
        val width = i420.width
        val height = i420.height
        val ySize = width * height
        val uvWidth = (width + 1) / 2
        val uvHeight = (height + 1) / 2
        val out = ByteArray(ySize + uvWidth * uvHeight * 2)

        val yBuf = i420.dataY
        val uBuf = i420.dataU
        val vBuf = i420.dataV
        val yStride = i420.strideY
        val uStride = i420.strideU
        val vStride = i420.strideV

        var dstPos = 0
        for (row in 0 until height) {
            val rowStart = row * yStride
            for (col in 0 until width) {
                out[dstPos++] = yBuf.get(rowStart + col)
            }
        }
        for (row in 0 until uvHeight) {
            val uRow = row * uStride
            val vRow = row * vStride
            for (col in 0 until uvWidth) {
                out[dstPos++] = vBuf.get(vRow + col)
                out[dstPos++] = uBuf.get(uRow + col)
            }
        }
        return out
    }

    private fun encodeNv21ToCompactJpegBase64(
        nv21: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int,
        mirrorHorizontal: Boolean,
        maxDim: Int,
        jpegQuality: Int
    ): String? {
        val yuvImage = YuvImage(nv21, ImageFormat.NV21, width, height, null)
        val rawJpeg = ByteArrayOutputStream()
        yuvImage.compressToJpeg(Rect(0, 0, width, height), 72, rawJpeg)
        val rawBytes = rawJpeg.toByteArray()
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null

        val longest = maxOf(decoded.width, decoded.height).coerceAtLeast(1)
        val scale = (maxDim.toFloat() / longest.toFloat()).coerceAtMost(1f)
        val matrix = Matrix().apply {
            if (scale < 0.99f) postScale(scale, scale)
            if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
            if (mirrorHorizontal) postScale(-1f, 1f)
        }
        val transformed = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (transformed !== decoded) {
            decoded.recycle()
        }
        val out = ByteArrayOutputStream()
        transformed.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(28, 75), out)
        transformed.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun createBestCameraCapturer(context: Context): CameraCandidate? {
        val enumerators = buildList<Pair<CameraEnumerator, Boolean>> {
            if (Camera2Enumerator.isSupported(context)) {
                add(Camera2Enumerator(context) to false)
            }
            add(Camera1Enumerator(true) to true)
        }
        val handler = buildCameraEventsHandler()
        for ((enumerator, isCam1) in enumerators) {
            val candidate = findCameraInEnumerator(enumerator, handler, isCam1, preferFront = true)
            if (candidate != null) return candidate
        }
        return null
    }

    private fun createCamera1Fallback(context: Context, preferFront: Boolean = true): CameraCandidate? {
        return findCameraInEnumerator(Camera1Enumerator(true), buildCameraEventsHandler(), isCamera1 = true, preferFront = preferFront)
    }

    private fun findCameraInEnumerator(
        enumerator: CameraEnumerator,
        handler: CameraVideoCapturer.CameraEventsHandler,
        isCamera1: Boolean = false,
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
                return CameraCandidate(capturer, w, h, fps, isCamera1)
            }
        }
        val other = devices.firstOrNull { it != preferred }
        if (other != null) {
            val capturer = runCatching { enumerator.createCapturer(other, handler) }.getOrNull()
            if (capturer != null) {
                _isFrontCamera.value = enumerator.isFrontFacing(other)
                val (w, h, fps) = pickBestFormat(enumerator, other)
                return CameraCandidate(capturer, w, h, fps, isCamera1)
            }
        }
        return null
    }

    /**
     * Reorders payload types on the SDP `m=video` line so universally supported VP8 is negotiated first,
     * eliminating hardware H.264 profile mismatches between different Android manufacturers.
     */
    private fun preferVideoCodec(sdpDescription: String, codecName: String): String {
        val lineSep = if (sdpDescription.contains("\r\n")) "\r\n" else "\n"
        val lines = sdpDescription.split(lineSep).toMutableList()
        val mVideoIdx = lines.indexOfFirst { it.startsWith("m=video ") }
        if (mVideoIdx < 0) return sdpDescription

        val codecRegex = Regex("^a=rtpmap:(\\d+)\\s+$codecName/", RegexOption.IGNORE_CASE)
        val preferredPayloads = mutableListOf<String>()
        for (line in lines) {
            val match = codecRegex.find(line)
            if (match != null) {
                preferredPayloads.add(match.groupValues[1])
            }
        }
        if (preferredPayloads.isEmpty()) return sdpDescription

        val parts = lines[mVideoIdx].split(" ")
        if (parts.size <= 3) return sdpDescription
        val header = parts.take(3)
        val existingPayloads = parts.drop(3)
        val reordered = buildList {
            addAll(header)
            preferredPayloads.forEach { pt -> if (pt in existingPayloads) add(pt) }
            existingPayloads.forEach { pt -> if (pt !in preferredPayloads) add(pt) }
        }
        lines[mVideoIdx] = reordered.joinToString(" ")
        return lines.joinToString(lineSep)
    }

    fun release(): CallRecordingItem? {
        if (released) return null
        released = true
        val savedRecording = runCatching { callAudioRecorder.stop() }.getOrNull()
        synchronized(sinkLock) {
            runCatching { localSink?.let { localVideoTrack?.removeSink(it) } }
            runCatching { localVideoTrack?.removeSink(localFrameMonitorSink) }
            runCatching { localVideoTrack?.removeSink(cloudCaptureSink) }
            runCatching { remoteSink?.let { remoteVideoTrack?.removeSink(it) } }
            runCatching { remoteVideoTrack?.removeSink(remoteFrameMonitorSink) }
            localSink = null
            remoteSink = null
        }
        runCatching { cloudFrameExecutor.shutdownNow() }
        runCatching { cameraRecoveryExecutor.shutdownNow() }
        runCatching { cameraCapturer?.stopCapture() }
        runCatching { cameraCapturer?.dispose() }
        runCatching { surfaceTextureHelper?.dispose() }
        runCatching { localVideoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { localAudioTrack?.dispose() }
        runCatching { audioSource?.dispose() }
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        runCatching { factory?.dispose() }
        runCatching { audioDeviceModule?.release() }
        runCatching { eglBase.release() }
        cameraCapturer = null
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
        return savedRecording
    }

    private open class SimpleSdpObserver(private val label: String) : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) {
            Log.w(TAG, "$label createFailure: $error")
        }

        override fun onSetFailure(error: String?) {
            Log.w(TAG, "$label setFailure: $error")
        }
    }

    companion object {
        private const val TAG = "WebRtcCallManager"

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
    }
}

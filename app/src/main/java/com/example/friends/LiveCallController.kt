package com.example.friends

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class LiveCallUiState(
    val callId: String? = null,
    val isVideoCall: Boolean = false,
    val isMinimized: Boolean = false,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val isCameraEnabled: Boolean = true,
    val isNoiseCancellationOn: Boolean = true,
    val isFrontCamera: Boolean = true,
    val hasLocalVideo: Boolean = false,
    val hasRemoteVideo: Boolean = false,
    val hasRemoteVideoFrames: Boolean = false,
    val connectionStatus: WebRtcConnectionStatus = WebRtcConnectionStatus.IDLE,
    val elapsedSeconds: Int = 0,
    val isRecording: Boolean = false,
    val recordingSeconds: Int = 0,
    val webRtcStarted: Boolean = false,
    val hasAudioPermission: Boolean = false,
    val hasCameraPermission: Boolean = false,
    val videoResolution: CallVideoResolution = CallVideoResolution.AUTO,
    val remoteCloudVideoBitmap: Bitmap? = null,
    val isPeerCloudCameraOn: Boolean = false,
    val peerCloudResolutionLabel: String? = null
)

/**
 * Persistent ViewModel-scoped Call Controller.
 *
 * Keeps WebRTC peer connections, Cloud Video Relay (Low/Medium/High resolution), microphone noise
 * cancellation, camera streams, audio focus, call recording, ringing tones, and OngoingCallService
 * alive independently of Compose UI — allowing calls to stay active while minimized or backgrounded.
 */
class LiveCallController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val currentUserId: String,
    private val getPreferredVideoResolution: () -> CallVideoResolution,
    private val observeSignals: (String) -> Flow<List<CallSignal>>,
    private val sendOffer: (callId: String, peerUid: String, sdp: String) -> Unit,
    private val sendAnswer: (callId: String, peerUid: String, sdp: String) -> Unit,
    private val sendIceCandidate: (callId: String, peerUid: String, candidate: String, sdpMid: String, sdpMLineIndex: Int) -> Unit,
    private val observeVideoFrames: (String) -> Flow<List<CallVideoFrame>>,
    private val publishVideoFrame: suspend (
        callId: String,
        peerUid: String,
        frameBase64: String,
        resolution: CallVideoResolution,
        cameraEnabled: Boolean,
        seq: Long
    ) -> Unit,
    private val clearVideoFrame: suspend (callId: String) -> Unit,
    private val onRecordingSaved: (CallRecordingItem) -> Unit,
    private val onFeedback: (String) -> Unit
) {
    private val _uiState = MutableStateFlow(LiveCallUiState(videoResolution = getPreferredVideoResolution()))
    val uiState: StateFlow<LiveCallUiState> = _uiState.asStateFlow()

    private val _webRtcManager = MutableStateFlow<WebRtcCallManager?>(null)
    val webRtcManager: StateFlow<WebRtcCallManager?> = _webRtcManager.asStateFlow()

    private var activeSession: CallSession? = null
    private var signalCollectorJob: Job? = null
    private var cloudVideoCollectorJob: Job? = null
    private var managerObserversJob: Job? = null
    private var elapsedTimerJob: Job? = null
    private var recordingTimerJob: Job? = null
    private var iceWatchdogJob: Job? = null
    private var cloudFallbackWatchdogJob: Job? = null
    private val processedSignalIds = LinkedHashSet<String>()
    private val cloudFrameSeq = AtomicLong(0L)
    private val isPublishingCloudFrame = AtomicBoolean(false)
    private var lastDecodedPeerSeq: Long = -1L

    // Ringing tone & vibration state
    private var ringingCallKey: String? = null
    private var ringingPlayer: MediaPlayer? = null
    private var fallbackTone: ToneGenerator? = null
    private var activeVibrator: Vibrator? = null

    // AudioManager voice routing & AudioFocus state
    private var audioRoutingConfigured = false
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private var previousMicMute: Boolean = false
    private var previousSpeakerOn: Boolean = false
    private var audioFocusRequest: AudioFocusRequest? = null

    fun syncCallSession(session: CallSession?) {
        if (session == null) {
            if (activeSession != null || _webRtcManager.value != null) {
                tearDownImmediately()
            }
            return
        }

        val previous = activeSession
        val isNewCall = previous == null || previous.id != session.id
        activeSession = session

        val isIncoming = session.calleeUid == currentUserId
        val isCaller = !isIncoming
        val isVideo = session.callTypeEnum == CallType.VIDEO
        val isRinging = session.statusEnum == CallStatus.RINGING
        val isActive = session.statusEnum == CallStatus.ACTIVE
        val peerUid = if (isIncoming) session.callerUid else session.calleeUid
        val peerName = if (isIncoming) session.callerName else session.calleeName

        val hasAudio = hasPermission(Manifest.permission.RECORD_AUDIO)
        val hasCamera = hasPermission(Manifest.permission.CAMERA)

        if (isNewCall) {
            tearDownResourcesOnly()
            processedSignalIds.clear()
            cloudFrameSeq.set(0L)
            lastDecodedPeerSeq = -1L
            val selectedRes = getPreferredVideoResolution()
            val commPrefs = CallSettingsStore.loadCommunicationPreferences(appContext)

            val manager = WebRtcCallManager(
                context = appContext,
                isVideoCall = isVideo,
                isCaller = isCaller,
                initialVideoResolution = selectedRes,
                onLocalOfferCreated = { sdp -> sendOffer(session.id, peerUid, sdp) },
                onLocalAnswerCreated = { sdp -> sendAnswer(session.id, peerUid, sdp) },
                onLocalIceCandidate = { cand, mid, idx -> sendIceCandidate(session.id, peerUid, cand, mid, idx) },
                onCloudVideoFrameReady = if (isVideo) {
                    { frameB64 -> enqueueCloudFrameUpload(session.id, peerUid, frameB64) }
                } else {
                    null
                }
            )
            _webRtcManager.value = manager
            _uiState.value = LiveCallUiState(
                callId = session.id,
                isVideoCall = isVideo,
                isMinimized = false,
                isMuted = false,
                isSpeakerOn = isVideo || commPrefs.startAudioOnSpeaker,
                isCameraEnabled = isVideo,
                isNoiseCancellationOn = commPrefs.noiseCancellationDefault,
                isFrontCamera = true,
                hasAudioPermission = hasAudio,
                hasCameraPermission = hasCamera,
                videoResolution = selectedRes
            )
            attachManagerObservers(manager)
            startSignalCollection(session.id, isCaller, manager)
            if (isVideo) {
                startCloudVideoCollection(session.id)
            }

            // Immediately start local camera preview for outgoing video call
            if (isVideo && !isIncoming && hasCamera) {
                manager.startLocalCameraPreviewIfNeeded(hasCamera)
            }
        } else {
            _uiState.update {
                it.copy(
                    hasAudioPermission = hasAudio,
                    hasCameraPermission = hasCamera
                )
            }
        }

        // Manage ringing tune & vibration + promote foreground service EARLY during outgoing ringing
        // so backgrounding the app while dialing never blocks Android 12+/14+ mic/network connection!
        if (isRinging) {
            ensureRinging(session.id, isIncoming)
            if (!isIncoming && hasAudio) {
                OngoingCallService.startOrUpdate(
                    context = appContext,
                    callId = session.id,
                    peerName = peerName,
                    isVideo = isVideo,
                    isRecording = false,
                    isMuted = _uiState.value.isMuted,
                    statusLabel = if (isVideo) "Calling video…" else "Calling audio…"
                )
            }
        } else {
            stopRinging()
        }

        // Manage active call lifecycle (WebRTC start, AudioManager, Timer, Watchdog, Background FGS)
        if (isActive) {
            configureAudioRoutingForCall()
            ensureElapsedTimerRunning()
            maybeStartWebRtcEngine()
            ensureIceWatchdogRunning()
            if (isVideo) {
                ensureCloudVideoFallbackGate()
            }
            if (hasAudio) {
                updateOngoingServiceNotification()
            }
        }
    }

    /**
     * Immediately promotes OngoingCallService while the Activity is still in foreground right
     * when the user taps Accept, ensuring audio/video connects reliably even if the app is
     * immediately backgrounded or swiped away.
     */
    fun prepareForImmediateAccept(session: CallSession) {
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) return
        val isIncoming = session.calleeUid == currentUserId
        val peerName = if (isIncoming) session.callerName else session.calleeName
        val isVideo = session.callTypeEnum == CallType.VIDEO
        configureAudioRoutingForCall()
        OngoingCallService.startOrUpdate(
            context = appContext,
            callId = session.id,
            peerName = peerName,
            isVideo = isVideo,
            isRecording = false,
            isMuted = _uiState.value.isMuted,
            statusLabel = "Connecting…"
        )
    }

    fun onPermissionsUpdated() {
        val hasAudio = hasPermission(Manifest.permission.RECORD_AUDIO)
        val hasCamera = hasPermission(Manifest.permission.CAMERA)
        _uiState.update {
            it.copy(
                hasAudioPermission = hasAudio,
                hasCameraPermission = hasCamera
            )
        }
        val session = activeSession ?: return
        val isVideo = session.callTypeEnum == CallType.VIDEO
        val isIncoming = session.calleeUid == currentUserId

        if (isVideo && hasCamera && (!isIncoming || session.statusEnum == CallStatus.ACTIVE)) {
            val manager = _webRtcManager.value
            if (_uiState.value.webRtcStarted) {
                manager?.attachLocalCameraIfReady(true)
            } else {
                manager?.startLocalCameraPreviewIfNeeded(true)
            }
        }
        if (session.statusEnum == CallStatus.RINGING && !isIncoming && hasAudio) {
            updateOngoingServiceNotification()
        }
        if (session.statusEnum == CallStatus.ACTIVE) {
            maybeStartWebRtcEngine()
            ensureIceWatchdogRunning()
            if (isVideo) ensureCloudVideoFallbackGate()
            if (hasAudio) {
                updateOngoingServiceNotification()
            }
        }
    }

    private fun maybeStartWebRtcEngine() {
        val session = activeSession ?: return
        if (session.statusEnum != CallStatus.ACTIVE) return
        val manager = _webRtcManager.value ?: return
        val state = _uiState.value
        if (state.webRtcStarted) {
            // If WebRTC is already running and camera permission just arrived, bind camera track now
            if (state.isVideoCall && hasPermission(Manifest.permission.CAMERA)) {
                manager.attachLocalCameraIfReady(true)
            }
            return
        }

        val hasAudio = hasPermission(Manifest.permission.RECORD_AUDIO)
        val hasCamera = hasPermission(Manifest.permission.CAMERA)
        // Start WebRTC as soon as audio permission is granted (never stall peer video waiting for camera permission!)
        if (!hasAudio) return

        manager.start(hasAudioPermission = hasAudio, hasCameraPermission = hasCamera)
        manager.setAudioMuted(state.isMuted)
        if (state.isVideoCall) {
            manager.setVideoEnabled(state.isCameraEnabled)
        }
        manager.setNoiseCancellationEnabled(state.isNoiseCancellationOn)
        _uiState.update {
            it.copy(
                webRtcStarted = true,
                hasAudioPermission = hasAudio,
                hasCameraPermission = hasCamera
            )
        }
    }

    private fun attachManagerObservers(manager: WebRtcCallManager) {
        managerObserversJob?.cancel()
        managerObserversJob = scope.launch {
            launch {
                manager.connectionStatus.collect { status ->
                    _uiState.update { it.copy(connectionStatus = status) }
                    updateOngoingServiceNotification()
                }
            }
            launch {
                manager.hasRemoteVideo.collect { hasRemote ->
                    _uiState.update { it.copy(hasRemoteVideo = hasRemote) }
                }
            }
            launch {
                manager.hasRemoteVideoFrames.collect { hasFrames ->
                    _uiState.update { it.copy(hasRemoteVideoFrames = hasFrames) }
                    if (hasFrames) {
                        manager.setCloudRelayEnabled(false)
                    }
                }
            }
            launch {
                manager.hasLocalVideo.collect { hasLocal ->
                    _uiState.update { it.copy(hasLocalVideo = hasLocal) }
                }
            }
            launch {
                manager.isFrontCamera.collect { isFront ->
                    _uiState.update { it.copy(isFrontCamera = isFront) }
                }
            }
            launch {
                manager.isNoiseCancellationEnabled.collect { enabled ->
                    _uiState.update { it.copy(isNoiseCancellationOn = enabled) }
                }
            }
        }
    }

    /**
     * Automatically recovers calls that stall in CONNECTING (>7s) or RECONNECTING (>4s),
     * such as when the app is backgrounded during dial/accept or switches networks.
     */
    private fun ensureIceWatchdogRunning() {
        if (iceWatchdogJob?.isActive == true) return
        iceWatchdogJob = scope.launch {
            var stuckSeconds = 0
            var remoteVideoStallSeconds = 0
            while (isActive) {
                delay(1000L)
                val session = activeSession ?: break
                if (session.statusEnum != CallStatus.ACTIVE) break
                val state = _uiState.value
                if (!state.webRtcStarted) continue
                val manager = _webRtcManager.value ?: continue

                // Auto-heal local camera stalls so video never freezes requiring manual flips
                if (state.isVideoCall && state.isCameraEnabled && state.hasCameraPermission && state.hasLocalVideo) {
                    if (!manager.hasFreshLocalFrames(3_500L)) {
                        manager.recoverCameraIfStalled(force = false)
                    }
                }

                when (state.connectionStatus) {
                    WebRtcConnectionStatus.CONNECTED -> {
                        stuckSeconds = 0
                        if (state.isVideoCall) {
                            if (manager.hasFreshRemoteFrames(4_500L)) {
                                remoteVideoStallSeconds = 0
                                manager.setCloudRelayEnabled(false)
                            } else {
                                remoteVideoStallSeconds++
                                if (remoteVideoStallSeconds == 5) {
                                    manager.nudgeRemoteVideoIfStalled()
                                } else if (remoteVideoStallSeconds == 9) {
                                    manager.nudgeRemoteVideoIfStalled()
                                    manager.triggerIceRestartIfStuck(forceEvenIfConnected = true)
                                }
                            }
                        }
                    }
                    WebRtcConnectionStatus.RECONNECTING -> {
                        remoteVideoStallSeconds = 0
                        stuckSeconds++
                        if (stuckSeconds >= 4) {
                            stuckSeconds = 0
                            configureAudioRoutingForCall()
                            manager.triggerIceRestartIfStuck()
                        }
                    }
                    WebRtcConnectionStatus.CONNECTING,
                    WebRtcConnectionStatus.IDLE -> {
                        remoteVideoStallSeconds = 0
                        stuckSeconds++
                        if (stuckSeconds >= 7) {
                            stuckSeconds = 0
                            configureAudioRoutingForCall()
                            manager.triggerIceRestartIfStuck()
                        }
                    }
                    WebRtcConnectionStatus.FAILED -> {
                        remoteVideoStallSeconds = 0
                        stuckSeconds++
                        if (stuckSeconds >= 3) {
                            stuckSeconds = 0
                            manager.triggerIceRestartIfStuck()
                        }
                    }
                }
            }
        }
    }

    /**
     * Keeps cloud JPEG relay OFF while direct P2P WebRTC video frames are flowing smoothly.
     * Waits 7 seconds after ACTIVE so P2P ICE/DTLS completes without any camera-thread toI420()
     * interference, and automatically disables cloud relay as soon as real WebRTC remote frames arrive.
     */
    private fun ensureCloudVideoFallbackGate() {
        if (cloudFallbackWatchdogJob?.isActive == true) return
        cloudFallbackWatchdogJob = scope.launch {
            delay(7_000L)
            val session = activeSession ?: return@launch
            if (session.statusEnum != CallStatus.ACTIVE) return@launch
            val manager = _webRtcManager.value ?: return@launch
            if (!manager.hasFreshRemoteFrames(5_000L)) {
                manager.setCloudRelayEnabled(true)
            }
        }
    }

    private fun startSignalCollection(callId: String, isCaller: Boolean, manager: WebRtcCallManager) {
        signalCollectorJob?.cancel()
        signalCollectorJob = scope.launch {
            val webRtcReadyFlow = _uiState.map { it.webRtcStarted && it.callId == callId }.distinctUntilChanged()
            combine(observeSignals(callId), webRtcReadyFlow) { signals, ready ->
                signals to ready
            }.collect { (signals, ready) ->
                if (!ready || activeSession?.id != callId) return@collect
                for (signal in signals) {
                    if (signal.senderUid == currentUserId) continue
                    if (!processedSignalIds.add(signal.id)) continue
                    when (signal.signalType.uppercase()) {
                        "OFFER" -> {
                            val sdp = signal.sdp
                            if (!sdp.isNullOrBlank()) {
                                manager.onRemoteOfferReceived(sdp)
                            }
                        }
                        "ANSWER" -> {
                            val sdp = signal.sdp
                            if (!sdp.isNullOrBlank()) {
                                manager.onRemoteAnswerReceived(sdp)
                            }
                        }
                        "ICE" -> {
                            val cand = signal.iceCandidate
                            if (!cand.isNullOrBlank()) {
                                manager.onRemoteIceCandidateReceived(
                                    candidateStr = cand,
                                    sdpMid = signal.iceSdpMid ?: "0",
                                    sdpMLineIndex = signal.iceSdpMLineIndex ?: 0
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun enqueueCloudFrameUpload(callId: String, peerUid: String, frameBase64: String) {
        val session = activeSession ?: return
        if (session.id != callId || session.statusEnum != CallStatus.ACTIVE) return
        if (!_uiState.value.isCameraEnabled) return
        if (!isPublishingCloudFrame.compareAndSet(false, true)) return

        val estimatedBytes = frameBase64.length.toLong()
        if (!ServerStorageQuotaManager.recordCallRelayBytes(callId, estimatedBytes)) {
            isPublishingCloudFrame.set(false)
            onFeedback("Call reached the 500 MB reserved relay limit.")
            return
        }

        val seq = cloudFrameSeq.incrementAndGet()
        val res = _uiState.value.videoResolution
        scope.launch(Dispatchers.IO) {
            try {
                publishVideoFrame(callId, peerUid, frameBase64, res, true, seq)
            } finally {
                isPublishingCloudFrame.set(false)
            }
        }
    }

    private fun startCloudVideoCollection(callId: String) {
        cloudVideoCollectorJob?.cancel()
        cloudVideoCollectorJob = scope.launch {
            observeVideoFrames(callId).collect { frames ->
                if (activeSession?.id != callId) return@collect
                // Skip CPU JPEG decoding ONLY when live P2P WebRTC remote video frames are actually flowing
                if (_uiState.value.hasRemoteVideoFrames) return@collect
                val peerFrame = frames.firstOrNull { it.senderUid != currentUserId }
                if (peerFrame == null || !peerFrame.cameraEnabled || peerFrame.frameBase64.isBlank()) {
                    _uiState.update {
                        it.copy(
                            remoteCloudVideoBitmap = null,
                            isPeerCloudCameraOn = false,
                            peerCloudResolutionLabel = null
                        )
                    }
                    return@collect
                }
                if (peerFrame.seq == lastDecodedPeerSeq && _uiState.value.remoteCloudVideoBitmap != null) {
                    return@collect
                }
                lastDecodedPeerSeq = peerFrame.seq
                val decoded = withContext(Dispatchers.Default) {
                    runCatching {
                        val bytes = Base64.decode(peerFrame.frameBase64, Base64.NO_WRAP)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }.getOrNull()
                }
                if (decoded != null && activeSession?.id == callId) {
                    val peerResLabel = CallVideoResolution.fromRaw(peerFrame.resolution).shortLabel
                    _uiState.update {
                        it.copy(
                            remoteCloudVideoBitmap = decoded,
                            isPeerCloudCameraOn = true,
                            peerCloudResolutionLabel = peerResLabel
                        )
                    }
                }
            }
        }
    }

    fun updateVideoResolution(resolution: CallVideoResolution) {
        _uiState.update { it.copy(videoResolution = resolution) }
        _webRtcManager.value?.updateVideoResolution(resolution)
    }

    fun minimize() {
        if (activeSession == null) return
        _uiState.update { it.copy(isMinimized = true) }
    }

    fun expand() {
        _uiState.update { it.copy(isMinimized = false) }
    }

    fun toggleMute() {
        val next = !_uiState.value.isMuted
        _uiState.update { it.copy(isMuted = next) }
        _webRtcManager.value?.setAudioMuted(next)
        applyAudioFlags(muted = next, speakerOn = _uiState.value.isSpeakerOn)
        updateOngoingServiceNotification()
    }

    fun toggleSpeaker() {
        val next = !_uiState.value.isSpeakerOn
        _uiState.update { it.copy(isSpeakerOn = next) }
        applyAudioFlags(muted = _uiState.value.isMuted, speakerOn = next)
    }

    fun toggleCamera() {
        if (!_uiState.value.isVideoCall) return
        val next = !_uiState.value.isCameraEnabled
        _uiState.update { it.copy(isCameraEnabled = next) }
        _webRtcManager.value?.setVideoEnabled(next)
        val session = activeSession
        if (!next && session != null && session.statusEnum == CallStatus.ACTIVE) {
            val peerUid = if (session.calleeUid == currentUserId) session.callerUid else session.calleeUid
            val seq = cloudFrameSeq.incrementAndGet()
            val res = _uiState.value.videoResolution
            scope.launch(Dispatchers.IO) {
                publishVideoFrame(session.id, peerUid, "", res, false, seq)
            }
        }
    }

    fun switchCamera() {
        if (!_uiState.value.isVideoCall) return
        _webRtcManager.value?.switchCamera()
    }

    fun toggleNoiseCancellation() {
        val next = !_uiState.value.isNoiseCancellationOn
        _uiState.update { it.copy(isNoiseCancellationOn = next) }
        _webRtcManager.value?.setNoiseCancellationEnabled(next)
        onFeedback(if (next) "Background noise cancellation enabled" else "Background noise cancellation off")
    }

    fun toggleRecording() {
        val session = activeSession ?: return
        if (session.callTypeEnum == CallType.VIDEO) return
        val manager = _webRtcManager.value ?: return
        if (!_uiState.value.webRtcStarted) {
            onFeedback("Wait until the call connects before recording audio.")
            return
        }
        val peerName = if (session.calleeUid == currentUserId) session.callerName else session.calleeName
        if (_uiState.value.isRecording) {
            val saved = manager.stopAudioRecording()
            recordingTimerJob?.cancel()
            recordingTimerJob = null
            _uiState.update { it.copy(isRecording = false, recordingSeconds = 0) }
            updateOngoingServiceNotification()
            if (saved != null) {
                onRecordingSaved(saved)
                onFeedback("Call audio recording saved (${MediaAttachmentHelper.formatSeconds(saved.durationSec)})")
            } else {
                onFeedback("Recording stopped")
            }
        } else {
            manager.startAudioRecording(peerName)
                .onSuccess {
                    _uiState.update { it.copy(isRecording = true, recordingSeconds = 0) }
                    updateOngoingServiceNotification()
                    recordingTimerJob?.cancel()
                    recordingTimerJob = scope.launch {
                        while (isActive) {
                            delay(1000L)
                            _uiState.update { it.copy(recordingSeconds = it.recordingSeconds + 1) }
                        }
                    }
                    onFeedback("Recording call audio…")
                }
                .onFailure { err ->
                    onFeedback(err.localizedMessage ?: "Couldn't start audio recording")
                }
        }
    }

    fun tearDownImmediately() {
        val endedCallId = activeSession?.id
        activeSession = null
        tearDownResourcesOnly(endedCallId)
        _uiState.value = LiveCallUiState(videoResolution = getPreferredVideoResolution())
    }

    private fun tearDownResourcesOnly(endedCallId: String? = null) {
        stopRinging()
        OngoingCallService.stop(appContext)
        signalCollectorJob?.cancel()
        signalCollectorJob = null
        cloudVideoCollectorJob?.cancel()
        cloudVideoCollectorJob = null
        managerObserversJob?.cancel()
        managerObserversJob = null
        elapsedTimerJob?.cancel()
        elapsedTimerJob = null
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        iceWatchdogJob?.cancel()
        iceWatchdogJob = null
        cloudFallbackWatchdogJob?.cancel()
        cloudFallbackWatchdogJob = null
        processedSignalIds.clear()
        lastDecodedPeerSeq = -1L

        if (!endedCallId.isNullOrBlank()) {
            ServerStorageQuotaManager.clearCallRelayUsage(endedCallId)
            scope.launch(Dispatchers.IO) {
                runCatching { clearVideoFrame(endedCallId) }
            }
        }

        val manager = _webRtcManager.value
        _webRtcManager.value = null
        val savedRecording = manager?.release()
        if (savedRecording != null) {
            onRecordingSaved(savedRecording)
            onFeedback("Call audio recording saved")
        }
        restoreAudioRouting()
    }

    private fun updateOngoingServiceNotification() {
        val session = activeSession ?: return
        val isIncoming = session.calleeUid == currentUserId
        if (session.statusEnum != CallStatus.ACTIVE && !(session.statusEnum == CallStatus.RINGING && !isIncoming)) {
            return
        }
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) return
        val peerName = if (isIncoming) session.callerName else session.calleeName
        val isVideo = session.callTypeEnum == CallType.VIDEO
        val state = _uiState.value
        val label = when {
            session.statusEnum == CallStatus.RINGING ->
                if (isVideo) "Calling video…" else "Calling audio…"
            state.connectionStatus == WebRtcConnectionStatus.CONNECTING ||
                state.connectionStatus == WebRtcConnectionStatus.IDLE ->
                "Connecting…"
            state.connectionStatus == WebRtcConnectionStatus.RECONNECTING ->
                "Reconnecting…"
            else -> ""
        }
        OngoingCallService.startOrUpdate(
            context = appContext,
            callId = session.id,
            peerName = peerName,
            isVideo = isVideo,
            isRecording = state.isRecording,
            isMuted = state.isMuted,
            statusLabel = label
        )
    }

    private fun ensureElapsedTimerRunning() {
        if (elapsedTimerJob?.isActive == true) return
        elapsedTimerJob = scope.launch {
            while (isActive) {
                delay(1000L)
                _uiState.update { it.copy(elapsedSeconds = it.elapsedSeconds + 1) }
            }
        }
    }

    private fun ensureRinging(callId: String, isIncoming: Boolean) {
        val key = "${callId}_${isIncoming}"
        if (ringingCallKey == key) return
        stopRinging()
        ringingCallKey = key

        val rawRes = if (isIncoming) R.raw.incoming_call_tune else R.raw.outgoing_call_tune
        val audioUsage = if (isIncoming) {
            AudioAttributes.USAGE_NOTIFICATION_RINGTONE
        } else {
            AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING
        }

        val started = runCatching {
            val afd = appContext.resources.openRawResourceFd(rawRes)
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(audioUsage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                isLooping = true
                prepare()
                start()
            }
            ringingPlayer = mp
            true
        }.getOrElse { err ->
            Log.w(TAG, "Custom ringing tune failed", err)
            false
        }

        if (!started && !isIncoming) {
            runCatching {
                fallbackTone = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70).apply {
                    startTone(ToneGenerator.TONE_SUP_RINGTONE)
                }
            }
        }

        val commPrefs = CallSettingsStore.loadCommunicationPreferences(appContext)
        if (isIncoming && commPrefs.vibrateOnIncomingCall) {
            runCatching {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                activeVibrator = vibrator
                val pattern = longArrayOf(0, 700, 900)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(pattern, 0)
                }
            }
        }
    }

    private fun stopRinging() {
        ringingCallKey = null
        runCatching { ringingPlayer?.stop() }
        runCatching { ringingPlayer?.release() }
        ringingPlayer = null
        runCatching { fallbackTone?.stopTone() }
        runCatching { fallbackTone?.release() }
        fallbackTone = null
        runCatching { activeVibrator?.cancel() }
        activeVibrator = null
    }

    private fun configureAudioRoutingForCall() {
        if (audioRoutingConfigured) return
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioRoutingConfigured = true
        previousAudioMode = audioManager.mode
        previousMicMute = audioManager.isMicrophoneMute
        @Suppress("DEPRECATION")
        previousSpeakerOn = audioManager.isSpeakerphoneOn

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAcceptsDelayedFocusGain(false)
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            }
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            applyAudioFlags(muted = _uiState.value.isMuted, speakerOn = _uiState.value.isSpeakerOn)
        }.onFailure { err ->
            Log.w(TAG, "AudioManager setup failed", err)
        }
    }

    private fun applyAudioFlags(muted: Boolean, speakerOn: Boolean) {
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            audioManager.isMicrophoneMute = muted
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = speakerOn
        }
    }

    private fun restoreAudioRouting() {
        if (!audioRoutingConfigured) return
        audioRoutingConfigured = false
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            audioManager.mode = previousAudioMode
            audioManager.isMicrophoneMute = previousMicMute
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = previousSpeakerOn
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "LiveCallController"
    }
}

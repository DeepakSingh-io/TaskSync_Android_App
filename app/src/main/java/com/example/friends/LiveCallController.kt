package com.example.friends

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.R
import com.example.notifications.NotificationSettingsStore
import com.example.settings.AppSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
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
import kotlinx.coroutines.withTimeoutOrNull

data class LiveCallUiState(
    val callId: String? = null,
    val isVideoCall: Boolean = false,
    val isMinimized: Boolean = false,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val isCameraEnabled: Boolean = true,
    val isNoiseCancellationOn: Boolean = true,
    val isFrontCamera: Boolean = true,
    val canSwitchCamera: Boolean = true,
    val cameraError: String? = null,
    val hasLocalVideo: Boolean = false,
    val hasLocalVideoFrames: Boolean = false,
    val hasRemoteVideo: Boolean = false,
    val hasRemoteVideoFrames: Boolean = false,
    val connectionStatus: WebRtcConnectionStatus = WebRtcConnectionStatus.IDLE,
    val elapsedSeconds: Int = 0,
    val webRtcStarted: Boolean = false,
    val hasAudioPermission: Boolean = false,
    val hasCameraPermission: Boolean = false,
    val videoResolution: CallVideoResolution = CallVideoResolution.MEDIUM,
    val isRecording: Boolean = false,
    val recordingElapsedSeconds: Int = 0,
    val turnRelayStatus: TurnRelayStatus = TurnRelayStatus.DIRECT_P2P_ONLY,
    val connectionNotice: String? = null,
    val videoDiagnostics: WebRtcCallDiagnostics? = null
)

/**
 * Persistent Process-scoped Call Controller.
 *
 * Keeps WebRTC peer connections, microphone noise cancellation, camera streams, audio focus,
 * ringing tones, and OngoingCallService alive independently of Compose UI — allowing both
 * audio and video calls to stay connected smoothly while minimized or backgrounded.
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
    private val onRingingTimeout: (CallSession) -> Unit,
    private val onFeedback: (String) -> Unit
) {
    private val _uiState = MutableStateFlow(LiveCallUiState(videoResolution = getPreferredVideoResolution()))
    val uiState: StateFlow<LiveCallUiState> = _uiState.asStateFlow()

    private val _webRtcManager = MutableStateFlow<WebRtcCallManager?>(null)
    val webRtcManager: StateFlow<WebRtcCallManager?> = _webRtcManager.asStateFlow()

    private var activeSession: CallSession? = null
    private var signalCollectorJob: Job? = null
    private var managerObserversJob: Job? = null
    private var elapsedTimerJob: Job? = null
    private var ringingTimeoutJob: Job? = null
    private var iceWatchdogJob: Job? = null
    private var icePrefetchDeferred: Deferred<ResolvedIceConfig?>? = null
    private var turnRetryJob: Job? = null
    private var webRtcStartJob: Job? = null
    private var networkRecoveryJob: Job? = null
    private var webRtcStarting: Boolean = false
    private var quotaFeedbackNotifiedForCallId: String? = null
    private var activeNetworkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var lastKnownNetworkHandle: Long? = null
    private val processedSignalIds = LinkedHashSet<String>()
    private val turnixIceProvider = TurnixIceCredentialProvider()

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
    private var userManuallyOverrodeSpeaker: Boolean = false
    private var bluetoothScoStartedByCall: Boolean = false
    private var audioDeviceCallback: AudioDeviceCallback? = null

    // In-call audio recording state
    private val callRecorder = CallAudioRecorder(appContext, scope)
    private var recordingTimerJob: Job? = null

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
            userManuallyOverrodeSpeaker = false
            val appSettings = AppSettingsStore.current(appContext)
            val preferredRes = getPreferredVideoResolution()
            val selectedRes = if (appSettings.dataSaverEnabled) {
                CallVideoResolution.LOW
            } else {
                preferredRes
            }
            val commPrefs = CallSettingsStore.loadCommunicationPreferences(appContext)
            val initialCameraEnabled = isVideo && commPrefs.startVideoWithCameraEnabled
            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val connectedOutputTypes = audioManager?.let {
                CallAudioRoutingPolicy.queryConnectedOutputDeviceTypes(it)
            }.orEmpty()
            val initialSpeakerOn = CallAudioRoutingPolicy.resolveInitialSpeakerOn(
                isVideoCall = isVideo,
                startAudioOnSpeaker = commPrefs.startAudioOnSpeaker,
                availableDeviceTypes = connectedOutputTypes
            )

            val manager = WebRtcCallManager(
                context = appContext,
                isVideoCall = isVideo,
                isCaller = isCaller,
                initialVideoResolution = selectedRes,
                onLocalOfferCreated = { sdp -> sendOffer(session.id, peerUid, sdp) },
                onLocalAnswerCreated = { sdp -> sendAnswer(session.id, peerUid, sdp) },
                onLocalIceCandidate = { cand, mid, idx -> sendIceCandidate(session.id, peerUid, cand, mid, idx) }
            )
            _webRtcManager.value = manager
            _uiState.value = LiveCallUiState(
                callId = session.id,
                isVideoCall = isVideo,
                isMinimized = false,
                isMuted = false,
                isSpeakerOn = initialSpeakerOn,
                isCameraEnabled = initialCameraEnabled,
                isNoiseCancellationOn = commPrefs.noiseCancellationDefault,
                isFrontCamera = true,
                hasAudioPermission = hasAudio,
                hasCameraPermission = hasCamera,
                videoResolution = selectedRes
            )
            attachManagerObservers(manager)
            startSignalCollection(session.id, manager)

            // Prefetch Turnix temporary ICE credentials while ringing so call accept connects fast
            // and maybeStartWebRtcEngine() awaits the same in-flight fetch without duplicating requests.
            icePrefetchDeferred?.cancel()
            icePrefetchDeferred = scope.async {
                val prefetched = runCatching { turnixIceProvider.getIceConfig() }.getOrNull()
                if (prefetched != null && activeSession?.id == session.id) {
                    _uiState.update {
                        it.copy(
                            turnRelayStatus = prefetched.turnRelayStatus,
                            connectionNotice = if (prefetched.turnRelayStatus == TurnRelayStatus.QUOTA_EXHAUSTED) {
                                prefetched.userNotice
                            } else {
                                it.connectionNotice
                            }
                        )
                    }
                }
                prefetched
            }

            // Immediately start local camera preview for outgoing video calls when camera starts enabled
            if (initialCameraEnabled && !isIncoming && hasCamera) {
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

        // Manage ringing tune & vibration + promote foreground service early during outgoing ringing
        if (isRinging) {
            ensureRinging(session.id, isIncoming)
            ensureRingingTimeoutRunning(session)
            if (!isIncoming && hasAudio) {
                OngoingCallService.startOrUpdate(
                    context = appContext,
                    callId = session.id,
                    peerName = peerName,
                    isVideo = isVideo,
                    isMuted = _uiState.value.isMuted,
                    statusLabel = if (isVideo) "Calling video…" else "Calling audio…"
                )
            }
        } else {
            stopRinging()
            ringingTimeoutJob?.cancel()
            ringingTimeoutJob = null
        }

        // Manage active call lifecycle (WebRTC start, AudioManager, Timer, Watchdog, Network Handover, Background FGS)
        if (isActive) {
            configureAudioRoutingForCall()
            ensureElapsedTimerRunning()
            maybeStartWebRtcEngine()
            ensureIceWatchdogRunning()
            ensureNetworkHandoverObserverRegistered()
            if (hasAudio) {
                updateOngoingServiceNotification()
            }
        }
    }

    /**
     * Immediately promotes OngoingCallService while the Activity is still in foreground right
     * when the user taps Accept, ensuring audio/video connects reliably even if backgrounded.
     */
    fun prepareForImmediateAccept(session: CallSession) {
        stopRinging()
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

        if (isVideo && hasCamera && _uiState.value.isCameraEnabled && (!isIncoming || session.statusEnum == CallStatus.ACTIVE)) {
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
            if (hasAudio) {
                updateOngoingServiceNotification()
            }
        }
    }

    fun onCameraPermissionDenied() {
        val state = _uiState.value
        if (!state.isVideoCall) return
        _uiState.update {
            it.copy(
                hasCameraPermission = false,
                isCameraEnabled = false
            )
        }
        _webRtcManager.value?.setVideoEnabled(false)
        onFeedback("Camera permission denied. Continuing with audio only.")
    }

    private fun maybeStartWebRtcEngine() {
        val session = activeSession ?: return
        if (session.statusEnum != CallStatus.ACTIVE) return
        val manager = _webRtcManager.value ?: return
        val state = _uiState.value
        if (state.webRtcStarted) {
            if (state.isVideoCall && state.isCameraEnabled && !state.hasLocalVideo && hasPermission(Manifest.permission.CAMERA)) {
                manager.attachLocalCameraIfReady(true)
            }
            return
        }
        if (webRtcStarting) return

        val hasAudio = hasPermission(Manifest.permission.RECORD_AUDIO)
        val hasCamera = hasPermission(Manifest.permission.CAMERA)
        // Start WebRTC as soon as audio permission is granted (never stall peer video waiting for camera permission)
        if (!hasAudio) return

        webRtcStarting = true
        val targetCallId = session.id
        webRtcStartJob?.cancel()
        webRtcStartJob = scope.launch {
            try {
                // Reuse any in-flight Turnix prefetch started during ringing, with an 8.5s budget
                // aligned to the Cloudflare Worker's 8s upstream timeout so slow mobile connections
                // don't prematurely discard TURN relay credentials.
                val resolvedIce = withTimeoutOrNull(8_500L) {
                    val prefetched = runCatching { icePrefetchDeferred?.await() }.getOrNull()
                    if (prefetched != null && (prefetched.hasTurnRelay() || prefetched.turnRelayStatus == TurnRelayStatus.QUOTA_EXHAUSTED)) {
                        prefetched
                    } else {
                        runCatching { turnixIceProvider.getIceConfig() }.getOrNull() ?: prefetched
                    }
                } ?: TurnixIceCredentialProvider.buildStunOnlyConfig(
                    status = TurnRelayStatus.TEMPORARILY_UNAVAILABLE
                )

                val currentSession = activeSession
                val currentManager = _webRtcManager.value
                if (currentSession == null ||
                    currentSession.id != targetCallId ||
                    currentSession.statusEnum != CallStatus.ACTIVE ||
                    currentManager !== manager
                ) {
                    return@launch
                }

                val latestState = _uiState.value
                val latestAudio = hasPermission(Manifest.permission.RECORD_AUDIO)
                val latestCamera = hasPermission(Manifest.permission.CAMERA)
                if (!latestAudio) return@launch

                Log.i(
                    TAG,
                    "Starting WebRtcCallManager for call=$targetCallId (video=${latestState.isVideoCall}, cameraPerm=$latestCamera, turnStatus=${resolvedIce.turnRelayStatus}, hasRelay=${resolvedIce.hasTurnRelay()})"
                )

                // Apply initial mute/camera/noise flags before PeerConnection starts
                manager.setAudioMuted(latestState.isMuted)
                if (latestState.isVideoCall) {
                    manager.setVideoEnabled(latestState.isCameraEnabled)
                }
                manager.setNoiseCancellationEnabled(latestState.isNoiseCancellationOn)
                manager.start(
                    hasAudioPermission = latestAudio,
                    hasCameraPermission = latestCamera,
                    iceServers = resolvedIce.toWebRtcIceServers()
                )
                _uiState.update {
                    it.copy(
                        webRtcStarted = true,
                        hasAudioPermission = latestAudio,
                        hasCameraPermission = latestCamera,
                        turnRelayStatus = resolvedIce.turnRelayStatus,
                        connectionNotice = if (resolvedIce.turnRelayStatus == TurnRelayStatus.QUOTA_EXHAUSTED) {
                            resolvedIce.userNotice ?: TurnixIceCredentialProvider.DEFAULT_QUOTA_EXHAUSTED_NOTICE
                        } else {
                            null
                        }
                    )
                }

                // If initial startup fell back to STUN-only due to a transient Worker failure/timeout,
                // retry TURN credentials promptly after 3 seconds and upgrade ICE servers immediately
                // if the peer connection hasn't connected directly via P2P yet.
                if (!resolvedIce.hasTurnRelay() && resolvedIce.turnRelayStatus == TurnRelayStatus.TEMPORARILY_UNAVAILABLE) {
                    scheduleBackgroundTurnUpgrade(targetCallId, manager)
                }
            } finally {
                webRtcStarting = false
            }
        }
    }

    private fun scheduleBackgroundTurnUpgrade(targetCallId: String, manager: WebRtcCallManager) {
        turnRetryJob?.cancel()
        turnRetryJob = scope.launch {
            delay(3_000L)
            val session = activeSession ?: return@launch
            if (session.id != targetCallId || session.statusEnum != CallStatus.ACTIVE) return@launch
            if (_webRtcManager.value !== manager) return@launch
            if (_uiState.value.connectionStatus == WebRtcConnectionStatus.CONNECTED) return@launch

            val upgraded = withTimeoutOrNull(6_000L) {
                runCatching { turnixIceProvider.getIceConfig(forceRefresh = true) }.getOrNull()
            } ?: return@launch
            if (activeSession?.id != targetCallId || _webRtcManager.value !== manager) return@launch

            _uiState.update {
                it.copy(
                    turnRelayStatus = upgraded.turnRelayStatus,
                    connectionNotice = if (upgraded.turnRelayStatus == TurnRelayStatus.QUOTA_EXHAUSTED) {
                        upgraded.userNotice ?: TurnixIceCredentialProvider.DEFAULT_QUOTA_EXHAUSTED_NOTICE
                    } else {
                        it.connectionNotice
                    }
                )
            }
            if (upgraded.hasTurnRelay() && _uiState.value.connectionStatus != WebRtcConnectionStatus.CONNECTED) {
                Log.i(TAG, "Background TURN upgrade succeeded for call=$targetCallId; updating ICE servers and restarting ICE")
                manager.updateIceServers(upgraded.toWebRtcIceServers())
                manager.triggerIceRestartIfStuck(allowCalleeFallback = false)
            }
        }
    }

    private fun attachManagerObservers(manager: WebRtcCallManager) {
        managerObserversJob?.cancel()
        managerObserversJob = scope.launch {
            launch {
                manager.connectionStatus.collect { status ->
                    _uiState.update { current ->
                        val nextNotice = when {
                            status == WebRtcConnectionStatus.CONNECTED -> null
                            status == WebRtcConnectionStatus.FAILED &&
                                current.turnRelayStatus == TurnRelayStatus.QUOTA_EXHAUSTED ->
                                current.connectionNotice ?: TurnixIceCredentialProvider.DEFAULT_QUOTA_EXHAUSTED_NOTICE
                            status == WebRtcConnectionStatus.FAILED ->
                                current.connectionNotice
                                    ?: "Call couldn't connect on this network. Check your connection or try Wi-Fi."
                            else -> current.connectionNotice
                        }
                        current.copy(connectionStatus = status, connectionNotice = nextNotice)
                    }
                    if (status == WebRtcConnectionStatus.CONNECTED) {
                        configureAudioRoutingForCall()
                        applyAudioFlags(muted = _uiState.value.isMuted, speakerOn = _uiState.value.isSpeakerOn)
                    } else if (status == WebRtcConnectionStatus.FAILED) {
                        notifyQuotaExhaustedIfNeeded()
                    }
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
                }
            }
            launch {
                manager.hasLocalVideo.collect { hasLocal ->
                    _uiState.update { it.copy(hasLocalVideo = hasLocal) }
                }
            }
            launch {
                manager.hasLocalVideoFrames.collect { hasFrames ->
                    _uiState.update { it.copy(hasLocalVideoFrames = hasFrames) }
                }
            }
            launch {
                manager.isFrontCamera.collect { isFront ->
                    _uiState.update { it.copy(isFrontCamera = isFront) }
                }
            }
            launch {
                manager.canSwitchCamera.collect { canSwitch ->
                    _uiState.update { it.copy(canSwitchCamera = canSwitch) }
                }
            }
            launch {
                manager.cameraError.collect { camErr ->
                    _uiState.update { it.copy(cameraError = camErr) }
                    if (!camErr.isNullOrBlank()) {
                        onFeedback(camErr)
                    }
                }
            }
            launch {
                manager.isNoiseCancellationEnabled.collect { enabled ->
                    _uiState.update { it.copy(isNoiseCancellationOn = enabled) }
                }
            }
            launch {
                manager.diagnostics.collect { diag ->
                    _uiState.update { it.copy(videoDiagnostics = diag) }
                }
            }
        }
    }

    /**
     * Gentle caller-only ICE recovery watchdog when a call remains stuck in CONNECTING (>10s),
     * RECONNECTING (>5s), or FAILED (>3s). Never disrupts an already CONNECTED call and never
     * triggers bilateral SDP glare.
     */
    private fun ensureIceWatchdogRunning() {
        if (iceWatchdogJob?.isActive == true) return
        iceWatchdogJob = scope.launch {
            var stuckSeconds = 0
            var connectingRestartCycles = 0
            var statsTickCounter = 0
            while (isActive) {
                delay(1000L)
                val session = activeSession ?: break
                if (session.statusEnum != CallStatus.ACTIVE) break
                val state = _uiState.value
                if (!state.webRtcStarted) continue
                val manager = _webRtcManager.value ?: continue

                // Recover stalled camera capture on active video calls (respects internal cooldown & camera switch lock)
                if (state.isVideoCall && state.isCameraEnabled && state.hasCameraPermission) {
                    manager.recoverCameraIfStalled()
                }

                // Poll WebRTC getStats() every 3 seconds for video/audio/ICE diagnostics & freeze detection
                statsTickCounter++
                if (statsTickCounter >= 3) {
                    statsTickCounter = 0
                    manager.pollWebRtcDiagnostics()
                }

                when (state.connectionStatus) {
                    WebRtcConnectionStatus.CONNECTED -> {
                        stuckSeconds = 0
                        connectingRestartCycles = 0
                    }
                    WebRtcConnectionStatus.RECONNECTING -> {
                        stuckSeconds++
                        val isCallerSide = session.callerUid == currentUserId
                        val threshold = if (isCallerSide) 5 else 8
                        if (stuckSeconds >= threshold) {
                            stuckSeconds = 0
                            refreshIceServersBeforeRestart(manager)
                            configureAudioRoutingForCall()
                            manager.triggerIceRestartIfStuck(allowCalleeFallback = !isCallerSide)
                        }
                    }
                    WebRtcConnectionStatus.CONNECTING,
                    WebRtcConnectionStatus.IDLE -> {
                        stuckSeconds++
                        val isCallerSide = session.callerUid == currentUserId
                        // Stagger callee fallback (16s) vs caller (10s) to avoid bilateral ICE restart glare
                        val threshold = if (isCallerSide) 10 else 16
                        if (stuckSeconds >= threshold) {
                            stuckSeconds = 0
                            connectingRestartCycles++
                            refreshIceServersBeforeRestart(manager)
                            if (_uiState.value.turnRelayStatus == TurnRelayStatus.QUOTA_EXHAUSTED) {
                                _uiState.update {
                                    it.copy(
                                        connectionNotice = it.connectionNotice
                                            ?: TurnixIceCredentialProvider.DEFAULT_QUOTA_EXHAUSTED_NOTICE
                                    )
                                }
                                notifyQuotaExhaustedIfNeeded()
                            } else if (_uiState.value.turnRelayStatus == TurnRelayStatus.TEMPORARILY_UNAVAILABLE) {
                                _uiState.update {
                                    it.copy(
                                        connectionNotice = it.connectionNotice
                                            ?: "Relay server temporarily busy — retrying direct and relay paths…"
                                    )
                                }
                            }
                            configureAudioRoutingForCall()
                            manager.triggerIceRestartIfStuck(allowCalleeFallback = !isCallerSide)
                        }
                    }
                    WebRtcConnectionStatus.FAILED -> {
                        stuckSeconds++
                        val isCallerSide = session.callerUid == currentUserId
                        val threshold = if (isCallerSide) 3 else 5
                        if (stuckSeconds >= threshold) {
                            stuckSeconds = 0
                            refreshIceServersBeforeRestart(manager)
                            manager.triggerIceRestartIfStuck(allowCalleeFallback = !isCallerSide)
                        }
                    }
                }
            }
        }
    }

    private suspend fun refreshIceServersBeforeRestart(manager: WebRtcCallManager) {
        val refreshed = withTimeoutOrNull(3_000L) {
            runCatching { turnixIceProvider.getIceConfig() }.getOrNull()
        } ?: return
        _uiState.update {
            it.copy(
                turnRelayStatus = refreshed.turnRelayStatus,
                connectionNotice = if (refreshed.turnRelayStatus == TurnRelayStatus.QUOTA_EXHAUSTED) {
                    refreshed.userNotice ?: TurnixIceCredentialProvider.DEFAULT_QUOTA_EXHAUSTED_NOTICE
                } else {
                    it.connectionNotice
                }
            )
        }
        if (refreshed.turnRelayStatus == TurnRelayStatus.TURNIX_READY) {
            manager.updateIceServers(refreshed.toWebRtcIceServers())
        }
    }

    private fun ensureNetworkHandoverObserverRegistered() {
        if (activeNetworkCallback != null) return
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        var hasObservedInitialNetwork = false
        var pendingRecoveryOnNextNetwork = false
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val handle = network.networkHandle
                val previous = lastKnownNetworkHandle
                lastKnownNetworkHandle = handle
                if (!hasObservedInitialNetwork) {
                    hasObservedInitialNetwork = true
                    return
                }
                if (pendingRecoveryOnNextNetwork || (previous != null && previous != handle)) {
                    pendingRecoveryOnNextNetwork = false
                    scheduleNetworkHandoverRecovery()
                }
            }

            override fun onLost(network: Network) {
                if (hasObservedInitialNetwork && lastKnownNetworkHandle == network.networkHandle) {
                    pendingRecoveryOnNextNetwork = true
                }
            }
        }
        val registered = runCatching {
            cm.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
        if (registered) {
            activeNetworkCallback = callback
        }
    }

    private fun unregisterNetworkHandoverObserver() {
        val callback = activeNetworkCallback ?: return
        activeNetworkCallback = null
        lastKnownNetworkHandle = null
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    private fun scheduleNetworkHandoverRecovery() {
        networkRecoveryJob?.cancel()
        networkRecoveryJob = scope.launch {
            delay(1_200L)
            val session = activeSession ?: return@launch
            if (session.statusEnum != CallStatus.ACTIVE) return@launch
            val state = _uiState.value
            if (!state.webRtcStarted) return@launch
            val manager = _webRtcManager.value ?: return@launch

            val refreshedIce = withTimeoutOrNull(3_500L) {
                runCatching { turnixIceProvider.getIceConfig() }.getOrNull()
            }
            if (refreshedIce != null) {
                _uiState.update {
                    it.copy(
                        turnRelayStatus = refreshedIce.turnRelayStatus,
                        connectionNotice = if (refreshedIce.turnRelayStatus == TurnRelayStatus.QUOTA_EXHAUSTED) {
                            refreshedIce.userNotice ?: TurnixIceCredentialProvider.DEFAULT_QUOTA_EXHAUSTED_NOTICE
                        } else {
                            it.connectionNotice
                        }
                    )
                }
            }
            configureAudioRoutingForCall()
            manager.onNetworkChanged(refreshedIce?.toWebRtcIceServers().orEmpty())
        }
    }

    private fun notifyQuotaExhaustedIfNeeded() {
        val sessionId = activeSession?.id ?: return
        val state = _uiState.value
        if (state.turnRelayStatus != TurnRelayStatus.QUOTA_EXHAUSTED) return
        if (quotaFeedbackNotifiedForCallId == sessionId) return
        quotaFeedbackNotifiedForCallId = sessionId
        onFeedback(state.connectionNotice ?: TurnixIceCredentialProvider.DEFAULT_QUOTA_EXHAUSTED_NOTICE)
    }

    private fun startSignalCollection(callId: String, manager: WebRtcCallManager) {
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
        userManuallyOverrodeSpeaker = true
        val next = !_uiState.value.isSpeakerOn
        _uiState.update { it.copy(isSpeakerOn = next) }
        applyAudioFlags(muted = _uiState.value.isMuted, speakerOn = next)
    }

    fun toggleCamera() {
        if (!_uiState.value.isVideoCall) return
        val next = !_uiState.value.isCameraEnabled
        val hasCamera = hasPermission(Manifest.permission.CAMERA)
        if (next && !hasCamera) {
            _uiState.update { it.copy(isCameraEnabled = false, hasCameraPermission = false) }
            onFeedback("Allow camera permission to turn video on.")
            return
        }
        _uiState.update { it.copy(isCameraEnabled = next, hasCameraPermission = hasCamera) }
        val manager = _webRtcManager.value ?: return
        manager.setVideoEnabled(next)
        if (next && hasCamera) {
            if (_uiState.value.webRtcStarted) {
                manager.attachLocalCameraIfReady(true)
            } else {
                manager.startLocalCameraPreviewIfNeeded(true)
            }
        }
    }

    fun onAppForegrounded() {
        val state = _uiState.value
        if (state.isVideoCall && state.isCameraEnabled && hasPermission(Manifest.permission.CAMERA)) {
            _webRtcManager.value?.onAppForegrounded()
        }
    }

    fun switchCamera() {
        val state = _uiState.value
        if (!state.isVideoCall) return
        if (!state.isCameraEnabled || !state.hasCameraPermission) {
            onFeedback("Turn on your camera to switch front and rear view.")
            return
        }
        _webRtcManager.value?.switchCamera { ok, message ->
            if (!ok && !message.isNullOrBlank()) {
                onFeedback(message)
            }
        }
    }

    fun toggleNoiseCancellation() {
        val next = !_uiState.value.isNoiseCancellationOn
        _uiState.update { it.copy(isNoiseCancellationOn = next) }
        _webRtcManager.value?.setNoiseCancellationEnabled(next)
        onFeedback(if (next) "Background noise cancellation enabled" else "Background noise cancellation off")
    }

    fun toggleCallRecording() {
        val session = activeSession ?: return
        if (session.statusEnum != CallStatus.ACTIVE) {
            onFeedback("Call recording starts once the call connects")
            return
        }
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            onFeedback("Microphone permission required for call recording")
            return
        }
        if (callRecorder.isRecording) {
            stopRecordingInternal(notifyUser = true)
        } else {
            val peerName = if (session.calleeUid == currentUserId) session.callerName else session.calleeName
            if (callRecorder.start(peerName)) {
                _uiState.update { it.copy(isRecording = true, recordingElapsedSeconds = 0) }
                recordingTimerJob?.cancel()
                recordingTimerJob = scope.launch {
                    while (isActive && callRecorder.isRecording) {
                        delay(1000L)
                        _uiState.update { it.copy(recordingElapsedSeconds = it.recordingElapsedSeconds + 1) }
                    }
                }
                onFeedback("Call recording started")
            } else {
                onFeedback("Couldn't start call recording")
            }
        }
    }

    private fun stopRecordingInternal(notifyUser: Boolean) {
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        val wasRecording = callRecorder.isRecording || _uiState.value.isRecording
        _uiState.update { it.copy(isRecording = false, recordingElapsedSeconds = 0) }
        if (!wasRecording) return
        callRecorder.stopAndSave { savedPath ->
            if (notifyUser) {
                if (!savedPath.isNullOrBlank()) {
                    onFeedback("Call recording saved to $savedPath")
                } else {
                    onFeedback("Call recording stopped")
                }
            } else if (!savedPath.isNullOrBlank()) {
                onFeedback("Call recording saved to $savedPath")
            }
        }
    }

    fun tearDownImmediately() {
        activeSession = null
        tearDownResourcesOnly()
        _uiState.value = LiveCallUiState(videoResolution = getPreferredVideoResolution())
    }

    private fun tearDownResourcesOnly() {
        stopRecordingInternal(notifyUser = false)
        stopRinging()
        OngoingCallService.stop(appContext)
        signalCollectorJob?.cancel()
        signalCollectorJob = null
        managerObserversJob?.cancel()
        managerObserversJob = null
        elapsedTimerJob?.cancel()
        elapsedTimerJob = null
        ringingTimeoutJob?.cancel()
        ringingTimeoutJob = null
        iceWatchdogJob?.cancel()
        iceWatchdogJob = null
        icePrefetchDeferred?.cancel()
        icePrefetchDeferred = null
        turnRetryJob?.cancel()
        turnRetryJob = null
        webRtcStartJob?.cancel()
        webRtcStartJob = null
        networkRecoveryJob?.cancel()
        networkRecoveryJob = null
        unregisterNetworkHandoverObserver()
        webRtcStarting = false
        quotaFeedbackNotifiedForCallId = null
        processedSignalIds.clear()

        val manager = _webRtcManager.value
        _webRtcManager.value = null
        manager?.release()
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

    private fun ensureRingingTimeoutRunning(session: CallSession) {
        if (ringingTimeoutJob?.isActive == true) return
        ringingTimeoutJob = scope.launch {
            delay(45_000L)
            val current = activeSession ?: return@launch
            if (current.id == session.id && current.statusEnum == CallStatus.RINGING) {
                onRingingTimeout(current)
            }
        }
    }

    private fun ensureRinging(callId: String, isIncoming: Boolean) {
        val key = "${callId}_${isIncoming}"
        if (ringingCallKey == key) return
        stopRinging()
        ringingCallKey = key

        val notifPrefs = NotificationSettingsStore.load(appContext)
        val commPrefs = CallSettingsStore.loadCommunicationPreferences(appContext)
        if (isIncoming && (!notifPrefs.incomingCallAlerts || !commPrefs.allowIncomingCalls)) return

        val shouldPlayAudio = !isIncoming || notifPrefs.soundEnabled
        if (shouldPlayAudio) {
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
        }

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
            registerAudioDeviceCallbackIfNeeded(audioManager)
            reconcileAutoAudioRoute(audioManager)
            applyAudioFlags(muted = _uiState.value.isMuted, speakerOn = _uiState.value.isSpeakerOn)
        }.onFailure { err ->
            Log.w(TAG, "AudioManager setup failed", err)
        }
    }

    private fun registerAudioDeviceCallbackIfNeeded(audioManager: AudioManager) {
        if (audioDeviceCallback != null) return
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (addedDevices.any { CallAudioRoutingPolicy.isExternalAudioDeviceType(it.type) }) {
                    reconcileAutoAudioRoute(audioManager)
                    applyAudioFlags(muted = _uiState.value.isMuted, speakerOn = _uiState.value.isSpeakerOn)
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (removedDevices.any { CallAudioRoutingPolicy.isExternalAudioDeviceType(it.type) }) {
                    reconcileAutoAudioRoute(audioManager)
                    applyAudioFlags(muted = _uiState.value.isMuted, speakerOn = _uiState.value.isSpeakerOn)
                }
            }
        }
        runCatching {
            audioManager.registerAudioDeviceCallback(callback, null)
            audioDeviceCallback = callback
        }
    }

    private fun reconcileAutoAudioRoute(audioManager: AudioManager) {
        if (userManuallyOverrodeSpeaker) return
        val commPrefs = CallSettingsStore.loadCommunicationPreferences(appContext)
        val connectedTypes = CallAudioRoutingPolicy.queryConnectedOutputDeviceTypes(audioManager)
        val desiredSpeaker = CallAudioRoutingPolicy.resolveInitialSpeakerOn(
            isVideoCall = _uiState.value.isVideoCall,
            startAudioOnSpeaker = commPrefs.startAudioOnSpeaker,
            availableDeviceTypes = connectedTypes
        )
        if (_uiState.value.isSpeakerOn != desiredSpeaker) {
            _uiState.update { it.copy(isSpeakerOn = desiredSpeaker) }
        }
    }

    private fun applyAudioFlags(muted: Boolean, speakerOn: Boolean) {
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            audioManager.isMicrophoneMute = muted
            val connectedTypes = CallAudioRoutingPolicy.queryConnectedOutputDeviceTypes(audioManager)
            val targetRoute = CallAudioRoutingPolicy.resolveTargetRoute(
                speakerOn = speakerOn,
                userManuallyOverrodeSpeaker = userManuallyOverrodeSpeaker,
                availableDeviceTypes = connectedTypes
            )
            // Keep UI speaker indicator synced when an external headset takes precedence automatically
            val effectiveSpeakerUi = targetRoute == CallAudioRoute.SPEAKER
            if (_uiState.value.isSpeakerOn != effectiveSpeakerUi) {
                _uiState.update { it.copy(isSpeakerOn = effectiveSpeakerUi) }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val targetDevice = when (targetRoute) {
                    CallAudioRoute.SPEAKER -> {
                        devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    }
                    CallAudioRoute.EXTERNAL_HEADSET -> {
                        val preferredType = CallAudioRoutingPolicy.preferredExternalDeviceType(
                            devices.map { it.type }
                        )
                        devices.firstOrNull { it.type == preferredType }
                            ?: devices.firstOrNull { CallAudioRoutingPolicy.isExternalAudioDeviceType(it.type) }
                    }
                    CallAudioRoute.EARPIECE -> {
                        devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    }
                }
                if (targetDevice != null) {
                    audioManager.setCommunicationDevice(targetDevice)
                } else if (targetRoute != CallAudioRoute.SPEAKER) {
                    audioManager.clearCommunicationDevice()
                }
            } else {
                when (targetRoute) {
                    CallAudioRoute.EXTERNAL_HEADSET -> {
                        @Suppress("DEPRECATION")
                        audioManager.isSpeakerphoneOn = false
                        val hasBtSco = AudioDeviceInfo.TYPE_BLUETOOTH_SCO in connectedTypes
                        if (hasBtSco && !audioManager.isBluetoothScoOn) {
                            @Suppress("DEPRECATION")
                            audioManager.startBluetoothSco()
                            @Suppress("DEPRECATION")
                            audioManager.isBluetoothScoOn = true
                            bluetoothScoStartedByCall = true
                        }
                    }
                    CallAudioRoute.SPEAKER -> {
                        if (bluetoothScoStartedByCall || audioManager.isBluetoothScoOn) {
                            @Suppress("DEPRECATION")
                            audioManager.isBluetoothScoOn = false
                            @Suppress("DEPRECATION")
                            audioManager.stopBluetoothSco()
                            bluetoothScoStartedByCall = false
                        }
                        @Suppress("DEPRECATION")
                        audioManager.isSpeakerphoneOn = true
                    }
                    CallAudioRoute.EARPIECE -> {
                        if (bluetoothScoStartedByCall || audioManager.isBluetoothScoOn) {
                            @Suppress("DEPRECATION")
                            audioManager.isBluetoothScoOn = false
                            @Suppress("DEPRECATION")
                            audioManager.stopBluetoothSco()
                            bluetoothScoStartedByCall = false
                        }
                        @Suppress("DEPRECATION")
                        audioManager.isSpeakerphoneOn = false
                    }
                }
            }
        }
    }

    private fun restoreAudioRouting() {
        userManuallyOverrodeSpeaker = false
        if (!audioRoutingConfigured) return
        audioRoutingConfigured = false
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            audioDeviceCallback?.let { cb ->
                audioManager.unregisterAudioDeviceCallback(cb)
                audioDeviceCallback = null
            }
            if (bluetoothScoStartedByCall) {
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
                bluetoothScoStartedByCall = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            }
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

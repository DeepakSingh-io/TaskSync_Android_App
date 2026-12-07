package com.example.friends

import android.content.Context
import android.util.Log
import com.example.data.TaskSyncRepository
import com.example.notifications.SocialNotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-scoped Call Runtime Singleton.
 *
 * Decouples live audio/video WebRTC calls and Firestore call signaling from [MainActivity] /
 * [FriendsViewModel] lifecycles so that:
 * 1. Closing or swiping away the app NEVER disconnects an active call.
 * 2. Putting the app in the background while dialing/connecting keeps signaling, ICE, and audio
 *    routing fully active via [OngoingCallService].
 * 3. Re-opening the app seamlessly re-attaches the UI to the live call without dropping packets.
 */
object AppCallRuntime {
    private const val TAG = "AppCallRuntime"

    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var boundUserId: String? = null
    private var appContextRef: Context? = null
    private var repository: FriendRepository? = null
    private var controller: LiveCallController? = null
    private var callsCollectorJob: Job? = null
    private var liveSyncJob: Job? = null

    private val dismissedCallIds = MutableStateFlow<Set<String>>(emptySet())
    private val _calls = MutableStateFlow<List<CallSession>>(emptyList())
    val calls: StateFlow<List<CallSession>> = _calls.asStateFlow()

    private val _activeOrIncomingCall = MutableStateFlow<CallSession?>(null)
    val activeOrIncomingCall: StateFlow<CallSession?> = _activeOrIncomingCall.asStateFlow()

    private val _liveCallState = MutableStateFlow(LiveCallUiState())
    val liveCallState: StateFlow<LiveCallUiState> = _liveCallState.asStateFlow()

    private val _activeWebRtcManager = MutableStateFlow<WebRtcCallManager?>(null)
    val activeWebRtcManager: StateFlow<WebRtcCallManager?> = _activeWebRtcManager.asStateFlow()

    private var uiStateMirrorJob: Job? = null
    private var webRtcMirrorJob: Job? = null

    @Volatile
    private var preferredResolutionProvider: () -> CallVideoResolution = { CallVideoResolution.AUTO }
    @Volatile
    private var onRecordingSavedCallback: ((CallRecordingItem) -> Unit)? = null
    @Volatile
    private var onFeedbackCallback: ((String) -> Unit)? = null

    @Synchronized
    fun ensureBound(
        context: Context,
        userId: String,
        getPreferredVideoResolution: () -> CallVideoResolution,
        onRecordingSaved: (CallRecordingItem) -> Unit,
        onFeedback: (String) -> Unit
    ) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        preferredResolutionProvider = getPreferredVideoResolution
        onRecordingSavedCallback = onRecordingSaved
        onFeedbackCallback = onFeedback

        if (boundUserId == userId && controller != null) {
            return
        }

        // Switching user account — tear down previous account's call engine cleanly
        releaseForSignOut()

        boundUserId = userId
        val db = TaskSyncRepository.createConfiguredFirestore(appCtx)
        val repo = FriendRepository(db)
        repository = repo

        val ctrl = LiveCallController(
            appContext = appCtx,
            scope = processScope,
            currentUserId = userId,
            getPreferredVideoResolution = { preferredResolutionProvider() },
            observeSignals = { callId ->
                repo.observeCallSignals(callId, userId).catch { emit(emptyList()) }
            },
            sendOffer = { callId, peerUid, sdp ->
                processScope.launch {
                    repo.sendCallSignal(callId, peerUid, signalType = "OFFER", sdp = sdp)
                }
            },
            sendAnswer = { callId, peerUid, sdp ->
                processScope.launch {
                    repo.sendCallSignal(callId, peerUid, signalType = "ANSWER", sdp = sdp)
                }
            },
            sendIceCandidate = { callId, peerUid, candidate, sdpMid, sdpMLineIndex ->
                processScope.launch {
                    repo.sendCallSignal(
                        callId = callId,
                        recipientUid = peerUid,
                        signalType = "ICE",
                        iceCandidate = candidate,
                        iceSdpMid = sdpMid,
                        iceSdpMLineIndex = sdpMLineIndex
                    )
                }
            },
            observeVideoFrames = { callId ->
                repo.observeCallVideoFrames(callId, userId).catch { emit(emptyList()) }
            },
            publishVideoFrame = { callId, peerUid, frameB64, resolution, cameraEnabled, seq ->
                repo.publishCallVideoFrame(
                    callId = callId,
                    peerUid = peerUid,
                    frameBase64 = frameB64,
                    resolution = resolution,
                    cameraEnabled = cameraEnabled,
                    seq = seq
                )
            },
            clearVideoFrame = { callId ->
                repo.clearCallVideoFrame(callId)
            },
            onRecordingSaved = { item -> onRecordingSavedCallback?.invoke(item) },
            onFeedback = { msg -> onFeedbackCallback?.invoke(msg) }
        )
        controller = ctrl

        uiStateMirrorJob?.cancel()
        uiStateMirrorJob = processScope.launch {
            ctrl.uiState.collect { _liveCallState.value = it }
        }
        webRtcMirrorJob?.cancel()
        webRtcMirrorJob = processScope.launch {
            ctrl.webRtcManager.collect { _activeWebRtcManager.value = it }
        }

        callsCollectorJob?.cancel()
        callsCollectorJob = processScope.launch {
            repo.observeCalls(userId)
                .catch { err ->
                    Log.w(TAG, "Error observing calls in process runtime", err)
                    emit(emptyList())
                }
                .collect { list ->
                    _calls.value = list
                }
        }

        liveSyncJob?.cancel()
        liveSyncJob = processScope.launch {
            combine(_calls, dismissedCallIds) { list, dismissed ->
                val cutoffMillis = System.currentTimeMillis() - 10L * 60L * 1000L
                list.firstOrNull { session ->
                    session.isLive &&
                        session.id !in dismissed &&
                        (session.statusEnum == CallStatus.ACTIVE ||
                            session.createdAt == null ||
                            session.createdAtMillis >= cutoffMillis)
                }
            }.collect { liveCall ->
                _activeOrIncomingCall.value = liveCall
                ctrl.syncCallSession(liveCall)
            }
        }

        OngoingCallService.onEndCallRequested = { requestedCallId ->
            val targetId = requestedCallId?.takeIf { it.isNotBlank() }
                ?: _activeOrIncomingCall.value?.id
            if (!targetId.isNullOrBlank()) {
                endCall(targetId)
            } else {
                controller?.tearDownImmediately()
            }
        }
        OngoingCallService.onToggleMuteRequested = {
            controller?.toggleMute()
        }
    }

    fun detachUiCallbacks() {
        onRecordingSavedCallback = null
        onFeedbackCallback = null
    }

    fun hasActiveCall(): Boolean = _activeOrIncomingCall.value != null

    fun acceptCall(callId: String) {
        val ctx = appContextRef
        if (ctx != null) {
            SocialNotificationHelper.cancelCallNotification(ctx, callId)
        }
        val answeredAt = System.currentTimeMillis()
        controller?.expand()
        // Pre-promote foreground service immediately while user tapped Accept in foreground!
        val session = _calls.value.firstOrNull { it.id == callId }
        if (session != null) {
            controller?.prepareForImmediateAccept(session)
        }
        processScope.launch {
            repository?.updateCallStatus(
                callId = callId,
                newStatus = CallStatus.ACTIVE,
                answeredAtMillis = answeredAt
            )?.onFailure { err ->
                onFeedbackCallback?.invoke(err.localizedMessage ?: "Couldn't accept call")
            }
        }
    }

    fun declineCall(callId: String) {
        val endedAt = System.currentTimeMillis()
        dismissedCallIds.update { it + callId }
        appContextRef?.let { SocialNotificationHelper.cancelCallNotification(it, callId) }
        controller?.tearDownImmediately()
        processScope.launch {
            withContext(NonCancellable) {
                repository?.updateCallStatus(
                    callId = callId,
                    newStatus = CallStatus.DECLINED,
                    endedAtMillis = endedAt
                )
            }
        }
    }

    fun endCall(callId: String) {
        val endedAt = System.currentTimeMillis()
        val liveState = _liveCallState.value
        val session = _calls.value.firstOrNull { it.id == callId }
        val wasConnected = session?.wasAnswered == true ||
            session?.statusEnum == CallStatus.ACTIVE ||
            (liveState.callId == callId && liveState.elapsedSeconds > 0)
        val computedTalkSec = if (wasConnected) {
            val fromController = if (liveState.callId == callId) liveState.elapsedSeconds else 0
            val fromTimestamps = if (session != null && session.answeredAtMillis > 0L) {
                ((endedAt - session.answeredAtMillis) / 1000L).toInt().coerceAtLeast(0)
            } else {
                0
            }
            maxOf(fromController, fromTimestamps).coerceAtLeast(0)
        } else {
            0
        }
        dismissedCallIds.update { it + callId }
        appContextRef?.let { SocialNotificationHelper.cancelCallNotification(it, callId) }
        controller?.tearDownImmediately()
        processScope.launch {
            withContext(NonCancellable) {
                repository?.updateCallStatus(
                    callId = callId,
                    newStatus = CallStatus.ENDED,
                    endedAtMillis = endedAt,
                    talkDurationSec = computedTalkSec
                )
            }
        }
    }

    fun onPermissionsUpdated() = controller?.onPermissionsUpdated()
    fun minimize() = controller?.minimize()
    fun expand() = controller?.expand()
    fun toggleMute() = controller?.toggleMute()
    fun toggleSpeaker() = controller?.toggleSpeaker()
    fun toggleCamera() = controller?.toggleCamera()
    fun switchCamera() = controller?.switchCamera()
    fun toggleNoiseCancellation() = controller?.toggleNoiseCancellation()
    fun toggleRecording() = controller?.toggleRecording()
    fun updateVideoResolution(res: CallVideoResolution) = controller?.updateVideoResolution(res)

    @Synchronized
    fun releaseForSignOut() {
        OngoingCallService.onEndCallRequested = null
        OngoingCallService.onToggleMuteRequested = null
        callsCollectorJob?.cancel()
        callsCollectorJob = null
        liveSyncJob?.cancel()
        liveSyncJob = null
        uiStateMirrorJob?.cancel()
        uiStateMirrorJob = null
        webRtcMirrorJob?.cancel()
        webRtcMirrorJob = null
        controller?.tearDownImmediately()
        controller = null
        repository = null
        boundUserId = null
        dismissedCallIds.value = emptySet()
        _calls.value = emptyList()
        _activeOrIncomingCall.value = null
        _liveCallState.value = LiveCallUiState()
        _activeWebRtcManager.value = null
    }
}

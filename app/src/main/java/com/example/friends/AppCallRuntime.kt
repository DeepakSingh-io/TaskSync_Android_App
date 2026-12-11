package com.example.friends

import android.content.Context
import android.util.Log
import com.example.data.TaskSyncRepository
import com.example.notifications.IncomingCallRingingService
import com.example.notifications.NotificationSettingsStore
import com.example.notifications.PushRoutingStateStore
import com.example.notifications.SocialNotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.retryWhen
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
 * 4. Coordinates cleanly with [IncomingCallRingingService] and [PushRoutingStateStore] so
 *    duplicate notifications, missed calls, timeouts, and blocked callers are handled consistently.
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
    private val previouslyRingingIncomingIds = LinkedHashMap<String, CallSession>()

    @Volatile
    private var preferredResolutionProvider: () -> CallVideoResolution = { CallVideoResolution.MEDIUM }
    @Volatile
    private var onFeedbackCallback: ((String) -> Unit)? = null

    @Synchronized
    fun ensureBound(
        context: Context,
        userId: String,
        getPreferredVideoResolution: () -> CallVideoResolution,
        onFeedback: (String) -> Unit
    ) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        preferredResolutionProvider = getPreferredVideoResolution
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
                repo.observeCallSignals(callId, userId)
                    .retryWhen { err, attempt ->
                        val backoffMs = ((attempt.coerceAtMost(4) + 1) * 1_500L)
                        Log.w(TAG, "Call signal stream interrupted for $callId (attempt ${attempt + 1}); retrying in ${backoffMs}ms", err)
                        delay(backoffMs)
                        true
                    }
                    .catch { err ->
                        Log.e(TAG, "Call signal stream failed permanently for $callId", err)
                        emit(emptyList())
                    }
            },
            sendOffer = { callId, peerUid, sdp ->
                processScope.launch {
                    sendSignalWithRetry(
                        repo = repo,
                        callId = callId,
                        peerUid = peerUid,
                        signalType = "OFFER",
                        sdp = sdp
                    )
                }
            },
            sendAnswer = { callId, peerUid, sdp ->
                processScope.launch {
                    sendSignalWithRetry(
                        repo = repo,
                        callId = callId,
                        peerUid = peerUid,
                        signalType = "ANSWER",
                        sdp = sdp
                    )
                }
            },
            sendIceCandidate = { callId, peerUid, candidate, sdpMid, sdpMLineIndex ->
                processScope.launch {
                    sendSignalWithRetry(
                        repo = repo,
                        callId = callId,
                        peerUid = peerUid,
                        signalType = "ICE",
                        iceCandidate = candidate,
                        iceSdpMid = sdpMid,
                        iceSdpMLineIndex = sdpMLineIndex
                    )
                }
            },
            onRingingTimeout = { timedOutSession ->
                handleRingingTimeout(timedOutSession, userId)
            },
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
                    handleMissedCallTransitions(appCtx, userId, list)
                    _calls.value = list
                }
        }

        liveSyncJob?.cancel()
        liveSyncJob = processScope.launch {
            combine(_calls, dismissedCallIds) { list, dismissed ->
                val nowMs = System.currentTimeMillis()
                val ringingCutoffMillis = nowMs - 90L * 1000L
                val activeZombieCutoffMillis = nowMs - 4L * 60L * 60L * 1000L
                val notifPrefs = NotificationSettingsStore.load(appCtx)
                val commPrefs = CallSettingsStore.loadCommunicationPreferences(appCtx)
                list.firstOrNull { session ->
                    val isIncoming = session.calleeUid == userId
                    val isBlocked = isIncoming && PushRoutingStateStore.isUserBlocked(appCtx, userId, session.callerUid)
                    val incomingAllowed = !isIncoming || (notifPrefs.incomingCallAlerts && commPrefs.allowIncomingCalls)
                    val isFreshCall = when (session.statusEnum) {
                        CallStatus.RINGING -> session.createdAt == null || session.createdAtMillis >= ringingCutoffMillis
                        CallStatus.ACTIVE -> {
                            val refMs = session.updatedAt?.toDate()?.time
                                ?: session.answeredAtMillis.takeIf { it > 0L }
                                ?: session.createdAtMillis
                            refMs >= activeZombieCutoffMillis || _liveCallState.value.callId == session.id
                        }
                        else -> false
                    }
                    session.isLive &&
                        session.id !in dismissed &&
                        !isBlocked &&
                        incomingAllowed &&
                        !PushRoutingStateStore.isCallTerminated(appCtx, session.id) &&
                        isFreshCall
                }
            }.collect { liveCall ->
                if (liveCall != null) {
                    // UI/runtime is taking ownership of ringing/active state — stop any duplicate background ring service
                    IncomingCallRingingService.stopRinging(appCtx)
                }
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

    private fun handleMissedCallTransitions(context: Context, userId: String, currentList: List<CallSession>) {
        val byId = currentList.associateBy { it.id }
        val toRemove = mutableListOf<String>()
        previouslyRingingIncomingIds.forEach { (callId, prevSession) ->
            val latest = byId[callId]
            if (latest == null || (latest.statusEnum == CallStatus.ENDED && !latest.wasAnswered)) {
                toRemove.add(callId)
                IncomingCallRingingService.stopRinging(context, callId)
                SocialNotificationHelper.cancelCallNotification(context, callId)
                if (!PushRoutingStateStore.isUserBlocked(context, userId, prevSession.callerUid)) {
                    SocialNotificationHelper.showMissedCallNotification(
                        context = context,
                        callId = callId,
                        callerUid = prevSession.callerUid,
                        callerName = prevSession.callerName,
                        callType = prevSession.callTypeEnum
                    )
                }
            } else if (latest.statusEnum != CallStatus.RINGING) {
                toRemove.add(callId)
                IncomingCallRingingService.stopRinging(context, callId)
                SocialNotificationHelper.cancelCallNotification(context, callId)
            }
        }
        toRemove.forEach { previouslyRingingIncomingIds.remove(it) }

        currentList.forEach { session ->
            if (session.calleeUid == userId &&
                session.statusEnum == CallStatus.RINGING &&
                !PushRoutingStateStore.isUserBlocked(context, userId, session.callerUid)
            ) {
                previouslyRingingIncomingIds[session.id] = session
            }
        }
    }

    private fun handleRingingTimeout(session: CallSession, userId: String) {
        val ctx = appContextRef ?: return
        val isIncoming = session.calleeUid == userId
        if (isIncoming) {
            PushRoutingStateStore.markCallTerminated(ctx, session.id)
            dismissedCallIds.update { it + session.id }
            IncomingCallRingingService.stopRinging(ctx, session.id)
            SocialNotificationHelper.cancelCallNotification(ctx, session.id)
            SocialNotificationHelper.showMissedCallNotification(
                context = ctx,
                callId = session.id,
                callerUid = session.callerUid,
                callerName = session.callerName,
                callType = session.callTypeEnum
            )
            controller?.tearDownImmediately()
        } else {
            onFeedbackCallback?.invoke("No answer from ${session.calleeName}")
            endCall(session.id)
        }
    }

    fun detachUiCallbacks() {
        onFeedbackCallback = null
    }

    fun hasActiveCall(): Boolean = _activeOrIncomingCall.value != null

    fun acceptCall(callId: String) {
        val ctx = appContextRef
        if (ctx != null) {
            IncomingCallRingingService.stopRinging(ctx, callId)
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
        appContextRef?.let { ctx ->
            PushRoutingStateStore.markCallTerminated(ctx, callId)
            IncomingCallRingingService.stopRinging(ctx, callId)
            SocialNotificationHelper.cancelCallNotification(ctx, callId)
        }
        controller?.tearDownImmediately()
        val uidSnapshot = boundUserId
        processScope.launch {
            withContext(NonCancellable) {
                repository?.updateCallStatus(
                    callId = callId,
                    newStatus = CallStatus.DECLINED,
                    endedAtMillis = endedAt
                )
                if (!uidSnapshot.isNullOrBlank()) {
                    repository?.cleanupCallSignals(callId, uidSnapshot)
                }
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
        appContextRef?.let { ctx ->
            PushRoutingStateStore.markCallTerminated(ctx, callId)
            IncomingCallRingingService.stopRinging(ctx, callId)
            SocialNotificationHelper.cancelCallNotification(ctx, callId)
        }
        controller?.tearDownImmediately()
        val uidSnapshot = boundUserId
        processScope.launch {
            withContext(NonCancellable) {
                repository?.updateCallStatus(
                    callId = callId,
                    newStatus = CallStatus.ENDED,
                    endedAtMillis = endedAt,
                    talkDurationSec = computedTalkSec
                )
                if (!uidSnapshot.isNullOrBlank()) {
                    repository?.cleanupCallSignals(callId, uidSnapshot)
                }
            }
        }
    }

    private suspend fun sendSignalWithRetry(
        repo: FriendRepository,
        callId: String,
        peerUid: String,
        signalType: String,
        sdp: String? = null,
        iceCandidate: String? = null,
        iceSdpMid: String? = null,
        iceSdpMLineIndex: Int? = null
    ) {
        val maxAttempts = if (signalType == "OFFER" || signalType == "ANSWER") 3 else 2
        var attempt = 0
        while (attempt < maxAttempts) {
            attempt++
            val result = repo.sendCallSignal(
                callId = callId,
                recipientUid = peerUid,
                signalType = signalType,
                sdp = sdp,
                iceCandidate = iceCandidate,
                iceSdpMid = iceSdpMid,
                iceSdpMLineIndex = iceSdpMLineIndex
            )
            if (result.isSuccess) {
                if (signalType == "OFFER" || signalType == "ANSWER") {
                    Log.i(TAG, "Delivered $signalType signal for call=$callId (attempt=$attempt)")
                }
                return
            }
            Log.w(
                TAG,
                "Failed sending $signalType signal for call=$callId (attempt $attempt/$maxAttempts): ${result.exceptionOrNull()?.message}"
            )
            if (attempt < maxAttempts) {
                delay(400L * attempt)
            }
        }
    }

    fun onPermissionsUpdated() = controller?.onPermissionsUpdated()
    fun onAppForegrounded() = controller?.onAppForegrounded()
    fun onCameraPermissionDenied() = controller?.onCameraPermissionDenied()
    fun minimize() = controller?.minimize()
    fun expand() = controller?.expand()
    fun toggleMute() = controller?.toggleMute()
    fun toggleSpeaker() = controller?.toggleSpeaker()
    fun toggleCamera() = controller?.toggleCamera()
    fun switchCamera() = controller?.switchCamera()
    fun toggleNoiseCancellation() = controller?.toggleNoiseCancellation()
    fun toggleCallRecording() = controller?.toggleCallRecording()
    fun updateVideoResolution(res: CallVideoResolution) = controller?.updateVideoResolution(res)

    @Synchronized
    fun releaseForSignOut() {
        OngoingCallService.onEndCallRequested = null
        OngoingCallService.onToggleMuteRequested = null
        appContextRef?.let { IncomingCallRingingService.stopRinging(it) }
        callsCollectorJob?.cancel()
        callsCollectorJob = null
        liveSyncJob?.cancel()
        liveSyncJob = null
        uiStateMirrorJob?.cancel()
        uiStateMirrorJob = null
        webRtcMirrorJob?.cancel()
        webRtcMirrorJob = null
        previouslyRingingIncomingIds.clear()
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

package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.TaskPriority
import com.example.friends.AssignedTaskKind
import com.example.friends.BlockedUserRecord
import com.example.friends.CallAudioRecorder
import com.example.friends.CallRecordingItem
import com.example.friends.CallSession
import com.example.friends.CallSettingsStore
import com.example.friends.CallSignal
import com.example.friends.CallStatus
import com.example.friends.CallType
import com.example.friends.CallVideoFrame
import com.example.friends.CallVideoResolution
import com.example.friends.ChatCryptoManager
import com.example.friends.ChatMessageType
import com.example.friends.ChatThreadSummary
import com.example.friends.DecryptedChatMessage
import com.example.friends.FriendRecord
import com.example.friends.FriendRepository
import com.example.friends.FriendRequest
import com.example.friends.FriendStatus
import com.example.friends.LiveCallController
import com.example.friends.LiveCallUiState
import com.example.friends.MediaAttachmentHelper
import com.example.friends.OngoingCallService
import com.example.friends.PreparedMediaPayload
import com.example.friends.SharedTaskItem
import com.example.friends.StatusBgColor
import com.example.friends.StatusInteraction
import com.example.friends.StatusMediaType
import com.example.friends.UserDirectoryEntry
import com.example.friends.UserPresence
import com.example.friends.UserProfile
import com.example.friends.WebRtcCallManager
import com.example.notifications.SocialNotificationHelper
import com.example.sync.SyncAlarmScheduler
import com.example.ui.theme.AppThemeAccent
import com.example.ui.theme.ThemePreferenceStore
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

data class FriendsActionState(
    val profile: UserProfile? = null,
    val isLoadingProfile: Boolean = true,
    val isUpdatingProfile: Boolean = false,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val searchResult: UserDirectoryEntry? = null,
    val searchNotFound: Boolean = false,
    val isPostingStatus: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

data class EncryptedChatUiState(
    val friend: FriendRecord? = null,
    val chatId: String = "",
    val peerPublicKeyB64: String? = null,
    val hasCustomPassphrase: Boolean = false,
    val isLoadingKey: Boolean = false,
    val isSending: Boolean = false,
    val sendingProgressText: String? = null,
    val messages: List<DecryptedChatMessage> = emptyList(),
    val error: String? = null
)

class FriendsViewModel(
    private val appContext: Context,
    private val repository: FriendRepository,
    private val chatCrypto: ChatCryptoManager,
    private val currentUserId: String,
    private val displayNameHint: String?
) : ViewModel(), DefaultLifecycleObserver {

    private val _actionState = MutableStateFlow(FriendsActionState())
    val actionState: StateFlow<FriendsActionState> = _actionState.asStateFlow()

    private val _chatState = MutableStateFlow(EncryptedChatUiState())
    val chatState: StateFlow<EncryptedChatUiState> = _chatState.asStateFlow()

    private var chatCollectJob: Job? = null
    private var presenceHeartbeatJob: Job? = null
    @Volatile
    private var isAppInForeground: Boolean = true

    // Notification deduplication trackers
    private var initializedChatSummaries = false
    private val lastNotifiedSummaryTimestamp = mutableMapOf<String, Long>()
    private var lastNotifiedCallId: String? = null

    private val _accountExpiredDeleted = MutableStateFlow(false)
    val accountExpiredDeleted: StateFlow<Boolean> = _accountExpiredDeleted.asStateFlow()

    val friends: StateFlow<List<FriendRecord>> = repository.observeFriends(currentUserId)
        .catch { err -> handleStreamError(err, "friends"); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val blockedUsers: StateFlow<List<BlockedUserRecord>> = repository.observeBlockedUsers(currentUserId)
        .catch { err -> handleStreamError(err, "blockedUsers"); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val presences: StateFlow<Map<String, UserPresence>> = repository.observePresences(currentUserId)
        .catch { err -> handleStreamError(err, "presences"); emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    val chatSummaries: StateFlow<Map<String, ChatThreadSummary>> = repository.observeChatSummaries(currentUserId)
        .map { list -> list.associateBy { it.chatId.ifBlank { it.id } } }
        .catch { err -> handleStreamError(err, "chatSummaries"); emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    val chatReadMarkers: StateFlow<Map<String, Long>> = repository.observeChatReadMarkers(currentUserId)
        .catch { err -> handleStreamError(err, "chatReadMarkers"); emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    /**
     * Distinct friend UIDs that currently have unread messages addressed to this user.
     */
    val unreadFriendUids: StateFlow<Set<String>> = combine(
        friends,
        chatSummaries,
        chatReadMarkers,
        _chatState
    ) { friendList, summaries, readMarkers, activeChat ->
        val openFriendUid = activeChat.friend?.friendUid
        friendList.mapNotNull { friend ->
            if (friend.friendUid == openFriendUid) return@mapNotNull null
            val chatId = ChatCryptoManager.computeChatId(currentUserId, friend.friendUid)
            val summary = summaries[chatId] ?: return@mapNotNull null
            val lastRead = readMarkers[chatId] ?: 0L
            val isUnread = summary.lastMessageSenderUid.isNotBlank() &&
                summary.lastMessageSenderUid != currentUserId &&
                summary.lastMessageAtMillis > lastRead
            if (isUnread) friend.friendUid else null
        }.toSet()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptySet())

    val unreadSendersCount: StateFlow<Int> = unreadFriendUids
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    val incomingRequests: StateFlow<List<FriendRequest>> = repository.observeIncomingRequests(currentUserId)
        .catch { err -> handleStreamError(err, "incomingRequests"); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val outgoingRequests: StateFlow<List<FriendRequest>> = repository.observeOutgoingRequests(currentUserId)
        .catch { err -> handleStreamError(err, "outgoingRequests"); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val sharedItems: StateFlow<List<SharedTaskItem>> = repository.observeIncomingSharedItems(currentUserId)
        .catch { err -> handleStreamError(err, "sharedItems"); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val outgoingSharedItems: StateFlow<List<SharedTaskItem>> = repository.observeOutgoingSharedItems(currentUserId)
        .catch { err -> handleStreamError(err, "outgoingSharedItems"); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val statuses: StateFlow<List<FriendStatus>> = repository.observeStatuses(currentUserId)
        .catch { err -> handleStreamError(err, "statuses"); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val statusSeenPrefs = appContext.getSharedPreferences("status_seen_prefs", Context.MODE_PRIVATE)
    private val seenPrefsKey = "seen_ids_$currentUserId"

    private val _localSeenStatusIds = MutableStateFlow(
        statusSeenPrefs.getStringSet(seenPrefsKey, emptySet())?.toSet() ?: emptySet()
    )

    private val _optimisticLikedStatusIds = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    @OptIn(ExperimentalCoroutinesApi::class)
    val myStatusInteractions: StateFlow<Map<String, List<StatusInteraction>>> = statuses
        .map { list -> list.filter { it.authorUid == currentUserId && it.id.isNotBlank() }.map { it.id }.distinct() }
        .flatMapLatest { myIds ->
            if (myIds.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(
                    myIds.map { sid ->
                        repository.observeStatusInteractions(sid, currentUserId)
                            .catch { err -> handleStreamError(err, "statusInteractions/$sid"); emit(emptyList()) }
                            .map { interactions -> sid to interactions }
                    }
                ) { pairs -> pairs.toMap() }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val serverMyFriendInteractions: StateFlow<Map<String, StatusInteraction?>> = statuses
        .map { list -> list.filter { it.authorUid != currentUserId && it.id.isNotBlank() }.map { it.id }.distinct() }
        .flatMapLatest { friendIds ->
            if (friendIds.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(
                    friendIds.map { sid ->
                        repository.observeMyStatusInteraction(sid, currentUserId)
                            .catch { err -> handleStreamError(err, "myStatusInteraction/$sid"); emit(null) }
                            .map { interaction -> sid to interaction }
                    }
                ) { pairs -> pairs.toMap() }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    val seenStatusIds: StateFlow<Set<String>> = combine(
        _localSeenStatusIds,
        serverMyFriendInteractions
    ) { localSet, serverMap ->
        val serverSeen = serverMap.filterValues { it != null }.keys
        localSet + serverSeen
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), _localSeenStatusIds.value)

    val likedFriendStatusIds: StateFlow<Set<String>> = combine(
        serverMyFriendInteractions,
        _optimisticLikedStatusIds
    ) { serverMap, overrides ->
        val result = serverMap.filterValues { it?.liked == true }.keys.toMutableSet()
        overrides.forEach { (sid, liked) ->
            if (liked) result.add(sid) else result.remove(sid)
        }
        result.toSet()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptySet())

    // Optimistically tracks call IDs cut/declined by the user so the Call UI closes immediately
    private val dismissedCallIds = MutableStateFlow<Set<String>>(emptySet())

    private val _callRecordings = MutableStateFlow<List<CallRecordingItem>>(emptyList())
    val callRecordings: StateFlow<List<CallRecordingItem>> = _callRecordings.asStateFlow()

    val calls: StateFlow<List<CallSession>> = repository.observeCalls(currentUserId)
        .catch { err -> handleStreamError(err, "calls"); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val activeOrIncomingCall: StateFlow<CallSession?> = combine(calls, dismissedCallIds) { list, dismissed ->
        val cutoffMillis = System.currentTimeMillis() - 10L * 60L * 1000L
        list.firstOrNull { session ->
            session.isLive &&
                session.id !in dismissed &&
                (session.createdAt == null || session.createdAtMillis >= cutoffMillis)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _callVideoResolution = MutableStateFlow(CallSettingsStore.loadVideoResolution(appContext))
    val callVideoResolution: StateFlow<CallVideoResolution> = _callVideoResolution.asStateFlow()

    private val callController = LiveCallController(
        appContext = appContext,
        scope = viewModelScope,
        currentUserId = currentUserId,
        getPreferredVideoResolution = { _callVideoResolution.value },
        observeSignals = ::observeCallSignals,
        sendOffer = ::sendCallOffer,
        sendAnswer = ::sendCallAnswer,
        sendIceCandidate = ::sendCallIceCandidate,
        observeVideoFrames = ::observeCallVideoFrames,
        publishVideoFrame = { callId, peerUid, frameB64, resolution, cameraEnabled, seq ->
            repository.publishCallVideoFrame(
                callId = callId,
                peerUid = peerUid,
                frameBase64 = frameB64,
                resolution = resolution,
                cameraEnabled = cameraEnabled,
                seq = seq
            )
        },
        clearVideoFrame = { callId ->
            repository.clearCallVideoFrame(callId)
        },
        onRecordingSaved = { refreshCallRecordings() },
        onFeedback = { msg -> _actionState.update { it.copy(message = msg, error = null) } }
    )

    val liveCallState: StateFlow<LiveCallUiState> = callController.uiState
    val activeWebRtcManager: StateFlow<WebRtcCallManager?> = callController.webRtcManager

    init {
        SocialNotificationHelper.ensureChannels(appContext)
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        ensureProfile()
        startPresenceEngine()
        startNotificationObservers()
        refreshCallRecordings()

        // Drive persistent WebRTC call engine from active call state so calls survive
        // tab switches, minimization, and backgrounding.
        viewModelScope.launch {
            activeOrIncomingCall.collect { liveCall ->
                callController.syncCallSession(liveCall)
            }
        }

        // Wire notification "Cut Call" action directly into instant call teardown
        OngoingCallService.onEndCallRequested = { requestedCallId ->
            val targetId = requestedCallId?.takeIf { it.isNotBlank() }
                ?: activeOrIncomingCall.value?.id
            if (!targetId.isNullOrBlank()) {
                endCall(targetId)
            } else {
                callController.tearDownImmediately()
            }
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        isAppInForeground = true
        viewModelScope.launch { publishCurrentPresence(online = true) }
    }

    override fun onStop(owner: LifecycleOwner) {
        isAppInForeground = false
        viewModelScope.launch { publishCurrentPresence(online = false) }
    }

    suspend fun setPresenceOfflineBeforeSignOut() {
        withContext(NonCancellable) {
            isAppInForeground = false
            val profile = _actionState.value.profile
            val friendUids = friends.value.map { it.friendUid }
            runCatching {
                repository.publishPresence(
                    online = false,
                    showOnlineStatus = profile?.showOnlineStatus ?: true,
                    avatarBase64 = profile?.avatarBase64,
                    displayName = profile?.displayName,
                    friendUids = friendUids
                )
            }
        }
    }

    private fun startPresenceEngine() {
        // Republish whenever friend list changes so new friends can see our presence, avatar, and live display name
        viewModelScope.launch {
            friends.collect { latestFriends ->
                // Keep open chat's FriendRecord synced with latest Firestore record
                val activeUid = _chatState.value.friend?.friendUid
                if (activeUid != null) {
                    val fresh = latestFriends.firstOrNull { it.friendUid == activeUid }
                    if (fresh != null && fresh != _chatState.value.friend) {
                        _chatState.update { it.copy(friend = fresh) }
                    }
                }
                if (_actionState.value.profile != null) {
                    publishCurrentPresence(online = isAppInForeground)
                }
            }
        }
        // Heartbeat every 30 seconds while app is in foreground so online window stays fresh
        presenceHeartbeatJob?.cancel()
        presenceHeartbeatJob = viewModelScope.launch {
            while (isActive) {
                delay(30_000L)
                if (isAppInForeground && _actionState.value.profile != null) {
                    publishCurrentPresence(online = true)
                }
            }
        }
    }

    private suspend fun publishCurrentPresence(online: Boolean) {
        val profile = _actionState.value.profile ?: return
        val friendUids = friends.value.map { it.friendUid }
        repository.publishPresence(
            online = online,
            showOnlineStatus = profile.showOnlineStatus,
            avatarBase64 = profile.avatarBase64,
            displayName = profile.displayName,
            friendUids = friendUids
        )
    }

    private fun startNotificationObservers() {
        // Incoming call notifications
        viewModelScope.launch {
            activeOrIncomingCall.collect { liveCall ->
                if (liveCall != null && liveCall.calleeUid == currentUserId && liveCall.statusEnum == CallStatus.RINGING) {
                    if (lastNotifiedCallId != liveCall.id) {
                        lastNotifiedCallId = liveCall.id
                        SocialNotificationHelper.showIncomingCallNotification(
                            context = appContext,
                            callId = liveCall.id,
                            callerName = liveCall.callerName,
                            callType = liveCall.callTypeEnum
                        )
                    }
                } else {
                    lastNotifiedCallId?.let { prevId ->
                        SocialNotificationHelper.cancelCallNotification(appContext, prevId)
                        lastNotifiedCallId = null
                    }
                }
            }
        }

        // Incoming chat message notifications
        viewModelScope.launch {
            chatSummaries.collect { summaryMap ->
                if (!initializedChatSummaries) {
                    initializedChatSummaries = true
                    summaryMap.forEach { (chatId, summary) ->
                        lastNotifiedSummaryTimestamp[chatId] = summary.lastMessageAtMillis
                    }
                    return@collect
                }
                val openChatId = _chatState.value.chatId
                val readMarkers = chatReadMarkers.value
                summaryMap.forEach { (chatId, summary) ->
                    val prevSeen = lastNotifiedSummaryTimestamp[chatId] ?: 0L
                    if (summary.lastMessageAtMillis > prevSeen) {
                        lastNotifiedSummaryTimestamp[chatId] = summary.lastMessageAtMillis
                        val lastRead = readMarkers[chatId] ?: 0L
                        val fromOther = summary.lastMessageSenderUid.isNotBlank() &&
                            summary.lastMessageSenderUid != currentUserId
                        val isOpenNow = chatId == openChatId && isAppInForeground
                        if (fromOther && !isOpenNow && summary.lastMessageAtMillis > lastRead) {
                            SocialNotificationHelper.showChatMessageNotification(
                                context = appContext,
                                friendUid = summary.lastMessageSenderUid,
                                senderName = summary.lastMessageSenderName.ifBlank { "Chat" },
                                messageType = summary.lastMessageType
                            )
                        }
                    }
                }
            }
        }
    }

    fun ensureProfile() {
        viewModelScope.launch {
            _actionState.update { it.copy(isLoadingProfile = true, error = null) }
            // Always restore the account's original ECDH chat identity keypair from cloud first
            // so app updates, reinstalls, or device switches NEVER rotate chat encryption keys!
            val myPublicKey = withContext(Dispatchers.IO) {
                val cloudBackup = repository.fetchChatKeyBackup().getOrNull()
                if (cloudBackup != null) {
                    val imported = chatCrypto.importCloudKeyBackup(cloudBackup)
                    if (imported) {
                        cloudBackup.publicKeyB64
                    } else {
                        runCatching { chatCrypto.getOrCreatePublicKeyBase64() }.getOrNull()
                    }
                } else {
                    val backup = runCatching { chatCrypto.exportCloudKeyBackup() }.getOrNull()
                    if (backup != null) {
                        repository.saveChatKeyBackup(backup)
                        backup.publicKeyB64
                    } else {
                        runCatching { chatCrypto.getOrCreatePublicKeyBase64() }.getOrNull()
                    }
                }
            }
            repository.ensureUserProfile(displayNameHint, myPublicKey)
                .onSuccess { profile ->
                    val scheduledDeleteAt = profile.deletionScheduledAtMillis ?: 0L
                    if (scheduledDeleteAt > 0L) {
                        val now = System.currentTimeMillis()
                        if (now >= scheduledDeleteAt) {
                            withContext(NonCancellable) {
                                repository.permanentlyDeleteAccountData(profile.handle)
                                runCatching { Firebase.auth.currentUser?.delete()?.await() }
                            }
                            _actionState.update { it.copy(isLoadingProfile = false) }
                            _accountExpiredDeleted.value = true
                            return@onSuccess
                        } else {
                            repository.cancelScheduledAccountDeletion()
                            profile.themeAccent?.let { accentKey ->
                                ThemePreferenceStore.saveAccent(appContext, AppThemeAccent.fromKey(accentKey))
                            }
                            _actionState.update {
                                it.copy(
                                    profile = profile.copy(deletionScheduledAtMillis = 0L),
                                    isLoadingProfile = false,
                                    message = "Welcome back! Your scheduled account deletion has been cancelled."
                                )
                            }
                            publishCurrentPresence(online = isAppInForeground)
                            return@onSuccess
                        }
                    }

                    profile.themeAccent?.let { accentKey ->
                        ThemePreferenceStore.saveAccent(appContext, AppThemeAccent.fromKey(accentKey))
                    }
                    _actionState.update { it.copy(profile = profile, isLoadingProfile = false) }
                    publishCurrentPresence(online = isAppInForeground)
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(
                            isLoadingProfile = false,
                            error = err.localizedMessage ?: "Couldn't initialize User ID"
                        )
                    }
                }
        }
    }

    fun updateProfileDisplayName(newName: String) {
        val currentProfile = _actionState.value.profile ?: return
        val clean = newName.trim().take(60)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            _actionState.update { it.copy(isUpdatingProfile = true, error = null) }
            repository.updateDisplayName(currentProfile.handle, clean)
                .onSuccess {
                    _actionState.update {
                        it.copy(
                            profile = currentProfile.copy(displayName = clean),
                            isUpdatingProfile = false,
                            message = "Profile name updated to $clean"
                        )
                    }
                    // Immediately push updated name to user_presence so all friends see it live
                    publishCurrentPresence(online = isAppInForeground)
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(
                            isUpdatingProfile = false,
                            error = err.localizedMessage ?: "Couldn't update profile name"
                        )
                    }
                }
        }
    }

    fun renameFriend(friendUid: String, newName: String) {
        val clean = newName.trim().take(60)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repository.renameFriend(friendUid, clean)
                .onSuccess {
                    _chatState.update { state ->
                        if (state.friend?.friendUid == friendUid) {
                            state.copy(friend = state.friend.copy(customNickname = clean))
                        } else {
                            state
                        }
                    }
                    _actionState.update { it.copy(message = "Chat nickname set to $clean", error = null) }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(error = err.localizedMessage ?: "Couldn't rename chat username")
                    }
                }
        }
    }

    fun clearFriendNickname(friendUid: String) {
        viewModelScope.launch {
            repository.clearFriendNickname(friendUid)
                .onSuccess {
                    _chatState.update { state ->
                        if (state.friend?.friendUid == friendUid) {
                            state.copy(friend = state.friend.copy(customNickname = ""))
                        } else {
                            state
                        }
                    }
                    _actionState.update {
                        it.copy(message = "Reset to chat's live profile name", error = null)
                    }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(error = err.localizedMessage ?: "Couldn't reset nickname")
                    }
                }
        }
    }

    fun updateProfileAvatar(uri: Uri?) {
        val currentProfile = _actionState.value.profile ?: return
        viewModelScope.launch {
            _actionState.update { it.copy(isUpdatingProfile = true, error = null) }
            val encodedResult = if (uri == null) {
                Result.success("")
            } else {
                withContext(Dispatchers.IO) {
                    MediaAttachmentHelper.compressAvatarToBase64(appContext, uri)
                }
            }
            encodedResult
                .onSuccess { b64 ->
                    val normalized = b64.ifBlank { null }
                    repository.updateProfileAvatar(currentProfile.handle, normalized)
                        .onSuccess {
                            val updated = currentProfile.copy(avatarBase64 = normalized)
                            _actionState.update {
                                it.copy(
                                    profile = updated,
                                    isUpdatingProfile = false,
                                    message = if (normalized == null) "Profile photo removed" else "Profile photo updated"
                                )
                            }
                            publishCurrentPresence(online = isAppInForeground)
                        }
                        .onFailure { err ->
                            _actionState.update {
                                it.copy(
                                    isUpdatingProfile = false,
                                    error = err.localizedMessage ?: "Couldn't update profile photo"
                                )
                            }
                        }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(
                            isUpdatingProfile = false,
                            error = err.localizedMessage ?: "Couldn't process selected photo"
                        )
                    }
                }
        }
    }

    fun updateShowOnlineStatus(showOnline: Boolean) {
        val currentProfile = _actionState.value.profile ?: return
        val updated = currentProfile.copy(showOnlineStatus = showOnline)
        _actionState.update { it.copy(profile = updated) }
        viewModelScope.launch {
            repository.updateShowOnlineStatus(showOnline)
                .onFailure { err ->
                    _actionState.update {
                        it.copy(error = err.localizedMessage ?: "Couldn't update online status preference")
                    }
                }
            publishCurrentPresence(online = isAppInForeground)
        }
    }

    fun updateThemeAccent(accent: AppThemeAccent) {
        ThemePreferenceStore.saveAccent(appContext, accent)
        val currentProfile = _actionState.value.profile
        if (currentProfile != null) {
            _actionState.update { it.copy(profile = currentProfile.copy(themeAccent = accent.name)) }
        }
        viewModelScope.launch {
            repository.updateThemeAccent(accent)
        }
    }

    fun updateSearchQuery(query: String) {
        _actionState.update {
            it.copy(searchQuery = query.uppercase(), searchNotFound = false, error = null)
        }
    }

    fun searchByUniqueId() {
        val raw = _actionState.value.searchQuery.trim().uppercase()
        if (raw.isEmpty()) return
        viewModelScope.launch {
            _actionState.update {
                it.copy(isSearching = true, searchResult = null, searchNotFound = false, error = null)
            }
            repository.lookupUserByHandle(raw)
                .onSuccess { entry ->
                    _actionState.update {
                        it.copy(
                            isSearching = false,
                            searchResult = entry,
                            searchNotFound = entry == null
                        )
                    }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(
                            isSearching = false,
                            error = err.localizedMessage ?: "Search failed"
                        )
                    }
                }
        }
    }

    fun sendRequest(target: UserDirectoryEntry) {
        val myProfile = _actionState.value.profile ?: return
        viewModelScope.launch {
            repository.sendFriendRequest(myProfile, target)
                .onSuccess {
                    _actionState.update {
                        it.copy(
                            message = "Chat request sent to ${target.displayName} (${target.handle})",
                            searchResult = null,
                            searchQuery = ""
                        )
                    }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't send request") }
                }
        }
    }

    fun acceptRequest(request: FriendRequest) {
        val myProfile = _actionState.value.profile ?: return
        viewModelScope.launch {
            repository.acceptFriendRequest(request, myProfile)
                .onSuccess {
                    _actionState.update { it.copy(message = "Added ${request.fromName} to Chats") }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't accept request") }
                }
        }
    }

    fun rejectRequest(request: FriendRequest) {
        viewModelScope.launch {
            repository.rejectFriendRequest(request.id)
                .onSuccess {
                    _actionState.update { it.copy(message = "Declined request from ${request.fromName}") }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't decline request") }
                }
        }
    }

    fun cancelOutgoingRequest(request: FriendRequest) {
        viewModelScope.launch {
            repository.cancelOrDeleteFriendRequest(request.id)
                .onSuccess {
                    _actionState.update { it.copy(message = "Cancelled request to ${request.toName}") }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't cancel request") }
                }
        }
    }

    fun removeFriend(friend: FriendRecord) {
        removeFriends(listOf(friend))
    }

    fun removeFriends(targets: List<FriendRecord>) {
        if (targets.isEmpty()) return
        val uids = targets.map { it.friendUid }.distinct()
        viewModelScope.launch {
            if (_chatState.value.friend?.friendUid in uids) {
                closeEncryptedChat()
            }
            repository.removeFriends(uids)
                .onSuccess {
                    val label = if (targets.size == 1) {
                        targets.first().resolvedDisplayName(presences.value[targets.first().friendUid])
                    } else {
                        "${targets.size} chats"
                    }
                    _actionState.update { it.copy(message = "Deleted $label", error = null) }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't delete selected chats") }
                }
        }
    }

    fun blockFriends(targets: List<FriendRecord>) {
        if (targets.isEmpty()) return
        val uids = targets.map { it.friendUid }.toSet()
        val currentPresences = presences.value
        val blockPayloads = targets.distinctBy { it.friendUid }.map { friend ->
            friend to currentPresences[friend.friendUid]?.avatarBase64
        }
        viewModelScope.launch {
            if (_chatState.value.friend?.friendUid in uids) {
                closeEncryptedChat()
            }
            repository.blockUsers(blockPayloads)
                .onSuccess {
                    val label = if (blockPayloads.size == 1) {
                        val first = blockPayloads.first().first
                        first.resolvedDisplayName(currentPresences[first.friendUid])
                    } else {
                        "${blockPayloads.size} users"
                    }
                    _actionState.update {
                        it.copy(
                            message = "Blocked $label. You can unblock them anytime in Settings.",
                            error = null
                        )
                    }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't block selected users") }
                }
        }
    }

    fun unblockUser(blocked: BlockedUserRecord) {
        viewModelScope.launch {
            repository.unblockUser(blocked.blockedUid)
                .onSuccess {
                    val name = blocked.blockedName.ifBlank { blocked.blockedHandle }
                    _actionState.update { it.copy(message = "Unblocked $name", error = null) }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't unblock user") }
                }
        }
    }

    suspend fun scheduleAccountDeletion(): Result<Unit> {
        val deleteAfterMillis = System.currentTimeMillis() + 7L * 24L * 60L * 60L * 1000L
        return withContext(NonCancellable) {
            repository.scheduleAccountDeletion(deleteAfterMillis)
        }
    }

    fun shareTaskWithFriend(friend: FriendRecord, title: String, notes: String, priority: TaskPriority) {
        assignTaskToFriend(
            friend = friend,
            title = title,
            notes = notes,
            priority = priority,
            taskKind = AssignedTaskKind.NORMAL,
            alarmTimeMillis = null
        )
    }

    fun assignTaskToFriend(
        friend: FriendRecord,
        title: String,
        notes: String,
        priority: TaskPriority,
        taskKind: AssignedTaskKind,
        alarmTimeMillis: Long?
    ) {
        val myProfile = _actionState.value.profile ?: return
        val friendLabel = friend.resolvedDisplayName(presences.value[friend.friendUid])
        viewModelScope.launch {
            repository.shareTaskWithFriend(
                myProfile = myProfile,
                friend = friend,
                title = title,
                notes = notes,
                priority = priority,
                taskKind = taskKind,
                alarmTimeMillis = alarmTimeMillis
            )
                .onSuccess {
                    val kindLabel = if (taskKind == AssignedTaskKind.ALARM) "alarm task" else "task"
                    _actionState.update {
                        it.copy(message = "Assigned $kindLabel \"$title\" to $friendLabel", error = null)
                    }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(error = err.localizedMessage ?: "Couldn't assign task")
                    }
                }
        }
    }

    fun deleteAssignedTaskForMe(item: SharedTaskItem) {
        SyncAlarmScheduler.cancelTaskAlarm(appContext, assignedAlarmKey(item.id))
        viewModelScope.launch {
            repository.deleteSharedItemForMe(item.id)
                .onSuccess {
                    _actionState.update { it.copy(message = "Deleted for you", error = null) }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(error = err.localizedMessage ?: "Couldn't delete task")
                    }
                }
        }
    }

    fun deleteAssignedTaskForEveryone(item: SharedTaskItem) {
        SyncAlarmScheduler.cancelTaskAlarm(appContext, assignedAlarmKey(item.id))
        val deleterName = _actionState.value.profile?.displayName?.takeIf { it.isNotBlank() }
            ?: displayNameHint?.takeIf { it.isNotBlank() }
            ?: "TaskSync User"
        viewModelScope.launch {
            repository.deleteSharedItemForEveryone(item.id, deleterName)
                .onSuccess {
                    _actionState.update { it.copy(message = "Deleted for everyone", error = null) }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(error = err.localizedMessage ?: "Couldn't delete task for everyone")
                    }
                }
        }
    }

    fun dismissSharedItem(item: SharedTaskItem) {
        deleteAssignedTaskForMe(item)
    }

    // --- END-TO-END ENCRYPTED CHAT (TEXT + AUDIO/VIDEO/IMAGE/DOCX + FORWARD + DUAL DELETE) ---

    fun openEncryptedChatByUid(friendUid: String) {
        val match = friends.value.firstOrNull { it.friendUid == friendUid }
        if (match != null) {
            openEncryptedChat(match)
        }
    }

    fun openEncryptedChat(friend: FriendRecord) {
        val chatId = ChatCryptoManager.computeChatId(currentUserId, friend.friendUid)
        SocialNotificationHelper.cancelChatNotification(appContext, friend.friendUid)
        chatCollectJob?.cancel()
        _chatState.value = EncryptedChatUiState(
            friend = friend,
            chatId = chatId,
            hasCustomPassphrase = chatCrypto.getCustomPassphrase(chatId).isNotEmpty(),
            isLoadingKey = true
        )

        viewModelScope.launch {
            repository.markChatRead(chatId)
            val peerEntry = repository.lookupUserByHandle(friend.friendHandle).getOrNull()
            val peerKey = peerEntry?.chatPublicKey?.takeIf { it.isNotBlank() }
            _chatState.update { it.copy(peerPublicKeyB64 = peerKey, isLoadingKey = false) }
            startObservingChat(chatId, peerKey)
        }
    }

    private fun startObservingChat(chatId: String, peerKey: String?) {
        chatCollectJob?.cancel()
        chatCollectJob = viewModelScope.launch {
            repository.observeEncryptedMessages(chatId, currentUserId)
                .catch { err ->
                    handleStreamError(err, "encryptedChat")
                    _chatState.update { it.copy(error = err.localizedMessage ?: "Could not load chat") }
                }
                .collect { encryptedList ->
                    val decrypted = encryptedList.map { msg ->
                        val isDeleted = msg.deletedForEveryone ||
                            msg.ciphertext == FriendRepository.DELETED_FOR_EVERYONE_SENTINEL
                        val plaintext = if (isDeleted) {
                            ""
                        } else {
                            chatCrypto.decryptMessage(
                                chatId = chatId,
                                peerPublicKeyB64 = peerKey,
                                ciphertextB64 = msg.ciphertext,
                                encryptionMode = msg.encryptionMode
                            )
                        }
                        DecryptedChatMessage(
                            id = msg.id,
                            chatId = chatId,
                            senderUid = msg.senderUid,
                            senderName = msg.senderName,
                            plaintext = plaintext,
                            encryptionMode = msg.encryptionMode,
                            messageType = if (isDeleted) ChatMessageType.TEXT else ChatMessageType.fromRaw(msg.messageType),
                            attachmentName = msg.attachmentName,
                            attachmentMimeType = msg.attachmentMimeType,
                            attachmentSizeBytes = msg.attachmentSizeBytes,
                            attachmentDurationSec = msg.attachmentDurationSec,
                            attachmentChunkCount = msg.attachmentChunkCount,
                            inlineMediaCiphertext = msg.inlineMediaCiphertext,
                            deletedForEveryone = isDeleted,
                            deletedByUid = msg.deletedByUid,
                            deletedByName = msg.deletedByName,
                            timestampMillis = (msg.createdAt?.seconds ?: (System.currentTimeMillis() / 1000L)) * 1000L,
                            isMine = msg.senderUid == currentUserId
                        )
                    }
                    _chatState.update { it.copy(messages = decrypted, error = null) }
                    if (decrypted.isNotEmpty() && _chatState.value.chatId == chatId) {
                        val latestTs = maxOf(
                            System.currentTimeMillis(),
                            decrypted.maxOf { it.timestampMillis }
                        )
                        repository.markChatRead(chatId, latestTs)
                    }
                }
        }
    }

    fun sendEncryptedMessage(plainText: String) {
        val clean = plainText.trim()
        if (clean.isEmpty()) return
        val myProfile = _actionState.value.profile ?: return
        val state = _chatState.value
        val friend = state.friend ?: return

        viewModelScope.launch {
            _chatState.update { it.copy(isSending = true, sendingProgressText = null, error = null) }
            val encryptedResult = chatCrypto.encryptMessage(
                chatId = state.chatId,
                peerPublicKeyB64 = state.peerPublicKeyB64,
                plaintext = clean
            )
            encryptedResult
                .onSuccess { (ciphertextB64, mode) ->
                    repository.sendEncryptedMessage(
                        myProfile = myProfile,
                        friend = friend,
                        ciphertextB64 = ciphertextB64,
                        encryptionMode = mode,
                        messageType = ChatMessageType.TEXT
                    )
                        .onSuccess { _chatState.update { it.copy(isSending = false) } }
                        .onFailure { err ->
                            _chatState.update {
                                it.copy(
                                    isSending = false,
                                    error = err.localizedMessage ?: "Failed to send message"
                                )
                            }
                        }
                }
                .onFailure { err ->
                    _chatState.update {
                        it.copy(
                            isSending = false,
                            error = err.localizedMessage ?: "Encryption failed"
                        )
                    }
                }
        }
    }

    fun sendMediaAttachment(type: ChatMessageType, uri: Uri, caption: String = "") {
        val myProfile = _actionState.value.profile ?: return
        val state = _chatState.value
        val friend = state.friend ?: return

        viewModelScope.launch {
            _chatState.update {
                it.copy(isSending = true, sendingProgressText = "Encrypting ${type.name.lowercase()}…", error = null)
            }
            val payloadResult = withContext(Dispatchers.IO) {
                when (type) {
                    ChatMessageType.IMAGE -> MediaAttachmentHelper.prepareImagePayload(appContext, uri)
                    ChatMessageType.VIDEO -> MediaAttachmentHelper.prepareBinaryPayload(
                        context = appContext,
                        uri = uri,
                        fallbackMimeType = "video/mp4",
                        extractVideoThumbnail = false,
                        extractAudioOrVideoDuration = true
                    )
                    ChatMessageType.AUDIO -> MediaAttachmentHelper.prepareBinaryPayload(
                        context = appContext,
                        uri = uri,
                        fallbackMimeType = "audio/mp4",
                        extractVideoThumbnail = false,
                        extractAudioOrVideoDuration = true
                    )
                    else -> MediaAttachmentHelper.prepareBinaryPayload(
                        context = appContext,
                        uri = uri,
                        fallbackMimeType = "application/octet-stream"
                    )
                }
            }
            payloadResult
                .onSuccess { payload ->
                    encryptAndSendMediaPayload(
                        myProfile = myProfile,
                        friend = friend,
                        chatId = state.chatId,
                        peerPublicKeyB64 = state.peerPublicKeyB64,
                        type = type,
                        payload = payload,
                        caption = caption
                    )
                }
                .onFailure { err ->
                    _chatState.update {
                        it.copy(
                            isSending = false,
                            sendingProgressText = null,
                            error = err.localizedMessage ?: "Could not read selected file"
                        )
                    }
                }
        }
    }

    fun sendPreparedAudioAttachment(payload: PreparedMediaPayload, caption: String = "") {
        val myProfile = _actionState.value.profile ?: return
        val state = _chatState.value
        val friend = state.friend ?: return

        viewModelScope.launch {
            _chatState.update {
                it.copy(isSending = true, sendingProgressText = "Encrypting voice note…", error = null)
            }
            encryptAndSendMediaPayload(
                myProfile = myProfile,
                friend = friend,
                chatId = state.chatId,
                peerPublicKeyB64 = state.peerPublicKeyB64,
                type = ChatMessageType.AUDIO,
                payload = payload,
                caption = caption
            )
        }
    }

    private suspend fun encryptAndSendMediaPayload(
        myProfile: UserProfile,
        friend: FriendRecord,
        chatId: String,
        peerPublicKeyB64: String?,
        type: ChatMessageType,
        payload: PreparedMediaPayload,
        caption: String
    ) {
        val fallbackLabel = when (type) {
            ChatMessageType.IMAGE -> "Photo"
            ChatMessageType.VIDEO -> "Video"
            ChatMessageType.AUDIO -> "Audio"
            ChatMessageType.DOCUMENT -> payload.fileName
            ChatMessageType.TEXT -> ""
        }
        val textToEncrypt = caption.trim().ifEmpty { fallbackLabel }

        val encTextResult = chatCrypto.encryptMessage(chatId, peerPublicKeyB64, textToEncrypt)
        if (encTextResult.isFailure) {
            _chatState.update {
                it.copy(
                    isSending = false,
                    sendingProgressText = null,
                    error = encTextResult.exceptionOrNull()?.localizedMessage ?: "Encryption failed"
                )
            }
            return
        }
        val (textCipher, mode) = encTextResult.getOrThrow()

        var inlineCipher: String? = null
        var chunkCiphers: List<String> = emptyList()

        val mediaEncResult = withContext(Dispatchers.Default) {
            runCatching {
                if (payload.bytes.size <= MediaAttachmentHelper.MAX_INLINE_RAW_BYTES) {
                    inlineCipher = chatCrypto.encryptBytes(chatId, peerPublicKeyB64, payload.bytes).getOrThrow().first
                } else {
                    val rawChunks = MediaAttachmentHelper.splitRawIntoChunks(payload.bytes)
                    chunkCiphers = rawChunks.map { rawChunk ->
                        chatCrypto.encryptBytes(chatId, peerPublicKeyB64, rawChunk).getOrThrow().first
                    }
                }
            }
        }
        if (mediaEncResult.isFailure) {
            _chatState.update {
                it.copy(
                    isSending = false,
                    sendingProgressText = null,
                    error = mediaEncResult.exceptionOrNull()?.localizedMessage ?: "Attachment encryption failed"
                )
            }
            return
        }

        _chatState.update { it.copy(sendingProgressText = "Uploading encrypted attachment…") }
        repository.sendEncryptedMessage(
            myProfile = myProfile,
            friend = friend,
            ciphertextB64 = textCipher,
            encryptionMode = mode,
            messageType = type,
            attachmentName = payload.fileName,
            attachmentMimeType = payload.mimeType,
            attachmentSizeBytes = payload.sizeBytes,
            attachmentDurationSec = payload.durationSec,
            inlineMediaCiphertext = inlineCipher,
            encryptedMediaChunks = chunkCiphers
        )
            .onSuccess {
                _chatState.update { it.copy(isSending = false, sendingProgressText = null) }
            }
            .onFailure { err ->
                _chatState.update {
                    it.copy(
                        isSending = false,
                        sendingProgressText = null,
                        error = err.localizedMessage ?: "Failed to upload attachment"
                    )
                }
            }
    }

    suspend fun decryptAttachmentBytes(message: DecryptedChatMessage): Result<ByteArray> {
        val state = _chatState.value
        val chatId = message.chatId.ifBlank { state.chatId }
        val peerKey = state.peerPublicKeyB64
        return runCatching {
            if (!message.inlineMediaCiphertext.isNullOrBlank()) {
                withContext(Dispatchers.Default) {
                    chatCrypto.decryptBytes(
                        chatId = chatId,
                        peerPublicKeyB64 = peerKey,
                        ciphertextB64 = message.inlineMediaCiphertext,
                        encryptionMode = message.encryptionMode
                    ).getOrThrow()
                }
            } else if (message.attachmentChunkCount > 0) {
                val chunks = repository.loadEncryptedMessageChunks(chatId, message.id, currentUserId).getOrThrow()
                require(chunks.isNotEmpty()) { "Attachment chunks not found." }
                withContext(Dispatchers.Default) {
                    val out = ByteArrayOutputStream()
                    chunks.sortedBy { it.chunkIndex }.forEach { chunk ->
                        val plainChunk = chatCrypto.decryptBytes(
                            chatId = chatId,
                            peerPublicKeyB64 = peerKey,
                            ciphertextB64 = chunk.ciphertext,
                            encryptionMode = message.encryptionMode
                        ).getOrThrow()
                        out.write(plainChunk)
                    }
                    out.toByteArray()
                }
            } else {
                error("No encrypted attachment data present.")
            }
        }
    }

    suspend fun decryptAttachmentToFile(message: DecryptedChatMessage): Result<File> {
        return decryptAttachmentBytes(message).mapCatching { bytes ->
            withContext(Dispatchers.IO) {
                MediaAttachmentHelper.writeTempMediaFile(
                    context = appContext,
                    id = message.id,
                    originalName = message.attachmentName ?: "attachment",
                    mimeType = message.attachmentMimeType ?: "application/octet-stream",
                    bytes = bytes
                )
            }
        }
    }

    fun forwardMessageToFriend(message: DecryptedChatMessage, targetFriend: FriendRecord) {
        val myProfile = _actionState.value.profile ?: return
        if (message.deletedForEveryone) return

        viewModelScope.launch {
            _actionState.update { it.copy(message = "Forwarding to ${targetFriend.friendName}…", error = null) }
            val targetChatId = ChatCryptoManager.computeChatId(currentUserId, targetFriend.friendUid)
            val peerEntry = repository.lookupUserByHandle(targetFriend.friendHandle).getOrNull()
            val targetPeerKey = peerEntry?.chatPublicKey?.takeIf { it.isNotBlank() }

            if (message.hasAttachment) {
                val rawBytesResult = decryptAttachmentBytes(message)
                rawBytesResult
                    .onSuccess { rawBytes ->
                        val payload = PreparedMediaPayload(
                            bytes = rawBytes,
                            fileName = message.attachmentName ?: "forwarded_file",
                            mimeType = message.attachmentMimeType ?: "application/octet-stream",
                            sizeBytes = rawBytes.size.toLong(),
                            durationSec = message.attachmentDurationSec
                        )
                        val encText = chatCrypto.encryptMessage(
                            chatId = targetChatId,
                            peerPublicKeyB64 = targetPeerKey,
                            plaintext = message.plaintext.ifBlank { payload.fileName }
                        )
                        if (encText.isFailure) {
                            _actionState.update {
                                it.copy(error = encText.exceptionOrNull()?.localizedMessage ?: "Couldn't encrypt forwarded file")
                            }
                            return@onSuccess
                        }
                        val (cipherText, mode) = encText.getOrThrow()
                        var inlineCipher: String? = null
                        var chunkCiphers: List<String> = emptyList()
                        val mediaEnc = withContext(Dispatchers.Default) {
                            runCatching {
                                if (rawBytes.size <= MediaAttachmentHelper.MAX_INLINE_RAW_BYTES) {
                                    inlineCipher = chatCrypto.encryptBytes(targetChatId, targetPeerKey, rawBytes).getOrThrow().first
                                } else {
                                    chunkCiphers = MediaAttachmentHelper.splitRawIntoChunks(rawBytes).map { ch ->
                                        chatCrypto.encryptBytes(targetChatId, targetPeerKey, ch).getOrThrow().first
                                    }
                                }
                            }
                        }
                        if (mediaEnc.isFailure) {
                            _actionState.update {
                                it.copy(error = mediaEnc.exceptionOrNull()?.localizedMessage ?: "Forward encryption failed")
                            }
                            return@onSuccess
                        }
                        repository.sendEncryptedMessage(
                            myProfile = myProfile,
                            friend = targetFriend,
                            ciphertextB64 = cipherText,
                            encryptionMode = mode,
                            messageType = message.messageType,
                            attachmentName = payload.fileName,
                            attachmentMimeType = payload.mimeType,
                            attachmentSizeBytes = payload.sizeBytes,
                            attachmentDurationSec = payload.durationSec,
                            inlineMediaCiphertext = inlineCipher,
                            encryptedMediaChunks = chunkCiphers
                        )
                            .onSuccess {
                                _actionState.update {
                                    it.copy(message = "Forwarded to ${targetFriend.friendName}")
                                }
                            }
                            .onFailure { err ->
                                _actionState.update {
                                    it.copy(error = err.localizedMessage ?: "Could not forward attachment")
                                }
                            }
                    }
                    .onFailure { err ->
                        _actionState.update {
                            it.copy(error = err.localizedMessage ?: "Could not decrypt attachment for forwarding")
                        }
                    }
            } else {
                chatCrypto.encryptMessage(targetChatId, targetPeerKey, message.plaintext)
                    .onSuccess { (cipher, mode) ->
                        repository.sendEncryptedMessage(
                            myProfile = myProfile,
                            friend = targetFriend,
                            ciphertextB64 = cipher,
                            encryptionMode = mode,
                            messageType = ChatMessageType.TEXT
                        )
                            .onSuccess {
                                _actionState.update { it.copy(message = "Forwarded to ${targetFriend.friendName}") }
                            }
                            .onFailure { err ->
                                _actionState.update {
                                    it.copy(error = err.localizedMessage ?: "Could not forward message")
                                }
                            }
                    }
                    .onFailure { err ->
                        _actionState.update {
                            it.copy(error = err.localizedMessage ?: "Could not encrypt forwarded message")
                        }
                    }
            }
        }
    }

    fun updateChatPassphrase(passphrase: String) {
        val state = _chatState.value
        if (state.chatId.isBlank()) return
        chatCrypto.setCustomPassphrase(state.chatId, passphrase)
        _chatState.update {
            it.copy(
                hasCustomPassphrase = passphrase.trim().isNotEmpty(),
                error = null
            )
        }
        startObservingChat(state.chatId, state.peerPublicKeyB64)
    }

    fun deleteMessageForMe(messageId: String) {
        deleteMessagesForMe(listOf(messageId))
    }

    fun deleteMessagesForMe(messageIds: List<String>) {
        val chatId = _chatState.value.chatId
        val distinctIds = messageIds.filter { it.isNotBlank() }.distinct()
        if (chatId.isBlank() || distinctIds.isEmpty()) return
        viewModelScope.launch {
            var lastFailure: Throwable? = null
            distinctIds.forEach { msgId ->
                repository.deleteMessageForMe(chatId, msgId)
                    .onFailure { err -> lastFailure = err }
            }
            if (lastFailure != null) {
                _chatState.update {
                    it.copy(error = lastFailure?.localizedMessage ?: "Could not delete selected messages")
                }
            }
        }
    }

    fun deleteMessageForEveryone(messageId: String) {
        deleteMessagesForEveryone(listOf(messageId))
    }

    fun deleteMessagesForEveryone(messageIds: List<String>) {
        val chatId = _chatState.value.chatId
        val distinctIds = messageIds.filter { it.isNotBlank() }.distinct()
        val deleterName = _actionState.value.profile?.displayName
            ?.takeIf { it.isNotBlank() }
            ?: displayNameHint
            ?: "Someone"
        if (chatId.isBlank() || distinctIds.isEmpty()) return
        viewModelScope.launch {
            var lastFailure: Throwable? = null
            distinctIds.forEach { msgId ->
                repository.deleteMessageForEveryone(chatId, msgId, deleterName)
                    .onFailure { err -> lastFailure = err }
            }
            if (lastFailure != null) {
                _chatState.update {
                    it.copy(error = lastFailure?.localizedMessage ?: "Could not delete for everyone")
                }
            }
        }
    }

    fun closeEncryptedChat() {
        chatCollectJob?.cancel()
        chatCollectJob = null
        _chatState.value = EncryptedChatUiState()
    }

    // --- 24-HOUR FRIEND STATUS UPDATES (TEXT, PHOTO, VIDEO, AUDIO) ---

    fun postMediaStatus(
        mediaType: StatusMediaType,
        caption: String,
        bgColor: StatusBgColor,
        moodEmoji: String,
        mediaUri: Uri? = null,
        preparedAudio: PreparedMediaPayload? = null
    ) {
        val myProfile = _actionState.value.profile ?: return
        val friendUids = friends.value.map { it.friendUid }

        viewModelScope.launch {
            _actionState.update { it.copy(isPostingStatus = true, error = null) }

            if (mediaType == StatusMediaType.TEXT) {
                repository.postStatus(
                    myProfile = myProfile,
                    friendUids = friendUids,
                    text = caption,
                    bgColor = bgColor,
                    moodEmoji = moodEmoji,
                    mediaType = StatusMediaType.TEXT
                )
                    .onSuccess {
                        _actionState.update {
                            it.copy(isPostingStatus = false, message = "Status posted for 24 hours")
                        }
                    }
                    .onFailure { err ->
                        _actionState.update {
                            it.copy(isPostingStatus = false, error = err.localizedMessage ?: "Couldn't post status")
                        }
                    }
                return@launch
            }

            val payloadResult = if (preparedAudio != null) {
                Result.success(preparedAudio)
            } else if (mediaUri != null) {
                withContext(Dispatchers.IO) {
                    when (mediaType) {
                        StatusMediaType.IMAGE -> MediaAttachmentHelper.prepareImagePayload(
                            context = appContext,
                            uri = mediaUri,
                            maxDimension = 1080,
                            quality = 72
                        )
                        StatusMediaType.VIDEO -> MediaAttachmentHelper.prepareBinaryPayload(
                            context = appContext,
                            uri = mediaUri,
                            fallbackMimeType = "video/mp4",
                            extractVideoThumbnail = true,
                            extractAudioOrVideoDuration = true
                        )
                        StatusMediaType.AUDIO -> MediaAttachmentHelper.prepareBinaryPayload(
                            context = appContext,
                            uri = mediaUri,
                            fallbackMimeType = "audio/mp4",
                            extractVideoThumbnail = false,
                            extractAudioOrVideoDuration = true
                        )
                        StatusMediaType.TEXT -> error("Unexpected TEXT type")
                    }
                }
            } else {
                Result.failure(IllegalArgumentException("Please pick or record media first."))
            }

            payloadResult
                .onSuccess { payload ->
                    val inlineB64: String?
                    val chunksB64: List<String>
                    if (payload.bytes.size <= MediaAttachmentHelper.MAX_INLINE_RAW_BYTES) {
                        inlineB64 = Base64.encodeToString(payload.bytes, Base64.NO_WRAP)
                        chunksB64 = emptyList()
                    } else {
                        inlineB64 = null
                        chunksB64 = MediaAttachmentHelper.splitRawIntoChunks(payload.bytes).map { ch ->
                            Base64.encodeToString(ch, Base64.NO_WRAP)
                        }
                    }
                    repository.postStatus(
                        myProfile = myProfile,
                        friendUids = friendUids,
                        text = caption,
                        bgColor = bgColor,
                        moodEmoji = moodEmoji,
                        mediaType = mediaType,
                        mediaMimeType = payload.mimeType,
                        inlineMediaBase64 = inlineB64,
                        mediaChunksBase64 = chunksB64,
                        thumbnailBase64 = payload.thumbnailBase64,
                        mediaDurationSec = payload.durationSec
                    )
                        .onSuccess {
                            _actionState.update {
                                it.copy(isPostingStatus = false, message = "Media status posted for 24 hours")
                            }
                        }
                        .onFailure { err ->
                            _actionState.update {
                                it.copy(
                                    isPostingStatus = false,
                                    error = err.localizedMessage ?: "Couldn't post media status"
                                )
                            }
                        }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(
                            isPostingStatus = false,
                            error = err.localizedMessage ?: "Couldn't prepare media for status"
                        )
                    }
                }
        }
    }

    suspend fun loadStatusMediaFile(status: FriendStatus): Result<File> = runCatching {
        val rawBytes = if (!status.mediaBase64.isNullOrBlank()) {
            Base64.decode(status.mediaBase64, Base64.NO_WRAP)
        } else if (status.mediaChunkCount > 0) {
            val chunks = repository.loadStatusMediaChunks(status.id, currentUserId).getOrThrow()
            require(chunks.isNotEmpty()) { "Status media unavailable." }
            val out = ByteArrayOutputStream()
            chunks.sortedBy { it.chunkIndex }.forEach { ch ->
                out.write(Base64.decode(ch.dataBase64, Base64.NO_WRAP))
            }
            out.toByteArray()
        } else {
            error("Status media is empty.")
        }

        val fallbackName = when (status.mediaTypeEnum) {
            StatusMediaType.VIDEO -> "status_video.mp4"
            StatusMediaType.AUDIO -> "status_audio.m4a"
            StatusMediaType.IMAGE -> "status_photo.jpg"
            StatusMediaType.TEXT -> "status.txt"
        }
        withContext(Dispatchers.IO) {
            MediaAttachmentHelper.writeTempMediaFile(
                context = appContext,
                id = "st_${status.id}",
                originalName = fallbackName,
                mimeType = status.mediaMimeType ?: "application/octet-stream",
                bytes = rawBytes
            )
        }
    }

    fun deleteStatus(statusId: String) {
        viewModelScope.launch {
            repository.deleteStatus(statusId)
                .onSuccess {
                    _actionState.update { it.copy(message = "Status removed", error = null) }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't delete status") }
                }
        }
    }

    fun markStatusViewed(status: FriendStatus) {
        if (status.id.isBlank() || status.authorUid == currentUserId) return
        val updatedSeen = _localSeenStatusIds.value + status.id
        if (updatedSeen.size != _localSeenStatusIds.value.size) {
            _localSeenStatusIds.value = updatedSeen
            // Keep persisted set bounded to recent 250 status IDs
            val trimmed = if (updatedSeen.size > 250) updatedSeen.toList().takeLast(250).toSet() else updatedSeen
            statusSeenPrefs.edit().putStringSet(seenPrefsKey, trimmed).apply()
        }
        val profile = _actionState.value.profile
        val viewerName = profile?.displayName?.takeIf { it.isNotBlank() }
            ?: displayNameHint?.takeIf { it.isNotBlank() }
            ?: "Chat"
        val viewerHandle = profile?.handle.orEmpty()
        viewModelScope.launch {
            repository.recordStatusView(
                status = status,
                viewerName = viewerName,
                viewerHandle = viewerHandle
            )
        }
    }

    fun toggleStatusLike(status: FriendStatus) {
        if (status.id.isBlank() || status.authorUid == currentUserId) return
        val currentlyLiked = status.id in likedFriendStatusIds.value
        val nextLiked = !currentlyLiked
        _optimisticLikedStatusIds.update { it + (status.id to nextLiked) }
        // Liking also counts as viewed locally
        if (status.id !in _localSeenStatusIds.value) {
            val updatedSeen = _localSeenStatusIds.value + status.id
            _localSeenStatusIds.value = updatedSeen
            statusSeenPrefs.edit().putStringSet(seenPrefsKey, updatedSeen).apply()
        }
        val profile = _actionState.value.profile
        val viewerName = profile?.displayName?.takeIf { it.isNotBlank() }
            ?: displayNameHint?.takeIf { it.isNotBlank() }
            ?: "Chat"
        val viewerHandle = profile?.handle.orEmpty()
        viewModelScope.launch {
            repository.setStatusLiked(
                status = status,
                liked = nextLiked,
                viewerName = viewerName,
                viewerHandle = viewerHandle
            ).onFailure {
                // Roll back optimistic toggle on failure
                _optimisticLikedStatusIds.update { it - status.id }
            }
        }
    }

    // --- REAL-TIME WEBRTC AUDIO & VIDEO CALLS ---

    fun startAudioCall(friend: FriendRecord) {
        startCall(friend, CallType.AUDIO)
    }

    fun startVideoCall(friend: FriendRecord) {
        startCall(friend, CallType.VIDEO)
    }

    private fun startCall(friend: FriendRecord, callType: CallType) {
        val myProfile = _actionState.value.profile
        if (myProfile == null) {
            _actionState.update { it.copy(error = "Profile is still initializing. Try again shortly.") }
            return
        }
        viewModelScope.launch {
            repository.startCall(myProfile, friend, callType)
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't start call") }
                }
        }
    }

    fun acceptCall(callId: String) {
        val answeredAt = System.currentTimeMillis()
        SocialNotificationHelper.cancelCallNotification(appContext, callId)
        callController.expand()
        viewModelScope.launch {
            repository.updateCallStatus(
                callId = callId,
                newStatus = CallStatus.ACTIVE,
                answeredAtMillis = answeredAt
            ).onFailure { err ->
                _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't accept call") }
            }
        }
    }

    fun declineCall(callId: String) {
        val endedAt = System.currentTimeMillis()
        // Optimistic immediate teardown so Cut/Decline responds instantly
        dismissedCallIds.update { it + callId }
        SocialNotificationHelper.cancelCallNotification(appContext, callId)
        callController.tearDownImmediately()
        viewModelScope.launch {
            withContext(NonCancellable) {
                repository.updateCallStatus(
                    callId = callId,
                    newStatus = CallStatus.DECLINED,
                    endedAtMillis = endedAt
                ).onFailure { err ->
                    Log.w("FriendsVM", "Remote decline status update failed", err)
                }
            }
        }
    }

    fun endCall(callId: String) {
        val endedAt = System.currentTimeMillis()
        val liveState = callController.uiState.value
        val session = calls.value.firstOrNull { it.id == callId }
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
            maxOf(fromController, fromTimestamps).coerceIn(0, 86_400)
        } else {
            0
        }
        // Optimistic immediate teardown so Cut button cuts the call instantaneously
        dismissedCallIds.update { it + callId }
        SocialNotificationHelper.cancelCallNotification(appContext, callId)
        callController.tearDownImmediately()
        viewModelScope.launch {
            withContext(NonCancellable) {
                repository.updateCallStatus(
                    callId = callId,
                    newStatus = CallStatus.ENDED,
                    endedAtMillis = endedAt,
                    talkDurationSec = computedTalkSec
                ).onFailure { err ->
                    Log.w("FriendsVM", "Remote end status update failed", err)
                }
            }
        }
    }

    fun onCallPermissionsUpdated() {
        callController.onPermissionsUpdated()
    }

    fun minimizeCall() {
        callController.minimize()
    }

    fun expandCall() {
        callController.expand()
    }

    fun toggleCallMute() {
        callController.toggleMute()
    }

    fun toggleCallSpeaker() {
        callController.toggleSpeaker()
    }

    fun toggleCallCamera() {
        callController.toggleCamera()
    }

    fun switchCallCamera() {
        callController.switchCamera()
    }

    fun toggleCallNoiseCancellation() {
        callController.toggleNoiseCancellation()
    }

    fun toggleCallRecording() {
        callController.toggleRecording()
    }

    fun refreshCallRecordings() {
        viewModelScope.launch(Dispatchers.IO) {
            val items = CallAudioRecorder.listRecordings(appContext)
            _callRecordings.value = items
        }
    }

    fun deleteCallRecording(item: CallRecordingItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = CallAudioRecorder.deleteRecording(item.file)
            val updated = CallAudioRecorder.listRecordings(appContext)
            _callRecordings.value = updated
            if (deleted) {
                _actionState.update { it.copy(message = "Deleted call recording", error = null) }
            }
        }
    }

    fun exportCallRecording(item: CallRecordingItem, destUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            CallAudioRecorder.exportRecordingToUri(appContext, item.file, destUri)
                .onSuccess {
                    _actionState.update { it.copy(message = "Saved call recording to device", error = null) }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(error = err.localizedMessage ?: "Couldn't export recording")
                    }
                }
        }
    }

    fun setCallVideoResolution(resolution: CallVideoResolution) {
        _callVideoResolution.value = resolution
        CallSettingsStore.saveVideoResolution(appContext, resolution)
        callController.updateVideoResolution(resolution)
        _actionState.update {
            it.copy(message = "Call video resolution set to ${resolution.shortLabel}", error = null)
        }
    }

    fun observeCallSignals(callId: String): Flow<List<CallSignal>> =
        repository.observeCallSignals(callId, currentUserId)
            .catch { err -> handleStreamError(err, "callSignals"); emit(emptyList()) }

    fun observeCallVideoFrames(callId: String): Flow<List<CallVideoFrame>> =
        repository.observeCallVideoFrames(callId, currentUserId)
            .catch { err -> handleStreamError(err, "callVideoFrames"); emit(emptyList()) }

    fun sendCallOffer(callId: String, peerUid: String, sdp: String) {
        viewModelScope.launch {
            repository.sendCallSignal(callId, peerUid, signalType = "OFFER", sdp = sdp)
        }
    }

    fun sendCallAnswer(callId: String, peerUid: String, sdp: String) {
        viewModelScope.launch {
            repository.sendCallSignal(callId, peerUid, signalType = "ANSWER", sdp = sdp)
        }
    }

    fun sendCallIceCandidate(callId: String, peerUid: String, candidate: String, sdpMid: String, sdpMLineIndex: Int) {
        viewModelScope.launch {
            repository.sendCallSignal(
                callId = callId,
                recipientUid = peerUid,
                signalType = "ICE",
                iceCandidate = candidate,
                iceSdpMid = sdpMid,
                iceSdpMLineIndex = sdpMLineIndex
            )
        }
    }

    fun deleteCallRecord(callId: String) {
        viewModelScope.launch {
            repository.deleteCallRecord(callId)
        }
    }

    fun deleteCallRecords(callIds: List<String>) {
        if (callIds.isEmpty()) return
        viewModelScope.launch {
            var deletedCount = 0
            var firstError: Throwable? = null
            callIds.distinct().forEach { id ->
                repository.deleteCallRecord(id)
                    .onSuccess { deletedCount++ }
                    .onFailure { err -> if (firstError == null) firstError = err }
            }
            if (deletedCount > 0) {
                val label = if (deletedCount == 1) "call record" else "$deletedCount call records"
                _actionState.update { it.copy(message = "Deleted $label", error = null) }
            } else if (firstError != null) {
                _actionState.update {
                    it.copy(error = firstError?.localizedMessage ?: "Couldn't delete call records")
                }
            }
        }
    }

    fun deleteCallRecordings(items: List<CallRecordingItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var deletedCount = 0
            items.forEach { item ->
                if (CallAudioRecorder.deleteRecording(item.file)) {
                    deletedCount++
                }
            }
            val updated = CallAudioRecorder.listRecordings(appContext)
            _callRecordings.value = updated
            if (deletedCount > 0) {
                val label = if (deletedCount == 1) "call recording" else "$deletedCount call recordings"
                _actionState.update { it.copy(message = "Deleted $label", error = null) }
            }
        }
    }

    fun clearNotices() {
        _actionState.update { it.copy(message = null, error = null) }
    }

    override fun onCleared() {
        OngoingCallService.onEndCallRequested = null
        callController.tearDownImmediately()
        ProcessLifecycleOwner.get().lifecycle.removeObserver(this)
        presenceHeartbeatJob?.cancel()
        chatCollectJob?.cancel()
        super.onCleared()
    }

    private fun handleStreamError(error: Throwable, tag: String) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        Log.w("FriendsVM", "Error observing $tag", firestoreError ?: error)
    }
}

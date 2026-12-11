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
import com.example.drive.LocalUserDataStore
import com.example.friends.AppCallRuntime
import com.example.friends.AssignedTaskKind
import com.example.friends.BlockedUserRecord
import com.example.friends.CallSession
import com.example.friends.CallSettingsStore
import com.example.friends.CallSignal
import com.example.friends.CallStatus
import com.example.friends.CallType
import com.example.friends.CallVideoResolution
import com.example.friends.ChatCryptoManager
import com.example.friends.ChatMessageEnvelope
import com.example.friends.ChatMessageType
import com.example.friends.ChatReactionPreview
import com.example.friends.ChatThreadSummary
import com.example.friends.CommunicationPreferences
import com.example.friends.DecryptedChatMessage
import com.example.friends.DeviceMediaStorageSaver
import com.example.friends.FriendGroup
import com.example.friends.FriendRecord
import com.example.friends.FriendRepository
import com.example.friends.FriendRequest
import com.example.friends.FriendStatus
import com.example.friends.GroupChatMessage
import com.example.friends.GroupChatRepository
import com.example.friends.LiveCallController
import com.example.friends.LiveCallUiState
import com.example.friends.LocalChatHistoryStore
import com.example.friends.MediaAttachmentHelper
import com.example.friends.MediaShareQuality
import com.example.friends.MessageDeliveryStatus
import com.example.friends.OngoingCallService
import com.example.friends.PendingChatMediaCounts
import com.example.friends.PreparedMediaPayload
import com.example.friends.ServerStorageQuotaManager
import com.example.friends.StatusBgColor
import com.example.friends.StatusInteraction
import com.example.friends.StatusMediaType
import com.example.friends.StorageLimitAlert
import com.example.friends.UserDirectoryEntry
import com.example.friends.UserPresence
import com.example.friends.UserProfile
import com.example.friends.WebRtcCallManager
import com.example.notifications.BackgroundNotificationSyncWorker
import com.example.notifications.FcmTokenManager
import com.example.notifications.IncomingCallRingingService
import com.example.notifications.NotificationSettingsStore
import com.example.notifications.PushRoutingStateStore
import com.example.notifications.SocialNotificationHelper
import com.example.settings.AppSettingsStore
import com.example.settings.VaultAutoLockTimeout
import com.example.ui.theme.AppThemeAccent
import com.example.ui.theme.ThemePreferenceStore
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.retryWhen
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Date
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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

data class PendingMediaUpload(
    val id: String,
    val chatId: String,
    val messageType: ChatMessageType,
    val localUri: Uri? = null,
    val fileName: String = "",
    val caption: String = "",
    val sizeBytes: Long = 0L,
    val durationSec: Int = 0,
    val progressPercent: Int = 0,
    val timestampMillis: Long = System.currentTimeMillis()
)

data class EncryptedChatUiState(
    val friend: FriendRecord? = null,
    val chatId: String = "",
    val peerPublicKeyB64: String? = null,
    val isLoadingKey: Boolean = false,
    val isSending: Boolean = false,
    val sendingProgressText: String? = null,
    val pendingUploads: List<PendingMediaUpload> = emptyList(),
    val messages: List<DecryptedChatMessage> = emptyList(),
    val error: String? = null
)

data class GroupChatUiState(
    val group: FriendGroup? = null,
    val messages: List<GroupChatMessage> = emptyList(),
    val localFilePaths: Map<String, String> = emptyMap(),
    val isSending: Boolean = false,
    val error: String? = null
)

class FriendsViewModel(
    private val appContext: Context,
    private val repository: FriendRepository,
    private val groupRepository: GroupChatRepository,
    private val chatCrypto: ChatCryptoManager,
    private val currentUserId: String,
    private val displayNameHint: String?
) : ViewModel(), DefaultLifecycleObserver {

    private val _actionState = MutableStateFlow(FriendsActionState())
    val actionState: StateFlow<FriendsActionState> = _actionState.asStateFlow()

    private val _chatState = MutableStateFlow(EncryptedChatUiState())
    val chatState: StateFlow<EncryptedChatUiState> = _chatState.asStateFlow()

    private val _groupChatState = MutableStateFlow(GroupChatUiState())
    val groupChatState: StateFlow<GroupChatUiState> = _groupChatState.asStateFlow()

    private val _storageLimitPopup = MutableStateFlow<StorageLimitAlert?>(null)
    val storageLimitPopup: StateFlow<StorageLimitAlert?> = _storageLimitPopup.asStateFlow()

    fun dismissStorageLimitPopup() {
        _storageLimitPopup.value = null
    }

    private var chatCollectJob: Job? = null
    private var groupCollectJob: Job? = null
    private var presenceHeartbeatJob: Job? = null
    private val activeMediaUploadJobs = ConcurrentHashMap<String, Job>()
    private val _pendingUploadsByChat = MutableStateFlow<Map<String, List<PendingMediaUpload>>>(emptyMap())
    @Volatile
    private var isAppInForeground: Boolean = true

    // Notification deduplication trackers (seeded from persistent SharedPreferences)
    private var initializedChatSummaries = false
    private val lastNotifiedSummaryTimestamp = NotificationSettingsStore
        .loadLastNotifiedChatTimestamps(appContext, currentUserId)
    private var lastNotifiedCallId: String? = null

    private val _accountExpiredDeleted = MutableStateFlow(false)
    val accountExpiredDeleted: StateFlow<Boolean> = _accountExpiredDeleted.asStateFlow()

    val friends: StateFlow<List<FriendRecord>> = repository.observeFriends(currentUserId)
        .retryWhen { err, attempt ->
            handleStreamError(err, "friends")
            delay(((attempt.coerceAtMost(4) + 1) * 2_000L))
            true
        }
        .catch { err -> handleStreamError(err, "friends"); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val blockedUsers: StateFlow<List<BlockedUserRecord>> = repository.observeBlockedUsers(currentUserId)
        .catch { err -> handleStreamError(err, "blockedUsers"); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val groups: StateFlow<List<FriendGroup>> = groupRepository.observeMyGroups(currentUserId)
        .retryWhen { err, attempt ->
            handleStreamError(err, "groups")
            delay(((attempt.coerceAtMost(4) + 1) * 2_000L))
            true
        }
        .catch { err -> handleStreamError(err, "groups"); emit(emptyList()) }
        .map { list ->
            val activeId = _groupChatState.value.group?.id
            if (!activeId.isNullOrBlank()) {
                val updated = list.firstOrNull { it.id == activeId }
                if (updated != null) {
                    _groupChatState.update { it.copy(group = updated) }
                }
            }
            list
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val presences: StateFlow<Map<String, UserPresence>> = repository.observePresences(currentUserId)
        .retryWhen { err, attempt ->
            handleStreamError(err, "presences")
            delay(((attempt.coerceAtMost(4) + 1) * 2_000L))
            true
        }
        .catch { err -> handleStreamError(err, "presences"); emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    val chatSummaries: StateFlow<Map<String, ChatThreadSummary>> = repository.observeChatSummaries(currentUserId)
        .map { list -> list.associateBy { it.chatId.ifBlank { it.id } } }
        .catch { err -> handleStreamError(err, "chatSummaries"); emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    private val chatReadPrefs = appContext.getSharedPreferences("chat_read_markers_prefs", Context.MODE_PRIVATE)
    private val _localChatReadMarkers = MutableStateFlow<Map<String, Long>>(loadLocalChatReadMarkers())

    private fun loadLocalChatReadMarkers(): Map<String, Long> {
        val prefix = "read_${currentUserId}_"
        return chatReadPrefs.all.mapNotNull { (k, v) ->
            if (k.startsWith(prefix) && v is Long) {
                k.removePrefix(prefix) to v
            } else {
                null
            }
        }.toMap()
    }

    private fun recordLocalChatRead(chatId: String, timestampMillis: Long) {
        val prev = _localChatReadMarkers.value[chatId] ?: 0L
        if (timestampMillis <= prev) return
        chatReadPrefs.edit().putLong("read_${currentUserId}_$chatId", timestampMillis).apply()
        _localChatReadMarkers.update { it + (chatId to timestampMillis) }
    }

    private val serverChatReadMarkers: StateFlow<Map<String, Long>?> = repository.observeChatReadMarkers(currentUserId)
        .map<Map<String, Long>, Map<String, Long>?> { markers ->
            markers.forEach { (chatId, ts) -> recordLocalChatRead(chatId, ts) }
            markers
        }
        .retryWhen { err, attempt ->
            handleStreamError(err, "chatReadMarkers")
            delay(((attempt.coerceAtMost(4) + 1) * 2_000L))
            true
        }
        .catch { err -> handleStreamError(err, "chatReadMarkers"); emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    private val _lastMessagePreviews = MutableStateFlow<Map<String, String>>(emptyMap())
    val lastMessagePreviews: StateFlow<Map<String, String>> = _lastMessagePreviews.asStateFlow()
    private val _lastReactionPreviews = MutableStateFlow<Map<String, ChatReactionPreview>>(emptyMap())
    val lastReactionPreviews: StateFlow<Map<String, ChatReactionPreview>> = _lastReactionPreviews.asStateFlow()
    private val lastPreviewTimestampCache = mutableMapOf<String, Long>()
    private val peerPublicKeyCache = mutableMapOf<String, String>()
    private val _myPublicKeyReady = MutableStateFlow<String?>(null)

    /**
     * Distinct friend UIDs that currently have unread messages addressed to this user.
     * Waits for initial read-marker hydration and merges persisted local markers so
     * already-read chats never briefly flash as unread on app open.
     */
    val unreadFriendUids: StateFlow<Set<String>> = combine(
        friends,
        chatSummaries,
        serverChatReadMarkers,
        _localChatReadMarkers,
        _chatState
    ) { friendList, summaries, serverMarkers, localMarkers, activeChat ->
        if (serverMarkers == null) return@combine emptySet()
        val openFriendUid = activeChat.friend?.friendUid
        friendList.mapNotNull { friend ->
            if (friend.friendUid == openFriendUid) return@mapNotNull null
            val chatId = ChatCryptoManager.computeChatId(currentUserId, friend.friendUid)
            val summary = summaries[chatId] ?: return@mapNotNull null
            val lastRead = maxOf(serverMarkers[chatId] ?: 0L, localMarkers[chatId] ?: 0L)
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

    val statuses: StateFlow<List<FriendStatus>> = repository.observeStatuses(currentUserId)
        .retryWhen { err, attempt ->
            handleStreamError(err, "statuses")
            delay(((attempt.coerceAtMost(4) + 1) * 2_000L))
            true
        }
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

    private val _callVideoResolution = MutableStateFlow(CallSettingsStore.loadVideoResolution(appContext))
    val callVideoResolution: StateFlow<CallVideoResolution> = _callVideoResolution.asStateFlow()

    private val _communicationPreferences = MutableStateFlow(
        CallSettingsStore.loadCommunicationPreferences(appContext)
    )
    val communicationPreferences: StateFlow<CommunicationPreferences> =
        _communicationPreferences.asStateFlow()

    val calls: StateFlow<List<CallSession>> = AppCallRuntime.calls
    val activeOrIncomingCall: StateFlow<CallSession?> = AppCallRuntime.activeOrIncomingCall
    val liveCallState: StateFlow<LiveCallUiState> = AppCallRuntime.liveCallState
    val activeWebRtcManager: StateFlow<WebRtcCallManager?> = AppCallRuntime.activeWebRtcManager

    init {
        SocialNotificationHelper.ensureChannels(appContext)
        PushRoutingStateStore.setActiveSignedInUid(appContext, currentUserId)
        BackgroundNotificationSyncWorker.schedule(appContext)
        AppCallRuntime.ensureBound(
            context = appContext,
            userId = currentUserId,
            getPreferredVideoResolution = { _callVideoResolution.value },
            onFeedback = { msg -> _actionState.update { it.copy(message = msg, error = null) } }
        )
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        ensureProfile()
        startCallMediaSettingsObserver()
        startAccountPreferencesObserver()
        startAcceptedOutgoingRequestsObserver()
        startPresenceEngine()
        startNotificationObservers()
        startLastMessagePreviewObserver()
        viewModelScope.launch(Dispatchers.IO) {
            FcmTokenManager.syncCurrentTokenForSignedInUser(appContext)
        }
        viewModelScope.launch {
            blockedUsers.collect { latestBlocked ->
                PushRoutingStateStore.updateBlockedUids(
                    appContext,
                    currentUserId,
                    latestBlocked.map { it.blockedUid }.toSet()
                )
            }
        }
    }

    private fun startCallMediaSettingsObserver() {
        viewModelScope.launch {
            var migratedLocalOnce = false
            repository.observeCallMediaSettings(currentUserId)
                .retryWhen { err, attempt ->
                    handleStreamError(err, "callMediaSettings")
                    delay(((attempt.coerceAtMost(4) + 1) * 2_000L))
                    true
                }
                .catch { err -> handleStreamError(err, "callMediaSettings") }
                .collect { remote ->
                    if (remote == null) {
                        if (!migratedLocalOnce) {
                            migratedLocalOnce = true
                            val curApp = AppSettingsStore.settingsFlow.value
                            persistCallMediaSettingsToServer(
                                videoResolution = _callVideoResolution.value,
                                communicationPreferences = _communicationPreferences.value,
                                dataSaverEnabled = curApp.dataSaverEnabled
                            )
                        }
                        return@collect
                    }
                    migratedLocalOnce = true
                    val remoteRes = CallVideoResolution.fromRaw(remote.videoResolution)
                    val remoteComm = CommunicationPreferences(
                        noiseCancellationDefault = remote.noiseCancellationDefault,
                        startAudioOnSpeaker = remote.startAudioOnSpeaker,
                        startVideoWithCameraEnabled = _communicationPreferences.value.startVideoWithCameraEnabled,
                        allowIncomingCalls = remote.allowIncomingCalls,
                        vibrateOnIncomingCall = remote.vibrateOnIncomingCall
                    )
                    if (_callVideoResolution.value != remoteRes) {
                        _callVideoResolution.value = remoteRes
                        CallSettingsStore.saveVideoResolution(appContext, remoteRes)
                        AppCallRuntime.updateVideoResolution(remoteRes)
                    }
                    if (_communicationPreferences.value != remoteComm) {
                        _communicationPreferences.value = remoteComm
                        CallSettingsStore.saveCommunicationPreferences(appContext, remoteComm)
                    }
                }
        }
    }

    private fun persistCallMediaSettingsToServer(
        videoResolution: CallVideoResolution,
        communicationPreferences: CommunicationPreferences,
        dataSaverEnabled: Boolean
    ) {
        viewModelScope.launch {
            repository.saveCallMediaSettings(
                videoResolution = videoResolution,
                communicationPreferences = communicationPreferences,
                dataSaverEnabled = dataSaverEnabled
            )
        }
    }

    private fun startAccountPreferencesObserver() {
        viewModelScope.launch {
            var migratedLocalOnce = false
            repository.observeAccountPreferences(currentUserId)
                .retryWhen { err, attempt ->
                    handleStreamError(err, "accountPreferences")
                    delay(((attempt.coerceAtMost(4) + 1) * 2_000L))
                    true
                }
                .catch { err -> handleStreamError(err, "accountPreferences") }
                .collect { remote ->
                    if (remote == null) {
                        if (!migratedLocalOnce) {
                            migratedLocalOnce = true
                            val curApp = AppSettingsStore.settingsFlow.value
                            syncAccountPreferencesToServer(
                                readReceiptsEnabled = curApp.readReceiptsEnabled,
                                vaultAutoLockTimeout = curApp.vaultAutoLockTimeout
                            )
                        }
                        return@collect
                    }
                    migratedLocalOnce = true
                    val remoteVault = VaultAutoLockTimeout.fromRaw(remote.vaultAutoLockTimeout)
                    val curApp = AppSettingsStore.settingsFlow.value
                    if (
                        curApp.readReceiptsEnabled != remote.readReceiptsEnabled ||
                        curApp.vaultAutoLockTimeout != remoteVault
                    ) {
                        AppSettingsStore.update(appContext) { cur ->
                            cur.copy(
                                readReceiptsEnabled = remote.readReceiptsEnabled,
                                vaultAutoLockTimeout = remoteVault
                            )
                        }
                    }
                }
        }
    }

    fun syncAccountPreferencesToServer(
        readReceiptsEnabled: Boolean,
        vaultAutoLockTimeout: VaultAutoLockTimeout
    ) {
        viewModelScope.launch {
            repository.saveAccountPreferences(
                readReceiptsEnabled = readReceiptsEnabled,
                vaultAutoLockTimeout = vaultAutoLockTimeout.name
            )
        }
    }

    private fun startAcceptedOutgoingRequestsObserver() {
        viewModelScope.launch {
            repository.observeAcceptedOutgoingRequests(currentUserId)
                .retryWhen { err, attempt ->
                    handleStreamError(err, "acceptedOutgoingRequests")
                    delay(((attempt.coerceAtMost(4) + 1) * 2_000L))
                    true
                }
                .catch { err -> handleStreamError(err, "acceptedOutgoingRequests") }
                .collect { acceptedList ->
                    acceptedList.forEach { req ->
                        launch {
                            var saved = true
                            if (req.toUid.isNotBlank() && req.toUid != currentUserId) {
                                saved = repository.upsertFriend(
                                    FriendRecord(
                                        id = req.toUid,
                                        friendUid = req.toUid,
                                        friendHandle = req.toHandle,
                                        friendName = req.toName.ifBlank { "Chat" }
                                    )
                                ).isSuccess
                            }
                            if (saved && req.id.isNotBlank()) {
                                repository.cancelOrDeleteFriendRequest(req.id)
                            }
                        }
                    }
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

    suspend fun setPresenceOfflineBeforeSignOut(timeoutMillis: Long = 450L): Boolean {
        return withContext(NonCancellable) {
            isAppInForeground = false
            val profile = _actionState.value.profile
            val friendUids = friends.value.map { it.friendUid }
            withTimeoutOrNull(timeoutMillis) {
                runCatching {
                    repository.publishPresence(
                        online = false,
                        showOnlineStatus = profile?.showOnlineStatus ?: true,
                        displayName = profile?.displayName,
                        handle = profile?.handle,
                        chatPublicKey = profile?.chatPublicKey?.takeIf { it.isNotBlank() } ?: _myPublicKeyReady.value,
                        friendUids = friendUids
                    )
                }.isSuccess
            } ?: false
        }
    }

    /**
     * Immediately purges in-memory session state, active call runtime, ringing service,
     * and local push-routing markers so offline logout completes instantaneously without
     * exposing any previous user's information.
     */
    fun clearSessionStateImmediatelyForLogout() {
        isAppInForeground = false
        presenceHeartbeatJob?.cancel()
        presenceHeartbeatJob = null
        chatCollectJob?.cancel()
        chatCollectJob = null
        activeMediaUploadJobs.values.forEach { it.cancel() }
        activeMediaUploadJobs.clear()
        _pendingUploadsByChat.value = emptyMap()
        _chatState.value = EncryptedChatUiState()
        _lastMessagePreviews.value = emptyMap()
        _lastReactionPreviews.value = emptyMap()
        _actionState.value = FriendsActionState()
        PushRoutingStateStore.clearSessionRoutingStateOnLogout(appContext)
        BackgroundNotificationSyncWorker.cancel(appContext)
        IncomingCallRingingService.stopRinging(appContext)
        SocialNotificationHelper.cancelAllSocialNotifications(appContext)
        AppCallRuntime.releaseForSignOut()
    }

    private fun startPresenceEngine() {
        // Republish whenever friend list changes so new friends can see our presence, avatar, and live display name
        viewModelScope.launch {
            friends.collect { latestFriends ->
                PushRoutingStateStore.updateFriendUids(
                    appContext,
                    currentUserId,
                    latestFriends.map { it.friendUid }.toSet()
                )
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
                // Keep all active 24-hour statuses visible to every friend (including newly added friends)
                launch {
                    repository.syncActiveStatusViewers(
                        authorUid = currentUserId,
                        friendUids = latestFriends.map { it.friendUid }
                    )
                }
            }
        }
        // Keep peer public keys & migrated 8-digit handles automatically synced from real-time presence
        viewModelScope.launch {
            presences.collect { presenceMap ->
                val currentFriends = friends.value
                presenceMap.forEach { (uid, presence) ->
                    if (uid == currentUserId) return@forEach
                    val liveKey = presence.chatPublicKey?.takeIf { it.isNotBlank() }
                    if (liveKey != null) {
                        peerPublicKeyCache[uid] = liveKey
                        chatCrypto.cachePeerPublicKey(uid, liveKey)
                        val activeChat = _chatState.value
                        if (activeChat.friend?.friendUid == uid && activeChat.peerPublicKeyB64 != liveKey) {
                            _chatState.update { it.copy(peerPublicKeyB64 = liveKey, isLoadingKey = false) }
                        }
                    }
                    val liveHandle = presence.handle?.trim()?.takeIf { it.isNotBlank() }
                    if (liveHandle != null) {
                        val existingFriend = currentFriends.firstOrNull { it.friendUid == uid }
                        if (existingFriend != null && existingFriend.friendHandle != liveHandle) {
                            launch {
                                repository.updateFriendHandle(uid, liveHandle)
                            }
                        }
                    }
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

    private suspend fun resolvePeerPublicKey(friend: FriendRecord): String? {
        val uid = friend.friendUid
        if (uid.isBlank()) return null

        // 1. Live in-memory presence (keyed by immutable UID — always current even after handle migration!)
        presences.value[uid]?.chatPublicKey?.takeIf { it.isNotBlank() }?.let { liveKey ->
            peerPublicKeyCache[uid] = liveKey
            chatCrypto.cachePeerPublicKey(uid, liveKey)
            return liveKey
        }

        // 2. In-memory session cache
        peerPublicKeyCache[uid]?.takeIf { it.isNotBlank() }?.let { return it }

        // 3. Direct UID lookup on user_presence/{friendUid} (never breaks when handle migrates!)
        val directPresence = repository.fetchUserPresence(uid)
        directPresence?.handle?.trim()?.takeIf { it.isNotBlank() && it != friend.friendHandle }?.let { newHandle ->
            repository.updateFriendHandle(uid, newHandle)
        }
        directPresence?.chatPublicKey?.takeIf { it.isNotBlank() }?.let { key ->
            peerPublicKeyCache[uid] = key
            chatCrypto.cachePeerPublicKey(uid, key)
            return key
        }

        // 4. Lookup via trusted server-side 8-digit publicId service
        if (com.example.friends.AccountIdentityValidator.isValidPublicId(friend.friendHandle)) {
            val dirEntry = repository.lookupUserByPublicId(friend.friendHandle).getOrNull()
            dirEntry?.chatPublicKey?.takeIf { it.isNotBlank() }?.let { key ->
                peerPublicKeyCache[uid] = key
                chatCrypto.cachePeerPublicKey(uid, key)
                return key
            }
        }

        // 5. Persistent on-device cache from previous sessions
        return chatCrypto.getCachedPeerPublicKey(uid)?.also { cached ->
            peerPublicKeyCache[uid] = cached
        }
    }

    private suspend fun publishCurrentPresence(online: Boolean) {
        val profile = _actionState.value.profile ?: return
        val friendUids = friends.value.map { it.friendUid }
        val resolvedKey = profile.chatPublicKey?.takeIf { it.isNotBlank() }
            ?: _myPublicKeyReady.value
        repository.publishPresence(
            online = online,
            showOnlineStatus = profile.showOnlineStatus,
            displayName = profile.displayName,
            handle = profile.handle,
            chatPublicKey = resolvedKey,
            friendUids = friendUids
        )
    }

    private fun startLastMessagePreviewObserver() {
        viewModelScope.launch {
            combine(friends, chatSummaries) { friendList, summaries ->
                friendList to summaries
            }.collect { (friendList, summaries) ->
                friendList.forEach { friend ->
                    val chatId = ChatCryptoManager.computeChatId(currentUserId, friend.friendUid)

                    // Seed preview and latest reaction activity from persistent local chat backup if not yet populated
                    if (!_lastMessagePreviews.value.containsKey(chatId)) {
                        val localPreview = withContext(Dispatchers.IO) {
                            LocalChatHistoryStore.getLastMessagePreview(appContext, currentUserId, chatId)
                        }
                        if (!localPreview.isNullOrBlank()) {
                            _lastMessagePreviews.update { it + (chatId to localPreview) }
                        }
                    }
                    if (!_lastReactionPreviews.value.containsKey(chatId)) {
                        val savedReaction = withContext(Dispatchers.IO) {
                            LocalChatHistoryStore.getReactionPreview(appContext, currentUserId, chatId)
                        }
                        if (savedReaction != null) {
                            _lastReactionPreviews.update { it + (chatId to savedReaction) }
                        }
                    }

                    val summary = summaries[chatId] ?: return@forEach
                    if (summary.lastMessageAtMillis <= 0L) return@forEach

                    // Keep local delivery statuses synced with peer receipts for outside chat ticks
                    val peerDelivered = summary.peerDeliveredAtMillis(currentUserId)
                    val peerRead = summary.peerReadAtMillis(currentUserId)
                    if (peerDelivered > 0L || peerRead > 0L) {
                        launch(Dispatchers.IO) {
                            LocalChatHistoryStore.updateDeliveryStatusesFromReceipts(
                                context = appContext,
                                userId = currentUserId,
                                chatId = chatId,
                                peerDeliveredAtMillis = peerDelivered,
                                peerReadAtMillis = peerRead,
                                stillPendingServerIds = emptySet()
                            )
                        }
                    }

                    if (lastPreviewTimestampCache[chatId] == summary.lastMessageAtMillis) {
                        return@forEach
                    }
                    lastPreviewTimestampCache[chatId] = summary.lastMessageAtMillis

                    // Background relay delivery: pull any pending incoming text/emoji/symbol messages
                    // into persistent local backup, update delivered receipt, and delete them from server.
                    launch {
                        val pending = repository.fetchPendingMessagesForChat(chatId, currentUserId)
                        val now = System.currentTimeMillis()
                        val peerKey = resolvePeerPublicKey(friend)

                        var maxDeliveredIncomingTs = 0L
                        var latestTextPreview: String? = null

                        for (msg in pending.sortedBy { it.createdAt?.seconds ?: 0L }) {
                            val msgTs = (msg.createdAt?.seconds ?: (now / 1000L)) * 1000L
                            val isDeleted = msg.deletedForEveryone ||
                                msg.ciphertext == FriendRepository.DELETED_FOR_EVERYONE_SENTINEL
                            val msgType = if (isDeleted) ChatMessageType.TEXT else ChatMessageType.fromRaw(msg.messageType)

                            // Auto-expire undownloaded media older than 5 hours
                            if (msgType != ChatMessageType.TEXT &&
                                (now - msgTs) >= ServerStorageQuotaManager.CHAT_PENDING_EXPIRY_MILLIS
                            ) {
                                repository.deleteMessageAndChunks(chatId, msg.id, currentUserId)
                                continue
                            }

                            if (msg.senderUid != currentUserId && !isDeleted) {
                                // Wait for keys to finish syncing before pulling/deleting encrypted messages
                                if (peerKey.isNullOrBlank()) {
                                    continue
                                }
                                val plain = chatCrypto.decryptMessage(
                                    chatId = chatId,
                                    peerPublicKeyB64 = peerKey,
                                    ciphertextB64 = msg.ciphertext,
                                    encryptionMode = msg.encryptionMode
                                )
                                val decryptedOk = !ChatCryptoManager.isDecryptionFailurePlaceholder(plain)
                                if (!decryptedOk && msgType == ChatMessageType.TEXT) {
                                    // NEVER delete a server message or cache an error placeholder when decryption failed!
                                    continue
                                }
                                val decodedEnv = ChatMessageEnvelope.decode(plain)
                                if (decodedEnv is ChatMessageEnvelope.Decoded.Reaction) {
                                    val updatedReaction = withContext(Dispatchers.IO) {
                                        LocalChatHistoryStore.updateMessageReaction(
                                            context = appContext,
                                            userId = currentUserId,
                                            chatId = chatId,
                                            targetMessageId = decodedEnv.targetMessageId,
                                            reactorUid = msg.senderUid,
                                            emoji = decodedEnv.emoji,
                                            reactionTimestampMillis = maxOf(msgTs, summary.lastMessageAtMillis)
                                        )
                                    }
                                    _lastReactionPreviews.update { map ->
                                        if (updatedReaction != null) map + (chatId to updatedReaction) else map - chatId
                                    }
                                    repository.deleteMessageAndChunks(chatId, msg.id, currentUserId)
                                    continue
                                }
                                val envMsg = decodedEnv as ChatMessageEnvelope.Decoded.Message
                                val decMsg = DecryptedChatMessage(
                                    id = msg.id,
                                    chatId = chatId,
                                    senderUid = msg.senderUid,
                                    senderName = msg.senderName,
                                    plaintext = envMsg.text,
                                    encryptionMode = msg.encryptionMode,
                                    messageType = msgType,
                                    attachmentName = msg.attachmentName,
                                    attachmentMimeType = msg.attachmentMimeType,
                                    attachmentSizeBytes = msg.attachmentSizeBytes,
                                    attachmentDurationSec = msg.attachmentDurationSec,
                                    attachmentChunkCount = msg.attachmentChunkCount,
                                    inlineMediaCiphertext = msg.inlineMediaCiphertext,
                                    deletedForEveryone = false,
                                    timestampMillis = msgTs,
                                    isMine = false,
                                    deliveryStatus = MessageDeliveryStatus.DELIVERED,
                                    isForwarded = envMsg.isForwarded,
                                    replyToId = envMsg.replyToId,
                                    replyToSender = envMsg.replyToSender,
                                    replyToPreview = envMsg.replyToPreview
                                )
                                withContext(Dispatchers.IO) {
                                    LocalChatHistoryStore.upsertMessage(appContext, currentUserId, decMsg)
                                }
                                if (msgType == ChatMessageType.TEXT && decryptedOk) {
                                    val cleaned = envMsg.text.replace(Regex("\\s+"), " ").trim()
                                    if (cleaned.isNotEmpty()) {
                                        latestTextPreview = cleaned
                                    }
                                    if (msgTs > maxDeliveredIncomingTs) maxDeliveredIncomingTs = msgTs
                                    // Text/emoji/symbols: delete from server immediately upon verified receipt!
                                    repository.deleteMessageAndChunks(chatId, msg.id, currentUserId)
                                }
                            } else if (msgType == ChatMessageType.TEXT && !isDeleted && !peerKey.isNullOrBlank()) {
                                val plain = chatCrypto.decryptMessage(
                                    chatId = chatId,
                                    peerPublicKeyB64 = peerKey,
                                    ciphertextB64 = msg.ciphertext,
                                    encryptionMode = msg.encryptionMode
                                )
                                val decodedEnv = ChatMessageEnvelope.decode(plain)
                                if (decodedEnv is ChatMessageEnvelope.Decoded.Message) {
                                    val cleaned = decodedEnv.text.replace(Regex("\\s+"), " ").trim()
                                    if (cleaned.isNotEmpty() && !ChatCryptoManager.isDecryptionFailurePlaceholder(cleaned)) {
                                        latestTextPreview = cleaned
                                    }
                                }
                            }
                        }

                        if (maxDeliveredIncomingTs > 0L) {
                            repository.updateChatDeliveryAndReadReceipts(
                                chatId = chatId,
                                peerUid = friend.friendUid,
                                deliveredAtMillis = maxDeliveredIncomingTs
                            )
                        }

                        val resolvedPreview = latestTextPreview ?: withContext(Dispatchers.IO) {
                            LocalChatHistoryStore.getLastMessagePreview(appContext, currentUserId, chatId)
                        }
                        if (!resolvedPreview.isNullOrBlank()) {
                            _lastMessagePreviews.update { it + (chatId to resolvedPreview) }
                        }
                        val refreshedReaction = withContext(Dispatchers.IO) {
                            LocalChatHistoryStore.getReactionPreview(appContext, currentUserId, chatId)
                        }
                        _lastReactionPreviews.update { map ->
                            if (refreshedReaction != null) map + (chatId to refreshedReaction) else map - chatId
                        }
                    }
                }
            }
        }
    }

    private fun startNotificationObservers() {
        // Incoming call notifications (deduplicated with FCM push via PushRoutingStateStore)
        viewModelScope.launch {
            activeOrIncomingCall.collect { liveCall ->
                if (liveCall != null && liveCall.calleeUid == currentUserId && liveCall.statusEnum == CallStatus.RINGING) {
                    val isBlocked = blockedUsers.value.any { it.blockedUid == liveCall.callerUid }
                    val comm = _communicationPreferences.value
                    val notif = NotificationSettingsStore.load(appContext)
                    if (!isBlocked && notif.incomingCallAlerts && comm.allowIncomingCalls &&
                        !PushRoutingStateStore.isCallTerminated(appContext, liveCall.id)
                    ) {
                        if (lastNotifiedCallId != liveCall.id &&
                            PushRoutingStateStore.markIncomingCallNotifiedIfNew(appContext, liveCall.id)
                        ) {
                            lastNotifiedCallId = liveCall.id
                            val isUnknown = friends.value.none { it.friendUid == liveCall.callerUid }
                            SocialNotificationHelper.showIncomingCallNotification(
                                context = appContext,
                                callId = liveCall.id,
                                callerName = liveCall.callerName,
                                callType = liveCall.callTypeEnum,
                                callerUid = liveCall.callerUid,
                                isUnknownCaller = isUnknown
                            )
                        }
                    }
                } else {
                    lastNotifiedCallId?.let { prevId ->
                        SocialNotificationHelper.cancelCallNotification(appContext, prevId)
                        IncomingCallRingingService.stopRinging(appContext)
                        lastNotifiedCallId = null
                    }
                }
            }
        }

        // Incoming chat message notifications:
        // Collect directly from Firestore (not the StateFlow with an initial emptyMap) and coordinate
        // with PushRoutingStateStore so FCM + live Firestore never post duplicate notifications.
        viewModelScope.launch {
            repository.observeChatSummaries(currentUserId)
                .catch { err -> handleStreamError(err, "chatSummaryNotifications") }
                .collect { summaryList ->
                    val summaryMap = summaryList.associateBy { it.chatId.ifBlank { it.id } }
                    if (!initializedChatSummaries) {
                        initializedChatSummaries = true
                        var changed = false
                        summaryMap.forEach { (chatId, summary) ->
                            val existing = lastNotifiedSummaryTimestamp[chatId] ?: 0L
                            if (summary.lastMessageAtMillis > existing) {
                                lastNotifiedSummaryTimestamp[chatId] = summary.lastMessageAtMillis
                                changed = true
                            }
                        }
                        if (changed) {
                            NotificationSettingsStore.saveLastNotifiedChatTimestamps(
                                appContext,
                                currentUserId,
                                lastNotifiedSummaryTimestamp
                            )
                        }
                        return@collect
                    }
                    val openChatId = _chatState.value.chatId
                    val blockedUidSet = blockedUsers.value.map { it.blockedUid }.toSet()
                    val serverMarkers = serverChatReadMarkers.value.orEmpty()
                    val localMarkers = _localChatReadMarkers.value
                    var persistedUpdates: MutableMap<String, Long>? = null
                    summaryMap.forEach { (chatId, summary) ->
                        val prevSeen = lastNotifiedSummaryTimestamp[chatId] ?: 0L
                        if (summary.lastMessageAtMillis > prevSeen) {
                            lastNotifiedSummaryTimestamp[chatId] = summary.lastMessageAtMillis
                            (persistedUpdates ?: mutableMapOf<String, Long>().also { persistedUpdates = it })[chatId] =
                                summary.lastMessageAtMillis
                            val lastRead = maxOf(serverMarkers[chatId] ?: 0L, localMarkers[chatId] ?: 0L)
                            val fromOther = summary.lastMessageSenderUid.isNotBlank() &&
                                summary.lastMessageSenderUid != currentUserId
                            val isBlockedSender = summary.lastMessageSenderUid in blockedUidSet
                            val isOpenNow = chatId == openChatId && isAppInForeground
                            if (fromOther && !isBlockedSender && !isOpenNow && summary.lastMessageAtMillis > lastRead) {
                                val shouldNotify = PushRoutingStateStore.markMessageNotifiedIfNew(
                                    context = appContext,
                                    userId = currentUserId,
                                    chatId = chatId,
                                    messageId = null,
                                    timestampMillis = summary.lastMessageAtMillis
                                )
                                if (shouldNotify) {
                                    SocialNotificationHelper.showChatMessageNotification(
                                        context = appContext,
                                        friendUid = summary.lastMessageSenderUid,
                                        senderName = summary.lastMessageSenderName.ifBlank { "Chat" },
                                        messageType = summary.lastMessageType,
                                        chatId = chatId
                                    )
                                }
                            }
                        }
                    }
                    persistedUpdates?.let { updates ->
                        NotificationSettingsStore.saveLastNotifiedChatTimestamps(
                            appContext,
                            currentUserId,
                            updates
                        )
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
            if (!myPublicKey.isNullOrBlank()) {
                _myPublicKeyReady.value = myPublicKey
            }
            var profileResult = repository.ensureUserProfile(displayNameHint, myPublicKey)
            if (profileResult.isFailure) {
                delay(1500L)
                profileResult = repository.ensureUserProfile(displayNameHint, myPublicKey)
            }
            profileResult
                .onSuccess { rawProfile ->
                    val scheduledDeleteAt = rawProfile.deletionScheduledAtMillis ?: 0L
                    if (scheduledDeleteAt > 0L) {
                        val now = System.currentTimeMillis()
                        if (now >= scheduledDeleteAt) {
                            withContext(NonCancellable) {
                                LocalUserDataStore.clearAllLocalUserData(appContext, currentUserId)
                                repository.permanentlyDeleteAccountData(rawProfile.handle)
                                runCatching { Firebase.auth.currentUser?.delete()?.await() }
                            }
                            _actionState.update { it.copy(isLoadingProfile = false) }
                            _accountExpiredDeleted.value = true
                            return@onSuccess
                        } else {
                            repository.cancelScheduledAccountDeletion()
                        }
                    }

                    // Attach local-only profile avatar (never stored on Firebase server)
                    val localAvatar = withContext(Dispatchers.IO) {
                        val existingLocal = LocalUserDataStore.loadAvatar(appContext, currentUserId)
                        if (existingLocal != null) {
                            existingLocal
                        } else {
                            val legacyServerAvatar = rawProfile.avatarBase64?.takeIf { it.isNotBlank() }
                            if (legacyServerAvatar != null) {
                                LocalUserDataStore.saveAvatar(appContext, currentUserId, legacyServerAvatar)
                            }
                            legacyServerAvatar
                        }
                    }
                    // Preserve any legacy theme accent locally before purging it from server
                    rawProfile.themeAccent?.takeIf { it.isNotBlank() }?.let { accentKey ->
                        ThemePreferenceStore.saveAccent(appContext, AppThemeAccent.fromKey(accentKey))
                    }

                    val profile = rawProfile.copy(
                        avatarBase64 = localAvatar,
                        themeAccent = ThemePreferenceStore.loadAccent(appContext).name,
                        deletionScheduledAtMillis = 0L
                    )
                    _actionState.update {
                        it.copy(
                            profile = profile,
                            isLoadingProfile = false,
                            message = if (scheduledDeleteAt > 0L) {
                                "Welcome back! Your scheduled account deletion has been cancelled."
                            } else {
                                it.message
                            }
                        )
                    }
                    publishCurrentPresence(online = isAppInForeground)

                    // Seamlessly upload any legacy device-local contacts to the Firestore server
                    // and strip legacy Drive-only fields (avatarBase64, themeAccent) from server docs.
                    launch(Dispatchers.IO) {
                        val legacyLocalFriends = LocalUserDataStore.getFriends(appContext, currentUserId)
                        if (legacyLocalFriends.isNotEmpty()) {
                            repository.upsertFriendsBatch(legacyLocalFriends)
                                .onSuccess {
                                    LocalUserDataStore.clearLocalFriends(appContext, currentUserId)
                                }
                        }
                        repository.migrateAndPurgeDriveBackedDataFromServer(
                            userId = currentUserId,
                            handle = profile.handle,
                            onLegacyAvatarFound = { legacyB64 ->
                                if (LocalUserDataStore.loadAvatar(appContext, currentUserId).isNullOrBlank()) {
                                    LocalUserDataStore.saveAvatar(appContext, currentUserId, legacyB64)
                                    _actionState.update { st ->
                                        st.copy(profile = st.profile?.copy(avatarBase64 = legacyB64))
                                    }
                                }
                            }
                        )
                        LocalUserDataStore.markServerPurgeCompleted(appContext, currentUserId)
                    }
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
                        it.copy(error = err.localizedMessage ?: "Couldn't update chat nickname")
                    }
                }
        }
    }

    fun clearFriendNickname(friendUid: String) {
        viewModelScope.launch {
            repository.renameFriend(friendUid, "")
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
                        it.copy(error = err.localizedMessage ?: "Couldn't reset chat nickname")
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
                    withContext(Dispatchers.IO) {
                        LocalUserDataStore.saveAvatar(appContext, currentUserId, normalized)
                    }
                    val updated = currentProfile.copy(avatarBase64 = normalized)
                    _actionState.update {
                        it.copy(
                            profile = updated,
                            isUpdatingProfile = false,
                            message = if (normalized == null) "Profile photo removed" else "Profile photo updated"
                        )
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
    }

    fun updateSearchQuery(query: String) {
        _actionState.update {
            it.copy(searchQuery = query.uppercase(), searchNotFound = false, error = null)
        }
    }

    fun searchByUniqueId() {
        val raw = _actionState.value.searchQuery.trim()
        if (raw.isEmpty()) return
        if (!com.example.friends.AccountIdentityValidator.isValidPublicId(raw)) {
            _actionState.update {
                it.copy(
                    isSearching = false,
                    searchResult = null,
                    searchNotFound = true,
                    error = null
                )
            }
            return
        }
        viewModelScope.launch {
            _actionState.update {
                it.copy(isSearching = true, searchResult = null, searchNotFound = false, error = null)
            }
            repository.lookupUserByPublicId(raw)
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
        if (friends.value.any { it.friendUid == target.uid }) {
            _actionState.update {
                it.copy(
                    error = "${target.displayName.ifBlank { target.handle }} is already in your Chats."
                )
            }
            return
        }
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
        viewModelScope.launch {
            repository.acceptFriendRequest(request)
                .onSuccess {
                    _actionState.update { it.copy(message = "Added ${request.fromName} to Chats") }
                    launch {
                        val updatedUids = (friends.value.map { it.friendUid } + request.fromUid).distinct()
                        repository.syncActiveStatusViewers(currentUserId, updatedUids)
                    }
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
        val currentPresences = presences.value
        viewModelScope.launch {
            if (_chatState.value.friend?.friendUid in uids) {
                closeEncryptedChat()
            }
            repository.removeFriends(uids)
                .onSuccess {
                    val label = if (targets.size == 1) {
                        targets.first().resolvedDisplayName(currentPresences[targets.first().friendUid])
                    } else {
                        "${targets.size} chats"
                    }
                    _actionState.update { it.copy(message = "Deleted $label", error = null) }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(error = err.localizedMessage ?: "Couldn't delete selected chats")
                    }
                }
        }
    }

    fun blockFriends(targets: List<FriendRecord>) {
        if (targets.isEmpty()) return
        val distinctTargets = targets.distinctBy { it.friendUid }
        val uids = distinctTargets.map { it.friendUid }.toSet()
        val currentPresences = presences.value
        viewModelScope.launch {
            if (_chatState.value.friend?.friendUid in uids) {
                closeEncryptedChat()
            }
            repository.blockUsers(distinctTargets)
                .onSuccess {
                    val label = if (distinctTargets.size == 1) {
                        val first = distinctTargets.first()
                        first.resolvedDisplayName(currentPresences[first.friendUid])
                    } else {
                        "${distinctTargets.size} users"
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

    // --- END-TO-END ENCRYPTED CHAT (TEXT + AUDIO/VIDEO/IMAGE/DOCX + FORWARD + DUAL DELETE) ---

    fun openEncryptedChatByUid(friendUid: String) {
        val match = friends.value.firstOrNull { it.friendUid == friendUid }
        if (match != null) {
            openEncryptedChat(match)
        }
    }

    fun openEncryptedChat(friend: FriendRecord) {
        val chatId = ChatCryptoManager.computeChatId(currentUserId, friend.friendUid)
        PushRoutingStateStore.foregroundActiveChatId = chatId
        SocialNotificationHelper.cancelChatNotification(appContext, friend.friendUid)
        val openedAt = maxOf(
            System.currentTimeMillis(),
            chatSummaries.value[chatId]?.lastMessageAtMillis ?: 0L
        )
        val prevNotified = lastNotifiedSummaryTimestamp[chatId] ?: 0L
        if (openedAt > prevNotified) {
            lastNotifiedSummaryTimestamp[chatId] = openedAt
            NotificationSettingsStore.markChatNotifiedUpTo(appContext, currentUserId, chatId, openedAt)
        }
        recordLocalChatRead(chatId, openedAt)

        // If this exact chat is already open, preserve its live messages/state without resetting!
        val existingState = _chatState.value
        if (existingState.friend?.friendUid == friend.friendUid && existingState.chatId == chatId) {
            _chatState.update {
                it.copy(
                    friend = friend,
                    pendingUploads = _pendingUploadsByChat.value[chatId].orEmpty()
                )
            }
            return
        }

        chatCollectJob?.cancel()

        // Immediately resolve best locally-known peer key & local chat backup so chat opens instantaneously (never stuck on loading!)
        val immediateKey = presences.value[friend.friendUid]?.chatPublicKey?.takeIf { it.isNotBlank() }
            ?: peerPublicKeyCache[friend.friendUid]?.takeIf { it.isNotBlank() }
            ?: chatCrypto.getCachedPeerPublicKey(friend.friendUid)
        val cachedMessages = LocalChatHistoryStore.observeChat(appContext, currentUserId, chatId).value

        _chatState.value = EncryptedChatUiState(
            friend = friend,
            chatId = chatId,
            peerPublicKeyB64 = immediateKey,
            pendingUploads = _pendingUploadsByChat.value[chatId].orEmpty(),
            messages = cachedMessages,
            isLoadingKey = false
        )

        // Start observing live messages + local history IMMEDIATELY
        startObservingChat(chatId, immediateKey)

        // Fire-and-forget read marker + background peer key refresh (NEVER blocks chat UI!)
        viewModelScope.launch(Dispatchers.IO) {
            repository.markChatRead(chatId, openedAt)
        }
        viewModelScope.launch {
            val freshKey = resolvePeerPublicKey(friend)
            if (!freshKey.isNullOrBlank() && _chatState.value.chatId == chatId && freshKey != _chatState.value.peerPublicKeyB64) {
                _chatState.update { it.copy(peerPublicKeyB64 = freshKey, isLoadingKey = false) }
                startObservingChat(chatId, freshKey)
            }
        }
    }

    private fun startObservingChat(chatId: String, initialPeerKey: String?) {
        chatCollectJob?.cancel()
        val peerUid = _chatState.value.friend?.friendUid.orEmpty()
        chatCollectJob = viewModelScope.launch {
            combine(
                repository.observeEncryptedMessages(chatId, currentUserId)
                    .catch { err ->
                        handleStreamError(err, "encryptedChat")
                        _chatState.update { it.copy(error = err.localizedMessage ?: "Could not load chat") }
                        emit(emptyList())
                    },
                LocalChatHistoryStore.observeChat(appContext, currentUserId, chatId),
                chatSummaries.map { it[chatId] },
                presences.map { it[peerUid]?.chatPublicKey?.takeIf { k -> k.isNotBlank() } },
                _myPublicKeyReady
            ) { serverEncryptedList, localHistory, summary, livePresenceKey, _ ->
                val resolvedPeerKey = livePresenceKey
                    ?: _chatState.value.peerPublicKeyB64?.takeIf { it.isNotBlank() }
                    ?: initialPeerKey?.takeIf { it.isNotBlank() }
                    ?: peerPublicKeyCache[peerUid]?.takeIf { it.isNotBlank() }
                    ?: chatCrypto.getCachedPeerPublicKey(peerUid)
                if (!resolvedPeerKey.isNullOrBlank() && _chatState.value.peerPublicKeyB64 != resolvedPeerKey) {
                    _chatState.update { it.copy(peerPublicKeyB64 = resolvedPeerKey) }
                }
                Triple(Triple(serverEncryptedList, localHistory, summary), resolvedPeerKey, Unit)
            }.collect { (triple, peerKey, _) ->
                val (encryptedList, localHistory, summary) = triple
                val now = System.currentTimeMillis()
                val serverIds = HashSet<String>()
                val liveDecrypted = mutableListOf<DecryptedChatMessage>()
                val toPersistLocally = mutableListOf<DecryptedChatMessage>()
                val incomingTextIdsToDelete = mutableListOf<String>()
                val expiredMediaIdsToDelete = mutableListOf<String>()
                var latestIncomingTs = 0L

                for (msg in encryptedList) {
                    val msgTs = (msg.createdAt?.seconds ?: (now / 1000L)) * 1000L
                    val isDeleted = msg.deletedForEveryone ||
                        msg.ciphertext == FriendRepository.DELETED_FOR_EVERYONE_SENTINEL
                    val msgType = if (isDeleted) ChatMessageType.TEXT else ChatMessageType.fromRaw(msg.messageType)

                    // Delete undownloaded media automatically once 5 hours have elapsed
                    if (!isDeleted && msgType != ChatMessageType.TEXT &&
                        (now - msgTs) >= ServerStorageQuotaManager.CHAT_PENDING_EXPIRY_MILLIS
                    ) {
                        expiredMediaIdsToDelete.add(msg.id)
                        continue
                    }

                    serverIds.add(msg.id)
                    val existingLocal = localHistory.firstOrNull { it.id == msg.id }
                    val rawPlaintext = if (isDeleted) {
                        ""
                    } else {
                        chatCrypto.decryptMessage(
                            chatId = chatId,
                            peerPublicKeyB64 = peerKey,
                            ciphertextB64 = msg.ciphertext,
                            encryptionMode = msg.encryptionMode
                        )
                    }
                    val decryptedFailed = !isDeleted && ChatCryptoManager.isDecryptionFailurePlaceholder(rawPlaintext)
                    val existingHasValidPlaintext = existingLocal != null &&
                        existingLocal.plaintext.isNotBlank() &&
                        !ChatCryptoManager.isDecryptionFailurePlaceholder(existingLocal.plaintext)

                    if (!isDeleted && !decryptedFailed) {
                        val decodedEnv = ChatMessageEnvelope.decode(rawPlaintext)
                        if (decodedEnv is ChatMessageEnvelope.Decoded.Reaction) {
                            val updatedReaction = withContext(Dispatchers.IO) {
                                LocalChatHistoryStore.updateMessageReaction(
                                    context = appContext,
                                    userId = currentUserId,
                                    chatId = chatId,
                                    targetMessageId = decodedEnv.targetMessageId,
                                    reactorUid = msg.senderUid,
                                    emoji = decodedEnv.emoji,
                                    reactionTimestampMillis = maxOf(msgTs, System.currentTimeMillis())
                                )
                            }
                            _lastReactionPreviews.update { map ->
                                if (updatedReaction != null) map + (chatId to updatedReaction) else map - chatId
                            }
                            if (msg.senderUid != currentUserId) {
                                incomingTextIdsToDelete.add(msg.id)
                            }
                            continue
                        }
                    }

                    val decodedMsg = if (!isDeleted && !decryptedFailed) {
                        ChatMessageEnvelope.decode(rawPlaintext) as? ChatMessageEnvelope.Decoded.Message
                    } else {
                        null
                    }
                    val plaintext = if (decryptedFailed && existingHasValidPlaintext) {
                        existingLocal!!.plaintext
                    } else {
                        decodedMsg?.text ?: rawPlaintext
                    }

                    val dec = DecryptedChatMessage(
                        id = msg.id,
                        chatId = chatId,
                        senderUid = msg.senderUid,
                        senderName = msg.senderName,
                        plaintext = plaintext,
                        encryptionMode = msg.encryptionMode,
                        messageType = msgType,
                        attachmentName = msg.attachmentName,
                        attachmentMimeType = msg.attachmentMimeType,
                        attachmentSizeBytes = msg.attachmentSizeBytes,
                        attachmentDurationSec = msg.attachmentDurationSec,
                        attachmentChunkCount = msg.attachmentChunkCount,
                        inlineMediaCiphertext = msg.inlineMediaCiphertext,
                        deletedForEveryone = isDeleted,
                        deletedByUid = msg.deletedByUid,
                        deletedByName = msg.deletedByName,
                        timestampMillis = existingLocal?.timestampMillis?.takeIf { it > 0L } ?: msgTs,
                        isMine = msg.senderUid == currentUserId,
                        deliveryStatus = existingLocal?.deliveryStatus ?: MessageDeliveryStatus.SENT,
                        localFilePath = existingLocal?.localFilePath,
                        savedToDeviceUri = existingLocal?.savedToDeviceUri,
                        reactions = existingLocal?.reactions ?: emptyMap(),
                        isForwarded = decodedMsg?.isForwarded ?: existingLocal?.isForwarded ?: false,
                        replyToId = decodedMsg?.replyToId ?: existingLocal?.replyToId,
                        replyToSender = decodedMsg?.replyToSender ?: existingLocal?.replyToSender,
                        replyToPreview = decodedMsg?.replyToPreview ?: existingLocal?.replyToPreview
                    )
                    liveDecrypted.add(dec)
                    if (!decryptedFailed || existingHasValidPlaintext) {
                        toPersistLocally.add(dec)
                    }

                    if (!dec.isMine) {
                        if (dec.timestampMillis > latestIncomingTs) latestIncomingTs = dec.timestampMillis
                        // Immediately delete received text/emoji/symbol messages from server relay ONLY after successful decryption
                        if (!isDeleted && msgType == ChatMessageType.TEXT && !decryptedFailed) {
                            incomingTextIdsToDelete.add(msg.id)
                        }
                    }
                }

                if (toPersistLocally.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        LocalChatHistoryStore.upsertMessages(appContext, currentUserId, chatId, toPersistLocally)
                    }
                }

                // Merge persistent local backup with any live server relay messages (preserving live attachment refs)
                val peerDeliveredAt = summary?.peerDeliveredAtMillis(currentUserId) ?: 0L
                val peerReadAt = summary?.peerReadAtMillis(currentUserId) ?: 0L

                val mergedMap = LinkedHashMap<String, DecryptedChatMessage>()
                localHistory.forEach { mergedMap[it.id] = it }
                liveDecrypted.forEach { live ->
                    val prev = mergedMap[live.id]
                    mergedMap[live.id] = if (prev != null) {
                        live.copy(
                            localFilePath = live.localFilePath ?: prev.localFilePath,
                            savedToDeviceUri = live.savedToDeviceUri ?: prev.savedToDeviceUri,
                            deliveryStatus = if (prev.deliveryStatus.ordinal >= live.deliveryStatus.ordinal) {
                                prev.deliveryStatus
                            } else {
                                live.deliveryStatus
                            }
                        )
                    } else {
                        live
                    }
                }

                val finalMessages = mergedMap.values.map { msg ->
                    if (!msg.isMine) {
                        msg
                    } else {
                        val computed = when {
                            peerReadAt >= msg.timestampMillis && peerReadAt > 0L ->
                                MessageDeliveryStatus.READ
                            peerDeliveredAt >= msg.timestampMillis && peerDeliveredAt > 0L ->
                                MessageDeliveryStatus.DELIVERED
                            msg.id !in serverIds && msg.deliveryStatus == MessageDeliveryStatus.SENT ->
                                MessageDeliveryStatus.DELIVERED
                            else -> msg.deliveryStatus
                        }
                        val best = if (computed.ordinal >= msg.deliveryStatus.ordinal) computed else msg.deliveryStatus
                        msg.copy(deliveryStatus = best)
                    }
                }.sortedBy { it.timestampMillis }

                _chatState.update { it.copy(messages = finalMessages, error = null) }

                // Persist upgraded ticks locally
                withContext(Dispatchers.IO) {
                    LocalChatHistoryStore.updateDeliveryStatusesFromReceipts(
                        context = appContext,
                        userId = currentUserId,
                        chatId = chatId,
                        peerDeliveredAtMillis = peerDeliveredAt,
                        peerReadAtMillis = peerReadAt,
                        stillPendingServerIds = serverIds
                    )
                }

                // Purge received text messages & expired 5h media from Firestore in background
                if (incomingTextIdsToDelete.isNotEmpty() || expiredMediaIdsToDelete.isNotEmpty()) {
                    launch(Dispatchers.IO) {
                        (incomingTextIdsToDelete + expiredMediaIdsToDelete).distinct().forEach { delId ->
                            repository.deleteMessageAndChunks(chatId, delId, currentUserId)
                        }
                    }
                }

                val newest = finalMessages.lastOrNull()
                if (newest != null && !newest.deletedForEveryone && newest.messageType == ChatMessageType.TEXT) {
                    val cleaned = newest.plaintext.replace(Regex("\\s+"), " ").trim()
                    if (cleaned.isNotEmpty() && !cleaned.startsWith("🔒 Encrypted")) {
                        _lastMessagePreviews.update { it + (chatId to cleaned) }
                    }
                }
                val activeReaction = withContext(Dispatchers.IO) {
                    LocalChatHistoryStore.getReactionPreview(appContext, currentUserId, chatId)
                }
                _lastReactionPreviews.update { map ->
                    if (activeReaction != null) map + (chatId to activeReaction) else map - chatId
                }

                if (finalMessages.isNotEmpty() && _chatState.value.chatId == chatId) {
                    val latestTs = maxOf(
                        System.currentTimeMillis(),
                        finalMessages.maxOf { it.timestampMillis },
                        summary?.lastMessageAtMillis ?: 0L
                    )
                    val prevNotified = lastNotifiedSummaryTimestamp[chatId] ?: 0L
                    if (latestTs > prevNotified) {
                        lastNotifiedSummaryTimestamp[chatId] = latestTs
                        NotificationSettingsStore.markChatNotifiedUpTo(appContext, currentUserId, chatId, latestTs)
                    }
                    recordLocalChatRead(chatId, latestTs)
                    launch(Dispatchers.IO) {
                        repository.markChatRead(chatId, latestTs)
                        if (peerUid.isNotBlank() && (latestIncomingTs > 0L || (summary?.lastMessageSenderUid != currentUserId && (summary?.lastMessageAtMillis ?: 0L) > 0L))) {
                            val ackTs = maxOf(latestIncomingTs, summary?.lastMessageAtMillis ?: 0L)
                            val sendReadReceipt = AppSettingsStore.current(appContext).readReceiptsEnabled
                            repository.updateChatDeliveryAndReadReceipts(
                                chatId = chatId,
                                peerUid = peerUid,
                                deliveredAtMillis = ackTs,
                                readAtMillis = if (sendReadReceipt) ackTs else null
                            )
                        }
                    }
                }
            }
        }
    }

    fun sendEncryptedMessage(plainText: String, replyTo: DecryptedChatMessage? = null) {
        val clean = plainText.trim()
        if (clean.isEmpty()) return
        val myProfile = _actionState.value.profile ?: return
        val state = _chatState.value
        val friend = state.friend ?: return
        if (blockedUsers.value.any { it.blockedUid == friend.friendUid }) {
            _chatState.update {
                it.copy(error = "You blocked this contact. Unblock them in Privacy & Security to send messages.")
            }
            return
        }

        viewModelScope.launch {
            _chatState.update { it.copy(isSending = true, sendingProgressText = null, error = null) }
            val segments = splitTextForFirestoreSegments(clean, maxUtf8BytesPerSegment = 450_000)
            var failureMessage: String? = null
            segments.forEachIndexed { idx, segment ->
                val activeReply = if (idx == 0) replyTo else null
                val replySenderName = activeReply?.let {
                    if (it.isMine) myProfile.displayName.ifBlank { "You" } else it.senderName.ifBlank { friend.friendName }
                }
                val replyPreviewText = activeReply?.replySummaryText()
                val encodedPlaintext = ChatMessageEnvelope.encodeMessage(
                    text = segment,
                    isForwarded = false,
                    replyToId = activeReply?.id,
                    replyToSender = replySenderName,
                    replyToPreview = replyPreviewText
                )
                val encryptedResult = withContext(Dispatchers.Default) {
                    chatCrypto.encryptMessage(
                        chatId = state.chatId,
                        peerPublicKeyB64 = state.peerPublicKeyB64,
                        plaintext = encodedPlaintext
                    )
                }
                if (encryptedResult.isFailure) {
                    failureMessage = encryptedResult.exceptionOrNull()?.localizedMessage ?: "Encryption failed"
                    return@forEachIndexed
                }
                val (ciphertextB64, mode) = encryptedResult.getOrThrow()
                val sendRes = repository.sendEncryptedMessage(
                    myProfile = myProfile,
                    friend = friend,
                    ciphertextB64 = ciphertextB64,
                    encryptionMode = mode,
                    messageType = ChatMessageType.TEXT
                )
                if (sendRes.isFailure) {
                    failureMessage = sendRes.exceptionOrNull()?.localizedMessage ?: "Failed to send message"
                    return@forEachIndexed
                }
                val sentMsgId = sendRes.getOrThrow()
                val localSent = DecryptedChatMessage(
                    id = sentMsgId,
                    chatId = state.chatId,
                    senderUid = currentUserId,
                    senderName = myProfile.displayName.ifBlank { "Me" },
                    plaintext = segment,
                    encryptionMode = mode,
                    messageType = ChatMessageType.TEXT,
                    timestampMillis = System.currentTimeMillis(),
                    isMine = true,
                    deliveryStatus = MessageDeliveryStatus.SENT,
                    replyToId = activeReply?.id,
                    replyToSender = replySenderName,
                    replyToPreview = replyPreviewText
                )
                withContext(Dispatchers.IO) {
                    LocalChatHistoryStore.upsertMessage(appContext, currentUserId, localSent)
                }
            }
            if (failureMessage == null) {
                val singleLine = clean.take(160).replace(Regex("\\s+"), " ").trim()
                if (singleLine.isNotEmpty()) {
                    _lastMessagePreviews.update { it + (state.chatId to singleLine) }
                }
                _lastReactionPreviews.update { it - state.chatId }
                _chatState.update { it.copy(isSending = false) }
            } else {
                _chatState.update {
                    it.copy(
                        isSending = false,
                        error = failureMessage
                    )
                }
            }
        }
    }

    fun reactToMessage(messageId: String, emoji: String) {
        val myProfile = _actionState.value.profile ?: return
        val state = _chatState.value
        val friend = state.friend ?: return
        val chatId = state.chatId
        if (chatId.isBlank() || messageId.isBlank()) return

        val target = state.messages.firstOrNull { it.id == messageId } ?: return
        if (target.deletedForEveryone) return
        val existingEmoji = target.reactions[currentUserId]
        val nextEmoji = if (existingEmoji == emoji) "" else emoji

        // Optimistic immediate UI & local history update
        _chatState.update { cur ->
            cur.copy(
                messages = cur.messages.map { m ->
                    if (m.id == messageId) {
                        val updatedMap = m.reactions.toMutableMap()
                        if (nextEmoji.isEmpty()) updatedMap.remove(currentUserId) else updatedMap[currentUserId] = nextEmoji
                        m.copy(reactions = updatedMap)
                    } else m
                }
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            val reactionTs = System.currentTimeMillis()
            val updatedReaction = LocalChatHistoryStore.updateMessageReaction(
                context = appContext,
                userId = currentUserId,
                chatId = chatId,
                targetMessageId = messageId,
                reactorUid = currentUserId,
                emoji = nextEmoji,
                reactionTimestampMillis = reactionTs
            )
            _lastReactionPreviews.update { map ->
                if (updatedReaction != null) map + (chatId to updatedReaction) else map - chatId
            }
            val encoded = ChatMessageEnvelope.encodeReaction(messageId, nextEmoji)
            val encResult = chatCrypto.encryptMessage(
                chatId = chatId,
                peerPublicKeyB64 = state.peerPublicKeyB64,
                plaintext = encoded
            )
            if (encResult.isSuccess) {
                val (cipher, mode) = encResult.getOrThrow()
                runCatching {
                    repository.sendEncryptedMessage(
                        myProfile = myProfile,
                        friend = friend,
                        ciphertextB64 = cipher,
                        encryptionMode = mode,
                        messageType = ChatMessageType.TEXT,
                        updateChatSummary = nextEmoji.isNotEmpty()
                    )
                }
            }
        }
    }

    fun forwardMessages(
        messages: List<DecryptedChatMessage>,
        targetFriends: List<FriendRecord>,
        onComplete: (String) -> Unit = {}
    ) {
        val myProfile = _actionState.value.profile ?: return
        val forwardable = messages.filter { !it.deletedForEveryone }.sortedBy { it.timestampMillis }
        if (forwardable.isEmpty() || targetFriends.isEmpty()) return

        viewModelScope.launch {
            var sentCount = 0
            for (targetFriend in targetFriends) {
                val targetChatId = ChatCryptoManager.computeChatId(currentUserId, targetFriend.friendUid)
                val targetPeerKey = presences.value[targetFriend.friendUid]?.chatPublicKey
                    ?.takeIf { it.isNotBlank() }
                    ?: peerPublicKeyCache[targetFriend.friendUid]?.takeIf { it.isNotBlank() }
                    ?: chatCrypto.getCachedPeerPublicKey(targetFriend.friendUid)
                    ?: runCatching { repository.lookupUserByHandle(targetFriend.friendHandle).getOrNull()?.chatPublicKey }.getOrNull()

                for (msg in forwardable) {
                    if (msg.messageType == ChatMessageType.TEXT) {
                        val encoded = ChatMessageEnvelope.encodeMessage(
                            text = msg.plaintext,
                            isForwarded = true
                        )
                        val encRes = withContext(Dispatchers.Default) {
                            chatCrypto.encryptMessage(
                                chatId = targetChatId,
                                peerPublicKeyB64 = targetPeerKey,
                                plaintext = encoded
                            )
                        }
                        if (encRes.isSuccess) {
                            val (cipher, mode) = encRes.getOrThrow()
                            val sendRes = repository.sendEncryptedMessage(
                                myProfile = myProfile,
                                friend = targetFriend,
                                ciphertextB64 = cipher,
                                encryptionMode = mode,
                                messageType = ChatMessageType.TEXT
                            )
                            if (sendRes.isSuccess) {
                                val sentId = sendRes.getOrThrow()
                                val localSent = DecryptedChatMessage(
                                    id = sentId,
                                    chatId = targetChatId,
                                    senderUid = currentUserId,
                                    senderName = myProfile.displayName.ifBlank { "Me" },
                                    plaintext = msg.plaintext,
                                    encryptionMode = mode,
                                    messageType = ChatMessageType.TEXT,
                                    timestampMillis = System.currentTimeMillis(),
                                    isMine = true,
                                    deliveryStatus = MessageDeliveryStatus.SENT,
                                    isForwarded = true
                                )
                                withContext(Dispatchers.IO) {
                                    LocalChatHistoryStore.upsertMessage(appContext, currentUserId, localSent)
                                }
                                val preview = msg.plaintext.take(160).replace(Regex("\\s+"), " ").trim()
                                if (preview.isNotEmpty()) {
                                    _lastMessagePreviews.update { it + (targetChatId to preview) }
                                }
                                _lastReactionPreviews.update { it - targetChatId }
                                sentCount++
                            }
                        }
                    } else {
                        // Forward media message by resolving its decrypted local file
                        val sourceFile = msg.localFilePath?.let(::File)?.takeIf { it.exists() }
                            ?: decryptAttachmentToFile(msg).getOrNull()
                        if (sourceFile != null && sourceFile.exists()) {
                            val sourceUri = Uri.fromFile(sourceFile)
                            val appSettings = AppSettingsStore.current(appContext)
                            val dataSaver = appSettings.dataSaverEnabled
                            val compressMedia = appSettings.compressMediaEnabled || dataSaver
                            val effectiveQuality = if (dataSaver) {
                                MediaShareQuality.DATA_SAVER
                            } else {
                                MediaShareQuality.STANDARD
                            }
                            val prep = withContext(Dispatchers.IO) {
                                when (msg.messageType) {
                                    ChatMessageType.IMAGE -> MediaAttachmentHelper.prepareImagePayload(
                                        context = appContext,
                                        uri = sourceUri,
                                        mediaQuality = effectiveQuality,
                                        autoCompress = compressMedia,
                                        preserveOriginalFilename = true
                                    )
                                    ChatMessageType.VIDEO -> MediaAttachmentHelper.prepareBinaryPayload(
                                        context = appContext,
                                        uri = sourceUri,
                                        fallbackMimeType = msg.attachmentMimeType ?: "video/mp4",
                                        extractVideoThumbnail = false,
                                        extractAudioOrVideoDuration = true,
                                        preserveOriginalFilename = true,
                                        autoCompressVideo = compressMedia,
                                        mediaQuality = effectiveQuality
                                    )
                                    ChatMessageType.AUDIO -> MediaAttachmentHelper.prepareBinaryPayload(
                                        context = appContext,
                                        uri = sourceUri,
                                        fallbackMimeType = msg.attachmentMimeType ?: "audio/mp4",
                                        extractVideoThumbnail = false,
                                        extractAudioOrVideoDuration = true,
                                        preserveOriginalFilename = true
                                    )
                                    else -> MediaAttachmentHelper.prepareBinaryPayload(
                                        context = appContext,
                                        uri = sourceUri,
                                        fallbackMimeType = msg.attachmentMimeType ?: "application/octet-stream",
                                        preserveOriginalFilename = true
                                    )
                                }
                            }
                            if (prep.isSuccess) {
                                val payload = prep.getOrThrow()
                                val encodedCaption = ChatMessageEnvelope.encodeMessage(
                                    text = msg.plaintext.ifBlank { payload.fileName },
                                    isForwarded = true
                                )
                                val encText = chatCrypto.encryptMessage(targetChatId, targetPeerKey, encodedCaption)
                                if (encText.isSuccess) {
                                    val (textCipher, mode) = encText.getOrThrow()
                                    val sendRes: Result<String> = if (payload.isInlineEligible) {
                                        val inlineEnc = withContext(Dispatchers.Default) {
                                            chatCrypto.encryptBytes(targetChatId, targetPeerKey, payload.bytes)
                                        }
                                        if (inlineEnc.isSuccess) {
                                            repository.sendEncryptedMessage(
                                                myProfile = myProfile,
                                                friend = targetFriend,
                                                ciphertextB64 = textCipher,
                                                encryptionMode = mode,
                                                messageType = msg.messageType,
                                                attachmentName = msg.attachmentName ?: payload.fileName,
                                                attachmentMimeType = msg.attachmentMimeType ?: payload.mimeType,
                                                attachmentSizeBytes = payload.sizeBytes,
                                                attachmentDurationSec = msg.attachmentDurationSec.coerceAtLeast(payload.durationSec),
                                                inlineMediaCiphertext = inlineEnc.getOrThrow().first
                                            )
                                        } else {
                                            Result.failure(inlineEnc.exceptionOrNull() ?: IllegalStateException("Encrypt failed"))
                                        }
                                    } else {
                                        val expectedChunks = MediaAttachmentHelper.calculateChunkCount(payload.sizeBytes)
                                        repository.sendEncryptedMessageStreaming(
                                            myProfile = myProfile,
                                            friend = targetFriend,
                                            ciphertextB64 = textCipher,
                                            encryptionMode = mode,
                                            messageType = msg.messageType,
                                            attachmentName = msg.attachmentName ?: payload.fileName,
                                            attachmentMimeType = msg.attachmentMimeType ?: payload.mimeType,
                                            attachmentSizeBytes = payload.sizeBytes,
                                            attachmentDurationSec = msg.attachmentDurationSec.coerceAtLeast(payload.durationSec),
                                            expectedChunkCount = expectedChunks
                                        ) { uploadChunk ->
                                            var count = 0
                                            MediaAttachmentHelper.forEachRawChunk(payload) { idx, _, rawChunk ->
                                                val chunkCipher = withContext(Dispatchers.Default) {
                                                    chatCrypto.encryptBytes(targetChatId, targetPeerKey, rawChunk).getOrThrow().first
                                                }
                                                uploadChunk(idx, chunkCipher)
                                                count++
                                            }
                                            count
                                        }
                                    }
                                    if (sendRes.isSuccess) {
                                        val sentId = sendRes.getOrThrow()
                                        val localCopy = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val target = MediaAttachmentHelper.createPersistentMediaFileTarget(
                                                    context = appContext,
                                                    id = sentId,
                                                    originalName = msg.attachmentName ?: payload.fileName,
                                                    mimeType = msg.attachmentMimeType ?: payload.mimeType
                                                )
                                                sourceFile.copyTo(target, overwrite = true)
                                                if (target.exists() && target.length() > 0L) target.absolutePath else null
                                            }.getOrNull()
                                        }
                                        val localSent = DecryptedChatMessage(
                                            id = sentId,
                                            chatId = targetChatId,
                                            senderUid = currentUserId,
                                            senderName = myProfile.displayName.ifBlank { "Me" },
                                            plaintext = msg.plaintext,
                                            encryptionMode = mode,
                                            messageType = msg.messageType,
                                            attachmentName = msg.attachmentName ?: payload.fileName,
                                            attachmentMimeType = msg.attachmentMimeType ?: payload.mimeType,
                                            attachmentSizeBytes = payload.sizeBytes,
                                            attachmentDurationSec = msg.attachmentDurationSec.coerceAtLeast(payload.durationSec),
                                            timestampMillis = System.currentTimeMillis(),
                                            isMine = true,
                                            deliveryStatus = MessageDeliveryStatus.SENT,
                                            localFilePath = localCopy,
                                            isForwarded = true
                                        )
                                        withContext(Dispatchers.IO) {
                                            LocalChatHistoryStore.upsertMessage(appContext, currentUserId, localSent)
                                        }
                                        sentCount++
                                    }
                                }
                                runCatching { payload.tempFile?.delete() }
                            }
                        }
                    }
                }
            }
            val label = if (sentCount > 0) {
                if (targetFriends.size == 1) "Forwarded to ${targetFriends.first().friendName}"
                else "Forwarded to ${targetFriends.size} chats"
            } else {
                "Couldn't forward selected messages"
            }
            onComplete(label)
        }
    }

    private fun splitTextForFirestoreSegments(text: String, maxUtf8BytesPerSegment: Int): List<String> {
        if (text.toByteArray(Charsets.UTF_8).size <= maxUtf8BytesPerSegment) {
            return listOf(text)
        }
        val segments = mutableListOf<String>()
        val sb = StringBuilder()
        var currentBytes = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val cpBytes = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (currentBytes + cpBytes > maxUtf8BytesPerSegment && sb.isNotEmpty()) {
                segments.add(sb.toString())
                sb.setLength(0)
                currentBytes = 0
            }
            sb.appendCodePoint(cp)
            currentBytes += cpBytes
            i += charCount
        }
        if (sb.isNotEmpty()) {
            segments.add(sb.toString())
        }
        return segments
    }

    private fun syncPendingUploadsToActiveChat(chatId: String) {
        if (_chatState.value.chatId == chatId) {
            _chatState.update {
                it.copy(pendingUploads = _pendingUploadsByChat.value[chatId].orEmpty())
            }
        }
    }

    private fun upsertPendingUpload(upload: PendingMediaUpload) {
        _pendingUploadsByChat.update { map ->
            val list = map[upload.chatId].orEmpty().filterNot { it.id == upload.id } + upload
            map + (upload.chatId to list)
        }
        syncPendingUploadsToActiveChat(upload.chatId)
    }

    private fun updatePendingUpload(
        chatId: String,
        uploadId: String,
        transform: (PendingMediaUpload) -> PendingMediaUpload
    ) {
        _pendingUploadsByChat.update { map ->
            val current = map[chatId] ?: return@update map
            val updated = current.map { if (it.id == uploadId) transform(it) else it }
            map + (chatId to updated)
        }
        syncPendingUploadsToActiveChat(chatId)
    }

    private fun removePendingUpload(chatId: String, uploadId: String) {
        activeMediaUploadJobs.remove(uploadId)
        _pendingUploadsByChat.update { map ->
            val remaining = map[chatId].orEmpty().filterNot { it.id == uploadId }
            if (remaining.isEmpty()) map - chatId else map + (chatId to remaining)
        }
        syncPendingUploadsToActiveChat(chatId)
    }

    fun cancelMediaUpload(uploadId: String) {
        activeMediaUploadJobs.remove(uploadId)?.cancel()
        var affectedChatId: String? = null
        _pendingUploadsByChat.update { map ->
            val next = mutableMapOf<String, List<PendingMediaUpload>>()
            map.forEach { (cId, list) ->
                val filtered = list.filterNot { it.id == uploadId }
                if (filtered.size != list.size) {
                    affectedChatId = cId
                }
                if (filtered.isNotEmpty()) {
                    next[cId] = filtered
                }
            }
            next
        }
        affectedChatId?.let { syncPendingUploadsToActiveChat(it) }
    }

    fun sendMediaAttachment(type: ChatMessageType, uri: Uri, caption: String = "") {
        val myProfile = _actionState.value.profile ?: return
        val state = _chatState.value
        val friend = state.friend ?: return
        val chatId = state.chatId
        val peerPublicKeyB64 = state.peerPublicKeyB64
        if (blockedUsers.value.any { it.blockedUid == friend.friendUid }) {
            _chatState.update {
                it.copy(error = "You blocked this contact. Unblock them in Privacy & Security to send media.")
            }
            return
        }

        val appSettings = AppSettingsStore.current(appContext)
        val dataSaver = appSettings.dataSaverEnabled
        val compressMedia = appSettings.compressMediaEnabled || dataSaver
        val effectiveQuality = if (dataSaver) {
            MediaShareQuality.DATA_SAVER
        } else {
            MediaShareQuality.STANDARD
        }

        val uploadId = "upload_${UUID.randomUUID()}"
        val defaultName = when (type) {
            ChatMessageType.IMAGE -> "Photo"
            ChatMessageType.VIDEO -> "Video"
            ChatMessageType.AUDIO -> "Audio"
            ChatMessageType.DOCUMENT -> "Document"
            ChatMessageType.TEXT -> ""
        }
        upsertPendingUpload(
            PendingMediaUpload(
                id = uploadId,
                chatId = chatId,
                messageType = type,
                localUri = uri,
                fileName = defaultName,
                caption = caption,
                progressPercent = 3
            )
        )

        val job = viewModelScope.launch {
            try {
                _chatState.update { it.copy(error = null) }
                val payloadResult = withContext(Dispatchers.IO) {
                    when (type) {
                        ChatMessageType.IMAGE -> MediaAttachmentHelper.prepareImagePayload(
                            context = appContext,
                            uri = uri,
                            mediaQuality = effectiveQuality,
                            autoCompress = compressMedia,
                            preserveOriginalFilename = true
                        )
                        ChatMessageType.VIDEO -> MediaAttachmentHelper.prepareBinaryPayload(
                            context = appContext,
                            uri = uri,
                            fallbackMimeType = "video/mp4",
                            extractVideoThumbnail = false,
                            extractAudioOrVideoDuration = true,
                            preserveOriginalFilename = true,
                            autoCompressVideo = compressMedia,
                            mediaQuality = effectiveQuality
                        )
                        ChatMessageType.AUDIO -> MediaAttachmentHelper.prepareBinaryPayload(
                            context = appContext,
                            uri = uri,
                            fallbackMimeType = "audio/mp4",
                            extractVideoThumbnail = false,
                            extractAudioOrVideoDuration = true,
                            preserveOriginalFilename = true
                        )
                        else -> MediaAttachmentHelper.prepareBinaryPayload(
                            context = appContext,
                            uri = uri,
                            fallbackMimeType = "application/octet-stream",
                            preserveOriginalFilename = true
                        )
                    }
                }
                ensureActive()
                payloadResult
                    .onSuccess { payload ->
                        updatePendingUpload(chatId, uploadId) {
                            it.copy(
                                fileName = payload.fileName.ifBlank { defaultName },
                                sizeBytes = payload.sizeBytes,
                                durationSec = payload.durationSec,
                                progressPercent = 12
                            )
                        }
                        encryptAndSendMediaPayload(
                            uploadId = uploadId,
                            myProfile = myProfile,
                            friend = friend,
                            chatId = chatId,
                            peerPublicKeyB64 = peerPublicKeyB64,
                            type = type,
                            payload = payload,
                            caption = caption
                        )
                    }
                    .onFailure { err ->
                        removePendingUpload(chatId, uploadId)
                        val errMsg = err.localizedMessage ?: "Could not read selected file"
                        _chatState.update {
                            it.copy(
                                error = if (errMsg.contains("50 MB", ignoreCase = true)) null else errMsg
                            )
                        }
                        if (errMsg.contains("50 MB", ignoreCase = true)) {
                            _storageLimitPopup.value = ServerStorageQuotaManager.validateChatMediaUpload(
                                type = type,
                                sizeBytes = ServerStorageQuotaManager.MAX_CHAT_MEDIA_BYTES,
                                pendingCounts = PendingChatMediaCounts()
                            )
                        }
                    }
            } catch (ce: CancellationException) {
                removePendingUpload(chatId, uploadId)
                throw ce
            }
        }
        activeMediaUploadJobs[uploadId] = job
    }

    fun sendPreparedAudioAttachment(payload: PreparedMediaPayload, caption: String = "") {
        val myProfile = _actionState.value.profile ?: return
        val state = _chatState.value
        val friend = state.friend ?: return
        val chatId = state.chatId
        val peerPublicKeyB64 = state.peerPublicKeyB64
        val uploadId = "upload_${UUID.randomUUID()}"

        upsertPendingUpload(
            PendingMediaUpload(
                id = uploadId,
                chatId = chatId,
                messageType = ChatMessageType.AUDIO,
                localUri = null,
                fileName = payload.fileName.ifBlank { "Voice note" },
                caption = caption,
                sizeBytes = payload.sizeBytes,
                durationSec = payload.durationSec,
                progressPercent = 12
            )
        )

        val job = viewModelScope.launch {
            try {
                _chatState.update { it.copy(error = null) }
                encryptAndSendMediaPayload(
                    uploadId = uploadId,
                    myProfile = myProfile,
                    friend = friend,
                    chatId = chatId,
                    peerPublicKeyB64 = peerPublicKeyB64,
                    type = ChatMessageType.AUDIO,
                    payload = payload,
                    caption = caption
                )
            } catch (ce: CancellationException) {
                removePendingUpload(chatId, uploadId)
                throw ce
            }
        }
        activeMediaUploadJobs[uploadId] = job
    }

    private suspend fun encryptAndSendMediaPayload(
        uploadId: String,
        myProfile: UserProfile,
        friend: FriendRecord,
        chatId: String,
        peerPublicKeyB64: String?,
        type: ChatMessageType,
        payload: PreparedMediaPayload,
        caption: String
    ) {
        try {
            // 1. Clean up 5h-expired pending media & verify sender relay quota (5 img / 1 doc / 1 vid, <50 MB each)
            val allChatIds = (chatSummaries.value.keys + listOf(chatId)).distinct()
            val pendingCounts = withContext(Dispatchers.IO) {
                repository.cleanupExpiredAndCountPendingMedia(allChatIds, currentUserId)
            }
            val quotaAlert = ServerStorageQuotaManager.validateChatMediaUpload(
                type = type,
                sizeBytes = payload.sizeBytes,
                pendingCounts = pendingCounts
            )
            if (quotaAlert != null) {
                removePendingUpload(chatId, uploadId)
                _chatState.update { it.copy(error = null) }
                _storageLimitPopup.value = quotaAlert
                return
            }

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
                removePendingUpload(chatId, uploadId)
                _chatState.update {
                    it.copy(
                        error = encTextResult.exceptionOrNull()?.localizedMessage ?: "Encryption failed"
                    )
                }
                return
            }
            val (textCipher, mode) = encTextResult.getOrThrow()
            updatePendingUpload(chatId, uploadId) { it.copy(progressPercent = 20) }

            val sendResult: Result<String> = if (payload.isInlineEligible) {
                val inlineCipherResult = withContext(Dispatchers.Default) {
                    chatCrypto.encryptBytes(chatId, peerPublicKeyB64, payload.bytes)
                }
                if (inlineCipherResult.isFailure) {
                    removePendingUpload(chatId, uploadId)
                    _chatState.update {
                        it.copy(
                            error = inlineCipherResult.exceptionOrNull()?.localizedMessage ?: "Attachment encryption failed"
                        )
                    }
                    return
                }
                updatePendingUpload(chatId, uploadId) { it.copy(progressPercent = 65) }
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
                    inlineMediaCiphertext = inlineCipherResult.getOrThrow().first
                )
            } else {
                val expectedChunks = MediaAttachmentHelper.calculateChunkCount(payload.sizeBytes)
                repository.sendEncryptedMessageStreaming(
                    myProfile = myProfile,
                    friend = friend,
                    ciphertextB64 = textCipher,
                    encryptionMode = mode,
                    messageType = type,
                    attachmentName = payload.fileName,
                    attachmentMimeType = payload.mimeType,
                    attachmentSizeBytes = payload.sizeBytes,
                    attachmentDurationSec = payload.durationSec,
                    expectedChunkCount = expectedChunks
                ) { uploadChunk ->
                    var count = 0
                    MediaAttachmentHelper.forEachRawChunk(payload) { idx, total, rawChunk ->
                        val chunkCipher = withContext(Dispatchers.Default) {
                            chatCrypto.encryptBytes(chatId, peerPublicKeyB64, rawChunk).getOrThrow().first
                        }
                        uploadChunk(idx, chunkCipher)
                        count++
                        val pct = 20 + ((count * 76) / total.coerceAtLeast(1)).coerceIn(1, 76)
                        updatePendingUpload(chatId, uploadId) { it.copy(progressPercent = pct) }
                    }
                    count
                }
            }

            sendResult
                .onSuccess { sentMsgId ->
                    updatePendingUpload(chatId, uploadId) { it.copy(progressPercent = 100) }
                    // Persist a local copy on sender's device so it remains viewable after server relay cleanup
                    val localCopyPath = withContext(Dispatchers.IO) {
                        runCatching {
                            val target = MediaAttachmentHelper.createPersistentMediaFileTarget(
                                context = appContext,
                                id = sentMsgId,
                                originalName = payload.fileName,
                                mimeType = payload.mimeType
                            )
                            val srcFile = payload.tempFile
                            if (srcFile != null && srcFile.exists()) {
                                srcFile.copyTo(target, overwrite = true)
                            } else if (payload.bytes.isNotEmpty()) {
                                FileOutputStream(target).use { it.write(payload.bytes) }
                            }
                            if (target.exists() && target.length() > 0L) target.absolutePath else null
                        }.getOrNull()
                    }
                    val localSent = DecryptedChatMessage(
                        id = sentMsgId,
                        chatId = chatId,
                        senderUid = currentUserId,
                        senderName = myProfile.displayName.ifBlank { "Me" },
                        plaintext = textToEncrypt,
                        encryptionMode = mode,
                        messageType = type,
                        attachmentName = payload.fileName,
                        attachmentMimeType = payload.mimeType,
                        attachmentSizeBytes = payload.sizeBytes,
                        attachmentDurationSec = payload.durationSec,
                        timestampMillis = System.currentTimeMillis(),
                        isMine = true,
                        deliveryStatus = MessageDeliveryStatus.SENT,
                        localFilePath = localCopyPath
                    )
                    withContext(Dispatchers.IO) {
                        LocalChatHistoryStore.upsertMessage(appContext, currentUserId, localSent)
                    }
                    removePendingUpload(chatId, uploadId)
                }
                .onFailure { err ->
                    removePendingUpload(chatId, uploadId)
                    _chatState.update {
                        it.copy(
                            error = err.localizedMessage ?: "Failed to upload attachment"
                        )
                    }
                }
        } catch (ce: CancellationException) {
            removePendingUpload(chatId, uploadId)
            throw ce
        } finally {
            payload.cleanupTempFile()
        }
    }

    suspend fun decryptAttachmentBytes(message: DecryptedChatMessage): Result<ByteArray> {
        val state = _chatState.value
        val chatId = message.chatId.ifBlank { state.chatId }
        val peerKey = state.peerPublicKeyB64
        return runCatching {
            val localPath = message.localFilePath
            if (!localPath.isNullOrBlank()) {
                val f = File(localPath)
                if (f.exists() && f.length() > 0L) {
                    return@runCatching withContext(Dispatchers.IO) { f.readBytes() }
                }
            }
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
                require(chunks.isNotEmpty()) { "Attachment expired or already removed from server." }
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
                error("No attachment data available.")
            }
        }
    }

    suspend fun decryptAttachmentToFile(message: DecryptedChatMessage): Result<File> =
        decryptAttachmentToFileWithProgress(message) {}

    suspend fun decryptAttachmentToFileWithProgress(
        message: DecryptedChatMessage,
        onProgress: (Int) -> Unit
    ): Result<File> {
        val state = _chatState.value
        val chatId = message.chatId.ifBlank { state.chatId }
        val peerKey = state.peerPublicKeyB64
        val peerUid = state.friend?.friendUid.orEmpty()
        var targetFileRef: File? = null
        return try {
            // 1. Return already-downloaded persistent local file if present
            val existingLocal = message.localFilePath?.let { File(it) }
            if (existingLocal != null && existingLocal.exists() && existingLocal.length() > 0L) {
                onProgress(100)
                return Result.success(existingLocal)
            }

            onProgress(8)

            // 2. Decrypt from server relay into persistent local file
            val targetFile = MediaAttachmentHelper.createPersistentMediaFileTarget(
                context = appContext,
                id = message.id,
                originalName = message.attachmentName ?: "attachment",
                mimeType = message.attachmentMimeType ?: "application/octet-stream"
            )
            targetFileRef = targetFile

            if (!message.inlineMediaCiphertext.isNullOrBlank()) {
                onProgress(35)
                val bytes = withContext(Dispatchers.Default) {
                    chatCrypto.decryptBytes(
                        chatId = chatId,
                        peerPublicKeyB64 = peerKey,
                        ciphertextB64 = message.inlineMediaCiphertext,
                        encryptionMode = message.encryptionMode
                    ).getOrThrow()
                }
                onProgress(78)
                withContext(Dispatchers.IO) {
                    FileOutputStream(targetFile).use { it.write(bytes) }
                }
                onProgress(95)
            } else if (message.attachmentChunkCount > 0) {
                onProgress(18)
                val chunks = repository.loadEncryptedMessageChunks(chatId, message.id, currentUserId).getOrThrow()
                require(chunks.isNotEmpty()) { "File expired (5h limit) or already downloaded." }
                onProgress(52)
                val sortedChunks = chunks.sortedBy { it.chunkIndex }
                val totalChunks = sortedChunks.size.coerceAtLeast(1)
                withContext(Dispatchers.IO) {
                    FileOutputStream(targetFile).use { out ->
                        sortedChunks.forEachIndexed { index, chunk ->
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            val plainChunk = chatCrypto.decryptBytes(
                                chatId = chatId,
                                peerPublicKeyB64 = peerKey,
                                ciphertextB64 = chunk.ciphertext,
                                encryptionMode = message.encryptionMode
                            ).getOrThrow()
                            out.write(plainChunk)
                            val pct = 52 + (((index + 1).toFloat() / totalChunks.toFloat()) * 42f).toInt()
                            onProgress(pct.coerceIn(52, 95))
                        }
                    }
                }
            } else {
                error("File expired (5h limit) or unavailable.")
            }

            // 3. Save downloaded file visibly into device local storage (MediaStore: Pictures/Movies/Music/Downloads/MediaChat)
            val savedMedia = DeviceMediaStorageSaver.saveToLocalDeviceStorage(
                context = appContext,
                sourceFile = targetFile,
                messageType = message.messageType,
                fileName = message.attachmentName,
                mimeType = message.attachmentMimeType
            ).getOrNull()

            withContext(Dispatchers.IO) {
                LocalChatHistoryStore.updateLocalMediaPaths(
                    context = appContext,
                    userId = currentUserId,
                    chatId = chatId,
                    messageId = message.id,
                    localFilePath = targetFile.absolutePath,
                    savedToDeviceUri = savedMedia?.contentUri?.toString()
                )
            }

            onProgress(100)

            // 4. Once recipient downloads the file, delete the relay copy (+ chunks) from Firestore & send delivered receipt!
            if (!message.isMine) {
                viewModelScope.launch(Dispatchers.IO) {
                    if (peerUid.isNotBlank()) {
                        val sendReadReceipt = AppSettingsStore.current(appContext).readReceiptsEnabled
                        repository.updateChatDeliveryAndReadReceipts(
                            chatId = chatId,
                            peerUid = peerUid,
                            deliveredAtMillis = message.timestampMillis,
                            readAtMillis = if (sendReadReceipt) message.timestampMillis else null
                        )
                    }
                    repository.deleteMessageAndChunks(chatId, message.id, currentUserId)
                }
            }
            Result.success(targetFile)
        } catch (ce: CancellationException) {
            runCatching { targetFileRef?.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { targetFileRef?.delete() }
            Result.failure(t)
        }
    }

    fun forwardMessageToFriend(message: DecryptedChatMessage, targetFriend: FriendRecord) {
        val myProfile = _actionState.value.profile ?: return
        if (message.deletedForEveryone) return

        viewModelScope.launch {
            _actionState.update { it.copy(message = "Forwarding to ${targetFriend.friendName}…", error = null) }
            val targetChatId = ChatCryptoManager.computeChatId(currentUserId, targetFriend.friendUid)
            val targetPeerKey = resolvePeerPublicKey(targetFriend)

            if (message.hasAttachment) {
                val fileResult = decryptAttachmentToFile(message)
                fileResult
                    .onSuccess { decryptedFile ->
                        val fileSize = decryptedFile.length()
                        val payload = if (fileSize <= MediaAttachmentHelper.MAX_INLINE_RAW_BYTES) {
                            val rawBytes = withContext(Dispatchers.IO) { decryptedFile.readBytes() }
                            PreparedMediaPayload(
                                bytes = rawBytes,
                                fileName = message.attachmentName ?: "forwarded_file",
                                mimeType = message.attachmentMimeType ?: "application/octet-stream",
                                sizeBytes = rawBytes.size.toLong(),
                                durationSec = message.attachmentDurationSec
                            )
                        } else {
                            PreparedMediaPayload(
                                bytes = ByteArray(0),
                                fileName = message.attachmentName ?: "forwarded_file",
                                mimeType = message.attachmentMimeType ?: "application/octet-stream",
                                sizeBytes = fileSize,
                                durationSec = message.attachmentDurationSec,
                                tempFile = decryptedFile
                            )
                        }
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
                        val sendRes = if (payload.isInlineEligible) {
                            val inlineCipher = withContext(Dispatchers.Default) {
                                chatCrypto.encryptBytes(targetChatId, targetPeerKey, payload.bytes)
                            }
                            if (inlineCipher.isFailure) {
                                Result.failure(inlineCipher.exceptionOrNull() ?: IllegalStateException("Forward encryption failed"))
                            } else {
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
                                    inlineMediaCiphertext = inlineCipher.getOrThrow().first
                                )
                            }
                        } else {
                            val expectedChunks = MediaAttachmentHelper.calculateChunkCount(payload.sizeBytes)
                            repository.sendEncryptedMessageStreaming(
                                myProfile = myProfile,
                                friend = targetFriend,
                                ciphertextB64 = cipherText,
                                encryptionMode = mode,
                                messageType = message.messageType,
                                attachmentName = payload.fileName,
                                attachmentMimeType = payload.mimeType,
                                attachmentSizeBytes = payload.sizeBytes,
                                attachmentDurationSec = payload.durationSec,
                                expectedChunkCount = expectedChunks
                            ) { uploadChunk ->
                                var count = 0
                                MediaAttachmentHelper.forEachRawChunk(payload) { idx, _, rawChunk ->
                                    val chunkCipher = withContext(Dispatchers.Default) {
                                        chatCrypto.encryptBytes(targetChatId, targetPeerKey, rawChunk).getOrThrow().first
                                    }
                                    uploadChunk(idx, chunkCipher)
                                    count++
                                }
                                count
                            }
                        }
                        sendRes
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

    fun deleteMessageForMe(messageId: String) {
        deleteMessagesForMe(listOf(messageId))
    }

    fun deleteMessagesForMe(messageIds: List<String>) {
        val chatId = _chatState.value.chatId
        val distinctIds = messageIds.filter { it.isNotBlank() }.distinct()
        if (chatId.isBlank() || distinctIds.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                LocalChatHistoryStore.deleteMessagesLocally(appContext, currentUserId, chatId, distinctIds.toSet())
            }
            distinctIds.forEach { msgId ->
                runCatching { repository.deleteMessageForMe(chatId, msgId) }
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
            distinctIds.forEach { msgId ->
                withContext(Dispatchers.IO) {
                    LocalChatHistoryStore.markDeletedForEveryoneLocally(
                        context = appContext,
                        userId = currentUserId,
                        chatId = chatId,
                        messageId = msgId,
                        deletedByUid = currentUserId,
                        deletedByName = deleterName
                    )
                }
                runCatching { repository.deleteMessageForEveryone(chatId, msgId, deleterName) }
            }
        }
    }

    fun closeEncryptedChat() {
        PushRoutingStateStore.foregroundActiveChatId = null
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
        val myActiveStatuses = statuses.value.filter { it.authorUid == currentUserId }

        viewModelScope.launch {
            // Check per-type status quota first (2 videos <=150MB, 4 images, 1 audio, 1 text)
            val preCheckAlert = ServerStorageQuotaManager.validateStatusUpload(
                mediaType = mediaType,
                newMediaSizeBytes = preparedAudio?.sizeBytes ?: 0L,
                myActiveStatuses = myActiveStatuses
            )
            if (preCheckAlert != null) {
                _storageLimitPopup.value = preCheckAlert
                return@launch
            }

            _actionState.update { it.copy(isPostingStatus = true, error = null) }
            try {
                if (mediaType == StatusMediaType.TEXT) {
                    repository.postStatus(
                        myProfile = myProfile,
                        friendUids = friendUids,
                        text = caption,
                        bgColor = bgColor,
                        moodEmoji = moodEmoji,
                        mediaType = StatusMediaType.TEXT,
                        mediaSizeBytes = caption.toByteArray(Charsets.UTF_8).size.toLong()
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
                                extractAudioOrVideoDuration = true,
                                maxTotalBytes = ServerStorageQuotaManager.MAX_STATUS_VIDEO_COMBINED_BYTES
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
                        try {
                            // Re-validate with exact media byte size (critical for 150 MB combined video budget!)
                            val sizeAlert = ServerStorageQuotaManager.validateStatusUpload(
                                mediaType = mediaType,
                                newMediaSizeBytes = payload.sizeBytes,
                                myActiveStatuses = myActiveStatuses
                            )
                            if (sizeAlert != null) {
                                _actionState.update { it.copy(isPostingStatus = false, error = null) }
                                _storageLimitPopup.value = sizeAlert
                                return@onSuccess
                            }

                            val statusRes = if (payload.isInlineEligible) {
                                val inlineB64 = withContext(Dispatchers.IO) {
                                    Base64.encodeToString(payload.bytes, Base64.NO_WRAP)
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
                                    mediaChunksBase64 = emptyList(),
                                    thumbnailBase64 = payload.thumbnailBase64,
                                    mediaDurationSec = payload.durationSec,
                                    mediaSizeBytes = payload.sizeBytes
                                )
                            } else {
                                val expectedChunks = MediaAttachmentHelper.calculateChunkCount(payload.sizeBytes)
                                repository.postStatusStreaming(
                                    myProfile = myProfile,
                                    friendUids = friendUids,
                                    text = caption,
                                    bgColor = bgColor,
                                    moodEmoji = moodEmoji,
                                    mediaType = mediaType,
                                    mediaMimeType = payload.mimeType,
                                    thumbnailBase64 = payload.thumbnailBase64,
                                    mediaDurationSec = payload.durationSec,
                                    mediaSizeBytes = payload.sizeBytes,
                                    expectedChunkCount = expectedChunks
                                ) { uploadChunk ->
                                    var count = 0
                                    MediaAttachmentHelper.forEachRawChunk(payload) { idx, _, rawChunk ->
                                        val chunkB64 = Base64.encodeToString(rawChunk, Base64.NO_WRAP)
                                        uploadChunk(idx, chunkB64)
                                        count++
                                    }
                                    count
                                }
                            }
                            statusRes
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
                        } finally {
                            payload.cleanupTempFile()
                        }
                    }
                    .onFailure { err ->
                        val errMsg = err.localizedMessage ?: "Couldn't prepare media for status"
                        _actionState.update {
                            it.copy(
                                isPostingStatus = false,
                                error = if (errMsg.contains("150 MB", ignoreCase = true)) null else errMsg
                            )
                        }
                        if (errMsg.contains("150 MB", ignoreCase = true)) {
                            _storageLimitPopup.value = ServerStorageQuotaManager.validateStatusUpload(
                                mediaType = mediaType,
                                newMediaSizeBytes = ServerStorageQuotaManager.MAX_STATUS_VIDEO_COMBINED_BYTES + 1L,
                                myActiveStatuses = myActiveStatuses
                            )
                        }
                    }
            } finally {
                // Guarantee the "Uploading your 24-hour status…" banner ALWAYS clears
                _actionState.update { it.copy(isPostingStatus = false) }
            }
        }
    }

    suspend fun loadStatusMediaFile(status: FriendStatus): Result<File> = runCatching {
        val fallbackName = when (status.mediaTypeEnum) {
            StatusMediaType.VIDEO -> "status_video.mp4"
            StatusMediaType.AUDIO -> "status_audio.m4a"
            StatusMediaType.IMAGE -> "status_photo.jpg"
            StatusMediaType.TEXT -> "status.txt"
        }
        val targetFile = MediaAttachmentHelper.createTempMediaFileTarget(
            context = appContext,
            id = "st_${status.id}",
            originalName = fallbackName,
            mimeType = status.mediaMimeType ?: "application/octet-stream"
        )
        if (!status.mediaBase64.isNullOrBlank()) {
            val rawBytes = Base64.decode(status.mediaBase64, Base64.NO_WRAP)
            withContext(Dispatchers.IO) {
                FileOutputStream(targetFile).use { it.write(rawBytes) }
            }
            targetFile
        } else if (status.mediaChunkCount > 0) {
            val chunks = repository.loadStatusMediaChunks(status.id, currentUserId).getOrThrow()
            require(chunks.isNotEmpty()) { "Status media unavailable." }
            withContext(Dispatchers.IO) {
                FileOutputStream(targetFile).use { out ->
                    chunks.sortedBy { it.chunkIndex }.forEach { ch ->
                        out.write(Base64.decode(ch.dataBase64, Base64.NO_WRAP))
                    }
                }
            }
            targetFile
        } else {
            error("Status media is empty.")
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

    fun editTextStatus(
        oldStatusId: String,
        newCaption: String,
        newBgColor: StatusBgColor,
        newMoodEmoji: String
    ) {
        val myProfile = _actionState.value.profile ?: return
        val trimmed = newCaption.trim()
        if (trimmed.isEmpty()) return
        val friendUids = friends.value.map { it.friendUid }

        viewModelScope.launch {
            _actionState.update { it.copy(isPostingStatus = true, error = null) }
            try {
                repository.postStatus(
                    myProfile = myProfile,
                    friendUids = friendUids,
                    text = trimmed,
                    bgColor = newBgColor,
                    moodEmoji = newMoodEmoji,
                    mediaType = StatusMediaType.TEXT
                )
                    .onSuccess {
                        if (oldStatusId.isNotBlank()) {
                            repository.deleteStatus(oldStatusId)
                        }
                        _actionState.update {
                            it.copy(isPostingStatus = false, message = "Status updated")
                        }
                    }
                    .onFailure { err ->
                        _actionState.update {
                            it.copy(
                                isPostingStatus = false,
                                error = err.localizedMessage ?: "Couldn't update status"
                            )
                        }
                    }
            } finally {
                _actionState.update { it.copy(isPostingStatus = false) }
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
        if (blockedUsers.value.any { it.blockedUid == friend.friendUid }) {
            _actionState.update {
                it.copy(error = "You blocked this contact. Unblock them in Privacy & Security before calling.")
            }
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
        AppCallRuntime.acceptCall(callId)
    }

    fun declineCall(callId: String) {
        AppCallRuntime.declineCall(callId)
    }

    fun endCall(callId: String) {
        AppCallRuntime.endCall(callId)
    }

    fun onCallPermissionsUpdated() {
        AppCallRuntime.onPermissionsUpdated()
    }

    fun minimizeCall() {
        AppCallRuntime.minimize()
    }

    fun expandCall() {
        AppCallRuntime.expand()
    }

    fun toggleCallMute() {
        AppCallRuntime.toggleMute()
    }

    fun toggleCallSpeaker() {
        AppCallRuntime.toggleSpeaker()
    }

    fun toggleCallCamera() {
        AppCallRuntime.toggleCamera()
    }

    fun switchCallCamera() {
        AppCallRuntime.switchCamera()
    }

    fun toggleCallNoiseCancellation() {
        AppCallRuntime.toggleNoiseCancellation()
    }

    fun toggleCallRecording() {
        AppCallRuntime.toggleCallRecording()
    }

    fun onCallCameraPermissionDenied() {
        AppCallRuntime.onCameraPermissionDenied()
    }

    fun setCallVideoResolution(resolution: CallVideoResolution) {
        _callVideoResolution.value = resolution
        CallSettingsStore.saveVideoResolution(appContext, resolution)
        AppCallRuntime.updateVideoResolution(resolution)
        val curApp = AppSettingsStore.settingsFlow.value
        persistCallMediaSettingsToServer(
            videoResolution = resolution,
            communicationPreferences = _communicationPreferences.value,
            dataSaverEnabled = curApp.dataSaverEnabled
        )
        _actionState.update {
            it.copy(message = "Call video resolution set to ${resolution.shortLabel}", error = null)
        }
    }

    fun updateCommunicationPreferences(updated: CommunicationPreferences) {
        _communicationPreferences.value = updated
        CallSettingsStore.saveCommunicationPreferences(appContext, updated)
        val curApp = AppSettingsStore.settingsFlow.value
        persistCallMediaSettingsToServer(
            videoResolution = _callVideoResolution.value,
            communicationPreferences = updated,
            dataSaverEnabled = curApp.dataSaverEnabled
        )
    }

    fun syncDataSaverPrefToServer(dataSaverEnabled: Boolean) {
        persistCallMediaSettingsToServer(
            videoResolution = _callVideoResolution.value,
            communicationPreferences = _communicationPreferences.value,
            dataSaverEnabled = dataSaverEnabled
        )
    }

    fun resetCallMediaSettingsToDefaults() {
        val defaultRes = CallVideoResolution.MEDIUM
        val defaultComm = CommunicationPreferences()
        _callVideoResolution.value = defaultRes
        _communicationPreferences.value = defaultComm
        CallSettingsStore.saveVideoResolution(appContext, defaultRes)
        CallSettingsStore.saveCommunicationPreferences(appContext, defaultComm)
        AppCallRuntime.updateVideoResolution(defaultRes)
        persistCallMediaSettingsToServer(
            videoResolution = defaultRes,
            communicationPreferences = defaultComm,
            dataSaverEnabled = false
        )
    }

    fun observeCallSignals(callId: String): Flow<List<CallSignal>> =
        repository.observeCallSignals(callId, currentUserId)
            .catch { err -> handleStreamError(err, "callSignals"); emit(emptyList()) }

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

    fun clearNotices() {
        _actionState.update { it.copy(message = null, error = null) }
    }

    fun releaseCallRuntimeOnSignOut() {
        AppCallRuntime.releaseForSignOut()
    }

    // --- WhatsApp-Style Group Chats (Create, Add People, Message, Media, Leave) ---

    fun createGroup(
        name: String,
        selectedFriends: List<FriendRecord>,
        description: String = "",
        colorIndex: Int = 0
    ) {
        val myProfile = _actionState.value.profile ?: return
        val members = selectedFriends.map { friend ->
            friend.friendUid to friend.resolvedDisplayName(presences.value[friend.friendUid])
        }
        viewModelScope.launch {
            groupRepository.createGroup(
                myProfile = myProfile,
                groupName = name,
                selectedMembers = members,
                description = description,
                avatarColorIndex = colorIndex
            ).onSuccess { created ->
                _actionState.update { it.copy(message = "Group \"${created.name}\" created", error = null) }
                openGroupChat(created)
            }.onFailure { err ->
                _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't create group") }
            }
        }
    }

    fun openGroupChat(group: FriendGroup) {
        closeEncryptedChat()
        groupCollectJob?.cancel()
        _groupChatState.value = GroupChatUiState(group = group)
        groupCollectJob = viewModelScope.launch {
            groupRepository.observeGroupMessages(group.id)
                .catch { err -> handleStreamError(err, "groupMessages") }
                .collect { messages ->
                    val currentPaths = _groupChatState.value.localFilePaths.toMutableMap()
                    messages.forEach { msg ->
                        if (msg.messageTypeEnum == ChatMessageType.IMAGE &&
                            !msg.deletedForEveryone &&
                            !msg.inlineMediaBase64.isNullOrBlank() &&
                            currentPaths[msg.id].isNullOrBlank()
                        ) {
                            groupRepository.downloadGroupAttachmentToAppStorage(appContext, msg)
                                .onSuccess { savedFile ->
                                    currentPaths[msg.id] = savedFile.absolutePath
                                }
                        }
                    }
                    _groupChatState.update {
                        it.copy(
                            messages = messages,
                            localFilePaths = currentPaths
                        )
                    }
                }
        }
    }

    fun closeGroupChat() {
        groupCollectJob?.cancel()
        groupCollectJob = null
        _groupChatState.value = GroupChatUiState()
    }

    fun sendGroupMessage(text: String) {
        val group = _groupChatState.value.group ?: return
        val myProfile = _actionState.value.profile ?: return
        viewModelScope.launch {
            _groupChatState.update { it.copy(isSending = true, error = null) }
            groupRepository.sendGroupTextMessage(group, myProfile, text)
                .onFailure { err ->
                    _groupChatState.update { it.copy(error = err.localizedMessage ?: "Failed to send message") }
                }
            _groupChatState.update { it.copy(isSending = false) }
        }
    }

    fun sendGroupMediaAttachment(type: ChatMessageType, uri: Uri, caption: String = "") {
        val group = _groupChatState.value.group ?: return
        val myProfile = _actionState.value.profile ?: return
        val settings = AppSettingsStore.current(appContext)
        val compressMedia = settings.compressMediaEnabled || settings.dataSaverEnabled
        val quality = if (settings.dataSaverEnabled) MediaShareQuality.DATA_SAVER else MediaShareQuality.STANDARD

        viewModelScope.launch {
            _groupChatState.update { it.copy(isSending = true, error = null) }
            val prep = withContext(Dispatchers.IO) {
                when (type) {
                    ChatMessageType.IMAGE -> MediaAttachmentHelper.prepareImagePayload(
                        context = appContext,
                        uri = uri,
                        mediaQuality = quality,
                        autoCompress = compressMedia,
                        preserveOriginalFilename = true
                    )
                    ChatMessageType.VIDEO -> MediaAttachmentHelper.prepareBinaryPayload(
                        context = appContext,
                        uri = uri,
                        fallbackMimeType = "video/mp4",
                        extractVideoThumbnail = false,
                        extractAudioOrVideoDuration = true,
                        preserveOriginalFilename = true,
                        autoCompressVideo = compressMedia,
                        mediaQuality = quality
                    )
                    ChatMessageType.AUDIO -> MediaAttachmentHelper.prepareBinaryPayload(
                        context = appContext,
                        uri = uri,
                        fallbackMimeType = "audio/mp4",
                        extractVideoThumbnail = false,
                        extractAudioOrVideoDuration = true,
                        preserveOriginalFilename = true
                    )
                    else -> MediaAttachmentHelper.prepareBinaryPayload(
                        context = appContext,
                        uri = uri,
                        fallbackMimeType = "application/octet-stream",
                        preserveOriginalFilename = true
                    )
                }
            }
            prep.onSuccess { payload ->
                groupRepository.sendGroupMediaMessage(group, myProfile, type, caption, payload)
                    .onSuccess { msgId ->
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val temp = payload.tempFile ?: MediaAttachmentHelper.writeTempMediaFile(
                                    context = appContext,
                                    id = "grp_send_$msgId",
                                    originalName = payload.fileName,
                                    mimeType = payload.mimeType,
                                    bytes = payload.bytes
                                )
                                val saved = com.example.storage.AppLocalStorageManager.saveMediaToAppStorage(
                                    context = appContext,
                                    sourceFile = temp,
                                    messageType = type,
                                    fileName = payload.fileName,
                                    mimeType = payload.mimeType
                                )
                                _groupChatState.update {
                                    it.copy(localFilePaths = it.localFilePaths + (msgId to saved.file.absolutePath))
                                }
                            }
                            runCatching { payload.tempFile?.delete() }
                        }
                    }
                    .onFailure { err ->
                        _groupChatState.update { it.copy(error = err.localizedMessage ?: "Failed to send attachment") }
                    }
            }.onFailure { err ->
                _groupChatState.update { it.copy(error = err.localizedMessage ?: "Could not prepare attachment") }
            }
            _groupChatState.update { it.copy(isSending = false) }
        }
    }

    suspend fun downloadGroupAttachment(message: GroupChatMessage): Result<File> {
        val result = groupRepository.downloadGroupAttachmentToAppStorage(appContext, message)
        result.onSuccess { file ->
            _groupChatState.update {
                it.copy(localFilePaths = it.localFilePaths + (message.id to file.absolutePath))
            }
        }
        return result
    }

    fun deleteGroupMessage(messageId: String) {
        val group = _groupChatState.value.group ?: return
        viewModelScope.launch {
            groupRepository.deleteGroupMessageForEveryone(group.id, messageId)
        }
    }

    fun addPeopleToGroup(selectedFriends: List<FriendRecord>) {
        val group = _groupChatState.value.group ?: return
        val myName = _actionState.value.profile?.displayName?.ifBlank { "Someone" } ?: "Someone"
        val pairs = selectedFriends.map { friend ->
            friend.friendUid to friend.resolvedDisplayName(presences.value[friend.friendUid])
        }
        viewModelScope.launch {
            groupRepository.addMembersToGroup(group, myName, pairs)
                .onSuccess { added ->
                    if (added > 0) {
                        val label = if (added == 1) "1 person" else "$added people"
                        _actionState.update { it.copy(message = "Added $label to ${group.name}", error = null) }
                    }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't add people to group") }
                }
        }
    }

    fun removeMemberFromGroup(targetUid: String) {
        val group = _groupChatState.value.group ?: return
        viewModelScope.launch {
            groupRepository.removeMemberFromGroup(group, targetUid)
                .onSuccess {
                    _actionState.update { it.copy(message = "Member removed from group", error = null) }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't remove member") }
                }
        }
    }

    fun renameGroup(newName: String) {
        val group = _groupChatState.value.group ?: return
        viewModelScope.launch {
            groupRepository.renameGroup(group, newName)
                .onSuccess {
                    _actionState.update { it.copy(message = "Group renamed to $newName", error = null) }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't rename group") }
                }
        }
    }

    fun leaveGroup() {
        val group = _groupChatState.value.group ?: return
        viewModelScope.launch {
            groupRepository.leaveGroup(group)
                .onSuccess {
                    closeGroupChat()
                    _actionState.update { it.copy(message = "Left \"${group.name}\"", error = null) }
                }
                .onFailure { err ->
                    _actionState.update { it.copy(error = err.localizedMessage ?: "Couldn't leave group") }
                }
        }
    }

    override fun onCleared() {
        // Keep active calls running inside process-scoped AppCallRuntime + OngoingCallService
        // even when MainActivity is closed or swiped away from recents!
        AppCallRuntime.detachUiCallbacks()
        ProcessLifecycleOwner.get().lifecycle.removeObserver(this)
        presenceHeartbeatJob?.cancel()
        chatCollectJob?.cancel()
        groupCollectJob?.cancel()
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

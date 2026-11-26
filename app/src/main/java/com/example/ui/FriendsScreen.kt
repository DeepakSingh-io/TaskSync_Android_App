package com.example.ui

import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.friends.CallRecordingItem
import com.example.friends.CallSession
import com.example.friends.CallStatus
import com.example.friends.CallType
import com.example.friends.ChatCryptoManager
import com.example.friends.ChatMessageType
import com.example.friends.ChatThreadSummary
import com.example.friends.DecryptedChatMessage
import com.example.friends.FriendRecord
import com.example.friends.FriendStatus
import com.example.friends.MediaAttachmentHelper
import com.example.friends.PreparedMediaPayload
import com.example.friends.StatusBgColor
import com.example.friends.StatusInteraction
import com.example.friends.StatusMediaType
import com.example.friends.UserDirectoryEntry
import com.example.friends.UserPresence
import com.example.ui.theme.CallConnectedGreenDark
import com.example.ui.theme.CallConnectedGreenLight
import com.example.ui.theme.CallMissedRedDark
import com.example.ui.theme.CallMissedRedLight
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class ChatsSubTab(val label: String) {
    CHATS("Chats"),
    STATUS("Status"),
    CALLS("Calls")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsScreen(
    currentUserId: String,
    myDisplayName: String,
    actionState: FriendsActionState,
    chatState: EncryptedChatUiState,
    friends: List<FriendRecord>,
    presences: Map<String, UserPresence>,
    chatSummaries: Map<String, ChatThreadSummary>,
    unreadFriendUids: Set<String>,
    unreadSendersCount: Int,
    statuses: List<FriendStatus>,
    seenStatusIds: Set<String>,
    myStatusInteractions: Map<String, List<StatusInteraction>>,
    likedFriendStatusIds: Set<String>,
    calls: List<CallSession>,
    callRecordings: List<CallRecordingItem>,
    notificationCount: Int,
    onOpenNotifications: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchById: () -> Unit,
    onSendRequest: (UserDirectoryEntry) -> Unit,
    onRemoveFriends: (List<FriendRecord>) -> Unit,
    onBlockFriends: (List<FriendRecord>) -> Unit,
    onRenameFriend: (String, String) -> Unit,
    onClearFriendNickname: (String) -> Unit,
    onOpenEncryptedChat: (FriendRecord) -> Unit,
    onCloseEncryptedChat: () -> Unit,
    onSendEncryptedMessage: (String) -> Unit,
    onSendMediaAttachment: (ChatMessageType, Uri, String) -> Unit,
    onSendVoiceNote: (PreparedMediaPayload) -> Unit,
    onDecryptAttachmentFile: suspend (DecryptedChatMessage) -> Result<File>,
    onUpdateChatPassphrase: (String) -> Unit,
    onDeleteChatMessagesForMe: (List<String>) -> Unit,
    onDeleteChatMessagesForEveryone: (List<String>) -> Unit,
    onPostMediaStatus: (
        mediaType: StatusMediaType,
        caption: String,
        bgColor: StatusBgColor,
        moodEmoji: String,
        mediaUri: Uri?,
        preparedAudio: PreparedMediaPayload?
    ) -> Unit,
    onLoadStatusMediaFile: suspend (FriendStatus) -> Result<File>,
    onDeleteStatus: (String) -> Unit,
    onMarkStatusViewed: (FriendStatus) -> Unit,
    onToggleStatusLike: (FriendStatus) -> Unit,
    onStartAudioCall: (FriendRecord) -> Unit,
    onStartVideoCall: (FriendRecord) -> Unit,
    onDeleteCallRecords: (List<String>) -> Unit,
    onDeleteCallRecordings: (List<CallRecordingItem>) -> Unit,
    onExportCallRecording: (CallRecordingItem, Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    // Full-screen Encrypted Chat view (Audio/Video Call icons live inside here)
    if (chatState.friend != null) {
        val activeFriend = chatState.friend
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            EncryptedChatScreen(
                chatState = chatState,
                friendPresence = presences[activeFriend.friendUid],
                onBack = onCloseEncryptedChat,
                onRenameFriend = { newName -> onRenameFriend(activeFriend.friendUid, newName) },
                onClearFriendNickname = { onClearFriendNickname(activeFriend.friendUid) },
                onSendMessage = onSendEncryptedMessage,
                onSendMediaAttachment = onSendMediaAttachment,
                onSendVoiceNote = onSendVoiceNote,
                onDecryptAttachmentFile = onDecryptAttachmentFile,
                onUpdatePassphrase = onUpdateChatPassphrase,
                onDeleteMessagesForMe = onDeleteChatMessagesForMe,
                onDeleteMessagesForEveryone = onDeleteChatMessagesForEveryone,
                onBlockFriend = { onBlockFriends(listOf(activeFriend)) },
                onStartAudioCall = { onStartAudioCall(activeFriend) },
                onStartVideoCall = { onStartVideoCall(activeFriend) }
            )
        }
        return
    }

    var selectedTabIndex by remember { mutableIntStateOf(0) }
    var showAddFriendBar by remember { mutableStateOf(false) }
    var selectedFriendUids by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDeleteContactsDialog by remember { mutableStateOf(false) }
    var showBlockContactsDialog by remember { mutableStateOf(false) }
    var selectedCallIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedRecordingPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDeleteCallsDialog by remember { mutableStateOf(false) }
    var showCreateStatusDialog by remember { mutableStateOf(false) }
    var viewingStatuses by remember { mutableStateOf<Pair<List<FriendStatus>, Int>?>(null) }

    val activeStatusAuthorUids = remember(statuses) {
        statuses.map { it.authorUid }.toSet()
    }
    val unseenStatusAuthorUids = remember(statuses, currentUserId, seenStatusIds) {
        statuses.filter { it.authorUid != currentUserId && it.id !in seenStatusIds }
            .map { it.authorUid }
            .toSet()
    }
    // Count how many NEW (unseen) friend statuses arrived, NOT how many people posted
    val newFriendStatusCount = remember(statuses, currentUserId, seenStatusIds) {
        statuses.count { it.authorUid != currentUserId && it.id !in seenStatusIds }
    }
    val friendsByUid = remember(friends) { friends.associateBy { it.friendUid } }

    // Sort chats: unread first, then most recent activity, then alphabetically by live/custom name
    val sortedFriends = remember(friends, presences, unreadFriendUids, chatSummaries, currentUserId) {
        friends.sortedWith(
            compareByDescending<FriendRecord> { it.friendUid in unreadFriendUids }
                .thenByDescending { friend ->
                    val chatId = ChatCryptoManager.computeChatId(currentUserId, friend.friendUid)
                    chatSummaries[chatId]?.lastMessageAtMillis ?: 0L
                }
                .thenBy { it.resolvedDisplayName(presences[it.friendUid]).lowercase() }
        )
    }

    val selectedFriends = remember(sortedFriends, selectedFriendUids) {
        sortedFriends.filter { it.friendUid in selectedFriendUids }
    }
    val isSelectionMode = selectedTabIndex == ChatsSubTab.CHATS.ordinal && selectedFriends.isNotEmpty()

    val selectedCalls = remember(calls, selectedCallIds) {
        calls.filter { it.id in selectedCallIds }
    }
    val selectedRecordings = remember(callRecordings, selectedRecordingPaths) {
        callRecordings.filter { it.file.absolutePath in selectedRecordingPaths }
    }
    val totalSelectedCallItems = selectedCalls.size + selectedRecordings.size
    val totalSelectableCallItems = calls.size + callRecordings.size
    val isCallSelectionMode = selectedTabIndex == ChatsSubTab.CALLS.ordinal && totalSelectedCallItems > 0

    BackHandler(enabled = isSelectionMode || isCallSelectionMode) {
        if (isSelectionMode) {
            selectedFriendUids = emptySet()
        }
        if (isCallSelectionMode) {
            selectedCallIds = emptySet()
            selectedRecordingPaths = emptySet()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .align(Alignment.TopCenter)
        ) {
            // Top Header Bar — switches to contextual selection bar in Chats or Calls
            if (isSelectionMode) {
                WhatsAppSelectionTopBar(
                    selectedCount = selectedFriends.size,
                    onClearSelection = { selectedFriendUids = emptySet() },
                    onDeleteClick = { showDeleteContactsDialog = true },
                    onBlockClick = { showBlockContactsDialog = true },
                    deleteTag = "chats_selection_delete_button",
                    blockTag = "chats_selection_block_button"
                )
            } else if (isCallSelectionMode) {
                CallsSelectionTopBar(
                    selectedCount = totalSelectedCallItems,
                    allSelected = totalSelectableCallItems > 0 && totalSelectedCallItems == totalSelectableCallItems,
                    onClearSelection = {
                        selectedCallIds = emptySet()
                        selectedRecordingPaths = emptySet()
                    },
                    onToggleSelectAll = {
                        if (totalSelectedCallItems == totalSelectableCallItems) {
                            selectedCallIds = emptySet()
                            selectedRecordingPaths = emptySet()
                        } else {
                            selectedCallIds = calls.map { it.id }.toSet()
                            selectedRecordingPaths = callRecordings.map { it.file.absolutePath }.toSet()
                        }
                    },
                    onDeleteClick = { showDeleteCallsDialog = true }
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 10.dp, top = 12.dp, bottom = 6.dp)
                ) {
                    Text(
                        text = "Chats",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                selectedTabIndex = ChatsSubTab.CHATS.ordinal
                                showAddFriendBar = !showAddFriendBar
                            },
                            modifier = Modifier.testTag("toggle_add_friend_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PersonAdd,
                                contentDescription = "Add chat by ID",
                                tint = if (showAddFriendBar) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                        IconButton(
                            onClick = onOpenNotifications,
                            modifier = Modifier.testTag("friends_notifications_button")
                        ) {
                            BadgedBox(
                                badge = {
                                    if (notificationCount > 0) {
                                        Badge(
                                            containerColor = MaterialTheme.colorScheme.tertiary,
                                            contentColor = MaterialTheme.colorScheme.onTertiary
                                        ) {
                                            Text("$notificationCount")
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Notifications,
                                    contentDescription = "Chat requests & notifications"
                                )
                            }
                        }
                    }
                }
            }

            // Sub-Tabs: Chats (shows count of distinct people who texted you!) | Status | Calls
            PrimaryTabRow(
                selectedTabIndex = selectedTabIndex,
                containerColor = MaterialTheme.colorScheme.background
            ) {
                ChatsSubTab.entries.forEachIndexed { index, tab ->
                    val badgeNum = when (tab) {
                        ChatsSubTab.CHATS -> unreadSendersCount
                        ChatsSubTab.STATUS -> newFriendStatusCount
                        ChatsSubTab.CALLS -> 0
                    }
                    Tab(
                        selected = selectedTabIndex == index,
                        onClick = {
                            selectedTabIndex = index
                            if (index != ChatsSubTab.CHATS.ordinal) {
                                selectedFriendUids = emptySet()
                            }
                            if (index != ChatsSubTab.CALLS.ordinal) {
                                selectedCallIds = emptySet()
                                selectedRecordingPaths = emptySet()
                            }
                        },
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = tab.label,
                                    fontWeight = if (selectedTabIndex == index) FontWeight.SemiBold else FontWeight.Medium
                                )
                                if (badgeNum > 0) {
                                    Surface(
                                        color = if (selectedTabIndex == index) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer
                                        },
                                        shape = CircleShape
                                    ) {
                                        Text(
                                            text = "$badgeNum",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selectedTabIndex == index) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            },
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        },
                        modifier = Modifier.testTag("chats_subtab_${tab.name.lowercase()}")
                    )
                }
            }

            if (actionState.message != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = actionState.message,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
            if (actionState.error != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = actionState.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }

            when (ChatsSubTab.entries[selectedTabIndex]) {
                ChatsSubTab.CHATS -> {
                    ChatsListTabContent(
                        currentUserId = currentUserId,
                        actionState = actionState,
                        friends = sortedFriends,
                        presences = presences,
                        chatSummaries = chatSummaries,
                        unreadFriendUids = unreadFriendUids,
                        activeStatusAuthorUids = activeStatusAuthorUids,
                        unseenStatusAuthorUids = unseenStatusAuthorUids,
                        statuses = statuses,
                        notificationCount = notificationCount,
                        showAddFriendBar = !isSelectionMode && (showAddFriendBar || friends.isEmpty()),
                        selectedFriendUids = selectedFriendUids,
                        onToggleSelectFriend = { friendUid ->
                            selectedFriendUids = if (friendUid in selectedFriendUids) {
                                selectedFriendUids - friendUid
                            } else {
                                selectedFriendUids + friendUid
                            }
                        },
                        onOpenNotifications = onOpenNotifications,
                        onSearchQueryChange = onSearchQueryChange,
                        onSearchById = onSearchById,
                        onSendRequest = onSendRequest,
                        onOpenChat = onOpenEncryptedChat,
                        onViewFriendStatus = { friendUid ->
                            val list = statuses
                                .filter { it.authorUid == friendUid }
                                .sortedBy { it.createdAtMillis }
                            if (list.isNotEmpty()) {
                                val firstUnseen = list.indexOfFirst { it.id !in seenStatusIds }.coerceAtLeast(0)
                                viewingStatuses = list to firstUnseen
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                ChatsSubTab.STATUS -> {
                    StatusTabContent(
                        currentUserId = currentUserId,
                        myName = myDisplayName,
                        myAvatarBase64 = actionState.profile?.avatarBase64,
                        friendsByUid = friendsByUid,
                        presences = presences,
                        statuses = statuses,
                        seenStatusIds = seenStatusIds,
                        myStatusInteractions = myStatusInteractions,
                        isPostingStatus = actionState.isPostingStatus,
                        onOpenCreateStatus = { showCreateStatusDialog = true },
                        onViewStatuses = { list, startIdx -> viewingStatuses = list to startIdx },
                        modifier = Modifier.weight(1f)
                    )
                }

                ChatsSubTab.CALLS -> {
                    CallsTabContent(
                        currentUserId = currentUserId,
                        friends = friends,
                        friendsByUid = friendsByUid,
                        presences = presences,
                        calls = calls,
                        callRecordings = callRecordings,
                        selectedCallIds = selectedCallIds,
                        selectedRecordingPaths = selectedRecordingPaths,
                        onToggleSelectCall = { callId ->
                            selectedCallIds = if (callId in selectedCallIds) {
                                selectedCallIds - callId
                            } else {
                                selectedCallIds + callId
                            }
                        },
                        onToggleSelectRecording = { path ->
                            selectedRecordingPaths = if (path in selectedRecordingPaths) {
                                selectedRecordingPaths - path
                            } else {
                                selectedRecordingPaths + path
                            }
                        },
                        onStartAudioCall = onStartAudioCall,
                        onStartVideoCall = onStartVideoCall,
                        onExportCallRecording = onExportCallRecording,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (ChatsSubTab.entries[selectedTabIndex] == ChatsSubTab.STATUS) {
            FloatingActionButton(
                onClick = { showCreateStatusDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(20.dp)
                    .testTag("fab_new_status")
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Post new status")
            }
        }
    }

    if (showCreateStatusDialog) {
        CreateStatusDialog(
            onDismiss = { showCreateStatusDialog = false },
            onPostMediaStatus = onPostMediaStatus
        )
    }

    viewingStatuses?.let { (activeList, startIdx) ->
        val authorUid = activeList.firstOrNull()?.authorUid
        val freshList = if (authorUid != null) {
            statuses.filter { it.authorUid == authorUid }.sortedBy { it.createdAtMillis }
        } else {
            emptyList()
        }
        val resolved = if (freshList.isNotEmpty()) freshList else activeList
        val authorAvatar = if (authorUid == currentUserId) {
            actionState.profile?.avatarBase64
        } else {
            presences[authorUid]?.avatarBase64
        }
        val authorDisplayName = if (authorUid == currentUserId) {
            myDisplayName
        } else {
            friendsByUid[authorUid]?.resolvedDisplayName(presences[authorUid])
                ?: presences[authorUid]?.displayName?.takeIf { it.isNotBlank() }
                ?: resolved.firstOrNull()?.authorName
                ?: "Chat"
        }
        FullScreenStatusViewer(
            statuses = resolved,
            currentUserId = currentUserId,
            authorDisplayName = authorDisplayName,
            authorAvatarBase64 = authorAvatar,
            initialIndex = startIdx,
            friendsByUid = friendsByUid,
            presences = presences,
            myStatusInteractions = myStatusInteractions,
            likedStatusIds = likedFriendStatusIds,
            onMarkViewed = onMarkStatusViewed,
            onToggleLike = onToggleStatusLike,
            onLoadMediaFile = onLoadStatusMediaFile,
            onDelete = onDeleteStatus,
            onDismiss = { viewingStatuses = null }
        )
    }

    if (showDeleteContactsDialog && selectedFriends.isNotEmpty()) {
        val label = if (selectedFriends.size == 1) {
            selectedFriends.first().resolvedDisplayName(presences[selectedFriends.first().friendUid])
        } else {
            "${selectedFriends.size} selected chats"
        }
        AlertDialog(
            onDismissRequest = { showDeleteContactsDialog = false },
            title = {
                Text(if (selectedFriends.size == 1) "Delete Chat?" else "Delete ${selectedFriends.size} Chats?")
            },
            text = {
                Text("Remove $label from your Chats list? You can add them again later using their Profile ID.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targets = selectedFriends
                        showDeleteContactsDialog = false
                        selectedFriendUids = emptySet()
                        onRemoveFriends(targets)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_chats_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteContactsDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showBlockContactsDialog && selectedFriends.isNotEmpty()) {
        val label = if (selectedFriends.size == 1) {
            selectedFriends.first().resolvedDisplayName(presences[selectedFriends.first().friendUid])
        } else {
            "${selectedFriends.size} selected users"
        }
        AlertDialog(
            onDismissRequest = { showBlockContactsDialog = false },
            title = {
                Text(if (selectedFriends.size == 1) "Block User?" else "Block ${selectedFriends.size} Users?")
            },
            text = {
                Text("Block $label? They will be removed from your Chats list and blocked from sending requests. You can unblock them anytime in Settings > Blocked Users.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targets = selectedFriends
                        showBlockContactsDialog = false
                        selectedFriendUids = emptySet()
                        onBlockFriends(targets)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_block_chats_button")
                ) {
                    Text("Block")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBlockContactsDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteCallsDialog && totalSelectedCallItems > 0) {
        val titleText = when {
            selectedCalls.isNotEmpty() && selectedRecordings.isEmpty() ->
                if (selectedCalls.size == 1) "Delete Call Record?" else "Delete ${selectedCalls.size} Call Records?"
            selectedRecordings.isNotEmpty() && selectedCalls.isEmpty() ->
                if (selectedRecordings.size == 1) "Delete Call Recording?" else "Delete ${selectedRecordings.size} Recordings?"
            else -> "Delete $totalSelectedCallItems Selected Items?"
        }
        val bodyText = when {
            selectedCalls.isNotEmpty() && selectedRecordings.isEmpty() ->
                if (selectedCalls.size == 1) {
                    "Remove this call from your call history?"
                } else {
                    "Remove ${selectedCalls.size} selected calls from your call history?"
                }
            selectedRecordings.isNotEmpty() && selectedCalls.isEmpty() ->
                if (selectedRecordings.size == 1) {
                    "Permanently delete this saved call audio recording from your device?"
                } else {
                    "Permanently delete ${selectedRecordings.size} saved call audio recordings from your device?"
                }
            else ->
                "Delete ${selectedCalls.size} call record(s) and ${selectedRecordings.size} saved call recording(s)?"
        }
        AlertDialog(
            onDismissRequest = { showDeleteCallsDialog = false },
            title = { Text(titleText) },
            text = { Text(bodyText) },
            confirmButton = {
                Button(
                    onClick = {
                        val callIdsToDelete = selectedCalls.map { it.id }
                        val recordingsToDelete = selectedRecordings
                        showDeleteCallsDialog = false
                        selectedCallIds = emptySet()
                        selectedRecordingPaths = emptySet()
                        if (callIdsToDelete.isNotEmpty()) {
                            onDeleteCallRecords(callIdsToDelete)
                        }
                        if (recordingsToDelete.isNotEmpty()) {
                            onDeleteCallRecordings(recordingsToDelete)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_calls_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteCallsDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun CallsSelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onClearSelection: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        tonalElevation = 3.dp,
        shadowElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
        ) {
            IconButton(
                onClick = onClearSelection,
                modifier = Modifier.testTag("calls_selection_clear_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Clear call selection",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Text(
                text = "$selectedCount selected",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 6.dp)
            )
            IconButton(
                onClick = onToggleSelectAll,
                modifier = Modifier.testTag("calls_selection_select_all_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.SelectAll,
                    contentDescription = if (allSelected) "Deselect all calls" else "Select all calls",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            IconButton(
                onClick = onDeleteClick,
                modifier = Modifier.testTag("calls_selection_delete_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "Delete selected calls",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
internal fun WhatsAppSelectionTopBar(
    selectedCount: Int,
    onClearSelection: () -> Unit,
    onDeleteClick: () -> Unit,
    onBlockClick: () -> Unit,
    deleteTag: String,
    blockTag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        tonalElevation = 3.dp,
        shadowElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
        ) {
            IconButton(
                onClick = onClearSelection,
                modifier = Modifier.testTag("selection_clear_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Clear selection",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Text(
                text = "$selectedCount selected",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 6.dp)
            )
            IconButton(
                onClick = onDeleteClick,
                modifier = Modifier.testTag(deleteTag)
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "Delete selected",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            IconButton(
                onClick = onBlockClick,
                modifier = Modifier.testTag(blockTag)
            ) {
                Icon(
                    imageVector = Icons.Filled.Block,
                    contentDescription = "Block user",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun ChatsListTabContent(
    currentUserId: String,
    actionState: FriendsActionState,
    friends: List<FriendRecord>,
    presences: Map<String, UserPresence>,
    chatSummaries: Map<String, ChatThreadSummary>,
    unreadFriendUids: Set<String>,
    activeStatusAuthorUids: Set<String>,
    unseenStatusAuthorUids: Set<String>,
    statuses: List<FriendStatus>,
    notificationCount: Int,
    showAddFriendBar: Boolean,
    selectedFriendUids: Set<String>,
    onToggleSelectFriend: (String) -> Unit,
    onOpenNotifications: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchById: () -> Unit,
    onSendRequest: (UserDirectoryEntry) -> Unit,
    onOpenChat: (FriendRecord) -> Unit,
    onViewFriendStatus: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        contentPadding = PaddingValues(vertical = 10.dp),
        modifier = modifier.fillMaxSize()
    ) {
        if (notificationCount > 0) {
            item(key = "pending_alerts_banner") {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenNotifications)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "$notificationCount pending request or shared item",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "View",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        item(key = "search_section") {
            AnimatedVisibility(visible = showAddFriendBar) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Text("Find Chat by Unique ID", style = MaterialTheme.typography.titleSmall)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = actionState.searchQuery,
                                onValueChange = onSearchQueryChange,
                                placeholder = { Text("ID-XXXXXX") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("friend_id_search_input")
                            )
                            Button(
                                onClick = onSearchById,
                                enabled = !actionState.isSearching && actionState.searchQuery.isNotBlank(),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .height(54.dp)
                                    .testTag("friend_id_search_button")
                            ) {
                                if (actionState.isSearching) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Filled.Search, contentDescription = "Search")
                                }
                            }
                        }

                        if (actionState.searchNotFound) {
                            Text(
                                text = "No account found with that exact ID.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        actionState.searchResult?.let { found ->
                            val isSelf = found.uid == currentUserId
                            val isAlreadyFriend = friends.any { it.friendUid == found.uid }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    UserAvatar(
                                        name = found.displayName,
                                        avatarBase64 = found.avatarBase64,
                                        size = 40.dp
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(found.displayName, style = MaterialTheme.typography.titleSmall)
                                        Text(found.handle, style = MaterialTheme.typography.labelSmall)
                                    }
                                    when {
                                        isSelf -> {
                                            Text(
                                                text = "You",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp)
                                            )
                                        }
                                        isAlreadyFriend -> {
                                            OutlinedButton(
                                                onClick = {},
                                                enabled = false,
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.testTag("already_friend_badge")
                                            ) {
                                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("In Chats")
                                            }
                                        }
                                        else -> {
                                            Button(
                                                onClick = { onSendRequest(found) },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.testTag("send_friend_request_button")
                                            ) {
                                                Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Add")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (friends.isEmpty()) {
            item(key = "friends_empty") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "No chats yet. Search a user's ID-XXXXXX above or share your Profile ID from the Settings tab to start encrypted messaging, statuses, and calls.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            val isSelectionMode = selectedFriendUids.isNotEmpty()
            items(friends, key = { it.friendUid }) { friend ->
                val hasStatus = friend.friendUid in activeStatusAuthorUids
                val hasUnseenStatus = friend.friendUid in unseenStatusAuthorUids
                val latestStatus = statuses.firstOrNull { it.authorUid == friend.friendUid }
                val presence = presences[friend.friendUid]
                val chatId = ChatCryptoManager.computeChatId(currentUserId, friend.friendUid)
                val summary = chatSummaries[chatId]
                val isUnread = friend.friendUid in unreadFriendUids
                val isSelected = friend.friendUid in selectedFriendUids
                WhatsAppChatListRow(
                    friend = friend,
                    presence = presence,
                    summary = summary,
                    isUnread = isUnread,
                    isSelected = isSelected,
                    isSelectionMode = isSelectionMode,
                    hasActiveStatus = hasStatus,
                    hasUnseenStatus = hasUnseenStatus,
                    statusPreview = latestStatus?.let { statusSummaryPreview(it) },
                    onClickRow = {
                        if (isSelectionMode) {
                            onToggleSelectFriend(friend.friendUid)
                        } else {
                            onOpenChat(friend)
                        }
                    },
                    onLongClickRow = { onToggleSelectFriend(friend.friendUid) },
                    onClickAvatar = {
                        if (isSelectionMode) {
                            onToggleSelectFriend(friend.friendUid)
                        } else if (hasStatus) {
                            onViewFriendStatus(friend.friendUid)
                        } else {
                            onOpenChat(friend)
                        }
                    }
                )
            }
        }

        item(key = "chats_bottom_spacer") {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WhatsAppChatListRow(
    friend: FriendRecord,
    presence: UserPresence?,
    summary: ChatThreadSummary?,
    isUnread: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    hasActiveStatus: Boolean,
    hasUnseenStatus: Boolean,
    statusPreview: String?,
    onClickRow: () -> Unit,
    onLongClickRow: () -> Unit,
    onClickAvatar: () -> Unit
) {
    val isOnline = presence?.isCurrentlyOnline() == true
    val displayName = friend.resolvedDisplayName(presence)

    val subtitleText = when {
        isUnread -> when (ChatMessageType.fromRaw(summary?.lastMessageType)) {
            ChatMessageType.IMAGE -> "New encrypted photo"
            ChatMessageType.VIDEO -> "New encrypted video"
            ChatMessageType.AUDIO -> "New encrypted audio"
            ChatMessageType.DOCUMENT -> "New encrypted document"
            ChatMessageType.TEXT -> "New encrypted message"
        }
        statusPreview != null -> "Status: $statusPreview"
        isOnline -> "Online • Tap to chat"
        summary != null && summary.lastMessageAtMillis > 0L ->
            "Last active ${formatRelativeTime(summary.lastMessageAtMillis)}"
        else -> "${friend.friendHandle} • Tap to chat"
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                else Color.Transparent
            )
            .combinedClickable(
                onClick = onClickRow,
                onLongClick = onLongClickRow
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("open_chat_${friend.friendHandle}")
    ) {
        Box(modifier = Modifier.size(52.dp)) {
            UserAvatar(
                name = displayName,
                avatarBase64 = presence?.avatarBase64,
                size = 52.dp,
                isOnline = isOnline && !isSelected,
                hasActiveStatusRing = hasActiveStatus && !isSelected,
                statusRingColor = if (hasUnseenStatus) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                modifier = Modifier
                    .clip(CircleShape)
                    .combinedClickable(
                        onClick = onClickAvatar,
                        onLongClick = onLongClickRow
                    )
            )
            if (isSelected) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(22.dp)
                        .align(Alignment.BottomEnd)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (isUnread) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isOnline && !isSelectionMode) {
                    Text(
                        text = "Online",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF16A34A),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (isUnread) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isUnread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (isUnread && !isSelectionMode) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CallsTabContent(
    currentUserId: String,
    friends: List<FriendRecord>,
    friendsByUid: Map<String, FriendRecord>,
    presences: Map<String, UserPresence>,
    calls: List<CallSession>,
    callRecordings: List<CallRecordingItem>,
    selectedCallIds: Set<String>,
    selectedRecordingPaths: Set<String>,
    onToggleSelectCall: (String) -> Unit,
    onToggleSelectRecording: (String) -> Unit,
    onStartAudioCall: (FriendRecord) -> Unit,
    onStartVideoCall: (FriendRecord) -> Unit,
    onExportCallRecording: (CallRecordingItem, Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    var playingPath by remember { mutableStateOf<String?>(null) }
    var activePlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var pendingExportItem by remember { mutableStateOf<CallRecordingItem?>(null) }

    val isInSelectionMode = selectedCallIds.isNotEmpty() || selectedRecordingPaths.isNotEmpty()
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val connectedGreen = if (isDark) CallConnectedGreenDark else CallConnectedGreenLight
    val missedRed = if (isDark) CallMissedRedDark else CallMissedRedLight

    val exportRecordingLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/wav")
    ) { destUri ->
        val item = pendingExportItem
        pendingExportItem = null
        if (item != null && destUri != null) {
            onExportCallRecording(item, destUri)
        }
    }

    // Stop playback automatically if the playing recording is deleted
    LaunchedEffect(callRecordings, playingPath) {
        val currentPath = playingPath ?: return@LaunchedEffect
        if (callRecordings.none { it.file.absolutePath == currentPath }) {
            runCatching { activePlayer?.stop() }
            runCatching { activePlayer?.release() }
            activePlayer = null
            playingPath = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { activePlayer?.stop() }
            runCatching { activePlayer?.release() }
            activePlayer = null
        }
    }

    val togglePlayRecording: (CallRecordingItem) -> Unit = { item ->
        val path = item.file.absolutePath
        if (playingPath == path) {
            runCatching { activePlayer?.stop() }
            runCatching { activePlayer?.release() }
            activePlayer = null
            playingPath = null
        } else {
            runCatching { activePlayer?.stop() }
            runCatching { activePlayer?.release() }
            activePlayer = null
            runCatching {
                val mp = MediaPlayer().apply {
                    setDataSource(path)
                    prepare()
                    setOnCompletionListener {
                        playingPath = null
                        runCatching { release() }
                        activePlayer = null
                    }
                    start()
                }
                activePlayer = mp
                playingPath = path
            }.onFailure {
                playingPath = null
            }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxSize()
    ) {
        if (friends.isNotEmpty() && !isInSelectionMode) {
            item(key = "quick_call_header") {
                Text(
                    text = "Start a Call",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            item(key = "quick_call_strip") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(friends, key = { "qc_${it.friendUid}" }) { friend ->
                        val peerPres = presences[friend.friendUid]
                        val displayName = friend.resolvedDisplayName(peerPres)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                            ) {
                                UserAvatar(
                                    name = displayName,
                                    avatarBase64 = peerPres?.avatarBase64,
                                    size = 30.dp,
                                    isOnline = peerPres?.isCurrentlyOnline() == true
                                )
                                Text(
                                    text = displayName,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1
                                )
                                IconButton(
                                    onClick = { onStartAudioCall(friend) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Call,
                                        contentDescription = "Audio call $displayName",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onStartVideoCall(friend) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Videocam,
                                        contentDescription = "Video call $displayName",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "recent_calls_header") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "Recent Calls (${calls.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (calls.isNotEmpty() && !isInSelectionMode) {
                    Text(
                        text = "Hold to select",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (calls.isEmpty()) {
            item(key = "calls_empty") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Text(
                        text = "No call history yet. Open a chat or use the quick strip above to start a live WebRTC audio or video call.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(calls, key = { it.id }) { session ->
                val isSelected = session.id in selectedCallIds
                val isOutgoing = session.callerUid == currentUserId
                val isIncoming = !isOutgoing
                val peerUid = if (isOutgoing) session.calleeUid else session.callerUid
                val peerRecord = friendsByUid[peerUid]
                val peerPres = presences[peerUid]
                val peerName = peerRecord?.resolvedDisplayName(peerPres)
                    ?: peerPres?.displayName?.takeIf { it.isNotBlank() }
                    ?: if (isOutgoing) session.calleeName else session.callerName

                val wasAnswered = session.wasAnswered
                val isIncomingUnreceived = isIncoming && (
                    session.statusEnum == CallStatus.DECLINED ||
                        (session.statusEnum == CallStatus.ENDED && !wasAnswered)
                    )
                val isReceivedOrTalked = wasAnswered || session.statusEnum == CallStatus.ACTIVE
                val isOutgoingDeclined = isOutgoing && session.statusEnum == CallStatus.DECLINED
                val isOutgoingNoAnswer = isOutgoing && session.statusEnum == CallStatus.ENDED && !wasAnswered

                val directionIcon = when {
                    isIncomingUnreceived -> Icons.AutoMirrored.Filled.CallMissed
                    isOutgoing -> Icons.AutoMirrored.Filled.CallMade
                    else -> Icons.AutoMirrored.Filled.CallReceived
                }
                val statusAccentColor = when {
                    isIncomingUnreceived -> missedRed
                    isReceivedOrTalked -> connectedGreen
                    isOutgoingDeclined -> missedRed
                    session.statusEnum == CallStatus.RINGING -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val peerNameColor = if (isIncomingUnreceived) {
                    missedRed
                } else {
                    MaterialTheme.colorScheme.onSurface
                }

                val callKindText = if (session.callTypeEnum == CallType.VIDEO) "Video" else "Voice"
                val statusLabel = when {
                    isIncomingUnreceived && session.statusEnum == CallStatus.DECLINED -> "Incoming $callKindText • Declined"
                    isIncomingUnreceived -> "Incoming $callKindText • Missed"
                    isIncoming && session.statusEnum == CallStatus.ACTIVE -> "Incoming $callKindText • Talking"
                    isIncoming && wasAnswered -> "Incoming $callKindText • Received"
                    isOutgoing && session.statusEnum == CallStatus.ACTIVE -> "Outgoing $callKindText • Talking"
                    isOutgoing && wasAnswered -> "Outgoing $callKindText • Received"
                    isOutgoingDeclined -> "Outgoing $callKindText • Declined"
                    isOutgoingNoAnswer -> "Outgoing $callKindText • No answer"
                    session.statusEnum == CallStatus.RINGING && isOutgoing -> "Outgoing $callKindText • Ringing"
                    else -> "Incoming $callKindText • Ringing"
                }

                val callTimeText = buildString {
                    append(if (isOutgoing) "Went " else "Came ")
                    append(formatCallDateTime(session.createdAtMillis))
                }

                val talkBadgeText: String? = when {
                    wasAnswered && session.statusEnum == CallStatus.ENDED ->
                        "Talked ${formatCallTalkDuration(session.resolvedTalkDurationSec)}"
                    session.statusEnum == CallStatus.ACTIVE -> "Talking now"
                    isIncomingUnreceived -> if (session.statusEnum == CallStatus.DECLINED) "Declined" else "Missed"
                    isOutgoingDeclined -> "Declined"
                    isOutgoingNoAnswer -> "Unanswered"
                    else -> null
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            onClick = {
                                if (isInSelectionMode) {
                                    onToggleSelectCall(session.id)
                                }
                            },
                            onLongClick = { onToggleSelectCall(session.id) }
                        )
                        .testTag("call_history_card_${session.id}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                    ) {
                        Box(contentAlignment = Alignment.BottomEnd) {
                            UserAvatar(
                                name = peerName,
                                avatarBase64 = peerPres?.avatarBase64,
                                size = 44.dp,
                                isOnline = !isSelected && peerPres?.isCurrentlyOnline() == true
                            )
                            if (isSelected) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = peerName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = peerNameColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (talkBadgeText != null) {
                                    Surface(
                                        color = statusAccentColor.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = talkBadgeText,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = statusAccentColor,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = directionIcon,
                                    contentDescription = null,
                                    tint = statusAccentColor,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (isIncomingUnreceived || isReceivedOrTalked) {
                                        FontWeight.Medium
                                    } else {
                                        FontWeight.Normal
                                    },
                                    color = statusAccentColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AccessTime,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = callTimeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (!isInSelectionMode && peerRecord != null) {
                            IconButton(
                                onClick = {
                                    if (session.callTypeEnum == CallType.VIDEO) {
                                        onStartVideoCall(peerRecord)
                                    } else {
                                        onStartAudioCall(peerRecord)
                                    }
                                },
                                modifier = Modifier.testTag("redial_call_${session.id}")
                            ) {
                                Icon(
                                    imageVector = if (session.callTypeEnum == CallType.VIDEO) {
                                        Icons.Filled.Videocam
                                    } else {
                                        Icons.Filled.Call
                                    },
                                    contentDescription = "Redial $peerName",
                                    tint = if (isIncomingUnreceived) missedRed else connectedGreen
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "call_recordings_header") {
            Text(
                text = "Call Audio Recordings (${callRecordings.size})",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp)
            )
        }

        if (callRecordings.isEmpty()) {
            item(key = "call_recordings_empty") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Text(
                        text = "No saved call recordings yet. Tap Record during any live audio or video call to save an audio recording here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(callRecordings, key = { "rec_${it.file.absolutePath}" }) { rec ->
                val isPlaying = playingPath == rec.file.absolutePath
                val isRecSelected = rec.file.absolutePath in selectedRecordingPaths
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isRecSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    border = BorderStroke(
                        width = if (isRecSelected) 1.5.dp else 1.dp,
                        color = if (isRecSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            onClick = {
                                if (isInSelectionMode) {
                                    onToggleSelectRecording(rec.file.absolutePath)
                                } else {
                                    togglePlayRecording(rec)
                                }
                            },
                            onLongClick = { onToggleSelectRecording(rec.file.absolutePath) }
                        )
                        .testTag("recording_card_${rec.file.name}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Box(contentAlignment = Alignment.BottomEnd) {
                            IconButton(
                                onClick = {
                                    if (isInSelectionMode) {
                                        onToggleSelectRecording(rec.file.absolutePath)
                                    } else {
                                        togglePlayRecording(rec)
                                    }
                                },
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .testTag("play_recording_${rec.file.name}")
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (isPlaying) "Stop playback" else "Play recording",
                                    tint = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                            if (isRecSelected) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rec.displayTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = buildString {
                                        append(if (isPlaying) "Playing…" else MediaAttachmentHelper.formatSeconds(rec.durationSec))
                                        append(" • ")
                                        append(MediaAttachmentHelper.formatByteSize(rec.sizeBytes))
                                        append(" • ")
                                        append(formatCallDateTime(rec.createdAtMillis))
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (!isInSelectionMode) {
                            IconButton(
                                onClick = {
                                    pendingExportItem = rec
                                    exportRecordingLauncher.launch(rec.file.name)
                                },
                                modifier = Modifier.testTag("export_recording_${rec.file.name}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = "Save recording to device",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "calls_bottom_spacer") {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

private fun formatCallDateTime(millis: Long): String {
    if (millis <= 0L) return ""
    val nowCal = Calendar.getInstance()
    val targetCal = Calendar.getInstance().apply { timeInMillis = millis }
    val sameYear = nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR)
    val pattern = if (sameYear) "MMM d, h:mm a" else "MMM d, yyyy, h:mm a"
    val formatted = SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))
    return formatted.replace("am", "AM").replace("pm", "PM")
}

private fun formatCallTalkDuration(totalSeconds: Int): String {
    if (totalSeconds <= 0) return "< 1s"
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return when {
        hours > 0 -> "${hours}h ${minutes}m ${seconds}s"
        minutes > 0 && seconds > 0 -> "${minutes}m ${seconds}s"
        minutes > 0 -> "${minutes}m"
        else -> "${seconds}s"
    }
}

package com.example.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.friends.CallSession
import com.example.friends.CallStatus
import com.example.friends.CallType
import com.example.friends.ChatCryptoManager
import com.example.friends.ChatMessageType
import com.example.friends.ChatReactionPreview
import com.example.friends.ChatThreadSummary
import com.example.friends.DecryptedChatMessage
import com.example.drive.LocalUserDataStore
import com.example.friends.FriendRecord
import com.example.friends.FriendStatus
import com.example.friends.PreparedMediaPayload
import com.example.friends.StatusBgColor
import com.example.friends.StatusInteraction
import com.example.friends.StatusMediaType
import com.example.friends.UserDirectoryEntry
import com.example.friends.UserPresence
import com.example.notifications.NotificationSettingsStore
import com.example.settings.LocalAppSettings
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import com.example.ui.theme.CallConnectedGreenDark
import com.example.ui.theme.CallConnectedGreenLight
import com.example.ui.theme.CallMissedRedDark
import com.example.ui.theme.CallMissedRedLight
import com.example.ui.theme.LocalAppThemeAccent
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class WhatsAppMainTab(val label: String) {
    CHATS("Chats"),
    STATUS("Status"),
    CALLS("Calls")
}

private enum class ChatListFilter(val label: String) {
    ALL("All"),
    UNREAD("Unread"),
    ONLINE("Online")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsScreen(
    activeSection: WhatsAppMainTab = WhatsAppMainTab.CHATS,
    isActivePage: Boolean = true,
    currentUserId: String,
    myDisplayName: String,
    actionState: FriendsActionState,
    chatState: EncryptedChatUiState,
    friends: List<FriendRecord>,
    presences: Map<String, UserPresence>,
    chatSummaries: Map<String, ChatThreadSummary>,
    lastMessagePreviews: Map<String, String> = emptyMap(),
    lastReactionPreviews: Map<String, ChatReactionPreview> = emptyMap(),
    unreadFriendUids: Set<String>,
    unreadSendersCount: Int,
    statuses: List<FriendStatus>,
    seenStatusIds: Set<String>,
    myStatusInteractions: Map<String, List<StatusInteraction>>,
    likedFriendStatusIds: Set<String>,
    calls: List<CallSession>,
    notificationCount: Int,
    onOpenNotifications: () -> Unit,
    onUpdateMyAvatar: (Uri?) -> Unit = {},
    onUpdateMyDisplayName: (String) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onSearchQueryChange: (String) -> Unit,
    onSearchById: () -> Unit,
    onSendRequest: (UserDirectoryEntry) -> Unit,
    onRemoveFriends: (List<FriendRecord>) -> Unit,
    onBlockFriends: (List<FriendRecord>) -> Unit,
    onRenameFriend: (String, String) -> Unit,
    onClearFriendNickname: (String) -> Unit,
    onOpenEncryptedChat: (FriendRecord) -> Unit,
    onCloseEncryptedChat: () -> Unit,
    onSendEncryptedMessage: (String, DecryptedChatMessage?) -> Unit,
    onReactToChatMessage: (String, String) -> Unit = { _, _ -> },
    onForwardChatMessages: (List<DecryptedChatMessage>, List<FriendRecord>) -> Unit = { _, _ -> },
    onSendMediaAttachment: (ChatMessageType, Uri, String) -> Unit,
    onCancelMediaUpload: (String) -> Unit = {},
    onSendVoiceNote: (PreparedMediaPayload) -> Unit,
    onDecryptAttachmentFile: suspend (DecryptedChatMessage, (Int) -> Unit) -> Result<File>,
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
    onEditTextStatus: (oldStatusId: String, newText: String, newBgColor: StatusBgColor, newEmoji: String) -> Unit = { _, _, _, _ -> },
    onDeleteStatus: (String) -> Unit,
    onMarkStatusViewed: (FriendStatus) -> Unit,
    onToggleStatusLike: (FriendStatus) -> Unit,
    onStartAudioCall: (FriendRecord) -> Unit,
    onStartVideoCall: (FriendRecord) -> Unit,
    onDeleteCallRecords: (List<String>) -> Unit,
    onFeedback: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    // Full-screen Encrypted Chat view (Audio/Video Call icons live inside here)
    if (isActivePage && chatState.friend != null) {
        val activeFriend = chatState.friend
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            EncryptedChatScreen(
                chatState = chatState,
                friendPresence = presences[activeFriend.friendUid],
                allFriends = friends,
                presences = presences,
                currentUserId = currentUserId,
                onBack = onCloseEncryptedChat,
                onRenameFriend = { newName -> onRenameFriend(activeFriend.friendUid, newName) },
                onClearFriendNickname = { onClearFriendNickname(activeFriend.friendUid) },
                onSendMessage = onSendEncryptedMessage,
                onReactToMessage = onReactToChatMessage,
                onForwardMessages = onForwardChatMessages,
                onSendMediaAttachment = onSendMediaAttachment,
                onCancelMediaUpload = onCancelMediaUpload,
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

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var mutedChatUids by remember {
        mutableStateOf(NotificationSettingsStore.load(context).mutedChatUids)
    }
    LaunchedEffect(chatState.friend) {
        if (chatState.friend == null) {
            mutedChatUids = NotificationSettingsStore.load(context).mutedChatUids
        }
    }

    var chatFilterQuery by remember { mutableStateOf("") }
    var chatListFilter by remember { mutableStateOf(ChatListFilter.ALL) }
    var showProfileAvatarSheet by remember { mutableStateOf(false) }
    var showEditMyNameDialog by remember { mutableStateOf(false) }
    var showFullMyAvatar by remember { mutableStateOf(false) }
    var viewingFriendAvatar by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var selectedFriendUids by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDeleteContactsDialog by remember { mutableStateOf(false) }
    var showBlockContactsDialog by remember { mutableStateOf(false) }
    var selectedCallIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDeleteCallsDialog by remember { mutableStateOf(false) }
    var showCreateStatusDialog by remember { mutableStateOf(false) }
    var viewingStatuses by remember { mutableStateOf<Pair<List<FriendStatus>, Int>?>(null) }

    val quickAvatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onUpdateMyAvatar(uri)
        }
    }

    // Auto-lookup exact 8-digit Profile IDs (and legacy ID- formats) right from the unified Chats search bar
    LaunchedEffect(chatFilterQuery) {
        val normalized = chatFilterQuery.trim().uppercase()
        if (normalized.matches(Regex("^([0-9]{8}|ID-[0-9]{8}|ID-[A-Z0-9]{6})$"))) {
            onSearchById()
        }
    }

    // Clear contextual selection when switching WhatsApp bottom tabs
    LaunchedEffect(activeSection) {
        if (activeSection != WhatsAppMainTab.CHATS) {
            selectedFriendUids = emptySet()
        }
        if (activeSection != WhatsAppMainTab.CALLS) {
            selectedCallIds = emptySet()
        }
    }

    val activeStatusAuthorUids = remember(statuses) {
        statuses.map { it.authorUid }.toSet()
    }
    val unseenStatusAuthorUids = remember(statuses, currentUserId, seenStatusIds) {
        statuses.filter { it.authorUid != currentUserId && it.id !in seenStatusIds }
            .map { it.authorUid }
            .toSet()
    }
    val friendsByUid = remember(friends) { friends.associateBy { it.friendUid } }

    val resolvedMyAvatar = actionState.profile?.avatarBase64?.takeIf { it.isNotBlank() }
        ?: remember(currentUserId, actionState.profile) {
            LocalUserDataStore.loadAvatar(context, currentUserId)
        }
    // Sort chats cleanly by unread, latest message/reaction activity, and display name
    val sortedFriends = remember(friends, presences, unreadFriendUids, chatSummaries, lastReactionPreviews, currentUserId) {
        friends.sortedWith(
            compareByDescending<FriendRecord> { it.friendUid in unreadFriendUids }
                .thenByDescending { friend ->
                    val chatId = ChatCryptoManager.computeChatId(currentUserId, friend.friendUid)
                    maxOf(
                        chatSummaries[chatId]?.lastMessageAtMillis ?: 0L,
                        lastReactionPreviews[chatId]?.timestampMillis ?: 0L
                    )
                }
                .thenBy { it.resolvedDisplayName(presences[it.friendUid]).lowercase() }
        )
    }

    val filteredFriends = remember(sortedFriends, presences, unreadFriendUids, chatFilterQuery, chatListFilter) {
        val q = chatFilterQuery.trim().lowercase()
        sortedFriends.filter { friend ->
            val matchesFilter = when (chatListFilter) {
                ChatListFilter.ALL -> true
                ChatListFilter.UNREAD -> friend.friendUid in unreadFriendUids
                ChatListFilter.ONLINE -> presences[friend.friendUid]?.isCurrentlyOnline() == true
            }
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) true else {
                val resolvedName = friend.resolvedDisplayName(presences[friend.friendUid]).lowercase()
                resolvedName.contains(q) || friend.friendHandle.lowercase().contains(q)
            }
        }
    }

    val selectedFriends = remember(sortedFriends, selectedFriendUids) {
        sortedFriends.filter { it.friendUid in selectedFriendUids }
    }
    val isSelectionMode = activeSection == WhatsAppMainTab.CHATS && selectedFriends.isNotEmpty()

    val selectedCalls = remember(calls, selectedCallIds) {
        calls.filter { it.id in selectedCallIds }
    }
    val isCallSelectionMode = activeSection == WhatsAppMainTab.CALLS && selectedCalls.isNotEmpty()

    BackHandler(enabled = isActivePage && (showProfileAvatarSheet || isSelectionMode || isCallSelectionMode)) {
        when {
            showProfileAvatarSheet -> showProfileAvatarSheet = false
            isSelectionMode -> selectedFriendUids = emptySet()
            isCallSelectionMode -> selectedCallIds = emptySet()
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
                val allSelectedMuted = selectedFriends.isNotEmpty() &&
                    selectedFriends.all { it.friendUid in mutedChatUids }
                WhatsAppSelectionTopBar(
                    selectedCount = selectedFriends.size,
                    onClearSelection = { selectedFriendUids = emptySet() },
                    onDeleteClick = { showDeleteContactsDialog = true },
                    isNotificationsMuted = allSelectedMuted,
                    onToggleNotificationsClick = {
                        val targetUids = selectedFriends.map { it.friendUid }.toSet()
                        val currentPrefs = NotificationSettingsStore.load(context)
                        val updatedMuted = if (allSelectedMuted) {
                            currentPrefs.mutedChatUids - targetUids
                        } else {
                            currentPrefs.mutedChatUids + targetUids
                        }
                        NotificationSettingsStore.save(
                            context,
                            currentPrefs.copy(mutedChatUids = updatedMuted)
                        )
                        mutedChatUids = updatedMuted
                        selectedFriendUids = emptySet()
                        val msg = if (allSelectedMuted) {
                            if (targetUids.size == 1) "Chat notifications turned on"
                            else "Notifications turned on for ${targetUids.size} chats"
                        } else {
                            if (targetUids.size == 1) "Chat notifications muted"
                            else "Notifications muted for ${targetUids.size} chats"
                        }
                        onFeedback(msg)
                    },
                    onBlockClick = { showBlockContactsDialog = true },
                    deleteTag = "chats_selection_delete_button",
                    muteTag = "chats_selection_mute_button",
                    blockTag = "chats_selection_block_button"
                )
            } else if (isCallSelectionMode) {
                CallsSelectionTopBar(
                    selectedCount = selectedCalls.size,
                    allSelected = calls.isNotEmpty() && selectedCalls.size == calls.size,
                    onClearSelection = { selectedCallIds = emptySet() },
                    onToggleSelectAll = {
                        selectedCallIds = if (selectedCalls.size == calls.size) {
                            emptySet()
                        } else {
                            calls.map { it.id }.toSet()
                        }
                    },
                    onDeleteClick = { showDeleteCallsDialog = true }
                )
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 12.dp, top = 12.dp, bottom = 6.dp)
                    ) {
                        val headerTitle = when (activeSection) {
                            WhatsAppMainTab.CHATS -> "MediaChat"
                            WhatsAppMainTab.STATUS -> "Status"
                            WhatsAppMainTab.CALLS -> "Calls"
                        }
                        Text(
                            text = headerTitle,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (activeSection == WhatsAppMainTab.CHATS) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onBackground
                            },
                            maxLines = 1
                        )

                        Spacer(modifier = Modifier.weight(1f))

                        // Clean upper-right User Profile Avatar (no camera badge outside)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !actionState.isUpdatingProfile) {
                                    showProfileAvatarSheet = true
                                }
                                .testTag("chats_user_avatar_button")
                        ) {
                            UserAvatar(
                                name = myDisplayName,
                                avatarBase64 = actionState.profile?.avatarBase64,
                                size = 38.dp
                            )
                            if (actionState.isUpdatingProfile) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.45f))
                                ) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Unified Search Bar inside Chats: filters existing friends AND finds new users by ID-XXXXXX
            if (activeSection == WhatsAppMainTab.CHATS && !isSelectionMode) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .height(46.dp)
                        .testTag("whatsapp_chats_search_bar")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 14.dp, end = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (chatFilterQuery.isEmpty()) {
                                Text(
                                    text = "Search",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = chatFilterQuery,
                                onValueChange = { next ->
                                    chatFilterQuery = next
                                    onSearchQueryChange(next)
                                },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        if (!actionState.isSearching && chatFilterQuery.isNotBlank()) {
                                            onSearchById()
                                        }
                                    }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("whatsapp_chats_search_input")
                            )
                        }
                        if (actionState.isSearching) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp)
                                    .size(18.dp)
                            )
                        }
                    }
                }

                // Inline new-user search results & lookup shortcut directly under the main search bar
                val trimmedQuery = chatFilterQuery.trim()
                AnimatedVisibility(
                    visible = trimmedQuery.isNotEmpty() &&
                        (actionState.searchNotFound || actionState.searchResult != null || !actionState.isSearching)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        if (actionState.searchResult != null) {
                            val found = actionState.searchResult
                            val isSelf = found.uid == currentUserId
                            val isAlreadyFriend = friends.any { it.friendUid == found.uid }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    UserAvatar(
                                        name = found.displayName,
                                        avatarBase64 = found.avatarBase64,
                                        size = 42.dp,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable {
                                                viewingFriendAvatar = found.displayName to found.avatarBase64
                                            }
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = found.displayName,
                                            style = MaterialTheme.typography.titleSmall.copy(letterSpacing = 0.5.sp),
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = found.handle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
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
                                                onClick = {
                                                    onSendRequest(found)
                                                    chatFilterQuery = ""
                                                },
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
                        } else if (actionState.searchNotFound) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "No account found with that exact ID.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }
                        } else if (trimmedQuery.length >= 3 && !actionState.isSearching) {
                            Surface(
                                onClick = onSearchById,
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("chats_find_new_user_card")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PersonAdd,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Find new user by ID: ${trimmedQuery.uppercase()}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(ChatListFilter.entries, key = { it.name }) { filter ->
                        val chipLabel = when (filter) {
                            ChatListFilter.UNREAD -> if (unreadSendersCount > 0) "Unread ($unreadSendersCount)" else "Unread"
                            else -> filter.label
                        }
                        FilterChip(
                            selected = chatListFilter == filter,
                            onClick = { chatListFilter = filter },
                            label = { Text(chipLabel) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.testTag("chats_filter_${filter.name.lowercase()}")
                        )
                    }
                }
            }

            when (activeSection) {
                WhatsAppMainTab.CHATS -> {
                    ChatsListTabContent(
                        currentUserId = currentUserId,
                        friends = filteredFriends,
                        activeFilter = chatListFilter,
                        searchQuery = chatFilterQuery,
                        presences = presences,
                        chatSummaries = chatSummaries,
                        lastMessagePreviews = lastMessagePreviews,
                        lastReactionPreviews = lastReactionPreviews,
                        unreadFriendUids = unreadFriendUids,
                        activeStatusAuthorUids = activeStatusAuthorUids,
                        unseenStatusAuthorUids = unseenStatusAuthorUids,
                        statuses = statuses,
                        notificationCount = notificationCount,
                        mutedChatUids = mutedChatUids,
                        selectedFriendUids = selectedFriendUids,
                        onToggleSelectFriend = { friendUid ->
                            selectedFriendUids = if (friendUid in selectedFriendUids) {
                                selectedFriendUids - friendUid
                            } else {
                                selectedFriendUids + friendUid
                            }
                        },
                        onOpenNotifications = onOpenNotifications,
                        onOpenChat = onOpenEncryptedChat,
                        onViewFriendAvatar = { friendName, avatarB64 ->
                            viewingFriendAvatar = friendName to avatarB64
                        },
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

                WhatsAppMainTab.STATUS -> {
                    StatusTabContent(
                        currentUserId = currentUserId,
                        myName = myDisplayName,
                        myAvatarBase64 = resolvedMyAvatar,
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

                WhatsAppMainTab.CALLS -> {
                    CallsTabContent(
                        currentUserId = currentUserId,
                        friends = friends,
                        friendsByUid = friendsByUid,
                        presences = presences,
                        calls = calls,
                        selectedCallIds = selectedCallIds,
                        onToggleSelectCall = { callId ->
                            selectedCallIds = if (callId in selectedCallIds) {
                                selectedCallIds - callId
                            } else {
                                selectedCallIds + callId
                            }
                        },
                        onStartAudioCall = onStartAudioCall,
                        onStartVideoCall = onStartVideoCall,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (activeSection == WhatsAppMainTab.CHATS && !isSelectionMode) {
            FloatingActionButton(
                onClick = onOpenNotifications,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(20.dp)
                    .testTag("fab_user_requests")
            ) {
                BadgedBox(
                    badge = {
                        if (notificationCount > 0) {
                            Badge(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ) {
                                Text("$notificationCount")
                            }
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Filled.GroupAdd,
                        contentDescription = "See user requests"
                    )
                }
            }
        } else if (activeSection == WhatsAppMainTab.STATUS) {
            FloatingActionButton(
                onClick = { showCreateStatusDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(20.dp)
                    .testTag("fab_new_status")
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Post new status")
            }
        }
    }

    if (showProfileAvatarSheet) {
        val myAvatar = actionState.profile?.avatarBase64
        val myHandle = actionState.profile?.handle?.takeIf { it.isNotBlank() }
        val reducedAnimations = LocalAppSettings.current.reducedAnimations
        val activeAccent = LocalAppThemeAccent.current
        val profileCardBrush = remember {
            Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep))
        }
        val scope = rememberCoroutineScope()
        var panelVisible by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            panelVisible = true
        }

        val closeWithAnimation: () -> Unit = {
            if (reducedAnimations) {
                showProfileAvatarSheet = false
            } else if (panelVisible) {
                panelVisible = false
                scope.launch {
                    delay(190)
                    showProfileAvatarSheet = false
                }
            }
        }

        val profileEnter = if (reducedAnimations) {
            fadeIn(tween(100))
        } else {
            slideInVertically(
                initialOffsetY = { fullHeight -> -fullHeight },
                animationSpec = tween(durationMillis = 340)
            ) + fadeIn(animationSpec = tween(durationMillis = 220))
        }
        val profileExit = if (reducedAnimations) {
            fadeOut(tween(80))
        } else {
            slideOutVertically(
                targetOffsetY = { fullHeight -> -fullHeight },
                animationSpec = tween(durationMillis = 260)
            ) + fadeOut(animationSpec = tween(durationMillis = 160))
        }

        Dialog(
            onDismissRequest = closeWithAnimation,
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize()
            ) {
                AnimatedVisibility(
                    visible = panelVisible,
                    enter = profileEnter,
                    exit = profileExit,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("chats_profile_fullscreen_screen")
                    ) {
                        Box(
                            contentAlignment = Alignment.TopCenter,
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .widthIn(max = 760.dp)
                            ) {
                                // Top Bar matching User Profile (green circular Back arrow + Profile title)
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    tonalElevation = 2.dp,
                                    shadowElevation = 1.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 8.dp)
                                    ) {
                                        IconButton(
                                            onClick = closeWithAnimation,
                                            modifier = Modifier.testTag("chats_profile_back_button")
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF16A34A).copy(alpha = 0.14f))
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                                    contentDescription = "Back",
                                                    tint = Color(0xFF16A34A),
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Profile",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }

                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(18.dp),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 20.dp, vertical = 24.dp)
                                ) {
                                    // 1. User Image FIRST (outside any card, matching User Profile)
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(126.dp)
                                            .clip(CircleShape)
                                            .clickable(enabled = !actionState.isUpdatingProfile) {
                                                showFullMyAvatar = true
                                            }
                                            .testTag("chats_upload_avatar_button")
                                    ) {
                                        UserAvatar(
                                            name = myDisplayName,
                                            avatarBase64 = resolvedMyAvatar,
                                            size = 126.dp
                                        )
                                        if (actionState.isUpdatingProfile) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(126.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.45f))
                                            ) {
                                                CircularProgressIndicator(
                                                    color = Color.White,
                                                    strokeWidth = 2.5.dp,
                                                    modifier = Modifier.size(26.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Name directly below photo with Rename icon
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { showEditMyNameDialog = true }
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                            .testTag("chats_profile_rename_button")
                                    ) {
                                        Text(
                                            text = myDisplayName,
                                            style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 0.85.sp),
                                            color = MaterialTheme.colorScheme.onBackground,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.Filled.Edit,
                                            contentDescription = "Rename display name",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    // 2. ONLY ONE Container carrying ALL profile info & actions
                                    Surface(
                                        shape = RoundedCornerShape(22.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("chats_profile_card_dialog")
                                    ) {
                                        Column(
                                            verticalArrangement = Arrangement.spacedBy(14.dp),
                                            modifier = Modifier.padding(18.dp)
                                        ) {
                                            // Unique ID row
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "Unique ID",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    Text(
                                                        text = when {
                                                            actionState.isLoadingProfile && myHandle.isNullOrBlank() -> "Loading ID…"
                                                            !myHandle.isNullOrBlank() -> myHandle
                                                            else -> "—"
                                                        },
                                                        style = MaterialTheme.typography.titleMedium.copy(
                                                            fontFamily = FontFamily.Monospace,
                                                            letterSpacing = 0.7.sp
                                                        ),
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                }
                                                if (!myHandle.isNullOrBlank()) {
                                                    IconButton(
                                                        onClick = {
                                                            clipboard.setText(AnnotatedString(myHandle))
                                                            onFeedback("Copied ID $myHandle")
                                                        },
                                                        modifier = Modifier.testTag("chats_profile_copy_id_button")
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Filled.ContentCopy,
                                                            contentDescription = "Copy Unique ID",
                                                            tint = MaterialTheme.colorScheme.primary
                                                        )
                                                    }
                                                }
                                            }

                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    text = "Profile Name",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = myDisplayName,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }

                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.EnhancedEncryption,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = "End-to-end encrypted account",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }

                                            if (!myHandle.isNullOrBlank()) {
                                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .clickable {
                                                            val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                                                type = "text/plain"
                                                                putExtra(
                                                                    android.content.Intent.EXTRA_TEXT,
                                                                    "Connect with me on MediaChat! My ID: $myHandle"
                                                                )
                                                            }
                                                            runCatching {
                                                                context.startActivity(android.content.Intent.createChooser(shareIntent, "Share MediaChat ID"))
                                                            }
                                                        }
                                                        .padding(vertical = 8.dp, horizontal = 4.dp)
                                                        .testTag("chats_profile_share_id_button")
                                                ) {
                                                    Box(
                                                        contentAlignment = Alignment.Center,
                                                        modifier = Modifier
                                                            .size(38.dp)
                                                            .clip(CircleShape)
                                                            .background(MaterialTheme.colorScheme.primaryContainer)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Filled.Share,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = "Share Account",
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                        Text(
                                                            text = "Share $myHandle with others",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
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
            }
        }
    }

    if (showEditMyNameDialog) {
        var nameDraft by remember(myDisplayName) { mutableStateOf(myDisplayName) }
        val activeAccent = LocalAppThemeAccent.current
        Dialog(
            onDismissRequest = { showEditMyNameDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Text(
                        text = "Rename Profile",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { if (it.length <= 60) nameDraft = it },
                        label = { Text("Display Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = Color.White.copy(alpha = 0.08f),
                            unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
                            focusedBorderColor = activeAccent.darkPrimary,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.24f),
                            focusedLabelColor = activeAccent.darkPrimary,
                            unfocusedLabelColor = Color.White.copy(alpha = 0.68f),
                            cursorColor = activeAccent.darkPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { showEditMyNameDialog = false },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) { Text("Cancel") }
                        Button(
                            onClick = {
                                val cleaned = nameDraft.trim()
                                if (cleaned.isNotEmpty()) {
                                    onUpdateMyDisplayName(cleaned)
                                    showEditMyNameDialog = false
                                }
                            },
                            enabled = nameDraft.trim().isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = activeAccent.darkPrimary,
                                contentColor = activeAccent.darkOnPrimary,
                                disabledContainerColor = Color.White.copy(alpha = 0.12f),
                                disabledContentColor = Color.White.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) { Text("Save", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }

    if (showFullMyAvatar) {
        FullScreenAvatarViewerDialog(
            name = myDisplayName,
            avatarBase64 = resolvedMyAvatar,
            onUpdateAvatar = {
                quickAvatarPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onRemoveAvatar = { onUpdateMyAvatar(null) },
            onDismiss = { showFullMyAvatar = false }
        )
    }

    viewingFriendAvatar?.let { (friendName, friendAvatarBase64) ->
        FullScreenAvatarViewerDialog(
            name = friendName,
            avatarBase64 = friendAvatarBase64,
            onDismiss = { viewingFriendAvatar = null }
        )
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
            resolvedMyAvatar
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
            onEditTextStatus = onEditTextStatus,
            onDelete = onDeleteStatus,
            onFeedback = onFeedback,
            onDismiss = { viewingStatuses = null }
        )
    }

    if (showDeleteContactsDialog && selectedFriends.isNotEmpty()) {
        val singleChat = selectedFriends.size == 1
        val label = if (singleChat) {
            selectedFriends.first().resolvedDisplayName(presences[selectedFriends.first().friendUid])
        } else {
            "${selectedFriends.size} chats selected"
        }
        Dialog(
            onDismissRequest = { showDeleteContactsDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                shadowElevation = 14.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 390.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 24.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f))
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    Text(
                        text = if (singleChat) "Delete Chat?" else "Delete ${selectedFriends.size} Chats?",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }

                    Text(
                        text = if (singleChat) {
                            "Remove this chat from your list? You can reconnect anytime using their Profile ID."
                        } else {
                            "Remove these ${selectedFriends.size} chats from your list? You can reconnect anytime using their Profile IDs."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { showDeleteContactsDialog = false },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Cancel", fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            onClick = {
                                val targets = selectedFriends
                                showDeleteContactsDialog = false
                                selectedFriendUids = emptySet()
                                onRemoveFriends(targets)
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("confirm_delete_chats_button")
                        ) {
                            Text("Delete", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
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

    if (showDeleteCallsDialog && selectedCalls.isNotEmpty()) {
        val titleText = if (selectedCalls.size == 1) "Delete Call Record?" else "Delete ${selectedCalls.size} Call Records?"
        val bodyText = if (selectedCalls.size == 1) {
            "Remove this call from your call history?"
        } else {
            "Remove ${selectedCalls.size} selected calls from your call history?"
        }
        Dialog(
            onDismissRequest = { showDeleteCallsDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                shadowElevation = 14.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 390.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 24.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f))
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )

                    Text(
                        text = bodyText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { showDeleteCallsDialog = false },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Cancel", fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            onClick = {
                                val callIdsToDelete = selectedCalls.map { it.id }
                                showDeleteCallsDialog = false
                                selectedCallIds = emptySet()
                                if (callIdsToDelete.isNotEmpty()) {
                                    onDeleteCallRecords(callIdsToDelete)
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("confirm_delete_calls_button")
                        ) {
                            Text("Delete", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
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
    isNotificationsMuted: Boolean = false,
    onToggleNotificationsClick: (() -> Unit)? = null,
    muteTag: String = "selection_mute_button",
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
            if (onToggleNotificationsClick != null) {
                IconButton(
                    onClick = onToggleNotificationsClick,
                    modifier = Modifier.testTag(muteTag)
                ) {
                    Icon(
                        imageVector = if (isNotificationsMuted) {
                            Icons.Filled.NotificationsActive
                        } else {
                            Icons.Filled.NotificationsOff
                        },
                        contentDescription = if (isNotificationsMuted) {
                            "Turn on chat notifications"
                        } else {
                            "Mute chat notifications"
                        },
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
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
    friends: List<FriendRecord>,
    activeFilter: ChatListFilter,
    searchQuery: String,
    presences: Map<String, UserPresence>,
    chatSummaries: Map<String, ChatThreadSummary>,
    lastMessagePreviews: Map<String, String>,
    lastReactionPreviews: Map<String, ChatReactionPreview>,
    unreadFriendUids: Set<String>,
    activeStatusAuthorUids: Set<String>,
    unseenStatusAuthorUids: Set<String>,
    statuses: List<FriendStatus>,
    notificationCount: Int,
    mutedChatUids: Set<String>,
    selectedFriendUids: Set<String>,
    onToggleSelectFriend: (String) -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenChat: (FriendRecord) -> Unit,
    onViewFriendAvatar: (String, String?) -> Unit,
    onViewFriendStatus: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current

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

        if (friends.isEmpty()) {
            item(key = "friends_empty") {
                val trimmedQuery = searchQuery.trim()
                val emptyText = when (activeFilter) {
                    ChatListFilter.UNREAD -> if (trimmedQuery.isNotEmpty()) {
                        "No unread chats matching \"$trimmedQuery\"."
                    } else {
                        "No unread chats right now."
                    }
                    ChatListFilter.ONLINE -> if (trimmedQuery.isNotEmpty()) {
                        "No online contacts matching \"$trimmedQuery\"."
                    } else {
                        "No contacts online right now."
                    }
                    ChatListFilter.ALL -> if (trimmedQuery.isNotEmpty()) {
                        "No chats matching \"$trimmedQuery\"."
                    } else {
                        "No chats yet."
                    }
                }
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 20.dp)
                )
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
                val isMuted = friend.friendUid in mutedChatUids

                WhatsAppChatListRow(
                    currentUserId = currentUserId,
                    friend = friend,
                    presence = presence,
                    summary = summary,
                    decryptedLastText = lastMessagePreviews[chatId],
                    reactionPreview = lastReactionPreviews[chatId],
                    isUnread = isUnread,
                    isMuted = isMuted,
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
                    onLongClickRow = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onToggleSelectFriend(friend.friendUid)
                    },
                    onClickAvatar = {
                        if (isSelectionMode) {
                            onToggleSelectFriend(friend.friendUid)
                        } else if (hasUnseenStatus) {
                            // Show unseen status first; after watched, tapping avatar opens profile pic
                            onViewFriendStatus(friend.friendUid)
                        } else {
                            onViewFriendAvatar(
                                friend.resolvedDisplayName(presence),
                                presence?.avatarBase64
                            )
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
    currentUserId: String,
    friend: FriendRecord,
    presence: UserPresence?,
    summary: ChatThreadSummary?,
    decryptedLastText: String?,
    reactionPreview: ChatReactionPreview?,
    isUnread: Boolean,
    isMuted: Boolean,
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
    val summaryLastAt = summary?.lastMessageAtMillis ?: 0L
    val hasLastMessage = summary != null && summaryLastAt > 0L
    val isLastMsgSentByMe = hasLastMessage && summary?.lastMessageSenderUid == currentUserId
    val showingReaction = reactionPreview != null &&
        reactionPreview.emoji.isNotBlank() &&
        reactionPreview.timestampMillis >= summaryLastAt
    val latestActivityAt = maxOf(
        summaryLastAt,
        if (showingReaction) reactionPreview?.timestampMillis ?: 0L else 0L
    )

    // Only show Active timestamp within the last 7 days; hide after 7 days or when Last Seen is off
    val showLastSeenSetting = com.example.settings.LocalAppSettings.current.showLastSeen
    val nowMs = System.currentTimeMillis()
    val sevenDaysMs = 7L * 24L * 60L * 60L * 1000L
    val lastActiveLabel = when {
        isOnline -> "Online"
        showLastSeenSetting &&
            presence?.showOnlineStatus == true &&
            presence.lastSeenMillis > 0L &&
            (nowMs - presence.lastSeenMillis) <= sevenDaysMs ->
            "Active ${formatRelativeTime(presence.lastSeenMillis)}"
        showLastSeenSetting && latestActivityAt > 0L && (nowMs - latestActivityAt) <= sevenDaysMs ->
            "Active ${formatRelativeTime(latestActivityAt)}"
        else -> ""
    }

    val lastMessagePreview = when {
        showingReaction && reactionPreview != null -> {
            if (reactionPreview.reactorUid == currentUserId) {
                "You reacted ${reactionPreview.emoji} to ${reactionPreview.targetPreview}"
            } else {
                "$displayName reacted ${reactionPreview.emoji} to ${reactionPreview.targetPreview}"
            }
        }
        hasLastMessage -> {
            val msgKind = ChatMessageType.fromRaw(summary!!.lastMessageType)
            when (msgKind) {
                ChatMessageType.IMAGE -> "Photo"
                ChatMessageType.VIDEO -> "Video"
                ChatMessageType.AUDIO -> "Audio message"
                ChatMessageType.DOCUMENT -> "Document"
                ChatMessageType.TEXT -> {
                    val plain = decryptedLastText?.takeIf { it.isNotBlank() }
                    plain ?: if (isUnread && !isLastMsgSentByMe) "New message" else "Message"
                }
            }
        }
        statusPreview != null -> "Status: $statusPreview"
        else -> "Tap to start chatting"
    }

    val messageTimeLabel = if (latestActivityAt > 0L) {
        formatChatClockTime(latestActivityAt)
    } else {
        ""
    }
    val sentTickStatus = if (!showingReaction && isLastMsgSentByMe && summary != null) {
        val lastAt = summary.lastMessageAtMillis
        val peerReadAt = summary.peerReadAtMillis(currentUserId)
        val peerDeliveredAt = summary.peerDeliveredAtMillis(currentUserId)
        when {
            peerReadAt >= lastAt && peerReadAt > 0L -> com.example.friends.MessageDeliveryStatus.READ
            peerDeliveredAt >= lastAt && peerDeliveredAt > 0L -> com.example.friends.MessageDeliveryStatus.DELIVERED
            else -> com.example.friends.MessageDeliveryStatus.SENT
        }
    } else {
        null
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
                    .clickable(onClick = onClickAvatar)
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

        Spacer(modifier = Modifier.width(16.dp))

        Column(modifier = Modifier.weight(1f)) {
            // Top row: Name on left (consistent crisp letter spacing, no shifting on tab switch), Last Active on right
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium.copy(
                        letterSpacing = 0.65.sp
                    ),
                    fontWeight = if (isUnread) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isMuted) {
                    Icon(
                        imageVector = Icons.Filled.NotificationsOff,
                        contentDescription = "Notifications muted",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                }
                if (lastActiveLabel.isNotEmpty() && !isSelectionMode) {
                    Text(
                        text = lastActiveLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isOnline) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isOnline) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Bottom row: Last message or reaction preview on left, Sent/Received time + unread dot on right
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = lastMessagePreview,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (isUnread) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isUnread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (messageTimeLabel.isNotEmpty() && !isSelectionMode) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (!showingReaction && isLastMsgSentByMe) {
                            val tickIcon = when (sentTickStatus) {
                                com.example.friends.MessageDeliveryStatus.READ,
                                com.example.friends.MessageDeliveryStatus.DELIVERED -> Icons.Filled.DoneAll
                                else -> Icons.Filled.Done
                            }
                            val tickTint = if (sentTickStatus == com.example.friends.MessageDeliveryStatus.READ) {
                                Color(0xFF38BDF8)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Icon(
                                imageVector = tickIcon,
                                contentDescription = when (sentTickStatus) {
                                    com.example.friends.MessageDeliveryStatus.READ -> "Read"
                                    com.example.friends.MessageDeliveryStatus.DELIVERED -> "Delivered"
                                    else -> "Sent"
                                },
                                tint = tickTint,
                                modifier = Modifier.size(15.dp)
                            )
                        } else if (!showingReaction) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.CallReceived,
                                contentDescription = "Received",
                                tint = if (isUnread) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Text(
                            text = messageTimeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isUnread && !isLastMsgSentByMe) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isUnread && !isLastMsgSentByMe) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1
                        )
                        if (isUnread) {
                            Box(
                                modifier = Modifier
                                    .padding(start = 4.dp)
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        }
                    }
                } else if (isUnread && !isSelectionMode) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
    }
}

private fun formatChatClockTime(millis: Long): String {
    if (millis <= 0L) return ""
    return formatRelativeTime(millis)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CallsTabContent(
    currentUserId: String,
    friends: List<FriendRecord>,
    friendsByUid: Map<String, FriendRecord>,
    presences: Map<String, UserPresence>,
    calls: List<CallSession>,
    selectedCallIds: Set<String>,
    onToggleSelectCall: (String) -> Unit,
    onStartAudioCall: (FriendRecord) -> Unit,
    onStartVideoCall: (FriendRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val isInSelectionMode = selectedCallIds.isNotEmpty()
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val connectedGreen = if (isDark) CallConnectedGreenDark else CallConnectedGreenLight
    val missedRed = if (isDark) CallMissedRedDark else CallMissedRedLight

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
                Text(
                    text = "No call history yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 20.dp)
                )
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
                val peerHandle = peerRecord?.friendHandle
                    ?: if (isOutgoing) session.calleeHandle else session.callerHandle
                val redialTarget = peerRecord ?: FriendRecord(
                    friendUid = peerUid,
                    friendName = peerName,
                    friendHandle = peerHandle
                )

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

                val statusLabel = when {
                    isIncomingUnreceived -> "Missed"
                    isIncoming && (session.statusEnum == CallStatus.ACTIVE || wasAnswered) -> "Incoming"
                    isOutgoing && (session.statusEnum == CallStatus.ACTIVE || wasAnswered) -> "Outgoing"
                    isOutgoingDeclined || isOutgoingNoAnswer -> "No answer"
                    session.statusEnum == CallStatus.RINGING -> "Ringing"
                    else -> if (isOutgoing) "Outgoing" else "Incoming"
                }

                val callTimeText = formatCallDateTime(session.createdAtMillis)

                // Show call duration beside the caller's name ONLY if talked
                val talkBadgeText: String? = when {
                    wasAnswered && session.resolvedTalkDurationSec > 0 ->
                        formatCallTalkDuration(session.resolvedTalkDurationSec)
                    session.statusEnum == CallStatus.ACTIVE -> "Live"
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
                                    style = MaterialTheme.typography.titleSmall.copy(letterSpacing = 0.55.sp),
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
                        if (!isInSelectionMode) {
                            IconButton(
                                onClick = {
                                    if (session.callTypeEnum == CallType.VIDEO) {
                                        onStartVideoCall(redialTarget)
                                    } else {
                                        onStartAudioCall(redialTarget)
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

        item(key = "calls_bottom_spacer") {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

private fun formatCallDateTime(millis: Long): String {
    if (millis <= 0L) return ""
    return formatRelativeTime(millis)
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

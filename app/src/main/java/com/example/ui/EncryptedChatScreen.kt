package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.friends.ChatCryptoManager
import com.example.friends.ChatMessageType
import com.example.friends.DecryptedChatMessage
import com.example.friends.FriendRecord
import com.example.friends.MediaAttachmentHelper
import com.example.friends.MessageDeliveryStatus
import com.example.friends.PreparedMediaPayload
import com.example.friends.UserPresence
import com.example.friends.VoiceNoteRecorder
import com.example.media.LocalMediaItem
import com.example.media.MediaCategory
import com.example.media.MediaFileKind
import com.example.media.MediaFormatClassifier
import com.example.notifications.NotificationSettingsStore
import com.example.security.SecurityHardeningHelper
import com.example.settings.LocalAppSettings
import com.example.settings.MediaAutoDownloadPolicy
import com.example.settings.MediaResolutionPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val CHAT_MEDIA_CARD_WIDTH = 248.dp
private const val CHAT_MEDIA_CARD_RATIO = 4f / 3f

private tailrec fun Context.findChatActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findChatActivity()
    else -> null
}

@Composable
fun EncryptedChatScreen(
    chatState: EncryptedChatUiState,
    friendPresence: UserPresence?,
    allFriends: List<FriendRecord> = emptyList(),
    presences: Map<String, UserPresence> = emptyMap(),
    currentUserId: String = "",
    onBack: () -> Unit,
    onRenameFriend: (String) -> Unit,
    onClearFriendNickname: () -> Unit,
    onSendMessage: (String, DecryptedChatMessage?) -> Unit,
    onReactToMessage: (String, String) -> Unit = { _, _ -> },
    onForwardMessages: (List<DecryptedChatMessage>, List<FriendRecord>) -> Unit = { _, _ -> },
    onSendMediaAttachment: (ChatMessageType, Uri, String) -> Unit,
    onCancelMediaUpload: (String) -> Unit = {},
    onSendVoiceNote: (PreparedMediaPayload) -> Unit,
    onDecryptAttachmentFile: suspend (DecryptedChatMessage, (Int) -> Unit) -> Result<File>,
    onUpdatePassphrase: (String) -> Unit,
    onDeleteMessagesForMe: (List<String>) -> Unit,
    onDeleteMessagesForEveryone: (List<String>) -> Unit,
    onBlockFriend: () -> Unit,
    onStartAudioCall: () -> Unit,
    onStartVideoCall: () -> Unit,
    modifier: Modifier = Modifier
) {
    val friend = chatState.friend ?: return
    val displayedFriendName = friend.resolvedDisplayName(friendPresence)
    val theirProfileName = friend.theirProfileName(friendPresence)
    val hasCustomNickname = friend.hasCustomNickname()
    val context = LocalContext.current
    val activity = remember(context) { context.findChatActivity() }
    val scope = rememberCoroutineScope()

    // Block screenshots & screen capture while viewing encrypted friend chat
    DisposableEffect(activity) {
        SecurityHardeningHelper.setSecureScreen(activity, true)
        onDispose { SecurityHardeningHelper.setSecureScreen(activity, false) }
    }

    var selectedMessageIds by remember(chatState.chatId) { mutableStateOf<Set<String>>(emptySet()) }
    var replyingToMessage by remember(chatState.chatId) { mutableStateOf<DecryptedChatMessage?>(null) }
    var showForwardDialog by remember { mutableStateOf(false) }
    var showDeleteSelectedDialog by remember { mutableStateOf(false) }
    var showBlockFriendDialog by remember { mutableStateOf(false) }
    var isChatMuted by remember(friend.friendUid) {
        mutableStateOf(friend.friendUid in NotificationSettingsStore.load(context).mutedChatUids)
    }

    val selectedMessages = remember(chatState.messages, selectedMessageIds) {
        chatState.messages.filter { it.id in selectedMessageIds }
    }
    val isSelectionMode = selectedMessages.isNotEmpty()

    var draft by remember { mutableStateOf("") }
    var showPassphraseDialog by remember { mutableStateOf(false) }
    var showFriendProfile by remember { mutableStateOf(false) }
    var showFullscreenFriendAvatar by remember { mutableStateOf(false) }
    var showAttachDialog by remember { mutableStateOf(false) }
    var fullscreenImageFile by remember { mutableStateOf<Pair<String, File>?>(null) }
    var fullscreenVideoFile by remember { mutableStateOf<Pair<String, File>?>(null) }
    var fullscreenDocumentFile by remember { mutableStateOf<Triple<String, File, String?>?>(null) }
    var localFeedback by remember { mutableStateOf<String?>(null) }

    BackHandler {
        when {
            fullscreenDocumentFile != null -> fullscreenDocumentFile = null
            fullscreenVideoFile != null -> fullscreenVideoFile = null
            fullscreenImageFile != null -> fullscreenImageFile = null
            showForwardDialog -> showForwardDialog = false
            showAttachDialog -> showAttachDialog = false
            showFriendProfile -> showFriendProfile = false
            isSelectionMode -> selectedMessageIds = emptySet()
            else -> onBack()
        }
    }

    // Decrypted attachment cache + live circular download progress & cancellation per messageId
    val decryptedFiles = remember(chatState.chatId) { mutableStateMapOf<String, File>() }
    val downloadProgressByMsgId = remember(chatState.chatId) { mutableStateMapOf<String, Int>() }
    val downloadJobs = remember(chatState.chatId) { mutableMapOf<String, Job>() }
    val cancelledDownloadIds = remember(chatState.chatId) { mutableStateMapOf<String, Boolean>() }

    DisposableEffect(chatState.chatId) {
        onDispose {
            downloadJobs.values.forEach { runCatching { it.cancel() } }
            downloadJobs.clear()
        }
    }

    // Audio playback state
    var playingAudioMsgId by remember(chatState.chatId) { mutableStateOf<String?>(null) }
    var activeAudioPlayer by remember(chatState.chatId) { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(chatState.chatId) {
        onDispose {
            runCatching { activeAudioPlayer?.stop() }
            runCatching { activeAudioPlayer?.release() }
            activeAudioPlayer = null
        }
    }

    // Voice note recorder
    val voiceRecorder = remember(context) { VoiceNoteRecorder(context) }
    var isRecordingVoice by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }

    DisposableEffect(voiceRecorder) {
        onDispose { voiceRecorder.stopAndDiscard() }
    }

    LaunchedEffect(isRecordingVoice) {
        if (!isRecordingVoice) {
            recordingSeconds = 0
            return@LaunchedEffect
        }
        while (true) {
            delay(1000L)
            recordingSeconds += 1
        }
    }

    // Zero-permission Pickers (Photo Picker + SAF)
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val caption = draft.trim()
            draft = ""
            onSendMediaAttachment(ChatMessageType.IMAGE, uri, caption)
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val caption = draft.trim()
            draft = ""
            onSendMediaAttachment(ChatMessageType.VIDEO, uri, caption)
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val caption = draft.trim()
            draft = ""
            onSendMediaAttachment(ChatMessageType.AUDIO, uri, caption)
        }
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val caption = draft.trim()
            draft = ""
            onSendMediaAttachment(ChatMessageType.DOCUMENT, uri, caption)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceRecorder.startRecording()
                .onSuccess { isRecordingVoice = true }
                .onFailure { localFeedback = it.localizedMessage ?: "Couldn't start recording" }
        } else {
            localFeedback = "Allow Microphone permission to record voice notes."
        }
    }

    val cancelAttachmentDownload: (String) -> Unit = { msgId ->
        cancelledDownloadIds[msgId] = true
        downloadJobs.remove(msgId)?.cancel()
        downloadProgressByMsgId.remove(msgId)
    }

    val ensureDecryptedFile: (DecryptedChatMessage, ((File) -> Unit)?) -> Unit = { msg, onReady ->
        val localSaved = msg.localFilePath?.let(::File)?.takeIf { it.exists() }
        val cached = decryptedFiles[msg.id]?.takeIf { it.exists() } ?: localSaved
        if (cached != null) {
            decryptedFiles[msg.id] = cached
            onReady?.invoke(cached)
        } else if (downloadJobs[msg.id]?.isActive != true) {
            cancelledDownloadIds.remove(msg.id)
            downloadProgressByMsgId[msg.id] = 5
            val job = scope.launch {
                try {
                    val result = onDecryptAttachmentFile(msg) { pct ->
                        downloadProgressByMsgId[msg.id] = pct.coerceIn(0, 100)
                    }
                    result
                        .onSuccess { file ->
                            decryptedFiles[msg.id] = file
                            onReady?.invoke(file)
                        }
                        .onFailure { err ->
                            if (err !is CancellationException) {
                                localFeedback = err.localizedMessage ?: "Couldn't download attachment"
                            }
                        }
                } catch (_: CancellationException) {
                    // User cancelled download via circular X button
                } finally {
                    downloadJobs.remove(msg.id)
                    downloadProgressByMsgId.remove(msg.id)
                }
            }
            downloadJobs[msg.id] = job
        }
    }

    val toggleAudioPlayback: (DecryptedChatMessage) -> Unit = { msg ->
        if (playingAudioMsgId == msg.id) {
            runCatching { activeAudioPlayer?.stop() }
            runCatching { activeAudioPlayer?.release() }
            activeAudioPlayer = null
            playingAudioMsgId = null
        } else {
            ensureDecryptedFile(msg) { file ->
                runCatching { activeAudioPlayer?.stop() }
                runCatching { activeAudioPlayer?.release() }
                activeAudioPlayer = null
                runCatching {
                    val mp = MediaPlayer().apply {
                        setDataSource(file.absolutePath)
                        prepare()
                        setOnCompletionListener {
                            playingAudioMsgId = null
                            runCatching { release() }
                            activeAudioPlayer = null
                        }
                        start()
                    }
                    activeAudioPlayer = mp
                    playingAudioMsgId = msg.id
                }.onFailure {
                    localFeedback = "Couldn't play audio file"
                    playingAudioMsgId = null
                }
            }
        }
    }

    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val reversedMessages = remember(chatState.messages) { chatState.messages.asReversed() }
    val newestMessageId = chatState.messages.lastOrNull()?.id
    val newestIsMine = chatState.messages.lastOrNull()?.isMine == true

    LaunchedEffect(chatState.chatId) {
        listState.scrollToItem(0)
    }

    LaunchedEffect(newestMessageId, imeBottomPx) {
        if (reversedMessages.isNotEmpty() && (newestIsMine || listState.firstVisibleItemIndex <= 2)) {
            listState.scrollToItem(0)
        }
    }

    val showLastSeenSetting = com.example.settings.LocalAppSettings.current.showLastSeen
    val isFriendOnline = friendPresence?.isCurrentlyOnline() == true
    val statusLine = when {
        isFriendOnline -> "Online • Encrypted"
        showLastSeenSetting && friendPresence != null && friendPresence.showOnlineStatus && friendPresence.lastSeenMillis > 0L ->
            "Last seen ${formatRelativeTime(friendPresence.lastSeenMillis)}"
        chatState.hasCustomPassphrase -> "Passphrase E2E"
        chatState.peerPublicKeyB64 != null -> "End-to-end encrypted"
        else -> "Syncing key…"
    }

    val clipboard = LocalClipboardManager.current
    val headerNameSpacing by animateFloatAsState(
        targetValue = if (showFriendProfile) 0.95f else 0.65f,
        animationSpec = tween(durationMillis = 320),
        label = "chat_header_name_spacing"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 760.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        // Top Bar — switches to WhatsApp-style Reply, Forward, Copy, Delete & Emoji React bar when selecting
        if (isSelectionMode) {
            val singleSelected = selectedMessages.singleOrNull()?.takeIf { !it.deletedForEveryone }
            val forwardableCount = selectedMessages.count { !it.deletedForEveryone }
            val copyableText = selectedMessages
                .filter { !it.deletedForEveryone && it.messageType == ChatMessageType.TEXT && it.plaintext.isNotBlank() }
                .sortedBy { it.timestampMillis }
                .joinToString("\n") { it.plaintext }

            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                tonalElevation = 3.dp,
                shadowElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
                ) {
                    IconButton(
                        onClick = { selectedMessageIds = emptySet() },
                        modifier = Modifier.testTag("chat_selection_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Clear selection",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        text = "${selectedMessages.size}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp)
                    )
                    if (singleSelected != null) {
                        IconButton(
                            onClick = {
                                replyingToMessage = singleSelected
                                selectedMessageIds = emptySet()
                            },
                            modifier = Modifier.testTag("chat_selection_reply_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Reply,
                                contentDescription = "Reply to message",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    if (copyableText.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(copyableText))
                                selectedMessageIds = emptySet()
                                localFeedback = "Copied to clipboard"
                            },
                            modifier = Modifier.testTag("chat_selection_copy_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = "Copy message",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    if (forwardableCount > 0 && allFriends.isNotEmpty()) {
                        IconButton(
                            onClick = { showForwardDialog = true },
                            modifier = Modifier.testTag("chat_selection_forward_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Forward,
                                contentDescription = "Forward selected messages",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    IconButton(
                        onClick = { showDeleteSelectedDialog = true },
                        modifier = Modifier.testTag("chat_selection_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = "Delete selected",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Floating WhatsApp-style Emoji Reaction Pill Bar when holding/selecting a message
            if (singleSelected != null) {
                val quickEmojis = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")
                val myCurrentReaction = singleSelected.reactions[currentUserId]
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
                        .padding(vertical = 8.dp, horizontal = 16.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shadowElevation = 4.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier.testTag("chat_emoji_reaction_bar")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            quickEmojis.forEach { emoji ->
                                val isMineActive = myCurrentReaction == emoji
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isMineActive) MaterialTheme.colorScheme.primaryContainer
                                            else Color.Transparent
                                        )
                                        .clickable {
                                            onReactToMessage(singleSelected.id, emoji)
                                            selectedMessageIds = emptySet()
                                        }
                                        .testTag("chat_react_emoji_$emoji")
                                ) {
                                    Text(text = emoji, fontSize = 22.sp)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp,
                shadowElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("chat_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Chats")
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showFriendProfile = true }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("chat_header_profile_button")
                    ) {
                        UserAvatar(
                            name = displayedFriendName,
                            avatarBase64 = friendPresence?.avatarBase64,
                            size = 42.dp,
                            isOnline = isFriendOnline
                        )

                        Spacer(modifier = Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displayedFriendName,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    letterSpacing = headerNameSpacing.sp
                                ),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = statusLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isFriendOnline) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = onStartVideoCall,
                        modifier = Modifier.testTag("chat_video_call_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Videocam,
                            contentDescription = "Start video call",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    IconButton(
                        onClick = onStartAudioCall,
                        modifier = Modifier.testTag("chat_audio_call_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Call,
                            contentDescription = "Start audio call",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    IconButton(
                        onClick = { showPassphraseDialog = true },
                        modifier = Modifier.testTag("chat_passphrase_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Key,
                            contentDescription = "Custom shared passphrase",
                            tint = if (chatState.hasCustomPassphrase) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }

        val bannerError = chatState.error ?: localFeedback
        if (bannerError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = bannerError,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    if (localFeedback != null) {
                        IconButton(
                            onClick = { localFeedback = null },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // Scrollable Messages Canvas + Typing Composer sharing one continuous Chat Background
        val chatSettings = com.example.settings.LocalAppSettings.current
        val isDarkBg = MaterialTheme.colorScheme.background.red < 0.3f
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .applyChatCanvasAppearance(
                    wallpaper = chatSettings.chatWallpaperStyle,
                    pattern = chatSettings.chatBackgroundPattern,
                    isDark = isDarkBg,
                    defaultSurfaceColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
        ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (chatState.isLoadingKey) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else {
                val pendingUploadsReversed = remember(chatState.pendingUploads) {
                    chatState.pendingUploads.asReversed()
                }
                val isChatCompletelyEmpty = reversedMessages.isEmpty() && pendingUploadsReversed.isEmpty()
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(
                        if (chatSettings.chatBubbleStyle.compactSpacing) 3.dp else 6.dp
                    ),
                    modifier = Modifier.fillMaxSize()
                ) {
                    // Pending outgoing media uploads with WhatsApp-style circular % progress & cancel icon
                    if (pendingUploadsReversed.isNotEmpty()) {
                        items(pendingUploadsReversed, key = { it.id }) { upload ->
                            PendingMediaUploadBubble(
                                upload = upload,
                                onCancel = { onCancelMediaUpload(upload.id) }
                            )
                        }
                    }

                    if (reversedMessages.isNotEmpty()) {
                        items(reversedMessages, key = { it.id }) { msg ->
                            val chatSettings = LocalAppSettings.current
                            // Auto-download permitted media types per Wi-Fi / Mobile Data & Data Saver settings
                            LaunchedEffect(
                                msg.id,
                                msg.messageType,
                                msg.deletedForEveryone,
                                msg.localFilePath,
                                chatSettings.wifiAutoDownload,
                                chatSettings.mobileAutoDownload,
                                chatSettings.dataSaverEnabled
                            ) {
                                val localFile = msg.localFilePath?.let(::File)?.takeIf { it.exists() }
                                if (localFile != null) {
                                    decryptedFiles[msg.id] = localFile
                                } else if (!msg.deletedForEveryone &&
                                    msg.hasAttachment &&
                                    decryptedFiles[msg.id] == null &&
                                    downloadProgressByMsgId[msg.id] == null &&
                                    cancelledDownloadIds[msg.id] != true &&
                                    MediaAutoDownloadPolicy.shouldAutoDownload(context, chatSettings, msg.messageType)
                                ) {
                                    ensureDecryptedFile(msg, null)
                                }
                            }

                            val isSelected = msg.id in selectedMessageIds
                            val toggleSelect: () -> Unit = {
                                selectedMessageIds = if (msg.id in selectedMessageIds) {
                                    selectedMessageIds - msg.id
                                } else {
                                    selectedMessageIds + msg.id
                                }
                            }
                            val resolvedLocalFile = decryptedFiles[msg.id]
                                ?: msg.localFilePath?.let(::File)?.takeIf { it.exists() }
                            val activeDownloadPercent = downloadProgressByMsgId[msg.id]
                            WhatsAppMessageBubble(
                                message = msg,
                                decryptedFile = resolvedLocalFile,
                                downloadProgressPercent = activeDownloadPercent,
                                isPlayingAudio = playingAudioMsgId == msg.id,
                                isSelected = isSelected,
                                isSelectionMode = isSelectionMode,
                                currentUserId = currentUserId,
                                onToggleSelect = toggleSelect,
                                onSwipeToReply = {
                                    if (!msg.deletedForEveryone) {
                                        replyingToMessage = msg
                                    }
                                },
                                onTapReaction = { emoji ->
                                    if (!msg.deletedForEveryone) {
                                        onReactToMessage(msg.id, emoji)
                                    }
                                },
                                onOpenImage = {
                                    if (isSelectionMode) {
                                        toggleSelect()
                                    } else if (resolvedLocalFile != null) {
                                        fullscreenImageFile = (msg.attachmentName ?: "Photo") to resolvedLocalFile
                                    } else {
                                        ensureDecryptedFile(msg, null)
                                    }
                                },
                                onPlayVideo = {
                                    if (isSelectionMode) {
                                        toggleSelect()
                                    } else if (resolvedLocalFile != null) {
                                        fullscreenVideoFile = (msg.attachmentName ?: "Video") to resolvedLocalFile
                                    } else {
                                        ensureDecryptedFile(msg, null)
                                    }
                                },
                                onToggleAudio = {
                                    if (isSelectionMode) {
                                        toggleSelect()
                                    } else if (activeDownloadPercent != null) {
                                        cancelAttachmentDownload(msg.id)
                                    } else {
                                        toggleAudioPlayback(msg)
                                    }
                                },
                                onOpenDocument = {
                                    if (isSelectionMode) {
                                        toggleSelect()
                                    } else if (resolvedLocalFile != null) {
                                        fullscreenDocumentFile = Triple(
                                            msg.attachmentName ?: "Document",
                                            resolvedLocalFile,
                                            msg.attachmentMimeType
                                        )
                                    } else {
                                        ensureDecryptedFile(msg) { file ->
                                            fullscreenDocumentFile = Triple(
                                                msg.attachmentName ?: "Document",
                                                file,
                                                msg.attachmentMimeType
                                            )
                                        }
                                    }
                                },
                                onCancelDownload = {
                                    cancelAttachmentDownload(msg.id)
                                }
                            )
                        }
                    }

                    item(key = "e2e_banner") {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.widthIn(max = 330.dp)
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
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
                                            text = "Messages, audio, video & documents are end-to-end encrypted.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                    if (isChatCompletelyEmpty) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.14f)
                                        )
                                        Text(
                                            text = "Say hello or share encrypted audio, video, or documents with $displayedFriendName",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // WhatsApp-style Attachment Grid Sheet directly above the composer
        AnimatedVisibility(
            visible = showAttachDialog,
            enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(tween(180)),
            exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(tween(140))
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("whatsapp_attach_sheet")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 18.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        WhatsAppAttachGridItem(
                            icon = Icons.Filled.PhotoLibrary,
                            label = "Gallery",
                            circleColor = Color(0xFF8B5CF6),
                            testTag = "attach_photo_option"
                        ) {
                            showAttachDialog = false
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        WhatsAppAttachGridItem(
                            icon = Icons.Filled.Videocam,
                            label = "Video",
                            circleColor = Color(0xFFEC4899),
                            testTag = "attach_video_option"
                        ) {
                            showAttachDialog = false
                            videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                        }
                        WhatsAppAttachGridItem(
                            icon = Icons.Filled.Description,
                            label = "Document",
                            circleColor = Color(0xFF3B82F6),
                            testTag = "attach_document_option"
                        ) {
                            showAttachDialog = false
                            documentPicker.launch(
                                arrayOf(
                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                    "application/msword",
                                    "application/pdf",
                                    "text/plain",
                                    "*/*"
                                )
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        WhatsAppAttachGridItem(
                            icon = Icons.Filled.Headphones,
                            label = "Audio",
                            circleColor = Color(0xFFF59E0B),
                            testTag = "attach_audio_option"
                        ) {
                            showAttachDialog = false
                            audioPicker.launch(arrayOf("audio/*"))
                        }
                        WhatsAppAttachGridItem(
                            icon = Icons.Filled.Mic,
                            label = "Voice Note",
                            circleColor = Color(0xFF10B981),
                            testTag = "attach_voice_option"
                        ) {
                            showAttachDialog = false
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                voiceRecorder.startRecording()
                                    .onSuccess { isRecordingVoice = true }
                                    .onFailure { localFeedback = it.localizedMessage }
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                        Spacer(modifier = Modifier.width(68.dp))
                    }
                }
            }
        }

        // Swipe-to-Reply Quoted Preview Strip directly above composer
        replyingToMessage?.let { targetReply ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .testTag("chat_reply_preview_bar")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .height(38.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (targetReply.isMine) "You" else displayedFriendName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = targetReply.replySummaryText(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { replyingToMessage = null },
                        modifier = Modifier.testTag("chat_cancel_reply_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cancel reply",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Bottom Composer (Voice Recording Mode OR Standard Message + Attachment Mode)
        if (isRecordingVoice) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Mic,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "Recording voice note… ${MediaAttachmentHelper.formatSeconds(recordingSeconds)}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        voiceRecorder.stopAndDiscard()
                        isRecordingVoice = false
                    }
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        voiceRecorder.stopAndBuildPayload()
                            .onSuccess { onSendVoiceNote(it) }
                            .onFailure { localFeedback = it.localizedMessage }
                        isRecordingVoice = false
                    },
                    shape = CircleShape,
                    modifier = Modifier.testTag("chat_send_voice_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send voice note", modifier = Modifier.size(18.dp))
                }
            }
        } else {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Transparent)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 1.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)
                    ) {
                        IconButton(
                            onClick = { showAttachDialog = !showAttachDialog },
                            modifier = Modifier.testTag("chat_attach_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AttachFile,
                                contentDescription = "Attach photo, video, audio, or document",
                                tint = if (showAttachDialog) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 9.dp)
                        ) {
                            if (draft.isEmpty()) {
                                Text(
                                    text = "Message",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            BasicTextField(
                                value = draft,
                                onValueChange = { draft = it },
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                maxLines = 5,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("chat_message_input")
                            )
                        }
                    }
                }

                val hasText = draft.trim().isNotEmpty()
                Surface(
                    onClick = {
                        if (hasText) {
                            val toSend = draft.trim()
                            val activeReply = replyingToMessage
                            onSendMessage(toSend, activeReply)
                            draft = ""
                            replyingToMessage = null
                            showAttachDialog = false
                        } else {
                            showAttachDialog = false
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                voiceRecorder.startRecording()
                                    .onSuccess { isRecordingVoice = true }
                                    .onFailure { localFeedback = it.localizedMessage }
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag(if (hasText) "chat_send_button" else "chat_mic_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (hasText) Icons.AutoMirrored.Filled.Send else Icons.Filled.Mic,
                            contentDescription = if (hasText) "Send encrypted message" else "Record voice note",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
        }
    }

    // Inline Chat Profile View (animates DOWNWARD on the same screen — no pop-up)
    AnimatedVisibility(
        visible = showFriendProfile,
        enter = slideInVertically(
            initialOffsetY = { fullHeight -> -fullHeight },
            animationSpec = tween(durationMillis = 360)
        ) + fadeIn(animationSpec = tween(durationMillis = 240)),
        exit = slideOutVertically(
            targetOffsetY = { fullHeight -> -fullHeight },
            animationSpec = tween(durationMillis = 280)
        ) + fadeOut(animationSpec = tween(durationMillis = 180)),
        modifier = Modifier.fillMaxSize()
    ) {
        var renameInput by remember(friend.friendUid, displayedFriendName) { mutableStateOf(displayedFriendName) }
        var isEditingName by remember(friend.friendUid) { mutableStateOf(false) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .testTag("inline_chat_profile_view")
        ) {
            // Top Bar with GREEN back arrow on the left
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
                        onClick = { showFriendProfile = false },
                        modifier = Modifier.testTag("chat_profile_back_button")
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
                                contentDescription = "Back to chat",
                                tint = Color(0xFF16A34A),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Profile",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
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
                // 1. Profile Picture
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { showFullscreenFriendAvatar = true }
                        .testTag("friend_profile_avatar_view_button")
                ) {
                    UserAvatar(
                        name = displayedFriendName,
                        avatarBase64 = friendPresence?.avatarBase64,
                        size = 126.dp,
                        isOnline = isFriendOnline
                    )
                }

                // 2. Name (with wider animated letter spacing + inline nickname editing)
                if (isEditingName) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = renameInput,
                            onValueChange = { if (it.length <= 60) renameInput = it },
                            label = { Text("Custom Chat Nickname") },
                            supportingText = { Text("Their live profile name: $theirProfileName") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("rename_friend_input")
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    renameInput = displayedFriendName
                                    isEditingName = false
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Cancel")
                            }
                            Button(
                                onClick = {
                                    val cleaned = renameInput.trim()
                                    if (cleaned.isNotEmpty()) {
                                        onRenameFriend(cleaned)
                                        isEditingName = false
                                    }
                                },
                                enabled = renameInput.trim().isNotEmpty(),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_friend_rename_button")
                            ) {
                                Text("Save")
                            }
                        }
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = displayedFriendName,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    letterSpacing = 0.9.sp
                                ),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = { isEditingName = true },
                                modifier = Modifier.testTag("edit_friend_name_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = "Set custom chat nickname",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (hasCustomNickname) {
                            Text(
                                text = "Profile name: $theirProfileName",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("friend_real_profile_name_text")
                            )
                            TextButton(
                                onClick = { onClearFriendNickname() },
                                modifier = Modifier.testTag("reset_friend_nickname_button")
                            ) {
                                Text("Use their profile name")
                            }
                        }
                    }
                }

                // 3. ONLY ONE Container carrying ALL user profile info & actions
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("friend_profile_single_container")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.padding(18.dp)
                    ) {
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
                                    text = friend.friendHandle,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                        letterSpacing = 0.7.sp
                                    ),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(friend.friendHandle))
                                    localFeedback = "Copied ${friend.friendHandle}"
                                },
                                modifier = Modifier.testTag("chat_profile_copy_id_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ContentCopy,
                                    contentDescription = "Copy Profile ID",
                                    tint = MaterialTheme.colorScheme.primary
                                )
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
                                text = theirProfileName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Activity",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = statusLine,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isFriendOnline) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurface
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
                                text = "End-to-end encrypted with persistent ECDH P-256 keys",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                        // Audio & Video Call Actions inside the single container
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    showFriendProfile = false
                                    onStartAudioCall()
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("chat_profile_audio_call_button")
                            ) {
                                Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Audio Call")
                            }
                            Button(
                                onClick = {
                                    showFriendProfile = false
                                    onStartVideoCall()
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("chat_profile_video_call_button")
                            ) {
                                Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Video Call")
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                        // Share Account row inside the single container
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(
                                            Intent.EXTRA_TEXT,
                                            "Connect with $theirProfileName on MediaChat using Profile ID: ${friend.friendHandle}"
                                        )
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share Account"))
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp)
                                .testTag("chat_profile_share_account_button")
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
                                    text = "Share ${friend.friendHandle} with others",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    // Native view-only Video Player overlay for chat videos (exact natural aspect ratio)
    fullscreenVideoFile?.let { (title, file) ->
        ChatNativeVideoViewer(
            title = title,
            file = file,
            onBack = { fullscreenVideoFile = null },
            modifier = Modifier.fillMaxSize()
        )
    }

    // Native view-only Document Viewer overlay for chat documents (PDF, DOCX, XLSX, PPTX, TXT, CSV, JSON, etc.)
    fullscreenDocumentFile?.let { (title, file, mime) ->
        ChatNativeDocumentViewer(
            title = title,
            file = file,
            mimeType = mime,
            onBack = { fullscreenDocumentFile = null },
            onFeedback = { localFeedback = it },
            modifier = Modifier.fillMaxSize()
        )
    }
    }

    // WhatsApp-style Full-Screen Forward To Contacts Interface (reuses Chats list design)
    if (showForwardDialog && selectedMessages.isNotEmpty()) {
        var forwardTargetUids by remember { mutableStateOf<Set<String>>(emptySet()) }
        var forwardSearchOpen by remember { mutableStateOf(false) }
        var forwardSearchQuery by remember { mutableStateOf("") }
        val forwardableList = remember(selectedMessages) {
            selectedMessages.filter { !it.deletedForEveryone }
        }
        val filteredForwardFriends = remember(allFriends, presences, forwardSearchQuery) {
            val q = forwardSearchQuery.trim().lowercase()
            val sorted = allFriends.sortedWith(
                compareByDescending<FriendRecord> { presences[it.friendUid]?.isCurrentlyOnline() == true }
                    .thenBy { it.resolvedDisplayName(presences[it.friendUid]).lowercase() }
            )
            if (q.isEmpty()) sorted else sorted.filter { target ->
                val name = target.resolvedDisplayName(presences[target.friendUid]).lowercase()
                name.contains(q) || target.friendHandle.lowercase().contains(q)
            }
        }
        val selectedTargetFriends = remember(allFriends, forwardTargetUids) {
            allFriends.filter { it.friendUid in forwardTargetUids }
        }

        Dialog(
            onDismissRequest = { showForwardDialog = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("whatsapp_forward_screen")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding()
                ) {
                    // WhatsApp-style Forward Top App Bar
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 8.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    if (forwardSearchOpen) {
                                        forwardSearchOpen = false
                                        forwardSearchQuery = ""
                                    } else {
                                        showForwardDialog = false
                                    }
                                },
                                modifier = Modifier.testTag("forward_screen_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back"
                                )
                            }

                            if (forwardSearchOpen) {
                                Box(
                                    contentAlignment = Alignment.CenterStart,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 4.dp)
                                ) {
                                    if (forwardSearchQuery.isEmpty()) {
                                        Text(
                                            text = "Search contacts…",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    BasicTextField(
                                        value = forwardSearchQuery,
                                        onValueChange = { forwardSearchQuery = it },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("forward_search_input")
                                    )
                                }
                                if (forwardSearchQuery.isNotEmpty()) {
                                    IconButton(onClick = { forwardSearchQuery = "" }) {
                                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                                    }
                                }
                            } else {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 4.dp)
                                ) {
                                    Text(
                                        text = "Forward to…",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when {
                                            forwardTargetUids.isNotEmpty() ->
                                                "${forwardTargetUids.size} chat${if (forwardTargetUids.size == 1) "" else "s"} selected"
                                            forwardableList.size == 1 -> "1 message"
                                            else -> "${forwardableList.size} messages"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { forwardSearchOpen = true },
                                    modifier = Modifier.testTag("forward_search_toggle_button")
                                ) {
                                    Icon(Icons.Filled.Search, contentDescription = "Search contacts")
                                }
                            }
                        }
                    }

                    // Chats-style contact picker list
                    if (filteredForwardFriends.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(24.dp)
                        ) {
                            Text(
                                text = if (forwardSearchQuery.isNotBlank()) {
                                    "No contacts matching \"$forwardSearchQuery\"."
                                } else {
                                    "No contacts available to forward to."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            item(key = "forward_recent_header") {
                                Text(
                                    text = "Recent chats",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                            items(filteredForwardFriends, key = { "fwd_${it.friendUid}" }) { target ->
                                val isChosen = target.friendUid in forwardTargetUids
                                val p = presences[target.friendUid]
                                val isOnline = p?.isCurrentlyOnline() == true
                                val name = target.resolvedDisplayName(p)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (isChosen) {
                                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                            } else {
                                                Color.Transparent
                                            }
                                        )
                                        .clickable {
                                            forwardTargetUids = if (isChosen) {
                                                forwardTargetUids - target.friendUid
                                            } else {
                                                forwardTargetUids + target.friendUid
                                            }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 12.dp)
                                        .testTag("forward_target_${target.friendHandle}")
                                ) {
                                    Box(modifier = Modifier.size(52.dp)) {
                                        UserAvatar(
                                            name = name,
                                            avatarBase64 = p?.avatarBase64,
                                            size = 52.dp,
                                            isOnline = isOnline && !isChosen
                                        )
                                        if (isChosen) {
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
                                        Text(
                                            text = name,
                                            style = MaterialTheme.typography.titleMedium.copy(letterSpacing = 0.65.sp),
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = if (isOnline) "Online" else target.friendHandle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isOnline) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // WhatsApp-style Bottom Selected Recipients Bar + Circular Send FAB
                    AnimatedVisibility(
                        visible = selectedTargetFriends.isNotEmpty(),
                        enter = slideInVertically { it } + fadeIn(),
                        exit = slideOutVertically { it } + fadeOut()
                    ) {
                        val namesSummary = selectedTargetFriends.joinToString(", ") {
                            it.resolvedDisplayName(presences[it.friendUid])
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 6.dp,
                            shadowElevation = 8.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = namesSummary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Surface(
                                    onClick = {
                                        if (selectedTargetFriends.isNotEmpty() && forwardableList.isNotEmpty()) {
                                            onForwardMessages(forwardableList, selectedTargetFriends)
                                            showForwardDialog = false
                                            selectedMessageIds = emptySet()
                                        }
                                    },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                    shadowElevation = 4.dp,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("confirm_forward_send_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Send,
                                            contentDescription = "Forward messages",
                                            modifier = Modifier.size(22.dp)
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

    // Delete Selected Messages Dialog (Modern 28dp M3 Popup — Delete for Me / Delete for Everyone)
    if (showDeleteSelectedDialog && selectedMessages.isNotEmpty()) {
        val canDeleteAllForEveryone = selectedMessages.all { it.isMine && !it.deletedForEveryone }
        val count = selectedMessages.size
        Dialog(
            onDismissRequest = { showDeleteSelectedDialog = false },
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
                    verticalArrangement = Arrangement.spacedBy(12.dp),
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
                        text = if (count == 1) "Delete Message?" else "Delete $count Messages?",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )

                    Surface(
                        onClick = {
                            val ids = selectedMessages.map { it.id }
                            showDeleteSelectedDialog = false
                            selectedMessageIds = emptySet()
                            onDeleteMessagesForMe(ids)
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_delete_for_me")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Delete for me",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (count == 1) {
                                        "Removes this message only from your chat"
                                    } else {
                                        "Removes these $count messages only from your chat"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (canDeleteAllForEveryone) {
                        Surface(
                            onClick = {
                                val ids = selectedMessages.map { it.id }
                                showDeleteSelectedDialog = false
                                selectedMessageIds = emptySet()
                                onDeleteMessagesForEveryone(ids)
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("action_delete_for_everyone")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f))
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteForever,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Delete for everyone",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    Text(
                                        text = if (count == 1) {
                                            "Both sides will see that this message was deleted"
                                        } else {
                                            "Both sides will see that these $count messages were deleted"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = { showDeleteSelectedDialog = false },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Cancel", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    // Block Contact Confirmation Dialog
    if (showBlockFriendDialog) {
        AlertDialog(
            onDismissRequest = { showBlockFriendDialog = false },
            title = { Text("Block $displayedFriendName?") },
            text = {
                Text("Block $displayedFriendName? They will be removed from your Chats list and blocked from sending requests. You can unblock them anytime in Settings > Blocked Users.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBlockFriendDialog = false
                        selectedMessageIds = emptySet()
                        onBlockFriend()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_block_in_chat_button")
                ) {
                    Text("Block")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBlockFriendDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Native view-only Fullscreen Image Viewer Dialog (exact natural aspect ratio + pinch zoom)
    fullscreenImageFile?.let { (title, file) ->
        ChatNativePhotoViewer(
            title = title,
            file = file,
            onDismiss = { fullscreenImageFile = null }
        )
    }

    if (showPassphraseDialog) {
        var passInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPassphraseDialog = false },
            title = { Text("Custom Shared Passphrase") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Optional: Agree on a secret passphrase with $displayedFriendName for extra zero-knowledge encryption (or leave empty to use automatic ECDH P-256 keys).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = passInput,
                        onValueChange = { passInput = it },
                        label = { Text("Shared Passphrase (blank = Auto ECDH)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdatePassphrase(passInput)
                        showPassphraseDialog = false
                    }
                ) {
                    Text("Apply")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPassphraseDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Chat profile is now rendered inline via the downward-animated overlay inside the main Box above.

    if (showFullscreenFriendAvatar) {
        FullScreenAvatarViewerDialog(
            name = displayedFriendName,
            subtitle = if (hasCustomNickname) {
                "$theirProfileName • ${friend.friendHandle} • $statusLine"
            } else {
                "${friend.friendHandle} • $statusLine"
            },
            avatarBase64 = friendPresence?.avatarBase64,
            onDismiss = { showFullscreenFriendAvatar = false }
        )
    }
}

@Composable
private fun WhatsAppAttachGridItem(
    icon: ImageVector,
    label: String,
    circleColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .width(68.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(circleColor)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(26.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WhatsAppMessageBubble(
    message: DecryptedChatMessage,
    decryptedFile: File?,
    downloadProgressPercent: Int?,
    isPlayingAudio: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    currentUserId: String,
    onToggleSelect: () -> Unit,
    onSwipeToReply: () -> Unit,
    onTapReaction: (String) -> Unit,
    onOpenImage: () -> Unit,
    onPlayVideo: () -> Unit,
    onToggleAudio: () -> Unit,
    onOpenDocument: () -> Unit,
    onCancelDownload: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val maxSwipePx = with(density) { 68.dp.toPx() }
    val triggerSwipePx = with(density) { 44.dp.toPx() }
    var rawSwipePx by remember(message.id) { mutableFloatStateOf(0f) }
    var triggeredSwipeHaptic by remember(message.id) { mutableStateOf(false) }
    val animatedSwipePx by animateFloatAsState(
        targetValue = rawSwipePx,
        animationSpec = tween(durationMillis = if (rawSwipePx == 0f) 180 else 0),
        label = "swipe_reply_offset"
    )
    val replyRevealAlpha = (animatedSwipePx / triggerSwipePx).coerceIn(0f, 1f)

    val timeText = remember(message.timestampMillis) {
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(message.timestampMillis))
    }
    val bubbleColor = when {
        message.deletedForEveryone -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
        message.isMine -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val contentColor = when {
        message.deletedForEveryone -> MaterialTheme.colorScheme.onSurfaceVariant
        message.isMine -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (!message.deletedForEveryone && !isSelectionMode) {
                    Modifier.pointerInput(message.id) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (rawSwipePx >= triggerSwipePx) {
                                    onSwipeToReply()
                                }
                                rawSwipePx = 0f
                                triggeredSwipeHaptic = false
                            },
                            onDragCancel = {
                                rawSwipePx = 0f
                                triggeredSwipeHaptic = false
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                val next = (rawSwipePx + dragAmount * 0.72f).coerceIn(0f, maxSwipePx)
                                if (next > 0f) {
                                    change.consume()
                                }
                                rawSwipePx = next
                                if (next >= triggerSwipePx && !triggeredSwipeHaptic) {
                                    triggeredSwipeHaptic = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            }
                        )
                    }
                } else {
                    Modifier
                }
            )
    ) {
        // Reply arrow revealed behind bubble while swiping right
        if (replyRevealAlpha > 0.05f) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 10.dp)
                    .size(34.dp)
                    .alpha(replyRevealAlpha)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Reply,
                    contentDescription = "Reply",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Column(
            horizontalAlignment = if (message.isMine) Alignment.End else Alignment.Start,
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(animatedSwipePx.roundToInt(), 0) }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (message.isMine) Arrangement.End else Arrangement.Start,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        else Color.Transparent
                    )
                    .combinedClickable(
                        onClick = { if (isSelectionMode) onToggleSelect() },
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onToggleSelect()
                        }
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                if (isSelected) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = "Selected message",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                val bubbleContext = LocalContext.current
                val bubbleSettings = LocalAppSettings.current
                val bubbleStyle = bubbleSettings.chatBubbleStyle
                val bubbleCorner = bubbleStyle.cornerDp.dp
                val bubbleShape = RoundedCornerShape(
                    topStart = if (message.isMine) bubbleCorner else 4.dp,
                    topEnd = if (message.isMine) 4.dp else bubbleCorner,
                    bottomStart = bubbleCorner,
                    bottomEnd = bubbleCorner
                )
                val hasCaptionText = when (message.messageType) {
                    ChatMessageType.IMAGE -> message.plaintext.isNotBlank() && message.plaintext != "Photo"
                    ChatMessageType.VIDEO -> message.plaintext.isNotBlank() && message.plaintext != "Video"
                    ChatMessageType.DOCUMENT -> message.plaintext.isNotBlank() && message.plaintext != message.attachmentName
                    else -> false
                }
                val hasHeaderMeta = !message.deletedForEveryone &&
                    (message.isForwarded || !message.replyToPreview.isNullOrBlank())
                val isBorderlessVisualMedia = !message.deletedForEveryone &&
                    (message.messageType == ChatMessageType.IMAGE || message.messageType == ChatMessageType.VIDEO)
                val isPureEdgeToEdgeMedia = isBorderlessVisualMedia && !hasCaptionText && !hasHeaderMeta
                val isBorderlessDocument = !message.deletedForEveryone &&
                    message.messageType == ChatMessageType.DOCUMENT
                val useGradient = message.isMine &&
                    !message.deletedForEveryone &&
                    !isBorderlessVisualMedia &&
                    !isBorderlessDocument &&
                    bubbleStyle.useGradientOutgoing
                val bubbleA11ySummary = remember(
                    message.id,
                    message.plaintext,
                    message.deletedForEveryone,
                    message.deliveryStatus,
                    decryptedFile?.absolutePath,
                    downloadProgressPercent,
                    timeText
                ) {
                    AccessibilityDescriptions.chatMessageSummary(
                        message = message,
                        timeText = timeText,
                        isDownloaded = decryptedFile != null,
                        downloadProgressPercent = downloadProgressPercent
                    )
                }
                Surface(
                    color = when {
                        isPureEdgeToEdgeMedia -> Color.Transparent
                        useGradient -> Color.Transparent
                        else -> bubbleColor
                    },
                    contentColor = contentColor,
                    shadowElevation = if (useGradient || isPureEdgeToEdgeMedia) 0.dp else 0.5.dp,
                    border = when {
                        isSelected -> BorderStroke(1.8.dp, MaterialTheme.colorScheme.primary)
                        isBorderlessVisualMedia || isBorderlessDocument -> null
                        message.isMine && !message.deletedForEveryone ->
                            if (bubbleStyle.outlinedOutgoing) BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary) else null
                        else ->
                            BorderStroke(if (bubbleStyle.outlinedOutgoing) 1.dp else 0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                    },
                    shape = if (isPureEdgeToEdgeMedia) RoundedCornerShape(14.dp) else bubbleShape,
                    modifier = Modifier
                        .widthIn(min = 96.dp, max = 304.dp)
                        .semantics {
                            contentDescription = bubbleA11ySummary
                        }
                        .then(
                            if (useGradient) {
                                Modifier
                                    .clip(bubbleShape)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                MaterialTheme.colorScheme.primary,
                                                MaterialTheme.colorScheme.tertiary
                                            )
                                        )
                                    )
                            } else Modifier
                        )
                        .combinedClickable(
                            onClick = { if (isSelectionMode) onToggleSelect() },
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onToggleSelect()
                            }
                        )
                ) {
                    val outerPadding = when {
                        isBorderlessVisualMedia -> PaddingValues(0.dp)
                        isBorderlessDocument -> PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        else -> PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    }
                    Column(modifier = Modifier.padding(outerPadding)) {
                        if (!message.deletedForEveryone && message.isForwarded) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(bottom = 3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Forward,
                                    contentDescription = "Forwarded",
                                    tint = contentColor.copy(alpha = 0.7f),
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Forwarded",
                                    style = MaterialTheme.typography.labelSmall.copy(fontStyle = FontStyle.Italic),
                                    color = contentColor.copy(alpha = 0.72f)
                                )
                            }
                        }

                        if (!message.deletedForEveryone && !message.replyToPreview.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = if (message.isMine) 0.28f else 0.65f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(3.dp)
                                            .height(30.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(MaterialTheme.colorScheme.primary)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        if (!message.replyToSender.isNullOrBlank()) {
                                            Text(
                                                text = message.replyToSender,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = message.replyToPreview,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentColor.copy(alpha = 0.8f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                if (message.deletedForEveryone) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Block,
                            contentDescription = null,
                            tint = contentColor.copy(alpha = 0.75f),
                            modifier = Modifier.size(15.dp)
                        )
                        val tombstoneText = if (message.isMine) {
                            "You deleted this message"
                        } else {
                            "${message.deletedByName?.ifBlank { null } ?: message.senderName} deleted this message"
                        }
                        Text(
                            text = tombstoneText,
                            style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                            color = contentColor.copy(alpha = 0.82f)
                        )
                    }
                } else {
                    // Rich Encrypted Media / Document Content
                    when (message.messageType) {
                        ChatMessageType.IMAGE -> {
                            val isDownloading = downloadProgressPercent != null
                            val animatedDlProgress by animateFloatAsState(
                                targetValue = (downloadProgressPercent ?: 0).coerceIn(0, 100) / 100f,
                                animationSpec = tween(durationMillis = 200),
                                label = "image_download_progress"
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .width(CHAT_MEDIA_CARD_WIDTH)
                                    .aspectRatio(CHAT_MEDIA_CARD_RATIO)
                                    .clip(if (hasCaptionText) RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp) else RoundedCornerShape(14.dp))
                                    .background(Color.Black.copy(alpha = 0.78f))
                                    .clickable {
                                        if (isDownloading) onCancelDownload() else onOpenImage()
                                    }
                            ) {
                                when {
                                    decryptedFile != null -> {
                                        val maxImagePx = MediaResolutionPolicy.imagePreviewMaxPx(bubbleSettings.mediaDisplayResolution)
                                        val imageRequest = remember(decryptedFile.absolutePath, maxImagePx) {
                                            ImageRequest.Builder(bubbleContext)
                                                .data(decryptedFile)
                                                .size(maxImagePx)
                                                .precision(Precision.INEXACT)
                                                .build()
                                        }
                                        AsyncImage(
                                            model = imageRequest,
                                            contentDescription = message.attachmentName ?: "Encrypted photo",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    isDownloading -> {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(56.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.64f))
                                                    .testTag("cancel_download_${message.id}")
                                            ) {
                                                CircularProgressIndicator(
                                                    progress = { animatedDlProgress },
                                                    color = Color.White,
                                                    trackColor = Color.White.copy(alpha = 0.25f),
                                                    strokeWidth = 3.dp,
                                                    modifier = Modifier.size(50.dp)
                                                )
                                                Icon(
                                                    imageVector = Icons.Filled.Close,
                                                    contentDescription = "Cancel download",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                            Surface(
                                                color = Color.Black.copy(alpha = 0.62f),
                                                shape = RoundedCornerShape(999.dp)
                                            ) {
                                                Text(
                                                    text = "${(downloadProgressPercent ?: 0).coerceIn(0, 100)}%",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    else -> {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(56.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.64f))
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Download,
                                                    contentDescription = "Download photo",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(26.dp)
                                                )
                                            }
                                            if (message.attachmentSizeBytes > 0L) {
                                                Surface(
                                                    color = Color.Black.copy(alpha = 0.62f),
                                                    shape = RoundedCornerShape(999.dp)
                                                ) {
                                                    Text(
                                                        text = MediaAttachmentHelper.formatByteSize(message.attachmentSizeBytes),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Medium,
                                                        color = Color.White,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (isPureEdgeToEdgeMedia) {
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.52f),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(7.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = timeText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White
                                            )
                                            if (message.isMine) {
                                                Spacer(modifier = Modifier.width(3.dp))
                                                val tickIcon = when (message.deliveryStatus) {
                                                    MessageDeliveryStatus.DELIVERED,
                                                    MessageDeliveryStatus.READ -> Icons.Filled.DoneAll
                                                    else -> Icons.Filled.Done
                                                }
                                                val tickTint = if (message.deliveryStatus == MessageDeliveryStatus.READ) {
                                                    Color(0xFF38BDF8)
                                                } else {
                                                    Color.White
                                                }
                                                Icon(
                                                    imageVector = tickIcon,
                                                    contentDescription = null,
                                                    tint = tickTint,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (hasCaptionText) {
                                Text(
                                    text = message.plaintext,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp)
                                )
                            }
                        }

                        ChatMessageType.VIDEO -> {
                            val isDownloading = downloadProgressPercent != null
                            val animatedDlProgress by animateFloatAsState(
                                targetValue = (downloadProgressPercent ?: 0).coerceIn(0, 100) / 100f,
                                animationSpec = tween(durationMillis = 200),
                                label = "video_download_progress"
                            )
                            val maxThumbPx = MediaResolutionPolicy.videoThumbnailMaxPx(bubbleSettings.mediaDisplayResolution)
                            val videoPreview by produceState<Pair<Bitmap?, Float>?>(
                                initialValue = null,
                                key1 = decryptedFile?.absolutePath,
                                key2 = maxThumbPx
                            ) {
                                value = if (decryptedFile != null && decryptedFile.exists()) {
                                    withContext(Dispatchers.IO) {
                                        extractVideoThumbnailAndRatio(decryptedFile, maxThumbPx)
                                    }
                                } else {
                                    null
                                }
                            }
                            val thumbBitmap = videoPreview?.first
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .width(CHAT_MEDIA_CARD_WIDTH)
                                    .aspectRatio(CHAT_MEDIA_CARD_RATIO)
                                    .clip(if (hasCaptionText) RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp) else RoundedCornerShape(14.dp))
                                    .background(Color.Black.copy(alpha = 0.84f))
                                    .clickable {
                                        if (isDownloading) onCancelDownload() else onPlayVideo()
                                    }
                            ) {
                                if (thumbBitmap != null) {
                                    Image(
                                        bitmap = thumbBitmap.asImageBitmap(),
                                        contentDescription = message.attachmentName ?: "Encrypted video",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                when {
                                    isDownloading -> {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color.Black.copy(alpha = 0.34f))
                                        )
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(56.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.64f))
                                                    .testTag("cancel_download_${message.id}")
                                            ) {
                                                CircularProgressIndicator(
                                                    progress = { animatedDlProgress },
                                                    color = Color.White,
                                                    trackColor = Color.White.copy(alpha = 0.25f),
                                                    strokeWidth = 3.dp,
                                                    modifier = Modifier.size(50.dp)
                                                )
                                                Icon(
                                                    imageVector = Icons.Filled.Close,
                                                    contentDescription = "Cancel download",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                            Surface(
                                                color = Color.Black.copy(alpha = 0.62f),
                                                shape = RoundedCornerShape(999.dp)
                                            ) {
                                                Text(
                                                    text = "${(downloadProgressPercent ?: 0).coerceIn(0, 100)}%",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    decryptedFile != null -> {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(52.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.62f))
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.PlayArrow,
                                                contentDescription = "Play video",
                                                tint = Color.White,
                                                modifier = Modifier.size(30.dp)
                                            )
                                        }
                                    }
                                    else -> {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(56.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.64f))
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Download,
                                                    contentDescription = "Download video",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(26.dp)
                                                )
                                            }
                                            if (message.attachmentSizeBytes > 0L) {
                                                Surface(
                                                    color = Color.Black.copy(alpha = 0.62f),
                                                    shape = RoundedCornerShape(999.dp)
                                                ) {
                                                    Text(
                                                        text = MediaAttachmentHelper.formatByteSize(message.attachmentSizeBytes),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Medium,
                                                        color = Color.White,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (message.attachmentDurationSec > 0 || message.attachmentSizeBytes > 0L) {
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.60f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(7.dp)
                                    ) {
                                        Text(
                                            text = buildString {
                                                if (message.attachmentDurationSec > 0) {
                                                    append(MediaAttachmentHelper.formatSeconds(message.attachmentDurationSec))
                                                }
                                                if (message.attachmentSizeBytes > 0L) {
                                                    if (isNotEmpty()) append(" • ")
                                                    append(MediaAttachmentHelper.formatByteSize(message.attachmentSizeBytes))
                                                }
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (isPureEdgeToEdgeMedia) {
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.55f),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(7.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = timeText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White
                                            )
                                            if (message.isMine) {
                                                Spacer(modifier = Modifier.width(3.dp))
                                                val tickIcon = when (message.deliveryStatus) {
                                                    MessageDeliveryStatus.DELIVERED,
                                                    MessageDeliveryStatus.READ -> Icons.Filled.DoneAll
                                                    else -> Icons.Filled.Done
                                                }
                                                val tickTint = if (message.deliveryStatus == MessageDeliveryStatus.READ) {
                                                    Color(0xFF38BDF8)
                                                } else {
                                                    Color.White
                                                }
                                                Icon(
                                                    imageVector = tickIcon,
                                                    contentDescription = null,
                                                    tint = tickTint,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (hasCaptionText) {
                                Text(
                                    text = message.plaintext,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp)
                                )
                            }
                        }

                        ChatMessageType.AUDIO -> {
                            val isDownloading = downloadProgressPercent != null
                            val animatedDlProgress by animateFloatAsState(
                                targetValue = (downloadProgressPercent ?: 0).coerceIn(0, 100) / 100f,
                                animationSpec = tween(durationMillis = 200),
                                label = "audio_download_progress"
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(if (isDownloading) Color.Black.copy(alpha = 0.58f) else MaterialTheme.colorScheme.primary)
                                        .clickable(onClick = onToggleAudio)
                                ) {
                                    if (isDownloading) {
                                        CircularProgressIndicator(
                                            progress = { animatedDlProgress },
                                            color = Color.White,
                                            trackColor = Color.White.copy(alpha = 0.25f),
                                            strokeWidth = 2.5.dp,
                                            modifier = Modifier.size(40.dp)
                                        )
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Cancel download",
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (isPlayingAudio) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                            contentDescription = if (isPlayingAudio) "Pause audio" else "Play audio",
                                            tint = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = message.attachmentName ?: "Audio clip",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            if (isDownloading) {
                                                append("${(downloadProgressPercent ?: 0).coerceIn(0, 100)}%")
                                            } else {
                                                append(if (isPlayingAudio) "Playing…" else "Voice note")
                                            }
                                            if (message.attachmentDurationSec > 0) {
                                                append(" • ${MediaAttachmentHelper.formatSeconds(message.attachmentDurationSec)}")
                                            }
                                            if (message.attachmentSizeBytes > 0L) {
                                                append(" • ${MediaAttachmentHelper.formatByteSize(message.attachmentSizeBytes)}")
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = contentColor.copy(alpha = 0.72f)
                                    )
                                }
                            }
                            if (message.plaintext.isNotBlank() && message.plaintext != "Audio") {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(text = message.plaintext, style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        ChatMessageType.DOCUMENT -> {
                            val isDownloading = downloadProgressPercent != null
                            val animatedDlProgress by animateFloatAsState(
                                targetValue = (downloadProgressPercent ?: 0).coerceIn(0, 100) / 100f,
                                animationSpec = tween(durationMillis = 200),
                                label = "doc_download_progress"
                            )
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            if (isDownloading) onCancelDownload() else onOpenDocument()
                                        }
                                        .padding(vertical = 2.dp)
                                ) {
                                    when {
                                        isDownloading -> {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(46.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.58f))
                                                    .testTag("cancel_download_${message.id}")
                                            ) {
                                                CircularProgressIndicator(
                                                    progress = { animatedDlProgress },
                                                    color = Color.White,
                                                    trackColor = Color.White.copy(alpha = 0.25f),
                                                    strokeWidth = 3.dp,
                                                    modifier = Modifier.size(42.dp)
                                                )
                                                Icon(
                                                    imageVector = Icons.Filled.Close,
                                                    contentDescription = "Cancel download",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        decryptedFile == null -> {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(46.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Download,
                                                    contentDescription = "Download document",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                        else -> {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(46.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Description,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = message.attachmentName ?: "Document",
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                if (isDownloading) {
                                                    append("${(downloadProgressPercent ?: 0).coerceIn(0, 100)}%")
                                                    if (message.attachmentSizeBytes > 0L) {
                                                        append(" • ")
                                                    }
                                                }
                                                if (message.attachmentSizeBytes > 0L) {
                                                    append(MediaAttachmentHelper.formatByteSize(message.attachmentSizeBytes))
                                                }
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentColor.copy(alpha = 0.72f)
                                        )
                                    }
                                }
                            }
                            if (hasCaptionText) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(text = message.plaintext, style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        ChatMessageType.TEXT -> {
                            Text(
                                text = message.plaintext,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                if (!isPureEdgeToEdgeMedia) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier
                            .align(Alignment.End)
                            .then(
                                if (isBorderlessVisualMedia) {
                                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        if (!message.deletedForEveryone && message.encryptionMode == ChatCryptoManager.MODE_PASSPHRASE) {
                            Icon(
                                imageVector = Icons.Filled.Key,
                                contentDescription = null,
                                tint = contentColor.copy(alpha = 0.65f),
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = 0.68f)
                        )
                        if (message.isMine && !message.deletedForEveryone) {
                            Spacer(modifier = Modifier.width(4.dp))
                            val tickIcon = when (message.deliveryStatus) {
                                MessageDeliveryStatus.DELIVERED,
                                MessageDeliveryStatus.READ -> Icons.Filled.DoneAll
                                MessageDeliveryStatus.SENDING,
                                MessageDeliveryStatus.SENT -> Icons.Filled.Done
                            }
                            val tickTint = when (message.deliveryStatus) {
                                MessageDeliveryStatus.READ -> Color(0xFF38BDF8)
                                else -> contentColor.copy(alpha = 0.68f)
                            }
                            val tickDesc = when (message.deliveryStatus) {
                                MessageDeliveryStatus.READ -> "Read"
                                MessageDeliveryStatus.DELIVERED -> "Delivered"
                                MessageDeliveryStatus.SENT -> "Sent"
                                MessageDeliveryStatus.SENDING -> "Sending"
                            }
                            Icon(
                                imageVector = tickIcon,
                                contentDescription = tickDesc,
                                tint = tickTint,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
            }
            }

            // Emoji Reaction Badges anchored cleanly under the bubble
            if (!message.deletedForEveryone && message.reactions.isNotEmpty()) {
                val grouped = remember(message.reactions) {
                    message.reactions.values
                        .filter { it.isNotBlank() }
                        .groupingBy { it }
                        .eachCount()
                        .entries
                        .toList()
                }
                if (grouped.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .padding(horizontal = 10.dp)
                            .offset(y = (-4).dp)
                    ) {
                        grouped.forEach { (emoji, count) ->
                            val isMyReaction = message.reactions[currentUserId] == emoji
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (isMyReaction) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (isMyReaction) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                                    }
                                ),
                                shadowElevation = 1.dp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { onTapReaction(emoji) }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(text = emoji, fontSize = 13.sp)
                                    if (count > 1) {
                                        Text(
                                            text = "$count",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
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

/**
 * WhatsApp-style outgoing borderless media bubble shown while encrypting & uploading media.
 * Displays a circular upload progress ring with exact percentage and a centered Cancel (X) button.
 */
@Composable
private fun PendingMediaUploadBubble(
    upload: PendingMediaUpload,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val pct = upload.progressPercent.coerceIn(0, 100)
    val animatedProgress by animateFloatAsState(
        targetValue = pct / 100f,
        animationSpec = tween(durationMillis = 220),
        label = "media_upload_progress"
    )
    val timeText = remember(upload.timestampMillis) {
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(upload.timestampMillis))
    }

    Row(
        horizontalArrangement = Arrangement.End,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .testTag("pending_upload_${upload.id}")
    ) {
        when (upload.messageType) {
            ChatMessageType.IMAGE, ChatMessageType.VIDEO -> {
                val videoThumb by produceState<Bitmap?>(
                    initialValue = null,
                    key1 = upload.localUri,
                    key2 = upload.messageType
                ) {
                    value = if (upload.messageType == ChatMessageType.VIDEO && upload.localUri != null) {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val mmr = MediaMetadataRetriever()
                                try {
                                    mmr.setDataSource(context, upload.localUri)
                                    mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                } finally {
                                    runCatching { mmr.release() }
                                }
                            }.getOrNull()
                        }
                    } else {
                        null
                    }
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(CHAT_MEDIA_CARD_WIDTH)
                        .aspectRatio(CHAT_MEDIA_CARD_RATIO)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                ) {
                    if (upload.messageType == ChatMessageType.IMAGE && upload.localUri != null) {
                        val pendingSettings = LocalAppSettings.current
                        val pendingMaxPx = MediaResolutionPolicy.imagePreviewMaxPx(pendingSettings.mediaDisplayResolution)
                        val uploadImageReq = remember(upload.localUri, pendingMaxPx) {
                            ImageRequest.Builder(context)
                                .data(upload.localUri)
                                .size(pendingMaxPx)
                                .precision(Precision.INEXACT)
                                .build()
                        }
                        AsyncImage(
                            model = uploadImageReq,
                            contentDescription = upload.fileName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (videoThumb != null) {
                        Image(
                            bitmap = videoThumb!!.asImageBitmap(),
                            contentDescription = upload.fileName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    // Subtle dim overlay so circular progress + cancel icon are crystal clear
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.34f))
                    )
                    // WhatsApp-style circular progress ring + Cancel (X) + percentage
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.64f))
                                .clickable(onClick = onCancel)
                                .testTag("cancel_upload_${upload.id}")
                        ) {
                            CircularProgressIndicator(
                                progress = { animatedProgress },
                                color = Color.White,
                                trackColor = Color.White.copy(alpha = 0.25f),
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(50.dp)
                            )
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Cancel upload",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Surface(
                            color = Color.Black.copy(alpha = 0.62f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "$pct%",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Surface(
                        color = Color.Black.copy(alpha = 0.52f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(7.dp)
                    ) {
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            else -> {
                // Document or Audio pending upload bubble (borderless, circular progress + % + Cancel X)
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.widthIn(min = 210.dp, max = 290.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f))
                                .clickable(onClick = onCancel)
                                .testTag("cancel_upload_${upload.id}")
                        ) {
                            CircularProgressIndicator(
                                progress = { animatedProgress },
                                color = Color.White,
                                trackColor = Color.White.copy(alpha = 0.25f),
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(44.dp)
                            )
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Cancel upload",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = upload.fileName.ifBlank {
                                    if (upload.messageType == ChatMessageType.AUDIO) "Voice note" else "Document"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    append("$pct%")
                                    if (upload.sizeBytes > 0L) {
                                        append(" • ${MediaAttachmentHelper.formatByteSize(upload.sizeBytes)}")
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                            )
                        }
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.68f)
                        )
                    }
                }
            }
        }
    }
}

private fun readNaturalImageAspectRatio(file: File): Float? {
    return runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        val rawW = opts.outWidth
        val rawH = opts.outHeight
        if (rawW <= 0 || rawH <= 0) return@runCatching null
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val rotated = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        val w = if (rotated) rawH else rawW
        val h = if (rotated) rawW else rawH
        val ratio = w.toFloat() / h.toFloat()
        if (ratio.isFinite() && ratio > 0.1f) ratio else null
    }.getOrNull()
}

private fun extractVideoThumbnailAndRatio(
    file: File,
    maxDimensionPx: Int = 720
): Pair<Bitmap?, Float>? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val rawFrame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        val frame = if (rawFrame != null && maxDimensionPx > 0) {
            val longest = maxOf(rawFrame.width, rawFrame.height)
            if (longest > maxDimensionPx) {
                val scale = maxDimensionPx.toFloat() / longest.toFloat()
                val targetW = (rawFrame.width * scale).roundToInt().coerceAtLeast(1)
                val targetH = (rawFrame.height * scale).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(rawFrame, targetW, targetH, true)
                if (scaled !== rawFrame) rawFrame.recycle()
                scaled
            } else {
                rawFrame
            }
        } else {
            rawFrame
        }
        val w = if (rotation == 90 || rotation == 270) rawH else rawW
        val h = if (rotation == 90 || rotation == 270) rawW else rawH
        val ratio = when {
            w > 0 && h > 0 -> w.toFloat() / h.toFloat()
            frame != null && frame.width > 0 && frame.height > 0 -> frame.width.toFloat() / frame.height.toFloat()
            else -> 16f / 9f
        }
        frame to (if (ratio.isFinite() && ratio > 0.1f) ratio else 16f / 9f)
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}


package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.example.friends.ChatCryptoManager
import com.example.friends.ChatMessageType
import com.example.friends.DecryptedChatMessage
import com.example.friends.FriendRecord
import com.example.friends.MediaAttachmentHelper
import com.example.friends.PreparedMediaPayload
import com.example.friends.UserPresence
import com.example.friends.VoiceNoteRecorder
import com.example.security.SecurityHardeningHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private tailrec fun Context.findChatActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findChatActivity()
    else -> null
}

@Composable
fun EncryptedChatScreen(
    chatState: EncryptedChatUiState,
    friendPresence: UserPresence?,
    onBack: () -> Unit,
    onRenameFriend: (String) -> Unit,
    onClearFriendNickname: () -> Unit,
    onSendMessage: (String) -> Unit,
    onSendMediaAttachment: (ChatMessageType, Uri, String) -> Unit,
    onSendVoiceNote: (PreparedMediaPayload) -> Unit,
    onDecryptAttachmentFile: suspend (DecryptedChatMessage) -> Result<File>,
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
    var showDeleteSelectedDialog by remember { mutableStateOf(false) }
    var showBlockFriendDialog by remember { mutableStateOf(false) }

    val selectedMessages = remember(chatState.messages, selectedMessageIds) {
        chatState.messages.filter { it.id in selectedMessageIds }
    }
    val isSelectionMode = selectedMessages.isNotEmpty()

    BackHandler {
        if (isSelectionMode) {
            selectedMessageIds = emptySet()
        } else {
            onBack()
        }
    }

    var draft by remember { mutableStateOf("") }
    var showPassphraseDialog by remember { mutableStateOf(false) }
    var showFriendProfileDialog by remember { mutableStateOf(false) }
    var showFullscreenFriendAvatar by remember { mutableStateOf(false) }
    var showAttachDialog by remember { mutableStateOf(false) }
    var fullscreenImageFile by remember { mutableStateOf<Pair<String, File>?>(null) }
    var fullscreenVideoFile by remember { mutableStateOf<Pair<String, File>?>(null) }
    var localFeedback by remember { mutableStateOf<String?>(null) }

    // Decrypted attachment cache per messageId
    val decryptedFiles = remember(chatState.chatId) { mutableStateMapOf<String, File>() }
    val loadingAttachmentIds = remember(chatState.chatId) { mutableStateMapOf<String, Boolean>() }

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
            if (recordingSeconds >= 120) {
                voiceRecorder.stopAndBuildPayload()
                    .onSuccess { onSendVoiceNote(it) }
                    .onFailure { localFeedback = it.localizedMessage }
                isRecordingVoice = false
                break
            }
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

    var pendingSaveFile by remember { mutableStateOf<File?>(null) }
    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val src = pendingSaveFile
        pendingSaveFile = null
        if (src != null && destUri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            src.inputStream().use { inp -> inp.copyTo(out) }
                        } ?: error("Cannot write to destination")
                    }
                }
                localFeedback = if (res.isSuccess) "Saved file to device" else "Couldn't save file"
            }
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

    val ensureDecryptedFile: (DecryptedChatMessage, (File) -> Unit) -> Unit = { msg, onReady ->
        val cached = decryptedFiles[msg.id]
        if (cached != null && cached.exists()) {
            onReady(cached)
        } else {
            scope.launch {
                loadingAttachmentIds[msg.id] = true
                onDecryptAttachmentFile(msg)
                    .onSuccess { file ->
                        decryptedFiles[msg.id] = file
                        onReady(file)
                    }
                    .onFailure { err ->
                        localFeedback = err.localizedMessage ?: "Couldn't decrypt attachment"
                    }
                loadingAttachmentIds.remove(msg.id)
            }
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

    LaunchedEffect(chatState.messages.size, imeBottomPx) {
        if (chatState.messages.isNotEmpty()) {
            listState.scrollToItem(chatState.messages.lastIndex + 1)
        }
    }

    val isFriendOnline = friendPresence?.isCurrentlyOnline() == true
    val statusLine = when {
        isFriendOnline -> "Online • Encrypted"
        friendPresence != null && friendPresence.showOnlineStatus && friendPresence.lastSeenMillis > 0L ->
            "Last seen ${formatRelativeTime(friendPresence.lastSeenMillis)}"
        chatState.hasCustomPassphrase -> "Passphrase E2E"
        chatState.peerPublicKeyB64 != null -> "End-to-end encrypted"
        else -> "Syncing key…"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 760.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .imePadding()
    ) {
        // Top Bar — switches to the exact same WhatsApp-style Delete & Block contextual bar when selecting
        if (isSelectionMode) {
            WhatsAppSelectionTopBar(
                selectedCount = selectedMessages.size,
                onClearSelection = { selectedMessageIds = emptySet() },
                onDeleteClick = { showDeleteSelectedDialog = true },
                onBlockClick = { showBlockFriendDialog = true },
                deleteTag = "chat_selection_delete_button",
                blockTag = "chat_selection_block_button"
            )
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
                            .clickable { showFriendProfileDialog = true }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("chat_header_profile_button")
                    ) {
                        UserAvatar(
                            name = displayedFriendName,
                            avatarBase64 = friendPresence?.avatarBase64,
                            size = 42.dp,
                            isOnline = isFriendOnline
                        )

                        Spacer(modifier = Modifier.width(10.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displayedFriendName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Lock,
                                    contentDescription = null,
                                    tint = if (isFriendOnline) Color(0xFF16A34A) else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = statusLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isFriendOnline) Color(0xFF16A34A) else MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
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

        if (chatState.sendingProgressText != null) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(text = chatState.sendingProgressText, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // Scrollable Messages Canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            if (chatState.isLoadingKey) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item(key = "e2e_banner") {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.widthIn(max = 320.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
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
                            }
                        }
                    }

                    if (chatState.messages.isEmpty()) {
                        item(key = "chat_empty") {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 40.dp)
                            ) {
                                Text(
                                    text = "Say hello or share encrypted audio, video, or DOCX files with $displayedFriendName",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 24.dp)
                                )
                            }
                        }
                    } else {
                        items(chatState.messages, key = { it.id }) { msg ->
                            // Auto-decrypt inline images for instant thumbnail preview
                            LaunchedEffect(msg.id, msg.messageType, msg.deletedForEveryone) {
                                if (!msg.deletedForEveryone &&
                                    msg.messageType == ChatMessageType.IMAGE &&
                                    msg.hasAttachment &&
                                    decryptedFiles[msg.id] == null &&
                                    loadingAttachmentIds[msg.id] != true
                                ) {
                                    loadingAttachmentIds[msg.id] = true
                                    onDecryptAttachmentFile(msg).onSuccess { file ->
                                        decryptedFiles[msg.id] = file
                                    }
                                    loadingAttachmentIds.remove(msg.id)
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
                            WhatsAppMessageBubble(
                                message = msg,
                                decryptedFile = decryptedFiles[msg.id],
                                isLoadingAttachment = loadingAttachmentIds[msg.id] == true,
                                isPlayingAudio = playingAudioMsgId == msg.id,
                                isSelected = isSelected,
                                isSelectionMode = isSelectionMode,
                                onToggleSelect = toggleSelect,
                                onOpenImage = { file ->
                                    if (isSelectionMode) {
                                        toggleSelect()
                                    } else {
                                        fullscreenImageFile = (msg.attachmentName ?: "Photo") to file
                                    }
                                },
                                onPlayVideo = {
                                    if (isSelectionMode) {
                                        toggleSelect()
                                    } else {
                                        ensureDecryptedFile(msg) { file ->
                                            fullscreenVideoFile = (msg.attachmentName ?: "Video") to file
                                        }
                                    }
                                },
                                onToggleAudio = {
                                    if (isSelectionMode) {
                                        toggleSelect()
                                    } else {
                                        toggleAudioPlayback(msg)
                                    }
                                },
                                onOpenDocument = {
                                    if (isSelectionMode) {
                                        toggleSelect()
                                    } else {
                                        ensureDecryptedFile(msg) { file ->
                                            runCatching {
                                                val intent = MediaAttachmentHelper.buildOpenDocumentIntent(
                                                    context = context,
                                                    file = file,
                                                    mimeType = msg.attachmentMimeType ?: "*/*"
                                                )
                                                context.startActivity(intent)
                                            }.onFailure {
                                                localFeedback = "No viewer app found. Tap Save to export the file."
                                            }
                                        }
                                    }
                                },
                                onSaveDocument = {
                                    if (isSelectionMode) {
                                        toggleSelect()
                                    } else {
                                        ensureDecryptedFile(msg) { file ->
                                            pendingSaveFile = file
                                            saveDocumentLauncher.launch(msg.attachmentName ?: "document.docx")
                                        }
                                    }
                                }
                            )
                        }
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
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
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
                            onClick = { showAttachDialog = true },
                            enabled = !chatState.isSending,
                            modifier = Modifier.testTag("chat_attach_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AttachFile,
                                contentDescription = "Attach photo, video, audio, or DOCX",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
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
                                onValueChange = { if (it.length <= 1000) draft = it },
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
                            onSendMessage(toSend)
                            draft = ""
                        } else {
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
                    enabled = !chatState.isSending,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag(if (hasText) "chat_send_button" else "chat_mic_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (chatState.isSending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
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

    // Attachment Picker Dialog (Photo, Video, Audio, Voice Note, Document / DOCX)
    if (showAttachDialog) {
        AlertDialog(
            onDismissRequest = { showAttachDialog = false },
            title = { Text("Share Encrypted File") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Files up to 3.8 MB are end-to-end encrypted before uploading.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    AttachOptionRow(
                        icon = Icons.Filled.Image,
                        title = "Photo",
                        subtitle = "Choose from Photo Picker",
                        testTag = "attach_photo_option"
                    ) {
                        showAttachDialog = false
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    AttachOptionRow(
                        icon = Icons.Filled.Videocam,
                        title = "Video",
                        subtitle = "Share short video clip",
                        testTag = "attach_video_option"
                    ) {
                        showAttachDialog = false
                        videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    }
                    AttachOptionRow(
                        icon = Icons.Filled.Audiotrack,
                        title = "Audio File",
                        subtitle = "MP3, M4A, WAV, OGG",
                        testTag = "attach_audio_option"
                    ) {
                        showAttachDialog = false
                        audioPicker.launch(arrayOf("audio/*"))
                    }
                    AttachOptionRow(
                        icon = Icons.Filled.Mic,
                        title = "Record Voice Note",
                        subtitle = "Record encrypted voice clip now",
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
                    AttachOptionRow(
                        icon = Icons.Filled.Description,
                        title = "Document / DOCX",
                        subtitle = "DOCX, DOC, PDF, TXT or any file",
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
            },
            confirmButton = {
                TextButton(onClick = { showAttachDialog = false }) { Text("Close") }
            }
        )
    }

    // Delete Selected Messages Dialog (Delete for Me / Delete for Everyone)
    if (showDeleteSelectedDialog && selectedMessages.isNotEmpty()) {
        val canDeleteAllForEveryone = selectedMessages.all { it.isMine && !it.deletedForEveryone }
        val count = selectedMessages.size
        AlertDialog(
            onDismissRequest = { showDeleteSelectedDialog = false },
            title = { Text(if (count == 1) "Delete Message?" else "Delete $count Messages?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                val ids = selectedMessages.map { it.id }
                                showDeleteSelectedDialog = false
                                selectedMessageIds = emptySet()
                                onDeleteMessagesForMe(ids)
                            }
                            .testTag("action_delete_for_me")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                            Column {
                                Text("Delete for me", style = MaterialTheme.typography.titleSmall)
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
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    val ids = selectedMessages.map { it.id }
                                    showDeleteSelectedDialog = false
                                    selectedMessageIds = emptySet()
                                    onDeleteMessagesForEveryone(ids)
                                }
                                .testTag("action_delete_for_everyone")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteForever,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                                Column {
                                    Text(
                                        text = "Delete for everyone",
                                        style = MaterialTheme.typography.titleSmall,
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
                }
            },
            confirmButton = {
                TextButton(onClick = { showDeleteSelectedDialog = false }) { Text("Cancel") }
            }
        )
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

    // Fullscreen Image Viewer Dialog
    fullscreenImageFile?.let { (title, file) ->
        Dialog(
            onDismissRequest = { fullscreenImageFile = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AsyncImage(
                    model = file,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .align(Alignment.TopCenter)
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { fullscreenImageFile = null }) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
                    }
                }
            }
        }
    }

    // Fullscreen Video Player Dialog with playback controls, Save & External Player fallback
    fullscreenVideoFile?.let { (title, file) ->
        var videoError by remember(file.absolutePath) { mutableStateOf<String?>(null) }
        var videoReady by remember(file.absolutePath) { mutableStateOf(false) }

        Dialog(
            onDismissRequest = { fullscreenVideoFile = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                if (videoError == null) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                val controller = MediaController(ctx)
                                controller.setAnchorView(this)
                                setMediaController(controller)
                                setVideoURI(Uri.fromFile(file))
                                setOnPreparedListener { mp ->
                                    videoReady = true
                                    mp.isLooping = true
                                    start()
                                }
                                setOnErrorListener { _, _, _ ->
                                    videoError = "Could not play this video codec inline. Save or open it with your device video player."
                                    true
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .align(Alignment.Center)
                    )
                    if (!videoReady) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    ) {
                        Text(
                            text = videoError.orEmpty(),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    runCatching {
                                        val intent = MediaAttachmentHelper.buildOpenDocumentIntent(
                                            context = context,
                                            file = file,
                                            mimeType = "video/*"
                                        )
                                        context.startActivity(intent)
                                    }.onFailure {
                                        localFeedback = "No video player app found. Tap Save to export."
                                    }
                                }
                            ) {
                                Text("Open Externally")
                            }
                            OutlinedButton(
                                onClick = {
                                    pendingSaveFile = file
                                    saveDocumentLauncher.launch(title)
                                }
                            ) {
                                Text("Save", color = Color.White)
                            }
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .align(Alignment.TopCenter)
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            pendingSaveFile = file
                            saveDocumentLauncher.launch(title)
                        }
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = "Save video", tint = Color.White)
                    }
                    IconButton(onClick = { fullscreenVideoFile = null }) {
                        Icon(Icons.Filled.Close, contentDescription = "Close video", tint = Color.White)
                    }
                }
            }
        }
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

    // In-Chat Friend Profile Viewer + Full-Screen Photo + Rename Chat Username (always showing their real profile name too)
    if (showFriendProfileDialog) {
        var renameInput by remember(friend.friendUid, displayedFriendName) { mutableStateOf(displayedFriendName) }
        var isEditingName by remember(friend.friendUid) { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showFriendProfileDialog = false },
            title = { Text("Contact Profile") },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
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
                            size = 112.dp,
                            isOnline = isFriendOnline
                        )
                    }
                    Text(
                        text = if (!friendPresence?.avatarBase64.isNullOrBlank()) {
                            "Tap photo to view full screen"
                        } else {
                            "Tap avatar to expand"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )

                    if (isEditingName) {
                        OutlinedTextField(
                            value = renameInput,
                            onValueChange = { if (it.length <= 60) renameInput = it },
                            label = { Text("Custom Chat Nickname") },
                            supportingText = {
                                Text("Their live profile name: $theirProfileName")
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("rename_friend_input")
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    renameInput = displayedFriendName
                                    isEditingName = false
                                },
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
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_friend_rename_button")
                            ) {
                                Text("Save")
                            }
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = displayedFriendName,
                                    style = MaterialTheme.typography.titleLarge,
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
                                    text = "Their profile name: $theirProfileName",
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

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Text(
                                text = "Their Profile Name: $theirProfileName",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Profile ID: ${friend.friendHandle}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = statusLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isFriendOnline) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Persistent ECDH P-256 end-to-end encryption active",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                showFriendProfileDialog = false
                                onStartAudioCall()
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Audio")
                        }
                        Button(
                            onClick = {
                                showFriendProfileDialog = false
                                onStartVideoCall()
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Video")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFriendProfileDialog = false }) { Text("Done") }
            }
        )
    }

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
private fun AttachOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WhatsAppMessageBubble(
    message: DecryptedChatMessage,
    decryptedFile: File?,
    isLoadingAttachment: Boolean,
    isPlayingAudio: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onToggleSelect: () -> Unit,
    onOpenImage: (File) -> Unit,
    onPlayVideo: () -> Unit,
    onToggleAudio: () -> Unit,
    onOpenDocument: () -> Unit,
    onSaveDocument: () -> Unit
) {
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
                onLongClick = onToggleSelect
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
        Surface(
            color = bubbleColor,
            contentColor = contentColor,
            shadowElevation = 0.5.dp,
            border = if (isSelected) {
                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            } else if (message.isMine && !message.deletedForEveryone) {
                null
            } else {
                BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            },
            shape = RoundedCornerShape(
                topStart = if (message.isMine) 16.dp else 4.dp,
                topEnd = if (message.isMine) 4.dp else 16.dp,
                bottomStart = 16.dp,
                bottomEnd = 16.dp
            ),
            modifier = Modifier
                .widthIn(min = 96.dp, max = 304.dp)
                .combinedClickable(
                    onClick = { if (isSelectionMode) onToggleSelect() },
                    onLongClick = onToggleSelect
                )
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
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
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(180.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.Black.copy(alpha = 0.14f))
                                    .clickable {
                                        if (decryptedFile != null) onOpenImage(decryptedFile)
                                    }
                            ) {
                                when {
                                    decryptedFile != null -> {
                                        AsyncImage(
                                            model = decryptedFile,
                                            contentDescription = message.attachmentName ?: "Encrypted photo",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    isLoadingAttachment -> {
                                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                    }
                                    else -> {
                                        Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(34.dp))
                                    }
                                }
                            }
                            if (message.plaintext.isNotBlank() && message.plaintext != "Photo") {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(text = message.plaintext, style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        ChatMessageType.VIDEO -> {
                            Surface(
                                color = Color.Black.copy(alpha = 0.78f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClick = onPlayVideo)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                    ) {
                                        if (isLoadingAttachment) {
                                            CircularProgressIndicator(
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Filled.PlayArrow,
                                                contentDescription = "Play video",
                                                tint = MaterialTheme.colorScheme.onPrimary
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = message.attachmentName ?: "Encrypted Video",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                append("Tap to decrypt & play")
                                                if (message.attachmentDurationSec > 0) {
                                                    append(" • ${MediaAttachmentHelper.formatSeconds(message.attachmentDurationSec)}")
                                                }
                                                if (message.attachmentSizeBytes > 0L) {
                                                    append(" • ${MediaAttachmentHelper.formatByteSize(message.attachmentSizeBytes)}")
                                                }
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White.copy(alpha = 0.78f)
                                        )
                                    }
                                }
                            }
                            if (message.plaintext.isNotBlank() && message.plaintext != "Video") {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(text = message.plaintext, style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        ChatMessageType.AUDIO -> {
                            Surface(
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    IconButton(
                                        onClick = onToggleAudio,
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                    ) {
                                        if (isLoadingAttachment) {
                                            CircularProgressIndicator(
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp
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
                                                append(if (isPlayingAudio) "Playing…" else "Encrypted audio")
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
                            }
                            if (message.plaintext.isNotBlank() && message.plaintext != "Audio") {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(text = message.plaintext, style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        ChatMessageType.DOCUMENT -> {
                            Surface(
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                                        ) {
                                            if (isLoadingAttachment) {
                                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Filled.Description,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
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
                                                text = MediaAttachmentHelper.formatByteSize(message.attachmentSizeBytes),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = contentColor.copy(alpha = 0.7f)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                    HorizontalDivider(color = contentColor.copy(alpha = 0.12f))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(top = 6.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = onOpenDocument,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Open", style = MaterialTheme.typography.labelSmall)
                                        }
                                        OutlinedButton(
                                            onClick = onSaveDocument,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Save", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                            if (message.plaintext.isNotBlank() && message.plaintext != message.attachmentName) {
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

                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.align(Alignment.End)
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
                        Icon(
                            imageVector = Icons.Filled.DoneAll,
                            contentDescription = "Sent",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
}

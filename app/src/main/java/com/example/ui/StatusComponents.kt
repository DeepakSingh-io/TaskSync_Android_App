package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.example.friends.FriendRecord
import com.example.friends.FriendStatus
import com.example.friends.MediaAttachmentHelper
import com.example.friends.PreparedMediaPayload
import com.example.friends.StatusBgColor
import com.example.friends.StatusInteraction
import com.example.friends.StatusMediaType
import com.example.friends.UserPresence
import com.example.friends.VoiceNoteRecorder
import kotlinx.coroutines.delay

fun statusBackgroundColors(color: StatusBgColor): Pair<Color, Color> = when (color) {
    StatusBgColor.TEAL -> Color(0xFF0F766E) to Color(0xFF0B4F4A)
    StatusBgColor.NAVY -> Color(0xFF1E3A8A) to Color(0xFF0F172A)
    StatusBgColor.EMERALD -> Color(0xFF047857) to Color(0xFF064E3B)
    StatusBgColor.CORAL -> Color(0xFFE11D48) to Color(0xFF881337)
    StatusBgColor.INDIGO -> Color(0xFF4F46E5) to Color(0xFF312E81)
    StatusBgColor.AMBER -> Color(0xFFD97706) to Color(0xFF92400E)
}

fun formatRelativeTime(timestampMillis: Long): String {
    val diffMs = (System.currentTimeMillis() - timestampMillis).coerceAtLeast(0L)
    val minutes = diffMs / 60_000L
    val hours = minutes / 60L
    return when {
        minutes < 1 -> "Just now"
        minutes < 60 -> "${minutes}m ago"
        hours < 24 -> "${hours}h ago"
        else -> "Today"
    }
}

fun statusSummaryPreview(status: FriendStatus): String {
    val caption = status.text.trim()
    return when (status.mediaTypeEnum) {
        StatusMediaType.IMAGE -> if (caption.isNotEmpty()) "📷 $caption" else "📷 Photo status"
        StatusMediaType.VIDEO -> if (caption.isNotEmpty()) "🎬 $caption" else "🎬 Video status"
        StatusMediaType.AUDIO -> if (caption.isNotEmpty()) "🎵 $caption" else "🎵 Audio status"
        StatusMediaType.TEXT -> caption
    }
}

@Composable
fun StatusTabContent(
    currentUserId: String,
    myName: String,
    myAvatarBase64: String?,
    friendsByUid: Map<String, FriendRecord>,
    presences: Map<String, UserPresence>,
    statuses: List<FriendStatus>,
    seenStatusIds: Set<String>,
    myStatusInteractions: Map<String, List<StatusInteraction>>,
    isPostingStatus: Boolean,
    onOpenCreateStatus: () -> Unit,
    onViewStatuses: (List<FriendStatus>, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val myStatuses = remember(statuses, currentUserId) {
        statuses.filter { it.authorUid == currentUserId }
    }
    val myTotalUniqueViews = remember(myStatuses, myStatusInteractions) {
        myStatuses.flatMap { st -> myStatusInteractions[st.id].orEmpty() }
            .map { it.viewerUid }
            .distinct()
            .size
    }
    val myTotalLikes = remember(myStatuses, myStatusInteractions) {
        myStatuses.sumOf { st -> myStatusInteractions[st.id].orEmpty().count { it.liked } }
    }

    val friendStatuses = remember(statuses, currentUserId) {
        statuses.filter { it.authorUid != currentUserId }
    }
    val totalNewStatusCount = remember(friendStatuses, seenStatusIds) {
        friendStatuses.count { it.id !in seenStatusIds }
    }
    val friendGroups = remember(friendStatuses, seenStatusIds) {
        friendStatuses
            .groupBy { it.authorUid }
            .values
            .map { list -> list.sortedBy { it.createdAtMillis } }
            .sortedByDescending { group -> group.maxOfOrNull { it.createdAtMillis } ?: 0L }
    }
    val newFriendGroups = remember(friendGroups, seenStatusIds) {
        friendGroups.filter { group -> group.any { it.id !in seenStatusIds } }
    }
    val viewedFriendGroups = remember(friendGroups, seenStatusIds) {
        friendGroups.filter { group -> group.all { it.id in seenStatusIds } }
    }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxSize()
    ) {
        if (isPostingStatus) {
            item(key = "posting_status_banner") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Uploading your 24-hour status…",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }

        // My Status Card
        item(key = "my_status_card") {
            val latestMine = myStatuses.firstOrNull()
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(
                    1.dp,
                    if (myStatuses.isNotEmpty()) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                ),
                tonalElevation = 1.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable {
                        if (myStatuses.isNotEmpty()) onViewStatuses(myStatuses.sortedBy { it.createdAtMillis }, 0)
                        else onOpenCreateStatus()
                    }
                    .testTag("my_status_row")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(14.dp)
                ) {
                    Box(modifier = Modifier.size(56.dp)) {
                        UserAvatar(
                            name = myName,
                            avatarBase64 = myAvatarBase64,
                            size = 54.dp,
                            hasActiveStatusRing = myStatuses.isNotEmpty()
                        )
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(22.dp)
                                .align(Alignment.BottomEnd)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .border(2.dp, MaterialTheme.colorScheme.surfaceContainerLow, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "Add status",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "My Status",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (latestMine != null) {
                                "${myStatuses.size} active • ${statusSummaryPreview(latestMine)}"
                            } else {
                                "Tap to share Text, Photo, Video, or Audio (24h)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (myStatuses.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(top = 2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Visibility,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = if (myTotalUniqueViews == 1) "1 view" else "$myTotalUniqueViews views",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                if (myTotalLikes > 0) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Favorite,
                                            contentDescription = null,
                                            tint = Color(0xFFFF3B5C),
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = if (myTotalLikes == 1) "1 like" else "$myTotalLikes likes",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFFF3B5C),
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier.size(40.dp)
                    ) {
                        IconButton(
                            onClick = onOpenCreateStatus,
                            modifier = Modifier.testTag("add_status_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = "New status",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        // New Updates Section Header (counts NEW unseen statuses, NOT number of people!)
        item(key = "new_updates_header") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text(
                    text = if (totalNewStatusCount > 0) "New Statuses" else "Chat Updates",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (totalNewStatusCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "$totalNewStatusCount new",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        if (friendGroups.isEmpty()) {
            item(key = "no_friend_statuses") {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp)
                ) {
                    Text(
                        text = "No active chat statuses right now. Share Text, Photo, Video, or Audio updates that disappear automatically after 24 hours.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            if (newFriendGroups.isNotEmpty()) {
                items(newFriendGroups, key = { "new_${it.first().authorUid}" }) { group ->
                    val latest = group.last()
                    val unseenCount = group.count { it.id !in seenStatusIds }
                    val firstUnseenIndex = group.indexOfFirst { it.id !in seenStatusIds }.coerceAtLeast(0)
                    val peerPresence = presences[latest.authorUid]
                    val resolvedName = friendsByUid[latest.authorUid]?.resolvedDisplayName(peerPresence)
                        ?: peerPresence?.displayName?.takeIf { it.isNotBlank() }
                        ?: latest.authorName

                    FriendStatusListCard(
                        displayName = resolvedName,
                        avatarBase64 = peerPresence?.avatarBase64,
                        isOnline = peerPresence?.isCurrentlyOnline() == true,
                        previewText = statusSummaryPreview(latest),
                        timestampText = formatRelativeTime(latest.createdAtMillis),
                        totalCount = group.size,
                        unseenCount = unseenCount,
                        onClick = { onViewStatuses(group, firstUnseenIndex) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 680.dp)
                            .testTag("friend_status_${latest.authorHandle}")
                    )
                }
            }

            if (viewedFriendGroups.isNotEmpty()) {
                item(key = "viewed_updates_header") {
                    Text(
                        text = "Viewed Updates",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 680.dp)
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }
                items(viewedFriendGroups, key = { "viewed_${it.first().authorUid}" }) { group ->
                    val latest = group.last()
                    val peerPresence = presences[latest.authorUid]
                    val resolvedName = friendsByUid[latest.authorUid]?.resolvedDisplayName(peerPresence)
                        ?: peerPresence?.displayName?.takeIf { it.isNotBlank() }
                        ?: latest.authorName

                    FriendStatusListCard(
                        displayName = resolvedName,
                        avatarBase64 = peerPresence?.avatarBase64,
                        isOnline = peerPresence?.isCurrentlyOnline() == true,
                        previewText = statusSummaryPreview(latest),
                        timestampText = formatRelativeTime(latest.createdAtMillis),
                        totalCount = group.size,
                        unseenCount = 0,
                        onClick = { onViewStatuses(group, 0) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 680.dp)
                            .testTag("friend_status_${latest.authorHandle}")
                    )
                }
            }
        }

        item(key = "status_bottom_spacer") {
            Spacer(modifier = Modifier.height(76.dp))
        }
    }
}

@Composable
private fun FriendStatusListCard(
    displayName: String,
    avatarBase64: String?,
    isOnline: Boolean,
    previewText: String,
    timestampText: String,
    totalCount: Int,
    unseenCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasUnseen = unseenCount > 0
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (hasUnseen) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
            }
        ),
        tonalElevation = if (hasUnseen) 1.dp else 0.dp,
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(14.dp)
        ) {
            UserAvatar(
                name = displayName,
                avatarBase64 = avatarBase64,
                size = 54.dp,
                isOnline = isOnline,
                hasActiveStatusRing = true,
                statusRingColor = if (hasUnseen) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                }
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (hasUnseen) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = timestampText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasUnseen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    if (hasUnseen) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "$unseenCount new",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        if (totalCount > unseenCount) {
                            Text(
                                text = "• $totalCount total",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Text(
                            text = if (totalCount == 1) "Viewed • 1 update" else "Viewed • $totalCount updates",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CreateStatusDialog(
    onDismiss: () -> Unit,
    onPostMediaStatus: (
        mediaType: StatusMediaType,
        caption: String,
        bgColor: StatusBgColor,
        moodEmoji: String,
        mediaUri: Uri?,
        preparedAudio: PreparedMediaPayload?
    ) -> Unit
) {
    val context = LocalContext.current
    var selectedType by remember { mutableStateOf(StatusMediaType.TEXT) }
    var caption by remember { mutableStateOf("") }
    var selectedColor by remember { mutableStateOf(StatusBgColor.TEAL) }
    var selectedEmoji by remember { mutableStateOf("✨") }
    var pickedMediaUri by remember { mutableStateOf<Uri?>(null) }
    var recordedAudioPayload by remember { mutableStateOf<PreparedMediaPayload?>(null) }
    var isRecordingAudio by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var localError by remember { mutableStateOf<String?>(null) }

    val voiceRecorder = remember(context) { VoiceNoteRecorder(context) }

    DisposableEffect(voiceRecorder) {
        onDispose { voiceRecorder.stopAndDiscard() }
    }

    LaunchedEffect(isRecordingAudio) {
        if (!isRecordingAudio) {
            recordingSeconds = 0
            return@LaunchedEffect
        }
        while (true) {
            delay(1000L)
            recordingSeconds += 1
            if (recordingSeconds >= 60) {
                voiceRecorder.stopAndBuildPayload()
                    .onSuccess { payload ->
                        recordedAudioPayload = payload
                        pickedMediaUri = null
                    }
                    .onFailure { localError = it.localizedMessage }
                isRecordingAudio = false
                break
            }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pickedMediaUri = uri
            recordedAudioPayload = null
            localError = null
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pickedMediaUri = uri
            recordedAudioPayload = null
            localError = null
        }
    }

    val audioFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pickedMediaUri = uri
            recordedAudioPayload = null
            localError = null
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceRecorder.startRecording()
                .onSuccess {
                    isRecordingAudio = true
                    recordedAudioPayload = null
                    pickedMediaUri = null
                    localError = null
                }
                .onFailure { localError = it.localizedMessage ?: "Couldn't start mic recording" }
        } else {
            localError = "Microphone permission is required to record an audio status."
        }
    }

    val emojis = listOf("✨", "🚀", "🎯", "☕", "🔥", "💡", "🎵", "🌴")
    val previewColors = statusBackgroundColors(selectedColor)

    val canPost = when (selectedType) {
        StatusMediaType.TEXT -> caption.trim().isNotEmpty()
        StatusMediaType.IMAGE, StatusMediaType.VIDEO -> pickedMediaUri != null
        StatusMediaType.AUDIO -> !isRecordingAudio && (pickedMediaUri != null || recordedAudioPayload != null)
    }

    AlertDialog(
        onDismissRequest = {
            voiceRecorder.stopAndDiscard()
            onDismiss()
        },
        title = { Text("New 24-Hour Status") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                // Status Mode Selector: Text | Photo | Video | Audio
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    val modes = listOf(
                        Triple(StatusMediaType.TEXT, "Text", Icons.Filled.TextFields),
                        Triple(StatusMediaType.IMAGE, "Photo", Icons.Filled.Image),
                        Triple(StatusMediaType.VIDEO, "Video", Icons.Filled.Videocam),
                        Triple(StatusMediaType.AUDIO, "Audio", Icons.Filled.Audiotrack)
                    )
                    modes.forEach { (type, label, icon) ->
                        FilterChip(
                            selected = selectedType == type,
                            onClick = {
                                if (isRecordingAudio) {
                                    voiceRecorder.stopAndDiscard()
                                    isRecordingAudio = false
                                }
                                selectedType = type
                                pickedMediaUri = null
                                recordedAudioPayload = null
                                localError = null
                            },
                            leadingIcon = {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text(label) },
                            modifier = Modifier.testTag("status_mode_${type.name.lowercase()}")
                        )
                    }
                }

                // Live Preview / Media Picker Panel
                when (selectedType) {
                    StatusMediaType.TEXT -> {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(126.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Brush.linearGradient(listOf(previewColors.first, previewColors.second)))
                                .padding(16.dp)
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (selectedEmoji.isNotBlank()) {
                                    Text(text = selectedEmoji, fontSize = 28.sp)
                                }
                                Text(
                                    text = caption.ifBlank { "What's on your mind?" },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White.copy(alpha = if (caption.isBlank()) 0.65f else 1f),
                                    textAlign = TextAlign.Center,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    StatusMediaType.IMAGE -> {
                        if (pickedMediaUri != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(170.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.Black)
                            ) {
                                AsyncImage(
                                    model = pickedMediaUri,
                                    contentDescription = "Selected photo status",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("status_pick_photo_button")
                        ) {
                            Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (pickedMediaUri == null) "Choose Photo" else "Change Photo")
                        }
                    }

                    StatusMediaType.VIDEO -> {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Videocam,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = if (pickedMediaUri != null) {
                                        "Video clip selected (ready to share)"
                                    } else {
                                        "Pick a short video clip (up to 3.8 MB)"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                videoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                )
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("status_pick_video_button")
                        ) {
                            Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (pickedMediaUri == null) "Choose Video" else "Change Video")
                        }
                    }

                    StatusMediaType.AUDIO -> {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(100.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Brush.linearGradient(listOf(previewColors.first, previewColors.second)))
                                .padding(12.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(30.dp)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = when {
                                        isRecordingAudio -> "Recording voice… ${MediaAttachmentHelper.formatSeconds(recordingSeconds)}"
                                        recordedAudioPayload != null -> "Voice recorded (${MediaAttachmentHelper.formatSeconds(recordedAudioPayload!!.durationSec)})"
                                        pickedMediaUri != null -> "Audio file attached"
                                        else -> "Record voice or pick an audio clip"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    if (isRecordingAudio) {
                                        voiceRecorder.stopAndBuildPayload()
                                            .onSuccess { payload ->
                                                recordedAudioPayload = payload
                                                pickedMediaUri = null
                                            }
                                            .onFailure { localError = it.localizedMessage }
                                        isRecordingAudio = false
                                    } else {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (granted) {
                                            voiceRecorder.startRecording()
                                                .onSuccess {
                                                    isRecordingAudio = true
                                                    recordedAudioPayload = null
                                                    pickedMediaUri = null
                                                    localError = null
                                                }
                                                .onFailure { localError = it.localizedMessage }
                                        } else {
                                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("status_record_audio_button")
                            ) {
                                Icon(
                                    imageVector = if (isRecordingAudio) Icons.Filled.Stop else Icons.Filled.Mic,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isRecordingAudio) "Stop" else "Record")
                            }
                            OutlinedButton(
                                onClick = { audioFilePicker.launch(arrayOf("audio/*")) },
                                enabled = !isRecordingAudio,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("status_pick_audio_button")
                            ) {
                                Icon(Icons.Filled.Audiotrack, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Pick File")
                            }
                        }
                    }
                }

                if (localError != null) {
                    Text(
                        text = localError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                OutlinedTextField(
                    value = caption,
                    onValueChange = { if (it.length <= 300) caption = it },
                    label = {
                        Text(
                            if (selectedType == StatusMediaType.TEXT) {
                                "Status text (${caption.length}/300)"
                            } else {
                                "Caption (optional, ${caption.length}/300)"
                            }
                        )
                    },
                    minLines = 2,
                    maxLines = 3,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("status_text_input")
                )

                // Color presets for Text & Audio statuses
                if (selectedType == StatusMediaType.TEXT || selectedType == StatusMediaType.AUDIO) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        StatusBgColor.entries.forEach { preset ->
                            val c = statusBackgroundColors(preset).first
                            val isSelected = preset == selectedColor
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .border(
                                        width = if (isSelected) 3.dp else 1.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.White.copy(alpha = 0.5f),
                                        shape = CircleShape
                                    )
                                    .clickable { selectedColor = preset }
                            )
                        }
                    }
                }

                // Mood emoji strip
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    emojis.forEach { emoji ->
                        FilterChip(
                            selected = selectedEmoji == emoji,
                            onClick = { selectedEmoji = if (selectedEmoji == emoji) "" else emoji },
                            label = { Text(emoji) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onPostMediaStatus(
                        selectedType,
                        caption.trim(),
                        selectedColor,
                        selectedEmoji,
                        pickedMediaUri,
                        recordedAudioPayload
                    )
                    onDismiss()
                },
                enabled = canPost,
                modifier = Modifier.testTag("post_status_confirm_button")
            ) {
                Text("Post Status")
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    voiceRecorder.stopAndDiscard()
                    onDismiss()
                }
            ) {
                Text("Cancel")
            }
        }
    )
}


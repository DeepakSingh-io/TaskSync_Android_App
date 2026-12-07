package com.example.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import com.example.ui.theme.AccentAmber
import com.example.ui.theme.AccentCoral
import com.example.ui.theme.AccentEmerald
import com.example.ui.theme.AccentIndigo
import com.example.ui.theme.AccentTeal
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
    val seconds = (diffMs / 1000L).coerceAtLeast(1L)
    val minutes = seconds / 60L
    val hours = minutes / 60L
    val days = hours / 24L
    return when {
        seconds < 60L -> "${seconds}s ago"
        minutes < 60L -> "${minutes}m ago"
        hours < 24L -> "${hours}h ago"
        else -> "${days}d ago"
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

private data class StatusSuggestionItem(
    val emoji: String,
    val label: String,
    val text: String,
    val bgColor: StatusBgColor
)

private val CURATED_STATUS_SUGGESTIONS = listOf(
    StatusSuggestionItem("🚀", "Deep Focus", "Heads down shipping today — message if urgent!", StatusBgColor.INDIGO),
    StatusSuggestionItem("☕", "Coffee Break", "Stepping out for coffee, back in a few.", StatusBgColor.AMBER),
    StatusSuggestionItem("🎯", "Daily Win", "Wrapped up today's top priorities ahead of schedule.", StatusBgColor.TEAL),
    StatusSuggestionItem("✨", "Good Vibes", "Grateful for small wins and steady progress today.", StatusBgColor.EMERALD),
    StatusSuggestionItem("🎧", "In The Zone", "Headphones on, playlists up, getting things done.", StatusBgColor.NAVY),
    StatusSuggestionItem("🌴", "Unplugged", "Taking a short breather offline — catch up soon!", StatusBgColor.CORAL)
)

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
    val friendStatuses = remember(statuses, currentUserId) {
        statuses.filter { it.authorUid != currentUserId }
    }
    val orderedFriendGroups = remember(friendStatuses, seenStatusIds) {
        friendStatuses
            .groupBy { it.authorUid }
            .values
            .map { list -> list.sortedBy { it.createdAtMillis } }
            .sortedWith(
                compareByDescending<List<FriendStatus>> { group ->
                    group.any { it.id !in seenStatusIds }
                }.thenByDescending { group ->
                    group.maxOfOrNull { it.createdAtMillis } ?: 0L
                }
            )
    }

    LazyColumn(
        contentPadding = PaddingValues(vertical = 8.dp),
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
                        .padding(horizontal = 16.dp, vertical = 6.dp)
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

        // Account holder's My Status profile row (borderless, not in a card, with + badge on avatar)
        item(key = "my_status_profile_row") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .clickable {
                        if (myStatuses.isNotEmpty()) {
                            onViewStatuses(myStatuses.sortedBy { it.createdAtMillis }, 0)
                        } else {
                            onOpenCreateStatus()
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("my_status_row")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(58.dp)
                ) {
                    UserAvatar(
                        name = myName,
                        avatarBase64 = myAvatarBase64,
                        size = 54.dp,
                        hasActiveStatusRing = myStatuses.isNotEmpty()
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .border(2.dp, MaterialTheme.colorScheme.background, CircleShape)
                            .clickable(onClick = onOpenCreateStatus)
                            .testTag("my_status_add_badge")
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
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "My Status",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (myStatuses.isNotEmpty()) {
                            "${myStatuses.size} active"
                        } else {
                            "Tap to add status update"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Single clean section header: Status Updates
        item(key = "status_updates_header") {
            Text(
                text = "Status Updates",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        if (orderedFriendGroups.isEmpty()) {
            item(key = "no_friend_statuses") {
                Text(
                    text = "No status updates yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        } else {
            items(orderedFriendGroups, key = { "status_user_${it.first().authorUid}" }) { group ->
                val latest = group.last()
                val hasUnseen = group.any { it.id !in seenStatusIds }
                val startIndex = if (hasUnseen) {
                    group.indexOfFirst { it.id !in seenStatusIds }.coerceAtLeast(0)
                } else {
                    0
                }
                val peerPresence = presences[latest.authorUid]
                val resolvedName = friendsByUid[latest.authorUid]?.resolvedDisplayName(peerPresence)
                    ?: peerPresence?.displayName?.takeIf { it.isNotBlank() }
                    ?: latest.authorName

                FriendStatusProfileRow(
                    displayName = resolvedName,
                    avatarBase64 = peerPresence?.avatarBase64,
                    isOnline = peerPresence?.isCurrentlyOnline() == true,
                    timestampText = formatRelativeTime(latest.createdAtMillis),
                    hasUnseen = hasUnseen,
                    onClick = { onViewStatuses(group, startIndex) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp)
                        .testTag("friend_status_${latest.authorHandle}")
                )
            }
        }

        item(key = "status_bottom_spacer") {
            Spacer(modifier = Modifier.height(76.dp))
        }
    }
}

@Composable
private fun FriendStatusProfileRow(
    displayName: String,
    avatarBase64: String?,
    isOnline: Boolean,
    timestampText: String,
    hasUnseen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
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
            Text(
                text = displayName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (hasUnseen) FontWeight.Bold else FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = timestampText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private enum class StatusComposerStep {
    SHEET,
    TEXT_EDITOR,
    SUGGESTIONS,
    MEDIA_PREVIEW,
    AUDIO_COMPOSER
}

/**
 * WhatsApp-style Status Creator flow:
 * 1. Opens a rounded ModalBottomSheet with circular tiles: Gallery, Document, Suggestion, Text, Audio.
 * 2. Tapping Text opens a full-screen WhatsApp-style Text Status Editor.
 * 3. Tapping Gallery/Document/Suggestion/Audio opens the respective streamlined composer.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    var step by remember { mutableStateOf(StatusComposerStep.SHEET) }

    // Shared composer drafts
    var textDraft by remember { mutableStateOf("") }
    var textBgColor by remember { mutableStateOf(StatusBgColor.TEAL) }
    var textEmoji by remember { mutableStateOf("") }

    var pendingMediaType by remember { mutableStateOf(StatusMediaType.IMAGE) }
    var pendingMediaUri by remember { mutableStateOf<Uri?>(null) }

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
            pendingMediaType = if (mime.startsWith("video/", ignoreCase = true)) {
                StatusMediaType.VIDEO
            } else {
                StatusMediaType.IMAGE
            }
            pendingMediaUri = uri
            step = StatusComposerStep.MEDIA_PREVIEW
        } else {
            onDismiss()
        }
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
            when {
                mime.startsWith("image/", ignoreCase = true) -> {
                    pendingMediaType = StatusMediaType.IMAGE
                    pendingMediaUri = uri
                    step = StatusComposerStep.MEDIA_PREVIEW
                }
                mime.startsWith("video/", ignoreCase = true) -> {
                    pendingMediaType = StatusMediaType.VIDEO
                    pendingMediaUri = uri
                    step = StatusComposerStep.MEDIA_PREVIEW
                }
                mime.startsWith("audio/", ignoreCase = true) -> {
                    pendingMediaType = StatusMediaType.AUDIO
                    pendingMediaUri = uri
                    step = StatusComposerStep.AUDIO_COMPOSER
                }
                else -> {
                    val docSummary = extractDocumentStatusSnippet(context, uri)
                    textDraft = docSummary
                    textBgColor = StatusBgColor.NAVY
                    textEmoji = "📄"
                    step = StatusComposerStep.TEXT_EDITOR
                }
            }
        } else {
            onDismiss()
        }
    }

    when (step) {
        StatusComposerStep.SHEET -> {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = onDismiss,
                sheetState = sheetState,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                containerColor = MaterialTheme.colorScheme.surface,
                dragHandle = { BottomSheetDefaults.DragHandle() }
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 28.dp)
                        .testTag("status_create_bottom_sheet")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Create Status",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Visible for 24 hours",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Close create status",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Row 1: Two equal primary cards (Gallery & Text)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        StatusPrimaryCard(
                            icon = Icons.Filled.PhotoLibrary,
                            label = "Gallery",
                            subtitle = "Photos & videos",
                            accentColor = AccentIndigo,
                            testTag = "status_option_gallery",
                            onClick = {
                                galleryPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                        StatusPrimaryCard(
                            icon = Icons.Filled.TextFields,
                            label = "Text",
                            subtitle = "Styled card",
                            accentColor = AccentCoral,
                            testTag = "status_option_text",
                            onClick = {
                                textDraft = ""
                                textEmoji = ""
                                textBgColor = StatusBgColor.TEAL
                                step = StatusComposerStep.TEXT_EDITOR
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Row 2: Three evenly distributed cards (Audio, Document, Suggestion)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        StatusCompactCard(
                            icon = Icons.Filled.Mic,
                            label = "Audio",
                            accentColor = AccentEmerald,
                            testTag = "status_option_audio",
                            onClick = {
                                pendingMediaUri = null
                                step = StatusComposerStep.AUDIO_COMPOSER
                            },
                            modifier = Modifier.weight(1f)
                        )
                        StatusCompactCard(
                            icon = Icons.Filled.Description,
                            label = "Document",
                            accentColor = AccentTeal,
                            testTag = "status_option_document",
                            onClick = {
                                documentPicker.launch(arrayOf("*/*"))
                            },
                            modifier = Modifier.weight(1f)
                        )
                        StatusCompactCard(
                            icon = Icons.Filled.AutoAwesome,
                            label = "Suggestion",
                            accentColor = AccentAmber,
                            testTag = "status_option_suggestion",
                            onClick = {
                                step = StatusComposerStep.SUGGESTIONS
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        StatusComposerStep.SUGGESTIONS -> {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = onDismiss,
                sheetState = sheetState,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                containerColor = MaterialTheme.colorScheme.surface,
                dragHandle = { BottomSheetDefaults.DragHandle() }
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 28.dp)
                        .testTag("status_suggestions_sheet")
                ) {
                    Text(
                        text = "Status Suggestions",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Tap any idea to customize and post in the Text Status Editor",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    CURATED_STATUS_SUGGESTIONS.forEach { suggestion ->
                        val colors = statusBackgroundColors(suggestion.bgColor)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Brush.horizontalGradient(listOf(colors.first, colors.second)))
                                .clickable {
                                    textDraft = suggestion.text
                                    textEmoji = suggestion.emoji
                                    textBgColor = suggestion.bgColor
                                    step = StatusComposerStep.TEXT_EDITOR
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Text(text = suggestion.emoji, fontSize = 24.sp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = suggestion.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Text(
                                        text = suggestion.text,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.9f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        StatusComposerStep.TEXT_EDITOR -> {
            WhatsAppTextStatusEditor(
                initialText = textDraft,
                initialBgColor = textBgColor,
                initialEmoji = textEmoji,
                onDismiss = onDismiss,
                onPost = { finalText, bgColor, emoji ->
                    onPostMediaStatus(
                        StatusMediaType.TEXT,
                        finalText,
                        bgColor,
                        emoji,
                        null,
                        null
                    )
                    onDismiss()
                }
            )
        }

        StatusComposerStep.MEDIA_PREVIEW -> {
            val uri = pendingMediaUri
            if (uri == null) {
                onDismiss()
            } else {
                WhatsAppMediaStatusComposer(
                    mediaType = pendingMediaType,
                    mediaUri = uri,
                    onDismiss = onDismiss,
                    onPost = { caption ->
                        onPostMediaStatus(
                            pendingMediaType,
                            caption,
                            StatusBgColor.NAVY,
                            "",
                            uri,
                            null
                        )
                        onDismiss()
                    }
                )
            }
        }

        StatusComposerStep.AUDIO_COMPOSER -> {
            WhatsAppAudioStatusComposer(
                initialAudioUri = pendingMediaUri,
                onDismiss = onDismiss,
                onPost = { caption, bgColor, audioUri, recordedPayload ->
                    onPostMediaStatus(
                        StatusMediaType.AUDIO,
                        caption,
                        bgColor,
                        "",
                        audioUri,
                        recordedPayload
                    )
                    onDismiss()
                }
            )
        }
    }
}

@Composable
private fun StatusPrimaryCard(
    icon: ImageVector,
    label: String,
    subtitle: String,
    accentColor: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = accentColor.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.25f)),
        modifier = modifier.testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = accentColor,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun StatusCompactCard(
    icon: ImageVector,
    label: String,
    accentColor: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
        modifier = modifier.testTag(testTag)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 14.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = accentColor,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Full-screen WhatsApp-style Text Status Editor with live gradient canvas,
 * tap-to-cycle background palette, font style switcher, emoji bar, and send FAB.
 */
@Composable
fun WhatsAppTextStatusEditor(
    initialText: String = "",
    initialBgColor: StatusBgColor = StatusBgColor.TEAL,
    initialEmoji: String = "",
    confirmLabel: String = "Post status",
    onDismiss: () -> Unit,
    onPost: (text: String, bgColor: StatusBgColor, moodEmoji: String) -> Unit
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    var bgColor by remember(initialBgColor) { mutableStateOf(initialBgColor) }
    var selectedEmoji by remember(initialEmoji) { mutableStateOf(initialEmoji) }
    var fontStyleIndex by remember { mutableIntStateOf(0) }
    var showEmojiStrip by remember { mutableStateOf(false) }

    val colors = statusBackgroundColors(bgColor)
    val emojis = listOf("", "✨", "🚀", "🎯", "☕", "🔥", "💡", "🎵", "🌴", "❤️")

    val currentFontFamily = when (fontStyleIndex % 4) {
        0 -> FontFamily.SansSerif
        1 -> FontFamily.Serif
        2 -> FontFamily.Monospace
        else -> FontFamily.Cursive
    }
    val currentFontWeight = if (fontStyleIndex % 4 == 0) FontWeight.SemiBold else FontWeight.Medium
    val currentFontStyle = if (fontStyleIndex % 4 == 1) FontStyle.Italic else FontStyle.Normal

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler { onDismiss() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.first, colors.second)))
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .testTag("whatsapp_text_status_editor")
        ) {
            // Top bar: Close on left, Emoji / Font / Palette on right (WhatsApp layout)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("text_status_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Cancel",
                        tint = Color.White
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = { showEmojiStrip = !showEmojiStrip },
                        modifier = Modifier.testTag("text_status_emoji_toggle")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.EmojiEmotions,
                            contentDescription = "Choose emoji",
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = { fontStyleIndex = (fontStyleIndex + 1) % 4 },
                        modifier = Modifier.testTag("text_status_font_cycle")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Title,
                            contentDescription = "Switch font style",
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = {
                            val entries = StatusBgColor.entries
                            val next = (entries.indexOf(bgColor) + 1) % entries.size
                            bgColor = entries[next]
                        },
                        modifier = Modifier.testTag("text_status_color_cycle")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Palette,
                            contentDescription = "Change background color",
                            tint = Color.White
                        )
                    }
                }
            }

            // Optional Quick Emoji Picker Strip
            if (showEmojiStrip) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 64.dp, start = 16.dp, end = 16.dp)
                        .horizontalScroll(rememberScrollState())
                ) {
                    emojis.forEach { emoji ->
                        val active = selectedEmoji == emoji
                        Surface(
                            shape = CircleShape,
                            color = if (active) Color.White.copy(alpha = 0.3f) else Color.Black.copy(alpha = 0.22f),
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .clickable { selectedEmoji = emoji }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = emoji.ifBlank { "∅" },
                                    fontSize = if (emoji.isBlank()) 16.sp else 20.sp,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }

            // Center Full-Canvas Text Input
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .padding(horizontal = 28.dp)
            ) {
                if (selectedEmoji.isNotBlank()) {
                    Text(
                        text = selectedEmoji,
                        fontSize = 52.sp,
                        modifier = Modifier.padding(bottom = 14.dp)
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (text.isEmpty()) {
                        Text(
                            text = "Type a status",
                            style = TextStyle(
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 30.sp,
                                fontFamily = currentFontFamily,
                                fontWeight = currentFontWeight,
                                fontStyle = currentFontStyle,
                                textAlign = TextAlign.Center
                            )
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = { if (it.length <= 280) text = it },
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = if (text.length > 110) 22.sp else 30.sp,
                            lineHeight = if (text.length > 110) 30.sp else 38.sp,
                            fontFamily = currentFontFamily,
                            fontWeight = currentFontWeight,
                            fontStyle = currentFontStyle,
                            textAlign = TextAlign.Center
                        ),
                        cursorBrush = SolidColor(Color.White),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("whatsapp_text_status_input")
                    )
                }
            }

            // Bottom Bar: Color label + Send FAB
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Text(
                    text = "${text.length}/280",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.78f)
                )

                val canSend = text.trim().isNotEmpty()
                FloatingActionButton(
                    onClick = {
                        if (canSend) {
                            onPost(text.trim(), bgColor, selectedEmoji)
                        }
                    },
                    containerColor = if (canSend) Color.White else Color.White.copy(alpha = 0.32f),
                    contentColor = colors.first,
                    shape = CircleShape,
                    modifier = Modifier.testTag("whatsapp_text_status_send")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = confirmLabel
                    )
                }
            }
        }
    }
}

@Composable
private fun WhatsAppMediaStatusComposer(
    mediaType: StatusMediaType,
    mediaUri: Uri,
    onDismiss: () -> Unit,
    onPost: (caption: String) -> Unit
) {
    var caption by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler { onDismiss() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            if (mediaType == StatusMediaType.IMAGE) {
                AsyncImage(
                    model = mediaUri,
                    contentDescription = "Selected status photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Videocam,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(64.dp)
                    )
                    Text(
                        text = "Video selected — ready to post",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                }
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = Color.Black.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        if (caption.isEmpty()) {
                            Text(
                                text = "Add a caption…",
                                color = Color.White.copy(alpha = 0.65f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        BasicTextField(
                            value = caption,
                            onValueChange = { if (it.length <= 240) caption = it },
                            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                            cursorBrush = SolidColor(Color.White),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                FloatingActionButton(
                    onClick = { onPost(caption.trim()) },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = CircleShape,
                    modifier = Modifier.testTag("status_media_send_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Post media status")
                }
            }
        }
    }
}

@Composable
private fun WhatsAppAudioStatusComposer(
    initialAudioUri: Uri?,
    onDismiss: () -> Unit,
    onPost: (
        caption: String,
        bgColor: StatusBgColor,
        audioUri: Uri?,
        recordedPayload: PreparedMediaPayload?
    ) -> Unit
) {
    val context = LocalContext.current
    var bgColor by remember { mutableStateOf(StatusBgColor.INDIGO) }
    var caption by remember { mutableStateOf("") }
    var pickedAudioUri by remember { mutableStateOf(initialAudioUri) }
    var recordedPayload by remember { mutableStateOf<PreparedMediaPayload?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var localError by remember { mutableStateOf<String?>(null) }

    val voiceRecorder = remember(context) { VoiceNoteRecorder(context) }
    DisposableEffect(voiceRecorder) {
        onDispose { voiceRecorder.stopAndDiscard() }
    }

    LaunchedEffect(isRecording) {
        if (!isRecording) {
            recordingSeconds = 0
            return@LaunchedEffect
        }
        while (true) {
            delay(1000L)
            recordingSeconds += 1
            if (recordingSeconds >= 60) {
                voiceRecorder.stopAndBuildPayload()
                    .onSuccess {
                        recordedPayload = it
                        pickedAudioUri = null
                    }
                    .onFailure { localError = it.localizedMessage }
                isRecording = false
                break
            }
        }
    }

    val audioFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pickedAudioUri = uri
            recordedPayload = null
            localError = null
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceRecorder.startRecording()
                .onSuccess {
                    isRecording = true
                    recordedPayload = null
                    pickedAudioUri = null
                    localError = null
                }
                .onFailure { localError = it.localizedMessage }
        } else {
            localError = "Microphone permission is required to record voice status."
        }
    }

    val colors = statusBackgroundColors(bgColor)
    val canPost = !isRecording && (pickedAudioUri != null || recordedPayload != null)

    Dialog(
        onDismissRequest = {
            voiceRecorder.stopAndDiscard()
            onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler {
            voiceRecorder.stopAndDiscard()
            onDismiss()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.first, colors.second)))
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(12.dp)
            ) {
                IconButton(onClick = {
                    voiceRecorder.stopAndDiscard()
                    onDismiss()
                }) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
                }
                IconButton(onClick = {
                    val entries = StatusBgColor.entries
                    bgColor = entries[(entries.indexOf(bgColor) + 1) % entries.size]
                }) {
                    Icon(Icons.Filled.Palette, contentDescription = "Change color", tint = Color.White)
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.2f),
                    modifier = Modifier.size(92.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.GraphicEq,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(46.dp)
                        )
                    }
                }
                Text(
                    text = when {
                        isRecording -> "Recording… ${MediaAttachmentHelper.formatSeconds(recordingSeconds)}"
                        recordedPayload != null -> "Voice recorded (${MediaAttachmentHelper.formatSeconds(recordedPayload!!.durationSec)})"
                        pickedAudioUri != null -> "Audio clip ready"
                        else -> "Record voice or pick an audio file"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = {
                            if (isRecording) {
                                voiceRecorder.stopAndBuildPayload()
                                    .onSuccess {
                                        recordedPayload = it
                                        pickedAudioUri = null
                                    }
                                    .onFailure { localError = it.localizedMessage }
                                isRecording = false
                            } else {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    voiceRecorder.startRecording()
                                        .onSuccess {
                                            isRecording = true
                                            recordedPayload = null
                                            pickedAudioUri = null
                                            localError = null
                                        }
                                        .onFailure { localError = it.localizedMessage }
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            imageVector = if (isRecording) Icons.Filled.Stop else Icons.Filled.Mic,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isRecording) "Stop" else "Record")
                    }
                    OutlinedButton(
                        onClick = { audioFilePicker.launch(arrayOf("audio/*")) },
                        enabled = !isRecording,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            Icons.Filled.Audiotrack,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pick Audio", color = Color.White)
                    }
                }
                if (localError != null) {
                    Text(
                        text = localError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFCA5A5),
                        textAlign = TextAlign.Center
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = Color.Black.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        if (caption.isEmpty()) {
                            Text(
                                text = "Add a caption (optional)…",
                                color = Color.White.copy(alpha = 0.65f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        BasicTextField(
                            value = caption,
                            onValueChange = { if (it.length <= 240) caption = it },
                            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                            cursorBrush = SolidColor(Color.White),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                FloatingActionButton(
                    onClick = {
                        if (canPost) {
                            onPost(caption.trim(), bgColor, pickedAudioUri, recordedPayload)
                        }
                    },
                    containerColor = if (canPost) Color.White else Color.White.copy(alpha = 0.32f),
                    contentColor = colors.first,
                    shape = CircleShape,
                    modifier = Modifier.testTag("status_audio_send_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Post audio status")
                }
            }
        }
    }
}

private fun extractDocumentStatusSnippet(context: Context, uri: Uri): String {
    var displayName = "Document"
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                }
            }
        }
    }
    val ext = displayName.substringAfterLast('.', "").lowercase()
    val textSnippet = if (ext in setOf("txt", "md", "json", "csv")) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                reader.readText().trim().take(160)
            }
        }.getOrNull().orEmpty()
    } else {
        ""
    }
    return if (textSnippet.isNotBlank()) {
        "$displayName\n\n$textSnippet"
    } else {
        "Shared document: $displayName"
    }
}

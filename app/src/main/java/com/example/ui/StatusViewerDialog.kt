package com.example.ui

import android.media.MediaPlayer
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.friends.FriendRecord
import com.example.friends.FriendStatus
import com.example.friends.MediaAttachmentHelper
import com.example.friends.StatusInteraction
import com.example.friends.StatusMediaType
import com.example.friends.UserPresence
import kotlinx.coroutines.delay
import java.io.File

private val StatusHeartRose = Color(0xFFFF3B5C)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullScreenStatusViewer(
    statuses: List<FriendStatus>,
    currentUserId: String,
    authorDisplayName: String,
    authorAvatarBase64: String?,
    initialIndex: Int = 0,
    friendsByUid: Map<String, FriendRecord> = emptyMap(),
    presences: Map<String, UserPresence> = emptyMap(),
    myStatusInteractions: Map<String, List<StatusInteraction>> = emptyMap(),
    likedStatusIds: Set<String> = emptySet(),
    onMarkViewed: (FriendStatus) -> Unit = {},
    onToggleLike: (FriendStatus) -> Unit = {},
    onLoadMediaFile: suspend (FriendStatus) -> Result<File>,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    if (statuses.isEmpty()) {
        onDismiss()
        return
    }
    var currentIndex by remember(statuses.firstOrNull()?.authorUid) {
        mutableIntStateOf(initialIndex.coerceIn(0, statuses.lastIndex))
    }
    val safeIndex = currentIndex.coerceIn(0, statuses.lastIndex)
    val current = statuses[safeIndex]
    val isMyStatus = current.authorUid == currentUserId
    val bgColors = statusBackgroundColors(current.bgColorEnum)

    var progress by remember(current.id) { mutableFloatStateOf(0f) }
    var loadedMediaFile by remember(current.id) { mutableStateOf<File?>(null) }
    var isLoadingMedia by remember(current.id) { mutableStateOf(false) }
    var mediaLoadError by remember(current.id) { mutableStateOf<String?>(null) }
    var isUserPaused by remember(current.id) { mutableStateOf(false) }
    var isHoldPaused by remember { mutableStateOf(false) }
    var showViewersSheet by remember { mutableStateOf(false) }
    var isMuted by remember(current.id) { mutableStateOf(false) }
    var activeVideoView by remember(current.id) { mutableStateOf<VideoView?>(null) }
    var activeVideoMediaPlayer by remember(current.id) { mutableStateOf<MediaPlayer?>(null) }
    var showLikeBurst by remember(current.id) { mutableStateOf(false) }

    val effectivelyPaused = isUserPaused || isHoldPaused || showViewersSheet || isLoadingMedia
    val isCurrentLiked = current.id in likedStatusIds
    val currentInteractions = if (isMyStatus) myStatusInteractions[current.id].orEmpty() else emptyList()
    val viewCount = currentInteractions.size
    val likeCount = currentInteractions.count { it.liked }

    val advanceNext: () -> Unit = {
        if (safeIndex < statuses.lastIndex) {
            currentIndex = safeIndex + 1
        } else {
            onDismiss()
        }
    }
    val goPrevious: () -> Unit = {
        if (safeIndex > 0) {
            currentIndex = safeIndex - 1
        } else {
            progress = 0f
        }
    }

    // Automatically record view when opening a friend's status slide
    LaunchedEffect(current.id, isMyStatus) {
        if (!isMyStatus) {
            onMarkViewed(current)
        }
    }

    // Brief floating heart burst when user likes a status
    LaunchedEffect(showLikeBurst) {
        if (showLikeBurst) {
            delay(650L)
            showLikeBurst = false
        }
    }

    // Load media file if IMAGE (chunked), VIDEO, or AUDIO
    LaunchedEffect(current.id) {
        loadedMediaFile = null
        mediaLoadError = null
        val type = current.mediaTypeEnum
        if (type == StatusMediaType.VIDEO || type == StatusMediaType.AUDIO ||
            (type == StatusMediaType.IMAGE && current.mediaBase64.isNullOrBlank())
        ) {
            isLoadingMedia = true
            onLoadMediaFile(current)
                .onSuccess { loadedMediaFile = it }
                .onFailure { mediaLoadError = it.localizedMessage ?: "Couldn't load media" }
            isLoadingMedia = false
        }
    }

    // Audio playback for AUDIO status
    var audioPlayer by remember(current.id) { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(current.id, loadedMediaFile) {
        var mp: MediaPlayer? = null
        val file = loadedMediaFile
        if (current.mediaTypeEnum == StatusMediaType.AUDIO && file != null) {
            runCatching {
                mp = MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                    start()
                }
                audioPlayer = mp
            }
        }
        onDispose {
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
            audioPlayer = null
        }
    }

    LaunchedEffect(effectivelyPaused, audioPlayer) {
        val mp = audioPlayer ?: return@LaunchedEffect
        runCatching {
            if (effectivelyPaused && mp.isPlaying) mp.pause()
            else if (!effectivelyPaused && !mp.isPlaying) mp.start()
        }
    }

    LaunchedEffect(isMuted, activeVideoMediaPlayer) {
        val vol = if (isMuted) 0f else 1f
        runCatching { activeVideoMediaPlayer?.setVolume(vol, vol) }
    }

    // Frame-synced smooth 60/120fps timeline progress animation
    LaunchedEffect(
        current.id,
        current.mediaTypeEnum,
        loadedMediaFile,
        effectivelyPaused,
        activeVideoView
    ) {
        if (current.mediaTypeEnum == StatusMediaType.AUDIO && loadedMediaFile == null) return@LaunchedEffect

        if (current.mediaTypeEnum == StatusMediaType.VIDEO) {
            val vv = activeVideoView ?: return@LaunchedEffect
            while (true) {
                withFrameNanos {
                    if (!effectivelyPaused) {
                        val dur = vv.duration
                        if (dur > 0) {
                            progress = (vv.currentPosition.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                        }
                    }
                }
            }
        }

        val totalDurationNanos = when (current.mediaTypeEnum) {
            StatusMediaType.AUDIO -> {
                val realDurMs = runCatching { audioPlayer?.duration?.toLong() }.getOrNull()
                    ?.takeIf { it > 1000L }
                    ?: (current.mediaDurationSec.coerceAtLeast(5) * 1000L)
                realDurMs.coerceIn(3_000L, 60_000L) * 1_000_000L
            }
            else -> 5_500L * 1_000_000L
        }

        var lastFrameNanos = 0L
        while (progress < 1f) {
            withFrameNanos { frameNanos ->
                if (effectivelyPaused) {
                    lastFrameNanos = 0L
                } else {
                    if (lastFrameNanos != 0L) {
                        val deltaNanos = (frameNanos - lastFrameNanos).coerceIn(0L, 100_000_000L)
                        progress = (progress + (deltaNanos.toFloat() / totalDurationNanos.toFloat())).coerceIn(0f, 1f)
                    }
                    lastFrameNanos = frameNanos
                }
            }
        }
        advanceNext()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BackHandler {
            if (showViewersSheet) showViewersSheet = false else onDismiss()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    if (current.mediaTypeEnum == StatusMediaType.IMAGE || current.mediaTypeEnum == StatusMediaType.VIDEO) {
                        Brush.verticalGradient(listOf(Color.Black, Color(0xFF0A0F1A)))
                    } else {
                        Brush.verticalGradient(listOf(bgColors.first, bgColors.second))
                    }
                )
        ) {
            // Media Background Content
            when (current.mediaTypeEnum) {
                StatusMediaType.IMAGE -> {
                    val inlineBitmap = remember(current.mediaBase64) {
                        MediaAttachmentHelper.decodeBase64Bitmap(current.mediaBase64)?.asImageBitmap()
                    }
                    when {
                        inlineBitmap != null -> {
                            Image(
                                bitmap = inlineBitmap,
                                contentDescription = current.text.ifBlank { "Photo status" },
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        loadedMediaFile != null -> {
                            AsyncImage(
                                model = loadedMediaFile,
                                contentDescription = current.text.ifBlank { "Photo status" },
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        isLoadingMedia -> {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }
                }

                StatusMediaType.VIDEO -> {
                    val videoFile = loadedMediaFile
                    if (videoFile != null) {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    setVideoPath(videoFile.absolutePath)
                                    setOnPreparedListener { mp ->
                                        activeVideoMediaPlayer = mp
                                        mp.isLooping = false
                                        val vol = if (isMuted) 0f else 1f
                                        mp.setVolume(vol, vol)
                                        start()
                                    }
                                    setOnCompletionListener {
                                        progress = 1f
                                        advanceNext()
                                    }
                                    activeVideoView = this
                                }
                            },
                            update = { vv ->
                                if (effectivelyPaused && vv.isPlaying) vv.pause()
                                else if (!effectivelyPaused && !vv.isPlaying) vv.start()
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .align(Alignment.Center)
                        )
                    } else if (isLoadingMedia) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                }

                else -> Unit
            }

            // Subtle top & bottom gradient scrims so timeline, header, and bottom actions stay crisp on bright photos/videos
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.52f), Color.Transparent)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.58f))
                        )
                    )
            )

            // Gesture Layer: Tap left 30% -> previous, tap right 70% -> next, hold -> smooth pause
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(current.id, statuses.size, safeIndex) {
                        detectTapGestures(
                            onPress = {
                                val pressStartedAt = System.currentTimeMillis()
                                isHoldPaused = true
                                tryAwaitRelease()
                                isHoldPaused = false
                                val heldMs = System.currentTimeMillis() - pressStartedAt
                                if (heldMs < 240L) {
                                    // Handled by onTap below
                                }
                            },
                            onTap = { offset ->
                                if (offset.x < size.width * 0.30f) {
                                    goPrevious()
                                } else {
                                    advanceNext()
                                }
                            },
                            onDoubleTap = {
                                if (!isMyStatus && !isCurrentLiked) {
                                    showLikeBurst = true
                                    onToggleLike(current)
                                }
                            }
                        )
                    }
            )

            // Animated center heart burst on double-tap / like
            AnimatedVisibility(
                visible = showLikeBurst,
                enter = scaleIn(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                ) + fadeIn(),
                exit = scaleOut() + fadeOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Icon(
                    imageVector = Icons.Filled.Favorite,
                    contentDescription = null,
                    tint = StatusHeartRose,
                    modifier = Modifier.size(92.dp)
                )
            }

            // Foreground HUD (responsive centered width on large displays)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 620.dp)
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                // Smooth 60fps Segmented Top Timeline Bar
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("status_timeline_bar")
                ) {
                    statuses.forEachIndexed { idx, _ ->
                        val barProgress = when {
                            idx < safeIndex -> 1f
                            idx == safeIndex -> progress.coerceIn(0f, 1f)
                            else -> 0f
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.5.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.28f))
                        ) {
                            if (barProgress > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(barProgress)
                                        .clip(RoundedCornerShape(50))
                                        .background(Color.White)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Author header row
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    UserAvatar(
                        name = authorDisplayName,
                        avatarBase64 = authorAvatarBase64,
                        size = 42.dp,
                        containerColor = Color.White.copy(alpha = 0.22f),
                        contentColor = Color.White
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isMyStatus) "My Status" else authorDisplayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatRelativeTime(current.createdAtMillis)} • ${safeIndex + 1}/${statuses.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.82f)
                        )
                    }
                    if (current.mediaTypeEnum == StatusMediaType.VIDEO) {
                        IconButton(onClick = { isMuted = !isMuted }) {
                            Icon(
                                imageVector = if (isMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                                contentDescription = if (isMuted) "Unmute" else "Mute",
                                tint = Color.White
                            )
                        }
                    }
                    IconButton(onClick = { isUserPaused = !isUserPaused }) {
                        Icon(
                            imageVector = if (isUserPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = if (isUserPaused) "Resume" else "Pause",
                            tint = Color.White
                        )
                    }
                    if (isMyStatus) {
                        IconButton(
                            onClick = {
                                onDelete(current.id)
                                if (statuses.size <= 1) onDismiss()
                            },
                            modifier = Modifier.testTag("delete_status_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = "Delete status",
                                tint = Color.White
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close status viewer",
                            tint = Color.White
                        )
                    }
                }

                // Center Content for TEXT & AUDIO or Error state
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                ) {
                    when {
                        mediaLoadError != null -> {
                            Text(
                                text = mediaLoadError!!,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                        }
                        current.mediaTypeEnum == StatusMediaType.TEXT -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                if (current.moodEmoji.isNotBlank()) {
                                    Text(text = current.moodEmoji, fontSize = 54.sp)
                                }
                                Text(
                                    text = current.text,
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        current.mediaTypeEnum == StatusMediaType.AUDIO -> {
                            Surface(
                                color = Color.Black.copy(alpha = 0.28f),
                                shape = RoundedCornerShape(24.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp)
                                ) {
                                    if (current.moodEmoji.isNotBlank()) {
                                        Text(text = current.moodEmoji, fontSize = 36.sp)
                                    }
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(72.dp)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.2f))
                                            .clickable { isUserPaused = !isUserPaused }
                                    ) {
                                        if (isLoadingMedia) {
                                            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp))
                                        } else {
                                            Icon(
                                                imageVector = if (isUserPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                                contentDescription = if (isUserPaused) "Play audio" else "Pause audio",
                                                tint = Color.White,
                                                modifier = Modifier.size(38.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (isUserPaused) "Audio Paused" else "Playing Audio Status",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (current.mediaDurationSec > 0) {
                                        Text(
                                            text = MediaAttachmentHelper.formatSeconds(current.mediaDurationSec),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White.copy(alpha = 0.82f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Caption bar at bottom for media statuses
                if (current.mediaTypeEnum != StatusMediaType.TEXT && current.text.isNotBlank()) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.56f),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                    ) {
                        Text(
                            text = buildString {
                                if (current.moodEmoji.isNotBlank()) append("${current.moodEmoji} ")
                                append(current.text)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }

                // Bottom Action Bar: WhatsApp-style "Seen by N + Likes" for My Status OR Heart Like button for Friend Status
                if (isMyStatus) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(26.dp),
                            color = Color.Black.copy(alpha = 0.48f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(26.dp))
                                .clickable { showViewersSheet = true }
                                .testTag("status_seen_by_pill")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Visibility,
                                    contentDescription = "Seen by",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (viewCount == 1) "1 view" else "$viewCount views",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (likeCount > 0) {
                                    Text(
                                        text = "•",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White.copy(alpha = 0.6f)
                                    )
                                    Icon(
                                        imageVector = Icons.Filled.Favorite,
                                        contentDescription = "Likes",
                                        tint = StatusHeartRose,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "$likeCount",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Filled.ExpandLess,
                                    contentDescription = "Open viewers list",
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                } else {
                    val heartScale by animateFloatAsState(
                        targetValue = if (isCurrentLiked) 1.18f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "status_heart_scale"
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                    ) {
                        Text(
                            text = "Visible to your chats • 24h",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.72f),
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(26.dp),
                            color = if (isCurrentLiked) {
                                StatusHeartRose.copy(alpha = 0.24f)
                            } else {
                                Color.Black.copy(alpha = 0.45f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isCurrentLiked) StatusHeartRose.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.28f)
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(26.dp))
                                .clickable {
                                    if (!isCurrentLiked) showLikeBurst = true
                                    onToggleLike(current)
                                }
                                .testTag("status_like_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            ) {
                                Icon(
                                    imageVector = if (isCurrentLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    contentDescription = if (isCurrentLiked) "Unlike status" else "Like status",
                                    tint = if (isCurrentLiked) StatusHeartRose else Color.White,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .scale(heartScale)
                                )
                                Text(
                                    text = if (isCurrentLiked) "Liked" else "Like",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showViewersSheet && isMyStatus) {
            StatusViewersBottomSheet(
                interactions = currentInteractions,
                friendsByUid = friendsByUid,
                presences = presences,
                onDismiss = { showViewersSheet = false }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatusViewersBottomSheet(
    interactions: List<StatusInteraction>,
    friendsByUid: Map<String, FriendRecord>,
    presences: Map<String, UserPresence>,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var onlyLiked by remember { mutableStateOf(false) }

    val likedInteractions = remember(interactions) { interactions.filter { it.liked } }
    val displayed = if (onlyLiked) likedInteractions else interactions

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .testTag("status_viewers_sheet")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Visibility,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Viewed by ${interactions.size}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close viewers list")
                }
            }

            // Filter chips: All Viewers vs Liked
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !onlyLiked,
                    onClick = { onlyLiked = false },
                    label = { Text("All (${interactions.size})") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.testTag("status_viewers_filter_all")
                )
                FilterChip(
                    selected = onlyLiked,
                    onClick = { onlyLiked = true },
                    label = { Text("Liked (${likedInteractions.size})") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Favorite,
                            contentDescription = null,
                            tint = StatusHeartRose,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = StatusHeartRose.copy(alpha = 0.14f),
                        selectedLabelColor = StatusHeartRose
                    ),
                    modifier = Modifier.testTag("status_viewers_filter_liked")
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (displayed.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = if (onlyLiked) {
                            "No likes yet. People in Chats who tap the heart on your status will show up here."
                        } else {
                            "No views yet. People in Chats who view or like your status will appear here."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 22.dp)
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                ) {
                    items(displayed, key = { it.viewerUid }) { entry ->
                        val presence = presences[entry.viewerUid]
                        val friend = friendsByUid[entry.viewerUid]
                        val resolvedName = friend?.resolvedDisplayName(presence)
                            ?: presence?.displayName?.takeIf { it.isNotBlank() }
                            ?: entry.viewerName.ifBlank { "Chat" }
                        val timeText = if (entry.liked && entry.likedAtMillis > 0L) {
                            "Liked ${formatRelativeTime(entry.likedAtMillis)}"
                        } else if (entry.viewedAtMillis > 0L) {
                            "Viewed ${formatRelativeTime(entry.viewedAtMillis)}"
                        } else {
                            "Viewed recently"
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (entry.liked) StatusHeartRose.copy(alpha = 0.25f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("status_viewer_row_${entry.viewerUid}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Box(modifier = Modifier.size(46.dp)) {
                                    UserAvatar(
                                        name = resolvedName,
                                        avatarBase64 = presence?.avatarBase64,
                                        size = 44.dp,
                                        isOnline = presence?.isCurrentlyOnline() == true
                                    )
                                    if (entry.liked) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(20.dp)
                                                .align(Alignment.BottomEnd)
                                                .clip(CircleShape)
                                                .background(StatusHeartRose)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Favorite,
                                                contentDescription = "Liked your status",
                                                tint = Color.White,
                                                modifier = Modifier.size(12.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = resolvedName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = timeText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (entry.liked) StatusHeartRose else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (entry.liked) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = StatusHeartRose.copy(alpha = 0.12f)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Favorite,
                                                contentDescription = null,
                                                tint = StatusHeartRose,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = "Liked",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = StatusHeartRose,
                                                fontWeight = FontWeight.SemiBold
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

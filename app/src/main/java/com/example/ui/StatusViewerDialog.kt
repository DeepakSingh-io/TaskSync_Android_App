package com.example.ui

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.friends.FriendRecord
import com.example.friends.FriendStatus
import com.example.friends.MediaAttachmentHelper
import com.example.friends.StatusBgColor
import com.example.friends.StatusInteraction
import com.example.friends.StatusMediaType
import com.example.friends.UserPresence
import com.example.settings.LocalAppSettings
import com.example.settings.MediaResolutionPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import kotlin.math.abs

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
    onEditTextStatus: (oldStatusId: String, newText: String, newBgColor: StatusBgColor, newEmoji: String) -> Unit = { _, _, _, _ -> },
    onDelete: (String) -> Unit,
    onFeedback: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    if (statuses.isEmpty()) {
        onDismiss()
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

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
    var isHoldPaused by remember { mutableStateOf(false) }
    var showViewersSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showAuthorAvatarPreview by remember { mutableStateOf(false) }
    var editingStatus by remember { mutableStateOf<FriendStatus?>(null) }
    var activeVideoView by remember(current.id) { mutableStateOf<VideoView?>(null) }
    var showLikeBurst by remember(current.id) { mutableStateOf(false) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    // Pending save data for SAF CreateDocument
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }
    var pendingSaveText by remember { mutableStateOf<String?>(null) }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri: Uri? ->
        val fileToSave = pendingSaveFile
        val textToSave = pendingSaveText
        pendingSaveFile = null
        pendingSaveText = null
        if (destUri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            if (fileToSave != null && fileToSave.exists()) {
                                fileToSave.inputStream().use { it.copyTo(out) }
                            } else if (textToSave != null) {
                                out.write(textToSave.toByteArray(StandardCharsets.UTF_8))
                            }
                        }
                    }.isSuccess
                }
                onFeedback(if (ok) "Status saved" else "Couldn't save status")
            }
        }
    }

    val effectivelyPaused = isHoldPaused || showViewersSheet || showOverflowMenu || showAuthorAvatarPreview || editingStatus != null || isLoadingMedia
    val isCurrentLiked = current.id in likedStatusIds
    val currentInteractions = if (isMyStatus) myStatusInteractions[current.id].orEmpty() else emptyList()
    val viewCount = currentInteractions.size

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

    // Helper to ensure media file is materialized for Share / Save
    suspend fun ensureStatusShareFile(status: FriendStatus): File? {
        loadedMediaFile?.takeIf { it.exists() }?.let { return it }
        if (status.mediaTypeEnum == StatusMediaType.TEXT) return null
        return onLoadMediaFile(status).getOrNull()
    }

    val shareCurrentStatus: () -> Unit = {
        showOverflowMenu = false
        scope.launch {
            if (current.mediaTypeEnum == StatusMediaType.TEXT) {
                val shareText = buildString {
                    if (current.moodEmoji.isNotBlank()) append("${current.moodEmoji} ")
                    append(current.text)
                }.trim()
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, shareText)
                }
                runCatching {
                    context.startActivity(Intent.createChooser(intent, "Share Status"))
                }.onFailure { onFeedback("Couldn't open share sheet") }
            } else {
                val file = ensureStatusShareFile(current)
                if (file == null || !file.exists()) {
                    onFeedback("Status media is still loading")
                } else {
                    runCatching {
                        val authority = "${context.packageName}.vaultprovider"
                        val contentUri = FileProvider.getUriForFile(context, authority, file)
                        val mime = current.mediaMimeType ?: when (current.mediaTypeEnum) {
                            StatusMediaType.IMAGE -> "image/jpeg"
                            StatusMediaType.VIDEO -> "video/mp4"
                            StatusMediaType.AUDIO -> "audio/mp4"
                            StatusMediaType.TEXT -> "text/plain"
                        }
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, contentUri)
                            if (current.text.isNotBlank()) {
                                putExtra(Intent.EXTRA_TEXT, current.text)
                            }
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "Share Status"))
                    }.onFailure { onFeedback("Couldn't share status media") }
                }
            }
        }
    }

    val saveCurrentStatus: () -> Unit = {
        showOverflowMenu = false
        scope.launch {
            if (current.mediaTypeEnum == StatusMediaType.TEXT) {
                val textBody = buildString {
                    if (current.moodEmoji.isNotBlank()) append("${current.moodEmoji} ")
                    append(current.text)
                }.trim()
                pendingSaveFile = null
                pendingSaveText = textBody
                saveDocumentLauncher.launch("status_${current.id.take(8)}.txt")
            } else {
                val file = ensureStatusShareFile(current)
                if (file == null || !file.exists()) {
                    onFeedback("Status media is still loading")
                } else {
                    val ext = when (current.mediaTypeEnum) {
                        StatusMediaType.IMAGE -> "jpg"
                        StatusMediaType.VIDEO -> "mp4"
                        StatusMediaType.AUDIO -> "m4a"
                        StatusMediaType.TEXT -> "txt"
                    }
                    pendingSaveFile = file
                    pendingSaveText = null
                    saveDocumentLauncher.launch("status_${current.id.take(8)}.$ext")
                }
            }
        }
    }

    // Automatically record view when opening a friend's status slide
    LaunchedEffect(current.id, isMyStatus) {
        if (!isMyStatus) {
            onMarkViewed(current)
        }
    }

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

    // Audio playback for AUDIO status (pauses on hold, resumes on release)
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

    val swipeDismissThresholdPx = with(density) { 110.dp.toPx() }
    val swipeUpViewersThresholdPx = with(density) { 72.dp.toPx() }
    val animatedOffsetY by animateFloatAsState(
        targetValue = dragOffsetY,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "status_swipe_offset"
    )
    val swipeAlpha = (1f - (animatedOffsetY / (swipeDismissThresholdPx * 3f))).coerceIn(0.45f, 1f)
    val swipeScale = (1f - (animatedOffsetY / (swipeDismissThresholdPx * 12f))).coerceIn(0.88f, 1f)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler {
            when {
                editingStatus != null -> editingStatus = null
                showOverflowMenu -> showOverflowMenu = false
                showViewersSheet -> showViewersSheet = false
                else -> onDismiss()
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = swipeAlpha))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = animatedOffsetY.coerceAtLeast(0f)
                        scaleX = swipeScale
                        scaleY = swipeScale
                    }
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
                                val statusSettings = LocalAppSettings.current
                                val maxPx = MediaResolutionPolicy.imagePreviewMaxPx(statusSettings.mediaDisplayResolution)
                                val imageReq = remember(loadedMediaFile!!.absolutePath, maxPx) {
                                    ImageRequest.Builder(context)
                                        .data(loadedMediaFile)
                                        .size(maxPx)
                                        .precision(Precision.INEXACT)
                                        .build()
                                }
                                AsyncImage(
                                    model = imageReq,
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
                                            mp.isLooping = false
                                            mp.setVolume(1f, 1f)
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

                // Subtle top & bottom gradient scrims for crisp readability
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent)
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.48f))
                            )
                        )
                )

                // Unified Gesture Layer:
                // - Hold down -> Pause immediately; Release -> Play immediately
                // - Swipe down -> Dismiss status viewer (only close option!)
                // - Swipe up (My Status) -> Open Viewers sheet
                // - Short tap left 30% -> Previous, right 70% -> Next
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(current.id, statuses.size, safeIndex, isMyStatus) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val downTime = System.currentTimeMillis()
                                val startPos = down.position
                                var totalDragY = 0f
                                var totalMove = 0f
                                isHoldPaused = true

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change == null || !change.pressed) {
                                            break
                                        }
                                        val delta = change.position - change.previousPosition
                                        totalDragY += delta.y
                                        totalMove += abs(delta.x) + abs(delta.y)
                                        if (totalDragY > 0f && abs(totalDragY) > abs(change.position.x - startPos.x)) {
                                            dragOffsetY = totalDragY
                                        }
                                    }
                                } finally {
                                    isHoldPaused = false
                                }

                                val elapsed = System.currentTimeMillis() - downTime
                                when {
                                    totalDragY > swipeDismissThresholdPx -> {
                                        dragOffsetY = 0f
                                        onDismiss()
                                    }
                                    isMyStatus && totalDragY < -swipeUpViewersThresholdPx -> {
                                        dragOffsetY = 0f
                                        showViewersSheet = true
                                    }
                                    else -> {
                                        dragOffsetY = 0f
                                        // Only treat brief, stationary tap as prev/next so hold-pause release never skips!
                                        if (elapsed < 230L && totalMove < 28f) {
                                            if (startPos.x < size.width * 0.30f) {
                                                goPrevious()
                                            } else {
                                                advanceNext()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                )

                // Animated center heart burst on like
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

                // Foreground HUD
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

                    // Minimal Top Header: Avatar + Name + Time on left, ONLY 3-dot overflow menu on right
                    // (No Play/Pause, Delete, or Cross icons!)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { showAuthorAvatarPreview = true }
                                .padding(vertical = 2.dp, horizontal = 2.dp)
                                .testTag("status_header_author_profile_button")
                        ) {
                            UserAvatar(
                                name = authorDisplayName,
                                avatarBase64 = authorAvatarBase64,
                                size = 42.dp,
                                containerColor = Color.White.copy(alpha = 0.22f),
                                contentColor = Color.White
                            )
                            Spacer(modifier = Modifier.width(12.dp))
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
                        }

                        // 3-Dot Navigation Menu (Edit, Share, Save, Delete)
                        Box {
                            IconButton(
                                onClick = { showOverflowMenu = true },
                                modifier = Modifier.testTag("status_more_menu_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.MoreVert,
                                    contentDescription = "Status options",
                                    tint = Color.White
                                )
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                if (isMyStatus && current.mediaTypeEnum == StatusMediaType.TEXT) {
                                    DropdownMenuItem(
                                        text = { Text("Edit") },
                                        leadingIcon = {
                                            Icon(Icons.Filled.Edit, contentDescription = null)
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            editingStatus = current
                                        },
                                        modifier = Modifier.testTag("status_menu_edit")
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Share") },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Share, contentDescription = null)
                                    },
                                    onClick = shareCurrentStatus,
                                    modifier = Modifier.testTag("status_menu_share")
                                )
                                DropdownMenuItem(
                                    text = { Text("Save") },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Download, contentDescription = null)
                                    },
                                    onClick = saveCurrentStatus,
                                    modifier = Modifier.testTag("status_menu_save")
                                )
                                if (isMyStatus) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "Delete",
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.DeleteOutline,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            onDelete(current.id)
                                            if (statuses.size <= 1) onDismiss()
                                        },
                                        modifier = Modifier.testTag("delete_status_button")
                                    )
                                }
                            }
                        }
                    }

                    // Center Content (NO play/pause button in middle; transparent background for text & audio!)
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
                                        style = MaterialTheme.typography.headlineSmall.copy(
                                            shadow = Shadow(
                                                color = Color.Black.copy(alpha = 0.35f),
                                                offset = Offset(0f, 2f),
                                                blurRadius = 6f
                                            )
                                        ),
                                        color = Color.White,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                            current.mediaTypeEnum == StatusMediaType.AUDIO -> {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    if (current.moodEmoji.isNotBlank()) {
                                        Text(text = current.moodEmoji, fontSize = 42.sp)
                                    }
                                    if (isLoadingMedia) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.GraphicEq,
                                            contentDescription = "Audio status",
                                            tint = Color.White.copy(alpha = 0.92f),
                                            modifier = Modifier.size(56.dp)
                                        )
                                    }
                                    if (current.mediaDurationSec > 0) {
                                        Text(
                                            text = MediaAttachmentHelper.formatSeconds(current.mediaDurationSec),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = Color.White.copy(alpha = 0.9f),
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Transparent Status Caption (NO dark box background!)
                    if (current.mediaTypeEnum != StatusMediaType.TEXT && current.text.isNotBlank()) {
                        Text(
                            text = buildString {
                                if (current.moodEmoji.isNotBlank()) append("${current.moodEmoji} ")
                                append(current.text)
                            },
                            style = MaterialTheme.typography.bodyLarge.copy(
                                shadow = Shadow(
                                    color = Color.Black.copy(alpha = 0.72f),
                                    offset = Offset(0f, 2f),
                                    blurRadius = 8f
                                )
                            ),
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }

                    // Bottom Action Bar:
                    // For My Status -> ONLY the Eye icon + view count (no chevron, no heart, no extra icons inside)
                    // For Friend Status -> Clean Like button
                    if (isMyStatus) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(24.dp))
                                    .clickable { showViewersSheet = true }
                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                    .testTag("status_seen_by_pill")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Visibility,
                                    contentDescription = "Views",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                                if (viewCount > 0) {
                                    Text(
                                        text = "$viewCount",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold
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
                        Box(
                            contentAlignment = Alignment.CenterEnd,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    if (!isCurrentLiked) showLikeBurst = true
                                    onToggleLike(current)
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("status_like_button")
                            ) {
                                Icon(
                                    imageVector = if (isCurrentLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    contentDescription = if (isCurrentLiked) "Unlike status" else "Like status",
                                    tint = if (isCurrentLiked) StatusHeartRose else Color.White,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .scale(heartScale)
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

        editingStatus?.let { target ->
            WhatsAppTextStatusEditor(
                initialText = target.text,
                initialBgColor = target.bgColorEnum,
                initialEmoji = target.moodEmoji,
                confirmLabel = "Save status",
                onDismiss = { editingStatus = null },
                onPost = { newText, newColor, newEmoji ->
                    editingStatus = null
                    onEditTextStatus(target.id, newText, newColor, newEmoji)
                }
            )
        }

        if (showAuthorAvatarPreview) {
            FullScreenAvatarViewerDialog(
                name = if (isMyStatus) authorDisplayName.ifBlank { "My Profile" } else authorDisplayName,
                subtitle = if (isMyStatus) "Your profile" else "Profile photo",
                avatarBase64 = authorAvatarBase64,
                onDismiss = { showAuthorAvatarPreview = false }
            )
        }
    }
}

/**
 * Clean normal Viewers list:
 * - No cross/close icon (swipe down to dismiss)
 * - No All / Liked filter tabs
 * - Shows a heart icon ONLY on people who liked the status
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatusViewersBottomSheet(
    interactions: List<StatusInteraction>,
    friendsByUid: Map<String, FriendRecord>,
    presences: Map<String, UserPresence>,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Filled.Visibility,
                    contentDescription = "Views",
                    tint = MaterialTheme.colorScheme.primary
                )
                if (interactions.isNotEmpty()) {
                    Text(
                        text = "Viewed by ${interactions.size}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (interactions.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = "No views yet. People who view your status will appear here.",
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
                    items(interactions, key = { it.viewerUid }) { entry ->
                        val presence = presences[entry.viewerUid]
                        val friend = friendsByUid[entry.viewerUid]
                        val resolvedName = friend?.resolvedDisplayName(presence)
                            ?: presence?.displayName?.takeIf { it.isNotBlank() }
                            ?: entry.viewerName.ifBlank { "Chat" }
                        val timeText = if (entry.viewedAtMillis > 0L) {
                            formatRelativeTime(entry.viewedAtMillis)
                        } else {
                            "Recently"
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("status_viewer_row_${entry.viewerUid}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                UserAvatar(
                                    name = resolvedName,
                                    avatarBase64 = presence?.avatarBase64,
                                    size = 44.dp,
                                    isOnline = presence?.isCurrentlyOnline() == true
                                )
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
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (entry.liked) {
                                    Icon(
                                        imageVector = Icons.Filled.Favorite,
                                        contentDescription = "Liked",
                                        tint = StatusHeartRose,
                                        modifier = Modifier.size(20.dp)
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

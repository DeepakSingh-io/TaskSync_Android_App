package com.example.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.media.LocalMediaItem
import com.example.media.MediaFileKind
import com.example.media.MediaFormatClassifier
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import kotlinx.coroutines.delay

private val PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@OptIn(UnstableApi::class)
private enum class VideoResizeOption(
    val label: String,
    val resizeMode: Int,
    val forcedAspectRatio: Float? = null
) {
    FIT("Original", AspectRatioFrameLayout.RESIZE_MODE_FIT, null),
    ZOOM("Zoom", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, null),
    FILL("Fill", AspectRatioFrameLayout.RESIZE_MODE_FILL, null),
    RATIO_16_9("16:9", AspectRatioFrameLayout.RESIZE_MODE_FILL, 16f / 9f),
    RATIO_4_3("4:3", AspectRatioFrameLayout.RESIZE_MODE_FILL, 4f / 3f)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerScreen(
    item: LocalMediaItem,
    playlist: List<LocalMediaItem> = listOf(item),
    onSelectTrack: (LocalMediaItem) -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val isVideo = item.kind == MediaFileKind.VIDEO

    val currentIndex = remember(playlist, item.id) {
        playlist.indexOfFirst { it.id == item.id }
    }
    val hasPrevious = currentIndex > 0
    val hasNext = currentIndex in 0 until playlist.lastIndex

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var currentPositionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(item.durationMillis.coerceAtLeast(0L)) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var repeatEnabled by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var showRemainingTime by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var resizeIndex by remember { mutableIntStateOf(0) }
    var naturalVideoAspectRatio by remember(item.uri) { mutableFloatStateOf(16f / 9f) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var showPlayerSettings by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var isSeeking by remember { mutableStateOf(false) }
    var sliderDragPosition by remember { mutableFloatStateOf(0f) }

    // Video overlay visibility + double-tap seek feedback
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsInteractionNonce by remember { mutableIntStateOf(0) }
    var seekFeedbackText by remember { mutableStateOf<String?>(null) }
    var seekFeedbackIsForward by remember { mutableStateOf(true) }
    var seekFeedbackNonce by remember { mutableIntStateOf(0) }

    val activeResizeOption = VideoResizeOption.entries[resizeIndex % VideoResizeOption.entries.size]

    // Single persistent ExoPlayer instance for tear-free orientation & track changes
    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build()
    }

    // Load or switch active track smoothly without tearing down the player or surface
    LaunchedEffect(item.uri) {
        playbackError = null
        isBuffering = true
        currentPositionMs = 0L
        naturalVideoAspectRatio = 16f / 9f
        durationMs = item.durationMillis.coerceAtLeast(0L)
        exoPlayer.setMediaItem(MediaItem.fromUri(item.uri))
        exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
        exoPlayer.repeatMode = if (repeatEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        exoPlayer.volume = if (isMuted) 0f else 1f
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    // Keep screen awake while video is actively playing
    DisposableEffect(activity, isVideo, isPlaying) {
        val window = activity?.window
        if (isVideo && isPlaying) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Always restore orientation & system bars when leaving the media player
    DisposableEffect(activity) {
        onDispose {
            activity?.window?.let { win ->
                win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(win, win.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                val dur = exoPlayer.duration
                if (dur > 0L) durationMs = dur
                if (playbackState == Player.STATE_ENDED && !repeatEnabled) {
                    isPlaying = false
                    controlsVisible = true
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                    if (ratio.isFinite() && ratio > 0.1f) {
                        naturalVideoAspectRatio = ratio.coerceIn(0.45f, 2.5f)
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError = error.localizedMessage ?: "Unable to play this media file."
                isBuffering = false
                isPlaying = false
                controlsVisible = true
            }
        }
        exoPlayer.addListener(listener)

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Smooth playhead polling
    LaunchedEffect(exoPlayer) {
        while (true) {
            if (!isSeeking) {
                currentPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                val dur = exoPlayer.duration
                if (dur > 0L) durationMs = dur
            }
            delay(200L)
        }
    }

    // Auto-hide video overlay after 3.5 seconds while playing
    LaunchedEffect(
        controlsVisible,
        isPlaying,
        isSeeking,
        speedMenuExpanded,
        showPlayerSettings,
        controlsInteractionNonce,
        isVideo
    ) {
        if (isVideo && controlsVisible && isPlaying && !isSeeking && !speedMenuExpanded && !showPlayerSettings) {
            delay(3500L)
            controlsVisible = false
        }
    }

    // Fade out double-tap seek indicator after 750ms
    LaunchedEffect(seekFeedbackNonce) {
        if (seekFeedbackText != null) {
            delay(750L)
            seekFeedbackText = null
        }
    }

    val bumpControls: () -> Unit = {
        controlsVisible = true
        controlsInteractionNonce++
    }

    val applySpeed: (Float) -> Unit = { speed ->
        playbackSpeed = speed
        exoPlayer.playbackParameters = PlaybackParameters(speed)
        bumpControls()
    }

    val cycleSpeed: () -> Unit = {
        val nextIdx = (PLAYBACK_SPEEDS.indexOf(playbackSpeed) + 1) % PLAYBACK_SPEEDS.size
        applySpeed(PLAYBACK_SPEEDS[nextIdx])
    }

    val toggleMute: () -> Unit = {
        isMuted = !isMuted
        exoPlayer.volume = if (isMuted) 0f else 1f
        bumpControls()
    }

    val togglePlayPause: () -> Unit = {
        if (exoPlayer.playbackState == Player.STATE_ENDED) {
            exoPlayer.seekTo(0L)
            exoPlayer.playWhenReady = true
            exoPlayer.play()
        } else if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        } else {
            exoPlayer.play()
        }
        bumpControls()
    }

    val seekToPosition: (Long) -> Unit = { targetMs ->
        val clamped = targetMs.coerceIn(0L, durationMs.coerceAtLeast(1L))
        exoPlayer.seekTo(clamped)
        currentPositionMs = clamped
        bumpControls()
    }

    val seekRelative: (Long) -> Unit = { deltaMs ->
        val maxDur = durationMs.coerceAtLeast(1L)
        val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, maxDur)
        exoPlayer.seekTo(target)
        currentPositionMs = target
        seekFeedbackIsForward = deltaMs >= 0L
        seekFeedbackText = if (deltaMs >= 0L) "+10s" else "-10s"
        seekFeedbackNonce++
        bumpControls()
    }

    val toggleRepeat: () -> Unit = {
        repeatEnabled = !repeatEnabled
        exoPlayer.repeatMode = if (repeatEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        bumpControls()
    }

    val playPreviousTrack: () -> Unit = {
        if (exoPlayer.currentPosition > 4_000L && !hasPrevious) {
            seekToPosition(0L)
        } else if (hasPrevious) {
            onSelectTrack(playlist[currentIndex - 1])
        } else {
            seekToPosition(0L)
        }
    }

    val playNextTrack: () -> Unit = {
        if (hasNext) {
            onSelectTrack(playlist[currentIndex + 1])
        }
    }

    // Preserve the exact PlayerView & surface instance across portrait <-> landscape transitions!
    val reusableVideoSurface = remember(exoPlayer) {
        movableContentOf { resizeMode: Int ->
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = false
                        keepScreenOn = true
                        this.resizeMode = resizeMode
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) {
                        view.player = exoPlayer
                    }
                    if (view.resizeMode != resizeMode) {
                        view.resizeMode = resizeMode
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isLandscape = maxWidth > maxHeight
        val isImmersiveVideo = isVideo && (isFullscreen || isLandscape)

        val enterHorizontalFullscreen: () -> Unit = {
            isFullscreen = true
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bumpControls()
        }

        val exitHorizontalFullscreen: () -> Unit = {
            isFullscreen = false
            showPlayerSettings = false
            activity?.requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            bumpControls()
        }

        // Toggle system bars automatically when entering/leaving immersive horizontal video
        LaunchedEffect(activity, isImmersiveVideo) {
            val window = activity?.window ?: return@LaunchedEffect
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (isImmersiveVideo) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }

        BackHandler {
            when {
                showPlayerSettings -> showPlayerSettings = false
                isImmersiveVideo -> exitHorizontalFullscreen()
                else -> onBack()
            }
        }

        if (isImmersiveVideo) {
            // TRUE EDGE-TO-EDGE HORIZONTAL / FULLSCREEN VIDEO PLAYER WITH RESPONSIVE ON-VIDEO SETTINGS
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(showPlayerSettings) {
                        detectTapGestures(
                            onTap = {
                                if (showPlayerSettings) {
                                    showPlayerSettings = false
                                } else {
                                    controlsVisible = !controlsVisible
                                    if (controlsVisible) controlsInteractionNonce++
                                }
                            },
                            onDoubleTap = { offset ->
                                if (!showPlayerSettings) {
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    when {
                                        offset.x < w * 0.35f -> seekRelative(-10_000L)
                                        offset.x > w * 0.65f -> seekRelative(10_000L)
                                        else -> togglePlayPause()
                                    }
                                }
                            }
                        )
                    }
            ) {
                val forcedRatio = activeResizeOption.forcedAspectRatio
                if (forcedRatio != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxHeight()
                            .aspectRatio(forcedRatio, matchHeightConstraintsFirst = true)
                    ) {
                        reusableVideoSurface(activeResizeOption.resizeMode)
                    }
                } else {
                    reusableVideoSurface(activeResizeOption.resizeMode)
                }

                OnVideoPlayerOverlay(
                    isFullscreenMode = true,
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    controlsVisible = controlsVisible && !showPlayerSettings,
                    seekFeedbackText = seekFeedbackText,
                    seekFeedbackIsForward = seekFeedbackIsForward,
                    currentPositionMs = currentPositionMs,
                    durationMs = durationMs,
                    isSeeking = isSeeking,
                    sliderDragPosition = sliderDragPosition,
                    showRemainingTime = showRemainingTime,
                    playbackSpeed = playbackSpeed,
                    repeatEnabled = repeatEnabled,
                    isMuted = isMuted,
                    activeResizeLabel = activeResizeOption.label,
                    hasPlaylist = playlist.size > 1,
                    hasPrevious = hasPrevious || currentPositionMs > 4_000L,
                    hasNext = hasNext,
                    onTopBack = exitHorizontalFullscreen,
                    onToggleMute = toggleMute,
                    onCycleResize = {
                        resizeIndex = (resizeIndex + 1) % VideoResizeOption.entries.size
                        bumpControls()
                    },
                    onCycleSpeed = cycleSpeed,
                    onOpenSettings = {
                        bumpControls()
                        showPlayerSettings = true
                    },
                    onPrevious = playPreviousTrack,
                    onRewind = { seekRelative(-10_000L) },
                    onTogglePlayPause = togglePlayPause,
                    onForward = { seekRelative(10_000L) },
                    onNext = playNextTrack,
                    onSliderChange = { frac ->
                        isSeeking = true
                        sliderDragPosition = frac
                        bumpControls()
                    },
                    onSliderFinished = {
                        seekToPosition((sliderDragPosition * durationMs.coerceAtLeast(1L)).toLong())
                        isSeeking = false
                    },
                    onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
                    onToggleRepeat = toggleRepeat,
                    onToggleFullscreen = exitHorizontalFullscreen
                )

                // Responsive On-Video Settings Overlay (works cleanly in horizontal fullscreen!)
                if (showPlayerSettings) {
                    VideoOnPlayerSettingsOverlay(
                        isCompactHeight = true,
                        playbackSpeed = playbackSpeed,
                        repeatEnabled = repeatEnabled,
                        isMuted = isMuted,
                        showRemainingTime = showRemainingTime,
                        activeResizeOption = activeResizeOption,
                        onSelectSpeed = applySpeed,
                        onToggleRepeat = toggleRepeat,
                        onToggleMute = toggleMute,
                        onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
                        onSelectResize = { option ->
                            resizeIndex = VideoResizeOption.entries.indexOf(option).coerceAtLeast(0)
                            bumpControls()
                        },
                        onDismiss = {
                            showPlayerSettings = false
                            bumpControls()
                        }
                    )
                }
            }
            return@BoxWithConstraints
        }

        // PORTRAIT VIDEO OR AUDIO PLAYER (NO title/description at top; description as plain text at bottom)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .widthIn(max = 880.dp)
                .align(Alignment.TopCenter)
        ) {
            // Minimal Top Bar: Back button only (Audio also keeps Settings button in top bar)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("media_player_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Media"
                    )
                }
                if (!isVideo) {
                    IconButton(
                        onClick = { showPlayerSettings = true },
                        modifier = Modifier.testTag("media_player_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = "Music settings",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            if (!isVideo && isLandscape) {
                // Horizontal 2-pane Audio Player layout
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    AudioHeroCard(
                        item = item,
                        isPlaying = isPlaying,
                        playbackSpeed = playbackSpeed,
                        compact = true,
                        modifier = Modifier
                            .weight(0.9f)
                            .fillMaxHeight()
                    )
                    Column(
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1.1f)
                            .verticalScroll(rememberScrollState())
                    ) {
                        if (playbackError != null) {
                            PlaybackErrorBanner(message = playbackError!!)
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                        AudioPlaybackControlsCard(
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            currentPositionMs = currentPositionMs,
                            durationMs = durationMs,
                            isSeeking = isSeeking,
                            sliderDragPosition = sliderDragPosition,
                            showRemainingTime = showRemainingTime,
                            playbackSpeed = playbackSpeed,
                            repeatEnabled = repeatEnabled,
                            isMuted = isMuted,
                            speedMenuExpanded = speedMenuExpanded,
                            hasPlaylist = playlist.size > 1,
                            hasPrevious = hasPrevious || currentPositionMs > 4_000L,
                            hasNext = hasNext,
                            onSliderChange = { frac ->
                                isSeeking = true
                                sliderDragPosition = frac
                            },
                            onSliderFinished = {
                                val targetMs = (sliderDragPosition * durationMs.coerceAtLeast(1L)).toLong()
                                seekToPosition(targetMs)
                                isSeeking = false
                            },
                            onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
                            onToggleRepeat = toggleRepeat,
                            onPrevious = playPreviousTrack,
                            onRewind = { seekRelative(-10_000L) },
                            onTogglePlayPause = togglePlayPause,
                            onForward = { seekRelative(10_000L) },
                            onNext = playNextTrack,
                            onToggleMute = toggleMute,
                            onOpenSpeedMenu = { speedMenuExpanded = true },
                            onDismissSpeedMenu = { speedMenuExpanded = false },
                            onSelectSpeed = { speed ->
                                applySpeed(speed)
                                speedMenuExpanded = false
                            }
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        MediaPlainDescriptionText(
                            item = item,
                            isVideo = false,
                            durationMs = durationMs
                        )
                    }
                }
            } else {
                // Portrait Video OR Portrait Audio Layout
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp)
                ) {
                    if (isVideo) {
                        // Respect the video's natural content aspect ratio (vertical, square, or widescreen)
                        // while keeping on-video controls full-width and comfortable to tap.
                        val targetRatio = activeResizeOption.forcedAspectRatio ?: naturalVideoAspectRatio
                        val maxPortraitVideoHeight = (this@BoxWithConstraints.maxHeight * 0.68f).coerceAtLeast(240.dp)
                        val stageWidth = this@BoxWithConstraints.maxWidth.coerceAtMost(880.dp)
                        val stageHeight = (stageWidth / targetRatio).coerceIn(200.dp, maxPortraitVideoHeight)

                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(stageHeight)
                                .background(Color.Black)
                                .pointerInput(showPlayerSettings) {
                                    detectTapGestures(
                                        onTap = {
                                            if (showPlayerSettings) {
                                                showPlayerSettings = false
                                            } else {
                                                controlsVisible = !controlsVisible
                                                if (controlsVisible) controlsInteractionNonce++
                                            }
                                        },
                                        onDoubleTap = { offset ->
                                            if (!showPlayerSettings) {
                                                val w = size.width.toFloat().coerceAtLeast(1f)
                                                when {
                                                    offset.x < w * 0.35f -> seekRelative(-10_000L)
                                                    offset.x > w * 0.65f -> seekRelative(10_000L)
                                                    else -> togglePlayPause()
                                                }
                                            }
                                        }
                                    )
                                }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .aspectRatio(targetRatio, matchHeightConstraintsFirst = true)
                            ) {
                                reusableVideoSurface(activeResizeOption.resizeMode)
                            }

                            OnVideoPlayerOverlay(
                                isFullscreenMode = false,
                                isPlaying = isPlaying,
                                isBuffering = isBuffering,
                                controlsVisible = controlsVisible && !showPlayerSettings,
                                seekFeedbackText = seekFeedbackText,
                                seekFeedbackIsForward = seekFeedbackIsForward,
                                currentPositionMs = currentPositionMs,
                                durationMs = durationMs,
                                isSeeking = isSeeking,
                                sliderDragPosition = sliderDragPosition,
                                showRemainingTime = showRemainingTime,
                                playbackSpeed = playbackSpeed,
                                repeatEnabled = repeatEnabled,
                                isMuted = isMuted,
                                activeResizeLabel = activeResizeOption.label,
                                hasPlaylist = playlist.size > 1,
                                hasPrevious = hasPrevious || currentPositionMs > 4_000L,
                                hasNext = hasNext,
                                onTopBack = null,
                                onToggleMute = toggleMute,
                                onCycleResize = {
                                    resizeIndex = (resizeIndex + 1) % VideoResizeOption.entries.size
                                    bumpControls()
                                },
                                onCycleSpeed = cycleSpeed,
                                onOpenSettings = {
                                    bumpControls()
                                    showPlayerSettings = true
                                },
                                onPrevious = playPreviousTrack,
                                onRewind = { seekRelative(-10_000L) },
                                onTogglePlayPause = togglePlayPause,
                                onForward = { seekRelative(10_000L) },
                                onNext = playNextTrack,
                                onSliderChange = { frac ->
                                    isSeeking = true
                                    sliderDragPosition = frac
                                    bumpControls()
                                },
                                onSliderFinished = {
                                    seekToPosition((sliderDragPosition * durationMs.coerceAtLeast(1L)).toLong())
                                    isSeeking = false
                                },
                                onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
                                onToggleRepeat = toggleRepeat,
                                onToggleFullscreen = enterHorizontalFullscreen
                            )

                            // Settings overlay directly ON the video frame in portrait mode too
                            if (showPlayerSettings) {
                                VideoOnPlayerSettingsOverlay(
                                    isCompactHeight = true,
                                    playbackSpeed = playbackSpeed,
                                    repeatEnabled = repeatEnabled,
                                    isMuted = isMuted,
                                    showRemainingTime = showRemainingTime,
                                    activeResizeOption = activeResizeOption,
                                    onSelectSpeed = applySpeed,
                                    onToggleRepeat = toggleRepeat,
                                    onToggleMute = toggleMute,
                                    onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
                                    onSelectResize = { option ->
                                        resizeIndex = VideoResizeOption.entries.indexOf(option).coerceAtLeast(0)
                                        bumpControls()
                                    },
                                    onDismiss = {
                                        showPlayerSettings = false
                                        bumpControls()
                                    }
                                )
                            }
                        }

                        if (playbackError != null) {
                            Spacer(modifier = Modifier.height(12.dp))
                            PlaybackErrorBanner(
                                message = playbackError!!,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Plain text description at the bottom without any container
                        MediaPlainDescriptionText(
                            item = item,
                            isVideo = true,
                            durationMs = durationMs,
                            modifier = Modifier.padding(horizontal = 18.dp)
                        )
                    } else {
                        AudioHeroCard(
                            item = item,
                            isPlaying = isPlaying,
                            playbackSpeed = playbackSpeed,
                            compact = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))

                        if (playbackError != null) {
                            PlaybackErrorBanner(
                                message = playbackError!!,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        AudioPlaybackControlsCard(
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            currentPositionMs = currentPositionMs,
                            durationMs = durationMs,
                            isSeeking = isSeeking,
                            sliderDragPosition = sliderDragPosition,
                            showRemainingTime = showRemainingTime,
                            playbackSpeed = playbackSpeed,
                            repeatEnabled = repeatEnabled,
                            isMuted = isMuted,
                            speedMenuExpanded = speedMenuExpanded,
                            hasPlaylist = playlist.size > 1,
                            hasPrevious = hasPrevious || currentPositionMs > 4_000L,
                            hasNext = hasNext,
                            onSliderChange = { frac ->
                                isSeeking = true
                                sliderDragPosition = frac
                            },
                            onSliderFinished = {
                                val targetMs = (sliderDragPosition * durationMs.coerceAtLeast(1L)).toLong()
                                seekToPosition(targetMs)
                                isSeeking = false
                            },
                            onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
                            onToggleRepeat = toggleRepeat,
                            onPrevious = playPreviousTrack,
                            onRewind = { seekRelative(-10_000L) },
                            onTogglePlayPause = togglePlayPause,
                            onForward = { seekRelative(10_000L) },
                            onNext = playNextTrack,
                            onToggleMute = toggleMute,
                            onOpenSpeedMenu = { speedMenuExpanded = true },
                            onDismissSpeedMenu = { speedMenuExpanded = false },
                            onSelectSpeed = { speed ->
                                applySpeed(speed)
                                speedMenuExpanded = false
                            },
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        // Plain text description at the bottom without any container
                        MediaPlainDescriptionText(
                            item = item,
                            isVideo = false,
                            durationMs = durationMs,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                    }
                }
            }
        }
    }

    // Audio Settings Bottom Sheet (Video uses the direct on-video settings overlay above)
    if (!isVideo && showPlayerSettings) {
        AudioSettingsBottomSheet(
            playbackSpeed = playbackSpeed,
            repeatEnabled = repeatEnabled,
            isMuted = isMuted,
            showRemainingTime = showRemainingTime,
            onSelectSpeed = applySpeed,
            onToggleRepeat = toggleRepeat,
            onToggleMute = toggleMute,
            onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
            onDismiss = { showPlayerSettings = false }
        )
    }
}

@Composable
private fun OnVideoPlayerOverlay(
    isFullscreenMode: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    controlsVisible: Boolean,
    seekFeedbackText: String?,
    seekFeedbackIsForward: Boolean,
    currentPositionMs: Long,
    durationMs: Long,
    isSeeking: Boolean,
    sliderDragPosition: Float,
    showRemainingTime: Boolean,
    playbackSpeed: Float,
    repeatEnabled: Boolean,
    isMuted: Boolean,
    activeResizeLabel: String,
    hasPlaylist: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onTopBack: (() -> Unit)?,
    onToggleMute: () -> Unit,
    onCycleResize: () -> Unit,
    onCycleSpeed: () -> Unit,
    onOpenSettings: () -> Unit,
    onPrevious: () -> Unit,
    onRewind: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward: () -> Unit,
    onNext: () -> Unit,
    onSliderChange: (Float) -> Unit,
    onSliderFinished: () -> Unit,
    onToggleRemainingTime: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleFullscreen: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // Center buffering spinner
        if (isBuffering) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 3.dp,
                modifier = Modifier
                    .size(44.dp)
                    .align(Alignment.Center)
            )
        }

        // Double-tap seek feedback pill
        AnimatedVisibility(
            visible = seekFeedbackText != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(if (seekFeedbackIsForward) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(horizontal = if (isFullscreenMode) 48.dp else 20.dp)
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.68f),
                shape = RoundedCornerShape(50)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = if (seekFeedbackIsForward) Icons.Filled.Forward10 else Icons.Filled.Replay10,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = seekFeedbackText.orEmpty(),
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Auto-hiding ALL-IN-ONE on-video controls
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.68f),
                                Color.Black.copy(alpha = 0.14f),
                                Color.Black.copy(alpha = 0.78f)
                            )
                        )
                    )
                    .then(if (isFullscreenMode) Modifier.displayCutoutPadding() else Modifier)
                    .padding(horizontal = if (isFullscreenMode) 16.dp else 8.dp, vertical = if (isFullscreenMode) 10.dp else 6.dp)
            ) {
                // Top on-video bar: Exit fullscreen (if horizontal), Mute, Fit/Zoom/Fill, Speed, Settings
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                ) {
                    if (onTopBack != null) {
                        IconButton(
                            onClick = onTopBack,
                            modifier = Modifier.testTag("media_player_exit_fullscreen_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Exit fullscreen",
                                tint = Color.White
                            )
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(
                        onClick = onToggleMute,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isMuted) "Unmute" else "Mute",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Surface(
                        color = Color.White.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onCycleResize)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AspectRatio,
                                contentDescription = "Aspect ratio",
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = activeResizeLabel,
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Surface(
                        color = Color.White.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onCycleSpeed)
                    ) {
                        Text(
                            text = "${playbackSpeed}x",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag(
                                if (isFullscreenMode) "media_player_fullscreen_settings_button"
                                else "media_player_settings_button"
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = "Video settings",
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                // Center on-video transport controls
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isFullscreenMode) 20.dp else 12.dp),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    if (hasPlaylist) {
                        IconButton(
                            onClick = onPrevious,
                            enabled = hasPrevious,
                            modifier = Modifier.size(if (isFullscreenMode) 48.dp else 40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SkipPrevious,
                                contentDescription = "Previous video",
                                tint = Color.White.copy(alpha = if (hasPrevious) 1f else 0.4f),
                                modifier = Modifier.size(if (isFullscreenMode) 30.dp else 24.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = onRewind,
                        modifier = Modifier.size(if (isFullscreenMode) 52.dp else 44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Replay10,
                            contentDescription = "Rewind 10 seconds",
                            tint = Color.White,
                            modifier = Modifier.size(if (isFullscreenMode) 32.dp else 26.dp)
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(if (isFullscreenMode) 64.dp else 54.dp)
                    ) {
                        IconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier.testTag("media_player_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(if (isFullscreenMode) 36.dp else 30.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = onForward,
                        modifier = Modifier.size(if (isFullscreenMode) 52.dp else 44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Forward10,
                            contentDescription = "Forward 10 seconds",
                            tint = Color.White,
                            modifier = Modifier.size(if (isFullscreenMode) 32.dp else 26.dp)
                        )
                    }
                    if (hasPlaylist) {
                        IconButton(
                            onClick = onNext,
                            enabled = hasNext,
                            modifier = Modifier.size(if (isFullscreenMode) 48.dp else 40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SkipNext,
                                contentDescription = "Next video",
                                tint = Color.White.copy(alpha = if (hasNext) 1f else 0.4f),
                                modifier = Modifier.size(if (isFullscreenMode) 30.dp else 24.dp)
                            )
                        }
                    }
                }

                // Bottom on-video seekbar + timestamp + loop + fullscreen toggle
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                ) {
                    val effectiveDur = durationMs.coerceAtLeast(1L)
                    val shownPos = if (isSeeking) {
                        (sliderDragPosition * effectiveDur).toLong()
                    } else {
                        currentPositionMs.coerceIn(0L, effectiveDur)
                    }
                    Slider(
                        value = if (isSeeking) sliderDragPosition else (shownPos.toFloat() / effectiveDur.toFloat()).coerceIn(0f, 1f),
                        onValueChange = onSliderChange,
                        onValueChangeFinished = onSliderFinished,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color.White.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .testTag("media_player_seekbar")
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val rightTimeText = if (showRemainingTime && durationMs > 0L) {
                            "-${MediaFormatClassifier.formatDuration((durationMs - shownPos).coerceAtLeast(0L))}"
                        } else {
                            MediaFormatClassifier.formatDuration(durationMs)
                        }
                        Text(
                            text = "${MediaFormatClassifier.formatDuration(shownPos)} / $rightTimeText",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onToggleRemainingTime)
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = onToggleRepeat,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = if (repeatEnabled) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                                    contentDescription = if (repeatEnabled) "Repeat enabled" else "Repeat off",
                                    tint = if (repeatEnabled) MaterialTheme.colorScheme.primary else Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = onToggleFullscreen,
                                modifier = Modifier
                                    .size(38.dp)
                                    .testTag("media_player_fullscreen_button")
                            ) {
                                Icon(
                                    imageVector = if (isFullscreenMode) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                    contentDescription = if (isFullscreenMode) "Exit fullscreen" else "Horizontal fullscreen",
                                    tint = Color.White,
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

/**
 * Interactive Settings Panel rendered directly ON the video surface (works responsively in BOTH
 * horizontal fullscreen and portrait video modes).
 */
@OptIn(UnstableApi::class)
@Composable
private fun VideoOnPlayerSettingsOverlay(
    isCompactHeight: Boolean,
    playbackSpeed: Float,
    repeatEnabled: Boolean,
    isMuted: Boolean,
    showRemainingTime: Boolean,
    activeResizeOption: VideoResizeOption,
    onSelectSpeed: (Float) -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleRemainingTime: () -> Unit,
    onSelectResize: (VideoResizeOption) -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        contentAlignment = Alignment.CenterEnd,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .displayCutoutPadding()
            .padding(10.dp)
            .testTag("media_player_settings_sheet")
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color(0xEE111827),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
            modifier = Modifier
                .widthIn(min = 250.dp, max = 330.dp)
                .fillMaxHeight()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { /* consume clicks inside panel */ }
                )
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Video Settings",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("video_settings_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close video settings",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Speed selector
                Text(
                    text = "Playback Speed",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF94A3B8)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    PLAYBACK_SPEEDS.forEach { speed ->
                        val selected = speed == playbackSpeed
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.12f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectSpeed(speed) }
                        ) {
                            Text(
                                text = "${speed}x",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Fit mode selector
                Text(
                    text = "Video Fit Mode",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF94A3B8)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    VideoResizeOption.entries.forEach { option ->
                        val selected = option == activeResizeOption
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.12f),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectResize(option) }
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = 6.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.14f))

                OnVideoSettingSwitchRow(
                    title = "Loop Playback",
                    checked = repeatEnabled,
                    onToggle = onToggleRepeat
                )
                OnVideoSettingSwitchRow(
                    title = "Mute Audio",
                    checked = isMuted,
                    onToggle = onToggleMute
                )
                OnVideoSettingSwitchRow(
                    title = "Remaining Time",
                    checked = showRemainingTime,
                    onToggle = onToggleRemainingTime
                )
            }
        }
    }
}

@Composable
private fun OnVideoSettingSwitchRow(
    title: String,
    checked: Boolean,
    onToggle: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = Color.White
        )
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

/**
 * Plain normal text description at the bottom — strictly NO Card, Surface, or bordered container.
 */
@Composable
private fun MediaPlainDescriptionText(
    item: LocalMediaItem,
    isVideo: Boolean,
    durationMs: Long,
    modifier: Modifier = Modifier
) {
    val cleanTitle = item.displayName.substringBeforeLast('.').ifBlank { item.displayName }
    val formatLabel = item.extension.uppercase().ifBlank { if (isVideo) "VIDEO" else "AUDIO" }
    val durationLabel = if (durationMs > 0L) MediaFormatClassifier.formatDuration(durationMs) else "Unknown"
    val sizeLabel = if (item.sizeBytes > 0L) MediaFormatClassifier.formatFileSize(item.sizeBytes) else "Local file"

    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("media_player_description_text")
    ) {
        Text(
            text = cleanTitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = buildString {
                append(if (isVideo) "Video" else "Audio")
                append(" • ")
                append(formatLabel)
                append(" • ")
                append(durationLabel)
                append(" • ")
                append(sizeLabel)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = item.displayName,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioSettingsBottomSheet(
    playbackSpeed: Float,
    repeatEnabled: Boolean,
    isMuted: Boolean,
    showRemainingTime: Boolean,
    onSelectSpeed: (Float) -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleRemainingTime: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .testTag("media_player_settings_sheet")
        ) {
            Text(
                text = "Music Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Playback Speed",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    PLAYBACK_SPEEDS.forEach { speed ->
                        val selected = speed == playbackSpeed
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectSpeed(speed) },
                            label = { Text("${speed}x", maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Loop Playback",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Automatically replay when finished",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = repeatEnabled, onCheckedChange = { onToggleRepeat() })
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mute Audio",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Silence sound output for this track",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = isMuted, onCheckedChange = { onToggleMute() })
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Show Remaining Time",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Display countdown instead of total duration",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = showRemainingTime, onCheckedChange = { onToggleRemainingTime() })
            }
        }
    }
}

@Composable
private fun AudioHeroCard(
    item: LocalMediaItem,
    isPlaying: Boolean,
    playbackSpeed: Float,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "audio_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "audio_pulse_scale"
    )

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color.Transparent,
        modifier = modifier
            .clip(RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = if (compact) 20.dp else 32.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                modifier = Modifier
                    .size(if (compact) 76.dp else 96.dp)
                    .scale(if (isPlaying) pulseScale else 1f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.GraphicEq else Icons.Filled.AudioFile,
                        contentDescription = "Audio track",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(if (compact) 38.dp else 46.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Surface(
                color = Color.White.copy(alpha = 0.12f),
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    text = "${item.extension.uppercase().ifBlank { "AUDIO" }} • ${playbackSpeed}x",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFCBD5E1),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun PlaybackErrorBanner(
    message: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Icon(Icons.Filled.ErrorOutline, contentDescription = null)
            Text(text = message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AudioPlaybackControlsCard(
    isPlaying: Boolean,
    isBuffering: Boolean,
    currentPositionMs: Long,
    durationMs: Long,
    isSeeking: Boolean,
    sliderDragPosition: Float,
    showRemainingTime: Boolean,
    playbackSpeed: Float,
    repeatEnabled: Boolean,
    isMuted: Boolean,
    speedMenuExpanded: Boolean,
    hasPlaylist: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onSliderChange: (Float) -> Unit,
    onSliderFinished: () -> Unit,
    onToggleRemainingTime: () -> Unit,
    onToggleRepeat: () -> Unit,
    onPrevious: () -> Unit,
    onRewind: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward: () -> Unit,
    onNext: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenSpeedMenu: () -> Unit,
    onDismissSpeedMenu: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)
        ) {
            val effectiveDuration = durationMs.coerceAtLeast(1L)
            val shownPosition = if (isSeeking) {
                (sliderDragPosition * effectiveDuration).toLong()
            } else {
                currentPositionMs.coerceIn(0L, effectiveDuration)
            }
            val sliderValue = if (isSeeking) {
                sliderDragPosition
            } else {
                (shownPosition.toFloat() / effectiveDuration.toFloat()).coerceIn(0f, 1f)
            }

            Slider(
                value = sliderValue,
                onValueChange = onSliderChange,
                onValueChangeFinished = onSliderFinished,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("media_player_seekbar")
            )

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = MediaFormatClassifier.formatDuration(shownPosition),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val rightLabel = if (showRemainingTime && durationMs > 0L) {
                    "-${MediaFormatClassifier.formatDuration((durationMs - shownPosition).coerceAtLeast(0L))}"
                } else {
                    MediaFormatClassifier.formatDuration(durationMs)
                }
                Text(
                    text = rightLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onToggleRemainingTime)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (hasPlaylist) {
                    IconButton(
                        onClick = onPrevious,
                        enabled = hasPrevious,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("media_player_prev_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipPrevious,
                            contentDescription = "Previous track",
                            modifier = Modifier.size(28.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onToggleRepeat,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("media_player_repeat_button")
                    ) {
                        Icon(
                            imageVector = if (repeatEnabled) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                            contentDescription = if (repeatEnabled) "Repeat enabled" else "Repeat off",
                            tint = if (repeatEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                IconButton(
                    onClick = onRewind,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("media_player_rewind_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Replay10,
                        contentDescription = "Rewind 10 seconds",
                        modifier = Modifier.size(28.dp)
                    )
                }

                FilledIconButton(
                    onClick = onTogglePlayPause,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .size(62.dp)
                        .testTag("media_player_play_pause_button")
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(26.dp)
                        )
                    } else {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onForward,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("media_player_forward_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Forward10,
                        contentDescription = "Forward 10 seconds",
                        modifier = Modifier.size(28.dp)
                    )
                }

                if (hasPlaylist) {
                    IconButton(
                        onClick = onNext,
                        enabled = hasNext,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("media_player_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipNext,
                            contentDescription = "Next track",
                            modifier = Modifier.size(28.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onToggleMute,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isMuted) "Unmute" else "Mute",
                            tint = if (isMuted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                FilledTonalButton(
                    onClick = onToggleRepeat,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (repeatEnabled) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                        contentDescription = null,
                        tint = if (repeatEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (repeatEnabled) "Repeat On" else "Repeat Off", maxLines = 1)
                }

                Box {
                    FilledTonalButton(
                        onClick = onOpenSpeedMenu,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("media_player_speed_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Speed,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "${playbackSpeed}x",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    DropdownMenu(
                        expanded = speedMenuExpanded,
                        onDismissRequest = onDismissSpeedMenu
                    ) {
                        PLAYBACK_SPEEDS.forEach { speed ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (speed == 1.0f) "1.0x (Normal)" else "${speed}x",
                                        fontWeight = if (speed == playbackSpeed) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                onClick = { onSelectSpeed(speed) }
                            )
                        }
                    }
                }
            }
        }
    }
}

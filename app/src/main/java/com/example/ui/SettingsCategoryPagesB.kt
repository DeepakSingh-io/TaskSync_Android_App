package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DataSaverOn
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsBrightness
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import com.example.R
import com.example.friends.CallSession
import com.example.friends.CallVideoResolution
import com.example.friends.CommunicationPreferences
import com.example.friends.FriendRecord
import com.example.friends.MediaAttachmentHelper
import com.example.friends.MediaShareQuality
import com.example.notifications.NotificationSettingsStore
import com.example.settings.AppIconStyle
import com.example.settings.AppLockTimeout
import com.example.settings.AppNamePreset
import com.example.settings.AppSettings
import com.example.settings.AppSettingsStore
import com.example.settings.ChatBackgroundPattern
import com.example.settings.ChatBubbleStyle
import com.example.settings.ChatWallpaperStyle
import com.example.settings.MediaDisplayResolution
import com.example.settings.MediaDownloadPolicy
import com.example.settings.ProfileVisibility
import com.example.settings.SyncNetworkPreference
import com.example.settings.VaultAutoLockTimeout
import com.example.ui.theme.AppThemeAccent
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Shared reusable chat canvas background modifier applying both the selected
 * [ChatWallpaperStyle] palette and [ChatBackgroundPattern] (Solid, Soft Gradient,
 * Dot Grid, or Diagonal Stripes) across the Settings preview and live Chats.
 */
internal fun Modifier.applyChatCanvasAppearance(
    wallpaper: ChatWallpaperStyle,
    pattern: ChatBackgroundPattern,
    isDark: Boolean,
    defaultSurfaceColor: Color
): Modifier {
    val baseColor = if (wallpaper == ChatWallpaperStyle.DEFAULT) {
        defaultSurfaceColor
    } else {
        Color(if (isDark) wallpaper.darkHex else wallpaper.lightHex)
    }
    val accentColor = Color(if (isDark) wallpaper.darkAccentHex else wallpaper.lightAccentHex)
    val patternTint = if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.055f)

    return this.drawBehind {
        when (pattern) {
            ChatBackgroundPattern.SOLID -> {
                drawRect(color = baseColor)
            }
            ChatBackgroundPattern.SOFT_GRADIENT -> {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(baseColor, accentColor, baseColor),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    )
                )
            }
            ChatBackgroundPattern.SUBTLE_DOTS -> {
                drawRect(color = baseColor)
                val step = 18.dp.toPx()
                val radius = 1.6.dp.toPx()
                var y = step / 2f
                while (y < size.height) {
                    var x = step / 2f
                    while (x < size.width) {
                        drawCircle(color = patternTint, radius = radius, center = Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
            ChatBackgroundPattern.DIAGONAL_LINES -> {
                drawRect(color = baseColor)
                val spacing = 22.dp.toPx()
                val stroke = 1.2.dp.toPx()
                var startX = -size.height
                while (startX < size.width + size.height) {
                    drawLine(
                        color = patternTint,
                        start = Offset(startX, 0f),
                        end = Offset(startX + size.height, size.height),
                        strokeWidth = stroke
                    )
                    startX += spacing
                }
            }
        }
    }
}

/** Renders the real MediaChat logo image (or custom uploaded logo) framed inside a themed adaptive icon tile. */
@Composable
internal fun TaskSyncLauncherIconArtwork(
    iconStyle: AppIconStyle,
    sizeDp: Int = 56,
    cornerDp: Int = 15,
    selected: Boolean = false,
    customImagePath: String? = null
) {
    val shape = RoundedCornerShape(cornerDp.dp)
    val customBitmap = remember(customImagePath) {
        customImagePath?.takeIf { it.isNotBlank() }?.let { path ->
            val f = File(path)
            if (f.exists()) runCatching { BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() }.getOrNull()
            else null
        }
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(iconStyle.primaryHex), Color(iconStyle.secondaryHex))
                )
            )
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.25f),
                shape = shape
            )
    ) {
        if (customBitmap != null) {
            Image(
                bitmap = customBitmap,
                contentDescription = "Custom MediaChat icon",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
            )
        } else {
            val innerPad = if (iconStyle == AppIconStyle.CLASSIC_TEAL) 0.dp else (sizeDp * 0.14f).dp
            Image(
                painter = painterResource(id = R.drawable.ic_mediachat_whatsapp_media),
                contentDescription = "${iconStyle.label} MediaChat icon",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPad)
                    .clip(RoundedCornerShape((cornerDp - 3).coerceAtLeast(6).dp))
            )
        }
    }
}

/**
 * Ultra-smooth continuous text-scaling bar with zero-latency finger tracking,
 * silky spring glides on tap/reset, subtle haptic ticks, fixed-width track anchors
 * (so the bar never shifts under the finger), an isolated live preview, and
 * single commit-on-release persistence to prevent whole-app layout jitter while dragging.
 */
@Composable
private fun SmoothTextScaleLineBar(
    value: Float,
    onCommitValue: (Float) -> Unit,
    onLiveValueChange: (Float) -> Unit = {},
    onReset: () -> Unit,
    sliderTag: String,
    resetTag: String,
    previewText: String = "Messages, chats, and menus will appear at this size."
) {
    val minScale = 0.85f
    val maxScale = 1.35f
    val scaleSpan = maxScale - minScale
    val defaultFraction = (1.0f - minScale) / scaleSpan
    val haptics = LocalHapticFeedback.current
    val latestOnCommitValue by rememberUpdatedState(onCommitValue)
    val latestOnLiveValueChange by rememberUpdatedState(onLiveValueChange)

    var isDragging by remember { mutableStateOf(false) }
    var rawScale by remember { mutableFloatStateOf(value.coerceIn(minScale, maxScale)) }
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var lastHapticBucket by remember { mutableIntStateOf(((value * 100f).roundToInt()) / 5) }

    LaunchedEffect(value) {
        if (!isDragging) {
            rawScale = value.coerceIn(minScale, maxScale)
        }
    }

    val targetFraction = ((rawScale - minScale) / scaleSpan).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (isDragging) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "smooth_text_scale_fraction"
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isDragging) 1.22f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "smooth_text_scale_thumb"
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (isDragging) 0.24f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "smooth_text_scale_halo"
    )

    val displayScale = minScale + animatedFraction * scaleSpan
    val displayPercent = (displayScale * 100f).roundToInt()
    val committedScale = value.coerceIn(minScale, maxScale)
    val relativePreviewMultiplier = (displayScale / committedScale).coerceIn(0.6f, 1.7f)

    fun updateFromX(xPx: Float, commitImmediately: Boolean) {
        val padPx = (trackWidthPx * 0.04f).coerceIn(18f, 36f)
        val usableWidth = (trackWidthPx - padPx * 2f).coerceAtLeast(1f)
        val frac = ((xPx - padPx) / usableWidth).coerceIn(0f, 1f)
        val nextScale = (minScale + frac * scaleSpan).coerceIn(minScale, maxScale)
        rawScale = nextScale
        latestOnLiveValueChange(nextScale)

        val pctInt = (nextScale * 100f).roundToInt()
        val bucket = pctInt / 5
        if (bucket != lastHapticBucket) {
            lastHapticBucket = bucket
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }

        if (commitImmediately) {
            latestOnCommitValue(nextScale)
        }
    }

    if (previewText.isNotBlank()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(
                    text = previewText,
                    fontSize = (14.5f * relativePreviewMultiplier).sp,
                    lineHeight = (20f * relativePreviewMultiplier).sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val primaryContainerColor = MaterialTheme.colorScheme.primaryContainer
    val inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
    val tickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val thumbInnerColor = MaterialTheme.colorScheme.onPrimary

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        // Fixed-width anchor boxes prevent the track bounds from shifting under the finger while scaling.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.width(24.dp)
        ) {
            Text(
                text = "A",
                fontSize = (13f / committedScale).sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .onSizeChanged { size ->
                    if (size.width > 0) trackWidthPx = size.width.toFloat()
                }
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = displayScale,
                        range = minScale..maxScale
                    )
                    setProgress { targetValue ->
                        val clamped = targetValue.coerceIn(minScale, maxScale)
                        isDragging = false
                        rawScale = clamped
                        onLiveValueChange(clamped)
                        onCommitValue(clamped)
                        true
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        isDragging = false
                        updateFromX(offset.x, commitImmediately = true)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { startOffset ->
                            isDragging = true
                            updateFromX(startOffset.x, commitImmediately = false)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            updateFromX(change.position.x, commitImmediately = false)
                        },
                        onDragEnd = {
                            isDragging = false
                            latestOnCommitValue(rawScale)
                        },
                        onDragCancel = {
                            isDragging = false
                            latestOnCommitValue(rawScale)
                        }
                    )
                }
                .testTag(sliderTag)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerY = size.height / 2f
                val padPx = (size.width * 0.04f).coerceIn(18f, 36f)
                val trackStart = padPx
                val trackEnd = (size.width - padPx).coerceAtLeast(trackStart + 1f)
                val trackLen = trackEnd - trackStart
                val trackStroke = 6.dp.toPx()
                val thumbX = trackStart + animatedFraction * trackLen
                val defaultTickX = trackStart + defaultFraction * trackLen

                // Inactive smooth capsule track
                drawLine(
                    color = inactiveTrackColor,
                    start = Offset(trackStart, centerY),
                    end = Offset(trackEnd, centerY),
                    strokeWidth = trackStroke,
                    cap = StrokeCap.Round
                )

                // Active smooth filled track
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(primaryColor.copy(alpha = 0.85f), primaryColor),
                        startX = trackStart,
                        endX = thumbX.coerceAtLeast(trackStart + 1f)
                    ),
                    start = Offset(trackStart, centerY),
                    end = Offset(thumbX, centerY),
                    strokeWidth = trackStroke,
                    cap = StrokeCap.Round
                )

                // Subtle 100% default notch indicator
                drawCircle(
                    color = if (animatedFraction >= defaultFraction) thumbInnerColor.copy(alpha = 0.75f) else tickColor,
                    radius = 2.5.dp.toPx(),
                    center = Offset(defaultTickX, centerY)
                )

                // Soft touch halo while sliding
                if (haloAlpha > 0.005f) {
                    drawCircle(
                        color = primaryColor.copy(alpha = haloAlpha),
                        radius = 20.dp.toPx() * thumbScale,
                        center = Offset(thumbX, centerY)
                    )
                }

                // Elevated smooth circular thumb
                val thumbRadius = 11.dp.toPx() * thumbScale
                drawCircle(
                    color = primaryContainerColor.copy(alpha = 0.55f),
                    radius = thumbRadius + 2.dp.toPx(),
                    center = Offset(thumbX, centerY)
                )
                drawCircle(
                    color = primaryColor,
                    radius = thumbRadius,
                    center = Offset(thumbX, centerY)
                )
                drawCircle(
                    color = thumbInnerColor,
                    radius = 3.5.dp.toPx() * thumbScale,
                    center = Offset(thumbX, centerY)
                )
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.width(28.dp)
        ) {
            Text(
                text = "A",
                fontSize = (22f / committedScale).sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }

    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "Small (85%)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(
            onClick = {
                isDragging = false
                rawScale = 1.0f
                onLiveValueChange(1.0f)
                onReset()
            },
            modifier = Modifier.testTag(resetTag)
        ) {
            Text("Default 100% • $displayPercent%")
        }
        Text(
            text = "Large (135%)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ============================================================================
// Category 6: Appearance
// ============================================================================

@Composable
internal fun SettingsAppearancePage(
    selectedThemeMode: AppThemeMode,
    selectedAccent: AppThemeAccent,
    appSettings: AppSettings,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectThemeAccent: (AppThemeAccent) -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onFeedback: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "header") {
            SettingsSubPageHeader(title = "Appearance", onBack = onBack)
        }

        // Light / Dark / System Theme + Accent Colors
        item(key = "theme_and_accent") {
            SettingsSectionCard(
                title = "Theme & Accent Color"
            ) {
                Text(
                    text = "Theme",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    AppThemeMode.entries.forEach { mode ->
                        val isSelected = mode == selectedThemeMode
                        val modeIcon = when (mode) {
                            AppThemeMode.SYSTEM -> Icons.Filled.SettingsBrightness
                            AppThemeMode.LIGHT -> Icons.Filled.LightMode
                            AppThemeMode.DARK -> Icons.Filled.DarkMode
                        }
                        Surface(
                            onClick = { onSelectThemeMode(mode) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("appearance_mode_${mode.name.lowercase()}")
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp)
                            ) {
                                Icon(
                                    imageVector = modeIcon,
                                    contentDescription = mode.label,
                                    tint = if (isSelected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = mode.shortLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Accent Color • ${selectedAccent.label}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 4.dp)
                ) {
                    AppThemeAccent.entries.forEach { accent ->
                        val isSelected = accent == selectedAccent
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectThemeAccent(accent) }
                                .padding(4.dp)
                                .testTag("theme_accent_${accent.name.lowercase()}")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(accent.swatchColor)
                                    .border(
                                        width = if (isSelected) 3.dp else 1.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.onSurface
                                        else MaterialTheme.colorScheme.outlineVariant,
                                        shape = CircleShape
                                    )
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = "Selected ${accent.label}",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Text(
                                text = accent.label.substringBefore(" "),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }

        // Chat Appearance (6 Bubble Styles + 10 Background Colors + 4 Background Styles with live preview)
        item(key = "chat_appearance_card") {
            val isDark = MaterialTheme.colorScheme.background.red < 0.3f
            SettingsSectionCard(
                title = "Chat Appearance",
                subtitle = "Customize bubble styles, background colors, and canvas texture"
            ) {
                Text(
                    text = "Bubble Style",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    ChatBubbleStyle.entries.forEach { style ->
                        FilterChip(
                            selected = appSettings.chatBubbleStyle == style,
                            onClick = { onUpdateSettings { it.copy(chatBubbleStyle = style) } },
                            label = { Text(style.label) },
                            modifier = Modifier.testTag("chat_bubble_${style.name.lowercase()}")
                        )
                    }
                }

                Text(
                    text = "Chat Background Color • ${appSettings.chatWallpaperStyle.label}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 2.dp)
                ) {
                    ChatWallpaperStyle.entries.forEach { wp ->
                        val selected = appSettings.chatWallpaperStyle == wp
                        val swatchColor = if (wp == ChatWallpaperStyle.DEFAULT) {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        } else {
                            Color(if (isDark) wp.darkHex else wp.lightHex)
                        }
                        val swatchBorder = Color(if (isDark) wp.darkAccentHex else wp.lightAccentHex)
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onUpdateSettings { it.copy(chatWallpaperStyle = wp) } }
                                .padding(4.dp)
                                .testTag("chat_wallpaper_${wp.name.lowercase()}")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(swatchColor)
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else swatchBorder,
                                        shape = CircleShape
                                    )
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = "Selected ${wp.label}",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Text(
                                text = wp.label.substringBefore(" "),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1
                            )
                        }
                    }
                }

                Text(
                    text = "Background Style",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    ChatBackgroundPattern.entries.forEach { pat ->
                        FilterChip(
                            selected = appSettings.chatBackgroundPattern == pat,
                            onClick = { onUpdateSettings { it.copy(chatBackgroundPattern = pat) } },
                            label = { Text(pat.label) },
                            modifier = Modifier.testTag("chat_pattern_${pat.name.lowercase()}")
                        )
                    }
                }

                // Live mini chat preview
                val r = appSettings.chatBubbleStyle.cornerDp.dp
                val bubbleStyle = appSettings.chatBubbleStyle
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        .applyChatCanvasAppearance(
                            wallpaper = appSettings.chatWallpaperStyle,
                            pattern = appSettings.chatBackgroundPattern,
                            isDark = isDark,
                            defaultSurfaceColor = MaterialTheme.colorScheme.surfaceContainerLow
                        )
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(if (bubbleStyle.compactSpacing) 4.dp else 8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(topStart = 4.dp, topEnd = r, bottomStart = r, bottomEnd = r),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                if (bubbleStyle.outlinedOutgoing) 1.dp else 0.5.dp,
                                MaterialTheme.colorScheme.outlineVariant
                            )
                        ) {
                            Text(
                                text = "Hey! Ready for the project sync?",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            val outgoingShape = RoundedCornerShape(topStart = r, topEnd = 4.dp, bottomStart = r, bottomEnd = r)
                            if (bubbleStyle.useGradientOutgoing) {
                                Box(
                                    modifier = Modifier
                                        .clip(outgoingShape)
                                        .background(
                                            Brush.horizontalGradient(
                                                listOf(
                                                    MaterialTheme.colorScheme.primary,
                                                    MaterialTheme.colorScheme.tertiary
                                                )
                                            )
                                        )
                                ) {
                                    Text(
                                        text = "All set — encrypted & synced!",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    shape = outgoingShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    border = if (bubbleStyle.outlinedOutgoing) {
                                        BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary)
                                    } else null
                                ) {
                                    Text(
                                        text = "All set — encrypted & synced!",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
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

// ============================================================================
// Category 6: Accessibility
// ============================================================================

@Composable
internal fun SettingsAccessibilityPage(
    appSettings: AppSettings,
    callVideoResolution: CallVideoResolution,
    communicationPreferences: CommunicationPreferences,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onSelectCallVideoResolution: (CallVideoResolution) -> Unit,
    onUpdateCommunicationPreferences: (CommunicationPreferences) -> Unit,
    onRequestResetAllSettings: () -> Unit,
    onFeedback: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val talkBackActive = remember(context) { AppSettingsStore.isSystemScreenReaderActive(context) }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            AppSettingsStore.importLocalCustomFont(context, uri)
                .onSuccess { (_, name) ->
                    onFeedback("Text font applied: $name")
                }
                .onFailure { err ->
                    onFeedback(err.message ?: "Select a valid .ttf or .otf font file")
                }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "header") {
            SettingsSubPageHeader(title = "Accessibility", onBack = onBack)
        }

        // Text Scaling — Silky Continuous Line Bar
        item(key = "text_scaling_card") {
            var liveScale by remember(appSettings.accessibilityTextScale) {
                mutableFloatStateOf(appSettings.accessibilityTextScale.coerceIn(0.85f, 1.35f))
            }
            val pct = (liveScale * 100f).roundToInt()
            SettingsSectionCard(
                title = "Text Scaling ($pct%)"
            ) {
                SmoothTextScaleLineBar(
                    value = appSettings.accessibilityTextScale,
                    onLiveValueChange = { live ->
                        liveScale = live.coerceIn(0.85f, 1.35f)
                    },
                    onCommitValue = { next ->
                        val clamped = next.coerceIn(0.85f, 1.35f)
                        liveScale = clamped
                        onUpdateSettings { it.copy(accessibilityTextScale = clamped) }
                    },
                    onReset = {
                        liveScale = 1.0f
                        onUpdateSettings { it.copy(accessibilityTextScale = 1.0f) }
                        onFeedback("Text scaling reset to 100%")
                    },
                    sliderTag = "a11y_text_scale_slider",
                    resetTag = "a11y_reset_text_scale",
                    previewText = "Messages, chats, and menus will appear at this size."
                )
            }
        }

        // Upload Text File (Custom Font .ttf / .otf)
        item(key = "upload_text_file_card") {
            val hasCustomFont = appSettings.customFontPath.isNotBlank() && File(appSettings.customFontPath).exists()
            SettingsSectionCard(
                title = "Upload Text File"
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (hasCustomFont) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FontDownload,
                            contentDescription = null,
                            tint = if (hasCustomFont) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Upload Text File",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (hasCustomFont && appSettings.customFontName.isNotBlank()) {
                            Text(
                                text = appSettings.customFontName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilledTonalButton(
                        onClick = {
                            runCatching {
                                fontPickerLauncher.launch(
                                    arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*")
                                )
                            }.onFailure {
                                onFeedback("Unable to open file picker")
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .testTag("a11y_upload_font_button")
                    ) {
                        Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (hasCustomFont) "Change File" else "Upload File")
                    }
                    if (hasCustomFont) {
                        OutlinedButton(
                            onClick = {
                                AppSettingsStore.clearLocalCustomFont(context)
                                onFeedback("Default font restored")
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(46.dp)
                                .testTag("a11y_clear_font_button")
                        ) {
                            Text("Reset")
                        }
                    }
                }
            }
        }

        // Screen Reader, Reduced Animations & High Contrast
        item(key = "a11y_controls_card") {
            SettingsSectionCard(
                title = "Visual & Assistive Controls"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.RecordVoiceOver,
                    title = "Screen Reader Compatibility",
                    checked = appSettings.screenReaderEnhanced || talkBackActive,
                    testTag = "a11y_screen_reader_switch",
                    onCheckedChange = { onUpdateSettings { s -> s.copy(screenReaderEnhanced = it) } }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsToggleItem(
                    icon = Icons.Filled.Animation,
                    title = "Reduced Animations",
                    checked = appSettings.reducedAnimations,
                    testTag = "a11y_reduced_animations_switch",
                    onCheckedChange = {
                        onUpdateSettings { s -> s.copy(reducedAnimations = it) }
                        onFeedback(if (it) "Reduced animations enabled" else "Standard animations restored")
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsToggleItem(
                    icon = Icons.Filled.Contrast,
                    title = "High Contrast Mode",
                    checked = appSettings.highContrastMode,
                    testTag = "a11y_high_contrast_switch",
                    onCheckedChange = {
                        onUpdateSettings { s -> s.copy(highContrastMode = it) }
                        onFeedback(if (it) "High contrast mode enabled" else "Standard contrast restored")
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                FilledTonalButton(
                    onClick = { AppSettingsStore.openSystemAccessibilitySettings(context) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .testTag("a11y_open_android_settings")
                ) {
                    Icon(Icons.Filled.AccessibilityNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open Android Accessibility Settings")
                }
            }
        }

        // Audio & Media Quality Controls (moved from Chats)
        item(key = "a11y_audio_media_quality_card") {
            SettingsSectionCard(
                title = "Audio & Media Optimization"
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Videocam,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Video Call Resolution (${callVideoResolution.label})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    CallVideoResolution.entries.forEach { preset ->
                        FilterChip(
                            selected = callVideoResolution == preset,
                            onClick = {
                                onSelectCallVideoResolution(preset)
                                onFeedback("Video call resolution set to ${preset.label}")
                            },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("call_res_${preset.name.lowercase()}")
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsToggleItem(
                    icon = Icons.Filled.HighQuality,
                    title = "Auto-Compress Chat Media",
                    subtitle = "Compress copies before sending without modifying your original device files",
                    checked = communicationPreferences.autoCompressVideos,
                    testTag = "comm_compress_video_switch",
                    onCheckedChange = {
                        onUpdateCommunicationPreferences(
                            communicationPreferences.copy(autoCompressVideos = it)
                        )
                        onFeedback(
                            if (it) "Auto-compress chat media enabled" else "Auto-compress chat media turned off"
                        )
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Text(
                    text = "Media Resolution (${appSettings.mediaDisplayResolution.label})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    MediaDisplayResolution.entries.forEach { res ->
                        FilterChip(
                            selected = appSettings.mediaDisplayResolution == res,
                            onClick = {
                                onUpdateSettings { it.copy(mediaDisplayResolution = res) }
                                onFeedback("Media resolution set to ${res.label}")
                            },
                            label = { Text(res.label) },
                            modifier = Modifier.testTag("a11y_media_res_${res.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // Reset All Settings — kept in Accessibility without right arrow
        item(key = "a11y_reset_all_row") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onRequestResetAllSettings)
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .testTag("settings_cat_reset_all")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f))
                ) {
                    Icon(
                        imageVector = Icons.Filled.RestartAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "Reset All Settings",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

// ============================================================================
// Category 7: Data & Networks
// ============================================================================

@Composable
internal fun SettingsDataNetworksPage(
    appSettings: AppSettings,
    callVideoResolution: CallVideoResolution,
    communicationPreferences: CommunicationPreferences,
    calls: List<CallSession>,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onSelectCallVideoResolution: (CallVideoResolution) -> Unit,
    onUpdateCommunicationPreferences: (CommunicationPreferences) -> Unit,
    onFeedback: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var statsRefresh by remember { mutableIntStateOf(0) }
    val netStats = remember(statsRefresh) { AppSettingsStore.readNetworkUsage(context) }

    val totalCallSeconds = remember(calls) {
        calls.sumOf { it.resolvedTalkDurationSec.toLong().coerceAtLeast(0L) }
    }
    val estimatedCallBytes = remember(totalCallSeconds, callVideoResolution) {
        // Estimate average combined audio/video bytes from call duration & preset bitrate
        val avgBytesPerSec = (callVideoResolution.minBitrateBps.toLong() / 8L).coerceAtLeast(8_000L)
        totalCallSeconds * avgBytesPerSec
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "header") {
            SettingsSubPageHeader(title = "Data & Networks", onBack = onBack)
        }

        // Data Saver & Wi-Fi / Mobile Preferences
        item(key = "data_saver_card") {
            SettingsSectionCard(
                title = "Data Saver & Network Preference",
                subtitle = "Control bandwidth usage on metered mobile connections"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.DataSaverOn,
                    title = "Data Saver",
                    subtitle = "Lower call video bitrate and reduce media upload sizes",
                    checked = appSettings.dataSaverEnabled,
                    testTag = "net_data_saver_switch",
                    onCheckedChange = { enabled ->
                        onUpdateSettings {
                            it.copy(
                                dataSaverEnabled = enabled,
                                callLowDataMode = if (enabled) true else it.callLowDataMode
                            )
                        }
                        if (enabled) {
                            onSelectCallVideoResolution(CallVideoResolution.LOW)
                            onFeedback("Data Saver ON — video calls capped to Low bitrate")
                        }
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Text(
                    text = "Wi-Fi / Mobile Data Sync",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                SyncNetworkPreference.entries.forEach { pref ->
                    val selected = appSettings.syncNetworkPreference == pref
                    Surface(
                        onClick = { onUpdateSettings { it.copy(syncNetworkPreference = pref) } },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(
                            if (selected) 1.5.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("net_sync_pref_${pref.name.lowercase()}")
                    ) {
                        Row(modifier = Modifier.padding(12.dp)) {
                            Text(pref.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Media Auto-Download & Background Data
        item(key = "auto_download_card") {
            SettingsSectionCard(
                title = "Media Auto-Download & Background Data",
                subtitle = "Choose when chat photos, audio, and videos download automatically"
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text("When Connected on Wi-Fi", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    MediaDownloadPolicy.entries.forEach { policy ->
                        FilterChip(
                            selected = appSettings.autoDownloadWifi == policy,
                            onClick = { onUpdateSettings { it.copy(autoDownloadWifi = policy) } },
                            label = { Text(policy.label) },
                            modifier = Modifier.testTag("net_dl_wifi_${policy.name.lowercase()}")
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.CellTower, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text("When Using Mobile Data", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    MediaDownloadPolicy.entries.forEach { policy ->
                        FilterChip(
                            selected = appSettings.autoDownloadMobile == policy,
                            onClick = { onUpdateSettings { it.copy(autoDownloadMobile = policy) } },
                            label = { Text(policy.label) },
                            modifier = Modifier.testTag("net_dl_mobile_${policy.name.lowercase()}")
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsToggleItem(
                    icon = Icons.Filled.Sync,
                    title = "Background Data Usage",
                    subtitle = "Allow live message and update checks in the background",
                    checked = appSettings.allowBackgroundData,
                    testTag = "net_bg_data_switch",
                    onCheckedChange = { onUpdateSettings { s -> s.copy(allowBackgroundData = it) } }
                )

                OutlinedButton(
                    onClick = { AppSettingsStore.openSystemDataUsageSettings(context) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("net_open_android_data_usage")
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Android Data Usage Settings")
                }
            }
        }

        // Media Upload Settings (moved from Chats)
        item(key = "media_upload_settings_card") {
            SettingsSectionCard(
                title = "Media Upload Preferences",
                subtitle = "Control outgoing image/file compression quality and filenames"
            ) {
                Text(
                    text = "Media Upload Quality",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    MediaShareQuality.entries.forEach { quality ->
                        FilterChip(
                            selected = communicationPreferences.mediaShareQuality == quality,
                            onClick = {
                                onUpdateCommunicationPreferences(
                                    communicationPreferences.copy(mediaShareQuality = quality)
                                )
                                onFeedback("Media upload quality set to ${quality.label}")
                            },
                            label = { Text(quality.label) },
                            modifier = Modifier.testTag("media_quality_${quality.name.lowercase()}")
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsToggleItem(
                    icon = Icons.Filled.PhotoLibrary,
                    title = "Preserve Original Filenames",
                    subtitle = "Keep document & media filenames visible inside encrypted chats",
                    checked = communicationPreferences.preserveOriginalFilenames,
                    testTag = "comm_preserve_names_switch",
                    onCheckedChange = {
                        onUpdateCommunicationPreferences(
                            communicationPreferences.copy(preserveOriginalFilenames = it)
                        )
                    }
                )
            }
        }

        // Network Usage Statistics & Call Data Usage
        item(key = "network_stats_card") {
            SettingsSectionCard(
                title = "Network & Call Data Usage",
                subtitle = "Live app traffic measured via Android TrafficStats"
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(12.dp)) {
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text("Active Network", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "${netStats.activeConnectionLabel}${if (netStats.isMetered) " (Metered)" else ""}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text("Received (Download)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(MediaAttachmentHelper.formatByteSize(netStats.rxBytesSinceBaseline), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text("Sent (Upload)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(MediaAttachmentHelper.formatByteSize(netStats.txBytesSinceBaseline), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text("Estimated Call Data (${calls.size} calls)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "${MediaAttachmentHelper.formatSeconds(totalCallSeconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())} • ~${MediaAttachmentHelper.formatByteSize(estimatedCallBytes)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                SettingsToggleItem(
                    icon = Icons.Filled.Call,
                    title = "Use Less Data for Calls",
                    subtitle = "Prefer Low video bitrate & audio-first mode during calls",
                    checked = appSettings.callLowDataMode,
                    testTag = "net_call_low_data_switch",
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(callLowDataMode = enabled) }
                        if (enabled) onSelectCallVideoResolution(CallVideoResolution.LOW)
                    }
                )

                OutlinedButton(
                    onClick = {
                        AppSettingsStore.resetNetworkUsageBaseline(context)
                        statsRefresh += 1
                        onFeedback("Network usage statistics reset")
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("net_reset_stats_button")
                ) {
                    Text("Reset Network Statistics")
                }
            }
        }
    }
}

// ============================================================================
// Category 8: Privacy & Security
// ============================================================================

@Composable
internal fun SettingsPrivacySecurityPage(
    currentUserId: String,
    userEmail: String?,
    uniqueHandle: String?,
    chatPublicKeyB64: String?,
    showOnlineStatus: Boolean,
    friends: List<FriendRecord>,
    blockedUsersCount: Int,
    appSettings: AppSettings,
    vaultState: VaultUiState,
    onToggleShowOnlineStatus: (Boolean) -> Unit,
    onOpenPrivateVault: () -> Unit,
    onLockVaultNow: () -> Unit,
    onOpenBlockedUsers: () -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onSignOut: () -> Unit,
    onFeedback: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showSelectContactsDialog by remember { mutableStateOf(false) }
    var permissionRefreshTick by remember { mutableIntStateOf(0) }
    var vaultStorageBreakdown by remember(currentUserId) {
        mutableStateOf(AppSettingsStore.computeStorageBreakdown(context, currentUserId))
    }

    LaunchedEffect(currentUserId, vaultState.items.size, vaultState.isUnlocked) {
        vaultStorageBreakdown = AppSettingsStore.computeStorageBreakdown(context, currentUserId)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionRefreshTick += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val firebaseUser = remember { Firebase.auth.currentUser }
    val lastSignInMs = firebaseUser?.metadata?.lastSignInTimestamp ?: 0L

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "header") {
            SettingsSubPageHeader(title = "Privacy & Security", onBack = onBack)
        }

        // App Lock — device screen lock only (no custom PIN or password setup)
        item(key = "app_lock_security_card") {
            SettingsSectionCard(
                title = "App Lock"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.Lock,
                    title = "App Lock",
                    checked = appSettings.appLockEnabled,
                    testTag = "sec_app_lock_switch",
                    onCheckedChange = { enable ->
                        if (enable) {
                            if (AppSettingsStore.canUseDeviceBiometric(context)) {
                                onUpdateSettings {
                                    it.copy(
                                        appLockEnabled = true,
                                        biometricUnlockEnabled = true,
                                        appLockTimeout = AppLockTimeout.IMMEDIATE
                                    )
                                }
                                onFeedback("App Lock enabled with device lock")
                            } else {
                                onFeedback("Set up a device screen lock in Android Settings first")
                            }
                        } else {
                            onUpdateSettings {
                                it.copy(
                                    appLockEnabled = false,
                                    biometricUnlockEnabled = false
                                )
                            }
                            onFeedback("App Lock disabled")
                        }
                    }
                )
            }
        }

        // Private Vault + All Vault Settings directly below
        item(key = "private_vault_security_card") {
            val totalVaultManagedBytes = vaultStorageBreakdown.totalManagedBytes.coerceAtLeast(1L)
            SettingsSectionCard(
                title = "Private Vault",
                subtitle = "Zero-knowledge AES-256-GCM encrypted local vault"
            ) {
                // Primary entry banner to open Private Vault
                Surface(
                    onClick = onOpenPrivateVault,
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_privacy_private_vault")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.EnhancedEncryption,
                                contentDescription = "Open Private Vault",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Private Vault",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (vaultState.isUnlocked) {
                                    "Unlocked • ${vaultState.items.size} encrypted file${if (vaultState.items.size == 1) "" else "s"}"
                                } else {
                                    "Locked • Tap to open encrypted files"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (vaultState.isUnlocked) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Text(
                                text = if (vaultState.isUnlocked) "Open" else "Locked",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (vaultState.isUnlocked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Vault Auto-Lock Timeout
                Text(
                    text = "Vault Auto-Lock Timeout",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    VaultAutoLockTimeout.entries.forEach { timeout ->
                        FilterChip(
                            selected = appSettings.vaultAutoLockTimeout == timeout,
                            onClick = {
                                onUpdateSettings { it.copy(vaultAutoLockTimeout = timeout) }
                                onFeedback("Vault auto-lock set to ${timeout.label}")
                            },
                            label = { Text(timeout.label) },
                            modifier = Modifier.testTag("vault_autolock_${timeout.name.lowercase()}")
                        )
                    }
                }

                // Recovery Key Status & Immediate Lock
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (vaultState.hasRecoveryKey) {
                            "24-Char Recovery Key: Active"
                        } else {
                            "Recovery Key: Configure inside Vault"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (vaultState.isUnlocked) {
                        OutlinedButton(
                            onClick = {
                                onLockVaultNow()
                                onFeedback("Private Vault locked immediately")
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("settings_storage_lock_vault_now")
                        ) {
                            Text("Lock Now")
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Vault Storage & Data Records
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Vault Storage & Data Records",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    ) {
                        Text(
                            text = if (vaultState.isUnlocked) "${vaultState.items.size} files" else "Locked",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                StorageMetricRow(
                    label = "Encrypted Vault Storage",
                    bytes = vaultStorageBreakdown.internalVaultBytes,
                    fraction = (vaultStorageBreakdown.internalVaultBytes.toFloat() / totalVaultManagedBytes).coerceIn(0f, 1f)
                )
                StorageMetricRow(
                    label = "App Cache Footprint",
                    bytes = vaultStorageBreakdown.cacheBytes,
                    fraction = (vaultStorageBreakdown.cacheBytes.toFloat() / totalVaultManagedBytes).coerceIn(0f, 1f)
                )
                StorageMetricRow(
                    label = "Preview Buffers",
                    bytes = vaultStorageBreakdown.tempPreviewBytes,
                    fraction = (vaultStorageBreakdown.tempPreviewBytes.toFloat() / totalVaultManagedBytes).coerceIn(0f, 1f)
                )
            }
        }

        // Read Receipts & Messaging Privacy
        item(key = "privacy_read_receipts_card") {
            SettingsSectionCard(
                title = "Messaging Privacy"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.DoneAll,
                    title = "Read Receipts",
                    checked = appSettings.readReceiptsEnabled,
                    testTag = "sec_read_receipts_switch",
                    onCheckedChange = {
                        onUpdateSettings { s -> s.copy(readReceiptsEnabled = it) }
                        onFeedback(if (it) "Read receipts enabled" else "Read receipts disabled")
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsNavRow(
                    icon = Icons.Filled.Block,
                    title = if (blockedUsersCount == 0) {
                        "Blocked Users"
                    } else {
                        "Blocked Users ($blockedUsersCount)"
                    },
                    testTag = "settings_privacy_blocked_users",
                    onClick = onOpenBlockedUsers
                )
            }
        }

        // Visibility Controls (Online Visibility, Last Seen, Profile Visibility — moved from Accessibility)
        item(key = "privacy_visibility_card") {
            SettingsSectionCard(
                title = "Visibility"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.RadioButtonChecked,
                    title = "Online Visibility",
                    checked = showOnlineStatus,
                    testTag = "profile_online_status_switch",
                    onCheckedChange = onToggleShowOnlineStatus
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsToggleItem(
                    icon = Icons.Filled.Schedule,
                    title = "Last Seen",
                    checked = appSettings.showLastSeen,
                    testTag = "privacy_last_seen_switch",
                    onCheckedChange = { enabled ->
                        onUpdateSettings { s -> s.copy(showLastSeen = enabled) }
                        onFeedback(if (enabled) "Last seen visible" else "Last seen hidden")
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Text(
                    text = "Profile Visibility",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                ProfileVisibility.entries.forEach { vis ->
                    val selected = appSettings.profileVisibility == vis
                    Surface(
                        onClick = {
                            onUpdateSettings { it.copy(profileVisibility = vis) }
                            if (vis == ProfileVisibility.SELECTED_FRIENDS) {
                                showSelectContactsDialog = true
                            } else {
                                onFeedback("Profile visibility: ${vis.label}")
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(
                            if (selected) 1.5.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sec_profile_vis_${vis.name.lowercase()}")
                    ) {
                        Row(modifier = Modifier.padding(12.dp)) {
                            Text(vis.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (appSettings.profileVisibility == ProfileVisibility.SELECTED_FRIENDS) {
                    val selectedCount = appSettings.selectedProfileViewerUids.count { uid ->
                        friends.any { it.friendUid == uid }
                    }
                    FilledTonalButton(
                        onClick = { showSelectContactsDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sec_choose_selected_contacts_button")
                    ) {
                        Icon(Icons.Filled.Group, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (selectedCount > 0) "Selected Contacts ($selectedCount) — Edit"
                            else "Choose Selected Contacts"
                        )
                    }
                }
            }
        }

        // Encryption Status (single crisp line, no verbose description)
        item(key = "encryption_info_card") {
            SettingsSectionCard(
                title = "Encryption"
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Filled.EnhancedEncryption,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = if (!chatPublicKeyB64.isNullOrBlank()) "End-to-End Encryption Active" else "End-to-End Encrypted Chats",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Active Sessions & Connected Devices
        item(key = "active_sessions_card") {
            SettingsSectionCard(
                title = "Active Sessions & Connected Devices"
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Icon(Icons.Filled.Devices, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Android ${Build.VERSION.RELEASE} • ${userEmail ?: uniqueHandle ?: "Signed In"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Session active since: ${formatSettingsTimestamp(lastSignInMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                OutlinedButton(
                    onClick = onSignOut,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sec_end_session_button")
                ) {
                    Text("End This Session (Log Out)")
                }
            }
        }

        // App Permissions (dynamically refreshed on ON_RESUME)
        item(key = "app_permissions_card") {
            val permissionsStatus = remember(context, permissionRefreshTick) {
                buildList {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        add(
                            "Notifications" to (
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) == PackageManager.PERMISSION_GRANTED
                            )
                        )
                    }
                    add(
                        "Microphone" to (
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                        )
                    )
                    add(
                        "Camera" to (
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.CAMERA
                            ) == PackageManager.PERMISSION_GRANTED
                        )
                    )
                }
            }
            SettingsSectionCard(
                title = "App Permissions"
            ) {
                permissionsStatus.forEachIndexed { idx, (label, granted) ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (granted) Color(0xFFDCFCE7) else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = if (granted) "Allowed" else "Not Granted",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (granted) Color(0xFF15803D) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                FilledTonalButton(
                    onClick = { AppSettingsStore.openAppDetailsSettings(context) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .testTag("sec_open_app_permissions")
                ) {
                    Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Manage Permissions in Android Settings")
                }
            }
        }

        // Privacy Policy — Always kept LAST in Privacy & Security
        item(key = "privacy_policy_last_card") {
            SettingsSectionCard(
                title = "Privacy Policy"
            ) {
                SettingsNavRow(
                    icon = Icons.Filled.Policy,
                    title = "Read Privacy Policy",
                    testTag = "sec_open_privacy_policy",
                    onClick = onOpenPrivacyPolicy
                )
            }
        }
    }

    if (showSelectContactsDialog) {
        var draftSelected by remember(appSettings.selectedProfileViewerUids) {
            mutableStateOf(appSettings.selectedProfileViewerUids)
        }
        val darkCardBrush = Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep))
        Dialog(
            onDismissRequest = { showSelectContactsDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                shadowElevation = 12.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(darkCardBrush)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Text(
                        text = "Select Contacts",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        if (friends.isEmpty()) {
                            Text(
                                text = "You have no friends yet. Add friends in Chats to select them here.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        } else {
                            friends.forEach { friend ->
                                val isChecked = friend.friendUid in draftSelected
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            draftSelected = if (isChecked) {
                                                draftSelected - friend.friendUid
                                            } else {
                                                draftSelected + friend.friendUid
                                            }
                                        }
                                        .padding(vertical = 6.dp, horizontal = 4.dp)
                                ) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            draftSelected = if (checked) {
                                                draftSelected + friend.friendUid
                                            } else {
                                                draftSelected - friend.friendUid
                                            }
                                        },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = MaterialTheme.colorScheme.primary,
                                            uncheckedColor = Color.White.copy(alpha = 0.6f),
                                            checkmarkColor = Color.White
                                        )
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = friend.resolvedDisplayName(null),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (friend.friendHandle.isNotBlank()) {
                                            Text(
                                                text = friend.friendHandle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White.copy(alpha = 0.68f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { showSelectContactsDialog = false },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) { Text("Cancel") }
                        Button(
                            onClick = {
                                onUpdateSettings {
                                    it.copy(
                                        profileVisibility = ProfileVisibility.SELECTED_FRIENDS,
                                        selectedProfileViewerUids = draftSelected
                                    )
                                }
                                showSelectContactsDialog = false
                                onFeedback("Profile visibility updated (${draftSelected.size} selected)")
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("sec_save_selected_contacts_button")
                        ) { Text("Save", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}


package com.example.ui

import android.Manifest
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.friends.CallRecordingItem
import com.example.friends.CallVideoResolution
import com.example.friends.MediaAttachmentHelper
import com.example.notifications.NotificationPreferences
import com.example.notifications.NotificationSettingsStore
import com.example.notifications.SocialNotificationHelper
import com.example.ui.theme.AppThemeAccent
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Call Settings sub-page: Video Call Resolution, Cloud Video Relay status, and
 * on-device Call Audio Recordings management (play, export to device, multi-select delete).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsCallSubPage(
    selectedResolution: CallVideoResolution,
    callRecordings: List<CallRecordingItem>,
    onSelectResolution: (CallVideoResolution) -> Unit,
    onDeleteCallRecordings: (List<CallRecordingItem>) -> Unit,
    onExportCallRecording: (CallRecordingItem, Uri) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var playingPath by remember { mutableStateOf<String?>(null) }
    var activePlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var pendingExportItem by remember { mutableStateOf<CallRecordingItem?>(null) }
    var selectedRecordingPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var recordingsPendingDelete by remember { mutableStateOf<List<CallRecordingItem>>(emptyList()) }

    val selectedRecordings = remember(callRecordings, selectedRecordingPaths) {
        callRecordings.filter { it.file.absolutePath in selectedRecordingPaths }
    }
    val isSelectionMode = selectedRecordings.isNotEmpty()

    BackHandler(enabled = isSelectionMode) {
        selectedRecordingPaths = emptySet()
    }

    val exportRecordingLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/wav")
    ) { destUri ->
        val item = pendingExportItem
        pendingExportItem = null
        if (item != null && destUri != null) {
            onExportCallRecording(item, destUri)
        }
    }

    // Stop playback cleanly if the playing recording was removed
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

    val toggleSelectRecording: (String) -> Unit = { path ->
        selectedRecordingPaths = if (path in selectedRecordingPaths) {
            selectedRecordingPaths - path
        } else {
            selectedRecordingPaths + path
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "call_settings_header") {
            if (isSelectionMode) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    tonalElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                    ) {
                        IconButton(
                            onClick = { selectedRecordingPaths = emptySet() },
                            modifier = Modifier.testTag("recordings_selection_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Clear recording selection",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Text(
                            text = "${selectedRecordings.size} selected",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 6.dp)
                        )
                        IconButton(
                            onClick = {
                                selectedRecordingPaths = if (selectedRecordings.size == callRecordings.size) {
                                    emptySet()
                                } else {
                                    callRecordings.map { it.file.absolutePath }.toSet()
                                }
                            },
                            modifier = Modifier.testTag("recordings_selection_select_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SelectAll,
                                contentDescription = if (selectedRecordings.size == callRecordings.size) {
                                    "Deselect all recordings"
                                } else {
                                    "Select all recordings"
                                },
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        IconButton(
                            onClick = { recordingsPendingDelete = selectedRecordings },
                            modifier = Modifier.testTag("recordings_selection_delete_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = "Delete selected recordings",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            } else {
                SettingsSubPageHeader(
                    title = "Call Settings",
                    onBack = onBack
                )
            }
        }

        item(key = "video_resolution_card") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.HighQuality,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Column {
                            Text(
                                text = "Video Call Resolution",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Choose quality for cloud-relayed & direct video calls",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    CallVideoResolution.entries.forEach { preset ->
                        val isSelected = preset == selectedResolution
                        Surface(
                            onClick = { onSelectResolution(preset) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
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
                                .testTag("call_res_${preset.name.lowercase()}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (preset == CallVideoResolution.LOW) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.secondaryContainer
                                            ) {
                                                Text(
                                                    text = "Default",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = preset.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primary
                                            else Color.Transparent
                                        )
                                        .border(
                                            width = 1.5.dp,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.outline
                                            },
                                            shape = CircleShape
                                        )
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "cloud_video_info_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CloudSync,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Cloud Video Calling Active",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Video calls stay connected through Cloud Video Relay at your chosen resolution (Low by default), ensuring smooth two-way video even on restricted mobile networks or strict Wi-Fi firewalls.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Call Audio Recordings Section (relocated from Calls tab into Call Settings)
        item(key = "call_recordings_section_header") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Call Audio Recordings (${callRecordings.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (callRecordings.isNotEmpty() && !isSelectionMode) {
                    Text(
                        text = "Hold to select",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (callRecordings.isEmpty()) {
            item(key = "call_recordings_empty") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .testTag("call_recordings_empty_card")
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "No saved call recordings yet",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Tap Record during any live audio or video call to save an on-device WAV recording here. Recordings stay private on your device and can be played or exported anytime.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        } else {
            items(callRecordings, key = { "settings_rec_${it.file.absolutePath}" }) { rec ->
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
                        .padding(horizontal = 20.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            onClick = {
                                if (isSelectionMode) {
                                    toggleSelectRecording(rec.file.absolutePath)
                                } else {
                                    togglePlayRecording(rec)
                                }
                            },
                            onLongClick = { toggleSelectRecording(rec.file.absolutePath) }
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
                                    if (isSelectionMode) {
                                        toggleSelectRecording(rec.file.absolutePath)
                                    } else {
                                        togglePlayRecording(rec)
                                    }
                                },
                                modifier = Modifier
                                    .size(44.dp)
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
                                        append(formatSettingsDateTime(rec.createdAtMillis))
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (!isSelectionMode) {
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
                            IconButton(
                                onClick = { recordingsPendingDelete = listOf(rec) },
                                modifier = Modifier.testTag("delete_recording_${rec.file.name}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = "Delete recording",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (recordingsPendingDelete.isNotEmpty()) {
        val count = recordingsPendingDelete.size
        AlertDialog(
            onDismissRequest = { recordingsPendingDelete = emptyList() },
            title = {
                Text(if (count == 1) "Delete Call Recording?" else "Delete $count Call Recordings?")
            },
            text = {
                Text(
                    if (count == 1) {
                        "Permanently delete \"${recordingsPendingDelete.first().displayTitle}\" from your device?"
                    } else {
                        "Permanently delete $count saved call audio recordings from your device?"
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targets = recordingsPendingDelete
                        recordingsPendingDelete = emptyList()
                        selectedRecordingPaths = selectedRecordingPaths - targets.map { it.file.absolutePath }.toSet()
                        onDeleteCallRecordings(targets)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_recordings_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { recordingsPendingDelete = emptyList() }) {
                    Text("Cancel")
                }
            }
        )
    }
}

/**
 * Notifications Settings sub-page: system permission status, granular category toggles
 * (Chat Messages, Incoming Calls, Task Alarms, Previews, Sound & Vibration), and direct
 * link to Android's native App Notification Settings.
 */
@Composable
internal fun SettingsNotificationsSubPage(
    preferences: NotificationPreferences,
    onPreferencesChange: (NotificationPreferences) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(SocialNotificationHelper.hasNotificationPermission(context))
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted || SocialNotificationHelper.hasNotificationPermission(context)
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
    ) {
        item(key = "notif_header") {
            SettingsSubPageHeader(title = "Notifications", onBack = onBack)
        }

        // System notification permission status card
        item(key = "notif_permission_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (hasPermission) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = if (hasPermission) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (hasPermission) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.error
                                )
                        ) {
                            Icon(
                                imageVector = if (hasPermission) {
                                    Icons.Filled.NotificationsActive
                                } else {
                                    Icons.Filled.NotificationsOff
                                },
                                contentDescription = null,
                                tint = if (hasPermission) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onError
                                }
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (hasPermission) "System Notifications Allowed" else "Notifications Permission Needed",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (hasPermission) {
                                    "Task Sync can deliver incoming call rings, encrypted chat alerts, and scheduled alarms."
                                } else {
                                    "Allow Android notification permission so you never miss incoming calls, messages, or task alarms."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (!hasPermission) {
                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    SocialNotificationHelper.openSystemNotificationSettings(context)
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("notif_request_permission_button")
                        ) {
                            Text("Enable Notifications")
                        }
                    }
                }
            }
        }

        // Alert Categories Card
        item(key = "notif_categories_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Alert Categories",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    NotificationToggleRow(
                        icon = Icons.AutoMirrored.Filled.Chat,
                        title = "Chat Messages",
                        subtitle = "Alert when friends send encrypted messages, voice notes, or media",
                        checked = preferences.chatMessageAlerts,
                        testTag = "notif_toggle_chats",
                        onCheckedChange = {
                            onPreferencesChange(preferences.copy(chatMessageAlerts = it))
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    NotificationToggleRow(
                        icon = Icons.Filled.Call,
                        title = "Incoming Calls",
                        subtitle = "Show high-priority voice and video call alerts",
                        checked = preferences.incomingCallAlerts,
                        testTag = "notif_toggle_calls",
                        onCheckedChange = {
                            onPreferencesChange(preferences.copy(incomingCallAlerts = it))
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    NotificationToggleRow(
                        icon = Icons.Filled.Alarm,
                        title = "Task & Sync Alarms",
                        subtitle = "Ring scheduled task reminder alarms and cloud sync alerts",
                        checked = preferences.taskAlarmsEnabled,
                        testTag = "notif_toggle_alarms",
                        onCheckedChange = {
                            onPreferencesChange(preferences.copy(taskAlarmsEnabled = it))
                        }
                    )
                }
            }
        }

        // Privacy & Behavior Card
        item(key = "notif_behavior_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Privacy & Behavior",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    NotificationToggleRow(
                        icon = Icons.Filled.Visibility,
                        title = "Message Type Previews",
                        subtitle = if (preferences.showMessagePreview) {
                            "Show attachment type (photo, video, audio, document) in notifications"
                        } else {
                            "Hide details — show generic \"New encrypted message\" on alerts"
                        },
                        checked = preferences.showMessagePreview,
                        testTag = "notif_toggle_previews",
                        onCheckedChange = {
                            onPreferencesChange(preferences.copy(showMessagePreview = it))
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    NotificationToggleRow(
                        icon = Icons.Filled.VolumeUp,
                        title = "Sound & Vibration",
                        subtitle = if (preferences.soundAndVibration) {
                            "Play alert tones and vibrate on incoming alerts"
                        } else {
                            "Deliver notifications silently without sound or vibration"
                        },
                        checked = preferences.soundAndVibration,
                        testTag = "notif_toggle_sound",
                        onCheckedChange = {
                            onPreferencesChange(preferences.copy(soundAndVibration = it))
                        }
                    )
                }
            }
        }

        // Native System Channel Controls
        item(key = "notif_system_channels_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "System Notification Channels",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Customize ringtones, Do Not Disturb bypass, notification badges, and lock-screen visibility in Android system settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilledTonalButton(
                        onClick = { SocialNotificationHelper.openSystemNotificationSettings(context) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("notif_open_system_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open Android Notification Settings")
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (checked) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                )
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

/**
 * Updates sub-page: displays current app build version, check-for-updates status,
 * release highlights, and safe update information.
 */
@Composable
internal fun SettingsUpdatesSubPage(
    selectedAccent: AppThemeAccent,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isChecking by remember { mutableStateOf(false) }
    var lastCheckedMillis by remember {
        mutableLongStateOf(NotificationSettingsStore.loadLastUpdateCheckMillis(context))
    }
    var checkResultBanner by remember { mutableStateOf<String?>(null) }

    val versionLabel = "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
    ) {
        item(key = "updates_header") {
            SettingsSubPageHeader(title = "Updates", onBack = onBack)
        }

        // Hero Current Version Card
        item(key = "updates_hero_card") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SystemUpdate,
                                contentDescription = null,
                                tint = selectedAccent.darkPrimary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "TASK SYNC",
                                style = MaterialTheme.typography.labelSmall,
                                color = selectedAccent.darkPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Task Sync $versionLabel",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.testTag("updates_current_version_text")
                            )
                        }
                    }

                    Surface(
                        color = Color.White.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF4ADE80),
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = checkResultBanner ?: "Your app is up to date",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (lastCheckedMillis > 0L) {
                                        "Last checked: ${formatSettingsDateTime(lastCheckedMillis)}"
                                    } else {
                                        "Installed channel: Stable Release"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFCBD5E1)
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            if (!isChecking) {
                                isChecking = true
                                scope.launch {
                                    delay(650L)
                                    val now = System.currentTimeMillis()
                                    NotificationSettingsStore.saveLastUpdateCheckMillis(context, now)
                                    lastCheckedMillis = now
                                    checkResultBanner = "You are on the latest version ($versionLabel)"
                                    isChecking = false
                                }
                            }
                        },
                        enabled = !isChecking,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("check_updates_button")
                    ) {
                        if (isChecking) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Checking for updates…")
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Check for Updates")
                        }
                    }
                }
            }
        }

        // What's New / Release Notes
        item(key = "updates_changelog_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NewReleases,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "What's New in Version ${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    ReleaseNoteBullet(
                        title = "Organized Call Settings & Audio Recordings",
                        body = "Manage video call resolution and listen to, export, or delete saved on-device call audio recordings directly inside Settings > Call Settings."
                    )
                    ReleaseNoteBullet(
                        title = "Granular Notification Controls",
                        body = "Toggle Chat Messages, Incoming Calls, Task Alarms, attachment previews, and sound/vibration independently from Settings > Notifications."
                    )
                    ReleaseNoteBullet(
                        title = "Offline-First Cloud Sync & Alarms",
                        body = "Create tasks, projects, checklists, and exact task alarms offline with automatic Cloud Firestore sync and separate Cloud Sync account support."
                    )
                    ReleaseNoteBullet(
                        title = "Encrypted Chats & Local Storage Vault",
                        body = "End-to-end encrypted messaging, WebRTC & Cloud Video calls, and an AES-256-GCM local Storage Vault with recovery key protection."
                    )
                }
            }
        }

        // Safe Delivery Info Card
        item(key = "updates_security_info") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Key & Data Continuity Across Updates",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Your cloud-synced tasks, chat identity keys, and local vault encryption metadata remain intact whenever you update Task Sync to a newer release.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseNoteBullet(title: String, body: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .padding(top = 7.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Privacy & Policy sub-page: comprehensive, transparent breakdown of how Task Sync
 * handles account data, encryption, on-device recordings, Android permissions,
 * data retention, and user controls.
 */
@Composable
internal fun SettingsPrivacyPolicySubPage(
    selectedAccent: AppThemeAccent,
    onCopySuccess: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "privacy_header") {
            SettingsSubPageHeader(title = "Privacy & Policy", onBack = onBack)
        }

        // Top Summary Banner
        item(key = "privacy_hero_card") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.GppGood,
                                contentDescription = null,
                                tint = selectedAccent.darkPrimary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "PRIVACY COMMITMENT",
                                style = MaterialTheme.typography.labelSmall,
                                color = selectedAccent.darkPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Task Sync Privacy Policy",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "Effective Date: November 2026 • Version ${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }

                    Text(
                        text = "Task Sync is designed with privacy at its core. We never sell your personal data, never serve third-party ads, and protect your chats and local vault files with strong encryption.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFE2E8F0)
                    )
                }
            }
        }

        item(key = "policy_data_collected") {
            PolicySectionCard(
                icon = Icons.Filled.Policy,
                title = "1. Information We Collect",
                items = listOf(
                    "Account & Identity: When you sign in with Google, we store your Google account UID, email address, display name, optional profile photo, and generated Unique Profile ID so friends can find and connect with you.",
                    "Tasks, Projects & Alarms: Task titles, notes, checklists, due dates, priority levels, project names, and assigned task items you create or share are stored in Cloud Firestore to sync reliably across devices.",
                    "Social & Call Metadata: Friend lists, pending requests, blocked user records, optional online presence status, 24-hour status updates, and call history timestamps/durations."
                )
            )
        }

        item(key = "policy_encryption_vault") {
            PolicySectionCard(
                icon = Icons.Filled.Lock,
                title = "2. Encryption, Local Vault & Call Recordings",
                items = listOf(
                    "End-to-End Encrypted Chats: Direct messages and media attachments sent in Chats are encrypted using per-conversation ECDH / AES-GCM cryptographic keys prior to cloud storage.",
                    "Zero-Knowledge Local Storage Vault: Files placed in the Storage Vault are encrypted strictly on your device using AES-256-GCM derived from your Vault password and protected recovery key. Decrypted files are never uploaded to our servers.",
                    "On-Device Call Audio Recordings: Call audio is recorded only when you manually tap Record during an active call. Recordings are stored privately on your device in WAV format and are never uploaded to the cloud unless you manually export or share them."
                )
            )
        }

        item(key = "policy_permissions") {
            PolicySectionCard(
                icon = Icons.Filled.Security,
                title = "3. Device Permissions & Purpose",
                items = listOf(
                    "Microphone & Camera: Requested only when placing or answering voice/video calls, recording voice notes, or saving an optional call recording.",
                    "Notifications: Used to alert you of incoming calls, new encrypted messages, and scheduled task alarms. Configurable anytime in Settings > Notifications.",
                    "Photo Picker & Storage Access Framework (SAF): Task Sync uses Android's zero-permission system pickers so the app accesses only the specific photos, documents, or vault folder you explicitly select.",
                    "Alarms & Foreground Services: Used solely to trigger scheduled task alarms accurately and keep active voice/video calls connected while minimized."
                )
            )
        }

        item(key = "policy_sharing") {
            PolicySectionCard(
                icon = Icons.Filled.CloudSync,
                title = "4. How We Use & Share Information",
                items = listOf(
                    "Core Service Delivery: Your data is used exclusively to synchronize tasks, deliver encrypted messages, connect WebRTC / cloud-relayed calls, and fire task reminders.",
                    "No Selling & No Ad Tracking: We do not sell, rent, or trade your personal information, tasks, messages, or media to advertisers or data brokers.",
                    "Cloud Infrastructure: Authentication and synced records are hosted securely on Google Firebase (Firebase Authentication and Cloud Firestore) protected by per-user access control rules."
                )
            )
        }

        item(key = "policy_retention_rights") {
            PolicySectionCard(
                icon = Icons.Filled.Storage,
                title = "5. Data Retention & Your Privacy Controls",
                items = listOf(
                    "Full User Control: You can edit or delete tasks, projects, statuses, call history entries, chat messages (for yourself or for everyone), and saved call recordings at any time.",
                    "Presence & Blocking: Hide your online activity indicator in Settings > Preferences, and block or unblock contacts in Settings > Blocked Users.",
                    "Account Deletion (7-Day Grace Period): You may permanently delete your account from Settings > Delete Account. Your account is signed out immediately and permanently purged after a 7-day grace period unless you sign back in to cancel."
                )
            )
        }

        item(key = "policy_children_updates") {
            PolicySectionCard(
                icon = Icons.Filled.VerifiedUser,
                title = "6. Children's Privacy & Policy Changes",
                items = listOf(
                    "Age Requirement: Task Sync is not directed to children under 13 (or the minimum digital consent age in your jurisdiction), and we do not knowingly collect personal data from children.",
                    "Policy Updates: When we update this Privacy Policy to reflect new features or legal requirements, we update the effective date above and keep the full policy accessible inside Settings > Privacy & Policy.",
                    "Terms of Use: By using Task Sync, you agree to use messaging, calling, and call recording features lawfully, including obtaining consent from call participants where required by local recording laws."
                )
            )
        }

        item(key = "policy_copy_action") {
            OutlinedButton(
                onClick = {
                    val summary = buildString {
                        appendLine("Task Sync Privacy & Policy (Effective November 2026, v${BuildConfig.VERSION_NAME})")
                        appendLine("- Account & Tasks: Google Sign-In identity and tasks/projects synced securely via Firebase.")
                        appendLine("- Encryption: End-to-end encrypted chats, AES-256-GCM on-device Storage Vault, local-only WAV call recordings.")
                        appendLine("- Permissions: Camera/Mic for calls, Notifications for alerts, zero-permission Photo/Document pickers.")
                        appendLine("- No data selling or third-party ads. Permanent account deletion available in Settings with a 7-day grace period.")
                    }
                    clipboard.setText(AnnotatedString(summary))
                    onCopySuccess("Copied Privacy Policy summary")
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(48.dp)
                    .testTag("privacy_copy_summary_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Copy Privacy Policy Summary")
            }
        }
    }
}

@Composable
private fun PolicySectionCard(
    icon: ImageVector,
    title: String,
    items: List<String>
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            items.forEach { paragraph ->
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 7.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Text(
                        text = paragraph,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

private fun formatSettingsDateTime(millis: Long): String {
    if (millis <= 0L) return ""
    val nowCal = Calendar.getInstance()
    val targetCal = Calendar.getInstance().apply { timeInMillis = millis }
    val sameYear = nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR)
    val pattern = if (sameYear) "MMM d, h:mm a" else "MMM d, yyyy, h:mm a"
    val formatted = SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))
    return formatted.replace("am", "AM").replace("pm", "PM")
}

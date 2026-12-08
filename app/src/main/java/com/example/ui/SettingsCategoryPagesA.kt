package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.friends.CommunicationPreferences
import com.example.friends.MediaAttachmentHelper
import com.example.notifications.NotificationPreferences
import com.example.notifications.SocialNotificationHelper
import com.example.settings.AppSettings
import com.example.settings.AppSettingsStore
import com.example.settings.VaultAutoLockTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// --- Shared Reusable Settings Primitives ---

@Composable
internal fun SettingsSectionCard(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
    ) {
        content()
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
}

@Composable
internal fun SettingsToggleItem(
    icon: ImageVector,
    title: String,
    subtitle: String = "",
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (checked) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                )
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
internal fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String = "",
    testTag: String,
    tint: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(tint.copy(alpha = 0.14f))
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

internal fun formatSettingsTimestamp(millis: Long): String {
    if (millis <= 0L) return "Never"
    return SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault()).format(Date(millis))
}

// ============================================================================
// Category 2: Calls
// ============================================================================

@Composable
internal fun SettingsCallsPage(
    communicationPreferences: CommunicationPreferences,
    incomingCallAlertsEnabled: Boolean,
    onUpdateCommunicationPreferences: (CommunicationPreferences) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onFeedback: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val commPrefs = communicationPreferences
    val saveComm: (CommunicationPreferences) -> Unit = onUpdateCommunicationPreferences

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasMicPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted || ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPermission) {
            AppSettingsStore.openAppDetailsSettings(context)
        }
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted || ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCameraPermission) {
            AppSettingsStore.openAppDetailsSettings(context)
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "header") {
            SettingsSubPageHeader(title = "Calls", onBack = onBack)
        }

        // 1. Incoming Call Behavior
        item(key = "incoming_call_behavior_card") {
            SettingsSectionCard(
                title = "Incoming Call Behavior"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.Vibration,
                    title = "Vibration on Call",
                    subtitle = "",
                    checked = commPrefs.vibrateOnIncomingCall,
                    testTag = "comm_vibrate_incoming_switch",
                    onCheckedChange = {
                        saveComm(commPrefs.copy(vibrateOnIncomingCall = it))
                        onFeedback(if (it) "Call vibration enabled" else "Call vibration turned off")
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsToggleItem(
                    icon = Icons.Filled.NotificationsOff,
                    title = "Silence Unknown Calls",
                    subtitle = "",
                    checked = commPrefs.silenceUnknownCallers,
                    testTag = "comm_silence_unknown_switch",
                    onCheckedChange = {
                        saveComm(commPrefs.copy(silenceUnknownCallers = it))
                        onFeedback(if (it) "Unknown callers will be silenced" else "All callers will ring normally")
                    }
                )
            }
        }

        // 2. Audio & Video Call Settings
        item(key = "audio_video_call_settings_card") {
            SettingsSectionCard(
                title = "Audio & Video Call Settings"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.VolumeUp,
                    title = "Start Audio Calls on Speaker",
                    subtitle = "",
                    checked = commPrefs.startAudioOnSpeaker,
                    testTag = "calls_start_speaker_switch",
                    onCheckedChange = {
                        saveComm(commPrefs.copy(startAudioOnSpeaker = it))
                        onFeedback(if (it) "Audio calls will start on speaker" else "Audio calls will start on earpiece")
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsToggleItem(
                    icon = Icons.Filled.Videocam,
                    title = "Start Video Calls with Camera On",
                    subtitle = "",
                    checked = commPrefs.startVideoWithCameraEnabled,
                    testTag = "calls_start_camera_on_switch",
                    onCheckedChange = {
                        saveComm(commPrefs.copy(startVideoWithCameraEnabled = it))
                        onFeedback(if (it) "Video calls will start with camera on" else "Video calls will start with camera muted")
                    }
                )
            }
        }

        // 3. Incoming Call Alerts shortcut (managed in Notifications — no duplicate toggle)
        item(key = "incoming_call_alerts_shortcut") {
            SettingsSectionCard(
                title = "Incoming Call Alerts"
            ) {
                SettingsNavRow(
                    icon = Icons.Filled.Call,
                    title = if (incomingCallAlertsEnabled) {
                        "Incoming Call Alerts • Enabled"
                    } else {
                        "Incoming Call Alerts • Off"
                    },
                    testTag = "calls_open_notifications_shortcut",
                    onClick = onOpenNotificationSettings
                )
            }
        }

        // 4. Call Permissions (Microphone & Camera)
        item(key = "call_permissions_card") {
            SettingsSectionCard(
                title = "Call Permissions"
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            if (hasMicPermission) {
                                AppSettingsStore.openAppDetailsSettings(context)
                            } else {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                        .padding(vertical = 6.dp)
                        .testTag("calls_perm_microphone_row")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Microphone",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (hasMicPermission) Color(0xFFDCFCE7) else MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            text = if (hasMicPermission) "Allowed" else "Allow",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (hasMicPermission) Color(0xFF15803D) else MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            if (hasCameraPermission) {
                                AppSettingsStore.openAppDetailsSettings(context)
                            } else {
                                cameraPermLauncher.launch(Manifest.permission.CAMERA)
                            }
                        }
                        .padding(vertical = 6.dp)
                        .testTag("calls_perm_camera_row")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Videocam,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Camera",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (hasCameraPermission) Color(0xFFDCFCE7) else MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            text = if (hasCameraPermission) "Allowed" else "Allow",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (hasCameraPermission) Color(0xFF15803D) else MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

// ============================================================================
// Category 3: Tasks & Actions
// ============================================================================

// ============================================================================
// Category 4: Private Vault (Replaces Storage: Auto-Lock, Read-Only Data Records,
//             and Encrypted Backup & Restore with Password & Auth Key)
// ============================================================================

@Composable
internal fun SettingsStoragePage(
    currentUserId: String,
    appSettings: AppSettings,
    vaultState: VaultUiState,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onLockVaultNow: () -> Unit,
    onFeedback: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var breakdown by remember(currentUserId) {
        mutableStateOf(AppSettingsStore.computeStorageBreakdown(context, currentUserId))
    }

    LaunchedEffect(currentUserId) {
        breakdown = AppSettingsStore.computeStorageBreakdown(context, currentUserId)
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "header") {
            SettingsSubPageHeader(title = "Vault", onBack = onBack)
        }

        // 1. Vault Auto-Lock & Authentication
        item(key = "private_vault_card") {
            SettingsSectionCard(
                title = "Vault Auto-Lock",
                subtitle = "Zero-knowledge AES-256-GCM local file vault security"
            ) {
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

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (vaultState.hasRecoveryKey) "24-Char Recovery Key: Active" else "Recovery Key: Configure inside Vault",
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
            }
        }

        // 2. Data Records (Read-Only — Vault & local storage footprint)
        item(key = "data_records_card") {
            val totalBytes = breakdown.totalManagedBytes.coerceAtLeast(1L)
            SettingsSectionCard(
                title = "Data Records",
                subtitle = "Read-only summary of your local vault and app data footprint"
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    DataRecordCountChip(
                        label = "Vault Files",
                        value = if (vaultState.isUnlocked) "${vaultState.items.size}" else "Locked",
                        modifier = Modifier.weight(1f)
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                StorageMetricRow(
                    label = "Encrypted Vault Storage",
                    bytes = breakdown.internalVaultBytes,
                    fraction = (breakdown.internalVaultBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                )
                StorageMetricRow(
                    label = "App Cache Footprint",
                    bytes = breakdown.cacheBytes,
                    fraction = (breakdown.cacheBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                )
                StorageMetricRow(
                    label = "Preview Buffers",
                    bytes = breakdown.tempPreviewBytes,
                    fraction = (breakdown.tempPreviewBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                )
            }
        }
    }
}

@Composable
private fun DataRecordCountChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = modifier
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun StorageMetricRow(label: String, bytes: Long, fraction: Float) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(
                text = MediaAttachmentHelper.formatByteSize(bytes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }
        LinearProgressIndicator(
            progress = { fraction.coerceIn(0.02f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(4.dp))
        )
    }
}

// ============================================================================
// Category 5: Notifications
// ============================================================================

@Composable
internal fun SettingsNotificationsCategoryPage(
    preferences: NotificationPreferences,
    onPreferencesChange: (NotificationPreferences) -> Unit,
    onFeedback: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(SocialNotificationHelper.hasNotificationPermission(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = SocialNotificationHelper.hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted || SocialNotificationHelper.hasNotificationPermission(context)
    }

    val ringtonePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            val title = if (uri != null) {
                runCatching { RingtoneManager.getRingtone(context, uri)?.getTitle(context) }
                    .getOrNull()?.takeIf { it.isNotBlank() } ?: "Custom Tone"
            } else {
                "Silent"
            }
            onPreferencesChange(
                preferences.copy(
                    soundEnabled = uri != null,
                    customSoundUri = uri?.toString(),
                    customSoundTitle = title
                )
            )
            onFeedback("Notification sound set to $title")
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "notif_header") {
            SettingsSubPageHeader(title = "Notifications", onBack = onBack)
        }

        // System permission card
        item(key = "notif_perm") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (hasPermission) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                border = BorderStroke(
                    1.dp,
                    if (hasPermission) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                    else MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                ),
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
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = if (hasPermission) Icons.Filled.NotificationsActive else Icons.Filled.NotificationsOff,
                            contentDescription = null,
                            tint = if (hasPermission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = if (hasPermission) "System Notifications Allowed" else "Notifications Permission Needed",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (!hasPermission) {
                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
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

        // Alert Categories & Notification Previews
        item(key = "notif_categories") {
            SettingsSectionCard(
                title = "Alert Categories",
                subtitle = "Turn notifications on or off by feature"
            ) {
                SettingsToggleItem(
                    icon = Icons.AutoMirrored.Filled.Chat,
                    title = "Message Notifications",
                    subtitle = "Alert when contacts send encrypted messages or media",
                    checked = preferences.chatMessageAlerts,
                    testTag = "notif_toggle_chats",
                    onCheckedChange = { onPreferencesChange(preferences.copy(chatMessageAlerts = it)) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsToggleItem(
                    icon = Icons.Filled.Call,
                    title = "Incoming Call Notifications",
                    subtitle = "Alert with Answer & Decline controls for incoming voice and video calls",
                    checked = preferences.incomingCallAlerts,
                    testTag = "notif_toggle_calls",
                    onCheckedChange = {
                        onPreferencesChange(preferences.copy(incomingCallAlerts = it))
                        onFeedback(if (it) "Incoming call notifications enabled" else "Incoming call notifications turned off")
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsToggleItem(
                    icon = Icons.Filled.Visibility,
                    title = "Notification Previews",
                    subtitle = "Show message previews on alerts and lock screen",
                    checked = preferences.showMessagePreview,
                    testTag = "notif_toggle_previews",
                    onCheckedChange = { onPreferencesChange(preferences.copy(showMessagePreview = it)) }
                )
            }
        }

        // Vibration & System Channels
        item(key = "notif_vibration_channels") {
            SettingsSectionCard(
                title = "Vibration & Channels"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.Vibration,
                    title = "Vibration",
                    checked = preferences.vibrationEnabled,
                    testTag = "notif_toggle_vibration",
                    onCheckedChange = { onPreferencesChange(preferences.copy(vibrationEnabled = it)) }
                )

                FilledTonalButton(
                    onClick = { SocialNotificationHelper.openSystemNotificationSettings(context) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .testTag("notif_open_system_settings_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Android Notification Channels")
                }
            }
        }

        // Notification Sounds — kept last in Notifications
        item(key = "notif_sounds_last") {
            SettingsSectionCard(
                title = "Notification Sounds"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.VolumeUp,
                    title = "Notification Sounds",
                    checked = preferences.soundEnabled,
                    testTag = "notif_toggle_sound",
                    onCheckedChange = { onPreferencesChange(preferences.copy(soundEnabled = it)) }
                )
                OutlinedButton(
                    onClick = {
                        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                            preferences.customSoundUri?.let {
                                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it))
                            }
                        }
                        AppLockGuard.beginExternalFlow()
                        runCatching { ringtonePickerLauncher.launch(intent) }
                            .onFailure { SocialNotificationHelper.openSystemNotificationSettings(context) }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("notif_pick_sound_button")
                ) {
                    Icon(Icons.Filled.MusicNote, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Choose Notification Sound")
                }
            }
        }
    }
}

package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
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
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .accessibleSwitchSemantics(
                label = title,
                checked = checked,
                subtitle = subtitle
            )
            .padding(vertical = 6.dp)
            .testTag(testTag)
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
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.clearAndSetSemantics { }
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
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = if (subtitle.isNotBlank()) "$title. $subtitle" else title
            }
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
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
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
    onToggleIncomingCallAlerts: (Boolean) -> Unit,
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
    var hasNotifPermission by remember {
        mutableStateOf(SocialNotificationHelper.hasNotificationPermission(context))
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
                hasNotifPermission = SocialNotificationHelper.hasNotificationPermission(context)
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

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted || SocialNotificationHelper.hasNotificationPermission(context)
        if (!hasNotifPermission) {
            onFeedback("Enable notification permission in Android Settings to receive incoming call alerts")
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

        // 1. Audio calls
        item(key = "audio_calls_card") {
            SettingsSectionCard(
                title = "Audio calls"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.VolumeUp,
                    title = "Start audio calls on speaker",
                    subtitle = "Automatically route audio calls to speakerphone unless a Bluetooth or wired headset is connected",
                    checked = commPrefs.startAudioOnSpeaker,
                    testTag = "calls_start_speaker_switch",
                    onCheckedChange = {
                        saveComm(commPrefs.copy(startAudioOnSpeaker = it))
                        onFeedback(if (it) "Audio calls will start on speaker" else "Audio calls will start on earpiece")
                    }
                )
            }
        }

        // 2. Video calls
        item(key = "video_calls_card") {
            SettingsSectionCard(
                title = "Video calls"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.Videocam,
                    title = "Start video calls with camera ON",
                    subtitle = "Automatically enable your camera when starting a video call",
                    checked = commPrefs.startVideoWithCameraEnabled,
                    testTag = "calls_start_camera_on_switch",
                    onCheckedChange = {
                        saveComm(commPrefs.copy(startVideoWithCameraEnabled = it))
                        onFeedback(if (it) "Video calls will start with camera ON" else "Video calls will start with camera OFF")
                    }
                )
            }
        }

        // 3. Incoming calls
        item(key = "incoming_calls_card") {
            SettingsSectionCard(
                title = "Incoming calls"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.Call,
                    title = "Incoming call alerts",
                    subtitle = "Show incoming call notifications with ringtone and vibration",
                    checked = incomingCallAlertsEnabled,
                    testTag = "calls_incoming_alerts_switch",
                    onCheckedChange = { enabled ->
                        onToggleIncomingCallAlerts(enabled)
                        if (enabled && !hasNotifPermission) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                SocialNotificationHelper.openSystemNotificationSettings(context)
                            }
                        }
                        onFeedback(if (enabled) "Incoming call alerts enabled" else "Incoming call alerts turned off")
                    }
                )

                if (incomingCallAlertsEnabled && !hasNotifPermission) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "Notification permission is required for incoming call alerts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        SocialNotificationHelper.openSystemNotificationSettings(context)
                                    }
                                },
                                modifier = Modifier.testTag("calls_enable_notif_perm_button")
                            ) {
                                Text("Allow")
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsToggleItem(
                    icon = Icons.Filled.Vibration,
                    title = "Vibration on Call",
                    subtitle = "Vibrate when receiving an incoming call",
                    checked = commPrefs.vibrateOnIncomingCall,
                    testTag = "comm_vibrate_incoming_switch",
                    onCheckedChange = {
                        saveComm(commPrefs.copy(vibrateOnIncomingCall = it))
                        onFeedback(if (it) "Call vibration enabled" else "Call vibration turned off")
                    }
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

        // Vibration
        item(key = "notif_vibration_channels") {
            SettingsSectionCard(
                title = "Vibration"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.Vibration,
                    title = "Vibration",
                    checked = preferences.vibrationEnabled,
                    testTag = "notif_toggle_vibration",
                    onCheckedChange = { onPreferencesChange(preferences.copy(vibrationEnabled = it)) }
                )
            }
        }

        // Notification Sounds — single built-in natural MediaChat tone
        item(key = "notif_sounds_last") {
            SettingsSectionCard(
                title = "Notification Sounds"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.VolumeUp,
                    title = "Notification & Call Sounds",
                    subtitle = "Play MediaChat's built-in natural tone for incoming calls and alerts",
                    checked = preferences.soundEnabled,
                    testTag = "notif_toggle_sound",
                    onCheckedChange = { onPreferencesChange(preferences.copy(soundEnabled = it)) }
                )
            }
        }
    }
}

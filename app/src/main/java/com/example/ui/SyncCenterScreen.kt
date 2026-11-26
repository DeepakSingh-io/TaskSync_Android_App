package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.SyncLogEntry
import com.example.data.SyncLogKind
import com.example.data.SyncedProject
import com.example.data.SyncedTask
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep

@Composable
fun SyncCenterScreen(
    syncStatus: SyncStatusUi,
    isForceSyncing: Boolean,
    tasksState: UiState<List<SyncedTask>>,
    projectsState: UiState<List<SyncedProject>>,
    syncLogs: List<SyncLogEntry>,
    syncDisplayName: String?,
    syncEmail: String?,
    primaryAppEmail: String?,
    isUsingSeparateSyncAccount: Boolean,
    onToggleManualOffline: (Boolean) -> Unit,
    onForceSyncNow: () -> Unit,
    onChangeSyncAccount: () -> Unit,
    onResetSyncToAppAccount: () -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (onBack != null) {
        BackHandler { onBack() }
    }
    val pendingTasks = remember(tasksState) {
        (tasksState as? UiState.Success)?.data?.filter { it.hasPendingWrites }.orEmpty()
    }
    val pendingProjects = remember(projectsState) {
        (projectsState as? UiState.Success)?.data?.filter { it.hasPendingWrites }.orEmpty()
    }
    var activityHistoryExpanded by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .align(Alignment.TopCenter)
        ) {
            item(key = "header") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (onBack != null) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("sync_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Profile")
                        }
                    }
                    Text(
                        text = stringResource(R.string.sync_center_title),
                        style = MaterialTheme.typography.headlineMedium
                    )
                }
            }

            // Hero Sync Engine Card
            item(key = "sync_hero") {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(
                            Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep))
                        )
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (syncStatus.isEffectivelyOnline) {
                                                Color(0xFF14B8A6).copy(alpha = 0.22f)
                                            } else {
                                                Color(0xFFFBBF24).copy(alpha = 0.22f)
                                            }
                                        )
                                ) {
                                    Icon(
                                        imageVector = if (syncStatus.isEffectivelyOnline) {
                                            Icons.Filled.CloudDone
                                        } else {
                                            Icons.Filled.CloudOff
                                        },
                                        contentDescription = null,
                                        tint = if (syncStatus.isEffectivelyOnline) {
                                            com.example.ui.theme.LocalAppThemeAccent.current.darkPrimary
                                        } else {
                                            Color(0xFFFBBF24)
                                        }
                                    )
                                }
                                Column {
                                    Text(
                                        text = stringResource(R.string.sync_health_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Color.White
                                    )
                                    Text(
                                        text = when {
                                            syncStatus.isManualOffline -> "Offline Mode (Paused Manually)"
                                            !syncStatus.isDeviceOnline -> "No Internet Connection"
                                            syncStatus.totalPendingCount > 0 -> "Uploading ${syncStatus.totalPendingCount} pending item(s)"
                                            else -> "Up to date with Cloud Firestore"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFCBD5E1)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Live Telemetry Grid
                        val heroAccent = com.example.ui.theme.LocalAppThemeAccent.current.darkPrimary
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SyncTelemetryTile(
                                icon = if (syncStatus.isDeviceOnline) Icons.Filled.Wifi else Icons.Filled.WifiOff,
                                label = "DEVICE",
                                value = if (syncStatus.isDeviceOnline) "Online" else "Offline",
                                accent = if (syncStatus.isDeviceOnline) heroAccent else Color(0xFFF87171),
                                modifier = Modifier.weight(1f)
                            )
                            SyncTelemetryTile(
                                icon = Icons.Filled.Storage,
                                label = "LOCAL CACHE",
                                value = "Persistent",
                                accent = Color(0xFF93C5FD),
                                modifier = Modifier.weight(1f)
                            )
                            SyncTelemetryTile(
                                icon = Icons.Filled.CloudUpload,
                                label = "QUEUED",
                                value = "${syncStatus.totalPendingCount}",
                                accent = if (syncStatus.totalPendingCount > 0) Color(0xFFFBBF24) else heroAccent,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Text(
                            text = syncStatus.lastSyncedAtMillis?.let {
                                "LAST SYNCED • ${formatRelativeSyncTime(it)}"
                            } ?: stringResource(R.string.sync_last_synced_never),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A3B8)
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        Button(
                            onClick = onForceSyncNow,
                            enabled = !isForceSyncing,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("sync_now_button")
                        ) {
                            if (isForceSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.sync_syncing_button))
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Sync,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.sync_now_button))
                            }
                        }
                    }
                }
            }

            // Work Offline Mode Toggle Card
            item(key = "offline_switch_card") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.sync_offline_mode_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.sync_offline_mode_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = syncStatus.isManualOffline,
                            onCheckedChange = onToggleManualOffline,
                            modifier = Modifier.testTag("offline_mode_switch")
                        )
                    }
                }
            }


            // Pending Sync Queue Section
            item(key = "pending_queue_section") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.sync_queue_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "${pendingTasks.size + pendingProjects.size} pending",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (pendingTasks.isNotEmpty() || pendingProjects.isNotEmpty()) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))

                        if (pendingTasks.isEmpty() && pendingProjects.isEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CloudDone,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.sync_queue_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                pendingTasks.forEach { item ->
                                    PendingQueueRow(
                                        typeLabel = "TASK",
                                        title = item.task.title,
                                        waitingForNetwork = !syncStatus.isEffectivelyOnline
                                    )
                                }
                                pendingProjects.forEach { item ->
                                    PendingQueueRow(
                                        typeLabel = "PROJECT",
                                        title = item.project.name,
                                        waitingForNetwork = !syncStatus.isEffectivelyOnline
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Cloud Sync Account (placed above Sync Activity Log History)
            item(key = "account_card") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Cloud Sync Account",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isUsingSeparateSyncAccount) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                }
                            ) {
                                Text(
                                    text = if (isUsingSeparateSyncAccount) "Separate Sync" else "App Account",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isUsingSeparateSyncAccount) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = syncDisplayName?.takeIf { it.isNotBlank() } ?: "Google Sync Account",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                if (!syncEmail.isNullOrBlank()) {
                                    Text(
                                        text = syncEmail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("sync_active_email")
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = if (isUsingSeparateSyncAccount) {
                                "Tasks & Projects are syncing to this separate Google account. Your Profile, Chats, and Calls remain on ${primaryAppEmail ?: "your main app account"}."
                            } else {
                                "Choose a different Google account solely for Tasks & Projects cloud sync without changing your Profile, Chats, or Calls account."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(modifier = Modifier.height(14.dp))
                        FilledTonalButton(
                            onClick = onChangeSyncAccount,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("sync_change_account_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SwitchAccount,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Change Sync Account")
                        }
                        if (isUsingSeparateSyncAccount) {
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onResetSyncToAppAccount,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("sync_reset_account_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.RestartAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Use Main App Account")
                            }
                        }
                    }
                }
            }

            // Collapsible Dropdown: Sync Activity Log History
            item(key = "activity_log_history_dropdown") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { activityHistoryExpanded = !activityHistoryExpanded }
                                .padding(16.dp)
                                .testTag("sync_activity_history_dropdown")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondaryContainer)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Sync Activity Log History",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (syncLogs.isEmpty()) {
                                        "No recent sync events"
                                    } else {
                                        "${syncLogs.size} event(s) • Tap to ${if (activityHistoryExpanded) "hide" else "view"}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (activityHistoryExpanded) {
                                    Icons.Filled.ExpandLess
                                } else {
                                    Icons.Filled.ExpandMore
                                },
                                contentDescription = if (activityHistoryExpanded) {
                                    "Collapse sync activity log history"
                                } else {
                                    "Expand sync activity log history"
                                },
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(visible = activityHistoryExpanded) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                            ) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Spacer(modifier = Modifier.height(4.dp))
                                if (syncLogs.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.sync_activity_empty),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    syncLogs.take(15).forEach { entry ->
                                        SyncLogRow(entry = entry)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SyncTelemetryTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color.White.copy(alpha = 0.08f),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF94A3B8)
            )
        }
    }
}

@Composable
private fun PendingQueueRow(
    typeLabel: String,
    title: String,
    waitingForNetwork: Boolean
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.CloudUpload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "$typeLabel • ${if (waitingForNetwork) "Waiting for network" else "Uploading…"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SyncLogRow(entry: SyncLogEntry) {
    val icon = when (entry.kind) {
        SyncLogKind.SYNCED -> Icons.Filled.CloudDone
        SyncLogKind.QUEUED -> Icons.Filled.CloudUpload
        SyncLogKind.NETWORK -> Icons.Filled.Sync
        SyncLogKind.ERROR -> Icons.Filled.ErrorOutline
    }
    val tint = when (entry.kind) {
        SyncLogKind.SYNCED -> MaterialTheme.colorScheme.primary
        SyncLogKind.QUEUED -> MaterialTheme.colorScheme.tertiary
        SyncLogKind.NETWORK -> MaterialTheme.colorScheme.secondary
        SyncLogKind.ERROR -> MaterialTheme.colorScheme.error
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = formatLogTime(entry.timestampMillis),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ProjectIcon
import com.example.data.TaskPriority
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun SyncStatusPill(
    status: SyncStatusUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isOffline = !status.isEffectivelyOnline
    val hasPending = status.totalPendingCount > 0

    val targetContainer = when {
        isOffline && hasPending -> MaterialTheme.colorScheme.tertiaryContainer
        isOffline -> MaterialTheme.colorScheme.surfaceVariant
        status.isSyncing -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val targetContent = when {
        isOffline && hasPending -> MaterialTheme.colorScheme.onTertiaryContainer
        isOffline -> MaterialTheme.colorScheme.onSurfaceVariant
        status.isSyncing -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val containerColor by animateColorAsState(targetValue = targetContainer, label = "syncPillBg")
    val contentColor by animateColorAsState(targetValue = targetContent, label = "syncPillFg")

    val icon = when {
        isOffline && hasPending -> Icons.Filled.CloudUpload
        isOffline -> Icons.Filled.CloudOff
        status.isSyncing -> Icons.Filled.Sync
        else -> Icons.Filled.CloudDone
    }

    val label = when {
        isOffline && hasPending -> stringResource(R.string.sync_status_offline_queued, status.totalPendingCount)
        status.isManualOffline -> stringResource(R.string.sync_status_offline)
        !status.isDeviceOnline -> stringResource(R.string.sync_status_no_network)
        status.isSyncing -> stringResource(R.string.sync_status_syncing, status.totalPendingCount.coerceAtLeast(1))
        else -> stringResource(R.string.sync_status_synced)
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .testTag("sync_status_pill")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun PriorityPill(
    priority: TaskPriority,
    modifier: Modifier = Modifier
) {
    Surface(
        color = priority.accentColor.copy(alpha = 0.14f),
        contentColor = priority.accentColor,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(priority.accentColor)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = priority.label.uppercase(),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

fun projectIconVector(icon: ProjectIcon): ImageVector = when (icon) {
    ProjectIcon.INBOX -> Icons.Filled.Inbox
    ProjectIcon.WORK -> Icons.Filled.Work
    ProjectIcon.HOME -> Icons.Filled.Home
    ProjectIcon.BOLT -> Icons.Filled.Bolt
    ProjectIcon.STAR -> Icons.Filled.Star
    ProjectIcon.FOLDER -> Icons.Filled.Folder
}

fun startOfTodayMillis(): Long {
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

fun endOfTodayMillis(): Long {
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 23)
        set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 59)
        set(Calendar.MILLISECOND, 999)
    }
    return cal.timeInMillis
}

fun isDueToday(dueDateMillis: Long?): Boolean {
    if (dueDateMillis == null) return false
    return dueDateMillis in startOfTodayMillis()..endOfTodayMillis()
}

fun isDueOverdue(dueDateMillis: Long?, completed: Boolean): Boolean {
    if (dueDateMillis == null || completed) return false
    return dueDateMillis < startOfTodayMillis()
}

fun formatDueDateLabel(dueDateMillis: Long): String {
    val todayStart = startOfTodayMillis()
    val tomorrowStart = todayStart + 86_400_000L
    val dayAfterStart = tomorrowStart + 86_400_000L
    val datePart = when {
        dueDateMillis in todayStart until tomorrowStart -> "Today"
        dueDateMillis in tomorrowStart until dayAfterStart -> "Tomorrow"
        else -> SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(dueDateMillis))
    }
    val timePart = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(dueDateMillis))
    return "$datePart • $timePart"
}

/**
 * Material 3 DatePicker returns UTC midnight epoch millis for the picked calendar date.
 * Extract YEAR/MONTH/DAY in UTC so negative local offsets (e.g. PST) don't shift back by 1 day.
 */
fun combineUtcDateAndLocalTime(utcDateMillis: Long, hourOfDay: Int, minute: Int): Long {
    val utcCal = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
        timeInMillis = utcDateMillis
    }
    return Calendar.getInstance().apply {
        set(Calendar.YEAR, utcCal.get(Calendar.YEAR))
        set(Calendar.MONTH, utcCal.get(Calendar.MONTH))
        set(Calendar.DAY_OF_MONTH, utcCal.get(Calendar.DAY_OF_MONTH))
        set(Calendar.HOUR_OF_DAY, hourOfDay)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}

fun formatLogTime(timestampMillis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestampMillis))

fun formatRelativeSyncTime(timestampMillis: Long): String =
    SimpleDateFormat("h:mm:ss a", Locale.getDefault()).format(Date(timestampMillis))

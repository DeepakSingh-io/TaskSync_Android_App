package com.example.ui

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.example.data.SyncedTask
import com.example.friends.AssignedTaskKind
import com.example.friends.FriendRecord
import com.example.friends.SharedTaskItem
import com.example.friends.UserPresence
import com.example.sync.SyncAlarmScheduler
import com.example.sync.SyncSchedulePrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AlarmSectionTab(
    val shortTitle: String,
    val fullTitle: String,
    val icon: ImageVector,
    val testTag: String
) {
    ALARM("Alarm", "Current Alarm", Icons.Filled.Alarm, "alarms_bottom_tab_alarm"),
    TASK_ALARM("Task Alarm", "Task Alarms", Icons.Filled.TaskAlt, "alarms_bottom_tab_task")
}

private enum class TaskAlarmSourceTab(val label: String, val tag: String) {
    CREATED("Created", "task_alarm_source_created"),
    RECEIVED("Received", "task_alarm_source_received"),
    SENT("Sent", "task_alarm_source_sent")
}

@Composable
fun AlarmsScreen(
    currentUserId: String,
    tasksState: UiState<List<SyncedTask>>,
    armedTaskAlarmIds: Set<String>,
    friends: List<FriendRecord>,
    presences: Map<String, UserPresence>,
    incomingSharedItems: List<SharedTaskItem>,
    outgoingSharedItems: List<SharedTaskItem>,
    notificationCount: Int,
    onOpenNotifications: () -> Unit,
    onOpenTaskEditor: (SyncedTask) -> Unit,
    onCancelTaskAlarm: (String, String) -> Unit,
    onArmAssignedAlarm: (SharedTaskItem, String) -> Unit,
    onCancelAssignedAlarm: (SharedTaskItem) -> Unit,
    onSaveAssignedAlarmAsTask: (SharedTaskItem) -> Unit,
    onDeleteAssignedForMe: (SharedTaskItem) -> Unit,
    onDeleteAssignedForEveryone: (SharedTaskItem) -> Unit,
    onScheduleFeedback: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val schedulePrefs = remember(context) { SyncSchedulePrefs(context) }
    var currentAlarmConfig by remember { mutableStateOf(schedulePrefs.load()) }
    var schedulerRefreshKey by remember { mutableIntStateOf(0) }

    val armedTasks = remember(tasksState, armedTaskAlarmIds) {
        (tasksState as? UiState.Success)?.data
            .orEmpty()
            .filter { !it.task.completed && it.task.id in armedTaskAlarmIds }
            .sortedBy { it.task.dueDateMillis ?: Long.MAX_VALUE }
    }

    val incomingAlarmTasks = remember(incomingSharedItems) {
        incomingSharedItems.filter { it.taskKindEnum == AssignedTaskKind.ALARM }
    }
    val outgoingAlarmTasks = remember(outgoingSharedItems) {
        outgoingSharedItems.filter { it.taskKindEnum == AssignedTaskKind.ALARM }
    }
    val friendsByUid = remember(friends) {
        friends.associateBy { it.friendUid }
    }

    var selectedSection by remember { mutableStateOf(AlarmSectionTab.ALARM) }
    var taskAlarmSourceTab by remember { mutableStateOf(TaskAlarmSourceTab.CREATED) }

    val activeSimpleAlarmCount = if (currentAlarmConfig.enabled) 1 else 0
    val receivedAlarmCount = remember(incomingAlarmTasks) {
        incomingAlarmTasks.count { !it.deletedForEveryone }
    }
    val sentAlarmCount = remember(outgoingAlarmTasks) {
        outgoingAlarmTasks.count { !it.deletedForEveryone }
    }
    val totalTaskAlarmsCount = armedTasks.size + receivedAlarmCount + sentAlarmCount

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .align(Alignment.TopCenter)
        ) {
            item(key = "alarms_header") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Alarms",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(
                        onClick = onOpenNotifications,
                        modifier = Modifier.testTag("alarms_notifications_button")
                    ) {
                        BadgedBox(
                            badge = {
                                if (notificationCount > 0) {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.tertiary,
                                        contentColor = MaterialTheme.colorScheme.onTertiary
                                    ) {
                                        Text("$notificationCount")
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Notifications,
                                contentDescription = "Notifications"
                            )
                        }
                    }
                }
            }

            // Set Alarms Card at top
            item(key = "simple_alarm_setter_top") {
                SyncSchedulerCard(
                    onStatusFeedback = onScheduleFeedback,
                    externalRefreshKey = schedulerRefreshKey,
                    onConfigUpdated = { updated -> currentAlarmConfig = updated }
                )
            }

            // Directly below Set Alarms card: 2 Horizontal Sections — Alarm | Task Alarm
            item(key = "alarm_section_selector") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    AlarmSectionTab.entries.forEach { section ->
                        val isSelected = selectedSection == section
                        val count = when (section) {
                            AlarmSectionTab.ALARM -> activeSimpleAlarmCount
                            AlarmSectionTab.TASK_ALARM -> totalTaskAlarmsCount
                        }
                        Surface(
                            onClick = { selectedSection = section },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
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
                                .weight(1f)
                                .height(54.dp)
                                .testTag(section.testTag)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 10.dp)
                            ) {
                                Icon(
                                    imageVector = section.icon,
                                    contentDescription = section.fullTitle,
                                    tint = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = section.shortTitle,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (count > 0) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        }
                                    ) {
                                        Text(
                                            text = "$count",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            },
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Active Section Content
            when (selectedSection) {
                AlarmSectionTab.ALARM -> {
                    if (!currentAlarmConfig.enabled) {
                        item(key = "section_alarm_empty") {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "No simple alarm set yet. Pick a date, time, and repeat schedule above, then tap Set Alarm.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    } else {
                        item(key = "section_alarm_active_card") {
                            val fmt = remember { SimpleDateFormat("EEE, MMM d 'at' h:mm a", Locale.US) }
                            val timeLabel = if (currentAlarmConfig.triggerAtMillis > 0L) {
                                fmt.format(Date(currentAlarmConfig.triggerAtMillis))
                                    .replace("am", "AM")
                                    .replace("pm", "PM")
                            } else {
                                "Scheduled"
                            }
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("active_simple_alarm_card")
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(16.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.primaryContainer)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Alarm,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = timeLabel,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Repeat,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    text = "${currentAlarmConfig.repeatDisplayLabel()} • ${currentAlarmConfig.toneTitle}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            SyncAlarmScheduler.cancelScheduledSync(context)
                                            currentAlarmConfig = schedulePrefs.load()
                                            schedulerRefreshKey++
                                            onScheduleFeedback("Current alarm cancelled")
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("active_alarm_cancel_button")
                                    ) {
                                        Icon(
                                            Icons.Filled.AlarmOff,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Cancel Alarm")
                                    }
                                }
                            }
                        }
                    }
                }

                AlarmSectionTab.TASK_ALARM -> {
                    // Created (default) | Received | Sent inside Task Alarm
                    item(key = "task_alarm_source_toggle") {
                        TaskAlarmSourceToggle(
                            selectedTab = taskAlarmSourceTab,
                            createdCount = armedTasks.size,
                            receivedCount = receivedAlarmCount,
                            sentCount = sentAlarmCount,
                            onSelect = { taskAlarmSourceTab = it }
                        )
                    }

                    when (taskAlarmSourceTab) {
                        TaskAlarmSourceTab.CREATED -> {
                            if (armedTasks.isEmpty()) {
                                item(key = "task_alarms_empty") {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "No created task alarms set yet. Create or edit a task with a due date and time, then enable its alarm.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                }
                            } else {
                                items(armedTasks, key = { it.task.id }) { syncedTask ->
                                    val task = syncedTask.task
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { onOpenTaskEditor(syncedTask) }
                                            .testTag("armed_task_alarm_${task.id}")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(14.dp)
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Alarm,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = task.title,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = task.dueDateMillis?.let { formatDueDateLabel(it) } ?: "Scheduled",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            PriorityPill(priority = task.priorityEnum)
                                            IconButton(
                                                onClick = { onCancelTaskAlarm(task.id, task.title) }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.AlarmOff,
                                                    contentDescription = "Cancel task alarm",
                                                    tint = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        TaskAlarmSourceTab.RECEIVED, TaskAlarmSourceTab.SENT -> {
                            val isIncoming = taskAlarmSourceTab == TaskAlarmSourceTab.RECEIVED
                            val displayedAlarmItems = if (isIncoming) incomingAlarmTasks else outgoingAlarmTasks

                            if (displayedAlarmItems.isEmpty()) {
                                item(key = "assigned_alarms_empty_${taskAlarmSourceTab.name}") {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = if (isIncoming) {
                                                "No received alarm tasks yet. Alarm tasks shared with you by other users will appear here."
                                            } else {
                                                "No sent alarm tasks yet. Alarm tasks you share to chats will appear here."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                }
                            } else {
                                items(displayedAlarmItems, key = { "alarm_${taskAlarmSourceTab.name}_${it.id}" }) { item ->
                                    val peerUid = if (isIncoming) item.senderUid else item.recipientUid
                                    val friendRecord = friendsByUid[peerUid]
                                    val peerName = friendRecord?.resolvedDisplayName(presences[peerUid])
                                        ?: presences[peerUid]?.displayName?.takeIf { it.isNotBlank() }
                                        ?: if (isIncoming) {
                                            item.senderName.ifBlank { "Chat" }
                                        } else {
                                            item.recipientName?.takeIf { it.isNotBlank() } ?: "Chat"
                                        }
                                    val peerHandle = if (isIncoming) {
                                        item.senderHandle
                                    } else {
                                        item.recipientHandle ?: friendRecord?.friendHandle.orEmpty()
                                    }
                                    val isArmed = assignedAlarmKey(item.id) in armedTaskAlarmIds

                                    AssignedTaskCard(
                                        item = item,
                                        isIncoming = isIncoming,
                                        currentUserId = currentUserId,
                                        peerDisplayName = peerName,
                                        peerHandle = peerHandle,
                                        isAlarmArmed = isArmed,
                                        onArmAlarm = if (isIncoming) {
                                            { onArmAssignedAlarm(item, peerName) }
                                        } else null,
                                        onCancelAlarm = if (isIncoming) {
                                            { onCancelAssignedAlarm(item) }
                                        } else null,
                                        onSaveToMyTasks = if (isIncoming) {
                                            { onSaveAssignedAlarmAsTask(item) }
                                        } else null,
                                        onDeleteForMe = { onDeleteAssignedForMe(item) },
                                        onDeleteForEveryone = { onDeleteAssignedForEveryone(item) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "bottom_list_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun TaskAlarmSourceToggle(
    selectedTab: TaskAlarmSourceTab,
    createdCount: Int,
    receivedCount: Int,
    sentCount: Int,
    onSelect: (TaskAlarmSourceTab) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            TaskAlarmSourceTab.entries.forEach { tab ->
                val isSelected = selectedTab == tab
                val badgeCount = when (tab) {
                    TaskAlarmSourceTab.CREATED -> createdCount
                    TaskAlarmSourceTab.RECEIVED -> receivedCount
                    TaskAlarmSourceTab.SENT -> sentCount
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                    contentColor = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect(tab) }
                        .testTag(tab.tag)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp)
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (badgeCount > 0) {
                            Spacer(modifier = Modifier.width(5.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.22f)
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                }
                            ) {
                                Text(
                                    text = "$badgeCount",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

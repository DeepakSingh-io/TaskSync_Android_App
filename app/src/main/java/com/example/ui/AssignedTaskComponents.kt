package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddTask
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.AlarmOn
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.data.TaskPriority
import com.example.friends.AssignedTaskKind
import com.example.friends.FriendRecord
import com.example.friends.SharedTaskItem
import com.example.friends.UserPresence
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal fun assignedAlarmKey(shareId: String): String = "assigned_$shareId"

internal enum class AssignedDirectionTab {
    RECEIVED,
    SENT
}

@Composable
internal fun AssignedDirectionToggle(
    selectedTab: AssignedDirectionTab,
    receivedCount: Int,
    sentCount: Int,
    onSelect: (AssignedDirectionTab) -> Unit,
    tagPrefix: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 680.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            val receivedSelected = selectedTab == AssignedDirectionTab.RECEIVED
            val sentSelected = selectedTab == AssignedDirectionTab.SENT

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (receivedSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                contentColor = if (receivedSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(AssignedDirectionTab.RECEIVED) }
                    .testTag("${tagPrefix}_received_tab")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp)
                ) {
                    Text(
                        text = "Received",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (receivedSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                    if (receivedCount > 0) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (receivedSelected) {
                                MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.2f)
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            }
                        ) {
                            Text(
                                text = "$receivedCount",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (receivedSelected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (sentSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                contentColor = if (sentSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(AssignedDirectionTab.SENT) }
                    .testTag("${tagPrefix}_sent_tab")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp)
                ) {
                    Text(
                        text = "Sent",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (sentSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                    if (sentCount > 0) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (sentSelected) {
                                MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.2f)
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            }
                        ) {
                            Text(
                                text = "$sentCount",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (sentSelected) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssignedTaskCard(
    item: SharedTaskItem,
    isIncoming: Boolean,
    currentUserId: String,
    peerDisplayName: String,
    peerHandle: String,
    isAlarmArmed: Boolean = false,
    onSaveToMyTasks: (() -> Unit)? = null,
    onArmAlarm: (() -> Unit)? = null,
    onCancelAlarm: (() -> Unit)? = null,
    onDeleteForMe: () -> Unit,
    onDeleteForEveryone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showDeleteEveryoneConfirm by remember { mutableStateOf(false) }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onArmAlarm?.invoke()
    }

    if (item.deletedForEveryone) {
        val deletedLabel = if (item.deletedByUid == currentUserId) {
            "You deleted this ${if (item.taskKindEnum == AssignedTaskKind.ALARM) "alarm task" else "task"} for everyone"
        } else {
            val by = item.deletedByName?.takeIf { it.isNotBlank() } ?: peerDisplayName
            "$by deleted this ${if (item.taskKindEnum == AssignedTaskKind.ALARM) "alarm task" else "task"} for everyone"
        }
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.7f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            modifier = modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .testTag("assigned_deleted_card_${item.id}")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Block,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = deletedLabel,
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (isIncoming) "From $peerDisplayName" else "To $peerDisplayName",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                }
                TextButton(
                    onClick = onDeleteForMe,
                    modifier = Modifier.testTag("assigned_remove_tombstone_${item.id}")
                ) {
                    Text("Remove")
                }
            }
        }
        return
    }

    val isAlarmTask = item.taskKindEnum == AssignedTaskKind.ALARM
    val triggerMs = item.alarmTimeMillis?.takeIf { it > 0L }
    val isFutureAlarm = triggerMs != null && triggerMs > System.currentTimeMillis()
    val alarmFormatted = remember(triggerMs) {
        triggerMs?.let {
            SimpleDateFormat("EEE, MMM d • HH:mm", Locale.getDefault()).format(Date(it))
        }
    }
    val actionButtonPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (isAlarmTask && isAlarmArmed) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
            }
        ),
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 680.dp)
            .testTag("assigned_task_card_${item.id}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            // Top Row: Sender/Recipient + Priority
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (isAlarmTask) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                }
                            )
                    ) {
                        Icon(
                            imageVector = if (isAlarmTask) Icons.Filled.Alarm else Icons.Filled.Person,
                            contentDescription = null,
                            tint = if (isAlarmTask) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = if (isIncoming) "From $peerDisplayName" else "To $peerDisplayName",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (peerHandle.isNotBlank()) {
                            Text(
                                text = peerHandle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                PriorityPill(priority = item.priorityEnum)
            }

            // Title & Notes
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (item.notes.isNotBlank()) {
                    Text(
                        text = item.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Alarm / Due Date Row (FlowRow for responsive narrow screens)
            if (alarmFormatted != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isAlarmTask) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        contentColor = if (isAlarmTask) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = if (isAlarmTask) Icons.Filled.Alarm else Icons.Filled.CalendarToday,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = alarmFormatted,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (isAlarmTask && isIncoming) {
                        val badgeLabel = when {
                            isAlarmArmed -> "ARMED"
                            isFutureAlarm -> "NOT ARMED"
                            else -> "TIME PASSED"
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                isAlarmArmed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                isFutureAlarm -> MaterialTheme.colorScheme.tertiaryContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Text(
                                text = badgeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = when {
                                    isAlarmArmed -> MaterialTheme.colorScheme.primary
                                    isFutureAlarm -> MaterialTheme.colorScheme.onTertiaryContainer
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            // Action Buttons Row (Arm/Save + Delete + Delete for everyone)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isIncoming && isAlarmTask && isFutureAlarm && onArmAlarm != null && onCancelAlarm != null) {
                    if (isAlarmArmed) {
                        OutlinedButton(
                            onClick = onCancelAlarm,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = actionButtonPadding,
                            modifier = Modifier.testTag("assigned_cancel_alarm_${item.id}")
                        ) {
                            Icon(Icons.Filled.AlarmOff, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Cancel Alarm")
                        }
                    } else {
                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (!granted) {
                                        notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        return@Button
                                    }
                                }
                                onArmAlarm()
                            },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = actionButtonPadding,
                            modifier = Modifier.testTag("assigned_arm_alarm_${item.id}")
                        ) {
                            Icon(Icons.Filled.AlarmOn, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Arm Alarm")
                        }
                    }
                }

                if (isIncoming && onSaveToMyTasks != null) {
                    if (isAlarmTask) {
                        OutlinedButton(
                            onClick = onSaveToMyTasks,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = actionButtonPadding,
                            modifier = Modifier.testTag("assigned_save_task_${item.id}")
                        ) {
                            Icon(Icons.Filled.AddTask, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Save")
                        }
                    } else {
                        Button(
                            onClick = onSaveToMyTasks,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = actionButtonPadding,
                            modifier = Modifier.testTag("assigned_save_task_${item.id}")
                        ) {
                            Icon(Icons.Filled.AddTask, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Save to Tasks")
                        }
                    }
                }

                OutlinedButton(
                    onClick = onDeleteForMe,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = actionButtonPadding,
                    modifier = Modifier.testTag("assigned_delete_me_${item.id}")
                ) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Delete")
                }

                OutlinedButton(
                    onClick = { showDeleteEveryoneConfirm = true },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = actionButtonPadding,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("assigned_delete_everyone_${item.id}")
                ) {
                    Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Delete for everyone")
                }
            }
        }
    }

    if (showDeleteEveryoneConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteEveryoneConfirm = false },
            title = { Text("Delete for everyone?") },
            text = {
                Text(
                    if (isAlarmTask) {
                        "This will delete \"${item.title}\" for both you and $peerDisplayName and cancel its reminder."
                    } else {
                        "This will delete \"${item.title}\" for both you and $peerDisplayName."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteEveryoneConfirm = false
                        onDeleteForEveryone()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_everyone_button")
                ) {
                    Text("Delete for everyone")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteEveryoneConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssignTaskDialog(
    taskKind: AssignedTaskKind,
    friends: List<FriendRecord>,
    presences: Map<String, UserPresence>,
    onDismiss: () -> Unit,
    onAssign: (
        friend: FriendRecord,
        title: String,
        notes: String,
        priority: TaskPriority,
        alarmTimeMillis: Long?
    ) -> Unit
) {
    val isAlarm = taskKind == AssignedTaskKind.ALARM
    var selectedFriend by remember(friends) { mutableStateOf(friends.firstOrNull()) }
    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf(if (isAlarm) TaskPriority.HIGH else TaskPriority.MEDIUM) }

    val initialCal = remember {
        Calendar.getInstance().apply {
            add(Calendar.MINUTE, 15)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }
    var hasOptionalDueDate by remember { mutableStateOf(isAlarm) }
    var selectedDateMillis by remember { mutableLongStateOf(initialCal.timeInMillis) }
    var selectedHour by remember { mutableIntStateOf(initialCal.get(Calendar.HOUR_OF_DAY)) }
    var selectedMinute by remember { mutableIntStateOf(initialCal.get(Calendar.MINUTE)) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var timeError by remember { mutableStateOf<String?>(null) }

    fun computeTriggerMillis(): Long {
        val dateCal = Calendar.getInstance().apply { timeInMillis = selectedDateMillis }
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, dateCal.get(Calendar.YEAR))
            set(Calendar.MONTH, dateCal.get(Calendar.MONTH))
            set(Calendar.DAY_OF_MONTH, dateCal.get(Calendar.DAY_OF_MONTH))
            set(Calendar.HOUR_OF_DAY, selectedHour)
            set(Calendar.MINUTE, selectedMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Icon(
                        imageVector = if (isAlarm) Icons.Filled.Alarm else Icons.Filled.AddTask,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = if (isAlarm) "Assign Alarm Task" else "Assign Normal Task",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                if (friends.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Add someone in the Chats tab first to assign tasks or alarm tasks to them.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    Text(
                        text = "Select Chat",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        friends.forEach { friend ->
                            val label = friend.resolvedDisplayName(presences[friend.friendUid])
                            val chosen = selectedFriend?.friendUid == friend.friendUid
                            FilterChip(
                                selected = chosen,
                                onClick = { selectedFriend = friend },
                                label = { Text(label, maxLines = 1) },
                                leadingIcon = if (chosen) {
                                    {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                ),
                                modifier = Modifier.testTag("assign_friend_chip_${friend.friendUid}")
                            )
                        }
                    }

                    OutlinedTextField(
                        value = title,
                        onValueChange = { if (it.length <= 120) title = it },
                        label = { Text(if (isAlarm) "Alarm task title" else "Task title") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("assign_task_title_input")
                    )

                    OutlinedTextField(
                        value = notes,
                        onValueChange = { if (it.length <= 1000) notes = it },
                        label = { Text("Notes (optional)") },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("assign_task_notes_input")
                    )

                    Text(
                        text = "Priority",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        TaskPriority.entries.forEach { level ->
                            FilterChip(
                                selected = priority == level,
                                onClick = { priority = level },
                                label = { Text(level.label) }
                            )
                        }
                    }

                    if (isAlarm) {
                        Text(
                            text = "Alarm Date & Time",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        val dateFmt = remember { SimpleDateFormat("EEE, MMM d", Locale.getDefault()) }
                        val timeStr = "%02d:%02d".format(selectedHour, selectedMinute)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    timeError = null
                                    showDatePicker = true
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("assign_alarm_date_button")
                            ) {
                                Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(dateFmt.format(Date(selectedDateMillis)), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    timeError = null
                                    showTimePicker = true
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("assign_alarm_time_button")
                            ) {
                                Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(timeStr, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (timeError != null) {
                            Text(
                                text = timeError.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    } else {
                        val dateFmt = remember { SimpleDateFormat("EEE, MMM d", Locale.getDefault()) }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = hasOptionalDueDate,
                                onClick = {
                                    if (!hasOptionalDueDate) {
                                        hasOptionalDueDate = true
                                        showDatePicker = true
                                    } else {
                                        hasOptionalDueDate = false
                                    }
                                },
                                label = {
                                    Text(
                                        if (hasOptionalDueDate) {
                                            "Due ${dateFmt.format(Date(selectedDateMillis))}"
                                        } else {
                                            "Add Due Date (optional)"
                                        }
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.CalendarToday, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                trailingIcon = if (hasOptionalDueDate) {
                                    {
                                        Icon(Icons.Filled.Close, contentDescription = "Clear due date", modifier = Modifier.size(14.dp))
                                    }
                                } else null
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val friend = selectedFriend ?: return@Button
                    val cleanTitle = title.trim()
                    if (cleanTitle.isEmpty()) return@Button
                    if (isAlarm) {
                        val trigger = computeTriggerMillis()
                        if (trigger <= System.currentTimeMillis()) {
                            timeError = "Please select a future date and time."
                            return@Button
                        }
                        onAssign(friend, cleanTitle, notes.trim(), priority, trigger)
                    } else {
                        val dueMs = if (hasOptionalDueDate) computeTriggerMillis() else null
                        onAssign(friend, cleanTitle, notes.trim(), priority, dueMs)
                    }
                },
                enabled = selectedFriend != null && title.trim().isNotEmpty(),
                modifier = Modifier.testTag("confirm_assign_task_button")
            ) {
                Text(if (isAlarm) "Assign Alarm" else "Assign Task")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = selectedDateMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { utcMs ->
                            selectedDateMillis = combineUtcDateAndLocalTime(utcMs, selectedHour, selectedMinute)
                        }
                        showDatePicker = false
                    }
                ) { Text("Select") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = selectedHour,
            initialMinute = selectedMinute
        )
        var useKeyboardInput by remember { mutableStateOf(false) }

        Dialog(
            onDismissRequest = { showTimePicker = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 380.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Select Alarm Time",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        IconButton(onClick = { useKeyboardInput = !useKeyboardInput }) {
                            Icon(
                                imageVector = if (useKeyboardInput) Icons.Filled.Schedule else Icons.Filled.Keyboard,
                                contentDescription = if (useKeyboardInput) "Switch to clock dial" else "Switch to keyboard input"
                            )
                        }
                    }

                    if (useKeyboardInput) {
                        TimeInput(state = timePickerState)
                    } else {
                        TimePicker(state = timePickerState)
                    }

                    Row(
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        TextButton(onClick = { showTimePicker = false }) {
                            Text("Cancel")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                selectedHour = timePickerState.hour
                                selectedMinute = timePickerState.minute
                                showTimePicker = false
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Set Time")
                        }
                    }
                }
            }
        }
    }
}

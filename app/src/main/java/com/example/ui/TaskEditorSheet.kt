package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.ChecklistEntry
import com.example.data.Project
import com.example.data.SyncedTask
import com.example.data.TaskPriority
import com.example.sync.SyncAlarmScheduler
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskEditorSheet(
    editingTask: SyncedTask?,
    projects: List<Project>,
    defaultProjectId: String?,
    isOffline: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        description: String,
        completed: Boolean,
        priority: TaskPriority,
        projectId: String,
        dueDateMillis: Long?,
        tags: List<String>,
        checklist: List<ChecklistEntry>,
        ringAlarm: Boolean
    ) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val initial = editingTask?.task

    var title by remember(initial?.id) { mutableStateOf(initial?.title ?: "") }
    var description by remember(initial?.id) { mutableStateOf(initial?.description ?: "") }
    var completed by remember(initial?.id) { mutableStateOf(initial?.completed ?: false) }
    var priority by remember(initial?.id) { mutableStateOf(initial?.priorityEnum ?: TaskPriority.MEDIUM) }
    var projectId by remember(initial?.id) {
        mutableStateOf(initial?.projectId ?: defaultProjectId.orEmpty())
    }
    var dueDateMillis by remember(initial?.id) { mutableStateOf(initial?.dueDateMillis) }

    val initialCal = remember(initial?.id, initial?.dueDateMillis) {
        Calendar.getInstance().apply {
            if (initial?.dueDateMillis != null) {
                timeInMillis = initial.dueDateMillis
            } else {
                add(Calendar.MINUTE, 15)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
        }
    }
    var dueHour by remember(initial?.id) { mutableIntStateOf(initialCal.get(Calendar.HOUR_OF_DAY)) }
    var dueMinute by remember(initial?.id) { mutableIntStateOf(initialCal.get(Calendar.MINUTE)) }

    var ringAlarm by remember(initial?.id) {
        mutableStateOf(
            if (initial != null) SyncAlarmScheduler.isTaskAlarmArmed(context, initial.id)
            else true
        )
    }

    val tags = remember(initial?.id) {
        mutableStateListOf<String>().apply { addAll(initial?.tags.orEmpty()) }
    }
    var tagInput by remember { mutableStateOf("") }

    val checklist = remember(initial?.id) {
        mutableStateListOf<ChecklistEntry>().apply {
            addAll(initial?.checklistEntries.orEmpty())
        }
    }
    var subtaskInput by remember { mutableStateOf("") }

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    fun applyTimeToDueDate(baseMillis: Long, hour: Int, minute: Int): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = baseMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (initial == null) {
                        stringResource(R.string.editor_new_task)
                    } else {
                        stringResource(R.string.editor_edit_task)
                    },
                    style = MaterialTheme.typography.headlineSmall
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.editor_cancel)
                    )
                }
            }

            if (isOffline) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CloudOff,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Offline mode — saved locally and queued for cloud sync.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Title input
            OutlinedTextField(
                value = title,
                onValueChange = { if (it.length <= 120) title = it },
                label = { Text(stringResource(R.string.editor_title_label)) },
                placeholder = { Text(stringResource(R.string.editor_title_hint)) },
                supportingText = { Text("${title.trim().length}/120") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("task_title_input")
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Notes input
            OutlinedTextField(
                value = description,
                onValueChange = { if (it.length <= 1000) description = it },
                label = { Text(stringResource(R.string.editor_notes_label)) },
                placeholder = { Text(stringResource(R.string.editor_notes_hint)) },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("task_notes_input")
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Due Date, Time & Alarm Ringing Section
            Text(
                text = "Schedule Date, Time & Alarm",
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(modifier = Modifier.height(8.dp))

            val todayBaseMs = remember { startOfTodayMillis() }
            val tomorrowBaseMs = remember { todayBaseMs + 86_400_000L }
            val dateFmt = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                FilterChip(
                    selected = dueDateMillis == null,
                    onClick = { dueDateMillis = null },
                    label = { Text(stringResource(R.string.editor_due_none)) }
                )
                FilterChip(
                    selected = dueDateMillis != null && isDueToday(dueDateMillis),
                    onClick = { dueDateMillis = applyTimeToDueDate(todayBaseMs, dueHour, dueMinute) },
                    label = { Text(stringResource(R.string.editor_due_today)) }
                )
                FilterChip(
                    selected = dueDateMillis != null &&
                        dueDateMillis!! in tomorrowBaseMs until (tomorrowBaseMs + 86_400_000L),
                    onClick = { dueDateMillis = applyTimeToDueDate(tomorrowBaseMs, dueHour, dueMinute) },
                    label = { Text(stringResource(R.string.editor_due_tomorrow)) }
                )
                FilterChip(
                    selected = dueDateMillis != null && !isDueToday(dueDateMillis) &&
                        dueDateMillis!! !in tomorrowBaseMs until (tomorrowBaseMs + 86_400_000L),
                    onClick = { showDatePicker = true },
                    label = {
                        Text(
                            if (dueDateMillis != null && !isDueToday(dueDateMillis) &&
                                dueDateMillis!! !in tomorrowBaseMs until (tomorrowBaseMs + 86_400_000L)
                            ) {
                                dateFmt.format(Date(dueDateMillis!!))
                            } else {
                                stringResource(R.string.editor_due_pick)
                            }
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.CalendarMonth,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }

            if (dueDateMillis != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = SimpleDateFormat("EEE, MMM d • h:mm a", Locale.getDefault())
                                        .format(Date(dueDateMillis!!)),
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            OutlinedButton(
                                onClick = { showTimePicker = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("task_pick_time_button")
                            ) {
                                Text("Set Time")
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Alarm,
                                contentDescription = null,
                                tint = if (ringAlarm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Ring alarm at this date & time", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "Uses your selected alarm tone (configure in Sync tab)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = ringAlarm,
                                onCheckedChange = { ringAlarm = it },
                                modifier = Modifier.testTag("task_ring_alarm_switch")
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Priority selector
            Text(
                text = stringResource(R.string.editor_priority_label),
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                TaskPriority.entries.forEach { option ->
                    FilterChip(
                        selected = priority == option,
                        onClick = { priority = option },
                        label = { Text(option.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = option.accentColor.copy(alpha = 0.2f),
                            selectedLabelColor = option.accentColor
                        ),
                        modifier = Modifier.testTag("priority_chip_${option.name.lowercase()}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Project selector
            Text(
                text = stringResource(R.string.editor_project_label),
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                FilterChip(
                    selected = projectId.isEmpty(),
                    onClick = { projectId = "" },
                    label = { Text(stringResource(R.string.tasks_inbox)) }
                )
                projects.forEach { project ->
                    FilterChip(
                        selected = projectId == project.id,
                        onClick = { projectId = project.id },
                        label = { Text(project.name) },
                        leadingIcon = {
                            Icon(
                                imageVector = projectIconVector(project.iconEnum),
                                contentDescription = null,
                                tint = project.colorEnum.color,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Checklist Subtasks
            Text(
                text = "${stringResource(R.string.editor_checklist_label)} (${checklist.size}/20)",
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(modifier = Modifier.height(8.dp))

            if (checklist.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        checklist.forEachIndexed { index, entry ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp)
                            ) {
                                Checkbox(
                                    checked = entry.done,
                                    onCheckedChange = { checked ->
                                        checklist[index] = entry.copy(done = checked)
                                    }
                                )
                                Text(
                                    text = entry.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { checklist.removeAt(index) }) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Remove checklist item",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (checklist.size < 20) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = subtaskInput,
                        onValueChange = { if (it.length <= 80) subtaskInput = it },
                        placeholder = { Text(stringResource(R.string.editor_checklist_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = {
                            val clean = subtaskInput.trim().replace("|", "-")
                            if (clean.isNotEmpty() && checklist.size < 20) {
                                checklist.add(ChecklistEntry(done = false, text = clean))
                                subtaskInput = ""
                            }
                        },
                        enabled = subtaskInput.trim().isNotEmpty(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Add checklist item", modifier = Modifier.size(18.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Tags
            Text(
                text = stringResource(R.string.editor_tags_label),
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(modifier = Modifier.height(8.dp))

            if (tags.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 8.dp)
                ) {
                    tags.forEach { tag ->
                        InputChip(
                            selected = true,
                            onClick = { tags.remove(tag) },
                            label = { Text("#$tag") },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Remove tag",
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        )
                    }
                }
            }

            if (tags.size < 8) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = tagInput,
                        onValueChange = { if (it.length <= 24) tagInput = it },
                        placeholder = { Text(stringResource(R.string.editor_tag_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = {
                            val clean = tagInput.trim().replace("#", "").replace(" ", "-")
                            if (clean.isNotEmpty() && !tags.contains(clean) && tags.size < 8) {
                                tags.add(clean)
                                tagInput = ""
                            }
                        },
                        enabled = tagInput.trim().isNotEmpty(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Add tag", modifier = Modifier.size(18.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            // Save Action
            Button(
                onClick = {
                    if (dueDateMillis != null && ringAlarm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!granted) {
                            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    onSave(
                        title.trim(),
                        description.trim(),
                        completed,
                        priority,
                        projectId,
                        dueDateMillis,
                        tags.toList(),
                        checklist.toList(),
                        dueDateMillis != null && ringAlarm
                    )
                },
                enabled = title.trim().isNotEmpty(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("save_task_button")
            ) {
                Text(
                    text = if (isOffline) {
                        stringResource(R.string.editor_save_offline)
                    } else {
                        stringResource(R.string.editor_save)
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = dueDateMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { utcMs ->
                            dueDateMillis = combineUtcDateAndLocalTime(utcMs, dueHour, dueMinute)
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("Select")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.editor_cancel))
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = dueHour,
            initialMinute = dueMinute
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
                            text = "Task Reminder Time",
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
                            Text(stringResource(R.string.editor_cancel))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                dueHour = timePickerState.hour
                                dueMinute = timePickerState.minute
                                val base = dueDateMillis ?: startOfTodayMillis()
                                dueDateMillis = applyTimeToDueDate(base, dueHour, dueMinute)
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

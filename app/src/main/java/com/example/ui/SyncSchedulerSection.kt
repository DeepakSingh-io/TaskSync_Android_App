package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.sync.SyncAlarmScheduler
import com.example.sync.SyncRepeatMode
import com.example.sync.SyncRepeatUnit
import com.example.sync.SyncScheduleConfig
import com.example.sync.SyncSchedulePrefs
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncSchedulerCard(
    onStatusFeedback: (String) -> Unit,
    externalRefreshKey: Int = 0,
    onConfigUpdated: (SyncScheduleConfig) -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember(context) { SyncSchedulePrefs(context) }
    var config by remember { mutableStateOf(prefs.load()) }

    val initialCal = remember {
        Calendar.getInstance().apply {
            val loaded = prefs.load()
            if (loaded.enabled && loaded.triggerAtMillis > System.currentTimeMillis()) {
                timeInMillis = loaded.triggerAtMillis
            } else {
                add(Calendar.MINUTE, 5)
            }
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }
    var selectedDateMillis by remember { mutableLongStateOf(initialCal.timeInMillis) }
    var selectedHour by remember { mutableIntStateOf(initialCal.get(Calendar.HOUR_OF_DAY)) }
    var selectedMinute by remember { mutableIntStateOf(initialCal.get(Calendar.MINUTE)) }

    LaunchedEffect(externalRefreshKey) {
        val loaded = prefs.load()
        config = loaded
        onConfigUpdated(loaded)
        if (loaded.enabled && loaded.triggerAtMillis > System.currentTimeMillis()) {
            val cal = Calendar.getInstance().apply { timeInMillis = loaded.triggerAtMillis }
            selectedDateMillis = cal.timeInMillis
            selectedHour = cal.get(Calendar.HOUR_OF_DAY)
            selectedMinute = cal.get(Calendar.MINUTE)
        }
    }

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            onStatusFeedback("Notifications denied — alarm banner may be hidden")
        }
    }

    val ringtonePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            if (uri != null) {
                val title = RingtoneManager.getRingtone(context, uri)?.getTitle(context)
                    ?.takeIf { it.isNotBlank() }
                    ?: "System Alarm Tone"
                val updated = config.copy(toneUri = uri.toString(), toneTitle = title)
                config = updated
                prefs.save(updated)
                onConfigUpdated(updated)
                onStatusFeedback("System tone set to \"$title\"")
            }
        }
    }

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

    val dateFmt = remember { SimpleDateFormat("EEE, MMM d", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("h:mm a", Locale.US) }
    val formattedTime = remember(selectedHour, selectedMinute) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, selectedHour)
            set(Calendar.MINUTE, selectedMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        timeFmt.format(cal.time).uppercase(Locale.US)
    }
    val isSystemToneSelected = !config.toneUri.isNullOrBlank()

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            // Header: Set Alarms (no upper OFF/ARMED badge)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Alarm,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = "Set Alarms",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Date & Time Pickers (single-line, compact horizontal padding so time never wraps/clips to 00)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("schedule_date_button")
                ) {
                    Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = dateFmt.format(Date(selectedDateMillis)),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { showTimePicker = true },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("schedule_time_button")
                ) {
                    Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = formattedTime,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Repeat Mode Chips: Once, Daily, Weekly, Custom (Every N m/h/d)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                SyncRepeatMode.entries.forEach { mode ->
                    val chipLabel = if (mode == SyncRepeatMode.EVERY_N_DAYS) {
                        config.repeatShortChipLabel()
                    } else {
                        mode.label
                    }
                    FilterChip(
                        selected = config.repeatMode == mode,
                        onClick = {
                            val updated = config.copy(
                                repeatMode = mode,
                                repeatIntervalDays = if (config.repeatIntervalDays < 1) {
                                    SyncScheduleConfig.DEFAULT_INTERVAL_VALUE
                                } else {
                                    config.clampedIntervalValue()
                                }
                            )
                            config = updated
                            prefs.save(updated)
                            onConfigUpdated(updated)
                        },
                        label = { Text(chipLabel, maxLines = 1) },
                        modifier = Modifier.testTag("repeat_mode_${mode.name.lowercase()}")
                    )
                }
            }

            // Custom Repeat Interval: +/- stepper + 3 unit options (Minutes, Hours, Day)
            if (config.repeatMode == SyncRepeatMode.EVERY_N_DAYS) {
                val intervalValue = config.clampedIntervalValue()
                val unit = config.repeatIntervalUnit
                val unitWord = if (intervalValue == 1) unit.singular else unit.plural

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Repeat after",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Every $intervalValue $unitWord",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalIconButton(
                                    onClick = {
                                        val nextVal = (intervalValue - 1).coerceAtLeast(1)
                                        val updated = config.copy(repeatIntervalDays = nextVal)
                                        config = updated
                                        prefs.save(updated)
                                        onConfigUpdated(updated)
                                    },
                                    enabled = intervalValue > 1,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .testTag("repeat_interval_minus")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Remove,
                                        contentDescription = "Decrease repeat interval",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = "$intervalValue",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .padding(horizontal = 4.dp)
                                        .testTag("repeat_interval_value")
                                )
                                FilledTonalIconButton(
                                    onClick = {
                                        val nextVal = (intervalValue + 1).coerceAtMost(unit.maxCount)
                                        val updated = config.copy(repeatIntervalDays = nextVal)
                                        config = updated
                                        prefs.save(updated)
                                        onConfigUpdated(updated)
                                    },
                                    enabled = intervalValue < unit.maxCount,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .testTag("repeat_interval_plus")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = "Increase repeat interval",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        // Exactly 3 unit options: Minutes, Hours, Day
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SyncRepeatUnit.entries.forEach { option ->
                                val selected = unit == option
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                    },
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant
                                        }
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            val clampedVal = config.repeatIntervalDays.coerceIn(1, option.maxCount)
                                            val updated = config.copy(
                                                repeatIntervalUnit = option,
                                                repeatIntervalDays = clampedVal
                                            )
                                            config = updated
                                            prefs.save(updated)
                                            onConfigUpdated(updated)
                                        }
                                        .testTag("repeat_unit_${option.name.lowercase()}")
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp)
                                    ) {
                                        Text(
                                            text = option.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Alarm Tone section: System Tone on top + Default Audio below (selected by default)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Alarm Tone",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp)
                    )

                    // Option 1: System Tone
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Select System Alarm Tone")
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                                    config.toneUri?.let {
                                        putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it))
                                    }
                                }
                                ringtonePickerLauncher.launch(intent)
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp)
                            .testTag("pick_system_tone_button")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSystemToneSelected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MusicNote,
                                contentDescription = null,
                                tint = if (isSystemToneSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "System Tone",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (isSystemToneSelected) FontWeight.SemiBold else FontWeight.Medium
                            )
                            Text(
                                text = if (isSystemToneSelected) config.toneTitle else "Choose from device alarm tones",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSystemToneSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (isSystemToneSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                            contentDescription = if (isSystemToneSelected) "System tone selected" else "Select system tone",
                            tint = if (isSystemToneSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )

                    // Option 2 (below System Tone, selected by default): Default Audio
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val updated = config.copy(
                                    toneUri = null,
                                    toneTitle = SyncScheduleConfig.DEFAULT_TONE_TITLE
                                )
                                config = updated
                                prefs.save(updated)
                                onConfigUpdated(updated)
                                onStatusFeedback("Alarm tone set to Default Audio")
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp)
                            .testTag("default_alarm_audio_option")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    if (!isSystemToneSelected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VolumeUp,
                                contentDescription = null,
                                tint = if (!isSystemToneSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Default Audio",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (!isSystemToneSelected) FontWeight.SemiBold else FontWeight.Medium
                            )
                            Text(
                                text = "Built-in default alarm audio",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (!isSystemToneSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        Icon(
                            imageVector = if (!isSystemToneSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                            contentDescription = if (!isSystemToneSelected) "Default audio selected" else "Select default audio",
                            tint = if (!isSystemToneSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Exact Alarm permission hint on Android 12+
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !SyncAlarmScheduler.canScheduleExactAlarms(context)) {
                TextButton(
                    onClick = {
                        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        runCatching { context.startActivity(intent) }
                    }
                ) {
                    Text("Grant Exact Alarm Permission for minute-accurate ringing")
                }
            }

            // Set Alarm button (kept as is; Dismiss Alarm removed)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!granted) {
                                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        val trigger = computeTriggerMillis()
                        if (trigger <= System.currentTimeMillis()) {
                            onStatusFeedback("Pick a future date and time.")
                            return@Button
                        }
                        val nextConfig = config.copy(
                            enabled = true,
                            ringAlarm = true,
                            triggerAtMillis = trigger
                        )
                        val exact = SyncAlarmScheduler.scheduleSync(context, nextConfig)
                        val saved = prefs.load()
                        config = saved
                        onConfigUpdated(saved)
                        val fmt = SimpleDateFormat("MMM d 'at' h:mm a", Locale.US)
                            .format(Date(trigger))
                            .replace("am", "AM")
                            .replace("pm", "PM")
                        val repeatNote = saved.repeatDisplayLabel()
                        onStatusFeedback(
                            if (exact) "Alarm set for $fmt ($repeatNote)"
                            else "Alarm scheduled for $fmt ($repeatNote)"
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("save_schedule_button")
                ) {
                    Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Set Alarm")
                }

                if (config.enabled) {
                    OutlinedButton(
                        onClick = {
                            SyncAlarmScheduler.cancelScheduledSync(context)
                            val saved = prefs.load()
                            config = saved
                            onConfigUpdated(saved)
                            onStatusFeedback("Alarm canceled")
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("cancel_schedule_button")
                    ) {
                        Icon(Icons.Filled.AlarmOff, contentDescription = "Cancel", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }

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
        val initialIsPm = selectedHour >= 12
        val initialHour12 = when {
            selectedHour == 0 -> 12
            selectedHour > 12 -> selectedHour - 12
            else -> selectedHour
        }
        val initialHourStr = initialHour12.toString().padStart(2, '0')
        val initialMinuteStr = selectedMinute.toString().padStart(2, '0')

        var hourField by remember(selectedHour) {
            mutableStateOf(
                TextFieldValue(
                    text = initialHourStr,
                    selection = TextRange(initialHourStr.length)
                )
            )
        }
        var minuteField by remember(selectedMinute) {
            mutableStateOf(
                TextFieldValue(
                    text = initialMinuteStr,
                    selection = TextRange(initialMinuteStr.length)
                )
            )
        }
        var isPm by remember(selectedHour) { mutableStateOf(initialIsPm) }
        var timeError by remember { mutableStateOf<String?>(null) }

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
                        .padding(22.dp)
                ) {
                    Text(
                        text = "Enter Alarm Time",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.weight(1f)
                        ) {
                            OutlinedTextField(
                                value = hourField,
                                onValueChange = { incoming ->
                                    val digits = incoming.text.filter { it.isDigit() }.take(2)
                                    hourField = TextFieldValue(
                                        text = digits,
                                        selection = TextRange(digits.length)
                                    )
                                    timeError = null
                                },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.headlineMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.End
                                ),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { focusState ->
                                        if (focusState.isFocused) {
                                            hourField = hourField.copy(
                                                selection = TextRange(hourField.text.length)
                                            )
                                        }
                                    }
                                    .testTag("alarm_time_hour_input")
                            )
                            Text(
                                text = "Hour",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }

                        Text(
                            text = ":",
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 18.dp)
                        )

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.weight(1f)
                        ) {
                            OutlinedTextField(
                                value = minuteField,
                                onValueChange = { incoming ->
                                    val digits = incoming.text.filter { it.isDigit() }.take(2)
                                    minuteField = TextFieldValue(
                                        text = digits,
                                        selection = TextRange(digits.length)
                                    )
                                    timeError = null
                                },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.headlineMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.End
                                ),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { focusState ->
                                        if (focusState.isFocused) {
                                            minuteField = minuteField.copy(
                                                selection = TextRange(minuteField.text.length)
                                            )
                                        }
                                    }
                                    .testTag("alarm_time_minute_input")
                            )
                            Text(
                                text = "Minute",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }

                        // AM / PM selector strictly in UPPERCASE
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .width(66.dp)
                                .padding(bottom = 18.dp)
                        ) {
                            Surface(
                                onClick = { isPm = false },
                                shape = RoundedCornerShape(12.dp),
                                color = if (!isPm) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (!isPm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("alarm_time_am_button")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                ) {
                                    Text(
                                        text = "AM",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (!isPm) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                            Surface(
                                onClick = { isPm = true },
                                shape = RoundedCornerShape(12.dp),
                                color = if (isPm) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (isPm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("alarm_time_pm_button")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                ) {
                                    Text(
                                        text = "PM",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isPm) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (!timeError.isNullOrBlank()) {
                        Text(
                            text = timeError ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.fillMaxWidth()
                        )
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
                                val parsedHour = hourField.text.toIntOrNull()
                                val parsedMinute = minuteField.text.toIntOrNull()
                                if (parsedHour == null || parsedHour !in 1..12) {
                                    timeError = "Enter an hour between 1 and 12."
                                    return@Button
                                }
                                if (parsedMinute == null || parsedMinute !in 0..59) {
                                    timeError = "Enter minutes between 00 and 59."
                                    return@Button
                                }
                                val hour24 = when {
                                    !isPm && parsedHour == 12 -> 0
                                    isPm && parsedHour == 12 -> 12
                                    isPm -> parsedHour + 12
                                    else -> parsedHour
                                }
                                selectedHour = hour24
                                selectedMinute = parsedMinute
                                val cal = Calendar.getInstance().apply {
                                    timeInMillis = selectedDateMillis
                                    set(Calendar.HOUR_OF_DAY, selectedHour)
                                    set(Calendar.MINUTE, selectedMinute)
                                    set(Calendar.SECOND, 0)
                                    set(Calendar.MILLISECOND, 0)
                                }
                                selectedDateMillis = cal.timeInMillis
                                showTimePicker = false
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("confirm_alarm_time_button")
                        ) {
                            Text("Set Time")
                        }
                    }
                }
            }
        }
    }
}


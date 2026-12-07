package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.settings.LocalAppSettings
import com.example.sync.ScheduledAlarmItem
import com.example.sync.SyncAlarmScheduler
import com.example.sync.SyncRepeatMode
import com.example.sync.SyncRepeatUnit
import com.example.sync.SyncScheduleConfig
import com.example.sync.SyncSchedulePrefs
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import com.example.ui.theme.LocalAppThemeAccent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Reusable single-container two-tab switcher with a smooth horizontally sliding background pill.
 */
@Composable
internal fun SlidingTwoTabContainer(
    leftLabel: String,
    rightLabel: String,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    leftIcon: ImageVector? = null,
    rightIcon: ImageVector? = null,
    leftBadgeCount: Int = 0,
    rightBadgeCount: Int = 0,
    leftTag: String = "sliding_tab_left",
    rightTag: String = "sliding_tab_right",
    height: Dp = 50.dp,
    modifier: Modifier = Modifier
) {
    val reducedAnimations = LocalAppSettings.current.reducedAnimations
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
        ) {
            val slotWidth = maxWidth / 2
            val indicatorOffset by animateDpAsState(
                targetValue = if (selectedIndex == 0) 0.dp else slotWidth,
                animationSpec = if (reducedAnimations) {
                    snap()
                } else {
                    spring(
                        dampingRatio = 0.84f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                },
                label = "sliding_two_tab_offset"
            )

            // Horizontally sliding active background pill
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primary,
                shadowElevation = 1.dp,
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(slotWidth)
                    .fillMaxHeight()
            ) {}

            Row(modifier = Modifier.fillMaxSize()) {
                SlidingTwoTabItem(
                    label = leftLabel,
                    icon = leftIcon,
                    badgeCount = leftBadgeCount,
                    selected = selectedIndex == 0,
                    tag = leftTag,
                    onClick = { onSelect(0) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                SlidingTwoTabItem(
                    label = rightLabel,
                    icon = rightIcon,
                    badgeCount = rightBadgeCount,
                    selected = selectedIndex == 1,
                    tag = rightTag,
                    onClick = { onSelect(1) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        }
    }
}

@Composable
private fun SlidingTwoTabItem(
    label: String,
    icon: ImageVector?,
    badgeCount: Int,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "sliding_tab_content_color"
    )
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 8.dp)
            .testTag(tag)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (badgeCount > 0) {
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.22f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                }
            ) {
                Text(
                    text = "$badgeCount",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncSchedulerCard(
    onStatusFeedback: (String) -> Unit,
    externalRefreshKey: Int = 0,
    onConfigUpdated: (SyncScheduleConfig) -> Unit = {},
    onAlarmsUpdated: (List<ScheduledAlarmItem>) -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember(context) { SyncSchedulePrefs(context) }
    var config by remember { mutableStateOf(prefs.load()) }

    val initialCal = remember {
        Calendar.getInstance().apply {
            val loaded = prefs.load()
            val storedDisplayMillis = if (loaded.repeatMode == SyncRepeatMode.EVERY_N_DAYS && loaded.anchorTriggerMillis > 0L) {
                loaded.anchorTriggerMillis
            } else {
                loaded.triggerAtMillis
            }
            if (loaded.enabled && storedDisplayMillis > 0L) {
                timeInMillis = storedDisplayMillis
            } else {
                add(Calendar.MINUTE, 5)
            }
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }
    val loadedInitially = remember { prefs.load() }
    val initialIsCustomDay = loadedInitially.repeatMode == SyncRepeatMode.EVERY_N_DAYS &&
        loadedInitially.repeatIntervalUnit == SyncRepeatUnit.DAYS
    var selectedDateMillis by remember { mutableLongStateOf(initialCal.timeInMillis) }
    var selectedHour by remember {
        mutableIntStateOf(
            if (initialIsCustomDay && !loadedInitially.enabled) 6 else initialCal.get(Calendar.HOUR_OF_DAY)
        )
    }
    var selectedMinute by remember {
        mutableIntStateOf(
            if (initialIsCustomDay && !loadedInitially.enabled) 0 else initialCal.get(Calendar.MINUTE)
        )
    }
    var hasUserEditedCustomDayTime by remember { mutableStateOf(false) }

    LaunchedEffect(externalRefreshKey) {
        val loaded = prefs.load()
        config = loaded
        onConfigUpdated(loaded)
        val storedDisplayMillis = if (loaded.repeatMode == SyncRepeatMode.EVERY_N_DAYS && loaded.anchorTriggerMillis > 0L) {
            loaded.anchorTriggerMillis
        } else {
            loaded.triggerAtMillis
        }
        if (loaded.enabled && storedDisplayMillis > 0L) {
            val cal = Calendar.getInstance().apply { timeInMillis = storedDisplayMillis }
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

    val isCustomDayMode = config.repeatMode == SyncRepeatMode.EVERY_N_DAYS &&
        config.repeatIntervalUnit == SyncRepeatUnit.DAYS

    fun applyDefaultCustomDayMorningTimeIfUnedited() {
        if (!hasUserEditedCustomDayTime) {
            selectedHour = 6
            selectedMinute = 0
            val cal = Calendar.getInstance().apply {
                timeInMillis = selectedDateMillis
                set(Calendar.HOUR_OF_DAY, 6)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            selectedDateMillis = cal.timeInMillis
        }
    }

    fun computeTriggerMillis(nowMillis: Long = System.currentTimeMillis()): Long {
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

    val dayNameFmt = remember { SimpleDateFormat("EEEE", Locale.getDefault()) }
    val dateShortFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("h:mm a", Locale.US) }
    val formattedDayName = remember(selectedDateMillis) {
        dayNameFmt.format(Date(selectedDateMillis))
    }
    val formattedDateShort = remember(selectedDateMillis) {
        dateShortFmt.format(Date(selectedDateMillis))
    }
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

    val activeAccent = LocalAppThemeAccent.current
    val cardAccent = activeAccent.darkPrimary
    val onCardAccent = activeAccent.darkOnPrimary
    val cardBrush = remember {
        Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep))
    }
    val innerTileBg = Color.White.copy(alpha = 0.08f)
    val innerTileBorder = Color.White.copy(alpha = 0.14f)
    val mutedWhite = Color.White.copy(alpha = 0.70f)

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(cardBrush)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            // Header: Set Alarms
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
                        .background(cardAccent.copy(alpha = 0.20f))
                ) {
                    Icon(
                        imageVector = Icons.Filled.Alarm,
                        contentDescription = null,
                        tint = cardAccent,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = "Set Alarms",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }

            // Spacious Date (with Day Name + Month Day Year) & Time Selector Cards
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    onClick = { showDatePicker = true },
                    shape = RoundedCornerShape(14.dp),
                    color = innerTileBg,
                    border = BorderStroke(1.dp, innerTileBorder),
                    modifier = Modifier
                        .weight(1.15f)
                        .testTag("schedule_date_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(cardAccent.copy(alpha = 0.18f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CalendarMonth,
                                contentDescription = "Select date",
                                tint = cardAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = formattedDayName,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cardAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = formattedDateShort,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Surface(
                    onClick = { showTimePicker = true },
                    enabled = true,
                    shape = RoundedCornerShape(14.dp),
                    color = innerTileBg,
                    border = BorderStroke(1.dp, innerTileBorder),
                    modifier = Modifier
                        .weight(0.95f)
                        .testTag("schedule_time_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(cardAccent.copy(alpha = 0.18f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Schedule,
                                contentDescription = "Select time",
                                tint = cardAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Time",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cardAccent,
                                maxLines = 1
                            )
                            Text(
                                text = formattedTime,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Repeat Mode Chips: Once, Daily, Weekly, Custom
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                SyncRepeatMode.entries.forEach { mode ->
                    val chipLabel = mode.label
                    val isSelected = config.repeatMode == mode
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            val switchingIntoCustom =
                                mode == SyncRepeatMode.EVERY_N_DAYS && config.repeatMode != SyncRepeatMode.EVERY_N_DAYS
                            val updated = if (switchingIntoCustom) {
                                // Custom mode defaults to 1 Day from the selected date (user can change)
                                config.copy(
                                    repeatMode = mode,
                                    repeatIntervalDays = 1,
                                    repeatIntervalUnit = SyncRepeatUnit.DAYS
                                )
                            } else {
                                config.copy(
                                    repeatMode = mode,
                                    repeatIntervalDays = if (config.repeatIntervalDays < 1) {
                                        SyncScheduleConfig.DEFAULT_INTERVAL_VALUE
                                    } else {
                                        config.clampedIntervalValue()
                                    }
                                )
                            }
                            config = updated
                            prefs.save(updated)
                            onConfigUpdated(updated)
                            if (switchingIntoCustom) {
                                hasUserEditedCustomDayTime = false
                                applyDefaultCustomDayMorningTimeIfUnedited()
                            }
                        },
                        label = {
                            Text(
                                text = chipLabel,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color.White.copy(alpha = 0.06f),
                            labelColor = Color.White.copy(alpha = 0.80f),
                            selectedContainerColor = cardAccent.copy(alpha = 0.22f),
                            selectedLabelColor = cardAccent,
                            selectedLeadingIconColor = cardAccent
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = Color.White.copy(alpha = 0.18f),
                            selectedBorderColor = cardAccent.copy(alpha = 0.70f)
                        ),
                        modifier = Modifier.testTag("repeat_mode_${mode.name.lowercase()}")
                    )
                }
            }

            // Custom Repeat Interval: defaults to 1 Day from selected date; user can adjust +/- and unit
            if (config.repeatMode == SyncRepeatMode.EVERY_N_DAYS) {
                val intervalValue = config.clampedIntervalValue()
                val unit = config.repeatIntervalUnit
                val unitWord = if (intervalValue == 1) unit.singular else unit.plural

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = innerTileBg,
                    border = BorderStroke(1.dp, innerTileBorder),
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
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                                Text(
                                    text = "Every $intervalValue $unitWord",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cardAccent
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
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = Color.White.copy(alpha = 0.14f),
                                        contentColor = Color.White,
                                        disabledContainerColor = Color.White.copy(alpha = 0.05f),
                                        disabledContentColor = Color.White.copy(alpha = 0.30f)
                                    ),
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
                                    color = Color.White,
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
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = Color.White.copy(alpha = 0.14f),
                                        contentColor = Color.White,
                                        disabledContainerColor = Color.White.copy(alpha = 0.05f),
                                        disabledContentColor = Color.White.copy(alpha = 0.30f)
                                    ),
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
                                        cardAccent.copy(alpha = 0.22f)
                                    } else {
                                        Color.White.copy(alpha = 0.06f)
                                    },
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = if (selected) {
                                            cardAccent.copy(alpha = 0.75f)
                                        } else {
                                            Color.White.copy(alpha = 0.16f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            val switchingToDay = option == SyncRepeatUnit.DAYS && unit != SyncRepeatUnit.DAYS
                                            val clampedVal = config.repeatIntervalDays.coerceIn(1, option.maxCount)
                                            val updated = config.copy(
                                                repeatIntervalUnit = option,
                                                repeatIntervalDays = clampedVal
                                            )
                                            config = updated
                                            prefs.save(updated)
                                            onConfigUpdated(updated)
                                            if (switchingToDay) {
                                                hasUserEditedCustomDayTime = false
                                                applyDefaultCustomDayMorningTimeIfUnedited()
                                            }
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
                                            color = if (selected) cardAccent else Color.White.copy(alpha = 0.78f),
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }

                        // Live Custom schedule preview (Day mode anchors strictly to selected date; Minutes/Hours use selected time)
                        val previewNow = System.currentTimeMillis()
                        val previewAnchor = computeTriggerMillis(previewNow)
                        val previewNext = SyncScheduleConfig.computeNextCustomOccurrence(
                            anchorMillis = previewAnchor,
                            count = intervalValue,
                            unit = unit,
                            nowMillis = previewNow
                        )
                        val previewFmt = remember { SimpleDateFormat("EEE, MMM d 'at' h:mm a", Locale.US) }
                        val previewDateOnlyFmt = remember { SimpleDateFormat("EEE, MMM d", Locale.US) }
                        val nextLabel = if (isCustomDayMode) {
                            previewDateOnlyFmt.format(Date(previewNext))
                        } else {
                            previewFmt.format(Date(previewNext))
                                .replace("am", "AM")
                                .replace("pm", "PM")
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = cardAccent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, cardAccent.copy(alpha = 0.28f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = if (isCustomDayMode) {
                                        "Valid from $formattedDateShort • Next: $nextLabel at $formattedTime"
                                    } else if (previewAnchor <= previewNow) {
                                        "Anchored from past time • Next ring: $nextLabel"
                                    } else {
                                        "Next ring: $nextLabel"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cardAccent
                                )
                                Text(
                                    text = if (isCustomDayMode) {
                                        "Repeats every $intervalValue $unitWord at $formattedTime from your selected date."
                                    } else {
                                        "Rings every $intervalValue $unitWord from your selected time."
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.76f)
                                )
                            }
                        }
                    }
                }
            }

            // Alarm Tone section: System Tone on top + Default Audio below (selected by default)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = innerTileBg,
                border = BorderStroke(1.dp, innerTileBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Alarm Tone",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = mutedWhite,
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
                                AppLockGuard.beginExternalFlow()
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
                                    if (isSystemToneSelected) cardAccent.copy(alpha = 0.22f)
                                    else Color.White.copy(alpha = 0.08f)
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MusicNote,
                                contentDescription = null,
                                tint = if (isSystemToneSelected) cardAccent else mutedWhite,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "System Tone",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (isSystemToneSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = Color.White
                            )
                            Text(
                                text = if (isSystemToneSelected) config.toneTitle else "Choose from device alarm tones",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSystemToneSelected) cardAccent else mutedWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (isSystemToneSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                            contentDescription = if (isSystemToneSelected) "System tone selected" else "Select system tone",
                            tint = if (isSystemToneSelected) cardAccent else mutedWhite,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    HorizontalDivider(
                        color = Color.White.copy(alpha = 0.12f),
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
                                    if (!isSystemToneSelected) cardAccent.copy(alpha = 0.22f)
                                    else Color.White.copy(alpha = 0.08f)
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VolumeUp,
                                contentDescription = null,
                                tint = if (!isSystemToneSelected) cardAccent else mutedWhite,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Default Audio",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (!isSystemToneSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = Color.White
                            )
                            Text(
                                text = "Built-in default alarm audio",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (!isSystemToneSelected) cardAccent else mutedWhite
                            )
                        }
                        Icon(
                            imageVector = if (!isSystemToneSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                            contentDescription = if (!isSystemToneSelected) "Default audio selected" else "Select default audio",
                            tint = if (!isSystemToneSelected) cardAccent else mutedWhite,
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
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = cardAccent)
                ) {
                    Text("Grant Exact Alarm Permission for minute-accurate ringing")
                }
            }

            // Set Alarm button (adds a new independent alarm so user can set multiple alarms at different times)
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
                    val now = System.currentTimeMillis()
                    val selectedStart = computeTriggerMillis(now)
                    val isCustomMode = config.repeatMode == SyncRepeatMode.EVERY_N_DAYS
                    if (!isCustomMode && selectedStart <= now) {
                        onStatusFeedback("Pick a future date and time, or choose Custom.")
                        return@Button
                    }
                    val trigger = if (isCustomMode) {
                        SyncScheduleConfig.computeNextCustomOccurrence(
                            anchorMillis = selectedStart,
                            count = config.clampedIntervalValue(),
                            unit = config.repeatIntervalUnit,
                            nowMillis = now
                        )
                    } else {
                        selectedStart
                    }
                    val existingAlarms = prefs.loadAlarms()
                    val conflicting = SyncScheduleConfig.findConflictingAlarm(
                        existingAlarms = existingAlarms,
                        candidateTriggerMillis = trigger,
                        candidateRepeatMode = config.repeatMode,
                        candidateIntervalValue = config.clampedIntervalValue(),
                        candidateUnit = config.repeatIntervalUnit
                    )
                    if (conflicting != null) {
                        val conflictFmt = SimpleDateFormat("MMM d 'at' h:mm a", Locale.US)
                            .format(Date(trigger))
                            .replace("am", "AM")
                            .replace("pm", "PM")
                        onStatusFeedback("An alarm is already set for $conflictFmt. Choose a different time.")
                        return@Button
                    }
                    val newAlarm = ScheduledAlarmItem(
                        id = UUID.randomUUID().toString(),
                        enabled = true,
                        triggerAtMillis = trigger,
                        anchorTriggerMillis = selectedStart,
                        repeatMode = config.repeatMode,
                        repeatIntervalDays = config.clampedIntervalValue(),
                        repeatIntervalUnit = config.repeatIntervalUnit,
                        ringAlarm = true,
                        toneUri = config.toneUri,
                        toneTitle = config.toneTitle,
                        dateOnlyCustom = isCustomDayMode,
                        createdAtMillis = now
                    )
                    val exact = SyncAlarmScheduler.scheduleAlarm(context, newAlarm)
                    val updatedPrefs = config.copy(
                        triggerAtMillis = trigger,
                        anchorTriggerMillis = selectedStart
                    )
                    prefs.save(updatedPrefs)
                    config = updatedPrefs
                    onConfigUpdated(updatedPrefs)
                    onAlarmsUpdated(prefs.loadAlarms())

                    val fmt = SimpleDateFormat("MMM d 'at' h:mm a", Locale.US)
                        .format(Date(trigger))
                        .replace("am", "AM")
                        .replace("pm", "PM")
                    val repeatNote = newAlarm.repeatDisplayLabel()
                    onStatusFeedback(
                        if (isCustomDayMode) {
                            "Alarm added • $repeatNote (next: $fmt)"
                        } else if (exact) {
                            "Alarm added for $fmt ($repeatNote)"
                        } else {
                            "Alarm scheduled for $fmt ($repeatNote)"
                        }
                    )
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = cardAccent,
                    contentColor = onCardAccent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("save_schedule_button")
            ) {
                Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Set Alarm", fontWeight = FontWeight.Bold)
            }
        }
    }

    if (showDatePicker) {
        EnhancedAlarmDatePickerDialog(
            initialDateMillis = selectedDateMillis,
            hour = selectedHour,
            minute = selectedMinute,
            onDismiss = { showDatePicker = false },
            onConfirmDateMillis = { confirmedMillis ->
                selectedDateMillis = confirmedMillis
                // When user picks a date in Custom mode, keep 1-day-from-selected-date default if unset
                if (config.repeatMode == SyncRepeatMode.EVERY_N_DAYS && config.repeatIntervalDays < 1) {
                    val updated = config.copy(
                        repeatIntervalDays = 1,
                        repeatIntervalUnit = SyncRepeatUnit.DAYS
                    )
                    config = updated
                    prefs.save(updated)
                    onConfigUpdated(updated)
                }
                showDatePicker = false
            }
        )
    }

    if (showTimePicker) {
        EnhancedAlarmTimePickerDialog(
            initialHour24 = selectedHour,
            initialMinute = selectedMinute,
            onDismiss = { showTimePicker = false },
            onConfirm = { hour24, minute ->
                selectedHour = hour24
                selectedMinute = minute
                if (isCustomDayMode) {
                    hasUserEditedCustomDayTime = true
                }
                val cal = Calendar.getInstance().apply {
                    timeInMillis = selectedDateMillis
                    set(Calendar.HOUR_OF_DAY, selectedHour)
                    set(Calendar.MINUTE, selectedMinute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                selectedDateMillis = cal.timeInMillis
                showTimePicker = false
            }
        )
    }
}

/**
 * Dual-mode Date Picker dialog:
 * - Tab 0: Calendar picker
 * - Tab 1: Date Only manual input (DD / MM / YYYY)
 * Displays a live Day-Name card dynamically computed from the selected Date, Month, and Year.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EnhancedAlarmDatePickerDialog(
    initialDateMillis: Long,
    hour: Int,
    minute: Int,
    onDismiss: () -> Unit,
    onConfirmDateMillis: (Long) -> Unit
) {
    val initCal = remember(initialDateMillis) {
        Calendar.getInstance().apply { timeInMillis = initialDateMillis }
    }
    var dateInputMode by remember { mutableIntStateOf(0) } // 0 = Calendar, 1 = Date Only

    var dayText by remember {
        mutableStateOf(
            TextFieldValue(
                text = initCal.get(Calendar.DAY_OF_MONTH).toString().padStart(2, '0'),
                selection = TextRange(2)
            )
        )
    }
    var monthText by remember {
        mutableStateOf(
            TextFieldValue(
                text = (initCal.get(Calendar.MONTH) + 1).toString().padStart(2, '0'),
                selection = TextRange(2)
            )
        )
    }
    var yearText by remember {
        mutableStateOf(
            TextFieldValue(
                text = initCal.get(Calendar.YEAR).toString(),
                selection = TextRange(4)
            )
        )
    }
    var dateError by remember { mutableStateOf<String?>(null) }

    val initialUtcMillis = remember(initialDateMillis) {
        localCalendarToUtcDateMillis(
            initCal.get(Calendar.YEAR),
            initCal.get(Calendar.MONTH) + 1,
            initCal.get(Calendar.DAY_OF_MONTH)
        )
    }
    val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialUtcMillis)

    // Sync Calendar -> DD/MM/YYYY whenever user taps a day on the calendar
    LaunchedEffect(datePickerState.selectedDateMillis) {
        val utc = datePickerState.selectedDateMillis ?: return@LaunchedEffect
        val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utc }
        val y = utcCal.get(Calendar.YEAR)
        val m = utcCal.get(Calendar.MONTH) + 1
        val d = utcCal.get(Calendar.DAY_OF_MONTH)
        dayText = TextFieldValue(d.toString().padStart(2, '0'), TextRange(2))
        monthText = TextFieldValue(m.toString().padStart(2, '0'), TextRange(2))
        yearText = TextFieldValue(y.toString(), TextRange(y.toString().length))
        dateError = null
    }

    val resolvedPreviewCal: Calendar? = remember(dayText.text, monthText.text, yearText.text) {
        parseValidLocalCalendar(
            day = dayText.text.toIntOrNull(),
            month = monthText.text.toIntOrNull(),
            year = yearText.text.toIntOrNull(),
            hour = hour,
            minute = minute
        )
    }

    val dayNameFmt = remember { SimpleDateFormat("EEEE", Locale.getDefault()) }
    val fullDateFmt = remember { SimpleDateFormat("d MMMM yyyy", Locale.getDefault()) }

    fun applyQuickCalendar(cal: Calendar) {
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        dayText = TextFieldValue(d.toString().padStart(2, '0'), TextRange(2))
        monthText = TextFieldValue(m.toString().padStart(2, '0'), TextRange(2))
        yearText = TextFieldValue(y.toString(), TextRange(y.toString().length))
        datePickerState.selectedDateMillis = localCalendarToUtcDateMillis(y, m, d)
        dateError = null
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .widthIn(max = 420.dp)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp)
            ) {
                Text(
                    text = "Select Date",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )

                // Switcher between Calendar & Date Only manual input
                SlidingTwoTabContainer(
                    leftLabel = "Calendar",
                    rightLabel = "Date Only",
                    selectedIndex = dateInputMode,
                    onSelect = { nextMode ->
                        if (nextMode == 0 && resolvedPreviewCal != null) {
                            datePickerState.selectedDateMillis = localCalendarToUtcDateMillis(
                                resolvedPreviewCal.get(Calendar.YEAR),
                                resolvedPreviewCal.get(Calendar.MONTH) + 1,
                                resolvedPreviewCal.get(Calendar.DAY_OF_MONTH)
                            )
                        }
                        dateInputMode = nextMode
                    },
                    leftIcon = Icons.Filled.CalendarMonth,
                    rightIcon = Icons.Filled.EditCalendar,
                    leftTag = "date_picker_mode_calendar",
                    rightTag = "date_picker_mode_input",
                    height = 46.dp
                )

                // Dynamic Day-Name Card computed directly from selected Day, Month, and Year
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (resolvedPreviewCal != null) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (resolvedPreviewCal != null) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("date_day_name_card")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (resolvedPreviewCal != null) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.error
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CalendarMonth,
                                contentDescription = null,
                                tint = if (resolvedPreviewCal != null) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onError
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (resolvedPreviewCal != null) {
                                    dayNameFmt.format(resolvedPreviewCal.time)
                                } else {
                                    "Invalid Date"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (resolvedPreviewCal != null) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                }
                            )
                            Text(
                                text = if (resolvedPreviewCal != null) {
                                    fullDateFmt.format(resolvedPreviewCal.time)
                                } else {
                                    "Enter a valid day, month, and 4-digit year"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (resolvedPreviewCal != null) {
                                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                }
                            )
                        }
                    }
                }

                if (dateInputMode == 0) {
                    DatePicker(
                        state = datePickerState,
                        title = null,
                        headline = null,
                        showModeToggle = false
                    )
                } else {
                    // Date Only manual input fields: Day (DD) / Month (MM) / Year (YYYY)
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SpaciousNumericBox(
                                value = dayText,
                                label = "Date (DD)",
                                placeholder = "DD",
                                maxDigits = 2,
                                testTag = "date_input_day",
                                onValueChange = { next ->
                                    dayText = next
                                    dateError = null
                                },
                                modifier = Modifier.weight(1f)
                            )
                            SpaciousNumericBox(
                                value = monthText,
                                label = "Month (MM)",
                                placeholder = "MM",
                                maxDigits = 2,
                                testTag = "date_input_month",
                                onValueChange = { next ->
                                    monthText = next
                                    dateError = null
                                },
                                modifier = Modifier.weight(1f)
                            )
                            SpaciousNumericBox(
                                value = yearText,
                                label = "Year (YYYY)",
                                placeholder = "YYYY",
                                maxDigits = 4,
                                testTag = "date_input_year",
                                onValueChange = { next ->
                                    yearText = next
                                    dateError = null
                                },
                                modifier = Modifier.weight(1.35f)
                            )
                        }

                        // Quick date preset chips
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            FilterChip(
                                selected = false,
                                onClick = { applyQuickCalendar(Calendar.getInstance()) },
                                label = { Text("Today") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = {
                                    applyQuickCalendar(
                                        Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
                                    )
                                },
                                label = { Text("Tomorrow") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = {
                                    applyQuickCalendar(
                                        Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 7) }
                                    )
                                },
                                label = { Text("+7 Days") }
                            )
                        }
                    }
                }

                if (!dateError.isNullOrBlank()) {
                    Text(
                        text = dateError ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (dateInputMode == 0) {
                                val utc = datePickerState.selectedDateMillis
                                if (utc != null) {
                                    onConfirmDateMillis(combineUtcDateAndLocalTime(utc, hour, minute))
                                } else {
                                    dateError = "Please choose a date."
                                }
                            } else {
                                val parsed = parseValidLocalCalendar(
                                    day = dayText.text.toIntOrNull(),
                                    month = monthText.text.toIntOrNull(),
                                    year = yearText.text.toIntOrNull(),
                                    hour = hour,
                                    minute = minute
                                )
                                if (parsed == null) {
                                    dateError = "Enter a valid day, month (1–12), and year (1970–2100)."
                                } else {
                                    onConfirmDateMillis(parsed.timeInMillis)
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("confirm_alarm_date_button")
                    ) {
                        Text("Select")
                    }
                }
            }
        }
    }
}

/**
 * Spacious, well-proportioned Time Picker dialog with wide centered Hour & Minute containers
 * and a matched-height uppercase AM/PM selector.
 */
@Composable
internal fun EnhancedAlarmTimePickerDialog(
    initialHour24: Int,
    initialMinute: Int,
    title: String = "Enter Alarm Time",
    onDismiss: () -> Unit,
    onConfirm: (hour24: Int, minute: Int) -> Unit
) {
    val initialIsPm = initialHour24 >= 12
    val initialHour12 = when {
        initialHour24 == 0 -> 12
        initialHour24 > 12 -> initialHour24 - 12
        else -> initialHour24
    }
    val initialHourStr = initialHour12.toString().padStart(2, '0')
    val initialMinuteStr = initialMinute.toString().padStart(2, '0')

    var hourField by remember(initialHour24) {
        mutableStateOf(
            TextFieldValue(
                text = initialHourStr,
                selection = TextRange(initialHourStr.length)
            )
        )
    }
    var minuteField by remember(initialMinute) {
        mutableStateOf(
            TextFieldValue(
                text = initialMinuteStr,
                selection = TextRange(initialMinuteStr.length)
            )
        )
    }
    var isPm by remember(initialHour24) { mutableStateOf(initialIsPm) }
    var timeError by remember { mutableStateOf<String?>(null) }

    val previewText = remember(hourField.text, minuteField.text, isPm) {
        val h = hourField.text.ifBlank { "--" }.padStart(2, '0')
        val m = minuteField.text.ifBlank { "--" }.padStart(2, '0')
        "$h:$m ${if (isPm) "PM" else "AM"}"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .widthIn(max = 400.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 22.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                // Wide, balanced centered containers for Hour : Minute + matched-height AM/PM
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SpaciousNumericBox(
                        value = hourField,
                        label = "Hour",
                        placeholder = "12",
                        maxDigits = 2,
                        boxHeight = 76.dp,
                        isLargeTimeDigit = true,
                        testTag = "alarm_time_hour_input",
                        onValueChange = { next ->
                            hourField = next
                            timeError = null
                        },
                        modifier = Modifier.weight(1f)
                    )

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.height(76.dp)
                    ) {
                        Text(
                            text = ":",
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    SpaciousNumericBox(
                        value = minuteField,
                        label = "Minute",
                        placeholder = "00",
                        maxDigits = 2,
                        boxHeight = 76.dp,
                        isLargeTimeDigit = true,
                        testTag = "alarm_time_minute_input",
                        onValueChange = { next ->
                            minuteField = next
                            timeError = null
                        },
                        modifier = Modifier.weight(1f)
                    )

                    // Matched-height AM / PM selector strictly in UPPERCASE
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .width(68.dp)
                            .height(76.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .background(
                                        if (!isPm) MaterialTheme.colorScheme.primary
                                        else Color.Transparent
                                    )
                                    .clickable { isPm = false }
                                    .testTag("alarm_time_am_button")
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
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .background(
                                        if (isPm) MaterialTheme.colorScheme.primary
                                        else Color.Transparent
                                    )
                                    .clickable { isPm = true }
                                    .testTag("alarm_time_pm_button")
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
                    TextButton(onClick = onDismiss) {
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
                            onConfirm(hour24, parsedMinute)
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

@Composable
private fun SpaciousNumericBox(
    value: TextFieldValue,
    label: String,
    placeholder: String,
    maxDigits: Int,
    testTag: String,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    boxHeight: Dp = 64.dp,
    isLargeTimeDigit: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        label = "numeric_box_border"
    )
    val bgColor by animateColorAsState(
        targetValue = if (focused) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        label = "numeric_box_bg"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = bgColor,
            border = BorderStroke(if (focused) 2.dp else 1.dp, borderColor),
            modifier = Modifier
                .fillMaxWidth()
                .height(boxHeight)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp)
            ) {
                if (value.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = (if (isLargeTimeDigit) {
                            MaterialTheme.typography.headlineLarge
                        } else {
                            MaterialTheme.typography.headlineSmall
                        }).copy(
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = { incoming ->
                        val digits = incoming.text.filter { it.isDigit() }.take(maxDigits)
                        onValueChange(
                            TextFieldValue(
                                text = digits,
                                selection = TextRange(digits.length)
                            )
                        )
                    },
                    singleLine = true,
                    textStyle = (if (isLargeTimeDigit) {
                        MaterialTheme.typography.headlineLarge
                    } else {
                        MaterialTheme.typography.headlineSmall
                    }).copy(
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { state ->
                            focused = state.isFocused
                            if (state.isFocused) {
                                onValueChange(value.copy(selection = TextRange(value.text.length)))
                            }
                        }
                        .testTag(testTag)
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(top = 5.dp)
        )
    }
}

private fun localCalendarToUtcDateMillis(year: Int, month1To12: Int, dayOfMonth: Int): Long {
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, (month1To12 - 1).coerceIn(0, 11))
        set(Calendar.DAY_OF_MONTH, dayOfMonth.coerceIn(1, 31))
    }.timeInMillis
}

private fun parseValidLocalCalendar(
    day: Int?,
    month: Int?,
    year: Int?,
    hour: Int,
    minute: Int
): Calendar? {
    if (day == null || month == null || year == null) return null
    if (year !in 1970..2100 || month !in 1..12 || day !in 1..31) return null
    val cal = Calendar.getInstance().apply {
        isLenient = false
        clear()
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month - 1)
        set(Calendar.DAY_OF_MONTH, day)
        set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        set(Calendar.MINUTE, minute.coerceIn(0, 59))
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return runCatching {
        cal.timeInMillis // triggers strict Calendar validation (e.g. rejects Feb 30)
        cal
    }.getOrNull()
}

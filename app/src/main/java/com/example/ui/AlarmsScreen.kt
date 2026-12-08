package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.sync.ScheduledAlarmItem
import com.example.sync.SyncAlarmScheduler
import com.example.sync.SyncRepeatMode
import com.example.sync.SyncScheduleConfig
import com.example.sync.SyncSchedulePrefs
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import com.example.ui.theme.LocalAppThemeAccent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmsScreen(
    onScheduleFeedback: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (onBack != null) {
        BackHandler { onBack() }
    }
    val context = LocalContext.current
    val schedulePrefs = remember(context) { SyncSchedulePrefs(context) }
    var alarms by remember { mutableStateOf(schedulePrefs.loadAlarms()) }
    var schedulerRefreshKey by remember { mutableIntStateOf(0) }

    val activeAccent = LocalAppThemeAccent.current
    val cardAccent = activeAccent.darkPrimary
    val onCardAccent = activeAccent.darkOnPrimary
    val alarmCardBrush = remember {
        Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep))
    }

    val timeFmt = remember { SimpleDateFormat("h:mm a", Locale.US) }
    val dateFmt = remember { SimpleDateFormat("EEE, MMM d", Locale.US) }
    val anchorDateFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.US) }

    fun recomputeNextTriggerForReEnable(alarm: ScheduledAlarmItem): Long {
        val now = System.currentTimeMillis()
        if (alarm.triggerAtMillis > now) return alarm.triggerAtMillis
        return when (alarm.repeatMode) {
            SyncRepeatMode.ONCE -> {
                var next = alarm.triggerAtMillis
                while (next <= now) {
                    next += 24L * 60L * 60_000L
                }
                next
            }
            SyncRepeatMode.DAILY -> {
                var next = alarm.triggerAtMillis
                while (next <= now) {
                    next += 24L * 60L * 60_000L
                }
                next
            }
            SyncRepeatMode.WEEKLY -> {
                var next = alarm.triggerAtMillis
                while (next <= now) {
                    next += 7L * 24L * 60L * 60_000L
                }
                next
            }
            SyncRepeatMode.EVERY_N_DAYS -> {
                SyncScheduleConfig.computeNextCustomOccurrence(
                    anchorMillis = alarm.effectiveAnchorMillis(),
                    count = alarm.clampedIntervalValue(),
                    unit = alarm.repeatIntervalUnit,
                    nowMillis = now
                )
            }
        }
    }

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
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (onBack != null) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("alarms_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to Settings"
                            )
                        }
                    }
                    Text(
                        text = "Alarms",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Set Alarms Card at top
            item(key = "simple_alarm_setter_top") {
                SyncSchedulerCard(
                    onStatusFeedback = onScheduleFeedback,
                    externalRefreshKey = schedulerRefreshKey,
                    onAlarmsUpdated = { updatedList -> alarms = updatedList }
                )
            }

            // Single heading: All Alarms
            item(key = "all_alarms_heading") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .testTag("all_alarms_heading")
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "All Alarms",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (alarms.isNotEmpty()) {
                            Text(
                                text = "Swipe right on an alarm to delete",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (alarms.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "${alarms.count { it.enabled }} / ${alarms.size}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            if (alarms.isEmpty()) {
                item(key = "all_alarms_empty") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(alarmCardBrush)
                    ) {
                        Text(
                            text = "No alarms set yet. Pick a date, time, and repeat schedule above, then tap Set Alarm to add one or more alarms.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(alarms, key = { it.id }) { alarm ->
                    val timeLabel = if (alarm.triggerAtMillis > 0L) {
                        timeFmt.format(Date(alarm.triggerAtMillis)).uppercase(Locale.US)
                    } else {
                        "Scheduled"
                    }
                    val dateLabel = if (alarm.triggerAtMillis > 0L) {
                        dateFmt.format(Date(alarm.triggerAtMillis))
                    } else {
                        ""
                    }
                    val fromDateLabel = if (alarm.dateOnlyCustom && alarm.anchorTriggerMillis > 0L) {
                        "From ${anchorDateFmt.format(Date(alarm.anchorTriggerMillis))}"
                    } else {
                        null
                    }

                    val dismissState = rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            value == SwipeToDismissBoxValue.StartToEnd
                        }
                    )

                    LaunchedEffect(dismissState.currentValue, alarm.id) {
                        if (dismissState.currentValue == SwipeToDismissBoxValue.StartToEnd) {
                            alarms = SyncAlarmScheduler.deleteAlarm(context, alarm.id)
                            schedulerRefreshKey++
                            onScheduleFeedback("Alarm deleted")
                        }
                    }

                    SwipeToDismissBox(
                        state = dismissState,
                        enableDismissFromStartToEnd = true,
                        enableDismissFromEndToStart = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                            .testTag("alarm_swipe_${alarm.id}"),
                        backgroundContent = {
                            val willDelete = dismissState.targetValue == SwipeToDismissBoxValue.StartToEnd
                            val bgColor by animateColorAsState(
                                targetValue = if (willDelete) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                                },
                                label = "alarm_swipe_delete_bg"
                            )
                            val contentTint by animateColorAsState(
                                targetValue = if (willDelete) {
                                    MaterialTheme.colorScheme.onError
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                                label = "alarm_swipe_delete_tint"
                            )
                            val iconScale by animateFloatAsState(
                                targetValue = if (willDelete) 1.15f else 0.92f,
                                animationSpec = spring(),
                                label = "alarm_swipe_delete_scale"
                            )

                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(bgColor)
                                    .padding(horizontal = 20.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteOutline,
                                        contentDescription = "Delete alarm",
                                        tint = contentTint,
                                        modifier = Modifier.scale(iconScale)
                                    )
                                    Text(
                                        text = "Delete",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = contentTint
                                    )
                                }
                            }
                        }
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Transparent,
                            border = BorderStroke(
                                1.dp,
                                if (alarm.enabled) {
                                    cardAccent.copy(alpha = 0.45f)
                                } else {
                                    Color.White.copy(alpha = 0.14f)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (alarm.enabled) 1f else 0.72f)
                                .clip(RoundedCornerShape(20.dp))
                                .background(alarmCardBrush)
                                .testTag("alarm_item_${alarm.id}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (alarm.enabled) {
                                                cardAccent.copy(alpha = 0.20f)
                                            } else {
                                                Color.White.copy(alpha = 0.08f)
                                            }
                                        )
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Alarm,
                                        contentDescription = null,
                                        tint = if (alarm.enabled) {
                                            cardAccent
                                        } else {
                                            Color.White.copy(alpha = 0.55f)
                                        }
                                    )
                                }

                                Column(
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = if (alarm.dateOnlyCustom) dateLabel else timeLabel,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = if (alarm.dateOnlyCustom) timeLabel else dateLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = cardAccent,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Repeat,
                                            contentDescription = null,
                                            tint = cardAccent,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = "${alarm.repeatDisplayLabel()} • ${alarm.toneTitle}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White.copy(alpha = 0.74f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (fromDateLabel != null) {
                                        Text(
                                            text = fromDateLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cardAccent
                                        )
                                    }
                                }

                                Switch(
                                    checked = alarm.enabled,
                                    onCheckedChange = { shouldEnable ->
                                        if (shouldEnable) {
                                            val nextTrigger = recomputeNextTriggerForReEnable(alarm)
                                            val conflict = SyncScheduleConfig.findConflictingAlarm(
                                                existingAlarms = alarms.filter { it.enabled },
                                                candidateTriggerMillis = nextTrigger,
                                                candidateRepeatMode = alarm.repeatMode,
                                                candidateIntervalValue = alarm.clampedIntervalValue(),
                                                candidateUnit = alarm.repeatIntervalUnit,
                                                excludeId = alarm.id
                                            )
                                            if (conflict != null) {
                                                onScheduleFeedback("Another active alarm is already set for this timing.")
                                                return@Switch
                                            }
                                            SyncAlarmScheduler.scheduleAlarm(
                                                context,
                                                alarm.copy(enabled = true, triggerAtMillis = nextTrigger)
                                            )
                                            alarms = schedulePrefs.loadAlarms()
                                            onScheduleFeedback("Alarm turned on")
                                        } else {
                                            alarms = SyncAlarmScheduler.disableAlarm(context, alarm.id)
                                            onScheduleFeedback("Alarm turned off")
                                        }
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = onCardAccent,
                                        checkedTrackColor = cardAccent,
                                        uncheckedThumbColor = Color.White.copy(alpha = 0.80f),
                                        uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
                                        uncheckedBorderColor = Color.White.copy(alpha = 0.28f)
                                    ),
                                    modifier = Modifier.testTag("alarm_toggle_${alarm.id}")
                                )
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

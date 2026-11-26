package com.example.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ChecklistEntry
import com.example.data.NetworkMonitor
import com.example.data.ProjectColor
import com.example.data.ProjectIcon
import com.example.data.SyncLogEntry
import com.example.data.SyncLogKind
import com.example.data.SyncedProject
import com.example.data.SyncedTask
import com.example.data.TaskFilter
import com.example.data.TaskPriority
import com.example.data.TaskSyncRepository
import com.example.data.WriteOutcome
import com.example.sync.SyncAlarmScheduler
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class AppDestination {
    TASKS,
    ALARMS,
    FRIENDS,
    STORAGE,
    PROFILE
}

data class SyncStatusUi(
    val isDeviceOnline: Boolean = true,
    val isManualOffline: Boolean = false,
    val isSyncing: Boolean = false,
    val pendingTaskCount: Int = 0,
    val pendingProjectCount: Int = 0,
    val hasCacheOnlyData: Boolean = false,
    val lastSyncedAtMillis: Long? = null
) {
    val isEffectivelyOnline: Boolean get() = isDeviceOnline && !isManualOffline
    val totalPendingCount: Int get() = pendingTaskCount + pendingProjectCount
}

class TaskSyncViewModel(
    private val appContext: Context,
    private val repository: TaskSyncRepository,
    networkMonitor: NetworkMonitor,
    private val currentUserId: String
) : ViewModel() {

    private val _armedTaskAlarmIds = MutableStateFlow(SyncAlarmScheduler.getArmedTaskAlarmIds(appContext))
    val armedTaskAlarmIds: StateFlow<Set<String>> = _armedTaskAlarmIds.asStateFlow()

    private val logIdGen = AtomicLong(1L)

    val isDeviceOnline: StateFlow<Boolean> = networkMonitor.observeOnlineStatus()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = networkMonitor.isCurrentlyOnline()
        )

    val tasksState: StateFlow<UiState<List<SyncedTask>>> = repository.observeTasks(currentUserId)
        .map<List<SyncedTask>, UiState<List<SyncedTask>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing tasks", rootError)
            emit(UiState.Error(rootError.message ?: "Failed to load tasks"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val projectsState: StateFlow<UiState<List<SyncedProject>>> = repository.observeProjects(currentUserId)
        .map<List<SyncedProject>, UiState<List<SyncedProject>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing projects", rootError)
            emit(UiState.Error(rootError.message ?: "Failed to load projects"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    private val _isManualOffline = MutableStateFlow(false)
    val isManualOffline: StateFlow<Boolean> = _isManualOffline.asStateFlow()

    private val _isForceSyncing = MutableStateFlow(false)
    val isForceSyncing: StateFlow<Boolean> = _isForceSyncing.asStateFlow()

    private val _lastSyncedAtMillis = MutableStateFlow<Long?>(null)
    val lastSyncedAtMillis: StateFlow<Long?> = _lastSyncedAtMillis.asStateFlow()

    private val _syncLogs = MutableStateFlow<List<SyncLogEntry>>(
        listOf(
            SyncLogEntry(
                id = 0L,
                timestampMillis = System.currentTimeMillis(),
                message = "Persistent offline cache ready",
                kind = SyncLogKind.NETWORK
            )
        )
    )
    val syncLogs: StateFlow<List<SyncLogEntry>> = _syncLogs.asStateFlow()

    private val _selectedFilter = MutableStateFlow(TaskFilter.ALL)
    val selectedFilter: StateFlow<TaskFilter> = _selectedFilter.asStateFlow()

    private val _selectedProjectId = MutableStateFlow<String?>(null)
    val selectedProjectId: StateFlow<String?> = _selectedProjectId.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    val syncStatus: StateFlow<SyncStatusUi> = combine(
        isDeviceOnline,
        _isManualOffline,
        _isForceSyncing,
        tasksState,
        projectsState,
        _lastSyncedAtMillis
    ) { values ->
        val online = values[0] as Boolean
        val manualOff = values[1] as Boolean
        val forceSyncing = values[2] as Boolean
        @Suppress("UNCHECKED_CAST")
        val tasksUi = values[3] as UiState<List<SyncedTask>>
        @Suppress("UNCHECKED_CAST")
        val projectsUi = values[4] as UiState<List<SyncedProject>>
        val lastSync = values[5] as Long?

        val tasks = (tasksUi as? UiState.Success)?.data.orEmpty()
        val projects = (projectsUi as? UiState.Success)?.data.orEmpty()
        val pendingTasks = tasks.count { it.hasPendingWrites }
        val pendingProjects = projects.count { it.hasPendingWrites }
        val fromCacheOnly = (tasks.isNotEmpty() && tasks.all { it.isFromCache }) ||
            (projects.isNotEmpty() && projects.all { it.isFromCache })

        SyncStatusUi(
            isDeviceOnline = online,
            isManualOffline = manualOff,
            isSyncing = forceSyncing || (online && !manualOff && (pendingTasks + pendingProjects) > 0),
            pendingTaskCount = pendingTasks,
            pendingProjectCount = pendingProjects,
            hasCacheOnlyData = fromCacheOnly,
            lastSyncedAtMillis = lastSync
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = SyncStatusUi()
    )

    private var previousPendingTotal = 0
    private var previousDeviceOnline: Boolean? = null

    init {
        viewModelScope.launch {
            syncStatus.collect { status ->
                val prevOnline = previousDeviceOnline
                if (prevOnline != null && prevOnline != status.isDeviceOnline) {
                    appendLog(
                        message = if (status.isDeviceOnline) {
                            "Device network restored — resuming cloud sync"
                        } else {
                            "Device went offline — writes will queue locally"
                        },
                        kind = SyncLogKind.NETWORK
                    )
                }
                previousDeviceOnline = status.isDeviceOnline

                val currentPending = status.totalPendingCount
                if (previousPendingTotal > 0 && currentPending == 0 && status.isEffectivelyOnline) {
                    _lastSyncedAtMillis.value = System.currentTimeMillis()
                    val count = previousPendingTotal
                    val noun = if (count == 1) "change" else "changes"
                    appendLog("Synced $count queued $noun to cloud", SyncLogKind.SYNCED)
                } else if (
                    _lastSyncedAtMillis.value == null &&
                    status.isEffectivelyOnline &&
                    !status.hasCacheOnlyData &&
                    currentPending == 0 &&
                    tasksState.value is UiState.Success
                ) {
                    _lastSyncedAtMillis.value = System.currentTimeMillis()
                }
                previousPendingTotal = currentPending
            }
        }
    }

    fun selectFilter(filter: TaskFilter) {
        _selectedFilter.value = filter
    }

    fun selectProjectFilter(projectId: String?) {
        _selectedProjectId.value = projectId
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun clearAllFilters() {
        _selectedFilter.value = TaskFilter.ALL
        _selectedProjectId.value = null
        _searchQuery.value = ""
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    private fun expectOffline(): Boolean = !isDeviceOnline.value || _isManualOffline.value

    fun createTask(
        title: String,
        description: String,
        priority: TaskPriority,
        projectId: String,
        dueDateMillis: Long?,
        tags: List<String>,
        checklist: List<ChecklistEntry>,
        ringAlarm: Boolean = false
    ) {
        viewModelScope.launch {
            val offline = expectOffline()
            val result = repository.createTask(
                title = title,
                description = description,
                priority = priority,
                projectId = projectId,
                dueDateMillis = dueDateMillis,
                tags = tags,
                checklist = checklist,
                expectOffline = offline
            )
            result.onSuccess { (taskId, outcome) ->
                val alarmScheduled = if (ringAlarm && dueDateMillis != null && dueDateMillis > System.currentTimeMillis()) {
                    SyncAlarmScheduler.scheduleTaskAlarm(appContext, taskId, title.trim(), dueDateMillis)
                    true
                } else {
                    false
                }
                refreshArmedAlarms()
                val suffix = if (alarmScheduled) " (alarm armed)" else ""
                handleWriteSuccess("Created \"${title.trim()}\"$suffix", outcome)
            }.onFailure { err ->
                handleWriteFailure("Couldn't create task", err)
            }
        }
    }

    fun updateTask(
        taskId: String,
        title: String,
        description: String,
        completed: Boolean,
        priority: TaskPriority,
        projectId: String,
        dueDateMillis: Long?,
        tags: List<String>,
        checklist: List<ChecklistEntry>,
        ringAlarm: Boolean = false
    ) {
        viewModelScope.launch {
            val offline = expectOffline()
            val result = repository.updateTask(
                taskId = taskId,
                title = title,
                description = description,
                completed = completed,
                priority = priority,
                projectId = projectId,
                dueDateMillis = dueDateMillis,
                tags = tags,
                checklist = checklist,
                expectOffline = offline
            )
            result.onSuccess { outcome ->
                val alarmScheduled = if (!completed && ringAlarm && dueDateMillis != null && dueDateMillis > System.currentTimeMillis()) {
                    SyncAlarmScheduler.scheduleTaskAlarm(appContext, taskId, title.trim(), dueDateMillis)
                    true
                } else {
                    SyncAlarmScheduler.cancelTaskAlarm(appContext, taskId)
                    false
                }
                refreshArmedAlarms()
                val suffix = if (alarmScheduled) " (alarm armed)" else ""
                handleWriteSuccess("Updated \"${title.trim()}\"$suffix", outcome)
            }.onFailure { err ->
                handleWriteFailure("Couldn't update task", err)
            }
        }
    }

    fun toggleTaskCompletion(taskId: String, title: String, newCompleted: Boolean) {
        viewModelScope.launch {
            val offline = expectOffline()
            val result = repository.toggleTaskCompletion(
                taskId = taskId,
                completed = newCompleted,
                expectOffline = offline
            )
            result.onSuccess { outcome ->
                if (newCompleted) {
                    SyncAlarmScheduler.cancelTaskAlarm(appContext, taskId)
                    refreshArmedAlarms()
                }
                val verb = if (newCompleted) "Completed" else "Reopened"
                handleWriteSuccess("$verb \"$title\"", outcome, showSnackbar = offline)
            }.onFailure { err ->
                handleWriteFailure("Couldn't update status", err)
            }
        }
    }

    fun toggleChecklistItem(taskId: String, entries: List<ChecklistEntry>, index: Int) {
        if (index !in entries.indices) return
        val updated = entries.mapIndexed { idx, entry ->
            if (idx == index) entry.copy(done = !entry.done) else entry
        }
        viewModelScope.launch {
            val offline = expectOffline()
            val result = repository.updateTaskChecklist(taskId, updated, expectOffline = offline)
            result.onSuccess { outcome ->
                handleWriteSuccess("Updated checklist", outcome, showSnackbar = false)
            }.onFailure { err ->
                handleWriteFailure("Couldn't update checklist", err)
            }
        }
    }

    fun deleteTask(taskId: String, title: String) {
        viewModelScope.launch {
            val offline = expectOffline()
            val result = repository.deleteTask(taskId, expectOffline = offline)
            result.onSuccess { outcome ->
                SyncAlarmScheduler.cancelTaskAlarm(appContext, taskId)
                refreshArmedAlarms()
                handleWriteSuccess("Deleted \"$title\"", outcome)
            }.onFailure { err ->
                handleWriteFailure("Couldn't delete task", err)
            }
        }
    }

    fun cancelTaskAlarm(taskId: String, title: String) {
        SyncAlarmScheduler.cancelTaskAlarm(appContext, taskId)
        refreshArmedAlarms()
        _snackbarMessage.value = "Canceled alarm for \"$title\""
    }

    fun armAssignedAlarm(shareId: String, title: String, senderName: String, triggerAtMillis: Long) {
        if (triggerAtMillis <= System.currentTimeMillis()) {
            _snackbarMessage.value = "This assigned alarm time has already passed"
            return
        }
        val key = assignedAlarmKey(shareId)
        val alarmLabel = if (senderName.isNotBlank()) "$title (from $senderName)" else title
        val exact = SyncAlarmScheduler.scheduleTaskAlarm(appContext, key, alarmLabel, triggerAtMillis)
        refreshArmedAlarms()
        _snackbarMessage.value = if (exact) {
            "Exact alarm armed for \"$title\""
        } else {
            "Alarm armed for \"$title\""
        }
    }

    fun cancelAssignedAlarm(shareId: String, title: String, silent: Boolean = false) {
        SyncAlarmScheduler.cancelTaskAlarm(appContext, assignedAlarmKey(shareId))
        refreshArmedAlarms()
        if (!silent) {
            _snackbarMessage.value = "Canceled alarm for \"$title\""
        }
    }

    fun refreshArmedAlarms() {
        _armedTaskAlarmIds.value = SyncAlarmScheduler.getArmedTaskAlarmIds(appContext)
    }

    fun createProject(name: String, color: ProjectColor, icon: ProjectIcon) {
        viewModelScope.launch {
            val offline = expectOffline()
            val result = repository.createProject(name, color, icon, expectOffline = offline)
            result.onSuccess { outcome ->
                handleWriteSuccess("Created project \"${name.trim()}\"", outcome)
            }.onFailure { err ->
                handleWriteFailure("Couldn't create project", err)
            }
        }
    }

    fun updateProject(projectId: String, name: String, color: ProjectColor, icon: ProjectIcon) {
        viewModelScope.launch {
            val offline = expectOffline()
            val result = repository.updateProject(projectId, name, color, icon, expectOffline = offline)
            result.onSuccess { outcome ->
                handleWriteSuccess("Updated project \"${name.trim()}\"", outcome)
            }.onFailure { err ->
                handleWriteFailure("Couldn't update project", err)
            }
        }
    }

    fun deleteProject(projectId: String, name: String) {
        viewModelScope.launch {
            val offline = expectOffline()
            val affectedTaskIds = (tasksState.value as? UiState.Success)?.data
                .orEmpty()
                .filter { it.task.projectId == projectId }
                .map { it.task.id }
            val result = repository.deleteProjectAndMoveTasksToInbox(
                projectId = projectId,
                affectedTaskIds = affectedTaskIds,
                expectOffline = offline
            )
            result.onSuccess { outcome ->
                if (_selectedProjectId.value == projectId) {
                    _selectedProjectId.value = null
                }
                handleWriteSuccess("Removed project \"$name\"", outcome)
            }.onFailure { err ->
                handleWriteFailure("Couldn't remove project", err)
            }
        }
    }

    fun setManualOfflineMode(offline: Boolean) {
        viewModelScope.launch {
            val result = repository.setOfflineMode(offline)
            result.onSuccess {
                _isManualOffline.value = offline
                if (offline) {
                    appendLog("Work Offline mode enabled (network paused)", SyncLogKind.NETWORK)
                    _snackbarMessage.value = "Working offline — changes will queue locally"
                } else {
                    appendLog("Reconnecting to Cloud Firestore…", SyncLogKind.NETWORK)
                    _snackbarMessage.value = "Back online — syncing queued changes"
                    if (isDeviceOnline.value) {
                        triggerPendingFlush()
                    }
                }
            }.onFailure { err ->
                handleWriteFailure("Couldn't switch network mode", err)
            }
        }
    }

    fun forceSyncNow() {
        if (!isDeviceOnline.value) {
            _snackbarMessage.value = "No internet connection — changes remain queued safely"
            appendLog("Sync deferred: device is offline", SyncLogKind.NETWORK)
            return
        }
        viewModelScope.launch {
            if (_isManualOffline.value) {
                _isManualOffline.value = false
            }
            triggerPendingFlush()
        }
    }

    private suspend fun triggerPendingFlush() {
        _isForceSyncing.value = true
        val result = repository.waitForPendingWritesSync()
        _isForceSyncing.value = false
        result.onSuccess { flushed ->
            if (flushed) {
                _lastSyncedAtMillis.value = System.currentTimeMillis()
                appendLog("Cloud synchronization verified", SyncLogKind.SYNCED)
                _snackbarMessage.value = "All tasks synced with cloud"
            } else {
                appendLog("Sync in progress — still awaiting network confirmation", SyncLogKind.QUEUED)
                _snackbarMessage.value = "Still waiting for cloud confirmation"
            }
        }.onFailure { err ->
            handleWriteFailure("Sync failed", err)
        }
    }

    private fun handleWriteSuccess(
        action: String,
        outcome: WriteOutcome,
        showSnackbar: Boolean = true
    ) {
        if (outcome == WriteOutcome.QUEUED_OFFLINE) {
            appendLog("$action (queued offline)", SyncLogKind.QUEUED)
            if (showSnackbar) {
                _snackbarMessage.value = "$action • Saved offline"
            }
        } else {
            _lastSyncedAtMillis.value = System.currentTimeMillis()
            appendLog("$action (synced)", SyncLogKind.SYNCED)
            if (showSnackbar) {
                _snackbarMessage.value = action
            }
        }
    }

    private fun handleWriteFailure(prefix: String, error: Throwable) {
        val reason = error.localizedMessage ?: "Unknown error"
        appendLog("$prefix: $reason", SyncLogKind.ERROR)
        _snackbarMessage.value = "$prefix: $reason"
    }

    private fun appendLog(message: String, kind: SyncLogKind) {
        val entry = SyncLogEntry(
            id = logIdGen.getAndIncrement(),
            timestampMillis = System.currentTimeMillis(),
            message = message,
            kind = kind
        )
        _syncLogs.update { current -> (listOf(entry) + current).take(25) }
    }

    private companion object {
        const val TAG = "TaskSyncVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}

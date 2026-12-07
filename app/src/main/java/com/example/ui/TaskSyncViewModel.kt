package com.example.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ChecklistEntry
import com.example.data.ProjectColor
import com.example.data.ProjectIcon
import com.example.data.SyncedProject
import com.example.data.SyncedTask
import com.example.data.TaskFilter
import com.example.data.TaskPriority
import com.example.data.TaskSyncRepository
import com.example.sync.SyncAlarmScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class AppDestination {
    CHATS,
    STATUS,
    CALLS,
    SETTINGS
}

class TaskSyncViewModel(
    private val appContext: Context,
    private val repository: TaskSyncRepository,
    private val currentUserId: String
) : ViewModel() {

    private val _armedTaskAlarmIds = MutableStateFlow(SyncAlarmScheduler.getArmedTaskAlarmIds(appContext))
    val armedTaskAlarmIds: StateFlow<Set<String>> = _armedTaskAlarmIds.asStateFlow()

    val tasksState: StateFlow<UiState<List<SyncedTask>>> = repository.observeTasks(currentUserId)
        .map<List<SyncedTask>, UiState<List<SyncedTask>>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing tasks", error)
            emit(UiState.Error(error.message ?: "Failed to load tasks"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val projectsState: StateFlow<UiState<List<SyncedProject>>> = repository.observeProjects(currentUserId)
        .map<List<SyncedProject>, UiState<List<SyncedProject>>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing projects", error)
            emit(UiState.Error(error.message ?: "Failed to load projects"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    private val _selectedFilter = MutableStateFlow(TaskFilter.ALL)
    val selectedFilter: StateFlow<TaskFilter> = _selectedFilter.asStateFlow()

    private val _selectedProjectId = MutableStateFlow<String?>(null)
    val selectedProjectId: StateFlow<String?> = _selectedProjectId.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    init {
        // Migrate any legacy server-stored tasks/projects locally and delete them from Firebase server
        viewModelScope.launch {
            repository.migrateAndDeleteLegacyServerTasksAndProjects(currentUserId)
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
            val result = repository.createTask(
                userId = currentUserId,
                title = title,
                description = description,
                priority = priority,
                projectId = projectId,
                dueDateMillis = dueDateMillis,
                tags = tags,
                checklist = checklist
            )
            result.onSuccess { taskId ->
                val alarmScheduled = if (ringAlarm && dueDateMillis != null && dueDateMillis > System.currentTimeMillis()) {
                    SyncAlarmScheduler.scheduleTaskAlarm(appContext, taskId, title.trim(), dueDateMillis)
                    true
                } else {
                    false
                }
                refreshArmedAlarms()
                val suffix = if (alarmScheduled) " (alarm armed)" else ""
                _snackbarMessage.value = "Created \"${title.trim()}\"$suffix"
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
            val existingSortOrder = (tasksState.value as? UiState.Success)?.data
                ?.firstOrNull { it.task.id == taskId }?.task?.sortOrder
                ?: System.currentTimeMillis()
            val result = repository.updateTask(
                userId = currentUserId,
                taskId = taskId,
                title = title,
                description = description,
                completed = completed,
                priority = priority,
                projectId = projectId,
                dueDateMillis = dueDateMillis,
                tags = tags,
                checklist = checklist,
                sortOrder = existingSortOrder
            )
            result.onSuccess {
                val alarmScheduled = if (!completed && ringAlarm && dueDateMillis != null && dueDateMillis > System.currentTimeMillis()) {
                    SyncAlarmScheduler.scheduleTaskAlarm(appContext, taskId, title.trim(), dueDateMillis)
                    true
                } else {
                    SyncAlarmScheduler.cancelTaskAlarm(appContext, taskId)
                    false
                }
                refreshArmedAlarms()
                val suffix = if (alarmScheduled) " (alarm armed)" else ""
                _snackbarMessage.value = "Updated \"${title.trim()}\"$suffix"
            }.onFailure { err ->
                handleWriteFailure("Couldn't update task", err)
            }
        }
    }

    fun toggleTaskCompletion(taskId: String, title: String, newCompleted: Boolean) {
        viewModelScope.launch {
            val result = repository.toggleTaskCompletion(
                userId = currentUserId,
                taskId = taskId,
                completed = newCompleted
            )
            result.onSuccess {
                if (newCompleted) {
                    SyncAlarmScheduler.cancelTaskAlarm(appContext, taskId)
                    refreshArmedAlarms()
                }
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
            val result = repository.toggleChecklistItem(currentUserId, taskId, updated)
            result.onFailure { err ->
                handleWriteFailure("Couldn't update checklist", err)
            }
        }
    }

    fun deleteTask(taskId: String, title: String) {
        viewModelScope.launch {
            val result = repository.deleteTask(currentUserId, taskId)
            result.onSuccess {
                SyncAlarmScheduler.cancelTaskAlarm(appContext, taskId)
                refreshArmedAlarms()
                _snackbarMessage.value = "Deleted \"$title\""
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
            val result = repository.createProject(currentUserId, name, color, icon)
            result.onSuccess {
                _snackbarMessage.value = "Created project \"${name.trim()}\""
            }.onFailure { err ->
                handleWriteFailure("Couldn't create project", err)
            }
        }
    }

    fun updateProject(projectId: String, name: String, color: ProjectColor, icon: ProjectIcon) {
        viewModelScope.launch {
            val result = repository.updateProject(currentUserId, projectId, name, color, icon)
            result.onSuccess {
                _snackbarMessage.value = "Updated project \"${name.trim()}\""
            }.onFailure { err ->
                handleWriteFailure("Couldn't update project", err)
            }
        }
    }

    fun deleteProject(projectId: String, name: String) {
        viewModelScope.launch {
            val result = repository.deleteProject(currentUserId, projectId)
            result.onSuccess {
                if (_selectedProjectId.value == projectId) {
                    _selectedProjectId.value = null
                }
                _snackbarMessage.value = "Removed project \"$name\""
            }.onFailure { err ->
                handleWriteFailure("Couldn't remove project", err)
            }
        }
    }

    private fun handleWriteFailure(prefix: String, error: Throwable) {
        val reason = error.localizedMessage ?: "Unknown error"
        _snackbarMessage.value = "$prefix: $reason"
    }

    private companion object {
        const val TAG = "TaskSyncVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}

package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.AssignmentTurnedIn
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.Project
import com.example.data.ProjectColor
import com.example.data.ProjectIcon
import com.example.data.SyncedProject
import com.example.data.SyncedTask
import com.example.data.TaskFilter
import com.example.data.TaskPriority
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun TasksScreen(
    currentUserId: String,
    tasksState: UiState<List<SyncedTask>>,
    projectsState: UiState<List<SyncedProject>>,
    armedTaskAlarmIds: Set<String>,
    selectedFilter: TaskFilter,
    selectedProjectId: String?,
    searchQuery: String,
    onSelectFilter: (TaskFilter) -> Unit,
    onSelectProjectFilter: (String?) -> Unit,
    onClearProjectFilter: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onClearAllFilters: () -> Unit,
    onToggleTask: (SyncedTask) -> Unit,
    onOpenTaskEditor: (SyncedTask?, Boolean) -> Unit,
    onDeleteTasks: (List<SyncedTask>) -> Unit,
    onCreateProject: (String, ProjectColor, ProjectIcon) -> Unit,
    onUpdateProject: (String, String, ProjectColor, ProjectIcon) -> Unit,
    onDeleteProject: (String, String) -> Unit,
    onCancelTaskAlarm: (String, String) -> Unit = { _, _ -> },
    onScheduleFeedback: (String) -> Unit = {},
    notificationCount: Int = 0,
    onOpenNotifications: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val projectsList = remember(projectsState) {
        (projectsState as? UiState.Success)?.data.orEmpty()
    }
    val projectsById = remember(projectsList) {
        projectsList.associate { it.project.id to it.project }
    }
    var showCreateProjectDialog by remember { mutableStateOf(false) }
    var showManageProjectsDialog by remember { mutableStateOf(false) }
    var editingProject by remember { mutableStateOf<Project?>(null) }
    var deletingProject by remember { mutableStateOf<Project?>(null) }

    // Multi-select & Delete confirmation popup state
    var selectedTaskIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDeleteTasksPopup by remember { mutableStateOf(false) }

    val allTasksForLookup = remember(tasksState) {
        (tasksState as? UiState.Success)?.data.orEmpty()
    }
    val selectedTaskObjects = remember(allTasksForLookup, selectedTaskIds) {
        allTasksForLookup.filter { it.task.id in selectedTaskIds }
    }
    val isSelectionMode = selectedTaskIds.isNotEmpty()

    BackHandler(enabled = isSelectionMode) {
        selectedTaskIds = emptySet()
    }
    BackHandler(enabled = !isSelectionMode && onBack != null) {
        onBack?.invoke()
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .align(Alignment.TopCenter)
        ) {
            // Top Header Row (transforms into WhatsApp-style Selection Action Bar when tasks are selected)
            if (isSelectionMode) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("tasks_selection_bar")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            IconButton(
                                onClick = { selectedTaskIds = emptySet() },
                                modifier = Modifier.testTag("tasks_clear_selection_button")
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Cancel selection")
                            }
                            Text(
                                text = "${selectedTaskIds.size} selected",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    val allVisibleIds = allTasksForLookup.map { it.task.id }.toSet()
                                    selectedTaskIds = if (selectedTaskIds.size >= allVisibleIds.size) {
                                        emptySet()
                                    } else {
                                        allVisibleIds
                                    }
                                },
                                modifier = Modifier.testTag("tasks_select_all_button")
                            ) {
                                Icon(Icons.Filled.SelectAll, contentDescription = "Select all tasks")
                            }
                            IconButton(
                                onClick = { showDeleteTasksPopup = true },
                                modifier = Modifier.testTag("tasks_multi_delete_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = "Delete selected tasks",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = if (onBack != null) 8.dp else 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp)
                ) {
                    if (onBack != null) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("tasks_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to Settings"
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedProjectId?.let { projectsById[it]?.name }
                                ?: stringResource(R.string.tasks_title),
                            style = MaterialTheme.typography.headlineMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            when (tasksState) {
                is UiState.Loading -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        CircularProgressIndicator()
                    }
                }

                is UiState.Error -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Text(
                                    text = tasksState.message,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                        }
                    }
                }

                is UiState.Success -> {
                    val allTasks = tasksState.data
                    val query = searchQuery.trim().lowercase()
                    val filteredTasks = remember(allTasks, selectedFilter, selectedProjectId, query) {
                        allTasks.filter { synced ->
                            val t = synced.task
                            val matchesProject = selectedProjectId == null || t.projectId == selectedProjectId
                            val matchesQuery = query.isEmpty() ||
                                t.title.lowercase().contains(query) ||
                                t.description.lowercase().contains(query) ||
                                t.tags.any { it.lowercase().contains(query) }
                            val matchesFilter = when (selectedFilter) {
                                TaskFilter.ALL -> true
                                TaskFilter.ACTIVE -> !t.completed
                                TaskFilter.TODAY -> !t.completed && isDueToday(t.dueDateMillis)
                                TaskFilter.HIGH_PRIORITY -> !t.completed &&
                                    (t.priorityEnum == TaskPriority.HIGH || t.priorityEnum == TaskPriority.URGENT)
                                TaskFilter.COMPLETED -> t.completed
                            }
                            matchesProject && matchesQuery && matchesFilter
                        }
                    }

                    val totalCount = allTasks.size
                    val doneCount = allTasks.count { it.task.completed }
                    val activeCount = totalCount - doneCount
                    val pendingSyncCount = allTasks.count { it.hasPendingWrites }

                    LazyColumn(
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = 4.dp,
                            bottom = 104.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                            item(key = "tasks_search_bar") {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = onSearchQueryChange,
                                    placeholder = {
                                        Text(
                                            text = stringResource(R.string.tasks_search_placeholder),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Filled.Search,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    trailingIcon = {
                                        if (searchQuery.isNotEmpty()) {
                                            IconButton(onClick = { onSearchQueryChange("") }) {
                                                Icon(
                                                    imageVector = Icons.Filled.Close,
                                                    contentDescription = "Clear search"
                                                )
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("task_search_input")
                                )
                            }

                            item(key = "tasks_progress_hero_card") {
                                TaskProgressHeroCard(
                                    activeCount = activeCount,
                                    pendingSyncCount = pendingSyncCount,
                                    doneCount = doneCount
                                )
                            }

                            item(key = "inline_projects_strip") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "Projects",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        TextButton(
                                            onClick = { showManageProjectsDialog = true },
                                            modifier = Modifier.testTag("manage_projects_inline_button")
                                        ) {
                                            Text("Manage (${projectsList.size})")
                                        }
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                    ) {
                                        val inboxCount = allTasks.count { it.task.projectId.isEmpty() }
                                        FilterChip(
                                            selected = selectedProjectId == "",
                                            onClick = {
                                                onSelectProjectFilter(if (selectedProjectId == "") null else "")
                                            },
                                            label = { Text("Inbox ($inboxCount)") },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Filled.Inbox,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            modifier = Modifier.testTag("inline_project_inbox")
                                        )
                                        projectsList.forEach { sp ->
                                            val proj = sp.project
                                            val count = allTasks.count { it.task.projectId == proj.id }
                                            FilterChip(
                                                selected = selectedProjectId == proj.id,
                                                onClick = {
                                                    onSelectProjectFilter(if (selectedProjectId == proj.id) null else proj.id)
                                                },
                                                label = { Text("${proj.name} ($count)") },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = projectIconVector(proj.iconEnum),
                                                        contentDescription = null,
                                                        tint = proj.colorEnum.color,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                },
                                                modifier = Modifier.testTag("inline_project_${proj.id}")
                                            )
                                        }
                                        FilterChip(
                                            selected = false,
                                            onClick = { showCreateProjectDialog = true },
                                            label = { Text("New") },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Filled.Add,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            modifier = Modifier.testTag("inline_project_add")
                                        )
                                    }
                                }
                            }

                            // Task Headings & Filter Chips
                            item(key = "task_headings") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = when {
                                                selectedProjectId == "" -> stringResource(R.string.tasks_inbox)
                                                selectedProjectId != null -> projectsById[selectedProjectId]?.name ?: "Tasks"
                                                else -> "Tasks"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "${filteredTasks.size} shown",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                    ) {
                                        if (selectedProjectId != null) {
                                            val projectName = projectsById[selectedProjectId]?.name
                                                ?: stringResource(R.string.tasks_inbox)
                                            FilterChip(
                                                selected = true,
                                                onClick = onClearProjectFilter,
                                                label = { Text(projectName) },
                                                trailingIcon = {
                                                    Icon(
                                                        imageVector = Icons.Filled.Close,
                                                        contentDescription = "Clear project filter",
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            )
                                        }
                                        TaskFilterChip(
                                            label = stringResource(R.string.filter_all),
                                            selected = selectedFilter == TaskFilter.ALL,
                                            onClick = { onSelectFilter(TaskFilter.ALL) },
                                            tag = "filter_all"
                                        )
                                        TaskFilterChip(
                                            label = stringResource(R.string.filter_active),
                                            selected = selectedFilter == TaskFilter.ACTIVE,
                                            onClick = { onSelectFilter(TaskFilter.ACTIVE) },
                                            tag = "filter_active"
                                        )
                                        TaskFilterChip(
                                            label = stringResource(R.string.filter_today),
                                            selected = selectedFilter == TaskFilter.TODAY,
                                            onClick = { onSelectFilter(TaskFilter.TODAY) },
                                            tag = "filter_today"
                                        )
                                        TaskFilterChip(
                                            label = stringResource(R.string.filter_high_priority),
                                            selected = selectedFilter == TaskFilter.HIGH_PRIORITY,
                                            onClick = { onSelectFilter(TaskFilter.HIGH_PRIORITY) },
                                            tag = "filter_high"
                                        )
                                        TaskFilterChip(
                                            label = stringResource(R.string.filter_completed),
                                            selected = selectedFilter == TaskFilter.COMPLETED,
                                            onClick = { onSelectFilter(TaskFilter.COMPLETED) },
                                            tag = "filter_completed"
                                        )
                                    }
                                }
                            }

                            // Tasks List
                            if (filteredTasks.isEmpty()) {
                                item(key = "empty_state") {
                                    TasksEmptyState(
                                        hasAnyTasks = allTasks.isNotEmpty(),
                                        onCreateTask = { onOpenTaskEditor(null, false) },
                                        onClearFilters = onClearAllFilters
                                    )
                                }
                            } else {
                                items(
                                    items = filteredTasks,
                                    key = { it.task.id }
                                ) { syncedTask ->
                                    val isSelected = syncedTask.task.id in selectedTaskIds
                                    val hasArmedAlarm = syncedTask.task.id in armedTaskAlarmIds
                                    TaskCard(
                                        syncedTask = syncedTask,
                                        project = projectsById[syncedTask.task.projectId],
                                        hasArmedAlarm = hasArmedAlarm,
                                        isSelected = isSelected,
                                        isSelectionMode = isSelectionMode,
                                        onToggleComplete = { onToggleTask(syncedTask) },
                                        onLongClick = {
                                            selectedTaskIds = if (isSelected) {
                                                selectedTaskIds - syncedTask.task.id
                                            } else {
                                                selectedTaskIds + syncedTask.task.id
                                            }
                                        },
                                        onClick = {
                                            if (isSelectionMode) {
                                                selectedTaskIds = if (isSelected) {
                                                    selectedTaskIds - syncedTask.task.id
                                                } else {
                                                    selectedTaskIds + syncedTask.task.id
                                                }
                                            } else {
                                                onOpenTaskEditor(syncedTask, hasArmedAlarm)
                                            }
                                        }
                                    )
                                }
                            }
                    }
                }
            }
        }

        if (!isSelectionMode) {
            ExtendedFloatingActionButton(
                onClick = { onOpenTaskEditor(null, false) },
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null
                    )
                },
                text = {
                    Text(stringResource(R.string.tasks_new_task))
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 20.dp)
                    .testTag("add_task_fab")
            )
        }
    }

    if (showDeleteTasksPopup && selectedTaskObjects.isNotEmpty()) {
        val count = selectedTaskObjects.size
        AlertDialog(
            onDismissRequest = { showDeleteTasksPopup = false },
            title = { Text(if (count == 1) "Delete Task?" else "Delete $count Tasks?") },
            text = {
                Text(
                    if (count == 1) {
                        "Are you sure you want to delete \"${selectedTaskObjects.first().task.title}\"? Any armed alarm for this task will also be cancelled."
                    } else {
                        "Are you sure you want to delete $count selected tasks? Any armed alarms for them will also be cancelled."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targets = selectedTaskObjects
                        showDeleteTasksPopup = false
                        selectedTaskIds = emptySet()
                        onDeleteTasks(targets)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_selected_tasks_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteTasksPopup = false }) {
                    Text(stringResource(R.string.editor_cancel))
                }
            }
        )
    }

    if (showManageProjectsDialog) {
        ManageProjectsDialog(
            projects = projectsList.map { it.project },
            onSelectProject = { projId ->
                onSelectProjectFilter(projId)
                showManageProjectsDialog = false
            },
            onCreateProject = {
                showManageProjectsDialog = false
                showCreateProjectDialog = true
            },
            onEditProject = { proj ->
                showManageProjectsDialog = false
                editingProject = proj
            },
            onDeleteProject = { proj ->
                showManageProjectsDialog = false
                deletingProject = proj
            },
            onDismiss = { showManageProjectsDialog = false }
        )
    }

    if (showCreateProjectDialog) {
        ProjectEditorDialog(
            initial = null,
            onDismiss = { showCreateProjectDialog = false },
            onSave = { name, color, icon ->
                onCreateProject(name, color, icon)
                showCreateProjectDialog = false
            }
        )
    }

    editingProject?.let { proj ->
        ProjectEditorDialog(
            initial = proj,
            onDismiss = { editingProject = null },
            onSave = { name, color, icon ->
                onUpdateProject(proj.id, name, color, icon)
                editingProject = null
            }
        )
    }

    deletingProject?.let { proj ->
        AlertDialog(
            onDismissRequest = { deletingProject = null },
            title = { Text(stringResource(R.string.projects_delete_confirm_title)) },
            text = { Text(stringResource(R.string.projects_delete_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteProject(proj.id, proj.name)
                        deletingProject = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.editor_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingProject = null }) {
                    Text(stringResource(R.string.editor_cancel))
                }
            }
        )
    }
}

@Composable
private fun ManageProjectsDialog(
    projects: List<Project>,
    onSelectProject: (String?) -> Unit,
    onCreateProject: () -> Unit,
    onEditProject: (Project) -> Unit,
    onDeleteProject: (Project) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Manage Projects") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (projects.isEmpty()) {
                    Text(
                        text = stringResource(R.string.projects_empty_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    projects.forEach { proj ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectProject(proj.id) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = projectIconVector(proj.iconEnum),
                                    contentDescription = null,
                                    tint = proj.colorEnum.color,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = proj.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onEditProject(proj) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Edit,
                                        contentDescription = "Edit project",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteProject(proj) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteOutline,
                                        contentDescription = "Delete project",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onCreateProject) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.projects_new_project))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun TaskProgressHeroCard(
    activeCount: Int,
    pendingSyncCount: Int,
    doneCount: Int
) {
    val total = activeCount + doneCount
    val completedPct = if (total == 0) 0 else ((doneCount * 100f) / total).toInt().coerceIn(0, 100)
    val activePct = if (total == 0) 0 else (100 - completedPct).coerceIn(0, 100)
    val activeAccent = Color(0xFFFBBF24)
    val pendingSyncAccent = Color(0xFF93C5FD)

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(BrandHeroNavy, BrandHeroNavyDeep)
                )
            )
    ) {
        val heroAccent = com.example.ui.theme.LocalAppThemeAccent.current.darkPrimary
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "TASKS & REMINDERS",
                        style = MaterialTheme.typography.labelSmall,
                        color = heroAccent
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Ready for your day",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Active $activePct%",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = activeAccent
                )
                Text(
                    text = "Completed $completedPct%",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = heroAccent
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(9.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                if (total > 0) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (activeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .weight(activeCount.toFloat())
                                    .fillMaxHeight()
                                    .background(activeAccent)
                            )
                        }
                        if (activeCount > 0 && doneCount > 0) {
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .background(BrandHeroNavyDeep)
                            )
                        }
                        if (doneCount > 0) {
                            Box(
                                modifier = Modifier
                                    .weight(doneCount.toFloat())
                                    .fillMaxHeight()
                                    .background(heroAccent)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                HeroMetric("ACTIVE", activeCount.toString(), activeAccent)
                HeroMetric("PENDING SYNC", pendingSyncCount.toString(), pendingSyncAccent)
                HeroMetric("COMPLETED", doneCount.toString(), heroAccent)
            }
        }
    }
}

@Composable
private fun HeroMetric(label: String, value: String, valueColor: Color) {
    Column {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            color = valueColor
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF94A3B8)
        )
    }
}

@Composable
private fun TaskFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        modifier = Modifier.testTag(tag)
    )
}

private fun formatTaskCreatedTime(createdAtMillis: Long): String {
    val nowCal = Calendar.getInstance()
    val createdCal = Calendar.getInstance().apply { timeInMillis = createdAtMillis }
    val sameDay = nowCal.get(Calendar.YEAR) == createdCal.get(Calendar.YEAR) &&
        nowCal.get(Calendar.DAY_OF_YEAR) == createdCal.get(Calendar.DAY_OF_YEAR)
    val pattern = if (sameDay) "'Today,' h:mm a" else "MMM d, h:mm a"
    return SimpleDateFormat(pattern, Locale.US)
        .format(Date(createdAtMillis))
        .replace("am", "AM")
        .replace("pm", "PM")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TaskCard(
    syncedTask: SyncedTask,
    project: Project?,
    hasArmedAlarm: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onToggleComplete: () -> Unit,
    onLongClick: () -> Unit,
    onClick: () -> Unit
) {
    val task = syncedTask.task
    val priority = task.priorityEnum
    val checklist = task.checklistEntries
    val doneSubtasks = checklist.count { it.done }
    val overdue = isDueOverdue(task.dueDateMillis, task.completed)
    val createdMillis = task.createdAt?.toDate()?.time
        ?: task.sortOrder.takeIf { it > 1_000_000_000_000L }
    val createdTimeLabel = remember(createdMillis) {
        createdMillis?.let { formatTaskCreatedTime(it) }
    }

    val checkBg by animateColorAsState(
        targetValue = if (task.completed) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "checkBg"
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = when {
                isSelected -> MaterialTheme.colorScheme.primary
                syncedTask.hasPendingWrites -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        ),
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("task_card_${task.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .fillMaxHeight()
                    .background(
                        when {
                            isSelected -> MaterialTheme.colorScheme.primary
                            task.completed -> MaterialTheme.colorScheme.outlineVariant
                            else -> priority.accentColor
                        }
                    )
            )

            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 10.dp, top = 12.dp, bottom = 12.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .clickable {
                            if (isSelectionMode) onClick() else onToggleComplete()
                        }
                        .testTag("task_checkbox_${task.id}")
                ) {
                    if (isSelectionMode) {
                        Icon(
                            imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                            contentDescription = if (isSelected) "Selected" else "Select task",
                            tint = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(24.dp)
                        )
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = checkBg,
                            border = BorderStroke(
                                width = 2.dp,
                                color = if (task.completed) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    priority.accentColor
                                }
                            ),
                            modifier = Modifier.size(24.dp)
                        ) {
                            if (task.completed) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = "Mark incomplete",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = task.title,
                            style = MaterialTheme.typography.titleMedium,
                            textDecoration = if (task.completed) TextDecoration.LineThrough else TextDecoration.None,
                            color = if (task.completed) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (syncedTask.hasPendingWrites) {
                                Surface(
                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.CloudUpload,
                                            contentDescription = stringResource(R.string.sync_badge_pending),
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = "QUEUED",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.CloudDone,
                                    contentDescription = stringResource(R.string.sync_badge_cloud),
                                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    if (task.description.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = task.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (!createdTimeLabel.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(5.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AccessTime,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Created $createdTimeLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        PriorityPill(priority = priority)

                        if (project != null) {
                            Surface(
                                color = project.colorEnum.color.copy(alpha = 0.14f),
                                contentColor = project.colorEnum.color,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = projectIconVector(project.iconEnum),
                                        contentDescription = null,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = project.name,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }

                        if (task.dueDateMillis != null) {
                            Surface(
                                color = when {
                                    overdue -> MaterialTheme.colorScheme.errorContainer
                                    hasArmedAlarm -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                },
                                contentColor = when {
                                    overdue -> MaterialTheme.colorScheme.onErrorContainer
                                    hasArmedAlarm -> MaterialTheme.colorScheme.onPrimaryContainer
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = if (hasArmedAlarm) Icons.Filled.Alarm else Icons.Filled.CalendarToday,
                                        contentDescription = if (hasArmedAlarm) "Alarm armed" else null,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = formatDueDateLabel(task.dueDateMillis),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }

                        if (checklist.isNotEmpty()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Checklist,
                                        contentDescription = null,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = "$doneSubtasks/${checklist.size}",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }

                        task.tags.take(3).forEach { tag ->
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TasksEmptyState(
    hasAnyTasks: Boolean,
    onCreateTask: () -> Unit,
    onClearFilters: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_tasks_1795230467015),
                contentDescription = stringResource(R.string.tasks_empty_illustration_desc),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(RoundedCornerShape(16.dp))
            )
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = if (hasAnyTasks) {
                    stringResource(R.string.tasks_filtered_empty_title)
                } else {
                    stringResource(R.string.tasks_empty_title)
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (hasAnyTasks) {
                    stringResource(R.string.tasks_filtered_empty_subtitle)
                } else {
                    stringResource(R.string.tasks_empty_subtitle)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (hasAnyTasks) {
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedButton(
                    onClick = onClearFilters,
                    modifier = Modifier.testTag("clear_filters_button")
                ) {
                    Text(stringResource(R.string.tasks_clear_filters))
                }
            }
        }
    }
}

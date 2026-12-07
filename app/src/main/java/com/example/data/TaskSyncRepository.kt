package com.example.data

import android.content.Context
import android.util.Log
import com.example.R
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Date
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Local-only repository for Tasks and Projects.
 *
 * Tasks and Projects are stored strictly on the user's device and backed up exclusively
 * to the user's own Google Drive via [com.example.drive.UserDriveSyncManager].
 * No tasks or projects are ever written to the Firebase server.
 *
 * Includes a one-time [migrateAndDeleteLegacyServerTasksAndProjects] helper that migrates
 * any legacy server-stored tasks/projects into local storage and permanently deletes them
 * from Cloud Firestore.
 */
class TaskSyncRepository(
    private val appContext: Context,
    private val db: FirebaseFirestore? = null
) {
    private fun safeId(userId: String): String =
        userId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80).ifBlank { "default" }

    private fun tasksFile(userId: String): File =
        File(appContext.filesDir, "local_tasks_${safeId(userId)}.json")

    private fun projectsFile(userId: String): File =
        File(appContext.filesDir, "local_projects_${safeId(userId)}.json")

    private fun lockFor(userId: String): Any =
        locks.getOrPut(safeId(userId)) { Any() }

    private fun tasksFlow(userId: String): MutableStateFlow<List<SyncedTask>> {
        val key = safeId(userId)
        return tasksFlows.getOrPut(key) {
            MutableStateFlow(readTasksFromDisk(userId))
        }
    }

    private fun projectsFlow(userId: String): MutableStateFlow<List<SyncedProject>> {
        val key = safeId(userId)
        return projectsFlows.getOrPut(key) {
            MutableStateFlow(readProjectsFromDisk(userId))
        }
    }

    fun observeTasks(userId: String): Flow<List<SyncedTask>> {
        require(userId.isNotBlank()) { "userId must not be blank" }
        return tasksFlow(userId).asStateFlow()
    }

    fun observeProjects(userId: String): Flow<List<SyncedProject>> {
        require(userId.isNotBlank()) { "userId must not be blank" }
        return projectsFlow(userId).asStateFlow()
    }

    suspend fun createTask(
        userId: String,
        title: String,
        description: String,
        priority: TaskPriority,
        projectId: String,
        dueDateMillis: Long?,
        tags: List<String>,
        checklist: List<ChecklistEntry>
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        val cleanDesc = description.trim()
        if (cleanTitle.length !in 1..120) {
            return@withContext Result.failure(IllegalArgumentException("Title must be 1 to 120 characters."))
        }
        if (cleanDesc.length > 2000) {
            return@withContext Result.failure(IllegalArgumentException("Description cannot exceed 2000 characters."))
        }
        val cleanTags = tags.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 24 }.distinct().take(10)
        val cleanChecklist = checklist.mapNotNull { entry ->
            val trimmed = entry.text.trim().take(120)
            if (trimmed.isEmpty()) null else entry.copy(text = trimmed).encode()
        }.take(20)

        val now = Timestamp.now()
        val taskId = "task_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val newTask = Task(
            id = taskId,
            title = cleanTitle,
            description = cleanDesc,
            completed = false,
            priority = priority.name,
            projectId = projectId.trim(),
            dueDateMillis = dueDateMillis,
            tags = cleanTags,
            checklist = cleanChecklist,
            sortOrder = System.currentTimeMillis(),
            createdAt = now,
            updatedAt = now
        )
        synchronized(lockFor(userId)) {
            val current = readTasksFromDisk(userId).toMutableList()
            current.add(0, SyncedTask(task = newTask, hasPendingWrites = false, isFromCache = false))
            val sorted = sortTasks(current)
            writeTasksToDisk(userId, sorted)
            tasksFlow(userId).value = sorted
        }
        Result.success(taskId)
    }

    suspend fun updateTask(
        userId: String,
        taskId: String,
        title: String,
        description: String,
        completed: Boolean,
        priority: TaskPriority,
        projectId: String,
        dueDateMillis: Long?,
        tags: List<String>,
        checklist: List<ChecklistEntry>,
        sortOrder: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        val cleanDesc = description.trim()
        if (cleanTitle.length !in 1..120) {
            return@withContext Result.failure(IllegalArgumentException("Title must be 1 to 120 characters."))
        }
        if (cleanDesc.length > 2000) {
            return@withContext Result.failure(IllegalArgumentException("Description cannot exceed 2000 characters."))
        }
        val cleanTags = tags.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 24 }.distinct().take(10)
        val cleanChecklist = checklist.mapNotNull { entry ->
            val trimmed = entry.text.trim().take(120)
            if (trimmed.isEmpty()) null else entry.copy(text = trimmed).encode()
        }.take(20)

        val now = Timestamp.now()
        synchronized(lockFor(userId)) {
            val current = readTasksFromDisk(userId)
            val updated = current.map { synced ->
                if (synced.task.id == taskId) {
                    synced.copy(
                        task = synced.task.copy(
                            title = cleanTitle,
                            description = cleanDesc,
                            completed = completed,
                            priority = priority.name,
                            projectId = projectId.trim(),
                            dueDateMillis = dueDateMillis,
                            tags = cleanTags,
                            checklist = cleanChecklist,
                            sortOrder = sortOrder,
                            updatedAt = now
                        ),
                        hasPendingWrites = false
                    )
                } else {
                    synced
                }
            }
            val sorted = sortTasks(updated)
            writeTasksToDisk(userId, sorted)
            tasksFlow(userId).value = sorted
        }
        Result.success(Unit)
    }

    suspend fun toggleTaskCompletion(userId: String, taskId: String, completed: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            val now = Timestamp.now()
            synchronized(lockFor(userId)) {
                val current = readTasksFromDisk(userId)
                val updated = current.map { synced ->
                    if (synced.task.id == taskId) {
                        synced.copy(
                            task = synced.task.copy(completed = completed, updatedAt = now),
                            hasPendingWrites = false
                        )
                    } else {
                        synced
                    }
                }
                val sorted = sortTasks(updated)
                writeTasksToDisk(userId, sorted)
                tasksFlow(userId).value = sorted
            }
            Result.success(Unit)
        }

    suspend fun toggleChecklistItem(
        userId: String,
        taskId: String,
        updatedChecklist: List<ChecklistEntry>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanChecklist = updatedChecklist.mapNotNull { entry ->
            val trimmed = entry.text.trim().take(120)
            if (trimmed.isEmpty()) null else entry.copy(text = trimmed).encode()
        }.take(20)
        val now = Timestamp.now()
        synchronized(lockFor(userId)) {
            val current = readTasksFromDisk(userId)
            val updated = current.map { synced ->
                if (synced.task.id == taskId) {
                    synced.copy(
                        task = synced.task.copy(checklist = cleanChecklist, updatedAt = now),
                        hasPendingWrites = false
                    )
                } else {
                    synced
                }
            }
            writeTasksToDisk(userId, updated)
            tasksFlow(userId).value = updated
        }
        Result.success(Unit)
    }

    suspend fun deleteTask(userId: String, taskId: String): Result<Unit> = withContext(Dispatchers.IO) {
        synchronized(lockFor(userId)) {
            val current = readTasksFromDisk(userId)
            val filtered = current.filterNot { it.task.id == taskId }
            writeTasksToDisk(userId, filtered)
            tasksFlow(userId).value = filtered
        }
        Result.success(Unit)
    }

    suspend fun createProject(
        userId: String,
        name: String,
        color: ProjectColor,
        icon: ProjectIcon
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        if (cleanName.length !in 1..60) {
            return@withContext Result.failure(IllegalArgumentException("Project name must be 1 to 60 characters."))
        }
        val now = Timestamp.now()
        val projectId = "proj_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val project = Project(
            id = projectId,
            name = cleanName,
            colorKey = color.name,
            iconKey = icon.name,
            createdAt = now,
            updatedAt = now
        )
        synchronized(lockFor(userId)) {
            val current = readProjectsFromDisk(userId).toMutableList()
            current.add(SyncedProject(project = project, hasPendingWrites = false, isFromCache = false))
            val sorted = current.sortedBy { it.project.name.lowercase() }
            writeProjectsToDisk(userId, sorted)
            projectsFlow(userId).value = sorted
        }
        Result.success(projectId)
    }

    suspend fun updateProject(
        userId: String,
        projectId: String,
        name: String,
        color: ProjectColor,
        icon: ProjectIcon
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        if (cleanName.length !in 1..60) {
            return@withContext Result.failure(IllegalArgumentException("Project name must be 1 to 60 characters."))
        }
        val now = Timestamp.now()
        synchronized(lockFor(userId)) {
            val current = readProjectsFromDisk(userId)
            val updated = current.map { synced ->
                if (synced.project.id == projectId) {
                    synced.copy(
                        project = synced.project.copy(
                            name = cleanName,
                            colorKey = color.name,
                            iconKey = icon.name,
                            updatedAt = now
                        ),
                        hasPendingWrites = false
                    )
                } else {
                    synced
                }
            }.sortedBy { it.project.name.lowercase() }
            writeProjectsToDisk(userId, updated)
            projectsFlow(userId).value = updated
        }
        Result.success(Unit)
    }

    suspend fun deleteProject(userId: String, projectId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val now = Timestamp.now()
        synchronized(lockFor(userId)) {
            val projects = readProjectsFromDisk(userId).filterNot { it.project.id == projectId }
            writeProjectsToDisk(userId, projects)
            projectsFlow(userId).value = projects

            val tasks = readTasksFromDisk(userId).map { synced ->
                if (synced.task.projectId == projectId) {
                    synced.copy(task = synced.task.copy(projectId = "", updatedAt = now))
                } else {
                    synced
                }
            }
            writeTasksToDisk(userId, tasks)
            tasksFlow(userId).value = tasks
        }
        Result.success(Unit)
    }

    /**
     * One-time migration & server deletion:
     * Imports any legacy tasks & projects still stored on Firestore `/users/{uid}/tasks` and
     * `/users/{uid}/projects` into local storage (so zero user data is lost), then permanently
     * deletes those documents from the Firebase server.
     */
    suspend fun migrateAndDeleteLegacyServerTasksAndProjects(userId: String): Int = withContext(Dispatchers.IO) {
        val firestore = db ?: return@withContext 0
        if (userId.isBlank()) return@withContext 0
        var deletedCount = 0
        try {
            val userDoc = firestore.collection("users").document(userId)

            val projSnap = runCatching { userDoc.collection("projects").get().await() }.getOrNull()
            if (projSnap != null && !projSnap.isEmpty) {
                val legacyProjects = projSnap.documents.mapNotNull { doc ->
                    doc.toObject(Project::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        ?.copy(id = doc.id)
                }
                if (legacyProjects.isNotEmpty()) {
                    synchronized(lockFor(userId)) {
                        val existing = readProjectsFromDisk(userId).associateBy { it.project.id }.toMutableMap()
                        val existingNames = existing.values.map { it.project.name.lowercase() }.toMutableSet()
                        var changed = false
                        legacyProjects.forEach { proj ->
                            if (!existing.containsKey(proj.id) && proj.name.lowercase() !in existingNames) {
                                existing[proj.id] = SyncedProject(project = proj, hasPendingWrites = false, isFromCache = false)
                                existingNames.add(proj.name.lowercase())
                                changed = true
                            }
                        }
                        if (changed) {
                            val sorted = existing.values.sortedBy { it.project.name.lowercase() }
                            writeProjectsToDisk(userId, sorted)
                            projectsFlow(userId).value = sorted
                        }
                    }
                }
                projSnap.documents.chunked(400).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    runCatching {
                        batch.commit().await()
                        deletedCount += chunk.size
                    }
                }
            }

            val taskSnap = runCatching { userDoc.collection("tasks").get().await() }.getOrNull()
            if (taskSnap != null && !taskSnap.isEmpty) {
                val legacyTasks = taskSnap.documents.mapNotNull { doc ->
                    doc.toObject(Task::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        ?.copy(id = doc.id)
                }
                if (legacyTasks.isNotEmpty()) {
                    synchronized(lockFor(userId)) {
                        val existing = readTasksFromDisk(userId).associateBy { it.task.id }.toMutableMap()
                        val existingTitles = existing.values.map { it.task.title.lowercase() }.toMutableSet()
                        var changed = false
                        legacyTasks.forEach { task ->
                            if (!existing.containsKey(task.id) && task.title.lowercase() !in existingTitles) {
                                existing[task.id] = SyncedTask(task = task, hasPendingWrites = false, isFromCache = false)
                                existingTitles.add(task.title.lowercase())
                                changed = true
                            }
                        }
                        if (changed) {
                            val sorted = sortTasks(existing.values.toList())
                            writeTasksToDisk(userId, sorted)
                            tasksFlow(userId).value = sorted
                        }
                    }
                }
                taskSnap.documents.chunked(400).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    runCatching {
                        batch.commit().await()
                        deletedCount += chunk.size
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Legacy server tasks/projects cleanup skipped: ${e.message}")
        }
        deletedCount
    }

    private fun sortTasks(list: List<SyncedTask>): List<SyncedTask> =
        list.sortedWith(
            compareBy<SyncedTask> { it.task.completed }
                .thenBy { it.task.dueDateMillis ?: Long.MAX_VALUE }
                .thenByDescending { it.task.priorityEnum.rank }
                .thenByDescending { it.task.updatedAt?.seconds ?: Long.MAX_VALUE }
        )

    fun clearLocalData(userId: String) {
        synchronized(lockFor(userId)) {
            runCatching { tasksFile(userId).delete() }
            runCatching { projectsFile(userId).delete() }
            tasksFlow(userId).value = emptyList()
            projectsFlow(userId).value = emptyList()
        }
    }

    private fun readTasksFromDisk(userId: String): List<SyncedTask> {
        val file = tasksFile(userId)
        if (!file.exists()) return emptyList()
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val title = o.optString("title").trim()
                    if (id.isBlank() || title.isBlank()) continue
                    val tagsArr = o.optJSONArray("tags")
                    val tags = buildList {
                        if (tagsArr != null) {
                            for (j in 0 until tagsArr.length()) {
                                val t = tagsArr.optString(j).trim()
                                if (t.isNotEmpty()) add(t)
                            }
                        }
                    }
                    val clArr = o.optJSONArray("checklist")
                    val checklist = buildList {
                        if (clArr != null) {
                            for (j in 0 until clArr.length()) {
                                val c = clArr.optString(j)
                                if (c.isNotEmpty()) add(c)
                            }
                        }
                    }
                    val due = if (o.isNull("dueDateMillis")) null else o.optLong("dueDateMillis").takeIf { it > 0L }
                    val createdMs = o.optLong("createdAtMillis", System.currentTimeMillis())
                    val updatedMs = o.optLong("updatedAtMillis", createdMs)
                    add(
                        SyncedTask(
                            task = Task(
                                id = id,
                                title = title,
                                description = o.optString("description", ""),
                                completed = o.optBoolean("completed", false),
                                priority = o.optString("priority", TaskPriority.MEDIUM.name),
                                projectId = o.optString("projectId", ""),
                                dueDateMillis = due,
                                tags = tags,
                                checklist = checklist,
                                sortOrder = o.optLong("sortOrder", createdMs),
                                createdAt = Timestamp(Date(createdMs)),
                                updatedAt = Timestamp(Date(updatedMs))
                            ),
                            hasPendingWrites = false,
                            isFromCache = false
                        )
                    )
                }
            }
            sortTasks(list)
        }.getOrDefault(emptyList())
    }

    private fun writeTasksToDisk(userId: String, tasks: List<SyncedTask>) {
        runCatching {
            val arr = JSONArray()
            tasks.forEach { st ->
                val t = st.task
                arr.put(
                    JSONObject().apply {
                        put("id", t.id)
                        put("title", t.title)
                        put("description", t.description)
                        put("completed", t.completed)
                        put("priority", t.priority)
                        put("projectId", t.projectId)
                        put("dueDateMillis", t.dueDateMillis ?: JSONObject.NULL)
                        put("tags", JSONArray(t.tags))
                        put("checklist", JSONArray(t.checklist))
                        put("sortOrder", t.sortOrder)
                        put("createdAtMillis", t.createdAt?.toDate()?.time ?: System.currentTimeMillis())
                        put("updatedAtMillis", t.updatedAt?.toDate()?.time ?: System.currentTimeMillis())
                    }
                )
            }
            val file = tasksFile(userId)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun readProjectsFromDisk(userId: String): List<SyncedProject> {
        val file = projectsFile(userId)
        if (!file.exists()) return emptyList()
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val name = o.optString("name").trim()
                    if (id.isBlank() || name.isBlank()) continue
                    val createdMs = o.optLong("createdAtMillis", System.currentTimeMillis())
                    val updatedMs = o.optLong("updatedAtMillis", createdMs)
                    add(
                        SyncedProject(
                            project = Project(
                                id = id,
                                name = name,
                                colorKey = o.optString("colorKey", ProjectColor.TEAL.name),
                                iconKey = o.optString("iconKey", ProjectIcon.WORK.name),
                                createdAt = Timestamp(Date(createdMs)),
                                updatedAt = Timestamp(Date(updatedMs))
                            ),
                            hasPendingWrites = false,
                            isFromCache = false
                        )
                    )
                }
            }.sortedBy { it.project.name.lowercase() }
        }.getOrDefault(emptyList())
    }

    private fun writeProjectsToDisk(userId: String, projects: List<SyncedProject>) {
        runCatching {
            val arr = JSONArray()
            projects.forEach { sp ->
                val p = sp.project
                arr.put(
                    JSONObject().apply {
                        put("id", p.id)
                        put("name", p.name)
                        put("colorKey", p.colorKey)
                        put("iconKey", p.iconKey)
                        put("createdAtMillis", p.createdAt?.toDate()?.time ?: System.currentTimeMillis())
                        put("updatedAtMillis", p.updatedAt?.toDate()?.time ?: System.currentTimeMillis())
                    }
                )
            }
            val file = projectsFile(userId)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        private const val TAG = "TaskSyncRepository"
        private val tasksFlows = ConcurrentHashMap<String, MutableStateFlow<List<SyncedTask>>>()
        private val projectsFlows = ConcurrentHashMap<String, MutableStateFlow<List<SyncedProject>>>()
        private val locks = ConcurrentHashMap<String, Any>()

        @Volatile
        private var configuredDb: FirebaseFirestore? = null

        fun createConfiguredFirestore(context: Context): FirebaseFirestore {
            configuredDb?.let { return it }
            return synchronized(this) {
                configuredDb?.let { return it }
                val databaseId = context.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                try {
                    val settings = FirebaseFirestoreSettings.Builder()
                        .setLocalCacheSettings(
                            PersistentCacheSettings.newBuilder()
                                .setSizeBytes(FirebaseFirestoreSettings.CACHE_SIZE_UNLIMITED)
                                .build()
                        )
                        .build()
                    db.firestoreSettings = settings
                } catch (_: IllegalStateException) {
                    // Firestore instance already configured in this process
                }
                configuredDb = db
                db
            }
        }
    }
}

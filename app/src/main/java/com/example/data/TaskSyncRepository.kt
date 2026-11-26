package com.example.data

import android.content.Context
import android.util.Log
import com.example.R
import com.google.android.gms.tasks.Task as GmsTask
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.PersistentCacheSettings
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

class TaskSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        createConfiguredFirestore(context.applicationContext)
    )

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        }
        return uid
    }

    fun observeTasks(userId: String): Flow<List<SyncedTask>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/tasks"
        emitAll(
            db.collection("users")
                .document(userId)
                .collection("tasks")
                .snapshots(MetadataChanges.INCLUDE)
                .map { snapshot ->
                    snapshot.documents.mapNotNull { doc ->
                        val task = doc.toObject(
                            Task::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: return@mapNotNull null
                        SyncedTask(
                            task = task,
                            hasPendingWrites = doc.metadata.hasPendingWrites(),
                            isFromCache = doc.metadata.isFromCache()
                        )
                    }.sortedWith(
                        compareBy<SyncedTask> { it.task.completed }
                            .thenByDescending { it.task.priorityEnum.rank }
                            .thenBy { it.task.dueDateMillis ?: Long.MAX_VALUE }
                            .thenByDescending { it.task.updatedAt?.seconds ?: 0L }
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeProjects(userId: String): Flow<List<SyncedProject>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/projects"
        emitAll(
            db.collection("users")
                .document(userId)
                .collection("projects")
                .snapshots(MetadataChanges.INCLUDE)
                .map { snapshot ->
                    snapshot.documents.mapNotNull { doc ->
                        val project = doc.toObject(
                            Project::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: return@mapNotNull null
                        SyncedProject(
                            project = project,
                            hasPendingWrites = doc.metadata.hasPendingWrites(),
                            isFromCache = doc.metadata.isFromCache()
                        )
                    }.sortedBy { it.project.name.lowercase() }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createTask(
        title: String,
        description: String,
        priority: TaskPriority,
        projectId: String,
        dueDateMillis: Long?,
        tags: List<String>,
        checklist: List<ChecklistEntry>,
        expectOffline: Boolean
    ): Result<Pair<String, WriteOutcome>> {
        val trimmedTitle = title.trim()
        val trimmedDesc = description.trim()
        val cleanTags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(8)
        val cleanChecklist = checklist.map { it.copy(text = it.text.trim()) }
            .filter { it.text.isNotEmpty() }
            .take(20)
            .map { it.encode() }
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks"
        return try {
            require(trimmedTitle.length in 1..120) { "Title must be 1 to 120 characters." }
            require(trimmedDesc.length <= 1000) { "Notes cannot exceed 1000 characters." }
            require(projectId.length <= 128) { "Invalid project ID." }
            if (dueDateMillis != null) require(dueDateMillis > 0L) { "Due date must be positive." }

            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("tasks").document()
            docPath = docRef.path

            val rawPayload = mapOf<String, Any?>(
                "title" to trimmedTitle,
                "description" to trimmedDesc,
                "completed" to false,
                "priority" to priority.name,
                "projectId" to projectId,
                "dueDateMillis" to dueDateMillis,
                "tags" to cleanTags,
                "checklist" to cleanChecklist,
                "sortOrder" to System.currentTimeMillis().coerceAtLeast(0L),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            @Suppress("UNCHECKED_CAST")
            val payload = rawPayload.filterValues { it != null } as Map<String, Any>

            awaitOfflineSafeWrite(
                gmsTask = docRef.set(payload),
                operationType = OperationType.CREATE,
                path = docPath,
                expectOffline = expectOffline
            ).map { outcome -> docRef.id to outcome }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateTask(
        taskId: String,
        title: String,
        description: String,
        completed: Boolean,
        priority: TaskPriority,
        projectId: String,
        dueDateMillis: Long?,
        tags: List<String>,
        checklist: List<ChecklistEntry>,
        expectOffline: Boolean
    ): Result<WriteOutcome> {
        val trimmedTitle = title.trim()
        val trimmedDesc = description.trim()
        val cleanTags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(8)
        val cleanChecklist = checklist.map { it.copy(text = it.text.trim()) }
            .filter { it.text.isNotEmpty() }
            .take(20)
            .map { it.encode() }
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/$taskId"
        return try {
            require(taskId.isNotBlank()) { "Task ID must not be blank." }
            require(trimmedTitle.length in 1..120) { "Title must be 1 to 120 characters." }
            require(trimmedDesc.length <= 1000) { "Notes cannot exceed 1000 characters." }
            require(projectId.length <= 128) { "Invalid project ID." }
            if (dueDateMillis != null) require(dueDateMillis > 0L) { "Due date must be positive." }

            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("tasks").document(taskId)
            docPath = docRef.path

            val updates = mutableMapOf<String, Any>(
                "title" to trimmedTitle,
                "description" to trimmedDesc,
                "completed" to completed,
                "priority" to priority.name,
                "projectId" to projectId,
                "tags" to cleanTags,
                "checklist" to cleanChecklist,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (dueDateMillis != null) {
                updates["dueDateMillis"] = dueDateMillis
            } else {
                updates["dueDateMillis"] = FieldValue.delete()
            }

            awaitOfflineSafeWrite(
                gmsTask = docRef.update(updates),
                operationType = OperationType.UPDATE,
                path = docPath,
                expectOffline = expectOffline
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleTaskCompletion(
        taskId: String,
        completed: Boolean,
        expectOffline: Boolean
    ): Result<WriteOutcome> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/$taskId"
        return try {
            require(taskId.isNotBlank()) { "Task ID must not be blank." }
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("tasks").document(taskId)
            docPath = docRef.path

            val updates = mapOf<String, Any>(
                "completed" to completed,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            awaitOfflineSafeWrite(
                gmsTask = docRef.update(updates),
                operationType = OperationType.UPDATE,
                path = docPath,
                expectOffline = expectOffline
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateTaskChecklist(
        taskId: String,
        checklist: List<ChecklistEntry>,
        expectOffline: Boolean
    ): Result<WriteOutcome> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/$taskId"
        return try {
            require(taskId.isNotBlank()) { "Task ID must not be blank." }
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("tasks").document(taskId)
            docPath = docRef.path

            val encoded = checklist.take(20).map { it.encode() }
            val updates = mapOf<String, Any>(
                "checklist" to encoded,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            awaitOfflineSafeWrite(
                gmsTask = docRef.update(updates),
                operationType = OperationType.UPDATE,
                path = docPath,
                expectOffline = expectOffline
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteTask(taskId: String, expectOffline: Boolean): Result<WriteOutcome> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/$taskId"
        return try {
            require(taskId.isNotBlank()) { "Task ID must not be blank." }
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("tasks").document(taskId)
            docPath = docRef.path

            awaitOfflineSafeWrite(
                gmsTask = docRef.delete(),
                operationType = OperationType.DELETE,
                path = docPath,
                expectOffline = expectOffline
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createProject(
        name: String,
        color: ProjectColor,
        icon: ProjectIcon,
        expectOffline: Boolean
    ): Result<WriteOutcome> {
        val trimmed = name.trim()
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects"
        return try {
            require(trimmed.length in 1..50) { "Project name must be 1 to 50 characters." }
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("projects").document()
            docPath = docRef.path

            val payload = mapOf<String, Any>(
                "name" to trimmed,
                "colorKey" to color.name,
                "iconKey" to icon.name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            awaitOfflineSafeWrite(
                gmsTask = docRef.set(payload),
                operationType = OperationType.CREATE,
                path = docPath,
                expectOffline = expectOffline
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateProject(
        projectId: String,
        name: String,
        color: ProjectColor,
        icon: ProjectIcon,
        expectOffline: Boolean
    ): Result<WriteOutcome> {
        val trimmed = name.trim()
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects/$projectId"
        return try {
            require(projectId.isNotBlank()) { "Project ID must not be blank." }
            require(trimmed.length in 1..50) { "Project name must be 1 to 50 characters." }
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("projects").document(projectId)
            docPath = docRef.path

            val updates = mapOf<String, Any>(
                "name" to trimmed,
                "colorKey" to color.name,
                "iconKey" to icon.name,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            awaitOfflineSafeWrite(
                gmsTask = docRef.update(updates),
                operationType = OperationType.UPDATE,
                path = docPath,
                expectOffline = expectOffline
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteProjectAndMoveTasksToInbox(
        projectId: String,
        affectedTaskIds: List<String>,
        expectOffline: Boolean
    ): Result<WriteOutcome> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects/$projectId"
        return try {
            require(projectId.isNotBlank()) { "Project ID must not be blank." }
            val uid = requireUserId()
            val userDoc = db.collection("users").document(uid)
            docPath = "users/$uid/projects/$projectId"

            val batch = db.batch()
            batch.delete(userDoc.collection("projects").document(projectId))
            affectedTaskIds.forEach { taskId ->
                if (taskId.isNotBlank()) {
                    batch.update(
                        userDoc.collection("tasks").document(taskId),
                        mapOf(
                            "projectId" to "",
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }
            awaitOfflineSafeWrite(
                gmsTask = batch.commit(),
                operationType = OperationType.DELETE,
                path = docPath,
                expectOffline = expectOffline
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun setOfflineMode(offline: Boolean): Result<Unit> = try {
        if (offline) {
            db.disableNetwork().await()
        } else {
            db.enableNetwork().await()
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.WRITE, "network_mode")
        Result.failure(e)
    }

    suspend fun waitForPendingWritesSync(timeoutMillis: Long = 10_000L): Result<Boolean> = try {
        db.enableNetwork().await()
        val completed = withTimeoutOrNull(timeoutMillis) {
            db.waitForPendingWrites().await()
            true
        } ?: false
        Result.success(completed)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.WRITE, "wait_for_pending_writes")
        Result.failure(e)
    }

    /**
     * Firestore writes commit synchronously to the local persistent cache before network acknowledgment.
     * When offline, awaiting the network Task would suspend indefinitely until connectivity returns;
     * therefore we attach an asynchronous failure logger and return [WriteOutcome.QUEUED_OFFLINE]
     * immediately when offline (or after a brief online confirmation window).
     */
    private suspend fun awaitOfflineSafeWrite(
        gmsTask: GmsTask<Void>,
        operationType: OperationType,
        path: String,
        expectOffline: Boolean
    ): Result<WriteOutcome> {
        gmsTask.addOnFailureListener { delayedError ->
            handleFirestoreError(delayedError, operationType, path)
        }
        if (expectOffline) {
            return Result.success(WriteOutcome.QUEUED_OFFLINE)
        }
        val synced = withTimeoutOrNull(ONLINE_ACK_TIMEOUT_MS) {
            gmsTask.await()
            true
        }
        return if (synced == true) {
            Result.success(WriteOutcome.SYNCED)
        } else {
            Result.success(WriteOutcome.QUEUED_OFFLINE)
        }
    }

    companion object {
        private const val TAG = "TaskSyncRepository"
        private const val ONLINE_ACK_TIMEOUT_MS = 2200L

        fun createConfiguredFirestore(context: Context): FirebaseFirestore {
            val databaseId = context.applicationContext.getString(R.string.firestore_database_id)
            val instance = FirebaseFirestore.getInstance(databaseId)
            try {
                val settings = FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(
                        PersistentCacheSettings.newBuilder()
                            .setSizeBytes(FirebaseFirestoreSettings.CACHE_SIZE_UNLIMITED)
                            .build()
                    )
                    .build()
                instance.firestoreSettings = settings
            } catch (e: IllegalStateException) {
                // Firestore instance already started with settings configured; safe to continue.
                Log.d(TAG, "Firestore settings already initialized: ${e.message}")
            }
            return instance
        }
    }
}

package com.example.data

import androidx.annotation.Keep
import androidx.compose.ui.graphics.Color
import com.example.ui.theme.AccentAmber
import com.example.ui.theme.AccentCoral
import com.example.ui.theme.AccentEmerald
import com.example.ui.theme.AccentIndigo
import com.example.ui.theme.AccentSlate
import com.example.ui.theme.AccentTeal
import com.example.ui.theme.PriorityHighColor
import com.example.ui.theme.PriorityLowColor
import com.example.ui.theme.PriorityMediumColor
import com.example.ui.theme.PriorityUrgentColor
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class Task(
    @DocumentId val id: String = "",
    val title: String = "",
    val description: String = "",
    val completed: Boolean = false,
    val priority: String = TaskPriority.MEDIUM.name,
    val projectId: String = "",
    val dueDateMillis: Long? = null,
    val tags: List<String> = emptyList(),
    val checklist: List<String> = emptyList(),
    val sortOrder: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val priorityEnum: TaskPriority
        get() = TaskPriority.fromRaw(priority)

    val checklistEntries: List<ChecklistEntry>
        get() = checklist.map { ChecklistEntry.decode(it) }
}

@Keep
@IgnoreExtraProperties
data class Project(
    @DocumentId val id: String = "",
    val name: String = "",
    val colorKey: String = ProjectColor.TEAL.name,
    val iconKey: String = ProjectIcon.FOLDER.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val colorEnum: ProjectColor
        get() = ProjectColor.fromRaw(colorKey)

    val iconEnum: ProjectIcon
        get() = ProjectIcon.fromRaw(iconKey)
}

data class SyncedTask(
    val task: Task,
    val hasPendingWrites: Boolean,
    val isFromCache: Boolean
)

data class SyncedProject(
    val project: Project,
    val hasPendingWrites: Boolean,
    val isFromCache: Boolean
)

enum class TaskPriority(val label: String, val accentColor: Color, val rank: Int) {
    LOW("Low", PriorityLowColor, 0),
    MEDIUM("Medium", PriorityMediumColor, 1),
    HIGH("High", PriorityHighColor, 2),
    URGENT("Urgent", PriorityUrgentColor, 3);

    companion object {
        fun fromRaw(raw: String?): TaskPriority =
            entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

enum class ProjectColor(val label: String, val color: Color) {
    TEAL("Teal", AccentTeal),
    CORAL("Coral", AccentCoral),
    AMBER("Amber", AccentAmber),
    INDIGO("Indigo", AccentIndigo),
    EMERALD("Emerald", AccentEmerald),
    SLATE("Slate", AccentSlate);

    companion object {
        fun fromRaw(raw: String?): ProjectColor =
            entries.firstOrNull { it.name == raw } ?: TEAL
    }
}

enum class ProjectIcon(val label: String) {
    INBOX("Inbox"),
    WORK("Work"),
    HOME("Home"),
    BOLT("Sprint"),
    STAR("Star"),
    FOLDER("Folder");

    companion object {
        fun fromRaw(raw: String?): ProjectIcon =
            entries.firstOrNull { it.name == raw } ?: FOLDER
    }
}

data class ChecklistEntry(
    val done: Boolean,
    val text: String
) {
    fun encode(): String = "${if (done) "1" else "0"}|$text"

    companion object {
        fun decode(raw: String): ChecklistEntry {
            val sep = raw.indexOf('|')
            if (sep <= 0) return ChecklistEntry(done = false, text = raw)
            val prefix = raw.substring(0, sep)
            val label = raw.substring(sep + 1)
            return ChecklistEntry(done = prefix == "1", text = label)
        }
    }
}

enum class WriteOutcome {
    SYNCED,
    QUEUED_OFFLINE
}

enum class SyncLogKind {
    QUEUED,
    SYNCED,
    NETWORK,
    ERROR
}

data class SyncLogEntry(
    val id: Long,
    val timestampMillis: Long,
    val message: String,
    val kind: SyncLogKind
)

enum class TaskFilter {
    ALL,
    ACTIVE,
    TODAY,
    HIGH_PRIORITY,
    PENDING_SYNC,
    COMPLETED
}

package com.example.friends

import androidx.annotation.Keep
import com.example.data.TaskPriority
import com.example.ui.theme.AppThemeAccent
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val handle: String = "",
    val displayName: String = "",
    val chatPublicKey: String? = null,
    val avatarBase64: String? = null,
    val showOnlineStatus: Boolean = true,
    val themeAccent: String? = null,
    val deletionScheduledAtMillis: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val themeAccentEnum: AppThemeAccent
        get() = AppThemeAccent.fromKey(themeAccent)
}

@Keep
@IgnoreExtraProperties
data class UserDirectoryEntry(
    @DocumentId val id: String = "",
    val uid: String = "",
    val handle: String = "",
    val displayName: String = "",
    val chatPublicKey: String? = null,
    val avatarBase64: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class UserPresence(
    @DocumentId val id: String = "",
    val uid: String = "",
    val online: Boolean = false,
    val showOnlineStatus: Boolean = true,
    val lastSeenMillis: Long = 0L,
    val avatarBase64: String? = null,
    val displayName: String? = null,
    val viewerUids: List<String> = emptyList(),
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun isCurrentlyOnline(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!showOnlineStatus || !online) return false
        return (nowMillis - lastSeenMillis) <= ONLINE_STALE_WINDOW_MS
    }

    companion object {
        const val ONLINE_STALE_WINDOW_MS = 90_000L
    }
}

@Keep
@IgnoreExtraProperties
data class ChatThreadSummary(
    @DocumentId val id: String = "",
    val chatId: String = "",
    val participants: List<String> = emptyList(),
    val lastMessageSenderUid: String = "",
    val lastMessageSenderName: String = "",
    val lastMessageAtMillis: Long = 0L,
    val lastMessageType: String = "TEXT",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatReadMarker(
    @DocumentId val id: String = "",
    val chatId: String = "",
    val lastReadAtMillis: Long = 0L,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FriendRequest(
    @DocumentId val id: String = "",
    val fromUid: String = "",
    val fromHandle: String = "",
    val fromName: String = "",
    val toUid: String = "",
    val toHandle: String = "",
    val toName: String = "",
    val status: String = "PENDING",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FriendRecord(
    @DocumentId val id: String = "",
    val friendUid: String = "",
    val friendHandle: String = "",
    val friendName: String = "",
    val customNickname: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun hasCustomNickname(): Boolean = !customNickname.isNullOrBlank()

    fun theirProfileName(presence: UserPresence?): String =
        presence?.displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: friendName.trim().ifEmpty { friendHandle.ifBlank { "Chat" } }

    fun resolvedDisplayName(presence: UserPresence?): String =
        customNickname?.trim()?.takeIf { it.isNotEmpty() }
            ?: theirProfileName(presence)
}

@Keep
@IgnoreExtraProperties
data class BlockedUserRecord(
    @DocumentId val id: String = "",
    val blockedUid: String = "",
    val blockedHandle: String = "",
    val blockedName: String = "",
    val avatarBase64: String? = null,
    val blockedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null
)

enum class AssignedTaskKind {
    NORMAL,
    ALARM;

    companion object {
        fun fromRaw(raw: String?): AssignedTaskKind =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NORMAL
    }
}

@Keep
@IgnoreExtraProperties
data class SharedTaskItem(
    @DocumentId val id: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val senderHandle: String = "",
    val recipientUid: String = "",
    val recipientName: String? = null,
    val recipientHandle: String? = null,
    val title: String = "",
    val notes: String = "",
    val priority: String = TaskPriority.MEDIUM.name,
    val taskKind: String = AssignedTaskKind.NORMAL.name,
    val alarmTimeMillis: Long? = null,
    val deletedForEveryone: Boolean = false,
    val deletedByUid: String? = null,
    val deletedByName: String? = null,
    val deletedForUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val priorityEnum: TaskPriority
        get() = TaskPriority.fromRaw(priority)

    val taskKindEnum: AssignedTaskKind
        get() = AssignedTaskKind.fromRaw(taskKind)
}

enum class ChatMessageType {
    TEXT,
    IMAGE,
    VIDEO,
    AUDIO,
    DOCUMENT;

    companion object {
        fun fromRaw(raw: String?): ChatMessageType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: TEXT
    }
}

@Keep
@IgnoreExtraProperties
data class EncryptedChatMessage(
    @DocumentId val id: String = "",
    val chatId: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val recipientUid: String = "",
    val participants: List<String> = emptyList(),
    val ciphertext: String = "",
    val encryptionMode: String = ChatCryptoManager.MODE_ECDH,
    val messageType: String = ChatMessageType.TEXT.name,
    val attachmentName: String? = null,
    val attachmentMimeType: String? = null,
    val attachmentSizeBytes: Long = 0L,
    val attachmentDurationSec: Int = 0,
    val attachmentChunkCount: Int = 0,
    val inlineMediaCiphertext: String? = null,
    val deletedForEveryone: Boolean = false,
    val deletedByUid: String? = null,
    val deletedByName: String? = null,
    val deletedForUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class EncryptedMediaChunk(
    @DocumentId val id: String = "",
    val chunkIndex: Int = 0,
    val senderUid: String = "",
    val participants: List<String> = emptyList(),
    val ciphertext: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

data class DecryptedChatMessage(
    val id: String,
    val chatId: String,
    val senderUid: String,
    val senderName: String,
    val plaintext: String,
    val encryptionMode: String,
    val messageType: ChatMessageType = ChatMessageType.TEXT,
    val attachmentName: String? = null,
    val attachmentMimeType: String? = null,
    val attachmentSizeBytes: Long = 0L,
    val attachmentDurationSec: Int = 0,
    val attachmentChunkCount: Int = 0,
    val inlineMediaCiphertext: String? = null,
    val deletedForEveryone: Boolean = false,
    val deletedByUid: String? = null,
    val deletedByName: String? = null,
    val timestampMillis: Long,
    val isMine: Boolean
) {
    val hasAttachment: Boolean
        get() = !deletedForEveryone && messageType != ChatMessageType.TEXT &&
            (!inlineMediaCiphertext.isNullOrBlank() || attachmentChunkCount > 0)
}

enum class StatusBgColor(val label: String) {
    TEAL("Teal"),
    NAVY("Midnight"),
    EMERALD("Emerald"),
    CORAL("Coral"),
    INDIGO("Indigo"),
    AMBER("Amber");

    companion object {
        fun fromKey(key: String?): StatusBgColor =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: TEAL
    }
}

enum class StatusMediaType {
    TEXT,
    IMAGE,
    VIDEO,
    AUDIO;

    companion object {
        fun fromRaw(raw: String?): StatusMediaType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: TEXT
    }
}

@Keep
@IgnoreExtraProperties
data class FriendStatus(
    @DocumentId val id: String = "",
    val authorUid: String = "",
    val authorName: String = "",
    val authorHandle: String = "",
    val viewerUids: List<String> = emptyList(),
    val text: String = "",
    val bgColorKey: String = StatusBgColor.TEAL.name,
    val moodEmoji: String = "",
    val mediaType: String = StatusMediaType.TEXT.name,
    val mediaMimeType: String? = null,
    val mediaBase64: String? = null,
    val thumbnailBase64: String? = null,
    val mediaDurationSec: Int = 0,
    val mediaChunkCount: Int = 0,
    val expiresAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    val bgColorEnum: StatusBgColor
        get() = StatusBgColor.fromKey(bgColorKey)

    val mediaTypeEnum: StatusMediaType
        get() = StatusMediaType.fromRaw(mediaType)

    val createdAtMillis: Long
        get() = (createdAt?.seconds ?: (System.currentTimeMillis() / 1000L)) * 1000L
}

@Keep
@IgnoreExtraProperties
data class StatusMediaChunk(
    @DocumentId val id: String = "",
    val chunkIndex: Int = 0,
    val authorUid: String = "",
    val viewerUids: List<String> = emptyList(),
    val dataBase64: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StatusInteraction(
    @DocumentId val id: String = "",
    val statusId: String = "",
    val authorUid: String = "",
    val viewerUid: String = "",
    val viewerName: String = "",
    val viewerHandle: String = "",
    val liked: Boolean = false,
    val viewedAtMillis: Long = 0L,
    val likedAtMillis: Long = 0L,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

enum class CallType {
    AUDIO,
    VIDEO;

    companion object {
        fun fromRaw(raw: String?): CallType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: AUDIO
    }
}

enum class CallStatus {
    RINGING,
    ACTIVE,
    ENDED,
    DECLINED;

    companion object {
        fun fromRaw(raw: String?): CallStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ENDED
    }
}

@Keep
@IgnoreExtraProperties
data class CallSession(
    @DocumentId val id: String = "",
    val callerUid: String = "",
    val callerName: String = "",
    val callerHandle: String = "",
    val calleeUid: String = "",
    val calleeName: String = "",
    val calleeHandle: String = "",
    val participants: List<String> = emptyList(),
    val callType: String = CallType.AUDIO.name,
    val status: String = CallStatus.RINGING.name,
    val answered: Boolean = false,
    val answeredAtMillis: Long = 0L,
    val endedAtMillis: Long = 0L,
    val talkDurationSec: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val callTypeEnum: CallType
        get() = CallType.fromRaw(callType)

    val statusEnum: CallStatus
        get() = CallStatus.fromRaw(status)

    val createdAtMillis: Long
        get() = (createdAt?.seconds ?: (System.currentTimeMillis() / 1000L)) * 1000L

    val wasAnswered: Boolean
        get() = answered || answeredAtMillis > 0L || talkDurationSec > 0

    val resolvedTalkDurationSec: Int
        get() = when {
            talkDurationSec > 0 -> talkDurationSec
            answeredAtMillis > 0L && endedAtMillis > answeredAtMillis ->
                ((endedAtMillis - answeredAtMillis) / 1000L).toInt().coerceAtLeast(1)
            answeredAtMillis > 0L && statusEnum == CallStatus.ACTIVE ->
                ((System.currentTimeMillis() - answeredAtMillis) / 1000L).toInt().coerceAtLeast(0)
            else -> 0
        }

    val isLive: Boolean
        get() = statusEnum == CallStatus.RINGING || statusEnum == CallStatus.ACTIVE
}

@Keep
@IgnoreExtraProperties
data class CallSignal(
    @DocumentId val id: String = "",
    val callId: String = "",
    val senderUid: String = "",
    val recipientUid: String = "",
    val participants: List<String> = emptyList(),
    val signalType: String = "",
    val sdp: String? = null,
    val iceCandidate: String? = null,
    val iceSdpMid: String? = null,
    val iceSdpMLineIndex: Int? = null,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CallVideoFrame(
    @DocumentId val id: String = "",
    val callId: String = "",
    val senderUid: String = "",
    val participants: List<String> = emptyList(),
    val frameBase64: String = "",
    val resolution: String = CallVideoResolution.LOW.name,
    val cameraEnabled: Boolean = true,
    val seq: Long = 0L,
    @ServerTimestamp val updatedAt: Timestamp? = null
)


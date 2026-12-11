package com.example.friends

import androidx.annotation.Keep
import com.example.data.TaskPriority
import com.example.ui.theme.AppThemeAccent
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val uid: String = "",
    val publicId: String = "",
    val username: String = "",
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String = "",
    val publicIdVersion: Int = 2,
    val chatPublicKey: String? = null,
    val avatarBase64: String? = null,
    val showOnlineStatus: Boolean = true,
    val themeAccent: String? = null,
    val deletionScheduledAtMillis: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    @get:Exclude
    val userId: String
        get() = uid.ifBlank { id }

    @get:Exclude
    val handle: String
        get() = publicId

    @get:Exclude
    val themeAccentEnum: AppThemeAccent
        get() = AppThemeAccent.fromKey(themeAccent)
}

@Keep
@IgnoreExtraProperties
data class UserDirectoryEntry(
    @DocumentId val id: String = "",
    val uid: String = "",
    val publicId: String = "",
    val username: String = "",
    val displayName: String = "",
    val photoUrl: String = "",
    val chatPublicKey: String? = null,
    val avatarBase64: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    @get:Exclude
    val handle: String
        get() = publicId
}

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
    val handle: String? = null,
    val chatPublicKey: String? = null,
    val profileVisibility: String = "EVERYONE",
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
    val uid0DeliveredAtMillis: Long = 0L,
    val uid1DeliveredAtMillis: Long = 0L,
    val uid0ReadAtMillis: Long = 0L,
    val uid1ReadAtMillis: Long = 0L,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun peerDeliveredAtMillis(myUid: String): Long {
        if (participants.size != 2) return 0L
        val sorted = participants.sorted()
        return if (sorted[0] == myUid) uid1DeliveredAtMillis else uid0DeliveredAtMillis
    }

    fun peerReadAtMillis(myUid: String): Long {
        if (participants.size != 2) return 0L
        val sorted = participants.sorted()
        return if (sorted[0] == myUid) uid1ReadAtMillis else uid0ReadAtMillis
    }
}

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

enum class MessageDeliveryStatus {
    SENDING,
    SENT,
    DELIVERED,
    READ;

    companion object {
        fun fromRaw(raw: String?): MessageDeliveryStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SENT
    }
}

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
    val isMine: Boolean,
    val deliveryStatus: MessageDeliveryStatus = MessageDeliveryStatus.SENT,
    val localFilePath: String? = null,
    val savedToDeviceUri: String? = null,
    val reactions: Map<String, String> = emptyMap(),
    val isForwarded: Boolean = false,
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToPreview: String? = null
) {
    val hasAttachment: Boolean
        get() = !deletedForEveryone && messageType != ChatMessageType.TEXT &&
            (!localFilePath.isNullOrBlank() || !inlineMediaCiphertext.isNullOrBlank() || attachmentChunkCount > 0)

    fun replySummaryText(): String = when {
        deletedForEveryone -> "Deleted message"
        messageType == ChatMessageType.IMAGE -> plaintext.takeIf { it.isNotBlank() && it != "Photo" }?.let { "Photo: $it" } ?: "Photo"
        messageType == ChatMessageType.VIDEO -> plaintext.takeIf { it.isNotBlank() && it != "Video" }?.let { "Video: $it" } ?: "Video"
        messageType == ChatMessageType.AUDIO -> "Voice / Audio"
        messageType == ChatMessageType.DOCUMENT -> attachmentName?.takeIf { it.isNotBlank() } ?: "Document"
        else -> plaintext.replace('\n', ' ').trim().take(120)
    }
}

/**
 * Backward-compatible E2E encrypted payload envelope for replies, forwarded messages,
 * and live emoji reactions (so even reactions remain 100% end-to-end encrypted).
 */
object ChatMessageEnvelope {
    private const val MSG_PREFIX = "__MC_ENV_V1__:"
    private const val REACT_PREFIX = "__MC_REACT_V1__:"

    sealed class Decoded {
        data class Message(
            val text: String,
            val isForwarded: Boolean = false,
            val replyToId: String? = null,
            val replyToSender: String? = null,
            val replyToPreview: String? = null
        ) : Decoded()

        data class Reaction(
            val targetMessageId: String,
            val emoji: String
        ) : Decoded()
    }

    fun encodeMessage(
        text: String,
        isForwarded: Boolean = false,
        replyToId: String? = null,
        replyToSender: String? = null,
        replyToPreview: String? = null
    ): String {
        if (!isForwarded && replyToId.isNullOrBlank() && replyToPreview.isNullOrBlank()) {
            return text
        }
        val json = org.json.JSONObject().apply {
            put("t", text)
            if (isForwarded) put("f", true)
            if (!replyToId.isNullOrBlank()) put("rid", replyToId)
            if (!replyToSender.isNullOrBlank()) put("rs", replyToSender.take(60))
            if (!replyToPreview.isNullOrBlank()) put("rp", replyToPreview.take(140))
        }
        return MSG_PREFIX + json.toString()
    }

    fun encodeReaction(targetMessageId: String, emoji: String): String {
        val json = org.json.JSONObject().apply {
            put("tid", targetMessageId)
            put("e", emoji.take(16))
        }
        return REACT_PREFIX + json.toString()
    }

    fun decode(raw: String): Decoded {
        if (raw.startsWith(REACT_PREFIX)) {
            val payload = raw.removePrefix(REACT_PREFIX)
            val parsed = runCatching {
                val obj = org.json.JSONObject(payload)
                val tid = obj.optString("tid")
                val emoji = obj.optString("e")
                if (tid.isNotBlank()) Decoded.Reaction(tid, emoji) else null
            }.getOrNull()
            if (parsed != null) return parsed
        }
        if (raw.startsWith(MSG_PREFIX)) {
            val payload = raw.removePrefix(MSG_PREFIX)
            val parsed = runCatching {
                val obj = org.json.JSONObject(payload)
                Decoded.Message(
                    text = obj.optString("t"),
                    isForwarded = obj.optBoolean("f", false),
                    replyToId = obj.optString("rid").takeIf { it.isNotBlank() },
                    replyToSender = obj.optString("rs").takeIf { it.isNotBlank() },
                    replyToPreview = obj.optString("rp").takeIf { it.isNotBlank() }
                )
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return Decoded.Message(text = raw)
    }

    fun previewForMessage(msg: DecryptedChatMessage): String {
        return when {
            msg.deletedForEveryone -> "Deleted message"
            msg.messageType == ChatMessageType.IMAGE ->
                msg.plaintext.takeIf { it.isNotBlank() && it != "Photo" }?.let { "Photo: $it" } ?: "Photo"
            msg.messageType == ChatMessageType.VIDEO ->
                msg.plaintext.takeIf { it.isNotBlank() && it != "Video" }?.let { "Video: $it" } ?: "Video"
            msg.messageType == ChatMessageType.AUDIO -> "Voice / Audio"
            msg.messageType == ChatMessageType.DOCUMENT -> msg.attachmentName?.ifBlank { "Document" } ?: "Document"
            else -> msg.plaintext.replace(Regex("\\s+"), " ").trim().take(120)
        }
    }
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
    val mediaSizeBytes: Long = 0L,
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

@Keep
@IgnoreExtraProperties
data class CallMediaSettingsRecord(
    val videoResolution: String = CallVideoResolution.MEDIUM.name,
    val noiseCancellationDefault: Boolean = true,
    val startAudioOnSpeaker: Boolean = true,
    val allowIncomingCalls: Boolean = true,
    val vibrateOnIncomingCall: Boolean = true,
    val silenceUnknownCallers: Boolean = false,
    val mediaShareQuality: String = MediaShareQuality.STANDARD.name,
    val autoCompressVideos: Boolean = true,
    val preserveOriginalFilenames: Boolean = true,
    val callLowDataMode: Boolean = false,
    val autoDownloadWifi: String = "ALL",
    val autoDownloadMobile: String = "PHOTOS_ONLY",
    val wifiAutoDownloadTypes: List<String>? = null,
    val mobileAutoDownloadTypes: List<String>? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AccountPreferencesRecord(
    val profileVisibility: String = "EVERYONE",
    val selectedProfileViewerUids: List<String> = emptyList(),
    val readReceiptsEnabled: Boolean = true,
    val vaultAutoLockTimeout: String = "ONE_MIN",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FriendGroup(
    @DocumentId val id: String = "",
    val name: String = "",
    val description: String = "",
    val createdByUid: String = "",
    val adminUids: List<String> = emptyList(),
    val memberUids: List<String> = emptyList(),
    val memberNames: Map<String, String> = emptyMap(),
    val avatarColorIndex: Int = 0,
    val lastMessagePreview: String = "",
    val lastMessageSenderUid: String = "",
    val lastMessageSenderName: String = "",
    val lastMessageAtMillis: Long = 0L,
    val lastMessageType: String = ChatMessageType.TEXT.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun isAdmin(uid: String): Boolean = uid in adminUids || uid == createdByUid

    fun memberDisplayName(uid: String): String =
        memberNames[uid]?.trim()?.takeIf { it.isNotEmpty() } ?: "Member"
}

@Keep
@IgnoreExtraProperties
data class GroupChatMessage(
    @DocumentId val id: String = "",
    val groupId: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val text: String = "",
    val messageType: String = ChatMessageType.TEXT.name,
    val attachmentName: String? = null,
    val attachmentMimeType: String? = null,
    val attachmentSizeBytes: Long = 0L,
    val attachmentDurationSec: Int = 0,
    val attachmentChunkCount: Int = 0,
    val inlineMediaBase64: String? = null,
    val deletedForEveryone: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    @get:Exclude
    val messageTypeEnum: ChatMessageType
        get() = ChatMessageType.fromRaw(messageType)

    @get:Exclude
    val timestampMillis: Long
        get() = (createdAt?.seconds ?: (System.currentTimeMillis() / 1000L)) * 1000L
}

@Keep
@IgnoreExtraProperties
data class GroupMediaChunk(
    @DocumentId val id: String = "",
    val chunkIndex: Int = 0,
    val senderUid: String = "",
    val dataBase64: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)




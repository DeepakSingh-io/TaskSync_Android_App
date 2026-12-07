package com.example.friends

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class ChatReactionPreview(
    val targetMessageId: String,
    val reactorUid: String,
    val emoji: String,
    val targetPreview: String,
    val timestampMillis: Long
)

/**
 * Persistent on-device chat message backup store.
 *
 * Because the server acts strictly as an ephemeral relay (text messages are deleted from Firestore
 * immediately upon receipt, and media messages are deleted once downloaded or after 5 hours),
 * every sent and received message (plus its local downloaded file path & delivery/read status)
 * is stored permanently on the user's device here.
 */
object LocalChatHistoryStore {
    private const val TAG = "LocalChatHistoryStore"
    private const val ROOT_DIR_NAME = "local_chat_history"
    private const val REACTION_PREFS = "mediachat_reaction_previews"

    private val lock = Any()
    private val flows = ConcurrentHashMap<String, MutableStateFlow<List<DecryptedChatMessage>>>()

    private fun key(userId: String, chatId: String): String = "${userId}__${chatId}"

    private fun chatFile(context: Context, userId: String, chatId: String): File {
        val safeUser = userId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        val safeChat = chatId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        val dir = File(File(context.filesDir, ROOT_DIR_NAME), safeUser).apply { mkdirs() }
        return File(dir, "$safeChat.json")
    }

    fun observeChat(context: Context, userId: String, chatId: String): StateFlow<List<DecryptedChatMessage>> {
        val k = key(userId, chatId)
        val flow = flows.getOrPut(k) {
            MutableStateFlow(loadChat(context, userId, chatId))
        }
        return flow.asStateFlow()
    }

    fun loadChat(context: Context, userId: String, chatId: String): List<DecryptedChatMessage> {
        synchronized(lock) {
            val file = chatFile(context, userId, chatId)
            if (!file.exists()) return emptyList()
            return runCatching {
                val arr = JSONArray(file.readText())
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id")
                        if (id.isBlank()) continue
                        val reactionsMap = buildMap<String, String> {
                            val rObj = obj.optJSONObject("reactions")
                            if (rObj != null) {
                                val keys = rObj.keys()
                                while (keys.hasNext()) {
                                    val k = keys.next()
                                    val v = rObj.optString(k)
                                    if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                                }
                            }
                        }
                        add(
                            DecryptedChatMessage(
                                id = id,
                                chatId = obj.optString("chatId", chatId),
                                senderUid = obj.optString("senderUid"),
                                senderName = obj.optString("senderName"),
                                plaintext = obj.optString("plaintext"),
                                encryptionMode = obj.optString("encryptionMode", ChatCryptoManager.MODE_ECDH),
                                messageType = ChatMessageType.fromRaw(obj.optString("messageType")),
                                attachmentName = obj.optString("attachmentName").takeIf { it.isNotBlank() },
                                attachmentMimeType = obj.optString("attachmentMimeType").takeIf { it.isNotBlank() },
                                attachmentSizeBytes = obj.optLong("attachmentSizeBytes", 0L),
                                attachmentDurationSec = obj.optInt("attachmentDurationSec", 0),
                                attachmentChunkCount = obj.optInt("attachmentChunkCount", 0),
                                inlineMediaCiphertext = null,
                                deletedForEveryone = obj.optBoolean("deletedForEveryone", false),
                                deletedByUid = obj.optString("deletedByUid").takeIf { it.isNotBlank() },
                                deletedByName = obj.optString("deletedByName").takeIf { it.isNotBlank() },
                                timestampMillis = obj.optLong("timestampMillis", 0L),
                                isMine = obj.optBoolean("isMine", false),
                                deliveryStatus = MessageDeliveryStatus.fromRaw(obj.optString("deliveryStatus")),
                                localFilePath = obj.optString("localFilePath").takeIf { it.isNotBlank() },
                                savedToDeviceUri = obj.optString("savedToDeviceUri").takeIf { it.isNotBlank() },
                                reactions = reactionsMap,
                                isForwarded = obj.optBoolean("isForwarded", false),
                                replyToId = obj.optString("replyToId").takeIf { it.isNotBlank() },
                                replyToSender = obj.optString("replyToSender").takeIf { it.isNotBlank() },
                                replyToPreview = obj.optString("replyToPreview").takeIf { it.isNotBlank() }
                            )
                        )
                    }
                }.sortedBy { it.timestampMillis }
            }.getOrElse { err ->
                Log.w(TAG, "Failed reading local chat history for $chatId: ${err.message}")
                emptyList()
            }
        }
    }

    fun upsertMessage(context: Context, userId: String, message: DecryptedChatMessage) {
        if (message.id.isBlank() || message.chatId.isBlank()) return
        upsertMessages(context, userId, message.chatId, listOf(message))
    }

    fun upsertMessages(
        context: Context,
        userId: String,
        chatId: String,
        incoming: List<DecryptedChatMessage>
    ) {
        if (chatId.isBlank() || incoming.isEmpty()) return
        synchronized(lock) {
            val current = loadChat(context, userId, chatId).associateBy { it.id }.toMutableMap()
            var changed = false
            incoming.forEach { msg ->
                val existing = current[msg.id]
                val merged = if (existing != null) {
                    val bestStatus = maxDeliveryStatus(existing.deliveryStatus, msg.deliveryStatus)
                    val bestLocalPath = msg.localFilePath ?: existing.localFilePath
                    val bestSavedUri = msg.savedToDeviceUri ?: existing.savedToDeviceUri
                    val incomingIsError = ChatCryptoManager.isDecryptionFailurePlaceholder(msg.plaintext)
                    val existingIsError = ChatCryptoManager.isDecryptionFailurePlaceholder(existing.plaintext)
                    val bestPlaintext = when {
                        msg.deletedForEveryone -> msg.plaintext
                        incomingIsError && !existingIsError && existing.plaintext.isNotBlank() -> existing.plaintext
                        !incomingIsError && msg.plaintext.isNotBlank() -> msg.plaintext
                        else -> existing.plaintext.ifBlank { msg.plaintext }
                    }
                    existing.copy(
                        plaintext = bestPlaintext,
                        deletedForEveryone = existing.deletedForEveryone || msg.deletedForEveryone,
                        deletedByUid = msg.deletedByUid ?: existing.deletedByUid,
                        deletedByName = msg.deletedByName ?: existing.deletedByName,
                        deliveryStatus = bestStatus,
                        localFilePath = bestLocalPath,
                        savedToDeviceUri = bestSavedUri,
                        timestampMillis = if (existing.timestampMillis > 0L) existing.timestampMillis else msg.timestampMillis,
                        reactions = if (msg.reactions.isNotEmpty()) existing.reactions + msg.reactions else existing.reactions,
                        isForwarded = existing.isForwarded || msg.isForwarded,
                        replyToId = msg.replyToId ?: existing.replyToId,
                        replyToSender = msg.replyToSender ?: existing.replyToSender,
                        replyToPreview = msg.replyToPreview ?: existing.replyToPreview
                    )
                } else {
                    msg.copy(inlineMediaCiphertext = null)
                }
                if (existing != merged) {
                    current[msg.id] = merged
                    changed = true
                }
            }
            if (changed) {
                val sorted = current.values.sortedBy { it.timestampMillis }
                writeChat(context, userId, chatId, sorted)
                flows[key(userId, chatId)]?.value = sorted
                val newestMsgTs = sorted.lastOrNull()?.timestampMillis ?: 0L
                val existingReaction = getReactionPreview(context, userId, chatId)
                if (existingReaction != null && newestMsgTs > existingReaction.timestampMillis) {
                    clearReactionPreview(context, userId, chatId)
                }
            }
        }
    }

    fun updateLocalMediaPaths(
        context: Context,
        userId: String,
        chatId: String,
        messageId: String,
        localFilePath: String?,
        savedToDeviceUri: String?
    ) {
        if (chatId.isBlank() || messageId.isBlank()) return
        synchronized(lock) {
            val list = loadChat(context, userId, chatId)
            var changed = false
            val updated = list.map { msg ->
                if (msg.id == messageId) {
                    val next = msg.copy(
                        localFilePath = localFilePath ?: msg.localFilePath,
                        savedToDeviceUri = savedToDeviceUri ?: msg.savedToDeviceUri
                    )
                    if (next != msg) changed = true
                    next
                } else {
                    msg
                }
            }
            if (changed) {
                writeChat(context, userId, chatId, updated)
                flows[key(userId, chatId)]?.value = updated
            }
        }
    }

    fun updateDeliveryStatusesFromReceipts(
        context: Context,
        userId: String,
        chatId: String,
        peerDeliveredAtMillis: Long,
        peerReadAtMillis: Long,
        stillPendingServerIds: Set<String>
    ) {
        if (chatId.isBlank()) return
        synchronized(lock) {
            val list = loadChat(context, userId, chatId)
            if (list.isEmpty()) return
            var changed = false
            val updated = list.map { msg ->
                if (!msg.isMine) {
                    msg
                } else {
                    val computed = when {
                        peerReadAtMillis >= msg.timestampMillis && peerReadAtMillis > 0L ->
                            MessageDeliveryStatus.READ
                        peerDeliveredAtMillis >= msg.timestampMillis && peerDeliveredAtMillis > 0L ->
                            MessageDeliveryStatus.DELIVERED
                        msg.id !in stillPendingServerIds && msg.deliveryStatus == MessageDeliveryStatus.SENT ->
                            MessageDeliveryStatus.DELIVERED
                        else -> msg.deliveryStatus
                    }
                    val best = maxDeliveryStatus(msg.deliveryStatus, computed)
                    if (best != msg.deliveryStatus) {
                        changed = true
                        msg.copy(deliveryStatus = best)
                    } else {
                        msg
                    }
                }
            }
            if (changed) {
                writeChat(context, userId, chatId, updated)
                flows[key(userId, chatId)]?.value = updated
            }
        }
    }

    fun deleteMessagesLocally(context: Context, userId: String, chatId: String, messageIds: Set<String>) {
        if (chatId.isBlank() || messageIds.isEmpty()) return
        synchronized(lock) {
            val list = loadChat(context, userId, chatId)
            val filtered = list.filterNot { it.id in messageIds }
            if (filtered.size != list.size) {
                writeChat(context, userId, chatId, filtered)
                flows[key(userId, chatId)]?.value = filtered
            }
        }
    }

    fun markDeletedForEveryoneLocally(
        context: Context,
        userId: String,
        chatId: String,
        messageId: String,
        deletedByUid: String,
        deletedByName: String
    ) {
        if (chatId.isBlank() || messageId.isBlank()) return
        synchronized(lock) {
            val list = loadChat(context, userId, chatId)
            var changed = false
            val updated = list.map { msg ->
                if (msg.id == messageId) {
                    changed = true
                    msg.copy(
                        plaintext = "This message was deleted",
                        messageType = ChatMessageType.TEXT,
                        attachmentName = null,
                        attachmentMimeType = null,
                        attachmentSizeBytes = 0L,
                        attachmentDurationSec = 0,
                        attachmentChunkCount = 0,
                        inlineMediaCiphertext = null,
                        deletedForEveryone = true,
                        deletedByUid = deletedByUid,
                        deletedByName = deletedByName,
                        localFilePath = null
                    )
                } else {
                    msg
                }
            }
            if (changed) {
                writeChat(context, userId, chatId, updated)
                flows[key(userId, chatId)]?.value = updated
            }
        }
    }

    fun updateMessageReaction(
        context: Context,
        userId: String,
        chatId: String,
        targetMessageId: String,
        reactorUid: String,
        emoji: String,
        reactionTimestampMillis: Long = System.currentTimeMillis()
    ): ChatReactionPreview? {
        if (chatId.isBlank() || targetMessageId.isBlank() || reactorUid.isBlank()) {
            return getReactionPreview(context, userId, chatId)
        }
        synchronized(lock) {
            val list = loadChat(context, userId, chatId)
            var changed = false
            var matchedTarget: DecryptedChatMessage? = null
            val clean = emoji.trim().take(16)
            val updated = list.map { msg ->
                if (msg.id == targetMessageId && !msg.deletedForEveryone) {
                    matchedTarget = msg
                    val nextMap = msg.reactions.toMutableMap()
                    if (clean.isEmpty()) {
                        nextMap.remove(reactorUid)
                    } else {
                        nextMap[reactorUid] = clean
                    }
                    if (nextMap != msg.reactions) {
                        changed = true
                        msg.copy(reactions = nextMap)
                    } else {
                        msg
                    }
                } else {
                    msg
                }
            }
            if (changed) {
                writeChat(context, userId, chatId, updated)
                flows[key(userId, chatId)]?.value = updated
            }
            if (clean.isEmpty()) {
                val existing = getReactionPreview(context, userId, chatId)
                if (existing != null &&
                    existing.targetMessageId == targetMessageId &&
                    existing.reactorUid == reactorUid
                ) {
                    clearReactionPreview(context, userId, chatId)
                    return null
                }
                return existing
            }
            val targetLabel = formatReactionTargetPreview(matchedTarget)
            val preview = ChatReactionPreview(
                targetMessageId = targetMessageId,
                reactorUid = reactorUid,
                emoji = clean,
                targetPreview = targetLabel,
                timestampMillis = reactionTimestampMillis.coerceAtLeast(System.currentTimeMillis())
            )
            saveReactionPreview(context, userId, chatId, preview)
            return preview
        }
    }

    private fun formatReactionTargetPreview(msg: DecryptedChatMessage?): String {
        if (msg == null || msg.deletedForEveryone) return "a message"
        return when (msg.messageType) {
            ChatMessageType.IMAGE -> "Photo"
            ChatMessageType.VIDEO -> "Video"
            ChatMessageType.AUDIO -> "Voice message"
            ChatMessageType.DOCUMENT -> {
                val doc = msg.attachmentName?.trim().orEmpty()
                if (doc.isNotEmpty()) "\"${doc.take(28)}\"" else "Document"
            }
            ChatMessageType.TEXT -> {
                val clean = msg.plaintext.replace(Regex("\\s+"), " ").trim()
                if (clean.isBlank() || ChatCryptoManager.isDecryptionFailurePlaceholder(clean)) {
                    "a message"
                } else {
                    val clipped = if (clean.length > 32) "${clean.take(32)}…" else clean
                    "\"$clipped\""
                }
            }
        }
    }

    private fun saveReactionPreview(
        context: Context,
        userId: String,
        chatId: String,
        preview: ChatReactionPreview
    ) {
        val prefs = context.applicationContext.getSharedPreferences(REACTION_PREFS, Context.MODE_PRIVATE)
        val obj = JSONObject().apply {
            put("targetMessageId", preview.targetMessageId)
            put("reactorUid", preview.reactorUid)
            put("emoji", preview.emoji)
            put("targetPreview", preview.targetPreview)
            put("timestampMillis", preview.timestampMillis)
        }
        prefs.edit().putString(key(userId, chatId), obj.toString()).apply()
    }

    fun clearReactionPreview(context: Context, userId: String, chatId: String) {
        if (chatId.isBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(REACTION_PREFS, Context.MODE_PRIVATE)
        prefs.edit().remove(key(userId, chatId)).apply()
    }

    fun getReactionPreview(context: Context, userId: String, chatId: String): ChatReactionPreview? {
        if (chatId.isBlank()) return null
        val prefs = context.applicationContext.getSharedPreferences(REACTION_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(key(userId, chatId), null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val emoji = obj.optString("emoji")
            val reactorUid = obj.optString("reactorUid")
            if (emoji.isBlank() || reactorUid.isBlank()) return null
            ChatReactionPreview(
                targetMessageId = obj.optString("targetMessageId"),
                reactorUid = reactorUid,
                emoji = emoji,
                targetPreview = obj.optString("targetPreview", "a message"),
                timestampMillis = obj.optLong("timestampMillis", 0L)
            )
        }.getOrNull()
    }

    fun getLastMessagePreview(context: Context, userId: String, chatId: String): String? {
        val last = loadChat(context, userId, chatId).lastOrNull() ?: return null
        return when {
            last.deletedForEveryone -> "This message was deleted"
            last.messageType == ChatMessageType.IMAGE -> "Photo"
            last.messageType == ChatMessageType.VIDEO -> "Video"
            last.messageType == ChatMessageType.AUDIO -> "Voice message"
            last.messageType == ChatMessageType.DOCUMENT -> last.attachmentName?.ifBlank { "Document" } ?: "Document"
            ChatCryptoManager.isDecryptionFailurePlaceholder(last.plaintext) -> null
            else -> last.plaintext.replace('\n', ' ').trim().take(72)
        }
    }

    private fun maxDeliveryStatus(
        a: MessageDeliveryStatus,
        b: MessageDeliveryStatus
    ): MessageDeliveryStatus = if (a.ordinal >= b.ordinal) a else b

    private fun writeChat(
        context: Context,
        userId: String,
        chatId: String,
        messages: List<DecryptedChatMessage>
    ) {
        runCatching {
            val arr = JSONArray()
            messages.forEach { msg ->
                arr.put(
                    JSONObject().apply {
                        put("id", msg.id)
                        put("chatId", msg.chatId)
                        put("senderUid", msg.senderUid)
                        put("senderName", msg.senderName)
                        put("plaintext", msg.plaintext)
                        put("encryptionMode", msg.encryptionMode)
                        put("messageType", msg.messageType.name)
                        if (!msg.attachmentName.isNullOrBlank()) put("attachmentName", msg.attachmentName)
                        if (!msg.attachmentMimeType.isNullOrBlank()) put("attachmentMimeType", msg.attachmentMimeType)
                        put("attachmentSizeBytes", msg.attachmentSizeBytes)
                        put("attachmentDurationSec", msg.attachmentDurationSec)
                        put("attachmentChunkCount", msg.attachmentChunkCount)
                        put("deletedForEveryone", msg.deletedForEveryone)
                        if (!msg.deletedByUid.isNullOrBlank()) put("deletedByUid", msg.deletedByUid)
                        if (!msg.deletedByName.isNullOrBlank()) put("deletedByName", msg.deletedByName)
                        put("timestampMillis", msg.timestampMillis)
                        put("isMine", msg.isMine)
                        put("deliveryStatus", msg.deliveryStatus.name)
                        if (!msg.localFilePath.isNullOrBlank()) put("localFilePath", msg.localFilePath)
                        if (!msg.savedToDeviceUri.isNullOrBlank()) put("savedToDeviceUri", msg.savedToDeviceUri)
                        if (msg.reactions.isNotEmpty()) {
                            put("reactions", JSONObject().apply {
                                msg.reactions.forEach { (k, v) -> put(k, v) }
                            })
                        }
                        if (msg.isForwarded) put("isForwarded", true)
                        if (!msg.replyToId.isNullOrBlank()) put("replyToId", msg.replyToId)
                        if (!msg.replyToSender.isNullOrBlank()) put("replyToSender", msg.replyToSender)
                        if (!msg.replyToPreview.isNullOrBlank()) put("replyToPreview", msg.replyToPreview)
                    }
                )
            }
            chatFile(context, userId, chatId).writeText(arr.toString())
        }.onFailure { err ->
            Log.w(TAG, "Failed writing local chat history for $chatId: ${err.message}")
        }
    }
}

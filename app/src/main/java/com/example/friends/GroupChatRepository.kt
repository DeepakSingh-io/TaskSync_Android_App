package com.example.friends

import android.content.Context
import android.util.Base64
import android.util.Log
import com.example.data.OperationType
import com.example.data.handleFirestoreError
import com.example.storage.AppLocalStorageManager
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Firestore repository for WhatsApp-style Group Chats (`friend_groups/{groupId}`).
 * Handles group creation, adding/removing members, leaving groups, real-time group messaging,
 * and chunked media uploads/downloads saved directly into [AppLocalStorageManager].
 */
class GroupChatRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private val tag = "GroupChatRepository"

    fun observeMyGroups(currentUserId: String): Flow<List<FriendGroup>> = flow {
        require(currentUserId.isNotBlank())
        emitAll(
            db.collection("friend_groups")
                .whereArrayContains("memberUids", currentUserId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(FriendGroup::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending {
                            it.lastMessageAtMillis.takeIf { ts -> ts > 0L }
                                ?: ((it.createdAt?.seconds ?: 0L) * 1000L)
                        }
                }
                .catch { error ->
                    Log.w(tag, "observeMyGroups failed: ${error.message}")
                    throw error
                }
        )
    }

    fun observeGroupMessages(groupId: String): Flow<List<GroupChatMessage>> = flow {
        require(groupId.isNotBlank())
        emitAll(
            db.collection("friend_groups")
                .document(groupId)
                .collection("messages")
                .snapshots()
                .map { snap ->
                    snap.toObjects(GroupChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt?.seconds ?: Long.MAX_VALUE }
                }
                .catch { error ->
                    Log.w(tag, "observeGroupMessages($groupId) failed: ${error.message}")
                    throw error
                }
        )
    }

    suspend fun createGroup(
        myProfile: UserProfile,
        groupName: String,
        selectedMembers: List<Pair<String, String>>,
        description: String = "",
        avatarColorIndex: Int = 0
    ): Result<FriendGroup> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanName = groupName.trim().take(64)
        if (cleanName.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter a group name."))
        }
        val cleanDesc = description.trim().take(200)
        val myName = myProfile.displayName.trim().ifBlank { "Me" }.take(60)

        val memberNames = linkedMapOf<String, String>()
        memberNames[uid] = myName
        selectedMembers.forEach { (memberUid, memberName) ->
            if (memberUid.isNotBlank() && memberNames.size < 50) {
                memberNames[memberUid] = memberName.trim().ifBlank { "Member" }.take(60)
            }
        }
        val memberUids = memberNames.keys.toList()
        val nowMillis = System.currentTimeMillis()
        val docRef = db.collection("friend_groups").document()

        return try {
            val payload = mapOf(
                "name" to cleanName,
                "description" to cleanDesc,
                "createdByUid" to uid,
                "adminUids" to listOf(uid),
                "memberUids" to memberUids,
                "memberNames" to memberNames,
                "avatarColorIndex" to (avatarColorIndex and 0x07),
                "lastMessagePreview" to "$myName created group \"$cleanName\"",
                "lastMessageSenderUid" to uid,
                "lastMessageSenderName" to myName,
                "lastMessageAtMillis" to nowMillis,
                "lastMessageType" to ChatMessageType.TEXT.name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(
                FriendGroup(
                    id = docRef.id,
                    name = cleanName,
                    description = cleanDesc,
                    createdByUid = uid,
                    adminUids = listOf(uid),
                    memberUids = memberUids,
                    memberNames = memberNames,
                    avatarColorIndex = avatarColorIndex and 0x07,
                    lastMessagePreview = "$myName created group \"$cleanName\"",
                    lastMessageSenderUid = uid,
                    lastMessageSenderName = myName,
                    lastMessageAtMillis = nowMillis,
                    lastMessageType = ChatMessageType.TEXT.name
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "friend_groups/${docRef.id}")
            Result.failure(e)
        }
    }

    suspend fun addMembersToGroup(
        group: FriendGroup,
        myName: String,
        newMembers: List<Pair<String, String>>
    ): Result<Int> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        if (group.id.isBlank()) return Result.failure(IllegalArgumentException("Invalid group"))

        val mergedNames = LinkedHashMap(group.memberNames)
        val mergedUids = group.memberUids.toMutableList()
        var addedCount = 0
        val addedLabels = mutableListOf<String>()

        newMembers.forEach { (memberUid, memberName) ->
            if (memberUid.isNotBlank() && memberUid !in mergedUids && mergedUids.size < 50) {
                val cleanLabel = memberName.trim().ifBlank { "Member" }.take(60)
                mergedUids.add(memberUid)
                mergedNames[memberUid] = cleanLabel
                addedLabels.add(cleanLabel)
                addedCount++
            }
        }
        if (addedCount == 0) {
            return Result.success(0)
        }

        val summaryText = when (addedLabels.size) {
            1 -> "$myName added ${addedLabels.first()}"
            else -> "$myName added ${addedLabels.first()} and ${addedLabels.size - 1} more"
        }.take(180)

        return try {
            db.collection("friend_groups").document(group.id).update(
                mapOf(
                    "memberUids" to mergedUids,
                    "memberNames" to mergedNames,
                    "lastMessagePreview" to summaryText,
                    "lastMessageSenderUid" to uid,
                    "lastMessageSenderName" to myName.take(60),
                    "lastMessageAtMillis" to System.currentTimeMillis(),
                    "lastMessageType" to ChatMessageType.TEXT.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(addedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "friend_groups/${group.id}")
            Result.failure(e)
        }
    }

    suspend fun removeMemberFromGroup(
        group: FriendGroup,
        targetUid: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        if (!group.isAdmin(uid)) {
            return Result.failure(IllegalStateException("Only group admins can remove members."))
        }
        if (targetUid == group.createdByUid) {
            return Result.failure(IllegalStateException("Group creator cannot be removed."))
        }
        val nextMembers = group.memberUids.filterNot { it == targetUid }
        if (nextMembers.isEmpty()) {
            return Result.failure(IllegalStateException("Group must have at least one member."))
        }
        val nextAdmins = group.adminUids.filterNot { it == targetUid }.ifEmpty { listOf(group.createdByUid) }
        val nextNames = group.memberNames - targetUid
        return try {
            db.collection("friend_groups").document(group.id).update(
                mapOf(
                    "memberUids" to nextMembers,
                    "adminUids" to nextAdmins,
                    "memberNames" to nextNames,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "friend_groups/${group.id}")
            Result.failure(e)
        }
    }

    suspend fun leaveGroup(group: FriendGroup): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val nextMembers = group.memberUids.filterNot { it == uid }
        return try {
            if (nextMembers.isEmpty()) {
                if (group.isAdmin(uid)) {
                    db.collection("friend_groups").document(group.id).delete().await()
                }
            } else {
                val nextNames = group.memberNames - uid
                val updates = mutableMapOf<String, Any>(
                    "memberUids" to nextMembers,
                    "memberNames" to nextNames,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (group.isAdmin(uid)) {
                    val remainingAdmins = group.adminUids.filterNot { it == uid }.ifEmpty { listOf(nextMembers.first()) }
                    updates["adminUids"] = remainingAdmins
                }
                db.collection("friend_groups").document(group.id).update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "friend_groups/${group.id}")
            Result.failure(e)
        }
    }

    suspend fun renameGroup(group: FriendGroup, newName: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val clean = newName.trim().take(64)
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Group name cannot be empty."))
        if (!group.isAdmin(uid)) return Result.failure(IllegalStateException("Only group admins can rename the group."))
        return try {
            db.collection("friend_groups").document(group.id).update(
                mapOf(
                    "name" to clean,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "friend_groups/${group.id}")
            Result.failure(e)
        }
    }

    suspend fun sendGroupTextMessage(
        group: FriendGroup,
        myProfile: UserProfile,
        text: String
    ): Result<String> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val clean = text.trim().take(4000)
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Message is empty."))
        val myName = myProfile.displayName.trim().ifBlank { "Me" }.take(60)
        val msgRef = db.collection("friend_groups").document(group.id).collection("messages").document()
        return try {
            msgRef.set(
                mapOf(
                    "groupId" to group.id,
                    "senderUid" to uid,
                    "senderName" to myName,
                    "text" to clean,
                    "messageType" to ChatMessageType.TEXT.name,
                    "attachmentSizeBytes" to 0L,
                    "attachmentDurationSec" to 0,
                    "attachmentChunkCount" to 0,
                    "deletedForEveryone" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            updateGroupLastMessage(
                groupId = group.id,
                senderUid = uid,
                senderName = myName,
                preview = "$myName: ${clean.replace('\n', ' ').take(120)}",
                type = ChatMessageType.TEXT
            )
            Result.success(msgRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "friend_groups/${group.id}/messages")
            Result.failure(e)
        }
    }

    suspend fun sendGroupMediaMessage(
        group: FriendGroup,
        myProfile: UserProfile,
        messageType: ChatMessageType,
        caption: String,
        payload: PreparedMediaPayload
    ): Result<String> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val myName = myProfile.displayName.trim().ifBlank { "Me" }.take(60)
        val msgRef = db.collection("friend_groups").document(group.id).collection("messages").document()
        return try {
            val inlineB64: String?
            val chunkCount: Int
            if (payload.isInlineEligible) {
                inlineB64 = Base64.encodeToString(payload.bytes, Base64.NO_WRAP)
                chunkCount = 0
            } else {
                inlineB64 = null
                var uploaded = 0
                MediaAttachmentHelper.forEachRawChunk(payload) { idx, _, rawChunk ->
                    val b64 = Base64.encodeToString(rawChunk, Base64.NO_WRAP)
                    msgRef.collection("chunks").document("chunk_$idx").set(
                        mapOf(
                            "chunkIndex" to idx,
                            "senderUid" to uid,
                            "dataBase64" to b64,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                    uploaded++
                }
                chunkCount = uploaded
            }

            val data = buildMap<String, Any> {
                put("groupId", group.id)
                put("senderUid", uid)
                put("senderName", myName)
                put("text", caption.trim().take(1000))
                put("messageType", messageType.name)
                put("attachmentName", payload.fileName.take(120))
                put("attachmentMimeType", payload.mimeType.take(80))
                put("attachmentSizeBytes", payload.sizeBytes)
                put("attachmentDurationSec", payload.durationSec)
                put("attachmentChunkCount", chunkCount)
                if (!inlineB64.isNullOrBlank()) put("inlineMediaBase64", inlineB64)
                put("deletedForEveryone", false)
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }
            msgRef.set(data).await()

            val mediaLabel = when (messageType) {
                ChatMessageType.IMAGE -> "Photo"
                ChatMessageType.VIDEO -> "Video"
                ChatMessageType.AUDIO -> "Audio"
                else -> payload.fileName.ifBlank { "Document" }
            }
            updateGroupLastMessage(
                groupId = group.id,
                senderUid = uid,
                senderName = myName,
                preview = "$myName: $mediaLabel",
                type = messageType
            )
            Result.success(msgRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "friend_groups/${group.id}/messages")
            Result.failure(e)
        }
    }

    suspend fun deleteGroupMessageForEveryone(groupId: String, messageId: String): Result<Unit> {
        return try {
            db.collection("friend_groups")
                .document(groupId)
                .collection("messages")
                .document(messageId)
                .update(
                    mapOf(
                        "text" to "This message was deleted",
                        "deletedForEveryone" to true,
                        "inlineMediaBase64" to FieldValue.delete(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "friend_groups/$groupId/messages/$messageId")
            Result.failure(e)
        }
    }

    /**
     * Downloads a group message's inline or chunked attachment directly into unified WhatsApp-style
     * app storage (`MediaChat/Media/MediaChat <Type>/`).
     */
    suspend fun downloadGroupAttachmentToAppStorage(
        context: Context,
        message: GroupChatMessage
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val tempFile = MediaAttachmentHelper.createTempMediaFileTarget(
                context = context,
                id = "grp_${message.id}",
                originalName = message.attachmentName ?: "attachment",
                mimeType = message.attachmentMimeType ?: "application/octet-stream"
            )
            if (!message.inlineMediaBase64.isNullOrBlank()) {
                val bytes = Base64.decode(message.inlineMediaBase64, Base64.DEFAULT)
                FileOutputStream(tempFile).use { it.write(bytes) }
            } else {
                val snap = db.collection("friend_groups")
                    .document(message.groupId)
                    .collection("messages")
                    .document(message.id)
                    .collection("chunks")
                    .get()
                    .await()
                val chunks = snap.toObjects(GroupMediaChunk::class.java)
                    .sortedBy { it.chunkIndex }
                require(chunks.isNotEmpty()) { "Attachment data is unavailable." }
                FileOutputStream(tempFile).use { out ->
                    chunks.forEach { chunk ->
                        val bytes = Base64.decode(chunk.dataBase64, Base64.DEFAULT)
                        out.write(bytes)
                    }
                }
            }
            val saved = AppLocalStorageManager.saveMediaToAppStorage(
                context = context,
                sourceFile = tempFile,
                messageType = message.messageTypeEnum,
                fileName = message.attachmentName,
                mimeType = message.attachmentMimeType
            )
            runCatching { tempFile.delete() }
            saved.file
        }
    }

    private suspend fun updateGroupLastMessage(
        groupId: String,
        senderUid: String,
        senderName: String,
        preview: String,
        type: ChatMessageType
    ) {
        runCatching {
            db.collection("friend_groups").document(groupId).update(
                mapOf(
                    "lastMessagePreview" to preview.take(180),
                    "lastMessageSenderUid" to senderUid,
                    "lastMessageSenderName" to senderName.take(60),
                    "lastMessageAtMillis" to System.currentTimeMillis(),
                    "lastMessageType" to type.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
    }
}

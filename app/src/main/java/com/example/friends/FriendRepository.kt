package com.example.friends

import com.example.data.OperationType
import com.example.data.TaskPriority
import com.example.data.handleFirestoreError
import com.example.ui.theme.AppThemeAccent
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom

class FriendRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private val secureRandom = SecureRandom()

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("User must be signed in with Google.")
        }
        return uid
    }

    suspend fun ensureUserProfile(
        displayNameHint: String?,
        chatPublicKeyB64: String?
    ): Result<UserProfile> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val userRef = db.collection("users").document(uid)
        return try {
            val existing = userRef.get().await()
                .toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            if (existing != null && existing.handle.matches(HANDLE_REGEX)) {
                if (!chatPublicKeyB64.isNullOrBlank() && existing.chatPublicKey != chatPublicKeyB64) {
                    val syncBatch = db.batch()
                    syncBatch.update(
                        userRef,
                        mapOf(
                            "chatPublicKey" to chatPublicKeyB64,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    syncBatch.update(
                        db.collection("user_directory").document(existing.handle),
                        mapOf(
                            "chatPublicKey" to chatPublicKeyB64,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    runCatching { syncBatch.commit().await() }
                    return Result.success(existing.copy(chatPublicKey = chatPublicKeyB64))
                }
                return Result.success(existing)
            }

            val cleanName = (displayNameHint?.trim()?.takeIf { it.isNotEmpty() } ?: "TaskSync User")
                .take(60)

            var createdHandle: String? = null
            for (attempt in 0 until 6) {
                val candidate = generateRandomHandle()
                val dirRef = db.collection("user_directory").document(candidate)
                val dirSnap = dirRef.get().await()
                if (!dirSnap.exists()) {
                    val dirPayload = buildMap<String, Any> {
                        put("uid", uid)
                        put("handle", candidate)
                        put("displayName", cleanName)
                        if (!chatPublicKeyB64.isNullOrBlank()) put("chatPublicKey", chatPublicKeyB64)
                        put("createdAt", FieldValue.serverTimestamp())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    val userPayload = buildMap<String, Any> {
                        put("userId", uid)
                        put("handle", candidate)
                        put("displayName", cleanName)
                        if (!chatPublicKeyB64.isNullOrBlank()) put("chatPublicKey", chatPublicKeyB64)
                        put("showOnlineStatus", true)
                        put("themeAccent", AppThemeAccent.TEAL.name)
                        put("createdAt", FieldValue.serverTimestamp())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    val batch = db.batch()
                    batch.set(dirRef, dirPayload)
                    batch.set(userRef, userPayload)
                    batch.commit().await()
                    createdHandle = candidate
                    break
                }
            }
            val finalHandle = createdHandle ?: error("Unable to allocate unique User ID; please retry.")
            Result.success(
                UserProfile(
                    id = uid,
                    userId = uid,
                    handle = finalHandle,
                    displayName = cleanName,
                    chatPublicKey = chatPublicKeyB64,
                    showOnlineStatus = true,
                    themeAccent = AppThemeAccent.TEAL.name
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "users/$uid")
            Result.failure(e)
        }
    }

    suspend fun updateProfileAvatar(handle: String, avatarBase64: String?): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            val safeAvatar = avatarBase64?.take(120_000) ?: ""
            val batch = db.batch()
            batch.update(
                db.collection("users").document(uid),
                mapOf(
                    "avatarBase64" to safeAvatar,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (handle.matches(HANDLE_REGEX)) {
                batch.update(
                    db.collection("user_directory").document(handle),
                    mapOf(
                        "avatarBase64" to safeAvatar,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid")
            Result.failure(e)
        }
    }

    suspend fun updateShowOnlineStatus(showOnline: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            db.collection("users").document(uid).update(
                mapOf(
                    "showOnlineStatus" to showOnline,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid")
            Result.failure(e)
        }
    }

    suspend fun updateThemeAccent(accent: AppThemeAccent): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            db.collection("users").document(uid).update(
                mapOf(
                    "themeAccent" to accent.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid")
            Result.failure(e)
        }
    }

    suspend fun updateDisplayName(handle: String, newName: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val clean = newName.trim().take(60)
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Name cannot be empty."))
        return try {
            val batch = db.batch()
            batch.update(
                db.collection("users").document(uid),
                mapOf(
                    "displayName" to clean,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (handle.matches(HANDLE_REGEX)) {
                batch.update(
                    db.collection("user_directory").document(handle),
                    mapOf(
                        "displayName" to clean,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid")
            Result.failure(e)
        }
    }

    suspend fun fetchChatKeyBackup(): Result<ChatKeyCloudBackup?> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("users").document(uid).collection("chat_keys").document("primary")
        return try {
            val snap = docRef.get().await()
            if (!snap.exists()) return Result.success(null)
            val pub = snap.getString("publicKeyB64")
            val encPriv = snap.getString("encryptedPrivateKeyB64")
            val salt = snap.getString("saltB64")
            if (pub.isNullOrBlank() || encPriv.isNullOrBlank() || salt.isNullOrBlank()) {
                Result.success(null)
            } else {
                Result.success(
                    ChatKeyCloudBackup(
                        publicKeyB64 = pub,
                        encryptedPrivateKeyB64 = encPriv,
                        saltB64 = salt
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun saveChatKeyBackup(backup: ChatKeyCloudBackup): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("users").document(uid).collection("chat_keys").document("primary")
        return try {
            val existing = docRef.get().await()
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "publicKeyB64" to backup.publicKeyB64,
                        "encryptedPrivateKeyB64" to backup.encryptedPrivateKeyB64,
                        "saltB64" to backup.saltB64,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "publicKeyB64" to backup.publicKeyB64,
                        "encryptedPrivateKeyB64" to backup.encryptedPrivateKeyB64,
                        "saltB64" to backup.saltB64,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun publishPresence(
        online: Boolean,
        showOnlineStatus: Boolean,
        avatarBase64: String?,
        displayName: String? = null,
        friendUids: List<String>
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("user_presence").document(uid)
        return try {
            val viewers = (listOf(uid) + friendUids.filter { it.isNotBlank() && it != uid })
                .distinct()
                .take(100)
            val effectiveOnline = online && showOnlineStatus
            val payload = buildMap<String, Any> {
                put("uid", uid)
                put("online", effectiveOnline)
                put("showOnlineStatus", showOnlineStatus)
                put("lastSeenMillis", System.currentTimeMillis())
                if (!avatarBase64.isNullOrBlank()) {
                    put("avatarBase64", avatarBase64.take(120_000))
                } else {
                    put("avatarBase64", "")
                }
                val cleanName = displayName?.trim()?.take(60)
                if (!cleanName.isNullOrEmpty()) {
                    put("displayName", cleanName)
                }
                put("viewerUids", viewers)
                put("updatedAt", FieldValue.serverTimestamp())
            }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    fun observePresences(currentUserId: String): Flow<Map<String, UserPresence>> = flow {
        require(currentUserId.isNotBlank())
        val path = "user_presence"
        emitAll(
            db.collection("user_presence")
                .whereArrayContains("viewerUids", currentUserId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(UserPresence::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .associateBy { it.uid }
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    suspend fun lookupUserByHandle(rawHandle: String): Result<UserDirectoryEntry?> {
        val normalized = rawHandle.trim().uppercase()
        if (!normalized.matches(HANDLE_REGEX)) {
            return Result.failure(IllegalArgumentException("Enter a valid ID like ID-A1B2C3."))
        }
        return try {
            requireUserId()
            val snap = db.collection("user_directory").document(normalized).get().await()
            if (!snap.exists()) {
                Result.success(null)
            } else {
                Result.success(
                    snap.toObject(
                        UserDirectoryEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, "user_directory/$normalized")
            Result.failure(e)
        }
    }

    suspend fun sendFriendRequest(myProfile: UserProfile, target: UserDirectoryEntry): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val requestId = "${uid}_${target.uid}"
        return try {
            require(target.uid != uid) { "You cannot add yourself to Chats." }
            require(myProfile.handle.matches(HANDLE_REGEX)) { "Profile ID not ready yet." }
            val normalizedTargetHandle = target.handle.ifBlank { target.id }.trim().uppercase()
            require(normalizedTargetHandle.matches(HANDLE_REGEX)) { "Target user ID is invalid." }

            val blockedSnap = db.collection("users")
                .document(uid)
                .collection("blocked_users")
                .document(target.uid)
                .get()
                .await()
            if (blockedSnap.exists()) {
                return Result.failure(
                    IllegalStateException("You blocked ${target.displayName.ifBlank { normalizedTargetHandle }}. Unblock them in Settings → Blocked Users first.")
                )
            }

            val friendSnap = db.collection("users")
                .document(uid)
                .collection("friends")
                .document(target.uid)
                .get()
                .await()
            if (friendSnap.exists()) {
                return Result.failure(
                    IllegalStateException("${target.displayName.ifBlank { normalizedTargetHandle }} is already in your Chats.")
                )
            }

            val existingOutgoing = db.collection("friend_requests").document(requestId).get().await()
            if (existingOutgoing.exists() && existingOutgoing.getString("status") == "PENDING") {
                return Result.failure(
                    IllegalStateException("Chat request already sent to ${target.displayName.ifBlank { normalizedTargetHandle }}.")
                )
            }

            val reverseRequestId = "${target.uid}_${uid}"
            val existingIncoming = db.collection("friend_requests").document(reverseRequestId).get().await()
            if (existingIncoming.exists() && existingIncoming.getString("status") == "PENDING") {
                return Result.failure(
                    IllegalStateException("${target.displayName.ifBlank { normalizedTargetHandle }} already sent you a chat request. Check Notifications to accept.")
                )
            }

            val payload = mapOf(
                "fromUid" to uid,
                "fromHandle" to myProfile.handle,
                "fromName" to myProfile.displayName.trim().take(60).ifBlank { "TaskSync User" },
                "toUid" to target.uid,
                "toHandle" to normalizedTargetHandle,
                "toName" to target.displayName.trim().take(60).ifBlank { "Chat" },
                "status" to "PENDING",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("friend_requests").document(requestId).set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "friend_requests/$requestId")
            Result.failure(e)
        }
    }

    suspend fun acceptFriendRequest(request: FriendRequest, myProfile: UserProfile): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val requestId = request.id
        return try {
            require(request.toUid == uid) { "Only the recipient can accept this request." }
            require(request.status == "PENDING") { "Request is no longer pending." }

            val batch = db.batch()
            batch.update(
                db.collection("friend_requests").document(requestId),
                mapOf(
                    "status" to "ACCEPTED",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                db.collection("users").document(uid).collection("friends").document(request.fromUid),
                mapOf(
                    "friendUid" to request.fromUid,
                    "friendHandle" to request.fromHandle,
                    "friendName" to request.fromName.take(60).ifBlank { "Chat" },
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                db.collection("users").document(request.fromUid).collection("friends").document(uid),
                mapOf(
                    "friendUid" to uid,
                    "friendHandle" to myProfile.handle,
                    "friendName" to myProfile.displayName.take(60).ifBlank { "TaskSync User" },
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "friend_requests/$requestId")
            Result.failure(e)
        }
    }

    suspend fun rejectFriendRequest(requestId: String): Result<Unit> {
        return try {
            requireUserId()
            db.collection("friend_requests").document(requestId).update(
                mapOf(
                    "status" to "REJECTED",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "friend_requests/$requestId")
            Result.failure(e)
        }
    }

    suspend fun cancelOrDeleteFriendRequest(requestId: String): Result<Unit> {
        return try {
            requireUserId()
            db.collection("friend_requests").document(requestId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "friend_requests/$requestId")
            Result.failure(e)
        }
    }

    suspend fun removeFriend(friendUid: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            val batch = db.batch()
            batch.delete(db.collection("users").document(uid).collection("friends").document(friendUid))
            batch.delete(db.collection("users").document(friendUid).collection("friends").document(uid))
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "users/$uid/friends/$friendUid")
            Result.failure(e)
        }
    }

    suspend fun removeFriends(friendUids: List<String>): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val distinctIds = friendUids.filter { it.isNotBlank() && it != uid }.distinct()
        if (distinctIds.isEmpty()) return Result.success(Unit)
        return try {
            val batch = db.batch()
            distinctIds.forEach { targetUid ->
                batch.delete(db.collection("users").document(uid).collection("friends").document(targetUid))
                batch.delete(db.collection("users").document(targetUid).collection("friends").document(uid))
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "users/$uid/friends")
            Result.failure(e)
        }
    }

    suspend fun blockUsers(targets: List<Pair<FriendRecord, String?>>): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val valid = targets.filter { it.first.friendUid.isNotBlank() && it.first.friendUid != uid }
            .distinctBy { it.first.friendUid }
        if (valid.isEmpty()) return Result.success(Unit)
        return try {
            val nowMs = System.currentTimeMillis()
            val batch = db.batch()
            valid.forEach { (friend, avatarB64) ->
                val cleanHandle = friend.friendHandle.trim().uppercase().takeIf { it.matches(HANDLE_REGEX) } ?: ""
                val cleanName = friend.friendName.trim().take(60).ifBlank { cleanHandle.ifBlank { "User" } }
                val blockRef = db.collection("users")
                    .document(uid)
                    .collection("blocked_users")
                    .document(friend.friendUid)
                val payload = buildMap<String, Any> {
                    put("blockedUid", friend.friendUid)
                    put("blockedHandle", cleanHandle)
                    put("blockedName", cleanName)
                    if (!avatarB64.isNullOrBlank()) {
                        put("avatarBase64", avatarB64.take(120_000))
                    }
                    put("blockedAtMillis", nowMs)
                    put("createdAt", FieldValue.serverTimestamp())
                }
                batch.set(blockRef, payload)
                batch.delete(db.collection("users").document(uid).collection("friends").document(friend.friendUid))
                batch.delete(db.collection("users").document(friend.friendUid).collection("friends").document(uid))
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "users/$uid/blocked_users")
            Result.failure(e)
        }
    }

    suspend fun unblockUser(blockedUid: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            db.collection("users")
                .document(uid)
                .collection("blocked_users")
                .document(blockedUid)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "users/$uid/blocked_users/$blockedUid")
            Result.failure(e)
        }
    }

    fun observeBlockedUsers(userId: String): Flow<List<BlockedUserRecord>> = flow {
        require(userId.isNotBlank())
        val path = "users/$userId/blocked_users"
        emitAll(
            db.collection("users").document(userId).collection("blocked_users")
                .snapshots()
                .map { snap ->
                    snap.toObjects(BlockedUserRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.blockedAtMillis }
                }
                .catch { error -> logFlowError(error, userId, path); throw error }
        )
    }

    suspend fun scheduleAccountDeletion(deleteAfterMillis: Long): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            db.collection("users").document(uid).update(
                mapOf(
                    "deletionScheduledAtMillis" to deleteAfterMillis.coerceAtLeast(1L),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid")
            Result.failure(e)
        }
    }

    suspend fun cancelScheduledAccountDeletion(): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            db.collection("users").document(uid).update(
                mapOf(
                    "deletionScheduledAtMillis" to 0L,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid")
            Result.failure(e)
        }
    }

    suspend fun permanentlyDeleteAccountData(handle: String?): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            val userDoc = db.collection("users").document(uid)

            // Delete user-owned subcollections
            val subCollections = listOf("tasks", "projects", "blocked_users", "chat_reads", "vault_config", "chat_keys")
            for (sub in subCollections) {
                val snaps = runCatching { userDoc.collection(sub).get().await() }.getOrNull()
                snaps?.documents?.chunked(400)?.forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    runCatching { batch.commit().await() }
                }
            }

            // Delete mutual friend links
            val friendSnaps = runCatching { userDoc.collection("friends").get().await() }.getOrNull()
            friendSnaps?.documents?.forEach { doc ->
                val fUid = doc.id
                val batch = db.batch()
                batch.delete(doc.reference)
                batch.delete(db.collection("users").document(fUid).collection("friends").document(uid))
                runCatching { batch.commit().await() }
            }

            // Delete presence, directory handle, and user profile doc
            runCatching { db.collection("user_presence").document(uid).delete().await() }
            if (!handle.isNullOrBlank() && handle.matches(HANDLE_REGEX)) {
                runCatching { db.collection("user_directory").document(handle).delete().await() }
            }
            userDoc.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "users/$uid")
            Result.failure(e)
        }
    }

    suspend fun renameFriend(friendUid: String, newName: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val clean = newName.trim().take(60)
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("Name cannot be empty."))
        }
        val docRef = db.collection("users").document(uid).collection("friends").document(friendUid)
        return try {
            docRef.update(mapOf("customNickname" to clean)).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun clearFriendNickname(friendUid: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("users").document(uid).collection("friends").document(friendUid)
        return try {
            docRef.update(mapOf("customNickname" to "")).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun shareTaskWithFriend(
        myProfile: UserProfile,
        friend: FriendRecord,
        title: String,
        notes: String,
        priority: TaskPriority,
        taskKind: AssignedTaskKind = AssignedTaskKind.NORMAL,
        alarmTimeMillis: Long? = null
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanTitle = title.trim()
        val cleanNotes = notes.trim()
        val docRef = db.collection("shared_items").document()
        return try {
            require(cleanTitle.length in 1..120) { "Title must be 1 to 120 characters." }
            require(cleanNotes.length <= 1000) { "Notes cannot exceed 1000 characters." }
            if (taskKind == AssignedTaskKind.ALARM) {
                require(alarmTimeMillis != null && alarmTimeMillis > 0L) {
                    "Pick a valid date and time for an alarm task."
                }
            }
            val payload = buildMap<String, Any> {
                put("senderUid", uid)
                put("senderName", myProfile.displayName.take(60).ifBlank { "TaskSync User" })
                put("senderHandle", myProfile.handle)
                put("recipientUid", friend.friendUid)
                put("recipientName", friend.friendName.take(60).ifBlank { "Chat" })
                if (friend.friendHandle.matches(HANDLE_REGEX)) {
                    put("recipientHandle", friend.friendHandle)
                }
                put("title", cleanTitle)
                put("notes", cleanNotes)
                put("priority", priority.name)
                put("taskKind", taskKind.name)
                if (alarmTimeMillis != null && alarmTimeMillis > 0L) {
                    put("alarmTimeMillis", alarmTimeMillis)
                }
                put("deletedForEveryone", false)
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteSharedItemForMe(shareId: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            db.collection("shared_items").document(shareId).update(
                mapOf(
                    "deletedForUids" to FieldValue.arrayUnion(uid),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "shared_items/$shareId")
            Result.failure(e)
        }
    }

    suspend fun deleteSharedItemForEveryone(shareId: String, deleterName: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            db.collection("shared_items").document(shareId).update(
                mapOf(
                    "title" to "Deleted task",
                    "notes" to "",
                    "alarmTimeMillis" to 0L,
                    "deletedForEveryone" to true,
                    "deletedByUid" to uid,
                    "deletedByName" to deleterName.trim().take(60).ifBlank { "TaskSync User" },
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "shared_items/$shareId")
            Result.failure(e)
        }
    }

    suspend fun deleteSharedItem(shareId: String): Result<Unit> {
        return try {
            requireUserId()
            db.collection("shared_items").document(shareId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "shared_items/$shareId")
            Result.failure(e)
        }
    }

    // --- END-TO-END ENCRYPTED FRIEND CHAT (TEXT + AUDIO/VIDEO/IMAGE/DOCX + DUAL DELETE) ---

    suspend fun sendEncryptedMessage(
        myProfile: UserProfile,
        friend: FriendRecord,
        ciphertextB64: String,
        encryptionMode: String,
        messageType: ChatMessageType = ChatMessageType.TEXT,
        attachmentName: String? = null,
        attachmentMimeType: String? = null,
        attachmentSizeBytes: Long = 0L,
        attachmentDurationSec: Int = 0,
        inlineMediaCiphertext: String? = null,
        encryptedMediaChunks: List<String> = emptyList()
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val chatId = ChatCryptoManager.computeChatId(uid, friend.friendUid)
        val chatDocRef = db.collection("friend_chats").document(chatId)
        val msgRef = chatDocRef.collection("messages").document()
        val nowMs = System.currentTimeMillis()
        val cleanName = myProfile.displayName.take(60).ifBlank { "TaskSync User" }
        val participants = listOf(uid, friend.friendUid)

        return try {
            require(ciphertextB64.length in 16..4000) { "Encrypted message length out of bounds." }
            require(encryptedMediaChunks.size <= 12) { "Attachment exceeds chunk limit." }

            val msgPayload = buildMap<String, Any> {
                put("chatId", chatId)
                put("senderUid", uid)
                put("senderName", cleanName)
                put("recipientUid", friend.friendUid)
                put("participants", participants)
                put("ciphertext", ciphertextB64)
                put("encryptionMode", encryptionMode)
                put("messageType", messageType.name)
                if (!attachmentName.isNullOrBlank()) put("attachmentName", attachmentName.take(200))
                if (!attachmentMimeType.isNullOrBlank()) put("attachmentMimeType", attachmentMimeType.take(120))
                if (attachmentSizeBytes > 0L) put("attachmentSizeBytes", attachmentSizeBytes)
                if (attachmentDurationSec > 0) put("attachmentDurationSec", attachmentDurationSec.coerceAtMost(3600))
                if (encryptedMediaChunks.isNotEmpty()) put("attachmentChunkCount", encryptedMediaChunks.size)
                if (!inlineMediaCiphertext.isNullOrBlank()) put("inlineMediaCiphertext", inlineMediaCiphertext)
                put("deletedForEveryone", false)
                put("createdAt", FieldValue.serverTimestamp())
            }

            // Write chunks first so the message is immediately readable once created
            encryptedMediaChunks.forEachIndexed { idx, chunkCipher ->
                val chunkPayload = mapOf(
                    "chunkIndex" to idx,
                    "senderUid" to uid,
                    "participants" to participants,
                    "ciphertext" to chunkCipher,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                msgRef.collection("chunks").document("chunk_$idx").set(chunkPayload).await()
            }

            val summaryPayload = mapOf(
                "chatId" to chatId,
                "participants" to participants,
                "lastMessageSenderUid" to uid,
                "lastMessageSenderName" to cleanName,
                "lastMessageAtMillis" to nowMs,
                "lastMessageType" to messageType.name,
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val batch = db.batch()
            batch.set(msgRef, msgPayload)
            batch.set(chatDocRef, summaryPayload)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, msgRef.path)
            Result.failure(e)
        }
    }

    suspend fun loadEncryptedMessageChunks(
        chatId: String,
        messageId: String,
        currentUserId: String
    ): Result<List<EncryptedMediaChunk>> {
        val path = "friend_chats/$chatId/messages/$messageId/chunks"
        return try {
            requireUserId()
            val snap = db.collection("friend_chats")
                .document(chatId)
                .collection("messages")
                .document(messageId)
                .collection("chunks")
                .whereArrayContains("participants", currentUserId)
                .get()
                .await()
            val chunks = snap.toObjects(
                EncryptedMediaChunk::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ).sortedBy { it.chunkIndex }
            Result.success(chunks)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    /**
     * Delete for Everyone: replaces ciphertext with a tombstone so both participants see
     * that a message was deleted.
     */
    suspend fun deleteMessageForEveryone(
        chatId: String,
        messageId: String,
        deleterName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "friend_chats/$chatId/messages/$messageId"
        return try {
            db.collection("friend_chats")
                .document(chatId)
                .collection("messages")
                .document(messageId)
                .update(
                    mapOf(
                        "ciphertext" to DELETED_FOR_EVERYONE_SENTINEL,
                        "messageType" to ChatMessageType.TEXT.name,
                        "attachmentName" to "",
                        "attachmentMimeType" to "",
                        "attachmentSizeBytes" to 0L,
                        "attachmentDurationSec" to 0,
                        "attachmentChunkCount" to 0,
                        "inlineMediaCiphertext" to "",
                        "deletedForEveryone" to true,
                        "deletedByUid" to uid,
                        "deletedByName" to deleterName.take(60).ifBlank { "Someone" },
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    /**
     * Delete for Me: adds only the current user's UID to deletedForUids so the message
     * disappears solely from this user's view while remaining visible to the other participant.
     */
    suspend fun deleteMessageForMe(chatId: String, messageId: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "friend_chats/$chatId/messages/$messageId"
        return try {
            db.collection("friend_chats")
                .document(chatId)
                .collection("messages")
                .document(messageId)
                .update(
                    mapOf(
                        "deletedForUids" to FieldValue.arrayUnion(uid),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun markChatRead(chatId: String, timestampMillis: Long = System.currentTimeMillis()): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("users").document(uid).collection("chat_reads").document(chatId)
        return try {
            docRef.set(
                mapOf(
                    "chatId" to chatId,
                    "lastReadAtMillis" to timestampMillis,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    fun observeChatSummaries(currentUserId: String): Flow<List<ChatThreadSummary>> = flow {
        require(currentUserId.isNotBlank())
        val path = "friend_chats"
        emitAll(
            db.collection("friend_chats")
                .whereArrayContains("participants", currentUserId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(ChatThreadSummary::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    fun observeChatReadMarkers(currentUserId: String): Flow<Map<String, Long>> = flow {
        require(currentUserId.isNotBlank())
        val path = "users/$currentUserId/chat_reads"
        emitAll(
            db.collection("users").document(currentUserId).collection("chat_reads")
                .snapshots()
                .map { snap ->
                    snap.toObjects(ChatReadMarker::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .associate { it.chatId to it.lastReadAtMillis }
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    fun observeEncryptedMessages(
        chatId: String,
        currentUserId: String
    ): Flow<List<EncryptedChatMessage>> = flow {
        require(currentUserId.isNotBlank() && chatId.isNotBlank())
        val path = "friend_chats/$chatId/messages"
        emitAll(
            db.collection("friend_chats")
                .document(chatId)
                .collection("messages")
                .whereArrayContains("participants", currentUserId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        EncryptedChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                        .filter { currentUserId !in it.deletedForUids }
                        .sortedBy { it.createdAt?.seconds ?: Long.MAX_VALUE }
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    fun observeFriends(userId: String): Flow<List<FriendRecord>> = flow {
        require(userId.isNotBlank())
        val path = "users/$userId/friends"
        emitAll(
            db.collection("users").document(userId).collection("friends")
                .snapshots()
                .map { snap ->
                    snap.toObjects(FriendRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.friendName.lowercase() }
                }
                .catch { error -> logFlowError(error, userId, path); throw error }
        )
    }

    fun observeIncomingRequests(userId: String): Flow<List<FriendRequest>> = flow {
        require(userId.isNotBlank())
        val path = "friend_requests"
        emitAll(
            db.collection("friend_requests")
                .whereEqualTo("toUid", userId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(FriendRequest::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .filter { it.status == "PENDING" }
                        .sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error -> logFlowError(error, userId, path); throw error }
        )
    }

    fun observeOutgoingRequests(userId: String): Flow<List<FriendRequest>> = flow {
        require(userId.isNotBlank())
        val path = "friend_requests"
        emitAll(
            db.collection("friend_requests")
                .whereEqualTo("fromUid", userId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(FriendRequest::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .filter { it.status == "PENDING" }
                        .sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error -> logFlowError(error, userId, path); throw error }
        )
    }

    fun observeIncomingSharedItems(userId: String): Flow<List<SharedTaskItem>> = flow {
        require(userId.isNotBlank())
        val path = "shared_items"
        emitAll(
            db.collection("shared_items")
                .whereEqualTo("recipientUid", userId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(SharedTaskItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .filter { userId !in it.deletedForUids }
                        .sortedByDescending { it.createdAt?.seconds ?: Long.MAX_VALUE }
                }
                .catch { error -> logFlowError(error, userId, path); throw error }
        )
    }

    fun observeOutgoingSharedItems(userId: String): Flow<List<SharedTaskItem>> = flow {
        require(userId.isNotBlank())
        val path = "shared_items"
        emitAll(
            db.collection("shared_items")
                .whereEqualTo("senderUid", userId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(SharedTaskItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .filter { userId !in it.deletedForUids }
                        .sortedByDescending { it.createdAt?.seconds ?: Long.MAX_VALUE }
                }
                .catch { error -> logFlowError(error, userId, path); throw error }
        )
    }

    // --- 24-HOUR FRIEND STATUS UPDATES (TEXT, PHOTO, VIDEO, AUDIO) ---

    suspend fun postStatus(
        myProfile: UserProfile,
        friendUids: List<String>,
        text: String,
        bgColor: StatusBgColor,
        moodEmoji: String,
        mediaType: StatusMediaType = StatusMediaType.TEXT,
        mediaMimeType: String? = null,
        inlineMediaBase64: String? = null,
        mediaChunksBase64: List<String> = emptyList(),
        thumbnailBase64: String? = null,
        mediaDurationSec: Int = 0
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanText = text.trim()
        val cleanEmoji = moodEmoji.trim().take(16)
        val docRef = db.collection("friend_statuses").document()
        return try {
            if (mediaType == StatusMediaType.TEXT) {
                require(cleanText.length in 1..300) { "Status must be 1 to 300 characters." }
            } else {
                require(cleanText.length <= 300) { "Caption must be 300 characters or less." }
                require(!inlineMediaBase64.isNullOrBlank() || mediaChunksBase64.isNotEmpty()) {
                    "Please attach media for this status."
                }
            }
            require(myProfile.handle.matches(HANDLE_REGEX)) { "Profile ID not ready yet." }

            val viewers = (listOf(uid) + friendUids.filter { it.isNotBlank() && it != uid })
                .distinct()
                .take(100)
            val expiresAtMillis = System.currentTimeMillis() + 24L * 60L * 60L * 1000L

            mediaChunksBase64.forEachIndexed { idx, chunkB64 ->
                docRef.collection("chunks").document("chunk_$idx").set(
                    mapOf(
                        "chunkIndex" to idx,
                        "authorUid" to uid,
                        "viewerUids" to viewers,
                        "dataBase64" to chunkB64,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val payload = buildMap<String, Any> {
                put("authorUid", uid)
                put("authorName", myProfile.displayName.take(60).ifBlank { "TaskSync User" })
                put("authorHandle", myProfile.handle)
                put("viewerUids", viewers)
                put("text", cleanText)
                put("bgColorKey", bgColor.name)
                put("moodEmoji", cleanEmoji)
                put("mediaType", mediaType.name)
                if (!mediaMimeType.isNullOrBlank()) put("mediaMimeType", mediaMimeType.take(120))
                if (!inlineMediaBase64.isNullOrBlank()) put("mediaBase64", inlineMediaBase64)
                if (!thumbnailBase64.isNullOrBlank()) put("thumbnailBase64", thumbnailBase64)
                if (mediaDurationSec > 0) put("mediaDurationSec", mediaDurationSec.coerceAtMost(300))
                if (mediaChunksBase64.isNotEmpty()) put("mediaChunkCount", mediaChunksBase64.size)
                put("expiresAtMillis", expiresAtMillis)
                put("createdAt", FieldValue.serverTimestamp())
            }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun loadStatusMediaChunks(
        statusId: String,
        currentUserId: String
    ): Result<List<StatusMediaChunk>> {
        val path = "friend_statuses/$statusId/chunks"
        return try {
            requireUserId()
            val snap = db.collection("friend_statuses")
                .document(statusId)
                .collection("chunks")
                .whereArrayContains("viewerUids", currentUserId)
                .get()
                .await()
            val chunks = snap.toObjects(
                StatusMediaChunk::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ).sortedBy { it.chunkIndex }
            Result.success(chunks)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun deleteStatus(statusId: String): Result<Unit> {
        return try {
            requireUserId()
            db.collection("friend_statuses").document(statusId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "friend_statuses/$statusId")
            Result.failure(e)
        }
    }

    fun observeStatuses(currentUserId: String): Flow<List<FriendStatus>> = flow {
        require(currentUserId.isNotBlank())
        val path = "friend_statuses"
        emitAll(
            db.collection("friend_statuses")
                .whereArrayContains("viewerUids", currentUserId)
                .snapshots()
                .map { snap ->
                    val now = System.currentTimeMillis()
                    snap.toObjects(FriendStatus::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .filter { it.expiresAtMillis > now }
                        .sortedByDescending { it.createdAt?.seconds ?: Long.MAX_VALUE }
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    suspend fun recordStatusView(
        status: FriendStatus,
        viewerName: String,
        viewerHandle: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        if (status.id.isBlank() || status.authorUid == uid) return Result.success(Unit)
        val docRef = db.collection("friend_statuses")
            .document(status.id)
            .collection("interactions")
            .document(uid)
        return try {
            val existing = docRef.get().await()
            val alreadyLiked = existing.exists() && (existing.getBoolean("liked") == true)
            val prevViewedAt = if (existing.exists()) {
                (existing.get("viewedAtMillis") as? Number)?.toLong() ?: 0L
            } else {
                0L
            }
            val prevLikedAt = if (existing.exists()) {
                (existing.get("likedAtMillis") as? Number)?.toLong() ?: 0L
            } else {
                0L
            }
            val now = System.currentTimeMillis()
            val cleanHandle = viewerHandle.trim().uppercase().takeIf { it.matches(HANDLE_REGEX) } ?: ""
            val payload = mapOf(
                "statusId" to status.id,
                "authorUid" to status.authorUid,
                "viewerUid" to uid,
                "viewerName" to viewerName.trim().take(60).ifBlank { "Chat" },
                "viewerHandle" to cleanHandle,
                "liked" to alreadyLiked,
                "viewedAtMillis" to if (prevViewedAt > 0L) prevViewedAt else now,
                "likedAtMillis" to prevLikedAt,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun setStatusLiked(
        status: FriendStatus,
        liked: Boolean,
        viewerName: String,
        viewerHandle: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        if (status.id.isBlank() || status.authorUid == uid) return Result.success(Unit)
        val docRef = db.collection("friend_statuses")
            .document(status.id)
            .collection("interactions")
            .document(uid)
        return try {
            val existing = docRef.get().await()
            val prevViewedAt = if (existing.exists()) {
                (existing.get("viewedAtMillis") as? Number)?.toLong() ?: 0L
            } else {
                0L
            }
            val now = System.currentTimeMillis()
            val cleanHandle = viewerHandle.trim().uppercase().takeIf { it.matches(HANDLE_REGEX) } ?: ""
            val payload = mapOf(
                "statusId" to status.id,
                "authorUid" to status.authorUid,
                "viewerUid" to uid,
                "viewerName" to viewerName.trim().take(60).ifBlank { "Chat" },
                "viewerHandle" to cleanHandle,
                "liked" to liked,
                "viewedAtMillis" to if (prevViewedAt > 0L) prevViewedAt else now,
                "likedAtMillis" to if (liked) now else 0L,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    fun observeStatusInteractions(statusId: String, authorUid: String): Flow<List<StatusInteraction>> = flow {
        require(statusId.isNotBlank() && authorUid.isNotBlank())
        val path = "friend_statuses/$statusId/interactions"
        emitAll(
            db.collection("friend_statuses")
                .document(statusId)
                .collection("interactions")
                .whereEqualTo("authorUid", authorUid)
                .snapshots()
                .map { snap ->
                    snap.toObjects(StatusInteraction::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(
                            compareByDescending<StatusInteraction> { it.liked }
                                .thenByDescending { if (it.liked) it.likedAtMillis else it.viewedAtMillis }
                        )
                }
                .catch { error -> logFlowError(error, authorUid, path); throw error }
        )
    }

    fun observeMyStatusInteraction(statusId: String, currentUserId: String): Flow<StatusInteraction?> = flow {
        require(statusId.isNotBlank() && currentUserId.isNotBlank())
        val path = "friend_statuses/$statusId/interactions/$currentUserId"
        emitAll(
            db.collection("friend_statuses")
                .document(statusId)
                .collection("interactions")
                .document(currentUserId)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(StatusInteraction::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else {
                        null
                    }
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    // --- AUDIO & VIDEO CALL SIGNALING + WEBRTC SDP/ICE ---

    suspend fun startCall(
        myProfile: UserProfile,
        friend: FriendRecord,
        callType: CallType
    ): Result<String> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("friend_calls").document()
        return try {
            require(friend.friendUid != uid) { "Cannot call yourself." }
            require(myProfile.handle.matches(HANDLE_REGEX)) { "Profile ID not ready yet." }
            val payload = mapOf(
                "callerUid" to uid,
                "callerName" to myProfile.displayName.take(60).ifBlank { "TaskSync User" },
                "callerHandle" to myProfile.handle,
                "calleeUid" to friend.friendUid,
                "calleeName" to friend.friendName.take(60).ifBlank { "Chat" },
                "calleeHandle" to friend.friendHandle,
                "participants" to listOf(uid, friend.friendUid),
                "callType" to callType.name,
                "status" to CallStatus.RINGING.name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun sendCallSignal(
        callId: String,
        recipientUid: String,
        signalType: String,
        sdp: String? = null,
        iceCandidate: String? = null,
        iceSdpMid: String? = null,
        iceSdpMLineIndex: Int? = null
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("friend_calls")
            .document(callId)
            .collection("signals")
            .document()
        return try {
            val payload = buildMap<String, Any> {
                put("callId", callId)
                put("senderUid", uid)
                put("recipientUid", recipientUid)
                put("participants", listOf(uid, recipientUid))
                put("signalType", signalType)
                if (!sdp.isNullOrBlank()) put("sdp", sdp.take(40_000))
                if (!iceCandidate.isNullOrBlank()) put("iceCandidate", iceCandidate.take(4_000))
                if (!iceSdpMid.isNullOrBlank()) put("iceSdpMid", iceSdpMid.take(64))
                if (iceSdpMLineIndex != null) put("iceSdpMLineIndex", iceSdpMLineIndex.coerceIn(-1, 16))
                put("createdAt", FieldValue.serverTimestamp())
            }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    fun observeCallSignals(callId: String, currentUserId: String): Flow<List<CallSignal>> = flow {
        require(callId.isNotBlank() && currentUserId.isNotBlank())
        val path = "friend_calls/$callId/signals"
        emitAll(
            db.collection("friend_calls")
                .document(callId)
                .collection("signals")
                .whereArrayContains("participants", currentUserId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(CallSignal::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt?.seconds ?: Long.MAX_VALUE }
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    suspend fun publishCallVideoFrame(
        callId: String,
        peerUid: String,
        frameBase64: String,
        resolution: CallVideoResolution,
        cameraEnabled: Boolean,
        seq: Long
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = db.collection("friend_calls")
            .document(callId)
            .collection("video_frames")
            .document(uid)
        return try {
            val payload = mapOf<String, Any>(
                "callId" to callId,
                "senderUid" to uid,
                "participants" to listOf(uid, peerUid),
                "frameBase64" to frameBase64.take(88_000),
                "resolution" to resolution.name,
                "cameraEnabled" to cameraEnabled,
                "seq" to seq.coerceAtLeast(0L),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Do not spam error logs on transient frame upload failure during call teardown
            Result.failure(e)
        }
    }

    fun observeCallVideoFrames(callId: String, currentUserId: String): Flow<List<CallVideoFrame>> = flow {
        require(callId.isNotBlank() && currentUserId.isNotBlank())
        val path = "friend_calls/$callId/video_frames"
        emitAll(
            db.collection("friend_calls")
                .document(callId)
                .collection("video_frames")
                .whereArrayContains("participants", currentUserId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(CallVideoFrame::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    suspend fun clearCallVideoFrame(callId: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.success(Unit)
        return try {
            db.collection("friend_calls")
                .document(callId)
                .collection("video_frames")
                .document(uid)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateCallStatus(
        callId: String,
        newStatus: CallStatus,
        answeredAtMillis: Long? = null,
        endedAtMillis: Long? = null,
        talkDurationSec: Int? = null
    ): Result<Unit> {
        return try {
            requireUserId()
            val payload = buildMap<String, Any> {
                put("status", newStatus.name)
                when (newStatus) {
                    CallStatus.ACTIVE -> {
                        put("answered", true)
                        put("answeredAtMillis", (answeredAtMillis ?: System.currentTimeMillis()).coerceAtLeast(0L))
                    }
                    CallStatus.DECLINED -> {
                        put("endedAtMillis", (endedAtMillis ?: System.currentTimeMillis()).coerceAtLeast(0L))
                    }
                    CallStatus.ENDED -> {
                        put("endedAtMillis", (endedAtMillis ?: System.currentTimeMillis()).coerceAtLeast(0L))
                        if (talkDurationSec != null) {
                            put("talkDurationSec", talkDurationSec.coerceIn(0, 86_400))
                        }
                    }
                    CallStatus.RINGING -> Unit
                }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            db.collection("friend_calls").document(callId).update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "friend_calls/$callId")
            Result.failure(e)
        }
    }

    suspend fun deleteCallRecord(callId: String): Result<Unit> {
        return try {
            requireUserId()
            db.collection("friend_calls").document(callId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "friend_calls/$callId")
            Result.failure(e)
        }
    }

    fun observeCalls(currentUserId: String): Flow<List<CallSession>> = flow {
        require(currentUserId.isNotBlank())
        val path = "friend_calls"
        emitAll(
            db.collection("friend_calls")
                .whereArrayContains("participants", currentUserId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(CallSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.seconds ?: Long.MAX_VALUE }
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    private fun logFlowError(error: Throwable, userId: String, path: String) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == userId) {
            handleFirestoreError(exceptionToLog, OperationType.LIST, path)
        }
    }

    private fun generateRandomHandle(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val sb = StringBuilder("ID-")
        repeat(6) {
            sb.append(chars[secureRandom.nextInt(chars.length)])
        }
        return sb.toString()
    }

    companion object {
        const val DELETED_FOR_EVERYONE_SENTINEL = "DELETED_FOR_EVERYONE"
        private val HANDLE_REGEX = Regex("^ID-[A-Z0-9]{6}$")
    }
}

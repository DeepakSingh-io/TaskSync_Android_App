package com.example.friends

import com.example.data.OperationType
import com.example.data.TaskPriority
import com.example.data.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
            val existingSnap = userRef.get().await()
            val existing = if (existingSnap.exists()) {
                existingSnap.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            } else {
                null
            }
            val hasLegacyAvatar = existingSnap.exists() && existingSnap.contains("avatarBase64")
            val hasLegacyTheme = existingSnap.exists() && existingSnap.contains("themeAccent")

            if (existingSnap.exists() && existing != null) {
                val rawExistingHandle = existing.handle.trim().uppercase()
                val resolvedName = existing.displayName.trim().ifBlank {
                    displayNameHint?.trim()?.takeIf { it.isNotEmpty() } ?: "MediaChat User"
                }.take(60)
                val resolvedKey = chatPublicKeyB64?.takeIf { it.isNotBlank() } ?: existing.chatPublicKey

                var needsConflictRecovery = false

                if (rawExistingHandle.matches(HANDLE_REGEX)) {
                    val dirRef = db.collection("user_directory").document(rawExistingHandle)
                    val dirSnap = runCatching { dirRef.get().await() }.getOrNull()
                    val dirOwnerUid = dirSnap?.getString("uid")

                    if (dirSnap != null && dirSnap.exists() && dirOwnerUid != uid) {
                        // ID conflict detected: another account owns this user_directory slot -> self-heal via atomic re-allocation
                        needsConflictRecovery = true
                    } else if (dirSnap != null && !dirSnap.exists()) {
                        // Orphaned profile whose user_directory entry is missing -> recreate atomically (fallback to conflict recovery if claimed concurrently)
                        val dirPayload = buildMap<String, Any> {
                            put("uid", uid)
                            put("handle", rawExistingHandle)
                            put("displayName", resolvedName)
                            if (!resolvedKey.isNullOrBlank()) put("chatPublicKey", resolvedKey)
                            put("createdAt", FieldValue.serverTimestamp())
                            put("updatedAt", FieldValue.serverTimestamp())
                        }
                        val userUpdates = buildMap<String, Any> {
                            if (existing.displayName != resolvedName) put("displayName", resolvedName)
                            if (!resolvedKey.isNullOrBlank() && existing.chatPublicKey != resolvedKey) {
                                put("chatPublicKey", resolvedKey)
                            }
                            if (hasLegacyAvatar) put("avatarBase64", FieldValue.delete())
                            if (hasLegacyTheme) put("themeAccent", FieldValue.delete())
                        }
                        val repairBatch = db.batch()
                        repairBatch.set(dirRef, dirPayload)
                        if (userUpdates.isNotEmpty()) {
                            repairBatch.update(
                                userRef,
                                userUpdates + ("updatedAt" to FieldValue.serverTimestamp())
                            )
                        }
                        try {
                            repairBatch.commit().await()
                            return Result.success(
                                existing.copy(
                                    handle = rawExistingHandle,
                                    displayName = resolvedName,
                                    chatPublicKey = resolvedKey
                                )
                            )
                        } catch (e: FirebaseFirestoreException) {
                            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                                needsConflictRecovery = true
                            } else {
                                throw e
                            }
                        }
                    } else {
                        // Valid 8-digit handle owned by this user -> sync chatPublicKey / displayName and strip any legacy fields
                        val needsKeySync = !resolvedKey.isNullOrBlank() && existing.chatPublicKey != resolvedKey
                        val needsNameFix = existing.displayName.isBlank()
                        val dirHasLegacyAvatar = dirSnap != null && dirSnap.exists() && dirSnap.contains("avatarBase64")
                        val dirNeedsKeySync = dirSnap != null && dirSnap.exists() &&
                            !resolvedKey.isNullOrBlank() && dirSnap.getString("chatPublicKey") != resolvedKey
                        if (needsKeySync || needsNameFix || hasLegacyAvatar || hasLegacyTheme || dirHasLegacyAvatar || dirNeedsKeySync) {
                            val syncBatch = db.batch()
                            if (needsKeySync || needsNameFix || hasLegacyAvatar || hasLegacyTheme) {
                                val userSync = buildMap<String, Any> {
                                    if (needsNameFix) put("displayName", resolvedName)
                                    if (needsKeySync && !resolvedKey.isNullOrBlank()) put("chatPublicKey", resolvedKey)
                                    if (hasLegacyAvatar) put("avatarBase64", FieldValue.delete())
                                    if (hasLegacyTheme) put("themeAccent", FieldValue.delete())
                                    put("updatedAt", FieldValue.serverTimestamp())
                                }
                                syncBatch.update(userRef, userSync)
                            }
                            if (dirSnap != null && dirSnap.exists() && dirOwnerUid == uid &&
                                (needsKeySync || needsNameFix || dirHasLegacyAvatar || dirNeedsKeySync)
                            ) {
                                val dirSync = buildMap<String, Any> {
                                    if (needsNameFix) put("displayName", resolvedName)
                                    if (!resolvedKey.isNullOrBlank() && (needsKeySync || dirNeedsKeySync)) {
                                        put("chatPublicKey", resolvedKey)
                                    }
                                    if (dirHasLegacyAvatar) put("avatarBase64", FieldValue.delete())
                                    put("updatedAt", FieldValue.serverTimestamp())
                                }
                                syncBatch.update(dirRef, dirSync)
                            }
                            runCatching { syncBatch.commit().await() }
                        }
                        return Result.success(
                            existing.copy(
                                handle = rawExistingHandle,
                                displayName = resolvedName,
                                chatPublicKey = resolvedKey
                            )
                        )
                    }
                }

                // Automatic seamless upgrade for existing accounts with legacy/blank/malformed handles OR self-healing ID conflict recovery (never deletes accounts)
                if (needsConflictRecovery || !rawExistingHandle.matches(HANDLE_REGEX)) {
                    val preferredMigrated = if (needsConflictRecovery) {
                        null
                    } else {
                        when {
                            rawExistingHandle in RESERVED_LEGACY_HANDLES -> RESERVED_NEW_HANDLE
                            rawExistingHandle.matches(PREFIXED_EIGHT_DIGITS_REGEX) -> {
                                val stripped = rawExistingHandle.removePrefix("ID-")
                                if (stripped.startsWith('0')) null else stripped
                            }
                            else -> null
                        }
                    }

                    val oldDirRef = if (rawExistingHandle.matches(ANY_HANDLE_REGEX)) {
                        db.collection("user_directory").document(rawExistingHandle)
                    } else {
                        null
                    }
                    val oldDirSnap = oldDirRef?.let { runCatching { it.get().await() }.getOrNull() }

                    var lastUpgradeError: Exception? = null
                    for (attempt in 0 until 5) {
                        val migratedHandle = allocateUniqueEightDigitHandle(
                            uid = uid,
                            preferredHandle = if (attempt == 0) preferredMigrated else null
                        ) ?: continue

                        val newDirRef = db.collection("user_directory").document(migratedHandle)
                        val newDirSnap = runCatching { newDirRef.get().await() }.getOrNull()
                        if (newDirSnap != null && newDirSnap.exists() && newDirSnap.getString("uid") != uid) {
                            continue
                        }

                        val dirPayload = buildMap<String, Any> {
                            put("uid", uid)
                            put("handle", migratedHandle)
                            put("displayName", resolvedName)
                            if (!resolvedKey.isNullOrBlank()) put("chatPublicKey", resolvedKey)
                            put("createdAt", FieldValue.serverTimestamp())
                            put("updatedAt", FieldValue.serverTimestamp())
                        }
                        val userUpdate = buildMap<String, Any> {
                            put("handle", migratedHandle)
                            if (existing.displayName != resolvedName) {
                                put("displayName", resolvedName)
                            }
                            if (!resolvedKey.isNullOrBlank() && existing.chatPublicKey != resolvedKey) {
                                put("chatPublicKey", resolvedKey)
                            }
                            if (hasLegacyAvatar) put("avatarBase64", FieldValue.delete())
                            if (hasLegacyTheme) put("themeAccent", FieldValue.delete())
                            put("updatedAt", FieldValue.serverTimestamp())
                        }

                        val migrateBatch = db.batch()
                        if (newDirSnap == null || !newDirSnap.exists()) {
                            migrateBatch.set(newDirRef, dirPayload)
                        } else {
                            val dirUpdate = buildMap<String, Any> {
                                put("displayName", resolvedName)
                                if (!resolvedKey.isNullOrBlank()) put("chatPublicKey", resolvedKey)
                                if (newDirSnap.contains("avatarBase64")) {
                                    put("avatarBase64", FieldValue.delete())
                                }
                                put("updatedAt", FieldValue.serverTimestamp())
                            }
                            migrateBatch.update(newDirRef, dirUpdate)
                        }
                        migrateBatch.update(userRef, userUpdate)
                        if (oldDirRef != null &&
                            rawExistingHandle != migratedHandle &&
                            oldDirSnap != null &&
                            oldDirSnap.exists() &&
                            oldDirSnap.getString("uid") == uid
                        ) {
                            migrateBatch.delete(oldDirRef)
                        }

                        try {
                            migrateBatch.commit().await()
                            return Result.success(
                                existing.copy(
                                    handle = migratedHandle,
                                    displayName = resolvedName,
                                    chatPublicKey = resolvedKey
                                )
                            )
                        } catch (e: FirebaseFirestoreException) {
                            lastUpgradeError = e
                            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                                continue
                            }
                            throw e
                        }
                    }

                    // If upgrade couldn't complete due to transient conflict, fail if no valid handle exists
                    if (!rawExistingHandle.matches(ANY_HANDLE_REGEX) || needsConflictRecovery) {
                        throw (lastUpgradeError ?: IllegalStateException("Unable to upgrade User ID; please retry."))
                    }
                    return Result.success(existing)
                }
            }

            val cleanName = (displayNameHint?.trim()?.takeIf { it.isNotEmpty() } ?: "MediaChat User")
                .take(60)

            var createdHandle: String? = null
            var lastCreateError: Exception? = null
            for (attempt in 0 until 10) {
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
                        put("createdAt", FieldValue.serverTimestamp())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    val batch = db.batch()
                    batch.set(dirRef, dirPayload)
                    batch.set(userRef, userPayload)
                    try {
                        batch.commit().await()
                        createdHandle = candidate
                        break
                    } catch (e: FirebaseFirestoreException) {
                        lastCreateError = e
                        if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                            continue
                        }
                        throw e
                    }
                }
            }
            val finalHandle = createdHandle
                ?: throw (lastCreateError ?: IllegalStateException("Unable to allocate unique User ID; please retry."))
            Result.success(
                UserProfile(
                    id = uid,
                    userId = uid,
                    handle = finalHandle,
                    displayName = cleanName,
                    chatPublicKey = chatPublicKeyB64,
                    showOnlineStatus = true
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "users/$uid")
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

    suspend fun updateDisplayName(handle: String, newName: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val clean = newName.trim().take(60)
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Name cannot be empty."))
        return try {
            val normalizedHandle = handle.trim().uppercase()
            val batch = db.batch()
            batch.update(
                db.collection("users").document(uid),
                mapOf(
                    "displayName" to clean,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (normalizedHandle.matches(ANY_HANDLE_REGEX)) {
                val dirRef = db.collection("user_directory").document(normalizedHandle)
                val dirSnap = runCatching { dirRef.get().await() }.getOrNull()
                if (dirSnap != null && dirSnap.exists() && dirSnap.getString("uid") == uid) {
                    val dirUpdate = buildMap<String, Any> {
                        put("displayName", clean)
                        if (dirSnap.contains("avatarBase64")) {
                            put("avatarBase64", FieldValue.delete())
                        }
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    batch.update(dirRef, dirUpdate)
                }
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
        displayName: String? = null,
        handle: String? = null,
        chatPublicKey: String? = null,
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
                val cleanName = displayName?.trim()?.take(60)
                if (!cleanName.isNullOrEmpty()) {
                    put("displayName", cleanName)
                }
                val cleanHandle = handle?.trim()?.uppercase()
                if (!cleanHandle.isNullOrEmpty() && cleanHandle.matches(ANY_HANDLE_REGEX)) {
                    put("handle", cleanHandle)
                }
                val cleanKey = chatPublicKey?.trim()
                if (!cleanKey.isNullOrEmpty() && cleanKey.length <= 512) {
                    put("chatPublicKey", cleanKey)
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

    suspend fun fetchUserPresence(targetUid: String): UserPresence? {
        if (targetUid.isBlank()) return null
        return runCatching {
            requireUserId()
            val snap = db.collection("user_presence").document(targetUid).get().await()
            if (!snap.exists()) null
            else snap.toObject(UserPresence::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }.getOrNull()
    }

    /**
     * Migrates any legacy Drive-backed fields still stored on Firestore (profile photo base64
     * and theme accent) into device-local storage, then strips those fields from the Firebase
     * server. Accepted contacts (`users/{uid}/friends`) are preserved on the server.
     */
    suspend fun migrateAndPurgeDriveBackedDataFromServer(
        userId: String,
        handle: String?,
        onLegacyAvatarFound: (String) -> Unit
    ): Result<Int> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        if (uid != userId) return Result.success(0)
        return try {
            var purgedItems = 0
            val userDoc = db.collection("users").document(uid)

            // 1. Migrate & strip avatarBase64 and themeAccent from users/{uid}
            val userSnap = runCatching { userDoc.get().await() }.getOrNull()
            if (userSnap != null && userSnap.exists()) {
                val legacyAvatar = userSnap.getString("avatarBase64")?.trim().orEmpty()
                if (legacyAvatar.isNotEmpty()) {
                    onLegacyAvatarFound(legacyAvatar)
                }
                val hasAvatarField = userSnap.contains("avatarBase64")
                val hasThemeField = userSnap.contains("themeAccent")
                if (hasAvatarField || hasThemeField) {
                    val stripMap = buildMap<String, Any> {
                        if (hasAvatarField) put("avatarBase64", FieldValue.delete())
                        if (hasThemeField) put("themeAccent", FieldValue.delete())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    runCatching {
                        userDoc.update(stripMap).await()
                        purgedItems++
                    }
                }
            }

            // 3. Strip avatarBase64 from user_directory/{handle}
            val normalizedHandle = handle?.trim()?.uppercase()
            if (!normalizedHandle.isNullOrBlank() && normalizedHandle.matches(ANY_HANDLE_REGEX)) {
                val dirRef = db.collection("user_directory").document(normalizedHandle)
                val dirSnap = runCatching { dirRef.get().await() }.getOrNull()
                if (dirSnap != null && dirSnap.exists() && dirSnap.getString("uid") == uid && dirSnap.contains("avatarBase64")) {
                    runCatching {
                        dirRef.update(
                            mapOf(
                                "avatarBase64" to FieldValue.delete(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                        purgedItems++
                    }
                }
            }

            // 4. Strip avatarBase64 from user_presence/{uid}
            val presRef = db.collection("user_presence").document(uid)
            val presSnap = runCatching { presRef.get().await() }.getOrNull()
            if (presSnap != null && presSnap.exists() && presSnap.contains("avatarBase64")) {
                runCatching {
                    presRef.update(
                        mapOf(
                            "avatarBase64" to FieldValue.delete(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                    purgedItems++
                }
            }

            // 5. Strip avatarBase64 from users/{uid}/blocked_users/*
            val blockedSnaps = runCatching { userDoc.collection("blocked_users").get().await() }.getOrNull()
            if (blockedSnaps != null && !blockedSnaps.isEmpty) {
                val docsWithAvatar = blockedSnaps.documents.filter { it.contains("avatarBase64") }
                docsWithAvatar.chunked(400).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { doc ->
                        batch.update(doc.reference, mapOf("avatarBase64" to FieldValue.delete()))
                    }
                    runCatching {
                        batch.commit().await()
                        purgedItems += chunk.size
                    }
                }
            }

            Result.success(purgedItems)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- SERVER-PERSISTED USER CONTACTS (users/{uid}/friends) ---

    fun observeFriends(userId: String): Flow<List<FriendRecord>> = flow {
        require(userId.isNotBlank())
        val path = "users/$userId/friends"
        emitAll(
            db.collection("users")
                .document(userId)
                .collection("friends")
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { doc ->
                        val parsed = doc.toObject(
                            FriendRecord::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: return@mapNotNull null
                        val resolvedUid = parsed.friendUid.ifBlank { doc.id }
                        if (resolvedUid.isBlank() || resolvedUid == userId) {
                            null
                        } else {
                            parsed.copy(id = resolvedUid, friendUid = resolvedUid)
                        }
                    }.sortedBy { it.friendName.lowercase() }
                }
                .catch { error -> logFlowError(error, userId, path); throw error }
        )
    }

    suspend fun upsertFriend(friend: FriendRecord): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val targetUid = friend.friendUid.trim()
        if (targetUid.isBlank() || targetUid == uid) {
            return Result.failure(IllegalArgumentException("Invalid contact ID."))
        }
        val cleanHandle = friend.friendHandle.trim().uppercase()
            .takeIf { it.matches(ANY_HANDLE_REGEX) } ?: ""
        val cleanName = friend.friendName.trim().take(60)
            .ifBlank { cleanHandle.ifBlank { "Chat" } }
        val cleanNickname = friend.customNickname?.trim()?.take(60)
        val docRef = db.collection("users").document(uid).collection("friends").document(targetUid)
        return try {
            val existing = docRef.get().await()
            if (existing.exists()) {
                val updates = buildMap<String, Any> {
                    if (cleanHandle.isNotBlank()) put("friendHandle", cleanHandle)
                    put("friendName", cleanName)
                    if (!cleanNickname.isNullOrBlank()) put("customNickname", cleanNickname)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updates).await()
            } else {
                val payload = buildMap<String, Any> {
                    put("friendUid", targetUid)
                    put("friendHandle", cleanHandle)
                    put("friendName", cleanName)
                    if (!cleanNickname.isNullOrBlank()) put("customNickname", cleanNickname)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun upsertFriendsBatch(friends: List<FriendRecord>): Result<Int> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val valid = friends
            .filter { it.friendUid.isNotBlank() && it.friendUid != uid }
            .distinctBy { it.friendUid }
        if (valid.isEmpty()) return Result.success(0)
        val collectionRef = db.collection("users").document(uid).collection("friends")
        return try {
            val existingDocs = collectionRef.get().await().documents.associateBy { it.id }
            var writtenCount = 0
            valid.chunked(400).forEach { chunk ->
                val batch = db.batch()
                var batchOps = 0
                chunk.forEach { friend ->
                    val targetUid = friend.friendUid.trim()
                    val cleanHandle = friend.friendHandle.trim().uppercase()
                        .takeIf { it.matches(ANY_HANDLE_REGEX) } ?: ""
                    val cleanName = friend.friendName.trim().take(60)
                        .ifBlank { cleanHandle.ifBlank { "Chat" } }
                    val cleanNickname = friend.customNickname?.trim()?.take(60).orEmpty()
                    val docRef = collectionRef.document(targetUid)
                    val existing = existingDocs[targetUid]
                    if (existing == null || !existing.exists()) {
                        val payload = buildMap<String, Any> {
                            put("friendUid", targetUid)
                            put("friendHandle", cleanHandle)
                            put("friendName", cleanName)
                            if (cleanNickname.isNotEmpty()) put("customNickname", cleanNickname)
                            put("createdAt", FieldValue.serverTimestamp())
                            put("updatedAt", FieldValue.serverTimestamp())
                        }
                        batch.set(docRef, payload)
                        batchOps++
                    } else {
                        val serverNickname = existing.getString("customNickname").orEmpty()
                        val serverHandle = existing.getString("friendHandle").orEmpty()
                        val updates = buildMap<String, Any> {
                            if (serverNickname.isBlank() && cleanNickname.isNotEmpty()) {
                                put("customNickname", cleanNickname)
                            }
                            if (serverHandle.isBlank() && cleanHandle.isNotEmpty()) {
                                put("friendHandle", cleanHandle)
                            }
                        }
                        if (updates.isNotEmpty()) {
                            batch.update(docRef, updates + ("updatedAt" to FieldValue.serverTimestamp()))
                            batchOps++
                        }
                    }
                }
                if (batchOps > 0) {
                    batch.commit().await()
                    writtenCount += batchOps
                }
            }
            Result.success(writtenCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "users/$uid/friends")
            Result.failure(e)
        }
    }

    suspend fun renameFriend(friendUid: String, newNickname: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val targetUid = friendUid.trim()
        if (targetUid.isBlank()) return Result.failure(IllegalArgumentException("Invalid contact ID."))
        val cleanNickname = newNickname.trim().take(60)
        val docRef = db.collection("users").document(uid).collection("friends").document(targetUid)
        return try {
            docRef.update(
                mapOf(
                    "customNickname" to cleanNickname,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateFriendHandle(friendUid: String, newHandle: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val targetUid = friendUid.trim()
        val normalizedHandle = newHandle.trim().uppercase()
        if (targetUid.isBlank() || !normalizedHandle.matches(ANY_HANDLE_REGEX)) {
            return Result.success(Unit)
        }
        val docRef = db.collection("users").document(uid).collection("friends").document(targetUid)
        return try {
            docRef.update(
                mapOf(
                    "friendHandle" to normalizedHandle,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun removeFriends(friendUids: Collection<String>): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val validUids = friendUids.map { it.trim() }.filter { it.isNotBlank() && it != uid }.distinct()
        if (validUids.isEmpty()) return Result.success(Unit)
        val collectionRef = db.collection("users").document(uid).collection("friends")
        return try {
            validUids.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { targetUid ->
                    batch.delete(collectionRef.document(targetUid))
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "users/$uid/friends")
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
        val trimmed = rawHandle.trim().uppercase()
        val normalized = if (trimmed.matches(PREFIXED_EIGHT_DIGITS_REGEX)) {
            trimmed.removePrefix("ID-")
        } else {
            trimmed
        }
        if (!normalized.matches(ANY_HANDLE_REGEX)) {
            return Result.failure(IllegalArgumentException("Enter a valid 8-digit ID like 12345678."))
        }
        return try {
            requireUserId()
            val primarySnap = db.collection("user_directory").document(normalized).get().await()
            if (primarySnap.exists()) {
                return Result.success(
                    primarySnap.toObject(
                        UserDirectoryEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                )
            }
            // Fallback for peers who haven't opened the app yet to finish ID- prefix removal
            if (normalized.matches(HANDLE_REGEX)) {
                val legacyPrefixed = "ID-$normalized"
                val fallbackSnap = runCatching {
                    db.collection("user_directory").document(legacyPrefixed).get().await()
                }.getOrNull()
                if (fallbackSnap != null && fallbackSnap.exists()) {
                    return Result.success(
                        fallbackSnap.toObject(
                            UserDirectoryEntry::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    )
                }
                if (normalized == RESERVED_NEW_HANDLE) {
                    val reservedOld = runCatching {
                        db.collection("user_directory").document(RESERVED_LEGACY_HANDLE).get().await()
                    }.getOrNull()
                    if (reservedOld != null && reservedOld.exists()) {
                        return Result.success(
                            reservedOld.toObject(
                                UserDirectoryEntry::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                            )
                        )
                    }
                }
            } else if (normalized in RESERVED_LEGACY_HANDLES) {
                // Reverse fallback: searching legacy ID-E6DP7X after owner upgraded to 00000000
                val upgradedReserved = runCatching {
                    db.collection("user_directory").document(RESERVED_NEW_HANDLE).get().await()
                }.getOrNull()
                if (upgradedReserved != null && upgradedReserved.exists()) {
                    return Result.success(
                        upgradedReserved.toObject(
                            UserDirectoryEntry::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    )
                }
            }
            Result.success(null)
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
            require(myProfile.handle.matches(ANY_HANDLE_REGEX)) { "Profile ID not ready yet." }
            val normalizedTargetHandle = target.handle.ifBlank { target.id }.trim().uppercase()
            require(normalizedTargetHandle.matches(ANY_HANDLE_REGEX)) { "Target user ID is invalid." }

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

            val myNormalizedHandle = myProfile.handle.trim().uppercase()
            val myCleanName = myProfile.displayName.trim().take(60).ifBlank { "MediaChat User" }
            val targetCleanName = target.displayName.trim().take(60).ifBlank { "Chat" }
            val requestRef = db.collection("friend_requests").document(requestId)
            if (existingOutgoing.exists()) {
                // Resending a previously rejected/accepted request: update handles/names and preserve createdAt
                requestRef.update(
                    mapOf(
                        "fromHandle" to myNormalizedHandle,
                        "fromName" to myCleanName,
                        "toHandle" to normalizedTargetHandle,
                        "toName" to targetCleanName,
                        "status" to "PENDING",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                val payload = mapOf(
                    "fromUid" to uid,
                    "fromHandle" to myNormalizedHandle,
                    "fromName" to myCleanName,
                    "toUid" to target.uid,
                    "toHandle" to normalizedTargetHandle,
                    "toName" to targetCleanName,
                    "status" to "PENDING",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                requestRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "friend_requests/$requestId")
            Result.failure(e)
        }
    }

    suspend fun acceptFriendRequest(request: FriendRequest): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val requestId = request.id
        return try {
            require(request.toUid == uid) { "Only the recipient can accept this request." }
            require(request.status == "PENDING") { "Request is no longer pending." }
            require(request.fromUid.isNotBlank() && request.fromUid != uid) { "Invalid sender ID." }

            val cleanHandle = request.fromHandle.trim().uppercase()
                .takeIf { it.matches(ANY_HANDLE_REGEX) } ?: ""
            val cleanName = request.fromName.trim().take(60)
                .ifBlank { cleanHandle.ifBlank { "Chat" } }
            val friendRef = db.collection("users")
                .document(uid)
                .collection("friends")
                .document(request.fromUid)
            val existingFriend = runCatching { friendRef.get().await() }.getOrNull()

            val batch = db.batch()
            batch.update(
                db.collection("friend_requests").document(requestId),
                mapOf(
                    "status" to "ACCEPTED",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (existingFriend != null && existingFriend.exists()) {
                val updates = buildMap<String, Any> {
                    if (cleanHandle.isNotBlank()) put("friendHandle", cleanHandle)
                    put("friendName", cleanName)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                batch.update(friendRef, updates)
            } else {
                batch.set(
                    friendRef,
                    mapOf(
                        "friendUid" to request.fromUid,
                        "friendHandle" to cleanHandle,
                        "friendName" to cleanName,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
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

    suspend fun blockUsers(targets: List<FriendRecord>): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val valid = targets.filter { it.friendUid.isNotBlank() && it.friendUid != uid }
            .distinctBy { it.friendUid }
        if (valid.isEmpty()) return Result.success(Unit)
        return try {
            val nowMs = System.currentTimeMillis()
            val batch = db.batch()
            valid.forEach { friend ->
                val cleanHandle = friend.friendHandle.trim().uppercase().takeIf { it.matches(ANY_HANDLE_REGEX) } ?: ""
                val cleanName = friend.friendName.trim().take(60).ifBlank { cleanHandle.ifBlank { "User" } }
                val blockRef = db.collection("users")
                    .document(uid)
                    .collection("blocked_users")
                    .document(friend.friendUid)
                val payload = mapOf(
                    "blockedUid" to friend.friendUid,
                    "blockedHandle" to cleanHandle,
                    "blockedName" to cleanName,
                    "blockedAtMillis" to nowMs,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                batch.set(blockRef, payload)
                batch.delete(
                    db.collection("users")
                        .document(uid)
                        .collection("friends")
                        .document(friend.friendUid)
                )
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

            // Delete user-owned subcollections (including any legacy tasks/projects/friends)
            val subCollections = listOf(
                "tasks", "projects", "friends", "blocked_users", "chat_reads",
                "vault_config", "chat_keys", "fcm_tokens", "call_media_settings", "account_preferences"
            )
            for (sub in subCollections) {
                val snaps = runCatching { userDoc.collection(sub).get().await() }.getOrNull()
                snaps?.documents?.chunked(400)?.forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    runCatching { batch.commit().await() }
                }
            }

            // Delete presence, directory handle, and user profile doc
            runCatching { db.collection("user_presence").document(uid).delete().await() }
            if (!handle.isNullOrBlank() && handle.matches(ANY_HANDLE_REGEX)) {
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
                put("senderName", myProfile.displayName.take(60).ifBlank { "MediaChat User" })
                put("senderHandle", myProfile.handle)
                put("recipientUid", friend.friendUid)
                put("recipientName", friend.friendName.take(60).ifBlank { "Chat" })
                if (friend.friendHandle.matches(ANY_HANDLE_REGEX)) {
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
                    "deletedByName" to deleterName.trim().take(60).ifBlank { "MediaChat User" },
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
        encryptedMediaChunks: List<String> = emptyList(),
        updateChatSummary: Boolean = true
    ): Result<String> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val chatId = ChatCryptoManager.computeChatId(uid, friend.friendUid)
        val chatDocRef = db.collection("friend_chats").document(chatId)
        val msgRef = chatDocRef.collection("messages").document()
        val nowMs = System.currentTimeMillis()
        val cleanName = myProfile.displayName.take(60).ifBlank { "MediaChat User" }
        val participants = listOf(uid, friend.friendUid).sorted()

        return try {
            require(ciphertextB64.length in 16..750_000) { "Encrypted message length out of bounds." }
            require(encryptedMediaChunks.size <= MediaAttachmentHelper.MAX_CHUNK_COUNT) {
                "Attachment exceeds the 50 MB sharing limit."
            }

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
                if (attachmentDurationSec > 0) put("attachmentDurationSec", attachmentDurationSec.coerceAtLeast(0))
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

            val batch = db.batch()
            batch.set(msgRef, msgPayload)
            if (updateChatSummary) {
                val summaryPayload = mapOf(
                    "chatId" to chatId,
                    "participants" to participants,
                    "lastMessageSenderUid" to uid,
                    "lastMessageSenderName" to cleanName,
                    "lastMessageAtMillis" to nowMs,
                    "lastMessageType" to messageType.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                batch.set(chatDocRef, summaryPayload, com.google.firebase.firestore.SetOptions.merge())
            }
            batch.commit().await()
            Result.success(msgRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, msgRef.path)
            Result.failure(e)
        }
    }

    /**
     * Memory-safe streaming variant for chunked encrypted attachments below 50 MB.
     * Invokes [streamChunks] which writes each encrypted chunk directly to Firestore without
     * retaining all Base64 chunks simultaneously in memory.
     */
    suspend fun sendEncryptedMessageStreaming(
        myProfile: UserProfile,
        friend: FriendRecord,
        ciphertextB64: String,
        encryptionMode: String,
        messageType: ChatMessageType,
        attachmentName: String?,
        attachmentMimeType: String?,
        attachmentSizeBytes: Long,
        attachmentDurationSec: Int,
        expectedChunkCount: Int,
        streamChunks: suspend (uploadChunk: suspend (index: Int, ciphertext: String) -> Unit) -> Int
    ): Result<String> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val chatId = ChatCryptoManager.computeChatId(uid, friend.friendUid)
        val chatDocRef = db.collection("friend_chats").document(chatId)
        val msgRef = chatDocRef.collection("messages").document()
        val nowMs = System.currentTimeMillis()
        val cleanName = myProfile.displayName.take(60).ifBlank { "MediaChat User" }
        val participants = listOf(uid, friend.friendUid).sorted()

        return try {
            require(ciphertextB64.length in 16..750_000) { "Encrypted message length out of bounds." }
            require(attachmentSizeBytes < ServerStorageQuotaManager.MAX_CHAT_MEDIA_BYTES) {
                "File exceeds the 50 MB limit for cloud sharing."
            }
            require(expectedChunkCount in 1..MediaAttachmentHelper.MAX_CHUNK_COUNT) {
                "Attachment exceeds the 50 MB sharing limit."
            }

            val uploadedCount = streamChunks { idx, chunkCipher ->
                val chunkPayload = mapOf(
                    "chunkIndex" to idx,
                    "senderUid" to uid,
                    "participants" to participants,
                    "ciphertext" to chunkCipher,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                msgRef.collection("chunks").document("chunk_$idx").set(chunkPayload).await()
            }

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
                if (attachmentDurationSec > 0) put("attachmentDurationSec", attachmentDurationSec.coerceAtLeast(0))
                if (uploadedCount > 0) put("attachmentChunkCount", uploadedCount)
                put("deletedForEveryone", false)
                put("createdAt", FieldValue.serverTimestamp())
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
            batch.set(chatDocRef, summaryPayload, com.google.firebase.firestore.SetOptions.merge())
            batch.commit().await()
            Result.success(msgRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, msgRef.path)
            Result.failure(e)
        }
    }

    /**
     * Permanently deletes a delivered text message, downloaded media attachment, or 5h-expired
     * pending message along with all of its encrypted chunk documents from Firestore.
     */
    suspend fun deleteMessageAndChunks(
        chatId: String,
        messageId: String,
        currentUserId: String
    ): Result<Unit> {
        if (chatId.isBlank() || messageId.isBlank()) return Result.success(Unit)
        return try {
            requireUserId()
            val msgRef = db.collection("friend_chats")
                .document(chatId)
                .collection("messages")
                .document(messageId)

            val chunksSnap = runCatching {
                msgRef.collection("chunks")
                    .whereArrayContains("participants", currentUserId)
                    .get()
                    .await()
            }.getOrNull()

            if (chunksSnap != null && !chunksSnap.isEmpty) {
                chunksSnap.documents.chunked(200).forEach { chunkGroup ->
                    val batch = db.batch()
                    chunkGroup.forEach { batch.delete(it.reference) }
                    runCatching { batch.commit().await() }
                }
            }
            msgRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Updates the current user's delivered/read receipt timestamps on friend_chats/{chatId}
     * so the sender immediately sees authentic WhatsApp double grey (delivered) and blue (read) ticks
     * even after the message document itself has been purged from the server relay.
     */
    suspend fun updateChatDeliveryAndReadReceipts(
        chatId: String,
        peerUid: String,
        deliveredAtMillis: Long? = null,
        readAtMillis: Long? = null
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        if (chatId.isBlank() || peerUid.isBlank()) return Result.success(Unit)
        val chatDocRef = db.collection("friend_chats").document(chatId)
        return try {
            val snap = chatDocRef.get().await()
            if (!snap.exists()) return Result.success(Unit)
            val participants = listOf(uid, peerUid).sorted()
            val isUid0 = participants[0] == uid
            val deliveredKey = if (isUid0) "uid0DeliveredAtMillis" else "uid1DeliveredAtMillis"
            val readKey = if (isUid0) "uid0ReadAtMillis" else "uid1ReadAtMillis"

            val existingDelivered = (snap.get(deliveredKey) as? Number)?.toLong() ?: 0L
            val existingRead = (snap.get(readKey) as? Number)?.toLong() ?: 0L

            val nextDelivered = if (deliveredAtMillis != null && deliveredAtMillis > existingDelivered) deliveredAtMillis else null
            val nextRead = if (readAtMillis != null && readAtMillis > existingRead) readAtMillis else null
            if (nextDelivered == null && nextRead == null) return Result.success(Unit)

            val updates = buildMap<String, Any> {
                put("participants", participants)
                if (nextDelivered != null) put(deliveredKey, nextDelivered)
                if (nextRead != null) {
                    put(readKey, nextRead)
                    if (nextRead > existingDelivered && (nextDelivered == null || nextRead > nextDelivered)) {
                        put(deliveredKey, nextRead)
                    }
                }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            chatDocRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Purges any pending undownloaded media messages older than 5 hours across the given chats,
     * and returns the count of still-pending undownloaded media items sent by [senderUid].
     */
    suspend fun cleanupExpiredAndCountPendingMedia(
        chatIds: List<String>,
        senderUid: String
    ): PendingChatMediaCounts {
        val now = System.currentTimeMillis()
        var pendingImages = 0
        var pendingVideos = 0
        var pendingDocs = 0

        for (chatId in chatIds.distinct()) {
            if (chatId.isBlank()) continue
            val snap = runCatching {
                db.collection("friend_chats")
                    .document(chatId)
                    .collection("messages")
                    .whereArrayContains("participants", senderUid)
                    .get()
                    .await()
            }.getOrNull() ?: continue

            for (doc in snap.documents) {
                val msg = doc.toObject(
                    EncryptedChatMessage::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ) ?: continue
                if (msg.deletedForEveryone) continue
                val type = ChatMessageType.fromRaw(msg.messageType)
                if (type == ChatMessageType.TEXT) continue

                val createdMs = (msg.createdAt?.seconds ?: (now / 1000L)) * 1000L
                val ageMs = now - createdMs
                if (ageMs >= ServerStorageQuotaManager.CHAT_PENDING_EXPIRY_MILLIS) {
                    runCatching { deleteMessageAndChunks(chatId, doc.id, senderUid) }
                    continue
                }
                if (msg.senderUid == senderUid) {
                    when (type) {
                        ChatMessageType.IMAGE -> pendingImages++
                        ChatMessageType.VIDEO -> pendingVideos++
                        ChatMessageType.DOCUMENT -> pendingDocs++
                        else -> Unit
                    }
                }
            }
        }
        return PendingChatMediaCounts(
            images = pendingImages,
            videos = pendingVideos,
            documents = pendingDocs
        )
    }

    /**
     * Fetches currently pending server messages for a chat (used for background delivery + deletion).
     */
    suspend fun fetchPendingMessagesForChat(
        chatId: String,
        currentUserId: String
    ): List<EncryptedChatMessage> {
        if (chatId.isBlank() || currentUserId.isBlank()) return emptyList()
        return runCatching {
            db.collection("friend_chats")
                .document(chatId)
                .collection("messages")
                .whereArrayContains("participants", currentUserId)
                .get()
                .await()
                .toObjects(
                    EncryptedChatMessage::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
        }.getOrElse { emptyList() }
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

    suspend fun fetchLatestEncryptedMessage(
        chatId: String,
        currentUserId: String
    ): EncryptedChatMessage? {
        if (chatId.isBlank() || currentUserId.isBlank()) return null
        return try {
            val snap = db.collection("friend_chats")
                .document(chatId)
                .collection("messages")
                .whereArrayContains("participants", currentUserId)
                .get()
                .await()
            snap.toObjects(
                EncryptedChatMessage::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
                .filter { currentUserId !in it.deletedForUids }
                .maxByOrNull { it.createdAt?.seconds ?: 0L }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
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

    fun observeAcceptedOutgoingRequests(userId: String): Flow<List<FriendRequest>> = flow {
        require(userId.isNotBlank())
        val path = "friend_requests"
        emitAll(
            db.collection("friend_requests")
                .whereEqualTo("fromUid", userId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(FriendRequest::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .filter { it.status == "ACCEPTED" }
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
        mediaDurationSec: Int = 0,
        mediaSizeBytes: Long = 0L
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanText = text.trim()
        val cleanEmoji = moodEmoji.trim().take(64)
        val docRef = db.collection("friend_statuses").document()
        return try {
            if (mediaType == StatusMediaType.TEXT) {
                require(cleanText.length in 1..5000) { "Status must be 1 to 5000 characters." }
            } else {
                require(cleanText.length <= 5000) { "Caption must be 5000 characters or less." }
                require(!inlineMediaBase64.isNullOrBlank() || mediaChunksBase64.isNotEmpty()) {
                    "Please attach media for this status."
                }
                require(mediaChunksBase64.size <= MediaAttachmentHelper.MAX_STATUS_CHUNK_COUNT) {
                    "Status media exceeds the server storage limit."
                }
            }
            require(myProfile.handle.matches(ANY_HANDLE_REGEX)) { "Profile ID not ready yet." }

            val viewers = resolveAuthoritativeViewerUids(uid, friendUids)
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
                put("authorName", myProfile.displayName.take(60).ifBlank { "MediaChat User" })
                put("authorHandle", myProfile.handle)
                put("viewerUids", viewers)
                put("text", cleanText)
                put("bgColorKey", bgColor.name)
                put("moodEmoji", cleanEmoji)
                put("mediaType", mediaType.name)
                if (!mediaMimeType.isNullOrBlank()) put("mediaMimeType", mediaMimeType.take(120))
                if (!inlineMediaBase64.isNullOrBlank()) put("mediaBase64", inlineMediaBase64)
                if (!thumbnailBase64.isNullOrBlank()) put("thumbnailBase64", thumbnailBase64)
                if (mediaDurationSec > 0) put("mediaDurationSec", mediaDurationSec.coerceAtLeast(0))
                if (mediaSizeBytes > 0L) put("mediaSizeBytes", mediaSizeBytes.coerceAtMost(ServerStorageQuotaManager.MAX_STATUS_VIDEO_COMBINED_BYTES))
                if (mediaChunksBase64.isNotEmpty()) put("mediaChunkCount", mediaChunksBase64.size)
                put("expiresAtMillis", expiresAtMillis)
                put("createdAt", FieldValue.serverTimestamp())
            }
            // Write immediately to Firestore; avoid hanging the UI indefinitely if local cache already accepted it
            withTimeoutOrNull(15_000L) {
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun postStatusStreaming(
        myProfile: UserProfile,
        friendUids: List<String>,
        text: String,
        bgColor: StatusBgColor,
        moodEmoji: String,
        mediaType: StatusMediaType,
        mediaMimeType: String?,
        thumbnailBase64: String?,
        mediaDurationSec: Int,
        mediaSizeBytes: Long = 0L,
        expectedChunkCount: Int,
        streamChunks: suspend (uploadChunk: suspend (index: Int, dataBase64: String) -> Unit) -> Int
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanText = text.trim()
        val cleanEmoji = moodEmoji.trim().take(64)
        val docRef = db.collection("friend_statuses").document()
        return try {
            require(cleanText.length <= 5000) { "Caption must be 5000 characters or less." }
            require(expectedChunkCount in 1..MediaAttachmentHelper.MAX_STATUS_CHUNK_COUNT) {
                "Status media exceeds the server storage limit."
            }
            require(myProfile.handle.matches(ANY_HANDLE_REGEX)) { "Profile ID not ready yet." }

            val viewers = resolveAuthoritativeViewerUids(uid, friendUids)
            val expiresAtMillis = System.currentTimeMillis() + 24L * 60L * 60L * 1000L

            val pendingBatch = mutableListOf<Pair<Int, String>>()
            val uploadedCount = withContext(Dispatchers.IO) {
                val total = streamChunks { idx, chunkB64 ->
                    pendingBatch.add(idx to chunkB64)
                    if (pendingBatch.size >= 4) {
                        val batchCopy = pendingBatch.toList()
                        pendingBatch.clear()
                        coroutineScope {
                            batchCopy.map { (cIdx, cData) ->
                                async {
                                    docRef.collection("chunks").document("chunk_$cIdx").set(
                                        mapOf(
                                            "chunkIndex" to cIdx,
                                            "authorUid" to uid,
                                            "viewerUids" to viewers,
                                            "dataBase64" to cData,
                                            "createdAt" to FieldValue.serverTimestamp()
                                        )
                                    ).await()
                                }
                            }.awaitAll()
                        }
                    }
                }
                if (pendingBatch.isNotEmpty()) {
                    val batchCopy = pendingBatch.toList()
                    pendingBatch.clear()
                    coroutineScope {
                        batchCopy.map { (cIdx, cData) ->
                            async {
                                docRef.collection("chunks").document("chunk_$cIdx").set(
                                    mapOf(
                                        "chunkIndex" to cIdx,
                                        "authorUid" to uid,
                                        "viewerUids" to viewers,
                                        "dataBase64" to cData,
                                        "createdAt" to FieldValue.serverTimestamp()
                                    )
                                ).await()
                            }
                        }.awaitAll()
                    }
                }
                total
            }

            val payload = buildMap<String, Any> {
                put("authorUid", uid)
                put("authorName", myProfile.displayName.take(60).ifBlank { "MediaChat User" })
                put("authorHandle", myProfile.handle)
                put("viewerUids", viewers)
                put("text", cleanText)
                put("bgColorKey", bgColor.name)
                put("moodEmoji", cleanEmoji)
                put("mediaType", mediaType.name)
                if (!mediaMimeType.isNullOrBlank()) put("mediaMimeType", mediaMimeType.take(120))
                if (!thumbnailBase64.isNullOrBlank()) put("thumbnailBase64", thumbnailBase64)
                if (mediaDurationSec > 0) put("mediaDurationSec", mediaDurationSec.coerceAtLeast(0))
                if (mediaSizeBytes > 0L) put("mediaSizeBytes", mediaSizeBytes.coerceAtMost(ServerStorageQuotaManager.MAX_STATUS_VIDEO_COMBINED_BYTES))
                if (uploadedCount > 0) put("mediaChunkCount", uploadedCount)
                put("expiresAtMillis", expiresAtMillis)
                put("createdAt", FieldValue.serverTimestamp())
            }
            withTimeoutOrNull(15_000L) {
                docRef.set(payload).await()
            }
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

    /**
     * Builds the deduplicated viewer UIDs list from the local accepted friend list.
     */
    private fun resolveAuthoritativeViewerUids(
        authorUid: String,
        cachedFriendUids: List<String>
    ): List<String> {
        return (listOf(authorUid) + cachedFriendUids)
            .filter { it.isNotBlank() }
            .distinct()
            .take(100)
    }

    /**
     * Ensures all of the current user's active (non-expired) 24-hour statuses and their
     * media chunks include every current friend in `viewerUids`. This guarantees newly
     * accepted friends and previously-synced friends immediately see active statuses.
     */
    suspend fun syncActiveStatusViewers(
        authorUid: String,
        friendUids: List<String>
    ) {
        if (authorUid.isBlank()) return
        val uid = auth.currentUser?.uid ?: return
        if (uid != authorUid) return
        val targetViewers = resolveAuthoritativeViewerUids(authorUid, friendUids)
        val targetSet = targetViewers.toSet()
        runCatching {
            val now = System.currentTimeMillis()
            val snap = db.collection("friend_statuses")
                .whereArrayContains("viewerUids", authorUid)
                .get()
                .await()
            for (doc in snap.documents) {
                val status = doc.toObject(FriendStatus::class.java) ?: continue
                if (status.authorUid != authorUid) continue
                if (status.expiresAtMillis <= now) continue
                val existingSet = status.viewerUids.toSet()
                if (existingSet != targetSet) {
                    runCatching {
                        doc.reference.update("viewerUids", targetViewers).await()
                    }
                    if (status.mediaChunkCount > 0) {
                        runCatching {
                            val chunksSnap = doc.reference.collection("chunks")
                                .whereArrayContains("viewerUids", authorUid)
                                .get()
                                .await()
                            chunksSnap.documents.forEach { chunkDoc ->
                                runCatching {
                                    chunkDoc.reference.update("viewerUids", targetViewers).await()
                                }
                            }
                        }
                    }
                }
            }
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
            val cleanHandle = viewerHandle.trim().uppercase().takeIf { it.matches(ANY_HANDLE_REGEX) } ?: ""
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
            val cleanHandle = viewerHandle.trim().uppercase().takeIf { it.matches(ANY_HANDLE_REGEX) } ?: ""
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
            val normalizedCallerHandle = myProfile.handle.trim().uppercase()
            require(normalizedCallerHandle.matches(ANY_HANDLE_REGEX)) { "Profile ID not ready yet." }
            val normalizedCalleeHandle = friend.friendHandle.trim().uppercase()
                .takeIf { it.matches(ANY_HANDLE_REGEX) }
                .orEmpty()
            val payload = mapOf(
                "callerUid" to uid,
                "callerName" to myProfile.displayName.take(60).ifBlank { "MediaChat User" },
                "callerHandle" to normalizedCallerHandle,
                "calleeUid" to friend.friendUid,
                "calleeName" to friend.friendName.take(60).ifBlank { "Chat" },
                "calleeHandle" to normalizedCalleeHandle,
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
                        .sortedWith(
                            compareBy<CallSignal>(
                                { it.createdAt?.seconds ?: Long.MAX_VALUE },
                                { it.createdAt?.nanoseconds ?: Int.MAX_VALUE },
                                {
                                    when (it.signalType.uppercase()) {
                                        "OFFER" -> 0
                                        "ANSWER" -> 1
                                        else -> 2
                                    }
                                }
                            )
                        )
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
            val normalizedResolution = if (resolution == CallVideoResolution.AUTO) {
                CallVideoResolution.MEDIUM.name
            } else {
                resolution.name
            }
            val payload = mapOf<String, Any>(
                "callId" to callId,
                "senderUid" to uid,
                "participants" to listOf(uid, peerUid),
                "frameBase64" to frameBase64.take(88_000),
                "resolution" to normalizedResolution,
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
                            put("talkDurationSec", talkDurationSec.coerceAtLeast(0))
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

    fun observeCallMediaSettings(currentUserId: String): Flow<CallMediaSettingsRecord?> = flow {
        require(currentUserId.isNotBlank())
        val path = "users/$currentUserId/call_media_settings/primary"
        emitAll(
            db.collection("users")
                .document(currentUserId)
                .collection("call_media_settings")
                .document("primary")
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) null
                    else snap.toObject(
                        CallMediaSettingsRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    suspend fun saveCallMediaSettings(
        videoResolution: CallVideoResolution,
        communicationPreferences: CommunicationPreferences,
        callLowDataMode: Boolean,
        autoDownloadWifi: String,
        autoDownloadMobile: String
    ): Result<Unit> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val path = "users/$uid/call_media_settings/primary"
        return try {
            val safeWifi = when (autoDownloadWifi.uppercase()) {
                "ALL", "PHOTOS_ONLY", "NEVER" -> autoDownloadWifi.uppercase()
                else -> "ALL"
            }
            val safeMobile = when (autoDownloadMobile.uppercase()) {
                "ALL", "PHOTOS_ONLY", "NEVER" -> autoDownloadMobile.uppercase()
                else -> "PHOTOS_ONLY"
            }
            val payload = hashMapOf<String, Any>(
                "videoResolution" to videoResolution.name,
                "noiseCancellationDefault" to communicationPreferences.noiseCancellationDefault,
                "startAudioOnSpeaker" to communicationPreferences.startAudioOnSpeaker,
                "allowIncomingCalls" to communicationPreferences.allowIncomingCalls,
                "vibrateOnIncomingCall" to communicationPreferences.vibrateOnIncomingCall,
                "silenceUnknownCallers" to communicationPreferences.silenceUnknownCallers,
                "mediaShareQuality" to communicationPreferences.mediaShareQuality.name,
                "autoCompressVideos" to communicationPreferences.autoCompressVideos,
                "preserveOriginalFilenames" to communicationPreferences.preserveOriginalFilenames,
                "callLowDataMode" to callLowDataMode,
                "autoDownloadWifi" to safeWifi,
                "autoDownloadMobile" to safeMobile,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("users")
                .document(uid)
                .collection("call_media_settings")
                .document("primary")
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeAccountPreferences(currentUserId: String): Flow<AccountPreferencesRecord?> = flow {
        require(currentUserId.isNotBlank())
        val path = "users/$currentUserId/account_preferences/primary"
        emitAll(
            db.collection("users")
                .document(currentUserId)
                .collection("account_preferences")
                .document("primary")
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) null
                    else snap.toObject(
                        AccountPreferencesRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error -> logFlowError(error, currentUserId, path); throw error }
        )
    }

    suspend fun saveAccountPreferences(
        profileVisibility: String,
        readReceiptsEnabled: Boolean,
        vaultAutoLockTimeout: String
    ): Result<Unit> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val path = "users/$uid/account_preferences/primary"
        return try {
            val safeVisibility = when (profileVisibility.uppercase()) {
                "EVERYONE", "MUTUAL_FRIENDS", "SELECTED_FRIENDS" -> profileVisibility.uppercase()
                else -> "EVERYONE"
            }
            val safeVaultTimeout = when (vaultAutoLockTimeout.uppercase()) {
                "THIRTY_SEC", "ONE_MIN", "TWO_MIN", "FIVE_MIN" -> vaultAutoLockTimeout.uppercase()
                else -> "ONE_MIN"
            }
            val payload = hashMapOf<String, Any>(
                "profileVisibility" to safeVisibility,
                "readReceiptsEnabled" to readReceiptsEnabled,
                "vaultAutoLockTimeout" to safeVaultTimeout,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("users")
                .document(uid)
                .collection("account_preferences")
                .document("primary")
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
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

    private suspend fun allocateUniqueEightDigitHandle(
        uid: String,
        preferredHandle: String? = null
    ): String? {
        if (!preferredHandle.isNullOrBlank() && preferredHandle.matches(HANDLE_REGEX)) {
            val prefSnap = runCatching {
                db.collection("user_directory").document(preferredHandle).get().await()
            }.getOrNull()
            if (prefSnap != null && (!prefSnap.exists() || prefSnap.getString("uid") == uid)) {
                return preferredHandle
            }
        }
        repeat(10) {
            val candidate = generateRandomHandle()
            val dirSnap = runCatching {
                db.collection("user_directory").document(candidate).get().await()
            }.getOrNull()
            if (dirSnap != null && !dirSnap.exists()) {
                return candidate
            }
        }
        return null
    }

    /**
     * Generates a random pure 8-digit numeric ID (`XXXXXXXX`) that NEVER starts with '0'
     * (first digit 1..9, remaining 7 digits 0..9). Reserved `00000000` is only assigned
     * during migration of legacy handle `ID-E6DP7X` / `ID-00000000`.
     */
    private fun generateRandomHandle(): String {
        val sb = StringBuilder(8)
        sb.append(1 + secureRandom.nextInt(9)) // First digit: 1..9 (never starts with 0)
        repeat(7) {
            sb.append(secureRandom.nextInt(10)) // Remaining digits: 0..9 (0 allowed in between)
        }
        return sb.toString()
    }

    companion object {
        const val DELETED_FOR_EVERYONE_SENTINEL = "DELETED_FOR_EVERYONE"
        const val RESERVED_LEGACY_HANDLE = "ID-E6DP7X"
        const val RESERVED_NEW_HANDLE = "00000000"
        private val RESERVED_LEGACY_HANDLES = setOf("ID-E6DP7X", "ID-00000000")
        private val HANDLE_REGEX = Regex("^[0-9]{8}$")
        private val PREFIXED_EIGHT_DIGITS_REGEX = Regex("^ID-[0-9]{8}$")
        private val LEGACY_HANDLE_REGEX = Regex("^(ID-[0-9]{8}|ID-[A-Z0-9]{6})$")
        private val ANY_HANDLE_REGEX = Regex("^([0-9]{8}|ID-[0-9]{8}|ID-[A-Z0-9]{6})$")
    }
}

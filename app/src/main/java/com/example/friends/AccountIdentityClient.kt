package com.example.friends

import androidx.annotation.Keep
import com.example.data.OperationType
import com.example.data.handleFirestoreError
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom
import java.util.Locale

/**
 * Universal account ID validation and lookup candidate normalization.
 *
 * Rules:
 * - Canonical account IDs are pure 8-digit numeric strings across the complete range
 *   "00000000"-"99999999", always stored and compared as strings preserving leading zeros.
 * - Legacy formats ("ID-XXXXXX", "ID-XXXXXXXX") are accepted ONLY for backward-compatible
 *   exact lookup, temporary alias resolution, and one-time controlled migration.
 * - Contains ZERO hardcoded personal account IDs or special-case exceptions.
 */
object AccountIdentityValidator {
    val EIGHT_DIGIT_ID_REGEX = Regex("^[0-9]{8}$")
    val PREFIXED_EIGHT_DIGITS_REGEX = Regex("^ID-[0-9]{8}$")
    val LEGACY_HANDLE_REGEX = Regex("^(ID-[0-9]{8}|ID-[A-Z0-9]{6})$")
    val ANY_HANDLE_REGEX = Regex("^([0-9]{8}|ID-[0-9]{8}|ID-[A-Z0-9]{6})$")

    fun isValidAccountId(value: String?): Boolean =
        !value.isNullOrBlank() && EIGHT_DIGIT_ID_REGEX.matches(value.trim())

    fun isValidLegacyHandle(value: String?): Boolean =
        !value.isNullOrBlank() && LEGACY_HANDLE_REGEX.matches(value.trim().uppercase(Locale.US))

    fun isValidLookupHandle(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val normalized = value.trim().uppercase(Locale.US)
        return ANY_HANDLE_REGEX.matches(normalized)
    }

    /**
     * Produces ordered exact-lookup candidates for a user-supplied query string,
     * preserving leading zeros and supporting both canonical 8-digit IDs and
     * legacy/alias formats generically without any hardcoded personal IDs.
     */
    fun normalizeLookupCandidates(rawInput: String): List<String> {
        val trimmed = rawInput.trim().uppercase(Locale.US)
        if (!ANY_HANDLE_REGEX.matches(trimmed)) return emptyList()
        return when {
            EIGHT_DIGIT_ID_REGEX.matches(trimmed) -> listOf(trimmed, "ID-$trimmed")
            PREFIXED_EIGHT_DIGITS_REGEX.matches(trimmed) -> {
                val stripped = trimmed.removePrefix("ID-")
                listOf(stripped, trimmed)
            }
            else -> listOf(trimmed)
        }
    }
}

/**
 * Cryptographically secure generator for random 8-digit numeric account IDs
 * across the complete range "00000000"-"99999999" (leading zeros preserved).
 */
fun interface AccountIdGenerator {
    fun nextAccountId(): String
}

class SecureRandomAccountIdGenerator(
    private val random: SecureRandom = SecureRandom()
) : AccountIdGenerator {
    override fun nextAccountId(): String {
        val value = random.nextInt(100_000_000)
        return String.format(Locale.US, "%08d", value)
    }
}

class AccountIdCollisionExhaustedException(
    attempts: Int
) : IllegalStateException("Unable to allocate a unique 8-digit account ID after $attempts attempts.")

@Keep
@IgnoreExtraProperties
data class AccountIdAlias(
    @DocumentId val id: String = "",
    val aliasId: String = "",
    val uid: String = "",
    val currentHandle: String = "",
    val expiresAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun isActive(nowMillis: Long = System.currentTimeMillis()): Boolean =
        expiresAtMillis <= 0L || expiresAtMillis > nowMillis
}

data class StoredUserProfileRecord(
    val profile: UserProfile,
    val hasLegacyAvatar: Boolean = false,
    val hasLegacyTheme: Boolean = false
)

/**
 * Atomic Firestore transaction operations for 1-to-1 Account ID reservation,
 * in-place missing-directory repair, and one-time legacy handle migration.
 *
 * All reads inside a transaction MUST precede all writes.
 */
interface AccountIdentityTransaction {
    fun getUserProfile(uid: String): StoredUserProfileRecord?
    fun getDirectoryEntry(handle: String): UserDirectoryEntry?
    fun aliasExists(aliasId: String): Boolean

    fun createUserProfile(
        uid: String,
        handle: String,
        displayName: String,
        chatPublicKey: String?,
        showOnlineStatus: Boolean
    )

    fun migrateLegacyUserProfile(
        uid: String,
        newHandle: String,
        displayName: String,
        chatPublicKey: String?,
        stripLegacyAvatar: Boolean,
        stripLegacyTheme: Boolean
    )

    fun createDirectoryEntry(
        uid: String,
        handle: String,
        displayName: String,
        chatPublicKey: String?,
        preservedCreatedAt: Timestamp? = null
    )

    fun deleteDirectoryEntry(handle: String)

    fun createLegacyAlias(
        aliasId: String,
        uid: String,
        currentHandle: String,
        expiresAtMillis: Long
    )
}

/**
 * Storage boundary for atomic Firestore transactions, server-authoritative profile reads,
 * mutable profile/directory synchronization, and exact-ID / generic-alias lookups.
 */
interface AccountIdentityStore {
    suspend fun fetchUserProfileFromServer(uid: String): StoredUserProfileRecord?
    suspend fun fetchUserProfileFromCache(uid: String): StoredUserProfileRecord?
    suspend fun updateMutableProfileFields(
        uid: String,
        handle: String,
        displayName: String?,
        chatPublicKey: String?,
        stripLegacyAvatar: Boolean,
        stripLegacyTheme: Boolean
    )
    suspend fun getDirectoryEntry(handle: String): UserDirectoryEntry?
    suspend fun getAliasEntry(aliasId: String): AccountIdAlias?
    suspend fun <T> runAtomicTransaction(block: (AccountIdentityTransaction) -> T): T
}

private class FirestoreAccountIdentityTransaction(
    private val db: FirebaseFirestore,
    private val tx: Transaction
) : AccountIdentityTransaction {

    override fun getUserProfile(uid: String): StoredUserProfileRecord? {
        val snap = tx.get(db.collection("users").document(uid))
        return snap.toStoredProfileRecord()
    }

    override fun getDirectoryEntry(handle: String): UserDirectoryEntry? {
        val snap = tx.get(db.collection("user_directory").document(handle))
        if (!snap.exists()) return null
        return snap.toObject(
            UserDirectoryEntry::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
        )
    }

    override fun aliasExists(aliasId: String): Boolean {
        val snap = tx.get(db.collection("account_id_aliases").document(aliasId))
        return snap.exists()
    }

    override fun createUserProfile(
        uid: String,
        handle: String,
        displayName: String,
        chatPublicKey: String?,
        showOnlineStatus: Boolean
    ) {
        val now = FieldValue.serverTimestamp()
        val payload = buildMap<String, Any> {
            put("userId", uid)
            put("handle", handle)
            put("displayName", displayName)
            if (!chatPublicKey.isNullOrBlank()) put("chatPublicKey", chatPublicKey)
            put("showOnlineStatus", showOnlineStatus)
            put("createdAt", now)
            put("updatedAt", now)
        }
        tx.set(db.collection("users").document(uid), payload)
    }

    override fun migrateLegacyUserProfile(
        uid: String,
        newHandle: String,
        displayName: String,
        chatPublicKey: String?,
        stripLegacyAvatar: Boolean,
        stripLegacyTheme: Boolean
    ) {
        val updates = buildMap<String, Any> {
            put("handle", newHandle)
            put("displayName", displayName)
            if (!chatPublicKey.isNullOrBlank()) put("chatPublicKey", chatPublicKey)
            if (stripLegacyAvatar) put("avatarBase64", FieldValue.delete())
            if (stripLegacyTheme) put("themeAccent", FieldValue.delete())
            put("updatedAt", FieldValue.serverTimestamp())
        }
        tx.update(db.collection("users").document(uid), updates)
    }

    override fun createDirectoryEntry(
        uid: String,
        handle: String,
        displayName: String,
        chatPublicKey: String?,
        preservedCreatedAt: Timestamp?
    ) {
        val now = FieldValue.serverTimestamp()
        val payload = buildMap<String, Any> {
            put("uid", uid)
            put("handle", handle)
            put("displayName", displayName)
            if (!chatPublicKey.isNullOrBlank()) put("chatPublicKey", chatPublicKey)
            put("createdAt", preservedCreatedAt ?: now)
            put("updatedAt", now)
        }
        tx.set(db.collection("user_directory").document(handle), payload)
    }

    override fun deleteDirectoryEntry(handle: String) {
        tx.delete(db.collection("user_directory").document(handle))
    }

    override fun createLegacyAlias(
        aliasId: String,
        uid: String,
        currentHandle: String,
        expiresAtMillis: Long
    ) {
        val payload = mapOf(
            "aliasId" to aliasId,
            "uid" to uid,
            "currentHandle" to currentHandle,
            "expiresAtMillis" to expiresAtMillis,
            "createdAt" to FieldValue.serverTimestamp()
        )
        tx.set(db.collection("account_id_aliases").document(aliasId), payload)
    }
}

class FirestoreAccountIdentityStore(
    private val db: FirebaseFirestore
) : AccountIdentityStore {

    override suspend fun fetchUserProfileFromServer(uid: String): StoredUserProfileRecord? {
        val snap = db.collection("users").document(uid).get(Source.SERVER).await()
        return snap.toStoredProfileRecord()
    }

    override suspend fun fetchUserProfileFromCache(uid: String): StoredUserProfileRecord? {
        val snap = db.collection("users").document(uid).get(Source.CACHE).await()
        return snap.toStoredProfileRecord()
    }

    override suspend fun updateMutableProfileFields(
        uid: String,
        handle: String,
        displayName: String?,
        chatPublicKey: String?,
        stripLegacyAvatar: Boolean,
        stripLegacyTheme: Boolean
    ) {
        val now = FieldValue.serverTimestamp()
        val userUpdates = buildMap<String, Any> {
            if (!displayName.isNullOrBlank()) put("displayName", displayName)
            if (!chatPublicKey.isNullOrBlank()) put("chatPublicKey", chatPublicKey)
            if (stripLegacyAvatar) put("avatarBase64", FieldValue.delete())
            if (stripLegacyTheme) put("themeAccent", FieldValue.delete())
            put("updatedAt", now)
        }

        val dirUpdates = buildMap<String, Any> {
            if (!displayName.isNullOrBlank()) put("displayName", displayName)
            if (!chatPublicKey.isNullOrBlank()) put("chatPublicKey", chatPublicKey)
            if (stripLegacyAvatar) put("avatarBase64", FieldValue.delete())
            put("updatedAt", now)
        }

        val hasUserChanges = userUpdates.size > 1
        val hasDirChanges = dirUpdates.size > 1 && AccountIdentityValidator.isValidLookupHandle(handle)
        if (!hasUserChanges && !hasDirChanges) return

        val dirSnap = if (hasDirChanges) {
            runCatching { db.collection("user_directory").document(handle).get(Source.SERVER).await() }.getOrNull()
        } else {
            null
        }
        val canUpdateDir = hasDirChanges &&
            dirSnap != null &&
            dirSnap.exists() &&
            dirSnap.getString("uid") == uid

        if (hasUserChanges && canUpdateDir) {
            val batch = db.batch()
            batch.update(db.collection("users").document(uid), userUpdates)
            batch.update(db.collection("user_directory").document(handle), dirUpdates)
            batch.commit().await()
        } else if (hasUserChanges) {
            db.collection("users").document(uid).update(userUpdates).await()
        } else if (canUpdateDir) {
            db.collection("user_directory").document(handle).update(dirUpdates).await()
        }
    }

    override suspend fun getDirectoryEntry(handle: String): UserDirectoryEntry? {
        val snap = db.collection("user_directory").document(handle).get().await()
        if (!snap.exists()) return null
        return snap.toObject(
            UserDirectoryEntry::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
        )
    }

    override suspend fun getAliasEntry(aliasId: String): AccountIdAlias? {
        val snap = db.collection("account_id_aliases").document(aliasId).get().await()
        if (!snap.exists()) return null
        return snap.toObject(
            AccountIdAlias::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
        )
    }

    override suspend fun <T> runAtomicTransaction(block: (AccountIdentityTransaction) -> T): T {
        return db.runTransaction { tx ->
            block(FirestoreAccountIdentityTransaction(db, tx))
        }.await()
    }
}

private fun DocumentSnapshot.toStoredProfileRecord(): StoredUserProfileRecord? {
    if (!exists()) return null
    val profile = toObject(
        UserProfile::class.java,
        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
    ) ?: return null
    return StoredUserProfileRecord(
        profile = profile,
        hasLegacyAvatar = contains("avatarBase64"),
        hasLegacyTheme = contains("themeAccent")
    )
}

/**
 * Coordinates atomic Firestore-transaction Account ID allocation (Spark-plan native),
 * normal-login identity preservation, in-place directory repair, in-flight deduplication,
 * controlled one-time legacy handle migration, and generic alias-aware exact-ID lookup.
 */
class AccountIdentityCoordinator(
    private val store: AccountIdentityStore,
    private val idGenerator: AccountIdGenerator = SecureRandomAccountIdGenerator(),
    private val maxCollisionRetries: Int = DEFAULT_MAX_COLLISION_RETRIES,
    private val aliasTtlMillis: Long = DEFAULT_ALIAS_TTL_MILLIS,
    private val nowMillisProvider: () -> Long = { System.currentTimeMillis() },
    private val errorLogger: (Exception, OperationType, String) -> Unit = { e, op, path ->
        handleFirestoreError(e, op, path)
    }
) {
    private val inFlightMutex = Mutex()
    private val inFlightEnsures = mutableMapOf<String, CompletableDeferred<Result<UserProfile>>>()

    private sealed interface TransactionOutcome {
        data class Resolved(val profile: UserProfile) : TransactionOutcome
        data object Collision : TransactionOutcome
    }

    /**
     * Ensures the authenticated UID has a confirmed 8-digit numeric account ID.
     *
     * Guarantees:
     * - Deduplicates simultaneous calls for the same UID so duplicate transactions never race.
     * - Reads users/{uid} from Source.SERVER so local cache inconsistencies NEVER regenerate an ID.
     * - Existing valid 8-digit numeric IDs ("00000000"-"99999999") are NEVER regenerated during login;
     *   if their user_directory/{handle} doc is missing, it is repaired in-place with the exact same ID.
     * - First-time registration and unmigrated legacy accounts reserve a cryptographically random
     *   8-digit numeric ID atomically via Firestore transactions + hardened security rules, with
     *   bounded retries on collisions.
     */
    suspend fun ensureUserProfile(
        uid: String,
        displayNameHint: String?,
        chatPublicKeyB64: String?
    ): Result<UserProfile> {
        if (uid.isBlank()) {
            return Result.failure(IllegalStateException("Not signed in"))
        }

        val (deferred, isLeader) = inFlightMutex.withLock {
            val existing = inFlightEnsures[uid]
            if (existing != null) {
                existing to false
            } else {
                val created = CompletableDeferred<Result<UserProfile>>()
                inFlightEnsures[uid] = created
                created to true
            }
        }

        if (!isLeader) {
            return deferred.await()
        }

        return try {
            val result = executeEnsureUserProfile(uid, displayNameHint, chatPublicKeyB64)
            deferred.complete(result)
            result
        } catch (e: CancellationException) {
            deferred.cancel(e)
            throw e
        } catch (e: Exception) {
            val failure = Result.failure<UserProfile>(e)
            deferred.complete(failure)
            failure
        } finally {
            inFlightMutex.withLock {
                if (inFlightEnsures[uid] === deferred) {
                    inFlightEnsures.remove(uid)
                }
            }
        }
    }

    private suspend fun executeEnsureUserProfile(
        uid: String,
        displayNameHint: String?,
        chatPublicKeyB64: String?
    ): Result<UserProfile> {
        val cleanHintName = sanitizeDisplayName(displayNameHint)
        val cleanChatKey = sanitizeChatPublicKey(chatPublicKeyB64)

        return try {
            val serverLookup = runCatching { store.fetchUserProfileFromServer(uid) }
            if (serverLookup.isFailure) {
                val err = serverLookup.exceptionOrNull()
                if (err is CancellationException) throw err
                // Offline/network error: ONLY return a cached valid 8-digit profile; NEVER allocate offline.
                val cached = runCatching { store.fetchUserProfileFromCache(uid) }.getOrNull()
                if (cached != null && AccountIdentityValidator.isValidAccountId(cached.profile.handle)) {
                    return Result.success(
                        cached.profile.copy(
                            id = uid,
                            userId = uid,
                            handle = cached.profile.handle.trim()
                        )
                    )
                }
                val networkException = (err as? Exception)
                    ?: IllegalStateException("Network unavailable. Connect to the internet to complete account setup.")
                errorLogger(networkException, OperationType.GET, "users/$uid")
                return Result.failure(networkException)
            }

            val existingRecord = serverLookup.getOrNull()
            if (existingRecord != null) {
                val existing = existingRecord.profile
                val currentHandle = existing.handle.trim()
                if (AccountIdentityValidator.isValidAccountId(currentHandle)) {
                    // Normal login with valid 8-digit numeric ID: NEVER regenerate.
                    return Result.success(
                        preserveAndSyncExistingAccount(
                            uid = uid,
                            existingRecord = existingRecord,
                            currentHandle = currentHandle,
                            fallbackDisplayName = cleanHintName,
                            incomingChatKey = cleanChatKey
                        )
                    )
                }
            }

            // First-time registration (no server users/{uid}) OR unmigrated legacy handle ->
            // atomically allocate a unique random 8-digit ID via Firestore Transaction with collision retries.
            val allocatedProfile = allocateOrMigrateAtomically(
                uid = uid,
                fallbackDisplayName = cleanHintName,
                incomingChatKey = cleanChatKey
            )
            Result.success(allocatedProfile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorLogger(e, OperationType.WRITE, "users/$uid")
            Result.failure(e)
        }
    }

    private suspend fun preserveAndSyncExistingAccount(
        uid: String,
        existingRecord: StoredUserProfileRecord,
        currentHandle: String,
        fallbackDisplayName: String,
        incomingChatKey: String?
    ): UserProfile {
        val existing = existingRecord.profile
        val resolvedName = existing.displayName.trim().ifBlank { fallbackDisplayName }.take(60)
        val resolvedKey = incomingChatKey ?: sanitizeChatPublicKey(existing.chatPublicKey)

        // Best-effort check of user_directory/{currentHandle} to repair missing entry or keep fields synced
        // WITHOUT ever rotating or regenerating the existing valid 8-digit account ID.
        val dirEntryResult = runCatching { store.getDirectoryEntry(currentHandle) }
        val existingDir = dirEntryResult.getOrNull()

        if (dirEntryResult.isSuccess && existingDir == null) {
            runCatching {
                store.runAtomicTransaction { tx ->
                    val txUser = tx.getUserProfile(uid) ?: return@runAtomicTransaction
                    if (txUser.profile.handle.trim() != currentHandle) return@runAtomicTransaction
                    if (tx.getDirectoryEntry(currentHandle) != null) return@runAtomicTransaction
                    if (tx.aliasExists(currentHandle)) return@runAtomicTransaction
                    tx.createDirectoryEntry(
                        uid = uid,
                        handle = currentHandle,
                        displayName = resolvedName,
                        chatPublicKey = resolvedKey,
                        preservedCreatedAt = txUser.profile.createdAt
                    )
                }
            }
        }

        val needsNameFix = existing.displayName.isBlank()
        val needsKeySync = !resolvedKey.isNullOrBlank() && existing.chatPublicKey != resolvedKey
        val needsDirSync = existingDir != null && existingDir.uid == uid && (
            existingDir.displayName != resolvedName ||
                (!resolvedKey.isNullOrBlank() && existingDir.chatPublicKey != resolvedKey)
            )

        if (needsNameFix || needsKeySync || needsDirSync || existingRecord.hasLegacyAvatar || existingRecord.hasLegacyTheme) {
            runCatching {
                store.updateMutableProfileFields(
                    uid = uid,
                    handle = currentHandle,
                    displayName = if (needsNameFix || needsDirSync) resolvedName else null,
                    chatPublicKey = if (needsKeySync || needsDirSync) resolvedKey else null,
                    stripLegacyAvatar = existingRecord.hasLegacyAvatar,
                    stripLegacyTheme = existingRecord.hasLegacyTheme
                )
            }
        }

        return existing.copy(
            id = uid,
            userId = uid,
            handle = currentHandle,
            displayName = resolvedName,
            chatPublicKey = resolvedKey
        )
    }

    private suspend fun allocateOrMigrateAtomically(
        uid: String,
        fallbackDisplayName: String,
        incomingChatKey: String?
    ): UserProfile {
        require(maxCollisionRetries >= 1) { "maxCollisionRetries must be >= 1" }

        for (attempt in 1..maxCollisionRetries) {
            val candidateId = idGenerator.nextAccountId().trim()
            if (!AccountIdentityValidator.isValidAccountId(candidateId)) {
                throw IllegalStateException("Generated account ID failed 8-digit numeric validation.")
            }

            val outcome = try {
                store.runAtomicTransaction { tx ->
                    // 1. ALL READS FIRST (Firestore transaction invariant)
                    val txUser = tx.getUserProfile(uid)

                    if (txUser != null) {
                        val currentHandle = txUser.profile.handle.trim()
                        val resolvedName = txUser.profile.displayName.trim().ifBlank { fallbackDisplayName }.take(60)
                        val resolvedKey = incomingChatKey ?: sanitizeChatPublicKey(txUser.profile.chatPublicKey)

                        // Another device/request for the same UID already completed valid 8-digit registration ->
                        // preserve it untouched and repair directory in-place if missing.
                        if (AccountIdentityValidator.isValidAccountId(currentHandle)) {
                            val existingDir = tx.getDirectoryEntry(currentHandle)
                            val aliasBlocking = if (existingDir == null) tx.aliasExists(currentHandle) else false
                            if (existingDir == null && !aliasBlocking) {
                                tx.createDirectoryEntry(
                                    uid = uid,
                                    handle = currentHandle,
                                    displayName = resolvedName,
                                    chatPublicKey = resolvedKey,
                                    preservedCreatedAt = txUser.profile.createdAt
                                )
                            }
                            return@runAtomicTransaction TransactionOutcome.Resolved(
                                txUser.profile.copy(
                                    id = uid,
                                    userId = uid,
                                    handle = currentHandle,
                                    displayName = resolvedName,
                                    chatPublicKey = resolvedKey
                                )
                            )
                        }

                        // Controlled one-time migration ONLY for recognized legacy handles (ID-XXXXXX / ID-XXXXXXXX)
                        if (!AccountIdentityValidator.isValidLegacyHandle(currentHandle)) {
                            throw IllegalStateException(
                                "Account has an unrecognized handle format and cannot be migrated automatically."
                            )
                        }

                        val normalizedOldHandle = currentHandle.uppercase(Locale.US)
                        val candDir = tx.getDirectoryEntry(candidateId)
                        val candAliasExists = tx.aliasExists(candidateId)
                        val oldDir = tx.getDirectoryEntry(normalizedOldHandle)
                        val oldAliasExists = tx.aliasExists(normalizedOldHandle)

                        if (candDir != null || candAliasExists) {
                            return@runAtomicTransaction TransactionOutcome.Collision
                        }

                        // 2. ALL WRITES AFTER READS
                        tx.createDirectoryEntry(
                            uid = uid,
                            handle = candidateId,
                            displayName = resolvedName,
                            chatPublicKey = resolvedKey,
                            preservedCreatedAt = txUser.profile.createdAt
                        )
                        if (oldDir != null && oldDir.uid == uid) {
                            tx.deleteDirectoryEntry(normalizedOldHandle)
                        }
                        if (!oldAliasExists) {
                            tx.createLegacyAlias(
                                aliasId = normalizedOldHandle,
                                uid = uid,
                                currentHandle = candidateId,
                                expiresAtMillis = nowMillisProvider() + aliasTtlMillis
                            )
                        }
                        tx.migrateLegacyUserProfile(
                            uid = uid,
                            newHandle = candidateId,
                            displayName = resolvedName,
                            chatPublicKey = resolvedKey,
                            stripLegacyAvatar = txUser.hasLegacyAvatar,
                            stripLegacyTheme = txUser.hasLegacyTheme
                        )

                        return@runAtomicTransaction TransactionOutcome.Resolved(
                            txUser.profile.copy(
                                id = uid,
                                userId = uid,
                                handle = candidateId,
                                displayName = resolvedName,
                                chatPublicKey = resolvedKey
                            )
                        )
                    }

                    // Brand-new account registration: check both user_directory/{candidateId} and account_id_aliases/{candidateId}
                    val candDir = tx.getDirectoryEntry(candidateId)
                    val candAliasExists = tx.aliasExists(candidateId)
                    if (candDir != null || candAliasExists) {
                        return@runAtomicTransaction TransactionOutcome.Collision
                    }

                    // Atomic 1-to-1 write of user_directory/{candidateId} + users/{uid}
                    tx.createDirectoryEntry(
                        uid = uid,
                        handle = candidateId,
                        displayName = fallbackDisplayName,
                        chatPublicKey = incomingChatKey
                    )
                    tx.createUserProfile(
                        uid = uid,
                        handle = candidateId,
                        displayName = fallbackDisplayName,
                        chatPublicKey = incomingChatKey,
                        showOnlineStatus = true
                    )

                    TransactionOutcome.Resolved(
                        UserProfile(
                            id = uid,
                            userId = uid,
                            handle = candidateId,
                            displayName = fallbackDisplayName,
                            chatPublicKey = incomingChatKey,
                            showOnlineStatus = true
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FirebaseFirestoreException) {
                // Retry on concurrent transaction contention (ABORTED); surface other Firestore errors immediately.
                if (e.code == FirebaseFirestoreException.Code.ABORTED && attempt < maxCollisionRetries) {
                    TransactionOutcome.Collision
                } else {
                    throw e
                }
            }

            if (outcome is TransactionOutcome.Resolved) {
                return outcome.profile
            }
        }

        throw AccountIdCollisionExhaustedException(maxCollisionRetries)
    }

    /**
     * Exact-ID lookup supporting all 8-digit numeric IDs (preserving leading zeros) and
     * generic temporary compatibility aliases (`account_id_aliases/{aliasId}`), with
     * zero hardcoded personal account exceptions.
     */
    suspend fun lookupUserByHandle(rawHandle: String): Result<UserDirectoryEntry?> {
        val candidates = AccountIdentityValidator.normalizeLookupCandidates(rawHandle)
        if (candidates.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter a valid 8-digit ID like 01234567."))
        }

        val primaryCandidate = candidates.first()
        return try {
            // 1. Direct lookup in user_directory/{handle}
            for (candidate in candidates) {
                val direct = store.getDirectoryEntry(candidate)
                if (direct != null && direct.uid.isNotBlank()) {
                    return Result.success(direct)
                }
            }

            // 2. Generic temporary compatibility alias lookup in account_id_aliases/{aliasId}
            val nowMillis = nowMillisProvider()
            for (candidate in candidates) {
                val alias = runCatching { store.getAliasEntry(candidate) }.getOrNull() ?: continue
                if (alias.uid.isBlank() ||
                    !AccountIdentityValidator.isValidAccountId(alias.currentHandle) ||
                    !alias.isActive(nowMillis)
                ) {
                    continue
                }
                val canonical = store.getDirectoryEntry(alias.currentHandle)
                if (canonical != null && canonical.uid == alias.uid) {
                    return Result.success(canonical)
                }
            }

            Result.success(null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorLogger(e, OperationType.GET, "user_directory/$primaryCandidate")
            Result.failure(e)
        }
    }

    private fun sanitizeDisplayName(value: String?): String {
        val clean = value?.trim()?.take(60).orEmpty()
        return clean.ifEmpty { "MediaChat User" }
    }

    private fun sanitizeChatPublicKey(value: String?): String? {
        val clean = value?.trim()?.take(512).orEmpty()
        return clean.ifEmpty { null }
    }

    companion object {
        const val DEFAULT_MAX_COLLISION_RETRIES = 25
        const val DEFAULT_ALIAS_TTL_MILLIS = 90L * 24L * 60L * 60L * 1000L
    }
}

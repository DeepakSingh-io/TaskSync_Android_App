package com.example.friends

import androidx.annotation.Keep
import com.example.data.OperationType
import com.example.data.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.functions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

/**
 * Universal account ID validation and lookup candidate normalization.
 *
 * Rules:
 * - Canonical account IDs are pure 8-digit numeric strings across the complete range
 *   "00000000"-"99999999", always stored and compared as strings preserving leading zeros.
 * - Legacy formats ("ID-XXXXXX", "ID-XXXXXXXX") are accepted ONLY for backward-compatible
 *   exact lookup and temporary alias resolution.
 * - Contains ZERO hardcoded personal account IDs or special-case exceptions.
 */
object AccountIdentityValidator {
    val EIGHT_DIGIT_ID_REGEX = Regex("^[0-9]{8}$")
    val PREFIXED_EIGHT_DIGITS_REGEX = Regex("^ID-[0-9]{8}$")
    val LEGACY_HANDLE_REGEX = Regex("^(ID-[0-9]{8}|ID-[A-Z0-9]{6})$")
    val ANY_HANDLE_REGEX = Regex("^([0-9]{8}|ID-[0-9]{8}|ID-[A-Z0-9]{6})$")

    fun isValidAccountId(value: String?): Boolean =
        !value.isNullOrBlank() && EIGHT_DIGIT_ID_REGEX.matches(value.trim())

    fun isValidLookupHandle(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val normalized = value.trim().uppercase()
        return ANY_HANDLE_REGEX.matches(normalized)
    }

    /**
     * Produces ordered exact-lookup candidates for a user-supplied query string,
     * preserving leading zeros and supporting both canonical 8-digit IDs and
     * legacy/alias formats generically without any hardcoded personal IDs.
     */
    fun normalizeLookupCandidates(rawInput: String): List<String> {
        val trimmed = rawInput.trim().uppercase()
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

data class AccountAllocationResult(
    val uid: String,
    val handle: String,
    val displayName: String,
    val chatPublicKey: String? = null,
    val showOnlineStatus: Boolean = true,
    val deletionScheduledAtMillis: Long? = null,
    val newlyAllocated: Boolean = false,
    val migratedFromHandle: String? = null
)

data class StoredUserProfileRecord(
    val profile: UserProfile,
    val hasLegacyAvatar: Boolean = false,
    val hasLegacyTheme: Boolean = false
)

/**
 * Server-side account ID allocation contract backed by Cloud Callable Function `allocateAccountId`.
 */
interface AccountIdAllocator {
    suspend fun allocateAccountId(
        displayNameHint: String?,
        chatPublicKey: String?
    ): Result<AccountAllocationResult>
}

class FirebaseAccountIdAllocator(
    private val functionsProvider: () -> FirebaseFunctions = { Firebase.functions }
) : AccountIdAllocator {

    override suspend fun allocateAccountId(
        displayNameHint: String?,
        chatPublicKey: String?
    ): Result<AccountAllocationResult> {
        return try {
            val payload = buildMap<String, Any> {
                displayNameHint?.trim()?.take(60)?.takeIf { it.isNotEmpty() }?.let {
                    put("displayNameHint", it)
                }
                chatPublicKey?.trim()?.take(512)?.takeIf { it.isNotEmpty() }?.let {
                    put("chatPublicKey", it)
                }
            }
            val callableResult = functionsProvider()
                .getHttpsCallable(CALLABLE_ALLOCATE_ACCOUNT_ID)
                .call(payload)
                .await()

            @Suppress("UNCHECKED_CAST")
            val data = callableResult.getData() as? Map<String, Any?>
                ?: return Result.failure(
                    IllegalStateException("Invalid response from allocateAccountId server function.")
                )

            val uid = (data["uid"] as? String)?.trim().orEmpty()
            val handle = (data["handle"] as? String)?.trim().orEmpty()
            if (uid.isBlank() || !AccountIdentityValidator.isValidAccountId(handle)) {
                return Result.failure(
                    IllegalStateException("Server returned an invalid 8-digit account ID.")
                )
            }

            val displayName = (data["displayName"] as? String)?.trim()?.take(60)
                ?.takeIf { it.isNotEmpty() } ?: "MediaChat User"
            val resolvedKey = (data["chatPublicKey"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val showOnline = (data["showOnlineStatus"] as? Boolean) ?: true
            val deletionAt = (data["deletionScheduledAtMillis"] as? Number)?.toLong()?.takeIf { it > 0L }
            val newlyAllocated = (data["newlyAllocated"] as? Boolean) ?: false
            val migratedFrom = (data["migratedFromHandle"] as? String)?.trim()?.takeIf { it.isNotEmpty() }

            Result.success(
                AccountAllocationResult(
                    uid = uid,
                    handle = handle,
                    displayName = displayName,
                    chatPublicKey = resolvedKey,
                    showOnlineStatus = showOnline,
                    deletionScheduledAtMillis = deletionAt,
                    newlyAllocated = newlyAllocated,
                    migratedFromHandle = migratedFrom
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        const val CALLABLE_ALLOCATE_ACCOUNT_ID = "allocateAccountId"
    }
}

/**
 * Storage boundary for reading profiles, updating mutable non-identity profile fields,
 * and performing exact-ID / generic-alias lookups.
 */
interface AccountIdentityStore {
    suspend fun fetchUserProfileFromServer(uid: String): StoredUserProfileRecord?
    suspend fun fetchUserProfileFromCache(uid: String): StoredUserProfileRecord?
    suspend fun updateMutableProfileFields(
        uid: String,
        displayName: String?,
        chatPublicKey: String?,
        stripLegacyAvatar: Boolean,
        stripLegacyTheme: Boolean
    )
    suspend fun getDirectoryEntry(handle: String): UserDirectoryEntry?
    suspend fun getAliasEntry(aliasId: String): AccountIdAlias?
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
        displayName: String?,
        chatPublicKey: String?,
        stripLegacyAvatar: Boolean,
        stripLegacyTheme: Boolean
    ) {
        val updates = buildMap<String, Any> {
            if (!displayName.isNullOrBlank()) put("displayName", displayName)
            if (!chatPublicKey.isNullOrBlank()) put("chatPublicKey", chatPublicKey)
            if (stripLegacyAvatar) put("avatarBase64", FieldValue.delete())
            if (stripLegacyTheme) put("themeAccent", FieldValue.delete())
            put("updatedAt", FieldValue.serverTimestamp())
        }
        if (updates.size <= 1) return
        db.collection("users").document(uid).update(updates).await()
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
}

/**
 * Coordinates server-confirmed account registration, normal-login identity preservation,
 * in-flight deduplication, and generic alias-aware exact-ID lookup.
 */
class AccountIdentityCoordinator(
    private val store: AccountIdentityStore,
    private val allocator: AccountIdAllocator,
    private val nowMillisProvider: () -> Long = { System.currentTimeMillis() },
    private val errorLogger: (Exception, OperationType, String) -> Unit = { e, op, path ->
        handleFirestoreError(e, op, path)
    }
) {
    private val inFlightMutex = Mutex()
    private val inFlightEnsures = mutableMapOf<String, CompletableDeferred<Result<UserProfile>>>()

    /**
     * Ensures the authenticated UID has a server-confirmed 8-digit numeric account ID.
     *
     * Guarantees:
     * - Deduplicates simultaneous calls for the same UID so duplicate registration requests never fire.
     * - Reads users/{uid} from Source.SERVER so local cache inconsistencies NEVER regenerate an ID.
     * - Existing valid 8-digit numeric IDs are preserved untouched without calling allocateAccountId.
     * - First-time registration and unmigrated legacy accounts delegate atomically to server-side
     *   allocateAccountId; Android never allocates or reserves account IDs independently.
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
                    // Normal login with valid 8-digit numeric ID: NEVER regenerate or call allocateAccountId.
                    val resolvedName = existing.displayName.trim().ifBlank {
                        displayNameHint?.trim()?.takeIf { it.isNotEmpty() } ?: "MediaChat User"
                    }.take(60)
                    val resolvedKey = chatPublicKeyB64?.trim()?.takeIf { it.isNotEmpty() }
                        ?: existing.chatPublicKey

                    val needsNameFix = existing.displayName.isBlank()
                    val needsKeySync = !resolvedKey.isNullOrBlank() && existing.chatPublicKey != resolvedKey
                    if (needsNameFix || needsKeySync || existingRecord.hasLegacyAvatar || existingRecord.hasLegacyTheme) {
                        runCatching {
                            store.updateMutableProfileFields(
                                uid = uid,
                                displayName = if (needsNameFix) resolvedName else null,
                                chatPublicKey = if (needsKeySync) resolvedKey else null,
                                stripLegacyAvatar = existingRecord.hasLegacyAvatar,
                                stripLegacyTheme = existingRecord.hasLegacyTheme
                            )
                        }
                    }

                    return Result.success(
                        existing.copy(
                            id = uid,
                            userId = uid,
                            handle = currentHandle,
                            displayName = resolvedName,
                            chatPublicKey = resolvedKey
                        )
                    )
                }
            }

            // First-time registration (no server users/{uid}) OR unmigrated legacy handle ->
            // delegate atomically to server-side allocateAccountId Cloud Callable Function.
            val allocation = allocator.allocateAccountId(
                displayNameHint = displayNameHint,
                chatPublicKey = chatPublicKeyB64
            ).getOrElse { err ->
                if (err is CancellationException) throw err
                val ex = (err as? Exception) ?: IllegalStateException(err.message ?: "Account ID allocation failed")
                errorLogger(ex, OperationType.WRITE, "functions/allocateAccountId")
                return Result.failure(ex)
            }

            if (allocation.uid != uid || !AccountIdentityValidator.isValidAccountId(allocation.handle)) {
                val ex = IllegalStateException("Server returned mismatched or invalid account identity.")
                errorLogger(ex, OperationType.WRITE, "functions/allocateAccountId")
                return Result.failure(ex)
            }

            Result.success(
                UserProfile(
                    id = uid,
                    userId = uid,
                    handle = allocation.handle,
                    displayName = allocation.displayName,
                    chatPublicKey = allocation.chatPublicKey ?: chatPublicKeyB64,
                    showOnlineStatus = allocation.showOnlineStatus,
                    deletionScheduledAtMillis = allocation.deletionScheduledAtMillis
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorLogger(e, OperationType.WRITE, "users/$uid")
            Result.failure(e)
        }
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
}

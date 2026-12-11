package com.example.friends

import com.example.BuildConfig
import com.example.data.OperationType
import com.example.data.handleFirestoreError
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Date

/**
 * Strict validation rules for TaskSync's 8-digit server-assigned Public User ID architecture.
 *
 * Architecture summary:
 * - Private ID: Firebase Authentication UID (internal only, never displayed as public ID).
 * - Public ID: Exactly 8 numeric digits ("00000000"-"99999999") stored as a string to preserve
 *   leading zeros, generated and persisted EXCLUSIVELY by trusted server-side backend logic.
 * - Legacy formats (ID-XXXXXX, ID-XXXXXXXX) and client-side ID generation are permanently removed.
 */
object AccountIdentityValidator {
    const val PUBLIC_ID_VERSION = 2
    val PUBLIC_ID_REGEX = Regex("^[0-9]{8}$")

    fun isValidPublicId(value: String?): Boolean =
        !value.isNullOrBlank() && PUBLIC_ID_REGEX.matches(value.trim())

    fun normalizePublicId(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        return if (PUBLIC_ID_REGEX.matches(trimmed)) trimmed else null
    }
}

class PublicIdServiceException(
    val httpStatus: Int,
    val errorCode: String,
    override val message: String,
    val retryAfterSeconds: Int? = null,
    cause: Throwable? = null
) : IOException(message, cause)

data class PublicIdRegistrationHints(
    val displayName: String? = null,
    val username: String? = null,
    val photoUrl: String? = null,
    val chatPublicKey: String? = null
)

/**
 * Abstraction for the trusted server-side Public ID backend (Firebase Cloud Functions v2).
 */
interface PublicIdServiceBackend {
    suspend fun registerOrEnsurePublicId(hints: PublicIdRegistrationHints): UserProfile
    suspend fun lookupUserByPublicId(publicId: String): UserDirectoryEntry?
    suspend fun deleteAccountIdentity()
}

/**
 * Read-only local cache reader used exclusively for offline fallback when a user already has
 * a verified server-assigned v2 8-digit Public ID cached on device. Never performs client writes.
 */
interface LocalProfileCacheReader {
    suspend fun getCachedOwnProfile(uid: String): UserProfile?
}

class FirestoreLocalProfileCacheReader(
    private val db: FirebaseFirestore
) : LocalProfileCacheReader {
    override suspend fun getCachedOwnProfile(uid: String): UserProfile? {
        val snap = runCatching {
            db.collection("users").document(uid).get(Source.CACHE).await()
        }.getOrNull() ?: return null
        if (!snap.exists()) return null
        val profile = snap.toObject(
            UserProfile::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
        ) ?: return null
        val resolvedUid = profile.uid.ifBlank { snap.id }
        return if (
            resolvedUid == uid &&
            profile.publicIdVersion >= AccountIdentityValidator.PUBLIC_ID_VERSION &&
            AccountIdentityValidator.isValidPublicId(profile.publicId)
        ) {
            profile.copy(id = resolvedUid, uid = resolvedUid)
        } else {
            null
        }
    }
}

/**
 * Direct Firestore atomic-transaction backend for 8-digit Public User IDs.
 *
 * Enforces uniqueness, leading-zero preservation, one-time migration of legacy accounts,
 * and strict immutability via paired Firestore transactions validated by `firestore.rules`
 * (`getAfter` cross-document checks between `users/{uid}` and `publicUserIds/{publicId}`).
 */
class FirestorePublicIdServiceBackend(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth
) : PublicIdServiceBackend {

    private class PublicIdCollisionException : Exception()

    private val secureRandom = SecureRandom()

    private fun generateRandom8DigitId(): String =
        secureRandom.nextInt(100_000_000).toString().padStart(8, '0')

    private fun deriveDisplayName(
        existing: String?,
        hint: String?,
        authName: String?,
        email: String?
    ): String {
        val emailLocal = email?.substringBefore('@')?.trim().orEmpty()
        return listOf(existing, hint, authName, emailLocal)
            .firstOrNull { !it.isNullOrBlank() }
            ?.trim()
            ?.take(60)
            ?.ifBlank { null }
            ?: "TaskSync User"
    }

    private fun deriveUsername(existing: String?, hint: String?, displayName: String): String {
        val raw = listOf(existing, hint, displayName)
            .firstOrNull { !it.isNullOrBlank() }
            ?.trim()
            .orEmpty()
        val clean = raw.lowercase().replace(Regex("[^a-z0-9._-]"), "").take(40)
        return clean.ifBlank { "user" }
    }

    override suspend fun registerOrEnsurePublicId(hints: PublicIdRegistrationHints): UserProfile {
        val currentUser = auth.currentUser
            ?: throw PublicIdServiceException(
                httpStatus = 401,
                errorCode = "UNAUTHENTICATED",
                message = "Please sign in to continue."
            )
        val uid = currentUser.uid
        val userRef = db.collection("users").document(uid)

        // Fast path: check if user already has a valid v2 8-digit publicId
        val existingSnap = userRef.get().await()
        if (existingSnap.exists()) {
            val existingPublicId = existingSnap.getString("publicId")?.trim().orEmpty()
            val existingVersion = (existingSnap.get("publicIdVersion") as? Number)?.toInt() ?: 1
            if (
                existingVersion >= AccountIdentityValidator.PUBLIC_ID_VERSION &&
                AccountIdentityValidator.isValidPublicId(existingPublicId)
            ) {
                val resolvedName = deriveDisplayName(
                    existing = existingSnap.getString("displayName"),
                    hint = hints.displayName,
                    authName = currentUser.displayName,
                    email = existingSnap.getString("email") ?: currentUser.email
                )
                val resolvedUsername = deriveUsername(
                    existing = existingSnap.getString("username"),
                    hint = hints.username,
                    displayName = resolvedName
                )
                val resolvedPhoto = existingSnap.getString("photoUrl")?.trim().orEmpty()
                    .ifBlank { hints.photoUrl?.trim().orEmpty() }
                    .ifBlank { currentUser.photoUrl?.toString().orEmpty() }
                    .take(2048)
                val existingChatKey = existingSnap.getString("chatPublicKey")?.trim()?.takeIf { it.isNotBlank() }
                val hintChatKey = hints.chatPublicKey?.trim()?.take(512)?.takeIf { it.isNotBlank() }
                val finalChatKey = hintChatKey ?: existingChatKey

                // Ensure publicUserIds/{existingPublicId} exists and stays synced
                val indexRef = db.collection("publicUserIds").document(existingPublicId)
                val indexSnap = runCatching { indexRef.get().await() }.getOrNull()
                if (indexSnap == null || !indexSnap.exists()) {
                    val indexPayload = buildMap<String, Any> {
                        put("uid", uid)
                        put("publicId", existingPublicId)
                        put("username", resolvedUsername)
                        put("displayName", resolvedName)
                        put("photoUrl", resolvedPhoto)
                        if (!finalChatKey.isNullOrBlank()) put("chatPublicKey", finalChatKey)
                        put("createdAt", FieldValue.serverTimestamp())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    runCatching { indexRef.set(indexPayload).await() }
                } else if (!finalChatKey.isNullOrBlank() && indexSnap.getString("chatPublicKey") != finalChatKey) {
                    runCatching {
                        indexRef.update(
                            mapOf(
                                "chatPublicKey" to finalChatKey,
                                "displayName" to resolvedName,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                }

                // Sync chatPublicKey onto users/{uid} if newly created or restored
                if (!finalChatKey.isNullOrBlank() && finalChatKey != existingChatKey) {
                    runCatching {
                        userRef.update(
                            mapOf(
                                "chatPublicKey" to finalChatKey,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                }

                return UserProfile(
                    id = uid,
                    uid = uid,
                    publicId = existingPublicId,
                    username = resolvedUsername,
                    displayName = resolvedName,
                    email = existingSnap.getString("email")?.trim().orEmpty().ifBlank { currentUser.email.orEmpty() },
                    photoUrl = resolvedPhoto,
                    publicIdVersion = existingVersion,
                    chatPublicKey = finalChatKey,
                    showOnlineStatus = existingSnap.getBoolean("showOnlineStatus") ?: true,
                    deletionScheduledAtMillis = (existingSnap.get("deletionScheduledAtMillis") as? Number)?.toLong(),
                    createdAt = existingSnap.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE),
                    updatedAt = existingSnap.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                )
            }
        }

        // Provisioning / one-time legacy migration path: atomically reserve unique 8-digit publicId
        val maxAttempts = 12
        for (attempt in 1..maxAttempts) {
            val candidatePublicId = generateRandom8DigitId()
            val indexRef = db.collection("publicUserIds").document(candidatePublicId)
            try {
                val assignedProfile = db.runTransaction { tx ->
                    val txUserSnap = tx.get(userRef)
                    if (txUserSnap.exists()) {
                        val currentId = txUserSnap.getString("publicId")?.trim().orEmpty()
                        val currentVer = (txUserSnap.get("publicIdVersion") as? Number)?.toInt() ?: 1
                        if (
                            currentVer >= AccountIdentityValidator.PUBLIC_ID_VERSION &&
                            AccountIdentityValidator.isValidPublicId(currentId)
                        ) {
                            return@runTransaction UserProfile(
                                id = uid,
                                uid = uid,
                                publicId = currentId,
                                username = txUserSnap.getString("username")?.trim().orEmpty(),
                                displayName = deriveDisplayName(
                                    existing = txUserSnap.getString("displayName"),
                                    hint = hints.displayName,
                                    authName = currentUser.displayName,
                                    email = txUserSnap.getString("email") ?: currentUser.email
                                ),
                                email = txUserSnap.getString("email")?.trim().orEmpty().ifBlank { currentUser.email.orEmpty() },
                                photoUrl = txUserSnap.getString("photoUrl")?.trim().orEmpty(),
                                publicIdVersion = currentVer,
                                chatPublicKey = hints.chatPublicKey?.trim()?.takeIf { it.isNotBlank() }
                                    ?: txUserSnap.getString("chatPublicKey")?.trim()?.takeIf { it.isNotBlank() },
                                showOnlineStatus = txUserSnap.getBoolean("showOnlineStatus") ?: true,
                                deletionScheduledAtMillis = (txUserSnap.get("deletionScheduledAtMillis") as? Number)?.toLong(),
                                createdAt = txUserSnap.getTimestamp("createdAt"),
                                updatedAt = txUserSnap.getTimestamp("updatedAt")
                            )
                        }
                    }

                    val txIndexSnap = tx.get(indexRef)
                    if (txIndexSnap.exists() && txIndexSnap.getString("uid") != uid) {
                        throw PublicIdCollisionException()
                    }

                    val resolvedEmail = txUserSnap.getString("email")?.trim().orEmpty()
                        .ifBlank { currentUser.email?.trim().orEmpty() }
                    val resolvedName = deriveDisplayName(
                        existing = txUserSnap.getString("displayName"),
                        hint = hints.displayName,
                        authName = currentUser.displayName,
                        email = resolvedEmail
                    )
                    val resolvedUsername = deriveUsername(
                        existing = txUserSnap.getString("username"),
                        hint = hints.username,
                        displayName = resolvedName
                    )
                    val resolvedPhoto = txUserSnap.getString("photoUrl")?.trim().orEmpty()
                        .ifBlank { hints.photoUrl?.trim().orEmpty() }
                        .ifBlank { currentUser.photoUrl?.toString().orEmpty() }
                        .take(2048)
                    val resolvedChatKey = hints.chatPublicKey?.trim()?.take(512)?.takeIf { it.isNotBlank() }
                        ?: txUserSnap.getString("chatPublicKey")?.trim()?.take(512)?.takeIf { it.isNotBlank() }
                    val showOnline = txUserSnap.getBoolean("showOnlineStatus") ?: true
                    val existingDeletion = (txUserSnap.get("deletionScheduledAtMillis") as? Number)?.toLong()
                    val existingCreatedAt = txUserSnap.getTimestamp("createdAt")

                    val publicIndexPayload = buildMap<String, Any> {
                        put("uid", uid)
                        put("publicId", candidatePublicId)
                        put("username", resolvedUsername)
                        put("displayName", resolvedName)
                        put("photoUrl", resolvedPhoto)
                        if (!resolvedChatKey.isNullOrBlank()) put("chatPublicKey", resolvedChatKey)
                        put("createdAt", FieldValue.serverTimestamp())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }

                    val userPayload = buildMap<String, Any> {
                        put("uid", uid)
                        put("publicId", candidatePublicId)
                        put("username", resolvedUsername)
                        put("displayName", resolvedName)
                        put("email", resolvedEmail)
                        put("photoUrl", resolvedPhoto)
                        put("publicIdVersion", AccountIdentityValidator.PUBLIC_ID_VERSION)
                        if (!resolvedChatKey.isNullOrBlank()) put("chatPublicKey", resolvedChatKey)
                        put("showOnlineStatus", showOnline)
                        if (existingDeletion != null && existingDeletion > 0L) {
                            put("deletionScheduledAtMillis", existingDeletion)
                        }
                        put("createdAt", existingCreatedAt ?: FieldValue.serverTimestamp())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }

                    tx.set(indexRef, publicIndexPayload)
                    tx.set(userRef, userPayload)

                    UserProfile(
                        id = uid,
                        uid = uid,
                        publicId = candidatePublicId,
                        username = resolvedUsername,
                        displayName = resolvedName,
                        email = resolvedEmail,
                        photoUrl = resolvedPhoto,
                        publicIdVersion = AccountIdentityValidator.PUBLIC_ID_VERSION,
                        chatPublicKey = resolvedChatKey,
                        showOnlineStatus = showOnline,
                        deletionScheduledAtMillis = existingDeletion,
                        createdAt = existingCreatedAt ?: Timestamp.now(),
                        updatedAt = Timestamp.now()
                    )
                }.await()

                return assignedProfile
            } catch (_: PublicIdCollisionException) {
                if (attempt == maxAttempts) {
                    throw PublicIdServiceException(
                        httpStatus = 409,
                        errorCode = "PUBLIC_ID_COLLISION",
                        message = "Could not allocate a unique 8-digit Profile ID. Please try again."
                    )
                }
            }
        }
        throw PublicIdServiceException(
            httpStatus = 500,
            errorCode = "ALLOCATION_FAILED",
            message = "Could not allocate your 8-digit Profile ID."
        )
    }

    override suspend fun lookupUserByPublicId(publicId: String): UserDirectoryEntry? {
        val normalized = AccountIdentityValidator.normalizePublicId(publicId) ?: return null
        val snap = db.collection("publicUserIds").document(normalized).get().await()
        if (!snap.exists()) return null
        val uid = snap.getString("uid")?.trim().orEmpty()
        if (uid.isBlank()) return null
        val storedPublicId = snap.getString("publicId")?.trim().orEmpty().ifBlank { normalized }
        if (!AccountIdentityValidator.isValidPublicId(storedPublicId)) return null
        return UserDirectoryEntry(
            id = storedPublicId,
            uid = uid,
            publicId = storedPublicId,
            username = snap.getString("username")?.trim().orEmpty(),
            displayName = snap.getString("displayName")?.trim().orEmpty().ifBlank { "TaskSync User" },
            photoUrl = snap.getString("photoUrl")?.trim().orEmpty(),
            chatPublicKey = snap.getString("chatPublicKey")?.trim()?.takeIf { it.isNotBlank() }
        )
    }

    override suspend fun deleteAccountIdentity() {
        val uid = auth.currentUser?.uid
            ?: throw PublicIdServiceException(
                httpStatus = 401,
                errorCode = "UNAUTHENTICATED",
                message = "Please sign in to continue."
            )
        val userRef = db.collection("users").document(uid)
        val userSnap = runCatching { userRef.get().await() }.getOrNull()
        val publicId = userSnap?.getString("publicId")?.trim().orEmpty()
        val batch = db.batch()
        if (AccountIdentityValidator.isValidPublicId(publicId)) {
            batch.delete(db.collection("publicUserIds").document(publicId))
        }
        batch.delete(db.collection("user_presence").document(uid))
        batch.delete(userRef)
        batch.commit().await()
    }
}

/**
 * HTTPS client communicating with TaskSync's trusted server-side Public ID endpoints:
 * - POST /registerPublicId
 * - GET  /lookupUserByPublicId?publicId=<8-digits>
 * - POST /deleteAccountIdentity
 *
 * Authenticates every call with the signed-in user's Firebase Auth ID token (retrying once with
 * a forced token refresh on HTTP 401). Never logs ID tokens or private credentials.
 */
class HttpsPublicIdServiceBackend(
    private val auth: FirebaseAuth,
    private val baseUrl: String = BuildConfig.PUBLIC_ID_SERVICE_BASE_URL,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000
) : PublicIdServiceBackend {

    private fun requireTrustedBaseUrl(): String {
        val clean = baseUrl.trim().trimEnd('/')
        val isHttps = clean.startsWith("https://", ignoreCase = true)
        val isLocalEmulator = clean.startsWith("http://127.0.0.1") ||
            clean.startsWith("http://10.0.2.2") ||
            clean.startsWith("http://localhost")
        if (clean.isBlank() || (!isHttps && !isLocalEmulator)) {
            throw PublicIdServiceException(
                httpStatus = 0,
                errorCode = "INVALID_ENDPOINT",
                message = "Public ID service endpoint must use HTTPS."
            )
        }
        return clean
    }

    private suspend fun getFirebaseIdToken(forceRefresh: Boolean): String {
        val user = auth.currentUser
            ?: throw PublicIdServiceException(
                httpStatus = 401,
                errorCode = "UNAUTHENTICATED",
                message = "Please sign in to continue."
            )
        val token = user.getIdToken(forceRefresh).await().token
        if (token.isNullOrBlank()) {
            throw PublicIdServiceException(
                httpStatus = 401,
                errorCode = "UNAUTHENTICATED",
                message = "Unable to authenticate your session."
            )
        }
        return token
    }

    override suspend fun registerOrEnsurePublicId(hints: PublicIdRegistrationHints): UserProfile {
        val bodyJson = JSONObject().apply {
            hints.displayName?.trim()?.take(60)?.takeIf { it.isNotEmpty() }?.let { put("displayName", it) }
            hints.username?.trim()?.take(60)?.takeIf { it.isNotEmpty() }?.let { put("username", it) }
            hints.photoUrl?.trim()?.take(2048)?.takeIf { it.isNotEmpty() }?.let { put("photoUrl", it) }
            hints.chatPublicKey?.trim()?.take(512)?.takeIf { it.isNotEmpty() }?.let { put("chatPublicKey", it) }
        }
        val responseJson = executeAuthenticatedJsonRequest(
            method = "POST",
            pathAndQuery = "/registerPublicId",
            bodyJson = bodyJson
        )
        val profileObj = responseJson.optJSONObject("profile")
            ?: throw PublicIdServiceException(
                httpStatus = 502,
                errorCode = "MALFORMED_RESPONSE",
                message = "Server returned an incomplete profile payload."
            )
        return parseUserProfile(profileObj)
    }

    override suspend fun lookupUserByPublicId(publicId: String): UserDirectoryEntry? {
        val normalized = AccountIdentityValidator.normalizePublicId(publicId) ?: return null
        val encoded = URLEncoder.encode(normalized, Charsets.UTF_8.name())
        return try {
            val responseJson = executeAuthenticatedJsonRequest(
                method = "GET",
                pathAndQuery = "/lookupUserByPublicId?publicId=$encoded",
                bodyJson = null
            )
            if (!responseJson.optBoolean("found", false)) {
                return null
            }
            val userObj = responseJson.optJSONObject("user") ?: return null
            parsePublicUserEntry(userObj)
        } catch (e: PublicIdServiceException) {
            if (e.httpStatus == 404 || e.errorCode == "USER_NOT_FOUND") {
                null
            } else {
                throw e
            }
        }
    }

    override suspend fun deleteAccountIdentity() {
        executeAuthenticatedJsonRequest(
            method = "POST",
            pathAndQuery = "/deleteAccountIdentity",
            bodyJson = JSONObject()
        )
    }

    private suspend fun executeAuthenticatedJsonRequest(
        method: String,
        pathAndQuery: String,
        bodyJson: JSONObject?
    ): JSONObject {
        val firstToken = getFirebaseIdToken(forceRefresh = false)
        return try {
            executeHttp(method, pathAndQuery, firstToken, bodyJson)
        } catch (e: PublicIdServiceException) {
            if (e.httpStatus == 401) {
                val refreshedToken = getFirebaseIdToken(forceRefresh = true)
                executeHttp(method, pathAndQuery, refreshedToken, bodyJson)
            } else {
                throw e
            }
        }
    }

    private suspend fun executeHttp(
        method: String,
        pathAndQuery: String,
        bearerToken: String,
        bodyJson: JSONObject?
    ): JSONObject = withContext(Dispatchers.IO) {
        val endpoint = requireTrustedBaseUrl() + pathAndQuery
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            useCaches = false
            setRequestProperty("Authorization", "Bearer $bearerToken")
            setRequestProperty("Accept", "application/json")
            if (bodyJson != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (bodyJson != null) {
                val payloadBytes = bodyJson.toString().toByteArray(Charsets.UTF_8)
                connection.outputStream.use { out ->
                    out.write(payloadBytes)
                    out.flush()
                }
            }
            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..299) connection.inputStream else connection.errorStream
            val rawBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val parsed = runCatching {
                if (rawBody.isBlank()) JSONObject() else JSONObject(rawBody)
            }.getOrDefault(JSONObject())

            if (statusCode !in 200..299) {
                val errObj = parsed.optJSONObject("error")
                val errCode = errObj?.optString("code").orEmpty().ifBlank { "HTTP_$statusCode" }
                val errMessage = errObj?.optString("message").orEmpty().ifBlank {
                    when (statusCode) {
                        429 -> "Too many search attempts. Please wait a moment and try again."
                        401 -> "Your session expired. Please sign in again."
                        404 -> "No account found for that 8-digit TaskSync ID."
                        else -> "Identity service request failed (HTTP $statusCode)."
                    }
                }
                val retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toIntOrNull()
                throw PublicIdServiceException(
                    httpStatus = statusCode,
                    errorCode = errCode,
                    message = errMessage,
                    retryAfterSeconds = retryAfter
                )
            }
            parsed
        } finally {
            connection.disconnect()
        }
    }

    private fun parseUserProfile(obj: JSONObject): UserProfile {
        val uid = obj.optString("uid").trim()
        val publicId = obj.optString("publicId").trim()
        if (uid.isBlank() || !AccountIdentityValidator.isValidPublicId(publicId)) {
            throw PublicIdServiceException(
                httpStatus = 502,
                errorCode = "INVALID_SERVER_PUBLIC_ID",
                message = "Server returned an invalid 8-digit TaskSync ID."
            )
        }
        val createdAtMillis = obj.optLong("createdAtMillis", 0L)
        val updatedAtMillis = obj.optLong("updatedAtMillis", 0L)
        return UserProfile(
            id = uid,
            uid = uid,
            publicId = publicId,
            username = obj.optString("username").trim(),
            displayName = obj.optString("displayName").trim().ifBlank { "TaskSync User" },
            email = obj.optString("email").trim(),
            photoUrl = obj.optString("photoUrl").trim(),
            publicIdVersion = obj.optInt("publicIdVersion", AccountIdentityValidator.PUBLIC_ID_VERSION),
            chatPublicKey = obj.optString("chatPublicKey").trim().ifBlank { null },
            showOnlineStatus = obj.optBoolean("showOnlineStatus", true),
            deletionScheduledAtMillis = obj.optLong("deletionScheduledAtMillis", 0L).takeIf { it > 0L },
            createdAt = createdAtMillis.takeIf { it > 0L }?.let { Timestamp(Date(it)) },
            updatedAt = updatedAtMillis.takeIf { it > 0L }?.let { Timestamp(Date(it)) }
        )
    }

    private fun parsePublicUserEntry(obj: JSONObject): UserDirectoryEntry? {
        val uid = obj.optString("uid").trim()
        val publicId = obj.optString("publicId").trim()
        if (uid.isBlank() || !AccountIdentityValidator.isValidPublicId(publicId)) {
            return null
        }
        return UserDirectoryEntry(
            id = publicId,
            uid = uid,
            publicId = publicId,
            username = obj.optString("username").trim(),
            displayName = obj.optString("displayName").trim().ifBlank { "TaskSync User" },
            photoUrl = obj.optString("photoUrl").trim(),
            chatPublicKey = obj.optString("chatPublicKey").trim().ifBlank { null }
        )
    }
}

/**
 * Coordinates trusted server-side 8-digit Public ID provisioning and lookup for Android clients.
 *
 * Guarantees:
 * - Zero client-side Public ID generation or self-assignment.
 * - Single-flight deduplication per Firebase Auth UID so simultaneous startup calls share one request.
 * - Strictly preserves leading zeros on 8-digit Public IDs ("00000000"-"99999999").
 * - Offline fallback returns ONLY an already-verified v2 server-assigned profile from cache.
 * - Friend search validates exact 8-digit format before contacting the server; old IDs never resolve.
 */
class AccountIdentityCoordinator(
    private val backend: PublicIdServiceBackend,
    private val localCache: LocalProfileCacheReader? = null,
    private val errorLogger: (Exception, OperationType, String) -> Unit = { e, op, path ->
        handleFirestoreError(e, op, path)
    }
) {
    private val inFlightMutex = Mutex()
    private val inFlightByUid = mutableMapOf<String, CompletableDeferred<Result<UserProfile>>>()

    suspend fun ensureUserProfile(
        uid: String,
        displayNameHint: String?,
        chatPublicKeyB64: String?,
        photoUrlHint: String? = null
    ): Result<UserProfile> {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) {
            return Result.failure(IllegalStateException("Not signed in"))
        }

        val (deferred, isLeader) = inFlightMutex.withLock {
            val existing = inFlightByUid[cleanUid]
            if (existing != null) {
                existing to false
            } else {
                val created = CompletableDeferred<Result<UserProfile>>()
                inFlightByUid[cleanUid] = created
                created to true
            }
        }

        if (!isLeader) {
            return deferred.await()
        }

        return try {
            val result = ensureUserProfileInternal(
                uid = cleanUid,
                displayNameHint = displayNameHint,
                chatPublicKeyB64 = chatPublicKeyB64,
                photoUrlHint = photoUrlHint
            )
            deferred.complete(result)
            result
        } catch (ce: CancellationException) {
            deferred.cancel(ce)
            throw ce
        } catch (e: Exception) {
            val failure = Result.failure<UserProfile>(e)
            deferred.complete(failure)
            failure
        } finally {
            inFlightMutex.withLock {
                if (inFlightByUid[cleanUid] === deferred) {
                    inFlightByUid.remove(cleanUid)
                }
            }
        }
    }

    private suspend fun ensureUserProfileInternal(
        uid: String,
        displayNameHint: String?,
        chatPublicKeyB64: String?,
        photoUrlHint: String?
    ): Result<UserProfile> {
        val hints = PublicIdRegistrationHints(
            displayName = displayNameHint?.trim()?.take(60)?.ifBlank { null },
            photoUrl = photoUrlHint?.trim()?.take(2048)?.ifBlank { null },
            chatPublicKey = chatPublicKeyB64?.trim()?.take(512)?.ifBlank { null }
        )

        return try {
            val profile = backend.registerOrEnsurePublicId(hints)
            if (profile.uid != uid || !AccountIdentityValidator.isValidPublicId(profile.publicId)) {
                return Result.failure(
                    IllegalStateException("Server returned an unexpected identity for your account.")
                )
            }
            Result.success(profile)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            // If offline/unreachable, fall back ONLY to an already-verified server-assigned v2 cached profile
            if (isLikelyNetworkFailure(e)) {
                val cached = runCatching { localCache?.getCachedOwnProfile(uid) }.getOrNull()
                if (
                    cached != null &&
                    cached.uid == uid &&
                    cached.publicIdVersion >= AccountIdentityValidator.PUBLIC_ID_VERSION &&
                    AccountIdentityValidator.isValidPublicId(cached.publicId)
                ) {
                    return Result.success(cached)
                }
                return Result.failure(
                    IllegalStateException(
                        "Connect to the internet to initialize your 8-digit TaskSync ID.",
                        e
                    )
                )
            }
            errorLogger(e, OperationType.WRITE, "users/$uid")
            Result.failure(e)
        }
    }

    /**
     * Resolves an exact 8-digit numeric TaskSync Public ID via the trusted server lookup endpoint.
     * Legacy ID formats and malformed inputs return null immediately without querying the server.
     */
    suspend fun lookupUserByPublicId(rawPublicId: String): Result<UserDirectoryEntry?> {
        val normalized = AccountIdentityValidator.normalizePublicId(rawPublicId)
            ?: return Result.success(null)
        return try {
            Result.success(backend.lookupUserByPublicId(normalized))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: PublicIdServiceException) {
            if (e.httpStatus == 404 || e.errorCode == "USER_NOT_FOUND") {
                Result.success(null)
            } else {
                errorLogger(e, OperationType.GET, "publicUserIds/$normalized")
                Result.failure(e)
            }
        } catch (e: Exception) {
            errorLogger(e, OperationType.GET, "publicUserIds/$normalized")
            Result.failure(e)
        }
    }

    suspend fun deleteAccountIdentity(): Result<Unit> {
        return try {
            backend.deleteAccountIdentity()
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            errorLogger(e, OperationType.DELETE, "publicUserIds/self")
            Result.failure(e)
        }
    }

    private fun isLikelyNetworkFailure(error: Throwable): Boolean {
        return generateSequence(error) { it.cause }.any { cause ->
            cause is java.net.UnknownHostException ||
                cause is java.net.SocketTimeoutException ||
                cause is java.net.ConnectException ||
                (cause is FirebaseFirestoreException &&
                    (cause.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                        cause.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED)) ||
                (cause is IOException && cause !is PublicIdServiceException)
        }
    }
}

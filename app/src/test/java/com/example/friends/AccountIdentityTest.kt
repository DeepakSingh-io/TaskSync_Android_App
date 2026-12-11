package com.example.friends

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests verifying TaskSync's trusted server-side 8-digit Public User ID architecture
 * on the Android client:
 * - Strict 8-digit string validation (leading zeros preserved, legacy ID-XXXXXX / ID-XXXXXXXX rejected)
 * - Zero client-side Public ID generation
 * - Single-flight deduplication for concurrent sign-in/startup profile requests
 * - Offline fallback ONLY to verified server-assigned v2 profiles (never fake local IDs)
 * - Authenticated exact 8-digit lookup rejecting old formats without hitting the server
 * - Rate-limit and server error propagation
 * - Atomic server-side account identity deletion delegation
 */
class AccountIdentityTest {

    private class FakePublicIdServiceBackend(
        private val assignHandler: suspend (PublicIdRegistrationHints) -> UserProfile = {
            UserProfile(
                id = "uid_default",
                uid = "uid_default",
                publicId = "00123456",
                username = "default_user",
                displayName = it.displayName ?: "Default User",
                email = "default@example.com",
                photoUrl = it.photoUrl.orEmpty(),
                publicIdVersion = AccountIdentityValidator.PUBLIC_ID_VERSION,
                chatPublicKey = it.chatPublicKey
            )
        },
        private val lookupHandler: suspend (String) -> UserDirectoryEntry? = { null },
        private val deleteHandler: suspend () -> Unit = {}
    ) : PublicIdServiceBackend {
        val registerCalls = AtomicInteger(0)
        val lookupCalls = AtomicInteger(0)
        val deleteCalls = AtomicInteger(0)

        override suspend fun registerOrEnsurePublicId(hints: PublicIdRegistrationHints): UserProfile {
            registerCalls.incrementAndGet()
            return assignHandler(hints)
        }

        override suspend fun lookupUserByPublicId(publicId: String): UserDirectoryEntry? {
            lookupCalls.incrementAndGet()
            return lookupHandler(publicId)
        }

        override suspend fun deleteAccountIdentity() {
            deleteCalls.incrementAndGet()
            deleteHandler()
        }
    }

    private class FakeLocalProfileCacheReader(
        private val cachedProfiles: Map<String, UserProfile> = emptyMap()
    ) : LocalProfileCacheReader {
        override suspend fun getCachedOwnProfile(uid: String): UserProfile? = cachedProfiles[uid]
    }

    @Test
    fun validator_acceptsLeadingZero8DigitIds_andRejectsLegacyOrMalformedFormats() {
        assertTrue(AccountIdentityValidator.isValidPublicId("00000000"))
        assertTrue(AccountIdentityValidator.isValidPublicId("00123456"))
        assertTrue(AccountIdentityValidator.isValidPublicId("99999999"))
        assertEquals("00000042", AccountIdentityValidator.normalizePublicId("  00000042  "))

        // Legacy formats and malformed values are permanently rejected
        assertFalse(AccountIdentityValidator.isValidPublicId("ID-A1B2C3"))
        assertFalse(AccountIdentityValidator.isValidPublicId("ID-00123456"))
        assertFalse(AccountIdentityValidator.isValidPublicId("1234567"))
        assertFalse(AccountIdentityValidator.isValidPublicId("123456789"))
        assertFalse(AccountIdentityValidator.isValidPublicId("1234ABCD"))
        assertFalse(AccountIdentityValidator.isValidPublicId(""))
        assertFalse(AccountIdentityValidator.isValidPublicId(null))
        assertNull(AccountIdentityValidator.normalizePublicId("ID-A1B2C3"))
        assertNull(AccountIdentityValidator.normalizePublicId("ID-12345678"))
    }

    @Test
    fun ensureUserProfile_receivesServerAssignedLeadingZeroPublicId_andDeduplicatesConcurrentCalls() = runTest {
        val backend = FakePublicIdServiceBackend(
            assignHandler = { hints ->
                delay(25)
                UserProfile(
                    id = "uid_alice",
                    uid = "uid_alice",
                    publicId = "00000789",
                    username = "alice",
                    displayName = hints.displayName ?: "Alice",
                    email = "alice@example.com",
                    photoUrl = hints.photoUrl.orEmpty(),
                    publicIdVersion = 2,
                    chatPublicKey = hints.chatPublicKey
                )
            }
        )
        val coordinator = AccountIdentityCoordinator(
            backend = backend,
            errorLogger = { _, _, _ -> }
        )

        val results = (1..8).map {
            async(Dispatchers.Default) {
                coordinator.ensureUserProfile(
                    uid = "uid_alice",
                    displayNameHint = "Alice",
                    chatPublicKeyB64 = "KEY_ALICE"
                )
            }
        }.awaitAll()

        // Single-flight deduplication ensures only one server call for simultaneous startup requests
        assertEquals(1, backend.registerCalls.get())
        results.forEach { res ->
            val profile = res.getOrThrow()
            assertEquals("uid_alice", profile.uid)
            assertEquals("00000789", profile.publicId)
            assertEquals("00000789", profile.handle)
            assertEquals(2, profile.publicIdVersion)
        }
    }

    @Test
    fun ensureUserProfile_rejectsMismatchedUidOrInvalidServerPublicId() = runTest {
        val badBackend = FakePublicIdServiceBackend(
            assignHandler = {
                UserProfile(
                    id = "uid_other",
                    uid = "uid_other",
                    publicId = "ID-LEGACY",
                    displayName = "Spoof"
                )
            }
        )
        val coordinator = AccountIdentityCoordinator(
            backend = badBackend,
            errorLogger = { _, _, _ -> }
        )

        val result = coordinator.ensureUserProfile("uid_alice", "Alice", null)
        assertTrue(result.isFailure)
    }

    @Test
    fun ensureUserProfile_offlineUsesVerifiedV2Cache_andRefusesClientGenerationForNewUsers() = runTest {
        val offlineBackend = FakePublicIdServiceBackend(
            assignHandler = { throw UnknownHostException("No network") }
        )
        val cachedV2 = UserProfile(
            id = "uid_cached",
            uid = "uid_cached",
            publicId = "00456789",
            username = "cached",
            displayName = "Cached User",
            email = "cached@example.com",
            photoUrl = "",
            publicIdVersion = 2
        )
        val legacyUnmigratedV1 = UserProfile(
            id = "uid_legacy",
            uid = "uid_legacy",
            publicId = "11223344",
            displayName = "Legacy User",
            publicIdVersion = 1
        )
        val coordinator = AccountIdentityCoordinator(
            backend = offlineBackend,
            localCache = FakeLocalProfileCacheReader(
                mapOf(
                    "uid_cached" to cachedV2,
                    "uid_legacy" to legacyUnmigratedV1
                )
            ),
            errorLogger = { _, _, _ -> }
        )

        // Verified v2 cached user works offline with their permanent server-assigned publicId
        val cachedRes = coordinator.ensureUserProfile("uid_cached", "Cached User", null)
        assertTrue(cachedRes.isSuccess)
        assertEquals("00456789", cachedRes.getOrThrow().publicId)

        // Brand-new offline user MUST fail cleanly instead of generating a client-side ID
        val newRes = coordinator.ensureUserProfile("uid_new_offline", "New User", null)
        assertTrue(newRes.isFailure)

        // Pre-v2 unmigrated cached user MUST fail cleanly offline until server migrates them
        val legacyRes = coordinator.ensureUserProfile("uid_legacy", "Legacy User", null)
        assertTrue(legacyRes.isFailure)
    }

    @Test
    fun lookupUserByPublicId_rejectsLegacyFormatsLocally_resolvesValid8Digit_andPropagatesRateLimit() = runTest {
        val backend = FakePublicIdServiceBackend(
            lookupHandler = { id ->
                when (id) {
                    "00123456" -> UserDirectoryEntry(
                        id = "00123456",
                        uid = "uid_alice",
                        publicId = "00123456",
                        username = "alice",
                        displayName = "Alice",
                        photoUrl = "https://example.com/a.png",
                        chatPublicKey = "ALICE_KEY"
                    )
                    "99999999" -> throw PublicIdServiceException(
                        httpStatus = 429,
                        errorCode = "RATE_LIMITED",
                        message = "Too many lookup requests.",
                        retryAfterSeconds = 30
                    )
                    else -> null
                }
            }
        )
        val coordinator = AccountIdentityCoordinator(
            backend = backend,
            errorLogger = { _, _, _ -> }
        )

        // Legacy formats do NOT even call the server and return null
        assertNull(coordinator.lookupUserByPublicId("ID-A1B2C3").getOrThrow())
        assertNull(coordinator.lookupUserByPublicId("ID-00123456").getOrThrow())
        assertEquals(0, backend.lookupCalls.get())

        // Valid 8-digit leading-zero ID resolves cleanly
        val found = coordinator.lookupUserByPublicId("00123456").getOrThrow()
        assertNotNull(found)
        assertEquals("uid_alice", found?.uid)
        assertEquals("00123456", found?.publicId)
        assertEquals("00123456", found?.handle)
        assertEquals("ALICE_KEY", found?.chatPublicKey)

        // Unknown 8-digit ID returns null
        assertNull(coordinator.lookupUserByPublicId("00000000").getOrThrow())

        // HTTP 429 rate limit surfaces as failure with clean error message
        val rateLimited = coordinator.lookupUserByPublicId("99999999")
        assertTrue(rateLimited.isFailure)
        assertTrue(rateLimited.exceptionOrNull() is PublicIdServiceException)
    }

    @Test
    fun deleteAccountIdentity_delegatesToTrustedServerBackend() = runTest {
        val backend = FakePublicIdServiceBackend()
        val coordinator = AccountIdentityCoordinator(
            backend = backend,
            errorLogger = { _, _, _ -> }
        )

        val res = coordinator.deleteAccountIdentity()
        assertTrue(res.isSuccess)
        assertEquals(1, backend.deleteCalls.get())

        val failingCoordinator = AccountIdentityCoordinator(
            backend = FakePublicIdServiceBackend(deleteHandler = { throw IOException("Network failure") }),
            errorLogger = { _, _, _ -> }
        )
        assertTrue(failingCoordinator.deleteAccountIdentity().isFailure)
    }
}

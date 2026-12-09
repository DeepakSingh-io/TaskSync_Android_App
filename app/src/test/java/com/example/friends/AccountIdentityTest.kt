package com.example.friends

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class AccountIdentityTest {

    private class FakeIdentityStore : AccountIdentityStore {
        val serverUsers = mutableMapOf<String, StoredUserProfileRecord>()
        val cacheUsers = mutableMapOf<String, StoredUserProfileRecord>()
        val directory = mutableMapOf<String, UserDirectoryEntry>()
        val aliases = mutableMapOf<String, AccountIdAlias>()

        var serverError: Exception? = null
        var mutableUpdateCalls = 0
        var lastUpdatedDisplayName: String? = null
        var lastUpdatedChatKey: String? = null

        override suspend fun fetchUserProfileFromServer(uid: String): StoredUserProfileRecord? {
            serverError?.let { throw it }
            return serverUsers[uid]
        }

        override suspend fun fetchUserProfileFromCache(uid: String): StoredUserProfileRecord? {
            return cacheUsers[uid]
        }

        override suspend fun updateMutableProfileFields(
            uid: String,
            displayName: String?,
            chatPublicKey: String?,
            stripLegacyAvatar: Boolean,
            stripLegacyTheme: Boolean
        ) {
            mutableUpdateCalls++
            lastUpdatedDisplayName = displayName
            lastUpdatedChatKey = chatPublicKey
            val current = serverUsers[uid] ?: return
            serverUsers[uid] = current.copy(
                profile = current.profile.copy(
                    displayName = displayName ?: current.profile.displayName,
                    chatPublicKey = chatPublicKey ?: current.profile.chatPublicKey
                ),
                hasLegacyAvatar = if (stripLegacyAvatar) false else current.hasLegacyAvatar,
                hasLegacyTheme = if (stripLegacyTheme) false else current.hasLegacyTheme
            )
        }

        override suspend fun getDirectoryEntry(handle: String): UserDirectoryEntry? = directory[handle]

        override suspend fun getAliasEntry(aliasId: String): AccountIdAlias? = aliases[aliasId]
    }

    private class FakeAllocator(
        private val handler: suspend (String?, String?) -> Result<AccountAllocationResult>
    ) : AccountIdAllocator {
        val callCount = AtomicInteger(0)

        override suspend fun allocateAccountId(
            displayNameHint: String?,
            chatPublicKey: String?
        ): Result<AccountAllocationResult> {
            callCount.incrementAndGet()
            return handler(displayNameHint, chatPublicKey)
        }
    }

    @Test
    fun `1_new_account_registration_uses_server_allocateAccountId_and_preserves_leading_zeros`() = runBlocking {
        val store = FakeIdentityStore()
        val allocator = FakeAllocator { name, key ->
            Result.success(
                AccountAllocationResult(
                    uid = "uid_new",
                    handle = "00421983",
                    displayName = name ?: "MediaChat User",
                    chatPublicKey = key,
                    newlyAllocated = true
                )
            )
        }
        val coordinator = AccountIdentityCoordinator(store, allocator, errorLogger = { _, _, _ -> })

        val result = coordinator.ensureUserProfile("uid_new", "Alice", "PUBKEY_1")
        assertTrue(result.isSuccess)
        val profile = result.getOrThrow()
        assertEquals("uid_new", profile.userId)
        assertEquals("00421983", profile.handle)
        assertEquals(8, profile.handle.length)
        assertEquals(1, allocator.callCount.get())
    }

    @Test
    fun `2_simultaneous_registrations_for_same_uid_are_deduplicated_into_one_server_call`() = runBlocking {
        val store = FakeIdentityStore()
        val allocator = FakeAllocator { name, key ->
            delay(50)
            Result.success(
                AccountAllocationResult(
                    uid = "uid_concurrent",
                    handle = "01234567",
                    displayName = name ?: "MediaChat User",
                    chatPublicKey = key,
                    newlyAllocated = true
                )
            )
        }
        val coordinator = AccountIdentityCoordinator(store, allocator, errorLogger = { _, _, _ -> })

        val results = (1..6).map {
            async { coordinator.ensureUserProfile("uid_concurrent", "User", "KEY") }
        }.awaitAll()

        assertEquals(1, allocator.callCount.get())
        results.forEach { res ->
            assertTrue(res.isSuccess)
            assertEquals("01234567", res.getOrThrow().handle)
        }
    }

    @Test
    fun `3_normal_login_with_existing_valid_numeric_id_never_regenerates_or_calls_allocateAccountId`() = runBlocking {
        val store = FakeIdentityStore()
        store.serverUsers["uid_existing"] = StoredUserProfileRecord(
            profile = UserProfile(
                id = "uid_existing",
                userId = "uid_existing",
                handle = "00098765",
                displayName = "Bob",
                chatPublicKey = "OLD_KEY"
            ),
            hasLegacyAvatar = true,
            hasLegacyTheme = true
        )
        // Intentionally leave store.directory empty to prove cache/directory inconsistency NEVER triggers regeneration
        val allocator = FakeAllocator { _, _ ->
            error("allocateAccountId MUST NOT be called during normal login for existing valid 8-digit ID")
        }
        val coordinator = AccountIdentityCoordinator(store, allocator, errorLogger = { _, _, _ -> })

        val result = coordinator.ensureUserProfile("uid_existing", "Bob", "NEW_KEY")
        assertTrue(result.isSuccess)
        val profile = result.getOrThrow()
        assertEquals("uid_existing", profile.userId)
        assertEquals("00098765", profile.handle)
        assertEquals(0, allocator.callCount.get())
        assertEquals(1, store.mutableUpdateCalls)
        assertEquals("NEW_KEY", store.lastUpdatedChatKey)
    }

    @Test
    fun `4_network_failure_during_first_time_registration_fails_cleanly_without_client_side_allocation`() = runBlocking {
        val store = FakeIdentityStore()
        store.serverError = IOException("No network connection")
        val allocator = FakeAllocator { _, _ ->
            error("Should not allocate when server cannot be reached")
        }
        val coordinator = AccountIdentityCoordinator(store, allocator, errorLogger = { _, _, _ -> })

        val result = coordinator.ensureUserProfile("uid_offline_new", "Offline User", null)
        assertTrue(result.isFailure)
        assertEquals(0, allocator.callCount.get())
    }

    @Test
    fun `5_offline_login_for_existing_cached_numeric_id_preserves_identity_safely`() = runBlocking {
        val store = FakeIdentityStore()
        store.serverError = IOException("Offline")
        store.cacheUsers["uid_cached"] = StoredUserProfileRecord(
            profile = UserProfile(
                id = "uid_cached",
                userId = "uid_cached",
                handle = "08765432",
                displayName = "Cached User"
            )
        )
        val allocator = FakeAllocator { _, _ -> error("Must not allocate offline") }
        val coordinator = AccountIdentityCoordinator(store, allocator, errorLogger = { _, _, _ -> })

        val result = coordinator.ensureUserProfile("uid_cached", "Cached User", null)
        assertTrue(result.isSuccess)
        assertEquals("08765432", result.getOrThrow().handle)
        assertEquals(0, allocator.callCount.get())
    }

    @Test
    fun `6_unmigrated_legacy_account_delegates_to_server_allocateAccountId_and_preserves_uid`() = runBlocking {
        val store = FakeIdentityStore()
        store.serverUsers["uid_legacy"] = StoredUserProfileRecord(
            profile = UserProfile(
                id = "uid_legacy",
                userId = "uid_legacy",
                handle = "ID-E6DP7X",
                displayName = "Legacy User"
            )
        )
        val allocator = FakeAllocator { _, _ ->
            Result.success(
                AccountAllocationResult(
                    uid = "uid_legacy",
                    handle = "39482716",
                    displayName = "Legacy User",
                    newlyAllocated = true,
                    migratedFromHandle = "ID-E6DP7X"
                )
            )
        }
        val coordinator = AccountIdentityCoordinator(store, allocator, errorLogger = { _, _, _ -> })

        val result = coordinator.ensureUserProfile("uid_legacy", "Legacy User", null)
        assertTrue(result.isSuccess)
        assertEquals("uid_legacy", result.getOrThrow().userId)
        assertEquals("39482716", result.getOrThrow().handle)
        assertEquals(1, allocator.callCount.get())
    }

    @Test
    fun `7_lookup_supports_leading_zero_ids_and_generic_temporary_aliases_with_zero_hardcoded_exceptions`() = runBlocking {
        val nowMs = 1_800_000_000_000L
        val store = FakeIdentityStore()
        val canonicalEntry = UserDirectoryEntry(
            id = "07391824",
            uid = "uid_migrated",
            handle = "07391824",
            displayName = "Deepak",
            chatPublicKey = "PUBKEY_DEEPAK"
        )
        store.directory["07391824"] = canonicalEntry
        store.aliases["00000000"] = AccountIdAlias(
            id = "00000000",
            aliasId = "00000000",
            uid = "uid_migrated",
            currentHandle = "07391824",
            expiresAtMillis = nowMs + 86_400_000L
        )
        store.aliases["ID-E6DP7X"] = AccountIdAlias(
            id = "ID-E6DP7X",
            aliasId = "ID-E6DP7X",
            uid = "uid_migrated",
            currentHandle = "07391824",
            expiresAtMillis = nowMs + 86_400_000L
        )
        store.aliases["ID-EXP123"] = AccountIdAlias(
            id = "ID-EXP123",
            aliasId = "ID-EXP123",
            uid = "uid_migrated",
            currentHandle = "07391824",
            expiresAtMillis = nowMs - 1_000L
        )
        store.aliases["ID-SPOOF1"] = AccountIdAlias(
            id = "ID-SPOOF1",
            aliasId = "ID-SPOOF1",
            uid = "uid_wrong_owner",
            currentHandle = "07391824",
            expiresAtMillis = nowMs + 86_400_000L
        )

        val coordinator = AccountIdentityCoordinator(
            store = store,
            allocator = FakeAllocator { _, _ -> error("Unused") },
            nowMillisProvider = { nowMs },
            errorLogger = { _, _, _ -> }
        )

        // Direct lookup with leading-zero canonical ID
        val direct = coordinator.lookupUserByHandle("07391824").getOrThrow()
        assertNotNull(direct)
        assertEquals("uid_migrated", direct!!.uid)
        assertEquals("07391824", direct.handle)

        // Generic temporary alias lookup by previous numeric ID ("00000000") resolves to canonical ID
        val byOldNumeric = coordinator.lookupUserByHandle("00000000").getOrThrow()
        assertNotNull(byOldNumeric)
        assertEquals("uid_migrated", byOldNumeric!!.uid)
        assertEquals("07391824", byOldNumeric.handle)

        // Generic temporary alias lookup by legacy alphanumeric ID resolves to canonical ID
        val byOldLegacy = coordinator.lookupUserByHandle("id-e6dp7x").getOrThrow()
        assertNotNull(byOldLegacy)
        assertEquals("uid_migrated", byOldLegacy!!.uid)
        assertEquals("07391824", byOldLegacy.handle)

        // Expired alias is NOT resolved
        assertNull(coordinator.lookupUserByHandle("ID-EXP123").getOrThrow())

        // UID-mismatched alias is NOT resolved
        assertNull(coordinator.lookupUserByHandle("ID-SPOOF1").getOrThrow())

        // Removing the alias proves there is ZERO hardcoded fallback between 00000000 and ID-E6DP7X
        store.aliases.remove("00000000")
        assertNull(coordinator.lookupUserByHandle("00000000").getOrThrow())
    }

    @Test
    fun `8_validator_accepts_full_00000000_to_99999999_range_and_rejects_malformed_inputs`() {
        assertTrue(AccountIdentityValidator.isValidAccountId("00000000"))
        assertTrue(AccountIdentityValidator.isValidAccountId("00000001"))
        assertTrue(AccountIdentityValidator.isValidAccountId("99999999"))
        assertFalse(AccountIdentityValidator.isValidAccountId("1234567"))
        assertFalse(AccountIdentityValidator.isValidAccountId("123456789"))
        assertFalse(AccountIdentityValidator.isValidAccountId("ID-A1B2C3"))
        assertTrue(AccountIdentityValidator.isValidLookupHandle("00123456"))
        assertTrue(AccountIdentityValidator.isValidLookupHandle("ID-00123456"))
        assertTrue(AccountIdentityValidator.isValidLookupHandle("ID-A1B2C3"))
        assertFalse(AccountIdentityValidator.isValidLookupHandle("invalid"))

        assertEquals(
            listOf("00123456", "ID-00123456"),
            AccountIdentityValidator.normalizeLookupCandidates("00123456")
        )
        assertEquals(
            listOf("00123456", "ID-00123456"),
            AccountIdentityValidator.normalizeLookupCandidates("id-00123456")
        )
    }
}

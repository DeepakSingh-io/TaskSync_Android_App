package com.example.friends

import com.google.firebase.Timestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

class AccountIdentityTest {

    /**
     * Thread-safe, atomic transactional fake mimicking Firestore's read-before-write
     * transaction isolation and atomic commit semantics for deterministic collision & concurrency testing.
     */
    private class FakeTransactionalIdentityStore(
        private val transactionDelayMs: Long = 0L
    ) : AccountIdentityStore {
        private val txLock = Mutex()
        val serverUsers = mutableMapOf<String, StoredUserProfileRecord>()
        val cacheUsers = mutableMapOf<String, StoredUserProfileRecord>()
        val directory = mutableMapOf<String, UserDirectoryEntry>()
        val aliases = mutableMapOf<String, AccountIdAlias>()

        var serverError: Exception? = null
        val transactionAttempts = AtomicInteger(0)
        val mutableUpdateCalls = AtomicInteger(0)
        var lastUpdatedDisplayName: String? = null
        var lastUpdatedChatKey: String? = null

        override suspend fun fetchUserProfileFromServer(uid: String): StoredUserProfileRecord? {
            serverError?.let { throw it }
            return txLock.withLock { serverUsers[uid] }
        }

        override suspend fun fetchUserProfileFromCache(uid: String): StoredUserProfileRecord? {
            return txLock.withLock { cacheUsers[uid] }
        }

        override suspend fun updateMutableProfileFields(
            uid: String,
            handle: String,
            displayName: String?,
            chatPublicKey: String?,
            stripLegacyAvatar: Boolean,
            stripLegacyTheme: Boolean
        ) {
            txLock.withLock {
                mutableUpdateCalls.incrementAndGet()
                lastUpdatedDisplayName = displayName
                lastUpdatedChatKey = chatPublicKey
                val current = serverUsers[uid]
                if (current != null) {
                    serverUsers[uid] = current.copy(
                        profile = current.profile.copy(
                            displayName = displayName ?: current.profile.displayName,
                            chatPublicKey = chatPublicKey ?: current.profile.chatPublicKey
                        ),
                        hasLegacyAvatar = if (stripLegacyAvatar) false else current.hasLegacyAvatar,
                        hasLegacyTheme = if (stripLegacyTheme) false else current.hasLegacyTheme
                    )
                }
                val dir = directory[handle]
                if (dir != null && dir.uid == uid) {
                    directory[handle] = dir.copy(
                        displayName = displayName ?: dir.displayName,
                        chatPublicKey = chatPublicKey ?: dir.chatPublicKey
                    )
                }
            }
        }

        override suspend fun getDirectoryEntry(handle: String): UserDirectoryEntry? =
            txLock.withLock { directory[handle] }

        override suspend fun getAliasEntry(aliasId: String): AccountIdAlias? =
            txLock.withLock { aliases[aliasId] }

        override suspend fun <T> runAtomicTransaction(block: (AccountIdentityTransaction) -> T): T {
            if (transactionDelayMs > 0L) delay(transactionDelayMs)
            return txLock.withLock {
                transactionAttempts.incrementAndGet()
                // Snapshot-stage writes so a thrown exception rolls back atomically.
                val pendingUserCreates = mutableMapOf<String, StoredUserProfileRecord>()
                val pendingDirCreates = mutableMapOf<String, UserDirectoryEntry>()
                val pendingDirDeletes = mutableSetOf<String>()
                val pendingAliasCreates = mutableMapOf<String, AccountIdAlias>()
                var hasWritten = false

                val tx = object : AccountIdentityTransaction {
                    private fun assertReadBeforeWrite() {
                        check(!hasWritten) {
                            "Firestore transaction invariant violated: read performed after write."
                        }
                    }

                    override fun getUserProfile(uid: String): StoredUserProfileRecord? {
                        assertReadBeforeWrite()
                        return serverUsers[uid]
                    }

                    override fun getDirectoryEntry(handle: String): UserDirectoryEntry? {
                        assertReadBeforeWrite()
                        return directory[handle]
                    }

                    override fun aliasExists(aliasId: String): Boolean {
                        assertReadBeforeWrite()
                        return aliases.containsKey(aliasId)
                    }

                    override fun createUserProfile(
                        uid: String,
                        handle: String,
                        displayName: String,
                        chatPublicKey: String?,
                        showOnlineStatus: Boolean
                    ) {
                        hasWritten = true
                        check(!serverUsers.containsKey(uid)) { "users/$uid already exists" }
                        pendingUserCreates[uid] = StoredUserProfileRecord(
                            profile = UserProfile(
                                id = uid,
                                userId = uid,
                                handle = handle,
                                displayName = displayName,
                                chatPublicKey = chatPublicKey,
                                showOnlineStatus = showOnlineStatus
                            )
                        )
                    }

                    override fun migrateLegacyUserProfile(
                        uid: String,
                        newHandle: String,
                        displayName: String,
                        chatPublicKey: String?,
                        stripLegacyAvatar: Boolean,
                        stripLegacyTheme: Boolean
                    ) {
                        hasWritten = true
                        val existing = requireNotNull(serverUsers[uid]) { "users/$uid missing" }
                        pendingUserCreates[uid] = existing.copy(
                            profile = existing.profile.copy(
                                handle = newHandle,
                                displayName = displayName,
                                chatPublicKey = chatPublicKey ?: existing.profile.chatPublicKey
                            ),
                            hasLegacyAvatar = if (stripLegacyAvatar) false else existing.hasLegacyAvatar,
                            hasLegacyTheme = if (stripLegacyTheme) false else existing.hasLegacyTheme
                        )
                    }

                    override fun createDirectoryEntry(
                        uid: String,
                        handle: String,
                        displayName: String,
                        chatPublicKey: String?,
                        preservedCreatedAt: Timestamp?
                    ) {
                        hasWritten = true
                        check(!directory.containsKey(handle)) { "user_directory/$handle already exists" }
                        pendingDirCreates[handle] = UserDirectoryEntry(
                            id = handle,
                            uid = uid,
                            handle = handle,
                            displayName = displayName,
                            chatPublicKey = chatPublicKey
                        )
                    }

                    override fun deleteDirectoryEntry(handle: String) {
                        hasWritten = true
                        pendingDirDeletes.add(handle)
                    }

                    override fun createLegacyAlias(
                        aliasId: String,
                        uid: String,
                        currentHandle: String,
                        expiresAtMillis: Long
                    ) {
                        hasWritten = true
                        check(!aliases.containsKey(aliasId)) { "account_id_aliases/$aliasId already exists" }
                        pendingAliasCreates[aliasId] = AccountIdAlias(
                            id = aliasId,
                            aliasId = aliasId,
                            uid = uid,
                            currentHandle = currentHandle,
                            expiresAtMillis = expiresAtMillis
                        )
                    }
                }

                val result = block(tx)
                // Atomic commit
                pendingDirDeletes.forEach { directory.remove(it) }
                directory.putAll(pendingDirCreates)
                aliases.putAll(pendingAliasCreates)
                serverUsers.putAll(pendingUserCreates)
                result
            }
        }
    }

    private class ScriptedIdGenerator(vararg ids: String) : AccountIdGenerator {
        private val queue = ConcurrentLinkedQueue(ids.toList())
        val calls = AtomicInteger(0)

        override fun nextAccountId(): String {
            calls.incrementAndGet()
            return queue.poll() ?: error("ScriptedIdGenerator exhausted")
        }
    }

    @Test
    fun `1_new_account_registration_allocates_atomically_and_preserves_leading_zeros_including_00000000`() = runBlocking {
        val store = FakeTransactionalIdentityStore()
        val generator = ScriptedIdGenerator("00000000", "00421983")
        val coordinator = AccountIdentityCoordinator(
            store = store,
            idGenerator = generator,
            errorLogger = { _, _, _ -> }
        )

        // First user gets "00000000" as an ordinary random 8-digit string (zero hardcoded exceptions)
        val first = coordinator.ensureUserProfile("uid_first", "Alice", "PUBKEY_1").getOrThrow()
        assertEquals("uid_first", first.userId)
        assertEquals("00000000", first.handle)
        assertEquals(8, first.handle.length)
        assertEquals("uid_first", store.directory["00000000"]?.uid)
        assertEquals("00000000", store.serverUsers["uid_first"]?.profile?.handle)

        // Second user gets "00421983" preserving leading zeros
        val second = coordinator.ensureUserProfile("uid_second", "Bob", "PUBKEY_2").getOrThrow()
        assertEquals("uid_second", second.userId)
        assertEquals("00421983", second.handle)
        assertEquals(8, second.handle.length)
        assertEquals("uid_second", store.directory["00421983"]?.uid)
    }

    @Test
    fun `2_collisions_against_directory_and_aliases_retry_safely_and_never_overwrite_existing_owner`() = runBlocking {
        val store = FakeTransactionalIdentityStore()
        store.directory["00112233"] = UserDirectoryEntry(
            id = "00112233",
            uid = "uid_owner_a",
            handle = "00112233",
            displayName = "Existing User"
        )
        store.aliases["00445566"] = AccountIdAlias(
            id = "00445566",
            aliasId = "00445566",
            uid = "uid_owner_b",
            currentHandle = "77889900",
            expiresAtMillis = Long.MAX_VALUE
        )

        val generator = ScriptedIdGenerator("00112233", "00445566", "00998877")
        val coordinator = AccountIdentityCoordinator(
            store = store,
            idGenerator = generator,
            errorLogger = { _, _, _ -> }
        )

        val result = coordinator.ensureUserProfile("uid_new", "Charlie", "KEY_C")
        assertTrue(result.isSuccess)
        val profile = result.getOrThrow()
        assertEquals("00998877", profile.handle)
        assertEquals(3, generator.calls.get())
        assertEquals(3, store.transactionAttempts.get())
        // Existing colliding entries remain 100% intact
        assertEquals("uid_owner_a", store.directory["00112233"]?.uid)
        assertEquals("uid_owner_b", store.aliases["00445566"]?.uid)
        assertEquals("uid_new", store.directory["00998877"]?.uid)
    }

    @Test
    fun `3_collision_retry_exhaustion_fails_cleanly_without_partial_writes`() = runBlocking {
        val store = FakeTransactionalIdentityStore()
        store.directory["11111111"] = UserDirectoryEntry(id = "11111111", uid = "uid_a", handle = "11111111", displayName = "A")
        store.directory["22222222"] = UserDirectoryEntry(id = "22222222", uid = "uid_b", handle = "22222222", displayName = "B")
        store.directory["33333333"] = UserDirectoryEntry(id = "33333333", uid = "uid_c", handle = "33333333", displayName = "C")

        val generator = ScriptedIdGenerator("11111111", "22222222", "33333333")
        val coordinator = AccountIdentityCoordinator(
            store = store,
            idGenerator = generator,
            maxCollisionRetries = 3,
            errorLogger = { _, _, _ -> }
        )

        val result = coordinator.ensureUserProfile("uid_unlucky", "Unlucky", null)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AccountIdCollisionExhaustedException)
        assertNull(store.serverUsers["uid_unlucky"])
        assertEquals(3, store.directory.size)
    }

    @Test
    fun `4_concurrent_registration_same_uid_deduplicates_into_one_transaction`() = runBlocking {
        val store = FakeTransactionalIdentityStore(transactionDelayMs = 40L)
        val generator = ScriptedIdGenerator("01234567", "99999999")
        val coordinator = AccountIdentityCoordinator(
            store = store,
            idGenerator = generator,
            errorLogger = { _, _, _ -> }
        )

        val results = (1..6).map {
            async(Dispatchers.Default) {
                coordinator.ensureUserProfile("uid_same_concurrent", "User", "KEY")
            }
        }.awaitAll()

        assertEquals(1, store.transactionAttempts.get())
        assertEquals(1, generator.calls.get())
        assertEquals(1, store.directory.size)
        results.forEach { res ->
            assertTrue(res.isSuccess)
            assertEquals("01234567", res.getOrThrow().handle)
        }
    }

    @Test
    fun `5_concurrent_registration_two_distinct_uids_contending_for_same_id_produce_unique_ids`() = runBlocking {
        val store = FakeTransactionalIdentityStore(transactionDelayMs = 20L)
        // Both UIDs receive the SAME initial candidate ("00042000") concurrently;
        // atomic transaction isolation guarantees winner keeps "00042000" and loser retries to a unique ID.
        val uidAGenerator = ScriptedIdGenerator("00042000", "00042001")
        val uidBGenerator = ScriptedIdGenerator("00042000", "00042002")

        val coordA = AccountIdentityCoordinator(store = store, idGenerator = uidAGenerator, errorLogger = { _, _, _ -> })
        val coordB = AccountIdentityCoordinator(store = store, idGenerator = uidBGenerator, errorLogger = { _, _, _ -> })

        val deferredA = async(Dispatchers.Default) { coordA.ensureUserProfile("uid_race_a", "Alice", "KEY_A") }
        val deferredB = async(Dispatchers.Default) { coordB.ensureUserProfile("uid_race_b", "Bob", "KEY_B") }
        val profileA = deferredA.await().getOrThrow()
        val profileB = deferredB.await().getOrThrow()

        assertNotEquals(profileA.handle, profileB.handle)
        assertTrue(AccountIdentityValidator.isValidAccountId(profileA.handle))
        assertTrue(AccountIdentityValidator.isValidAccountId(profileB.handle))
        assertEquals("uid_race_a", store.directory[profileA.handle]?.uid)
        assertEquals("uid_race_b", store.directory[profileB.handle]?.uid)
        assertEquals(2, store.directory.size)
        assertEquals(2, store.serverUsers.size)
    }

    @Test
    fun `6_concurrent_cross_device_login_for_same_uid_never_allocates_two_ids`() = runBlocking {
        val store = FakeTransactionalIdentityStore(transactionDelayMs = 20L)
        val device1 = AccountIdentityCoordinator(
            store = store,
            idGenerator = ScriptedIdGenerator("00555111"),
            errorLogger = { _, _, _ -> }
        )
        val device2 = AccountIdentityCoordinator(
            store = store,
            idGenerator = ScriptedIdGenerator("00555222"),
            errorLogger = { _, _, _ -> }
        )

        val d1 = async(Dispatchers.Default) { device1.ensureUserProfile("uid_multi_device", "Sam", "KEY_1") }
        val d2 = async(Dispatchers.Default) { device2.ensureUserProfile("uid_multi_device", "Sam", "KEY_2") }
        val p1 = d1.await().getOrThrow()
        val p2 = d2.await().getOrThrow()

        assertEquals(p1.handle, p2.handle)
        assertEquals(1, store.directory.size)
        assertEquals("uid_multi_device", store.directory[p1.handle]?.uid)
    }

    @Test
    fun `7_existing_valid_numeric_account_never_regenerates_and_syncs_mutable_fields_to_directory`() = runBlocking {
        val store = FakeTransactionalIdentityStore()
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
        store.directory["00098765"] = UserDirectoryEntry(
            id = "00098765",
            uid = "uid_existing",
            handle = "00098765",
            displayName = "Bob",
            chatPublicKey = "OLD_KEY"
        )

        val neverCallGenerator = AccountIdGenerator {
            error("ID generator MUST NOT be invoked for existing valid 8-digit accounts")
        }
        val coordinator = AccountIdentityCoordinator(
            store = store,
            idGenerator = neverCallGenerator,
            errorLogger = { _, _, _ -> }
        )

        val profile = coordinator.ensureUserProfile("uid_existing", "Bob", "NEW_KEY").getOrThrow()
        assertEquals("uid_existing", profile.userId)
        assertEquals("00098765", profile.handle)
        assertEquals(0, store.transactionAttempts.get())
        assertEquals(1, store.mutableUpdateCalls.get())
        assertEquals("NEW_KEY", store.serverUsers["uid_existing"]?.profile?.chatPublicKey)
        assertEquals("NEW_KEY", store.directory["00098765"]?.chatPublicKey)
        assertFalse(store.serverUsers["uid_existing"]!!.hasLegacyAvatar)
        assertFalse(store.serverUsers["uid_existing"]!!.hasLegacyTheme)
    }

    @Test
    fun `8_existing_valid_account_with_missing_directory_entry_repairs_in_place_without_regenerating_id`() = runBlocking {
        val store = FakeTransactionalIdentityStore()
        store.serverUsers["uid_missing_dir"] = StoredUserProfileRecord(
            profile = UserProfile(
                id = "uid_missing_dir",
                userId = "uid_missing_dir",
                handle = "00000007",
                displayName = "Agent Zero",
                chatPublicKey = "KEY_007"
            )
        )
        // Deliberately leave store.directory empty to simulate an audit-detected missing directory entry
        val neverCallGenerator = AccountIdGenerator {
            error("ID generator MUST NOT be invoked when repairing a missing directory entry for a valid 8-digit ID")
        }
        val coordinator = AccountIdentityCoordinator(
            store = store,
            idGenerator = neverCallGenerator,
            errorLogger = { _, _, _ -> }
        )

        val profile = coordinator.ensureUserProfile("uid_missing_dir", "Agent Zero", "KEY_007").getOrThrow()
        assertEquals("00000007", profile.handle)
        assertEquals("uid_missing_dir", store.directory["00000007"]?.uid)
        assertEquals("00000007", store.directory["00000007"]?.handle)
        assertEquals(1, store.directory.size)
    }

    @Test
    fun `9_offline_first_registration_fails_cleanly_while_cached_valid_account_is_preserved`() = runBlocking {
        val store = FakeTransactionalIdentityStore()
        store.serverError = IOException("No network connection")
        val neverCallGenerator = AccountIdGenerator { error("Must not allocate offline") }
        val coordinator = AccountIdentityCoordinator(
            store = store,
            idGenerator = neverCallGenerator,
            errorLogger = { _, _, _ -> }
        )

        // New user offline -> fails cleanly without allocating
        val offlineNew = coordinator.ensureUserProfile("uid_offline_new", "Offline User", null)
        assertTrue(offlineNew.isFailure)
        assertEquals(0, store.transactionAttempts.get())

        // Existing cached valid 8-digit user offline -> returns preserved ID
        store.cacheUsers["uid_cached"] = StoredUserProfileRecord(
            profile = UserProfile(
                id = "uid_cached",
                userId = "uid_cached",
                handle = "08765432",
                displayName = "Cached User"
            )
        )
        val offlineCached = coordinator.ensureUserProfile("uid_cached", "Cached User", null)
        assertTrue(offlineCached.isSuccess)
        assertEquals("08765432", offlineCached.getOrThrow().handle)
        assertEquals(0, store.transactionAttempts.get())
    }

    @Test
    fun `10_unmigrated_legacy_account_migrates_atomically_preserves_uid_and_creates_generic_alias`() = runBlocking {
        val nowMs = 1_800_000_000_000L
        val store = FakeTransactionalIdentityStore()
        store.serverUsers["uid_legacy"] = StoredUserProfileRecord(
            profile = UserProfile(
                id = "uid_legacy",
                userId = "uid_legacy",
                handle = "ID-A1B2C3",
                displayName = "Legacy User",
                chatPublicKey = "LEGACY_KEY"
            ),
            hasLegacyAvatar = true,
            hasLegacyTheme = true
        )
        store.directory["ID-A1B2C3"] = UserDirectoryEntry(
            id = "ID-A1B2C3",
            uid = "uid_legacy",
            handle = "ID-A1B2C3",
            displayName = "Legacy User"
        )

        val generator = ScriptedIdGenerator("00394827")
        val coordinator = AccountIdentityCoordinator(
            store = store,
            idGenerator = generator,
            nowMillisProvider = { nowMs },
            errorLogger = { _, _, _ -> }
        )

        val migrated = coordinator.ensureUserProfile("uid_legacy", "Legacy User", null).getOrThrow()
        assertEquals("uid_legacy", migrated.userId)
        assertEquals("00394827", migrated.handle)
        // Old legacy directory doc removed, new 8-digit directory doc created, temporary alias created
        assertNull(store.directory["ID-A1B2C3"])
        assertEquals("uid_legacy", store.directory["00394827"]?.uid)
        assertEquals("00394827", store.aliases["ID-A1B2C3"]?.currentHandle)
        assertEquals("uid_legacy", store.aliases["ID-A1B2C3"]?.uid)

        // Lookup by both new leading-zero ID and old legacy ID resolves to canonical record
        assertEquals("00394827", coordinator.lookupUserByHandle("00394827").getOrThrow()?.handle)
        assertEquals("00394827", coordinator.lookupUserByHandle("id-a1b2c3").getOrThrow()?.handle)
    }

    @Test
    fun `11_lookup_supports_leading_zero_ids_and_generic_aliases_with_zero_hardcoded_exceptions`() = runBlocking {
        val nowMs = 1_800_000_000_000L
        val store = FakeTransactionalIdentityStore()
        store.directory["07391824"] = UserDirectoryEntry(
            id = "07391824",
            uid = "uid_migrated",
            handle = "07391824",
            displayName = "Deepak",
            chatPublicKey = "PUBKEY_DEEPAK"
        )
        store.aliases["00000000"] = AccountIdAlias(
            id = "00000000",
            aliasId = "00000000",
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
            nowMillisProvider = { nowMs },
            errorLogger = { _, _, _ -> }
        )

        val direct = coordinator.lookupUserByHandle("07391824").getOrThrow()
        assertNotNull(direct)
        assertEquals("uid_migrated", direct!!.uid)
        assertEquals("07391824", direct.handle)

        val byOldNumeric = coordinator.lookupUserByHandle("00000000").getOrThrow()
        assertNotNull(byOldNumeric)
        assertEquals("uid_migrated", byOldNumeric!!.uid)
        assertEquals("07391824", byOldNumeric.handle)

        // Expired and spoofed aliases are NOT resolved
        assertNull(coordinator.lookupUserByHandle("ID-EXP123").getOrThrow())
        assertNull(coordinator.lookupUserByHandle("ID-SPOOF1").getOrThrow())

        // Removing the alias proves ZERO hardcoded fallback exists for "00000000"
        store.aliases.remove("00000000")
        assertNull(coordinator.lookupUserByHandle("00000000").getOrThrow())
    }

    @Test
    fun `12_secure_random_generator_and_validator_cover_full_00000000_to_99999999_range`() {
        val boundaryValues = intArrayOf(0, 1, 7, 42, 123456, 99999999)
        var idx = 0
        val boundaryRandom = object : SecureRandom() {
            override fun nextInt(bound: Int): Int {
                assertEquals(100_000_000, bound)
                return boundaryValues[idx++]
            }
        }
        val boundaryGen = SecureRandomAccountIdGenerator(boundaryRandom)
        assertEquals("00000000", boundaryGen.nextAccountId())
        assertEquals("00000001", boundaryGen.nextAccountId())
        assertEquals("00000007", boundaryGen.nextAccountId())
        assertEquals("00000042", boundaryGen.nextAccountId())
        assertEquals("00123456", boundaryGen.nextAccountId())
        assertEquals("99999999", boundaryGen.nextAccountId())

        val liveGen = SecureRandomAccountIdGenerator()
        val generated = (1..1000).map { liveGen.nextAccountId() }
        generated.forEach { id ->
            assertEquals(8, id.length)
            assertTrue("Expected valid 8-digit string, got $id", AccountIdentityValidator.isValidAccountId(id))
        }
        assertTrue(generated.toSet().size > 990)

        assertFalse(AccountIdentityValidator.isValidAccountId("1234567"))
        assertFalse(AccountIdentityValidator.isValidAccountId("123456789"))
        assertFalse(AccountIdentityValidator.isValidAccountId("ID-A1B2C3"))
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

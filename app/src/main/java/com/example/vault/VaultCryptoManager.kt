package com.example.vault

import android.content.Context
import android.util.Base64
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

sealed interface UnlockResult {
    data object Success : UnlockResult
    data class WrongPassword(val attemptsRemaining: Int) : UnlockResult
    data class LockedOut(val remainingMillis: Long) : UnlockResult
    data class Error(val message: String) : UnlockResult
}

class VaultCryptoManager(
    context: Context,
    private val userId: String
) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "tasksync_vault_meta_${userId.take(24)}",
        Context.MODE_PRIVATE
    )
    private val secureRandom = SecureRandom()

    @Volatile
    private var inMemoryMasterKey: ByteArray? = null

    fun isVaultInitialized(): Boolean =
        prefs.contains(KEY_WRAPPED_MASTER) && prefs.contains(KEY_PBKDF2_SALT)

    fun isUnlocked(): Boolean = inMemoryMasterKey != null

    fun hasRecoveryKey(): Boolean =
        prefs.contains(KEY_RECOVERY_KEY_WRAPPED) && prefs.contains(KEY_RECOVERY_SALT)

    fun getLockoutRemainingMillis(): Long {
        val until = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
        return (until - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    fun getFailedAttempts(): Int = prefs.getInt(KEY_FAILED_ATTEMPTS, 0)

    /**
     * Initializes a brand-new 256-bit Master Key wrapped independently by:
     * 1. The user's Access Password (PBKDF2-HMAC-SHA256 + AES-256-GCM)
     * 2. A cryptographically random 24-char Recovery Key (PBKDF2-HMAC-SHA256 + AES-256-GCM)
     *
     * Returns the formatted one-time Recovery Key (XXXX-XXXX-XXXX-XXXX-XXXX-XXXX) to display to the user.
     */
    fun initializeVault(password: String): Result<String> = runCatching {
        require(password.length >= 6) { "Access key must be at least 6 characters." }
        val masterKeyBytes = ByteArray(32).also { secureRandom.nextBytes(it) }
        val passwordSalt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val recoverySalt = ByteArray(16).also { secureRandom.nextBytes(it) }

        val recoveryKeyFormatted = generateRecoveryKeyString()
        val normalizedRecovery = normalizeRecoveryKey(recoveryKeyFormatted)

        val passwordKek = deriveKeyEncryptionKey(password, passwordSalt)
        val recoveryKek = deriveKeyEncryptionKey(normalizedRecovery, recoverySalt)

        val wrappedByPassword = aesGcmEncryptBytes(masterKeyBytes, passwordKek)
        val wrappedByRecoveryKey = aesGcmEncryptBytes(masterKeyBytes, recoveryKek)

        prefs.edit()
            .putString(KEY_PBKDF2_SALT, Base64.encodeToString(passwordSalt, Base64.NO_WRAP))
            .putString(KEY_WRAPPED_MASTER, Base64.encodeToString(wrappedByPassword, Base64.NO_WRAP))
            .putString(KEY_RECOVERY_SALT, Base64.encodeToString(recoverySalt, Base64.NO_WRAP))
            .putString(KEY_RECOVERY_KEY_WRAPPED, Base64.encodeToString(wrappedByRecoveryKey, Base64.NO_WRAP))
            .remove(KEY_LEGACY_RECOVERY_WRAPPED)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .apply()

        inMemoryMasterKey = masterKeyBytes
        recoveryKeyFormatted
    }

    fun unlock(password: String): UnlockResult {
        val lockoutMs = getLockoutRemainingMillis()
        if (lockoutMs > 0L) {
            return UnlockResult.LockedOut(lockoutMs)
        }
        val saltB64 = prefs.getString(KEY_PBKDF2_SALT, null)
        val wrappedB64 = prefs.getString(KEY_WRAPPED_MASTER, null)
        if (saltB64.isNullOrBlank() || wrappedB64.isNullOrBlank()) {
            return UnlockResult.Error("Storage index has not been initialized.")
        }

        return try {
            val salt = Base64.decode(saltB64, Base64.NO_WRAP)
            val wrapped = Base64.decode(wrappedB64, Base64.NO_WRAP)
            val kek = deriveKeyEncryptionKey(password, salt)
            val unwrapped = aesGcmDecryptBytes(wrapped, kek)
            if (unwrapped.size != 32) {
                throw IllegalStateException("Corrupted master key")
            }
            prefs.edit()
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL, 0L)
                .apply()
            inMemoryMasterKey = unwrapped
            UnlockResult.Success
        } catch (_: Exception) {
            recordFailedAttempt()
        }
    }

    /**
     * Cryptographic password recovery using the user's offline 24-character Recovery Key.
     * Zero email bypasses — without the Recovery Key, nobody holding the device can reset access.
     */
    fun recoverWithRecoveryKey(recoveryKeyInput: String, newPassword: String): Result<Unit> = runCatching {
        val lockoutMs = getLockoutRemainingMillis()
        require(lockoutMs <= 0L) {
            "Too many attempts. Try again in ${(lockoutMs + 999L) / 1000L}s."
        }
        require(newPassword.length >= 6) { "New access key must be at least 6 characters." }

        val normalized = normalizeRecoveryKey(recoveryKeyInput)
        require(normalized.length == 24) { "Enter your full 24-character Recovery Key." }

        val recoverySaltB64 = prefs.getString(KEY_RECOVERY_SALT, null)
        val recoveryWrappedB64 = prefs.getString(KEY_RECOVERY_KEY_WRAPPED, null)
        require(!recoverySaltB64.isNullOrBlank() && !recoveryWrappedB64.isNullOrBlank()) {
            "No Recovery Key is configured on this index. Use Emergency Reset if you lost access."
        }

        val masterKeyBytes = try {
            val recoverySalt = Base64.decode(recoverySaltB64, Base64.NO_WRAP)
            val recoveryBlob = Base64.decode(recoveryWrappedB64, Base64.NO_WRAP)
            val recoveryKek = deriveKeyEncryptionKey(normalized, recoverySalt)
            aesGcmDecryptBytes(recoveryBlob, recoveryKek)
        } catch (_: Exception) {
            val fail = recordFailedAttempt()
            when (fail) {
                is UnlockResult.LockedOut ->
                    error("Invalid Recovery Key. Locked for ${(fail.remainingMillis + 999L) / 1000L}s.")
                is UnlockResult.WrongPassword ->
                    error("Invalid Recovery Key. ${fail.attemptsRemaining} attempt(s) left before cooldown.")
                else -> error("Invalid Recovery Key.")
            }
        }

        require(masterKeyBytes.size == 32) { "Recovered key invalid." }

        val newSalt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val newKek = deriveKeyEncryptionKey(newPassword, newSalt)
        val rewrapped = aesGcmEncryptBytes(masterKeyBytes, newKek)

        prefs.edit()
            .putString(KEY_PBKDF2_SALT, Base64.encodeToString(newSalt, Base64.NO_WRAP))
            .putString(KEY_WRAPPED_MASTER, Base64.encodeToString(rewrapped, Base64.NO_WRAP))
            .remove(KEY_LEGACY_RECOVERY_WRAPPED)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .apply()

        inMemoryMasterKey = masterKeyBytes
    }

    /**
     * Generates (or rotates) the 24-char Recovery Key while unlocked.
     * Also upgrades legacy vaults created before Recovery Keys were introduced.
     */
    fun regenerateRecoveryKey(): Result<String> = runCatching {
        val masterKeyBytes = inMemoryMasterKey ?: error("Unlock first to generate a Recovery Key.")
        val recoverySalt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val recoveryKeyFormatted = generateRecoveryKeyString()
        val normalized = normalizeRecoveryKey(recoveryKeyFormatted)
        val recoveryKek = deriveKeyEncryptionKey(normalized, recoverySalt)
        val wrappedByRecoveryKey = aesGcmEncryptBytes(masterKeyBytes, recoveryKek)

        prefs.edit()
            .putString(KEY_RECOVERY_SALT, Base64.encodeToString(recoverySalt, Base64.NO_WRAP))
            .putString(KEY_RECOVERY_KEY_WRAPPED, Base64.encodeToString(wrappedByRecoveryKey, Base64.NO_WRAP))
            .remove(KEY_LEGACY_RECOVERY_WRAPPED)
            .apply()

        recoveryKeyFormatted
    }

    fun changePassword(currentPassword: String, newPassword: String): Result<Unit> = runCatching {
        require(newPassword.length >= 6) { "New access key must be at least 6 characters." }
        val saltB64 = prefs.getString(KEY_PBKDF2_SALT, null) ?: error("Not initialized.")
        val wrappedB64 = prefs.getString(KEY_WRAPPED_MASTER, null) ?: error("Not initialized.")
        val salt = Base64.decode(saltB64, Base64.NO_WRAP)
        val wrapped = Base64.decode(wrappedB64, Base64.NO_WRAP)
        val masterKeyBytes = try {
            aesGcmDecryptBytes(wrapped, deriveKeyEncryptionKey(currentPassword, salt))
        } catch (_: Exception) {
            error("Current access key is incorrect.")
        }

        val newSalt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val newKek = deriveKeyEncryptionKey(newPassword, newSalt)
        val rewrapped = aesGcmEncryptBytes(masterKeyBytes, newKek)

        prefs.edit()
            .putString(KEY_PBKDF2_SALT, Base64.encodeToString(newSalt, Base64.NO_WRAP))
            .putString(KEY_WRAPPED_MASTER, Base64.encodeToString(rewrapped, Base64.NO_WRAP))
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .apply()

        inMemoryMasterKey = masterKeyBytes
    }

    fun exportCloudBackup(): VaultKeyBackup? {
        val salt = prefs.getString(KEY_PBKDF2_SALT, null) ?: return null
        val wrapped = prefs.getString(KEY_WRAPPED_MASTER, null) ?: return null
        val recSalt = prefs.getString(KEY_RECOVERY_SALT, null) ?: ""
        val recWrapped = prefs.getString(KEY_RECOVERY_KEY_WRAPPED, null) ?: ""
        if (salt.isBlank() || wrapped.isBlank() || recSalt.isBlank() || recWrapped.isBlank()) return null
        return VaultKeyBackup(
            pbkdf2Salt = salt,
            wrappedMaster = wrapped,
            recoverySalt = recSalt,
            recoveryWrappedMaster = recWrapped
        )
    }

    fun importCloudBackup(backup: VaultKeyBackup) {
        if (backup.pbkdf2Salt.isBlank() || backup.wrappedMaster.isBlank()) return
        prefs.edit()
            .putString(KEY_PBKDF2_SALT, backup.pbkdf2Salt)
            .putString(KEY_WRAPPED_MASTER, backup.wrappedMaster)
            .putString(KEY_RECOVERY_SALT, backup.recoverySalt)
            .putString(KEY_RECOVERY_KEY_WRAPPED, backup.recoveryWrappedMaster)
            .remove(KEY_LEGACY_RECOVERY_WRAPPED)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .apply()
    }

    fun wipeVaultKeys() {
        lockVault()
        prefs.edit().clear().apply()
    }

    fun lockVault() {
        inMemoryMasterKey?.fill(0)
        inMemoryMasterKey = null
    }

    fun encryptBytes(plainBytes: ByteArray): ByteArray {
        val key = requireUnlockedSecretKey()
        return aesGcmEncryptBytes(plainBytes, key)
    }

    fun decryptBytes(cipherBytes: ByteArray): ByteArray {
        val key = requireUnlockedSecretKey()
        return aesGcmDecryptBytes(cipherBytes, key)
    }

    /**
     * Chunked Authenticated AES-256-GCM Streaming (Format VLT2).
     *
     * Encrypts files of ANY size (including multi-GB 4K videos) using constant < 1 MB RAM
     * by splitting input into authenticated 256 KB AES-GCM chunks. Each chunk uses a unique
     * derived nonce and binds (chunkIndex, isFinal) via AAD to prevent reordering or truncation.
     */
    fun encryptStream(input: InputStream, output: OutputStream) {
        val key = requireUnlockedSecretKey()
        val baseNonce = ByteArray(GCM_IV_LENGTH).also { secureRandom.nextBytes(it) }
        val dos = DataOutputStream(BufferedOutputStream(output, STREAM_BUFFER_SIZE))

        dos.write(MAGIC_V2)
        dos.writeInt(CHUNK_SIZE)
        dos.write(baseNonce)

        val currentBuf = ByteArray(CHUNK_SIZE)
        val nextBuf = ByteArray(CHUNK_SIZE)
        var currentLen = readFullyUpTo(input, currentBuf)
        var chunkIndex = 0
        val cipher = Cipher.getInstance(TRANSFORMATION)

        if (currentLen == 0) {
            // Empty file: emit single authenticated final empty chunk
            writeEncryptedChunk(dos, cipher, key, baseNonce, chunkIndex, isFinal = true, currentBuf, 0)
        } else {
            while (currentLen > 0) {
                val nextLen = readFullyUpTo(input, nextBuf)
                val isFinal = nextLen == 0
                writeEncryptedChunk(dos, cipher, key, baseNonce, chunkIndex, isFinal, currentBuf, currentLen)
                chunkIndex++
                if (isFinal) break
                System.arraycopy(nextBuf, 0, currentBuf, 0, nextLen)
                currentLen = nextLen
            }
        }
        dos.flush()
    }

    /**
     * Decrypts VLT2 chunked AES-256-GCM streams in constant < 1 MB memory.
     * Transparently falls back to legacy V1 single-GCM decryption for files created earlier.
     */
    fun decryptStream(input: InputStream, output: OutputStream) {
        val key = requireUnlockedSecretKey()
        val firstFour = ByteArray(4)
        readExact(input, firstFour, 0, 4)

        if (firstFour.contentEquals(MAGIC_V2)) {
            val dis = DataInputStream(input)
            val chunkSize = dis.readInt()
            require(chunkSize in 1024..MAX_ALLOWED_CHUNK_SIZE) {
                "Corrupted file header (invalid chunk size)."
            }
            val baseNonce = ByteArray(GCM_IV_LENGTH)
            dis.readFully(baseNonce)

            val bos = BufferedOutputStream(output, STREAM_BUFFER_SIZE)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            var chunkIndex = 0
            var sawFinal = false

            while (!sawFinal) {
                val finalFlag = try {
                    dis.readUnsignedByte()
                } catch (_: EOFException) {
                    throw IllegalArgumentException("Encrypted file was unexpectedly truncated.")
                }
                val isFinal = when (finalFlag) {
                    0 -> false
                    1 -> true
                    else -> throw IllegalArgumentException("Corrupted chunk flag.")
                }
                val encLen = dis.readInt()
                require(encLen in 16..(chunkSize + 64)) {
                    "Corrupted encrypted chunk length."
                }
                val encBuf = ByteArray(encLen)
                dis.readFully(encBuf)

                val chunkIv = deriveChunkIv(baseNonce, chunkIndex)
                val aad = buildChunkAad(chunkIndex, isFinal)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, chunkIv))
                cipher.updateAAD(aad)
                val plainChunk = cipher.doFinal(encBuf)
                if (plainChunk.isNotEmpty()) {
                    bos.write(plainChunk)
                }
                chunkIndex++
                sawFinal = isFinal
            }
            bos.flush()
        } else {
            // Backward compatibility: legacy V1 single-GCM file (first 12 bytes = IV)
            val iv = ByteArray(GCM_IV_LENGTH)
            System.arraycopy(firstFour, 0, iv, 0, 4)
            readExact(input, iv, 4, GCM_IV_LENGTH - 4)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            CipherInputStream(input, cipher).use { cis ->
                val buffer = ByteArray(16 * 1024)
                var read = cis.read(buffer)
                while (read != -1) {
                    output.write(buffer, 0, read)
                    read = cis.read(buffer)
                }
                output.flush()
            }
        }
    }

    private fun writeEncryptedChunk(
        dos: DataOutputStream,
        cipher: Cipher,
        key: SecretKey,
        baseNonce: ByteArray,
        chunkIndex: Int,
        isFinal: Boolean,
        plainBuf: ByteArray,
        plainLen: Int
    ) {
        val chunkIv = deriveChunkIv(baseNonce, chunkIndex)
        val aad = buildChunkAad(chunkIndex, isFinal)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, chunkIv))
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plainBuf, 0, plainLen)
        dos.writeByte(if (isFinal) 1 else 0)
        dos.writeInt(encrypted.size)
        dos.write(encrypted)
    }

    private fun deriveChunkIv(baseNonce: ByteArray, chunkIndex: Int): ByteArray {
        val iv = baseNonce.copyOf()
        iv[8] = (iv[8].toInt() xor ((chunkIndex ushr 24) and 0xFF)).toByte()
        iv[9] = (iv[9].toInt() xor ((chunkIndex ushr 16) and 0xFF)).toByte()
        iv[10] = (iv[10].toInt() xor ((chunkIndex ushr 8) and 0xFF)).toByte()
        iv[11] = (iv[11].toInt() xor (chunkIndex and 0xFF)).toByte()
        return iv
    }

    private fun buildChunkAad(chunkIndex: Int, isFinal: Boolean): ByteArray {
        return ByteBuffer.allocate(5)
            .putInt(chunkIndex)
            .put(if (isFinal) 1.toByte() else 0.toByte())
            .array()
    }

    private fun readFullyUpTo(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read == -1) break
            total += read
        }
        return total
    }

    private fun readExact(input: InputStream, buffer: ByteArray, offset: Int, length: Int) {
        var filled = 0
        while (filled < length) {
            val read = input.read(buffer, offset + filled, length - filled)
            if (read == -1) throw IllegalArgumentException("Encrypted file is truncated or corrupt.")
            filled += read
        }
    }

    private fun recordFailedAttempt(): UnlockResult {
        val attempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        return if (attempts >= MAX_ATTEMPTS_BEFORE_LOCKOUT) {
            val exponent = (attempts - MAX_ATTEMPTS_BEFORE_LOCKOUT).coerceAtMost(5)
            val cooldownMs = BASE_LOCKOUT_MS * (1L shl exponent)
            val lockoutUntil = System.currentTimeMillis() + cooldownMs
            prefs.edit()
                .putInt(KEY_FAILED_ATTEMPTS, attempts)
                .putLong(KEY_LOCKOUT_UNTIL, lockoutUntil)
                .apply()
            UnlockResult.LockedOut(cooldownMs)
        } else {
            prefs.edit().putInt(KEY_FAILED_ATTEMPTS, attempts).apply()
            UnlockResult.WrongPassword(MAX_ATTEMPTS_BEFORE_LOCKOUT - attempts)
        }
    }

    private fun generateRecoveryKeyString(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val groups = (0 until 6).map {
            buildString {
                repeat(4) { append(alphabet[secureRandom.nextInt(alphabet.length)]) }
            }
        }
        return groups.joinToString("-")
    }

    private fun normalizeRecoveryKey(raw: String): String =
        raw.uppercase().filter { it.isLetterOrDigit() }

    private fun requireUnlockedSecretKey(): SecretKey {
        val bytes = inMemoryMasterKey ?: throw IllegalStateException("Storage index is locked.")
        return SecretKeySpec(bytes, "AES")
    }

    private fun deriveKeyEncryptionKey(password: String, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun aesGcmEncryptBytes(plain: ByteArray, key: SecretKey): ByteArray {
        val iv = ByteArray(GCM_IV_LENGTH).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val encrypted = cipher.doFinal(plain)
        return iv + encrypted
    }

    private fun aesGcmDecryptBytes(blob: ByteArray, key: SecretKey): ByteArray {
        require(blob.size > GCM_IV_LENGTH) { "Encrypted payload too short." }
        val iv = blob.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = blob.copyOfRange(GCM_IV_LENGTH, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private companion object {
        val MAGIC_V2 = byteArrayOf('V'.code.toByte(), 'L'.code.toByte(), 'T'.code.toByte(), '2'.code.toByte())
        const val CHUNK_SIZE = 256 * 1024 // 256 KB chunks -> constant < 1 MB RAM for huge videos
        const val MAX_ALLOWED_CHUNK_SIZE = 4 * 1024 * 1024
        const val STREAM_BUFFER_SIZE = 64 * 1024

        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_LENGTH = 12
        const val GCM_TAG_BITS = 128
        const val PBKDF2_ITERATIONS = 120_000
        const val MAX_ATTEMPTS_BEFORE_LOCKOUT = 5
        const val BASE_LOCKOUT_MS = 30_000L

        const val KEY_PBKDF2_SALT = "pbkdf2_salt"
        const val KEY_WRAPPED_MASTER = "wrapped_master"
        const val KEY_RECOVERY_SALT = "recovery_key_salt"
        const val KEY_RECOVERY_KEY_WRAPPED = "recovery_key_wrapped_master"
        const val KEY_LEGACY_RECOVERY_WRAPPED = "recovery_wrapped_master"
        const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        const val KEY_LOCKOUT_UNTIL = "lockout_until"
    }
}

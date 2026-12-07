package com.example.friends

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class ChatKeyCloudBackup(
    val publicKeyB64: String,
    val encryptedPrivateKeyB64: String,
    val saltB64: String
)

/**
 * End-to-End Encryption engine for mutual-friend chat:
 * - Default mode: ECDH P-256 (secp256r1) pairwise key agreement -> SHA-256 -> AES-256-GCM.
 * - Persistent Account Key Backup: The user's ECDH P-256 identity keypair is backed up in an
 *   account-bound AES-256-GCM envelope in their owner-only Firestore path (`users/{uid}/chat_keys/primary`)
 *   and cached locally with Android Keystore + fallback wrapping, so app updates, reinstalls,
 *   or logging into another device NEVER rotate the encryption key or break old chat history.
 * - Custom Passphrase mode: optional extra shared secret passphrase (PBKDF2-HMAC-SHA256 -> AES-256-GCM).
 */
class ChatCryptoManager(
    context: Context,
    private val userId: String
) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "tasksync_e2e_chat_${userId.take(24)}",
        Context.MODE_PRIVATE
    )
    private val secureRandom = SecureRandom()
    private val keystoreAlias = "tasksync_chat_wrap_${userId.take(24)}"

    private var cachedKeyPair: KeyPair? = null

    @Synchronized
    fun hasValidLocalKeyPair(): Boolean {
        if (cachedKeyPair != null) return true
        return tryRestoreLocalKeyPair() != null
    }

    fun getOrCreatePublicKeyBase64(): String {
        val kp = getOrCreateKeyPair()
        return Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
    }

    /**
     * Exports the current ECDH identity keypair wrapped with an account-bound AES-256-GCM key
     * so it can be restored automatically across app updates, reinstalls, and new devices.
     */
    @Synchronized
    fun exportCloudKeyBackup(): ChatKeyCloudBackup {
        val kp = getOrCreateKeyPair()
        val pubB64 = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val wrapKey = deriveAccountWrapKey(salt)
        val iv = ByteArray(GCM_IV_LENGTH).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD("TaskSync-ChatIdentity-v1|$userId".toByteArray(Charsets.UTF_8))
        val encPriv = cipher.doFinal(kp.private.encoded)
        val encPrivB64 = Base64.encodeToString(iv + encPriv, Base64.NO_WRAP)
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        // Also persist this update-resilient backup locally so Keystore resets never rotate keys
        prefs.edit()
            .putString(KEY_PUB, pubB64)
            .putString(KEY_ACCOUNT_WRAPPED_PRIV, encPrivB64)
            .putString(KEY_ACCOUNT_WRAP_SALT, saltB64)
            .apply()
        return ChatKeyCloudBackup(
            publicKeyB64 = pubB64,
            encryptedPrivateKeyB64 = encPrivB64,
            saltB64 = saltB64
        )
    }

    /**
     * Restores the account's original ECDH identity keypair from Firestore backup so all existing
     * and future encrypted chats decrypt seamlessly without key changes on app updates or reinstalls.
     */
    @Synchronized
    fun importCloudKeyBackup(backup: ChatKeyCloudBackup): Boolean {
        return runCatching {
            val pubBytes = Base64.decode(backup.publicKeyB64, Base64.NO_WRAP)
            val salt = Base64.decode(backup.saltB64, Base64.NO_WRAP)
            val rawEnc = Base64.decode(backup.encryptedPrivateKeyB64, Base64.NO_WRAP)
            require(rawEnc.size > GCM_IV_LENGTH + 16) { "Invalid backup envelope" }

            val iv = rawEnc.copyOfRange(0, GCM_IV_LENGTH)
            val body = rawEnc.copyOfRange(GCM_IV_LENGTH, rawEnc.size)
            val wrapKey = deriveAccountWrapKey(salt)
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD("TaskSync-ChatIdentity-v1|$userId".toByteArray(Charsets.UTF_8))
            val privBytes = cipher.doFinal(body)

            val kf = KeyFactory.getInstance("EC")
            val pub: PublicKey = kf.generatePublic(X509EncodedKeySpec(pubBytes))
            val priv: PrivateKey = kf.generatePrivate(PKCS8EncodedKeySpec(privBytes))
            val restored = KeyPair(pub, priv)

            persistKeyPairLocally(restored, backup.encryptedPrivateKeyB64, backup.saltB64)
            cachedKeyPair = restored
            true
        }.getOrDefault(false)
    }

    fun getCustomPassphrase(chatId: String): String {
        return prefs.getString("pass_$chatId", "") ?: ""
    }

    fun setCustomPassphrase(chatId: String, passphrase: String) {
        val clean = passphrase.trim()
        if (clean.isEmpty()) {
            prefs.edit().remove("pass_$chatId").apply()
        } else {
            prefs.edit().putString("pass_$chatId", clean).apply()
        }
    }

    fun getCachedPeerPublicKey(peerUid: String): String? {
        if (peerUid.isBlank()) return null
        return prefs.getString("peer_pub_$peerUid", null)?.takeIf { it.isNotBlank() }
    }

    fun cachePeerPublicKey(peerUid: String, publicKeyB64: String?) {
        val clean = publicKeyB64?.trim().orEmpty()
        if (peerUid.isBlank() || clean.isEmpty()) return
        if (prefs.getString("peer_pub_$peerUid", null) != clean) {
            prefs.edit().putString("peer_pub_$peerUid", clean).apply()
        }
    }

    /**
     * Encrypts plaintext into Base64(IV[12] + AES-256-GCM ciphertext + 16B auth tag).
     * Returns Pair(ciphertextBase64, encryptionMode).
     */
    fun encryptMessage(
        chatId: String,
        peerPublicKeyB64: String?,
        plaintext: String
    ): Result<Pair<String, String>> = runCatching {
        val customPass = getCustomPassphrase(chatId)
        val (aesKey, mode) = deriveChatAesKey(chatId, peerPublicKeyB64, customPass)
        val iv = ByteArray(GCM_IV_LENGTH).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(chatId.toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val payload = Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
        payload to mode
    }

    /**
     * Decrypts a Base64 AES-256-GCM message using either ECDH P-256 or custom shared passphrase.
     */
    fun decryptMessage(
        chatId: String,
        peerPublicKeyB64: String?,
        ciphertextB64: String,
        encryptionMode: String
    ): String {
        val customPass = getCustomPassphrase(chatId)
        return runCatching {
            val aesKey = when (encryptionMode) {
                MODE_PASSPHRASE -> {
                    require(customPass.isNotEmpty()) { "Passphrase required" }
                    derivePassphraseKey(chatId, customPass)
                }
                else -> {
                    val (key, _) = deriveChatAesKey(chatId, peerPublicKeyB64, customPass)
                    key
                }
            }
            val raw = Base64.decode(ciphertextB64, Base64.NO_WRAP)
            require(raw.size > GCM_IV_LENGTH + 16) { "Payload too short" }
            val iv = raw.copyOfRange(0, GCM_IV_LENGTH)
            val body = raw.copyOfRange(GCM_IV_LENGTH, raw.size)
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(chatId.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(body), Charsets.UTF_8)
        }.getOrElse {
            if (encryptionMode == MODE_PASSPHRASE) {
                "🔒 Encrypted with custom passphrase — tap key icon to unlock"
            } else {
                "🔒 Encrypted message (keys syncing or older key)"
            }
        }
    }

    /**
     * Encrypts arbitrary binary media/document bytes into Base64(IV[12] + AES-256-GCM ciphertext).
     */
    fun encryptBytes(
        chatId: String,
        peerPublicKeyB64: String?,
        plainBytes: ByteArray
    ): Result<Pair<String, String>> = runCatching {
        val customPass = getCustomPassphrase(chatId)
        val (aesKey, mode) = deriveChatAesKey(chatId, peerPublicKeyB64, customPass)
        val iv = ByteArray(GCM_IV_LENGTH).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(chatId.toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(plainBytes)
        Base64.encodeToString(iv + encrypted, Base64.NO_WRAP) to mode
    }

    /**
     * Decrypts Base64 AES-256-GCM binary media/document bytes back to raw ByteArray.
     */
    fun decryptBytes(
        chatId: String,
        peerPublicKeyB64: String?,
        ciphertextB64: String,
        encryptionMode: String
    ): Result<ByteArray> = runCatching {
        val customPass = getCustomPassphrase(chatId)
        val aesKey = when (encryptionMode) {
            MODE_PASSPHRASE -> {
                require(customPass.isNotEmpty()) { "Passphrase required to decrypt attachment." }
                derivePassphraseKey(chatId, customPass)
            }
            else -> {
                val (key, _) = deriveChatAesKey(chatId, peerPublicKeyB64, customPass)
                key
            }
        }
        val raw = Base64.decode(ciphertextB64, Base64.NO_WRAP)
        require(raw.size > GCM_IV_LENGTH + 16) { "Encrypted media payload too short." }
        val iv = raw.copyOfRange(0, GCM_IV_LENGTH)
        val body = raw.copyOfRange(GCM_IV_LENGTH, raw.size)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(chatId.toByteArray(Charsets.UTF_8))
        cipher.doFinal(body)
    }

    private fun deriveChatAesKey(
        chatId: String,
        peerPublicKeyB64: String?,
        customPassphrase: String
    ): Pair<SecretKey, String> {
        if (customPassphrase.isNotEmpty()) {
            return derivePassphraseKey(chatId, customPassphrase) to MODE_PASSPHRASE
        }
        require(!peerPublicKeyB64.isNullOrBlank()) {
            "Peer's encryption key is not published yet. Ask them to open Chats once, or set a Custom Passphrase."
        }
        val myPrivateKey = getOrCreateKeyPair().private
        val peerPublicBytes = Base64.decode(peerPublicKeyB64, Base64.NO_WRAP)
        val peerPublicKey: PublicKey = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(peerPublicBytes))

        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(myPrivateKey)
        agreement.doPhase(peerPublicKey, true)
        val sharedSecret = agreement.generateSecret()

        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(sharedSecret)
        digest.update("|TaskSync-E2E-v1|".toByteArray(Charsets.UTF_8))
        digest.update(chatId.toByteArray(Charsets.UTF_8))
        val keyBytes = digest.digest()
        sharedSecret.fill(0)

        return SecretKeySpec(keyBytes, "AES") to MODE_ECDH
    }

    private fun derivePassphraseKey(chatId: String, passphrase: String): SecretKey {
        val salt = MessageDigest.getInstance("SHA-256")
            .digest("TaskSync-PassChat-$chatId".toByteArray(Charsets.UTF_8))
            .copyOf(16)
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 60_000, 256)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun deriveAccountWrapKey(salt: ByteArray): SecretKey {
        val spec = PBEKeySpec("TaskSync-AccountKey-v1|$userId".toCharArray(), salt, 80_000, 256)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun tryRestoreLocalKeyPair(): KeyPair? {
        val storedPub = prefs.getString(KEY_PUB, null)
        if (storedPub.isNullOrBlank()) return null

        // 1. Try Android Keystore wrapped private key
        val storedWrappedPriv = prefs.getString(KEY_WRAPPED_PRIV, null)
        if (!storedWrappedPriv.isNullOrBlank()) {
            val restored = runCatching {
                val pubBytes = Base64.decode(storedPub, Base64.NO_WRAP)
                val privBytes = unwrapWithKeystore(Base64.decode(storedWrappedPriv, Base64.NO_WRAP))
                val kf = KeyFactory.getInstance("EC")
                val pub: PublicKey = kf.generatePublic(X509EncodedKeySpec(pubBytes))
                val priv: PrivateKey = kf.generatePrivate(PKCS8EncodedKeySpec(privBytes))
                KeyPair(pub, priv)
            }.getOrNull()
            if (restored != null) return restored
        }

        // 2. Fallback: Try account-bound wrapped private key (survives Keystore invalidation across APK updates)
        val acctPrivB64 = prefs.getString(KEY_ACCOUNT_WRAPPED_PRIV, null)
        val acctSaltB64 = prefs.getString(KEY_ACCOUNT_WRAP_SALT, null)
        if (!acctPrivB64.isNullOrBlank() && !acctSaltB64.isNullOrBlank()) {
            val restored = runCatching {
                val pubBytes = Base64.decode(storedPub, Base64.NO_WRAP)
                val salt = Base64.decode(acctSaltB64, Base64.NO_WRAP)
                val rawEnc = Base64.decode(acctPrivB64, Base64.NO_WRAP)
                val iv = rawEnc.copyOfRange(0, GCM_IV_LENGTH)
                val body = rawEnc.copyOfRange(GCM_IV_LENGTH, rawEnc.size)
                val wrapKey = deriveAccountWrapKey(salt)
                val cipher = Cipher.getInstance(AES_GCM)
                cipher.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD("TaskSync-ChatIdentity-v1|$userId".toByteArray(Charsets.UTF_8))
                val privBytes = cipher.doFinal(body)
                val kf = KeyFactory.getInstance("EC")
                val pub: PublicKey = kf.generatePublic(X509EncodedKeySpec(pubBytes))
                val priv: PrivateKey = kf.generatePrivate(PKCS8EncodedKeySpec(privBytes))
                val kp = KeyPair(pub, priv)
                // Re-wrap with fresh Keystore key if available
                persistKeyPairLocally(kp, acctPrivB64, acctSaltB64)
                kp
            }.getOrNull()
            if (restored != null) return restored
        }
        return null
    }

    private fun persistKeyPairLocally(
        kp: KeyPair,
        accountWrappedPrivB64: String? = null,
        accountWrapSaltB64: String? = null
    ) {
        val pubB64 = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
        val ksWrappedB64 = runCatching {
            Base64.encodeToString(wrapWithKeystore(kp.private.encoded), Base64.NO_WRAP)
        }.getOrNull()

        val editor = prefs.edit().putString(KEY_PUB, pubB64)
        if (!ksWrappedB64.isNullOrBlank()) {
            editor.putString(KEY_WRAPPED_PRIV, ksWrappedB64)
        }
        if (!accountWrappedPrivB64.isNullOrBlank() && !accountWrapSaltB64.isNullOrBlank()) {
            editor.putString(KEY_ACCOUNT_WRAPPED_PRIV, accountWrappedPrivB64)
            editor.putString(KEY_ACCOUNT_WRAP_SALT, accountWrapSaltB64)
        }
        editor.apply()
    }

    @Synchronized
    private fun getOrCreateKeyPair(): KeyPair {
        cachedKeyPair?.let { return it }

        tryRestoreLocalKeyPair()?.let { restored ->
            cachedKeyPair = restored
            return restored
        }

        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        val generated = kpg.generateKeyPair()

        // Create both Keystore-wrapped and update-resilient account-wrapped copies
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val wrapKey = deriveAccountWrapKey(salt)
        val iv = ByteArray(GCM_IV_LENGTH).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD("TaskSync-ChatIdentity-v1|$userId".toByteArray(Charsets.UTF_8))
        val encPriv = cipher.doFinal(generated.private.encoded)

        persistKeyPairLocally(
            kp = generated,
            accountWrappedPrivB64 = Base64.encodeToString(iv + encPriv, Base64.NO_WRAP),
            accountWrapSaltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        )

        cachedKeyPair = generated
        return generated
    }

    private fun getOrCreateKeystoreWrapKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(keystoreAlias, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        kg.init(
            KeyGenParameterSpec.Builder(
                keystoreAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return kg.generateKey()
    }

    private fun wrapWithKeystore(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreWrapKey())
        val iv = cipher.iv
        val enc = cipher.doFinal(plain)
        return byteArrayOf(iv.size.toByte()) + iv + enc
    }

    private fun unwrapWithKeystore(blob: ByteArray): ByteArray {
        val ivLen = blob[0].toInt() and 0xFF
        val iv = blob.copyOfRange(1, 1 + ivLen)
        val enc = blob.copyOfRange(1 + ivLen, blob.size)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreWrapKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(enc)
    }

    companion object {
        const val MODE_ECDH = "ECDH_AES256_GCM"
        const val MODE_PASSPHRASE = "PASSPHRASE_AES256_GCM"

        fun isDecryptionFailurePlaceholder(text: String): Boolean {
            return text.startsWith("🔒 Encrypted")
        }

        fun computeChatId(uidA: String, uidB: String): String =
            if (uidA < uidB) "${uidA}_${uidB}" else "${uidB}_${uidA}"

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        private const val KEY_PUB = "ec_pub_spki"
        private const val KEY_WRAPPED_PRIV = "ec_priv_wrapped"
        private const val KEY_ACCOUNT_WRAPPED_PRIV = "ec_priv_acct_wrapped"
        private const val KEY_ACCOUNT_WRAP_SALT = "ec_priv_acct_salt"
    }
}

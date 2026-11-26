package com.example.vault

import com.example.data.OperationType
import com.example.data.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import androidx.annotation.Keep
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class VaultKeyBackup(
    val pbkdf2Salt: String = "",
    val wrappedMaster: String = "",
    val recoverySalt: String = "",
    val recoveryWrappedMaster: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

/**
 * Syncs zero-knowledge wrapped vault key blobs to /users/{uid}/vault_config/primary
 * so reinstalling the app and signing in never asks the user to create a new PIN/Access Key
 * if one was already created for their account.
 */
class VaultCloudConfigRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    suspend fun fetchVaultConfig(userId: String): Result<VaultKeyBackup?> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || uid != userId) {
            return Result.failure(IllegalStateException("Not signed in as owner"))
        }
        val path = "users/$userId/vault_config/primary"
        return try {
            val snap = db.collection("users").document(userId)
                .collection("vault_config").document("primary")
                .get().await()
            if (!snap.exists()) {
                Result.success(null)
            } else {
                val backup = snap.toObject(
                    VaultKeyBackup::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                if (backup != null && backup.pbkdf2Salt.isNotBlank() && backup.wrappedMaster.isNotBlank()) {
                    Result.success(backup)
                } else {
                    Result.success(null)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun saveVaultConfig(userId: String, backup: VaultKeyBackup): Result<Unit> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || uid != userId) {
            return Result.failure(IllegalStateException("Not signed in as owner"))
        }
        val docRef = db.collection("users").document(userId)
            .collection("vault_config").document("primary")
        return try {
            val existing = runCatching { docRef.get().await() }.getOrNull()
            if (existing != null && existing.exists()) {
                docRef.update(
                    mapOf(
                        "pbkdf2Salt" to backup.pbkdf2Salt,
                        "wrappedMaster" to backup.wrappedMaster,
                        "recoverySalt" to backup.recoverySalt,
                        "recoveryWrappedMaster" to backup.recoveryWrappedMaster,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "pbkdf2Salt" to backup.pbkdf2Salt,
                        "wrappedMaster" to backup.wrappedMaster,
                        "recoverySalt" to backup.recoverySalt,
                        "recoveryWrappedMaster" to backup.recoveryWrappedMaster,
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

    suspend fun deleteVaultConfig(userId: String): Result<Unit> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || uid != userId) {
            return Result.failure(IllegalStateException("Not signed in as owner"))
        }
        val docRef = db.collection("users").document(userId)
            .collection("vault_config").document("primary")
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }
}

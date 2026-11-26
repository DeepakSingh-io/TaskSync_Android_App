package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private tailrec fun Context.findSyncActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findSyncActivity()
    else -> null
}

/**
 * Manages an independent secondary FirebaseApp ("cloud_sync_account") so the user can choose
 * a SEPARATE Google account specifically for Cloud Sync (Tasks & Projects) inside Cloud Sync
 * without changing their main app account (Profile, Friends, Chats, Calls, Vault).
 */
object CloudSyncAccountManager {
    private const val TAG = "CloudSyncAccountMgr"
    private const val SYNC_APP_NAME = "cloud_sync_account"

    @Volatile
    private var cachedSyncApp: FirebaseApp? = null

    @Synchronized
    fun getOrCreateSyncApp(context: Context): FirebaseApp {
        cachedSyncApp?.let { return it }
        val existing = FirebaseApp.getApps(context.applicationContext)
            .firstOrNull { it.name == SYNC_APP_NAME }
        if (existing != null) {
            cachedSyncApp = existing
            return existing
        }
        val defaultApp = FirebaseApp.getInstance()
        val created = FirebaseApp.initializeApp(
            context.applicationContext,
            defaultApp.options,
            SYNC_APP_NAME
        )
        cachedSyncApp = created
        return created
    }

    fun getSyncAuth(context: Context): FirebaseAuth =
        FirebaseAuth.getInstance(getOrCreateSyncApp(context))

    fun getConfiguredSyncFirestore(context: Context): FirebaseFirestore {
        val appContext = context.applicationContext
        val syncApp = getOrCreateSyncApp(appContext)
        val databaseId = appContext.getString(R.string.firestore_database_id)
        val instance = FirebaseFirestore.getInstance(syncApp, databaseId)
        try {
            val settings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(
                    PersistentCacheSettings.newBuilder()
                        .setSizeBytes(FirebaseFirestoreSettings.CACHE_SIZE_UNLIMITED)
                        .build()
                )
                .build()
            instance.firestoreSettings = settings
        } catch (e: IllegalStateException) {
            Log.d(TAG, "Secondary sync Firestore settings already initialized: ${e.message}")
        }
        return instance
    }

    /**
     * Opens the Google Account Chooser right on top of Cloud Sync and signs ONLY the
     * Cloud Sync FirebaseAuth instance into the chosen Google account.
     * The main app account (Firebase.auth) is NEVER modified or signed out.
     */
    fun switchCloudSyncAccount(
        context: Context,
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onSwitchSuccess: (email: String?, usedMainAccount: Boolean) -> Unit = { _, _ -> },
        onSwitchError: (String) -> Unit = {}
    ) {
        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            onSwitchError("Google Sign-In configuration missing")
            return
        }
        val activity = context.findSyncActivity()
        if (activity == null) {
            onSwitchError("Unable to open Google account chooser")
            return
        }
        scope.launch {
            try {
                runCatching {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                }
                val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(signInOption)
                    .build()
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    val syncAuth = getSyncAuth(context)
                    val primaryUid = Firebase.auth.currentUser?.uid
                    var chosenEmail: String? = null
                    var matchedMain = false
                    withContext(NonCancellable) {
                        val result = syncAuth.signInWithCredential(
                            GoogleAuthProvider.getCredential(token, null)
                        ).await()
                        val signedInUser = result.user
                        chosenEmail = signedInUser?.email
                        if (signedInUser != null && signedInUser.uid == primaryUid) {
                            // User picked the same Google account as their main app account:
                            // sign out secondary auth so Cloud Sync shares the primary instance cleanly.
                            syncAuth.signOut()
                            matchedMain = true
                        }
                    }
                    onSwitchSuccess(chosenEmail, matchedMain)
                } else {
                    onSwitchError("Unexpected credential type received")
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Cloud Sync account switch cancelled: ${e.message}", e)
            } catch (e: Exception) {
                Log.e(TAG, "Cloud Sync account switch failed", e)
                onSwitchError(e.localizedMessage ?: "Couldn't change Cloud Sync account")
            }
        }
    }

    /**
     * Reverts Cloud Sync back to the primary whole-app Google account without signing out of the app.
     */
    fun resetToPrimaryAppAccount(context: Context) {
        runCatching {
            getSyncAuth(context).signOut()
        }.onFailure { err ->
            Log.w(TAG, "Failed to reset secondary Cloud Sync account", err)
        }
    }
}

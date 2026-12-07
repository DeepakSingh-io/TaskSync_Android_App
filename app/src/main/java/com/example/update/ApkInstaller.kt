package com.example.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

sealed class ApkInstallLaunchResult {
    data object SessionCommitted : ApkInstallLaunchResult()
    data object NeedsUnknownSourcesPermission : ApkInstallLaunchResult()
    data class SecurityRejected(val message: String) : ApkInstallLaunchResult()
    data class Failed(val message: String) : ApkInstallLaunchResult()
}

sealed class PackageInstallOutcome {
    data class PendingUserAction(val confirmationIntent: Intent) : PackageInstallOutcome()
    data class Success(val versionName: String, val versionCode: Long) : PackageInstallOutcome()
    data class Cancelled(val message: String) : PackageInstallOutcome()
    data class Failure(val statusCode: Int, val message: String) : PackageInstallOutcome()
}

/**
 * Abstraction for installing a verified APK via Android PackageInstaller,
 * injectable for deterministic unit and Robolectric tests.
 */
interface ApkInstallLauncher {
    fun canRequestPackageInstalls(context: Context): Boolean
    fun createUnknownSourcesSettingsIntent(context: Context): Intent
    suspend fun launchInstall(
        context: Context,
        apkFile: File,
        manifest: UpdateManifest,
        installedVersionCode: Long,
        expectedPinnedCertSha256: String?,
        metadataReader: ApkMetadataReader
    ): ApkInstallLaunchResult
}

/**
 * Production Android PackageInstaller implementation (API 24–36).
 * - Checks Android 8.0+ unknown-source install permission before opening a session
 * - Re-verifies SHA-256, packageName, anti-downgrade, and pinned signing cert immediately prior to commit
 * - Forces system user confirmation dialog so Android handles install confirmation natively
 */
object PackageInstallerApkLauncher : ApkInstallLauncher {

    const val ACTION_INSTALL_COMMIT_RESULT = "com.aistudio.tasksync.ACTION_UPDATE_INSTALL_RESULT"
    const val EXTRA_TARGET_VERSION_NAME = "extra_target_version_name"
    const val EXTRA_TARGET_VERSION_CODE = "extra_target_version_code"

    private const val INSTALL_RESULT_REQUEST_CODE = 7401
    private const val COPY_BUFFER_SIZE = 32 * 1024

    override fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    override fun createUnknownSourcesSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    override suspend fun launchInstall(
        context: Context,
        apkFile: File,
        manifest: UpdateManifest,
        installedVersionCode: Long,
        expectedPinnedCertSha256: String?,
        metadataReader: ApkMetadataReader
    ): ApkInstallLaunchResult = withContext(Dispatchers.IO) {
        if (!canRequestPackageInstalls(context)) {
            return@withContext ApkInstallLaunchResult.NeedsUnknownSourcesPermission
        }

        // Defense-in-depth re-verification right before committing to PackageInstaller
        val verification = UpdateSecurityVerifier.verifyDownloadedApk(
            apkFile = apkFile,
            manifest = manifest,
            installedPackageName = context.packageName,
            installedVersionCode = installedVersionCode,
            expectedPinnedCertSha256 = expectedPinnedCertSha256,
            metadataReader = metadataReader
        )
        if (verification is UpdateVerificationResult.Failed) {
            runCatching { apkFile.delete() }
            return@withContext ApkInstallLaunchResult.SecurityRejected(verification.message)
        }

        val appContext = context.applicationContext
        val installer = appContext.packageManager.packageInstaller
        var sessionId = -1
        var session: PackageInstaller.Session? = null

        try {
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                setAppPackageName(appContext.packageName)
                setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
            }

            sessionId = installer.createSession(params)
            session = installer.openSession(sessionId)

            session.openWrite("mediachat_update_${manifest.versionCode}.apk", 0L, apkFile.length()).use { out ->
                FileInputStream(apkFile).use { input ->
                    val buffer = ByteArray(COPY_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                    }
                }
                session.fsync(out)
            }

            val callbackIntent = Intent(appContext, UpdateInstallResultReceiver::class.java).apply {
                action = ACTION_INSTALL_COMMIT_RESULT
                setPackage(appContext.packageName)
                putExtra(EXTRA_TARGET_VERSION_NAME, manifest.versionName)
                putExtra(EXTRA_TARGET_VERSION_CODE, manifest.versionCode)
            }

            val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appContext,
                INSTALL_RESULT_REQUEST_CODE,
                callbackIntent,
                pendingFlags
            )

            session.commit(pendingIntent.intentSender)
            session.close()
            session = null
            ApkInstallLaunchResult.SessionCommitted
        } catch (se: SecurityException) {
            runCatching { session?.abandon() }
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            ApkInstallLaunchResult.NeedsUnknownSourcesPermission
        } catch (e: Exception) {
            runCatching { session?.abandon() }
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            ApkInstallLaunchResult.Failed(
                e.localizedMessage ?: "Failed to prepare Android package installation session."
            )
        } finally {
            runCatching { session?.close() }
        }
    }

    fun parseInstallResultIntent(intent: Intent): PackageInstallOutcome {
        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE
        )
        val rawMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val versionName = intent.getStringExtra(EXTRA_TARGET_VERSION_NAME).orEmpty()
        val versionCode = intent.getLongExtra(EXTRA_TARGET_VERSION_CODE, 0L)

        return when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java
                )
                if (confirmIntent != null) {
                    PackageInstallOutcome.PendingUserAction(confirmIntent)
                } else {
                    PackageInstallOutcome.Failure(
                        statusCode = status,
                        message = "Android did not provide an installation confirmation dialog."
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                PackageInstallOutcome.Success(
                    versionName = versionName,
                    versionCode = versionCode
                )
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                PackageInstallOutcome.Cancelled(
                    message = "Installation was cancelled."
                )
            }

            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                PackageInstallOutcome.Failure(
                    statusCode = status,
                    message = "Installation failed: signing signature conflict with the currently installed app."
                )
            }

            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                PackageInstallOutcome.Failure(
                    statusCode = status,
                    message = "Installation failed: this APK is not compatible with your device."
                )
            }

            PackageInstaller.STATUS_FAILURE_INVALID -> {
                PackageInstallOutcome.Failure(
                    statusCode = status,
                    message = "Installation failed: the APK package is invalid or corrupted."
                )
            }

            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                PackageInstallOutcome.Failure(
                    statusCode = status,
                    message = "Installation failed: insufficient device storage space."
                )
            }

            PackageInstaller.STATUS_FAILURE_BLOCKED -> {
                PackageInstallOutcome.Failure(
                    statusCode = status,
                    message = "Installation was blocked by device policy or security settings."
                )
            }

            else -> {
                val detail = rawMsg.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                PackageInstallOutcome.Failure(
                    statusCode = status,
                    message = "Installation failed$detail."
                )
            }
        }
    }
}

/**
 * Internal-only receiver registered in AndroidManifest.xml (android:exported="false")
 * to handle Android PackageInstaller session commit callbacks.
 */
class UpdateInstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PackageInstallerApkLauncher.ACTION_INSTALL_COMMIT_RESULT) return
        val outcome = PackageInstallerApkLauncher.parseInstallResultIntent(intent)
        AppUpdateManager.onPackageInstallOutcome(context.applicationContext, outcome)
    }
}

/**
 * Internal-only receiver for the Cancel button inside the download progress notification.
 */
class UpdateDownloadCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UpdateNotificationHelper.ACTION_CANCEL_UPDATE_DOWNLOAD) return
        AppUpdateManager.cancelDownload(context.applicationContext)
    }
}

package com.example.update

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.BuildConfig
import com.example.settings.AppSettingsStore
import com.example.settings.BackgroundDataPolicy
import java.io.File

/**
 * Reliable WorkManager background worker that downloads a signed MediaChat APK over HTTPS,
 * supports HTTP Range resumption for interrupted downloads, reports live progress & notifications,
 * and verifies SHA-256 + signing certificate before promoting the APK to verified storage.
 */
class ApkDownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val KEY_APK_URL = "apk_url"
        const val KEY_MANIFEST_HOST = "manifest_host"
        const val KEY_VERSION_CODE = "version_code"
        const val KEY_VERSION_NAME = "version_name"
        const val KEY_MIN_SUPPORTED = "min_supported"
        const val KEY_MANDATORY = "mandatory"
        const val KEY_SHA256 = "sha256"
        const val KEY_FILE_SIZE_BYTES = "file_size_bytes"
        const val KEY_RELEASE_NOTES = "release_notes"
        const val KEY_PINNED_CERT_SHA256 = "pinned_cert_sha256"

        const val KEY_PROGRESS_BYTES = "progress_bytes"
        const val KEY_TOTAL_BYTES = "total_bytes"
        const val KEY_PROGRESS_PERCENT = "progress_percent"
        const val KEY_IS_RESUMING = "is_resuming"
        const val KEY_STAGE = "stage"

        const val STAGE_DOWNLOADING = "DOWNLOADING"
        const val STAGE_VERIFYING = "VERIFYING"

        const val KEY_OUTPUT_APK_PATH = "output_apk_path"
        const val KEY_ERROR_MESSAGE = "error_message"
        const val KEY_IS_SECURITY_ERROR = "is_security_error"
        const val KEY_IS_RATE_LIMITED = "is_rate_limited"
        const val KEY_RETRY_AFTER_SECONDS = "retry_after_seconds"

        private const val MAX_RETRY_ATTEMPTS = 3

        fun buildInputData(
            manifest: UpdateManifest,
            manifestHost: String?,
            pinnedCertSha256: String
        ): Data = workDataOf(
            KEY_APK_URL to manifest.apkUrl,
            KEY_MANIFEST_HOST to manifestHost.orEmpty(),
            KEY_VERSION_CODE to manifest.versionCode,
            KEY_VERSION_NAME to manifest.versionName,
            KEY_MIN_SUPPORTED to manifest.minimumSupportedVersion,
            KEY_MANDATORY to manifest.mandatory,
            KEY_SHA256 to manifest.sha256,
            KEY_FILE_SIZE_BYTES to manifest.fileSizeBytes,
            KEY_RELEASE_NOTES to manifest.releaseNotes,
            KEY_PINNED_CERT_SHA256 to pinnedCertSha256
        )
    }

    override suspend fun doWork(): Result {
        val apkUrl = inputData.getString(KEY_APK_URL).orEmpty()
        val manifestHost = inputData.getString(KEY_MANIFEST_HOST)?.takeIf { it.isNotBlank() }
        val versionCode = inputData.getLong(KEY_VERSION_CODE, 0L)
        val versionName = inputData.getString(KEY_VERSION_NAME).orEmpty()
        val minSupported = inputData.getLong(KEY_MIN_SUPPORTED, 0L)
        val mandatory = inputData.getBoolean(KEY_MANDATORY, false)
        val sha256 = inputData.getString(KEY_SHA256).orEmpty()
        val fileSizeBytes = inputData.getLong(KEY_FILE_SIZE_BYTES, 0L)
        val releaseNotes = inputData.getString(KEY_RELEASE_NOTES).orEmpty()
        val pinnedCertSha256 = inputData.getString(KEY_PINNED_CERT_SHA256).orEmpty()

        if (apkUrl.isBlank() || versionCode <= 0L || versionName.isBlank()) {
            return Result.failure(
                workDataOf(KEY_ERROR_MESSAGE to "Invalid update download parameters.")
            )
        }

        val manifest = UpdateManifest(
            versionCode = versionCode,
            versionName = versionName,
            minimumSupportedVersion = minSupported,
            mandatory = mandatory,
            apkUrl = apkUrl,
            sha256 = sha256,
            fileSizeBytes = fileSizeBytes,
            releaseNotes = releaseNotes
        )

        val updatesDir = AppUpdateManager.updatesDirectory(applicationContext)
        val verifiedFile = AppUpdateManager.verifiedApkFile(applicationContext, versionCode)
        val partFile = AppUpdateManager.partApkFile(applicationContext, versionCode)
        val metadataReader = AppUpdateManager.metadataReaderFor(applicationContext)
        val installedVersionCode = AppUpdateManager.installedVersionCodeProvider(applicationContext)

        // 1. Avoid duplicate downloads if a verified APK for this exact versionCode is already cached
        if (verifiedFile.exists()) {
            val cachedCheck = UpdateSecurityVerifier.verifyDownloadedApk(
                apkFile = verifiedFile,
                manifest = manifest,
                installedPackageName = applicationContext.packageName,
                installedVersionCode = installedVersionCode,
                expectedPinnedCertSha256 = pinnedCertSha256,
                metadataReader = metadataReader
            )
            if (cachedCheck is UpdateVerificationResult.Valid) {
                UpdateNotificationHelper.showReadyToInstallNotification(applicationContext, versionName)
                return Result.success(workDataOf(KEY_OUTPUT_APK_PATH to verifiedFile.absolutePath))
            } else {
                verifiedFile.delete()
            }
        }

        // Promote to foreground notification safely (gracefully degrades if background-started on API 31+)
        runCatching {
            val notif = UpdateNotificationHelper.buildDownloadProgressNotification(
                context = applicationContext,
                versionName = versionName,
                progressPercent = 0,
                indeterminate = true,
                statusDetail = "Connecting to release server…"
            )
            val fgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(
                    UpdateNotificationHelper.DOWNLOAD_NOTIFICATION_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                ForegroundInfo(UpdateNotificationHelper.DOWNLOAD_NOTIFICATION_ID, notif)
            }
            setForeground(fgInfo)
        }

        val transport = AppUpdateManager.transport
        val downloadOutcome = transport.downloadFile(
            url = apkUrl,
            destPartFile = partFile,
            expectedTotalBytes = fileSizeBytes,
            allowedExtraHost = manifestHost,
            isCancelled = { isStopped },
            onProgress = { downloaded, total, isResuming ->
                val percent = if (total > 0L) {
                    ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                } else {
                    0
                }
                setProgress(
                    workDataOf(
                        KEY_STAGE to STAGE_DOWNLOADING,
                        KEY_PROGRESS_BYTES to downloaded,
                        KEY_TOTAL_BYTES to total,
                        KEY_PROGRESS_PERCENT to percent,
                        KEY_IS_RESUMING to isResuming
                    )
                )
                val detail = if (total > 0L) {
                    "${formatBytesShort(downloaded)} / ${formatBytesShort(total)} ($percent%)"
                } else {
                    "${formatBytesShort(downloaded)} downloaded…"
                }
                UpdateNotificationHelper.showDownloadProgress(
                    context = applicationContext,
                    versionName = versionName,
                    progressPercent = percent,
                    indeterminate = total <= 0L,
                    statusDetail = detail
                )
            }
        )

        when (downloadOutcome) {
            is ApkDownloadOutcome.Cancelled -> {
                UpdateNotificationHelper.cancelDownloadNotification(applicationContext)
                return Result.failure(workDataOf(KEY_ERROR_MESSAGE to "Download cancelled."))
            }

            is ApkDownloadOutcome.RateLimited -> {
                UpdateNotificationHelper.showDownloadFailedNotification(applicationContext, downloadOutcome.message)
                return Result.failure(
                    workDataOf(
                        KEY_ERROR_MESSAGE to downloadOutcome.message,
                        KEY_IS_RATE_LIMITED to true,
                        KEY_RETRY_AFTER_SECONDS to (downloadOutcome.retryAfterSeconds ?: 60L)
                    )
                )
            }

            is ApkDownloadOutcome.Failure -> {
                if (downloadOutcome.isRetryable && runAttemptCount < MAX_RETRY_ATTEMPTS) {
                    return Result.retry()
                }
                UpdateNotificationHelper.showDownloadFailedNotification(applicationContext, downloadOutcome.message)
                return Result.failure(workDataOf(KEY_ERROR_MESSAGE to downloadOutcome.message))
            }

            is ApkDownloadOutcome.Success -> {
                // Continue to cryptographic + signing certificate verification
            }
        }

        // 2. Cryptographic SHA-256 + Package Identity + Anti-Downgrade + Signing Certificate verification
        setProgress(
            workDataOf(
                KEY_STAGE to STAGE_VERIFYING,
                KEY_PROGRESS_PERCENT to 100
            )
        )
        UpdateNotificationHelper.showDownloadProgress(
            context = applicationContext,
            versionName = versionName,
            progressPercent = 100,
            indeterminate = true,
            statusDetail = "Verifying SHA-256 & signing certificate…"
        )

        val verification = UpdateSecurityVerifier.verifyDownloadedApk(
            apkFile = partFile,
            manifest = manifest,
            installedPackageName = applicationContext.packageName,
            installedVersionCode = installedVersionCode,
            expectedPinnedCertSha256 = pinnedCertSha256,
            metadataReader = metadataReader
        )

        if (verification is UpdateVerificationResult.Failed) {
            // Immediately delete any corrupted, downgraded, or untrusted APK
            runCatching { partFile.delete() }
            runCatching { verifiedFile.delete() }
            UpdateNotificationHelper.showDownloadFailedNotification(applicationContext, verification.message)
            return Result.failure(
                workDataOf(
                    KEY_ERROR_MESSAGE to verification.message,
                    KEY_IS_SECURITY_ERROR to true
                )
            )
        }

        // 3. Atomically promote verified .part file to final verified APK and prune older APKs
        if (verifiedFile.exists()) {
            verifiedFile.delete()
        }
        val moved = partFile.renameTo(verifiedFile)
        if (!moved) {
            runCatching {
                partFile.copyTo(verifiedFile, overwrite = true)
                partFile.delete()
            }.onFailure {
                runCatching { partFile.delete() }
                runCatching { verifiedFile.delete() }
                val msg = "Could not finalize verified APK on local storage."
                UpdateNotificationHelper.showDownloadFailedNotification(applicationContext, msg)
                return Result.failure(workDataOf(KEY_ERROR_MESSAGE to msg))
            }
        }

        // Prune older cached update APKs
        updatesDir.listFiles()?.forEach { f ->
            if (f.absolutePath != verifiedFile.absolutePath) {
                runCatching { f.delete() }
            }
        }

        UpdateNotificationHelper.showReadyToInstallNotification(applicationContext, versionName)
        return Result.success(workDataOf(KEY_OUTPUT_APK_PATH to verifiedFile.absolutePath))
    }

    private fun formatBytesShort(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(java.util.Locale.US, "%.1f MB", mb)
        } else {
            val kb = (bytes / 1024.0).coerceAtLeast(0.0)
            String.format(java.util.Locale.US, "%.0f KB", kb)
        }
    }
}

/**
 * Periodic WorkManager worker that performs automatic background update checks when
 * the user has enabled Automatic Updates in Settings -> App Updates.
 */
class AutoUpdateCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val settings = AppSettingsStore.ensureLoaded(applicationContext)
        if (!settings.autoUpdateChecksEnabled ||
            !BackgroundDataPolicy.isNonEssentialBackgroundDataAllowed(applicationContext, settings)
        ) {
            return Result.success()
        }
        val result = AppUpdateManager.checkForUpdates(
            context = applicationContext,
            isManual = false
        )
        val currentPhase = AppUpdateManager.state.value.phase
        val autoHandled = currentPhase is UpdatePhase.Downloading ||
            currentPhase is UpdatePhase.Verifying ||
            currentPhase is UpdatePhase.Installing
        if (!autoHandled) {
            when (result) {
                is UpdateCheckResult.OptionalUpdateAvailable -> {
                    UpdateNotificationHelper.showUpdateAvailableNotification(
                        context = applicationContext,
                        versionName = result.manifest.versionName,
                        isMandatory = false
                    )
                }
                is UpdateCheckResult.MandatoryUpdateRequired -> {
                    UpdateNotificationHelper.showUpdateAvailableNotification(
                        context = applicationContext,
                        versionName = result.manifest.versionName,
                        isMandatory = true
                    )
                }
                else -> Unit
            }
        }
        return Result.success()
    }
}

package com.example.update

import java.io.File

/**
 * Validated remote update manifest describing a signed APK release from GitHub Releases
 * or a configurable HTTPS manifest endpoint.
 */
data class UpdateManifest(
    val versionCode: Long,
    val versionName: String,
    val minimumSupportedVersion: Long,
    val mandatory: Boolean,
    val apkUrl: String,
    val sha256: String,
    val fileSizeBytes: Long = 0L,
    val releaseNotes: String = "",
    val publishedAt: String = "",
    val releasePageUrl: String = ""
)

/**
 * Runtime configuration for the update subsystem.
 * All fields are public, non-secret values (never API keys or signing private keys).
 */
data class UpdateConfig(
    val manifestUrl: String,
    val pinnedReleaseCertSha256: String,
    val allowDebugInstalledCertFallback: Boolean = false
)

/**
 * Result of checking a remote manifest and evaluating it against the installed versionCode.
 */
sealed class UpdateCheckResult {
    data class UpToDate(
        val installedVersionCode: Long,
        val installedVersionName: String,
        val latestRemoteVersionCode: Long? = null,
        val latestRemoteVersionName: String? = null
    ) : UpdateCheckResult()

    data class OptionalUpdateAvailable(
        val manifest: UpdateManifest,
        val installedVersionCode: Long
    ) : UpdateCheckResult()

    data class MandatoryUpdateRequired(
        val manifest: UpdateManifest,
        val installedVersionCode: Long,
        val reason: String
    ) : UpdateCheckResult()

    data class RateLimited(
        val retryAfterSeconds: Long?,
        val message: String
    ) : UpdateCheckResult()

    data class NetworkError(
        val message: String,
        val httpStatusCode: Int? = null
    ) : UpdateCheckResult()

    data class InvalidManifest(
        val reason: String
    ) : UpdateCheckResult()

    data object NotConfigured : UpdateCheckResult()
}

/**
 * Result of cryptographic checksum, package identity, anti-downgrade, and signing certificate
 * verification on a downloaded APK file.
 */
sealed class UpdateVerificationResult {
    data class Valid(
        val apkFile: File,
        val computedSha256: String,
        val signingCertSha256: String,
        val apkVersionCode: Long,
        val apkVersionName: String
    ) : UpdateVerificationResult()

    data class Failed(
        val reason: VerificationFailureReason,
        val message: String
    ) : UpdateVerificationResult()
}

enum class VerificationFailureReason {
    FILE_MISSING,
    SIZE_MISMATCH,
    CHECKSUM_MISMATCH,
    INVALID_APK_ARCHIVE,
    PACKAGE_NAME_MISMATCH,
    DOWNGRADE_REJECTED,
    VERSION_CODE_MISMATCH,
    SIGNING_CERT_MISSING,
    SIGNING_CERT_MISMATCH,
    PINNED_CERT_NOT_CONFIGURED
}

/**
 * UI & lifecycle state exposed to Settings -> App Updates and mandatory update dialogs.
 */
sealed class UpdatePhase {
    data object Idle : UpdatePhase()
    data object Checking : UpdatePhase()

    data class UpToDate(
        val checkedAtMillis: Long,
        val message: String
    ) : UpdatePhase()

    data class UpdateAvailable(
        val manifest: UpdateManifest,
        val isMandatory: Boolean,
        val mandatoryReason: String? = null,
        val cachedVerifiedApkPath: String? = null
    ) : UpdatePhase()

    data class WaitingForWifi(
        val manifest: UpdateManifest,
        val isMandatory: Boolean
    ) : UpdatePhase()

    data class Downloading(
        val manifest: UpdateManifest,
        val isMandatory: Boolean,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progressPercent: Int,
        val isResuming: Boolean = false
    ) : UpdatePhase()

    data class Verifying(
        val manifest: UpdateManifest,
        val isMandatory: Boolean
    ) : UpdatePhase()

    data class ReadyToInstall(
        val manifest: UpdateManifest,
        val isMandatory: Boolean,
        val verifiedApkPath: String
    ) : UpdatePhase()

    data class NeedsInstallPermission(
        val manifest: UpdateManifest,
        val isMandatory: Boolean,
        val verifiedApkPath: String
    ) : UpdatePhase()

    data class Installing(
        val manifest: UpdateManifest,
        val isMandatory: Boolean
    ) : UpdatePhase()

    data class Installed(
        val versionName: String,
        val versionCode: Long
    ) : UpdatePhase()

    data class InstallCancelled(
        val manifest: UpdateManifest,
        val isMandatory: Boolean,
        val verifiedApkPath: String
    ) : UpdatePhase()

    data class Error(
        val message: String,
        val canRetry: Boolean,
        val manifest: UpdateManifest? = null,
        val isMandatory: Boolean = false,
        val isRateLimited: Boolean = false,
        val retryAfterSeconds: Long? = null,
        val isSecurityRejection: Boolean = false
    ) : UpdatePhase()
}

data class UpdateUiState(
    val installedVersionName: String,
    val installedVersionCode: Long,
    val configuredManifestUrl: String,
    val isPinnedCertificateConfigured: Boolean,
    val lastCheckedMillis: Long = 0L,
    val phase: UpdatePhase = UpdatePhase.Idle
) {
    val activeManifest: UpdateManifest?
        get() = when (val p = phase) {
            is UpdatePhase.UpdateAvailable -> p.manifest
            is UpdatePhase.WaitingForWifi -> p.manifest
            is UpdatePhase.Downloading -> p.manifest
            is UpdatePhase.Verifying -> p.manifest
            is UpdatePhase.ReadyToInstall -> p.manifest
            is UpdatePhase.NeedsInstallPermission -> p.manifest
            is UpdatePhase.Installing -> p.manifest
            is UpdatePhase.InstallCancelled -> p.manifest
            is UpdatePhase.Error -> p.manifest
            else -> null
        }

    val isMandatoryBlocking: Boolean
        get() = when (val p = phase) {
            is UpdatePhase.UpdateAvailable -> p.isMandatory
            is UpdatePhase.WaitingForWifi -> p.isMandatory
            is UpdatePhase.Downloading -> p.isMandatory
            is UpdatePhase.Verifying -> p.isMandatory
            is UpdatePhase.ReadyToInstall -> p.isMandatory
            is UpdatePhase.NeedsInstallPermission -> p.isMandatory
            is UpdatePhase.Installing -> p.isMandatory
            is UpdatePhase.InstallCancelled -> p.isMandatory
            is UpdatePhase.Error -> p.isMandatory
            else -> false
        }
}

package com.example.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale

data class ParsedApkMetadata(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signingCertSha256List: List<String>
)

/**
 * Abstraction for reading APK archive metadata and signing certificates so security checks
 * can be exhaustively verified in unit and Robolectric tests.
 */
interface ApkMetadataReader {
    fun readApkMetadata(apkFile: File): ParsedApkMetadata?
    fun readInstalledSigningCertSha256(context: Context): String?
}

class AndroidApkMetadataReader(
    private val context: Context
) : ApkMetadataReader {

    override fun readApkMetadata(apkFile: File): ParsedApkMetadata? {
        if (!apkFile.exists() || !apkFile.isFile) return null
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(flags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            }
        }.getOrNull() ?: return null

        val pkgName = info.packageName?.takeIf { it.isNotBlank() } ?: return null
        val versionCode = PackageInfoCompat.getLongVersionCode(info)
        val versionName = info.versionName.orEmpty()
        val signers = extractSignerCertSha256s(info)

        return ParsedApkMetadata(
            packageName = pkgName,
            versionCode = versionCode,
            versionName = versionName,
            signingCertSha256List = signers
        )
    }

    override fun readInstalledSigningCertSha256(context: Context): String? {
        val pm = context.packageManager
        val pkg = context.packageName
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, flags)
            }
        }.getOrNull() ?: return null
        return extractSignerCertSha256s(info).firstOrNull()
    }

    private fun extractSignerCertSha256s(info: android.content.pm.PackageInfo): List<String> {
        val rawSignatures: Array<android.content.pm.Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            if (signingInfo != null) {
                if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
            } else {
                null
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }

        if (rawSignatures.isNullOrEmpty()) return emptyList()
        return rawSignatures.mapNotNull { sig ->
            val bytes = sig.toByteArray()
            if (bytes.isEmpty()) return@mapNotNull null
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            digest.joinToString("") { "%02x".format(Locale.US, it) }
        }
    }
}

/**
 * Cryptographic and package-identity verifier for downloaded APK updates.
 * Enforces:
 * 1. File existence & size validation
 * 2. Constant-time SHA-256 checksum verification against the remote manifest
 * 3. Valid pinned signing certificate presence (fail-closed)
 * 4. APK packageName match, manifest versionCode match, and strict anti-downgrade check
 * 5. Signing certificate SHA-256 match against the pinned release certificate
 */
object UpdateSecurityVerifier {

    private const val STREAM_BUFFER_SIZE = 32 * 1024

    fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    fun constantTimeEqualsHex(a: String, b: String): Boolean {
        val normA = UpdateManifestParser.normalizeSha256(a) ?: return false
        val normB = UpdateManifestParser.normalizeSha256(b) ?: return false
        return MessageDigest.isEqual(
            normA.toByteArray(Charsets.US_ASCII),
            normB.toByteArray(Charsets.US_ASCII)
        )
    }

    fun formatFingerprintColonSeparated(hex64: String): String {
        val norm = UpdateManifestParser.normalizeSha256(hex64) ?: return hex64
        return norm.uppercase(Locale.US).chunked(2).joinToString(":")
    }

    fun verifyDownloadedApk(
        apkFile: File,
        manifest: UpdateManifest,
        installedPackageName: String,
        installedVersionCode: Long,
        expectedPinnedCertSha256: String?,
        metadataReader: ApkMetadataReader
    ): UpdateVerificationResult {
        if (!apkFile.exists() || !apkFile.isFile || apkFile.length() <= 0L) {
            return UpdateVerificationResult.Failed(
                reason = VerificationFailureReason.FILE_MISSING,
                message = "Downloaded update file is missing or empty."
            )
        }

        val actualSize = apkFile.length()
        if (actualSize > UpdateManifestParser.MAX_APK_SIZE_BYTES ||
            (manifest.fileSizeBytes > 0L && actualSize != manifest.fileSizeBytes)
        ) {
            return UpdateVerificationResult.Failed(
                reason = VerificationFailureReason.SIZE_MISMATCH,
                message = "Downloaded APK size ($actualSize bytes) does not match manifest (${manifest.fileSizeBytes} bytes)."
            )
        }

        val actualSha256 = runCatching { computeFileSha256(apkFile) }.getOrElse {
            return UpdateVerificationResult.Failed(
                reason = VerificationFailureReason.FILE_MISSING,
                message = "Could not read downloaded APK for checksum verification."
            )
        }

        if (manifest.sha256.isNotBlank()) {
            val expectedManifestSha = UpdateManifestParser.normalizeSha256(manifest.sha256)
                ?: return UpdateVerificationResult.Failed(
                    reason = VerificationFailureReason.CHECKSUM_MISMATCH,
                    message = "Remote manifest contains an invalid SHA-256 digest."
                )

            if (!constantTimeEqualsHex(actualSha256, expectedManifestSha)) {
                return UpdateVerificationResult.Failed(
                    reason = VerificationFailureReason.CHECKSUM_MISMATCH,
                    message = "APK integrity check failed: SHA-256 checksum mismatch."
                )
            }
        }

        val pinnedCert = UpdateManifestParser.normalizeSha256(expectedPinnedCertSha256)
            ?: return UpdateVerificationResult.Failed(
                reason = VerificationFailureReason.PINNED_CERT_NOT_CONFIGURED,
                message = "Update rejected: pinned production signing certificate is not configured."
            )

        val apkMeta = metadataReader.readApkMetadata(apkFile)
            ?: return UpdateVerificationResult.Failed(
                reason = VerificationFailureReason.INVALID_APK_ARCHIVE,
                message = "Downloaded file is not a valid Android APK package."
            )

        if (apkMeta.packageName != installedPackageName) {
            return UpdateVerificationResult.Failed(
                reason = VerificationFailureReason.PACKAGE_NAME_MISMATCH,
                message = "APK package name '${apkMeta.packageName}' does not match '$installedPackageName'."
            )
        }

        if (apkMeta.versionCode <= installedVersionCode) {
            return UpdateVerificationResult.Failed(
                reason = VerificationFailureReason.DOWNGRADE_REJECTED,
                message = "Downgrade blocked: APK build (${apkMeta.versionCode}) is not newer than installed build ($installedVersionCode)."
            )
        }

        if (apkMeta.versionCode != manifest.versionCode) {
            return UpdateVerificationResult.Failed(
                reason = VerificationFailureReason.VERSION_CODE_MISMATCH,
                message = "APK build (${apkMeta.versionCode}) does not match manifest build (${manifest.versionCode})."
            )
        }

        if (apkMeta.signingCertSha256List.isEmpty()) {
            return UpdateVerificationResult.Failed(
                reason = VerificationFailureReason.SIGNING_CERT_MISSING,
                message = "Downloaded APK has no valid signing certificate."
            )
        }

        // Every signer on the APK must match the pinned certificate (prevents multi-signer spoofing)
        val allSignersMatch = apkMeta.signingCertSha256List.all { signerHex ->
            constantTimeEqualsHex(signerHex, pinnedCert)
        }
        if (!allSignersMatch) {
            return UpdateVerificationResult.Failed(
                reason = VerificationFailureReason.SIGNING_CERT_MISMATCH,
                message = "APK signing certificate does not match MediaChat's pinned release certificate."
            )
        }

        return UpdateVerificationResult.Valid(
            apkFile = apkFile,
            computedSha256 = actualSha256,
            signingCertSha256 = pinnedCert,
            apkVersionCode = apkMeta.versionCode,
            apkVersionName = apkMeta.versionName.ifBlank { manifest.versionName }
        )
    }
}

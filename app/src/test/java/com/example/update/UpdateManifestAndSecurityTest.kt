package com.example.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateManifestAndSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val pinnedProdCert = "45b96ba2064fcf5af3e2d3e5df46b59e78187fae50736b2430f343a9697e1fcb"
    private val attackerCert = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val appPackage = "com.aistudio.tasksync.vqkrmx"

    private fun fakeMetadataReader(
        packageName: String = appPackage,
        versionCode: Long = 2L,
        versionName: String = "2.0.0",
        signers: List<String> = listOf(pinnedProdCert)
    ): ApkMetadataReader = object : ApkMetadataReader {
        override fun readApkMetadata(apkFile: File): ParsedApkMetadata {
            return ParsedApkMetadata(
                packageName = packageName,
                versionCode = versionCode,
                versionName = versionName,
                signingCertSha256List = signers
            )
        }

        override fun readInstalledSigningCertSha256(context: Context): String = pinnedProdCert
    }

    private fun createDummyApkWithSha(content: String = "signed-mediachat-apk-v2-bytes"): Pair<File, String> {
        val file = tempFolder.newFile("mediachat-v2.apk")
        file.writeBytes(content.toByteArray(Charsets.UTF_8))
        val sha = UpdateSecurityVerifier.computeFileSha256(file)
        return file to sha
    }

    // -------------------------------------------------------------------------
    // 1. Version management: no update, optional, mandatory, minimumSupported, anti-downgrade
    // -------------------------------------------------------------------------

    @Test
    fun `no update available when remote versionCode equals installed versionCode`() {
        val manifest = UpdateManifest(
            versionCode = 2L,
            versionName = "2.0.0",
            minimumSupportedVersion = 1L,
            mandatory = false,
            apkUrl = "https://github.com/org/mediachat/releases/download/v2.0.0/mediachat.apk",
            sha256 = "0".repeat(64)
        )

        val result = UpdateManifestParser.evaluateVersionPolicy(
            installedVersionCode = 2L,
            installedVersionName = "2.0.0",
            manifest = manifest
        )

        assertTrue(result is UpdateCheckResult.UpToDate)
        val upToDate = result as UpdateCheckResult.UpToDate
        assertEquals(2L, upToDate.installedVersionCode)
        assertEquals(2L, upToDate.latestRemoteVersionCode)
    }

    @Test
    fun `never downgrades when remote versionCode is lower than installed versionCode`() {
        val olderManifest = UpdateManifest(
            versionCode = 1L,
            versionName = "1.0.0",
            minimumSupportedVersion = 1L,
            mandatory = true,
            apkUrl = "https://github.com/org/mediachat/releases/download/v1.0.0/mediachat.apk",
            sha256 = "1".repeat(64)
        )

        val result = UpdateManifestParser.evaluateVersionPolicy(
            installedVersionCode = 5L,
            installedVersionName = "5.0.0",
            manifest = olderManifest
        )

        assertTrue("Downgrade must be rejected as UpToDate", result is UpdateCheckResult.UpToDate)
    }

    @Test
    fun `optional update returned when remote versionCode is newer and not mandatory`() {
        val manifest = UpdateManifest(
            versionCode = 2L,
            versionName = "2.0.0",
            minimumSupportedVersion = 1L,
            mandatory = false,
            apkUrl = "https://github.com/org/mediachat/releases/download/v2.0.0/mediachat.apk",
            sha256 = "2".repeat(64),
            releaseNotes = "Performance improvements"
        )

        val result = UpdateManifestParser.evaluateVersionPolicy(
            installedVersionCode = 1L,
            installedVersionName = "1.0",
            manifest = manifest
        )

        assertTrue(result is UpdateCheckResult.OptionalUpdateAvailable)
        val opt = result as UpdateCheckResult.OptionalUpdateAvailable
        assertEquals(2L, opt.manifest.versionCode)
        assertEquals("2.0.0", opt.manifest.versionName)
    }

    @Test
    fun `mandatory update returned when mandatory flag is true`() {
        val manifest = UpdateManifest(
            versionCode = 2L,
            versionName = "2.0.0",
            minimumSupportedVersion = 1L,
            mandatory = true,
            apkUrl = "https://github.com/org/mediachat/releases/download/v2.0.0/mediachat.apk",
            sha256 = "3".repeat(64)
        )

        val result = UpdateManifestParser.evaluateVersionPolicy(
            installedVersionCode = 1L,
            installedVersionName = "1.0",
            manifest = manifest
        )

        assertTrue(result is UpdateCheckResult.MandatoryUpdateRequired)
    }

    @Test
    fun `mandatory update enforced when installed version is below minimumSupportedVersion`() {
        val manifest = UpdateManifest(
            versionCode = 4L,
            versionName = "4.0.0",
            minimumSupportedVersion = 3L,
            mandatory = false,
            apkUrl = "https://github.com/org/mediachat/releases/download/v4.0.0/mediachat.apk",
            sha256 = "4".repeat(64)
        )

        val result = UpdateManifestParser.evaluateVersionPolicy(
            installedVersionCode = 2L,
            installedVersionName = "2.0",
            manifest = manifest
        )

        assertTrue(result is UpdateCheckResult.MandatoryUpdateRequired)
        val mandatory = result as UpdateCheckResult.MandatoryUpdateRequired
        assertTrue(mandatory.reason.contains("minimum supported build (3)"))
    }

    // -------------------------------------------------------------------------
    // 2. Remote manifest & GitHub Releases parsing + strict URL/schema validation
    // -------------------------------------------------------------------------

    @Test
    fun `parses direct HTTPS update manifest JSON with strict validation`() {
        val sha = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        val json = """
            {
              "versionCode": 2,
              "versionName": "2.1.0",
              "minimumSupportedVersion": 1,
              "mandatory": false,
              "apkUrl": "https://github.com/acme/mediachat/releases/download/v2.1.0/mediachat-release.apk",
              "sha256": "$sha",
              "fileSizeBytes": 12345678,
              "releaseNotes": "Bug fixes and security hardening."
            }
        """.trimIndent()

        val parsed = UpdateManifestParser.parseDirectManifestJson(
            rawJson = json,
            sourceUrl = "https://raw.githubusercontent.com/acme/mediachat/main/update-manifest.json"
        )

        assertTrue(parsed.isSuccess)
        val manifest = parsed.getOrThrow()
        assertEquals(2L, manifest.versionCode)
        assertEquals("2.1.0", manifest.versionName)
        assertEquals(1L, manifest.minimumSupportedVersion)
        assertFalse(manifest.mandatory)
        assertEquals(sha, manifest.sha256)
        assertEquals(12345678L, manifest.fileSizeBytes)
    }

    @Test
    fun `parses GitHub Pages version json containing versionCode versionName and apkUrl`() {
        val json = """
            {
              "versionCode": 3,
              "versionName": "1.2.0",
              "apkUrl": "https://deepaksingh-io.github.io/TaskSync_Android_App/app-release.apk"
            }
        """.trimIndent()

        val parsed = UpdateManifestParser.parseDirectManifestJson(
            rawJson = json,
            sourceUrl = "https://deepaksingh-io.github.io/TaskSync_Android_App/version.json"
        )

        assertTrue(parsed.isSuccess)
        val manifest = parsed.getOrThrow()
        assertEquals(3L, manifest.versionCode)
        assertEquals("1.2.0", manifest.versionName)
        assertEquals("https://deepaksingh-io.github.io/TaskSync_Android_App/app-release.apk", manifest.apkUrl)
        assertEquals("", manifest.sha256)
    }

    @Test
    fun `parses public GitHub Releases API payload with update-manifest json asset`() = runBlocking {
        val sha = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
        val releaseApiJson = """
            {
              "tag_name": "v2.0.0",
              "html_url": "https://github.com/acme/mediachat/releases/tag/v2.0.0",
              "published_at": "2026-12-01T00:00:00Z",
              "draft": false,
              "prerelease": false,
              "body": "Release 2.0.0",
              "assets": [
                {
                  "name": "update-manifest.json",
                  "browser_download_url": "https://github.com/acme/mediachat/releases/download/v2.0.0/update-manifest.json",
                  "size": 512
                },
                {
                  "name": "mediachat-v2.0.0-universal.apk",
                  "browser_download_url": "https://github.com/acme/mediachat/releases/download/v2.0.0/mediachat-v2.0.0-universal.apk",
                  "size": 24000000
                }
              ]
            }
        """.trimIndent()

        val manifestAssetJson = """
            {
              "versionCode": 2,
              "versionName": "2.0.0",
              "minimumSupportedVersion": 2,
              "mandatory": true,
              "apkUrl": "https://github.com/acme/mediachat/releases/download/v2.0.0/mediachat-v2.0.0-universal.apk",
              "sha256": "$sha",
              "fileSizeBytes": 24000000,
              "releaseNotes": "Critical security update"
            }
        """.trimIndent()

        val result = UpdateManifestParser.parseRemotePayload(
            rawJson = releaseApiJson,
            sourceUrl = "https://api.github.com/repos/acme/mediachat/releases/latest",
            fetchManifestAsset = { Result.success(manifestAssetJson) }
        )

        assertTrue(result.isSuccess)
        val manifest = result.getOrThrow()
        assertEquals(2L, manifest.versionCode)
        assertTrue(manifest.mandatory)
        assertEquals(sha, manifest.sha256)
    }

    @Test
    fun `rejects insecure HTTP URLs, embedded credentials, private hosts, and untrusted APK hosts`() {
        assertTrue(UpdateManifestParser.validateSecureUrl("http://github.com/org/repo/app.apk").isFailure)
        assertTrue(UpdateManifestParser.validateSecureUrl("https://user:pass@github.com/org/repo/app.apk").isFailure)
        assertTrue(UpdateManifestParser.validateSecureUrl("https://127.0.0.1/update.json").isFailure)
        assertTrue(UpdateManifestParser.validateSecureUrl("https://192.168.1.5/update.json").isFailure)
        assertTrue(UpdateManifestParser.validateSecureUrl("https://localhost/update.json").isFailure)
        assertTrue(
            UpdateManifestParser.validateSecureUrl(
                rawUrl = "https://evil-untrusted-host.example/app.apk",
                allowedExtraHost = "api.github.com",
                requireTrustedHost = true
            ).isFailure
        )
        assertNull(UpdateManifestParser.normalizeEndpointInput("http://insecure.example/manifest.json"))
        assertEquals(
            "https://api.github.com/repos/mediachat/android/releases/latest",
            UpdateManifestParser.normalizeEndpointInput("mediachat/android")
        )
    }

    @Test
    fun `rejects manifest with invalid SHA-256 or non-positive versionCode`() {
        val badShaJson = """
            {
              "versionCode": 2,
              "versionName": "2.0.0",
              "apkUrl": "https://github.com/acme/mediachat/releases/download/v2.0.0/app.apk",
              "sha256": "not-a-valid-sha"
            }
        """.trimIndent()
        assertTrue(
            UpdateManifestParser.parseDirectManifestJson(
                badShaJson,
                "https://api.github.com/repos/acme/mediachat/releases/latest"
            ).isFailure
        )

        val badVersionJson = """
            {
              "versionCode": 0,
              "versionName": "0.0.0",
              "apkUrl": "https://github.com/acme/mediachat/releases/download/v0/app.apk",
              "sha256": "${"a".repeat(64)}"
            }
        """.trimIndent()
        assertTrue(
            UpdateManifestParser.parseDirectManifestJson(
                badVersionJson,
                "https://api.github.com/repos/acme/mediachat/releases/latest"
            ).isFailure
        )
    }

    // -------------------------------------------------------------------------
    // 3. Cryptographic & signing certificate verification
    // -------------------------------------------------------------------------

    @Test
    fun `rejects corrupted APK when SHA-256 checksum mismatches manifest`() {
        val (apkFile, _) = createDummyApkWithSha("corrupted-apk-payload")
        val manifest = UpdateManifest(
            versionCode = 2L,
            versionName = "2.0.0",
            minimumSupportedVersion = 1L,
            mandatory = false,
            apkUrl = "https://github.com/acme/mediachat/releases/download/v2.0.0/app.apk",
            sha256 = "f".repeat(64) // expected different hash
        )

        val result = UpdateSecurityVerifier.verifyDownloadedApk(
            apkFile = apkFile,
            manifest = manifest,
            installedPackageName = appPackage,
            installedVersionCode = 1L,
            expectedPinnedCertSha256 = pinnedProdCert,
            metadataReader = fakeMetadataReader()
        )

        assertTrue(result is UpdateVerificationResult.Failed)
        assertEquals(
            VerificationFailureReason.CHECKSUM_MISMATCH,
            (result as UpdateVerificationResult.Failed).reason
        )
    }

    @Test
    fun `rejects APK signed with wrong signing certificate`() {
        val (apkFile, actualSha) = createDummyApkWithSha("tampered-re-signed-apk")
        val manifest = UpdateManifest(
            versionCode = 2L,
            versionName = "2.0.0",
            minimumSupportedVersion = 1L,
            mandatory = false,
            apkUrl = "https://github.com/acme/mediachat/releases/download/v2.0.0/app.apk",
            sha256 = actualSha
        )

        val result = UpdateSecurityVerifier.verifyDownloadedApk(
            apkFile = apkFile,
            manifest = manifest,
            installedPackageName = appPackage,
            installedVersionCode = 1L,
            expectedPinnedCertSha256 = pinnedProdCert,
            metadataReader = fakeMetadataReader(signers = listOf(attackerCert))
        )

        assertTrue(result is UpdateVerificationResult.Failed)
        assertEquals(
            VerificationFailureReason.SIGNING_CERT_MISMATCH,
            (result as UpdateVerificationResult.Failed).reason
        )
    }

    @Test
    fun `rejects multi-signer APK even when one signer matches pinned cert`() {
        val (apkFile, actualSha) = createDummyApkWithSha("multi-signer-spoofed-apk")
        val manifest = UpdateManifest(
            versionCode = 2L,
            versionName = "2.0.0",
            minimumSupportedVersion = 1L,
            mandatory = false,
            apkUrl = "https://github.com/acme/mediachat/releases/download/v2.0.0/app.apk",
            sha256 = actualSha
        )

        val result = UpdateSecurityVerifier.verifyDownloadedApk(
            apkFile = apkFile,
            manifest = manifest,
            installedPackageName = appPackage,
            installedVersionCode = 1L,
            expectedPinnedCertSha256 = pinnedProdCert,
            metadataReader = fakeMetadataReader(signers = listOf(pinnedProdCert, attackerCert))
        )

        assertTrue(result is UpdateVerificationResult.Failed)
        assertEquals(
            VerificationFailureReason.SIGNING_CERT_MISMATCH,
            (result as UpdateVerificationResult.Failed).reason
        )
    }

    @Test
    fun `fails closed when pinned release certificate is not configured`() {
        val (apkFile, actualSha) = createDummyApkWithSha("unpinned-apk")
        val manifest = UpdateManifest(
            versionCode = 2L,
            versionName = "2.0.0",
            minimumSupportedVersion = 1L,
            mandatory = false,
            apkUrl = "https://github.com/acme/mediachat/releases/download/v2.0.0/app.apk",
            sha256 = actualSha
        )

        val result = UpdateSecurityVerifier.verifyDownloadedApk(
            apkFile = apkFile,
            manifest = manifest,
            installedPackageName = appPackage,
            installedVersionCode = 1L,
            expectedPinnedCertSha256 = null,
            metadataReader = fakeMetadataReader()
        )

        assertTrue(result is UpdateVerificationResult.Failed)
        assertEquals(
            VerificationFailureReason.PINNED_CERT_NOT_CONFIGURED,
            (result as UpdateVerificationResult.Failed).reason
        )
    }

    @Test
    fun `rejects APK with wrong packageName or downgraded versionCode`() {
        val (apkFile, actualSha) = createDummyApkWithSha("wrong-pkg-apk")
        val manifest = UpdateManifest(
            versionCode = 2L,
            versionName = "2.0.0",
            minimumSupportedVersion = 1L,
            mandatory = false,
            apkUrl = "https://github.com/acme/mediachat/releases/download/v2.0.0/app.apk",
            sha256 = actualSha
        )

        val wrongPkg = UpdateSecurityVerifier.verifyDownloadedApk(
            apkFile = apkFile,
            manifest = manifest,
            installedPackageName = appPackage,
            installedVersionCode = 1L,
            expectedPinnedCertSha256 = pinnedProdCert,
            metadataReader = fakeMetadataReader(packageName = "com.evil.impostor")
        )
        assertTrue(wrongPkg is UpdateVerificationResult.Failed)
        assertEquals(
            VerificationFailureReason.PACKAGE_NAME_MISMATCH,
            (wrongPkg as UpdateVerificationResult.Failed).reason
        )

        val downgrade = UpdateSecurityVerifier.verifyDownloadedApk(
            apkFile = apkFile,
            manifest = manifest,
            installedPackageName = appPackage,
            installedVersionCode = 3L,
            expectedPinnedCertSha256 = pinnedProdCert,
            metadataReader = fakeMetadataReader(versionCode = 2L)
        )
        assertTrue(downgrade is UpdateVerificationResult.Failed)
        assertEquals(
            VerificationFailureReason.DOWNGRADE_REJECTED,
            (downgrade as UpdateVerificationResult.Failed).reason
        )
    }

    @Test
    fun `accepts valid signed APK upgrading over an older version`() {
        val (apkFile, actualSha) = createDummyApkWithSha("valid-signed-mediachat-v2-apk")
        val manifest = UpdateManifest(
            versionCode = 2L,
            versionName = "2.0.0",
            minimumSupportedVersion = 1L,
            mandatory = false,
            apkUrl = "https://github.com/acme/mediachat/releases/download/v2.0.0/mediachat-v2.apk",
            sha256 = actualSha,
            fileSizeBytes = apkFile.length()
        )

        val result = UpdateSecurityVerifier.verifyDownloadedApk(
            apkFile = apkFile,
            manifest = manifest,
            installedPackageName = appPackage,
            installedVersionCode = 1L,
            expectedPinnedCertSha256 = pinnedProdCert,
            metadataReader = fakeMetadataReader(versionCode = 2L, versionName = "2.0.0")
        )

        assertTrue(result is UpdateVerificationResult.Valid)
        val valid = result as UpdateVerificationResult.Valid
        assertEquals(actualSha, valid.computedSha256)
        assertEquals(pinnedProdCert, valid.signingCertSha256)
        assertEquals(2L, valid.apkVersionCode)
        assertNotNull(ApplicationProvider.getApplicationContext<Context>())
    }
}

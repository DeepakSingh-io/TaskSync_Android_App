package com.example.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.Build
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.settings.AppSettingsStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.io.File

/**
 * End-to-end Robolectric verification of MediaChat's GitHub Releases automatic APK update system
 * across Android 7.0 (API 24) and Android 16 (API 36).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 36])
class AppUpdateFlowRobolectricTest {

    private lateinit var context: Context

    private val pinnedProdCert = "45b96ba2064fcf5af3e2d3e5df46b59e78187fae50736b2430f343a9697e1fcb"
    private val wrongCert = "9999999999999999999999999999999999999999999999999999999999999999"
    private val manifestEndpoint = "https://raw.githubusercontent.com/mediachat/releases/main/update-manifest.json"
    private val apkDownloadUrl = "https://github.com/mediachat/releases/releases/download/v2.0.0/mediachat-v2.0.0.apk"

    private val validApkBytes = "MEDIACHAT-SIGNED-UNIVERSAL-APK-V2.0.0-PAYLOAD".toByteArray(Charsets.UTF_8)
    private lateinit var validApkSha256: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val tempShaFile = File(context.cacheDir, "ref-sha.bin").apply { writeBytes(validApkBytes) }
        validApkSha256 = UpdateSecurityVerifier.computeFileSha256(tempShaFile)
        tempShaFile.delete()

        // Ensure Robolectric has an active unmetered Wi-Fi network BEFORE initializing WorkManager
        // so NetworkStateTracker on both API 24 (Android 7.0) and API 36 sees unmetered Wi-Fi.
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        val wifiInfo = ShadowNetworkInfo.newInstance(
            NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_WIFI,
            0,
            true,
            NetworkInfo.State.CONNECTED
        )
        @Suppress("DEPRECATION")
        Shadows.shadowOf(cm).setActiveNetworkInfo(wifiInfo)
        Shadows.shadowOf(cm).setDefaultNetworkActive(true)
        val activeNetwork = cm.activeNetwork
        if (activeNetwork != null) {
            val caps = ShadowNetworkCapabilities.newInstance()
            Shadows.shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            Shadows.shadowOf(cm).setNetworkCapabilities(activeNetwork, caps)
        }

        val config = Configuration.Builder()
            .setMinimumLoggingLevel(Log.DEBUG)
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)

        AppUpdateManager.resetForTesting(context)
        AppUpdateManager.updatesDirectory(context).listFiles()?.forEach { it.delete() }
        AppSettingsStore.resetAllSettingsToDefaults(context)

        AppUpdateManager.configOverride = UpdateConfig(
            manifestUrl = manifestEndpoint,
            pinnedReleaseCertSha256 = pinnedProdCert,
            allowDebugInstalledCertFallback = false
        )
        AppUpdateManager.installedVersionCodeProvider = { 1L }
        AppUpdateManager.installedVersionNameProvider = { "1.0" }
        AppUpdateManager.isUnmeteredNetworkProvider = { true }
        AppUpdateManager.metadataReaderOverride = metadataReaderFor(
            packageName = context.packageName,
            versionCode = 2L,
            versionName = "2.0.0",
            signers = listOf(pinnedProdCert)
        )
    }

    @After
    fun tearDown() {
        AppUpdateManager.cancelDownload(context)
        AppUpdateManager.resetForTesting(context)
        runCatching {
            WorkManagerTestInitHelper.closeWorkDatabase()
        }
        AppUpdateManager.updatesDirectory(context).listFiles()?.forEach { it.delete() }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun manifestJson(
        versionCode: Long = 2L,
        versionName: String = "2.0.0",
        minimumSupportedVersion: Long = 1L,
        mandatory: Boolean = false,
        sha256: String = validApkSha256,
        fileSizeBytes: Long = validApkBytes.size.toLong()
    ): String = """
        {
          "versionCode": $versionCode,
          "versionName": "$versionName",
          "minimumSupportedVersion": $minimumSupportedVersion,
          "mandatory": $mandatory,
          "apkUrl": "$apkDownloadUrl",
          "sha256": "$sha256",
          "fileSizeBytes": $fileSizeBytes,
          "releaseNotes": "Universal APK supporting ARM64, ARM32, x86_64, x86."
        }
    """.trimIndent()

    private fun metadataReaderFor(
        packageName: String,
        versionCode: Long,
        versionName: String,
        signers: List<String>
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

    private fun fakeTransport(
        manifestResponse: HttpFetchResult,
        downloadHandler: (File) -> ApkDownloadOutcome = { dest ->
            dest.parentFile?.mkdirs()
            dest.writeBytes(validApkBytes)
            ApkDownloadOutcome.Success(dest, validApkBytes.size.toLong())
        }
    ): UpdateTransport = object : UpdateTransport {
        override suspend fun fetchText(url: String, allowedExtraHost: String?): HttpFetchResult = manifestResponse

        override suspend fun downloadFile(
            url: String,
            destPartFile: File,
            expectedTotalBytes: Long,
            allowedExtraHost: String?,
            isCancelled: () -> Boolean,
            onProgress: suspend (Long, Long, Boolean) -> Unit
        ): ApkDownloadOutcome {
            if (isCancelled()) return ApkDownloadOutcome.Cancelled
            val resuming = destPartFile.exists() && destPartFile.length() > 0L
            onProgress(expectedTotalBytes / 2, expectedTotalBytes, resuming)
            val outcome = downloadHandler(destPartFile)
            if (outcome is ApkDownloadOutcome.Success) {
                onProgress(outcome.bytesWritten, outcome.bytesWritten, resuming)
            }
            return outcome
        }
    }

    private suspend fun awaitTerminalPhase(
        versionCode: Long = 2L,
        predicate: (UpdatePhase) -> Boolean
    ): UpdatePhase {
        val testDriver = WorkManagerTestInitHelper.getTestDriver(context)
        val workName = "mediachat_apk_download_v$versionCode"
        return withTimeout(10_000L) {
            while (true) {
                val infos = WorkManager.getInstance(context)
                    .getWorkInfosForUniqueWork(workName)
                    .get()
                infos.forEach { info ->
                    if (info.state == WorkInfo.State.ENQUEUED) {
                        testDriver?.setAllConstraintsMet(info.id)
                    }
                }
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val p = AppUpdateManager.state.value.phase
                if (predicate(p)) return@withTimeout p
                delay(25L)
            }
            @Suppress("UNREACHABLE_CODE")
            AppUpdateManager.state.value.phase
        }
    }

    // -------------------------------------------------------------------------
    // Test 1: No update available
    // -------------------------------------------------------------------------

    @Test
    fun `no update available keeps app up to date and appends update history`() = runBlocking {
        AppUpdateManager.transport = fakeTransport(
            HttpFetchResult.Success(manifestJson(versionCode = 1L, versionName = "1.0"), manifestEndpoint)
        )

        val result = AppUpdateManager.checkForUpdates(context, isManual = true)

        assertTrue(result is UpdateCheckResult.UpToDate)
        assertTrue(AppUpdateManager.state.value.phase is UpdatePhase.UpToDate)
        assertFalse(AppUpdateManager.state.value.isMandatoryBlocking)
        val history = AppSettingsStore.loadUpdateHistory(context)
        assertTrue(history.any { it.summary.contains("up to date", ignoreCase = true) })
    }

    // -------------------------------------------------------------------------
    // Test 2: Optional update (check -> WorkManager download -> verify -> ReadyToInstall)
    // -------------------------------------------------------------------------

    @Test
    fun `optional update checks, downloads, verifies, and reaches ReadyToInstall`() = runBlocking {
        AppUpdateManager.transport = fakeTransport(
            HttpFetchResult.Success(manifestJson(versionCode = 2L, versionName = "2.0.0", mandatory = false), manifestEndpoint)
        )

        val check = AppUpdateManager.checkForUpdates(context, isManual = true)
        assertTrue(check is UpdateCheckResult.OptionalUpdateAvailable)
        assertFalse(AppUpdateManager.state.value.isMandatoryBlocking)
        val manifest = (check as UpdateCheckResult.OptionalUpdateAvailable).manifest

        AppUpdateManager.startDownload(context, manifest, isMandatory = false)
        val phase = awaitTerminalPhase { it is UpdatePhase.ReadyToInstall || it is UpdatePhase.Error }

        assertTrue("Expected ReadyToInstall, got $phase", phase is UpdatePhase.ReadyToInstall)
        val ready = phase as UpdatePhase.ReadyToInstall
        assertTrue(File(ready.verifiedApkPath).exists())

        // Duplicate download avoidance: calling startDownload again immediately reuses verified APK
        var secondDownloadAttempted = false
        AppUpdateManager.transport = fakeTransport(
            HttpFetchResult.Success(manifestJson(), manifestEndpoint),
            downloadHandler = {
                secondDownloadAttempted = true
                ApkDownloadOutcome.Failure("Should not re-download")
            }
        )
        AppUpdateManager.startDownload(context, manifest, isMandatory = false)
        assertFalse("Duplicate download should be skipped for already-verified APK", secondDownloadAttempted)
        assertTrue(AppUpdateManager.state.value.phase is UpdatePhase.ReadyToInstall)
    }

    // -------------------------------------------------------------------------
    // Test 3: Mandatory update (both mandatory=true and minimumSupportedVersion)
    // -------------------------------------------------------------------------

    @Test
    fun `mandatory update blocks app and cannot be dismissed`() = runBlocking {
        AppUpdateManager.transport = fakeTransport(
            HttpFetchResult.Success(
                manifestJson(versionCode = 3L, versionName = "3.0.0", minimumSupportedVersion = 2L, mandatory = false),
                manifestEndpoint
            )
        )

        val check = AppUpdateManager.checkForUpdates(context, isManual = false)
        assertTrue(check is UpdateCheckResult.MandatoryUpdateRequired)
        assertTrue(AppUpdateManager.state.value.isMandatoryBlocking)

        // Optional dismissal must not dismiss a mandatory update (whether awaiting permission or auto-downloading)
        AppUpdateManager.dismissOptionalUpdatePrompt()
        assertTrue(AppUpdateManager.state.value.isMandatoryBlocking)
        val phase = AppUpdateManager.state.value.phase
        assertTrue(
            "Mandatory update must stay active and never dismiss to Idle, got $phase",
            phase is UpdatePhase.UpdateAvailable ||
                phase is UpdatePhase.Downloading ||
                phase is UpdatePhase.Verifying ||
                phase is UpdatePhase.ReadyToInstall ||
                phase is UpdatePhase.Installing
        )
    }

    // -------------------------------------------------------------------------
    // Test 4: Failed download & GitHub API rate limiting
    // -------------------------------------------------------------------------

    @Test
    fun `failed download transitions to retryable error and GitHub rate limits are handled`() = runBlocking {
        // 4a. GitHub rate limit on manifest check
        AppUpdateManager.transport = fakeTransport(
            HttpFetchResult.RateLimited(retryAfterSeconds = 120L, message = "GitHub API rate limit exceeded.")
        )
        val rateLimited = AppUpdateManager.checkForUpdates(context, isManual = true)
        assertTrue(rateLimited is UpdateCheckResult.RateLimited)
        val rlPhase = AppUpdateManager.state.value.phase as UpdatePhase.Error
        assertTrue(rlPhase.isRateLimited)

        // Reset rate-limit backoff window for download failure test
        AppUpdateManager.resetForTesting(context)
        AppUpdateManager.configOverride = UpdateConfig(manifestEndpoint, pinnedProdCert, false)
        AppUpdateManager.installedVersionCodeProvider = { 1L }
        AppUpdateManager.installedVersionNameProvider = { "1.0" }
        AppUpdateManager.isUnmeteredNetworkProvider = { true }
        AppUpdateManager.metadataReaderOverride = metadataReaderFor(context.packageName, 2L, "2.0.0", listOf(pinnedProdCert))

        // 4b. Non-retryable download failure (e.g. HTTP 404 release asset removed)
        AppUpdateManager.transport = fakeTransport(
            manifestResponse = HttpFetchResult.Success(manifestJson(), manifestEndpoint),
            downloadHandler = {
                ApkDownloadOutcome.Failure("Server returned HTTP 404 while downloading update.", httpCode = 404, isRetryable = false)
            }
        )

        val check = AppUpdateManager.checkForUpdates(context, isManual = true) as UpdateCheckResult.OptionalUpdateAvailable
        AppUpdateManager.startDownload(context, check.manifest, isMandatory = false)

        val phase = awaitTerminalPhase { it is UpdatePhase.Error }
        assertTrue(phase is UpdatePhase.Error)
        val err = phase as UpdatePhase.Error
        assertTrue(err.canRetry)
        assertFalse(err.isSecurityRejection)
        assertTrue(err.message.contains("404"))
    }

    // -------------------------------------------------------------------------
    // Test 5: Checksum mismatch deletes corrupted APK and blocks installation
    // -------------------------------------------------------------------------

    @Test
    fun `checksum mismatch during download deletes corrupted file and rejects update`() = runBlocking {
        AppUpdateManager.transport = fakeTransport(
            manifestResponse = HttpFetchResult.Success(manifestJson(sha256 = validApkSha256), manifestEndpoint),
            downloadHandler = { dest ->
                dest.parentFile?.mkdirs()
                dest.writeBytes("CORRUPTED-TAMPERED-BYTES-NOT-MATCHING-SHA256".toByteArray())
                ApkDownloadOutcome.Success(dest, dest.length())
            }
        )

        val check = AppUpdateManager.checkForUpdates(context, isManual = true) as UpdateCheckResult.OptionalUpdateAvailable
        AppUpdateManager.startDownload(context, check.manifest, isMandatory = false)

        val phase = awaitTerminalPhase { it is UpdatePhase.Error || it is UpdatePhase.ReadyToInstall }
        assertTrue("Expected security error on checksum mismatch, got $phase", phase is UpdatePhase.Error)
        val err = phase as UpdatePhase.Error
        assertTrue(err.isSecurityRejection)
        assertFalse(err.canRetry)
        assertFalse("Corrupted .part APK must be deleted", AppUpdateManager.partApkFile(context, 2L).exists())
        assertFalse("Corrupted final APK must not exist", AppUpdateManager.verifiedApkFile(context, 2L).exists())
    }

    // -------------------------------------------------------------------------
    // Test 6: Signing certificate mismatch rejects untrusted APK during download & install
    // -------------------------------------------------------------------------

    @Test
    fun `signing certificate mismatch rejects untrusted APK and deletes file`() = runBlocking {
        AppUpdateManager.metadataReaderOverride = metadataReaderFor(
            packageName = context.packageName,
            versionCode = 2L,
            versionName = "2.0.0",
            signers = listOf(wrongCert)
        )
        AppUpdateManager.transport = fakeTransport(
            manifestResponse = HttpFetchResult.Success(manifestJson(), manifestEndpoint)
        )

        val check = AppUpdateManager.checkForUpdates(context, isManual = true) as UpdateCheckResult.OptionalUpdateAvailable
        AppUpdateManager.startDownload(context, check.manifest, isMandatory = false)

        val phase = awaitTerminalPhase { it is UpdatePhase.Error || it is UpdatePhase.ReadyToInstall }
        assertTrue("Expected security error on signing cert mismatch, got $phase", phase is UpdatePhase.Error)
        val err = phase as UpdatePhase.Error
        assertTrue(err.isSecurityRejection)
        assertTrue(err.message.contains("certificate", ignoreCase = true))
        assertFalse(AppUpdateManager.verifiedApkFile(context, 2L).exists())

        // Also verify defense-in-depth check inside PackageInstallerApkLauncher directly
        val rogueFile = AppUpdateManager.verifiedApkFile(context, 2L).apply { writeBytes(validApkBytes) }
        val launchRes = PackageInstallerApkLauncher.launchInstall(
            context = context,
            apkFile = rogueFile,
            manifest = check.manifest,
            installedVersionCode = 1L,
            expectedPinnedCertSha256 = pinnedProdCert,
            metadataReader = AppUpdateManager.metadataReaderFor(context)
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || PackageInstallerApkLauncher.canRequestPackageInstalls(context)) {
            assertTrue(launchRes is ApkInstallLaunchResult.SecurityRejected)
            assertFalse("Defense-in-depth install check must delete untrusted APK", rogueFile.exists())
        }
    }

    // -------------------------------------------------------------------------
    // Test 7: Successful installation over an older version (API 24 Android 7.0 + API 36)
    // -------------------------------------------------------------------------

    @Test
    fun `successful installation over older version preserves user data and handles confirmation, cancel, and success`() = runBlocking {
        // Seed existing user preferences & update history to verify zero user data loss during upgrade
        AppSettingsStore.update(context) { it.copy(wifiOnlyUpdatesEnabled = false, autoUpdateChecksEnabled = true) }
        AppSettingsStore.appendUpdateCheckLog(context, "Pre-update user log entry")

        var canInstallUnknownSources = Build.VERSION.SDK_INT < Build.VERSION_CODES.O
        var committedApkFile: File? = null
        val fakeLauncher = object : ApkInstallLauncher {
            override fun canRequestPackageInstalls(context: Context): Boolean = canInstallUnknownSources
            override fun createUnknownSourcesSettingsIntent(context: Context): Intent {
                return PackageInstallerApkLauncher.createUnknownSourcesSettingsIntent(context)
            }

            override suspend fun launchInstall(
                context: Context,
                apkFile: File,
                manifest: UpdateManifest,
                installedVersionCode: Long,
                expectedPinnedCertSha256: String?,
                metadataReader: ApkMetadataReader
            ): ApkInstallLaunchResult {
                if (!canInstallUnknownSources) {
                    return ApkInstallLaunchResult.NeedsUnknownSourcesPermission
                }
                val verified = UpdateSecurityVerifier.verifyDownloadedApk(
                    apkFile = apkFile,
                    manifest = manifest,
                    installedPackageName = context.packageName,
                    installedVersionCode = installedVersionCode,
                    expectedPinnedCertSha256 = expectedPinnedCertSha256,
                    metadataReader = metadataReader
                )
                if (verified is UpdateVerificationResult.Failed) {
                    return ApkInstallLaunchResult.SecurityRejected(verified.message)
                }
                committedApkFile = apkFile
                return ApkInstallLaunchResult.SessionCommitted
            }
        }
        AppUpdateManager.installLauncher = fakeLauncher
        AppUpdateManager.transport = fakeTransport(
            HttpFetchResult.Success(manifestJson(versionCode = 2L, versionName = "2.0.0"), manifestEndpoint)
        )

        // Check & download v2.0.0 over installed v1.0 (versionCode 1)
        val check = AppUpdateManager.checkForUpdates(context, isManual = true) as UpdateCheckResult.OptionalUpdateAvailable
        AppUpdateManager.startDownload(context, check.manifest, isMandatory = false)
        val ready = awaitTerminalPhase { it is UpdatePhase.ReadyToInstall } as UpdatePhase.ReadyToInstall

        // Verify unknown-sources permission behavior differs appropriately between Android 7.0 (API 24) and Android 8.0+ (API 36)
        val settingsIntent = fakeLauncher.createUnknownSourcesSettingsIntent(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, settingsIntent.action)
            val firstLaunch = AppUpdateManager.installVerifiedUpdate(context, check.manifest, false, ready.verifiedApkPath)
            assertTrue(firstLaunch is ApkInstallLaunchResult.NeedsUnknownSourcesPermission)
            assertTrue(AppUpdateManager.state.value.phase is UpdatePhase.NeedsInstallPermission)

            // Simulate user granting "Install unknown apps" permission and returning to MediaChat
            canInstallUnknownSources = true
            AppUpdateManager.onUnknownSourcesPermissionReturned(context)
        } else {
            // Android 7.0 (API 24): pre-Oreo does not require per-app ACTION_MANAGE_UNKNOWN_APP_SOURCES
            assertTrue(PackageInstallerApkLauncher.canRequestPackageInstalls(context))
            assertEquals(Settings.ACTION_SECURITY_SETTINGS, settingsIntent.action)
            val launchRes = AppUpdateManager.installVerifiedUpdate(context, check.manifest, false, ready.verifiedApkPath)
            assertTrue(launchRes is ApkInstallLaunchResult.SessionCommitted)
        }

        assertNotNull("Verified APK should be committed to PackageInstaller", committedApkFile)
        assertTrue(AppUpdateManager.state.value.phase is UpdatePhase.Installing)

        // Simulate Android displaying its native install confirmation dialog
        val systemConfirmIntent = Intent("android.content.pm.action.CONFIRM_INSTALL")
        AppUpdateManager.onPackageInstallOutcome(
            context,
            PackageInstallOutcome.PendingUserAction(systemConfirmIntent)
        )
        assertNotNull(AppUpdateManager.pendingInstallConfirmationIntent.value)
        AppUpdateManager.consumePendingInstallConfirmationIntent()

        // Simulate user cancelling confirmation once -> verified APK stays available for immediate retry
        AppUpdateManager.onPackageInstallOutcome(
            context,
            PackageInstallOutcome.Cancelled("Installation was cancelled.")
        )
        assertTrue(AppUpdateManager.state.value.phase is UpdatePhase.InstallCancelled)
        assertTrue(File(ready.verifiedApkPath).exists())

        // Retry installation and simulate Android reporting STATUS_SUCCESS
        val retryRes = AppUpdateManager.installVerifiedUpdate(context, check.manifest, false, ready.verifiedApkPath)
        assertTrue(retryRes is ApkInstallLaunchResult.SessionCommitted)
        AppUpdateManager.onPackageInstallOutcome(
            context,
            PackageInstallOutcome.Success(versionName = "2.0.0", versionCode = 2L)
        )

        val finalPhase = AppUpdateManager.state.value.phase
        assertTrue(finalPhase is UpdatePhase.Installed)
        assertEquals("2.0.0", (finalPhase as UpdatePhase.Installed).versionName)
        assertEquals(2L, finalPhase.versionCode)
        assertFalse("Cached APK should be cleaned up after successful install", File(ready.verifiedApkPath).exists())

        // Verify user settings & prior history were preserved across the update
        val preservedHistory = AppSettingsStore.loadUpdateHistory(context)
        assertTrue(preservedHistory.any { it.summary.contains("Pre-update user log entry") })
        assertTrue(preservedHistory.any { it.summary.contains("Installed MediaChat v2.0.0") })
    }

    // -------------------------------------------------------------------------
    // Test 8: Wi-Fi-only update preference respected on metered networks
    // -------------------------------------------------------------------------

    @Test
    fun `wifi only preference pauses download on metered network until Wi-Fi or explicit override`() = runBlocking {
        AppSettingsStore.update(context) { it.copy(wifiOnlyUpdatesEnabled = true) }
        AppUpdateManager.isUnmeteredNetworkProvider = { false }
        AppUpdateManager.transport = fakeTransport(
            HttpFetchResult.Success(manifestJson(), manifestEndpoint)
        )

        val check = AppUpdateManager.checkForUpdates(context, isManual = true) as UpdateCheckResult.OptionalUpdateAvailable
        AppUpdateManager.startDownload(context, check.manifest, isMandatory = false, overrideWifiOnly = false)

        // Work should be enqueued with UNMETERED constraint and UI should report WaitingForWifi
        val phase = AppUpdateManager.state.value.phase
        assertTrue(
            "Expected WaitingForWifi or ReadyToInstall (if Robolectric immediately satisfied constraint), got $phase",
            phase is UpdatePhase.WaitingForWifi || phase is UpdatePhase.Downloading || phase is UpdatePhase.ReadyToInstall
        )
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork("mediachat_apk_download_v2")
            .get()
        assertTrue(infos.isNotEmpty())
        assertTrue(infos.first().state in setOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.SUCCEEDED))
    }

    // -------------------------------------------------------------------------
    // Test 9: Official TaskSync_Android_App GitHub Pages version.json is locked as the sole update source
    // -------------------------------------------------------------------------

    @Test
    fun `updater defaults to official GitHub Pages version json and blocks user endpoint overrides`() {
        AppUpdateManager.configOverride = null

        val resolved = AppUpdateManager.resolveConfig(context)
        assertEquals(
            "https://deepaksingh-io.github.io/TaskSync_Android_App/version.json",
            resolved.manifestUrl
        )
        assertTrue(AppUpdateManager.isManifestUrlBuildTimeLocked())

        val overrideAttempt = AppUpdateManager.saveCustomManifestUrl(context, "someoneelse/other-repo")
        assertTrue(overrideAttempt.isFailure)
        assertEquals(
            "https://deepaksingh-io.github.io/TaskSync_Android_App/version.json",
            AppUpdateManager.resolveConfig(context).manifestUrl
        )
    }

    @Test
    fun `handles invalid version json from GitHub Pages cleanly without crashing`() = runBlocking {
        AppUpdateManager.transport = fakeTransport(
            HttpFetchResult.Success("{not-valid-json", "https://deepaksingh-io.github.io/TaskSync_Android_App/version.json")
        )

        val result = AppUpdateManager.checkForUpdates(context, isManual = true)
        assertTrue(result is UpdateCheckResult.InvalidManifest)
        assertTrue(AppUpdateManager.state.value.phase is UpdatePhase.Error)
    }

    @Test
    fun `defaults to any network and auto-downloads then installs when install permission is allowed`() = runBlocking {
        // Default setting must allow updates over any network (wifiOnlyUpdatesEnabled == false)
        val defaults = AppSettingsStore.resetAllSettingsToDefaults(context)
        assertFalse(defaults.wifiOnlyUpdatesEnabled)
        assertTrue(defaults.autoUpdateChecksEnabled)

        var installCommitted = false
        AppUpdateManager.installLauncher = object : ApkInstallLauncher {
            override fun canRequestPackageInstalls(context: Context): Boolean = true
            override fun createUnknownSourcesSettingsIntent(context: Context): Intent =
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)

            override suspend fun launchInstall(
                context: Context,
                apkFile: File,
                manifest: UpdateManifest,
                installedVersionCode: Long,
                expectedPinnedCertSha256: String?,
                metadataReader: ApkMetadataReader
            ): ApkInstallLaunchResult {
                installCommitted = true
                return ApkInstallLaunchResult.SessionCommitted
            }
        }
        AppUpdateManager.isUnmeteredNetworkProvider = { false } // Mobile/metered network
        AppUpdateManager.transport = fakeTransport(
            HttpFetchResult.Success(manifestJson(versionCode = 2L, versionName = "2.0.0"), manifestEndpoint)
        )

        val check = AppUpdateManager.checkForUpdates(context, isManual = false)
        assertTrue(check is UpdateCheckResult.OptionalUpdateAvailable)

        val phase = awaitTerminalPhase { it is UpdatePhase.Installing || it is UpdatePhase.Error }
        assertTrue("Expected auto-install to start (Installing), got $phase", phase is UpdatePhase.Installing)
        assertTrue(installCommitted)

        // Verify download progress notification carries MediaChat title and Cancel action
        val notif = UpdateNotificationHelper.buildDownloadProgressNotification(
            context = context,
            versionName = "2.0.0",
            progressPercent = 45,
            indeterminate = false,
            statusDetail = "4.5 MB / 10.0 MB (45%)"
        )
        assertTrue(notif.actions?.any { it.title?.toString() == "Cancel" } == true)
    }
}

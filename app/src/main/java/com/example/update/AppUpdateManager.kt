package com.example.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.BuildConfig
import com.example.notifications.NotificationSettingsStore
import com.example.settings.AppSettingsStore
import com.example.settings.BackgroundDataPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Central coordinator for MediaChat's GitHub Releases automatic APK update system.
 *
 * Responsibilities:
 * - Resolves configurable HTTPS manifest endpoint (BuildConfig or Settings-stored HTTPS endpoint)
 * - Resolves pinned signing certificate SHA-256 (BuildConfig production pin, with debug-only fallback to installed cert)
 * - Performs version checking (optional, mandatory, minimumSupportedVersion, strict anti-downgrade)
 * - Coordinates WorkManager background downloading with Wi-Fi-only preference, deduplication, cancellation, and retry
 * - Coordinates Android PackageInstaller verification, unknown-sources permission, confirmation dialog, and result handling
 * - Preserves and appends to existing AppSettingsStore update history
 */
object AppUpdateManager {

    const val OFFICIAL_GITHUB_REPO = "DeepakSingh-io/TaskSync_Android_App"
    const val OFFICIAL_PAGES_BASE_URL = "https://deepaksingh-io.github.io/TaskSync_Android_App"
    const val OFFICIAL_VERSION_JSON_URL = "$OFFICIAL_PAGES_BASE_URL/version.json"

    private const val PREFS_NAME = "mediachat_update_config_prefs"
    private const val KEY_RATE_LIMIT_UNTIL_MS = "rate_limit_until_ms"
    private const val KEY_LAST_AUTO_CHECK_SESSION_MS = "last_auto_check_session_ms"

    private const val PERIODIC_CHECK_WORK_NAME = "mediachat_periodic_update_check"
    private const val DOWNLOAD_WORK_PREFIX = "mediachat_apk_download_v"
    private const val AUTO_CHECK_MIN_INTERVAL_MS = 6L * 60L * 60L * 1000L // 6 hours between launch auto-checks

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Injectable dependencies for deterministic testing (default to production implementations)
    @Volatile
    var transport: UpdateTransport = HttpUrlConnectionUpdateTransport(
        userAgent = "MediaChat/${BuildConfig.VERSION_NAME} (Android)"
    )

    @Volatile
    var installLauncher: ApkInstallLauncher = PackageInstallerApkLauncher

    @Volatile
    var metadataReaderOverride: ApkMetadataReader? = null

    @Volatile
    var configOverride: UpdateConfig? = null

    @Volatile
    var installedVersionCodeProvider: (Context) -> Long = { ctx -> readInstalledVersionCode(ctx) }

    @Volatile
    var installedVersionNameProvider: (Context) -> String = { ctx -> readInstalledVersionName(ctx) }

    @Volatile
    var isUnmeteredNetworkProvider: (Context) -> Boolean = { ctx -> isDeviceOnUnmeteredNetwork(ctx) }

    private val _state = MutableStateFlow(
        UpdateUiState(
            installedVersionName = BuildConfig.VERSION_NAME,
            installedVersionCode = BuildConfig.VERSION_CODE.toLong(),
            configuredManifestUrl = BuildConfig.UPDATE_MANIFEST_URL.trim().ifBlank { OFFICIAL_VERSION_JSON_URL },
            isPinnedCertificateConfigured = UpdateManifestParser.normalizeSha256(BuildConfig.UPDATE_PINNED_CERT_SHA256) != null,
            lastCheckedMillis = 0L,
            phase = UpdatePhase.Idle
        )
    )
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private val _pendingInstallConfirmationIntent = MutableStateFlow<Intent?>(null)
    val pendingInstallConfirmationIntent: StateFlow<Intent?> = _pendingInstallConfirmationIntent.asStateFlow()

    private var activeDownloadWorkName: String? = null
    private var activeWorkObserverJob: Job? = null

    fun metadataReaderFor(context: Context): ApkMetadataReader {
        return metadataReaderOverride ?: AndroidApkMetadataReader(context.applicationContext)
    }

    fun updatesDirectory(context: Context): File {
        return File(context.applicationContext.filesDir, "app_updates").apply { mkdirs() }
    }

    fun verifiedApkFile(context: Context, versionCode: Long): File {
        val dir = updatesDirectory(context)
        val file = File(dir, "mediachat-update-v$versionCode.apk")
        require(file.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
            "Invalid update APK path."
        }
        return file
    }

    fun partApkFile(context: Context, versionCode: Long): File {
        val dir = updatesDirectory(context)
        val file = File(dir, "mediachat-update-v$versionCode.apk.part")
        require(file.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
            "Invalid update partial APK path."
        }
        return file
    }

    fun resolveConfig(context: Context): UpdateConfig {
        configOverride?.let { return it }
        val effectiveUrl = BuildConfig.UPDATE_MANIFEST_URL.trim().ifBlank { OFFICIAL_VERSION_JSON_URL }

        return UpdateConfig(
            manifestUrl = effectiveUrl,
            pinnedReleaseCertSha256 = BuildConfig.UPDATE_PINNED_CERT_SHA256.trim(),
            allowDebugInstalledCertFallback = true
        )
    }

    fun isManifestUrlBuildTimeLocked(): Boolean = true

    /**
     * Resolves the pinned signing certificate SHA-256.
     * - Production builds (`!allowDebugInstalledCertFallback`): strictly requires a valid compile-time
     *   pinned production release certificate SHA-256; fails closed (returns null) if absent.
     * - Debug builds (`allowDebugInstalledCertFallback`): uses the compile-time pinned cert if set,
     *   otherwise pins to the currently installed debug APK's own signing certificate so updates
     *   can never swap signing identity.
     */
    fun resolveExpectedSigningCertSha256(context: Context): String? {
        val cfg = resolveConfig(context)
        val explicitPin = UpdateManifestParser.normalizeSha256(cfg.pinnedReleaseCertSha256)
        if (explicitPin != null) return explicitPin
        if (!cfg.allowDebugInstalledCertFallback) return null
        return metadataReaderFor(context).readInstalledSigningCertSha256(context)
            ?.let { UpdateManifestParser.normalizeSha256(it) }
    }

    @Suppress("UNUSED_PARAMETER")
    fun saveCustomManifestUrl(context: Context, rawInput: String): Result<String> {
        return Result.failure(
            IllegalStateException("Update source is locked to the official repository ($OFFICIAL_GITHUB_REPO).")
        )
    }

    fun syncSnapshot(context: Context) {
        val app = context.applicationContext
        val cfg = resolveConfig(app)
        val installedCode = installedVersionCodeProvider(app)
        val installedName = installedVersionNameProvider(app)
        val lastChecked = NotificationSettingsStore.loadLastUpdateCheckMillis(app)
        val hasPin = resolveExpectedSigningCertSha256(app) != null
        _state.update { current ->
            current.copy(
                installedVersionName = installedName,
                installedVersionCode = installedCode,
                configuredManifestUrl = cfg.manifestUrl,
                isPinnedCertificateConfigured = hasPin,
                lastCheckedMillis = lastChecked
            )
        }
    }

    /**
     * Triggered when the app launches. Respects `autoUpdateChecksEnabled`, rate-limit backoff,
     * and avoids redundant checks within the cooldown window.
     */
    suspend fun maybeRunLaunchAutoUpdateCheck(context: Context) {
        val app = context.applicationContext
        syncSnapshot(app)
        val settings = AppSettingsStore.ensureLoaded(app)
        val allowBackground = BackgroundDataPolicy.isNonEssentialBackgroundDataAllowed(app, settings)
        schedulePeriodicAutoUpdateCheck(
            context = app,
            enabled = settings.autoUpdateChecksEnabled && settings.allowBackgroundData,
            wifiOnly = settings.wifiOnlyUpdatesEnabled
        )
        if (!settings.autoUpdateChecksEnabled || !allowBackground) return
        if (resolveConfig(app).manifestUrl.isBlank()) return

        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastAutoMs = prefs.getLong(KEY_LAST_AUTO_CHECK_SESSION_MS, 0L)
        if (now - lastAutoMs < AUTO_CHECK_MIN_INTERVAL_MS) return

        // If Wi-Fi-only is enabled and currently on mobile/metered network, skip silent background launch check
        if (settings.wifiOnlyUpdatesEnabled && !isUnmeteredNetworkProvider(app)) {
            return
        }

        prefs.edit().putLong(KEY_LAST_AUTO_CHECK_SESSION_MS, now).apply()
        checkForUpdates(app, isManual = false)
    }

    fun schedulePeriodicAutoUpdateCheck(
        context: Context,
        enabled: Boolean,
        wifiOnly: Boolean
    ) {
        val app = context.applicationContext
        val workManager = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
        val allowBgData = AppSettingsStore.ensureLoaded(app).allowBackgroundData
        if (!enabled || !allowBgData) {
            workManager.cancelUniqueWork(PERIODIC_CHECK_WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<AutoUpdateCheckWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_CHECK_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    /**
     * Checks the configured GitHub Releases / manifest HTTPS endpoint, validates the manifest,
     * evaluates version rules (optional, mandatory, minimumSupportedVersion, anti-downgrade),
     * and updates UI state & update history.
     */
    suspend fun checkForUpdates(
        context: Context,
        isManual: Boolean = true
    ): UpdateCheckResult {
        val app = context.applicationContext
        syncSnapshot(app)

        val cfg = resolveConfig(app)
        val installedCode = installedVersionCodeProvider(app)
        val installedName = installedVersionNameProvider(app)

        if (cfg.manifestUrl.isBlank()) {
            val msg = "Update source is not configured."
            if (isManual) {
                _state.update {
                    it.copy(
                        phase = UpdatePhase.Error(
                            message = msg,
                            canRetry = false
                        )
                    )
                }
            }
            return UpdateCheckResult.NotConfigured
        }

        // Honor prior GitHub API rate-limit backoff window
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rateLimitedUntil = prefs.getLong(KEY_RATE_LIMIT_UNTIL_MS, 0L)
        val now = System.currentTimeMillis()
        if (rateLimitedUntil > now) {
            val remainingSec = ((rateLimitedUntil - now) / 1000L).coerceAtLeast(1L)
            val msg = "GitHub API rate limit active. Try again in ${remainingSec}s."
            _state.update {
                it.copy(
                    phase = UpdatePhase.Error(
                        message = msg,
                        canRetry = true,
                        isRateLimited = true,
                        retryAfterSeconds = remainingSec
                    )
                )
            }
            return UpdateCheckResult.RateLimited(remainingSec, msg)
        }

        val currentPhase = _state.value.phase
        if (currentPhase is UpdatePhase.Downloading || currentPhase is UpdatePhase.Installing) {
            return UpdateCheckResult.NetworkError("An update download or installation is already in progress.")
        }

        _state.update { it.copy(phase = UpdatePhase.Checking) }

        val sourceHost = runCatching { URI(cfg.manifestUrl).host }.getOrNull()
        val fetchResult = transport.fetchText(cfg.manifestUrl, allowedExtraHost = sourceHost)

        return when (fetchResult) {
            is HttpFetchResult.RateLimited -> {
                val waitSec = (fetchResult.retryAfterSeconds ?: 60L).coerceIn(10L, 3600L)
                prefs.edit().putLong(KEY_RATE_LIMIT_UNTIL_MS, System.currentTimeMillis() + waitSec * 1000L).apply()
                _state.update {
                    it.copy(
                        phase = UpdatePhase.Error(
                            message = fetchResult.message,
                            canRetry = true,
                            isRateLimited = true,
                            retryAfterSeconds = waitSec
                        )
                    )
                }
                UpdateCheckResult.RateLimited(waitSec, fetchResult.message)
            }

            is HttpFetchResult.Failure -> {
                _state.update {
                    it.copy(
                        phase = UpdatePhase.Error(
                            message = fetchResult.message,
                            canRetry = true
                        )
                    )
                }
                UpdateCheckResult.NetworkError(fetchResult.message, fetchResult.httpCode)
            }

            is HttpFetchResult.Success -> {
                val manifestResult = UpdateManifestParser.parseRemotePayload(
                    rawJson = fetchResult.body,
                    sourceUrl = fetchResult.finalUrl,
                    fetchManifestAsset = { assetUrl ->
                        when (val assetFetch = transport.fetchText(assetUrl, allowedExtraHost = sourceHost)) {
                            is HttpFetchResult.Success -> Result.success(assetFetch.body)
                            is HttpFetchResult.RateLimited -> Result.failure(IllegalStateException(assetFetch.message))
                            is HttpFetchResult.Failure -> Result.failure(IllegalStateException(assetFetch.message))
                        }
                    }
                )

                val manifest = manifestResult.getOrElse { err ->
                    val reason = err.message ?: "Remote update manifest failed validation."
                    _state.update {
                        it.copy(
                            phase = UpdatePhase.Error(
                                message = reason,
                                canRetry = true,
                                isSecurityRejection = true
                            )
                        )
                    }
                    return UpdateCheckResult.InvalidManifest(reason)
                }

                val checkedAt = System.currentTimeMillis()
                NotificationSettingsStore.saveLastUpdateCheckMillis(app, checkedAt)

                val evaluated = UpdateManifestParser.evaluateVersionPolicy(
                    installedVersionCode = installedCode,
                    installedVersionName = installedName,
                    manifest = manifest
                )

                when (evaluated) {
                    is UpdateCheckResult.UpToDate -> {
                        val summary = "Verified up to date on v$installedName (Build $installedCode)"
                        AppSettingsStore.appendUpdateCheckLog(app, summary)
                        _state.update {
                            it.copy(
                                lastCheckedMillis = checkedAt,
                                phase = UpdatePhase.UpToDate(
                                    checkedAtMillis = checkedAt,
                                    message = summary
                                )
                            )
                        }
                    }

                    is UpdateCheckResult.OptionalUpdateAvailable -> {
                        val cached = findAlreadyVerifiedApk(app, manifest, installedCode)
                        AppSettingsStore.appendUpdateCheckLog(
                            app,
                            "Optional update available: v${manifest.versionName} (Build ${manifest.versionCode})"
                        )
                        _state.update {
                            it.copy(
                                lastCheckedMillis = checkedAt,
                                phase = if (cached != null) {
                                    UpdatePhase.ReadyToInstall(
                                        manifest = manifest,
                                        isMandatory = false,
                                        verifiedApkPath = cached.absolutePath
                                    )
                                } else {
                                    UpdatePhase.UpdateAvailable(
                                        manifest = manifest,
                                        isMandatory = false,
                                        cachedVerifiedApkPath = null
                                    )
                                }
                            )
                        }
                        if (!isManual) {
                            maybeAutoDownloadAndInstall(
                                app = app,
                                manifest = manifest,
                                isMandatory = false,
                                cachedVerifiedApk = cached
                            )
                        }
                    }

                    is UpdateCheckResult.MandatoryUpdateRequired -> {
                        val cached = findAlreadyVerifiedApk(app, manifest, installedCode)
                        AppSettingsStore.appendUpdateCheckLog(
                            app,
                            "Mandatory update required: v${manifest.versionName} (Build ${manifest.versionCode})"
                        )
                        _state.update {
                            it.copy(
                                lastCheckedMillis = checkedAt,
                                phase = if (cached != null) {
                                    UpdatePhase.ReadyToInstall(
                                        manifest = manifest,
                                        isMandatory = true,
                                        verifiedApkPath = cached.absolutePath
                                    )
                                } else {
                                    UpdatePhase.UpdateAvailable(
                                        manifest = manifest,
                                        isMandatory = true,
                                        mandatoryReason = evaluated.reason,
                                        cachedVerifiedApkPath = null
                                    )
                                }
                            )
                        }
                        if (!isManual) {
                            maybeAutoDownloadAndInstall(
                                app = app,
                                manifest = manifest,
                                isMandatory = true,
                                cachedVerifiedApk = cached
                            )
                        }
                    }

                    else -> Unit
                }

                evaluated
            }
        }
    }

    private suspend fun maybeAutoDownloadAndInstall(
        app: Context,
        manifest: UpdateManifest,
        isMandatory: Boolean,
        cachedVerifiedApk: File?
    ) {
        val settings = AppSettingsStore.ensureLoaded(app)
        if (!settings.autoUpdateChecksEnabled) return
        if (!BackgroundDataPolicy.isNonEssentialBackgroundDataAllowed(app, settings)) return
        if (!installLauncher.canRequestPackageInstalls(app)) return
        if (settings.wifiOnlyUpdatesEnabled && !isUnmeteredNetworkProvider(app)) return

        if (cachedVerifiedApk != null) {
            installVerifiedUpdate(
                context = app,
                manifest = manifest,
                isMandatory = isMandatory,
                verifiedApkPath = cachedVerifiedApk.absolutePath
            )
        } else {
            startDownload(
                context = app,
                manifest = manifest,
                isMandatory = isMandatory,
                overrideWifiOnly = false,
                autoInstallOnVerified = true
            )
        }
    }

    /**
     * Starts or resumes a reliable WorkManager background APK download, respecting
     * Wi-Fi-only preferences unless the user explicitly overrides for this download.
     */
    fun startDownload(
        context: Context,
        manifest: UpdateManifest,
        isMandatory: Boolean,
        overrideWifiOnly: Boolean = false,
        autoInstallOnVerified: Boolean = false
    ) {
        val app = context.applicationContext
        val installedCode = installedVersionCodeProvider(app)

        // Never allow downgrading
        if (manifest.versionCode <= installedCode) {
            _state.update {
                it.copy(
                    phase = UpdatePhase.UpToDate(
                        checkedAtMillis = System.currentTimeMillis(),
                        message = "Already running v${installedVersionNameProvider(app)} (Build $installedCode)."
                    )
                )
            }
            return
        }

        val expectedCert = resolveExpectedSigningCertSha256(app)
        if (expectedCert == null) {
            _state.update {
                it.copy(
                    phase = UpdatePhase.Error(
                        message = "Update blocked: pinned production release signing certificate is not configured.",
                        canRetry = false,
                        manifest = manifest,
                        isMandatory = isMandatory,
                        isSecurityRejection = true
                    )
                )
            }
            return
        }

        // Avoid duplicate downloads if verified APK already exists locally
        val cached = findAlreadyVerifiedApk(app, manifest, installedCode)
        if (cached != null) {
            _state.update {
                it.copy(
                    phase = UpdatePhase.ReadyToInstall(
                        manifest = manifest,
                        isMandatory = isMandatory,
                        verifiedApkPath = cached.absolutePath
                    )
                )
            }
            return
        }

        val settings = AppSettingsStore.ensureLoaded(app)
        val requireWifi = settings.wifiOnlyUpdatesEnabled && !overrideWifiOnly
        val onWifiNow = isUnmeteredNetworkProvider(app)
        val workName = "$DOWNLOAD_WORK_PREFIX${manifest.versionCode}"
        activeDownloadWorkName = workName

        val cfg = resolveConfig(app)
        val manifestHost = runCatching { URI(cfg.manifestUrl).host }.getOrNull()

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (requireWifi) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val workRequest = OneTimeWorkRequestBuilder<ApkDownloadWorker>()
            .setConstraints(constraints)
            .setInputData(
                ApkDownloadWorker.buildInputData(
                    manifest = manifest,
                    manifestHost = manifestHost,
                    pinnedCertSha256 = expectedCert
                )
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()

        val workManager = WorkManager.getInstance(app)
        // ExistingWorkPolicy.KEEP avoids duplicate concurrent downloads for the same release
        val policy = if (overrideWifiOnly) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        workManager.enqueueUniqueWork(workName, policy, workRequest)

        if (!(requireWifi && !onWifiNow)) {
            UpdateNotificationHelper.showDownloadProgress(
                context = app,
                versionName = manifest.versionName,
                progressPercent = 0,
                indeterminate = true,
                statusDetail = "Downloading update…"
            )
        }

        _state.update {
            it.copy(
                phase = if (requireWifi && !onWifiNow) {
                    UpdatePhase.WaitingForWifi(manifest = manifest, isMandatory = isMandatory)
                } else {
                    UpdatePhase.Downloading(
                        manifest = manifest,
                        isMandatory = isMandatory,
                        bytesDownloaded = partApkFile(app, manifest.versionCode).takeIf { it.exists() }?.length() ?: 0L,
                        totalBytes = manifest.fileSizeBytes,
                        progressPercent = 0,
                        isResuming = partApkFile(app, manifest.versionCode).exists()
                    )
                }
            )
        }

        observeDownloadWork(app, workName, manifest, isMandatory, autoInstallOnVerified)
    }

    private fun observeDownloadWork(
        appContext: Context,
        workName: String,
        manifest: UpdateManifest,
        isMandatory: Boolean,
        autoInstallOnVerified: Boolean = false
    ) {
        activeWorkObserverJob?.cancel()
        activeWorkObserverJob = scope.launch {
            val workManager = WorkManager.getInstance(appContext)
            workManager.getWorkInfosForUniqueWorkFlow(workName).collect { infos ->
                val info = infos.firstOrNull() ?: return@collect
                when (info.state) {
                    WorkInfo.State.ENQUEUED -> {
                        val settings = AppSettingsStore.current(appContext)
                        if (settings.wifiOnlyUpdatesEnabled && !isUnmeteredNetworkProvider(appContext)) {
                            _state.update {
                                it.copy(
                                    phase = UpdatePhase.WaitingForWifi(
                                        manifest = manifest,
                                        isMandatory = isMandatory
                                    )
                                )
                            }
                        }
                    }

                    WorkInfo.State.RUNNING -> {
                        val stage = info.progress.getString(ApkDownloadWorker.KEY_STAGE)
                        if (stage == ApkDownloadWorker.STAGE_VERIFYING) {
                            _state.update {
                                it.copy(
                                    phase = UpdatePhase.Verifying(
                                        manifest = manifest,
                                        isMandatory = isMandatory
                                    )
                                )
                            }
                        } else {
                            val bytes = info.progress.getLong(ApkDownloadWorker.KEY_PROGRESS_BYTES, 0L)
                            val total = info.progress.getLong(ApkDownloadWorker.KEY_TOTAL_BYTES, manifest.fileSizeBytes)
                            val pct = info.progress.getInt(ApkDownloadWorker.KEY_PROGRESS_PERCENT, 0)
                            val resuming = info.progress.getBoolean(ApkDownloadWorker.KEY_IS_RESUMING, false)
                            _state.update {
                                it.copy(
                                    phase = UpdatePhase.Downloading(
                                        manifest = manifest,
                                        isMandatory = isMandatory,
                                        bytesDownloaded = bytes,
                                        totalBytes = total,
                                        progressPercent = pct,
                                        isResuming = resuming
                                    )
                                )
                            }
                        }
                    }

                    WorkInfo.State.SUCCEEDED -> {
                        val path = info.outputData.getString(ApkDownloadWorker.KEY_OUTPUT_APK_PATH)
                        if (!path.isNullOrBlank() && File(path).exists()) {
                            AppSettingsStore.appendUpdateCheckLog(
                                appContext,
                                "Downloaded & verified MediaChat v${manifest.versionName} (Build ${manifest.versionCode})"
                            )
                            _state.update {
                                it.copy(
                                    phase = UpdatePhase.ReadyToInstall(
                                        manifest = manifest,
                                        isMandatory = isMandatory,
                                        verifiedApkPath = path
                                    )
                                )
                            }
                            if (autoInstallOnVerified && installLauncher.canRequestPackageInstalls(appContext)) {
                                scope.launch {
                                    installVerifiedUpdate(
                                        context = appContext,
                                        manifest = manifest,
                                        isMandatory = isMandatory,
                                        verifiedApkPath = path
                                    )
                                }
                            }
                        } else {
                            _state.update {
                                it.copy(
                                    phase = UpdatePhase.Error(
                                        message = "Verified update APK could not be located on device.",
                                        canRetry = true,
                                        manifest = manifest,
                                        isMandatory = isMandatory
                                    )
                                )
                            }
                        }
                    }

                    WorkInfo.State.FAILED -> {
                        val errMsg = info.outputData.getString(ApkDownloadWorker.KEY_ERROR_MESSAGE)
                            ?: "Update download failed."
                        val isSec = info.outputData.getBoolean(ApkDownloadWorker.KEY_IS_SECURITY_ERROR, false)
                        val isRate = info.outputData.getBoolean(ApkDownloadWorker.KEY_IS_RATE_LIMITED, false)
                        val retryAfter = info.outputData.getLong(ApkDownloadWorker.KEY_RETRY_AFTER_SECONDS, 0L)
                            .takeIf { it > 0L }
                        AppSettingsStore.appendUpdateCheckLog(
                            appContext,
                            "Update failed for v${manifest.versionName}: $errMsg"
                        )
                        _state.update {
                            it.copy(
                                phase = UpdatePhase.Error(
                                    message = errMsg,
                                    canRetry = !isSec,
                                    manifest = manifest,
                                    isMandatory = isMandatory,
                                    isRateLimited = isRate,
                                    retryAfterSeconds = retryAfter,
                                    isSecurityRejection = isSec
                                )
                            )
                        }
                    }

                    WorkInfo.State.CANCELLED -> {
                        UpdateNotificationHelper.cancelDownloadNotification(appContext)
                        _state.update {
                            it.copy(
                                phase = UpdatePhase.UpdateAvailable(
                                    manifest = manifest,
                                    isMandatory = isMandatory
                                )
                            )
                        }
                    }

                    WorkInfo.State.BLOCKED -> Unit
                }
                if (info.state.isFinished) {
                    activeWorkObserverJob?.cancel()
                }
            }
        }
    }

    fun cancelDownload(context: Context) {
        val app = context.applicationContext
        val workName = activeDownloadWorkName
        if (!workName.isNullOrBlank()) {
            runCatching { WorkManager.getInstance(app).cancelUniqueWork(workName) }
        }
        activeWorkObserverJob?.cancel()
        UpdateNotificationHelper.cancelDownloadNotification(app)
        val current = _state.value
        val manifest = current.activeManifest
        val mandatory = current.isMandatoryBlocking
        _state.update {
            it.copy(
                phase = if (manifest != null) {
                    UpdatePhase.UpdateAvailable(
                        manifest = manifest,
                        isMandatory = mandatory
                    )
                } else {
                    UpdatePhase.Idle
                }
            )
        }
    }

    fun retryDownload(context: Context, overrideWifiOnly: Boolean = false) {
        val current = _state.value
        val manifest = current.activeManifest ?: return
        startDownload(
            context = context,
            manifest = manifest,
            isMandatory = current.isMandatoryBlocking,
            overrideWifiOnly = overrideWifiOnly
        )
    }

    /**
     * Initiates Android PackageInstaller installation for a verified APK,
     * requesting Android's unknown-sources install permission first if needed.
     */
    suspend fun installVerifiedUpdate(
        context: Context,
        manifest: UpdateManifest,
        isMandatory: Boolean,
        verifiedApkPath: String
    ): ApkInstallLaunchResult {
        val app = context.applicationContext
        val apkFile = File(verifiedApkPath)
        val installedCode = installedVersionCodeProvider(app)
        val expectedCert = resolveExpectedSigningCertSha256(app)

        _state.update {
            it.copy(
                phase = UpdatePhase.Installing(
                    manifest = manifest,
                    isMandatory = isMandatory
                )
            )
        }

        val result = installLauncher.launchInstall(
            context = app,
            apkFile = apkFile,
            manifest = manifest,
            installedVersionCode = installedCode,
            expectedPinnedCertSha256 = expectedCert,
            metadataReader = metadataReaderFor(app)
        )

        when (result) {
            is ApkInstallLaunchResult.NeedsUnknownSourcesPermission -> {
                _state.update {
                    it.copy(
                        phase = UpdatePhase.NeedsInstallPermission(
                            manifest = manifest,
                            isMandatory = isMandatory,
                            verifiedApkPath = verifiedApkPath
                        )
                    )
                }
            }

            is ApkInstallLaunchResult.SecurityRejected -> {
                AppSettingsStore.appendUpdateCheckLog(app, "Rejected update v${manifest.versionName}: ${result.message}")
                _state.update {
                    it.copy(
                        phase = UpdatePhase.Error(
                            message = result.message,
                            canRetry = false,
                            manifest = manifest,
                            isMandatory = isMandatory,
                            isSecurityRejection = true
                        )
                    )
                }
            }

            is ApkInstallLaunchResult.Failed -> {
                AppSettingsStore.appendUpdateCheckLog(app, "Install error v${manifest.versionName}: ${result.message}")
                _state.update {
                    it.copy(
                        phase = UpdatePhase.Error(
                            message = result.message,
                            canRetry = true,
                            manifest = manifest,
                            isMandatory = isMandatory
                        )
                    )
                }
            }

            is ApkInstallLaunchResult.SessionCommitted -> {
                // Waiting for UpdateInstallResultReceiver -> STATUS_PENDING_USER_ACTION -> Android confirmation dialog
            }
        }
        return result
    }

    /**
     * Called when returning from Android's "Install unknown apps" permission screen.
     */
    suspend fun onUnknownSourcesPermissionReturned(context: Context) {
        val currentPhase = _state.value.phase
        if (currentPhase is UpdatePhase.NeedsInstallPermission) {
            if (installLauncher.canRequestPackageInstalls(context)) {
                installVerifiedUpdate(
                    context = context,
                    manifest = currentPhase.manifest,
                    isMandatory = currentPhase.isMandatory,
                    verifiedApkPath = currentPhase.verifiedApkPath
                )
            }
        }
    }

    /**
     * Called by [UpdateInstallResultReceiver] when Android's PackageInstaller reports
     * user confirmation required, success, cancellation, or installation failure.
     */
    fun onPackageInstallOutcome(context: Context, outcome: PackageInstallOutcome) {
        val app = context.applicationContext
        val current = _state.value
        val manifest = current.activeManifest
        val isMandatory = current.isMandatoryBlocking

        when (outcome) {
            is PackageInstallOutcome.PendingUserAction -> {
                val confirmIntent = Intent(outcome.confirmationIntent).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                _pendingInstallConfirmationIntent.value = confirmIntent
                runCatching { app.startActivity(confirmIntent) }
            }

            is PackageInstallOutcome.Success -> {
                val verName = outcome.versionName.ifBlank { manifest?.versionName.orEmpty() }
                val verCode = outcome.versionCode.takeIf { it > 0L } ?: (manifest?.versionCode ?: 0L)
                AppSettingsStore.appendUpdateCheckLog(
                    app,
                    "Installed MediaChat v$verName (Build $verCode)"
                )
                if (verCode > 0L) {
                    runCatching { verifiedApkFile(app, verCode).delete() }
                }
                _pendingInstallConfirmationIntent.value = null
                _state.update {
                    it.copy(
                        phase = UpdatePhase.Installed(
                            versionName = verName,
                            versionCode = verCode
                        )
                    )
                }
            }

            is PackageInstallOutcome.Cancelled -> {
                _pendingInstallConfirmationIntent.value = null
                if (manifest != null) {
                    val apkPath = verifiedApkFile(app, manifest.versionCode).absolutePath
                    _state.update {
                        it.copy(
                            phase = UpdatePhase.InstallCancelled(
                                manifest = manifest,
                                isMandatory = isMandatory,
                                verifiedApkPath = apkPath
                            )
                        )
                    }
                } else {
                    _state.update { it.copy(phase = UpdatePhase.Idle) }
                }
            }

            is PackageInstallOutcome.Failure -> {
                _pendingInstallConfirmationIntent.value = null
                AppSettingsStore.appendUpdateCheckLog(app, outcome.message)
                _state.update {
                    it.copy(
                        phase = UpdatePhase.Error(
                            message = outcome.message,
                            canRetry = true,
                            manifest = manifest,
                            isMandatory = isMandatory
                        )
                    )
                }
            }
        }
    }

    fun consumePendingInstallConfirmationIntent() {
        _pendingInstallConfirmationIntent.value = null
    }

    fun dismissOptionalUpdatePrompt() {
        val current = _state.value
        if (!current.isMandatoryBlocking && current.phase is UpdatePhase.UpdateAvailable) {
            _state.update { it.copy(phase = UpdatePhase.Idle) }
        }
    }

    fun findAlreadyVerifiedApk(
        context: Context,
        manifest: UpdateManifest,
        installedVersionCode: Long
    ): File? {
        val candidate = verifiedApkFile(context, manifest.versionCode)
        if (!candidate.exists()) return null
        val expectedCert = resolveExpectedSigningCertSha256(context) ?: return null
        val result = UpdateSecurityVerifier.verifyDownloadedApk(
            apkFile = candidate,
            manifest = manifest,
            installedPackageName = context.packageName,
            installedVersionCode = installedVersionCode,
            expectedPinnedCertSha256 = expectedCert,
            metadataReader = metadataReaderFor(context)
        )
        return if (result is UpdateVerificationResult.Valid) {
            candidate
        } else {
            runCatching { candidate.delete() }
            null
        }
    }

    /**
     * Resets in-memory state and test overrides (used exclusively by unit/Robolectric tests).
     */
    internal fun resetForTesting(context: Context? = null) {
        activeWorkObserverJob?.cancel()
        activeWorkObserverJob = null
        activeDownloadWorkName = null
        _pendingInstallConfirmationIntent.value = null
        transport = HttpUrlConnectionUpdateTransport(userAgent = "MediaChat/${BuildConfig.VERSION_NAME} (Android)")
        installLauncher = PackageInstallerApkLauncher
        metadataReaderOverride = null
        configOverride = null
        installedVersionCodeProvider = { ctx -> readInstalledVersionCode(ctx) }
        installedVersionNameProvider = { ctx -> readInstalledVersionName(ctx) }
        isUnmeteredNetworkProvider = { ctx -> isDeviceOnUnmeteredNetwork(ctx) }
        context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.clear()?.apply()
        _state.value = UpdateUiState(
            installedVersionName = BuildConfig.VERSION_NAME,
            installedVersionCode = BuildConfig.VERSION_CODE.toLong(),
            configuredManifestUrl = BuildConfig.UPDATE_MANIFEST_URL.trim().ifBlank { OFFICIAL_VERSION_JSON_URL },
            isPinnedCertificateConfigured = UpdateManifestParser.normalizeSha256(BuildConfig.UPDATE_PINNED_CERT_SHA256) != null,
            lastCheckedMillis = 0L,
            phase = UpdatePhase.Idle
        )
    }

    private fun readInstalledVersionCode(context: Context): Long {
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            PackageInfoCompat.getLongVersionCode(info)
        }.getOrElse { BuildConfig.VERSION_CODE.toLong() }
    }

    private fun readInstalledVersionName(context: Context): String {
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            info.versionName?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME
        }.getOrElse { BuildConfig.VERSION_NAME }
    }

    private fun isDeviceOnUnmeteredNetwork(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        val hasWifiOrEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        return hasWifiOrEth || !cm.isActiveNetworkMetered
    }
}

package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.settings.AppSettings
import com.example.settings.AppSettingsStore
import com.example.ui.theme.AppThemeAccent
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import com.example.update.AppUpdateManager
import com.example.update.UpdateManifest
import com.example.update.UpdatePhase
import com.example.update.UpdateUiState
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun SettingsAppUpdatesPage(
    selectedAccent: AppThemeAccent,
    appSettings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onFeedback: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val updateState by AppUpdateManager.state.collectAsStateWithLifecycle()
    val buildMeta = remember(context) { AppSettingsStore.getBuildMetadata(context) }

    LaunchedEffect(Unit) {
        AppUpdateManager.syncSnapshot(context)
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        scope.launch {
            AppUpdateManager.onUnknownSourcesPermissionReturned(context)
        }
    }

    val updateHistory = remember(updateState.lastCheckedMillis, updateState.phase) {
        AppSettingsStore.loadUpdateHistory(context).take(10)
    }

    val isSourceLocked = remember { AppUpdateManager.isManifestUrlBuildTimeLocked() }
    var endpointDraft by remember(updateState.configuredManifestUrl) {
        mutableStateOf(updateState.configuredManifestUrl)
    }
    var endpointError by remember { mutableStateOf<String?>(null) }

    val versionLabel = "v${updateState.installedVersionName} (Build ${updateState.installedVersionCode})"

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "header") {
            SettingsSubPageHeader(title = "App Updates", onBack = onBack)
        }

        // Hero Version + Live GitHub Releases Check, Download & Install Controls
        item(key = "updates_hero") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SystemUpdate,
                                contentDescription = "App Updates",
                                tint = selectedAccent.darkPrimary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "CURRENT VERSION",
                                style = MaterialTheme.typography.labelSmall,
                                color = selectedAccent.darkPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "MediaChat $versionLabel",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.testTag("updates_current_version_text")
                            )
                            val available = updateState.activeManifest
                            if (available != null && available.versionCode > updateState.installedVersionCode) {
                                Text(
                                    text = "Available: v${available.versionName} (Build ${available.versionCode})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color(0xFF4ADE80),
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.testTag("updates_available_version_text")
                                )
                            }
                        }
                    }

                    UpdatePhaseStatusBanner(
                        updateState = updateState,
                        accentColor = selectedAccent.darkPrimary
                    )

                    UpdatePhaseActionControls(
                        updateState = updateState,
                        accentColor = selectedAccent.darkPrimary,
                        onAccentColor = selectedAccent.darkOnPrimary,
                        onCheckUpdates = {
                            scope.launch {
                                val res = AppUpdateManager.checkForUpdates(context, isManual = true)
                                when (res) {
                                    is com.example.update.UpdateCheckResult.UpToDate ->
                                        onFeedback("MediaChat is up to date")
                                    is com.example.update.UpdateCheckResult.OptionalUpdateAvailable ->
                                        onFeedback("Update v${res.manifest.versionName} available")
                                    is com.example.update.UpdateCheckResult.MandatoryUpdateRequired ->
                                        onFeedback("Required update v${res.manifest.versionName} available")
                                    is com.example.update.UpdateCheckResult.RateLimited ->
                                        onFeedback(res.message)
                                    is com.example.update.UpdateCheckResult.NetworkError ->
                                        onFeedback(res.message)
                                    is com.example.update.UpdateCheckResult.InvalidManifest ->
                                        onFeedback(res.reason)
                                    is com.example.update.UpdateCheckResult.NotConfigured ->
                                        onFeedback("Configure a GitHub Releases endpoint below")
                                }
                            }
                        },
                        onStartDownload = { manifest, isMandatory, overrideWifi ->
                            AppUpdateManager.startDownload(
                                context = context,
                                manifest = manifest,
                                isMandatory = isMandatory,
                                overrideWifiOnly = overrideWifi
                            )
                        },
                        onCancelDownload = {
                            AppUpdateManager.cancelDownload(context)
                            onFeedback("Update download cancelled")
                        },
                        onRetryDownload = { overrideWifi ->
                            AppUpdateManager.retryDownload(context, overrideWifiOnly = overrideWifi)
                        },
                        onInstallApk = { manifest, isMandatory, apkPath ->
                            scope.launch {
                                AppLockGuard.beginExternalFlow()
                                AppUpdateManager.installVerifiedUpdate(
                                    context = context,
                                    manifest = manifest,
                                    isMandatory = isMandatory,
                                    verifiedApkPath = apkPath
                                )
                            }
                        },
                        onRequestInstallPermission = {
                            AppLockGuard.beginExternalFlow()
                            val permIntent = AppUpdateManager.installLauncher
                                .createUnknownSourcesSettingsIntent(context)
                            runCatching { unknownSourcesLauncher.launch(permIntent) }
                                .onFailure { onFeedback("Open system Settings to allow app installs") }
                        }
                    )
                }
            }
        }

        // Release Notes Card when an update is available
        val activeManifest = updateState.activeManifest
        if (activeManifest != null && activeManifest.releaseNotes.isNotBlank()) {
            item(key = "release_notes_card") {
                SettingsSectionCard(
                    title = "What's New in v${activeManifest.versionName}",
                    subtitle = if (updateState.isMandatoryBlocking) {
                        "Mandatory update • Build ${activeManifest.versionCode}"
                    } else {
                        "Optional update • Build ${activeManifest.versionCode}"
                    }
                ) {
                    Text(
                        text = activeManifest.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Release Source Configuration (GitHub Releases HTTPS Endpoint)
        item(key = "release_source_config") {
            SettingsSectionCard(
                title = "GitHub Releases Source",
                subtitle = if (isSourceLocked) {
                    "Configured at build time over HTTPS"
                } else {
                    "Public GitHub repository (owner/repo) or HTTPS manifest URL"
                }
            ) {
                if (isSourceLocked) {
                    BuildInfoRow("Endpoint", updateState.configuredManifestUrl)
                } else {
                    OutlinedTextField(
                        value = endpointDraft,
                        onValueChange = {
                            endpointDraft = it
                            endpointError = null
                        },
                        label = { Text("GitHub owner/repo or HTTPS manifest URL") },
                        placeholder = { Text("owner/mediachat or https://…/update-manifest.json") },
                        singleLine = true,
                        isError = endpointError != null,
                        supportingText = endpointError?.let { err -> { Text(err) } },
                        leadingIcon = {
                            Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("updates_manifest_url_input")
                    )
                    FilledTonalButton(
                        onClick = {
                            AppUpdateManager.saveCustomManifestUrl(context, endpointDraft)
                                .onSuccess { saved ->
                                    endpointDraft = saved
                                    endpointError = null
                                    onFeedback(
                                        if (saved.isBlank()) "Release source cleared"
                                        else "Release source saved"
                                    )
                                }
                                .onFailure { err ->
                                    endpointError = err.message ?: "Invalid HTTPS endpoint"
                                }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("updates_save_source_button")
                    ) {
                        Text("Save Release Source", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Automatic Updates & Wi-Fi-Only Downloads
        item(key = "update_preferences") {
            SettingsSectionCard(
                title = "Update Preferences",
                subtitle = "Configure how MediaChat checks and downloads signed releases"
            ) {
                SettingsToggleItem(
                    icon = Icons.Filled.SystemUpdate,
                    title = "Automatic Updates",
                    subtitle = "Automatically check GitHub Releases on launch and in the background",
                    checked = appSettings.autoUpdateChecksEnabled,
                    testTag = "updates_auto_switch",
                    onCheckedChange = { enabled ->
                        onUpdateSettings { s -> s.copy(autoUpdateChecksEnabled = enabled) }
                        AppUpdateManager.schedulePeriodicAutoUpdateCheck(
                            context = context,
                            enabled = enabled,
                            wifiOnly = appSettings.wifiOnlyUpdatesEnabled
                        )
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsToggleItem(
                    icon = Icons.Filled.Wifi,
                    title = "Wi-Fi-Only Downloads",
                    subtitle = "Defer background APK downloads until connected to Wi-Fi",
                    checked = appSettings.wifiOnlyUpdatesEnabled,
                    testTag = "updates_wifi_only_switch",
                    onCheckedChange = { wifiOnly ->
                        onUpdateSettings { s -> s.copy(wifiOnlyUpdatesEnabled = wifiOnly) }
                        AppUpdateManager.schedulePeriodicAutoUpdateCheck(
                            context = context,
                            enabled = appSettings.autoUpdateChecksEnabled,
                            wifiOnly = wifiOnly
                        )
                    }
                )
            }
        }

        // Build Information & Certificate Verification Status
        item(key = "build_and_verification") {
            SettingsSectionCard(
                title = "Build & Verification",
                subtitle = "Installed version details and release integrity checks"
            ) {
                BuildInfoRow("Version", updateState.installedVersionName)
                BuildInfoRow("Build Number", "${updateState.installedVersionCode}")
                BuildInfoRow("First Installed", formatSettingsTimestamp(buildMeta.firstInstallMillis))
                BuildInfoRow("Last Updated", formatSettingsTimestamp(buildMeta.lastUpdateMillis))

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.VerifiedUser,
                        contentDescription = null,
                        tint = if (updateState.isPinnedCertificateConfigured) {
                            Color(0xFF16A34A)
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (updateState.isPinnedCertificateConfigured) {
                            "SHA-256 & Signing Certificate Pinning Active"
                        } else {
                            "Signed Build Active (Pin Required for Release Updates)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Update History — Preserved & capped to 10 entries
        item(key = "update_history") {
            SettingsSectionCard(
                title = "Update History",
                subtitle = "Last 10 updates and release checks"
            ) {
                updateHistory.forEachIndexed { idx, entry ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.version,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = formatSettingsTimestamp(entry.timestampMillis),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = entry.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdatePhaseStatusBanner(
    updateState: UpdateUiState,
    accentColor: Color
) {
    val phase = updateState.phase
    val (icon, iconTint, headline, detail) = when (phase) {
        is UpdatePhase.Idle -> StatusQuad(
            icon = Icons.Filled.CheckCircle,
            tint = Color(0xFF4ADE80),
            title = "Ready to check GitHub Releases",
            detail = "Last checked: ${formatSettingsTimestamp(updateState.lastCheckedMillis)}"
        )

        is UpdatePhase.Checking -> StatusQuad(
            icon = Icons.Filled.Refresh,
            tint = accentColor,
            title = "Checking GitHub Releases…",
            detail = "Fetching and validating latest signed release manifest"
        )

        is UpdatePhase.UpToDate -> StatusQuad(
            icon = Icons.Filled.CheckCircle,
            tint = Color(0xFF4ADE80),
            title = "Your app is up to date",
            detail = "Last checked: ${formatSettingsTimestamp(phase.checkedAtMillis)}"
        )

        is UpdatePhase.UpdateAvailable -> StatusQuad(
            icon = if (phase.isMandatory) Icons.Filled.Warning else Icons.Filled.CloudDownload,
            tint = if (phase.isMandatory) Color(0xFFFBBF24) else accentColor,
            title = if (phase.isMandatory) {
                "Mandatory Update v${phase.manifest.versionName}"
            } else {
                "Update Available: v${phase.manifest.versionName}"
            },
            detail = phase.mandatoryReason ?: buildSizeLabel(phase.manifest)
        )

        is UpdatePhase.WaitingForWifi -> StatusQuad(
            icon = Icons.Filled.Wifi,
            tint = Color(0xFFFBBF24),
            title = "Waiting for Wi-Fi…",
            detail = "Queued v${phase.manifest.versionName}. Will download automatically on Wi-Fi."
        )

        is UpdatePhase.Downloading -> StatusQuad(
            icon = Icons.Filled.CloudDownload,
            tint = accentColor,
            title = if (phase.isResuming) {
                "Resuming v${phase.manifest.versionName} (${phase.progressPercent}%)"
            } else {
                "Downloading v${phase.manifest.versionName} (${phase.progressPercent}%)"
            },
            detail = if (phase.totalBytes > 0L) {
                "${formatUpdateBytes(phase.bytesDownloaded)} / ${formatUpdateBytes(phase.totalBytes)}"
            } else {
                "${formatUpdateBytes(phase.bytesDownloaded)} downloaded…"
            }
        )

        is UpdatePhase.Verifying -> StatusQuad(
            icon = Icons.Filled.Security,
            tint = accentColor,
            title = "Verifying APK integrity…",
            detail = "Checking SHA-256 digest and pinned release signing certificate"
        )

        is UpdatePhase.ReadyToInstall -> StatusQuad(
            icon = Icons.Filled.VerifiedUser,
            tint = Color(0xFF4ADE80),
            title = "v${phase.manifest.versionName} verified & ready",
            detail = "SHA-256 checksum and signing certificate matched"
        )

        is UpdatePhase.NeedsInstallPermission -> StatusQuad(
            icon = Icons.Filled.InstallMobile,
            tint = Color(0xFFFBBF24),
            title = "Install permission required",
            detail = "Allow MediaChat to install verified updates in Android Settings"
        )

        is UpdatePhase.Installing -> StatusQuad(
            icon = Icons.Filled.InstallMobile,
            tint = accentColor,
            title = "Launching Android installer…",
            detail = "Confirm the installation prompt shown by Android"
        )

        is UpdatePhase.Installed -> StatusQuad(
            icon = Icons.Filled.CheckCircle,
            tint = Color(0xFF4ADE80),
            title = "Update v${phase.versionName} installed",
            detail = "All user data, chats, vault, and settings preserved"
        )

        is UpdatePhase.InstallCancelled -> StatusQuad(
            icon = Icons.Filled.Cancel,
            tint = Color(0xFFFBBF24),
            title = "Installation cancelled",
            detail = "Verified v${phase.manifest.versionName} APK is still ready to install"
        )

        is UpdatePhase.Error -> StatusQuad(
            icon = if (phase.isSecurityRejection) Icons.Filled.GppBad else Icons.Filled.ErrorOutline,
            tint = Color(0xFFFCA5A5),
            title = if (phase.isSecurityRejection) {
                "Security Verification Failed"
            } else if (phase.isRateLimited) {
                "GitHub Rate Limit Reached"
            } else {
                "Update Check / Download Error"
            },
            detail = phase.message
        )
    }

    Surface(
        color = Color.White.copy(alpha = 0.10f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("updates_status_banner")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFCBD5E1)
                    )
                }
            }

            when (phase) {
                is UpdatePhase.Downloading -> {
                    if (phase.totalBytes > 0L) {
                        LinearProgressIndicator(
                            progress = { (phase.progressPercent / 100f).coerceIn(0f, 1f) },
                            color = accentColor,
                            trackColor = Color.White.copy(alpha = 0.2f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .testTag("updates_download_progress")
                        )
                    } else {
                        LinearProgressIndicator(
                            color = accentColor,
                            trackColor = Color.White.copy(alpha = 0.2f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .testTag("updates_download_progress")
                        )
                    }
                }

                is UpdatePhase.Verifying, is UpdatePhase.Installing -> {
                    LinearProgressIndicator(
                        color = accentColor,
                        trackColor = Color.White.copy(alpha = 0.2f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                }

                else -> Unit
            }
        }
    }
}

@Composable
private fun UpdatePhaseActionControls(
    updateState: UpdateUiState,
    accentColor: Color,
    onAccentColor: Color,
    onCheckUpdates: () -> Unit,
    onStartDownload: (UpdateManifest, Boolean, Boolean) -> Unit,
    onCancelDownload: () -> Unit,
    onRetryDownload: (Boolean) -> Unit,
    onInstallApk: (UpdateManifest, Boolean, String) -> Unit,
    onRequestInstallPermission: () -> Unit
) {
    when (val phase = updateState.phase) {
        is UpdatePhase.Idle, is UpdatePhase.UpToDate, is UpdatePhase.Installed -> {
            Button(
                onClick = onCheckUpdates,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("check_updates_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Check for Updates", fontWeight = FontWeight.SemiBold)
            }
        }

        is UpdatePhase.Checking -> {
            Button(
                onClick = {},
                enabled = false,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("check_updates_button")
            ) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Checking…")
            }
        }

        is UpdatePhase.UpdateAvailable -> {
            Button(
                onClick = { onStartDownload(phase.manifest, phase.isMandatory, false) },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("download_update_button")
            ) {
                Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Download v${phase.manifest.versionName}", fontWeight = FontWeight.SemiBold)
            }
        }

        is UpdatePhase.WaitingForWifi -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onCancelDownload,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("cancel_download_button")
                ) { Text("Cancel") }
                Button(
                    onClick = { onStartDownload(phase.manifest, phase.isMandatory, true) },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .testTag("download_mobile_override_button")
                ) {
                    Text(
                        text = "Download Now",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        is UpdatePhase.Downloading -> {
            OutlinedButton(
                onClick = onCancelDownload,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("cancel_download_button")
            ) {
                Icon(Icons.Filled.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Cancel Download")
            }
        }

        is UpdatePhase.Verifying, is UpdatePhase.Installing -> {
            Button(
                onClick = {},
                enabled = false,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (phase is UpdatePhase.Verifying) "Verifying…" else "Installing…")
            }
        }

        is UpdatePhase.ReadyToInstall -> {
            Button(
                onClick = { onInstallApk(phase.manifest, phase.isMandatory, phase.verifiedApkPath) },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF16A34A),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("install_update_button")
            ) {
                Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Install v${phase.manifest.versionName}", fontWeight = FontWeight.SemiBold)
            }
        }

        is UpdatePhase.InstallCancelled -> {
            Button(
                onClick = { onInstallApk(phase.manifest, phase.isMandatory, phase.verifiedApkPath) },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("install_update_button")
            ) {
                Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Retry Install v${phase.manifest.versionName}", fontWeight = FontWeight.SemiBold)
            }
        }

        is UpdatePhase.NeedsInstallPermission -> {
            Button(
                onClick = onRequestInstallPermission,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF59E0B),
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("grant_install_permission_button")
            ) {
                Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Allow App Installs in Settings", fontWeight = FontWeight.SemiBold)
            }
        }

        is UpdatePhase.Error -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (phase.manifest != null && phase.canRetry) {
                    Button(
                        onClick = { onRetryDownload(false) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("retry_download_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Button(
                        onClick = onCheckUpdates,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("check_updates_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Check Again", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * Non-dismissible full-emphasis modal shown automatically whenever a mandatory release
 * or minimumSupportedVersion requirement is detected.
 */
@Composable
fun MandatoryUpdateDialog(
    updateState: UpdateUiState,
    selectedAccent: AppThemeAccent
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manifest = updateState.activeManifest ?: return

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        scope.launch {
            AppUpdateManager.onUnknownSourcesPermissionReturned(context)
        }
    }

    Dialog(
        onDismissRequest = { /* Mandatory update cannot be dismissed */ },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
            shadowElevation = 14.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 440.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
                .testTag("mandatory_update_dialog")
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFBBF24).copy(alpha = 0.20f))
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SystemUpdate,
                            contentDescription = "Mandatory Update Required",
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Update Required",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "v${updateState.installedVersionName} (Build ${updateState.installedVersionCode}) → v${manifest.versionName} (Build ${manifest.versionCode})",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                }

                UpdatePhaseStatusBanner(
                    updateState = updateState,
                    accentColor = selectedAccent.darkPrimary
                )

                if (manifest.releaseNotes.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White.copy(alpha = 0.06f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = manifest.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.86f),
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                UpdatePhaseActionControls(
                    updateState = updateState,
                    accentColor = selectedAccent.darkPrimary,
                    onAccentColor = selectedAccent.darkOnPrimary,
                    onCheckUpdates = {
                        scope.launch { AppUpdateManager.checkForUpdates(context, isManual = true) }
                    },
                    onStartDownload = { m, mandatory, overrideWifi ->
                        AppUpdateManager.startDownload(context, m, mandatory, overrideWifi)
                    },
                    onCancelDownload = { AppUpdateManager.cancelDownload(context) },
                    onRetryDownload = { overrideWifi ->
                        AppUpdateManager.retryDownload(context, overrideWifiOnly = overrideWifi)
                    },
                    onInstallApk = { m, mandatory, apkPath ->
                        scope.launch {
                            AppLockGuard.beginExternalFlow()
                            AppUpdateManager.installVerifiedUpdate(context, m, mandatory, apkPath)
                        }
                    },
                    onRequestInstallPermission = {
                        AppLockGuard.beginExternalFlow()
                        val permIntent = AppUpdateManager.installLauncher
                            .createUnknownSourcesSettingsIntent(context)
                        runCatching { unknownSourcesLauncher.launch(permIntent) }
                    }
                )
            }
        }
    }
}

private data class StatusQuad(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val tint: Color,
    val title: String,
    val detail: String
)

private fun buildSizeLabel(manifest: UpdateManifest): String {
    return if (manifest.fileSizeBytes > 0L) {
        "Signed APK • ${formatUpdateBytes(manifest.fileSizeBytes)}"
    } else {
        "Signed GitHub Releases APK"
    }
}

private fun formatUpdateBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        val kb = (bytes / 1024.0).coerceAtLeast(0.0)
        String.format(Locale.US, "%.0f KB", kb)
    }
}

@Composable
private fun BuildInfoRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 220.dp)
        )
    }
}

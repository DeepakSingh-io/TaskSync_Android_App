package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.friends.BlockedUserRecord
import com.example.friends.CallSession
import com.example.friends.CallVideoResolution
import com.example.friends.CommunicationPreferences
import com.example.friends.FriendRecord
import com.example.friends.UserPresence
import com.example.notifications.NotificationSettingsStore
import com.example.settings.AppSettings
import com.example.ui.theme.AppThemeAccent
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep

private enum class SettingsSubPage {
    MENU,
    ACCOUNT_PROFILE,
    CALLS,
    BLOCKED_USERS,
    NOTIFICATIONS,
    APPEARANCE,
    ACCESSIBILITY,
    DATA_NETWORKS,
    PRIVACY_SECURITY,
    PRIVACY_POLICY,
    APP_UPDATES
}

/**
 * Structured Settings Hub:
 * - Modern Account & Profile Hero Card
 * - Calls, Notifications, Appearance, Accessibility, Data & Networks
 * - Privacy & Security (includes Private Vault + all Vault settings)
 * - App Updates
 */
@Composable
fun ProfileScreen(
    currentUserId: String,
    userDisplayName: String?,
    mailAccountName: String?,
    userEmail: String?,
    uniqueHandle: String?,
    chatPublicKeyB64: String?,
    avatarBase64: String?,
    isLoadingHandle: Boolean,
    isUpdatingAvatar: Boolean,
    showOnlineStatus: Boolean,
    selectedThemeMode: AppThemeMode,
    selectedAccent: AppThemeAccent,
    appSettings: AppSettings,
    callVideoResolution: CallVideoResolution,
    communicationPreferences: CommunicationPreferences,
    calls: List<CallSession>,
    friends: List<FriendRecord>,
    presences: Map<String, UserPresence>,
    vaultState: VaultUiState,
    blockedUsers: List<BlockedUserRecord>,
    onUpdateAppSettings: ((AppSettings) -> AppSettings) -> Unit,
    onUpdateDisplayName: (String) -> Unit,
    onUpdateAvatar: (Uri?) -> Unit,
    onToggleShowOnlineStatus: (Boolean) -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectThemeAccent: (AppThemeAccent) -> Unit,
    onSelectCallVideoResolution: (CallVideoResolution) -> Unit,
    onUpdateCommunicationPreferences: (CommunicationPreferences) -> Unit,
    onUnblockUser: (BlockedUserRecord) -> Unit,
    onOpenStorageTab: () -> Unit,
    onLockVaultNow: () -> Unit,
    onCopySuccess: (String) -> Unit,
    onResetAllSettings: () -> Unit,
    onChangeAccount: () -> Unit,
    onScheduleDeleteAccount: () -> Unit,
    onSignOut: () -> Unit,
    onRetryLoadProfile: () -> Unit = {},
    isActivePage: Boolean = true,
    openAppUpdatesTrigger: Boolean = false,
    onConsumedOpenAppUpdates: () -> Unit = {},
    openAccountProfileTrigger: Boolean = false,
    onConsumedOpenAccountProfile: () -> Unit = {},
    onExitAccountProfileOverride: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var activeSubPage by remember { mutableStateOf(SettingsSubPage.MENU) }
    LaunchedEffect(openAppUpdatesTrigger) {
        if (openAppUpdatesTrigger) {
            activeSubPage = SettingsSubPage.APP_UPDATES
            onConsumedOpenAppUpdates()
        }
    }
    LaunchedEffect(openAccountProfileTrigger) {
        if (openAccountProfileTrigger) {
            activeSubPage = SettingsSubPage.ACCOUNT_PROFILE
            onConsumedOpenAccountProfile()
        }
    }
    var notifPrefs by remember { mutableStateOf(NotificationSettingsStore.load(context)) }
    var showAvatarOptionsDialog by remember { mutableStateOf(false) }
    var showFullscreenAvatar by remember { mutableStateOf(false) }
    var showEditNameDialog by remember { mutableStateOf(false) }
    var showLogoutConfirmDialog by remember { mutableStateOf(false) }
    var showResetAllSettingsDialog by remember { mutableStateOf(false) }
    var deleteAccountStep by remember { mutableStateOf(0) }
    var deleteEmailInput by remember { mutableStateOf("") }
    var deleteUniqueIdInput by remember { mutableStateOf("") }
    var deleteNameInput by remember { mutableStateOf("") }

    val resolvedDisplayName = userDisplayName?.takeIf { it.isNotBlank() } ?: "MediaChat User"

    val exitAccountProfile: () -> Unit = {
        activeSubPage = SettingsSubPage.MENU
        onExitAccountProfileOverride?.invoke()
    }

    BackHandler(enabled = isActivePage && activeSubPage != SettingsSubPage.MENU) {
        when (activeSubPage) {
            SettingsSubPage.ACCOUNT_PROFILE -> exitAccountProfile()
            SettingsSubPage.BLOCKED_USERS, SettingsSubPage.PRIVACY_POLICY -> {
                activeSubPage = SettingsSubPage.PRIVACY_SECURITY
            }
            else -> activeSubPage = SettingsSubPage.MENU
        }
    }

    val avatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onUpdateAvatar(uri)
        }
    }

    val openPhotoPicker: () -> Unit = {
        avatarPicker.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    val requestDeleteAccountFlow: () -> Unit = {
        deleteEmailInput = ""
        deleteUniqueIdInput = ""
        deleteNameInput = ""
        deleteAccountStep = 1
    }

    val shareUniqueId: (String) -> Unit = { handle ->
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Connect with me on MediaChat! My ID: $handle")
        }
        runCatching {
            context.startActivity(Intent.createChooser(shareIntent, "Share MediaChat ID"))
        }
    }

    val centeredMod = Modifier
        .fillMaxSize()
        .widthIn(max = 760.dp)

    Box(modifier = modifier.fillMaxSize()) {
        when (activeSubPage) {
            SettingsSubPage.MENU -> {
                SettingsMainMenu(
                    resolvedDisplayName = resolvedDisplayName,
                    uniqueHandle = uniqueHandle,
                    isLoadingHandle = isLoadingHandle,
                    avatarBase64 = avatarBase64,
                    isUpdatingAvatar = isUpdatingAvatar,
                    showOnlineStatus = showOnlineStatus,
                    selectedThemeMode = selectedThemeMode,
                    selectedAccent = selectedAccent,
                    appSettings = appSettings,
                    notifPrefsActiveCount = notifPrefs.activeCategoryCount,
                    callVideoResolution = callVideoResolution,
                    vaultState = vaultState,
                    blockedUsersCount = blockedUsers.size,
                    onViewAvatar = { showFullscreenAvatar = true },
                    onEditNameClick = { showEditNameDialog = true },
                    onOpenVaultTool = onOpenStorageTab,
                    onCopyId = { handle ->
                        clipboard.setText(AnnotatedString(handle))
                        onCopySuccess("Copied ID $handle")
                    },
                    onShareId = shareUniqueId,
                    onRetryLoadProfile = onRetryLoadProfile,
                    onSelectPage = { activeSubPage = it },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.ACCOUNT_PROFILE -> {
                SettingsAccountProfilePage(
                    resolvedDisplayName = resolvedDisplayName,
                    userEmail = userEmail,
                    uniqueHandle = uniqueHandle,
                    isLoadingHandle = isLoadingHandle,
                    avatarBase64 = avatarBase64,
                    isUpdatingAvatar = isUpdatingAvatar,
                    selectedAccent = selectedAccent,
                    onBack = exitAccountProfile,
                    onViewAvatar = { showFullscreenAvatar = true },
                    onEditNameClick = { showEditNameDialog = true },
                    onCopyId = { handle ->
                        clipboard.setText(AnnotatedString(handle))
                        onCopySuccess("Copied ID $handle")
                    },
                    onShareId = shareUniqueId,
                    onRetryLoadProfile = onRetryLoadProfile,
                    onChangeAccount = onChangeAccount,
                    onRequestDeleteAccount = requestDeleteAccountFlow,
                    onRequestLogout = { showLogoutConfirmDialog = true },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.CALLS -> {
                SettingsCallsPage(
                    communicationPreferences = communicationPreferences,
                    incomingCallAlertsEnabled = notifPrefs.incomingCallAlerts && communicationPreferences.allowIncomingCalls,
                    onUpdateCommunicationPreferences = onUpdateCommunicationPreferences,
                    onToggleIncomingCallAlerts = { enabled ->
                        val updatedNotif = notifPrefs.copy(incomingCallAlerts = enabled)
                        notifPrefs = updatedNotif
                        NotificationSettingsStore.save(context, updatedNotif)
                        if (communicationPreferences.allowIncomingCalls != enabled) {
                            onUpdateCommunicationPreferences(
                                communicationPreferences.copy(allowIncomingCalls = enabled)
                            )
                        }
                    },
                    onFeedback = onCopySuccess,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.BLOCKED_USERS -> {
                SettingsBlockedUsersSubPage(
                    blockedUsers = blockedUsers,
                    onUnblockUser = onUnblockUser,
                    onBack = { activeSubPage = SettingsSubPage.PRIVACY_SECURITY },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.NOTIFICATIONS -> {
                SettingsNotificationsCategoryPage(
                    preferences = notifPrefs.copy(
                        incomingCallAlerts = notifPrefs.incomingCallAlerts && communicationPreferences.allowIncomingCalls
                    ),
                    onPreferencesChange = { updated ->
                        notifPrefs = updated
                        NotificationSettingsStore.save(context, updated)
                        if (communicationPreferences.allowIncomingCalls != updated.incomingCallAlerts) {
                            onUpdateCommunicationPreferences(
                                communicationPreferences.copy(allowIncomingCalls = updated.incomingCallAlerts)
                            )
                        }
                    },
                    onFeedback = onCopySuccess,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.APPEARANCE -> {
                SettingsAppearancePage(
                    selectedThemeMode = selectedThemeMode,
                    selectedAccent = selectedAccent,
                    appSettings = appSettings,
                    onSelectThemeMode = onSelectThemeMode,
                    onSelectThemeAccent = onSelectThemeAccent,
                    onUpdateSettings = onUpdateAppSettings,
                    onFeedback = onCopySuccess,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.ACCESSIBILITY -> {
                SettingsAccessibilityPage(
                    appSettings = appSettings,
                    onUpdateSettings = onUpdateAppSettings,
                    onRequestResetAllSettings = { showResetAllSettingsDialog = true },
                    onFeedback = onCopySuccess,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.DATA_NETWORKS -> {
                SettingsDataNetworksPage(
                    appSettings = appSettings,
                    callVideoResolution = callVideoResolution,
                    onUpdateSettings = onUpdateAppSettings,
                    onSelectCallVideoResolution = onSelectCallVideoResolution,
                    onFeedback = onCopySuccess,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.PRIVACY_SECURITY -> {
                SettingsPrivacySecurityPage(
                    chatPublicKeyB64 = chatPublicKeyB64,
                    showOnlineStatus = showOnlineStatus,
                    blockedUsersCount = blockedUsers.size,
                    appSettings = appSettings,
                    vaultState = vaultState,
                    onToggleShowOnlineStatus = onToggleShowOnlineStatus,
                    onOpenPrivateVault = onOpenStorageTab,
                    onLockVaultNow = onLockVaultNow,
                    onOpenBlockedUsers = { activeSubPage = SettingsSubPage.BLOCKED_USERS },
                    onUpdateSettings = onUpdateAppSettings,
                    onOpenPrivacyPolicy = { activeSubPage = SettingsSubPage.PRIVACY_POLICY },
                    onFeedback = onCopySuccess,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.PRIVACY_POLICY -> {
                SettingsPrivacyPolicySubPage(
                    selectedAccent = selectedAccent,
                    onCopySuccess = onCopySuccess,
                    onBack = { activeSubPage = SettingsSubPage.PRIVACY_SECURITY },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.APP_UPDATES -> {
                SettingsAppUpdatesPage(
                    selectedAccent = selectedAccent,
                    appSettings = appSettings,
                    onUpdateSettings = onUpdateAppSettings,
                    onFeedback = onCopySuccess,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    modifier = centeredMod.align(Alignment.TopCenter)
                )
            }
        }
    }

    if (showAvatarOptionsDialog) {
        AlertDialog(
            onDismissRequest = { showAvatarOptionsDialog = false },
            title = { Text("Profile Picture") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("View your profile photo full screen, pick a new photo, or remove it.")
                    FilledTonalButton(
                        onClick = {
                            showAvatarOptionsDialog = false
                            showFullscreenAvatar = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("View Full Photo") }
                    Button(
                        onClick = {
                            showAvatarOptionsDialog = false
                            openPhotoPicker()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Choose New Photo") }
                    TextButton(
                        onClick = {
                            showAvatarOptionsDialog = false
                            onUpdateAvatar(null)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Remove Current Photo", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAvatarOptionsDialog = false }) { Text("Close") }
            }
        )
    }

    if (showFullscreenAvatar) {
        FullScreenAvatarViewerDialog(
            name = resolvedDisplayName,
            avatarBase64 = avatarBase64,
            onUpdateAvatar = openPhotoPicker,
            onRemoveAvatar = { onUpdateAvatar(null) },
            onDismiss = { showFullscreenAvatar = false }
        )
    }

    val darkCardBrush = remember {
        Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep))
    }
    val darkCardBorder = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
    val darkFieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        errorTextColor = Color.White,
        focusedContainerColor = Color.White.copy(alpha = 0.08f),
        unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
        errorContainerColor = Color(0xFFEF4444).copy(alpha = 0.10f),
        focusedBorderColor = selectedAccent.darkPrimary,
        unfocusedBorderColor = Color.White.copy(alpha = 0.24f),
        errorBorderColor = Color(0xFFFCA5A5),
        focusedLabelColor = selectedAccent.darkPrimary,
        unfocusedLabelColor = Color.White.copy(alpha = 0.68f),
        errorLabelColor = Color(0xFFFCA5A5),
        cursorColor = selectedAccent.darkPrimary,
        focusedSupportingTextColor = Color.White.copy(alpha = 0.72f),
        unfocusedSupportingTextColor = Color.White.copy(alpha = 0.65f),
        errorSupportingTextColor = Color(0xFFFCA5A5)
    )

    if (showEditNameDialog) {
        var nameDraft by remember(resolvedDisplayName) { mutableStateOf(resolvedDisplayName) }
        Dialog(
            onDismissRequest = { showEditNameDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                border = darkCardBorder,
                shadowElevation = 10.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(darkCardBrush)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(selectedAccent.darkPrimary.copy(alpha = 0.18f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = null,
                                tint = selectedAccent.darkPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = "Edit Profile Name",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { if (it.length <= 60) nameDraft = it },
                        label = { Text("Display Name") },
                        supportingText = { Text("Your chats will automatically see this updated name.") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = darkFieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_name_input")
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { showEditNameDialog = false },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) { Text("Cancel") }
                        Button(
                            onClick = {
                                val cleaned = nameDraft.trim()
                                if (cleaned.isNotEmpty()) {
                                    onUpdateDisplayName(cleaned)
                                    showEditNameDialog = false
                                }
                            },
                            enabled = nameDraft.trim().isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = selectedAccent.darkPrimary,
                                contentColor = selectedAccent.darkOnPrimary,
                                disabledContainerColor = Color.White.copy(alpha = 0.12f),
                                disabledContentColor = Color.White.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("profile_name_save_button")
                        ) { Text("Save", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }

    if (deleteAccountStep == 1) {
        val expectedEmail = userEmail?.trim().orEmpty()
        val expectedId = uniqueHandle?.trim().orEmpty()
        val expectedMailName = mailAccountName?.trim().orEmpty()
        val expectedProfileName = resolvedDisplayName.trim()

        val emailMatches = if (expectedEmail.isNotBlank()) {
            deleteEmailInput.trim().equals(expectedEmail, ignoreCase = true)
        } else {
            deleteEmailInput.trim().contains("@")
        }
        val idMatches = if (expectedId.isNotBlank()) {
            deleteUniqueIdInput.trim().equals(expectedId, ignoreCase = true)
        } else {
            deleteUniqueIdInput.trim().isNotEmpty()
        }
        val nameMatches = when {
            expectedMailName.isNotBlank() ->
                deleteNameInput.trim().equals(expectedMailName, ignoreCase = true) ||
                    deleteNameInput.trim().equals(expectedProfileName, ignoreCase = true)
            expectedProfileName.isNotBlank() ->
                deleteNameInput.trim().equals(expectedProfileName, ignoreCase = true)
            else -> deleteNameInput.trim().isNotEmpty()
        }

        val showEmailError = deleteEmailInput.isNotBlank() && !emailMatches
        val showIdError = deleteUniqueIdInput.isNotBlank() && !idMatches
        val showNameError = deleteNameInput.isNotBlank() && !nameMatches
        val allVerified = emailMatches && idMatches && nameMatches

        val dismissDeleteFlow: () -> Unit = {
            deleteAccountStep = 0
            deleteEmailInput = ""
            deleteUniqueIdInput = ""
            deleteNameInput = ""
        }

        Dialog(
            onDismissRequest = dismissDeleteFlow,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                border = darkCardBorder,
                shadowElevation = 12.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 440.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(darkCardBrush)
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
                                .background(Color(0xFFEF4444).copy(alpha = 0.20f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteForever,
                                contentDescription = null,
                                tint = Color(0xFFFCA5A5),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Verify Your Account",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "Confirm your details below to delete your ID",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.72f)
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White.copy(alpha = 0.05f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            OutlinedTextField(
                                value = deleteEmailInput,
                                onValueChange = { deleteEmailInput = it },
                                label = { Text("Email ID") },
                                singleLine = true,
                                isError = showEmailError,
                                supportingText = if (showEmailError) {
                                    { Text("Email ID does not match your account.") }
                                } else null,
                                shape = RoundedCornerShape(14.dp),
                                colors = darkFieldColors,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("delete_account_email_input")
                            )
                            OutlinedTextField(
                                value = deleteUniqueIdInput,
                                onValueChange = { deleteUniqueIdInput = it },
                                label = { Text("Unique ID") },
                                singleLine = true,
                                isError = showIdError,
                                supportingText = if (showIdError) {
                                    { Text("Unique ID does not match your profile ID.") }
                                } else null,
                                shape = RoundedCornerShape(14.dp),
                                colors = darkFieldColors,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("delete_account_unique_id_input")
                            )
                            OutlinedTextField(
                                value = deleteNameInput,
                                onValueChange = { deleteNameInput = it },
                                label = { Text("Account Name") },
                                singleLine = true,
                                isError = showNameError,
                                supportingText = if (showNameError) {
                                    { Text("Name does not match your mail account name.") }
                                } else null,
                                shape = RoundedCornerShape(14.dp),
                                colors = darkFieldColors,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("delete_account_name_input")
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = dismissDeleteFlow,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) { Text("Cancel") }
                        Button(
                            onClick = { deleteAccountStep = 2 },
                            enabled = allVerified,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFEF4444),
                                contentColor = Color.White,
                                disabledContainerColor = Color(0xFFEF4444).copy(alpha = 0.26f),
                                disabledContentColor = Color.White.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("delete_account_email_continue_button")
                        ) { Text("Continue", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }

    if (deleteAccountStep == 2) {
        val dismissDeleteFlow: () -> Unit = {
            deleteAccountStep = 0
            deleteEmailInput = ""
            deleteUniqueIdInput = ""
            deleteNameInput = ""
        }
        Dialog(
            onDismissRequest = dismissDeleteFlow,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                border = darkCardBorder,
                shadowElevation = 12.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(darkCardBrush)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(20.dp)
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
                                .background(Color(0xFFEF4444).copy(alpha = 0.20f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteForever,
                                contentDescription = null,
                                tint = Color(0xFFFCA5A5),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Text(
                            text = "Are you sure?",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFEF4444).copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Color(0xFFFCA5A5).copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Are you sure you want to delete your account?\n\n" +
                                "You will be signed out immediately. Sign in within 7 days to cancel deletion.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.90f),
                            modifier = Modifier.padding(14.dp)
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = dismissDeleteFlow,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) { Text("Cancel") }
                        Button(
                            onClick = {
                                dismissDeleteFlow()
                                onScheduleDeleteAccount()
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFEF4444),
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1.25f)
                                .height(48.dp)
                                .testTag("confirm_delete_account_button")
                        ) { Text("Delete Account", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }

    if (showLogoutConfirmDialog) {
        Dialog(
            onDismissRequest = { showLogoutConfirmDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                border = darkCardBorder,
                shadowElevation = 12.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(darkCardBrush)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(20.dp)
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
                                .background(Color(0xFFFBBF24).copy(alpha = 0.18f))
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Logout,
                                contentDescription = null,
                                tint = Color(0xFFFBBF24),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Text(
                            text = "Log Out of MediaChat?",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White.copy(alpha = 0.06f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Are you sure you want to log out? Your Encrypted Vault remains safely stored locally on your device, while your account, contacts, chats, calls, and privacy settings stay synced on the server.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.84f),
                            modifier = Modifier.padding(14.dp)
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { showLogoutConfirmDialog = false },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) { Text("Cancel") }
                        Button(
                            onClick = {
                                showLogoutConfirmDialog = false
                                onSignOut()
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFEF4444),
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("confirm_logout_button")
                        ) { Text("Log Out", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }

    if (showResetAllSettingsDialog) {
        Dialog(
            onDismissRequest = { showResetAllSettingsDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                border = darkCardBorder,
                shadowElevation = 12.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(darkCardBrush)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(20.dp)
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
                                .background(Color(0xFFEF4444).copy(alpha = 0.20f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.RestartAlt,
                                contentDescription = null,
                                tint = Color(0xFFFCA5A5),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Text(
                            text = "Reset All Settings?",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    Text(
                        text = "This resets Theme, Accent Color, Chat Appearance, Accessibility, Notifications, Call preferences, and Data & Network settings back to defaults.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.82f)
                    )

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = selectedAccent.darkPrimary.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, selectedAccent.darkPrimary.copy(alpha = 0.30f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Your Google Account, Chats, and Encrypted Vault files will NOT be deleted.",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { showResetAllSettingsDialog = false },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) { Text("Cancel") }
                        Button(
                            onClick = {
                                showResetAllSettingsDialog = false
                                notifPrefs = NotificationSettingsStore.load(context)
                                onResetAllSettings()
                                notifPrefs = NotificationSettingsStore.load(context)
                                onCopySuccess("All settings reset to defaults")
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFEF4444),
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1.15f)
                                .height(48.dp)
                                .testTag("confirm_reset_all_settings_button")
                        ) { Text("Reset Settings", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsMainMenu(
    resolvedDisplayName: String,
    uniqueHandle: String?,
    isLoadingHandle: Boolean,
    avatarBase64: String?,
    isUpdatingAvatar: Boolean,
    showOnlineStatus: Boolean,
    selectedThemeMode: AppThemeMode,
    selectedAccent: AppThemeAccent,
    appSettings: AppSettings,
    notifPrefsActiveCount: Int,
    callVideoResolution: CallVideoResolution,
    vaultState: VaultUiState,
    blockedUsersCount: Int,
    onViewAvatar: () -> Unit,
    onEditNameClick: () -> Unit,
    onOpenVaultTool: () -> Unit,
    onCopyId: (String) -> Unit,
    onShareId: (String) -> Unit,
    onRetryLoadProfile: () -> Unit = {},
    onSelectPage: (SettingsSubPage) -> Unit,
    modifier: Modifier = Modifier
) {
    val topCategories = listOf(
        SettingsCategoryTile(
            page = SettingsSubPage.CALLS,
            icon = Icons.Filled.Call,
            title = "Calls",
            testTag = "settings_cat_calls"
        ),
        SettingsCategoryTile(
            page = SettingsSubPage.NOTIFICATIONS,
            icon = Icons.Filled.Notifications,
            title = "Notifications",
            testTag = "settings_cat_notifications"
        ),
        SettingsCategoryTile(
            page = SettingsSubPage.APPEARANCE,
            icon = Icons.Filled.Palette,
            title = "Appearance",
            testTag = "settings_cat_appearance"
        ),
        SettingsCategoryTile(
            page = SettingsSubPage.ACCESSIBILITY,
            icon = Icons.Filled.AccessibilityNew,
            title = "Accessibility",
            testTag = "settings_cat_accessibility"
        ),
        SettingsCategoryTile(
            page = SettingsSubPage.DATA_NETWORKS,
            icon = Icons.Filled.DataUsage,
            title = "Data & Networks",
            testTag = "settings_cat_data"
        )
    )

    val bottomCategories = listOf(
        SettingsCategoryTile(
            page = SettingsSubPage.PRIVACY_SECURITY,
            icon = Icons.Filled.Security,
            title = "Privacy & Security",
            testTag = "settings_cat_privacy"
        ),
        SettingsCategoryTile(
            page = SettingsSubPage.APP_UPDATES,
            icon = Icons.Filled.SystemUpdate,
            title = "App Updates",
            testTag = "settings_cat_updates"
        )
    )

    LazyColumn(
        contentPadding = PaddingValues(vertical = 14.dp),
        modifier = modifier
    ) {
        item(key = "settings_header") {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            )
        }

        // Upgraded Modern Account & Profile Hero Card
        item(key = "settings_account_profile_hero_card") {
            val primaryColor = MaterialTheme.colorScheme.primary
            val primaryContainer = MaterialTheme.colorScheme.primaryContainer
            val surfaceHigh = MaterialTheme.colorScheme.surfaceContainerHigh
            Surface(
                onClick = { onSelectPage(SettingsSubPage.ACCOUNT_PROFILE) },
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.22f)),
                tonalElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                primaryContainer.copy(alpha = 0.56f),
                                surfaceHigh
                            )
                        )
                    )
                    .testTag("settings_cat_account")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp)
                ) {
                    Box(modifier = Modifier.size(64.dp)) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .border(2.dp, primaryColor.copy(alpha = 0.65f), CircleShape)
                                .padding(3.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !isUpdatingAvatar, onClick = onViewAvatar)
                        ) {
                            UserAvatar(
                                name = resolvedDisplayName,
                                avatarBase64 = avatarBase64,
                                size = 58.dp
                            )
                            if (isUpdatingAvatar) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.45f))
                                ) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        if (showOnlineStatus) {
                            Box(
                                modifier = Modifier
                                    .size(15.dp)
                                    .align(Alignment.BottomEnd)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(2.5.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF22C55E))
                            )
                        }
                    }

                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = resolvedDisplayName,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Account & Profile",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!uniqueHandle.isNullOrBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 2.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = primaryColor.copy(alpha = 0.12f),
                                    border = BorderStroke(0.8.dp, primaryColor.copy(alpha = 0.24f))
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier
                                            .clickable { onCopyId(uniqueHandle) }
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = uniqueHandle,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = FontFamily.Monospace,
                                                letterSpacing = 0.5.sp
                                            ),
                                            fontWeight = FontWeight.SemiBold,
                                            color = primaryColor,
                                            maxLines = 1
                                        )
                                        Icon(
                                            imageVector = Icons.Filled.ContentCopy,
                                            contentDescription = "Copy Profile ID",
                                            tint = primaryColor,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }
                        } else if (isLoadingHandle) {
                            Text(
                                text = "Loading profile ID...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Surface(
                                onClick = onRetryLoadProfile,
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .testTag("retry_profile_id_chip")
                            ) {
                                Text(
                                    text = "Tap to retry Profile ID",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(primaryColor.copy(alpha = 0.14f))
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Open Account & Profile",
                            tint = primaryColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        items(topCategories, key = { it.page.name }) { cat ->
            SettingsMenuTextRow(
                icon = cat.icon,
                title = cat.title,
                testTag = cat.testTag,
                onClick = { onSelectPage(cat.page) }
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }

        items(bottomCategories, key = { it.page.name }) { cat ->
            SettingsMenuTextRow(
                icon = cat.icon,
                title = cat.title,
                testTag = cat.testTag,
                onClick = { onSelectPage(cat.page) }
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }

        item(key = "settings_menu_spacer") {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

private data class SettingsCategoryTile(
    val page: SettingsSubPage,
    val icon: ImageVector,
    val title: String,
    val testTag: String
)

@Composable
private fun SettingsMenuTextRow(
    icon: ImageVector,
    title: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f))
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun SettingsSubPageHeader(
    title: String,
    onBack: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 6.dp, end = 20.dp, top = 8.dp, bottom = 6.dp)
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("settings_subpage_back_button")
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun WorkspaceAppIconTile(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    badgeText: String?,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .width(68.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
            .testTag(testTag)
    ) {
        Box(modifier = Modifier.size(60.dp)) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = containerColor,
                tonalElevation = 2.dp,
                border = BorderStroke(1.dp, contentColor.copy(alpha = 0.14f)),
                modifier = Modifier
                    .size(56.dp)
                    .align(Alignment.Center)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = contentColor,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            if (!badgeText.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.align(Alignment.TopEnd)
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ============================================================================
// Category 1: Account & Profile
// ============================================================================

@Composable
private fun SettingsAccountProfilePage(
    resolvedDisplayName: String,
    userEmail: String?,
    uniqueHandle: String?,
    isLoadingHandle: Boolean = false,
    avatarBase64: String?,
    isUpdatingAvatar: Boolean,
    selectedAccent: AppThemeAccent,
    onBack: () -> Unit,
    onViewAvatar: () -> Unit,
    onEditNameClick: () -> Unit,
    onCopyId: (String) -> Unit,
    onShareId: (String) -> Unit,
    onRetryLoadProfile: () -> Unit = {},
    onChangeAccount: () -> Unit,
    onRequestDeleteAccount: () -> Unit,
    onRequestLogout: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Clean modern top header matching active accent palette
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("settings_subpage_back_button")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(primaryColor.copy(alpha = 0.13f))
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = primaryColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Account & Profile",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        LazyColumn(
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Single Unified Account & Profile Card (Avatar, Name, Unique Profile ID, Linked Account, Logout, Delete Account)
            item(key = "profile_avatar_hero") {
                val innerTileColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                val innerTileBorder = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)
                )
                val innerTileShape = RoundedCornerShape(16.dp)

                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.22f)),
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    primaryContainer.copy(alpha = 0.55f),
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                )
                            )
                        )
                        .testTag("my_profile_single_container")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 24.dp)
                    ) {
                        Box(modifier = Modifier.size(120.dp)) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(120.dp)
                                    .clip(CircleShape)
                                    .border(3.dp, primaryColor.copy(alpha = 0.72f), CircleShape)
                                    .padding(4.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = !isUpdatingAvatar, onClick = onViewAvatar)
                                    .testTag("profile_avatar_picker_button")
                            ) {
                                UserAvatar(
                                    name = resolvedDisplayName,
                                    avatarBase64 = avatarBase64,
                                    size = 112.dp
                                )
                                if (isUpdatingAvatar) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.48f))
                                    ) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            strokeWidth = 2.5.dp,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }
                            }
                            Surface(
                                shape = CircleShape,
                                color = primaryColor,
                                border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.surface),
                                shadowElevation = 3.dp,
                                modifier = Modifier
                                    .size(34.dp)
                                    .align(Alignment.BottomEnd)
                                    .clickable(enabled = !isUpdatingAvatar, onClick = onViewAvatar)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.CameraAlt,
                                        contentDescription = "Update profile photo",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClick = onEditNameClick)
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .testTag("profile_edit_name_button")
                        ) {
                            Text(
                                text = resolvedDisplayName,
                                style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 0.4.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(primaryColor.copy(alpha = 0.14f))
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = "Rename display name",
                                    tint = primaryColor,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }

                        if (!uniqueHandle.isNullOrBlank()) {
                            Surface(
                                shape = innerTileShape,
                                color = innerTileColor,
                                border = innerTileBorder,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "UNIQUE PROFILE ID",
                                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = uniqueHandle,
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontFamily = FontFamily.Monospace,
                                                letterSpacing = 0.7.sp
                                            ),
                                            fontWeight = FontWeight.Bold,
                                            color = primaryColor
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Surface(
                                            onClick = { onCopyId(uniqueHandle) },
                                            shape = CircleShape,
                                            color = primaryColor.copy(alpha = 0.12f),
                                            modifier = Modifier
                                                .size(40.dp)
                                                .testTag("account_copy_id_button")
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Filled.ContentCopy,
                                                    contentDescription = "Copy Profile ID",
                                                    tint = primaryColor,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        Surface(
                                            onClick = { onShareId(uniqueHandle) },
                                            shape = CircleShape,
                                            color = primaryColor.copy(alpha = 0.12f),
                                            modifier = Modifier
                                                .size(40.dp)
                                                .testTag("account_share_id_button")
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Filled.Share,
                                                    contentDescription = "Share Profile ID",
                                                    tint = primaryColor,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Surface(
                                shape = innerTileShape,
                                color = innerTileColor,
                                border = innerTileBorder,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "UNIQUE PROFILE ID",
                                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = if (isLoadingHandle) "Generating 8-digit ID..." else "Could not load Profile ID",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (!isLoadingHandle) {
                                        TextButton(
                                            onClick = onRetryLoadProfile,
                                            modifier = Modifier.testTag("account_retry_profile_id_button")
                                        ) {
                                            Text("Retry")
                                        }
                                    }
                                }
                            }
                        }

                        // Google Account + Change Account (same surface style as Unique Profile ID)
                        Surface(
                            shape = innerTileShape,
                            color = innerTileColor,
                            border = innerTileBorder,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(primaryContainer)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Email,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Google Account",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = userEmail?.takeIf { it.isNotBlank() } ?: "Signed in with Google",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("profile_account_email")
                                    )
                                }
                                FilledTonalButton(
                                    onClick = onChangeAccount,
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .height(40.dp)
                                        .testTag("settings_change_mail_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SwitchAccount,
                                        contentDescription = "Change Google Account",
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Change",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        // Logout (same surface style as Unique Profile ID)
                        Surface(
                            shape = innerTileShape,
                            color = innerTileColor,
                            border = innerTileBorder,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                                SettingsNavRow(
                                    icon = Icons.AutoMirrored.Filled.Logout,
                                    title = "Logout",
                                    subtitle = userEmail?.takeIf { it.isNotBlank() } ?: "Sign out of MediaChat on this device",
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    testTag = "profile_sign_out_button",
                                    onClick = onRequestLogout
                                )
                            }
                        }

                        // Delete Account (same surface style as Unique Profile ID)
                        Surface(
                            shape = innerTileShape,
                            color = innerTileColor,
                            border = innerTileBorder,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                                SettingsNavRow(
                                    icon = Icons.Filled.DeleteForever,
                                    title = "Delete Account",
                                    subtitle = "Sign in within 7 days to cancel",
                                    tint = MaterialTheme.colorScheme.error,
                                    testTag = "settings_menu_delete_account",
                                    onClick = onRequestDeleteAccount
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsBlockedUsersSubPage(
    blockedUsers: List<BlockedUserRecord>,
    onUnblockUser: (BlockedUserRecord) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
    ) {
        item(key = "header") {
            SettingsSubPageHeader(title = "Blocked Users", onBack = onBack)
        }

        if (blockedUsers.isEmpty()) {
            item(key = "blocked_empty") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(18.dp)
                    ) {
                        Text(
                            text = "No blocked users",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Users you block from Chats will appear here so you can unblock them anytime.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(blockedUsers, key = { it.blockedUid }) { record ->
                val displayName = record.blockedName.ifBlank { record.blockedHandle.ifBlank { "Blocked User" } }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .testTag("blocked_user_card_${record.blockedHandle}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        UserAvatar(
                            name = displayName,
                            avatarBase64 = record.avatarBase64,
                            size = 46.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (record.blockedHandle.isNotBlank()) {
                                Text(
                                    text = record.blockedHandle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { onUnblockUser(record) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("unblock_user_button_${record.blockedHandle}")
                        ) {
                            Text("Unblock")
                        }
                    }
                }
            }
        }
    }
}

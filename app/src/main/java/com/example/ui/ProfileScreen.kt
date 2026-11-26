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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.SettingsBrightness
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.friends.BlockedUserRecord
import com.example.friends.CallVideoResolution
import com.example.ui.theme.AppThemeAccent
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep

private enum class SettingsSubPage {
    MENU,
    PROFILE,
    PREFERENCES,
    CALL_SETTINGS,
    BLOCKED_USERS
}

/**
 * Clean hierarchical Settings hub: displays Profile, Preferences, Call Settings, Cloud Sync,
 * Blocked Users, Delete Account (7-day grace period), and Logout at the bottom.
 */
@Composable
fun ProfileScreen(
    userDisplayName: String?,
    mailAccountName: String?,
    userEmail: String?,
    uniqueHandle: String?,
    avatarBase64: String?,
    isLoadingHandle: Boolean,
    isUpdatingAvatar: Boolean,
    showOnlineStatus: Boolean,
    selectedThemeMode: AppThemeMode,
    selectedAccent: AppThemeAccent,
    callVideoResolution: CallVideoResolution,
    syncStatus: SyncStatusUi,
    blockedUsers: List<BlockedUserRecord>,
    onUpdateDisplayName: (String) -> Unit,
    onUpdateAvatar: (Uri?) -> Unit,
    onToggleShowOnlineStatus: (Boolean) -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectThemeAccent: (AppThemeAccent) -> Unit,
    onSelectCallVideoResolution: (CallVideoResolution) -> Unit,
    onUnblockUser: (BlockedUserRecord) -> Unit,
    onOpenSyncCenter: () -> Unit,
    onCopySuccess: (String) -> Unit,
    onChangeAccount: () -> Unit,
    onScheduleDeleteAccount: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var activeSubPage by remember { mutableStateOf(SettingsSubPage.MENU) }
    var showAvatarOptionsDialog by remember { mutableStateOf(false) }
    var showFullscreenAvatar by remember { mutableStateOf(false) }
    var showEditNameDialog by remember { mutableStateOf(false) }
    var showLogoutConfirmDialog by remember { mutableStateOf(false) }
    var deleteAccountStep by remember { mutableStateOf(0) }
    var deleteEmailInput by remember { mutableStateOf("") }
    var deleteUniqueIdInput by remember { mutableStateOf("") }
    var deleteNameInput by remember { mutableStateOf("") }

    val resolvedDisplayName = userDisplayName?.takeIf { it.isNotBlank() } ?: "Task Sync User"

    BackHandler(enabled = activeSubPage != SettingsSubPage.MENU) {
        activeSubPage = SettingsSubPage.MENU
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

    Box(modifier = modifier.fillMaxSize()) {
        when (activeSubPage) {
            SettingsSubPage.MENU -> {
                SettingsMainMenu(
                    resolvedDisplayName = resolvedDisplayName,
                    userEmail = userEmail,
                    uniqueHandle = uniqueHandle,
                    avatarBase64 = avatarBase64,
                    showOnlineStatus = showOnlineStatus,
                    selectedThemeMode = selectedThemeMode,
                    selectedAccent = selectedAccent,
                    callVideoResolution = callVideoResolution,
                    syncStatus = syncStatus,
                    blockedUsersCount = blockedUsers.size,
                    onOpenProfile = { activeSubPage = SettingsSubPage.PROFILE },
                    onOpenPreferences = { activeSubPage = SettingsSubPage.PREFERENCES },
                    onOpenCallSettings = { activeSubPage = SettingsSubPage.CALL_SETTINGS },
                    onOpenBlockedUsers = { activeSubPage = SettingsSubPage.BLOCKED_USERS },
                    onOpenSyncCenter = onOpenSyncCenter,
                    onRequestDeleteAccount = {
                        deleteEmailInput = ""
                        deleteUniqueIdInput = ""
                        deleteNameInput = ""
                        deleteAccountStep = 1
                    },
                    onSignOut = { showLogoutConfirmDialog = true },
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 760.dp)
                        .align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.PROFILE -> {
                SettingsProfileSubPage(
                    resolvedDisplayName = resolvedDisplayName,
                    userEmail = userEmail,
                    uniqueHandle = uniqueHandle,
                    avatarBase64 = avatarBase64,
                    isLoadingHandle = isLoadingHandle,
                    isUpdatingAvatar = isUpdatingAvatar,
                    selectedAccent = selectedAccent,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    onAvatarClick = {
                        if (!avatarBase64.isNullOrBlank()) {
                            showAvatarOptionsDialog = true
                        } else {
                            openPhotoPicker()
                        }
                    },
                    onEditNameClick = { showEditNameDialog = true },
                    onCopyId = { handle ->
                        clipboard.setText(AnnotatedString(handle))
                        onCopySuccess("Copied Profile ID $handle")
                    },
                    onShareId = { handle ->
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "Connect with me on Task Sync using my Profile ID: $handle"
                            )
                        }
                        context.startActivity(Intent.createChooser(intent, "Share Profile ID"))
                    },
                    onChangeAccount = onChangeAccount,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 760.dp)
                        .align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.PREFERENCES -> {
                SettingsPreferencesSubPage(
                    showOnlineStatus = showOnlineStatus,
                    selectedThemeMode = selectedThemeMode,
                    selectedAccent = selectedAccent,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    onToggleShowOnlineStatus = onToggleShowOnlineStatus,
                    onSelectThemeMode = onSelectThemeMode,
                    onSelectThemeAccent = onSelectThemeAccent,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 760.dp)
                        .align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.CALL_SETTINGS -> {
                SettingsCallSubPage(
                    selectedResolution = callVideoResolution,
                    onSelectResolution = onSelectCallVideoResolution,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 760.dp)
                        .align(Alignment.TopCenter)
                )
            }

            SettingsSubPage.BLOCKED_USERS -> {
                SettingsBlockedUsersSubPage(
                    blockedUsers = blockedUsers,
                    onUnblockUser = onUnblockUser,
                    onBack = { activeSubPage = SettingsSubPage.MENU },
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 760.dp)
                        .align(Alignment.TopCenter)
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
                    ) {
                        Text("View Full Photo")
                    }
                    Button(
                        onClick = {
                            showAvatarOptionsDialog = false
                            openPhotoPicker()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Choose New Photo")
                    }
                    TextButton(
                        onClick = {
                            showAvatarOptionsDialog = false
                            onUpdateAvatar(null)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Remove Current Photo", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAvatarOptionsDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showFullscreenAvatar) {
        FullScreenAvatarViewerDialog(
            name = resolvedDisplayName,
            subtitle = uniqueHandle,
            avatarBase64 = avatarBase64,
            onDismiss = { showFullscreenAvatar = false }
        )
    }

    if (showEditNameDialog) {
        var nameDraft by remember(resolvedDisplayName) { mutableStateOf(resolvedDisplayName) }
        AlertDialog(
            onDismissRequest = { showEditNameDialog = false },
            title = { Text("Edit Profile Name") },
            text = {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { if (it.length <= 60) nameDraft = it },
                    label = { Text("Display Name") },
                    supportingText = {
                        Text("Your chats will automatically see this updated name.")
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_name_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = nameDraft.trim()
                        if (cleaned.isNotEmpty()) {
                            onUpdateDisplayName(cleaned)
                            showEditNameDialog = false
                        }
                    },
                    enabled = nameDraft.trim().isNotEmpty(),
                    modifier = Modifier.testTag("profile_name_save_button")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditNameDialog = false }) { Text("Cancel") }
            }
        )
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

        AlertDialog(
            onDismissRequest = {
                deleteAccountStep = 0
                deleteEmailInput = ""
                deleteUniqueIdInput = ""
                deleteNameInput = ""
            },
            title = { Text("Verify Your Account") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter your email ID, Unique ID, and account name below to continue.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = deleteEmailInput,
                        onValueChange = { deleteEmailInput = it },
                        label = { Text("Email ID") },
                        placeholder = { Text("e.g. alex.johnson@gmail.com") },
                        singleLine = true,
                        isError = showEmailError,
                        supportingText = if (showEmailError) {
                            { Text("Email ID does not match your account.") }
                        } else null,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("delete_account_email_input")
                    )
                    OutlinedTextField(
                        value = deleteUniqueIdInput,
                        onValueChange = { deleteUniqueIdInput = it },
                        label = { Text("Unique ID") },
                        placeholder = { Text("e.g. ID-AB12CD") },
                        singleLine = true,
                        isError = showIdError,
                        supportingText = if (showIdError) {
                            { Text("Unique ID does not match your profile ID.") }
                        } else null,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("delete_account_unique_id_input")
                    )
                    OutlinedTextField(
                        value = deleteNameInput,
                        onValueChange = { deleteNameInput = it },
                        label = { Text("Account Name") },
                        placeholder = { Text("e.g. Alex Johnson") },
                        singleLine = true,
                        isError = showNameError,
                        supportingText = if (showNameError) {
                            { Text("Name does not match your mail account name.") }
                        } else null,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("delete_account_name_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { deleteAccountStep = 2 },
                    enabled = allVerified,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("delete_account_email_continue_button")
                ) {
                    Text("Continue")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        deleteAccountStep = 0
                        deleteEmailInput = ""
                        deleteUniqueIdInput = ""
                        deleteNameInput = ""
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (deleteAccountStep == 2) {
        AlertDialog(
            onDismissRequest = {
                deleteAccountStep = 0
                deleteEmailInput = ""
                deleteUniqueIdInput = ""
                deleteNameInput = ""
            },
            title = { Text("Are you sure?") },
            text = {
                Text(
                    "Are you sure you want to delete your account?\n\n" +
                        "You will be signed out immediately and your account will be scheduled for permanent deletion after a 7-day login grace period."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        deleteAccountStep = 0
                        deleteEmailInput = ""
                        deleteUniqueIdInput = ""
                        deleteNameInput = ""
                        onScheduleDeleteAccount()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_account_button")
                ) {
                    Text("Yes, Delete Account")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        deleteAccountStep = 0
                        deleteEmailInput = ""
                        deleteUniqueIdInput = ""
                        deleteNameInput = ""
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showLogoutConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirmDialog = false },
            title = { Text("Log Out of Task Sync?") },
            text = {
                Text(
                    if (syncStatus.totalPendingCount > 0) {
                        "You have ${syncStatus.totalPendingCount} pending change(s) waiting to sync to the cloud. Are you sure you want to log out now?"
                    } else {
                        "Are you sure you want to log out? Your cloud-synced tasks, projects, and chats stay safe and will return when you sign back in."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutConfirmDialog = false
                        onSignOut()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_logout_button")
                ) {
                    Text("Log Out")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SettingsMainMenu(
    resolvedDisplayName: String,
    userEmail: String?,
    uniqueHandle: String?,
    avatarBase64: String?,
    showOnlineStatus: Boolean,
    selectedThemeMode: AppThemeMode,
    selectedAccent: AppThemeAccent,
    callVideoResolution: CallVideoResolution,
    syncStatus: SyncStatusUi,
    blockedUsersCount: Int,
    onOpenProfile: () -> Unit,
    onOpenPreferences: () -> Unit,
    onOpenCallSettings: () -> Unit,
    onOpenBlockedUsers: () -> Unit,
    onOpenSyncCenter: () -> Unit,
    onRequestDeleteAccount: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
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

        // Compact user summary strip at top (taps straight into Profile internal page)
        item(key = "settings_user_header_row") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenProfile)
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .testTag("settings_profile_header_row")
            ) {
                UserAvatar(
                    name = resolvedDisplayName,
                    avatarBase64 = avatarBase64,
                    size = 54.dp,
                    isOnline = showOnlineStatus
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = resolvedDisplayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = uniqueHandle ?: userEmail ?: "Tap to edit profile",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "settings_menu_profile") {
            SettingsMenuTextRow(
                icon = Icons.Filled.Person,
                title = "Profile",
                subtitle = "Photo, name, Unique ID & Change Account",
                testTag = "settings_menu_profile",
                onClick = onOpenProfile
            )
        }

        item(key = "settings_menu_preferences") {
            SettingsMenuTextRow(
                icon = Icons.Filled.Tune,
                title = "Preferences",
                subtitle = "${selectedThemeMode.label} • ${selectedAccent.label} • ${if (showOnlineStatus) "Active ON" else "Active OFF"}",
                testTag = "settings_menu_preferences",
                onClick = onOpenPreferences
            )
        }

        item(key = "settings_menu_call") {
            SettingsMenuTextRow(
                icon = Icons.Filled.Videocam,
                title = "Call Settings",
                subtitle = "Video resolution: ${callVideoResolution.shortLabel} • Cloud Video enabled",
                testTag = "settings_menu_call",
                onClick = onOpenCallSettings
            )
        }

        item(key = "settings_menu_sync") {
            val syncIcon = when {
                !syncStatus.isEffectivelyOnline -> Icons.Filled.CloudOff
                syncStatus.totalPendingCount > 0 -> Icons.Filled.CloudSync
                else -> Icons.Filled.CloudDone
            }
            val syncSubtitle = when {
                syncStatus.isManualOffline -> "Offline mode • ${syncStatus.totalPendingCount} queued"
                !syncStatus.isDeviceOnline -> "No network • ${syncStatus.totalPendingCount} queued"
                syncStatus.totalPendingCount > 0 -> "Syncing ${syncStatus.totalPendingCount} pending item(s)"
                else -> "Connected & up to date"
            }
            SettingsMenuTextRow(
                icon = syncIcon,
                title = "Cloud Sync",
                subtitle = syncSubtitle,
                testTag = "profile_sync_entry",
                onClick = onOpenSyncCenter
            )
        }

        item(key = "settings_menu_blocked_users") {
            SettingsMenuTextRow(
                icon = Icons.Filled.Block,
                title = "Blocked Users",
                subtitle = if (blockedUsersCount == 0) {
                    "No blocked users"
                } else {
                    "$blockedUsersCount blocked • Tap to manage or unblock"
                },
                testTag = "settings_menu_blocked_users",
                onClick = onOpenBlockedUsers
            )
        }

        item(key = "settings_menu_delete_account") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onRequestDeleteAccount)
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .testTag("settings_menu_delete_account")
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteForever,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Delete Account",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "7-day grace period — sign in within 7 days to cancel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "settings_menu_logout") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSignOut)
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .testTag("profile_sign_out_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Logout,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Logout",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = userEmail?.takeIf { it.isNotBlank() } ?: "Sign out of your account",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        item(key = "settings_menu_spacer") {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsMenuTextRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingsSubPageHeader(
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
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Settings")
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun SettingsProfileSubPage(
    resolvedDisplayName: String,
    userEmail: String?,
    uniqueHandle: String?,
    avatarBase64: String?,
    isLoadingHandle: Boolean,
    isUpdatingAvatar: Boolean,
    selectedAccent: AppThemeAccent,
    onBack: () -> Unit,
    onAvatarClick: () -> Unit,
    onEditNameClick: () -> Unit,
    onCopyId: (String) -> Unit,
    onShareId: (String) -> Unit,
    onChangeAccount: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
    ) {
        item(key = "header") {
            SettingsSubPageHeader(title = "Profile", onBack = onBack)
        }

        item(key = "identity_card") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "PROFILE",
                        style = MaterialTheme.typography.labelSmall,
                        color = selectedAccent.darkPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(72.dp)
                                .clickable(enabled = !isUpdatingAvatar, onClick = onAvatarClick)
                                .testTag("profile_avatar_picker_button")
                        ) {
                            UserAvatar(
                                name = resolvedDisplayName,
                                avatarBase64 = avatarBase64,
                                size = 70.dp,
                                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                contentColor = Color.White
                            )
                            if (isUpdatingAvatar) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(70.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.5f))
                                ) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(26.dp)
                                    .align(Alignment.BottomEnd)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .border(2.dp, BrandHeroNavy, CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CameraAlt,
                                    contentDescription = "Change profile photo",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = resolvedDisplayName,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                IconButton(
                                    onClick = onEditNameClick,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("profile_edit_name_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Edit,
                                        contentDescription = "Edit display name",
                                        tint = selectedAccent.darkPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            if (!userEmail.isNullOrBlank()) {
                                Text(
                                    text = userEmail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFCBD5E1),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Tap photo to view or change profile picture",
                                style = MaterialTheme.typography.labelSmall,
                                color = selectedAccent.darkPrimary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    Surface(
                        color = Color.White.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = "UNIQUE PROFILE ID",
                                style = MaterialTheme.typography.labelSmall,
                                color = selectedAccent.darkPrimary
                            )
                            // Single horizontal line: ID first, then Copy, then Share
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isLoadingHandle) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        CircularProgressIndicator(
                                            color = selectedAccent.darkPrimary,
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp
                                        )
                                    }
                                } else {
                                    Text(
                                        text = uniqueHandle ?: "Reconnect to claim ID",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("profile_unique_id_text")
                                    )
                                }
                                if (uniqueHandle != null) {
                                    Surface(
                                        onClick = { onCopyId(uniqueHandle) },
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .height(40.dp)
                                            .testTag("profile_copy_id_button")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.ContentCopy,
                                                contentDescription = "Copy Profile ID",
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "Copy",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    Surface(
                                        onClick = { onShareId(uniqueHandle) },
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color.White.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                                        modifier = Modifier
                                            .height(40.dp)
                                            .testTag("profile_share_id_button")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Share,
                                                contentDescription = "Share Profile ID",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "Share",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Account & Mail — Change Account right inside Profile (opens Google Account Chooser in place)
        item(key = "profile_account_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Email,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Account & Mail",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = userEmail?.takeIf { it.isNotBlank() } ?: "Signed in with Google",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("profile_account_email")
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    FilledTonalButton(
                        onClick = onChangeAccount,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_change_mail_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SwitchAccount,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Change Account")
                    }

                    Text(
                        text = "Opens your device's Google Accounts chooser directly here to switch the main account for the whole app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsPreferencesSubPage(
    showOnlineStatus: Boolean,
    selectedThemeMode: AppThemeMode,
    selectedAccent: AppThemeAccent,
    onBack: () -> Unit,
    onToggleShowOnlineStatus: (Boolean) -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectThemeAccent: (AppThemeAccent) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
    ) {
        item(key = "header") {
            SettingsSubPageHeader(title = "Preferences", onBack = onBack)
        }

        item(key = "presence_and_theme_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (showOnlineStatus) Color(0xFFDCFCE7) else MaterialTheme.colorScheme.surfaceVariant
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.RadioButtonChecked,
                                contentDescription = null,
                                tint = if (showOnlineStatus) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "User Active Status",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = if (showOnlineStatus) {
                                    "Chats can see when you are online"
                                } else {
                                    "Active indicator is hidden from chats"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = showOnlineStatus,
                            onCheckedChange = onToggleShowOnlineStatus,
                            modifier = Modifier.testTag("profile_online_status_switch")
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Appearance: System Default / Light / Dark
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.BrightnessMedium,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Appearance",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = when (selectedThemeMode) {
                                        AppThemeMode.SYSTEM -> "Follows device system preference"
                                        AppThemeMode.LIGHT -> "Always use Light mode"
                                        AppThemeMode.DARK -> "Always use Dark mode"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            AppThemeMode.entries.forEach { mode ->
                                val isSelected = mode == selectedThemeMode
                                val modeIcon = when (mode) {
                                    AppThemeMode.SYSTEM -> Icons.Filled.SettingsBrightness
                                    AppThemeMode.LIGHT -> Icons.Filled.LightMode
                                    AppThemeMode.DARK -> Icons.Filled.DarkMode
                                }
                                Surface(
                                    onClick = { onSelectThemeMode(mode) },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                    },
                                    border = BorderStroke(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant
                                        }
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("appearance_mode_${mode.name.lowercase()}")
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp)
                                    ) {
                                        Icon(
                                            imageVector = modeIcon,
                                            contentDescription = mode.label,
                                            tint = if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = mode.shortLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Palette,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Theme Accent Color",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Selected: ${selectedAccent.label}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(vertical = 4.dp)
                        ) {
                            AppThemeAccent.entries.forEach { accent ->
                                val isSelected = accent == selectedAccent
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onSelectThemeAccent(accent) }
                                        .padding(4.dp)
                                        .testTag("theme_accent_${accent.name.lowercase()}")
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(accent.swatchColor)
                                            .border(
                                                width = if (isSelected) 3.dp else 1.dp,
                                                color = if (isSelected) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    MaterialTheme.colorScheme.outlineVariant
                                                },
                                                shape = CircleShape
                                            )
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = "Selected ${accent.label}",
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = accent.label.substringBefore(" "),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}



@Composable
private fun SettingsCallSubPage(
    selectedResolution: CallVideoResolution,
    onSelectResolution: (CallVideoResolution) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
    ) {
        item(key = "call_settings_header") {
            SettingsSubPageHeader(
                title = "Call Settings",
                onBack = onBack
            )
        }

        item(key = "video_resolution_card") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.HighQuality,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Column {
                            Text(
                                text = "Video Call Resolution",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Choose quality for cloud-relayed & direct video calls",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    CallVideoResolution.entries.forEach { preset ->
                        val isSelected = preset == selectedResolution
                        Surface(
                            onClick = { onSelectResolution(preset) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                            },
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("call_res_${preset.name.lowercase()}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (preset == CallVideoResolution.LOW) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.secondaryContainer
                                            ) {
                                                Text(
                                                    text = "Default",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = preset.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primary
                                            else Color.Transparent
                                        )
                                        .border(
                                            width = 1.5.dp,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.outline
                                            },
                                            shape = CircleShape
                                        )
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "cloud_video_info_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CloudSync,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Cloud Video Calling Active",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Video calls stay connected through Cloud Video Relay at your chosen resolution (Low by default), ensuring smooth two-way video even on restricted mobile networks or strict Wi-Fi firewalls.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsBlockedUsersSubPage(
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


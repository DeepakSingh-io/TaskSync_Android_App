package com.example.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.security.SecurityHardeningHelper
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import com.example.vault.VaultCategory
import com.example.vault.VaultFileItem
import java.io.File

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

/**
 * Opens Android's multi-file picker anchored at the general device storage root so the user
 * can import documents, audio, files, or media cleanly into the app-private encrypted partition.
 */
private class OpenGeneralDocumentsContract : ActivityResultContract<Array<String>, List<Uri>>() {
    override fun createIntent(context: Context, input: Array<String>): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, input)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                putExtra(
                    DocumentsContract.EXTRA_INITIAL_URI,
                    Uri.parse("content://com.android.externalstorage.documents/root/primary")
                )
            }
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
        val result = LinkedHashSet<Uri>()
        intent.data?.let { result.add(it) }
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { result.add(it) }
            }
        }
        return result.toList()
    }
}

/**
 * Launches Android's zero-permission Storage Access Framework folder grant pre-anchored
 * at the device's `Documents` folder so the app can create & auto-detect its `TaskSyncData`
 * storage folder once on first install without requesting broad storage permissions.
 */
private class OpenDocumentsTreeContract : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                putExtra(
                    DocumentsContract.EXTRA_INITIAL_URI,
                    Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADocuments")
                )
            }
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        if (resultCode != Activity.RESULT_OK) return null
        return intent?.data
    }
}

/**
 * Encrypted Storage Partition UI.
 *
 * On first install, asks once for folder permission (SAF pre-pointed to Documents) to create
 * or auto-detect `TaskSyncData` (or uses automatic App Private Data), preserves existing PIN
 * across reinstalls via cloud backup, auto-detects on every subsequent launch, and presents
 * ONE unified section to import media, docs, audio, files, or folders.
 */
@Composable
fun VaultScreen(
    uiState: VaultUiState,
    onBack: (() -> Unit)? = null,
    onBeginExternalPicker: () -> Unit,
    onEndExternalPicker: () -> Unit,
    onGrantStorageFolder: (Uri) -> Unit,
    onUseAppPrivateStorage: () -> Unit,
    onCreatePassword: (String, String) -> Unit,
    onAcknowledgeRecoveryKey: () -> Unit,
    onUnlock: (String) -> Unit,
    onRecoverWithRecoveryKey: (String, String, String) -> Unit,
    onChangePassword: (String, String, String) -> Unit,
    onRegenerateRecoveryKey: () -> Unit,
    onEmergencyReset: () -> Unit,
    onLockNow: () -> Unit,
    onSelectCategory: (VaultCategory) -> Unit,
    onImportFiles: (List<Uri>) -> Unit,
    onImportFolder: (Uri) -> Unit,
    onDecryptForPreview: (VaultFileItem, (File, String) -> Unit) -> Unit,
    onClosePreview: () -> Unit,
    onRestoreToUri: (VaultFileItem, Uri) -> Unit,
    onDeleteItem: (VaultFileItem) -> Unit,
    onCopyFeedback: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val clipboard = LocalClipboardManager.current

    if (onBack != null) {
        BackHandler { onBack() }
    }

    // Hardening: block screenshots, screen recording, and recent-apps preview while active
    DisposableEffect(activity) {
        SecurityHardeningHelper.setSecureScreen(activity, true)
        onDispose {
            SecurityHardeningHelper.setSecureScreen(activity, false)
            onClosePreview()
        }
    }

    val persistentFolderPermissionLauncher = rememberLauncherForActivityResult(
        contract = OpenDocumentsTreeContract()
    ) { uri ->
        if (uri != null) {
            onGrantStorageFolder(uri)
        } else {
            onEndExternalPicker()
        }
    }

    val importFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onImportFolder(uri)
        } else {
            onEndExternalPicker()
        }
    }

    val photoVideoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportFiles(uris)
        } else {
            onEndExternalPicker()
        }
    }

    val allFilesPicker = rememberLauncherForActivityResult(
        contract = OpenGeneralDocumentsContract()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportFiles(uris)
        } else {
            onEndExternalPicker()
        }
    }

    var pendingRestoreItem by remember { mutableStateOf<VaultFileItem?>(null) }
    val createRestoreDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val item = pendingRestoreItem
        pendingRestoreItem = null
        if (item != null && destUri != null) {
            onRestoreToUri(item, destUri)
        } else {
            onEndExternalPicker()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .align(Alignment.TopCenter)
        ) {
            // Subtle Top Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (onBack != null) 8.dp else 20.dp, vertical = 10.dp)
            ) {
                if (onBack != null) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("storage_index_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
                Text(
                    text = "Storage Diagnostics",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f)
                )
            }

            if (uiState.integrityWarning != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Filled.WarningAmber, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(text = uiState.integrityWarning, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            when {
                !uiState.isStorageConfigured -> {
                    StoragePermissionSetupScreen(
                        uiState = uiState,
                        onGrantFolderPermission = {
                            onBeginExternalPicker()
                            persistentFolderPermissionLauncher.launch(Unit)
                        },
                        onUseAppPrivateStorage = onUseAppPrivateStorage
                    )
                }

                !uiState.isPasswordConfigured -> {
                    StorageIndexSetupKeyScreen(
                        uiState = uiState,
                        onCreatePassword = onCreatePassword
                    )
                }

                !uiState.isUnlocked -> {
                    StorageIndexLockScreen(
                        uiState = uiState,
                        onUnlock = onUnlock,
                        onRecoverWithRecoveryKey = onRecoverWithRecoveryKey,
                        onEmergencyReset = onEmergencyReset
                    )
                }

                else -> {
                    UnlockedStorageIndexContent(
                        uiState = uiState,
                        onLockNow = onLockNow,
                        onChangePassword = onChangePassword,
                        onRegenerateRecoveryKey = onRegenerateRecoveryKey,
                        onPickGalleryMedia = {
                            onBeginExternalPicker()
                            photoVideoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        onPickAudioFiles = {
                            onBeginExternalPicker()
                            allFilesPicker.launch(arrayOf("audio/*"))
                        },
                        onPickAnyFiles = {
                            onBeginExternalPicker()
                            allFilesPicker.launch(arrayOf("*/*"))
                        },
                        onImportWholeFolder = {
                            onBeginExternalPicker()
                            importFolderPicker.launch(null)
                        },
                        onSelectCategory = onSelectCategory,
                        onOpenItem = { item ->
                            onDecryptForPreview(item) { decryptedFile, mimeType ->
                                runCatching {
                                    val intent = SecurityHardeningHelper.buildStrictPreviewIntent(
                                        context = context,
                                        previewFile = decryptedFile,
                                        mimeType = mimeType
                                    )
                                    context.startActivity(intent)
                                }
                            }
                        },
                        onRestoreItem = { item ->
                            pendingRestoreItem = item
                            onBeginExternalPicker()
                            createRestoreDocLauncher.launch(item.originalName)
                        },
                        onDeleteItem = onDeleteItem
                    )
                }
            }
        }
    }

    // One-Time Cryptographic Recovery Key Modal
    uiState.newlyGeneratedRecoveryKey?.let { recoveryKey ->
        var confirmedSaved by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { /* Require explicit acknowledgment so key is never lost */ },
            title = { Text("Save Your Recovery Key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "This 24-character cryptographic Recovery Key is the ONLY way to reset a forgotten Access Key without losing your encrypted files. Store it offline (paper or password manager).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = recoveryKey,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier
                                .padding(14.dp)
                                .testTag("generated_recovery_key_text")
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(recoveryKey))
                            onCopyFeedback("Recovery Key copied — save it offline now")
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Recovery Key")
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { confirmedSaved = !confirmedSaved }
                    ) {
                        Checkbox(
                            checked = confirmedSaved,
                            onCheckedChange = { confirmedSaved = it }
                        )
                        Text(
                            text = "I have saved this Recovery Key safely offline.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = onAcknowledgeRecoveryKey,
                    enabled = confirmedSaved
                ) {
                    Text("Continue")
                }
            }
        )
    }

    // In-app fullscreen preview for decrypted images (auto-wiped on dismiss)
    uiState.previewImage?.let { (item, file) ->
        Dialog(
            onDismissRequest = onClosePreview,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                color = Color.Black,
                modifier = Modifier.fillMaxSize()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = file,
                        contentDescription = item.originalName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.6f))
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .align(Alignment.TopCenter)
                    ) {
                        Text(
                            text = item.originalName,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onClosePreview) {
                            Icon(Icons.Filled.Close, contentDescription = "Close preview", tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StoragePermissionSetupScreen(
    uiState: VaultUiState,
    onGrantFolderPermission: () -> Unit,
    onUseAppPrivateStorage: () -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Icon(
                    imageVector = Icons.Filled.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = if (uiState.isPasswordConfigured) {
                        "Reconnect Storage Folder"
                    } else {
                        "Allow Storage Folder Access"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (uiState.isPasswordConfigured) {
                        "Your account Access Key was restored automatically. Allow access to your Documents folder once to auto-detect your existing TaskSyncData encrypted files."
                    } else {
                        "Grant folder permission once so Task Sync can automatically create and manage its TaskSyncData folder (with .nomedia protection). Next time you open the app, it auto-detects automatically."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1)
                )
            }
        }

        if (uiState.errorMessage != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = uiState.errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(18.dp)
            ) {
                Text(
                    text = "Persistent App Data Folder",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Tap below and choose \"Use this folder\" inside Documents. Task Sync automatically sets up TaskSyncData and remembers it on every future launch.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onGrantFolderPermission,
                    enabled = !uiState.isBusy,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("vault_grant_folder_permission_button")
                ) {
                    if (uiState.isBusy) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(uiState.busyMessage ?: "Configuring…")
                    } else {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (uiState.isPasswordConfigured) {
                                "Grant Access & Auto-Detect Files"
                            } else {
                                "Allow Folder Permission"
                            }
                        )
                    }
                }

                OutlinedButton(
                    onClick = onUseAppPrivateStorage,
                    enabled = !uiState.isBusy,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("vault_use_app_private_button")
                ) {
                    Icon(Icons.Filled.Storage, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Use Automatic App-Private Storage")
                }
            }
        }
    }
}

@Composable
private fun StorageIndexSetupKeyScreen(
    uiState: VaultUiState,
    onCreatePassword: (String, String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }

    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Icon(
                    imageVector = Icons.Filled.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Private App Storage (AES-256-GCM)",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Automatically stored inside private app data with .nomedia protection — no manual folder selection needed on any device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1)
                )
            }
        }

        if (uiState.errorMessage != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = uiState.errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(18.dp)
            ) {
                Text("Create Access Key", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Set a PIN or password once for your account. Next, you'll receive a one-time 24-character Recovery Key.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Access Key (min 6 chars)") },
                    singleLine = true,
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPass = !showPass }) {
                            Icon(
                                imageVector = if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = "Toggle visibility"
                            )
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_setup_password_input")
                )
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it },
                    label = { Text("Confirm Access Key") },
                    singleLine = true,
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_setup_confirm_input")
                )
                Button(
                    onClick = { onCreatePassword(password, confirmPassword) },
                    enabled = !uiState.isBusy && password.length >= 6 && confirmPassword.isNotEmpty(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("vault_create_password_button")
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Initialize Private Storage")
                }
            }
        }
    }
}

@Composable
private fun StorageIndexLockScreen(
    uiState: VaultUiState,
    onUnlock: (String) -> Unit,
    onRecoverWithRecoveryKey: (String, String, String) -> Unit,
    onEmergencyReset: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var showRecoveryDialog by remember { mutableStateOf(false) }
    var showEmergencyWipeDialog by remember { mutableStateOf(false) }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(72.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.Storage,
                    contentDescription = "Partition Locked",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(34.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(18.dp))
        Text(text = "Partition Locked", style = MaterialTheme.typography.headlineMedium)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Enter your Access Key to open your private app-data partition.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(22.dp))

        val lockedOut = uiState.lockoutRemainingSec > 0L

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Access Key") },
            enabled = !lockedOut && !uiState.isBusy,
            singleLine = true,
            visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showPass = !showPass }) {
                    Icon(
                        imageVector = if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = "Toggle visibility"
                    )
                }
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("vault_unlock_password_input")
        )

        if (uiState.errorMessage != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = uiState.errorMessage,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = { onUnlock(password) },
            enabled = !lockedOut && password.isNotEmpty() && !uiState.isBusy,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("vault_unlock_button")
        ) {
            Icon(Icons.Filled.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(if (lockedOut) "Cooldown (${uiState.lockoutRemainingSec}s)" else "Unlock Partition")
        }

        Spacer(modifier = Modifier.height(12.dp))

        TextButton(
            onClick = { showRecoveryDialog = true },
            enabled = !lockedOut && !uiState.isBusy,
            modifier = Modifier.testTag("vault_forgot_password_button")
        ) {
            Icon(Icons.Filled.VpnKey, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Forgot Access Key? Use Recovery Key")
        }
    }

    if (showRecoveryDialog) {
        var recoveryKeyInput by remember { mutableStateOf("") }
        var newPass by remember { mutableStateOf("") }
        var confirmPass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showRecoveryDialog = false },
            title = { Text("Recover with 24-Char Key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter the 24-character Recovery Key you saved during setup to cryptographically unwrap your Master Key and set a new Access Key. Zero files are lost.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = recoveryKeyInput,
                        onValueChange = { recoveryKeyInput = it.uppercase() },
                        label = { Text("Recovery Key (XXXX-XXXX-…)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPass,
                        onValueChange = { newPass = it },
                        label = { Text("New Access Key (min 6 chars)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmPass,
                        onValueChange = { confirmPass = it },
                        label = { Text("Confirm New Access Key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = {
                            showRecoveryDialog = false
                            showEmergencyWipeDialog = true
                        }
                    ) {
                        Text(
                            text = "Lost both keys? Emergency Wipe & Reset",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRecoveryDialog = false
                        onRecoverWithRecoveryKey(recoveryKeyInput, newPass, confirmPass)
                    },
                    enabled = recoveryKeyInput.filter { it.isLetterOrDigit() }.length == 24 &&
                        newPass.length >= 6 &&
                        newPass == confirmPass
                ) {
                    Text("Reset & Unlock")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRecoveryDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showEmergencyWipeDialog) {
        AlertDialog(
            onDismissRequest = { showEmergencyWipeDialog = false },
            title = { Text("Emergency Wipe & Reset?") },
            text = {
                Text(
                    "Without your Access Key or 24-character Recovery Key, encrypted files cannot be decrypted. Proceeding will permanently delete all encrypted segments and let you start fresh."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEmergencyWipeDialog = false
                        onEmergencyReset()
                    }
                ) {
                    Text("Wipe & Start Fresh", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmergencyWipeDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun UnlockedStorageIndexContent(
    uiState: VaultUiState,
    onLockNow: () -> Unit,
    onChangePassword: (String, String, String) -> Unit,
    onRegenerateRecoveryKey: () -> Unit,
    onPickGalleryMedia: () -> Unit,
    onPickAudioFiles: () -> Unit,
    onPickAnyFiles: () -> Unit,
    onImportWholeFolder: () -> Unit,
    onSelectCategory: (VaultCategory) -> Unit,
    onOpenItem: (VaultFileItem) -> Unit,
    onRestoreItem: (VaultFileItem) -> Unit,
    onDeleteItem: (VaultFileItem) -> Unit
) {
    var deletingItem by remember { mutableStateOf<VaultFileItem?>(null) }
    var showSecurityDialog by remember { mutableStateOf(false) }
    var showImportSheetDialog by remember { mutableStateOf(false) }

    val filteredItems = remember(uiState.items, uiState.selectedCategory) {
        if (uiState.selectedCategory == VaultCategory.ALL) uiState.items
        else uiState.items.filter { it.category == uiState.selectedCategory }
    }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "header") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Private App Storage", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "${uiState.storageLocationLabel.ifBlank { "Auto App-Data Partition" }} • AES-256",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = { showSecurityDialog = true },
                        modifier = Modifier.testTag("vault_key_settings_button")
                    ) {
                        Icon(Icons.Filled.Key, contentDescription = "Access & Recovery Keys")
                    }
                    OutlinedButton(
                        onClick = onLockNow,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("vault_lock_now_button")
                    ) {
                        Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Lock")
                    }
                }
            }
        }

        if (!uiState.hasRecoveryKey) {
            item(key = "recovery_key_prompt") {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = "Generate your 24-character offline Recovery Key to protect against forgotten access keys.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRegenerateRecoveryKey) {
                            Text("Generate")
                        }
                    }
                }
            }
        }

        // Single Unified Media & File Import Section (Zero custom storage folder selection)
        item(key = "unified_import_section") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(enabled = !uiState.isBusy) { showImportSheetDialog = true }
                    .testTag("vault_unified_import_section")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AddCircleOutline,
                            contentDescription = "Bring Media & Files",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Import Media & Files",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Bring photos, videos, docs, audio, files, or a folder into private storage",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (uiState.isBusy) {
            item(key = "busy_row") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = uiState.busyMessage ?: "Streaming AES-256-GCM…",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        if (uiState.statusMessage != null) {
            item(key = "status_banner") {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = uiState.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        if (uiState.errorMessage != null) {
            item(key = "error_banner") {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = uiState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        // Category filter chips
        item(key = "category_chips") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                VaultCategory.entries.forEach { cat ->
                    val count = if (cat == VaultCategory.ALL) uiState.items.size
                    else uiState.items.count { it.category == cat }
                    FilterChip(
                        selected = uiState.selectedCategory == cat,
                        onClick = { onSelectCategory(cat) },
                        label = { Text("${cat.label} ($count)") }
                    )
                }
            }
        }

        if (filteredItems.isEmpty()) {
            item(key = "empty_vault") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Storage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("No encrypted files yet", style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Tap Import Media & Files above to encrypt photos, videos, docs, audio, or folders into private app storage.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filteredItems, key = { it.id }) { item ->
                VaultFileCard(
                    item = item,
                    onOpen = { onOpenItem(item) },
                    onRestore = { onRestoreItem(item) },
                    onDelete = { deletingItem = item }
                )
            }
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(20.dp))
        }
    }

    // Unified Import Chooser Modal
    if (showImportSheetDialog) {
        AlertDialog(
            onDismissRequest = { showImportSheetDialog = false },
            title = { Text("Import to Private Storage") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Selected items are encrypted with AES-256-GCM directly into your private app-data partition.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    VaultImportOptionRow(
                        icon = Icons.Filled.PhotoLibrary,
                        title = "Photos & Videos",
                        subtitle = "Pick from Gallery / Photo Picker",
                        testTag = "vault_import_media_button"
                    ) {
                        showImportSheetDialog = false
                        onPickGalleryMedia()
                    }
                    VaultImportOptionRow(
                        icon = Icons.Filled.AudioFile,
                        title = "Audio Files",
                        subtitle = "MP3, M4A, WAV, recordings",
                        testTag = "vault_import_audio_button"
                    ) {
                        showImportSheetDialog = false
                        onPickAudioFiles()
                    }
                    VaultImportOptionRow(
                        icon = Icons.Filled.InsertDriveFile,
                        title = "Documents & Any File",
                        subtitle = "PDF, DOCX, ZIP, or any device file",
                        testTag = "vault_import_docs_button"
                    ) {
                        showImportSheetDialog = false
                        onPickAnyFiles()
                    }
                    VaultImportOptionRow(
                        icon = Icons.Filled.FolderOpen,
                        title = "Import Folder",
                        subtitle = "Bring all files from a folder at once",
                        testTag = "vault_import_folder_button"
                    ) {
                        showImportSheetDialog = false
                        onImportWholeFolder()
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showImportSheetDialog = false }) { Text("Close") }
            }
        )
    }

    if (showSecurityDialog) {
        var curPass by remember { mutableStateOf("") }
        var newPass by remember { mutableStateOf("") }
        var confirmPass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSecurityDialog = false },
            title = { Text("Access Key & Recovery Settings") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = curPass,
                        onValueChange = { curPass = it },
                        label = { Text("Current Access Key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPass,
                        onValueChange = { newPass = it },
                        label = { Text("New Access Key (min 6 chars)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmPass,
                        onValueChange = { confirmPass = it },
                        label = { Text("Confirm New Access Key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            showSecurityDialog = false
                            onRegenerateRecoveryKey()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.VpnKey, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Rotate 24-Char Recovery Key")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSecurityDialog = false
                        onChangePassword(curPass, newPass, confirmPass)
                    },
                    enabled = curPass.isNotEmpty() && newPass.length >= 6 && newPass == confirmPass
                ) {
                    Text("Update Key")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSecurityDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    deletingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { deletingItem = null },
            title = { Text("Delete encrypted file?") },
            text = { Text("Permanently erase \"${item.originalName}\" from your private storage?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteItem(item)
                        deletingItem = null
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingItem = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun VaultImportOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun VaultFileCard(
    item: VaultFileItem,
    onOpen: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    val icon = when (item.category) {
        VaultCategory.IMAGES -> Icons.Filled.Image
        VaultCategory.VIDEOS -> Icons.Filled.VideoFile
        VaultCategory.AUDIO -> Icons.Filled.AudioFile
        else -> Icons.Filled.Description
    }
    val sizeLabel = formatFileSize(item.sizeBytes)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = item.category.label,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.originalName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.category.label.uppercase()} • $sizeLabel • AES-256",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onRestore) {
                Icon(
                    imageVector = Icons.Filled.Restore,
                    contentDescription = "Restore file",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "Delete",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "${bytes}B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${"%.1f".format(kb)} KB"
    val mb = kb / 1024.0
    return "${"%.1f".format(mb)} MB"
}

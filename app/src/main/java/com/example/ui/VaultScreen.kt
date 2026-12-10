package com.example.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.media.LocalMediaItem
import com.example.media.MediaCategory
import com.example.media.MediaFileKind
import com.example.media.MediaFormatClassifier
import com.example.security.SecurityHardeningHelper
import com.example.settings.LocalAppSettings
import com.example.settings.MediaResolutionPolicy
import com.example.ui.theme.AccentAmber
import com.example.ui.theme.AccentCoral
import com.example.ui.theme.AccentIndigo
import com.example.ui.theme.AccentTeal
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
    onOpenItemInMedia: (VaultFileItem) -> Unit,
    onDecryptItemsForShare: (List<VaultFileItem>, (List<Pair<File, String>>) -> Unit) -> Unit,
    onClosePreview: () -> Unit,
    onRestoreToUri: (VaultFileItem, Uri) -> Unit,
    onDownloadToUri: (VaultFileItem, Uri) -> Unit,
    onRenameItem: (VaultFileItem, String) -> Unit,
    onDeleteItem: (VaultFileItem) -> Unit,
    onDeleteItems: (List<VaultFileItem>) -> Unit,
    onReadTextDocument: suspend (Uri, Boolean) -> Result<String>,
    onOpenPdfDescriptor: suspend (LocalMediaItem) -> Result<Pair<ParcelFileDescriptor, File?>>,
    onCopyFeedback: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val clipboard = LocalClipboardManager.current

    // Hardening: block screenshots, screen recording, and recent-apps preview while active
    DisposableEffect(activity) {
        SecurityHardeningHelper.setSecureScreen(activity, true)
        onDispose {
            SecurityHardeningHelper.setSecureScreen(activity, false)
            onClosePreview()
        }
    }

    // Open ANY decrypted Storage item natively inside our app's own Media player & viewer
    val activeVaultMedia = uiState.activeMediaItem
    if (activeVaultMedia != null) {
        val (vaultItem, decryptedFile) = activeVaultMedia
        val inferredMime = MediaFormatClassifier.inferMimeType(vaultItem.originalName, vaultItem.mimeType)
        val (mediaCat, mediaKind) = MediaFormatClassifier.classify(vaultItem.originalName, inferredMime)
            ?: when (vaultItem.category) {
                VaultCategory.IMAGES -> MediaCategory.ALL to MediaFileKind.IMAGE
                VaultCategory.VIDEOS -> MediaCategory.VIDEO to MediaFileKind.VIDEO
                VaultCategory.AUDIO -> MediaCategory.AUDIO to MediaFileKind.AUDIO
                else -> MediaCategory.DOCUMENTS to MediaFileKind.EXTERNAL_DOC
            }
        val localItem = remember(vaultItem.id, decryptedFile.absolutePath, mediaKind) {
            LocalMediaItem(
                id = "vault_${vaultItem.id}",
                uri = Uri.fromFile(decryptedFile),
                displayName = vaultItem.originalName,
                mimeType = inferredMime,
                sizeBytes = decryptedFile.length().takeIf { it > 0L } ?: vaultItem.sizeBytes,
                dateModifiedSec = vaultItem.addedAtMillis / 1000L,
                category = mediaCat,
                kind = mediaKind,
                isPickedManually = true
            )
        }
        val shareCurrentDecrypted: () -> Unit = {
            onBeginExternalPicker()
            runCatching {
                val shareIntent = SecurityHardeningHelper.buildVaultShareIntent(
                    context = context,
                    filesWithMime = listOf(decryptedFile to inferredMime)
                )
                context.startActivity(Intent.createChooser(shareIntent, "Share ${vaultItem.originalName}"))
            }.onFailure {
                onCopyFeedback("Couldn't share file")
            }
        }
        when (mediaKind) {
            MediaFileKind.AUDIO, MediaFileKind.VIDEO -> {
                MediaPlayerScreen(
                    item = localItem,
                    playlist = listOf(localItem),
                    onSelectTrack = {},
                    onBack = onClosePreview,
                    modifier = modifier.fillMaxSize()
                )
            }
            MediaFileKind.IMAGE -> {
                InAppImageViewerScreen(
                    item = localItem,
                    onBack = onClosePreview,
                    onShare = shareCurrentDecrypted,
                    modifier = modifier.fillMaxSize()
                )
            }
            MediaFileKind.PDF, MediaFileKind.TEXT, MediaFileKind.EXTERNAL_DOC -> {
                DocumentViewerScreen(
                    item = localItem,
                    onLoadText = onReadTextDocument,
                    onOpenPdfDescriptor = onOpenPdfDescriptor,
                    onOpenExternalApp = {
                        onBeginExternalPicker()
                        runCatching {
                            val intent = SecurityHardeningHelper.buildStrictPreviewIntent(
                                context = context,
                                previewFile = decryptedFile,
                                mimeType = inferredMime
                            )
                            context.startActivity(intent)
                        }.onFailure {
                            onCopyFeedback("No external viewer found for ${vaultItem.originalName}")
                        }
                    },
                    onBack = onClosePreview,
                    modifier = modifier.fillMaxSize()
                )
            }
        }
        return
    }

    if (onBack != null) {
        BackHandler { onBack() }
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

    var pendingDownloadItem by remember { mutableStateOf<VaultFileItem?>(null) }
    val createDownloadDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val item = pendingDownloadItem
        pendingDownloadItem = null
        if (item != null && destUri != null) {
            onDownloadToUri(item, destUri)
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
                        onPickDocuments = {
                            onBeginExternalPicker()
                            allFilesPicker.launch(arrayOf("*/*"))
                        },
                        onSelectCategory = onSelectCategory,
                        onOpenItem = onOpenItemInMedia,
                        onShareItems = { itemsToShare ->
                            onDecryptItemsForShare(itemsToShare) { preparedFiles ->
                                runCatching {
                                    val shareIntent = SecurityHardeningHelper.buildVaultShareIntent(
                                        context = context,
                                        filesWithMime = preparedFiles
                                    )
                                    val chooserTitle = if (preparedFiles.size == 1) {
                                        "Share file"
                                    } else {
                                        "Share ${preparedFiles.size} files"
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, chooserTitle))
                                }.onFailure {
                                    onCopyFeedback("Couldn't open share sheet")
                                }
                            }
                        },
                        onRenameItem = onRenameItem,
                        onDownloadItem = { item ->
                            onBeginExternalPicker()
                            pendingDownloadItem = item
                            createDownloadDocLauncher.launch(item.originalName)
                        },
                        onDeleteItems = onDeleteItems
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
                    val vaultSettings = LocalAppSettings.current
                    val maxPreviewPx = MediaResolutionPolicy.imagePreviewMaxPx(vaultSettings.mediaDisplayResolution)
                    val vaultPreviewRequest = remember(file.absolutePath, maxPreviewPx) {
                        ImageRequest.Builder(context)
                            .data(file)
                            .size(maxPreviewPx)
                            .precision(Precision.INEXACT)
                            .build()
                    }
                    AsyncImage(
                        model = vaultPreviewRequest,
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
                        "Your account Access Key was restored automatically. Allow access to your Documents folder once to auto-detect your existing encrypted vault files."
                    } else {
                        "Grant folder permission once so MediaChat can automatically create and manage its private vault folder (with .nomedia protection). Next time you open the app, it auto-detects automatically."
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
                    text = "Tap below and choose \"Use this folder\" inside Documents. MediaChat automatically sets up your encrypted vault folder and remembers it on every future launch.",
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnlockedStorageIndexContent(
    uiState: VaultUiState,
    onLockNow: () -> Unit,
    onChangePassword: (String, String, String) -> Unit,
    onRegenerateRecoveryKey: () -> Unit,
    onPickGalleryMedia: () -> Unit,
    onPickDocuments: () -> Unit,
    onSelectCategory: (VaultCategory) -> Unit,
    onOpenItem: (VaultFileItem) -> Unit,
    onShareItems: (List<VaultFileItem>) -> Unit,
    onRenameItem: (VaultFileItem, String) -> Unit,
    onDownloadItem: (VaultFileItem) -> Unit,
    onDeleteItems: (List<VaultFileItem>) -> Unit
) {
    var renamingItem by remember { mutableStateOf<VaultFileItem?>(null) }
    var showBulkDeleteDialog by remember { mutableStateOf(false) }
    var showSecurityDialog by remember { mutableStateOf(false) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedItemIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var openFolder by remember { mutableStateOf<VaultCategory?>(null) }

    val folderCategories = remember {
        VaultCategory.entries.filter { it != VaultCategory.ALL }
    }
    val filteredItems = remember(uiState.items, openFolder) {
        val folder = openFolder
        if (folder == null) uiState.items
        else uiState.items.filter { it.category == folder }
    }
    val selectedItems = remember(uiState.items, selectedItemIds) {
        uiState.items.filter { it.id in selectedItemIds }
    }

    val exitFolder = {
        openFolder = null
        isSelectionMode = false
        selectedItemIds = emptySet()
        onSelectCategory(VaultCategory.ALL)
    }

    BackHandler(enabled = isSelectionMode || openFolder != null) {
        if (isSelectionMode) {
            isSelectionMode = false
            selectedItemIds = emptySet()
        } else {
            exitFolder()
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "header") {
            if (isSelectionMode) {
                val allVisibleSelected = filteredItems.isNotEmpty() &&
                    filteredItems.all { it.id in selectedItemIds }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_selection_bar")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    ) {
                        IconButton(
                            onClick = {
                                isSelectionMode = false
                                selectedItemIds = emptySet()
                            },
                            modifier = Modifier.testTag("vault_selection_close_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Cancel selection")
                        }
                        Text(
                            text = "${selectedItems.size} selected",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                selectedItemIds = if (allVisibleSelected) {
                                    emptySet()
                                } else {
                                    filteredItems.map { it.id }.toSet()
                                }
                            },
                            modifier = Modifier.testTag("vault_selection_select_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SelectAll,
                                contentDescription = if (allVisibleSelected) "Deselect all" else "Select all"
                            )
                        }
                        IconButton(
                            onClick = {
                                if (selectedItems.isNotEmpty()) {
                                    val targets = selectedItems
                                    isSelectionMode = false
                                    selectedItemIds = emptySet()
                                    onShareItems(targets)
                                }
                            },
                            enabled = selectedItems.isNotEmpty() && !uiState.isBusy,
                            modifier = Modifier.testTag("vault_selection_share_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = "Share selected files"
                            )
                        }
                        IconButton(
                            onClick = {
                                if (selectedItems.isNotEmpty()) {
                                    showBulkDeleteDialog = true
                                }
                            },
                            enabled = selectedItems.isNotEmpty() && !uiState.isBusy,
                            modifier = Modifier.testTag("vault_selection_delete_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = "Delete selected files",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Private Vault", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "${uiState.storageLocationLabel.ifBlank { "Auto App-Data Partition" }} • AES-256",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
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

        // Compact Import Row (Gallery + Import Files — zero tall card)
        item(key = "unified_import_section") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_unified_import_section")
            ) {
                FilledTonalButton(
                    onClick = onPickGalleryMedia,
                    enabled = !uiState.isBusy,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("vault_import_gallery_tile")
                ) {
                    Icon(
                        imageVector = Icons.Filled.PhotoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Gallery",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FilledTonalButton(
                    onClick = onPickDocuments,
                    enabled = !uiState.isBusy,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("vault_import_documents_tile")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Description,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Import Files",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .accessibleLiveRegion()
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .accessibleLiveRegion()
                ) {
                    Text(
                        text = uiState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        // Folder Root vs Inside-Folder Files View
        val activeFolder = openFolder
        if (activeFolder == null) {
            item(key = "vault_folders_heading") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Folders",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val totalFiles = uiState.items.size
                    Text(
                        text = "$totalFiles ${if (totalFiles == 1) "file" else "files"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            items(folderCategories, key = { "vault_folder_${it.name}" }) { cat ->
                val folderFiles = uiState.items.filter { it.category == cat }
                val count = folderFiles.size
                val totalBytes = folderFiles.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                val subtitle = if (count == 0) {
                    "Empty folder"
                } else {
                    val unit = if (count == 1) "file" else "files"
                    "$count $unit • ${formatFileSize(totalBytes)}"
                }
                VaultFolderCard(
                    category = cat,
                    subtitle = subtitle,
                    onClick = {
                        onSelectCategory(cat)
                        openFolder = cat
                    }
                )
            }
        } else {
            item(key = "vault_folder_breadcrumb") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_folder_breadcrumb")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        IconButton(
                            onClick = exitFolder,
                            modifier = Modifier.testTag("vault_folder_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to Vault Folders"
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = activeFolder.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val count = filteredItems.size
                        Text(
                            text = "$count ${if (count == 1) "file" else "files"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 10.dp)
                        )
                    }
                }
            }

            if (filteredItems.isEmpty()) {
                item(key = "empty_vault_folder") {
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
                                imageVector = Icons.Filled.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "No ${activeFolder.label.lowercase()} files yet",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Use Gallery, All Files, or System Folder above to encrypt items into this folder.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                items(filteredItems, key = { it.id }) { item ->
                    val isSelected = item.id in selectedItemIds
                    val toggleSelection = {
                        isSelectionMode = true
                        selectedItemIds = if (isSelected) {
                            val next = selectedItemIds - item.id
                            if (next.isEmpty()) isSelectionMode = false
                            next
                        } else {
                            selectedItemIds + item.id
                        }
                    }
                    VaultFileCard(
                        item = item,
                        isSelected = isSelected,
                        isSelectionMode = isSelectionMode,
                        onOpen = {
                            if (isSelectionMode) toggleSelection() else onOpenItem(item)
                        },
                        onLongPress = toggleSelection,
                        onShare = { onShareItems(listOf(item)) },
                        onRename = { renamingItem = item },
                        onDownload = { onDownloadItem(item) }
                    )
                }
            }
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(20.dp))
        }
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

    renamingItem?.let { item ->
        var newNameInput by remember(item.id) { mutableStateOf(item.originalName) }
        AlertDialog(
            onDismissRequest = { renamingItem = null },
            title = { Text("Rename File") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter a new display name for this encrypted file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = newNameInput,
                        onValueChange = { newNameInput = it },
                        label = { Text("File name") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_rename_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = newNameInput.trim()
                        if (trimmed.isNotBlank()) {
                            onRenameItem(item, trimmed)
                            renamingItem = null
                        }
                    },
                    enabled = newNameInput.trim().isNotBlank(),
                    modifier = Modifier.testTag("vault_rename_confirm_button")
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingItem = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showBulkDeleteDialog && selectedItems.isNotEmpty()) {
        val count = selectedItems.size
        AlertDialog(
            onDismissRequest = { showBulkDeleteDialog = false },
            title = { Text(if (count == 1) "Delete encrypted file?" else "Delete $count encrypted files?") },
            text = {
                Text(
                    if (count == 1) {
                        "Permanently erase \"${selectedItems.first().originalName}\" from your private storage?"
                    } else {
                        "Permanently erase $count selected files from your private storage?"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targets = selectedItems
                        showBulkDeleteDialog = false
                        isSelectionMode = false
                        selectedItemIds = emptySet()
                        onDeleteItems(targets)
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultFileCard(
    item: VaultFileItem,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onShare: () -> Unit,
    onRename: () -> Unit,
    onDownload: () -> Unit
) {
    val icon = when (item.category) {
        VaultCategory.IMAGES -> Icons.Filled.Image
        VaultCategory.VIDEOS -> Icons.Filled.VideoFile
        VaultCategory.AUDIO -> Icons.Filled.AudioFile
        else -> Icons.Filled.Description
    }
    val sizeLabel = formatFileSize(item.sizeBytes)
    var actionsMenuExpanded by remember(item.id) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .semantics {
                contentDescription = AccessibilityDescriptions.vaultFileSummary(item, isSelected)
            }
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onLongPress
            )
            .testTag("vault_file_card_${item.id}")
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
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.primaryContainer
                    )
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Filled.Check else icon,
                    contentDescription = if (isSelected) "Selected" else item.category.label,
                    tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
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
                    text = "${item.category.label.uppercase()} • $sizeLabel • Open in Media",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isSelectionMode) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent
                        )
                        .border(
                            width = 1.5.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            shape = CircleShape
                        )
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = "Selected",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            } else {
                Box {
                    IconButton(
                        onClick = { actionsMenuExpanded = true },
                        modifier = Modifier.testTag("vault_item_menu_${item.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "File options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DropdownMenu(
                        expanded = actionsMenuExpanded,
                        onDismissRequest = { actionsMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Share") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Share,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                actionsMenuExpanded = false
                                onShare()
                            },
                            modifier = Modifier.testTag("vault_share_${item.id}")
                        )
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.DriveFileRenameOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            },
                            onClick = {
                                actionsMenuExpanded = false
                                onRename()
                            },
                            modifier = Modifier.testTag("vault_rename_${item.id}")
                        )
                        DropdownMenuItem(
                            text = { Text("Download") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                actionsMenuExpanded = false
                                onDownload()
                            },
                            modifier = Modifier.testTag("vault_download_${item.id}")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultFolderCard(
    category: VaultCategory,
    subtitle: String,
    onClick: () -> Unit
) {
    val accent = when (category) {
        VaultCategory.IMAGES -> AccentIndigo
        VaultCategory.VIDEOS -> AccentCoral
        VaultCategory.AUDIO -> AccentTeal
        VaultCategory.DOCUMENTS -> AccentAmber
        VaultCategory.ALL -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("vault_folder_${category.name.lowercase()}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = 0.14f))
            ) {
                Icon(
                    imageVector = Icons.Filled.Folder,
                    contentDescription = "${category.label} folder",
                    tint = accent,
                    modifier = Modifier.size(26.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open ${category.label} folder",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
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

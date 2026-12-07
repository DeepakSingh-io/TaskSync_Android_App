package com.example.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.example.media.LocalMediaItem
import com.example.media.MediaCategory
import com.example.media.MediaFileKind
import com.example.media.MediaFormatClassifier
import com.example.media.MediaRepository
import com.example.media.MediaUiState
import com.example.media.MediaViewModel
import com.example.ui.theme.AccentAmber
import com.example.ui.theme.AccentCoral
import com.example.ui.theme.AccentIndigo
import com.example.ui.theme.AccentTeal
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep

@Composable
fun MediaScreen(
    uiState: MediaUiState,
    viewModel: MediaViewModel,
    onFeedback: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Automatically refresh device media & documents whenever returning to the screen
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshLibrary(silent = true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.statusMessage) {
        uiState.statusMessage?.let { msg ->
            onFeedback(msg)
            viewModel.consumeStatusMessage()
        }
    }

    val allFilesSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshLibrary()
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onFeedback("Full file access granted")
        } else {
            onFeedback("File access permission was declined")
        }
        viewModel.refreshLibrary()
    }

    val requestFullFileAccess: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            AppLockGuard.beginExternalFlow()
            allFilesSettingsLauncher.launch(MediaRepository.buildAllFilesPermissionIntent(context))
        } else {
            legacyStoragePermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    val openProgramFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.onProgramFolderPicked(treeUri)
        }
    }

    val openProgramFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.onProgramFilePicked(uri)
        }
    }

    var pendingExportRecording by remember { mutableStateOf<LocalMediaItem?>(null) }
    var pendingDeleteRecording by remember { mutableStateOf<LocalMediaItem?>(null) }

    val exportCallRecordingLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/wav")
    ) { destUri ->
        val item = pendingExportRecording
        pendingExportRecording = null
        if (item != null && destUri != null) {
            viewModel.exportCallRecording(item, destUri)
        }
    }

    val launchExternalApp: (LocalMediaItem) -> Unit = { item ->
        viewModel.buildExternalOpenIntent(item) { result ->
            result
                .onSuccess { intent ->
                    try {
                        AppLockGuard.beginExternalFlow()
                        context.startActivity(Intent.createChooser(intent, "Open ${item.displayName}"))
                    } catch (_: ActivityNotFoundException) {
                        onFeedback("No installed app found to open ${item.extension.uppercase()} files.")
                    } catch (e: Exception) {
                        onFeedback(e.localizedMessage ?: "Couldn't open external app.")
                    }
                }
                .onFailure { err ->
                    onFeedback(err.localizedMessage ?: "Couldn't prepare file for external viewer.")
                }
        }
    }

    val activeItem = uiState.activeItem
    if (activeItem != null) {
        when (activeItem.kind) {
            MediaFileKind.AUDIO, MediaFileKind.VIDEO -> {
                val playlist = uiState.items.filter { it.kind == activeItem.kind }
                MediaPlayerScreen(
                    item = activeItem,
                    playlist = playlist,
                    onSelectTrack = viewModel::openItem,
                    onBack = viewModel::closeViewer,
                    modifier = modifier
                )
            }

            MediaFileKind.IMAGE -> {
                InAppImageViewerScreen(
                    item = activeItem,
                    onBack = viewModel::closeViewer,
                    modifier = modifier
                )
            }

            MediaFileKind.PDF, MediaFileKind.TEXT, MediaFileKind.EXTERNAL_DOC -> {
                DocumentViewerScreen(
                    item = activeItem,
                    onLoadText = viewModel::readTextDocument,
                    onOpenPdfDescriptor = viewModel::openPdfFileDescriptor,
                    onOpenExternalApp = launchExternalApp,
                    onBack = viewModel::closeViewer,
                    modifier = modifier
                )
            }
        }
        return
    }

    var openFolder by remember { mutableStateOf<MediaCategory?>(null) }
    val folderCategories = remember {
        MediaCategory.entries.filter { it != MediaCategory.ALL }
    }
    val filteredItems = remember(uiState.items, openFolder, uiState.searchQuery) {
        val query = uiState.searchQuery.trim().lowercase()
        uiState.items.filter { item ->
            val matchesFolder = when (val folder = openFolder) {
                null -> true
                else -> item.category == folder
            }
            val matchesQuery = query.isEmpty() ||
                item.displayName.lowercase().contains(query) ||
                item.extension.contains(query)
            matchesFolder && matchesQuery
        }
    }

    val exitCurrentFolder = {
        openFolder = null
        viewModel.selectCategory(MediaCategory.ALL)
        if (uiState.searchQuery.isNotBlank()) {
            viewModel.updateSearchQuery("")
        }
    }

    BackHandler(enabled = onBack != null || openFolder != null) {
        if (openFolder != null) {
            exitCurrentFolder()
        } else {
            onBack?.invoke()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 780.dp)
                .align(Alignment.TopCenter)
        ) {
            // Header
            item(key = "media_header") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (openFolder != null || onBack != null) {
                        IconButton(
                            onClick = {
                                if (openFolder != null) {
                                    exitCurrentFolder()
                                } else {
                                    onBack?.invoke()
                                }
                            },
                            modifier = Modifier.testTag("media_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = if (openFolder != null) "Back to Media Folders" else "Back to Settings"
                            )
                        }
                    }
                    Text(
                        text = openFolder?.label ?: "Media",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Full Device File Access Permission Card (single permission for ALL audio, videos, photos & documents)
            if (!uiState.hasFullFilePermission) {
                item(key = "media_permission_banner") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color.Transparent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(18.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PermMedia,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp)
                                )
                                Text(
                                    text = "All Files Permission",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                            Text(
                                text = "Allow full device file access once to load all audio, videos, photos, and every document type automatically—no need to pick individual folders.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1)
                            )
                            Button(
                                onClick = requestFullFileAccess,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("media_grant_all_files_button")
                            ) {
                                Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Grant Full File Permission")
                            }
                        }
                    }
                }
            } else {
                item(key = "media_system_access_active_strip") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Full File Access Active",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "All audio, videos, photos & documents across device storage",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Search Bar
            item(key = "media_search_bar") {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = viewModel::updateSearchQuery,
                    placeholder = { Text("Search media and documents") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (uiState.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("media_search_input")
                )
            }

            // Folder Root vs Inside-Folder Files View
            val activeFolder = openFolder
            val isSearchingRoot = activeFolder == null && uiState.searchQuery.isNotBlank()

            if (activeFolder == null && !isSearchingRoot) {
                item(key = "media_folders_heading") {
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
                        Text(
                            text = "${folderCategories.size} folders",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                items(folderCategories, key = { "folder_${it.name}" }) { category ->
                    val folderItems = uiState.items.filter { it.category == category }
                    val fileCount = folderItems.size
                    val totalBytes = folderItems.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                    val subtitle = when {
                        category == MediaCategory.PROGRAMS && !uiState.hasProgramPermission ->
                            "Protected folder • Tap to grant access"
                        fileCount == 0 ->
                            "Empty folder"
                        else -> {
                            val unit = if (fileCount == 1) "file" else "files"
                            "$fileCount $unit • ${MediaFormatClassifier.formatFileSize(totalBytes)}"
                        }
                    }
                    MediaFolderCard(
                        category = category,
                        subtitle = subtitle,
                        onClick = {
                            viewModel.selectCategory(category)
                            openFolder = category
                        }
                    )
                }
            } else {
                // Inside a Folder (or showing Search results across files)
                if (activeFolder != null) {
                    item(key = "media_folder_breadcrumb") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("media_folder_breadcrumb")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = activeFolder.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val count = filteredItems.size
                                Text(
                                    text = "$count ${if (count == 1) "file" else "files"}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (activeFolder == MediaCategory.PROGRAMS && uiState.hasProgramPermission) {
                    item(key = "media_programs_granted_controls") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Code,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "Special Programs File Permission Active",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = viewModel::revokeProgramPermission,
                                        modifier = Modifier.testTag("media_revoke_programs_permission_button")
                                    ) {
                                        Text("Revoke")
                                    }
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    FilledTonalButton(
                                        onClick = {
                                            AppLockGuard.beginExternalFlow()
                                            openProgramFolderLauncher.launch(null)
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("media_add_programs_folder_button")
                                    ) {
                                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Add Folder")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            AppLockGuard.beginExternalFlow()
                                            openProgramFileLauncher.launch(arrayOf("*/*"))
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("media_add_program_file_button")
                                    ) {
                                        Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Pick Program File")
                                    }
                                }
                            }
                        }
                    }
                }

                if (activeFolder == MediaCategory.PROGRAMS && !uiState.hasProgramPermission) {
                    item(key = "media_programs_special_permission_gate") {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
                                .testTag("media_programs_permission_gate_card")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(20.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Code,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Programs Special File Permission",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                        Text(
                                            text = "Isolated from Documents for security & clarity",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF94A3B8)
                                        )
                                    }
                                }
                                Text(
                                    text = "Program, source code, script, and config files (.kt, .java, .py, .js, .ts, .html, .json, .xml, .sh, .sql, .gradle, etc.) are hidden from regular Documents. Grant special folder or file access below to inspect them here.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFCBD5E1)
                                )
                                Button(
                                    onClick = {
                                        AppLockGuard.beginExternalFlow()
                                        openProgramFolderLauncher.launch(null)
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("media_grant_programs_folder_button")
                                ) {
                                    Icon(Icons.Filled.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Grant Programs Folder Permission")
                                }
                                OutlinedButton(
                                    onClick = {
                                        AppLockGuard.beginExternalFlow()
                                        openProgramFileLauncher.launch(arrayOf("*/*"))
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(46.dp)
                                        .testTag("media_grant_programs_file_button")
                                ) {
                                    Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Pick a Single Program File")
                                }
                            }
                        }
                    }
                } else if (uiState.isLoading) {
                    item(key = "media_loading") {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp)
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (filteredItems.isEmpty()) {
                    item(key = "media_empty_state") {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(28.dp)
                            ) {
                                Icon(
                                    imageVector = if (activeFolder == MediaCategory.PROGRAMS) {
                                        Icons.Filled.Code
                                    } else {
                                        Icons.Filled.FolderOpen
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = if (uiState.searchQuery.isNotBlank()) {
                                        "No matching files"
                                    } else {
                                        "No ${activeFolder?.label?.lowercase() ?: "media"} files in this folder"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = when (activeFolder) {
                                        MediaCategory.CALL_RECORDINGS ->
                                            "Record an active voice call and your saved call audio recordings will appear here."
                                        MediaCategory.PROGRAMS ->
                                            "Tap Add Folder or Pick Program File above to view code, scripts, JSON, XML, and config files."
                                        else ->
                                            "Grant your Documents, Downloads, or media folder above to load all ${activeFolder?.label?.lowercase() ?: "files"} here automatically."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(filteredItems, key = { it.id }) { item ->
                        MediaItemCard(
                            item = item,
                            onOpen = { viewModel.openItem(item) },
                            onRemovePicked = if (item.isPickedManually) {
                                { viewModel.removePickedItem(item) }
                            } else null,
                            onExportCallRecording = if (item.isCallRecording) {
                                {
                                    AppLockGuard.beginExternalFlow()
                                    pendingExportRecording = item
                                    val safeName = item.displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                    exportCallRecordingLauncher.launch("$safeName.wav")
                                }
                            } else null,
                            onDeleteCallRecording = if (item.isCallRecording) {
                                { pendingDeleteRecording = item }
                            } else null
                        )
                    }
                }
            }

            item(key = "media_bottom_spacer") {
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    pendingDeleteRecording?.let { rec ->
        AlertDialog(
            onDismissRequest = { pendingDeleteRecording = null },
            title = { Text("Delete Call Recording?") },
            text = { Text("Permanently remove \"${rec.displayName}\" from this device?") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteCallRecording(rec)
                        pendingDeleteRecording = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRecording = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun MediaItemCard(
    item: LocalMediaItem,
    onOpen: () -> Unit,
    onRemovePicked: (() -> Unit)?,
    onExportCallRecording: (() -> Unit)? = null,
    onDeleteCallRecording: (() -> Unit)? = null
) {
    val (icon, tintColor) = when {
        item.isCallRecording -> Icons.Filled.Mic to AccentCoral
        item.category == MediaCategory.PROGRAMS -> Icons.Filled.Code to AccentIndigo
        item.kind == MediaFileKind.AUDIO -> Icons.Filled.AudioFile to AccentTeal
        item.kind == MediaFileKind.VIDEO -> Icons.Filled.VideoFile to AccentIndigo
        item.kind == MediaFileKind.IMAGE -> Icons.Filled.Image to AccentTeal
        item.kind == MediaFileKind.PDF -> Icons.Filled.PictureAsPdf to AccentCoral
        item.kind == MediaFileKind.TEXT -> Icons.Filled.TextSnippet to AccentAmber
        else -> Icons.Filled.Description to MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .testTag("media_item_card_${item.id}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(tintColor.copy(alpha = 0.14f))
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = item.category.label,
                    tint = tintColor,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                val meta = buildList {
                    if (item.isCallRecording) add("Call Recording")
                    if (item.extension.isNotBlank()) add(item.extension.uppercase())
                    if (item.durationMillis > 0L) add(MediaFormatClassifier.formatDuration(item.durationMillis))
                    if (item.sizeBytes > 0L) add(MediaFormatClassifier.formatFileSize(item.sizeBytes))
                    if (item.isPickedManually) add("Picked")
                }.joinToString(" • ")
                Text(
                    text = meta.ifBlank { item.category.label },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (item.kind == MediaFileKind.AUDIO || item.kind == MediaFileKind.VIDEO) {
                IconButton(onClick = onOpen) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = "Play ${item.displayName}",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (onExportCallRecording != null) {
                IconButton(
                    onClick = onExportCallRecording,
                    modifier = Modifier.testTag("media_export_recording_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = "Save call recording",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (onDeleteCallRecording != null) {
                IconButton(
                    onClick = onDeleteCallRecording,
                    modifier = Modifier.testTag("media_delete_recording_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Delete call recording",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (onRemovePicked != null) {
                IconButton(onClick = onRemovePicked) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Remove from recents",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun InAppImageViewerScreen(
    item: LocalMediaItem,
    onBack: () -> Unit,
    onShare: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }

    var scale by remember(item.uri) { mutableFloatStateOf(1f) }
    var offsetX by remember(item.uri) { mutableFloatStateOf(0f) }
    var offsetY by remember(item.uri) { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(item.uri) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val next = (scale * zoom).coerceIn(1f, 4f)
                        scale = next
                        if (next > 1f) {
                            val maxX = (size.width * (next - 1f)) / 2f
                            val maxY = (size.height * (next - 1f)) / 2f
                            offsetX = (offsetX + pan.x).coerceIn(-maxX, maxX)
                            offsetY = (offsetY + pan.y).coerceIn(-maxY, maxY)
                        } else {
                            offsetX = 0f
                            offsetY = 0f
                        }
                    }
                }
        ) {
            AsyncImage(
                model = item.uri,
                contentDescription = item.displayName,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    }
            )
        }

        // Top Bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.65f))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .align(Alignment.TopCenter)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("in_app_image_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(item.extension.uppercase().ifBlank { "IMAGE" })
                        if (item.sizeBytes > 0L) {
                            append(" • ${MediaFormatClassifier.formatFileSize(item.sizeBytes)}")
                        }
                    },
                    color = Color.White.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.labelSmall
                )
            }
            if (onShare != null) {
                IconButton(
                    onClick = onShare,
                    modifier = Modifier.testTag("in_app_image_share_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = "Share image",
                        tint = Color.White
                    )
                }
            }
        }

        // Bottom Description strip
        Surface(
            color = Color.Black.copy(alpha = 0.6f),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .align(Alignment.BottomCenter)
        ) {
            Text(
                text = "Pinch to zoom • ${item.displayName}",
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
private fun MediaFolderCard(
    category: MediaCategory,
    subtitle: String,
    onClick: () -> Unit
) {
    val accent = when (category) {
        MediaCategory.IMAGES -> AccentIndigo
        MediaCategory.AUDIO -> AccentTeal
        MediaCategory.VIDEO -> AccentCoral
        MediaCategory.DOCUMENTS -> AccentAmber
        MediaCategory.PROGRAMS -> AccentIndigo
        MediaCategory.CALL_RECORDINGS -> MaterialTheme.colorScheme.primary
        MediaCategory.ALL -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("media_folder_${category.name.lowercase()}")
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

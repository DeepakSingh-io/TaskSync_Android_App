package com.example.media

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MediaUiState(
    val items: List<LocalMediaItem> = emptyList(),
    val selectedCategory: MediaCategory = MediaCategory.ALL,
    val searchQuery: String = "",
    val isLoading: Boolean = true,
    val hasMediaPermission: Boolean = false,
    val hasFullFilePermission: Boolean = false,
    val hasSystemFolderPermission: Boolean = false,
    val linkedFolderCount: Int = 0,
    val hasProgramPermission: Boolean = false,
    val permissionRequestedOnce: Boolean = false,
    val activeItem: LocalMediaItem? = null,
    val statusMessage: String? = null
) {
    val filteredItems: List<LocalMediaItem>
        get() {
            val query = searchQuery.trim().lowercase()
            return items.filter { item ->
                val matchesCat = when (selectedCategory) {
                    MediaCategory.ALL -> item.category != MediaCategory.PROGRAMS
                    else -> item.category == selectedCategory
                }
                val matchesQuery = query.isEmpty() ||
                    item.displayName.lowercase().contains(query) ||
                    item.extension.contains(query)
                matchesCat && matchesQuery
            }
        }

    fun countFor(category: MediaCategory): Int {
        return when (category) {
            MediaCategory.ALL -> items.count { it.category != MediaCategory.PROGRAMS }
            else -> items.count { it.category == category }
        }
    }
}

class MediaViewModel(
    private val appContext: Context,
    private val repository: MediaRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        MediaUiState(
            hasMediaPermission = MediaRepository.hasAnyMediaPermission(appContext),
            hasFullFilePermission = MediaRepository.hasFullFilePermission(appContext),
            hasSystemFolderPermission = repository.hasLinkedDocumentFolders(),
            linkedFolderCount = repository.linkedDocumentFolderCount(),
            hasProgramPermission = repository.hasProgramFilePermission()
        )
    )
    val uiState: StateFlow<MediaUiState> = _uiState.asStateFlow()

    private var autoRefreshJob: Job? = null

    private val mediaStoreObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scheduleSilentAutoRefresh()
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            scheduleSilentAutoRefresh()
        }
    }

    init {
        registerMediaStoreObservers()
        refreshLibrary()
    }

    private fun registerMediaStoreObservers() {
        val resolver = appContext.contentResolver
        val uris = buildList {
            add(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Files.getContentUri("external"))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
            }
        }
        uris.forEach { uri ->
            runCatching {
                resolver.registerContentObserver(uri, true, mediaStoreObserver)
            }
        }
    }

    private fun scheduleSilentAutoRefresh() {
        autoRefreshJob?.cancel()
        autoRefreshJob = viewModelScope.launch {
            delay(350L)
            refreshLibrary(silent = true)
        }
    }

    override fun onCleared() {
        autoRefreshJob?.cancel()
        runCatching {
            appContext.contentResolver.unregisterContentObserver(mediaStoreObserver)
        }
        super.onCleared()
    }

    fun refreshLibrary(silent: Boolean = false) {
        viewModelScope.launch {
            val permitted = MediaRepository.hasAnyMediaPermission(appContext)
            val fullFilePermitted = MediaRepository.hasFullFilePermission(appContext)
            val systemFolderPermitted = repository.hasLinkedDocumentFolders()
            val folderCount = repository.linkedDocumentFolderCount()
            val programPermitted = repository.hasProgramFilePermission()
            if (!silent) {
                _uiState.update {
                    it.copy(
                        isLoading = true,
                        hasMediaPermission = permitted,
                        hasFullFilePermission = fullFilePermitted,
                        hasSystemFolderPermission = systemFolderPermitted,
                        linkedFolderCount = folderCount,
                        hasProgramPermission = programPermitted
                    )
                }
            }
            val loaded = repository.loadLibrary()
            _uiState.update {
                it.copy(
                    items = loaded,
                    isLoading = false,
                    hasMediaPermission = permitted,
                    hasFullFilePermission = MediaRepository.hasFullFilePermission(appContext),
                    hasSystemFolderPermission = repository.hasLinkedDocumentFolders(),
                    linkedFolderCount = repository.linkedDocumentFolderCount(),
                    hasProgramPermission = repository.hasProgramFilePermission()
                )
            }
        }
    }

    fun onPermissionsResult(results: Map<String, Boolean>) {
        val grantedAny = results.values.any { it } || MediaRepository.hasAnyMediaPermission(appContext)
        _uiState.update {
            it.copy(
                hasMediaPermission = grantedAny,
                permissionRequestedOnce = true,
                statusMessage = if (!grantedAny) {
                    "Media & documents permission declined. You can still open any file using Open File."
                } else {
                    null
                }
            )
        }
        refreshLibrary()
    }

    fun selectCategory(category: MediaCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun onDocumentPicked(uri: Uri) {
        viewModelScope.launch {
            repository.registerPickedUri(uri)
                .onSuccess { item ->
                    val loaded = repository.loadLibrary()
                    _uiState.update {
                        it.copy(
                            items = loaded,
                            activeItem = item,
                            statusMessage = "Opened ${item.displayName}"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusMessage = err.localizedMessage ?: "Couldn't open selected file")
                    }
                }
        }
    }

    fun onSystemFolderPicked(treeUri: Uri) {
        viewModelScope.launch {
            repository.registerDocumentFolder(treeUri)
                .onSuccess { count ->
                    val loaded = repository.loadLibrary()
                    _uiState.update {
                        it.copy(
                            items = loaded,
                            hasSystemFolderPermission = repository.hasLinkedDocumentFolders(),
                            linkedFolderCount = repository.linkedDocumentFolderCount(),
                            hasProgramPermission = repository.hasProgramFilePermission(),
                            statusMessage = if (count > 0) {
                                "System file access granted — indexed $count file(s)"
                            } else {
                                "System folder linked — add files there to browse them here"
                            }
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusMessage = err.localizedMessage ?: "Couldn't grant system folder access")
                    }
                }
        }
    }

    fun onProgramFolderPicked(treeUri: Uri) {
        viewModelScope.launch {
            repository.registerProgramFolder(treeUri)
                .onSuccess { count ->
                    val loaded = repository.loadLibrary()
                    _uiState.update {
                        it.copy(
                            items = loaded,
                            hasProgramPermission = repository.hasProgramFilePermission(),
                            selectedCategory = MediaCategory.PROGRAMS,
                            statusMessage = if (count > 0) {
                                "Programs permission granted — found $count program/code file(s)"
                            } else {
                                "Programs folder granted — no supported program files found inside"
                            }
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusMessage = err.localizedMessage ?: "Couldn't grant programs folder permission")
                    }
                }
        }
    }

    fun onProgramFilePicked(uri: Uri) {
        viewModelScope.launch {
            repository.registerProgramFile(uri)
                .onSuccess { item ->
                    val loaded = repository.loadLibrary()
                    _uiState.update {
                        it.copy(
                            items = loaded,
                            hasProgramPermission = repository.hasProgramFilePermission(),
                            selectedCategory = MediaCategory.PROGRAMS,
                            activeItem = item,
                            statusMessage = "Opened program file: ${item.displayName}"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusMessage = err.localizedMessage ?: "Couldn't open program file")
                    }
                }
        }
    }

    fun revokeProgramPermission() {
        viewModelScope.launch {
            repository.revokeProgramFilePermission()
            val loaded = repository.loadLibrary()
            _uiState.update {
                it.copy(
                    items = loaded,
                    hasProgramPermission = false,
                    statusMessage = "Programs special file permission revoked"
                )
            }
        }
    }

    fun removePickedItem(item: LocalMediaItem) {
        if (!item.isPickedManually) return
        viewModelScope.launch {
            repository.removePickedUri(item.uri)
            val loaded = repository.loadLibrary()
            _uiState.update {
                it.copy(
                    items = loaded,
                    hasProgramPermission = repository.hasProgramFilePermission(),
                    statusMessage = "Removed ${item.displayName} from recents"
                )
            }
        }
    }

    fun deleteCallRecording(item: LocalMediaItem) {
        val path = item.sourceFilePath ?: return
        viewModelScope.launch {
            val deleted = repository.deleteCallRecording(path)
            val loaded = repository.loadLibrary()
            _uiState.update { state ->
                state.copy(
                    items = loaded,
                    activeItem = if (state.activeItem?.id == item.id) null else state.activeItem,
                    statusMessage = if (deleted) "Deleted call recording" else "Could not delete call recording"
                )
            }
        }
    }

    fun exportCallRecording(item: LocalMediaItem, destUri: Uri) {
        val path = item.sourceFilePath ?: return
        viewModelScope.launch {
            repository.exportCallRecording(path, destUri)
                .onSuccess {
                    _uiState.update { it.copy(statusMessage = "Saved recording: ${item.displayName}") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(statusMessage = err.localizedMessage ?: "Couldn't export recording") }
                }
        }
    }

    fun openItem(item: LocalMediaItem) {
        _uiState.update { it.copy(activeItem = item) }
    }

    fun openIncomingUri(uri: Uri) {
        onDocumentPicked(uri)
    }

    fun closeViewer() {
        _uiState.update { it.copy(activeItem = null) }
    }

    fun buildExternalOpenIntent(item: LocalMediaItem, onReady: (Result<Intent>) -> Unit) {
        viewModelScope.launch {
            onReady(repository.buildExternalOpenIntent(item))
        }
    }

    suspend fun readTextDocument(uri: Uri, prettyJson: Boolean): Result<String> {
        return repository.readTextDocument(uri, prettyJson)
    }

    suspend fun openPdfFileDescriptor(item: LocalMediaItem) = repository.openPdfFileDescriptor(item)

    fun showMessage(msg: String) {
        _uiState.update { it.copy(statusMessage = msg) }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }
}

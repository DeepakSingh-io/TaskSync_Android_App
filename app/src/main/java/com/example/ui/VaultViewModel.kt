package com.example.ui

import android.net.Uri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.security.SecurityHardeningHelper
import com.example.vault.SafVaultFileManager
import com.example.vault.UnlockResult
import com.example.vault.VaultCategory
import com.example.vault.VaultCloudConfigRepository
import com.example.vault.VaultCryptoManager
import com.example.vault.VaultFileItem
import com.example.vault.VaultStorageMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class VaultUiState(
    val storageMode: VaultStorageMode = VaultStorageMode.UNCONFIGURED,
    val storageLocationLabel: String = "",
    val isPasswordConfigured: Boolean = false,
    val isUnlocked: Boolean = false,
    val hasRecoveryKey: Boolean = false,
    val newlyGeneratedRecoveryKey: String? = null,
    val items: List<VaultFileItem> = emptyList(),
    val selectedCategory: VaultCategory = VaultCategory.ALL,
    val isBusy: Boolean = false,
    val busyMessage: String? = null,
    val lockoutRemainingSec: Long = 0L,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val previewImage: Pair<VaultFileItem, File>? = null,
    val activeMediaItem: Pair<VaultFileItem, File>? = null,
    val integrityWarning: String? = null
) {
    val isStorageConfigured: Boolean
        get() = storageMode != VaultStorageMode.UNCONFIGURED
}

class VaultViewModel(
    private val cryptoManager: VaultCryptoManager,
    private val fileManager: SafVaultFileManager,
    private val cloudConfigRepository: VaultCloudConfigRepository,
    private val currentUserId: String
) : ViewModel(), DefaultLifecycleObserver {

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<VaultUiState> = _uiState.asStateFlow()

    private var inactivityJob: Job? = null
    private var lockoutJob: Job? = null

    /**
     * Grace window while Android's system file picker / photo picker / external media player
     * temporarily puts our Activity into ON_STOP. Prevents locking out the user mid-import!
     */
    @Volatile
    private var externalPickerDeadlineMillis: Long = 0L

    init {
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        startLockoutTickerIfNeeded()
        syncVaultConfigWithCloud()
    }

    /**
     * If the user already created a vault PIN/Access Key on this account (even before an uninstall),
     * restore the zero-knowledge wrapped key blobs automatically so they are NEVER asked to create
     * a new PIN again — they simply unlock with their existing PIN/Access Key.
     */
    private fun syncVaultConfigWithCloud() {
        viewModelScope.launch {
            if (!cryptoManager.isVaultInitialized()) {
                cloudConfigRepository.fetchVaultConfig(currentUserId)
                    .onSuccess { backup ->
                        if (backup != null) {
                            cryptoManager.importCloudBackup(backup)
                            _uiState.update { state ->
                                state.copy(
                                    isPasswordConfigured = true,
                                    hasRecoveryKey = cryptoManager.hasRecoveryKey(),
                                    statusMessage = "Existing account Access Key synced — enter your PIN to unlock"
                                )
                            }
                        }
                    }
            } else {
                val localBackup = cryptoManager.exportCloudBackup()
                if (localBackup != null) {
                    val cloudExisting = cloudConfigRepository.fetchVaultConfig(currentUserId).getOrNull()
                    if (cloudExisting == null) {
                        cloudConfigRepository.saveVaultConfig(currentUserId, localBackup)
                    }
                }
            }
        }
    }

    private fun pushVaultBackupToCloud() {
        val backup = cryptoManager.exportCloudBackup() ?: return
        viewModelScope.launch {
            cloudConfigRepository.saveVaultConfig(currentUserId, backup)
        }
    }

    private fun buildInitialState(): VaultUiState {
        // Auto-detect any existing granted storage folder or app-private storage automatically
        val detectedMode = fileManager.autoDetectStorageLocation()
        val locationLabel = fileManager.getStorageLocationLabel(detectedMode)
        val passwordReady = cryptoManager.isVaultInitialized()
        return VaultUiState(
            storageMode = detectedMode,
            storageLocationLabel = locationLabel,
            isPasswordConfigured = passwordReady,
            isUnlocked = cryptoManager.isUnlocked(),
            hasRecoveryKey = cryptoManager.hasRecoveryKey(),
            lockoutRemainingSec = (cryptoManager.getLockoutRemainingMillis() + 999L) / 1000L,
            integrityWarning = SecurityHardeningHelper.checkDeviceIntegrityWarning()
        )
    }

    fun configurePersistentFolder(treeUri: Uri) {
        endExternalPickerSession()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Setting up TaskSyncData storage folder…",
                    errorMessage = null
                )
            }
            fileManager.configurePersistentFolder(treeUri)
                .onSuccess { existingCount ->
                    val label = fileManager.getStorageLocationLabel(VaultStorageMode.PERSISTENT_FOLDER)
                    val msg = if (existingCount > 0) {
                        "Auto-detected $existingCount existing encrypted file(s) in $label"
                    } else {
                        "Storage folder configured ($label) — auto-detected on future launches"
                    }
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            storageMode = VaultStorageMode.PERSISTENT_FOLDER,
                            storageLocationLabel = label,
                            statusMessage = msg
                        )
                    }
                    if (_uiState.value.isUnlocked) {
                        refreshItems()
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Couldn't configure storage folder"
                        )
                    }
                }
        }
    }

    fun useAppPrivateStorage() {
        fileManager.configureAppPrivateStorage()
        val label = fileManager.getStorageLocationLabel(VaultStorageMode.APP_PRIVATE)
        _uiState.update {
            it.copy(
                storageMode = VaultStorageMode.APP_PRIVATE,
                storageLocationLabel = label,
                statusMessage = "Using automatic App Private Data storage",
                errorMessage = null
            )
        }
    }

    fun beginExternalPickerSession() {
        AppLockGuard.beginExternalFlow()
        externalPickerDeadlineMillis = System.currentTimeMillis() + EXTERNAL_PICKER_GRACE_MS
        inactivityJob?.cancel()
    }

    fun endExternalPickerSession() {
        externalPickerDeadlineMillis = 0L
        if (_uiState.value.isUnlocked) {
            resetInactivityTimer()
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        val deadline = externalPickerDeadlineMillis
        if (deadline != 0L && System.currentTimeMillis() > deadline) {
            externalPickerDeadlineMillis = 0L
            lockVaultInternal("Session auto-locked after timeout")
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        if (System.currentTimeMillis() < externalPickerDeadlineMillis) {
            return
        }
        externalPickerDeadlineMillis = 0L
        lockVaultInternal("Index auto-locked in background")
    }

    fun createVaultPassword(password: String, confirmPassword: String) {
        if (password.length < 6) {
            _uiState.update { it.copy(errorMessage = "Access key must be at least 6 characters.") }
            return
        }
        if (password != confirmPassword) {
            _uiState.update { it.copy(errorMessage = "Access keys do not match.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Generating AES-256 keys…", errorMessage = null) }
            cryptoManager.initializeVault(password)
                .onSuccess { recoveryKey ->
                    pushVaultBackupToCloud()
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            isPasswordConfigured = true,
                            isUnlocked = true,
                            hasRecoveryKey = true,
                            newlyGeneratedRecoveryKey = recoveryKey,
                            statusMessage = "Vault ready. Save your Recovery Key safely."
                        )
                    }
                    refreshItems()
                    resetInactivityTimer()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Initialization failed"
                        )
                    }
                }
        }
    }

    fun acknowledgeRecoveryKey() {
        _uiState.update { it.copy(newlyGeneratedRecoveryKey = null) }
        recordUserActivity()
    }

    fun unlockVault(password: String) {
        if (password.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter your access key.") }
            return
        }
        when (val result = cryptoManager.unlock(password)) {
            is UnlockResult.Success -> {
                _uiState.update {
                    it.copy(
                        isUnlocked = true,
                        hasRecoveryKey = cryptoManager.hasRecoveryKey(),
                        lockoutRemainingSec = 0L,
                        errorMessage = null,
                        statusMessage = null
                    )
                }
                refreshItems()
                resetInactivityTimer()
            }
            is UnlockResult.WrongPassword -> {
                _uiState.update {
                    it.copy(
                        errorMessage = "Invalid access key. ${result.attemptsRemaining} attempt(s) left before cooldown."
                    )
                }
            }
            is UnlockResult.LockedOut -> {
                val secs = (result.remainingMillis + 999L) / 1000L
                _uiState.update {
                    it.copy(
                        lockoutRemainingSec = secs,
                        errorMessage = "Too many failed attempts. Locked for ${secs}s."
                    )
                }
                startLockoutTickerIfNeeded()
            }
            is UnlockResult.Error -> {
                _uiState.update { it.copy(errorMessage = result.message) }
            }
        }
    }

    fun recoverWithRecoveryKey(recoveryKey: String, newPassword: String, confirmPassword: String) {
        if (newPassword.length < 6) {
            _uiState.update { it.copy(errorMessage = "New access key must be at least 6 characters.") }
            return
        }
        if (newPassword != confirmPassword) {
            _uiState.update { it.copy(errorMessage = "New access keys do not match.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Verifying Recovery Key…", errorMessage = null) }
            cryptoManager.recoverWithRecoveryKey(recoveryKey, newPassword)
                .onSuccess {
                    pushVaultBackupToCloud()
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            isUnlocked = true,
                            hasRecoveryKey = true,
                            lockoutRemainingSec = 0L,
                            statusMessage = "Access key updated — all encrypted files preserved"
                        )
                    }
                    refreshItems()
                    resetInactivityTimer()
                }
                .onFailure { err ->
                    startLockoutTickerIfNeeded()
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            lockoutRemainingSec = (cryptoManager.getLockoutRemainingMillis() + 999L) / 1000L,
                            errorMessage = err.localizedMessage ?: "Recovery Key verification failed"
                        )
                    }
                }
        }
    }

    fun regenerateRecoveryKey() {
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Generating Recovery Key…", errorMessage = null) }
            cryptoManager.regenerateRecoveryKey()
                .onSuccess { key ->
                    pushVaultBackupToCloud()
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            hasRecoveryKey = true,
                            newlyGeneratedRecoveryKey = key,
                            statusMessage = "New Recovery Key generated. Save it offline immediately."
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Could not generate Recovery Key"
                        )
                    }
                }
        }
    }

    fun changePassword(currentPassword: String, newPassword: String, confirmPassword: String) {
        if (newPassword.length < 6) {
            _uiState.update { it.copy(errorMessage = "New access key must be at least 6 characters.") }
            return
        }
        if (newPassword != confirmPassword) {
            _uiState.update { it.copy(errorMessage = "New access keys do not match.") }
            return
        }
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Updating access key…", errorMessage = null) }
            cryptoManager.changePassword(currentPassword, newPassword)
                .onSuccess {
                    pushVaultBackupToCloud()
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            statusMessage = "Access key changed successfully"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Could not change access key"
                        )
                    }
                }
        }
    }

    fun emergencyResetVault() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Wiping index…", errorMessage = null) }
            fileManager.wipeAllVaultData()
            cloudConfigRepository.deleteVaultConfig(currentUserId)
            _uiState.value = buildInitialState().copy(
                statusMessage = "Storage index wiped. You can create a fresh Access Key now."
            )
        }
    }

    fun lockNow() {
        externalPickerDeadlineMillis = 0L
        lockVaultInternal("Storage index locked and temporary cache cleared")
    }

    private fun lockVaultInternal(reason: String) {
        inactivityJob?.cancel()
        cryptoManager.lockVault()
        fileManager.purgeDecryptedCache()
        _uiState.update {
            it.copy(
                isUnlocked = false,
                items = emptyList(),
                previewImage = null,
                activeMediaItem = null,
                newlyGeneratedRecoveryKey = null,
                statusMessage = if (it.isUnlocked) reason else it.statusMessage
            )
        }
    }

    fun recordUserActivity() {
        if (_uiState.value.isUnlocked) {
            resetInactivityTimer()
        }
    }

    fun selectCategory(category: VaultCategory) {
        recordUserActivity()
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun importFiles(uris: List<Uri>) {
        endExternalPickerSession()
        if (uris.isEmpty()) return
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Streaming AES-256 encryption (${uris.size} file${if (uris.size == 1) "" else "s"})…",
                    errorMessage = null
                )
            }
            fileManager.importAndEncryptFiles(uris)
                .onSuccess { summary -> handleImportResult(summary) }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Encryption failed"
                        )
                    }
                }
        }
    }

    fun importFolder(folderTreeUri: Uri) {
        endExternalPickerSession()
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Encrypting files from selected folder…",
                    errorMessage = null
                )
            }
            fileManager.importAndEncryptFolder(folderTreeUri)
                .onSuccess { summary -> handleImportResult(summary) }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Folder import failed"
                        )
                    }
                }
        }
    }

    private fun handleImportResult(summary: com.example.vault.VaultImportSummary) {
        val statusMsg = if (summary.importedCount > 0) {
            buildString {
                append("Encrypted ${summary.importedCount} file(s)")
                if (summary.sourceDeletedCount > 0) {
                    append(" • ${summary.sourceDeletedCount} original(s) hidden")
                }
                if (summary.skippedCount > 0) {
                    append(" • ${summary.skippedCount} skipped")
                }
            }
        } else null
        val errMsg = if (summary.lastError != null && (summary.skippedCount > 0 || summary.importedCount == 0)) {
            if (summary.skippedCount > 0) {
                "Could not import ${summary.skippedCount} file(s): ${summary.lastError}"
            } else {
                summary.lastError
            }
        } else null
        _uiState.update {
            it.copy(
                isBusy = false,
                busyMessage = null,
                statusMessage = statusMsg,
                errorMessage = errMsg
            )
        }
        refreshItems()
        recordUserActivity()
    }

    fun decryptForPreview(
        item: VaultFileItem,
        onExternalFileReady: (File, String) -> Unit
    ) {
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Decrypting \"${item.originalName}\"…",
                    errorMessage = null
                )
            }
            fileManager.decryptToPrivatePreviewCache(item)
                .onSuccess { decryptedFile ->
                    if (item.category == VaultCategory.IMAGES) {
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                busyMessage = null,
                                previewImage = item to decryptedFile
                            )
                        }
                    } else {
                        beginExternalPickerSession()
                        _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                        onExternalFileReady(decryptedFile, item.mimeType)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Decryption failed"
                        )
                    }
                }
        }
    }

    fun openItemInAppMedia(item: VaultFileItem) {
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Decrypting \"${item.originalName}\"…",
                    errorMessage = null
                )
            }
            fileManager.decryptToPrivatePreviewCache(item)
                .onSuccess { decryptedFile ->
                    // Pause inactivity auto-lock while actively viewing media/docs in-app
                    inactivityJob?.cancel()
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            activeMediaItem = item to decryptedFile
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Decryption failed"
                        )
                    }
                }
        }
    }

    fun decryptItemsForShare(
        items: List<VaultFileItem>,
        onFilesReady: (List<Pair<File, String>>) -> Unit
    ) {
        if (items.isEmpty()) return
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = if (items.size == 1) {
                        "Preparing \"${items.first().originalName}\" to share…"
                    } else {
                        "Preparing ${items.size} files to share…"
                    },
                    errorMessage = null
                )
            }
            val prepared = mutableListOf<Pair<File, String>>()
            var lastError: String? = null
            for (item in items) {
                fileManager.decryptToPrivatePreviewCache(item)
                    .onSuccess { decryptedFile ->
                        prepared.add(decryptedFile to item.mimeType)
                    }
                    .onFailure { err ->
                        lastError = err.localizedMessage ?: "Could not prepare ${item.originalName}"
                    }
            }
            if (prepared.isNotEmpty()) {
                beginExternalPickerSession()
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                onFilesReady(prepared)
            } else {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = null,
                        errorMessage = lastError ?: "Could not prepare files to share"
                    )
                }
            }
        }
    }

    fun closePreviewAndWipeCache() {
        fileManager.purgeDecryptedCache()
        _uiState.update { it.copy(previewImage = null, activeMediaItem = null) }
        recordUserActivity()
    }

    fun restoreItemToUri(item: VaultFileItem, destinationUri: Uri) {
        endExternalPickerSession()
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update {
                it.copy(isBusy = true, busyMessage = "Restoring \"${item.originalName}\"…", errorMessage = null)
            }
            fileManager.restoreAndUnhideToUri(item, destinationUri)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            statusMessage = "Restored \"${item.originalName}\" and removed encrypted segment"
                        )
                    }
                    refreshItems()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Restore failed"
                        )
                    }
                }
        }
    }

    fun downloadItemToUri(item: VaultFileItem, destinationUri: Uri) {
        endExternalPickerSession()
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Downloading \"${item.originalName}\"…",
                    errorMessage = null
                )
            }
            fileManager.exportDecryptedCopyToUri(item, destinationUri)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            statusMessage = "Downloaded \"${item.originalName}\" (encrypted copy kept in Storage)"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Download failed"
                        )
                    }
                }
        }
    }

    fun renameItem(item: VaultFileItem, newName: String) {
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Renaming \"${item.originalName}\"…",
                    errorMessage = null
                )
            }
            fileManager.renameVaultItem(item, newName)
                .onSuccess { renamed ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            statusMessage = "Renamed to \"${renamed.originalName}\""
                        )
                    }
                    refreshItems()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Rename failed"
                        )
                    }
                }
        }
    }

    fun deleteItems(items: List<VaultFileItem>) {
        if (items.isEmpty()) return
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Deleting ${items.size} file${if (items.size == 1) "" else "s"}…",
                    errorMessage = null
                )
            }
            var deletedCount = 0
            var lastErr: String? = null
            for (item in items) {
                fileManager.deleteVaultItem(item)
                    .onSuccess { deletedCount += 1 }
                    .onFailure { err -> lastErr = err.localizedMessage ?: "Delete failed" }
            }
            _uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = null,
                    statusMessage = if (deletedCount > 0) {
                        "Deleted $deletedCount encrypted file${if (deletedCount == 1) "" else "s"}"
                    } else null,
                    errorMessage = lastErr
                )
            }
            refreshItems()
        }
    }

    fun deleteItem(item: VaultFileItem) {
        recordUserActivity()
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Deleting…", errorMessage = null) }
            fileManager.deleteVaultItem(item)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            statusMessage = "Deleted \"${item.originalName}\""
                        )
                    }
                    refreshItems()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            errorMessage = err.localizedMessage ?: "Delete failed"
                        )
                    }
                }
        }
    }

    suspend fun exportEncryptedVaultArchive(): Result<Pair<ByteArray, Int>> {
        val keyBackup = cryptoManager.exportCloudBackup()
        return fileManager.exportEncryptedVaultArchiveBytes(keyBackup)
    }

    suspend fun importEncryptedVaultArchive(zipBytes: ByteArray): Result<Int> {
        return fileManager.importEncryptedVaultArchiveBytes(zipBytes).map { (restoredKeyBackup, restoredCount) ->
            if (restoredKeyBackup != null) {
                cryptoManager.importCloudBackup(restoredKeyBackup)
                pushVaultBackupToCloud()
            }
            val detectedMode = fileManager.autoDetectStorageLocation()
            val label = fileManager.getStorageLocationLabel(detectedMode)
            _uiState.update { state ->
                state.copy(
                    storageMode = detectedMode,
                    storageLocationLabel = label,
                    isPasswordConfigured = cryptoManager.isVaultInitialized(),
                    hasRecoveryKey = cryptoManager.hasRecoveryKey(),
                    statusMessage = "Restored $restoredCount encrypted Vault file(s) from backup"
                )
            }
            if (cryptoManager.isUnlocked()) {
                refreshItems()
            }
            restoredCount
        }
    }

    private fun refreshItems() {
        viewModelScope.launch {
            fileManager.listVaultItems()
                .onSuccess { list -> _uiState.update { it.copy(items = list) } }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.localizedMessage ?: "Could not load index") }
                }
        }
    }

    private fun resetInactivityTimer() {
        inactivityJob?.cancel()
        val configured = com.example.settings.AppSettingsStore.settingsFlow.value.vaultAutoLockTimeout
        inactivityJob = viewModelScope.launch {
            delay(configured.timeoutMs)
            if (System.currentTimeMillis() >= externalPickerDeadlineMillis) {
                lockVaultInternal("Index auto-locked after ${configured.label} of inactivity")
            }
        }
    }

    private fun startLockoutTickerIfNeeded() {
        lockoutJob?.cancel()
        if (cryptoManager.getLockoutRemainingMillis() <= 0L) return
        lockoutJob = viewModelScope.launch {
            while (true) {
                val remaining = cryptoManager.getLockoutRemainingMillis()
                if (remaining <= 0L) {
                    _uiState.update { it.copy(lockoutRemainingSec = 0L, errorMessage = null) }
                    break
                }
                _uiState.update { it.copy(lockoutRemainingSec = (remaining + 999L) / 1000L) }
                delay(1000L)
            }
        }
    }

    override fun onCleared() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(this)
        lockVaultInternal("Cleared")
        super.onCleared()
    }

    private companion object {
        const val INACTIVITY_LOCK_MS = 60_000L
        const val EXTERNAL_PICKER_GRACE_MS = 3 * 60_000L
    }
}

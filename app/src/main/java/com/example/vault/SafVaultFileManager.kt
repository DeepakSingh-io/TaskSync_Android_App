package com.example.vault

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.example.security.SecurityHardeningHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class VaultStorageMode {
    UNCONFIGURED,
    PERSISTENT_FOLDER,
    APP_PRIVATE
}

enum class VaultCategory(val label: String) {
    ALL("All"),
    IMAGES("Images"),
    VIDEOS("Videos"),
    AUDIO("Audio"),
    DOCUMENTS("Documents");

    companion object {
        fun fromMime(mimeType: String): VaultCategory = when {
            mimeType.startsWith("image/", ignoreCase = true) -> IMAGES
            mimeType.startsWith("video/", ignoreCase = true) -> VIDEOS
            mimeType.startsWith("audio/", ignoreCase = true) -> AUDIO
            else -> DOCUMENTS
        }

        fun fromRaw(raw: String?): VaultCategory =
            entries.firstOrNull { it.name == raw } ?: DOCUMENTS
    }
}

data class VaultFileItem(
    val id: String,
    val encryptedFileName: String,
    val originalName: String,
    val mimeType: String,
    val category: VaultCategory,
    val sizeBytes: Long,
    val addedAtMillis: Long,
    val folderSlot: String = FOLDER_SLOT_INTERNAL
) {
    companion object {
        const val FOLDER_SLOT_INTERNAL = "INTERNAL"
        const val FOLDER_SLOT_PERSISTENT = "PERSISTENT"
        const val FOLDER_SLOT_DEFAULT = "DEFAULT"
    }
}

data class VaultImportSummary(
    val importedCount: Int,
    val sourceDeletedCount: Int,
    val skippedCount: Int,
    val lastError: String? = null
)

/**
 * Play-Policy-Compliant Auto-Detecting Encrypted Storage Manager.
 *
 * - On first install, prompts once for folder permission via Android's zero-permission Storage
 *   Access Framework (SAF `OpenDocumentTree` anchored at `Documents`) and automatically creates
 *   an internal `TaskSyncData` subfolder (with `.nomedia` + encrypted `vault_index_<uid>.enc` +
 *   AES-256-GCM `.enc` files) so encrypted files survive app uninstalls.
 * - Also supports automatic App-Private Data storage (`filesDir/vault_data_<uid>`).
 * - On every subsequent launch or app update, automatically auto-detects the granted folder
 *   (or saved app-private mode) with ZERO repeated prompts.
 * - On reinstall, granting the `Documents` folder once immediately auto-detects the existing
 *   `TaskSyncData` folder and restores all encrypted files seamlessly.
 */
class SafVaultFileManager(
    context: Context,
    private val userId: String,
    private val cryptoManager: VaultCryptoManager
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(
        "tasksync_vault_saf_${userId.take(24)}",
        Context.MODE_PRIVATE
    )

    private val indexFileName: String
        get() = "vault_index_${userId.take(24)}.enc"

    private val internalVaultDir: File
        get() = File(appContext.filesDir, "vault_data_${userId.take(24)}").apply {
            if (!exists()) mkdirs()
            val nomedia = File(this, ".nomedia")
            if (!nomedia.exists()) {
                runCatching { nomedia.createNewFile() }
            }
        }

    private val internalIndexFile: File
        get() = File(appContext.filesDir, indexFileName)

    val previewCacheDir: File
        get() = File(appContext.cacheDir, "vault_preview").apply { if (!exists()) mkdirs() }

    /**
     * Automatically detects the active storage location without prompting the user:
     * 1. Saved persistent SAF folder (if permission is still held by Android)
     * 2. Any already-granted persisted SAF tree containing our `TaskSyncData` folder
     * 3. Previously selected App-Private Data mode (or existing internal vault files)
     * 4. Otherwise returns UNCONFIGURED (first-install prompt needed once)
     */
    fun autoDetectStorageLocation(): VaultStorageMode {
        val persistedUris = appContext.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && it.isWritePermission }
            .map { it.uri }
            .toSet()

        // 1. Check saved persistent SAF tree URI
        val savedUri = readSavedTreeUri(KEY_TREE_URI)
        if (savedUri != null && savedUri in persistedUris) {
            val resolved = resolveOrCreatePersistentDataDir(savedUri, createIfMissing = true)
            if (resolved != null && resolved.canWrite()) {
                prefs.edit().putString(KEY_STORAGE_MODE, VaultStorageMode.PERSISTENT_FOLDER.name).apply()
                return VaultStorageMode.PERSISTENT_FOLDER
            }
        }

        // 2. Scan all persisted SAF grants for an existing TaskSyncData folder (auto-detect!)
        for (grantUri in persistedUris) {
            val existing = findExistingPersistentDataDir(grantUri)
            if (existing != null && existing.canWrite()) {
                prefs.edit()
                    .putString(KEY_TREE_URI, grantUri.toString())
                    .putString(KEY_STORAGE_MODE, VaultStorageMode.PERSISTENT_FOLDER.name)
                    .apply()
                return VaultStorageMode.PERSISTENT_FOLDER
            }
        }

        // 3. Check if app-private mode was explicitly configured OR already contains files
        val savedMode = prefs.getString(KEY_STORAGE_MODE, null)
        if (savedMode == VaultStorageMode.APP_PRIVATE.name || internalIndexFile.exists()) {
            internalVaultDir // ensure exists
            prefs.edit().putString(KEY_STORAGE_MODE, VaultStorageMode.APP_PRIVATE.name).apply()
            return VaultStorageMode.APP_PRIVATE
        }

        return VaultStorageMode.UNCONFIGURED
    }

    /**
     * Grants and persists a SAF folder, automatically creating or auto-detecting the
     * `TaskSyncData` subfolder inside it. Returns the count of auto-detected `.enc` segments.
     */
    suspend fun configurePersistentFolder(treeUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(SecurityHardeningHelper.isValidContentUri(treeUri)) {
                "Invalid storage folder selected."
            }
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val dataDir = resolveOrCreatePersistentDataDir(treeUri, createIfMissing = true)
                ?: error("Could not initialize $APP_DATA_SUBFOLDER inside selected folder.")

            ensureNomediaInDocumentDir(dataDir)
            prefs.edit()
                .putString(KEY_TREE_URI, treeUri.toString())
                .putString(KEY_STORAGE_MODE, VaultStorageMode.PERSISTENT_FOLDER.name)
                .apply()

            // Count any auto-detected existing encrypted segments (excluding index file)
            dataDir.listFiles().count { doc ->
                doc.isFile &&
                    doc.name?.endsWith(".enc", ignoreCase = true) == true &&
                    doc.name != indexFileName
            }
        }
    }

    /**
     * Configures automatic App-Private storage inside the app's internal sandbox (`filesDir`).
     */
    fun configureAppPrivateStorage() {
        internalVaultDir
        prefs.edit().putString(KEY_STORAGE_MODE, VaultStorageMode.APP_PRIVATE.name).apply()
    }

    fun getStorageLocationLabel(mode: VaultStorageMode = autoDetectStorageLocation()): String {
        return when (mode) {
            VaultStorageMode.PERSISTENT_FOLDER -> {
                val treeUri = readSavedTreeUri(KEY_TREE_URI)
                val rootName = treeUri?.let {
                    runCatching { DocumentFile.fromTreeUri(appContext, it)?.name }.getOrNull()
                }
                if (rootName.isNullOrBlank() || rootName.equals(APP_DATA_SUBFOLDER, ignoreCase = true)) {
                    "$APP_DATA_SUBFOLDER • Auto-Detected"
                } else {
                    "$rootName / $APP_DATA_SUBFOLDER • Auto-Detected"
                }
            }
            VaultStorageMode.APP_PRIVATE -> "App Private Data • Automatic"
            VaultStorageMode.UNCONFIGURED -> "Not configured yet"
        }
    }

    suspend fun listVaultItems(): Result<List<VaultFileItem>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!cryptoManager.isUnlocked()) error("Storage index is locked.")
            readEncryptedIndex().sortedByDescending { it.addedAtMillis }
        }
    }

    suspend fun importAndEncryptFolder(sourceFolderTreeUri: Uri): Result<VaultImportSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!cryptoManager.isUnlocked()) error("Unlock storage index before importing files.")
                require(SecurityHardeningHelper.isValidContentUri(sourceFolderTreeUri)) {
                    "Invalid source folder."
                }
                val sourceRoot = DocumentFile.fromTreeUri(appContext, sourceFolderTreeUri)
                    ?: error("Could not read selected folder.")
                val fileUris = mutableListOf<Uri>()
                collectFolderFileUris(sourceRoot, depth = 0, limit = 200, out = fileUris)
                if (fileUris.isEmpty()) {
                    return@runCatching VaultImportSummary(
                        importedCount = 0,
                        sourceDeletedCount = 0,
                        skippedCount = 0,
                        lastError = "No eligible files found in that folder."
                    )
                }
                importAndEncryptFiles(fileUris).getOrThrow()
            }
        }

    private fun collectFolderFileUris(
        dir: DocumentFile,
        depth: Int,
        limit: Int,
        out: MutableList<Uri>
    ) {
        if (depth > 3 || out.size >= limit) return
        val children = runCatching { dir.listFiles() }.getOrNull().orEmpty()
        for (doc in children) {
            if (out.size >= limit) break
            val name = doc.name ?: continue
            if (name.startsWith(".") || name.endsWith(".enc", ignoreCase = true)) continue
            if (doc.isDirectory) {
                collectFolderFileUris(doc, depth + 1, limit, out)
            } else if (doc.isFile) {
                out.add(doc.uri)
            }
        }
    }

    suspend fun importAndEncryptFiles(sourceUris: List<Uri>): Result<VaultImportSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!cryptoManager.isUnlocked()) error("Unlock storage index before importing files.")
                val persistentDir = getActivePersistentDataDir()
                val vaultDir = internalVaultDir

                val currentItems = readEncryptedIndex().toMutableList()
                var imported = 0
                var deleted = 0
                var skipped = 0
                var lastError: String? = null

                for (uri in sourceUris) {
                    if (!SecurityHardeningHelper.isValidContentUri(uri)) {
                        skipped++
                        lastError = "Unsupported file URI"
                        continue
                    }
                    var targetInternalFile: File? = null
                    var targetPersistentDoc: DocumentFile? = null
                    try {
                        val (rawName, sizeHint) = queryDisplayNameAndSize(uri)
                        if (rawName.equals(".nomedia", ignoreCase = true) ||
                            rawName.endsWith(".enc", ignoreCase = true)
                        ) {
                            skipped++
                            lastError = "Skipped already-protected storage file"
                            continue
                        }

                        val cleanName = SecurityHardeningHelper.sanitizeFileName(
                            rawName,
                            "seg_${System.currentTimeMillis()}"
                        )
                        val mimeType = resolveMimeType(uri, cleanName)
                        val category = VaultCategory.fromMime(mimeType)

                        val id = UUID.randomUUID().toString().replace("-", "").take(16)
                        val encFileName = "seg_${System.currentTimeMillis()}_$id.enc"
                        val finalSize: Long
                        val slot: String

                        if (persistentDir != null && persistentDir.canWrite()) {
                            targetPersistentDoc = persistentDir.createFile("application/octet-stream", encFileName)
                                ?: error("Unable to create encrypted file in $APP_DATA_SUBFOLDER.")
                            appContext.contentResolver.openInputStream(uri)?.use { input ->
                                appContext.contentResolver.openOutputStream(targetPersistentDoc.uri)?.use { output ->
                                    cryptoManager.encryptStream(input, output)
                                } ?: error("Unable to open destination file stream.")
                            } ?: error("Cannot read selected file.")
                            finalSize = sizeHint.coerceAtLeast(targetPersistentDoc.length())
                            slot = VaultFileItem.FOLDER_SLOT_PERSISTENT
                        } else {
                            targetInternalFile = SecurityHardeningHelper.ensureInsideDirectory(
                                vaultDir,
                                File(vaultDir, encFileName)
                            )
                            appContext.contentResolver.openInputStream(uri)?.use { input ->
                                targetInternalFile.outputStream().use { output ->
                                    cryptoManager.encryptStream(input, output)
                                }
                            } ?: error("Cannot read selected file.")
                            finalSize = sizeHint.coerceAtLeast(targetInternalFile.length())
                            slot = VaultFileItem.FOLDER_SLOT_INTERNAL
                        }

                        // Remove original unencrypted file when permitted by the document provider
                        val sourceRemoved = runCatching {
                            DocumentsContract.deleteDocument(appContext.contentResolver, uri)
                        }.getOrDefault(false)
                        if (sourceRemoved) deleted++

                        currentItems.add(
                            VaultFileItem(
                                id = id,
                                encryptedFileName = encFileName,
                                originalName = cleanName,
                                mimeType = mimeType,
                                category = category,
                                sizeBytes = finalSize,
                                addedAtMillis = System.currentTimeMillis(),
                                folderSlot = slot
                            )
                        )
                        imported++
                    } catch (t: Throwable) {
                        runCatching { targetInternalFile?.delete() }
                        runCatching { targetPersistentDoc?.delete() }
                        skipped++
                        lastError = t.localizedMessage ?: t.javaClass.simpleName
                    }
                }

                writeEncryptedIndex(currentItems)
                VaultImportSummary(
                    importedCount = imported,
                    sourceDeletedCount = deleted,
                    skippedCount = skipped,
                    lastError = lastError
                )
            }
        }

    suspend fun decryptToPrivatePreviewCache(item: VaultFileItem): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!cryptoManager.isUnlocked()) error("Storage index is locked.")
                val safeName = SecurityHardeningHelper.sanitizeFileName(item.originalName, "${item.id}.bin")
                val target = SecurityHardeningHelper.ensureInsideDirectory(
                    previewCacheDir,
                    File(previewCacheDir, "${item.id}_$safeName")
                )

                val persistentDoc = findPersistentDocument(item)
                if (persistentDoc != null) {
                    appContext.contentResolver.openInputStream(persistentDoc.uri)?.use { input ->
                        target.outputStream().use { output ->
                            cryptoManager.decryptStream(input, output)
                        }
                    } ?: error("Unable to read encrypted file.")
                    return@runCatching target
                }

                val internalFile = findInternalVaultFile(item)
                if (internalFile != null) {
                    internalFile.inputStream().use { input ->
                        target.outputStream().use { output ->
                            cryptoManager.decryptStream(input, output)
                        }
                    }
                    return@runCatching target
                }

                val legacyDoc = findLegacySafDocument(item)
                    ?: error("Encrypted file not found in app storage.")
                appContext.contentResolver.openInputStream(legacyDoc.uri)?.use { input ->
                    target.outputStream().use { output ->
                        cryptoManager.decryptStream(input, output)
                    }
                } ?: error("Unable to read encrypted file.")

                target
            }
        }

    suspend fun restoreAndUnhideToUri(item: VaultFileItem, destinationUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!cryptoManager.isUnlocked()) error("Storage index is locked.")
                require(SecurityHardeningHelper.isValidContentUri(destinationUri)) { "Invalid destination URI." }

                val persistentDoc = findPersistentDocument(item)
                val internalFile = findInternalVaultFile(item)

                when {
                    persistentDoc != null -> {
                        appContext.contentResolver.openInputStream(persistentDoc.uri)?.use { input ->
                            appContext.contentResolver.openOutputStream(destinationUri)?.use { output ->
                                cryptoManager.decryptStream(input, output)
                            } ?: error("Unable to write restored file.")
                        } ?: error("Unable to read encrypted file.")
                        persistentDoc.delete()
                    }
                    internalFile != null -> {
                        internalFile.inputStream().use { input ->
                            appContext.contentResolver.openOutputStream(destinationUri)?.use { output ->
                                cryptoManager.decryptStream(input, output)
                            } ?: error("Unable to write restored file.")
                        }
                        internalFile.delete()
                    }
                    else -> {
                        val legacyDoc = findLegacySafDocument(item)
                            ?: error("Encrypted file missing from app storage.")
                        appContext.contentResolver.openInputStream(legacyDoc.uri)?.use { input ->
                            appContext.contentResolver.openOutputStream(destinationUri)?.use { output ->
                                cryptoManager.decryptStream(input, output)
                            } ?: error("Unable to write restored file.")
                        } ?: error("Unable to read encrypted file.")
                        legacyDoc.delete()
                    }
                }

                val updated = readEncryptedIndex().filterNot { it.id == item.id }
                writeEncryptedIndex(updated)
            }
        }

    /**
     * Decrypts a copy of the vault item directly to a user-selected SAF destination URI
     * without removing the encrypted file from the vault.
     */
    suspend fun exportDecryptedCopyToUri(item: VaultFileItem, destinationUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!cryptoManager.isUnlocked()) error("Storage index is locked.")
                require(SecurityHardeningHelper.isValidContentUri(destinationUri)) { "Invalid destination URI." }

                val persistentDoc = findPersistentDocument(item)
                val internalFile = findInternalVaultFile(item)

                when {
                    persistentDoc != null -> {
                        appContext.contentResolver.openInputStream(persistentDoc.uri)?.use { input ->
                            appContext.contentResolver.openOutputStream(destinationUri)?.use { output ->
                                cryptoManager.decryptStream(input, output)
                            } ?: error("Unable to write downloaded file.")
                        } ?: error("Unable to read encrypted file.")
                    }
                    internalFile != null -> {
                        internalFile.inputStream().use { input ->
                            appContext.contentResolver.openOutputStream(destinationUri)?.use { output ->
                                cryptoManager.decryptStream(input, output)
                            } ?: error("Unable to write downloaded file.")
                        }
                    }
                    else -> {
                        val legacyDoc = findLegacySafDocument(item)
                            ?: error("Encrypted file missing from app storage.")
                        appContext.contentResolver.openInputStream(legacyDoc.uri)?.use { input ->
                            appContext.contentResolver.openOutputStream(destinationUri)?.use { output ->
                                cryptoManager.decryptStream(input, output)
                            } ?: error("Unable to write downloaded file.")
                        } ?: error("Unable to read encrypted file.")
                    }
                }
            }
        }

    /**
     * Renames a vault item inside the encrypted index while preserving its encrypted blob
     * and keeping its file extension if the user didn't provide one.
     */
    suspend fun renameVaultItem(item: VaultFileItem, requestedName: String): Result<VaultFileItem> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!cryptoManager.isUnlocked()) error("Storage index is locked.")
                val trimmed = requestedName.trim()
                require(trimmed.isNotBlank()) { "File name cannot be empty." }

                val originalExt = item.originalName.substringAfterLast('.', "")
                val finalRaw = if ('.' !in trimmed && originalExt.isNotBlank()) {
                    "$trimmed.$originalExt"
                } else {
                    trimmed
                }
                val cleanName = SecurityHardeningHelper.sanitizeFileName(finalRaw, item.originalName)
                val updatedMime = resolveMimeTypeFromName(cleanName, item.mimeType)
                val updatedCategory = VaultCategory.fromMime(updatedMime)

                val currentItems = readEncryptedIndex()
                var renamedItem: VaultFileItem? = null
                val updatedItems = currentItems.map { existing ->
                    if (existing.id == item.id) {
                        existing.copy(
                            originalName = cleanName,
                            mimeType = updatedMime,
                            category = updatedCategory
                        ).also { renamedItem = it }
                    } else {
                        existing
                    }
                }
                val resultItem = renamedItem ?: error("Item not found in vault index.")
                writeEncryptedIndex(updatedItems)
                resultItem
            }
        }

    private fun resolveMimeTypeFromName(fileName: String, fallbackMime: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "mkv", "mov", "avi", "webm", "3gp" -> "video/$ext"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp3", "m4a", "wav", "ogg", "flac", "aac" -> "audio/$ext"
            "pdf" -> "application/pdf"
            "doc", "docx" -> "application/msword"
            "txt" -> "text/plain"
            else -> fallbackMime.ifBlank { "application/octet-stream" }
        }
    }

    suspend fun deleteVaultItem(item: VaultFileItem): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!cryptoManager.isUnlocked()) error("Storage index is locked.")
            val persistentDoc = findPersistentDocument(item)
            if (persistentDoc != null) {
                persistentDoc.delete()
            } else {
                val internalFile = findInternalVaultFile(item)
                if (internalFile != null) {
                    internalFile.delete()
                } else {
                    findLegacySafDocument(item)?.delete()
                }
            }
            val updated = readEncryptedIndex().filterNot { it.id == item.id }
            writeEncryptedIndex(updated)
        }
    }

    /**
     * Emergency full wipe when user lost both Access Key and Recovery Key.
     */
    suspend fun wipeAllVaultData() = withContext(Dispatchers.IO) {
        purgeDecryptedCache()
        runCatching {
            internalVaultDir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".enc")) {
                    file.delete()
                }
            }
        }
        runCatching {
            getActivePersistentDataDir()?.listFiles()?.forEach { doc ->
                if (doc.name?.endsWith(".enc") == true) {
                    doc.delete()
                }
            }
        }
        for (uri in getLegacyConfiguredTreeUris()) {
            runCatching {
                DocumentFile.fromTreeUri(appContext, uri)?.listFiles()?.forEach { doc ->
                    if (doc.name?.endsWith(".enc") == true) {
                        doc.delete()
                    }
                }
            }
        }
        runCatching { if (internalIndexFile.exists()) internalIndexFile.delete() }
        cryptoManager.wipeVaultKeys()
    }

    fun purgeDecryptedCache() {
        SecurityHardeningHelper.purgeDirectorySafely(previewCacheDir)
    }

    /**
     * Packages the already AES-256-GCM encrypted Vault files, encrypted index, and zero-knowledge
     * wrapped Vault key metadata into a ZIP archive ready for Google Drive backup.
     * Works safely whether the Vault is currently locked or unlocked — zero plaintext is exposed.
     */
    suspend fun exportEncryptedVaultArchiveBytes(
        cryptoBackup: VaultKeyBackup?
    ): Result<Pair<ByteArray, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            val persistentDir = getActivePersistentDataDir()
            val indexBytes: ByteArray? = runCatching {
                val doc = persistentDir?.findFile(indexFileName)
                if (doc != null) {
                    appContext.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }
                } else {
                    null
                }
            }.getOrNull() ?: if (internalIndexFile.exists()) {
                runCatching { internalIndexFile.readBytes() }.getOrNull()
            } else {
                null
            }

            val exportedFileNames = LinkedHashSet<String>()
            var fileCount = 0
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zos ->
                if (cryptoBackup != null) {
                    val keyJson = JSONObject().apply {
                        put("pbkdf2Salt", cryptoBackup.pbkdf2Salt)
                        put("wrappedMaster", cryptoBackup.wrappedMaster)
                        put("recoverySalt", cryptoBackup.recoverySalt)
                        put("recoveryWrappedMaster", cryptoBackup.recoveryWrappedMaster)
                    }.toString().toByteArray(Charsets.UTF_8)
                    zos.putNextEntry(ZipEntry(ZIP_ENTRY_KEY_BACKUP))
                    zos.write(keyJson)
                    zos.closeEntry()
                }

                if (indexBytes != null && indexBytes.isNotEmpty()) {
                    zos.putNextEntry(ZipEntry(ZIP_ENTRY_INDEX))
                    zos.write(indexBytes)
                    zos.closeEntry()
                }

                // Include encrypted segments from persistent SAF TaskSyncData folder
                persistentDir?.listFiles()?.forEach { doc ->
                    val name = doc.name ?: return@forEach
                    if (doc.isFile &&
                        name.endsWith(".enc", ignoreCase = true) &&
                        name != indexFileName &&
                        exportedFileNames.add(name)
                    ) {
                        val bytes = runCatching {
                            appContext.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }
                        }.getOrNull()
                        if (bytes != null && bytes.isNotEmpty()) {
                            zos.putNextEntry(ZipEntry("$ZIP_ENTRY_FILES_PREFIX$name"))
                            zos.write(bytes)
                            zos.closeEntry()
                            fileCount++
                        }
                    }
                }

                // Include encrypted segments from internal app-private vault folder
                internalVaultDir.listFiles()?.forEach { file ->
                    val name = file.name
                    if (file.isFile &&
                        name.endsWith(".enc", ignoreCase = true) &&
                        name != indexFileName &&
                        exportedFileNames.add(name)
                    ) {
                        val bytes = runCatching { file.readBytes() }.getOrNull()
                        if (bytes != null && bytes.isNotEmpty()) {
                            zos.putNextEntry(ZipEntry("$ZIP_ENTRY_FILES_PREFIX$name"))
                            zos.write(bytes)
                            zos.closeEntry()
                            fileCount++
                        }
                    }
                }
            }

            if (cryptoBackup == null && indexBytes == null && fileCount == 0) {
                error("Your Vault has no encrypted files or keys to back up yet.")
            }

            baos.toByteArray() to fileCount
        }
    }

    /**
     * Restores an encrypted Vault ZIP backup from Google Drive into the device's Vault storage
     * (TaskSyncData persistent folder if configured, plus internal app-private Vault mirror).
     */
    suspend fun importEncryptedVaultArchiveBytes(
        zipBytes: ByteArray
    ): Result<Pair<VaultKeyBackup?, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            require(zipBytes.isNotEmpty()) { "Selected Vault backup archive is empty." }
            val persistentDir = getActivePersistentDataDir()
            val vaultDir = internalVaultDir

            var restoredKeyBackup: VaultKeyBackup? = null
            var restoredIndex = false
            var restoredFileCount = 0

            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val entryName = entry.name.trimStart('/')
                        val entryBytes = zis.readBytes()
                        when {
                            entryName == ZIP_ENTRY_KEY_BACKUP -> {
                                val obj = runCatching {
                                    JSONObject(String(entryBytes, Charsets.UTF_8))
                                }.getOrNull()
                                if (obj != null) {
                                    val salt = obj.optString("pbkdf2Salt")
                                    val wrapped = obj.optString("wrappedMaster")
                                    if (salt.isNotBlank() && wrapped.isNotBlank()) {
                                        restoredKeyBackup = VaultKeyBackup(
                                            pbkdf2Salt = salt,
                                            wrappedMaster = wrapped,
                                            recoverySalt = obj.optString("recoverySalt", ""),
                                            recoveryWrappedMaster = obj.optString("recoveryWrappedMaster", "")
                                        )
                                    }
                                }
                            }

                            entryName == ZIP_ENTRY_INDEX && entryBytes.isNotEmpty() -> {
                                runCatching { internalIndexFile.writeBytes(entryBytes) }
                                if (persistentDir != null && persistentDir.canWrite()) {
                                    runCatching {
                                        val existing = persistentDir.findFile(indexFileName)
                                        val target = existing
                                            ?: persistentDir.createFile("application/octet-stream", indexFileName)
                                        if (target != null) {
                                            appContext.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
                                                out.write(entryBytes)
                                            }
                                        }
                                    }
                                }
                                restoredIndex = true
                            }

                            entryName.startsWith(ZIP_ENTRY_FILES_PREFIX) && entryBytes.isNotEmpty() -> {
                                val rawFileName = entryName.removePrefix(ZIP_ENTRY_FILES_PREFIX)
                                    .substringAfterLast('/')
                                if (rawFileName.endsWith(".enc", ignoreCase = true) &&
                                    rawFileName != indexFileName
                                ) {
                                    val safeFileName = SecurityHardeningHelper.sanitizeFileName(
                                        rawFileName,
                                        "restored_${System.currentTimeMillis()}.enc"
                                    )
                                    var wrotePersistent = false
                                    if (persistentDir != null && persistentDir.canWrite()) {
                                        wrotePersistent = runCatching {
                                            val existing = persistentDir.findFile(safeFileName)
                                            val target = existing
                                                ?: persistentDir.createFile("application/octet-stream", safeFileName)
                                            if (target != null) {
                                                appContext.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
                                                    out.write(entryBytes)
                                                }
                                                true
                                            } else {
                                                false
                                            }
                                        }.getOrDefault(false)
                                    }
                                    if (!wrotePersistent) {
                                        val internalTarget = SecurityHardeningHelper.ensureInsideDirectory(
                                            vaultDir,
                                            File(vaultDir, safeFileName)
                                        )
                                        internalTarget.writeBytes(entryBytes)
                                    }
                                    restoredFileCount++
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            require(restoredKeyBackup != null || restoredIndex || restoredFileCount > 0) {
                "This file is not a valid MediaChat Vault backup archive."
            }

            if (autoDetectStorageLocation() == VaultStorageMode.UNCONFIGURED) {
                configureAppPrivateStorage()
            }

            restoredKeyBackup to restoredFileCount
        }
    }

    private fun getActivePersistentDataDir(): DocumentFile? {
        if (prefs.getString(KEY_STORAGE_MODE, null) != VaultStorageMode.PERSISTENT_FOLDER.name) {
            return null
        }
        val uri = readSavedTreeUri(KEY_TREE_URI) ?: return null
        return resolveOrCreatePersistentDataDir(uri, createIfMissing = true)
    }

    private fun findExistingPersistentDataDir(treeUri: Uri): DocumentFile? {
        return runCatching {
            val root = DocumentFile.fromTreeUri(appContext, treeUri) ?: return null
            if (!root.exists() || !root.isDirectory) return null
            if (root.name.equals(APP_DATA_SUBFOLDER, ignoreCase = true)) {
                return root
            }
            val sub = root.findFile(APP_DATA_SUBFOLDER)
            if (sub != null && sub.isDirectory) return sub
            if (root.findFile(indexFileName) != null) return root
            null
        }.getOrNull()
    }

    private fun resolveOrCreatePersistentDataDir(treeUri: Uri, createIfMissing: Boolean): DocumentFile? {
        return runCatching {
            val root = DocumentFile.fromTreeUri(appContext, treeUri) ?: return null
            if (!root.exists() || !root.isDirectory) return null
            if (root.name.equals(APP_DATA_SUBFOLDER, ignoreCase = true)) {
                return root
            }
            val existing = root.findFile(APP_DATA_SUBFOLDER)
            if (existing != null && existing.isDirectory) {
                return existing
            }
            if (createIfMissing) {
                root.createDirectory(APP_DATA_SUBFOLDER) ?: root
            } else {
                null
            }
        }.getOrNull()
    }

    private fun ensureNomediaInDocumentDir(dir: DocumentFile) {
        runCatching {
            if (dir.findFile(".nomedia") == null) {
                dir.createFile("application/octet-stream", ".nomedia")
            }
        }
    }

    private fun findPersistentDocument(item: VaultFileItem): DocumentFile? {
        return runCatching {
            getActivePersistentDataDir()?.findFile(item.encryptedFileName)
        }.getOrNull()
    }

    private fun findInternalVaultFile(item: VaultFileItem): File? {
        val candidate = File(internalVaultDir, item.encryptedFileName)
        return if (candidate.exists() && candidate.isFile) candidate else null
    }

    private fun readSavedTreeUri(prefKey: String): Uri? {
        val raw = prefs.getString(prefKey, null) ?: return null
        val uri = Uri.parse(raw)
        return if (SecurityHardeningHelper.isValidContentUri(uri)) uri else null
    }

    private fun getLegacyConfiguredTreeUris(): List<Uri> {
        val keys = listOf(
            KEY_TREE_URI,
            "${KEY_TREE_URI}_images",
            "${KEY_TREE_URI}_videos",
            "${KEY_TREE_URI}_audio",
            "${KEY_TREE_URI}_documents"
        )
        return keys.mapNotNull { readSavedTreeUri(it) }.distinct()
    }

    private fun findLegacySafDocument(item: VaultFileItem): DocumentFile? {
        for (uri in getLegacyConfiguredTreeUris()) {
            runCatching {
                DocumentFile.fromTreeUri(appContext, uri)?.findFile(item.encryptedFileName)
            }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun resolveMimeType(uri: Uri, fileName: String): String {
        val resolverType = appContext.contentResolver.getType(uri)
        if (!resolverType.isNullOrBlank() && resolverType != "application/octet-stream") {
            return resolverType
        }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "mkv", "mov", "avi", "webm", "3gp" -> "video/$ext"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp3", "m4a", "wav", "ogg", "flac", "aac" -> "audio/$ext"
            "pdf" -> "application/pdf"
            "doc", "docx" -> "application/msword"
            "txt" -> "text/plain"
            else -> resolverType ?: "application/octet-stream"
        }
    }

    private fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var name = "file_${System.currentTimeMillis()}"
        var size = 0L
        runCatching {
            appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        return name to size
    }

    private fun readEncryptedIndex(): List<VaultFileItem> {
        val persistentBytes = runCatching {
            val doc = getActivePersistentDataDir()?.findFile(indexFileName) ?: return@runCatching null
            appContext.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }
        }.getOrNull()

        val persistentItems = parseIndexBytes(persistentBytes)
        val internalBytes = if (internalIndexFile.exists()) runCatching { internalIndexFile.readBytes() }.getOrNull() else null
        val internalItems = parseIndexBytes(internalBytes)

        // Merge cleanly by unique ID so reinstalls auto-detect persistent files and never lose internal files
        val merged = LinkedHashMap<String, VaultFileItem>()
        persistentItems.forEach { merged[it.id] = it }
        internalItems.forEach { merged.putIfAbsent(it.id, it) }
        return merged.values.toList()
    }

    private fun parseIndexBytes(encrypted: ByteArray?): List<VaultFileItem> {
        if (encrypted == null || encrypted.isEmpty()) return emptyList()
        return runCatching {
            val jsonStr = String(cryptoManager.decryptBytes(encrypted), Charsets.UTF_8)
            val array = JSONArray(jsonStr)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        VaultFileItem(
                            id = obj.optString("id"),
                            encryptedFileName = obj.optString("encryptedFileName"),
                            originalName = obj.optString("originalName"),
                            mimeType = obj.optString("mimeType", "application/octet-stream"),
                            category = VaultCategory.fromRaw(obj.optString("category")),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            addedAtMillis = obj.optLong("addedAtMillis", 0L),
                            folderSlot = obj.optString("folderSlot", VaultFileItem.FOLDER_SLOT_INTERNAL)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeEncryptedIndex(items: List<VaultFileItem>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("encryptedFileName", item.encryptedFileName)
                    put("originalName", item.originalName)
                    put("mimeType", item.mimeType)
                    put("category", item.category.name)
                    put("sizeBytes", item.sizeBytes)
                    put("addedAtMillis", item.addedAtMillis)
                    put("folderSlot", item.folderSlot)
                }
            )
        }
        val encrypted = cryptoManager.encryptBytes(array.toString().toByteArray(Charsets.UTF_8))

        // Always keep fast internal mirror
        runCatching { internalIndexFile.writeBytes(encrypted) }

        // Also persist encrypted index inside TaskSyncData folder so reinstalls auto-detect all files!
        val persistentDir = getActivePersistentDataDir()
        if (persistentDir != null && persistentDir.canWrite()) {
            runCatching {
                val existingDoc = persistentDir.findFile(indexFileName)
                val targetDoc = existingDoc
                    ?: persistentDir.createFile("application/octet-stream", indexFileName)
                if (targetDoc != null) {
                    appContext.contentResolver.openOutputStream(targetDoc.uri, "wt")?.use { out ->
                        out.write(encrypted)
                    }
                }
            }
        }
    }

    private companion object {
        const val KEY_TREE_URI = "saf_tree_uri"
        const val KEY_STORAGE_MODE = "vault_storage_mode"
        const val APP_DATA_SUBFOLDER = "TaskSyncData"
        const val ZIP_ENTRY_KEY_BACKUP = "vault_key_backup.json"
        const val ZIP_ENTRY_INDEX = "vault_index.enc"
        const val ZIP_ENTRY_FILES_PREFIX = "files/"
    }
}

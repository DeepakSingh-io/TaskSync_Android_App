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
import java.io.File
import java.util.UUID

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
                val fileUris = sourceRoot.listFiles()
                    .filter { doc ->
                        doc.isFile &&
                            doc.name?.endsWith(".enc", ignoreCase = true) != true &&
                            doc.name != ".nomedia"
                    }
                    .map { it.uri }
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
    }
}

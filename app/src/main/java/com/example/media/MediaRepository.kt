package com.example.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Xml
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.example.friends.CallAudioRecorder
import com.example.security.SecurityHardeningHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipInputStream

class MediaRepository(private val appContext: Context) {

    companion object {
        private const val PREFS_NAME = "tasksync_media_library_prefs"
        private const val KEY_PICKED_URIS = "picked_document_uris"
        private const val KEY_DOC_FOLDER_URIS = "picked_document_folder_uris"
        private const val KEY_PROGRAM_FOLDER_URIS = "picked_program_folder_uris"
        private const val KEY_PROGRAM_FILE_URIS = "picked_program_file_uris"
        private const val MAX_TEXT_READ_BYTES = 4 * 1024 * 1024 // 4 MB cap for smooth text/OOXML reader
        private const val MEDIA_DOCS_CACHE_DIR = "media_docs"

        fun requiredRuntimePermissions(): Array<String> {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                arrayOf(
                    Manifest.permission.READ_MEDIA_AUDIO,
                    Manifest.permission.READ_MEDIA_VIDEO
                )
            } else {
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }

        fun hasAudioPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }
        }

        fun hasVideoPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VIDEO
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }
        }

        fun hasAnyMediaPermission(context: Context): Boolean {
            return hasAudioPermission(context) || hasVideoPermission(context)
        }

        fun hasFullFilePermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }
        }

        fun buildAllFilesPermissionIntent(context: Context): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val pkgIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
                if (pkgIntent.resolveActivity(context.packageManager) != null) {
                    pkgIntent
                } else {
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                }
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
            }
        }

        fun defaultSystemFolderInitialUri(): Uri? {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents",
                        "primary:"
                    )
                }.getOrNull()
            } else {
                null
            }
        }
    }

    private val prefs by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun hasLinkedDocumentFolders(): Boolean = getSavedDocFolderUriList().isNotEmpty()

    fun linkedDocumentFolderCount(): Int = getSavedDocFolderUriList().size

    fun hasProgramFilePermission(): Boolean {
        return hasFullFilePermission(appContext) ||
            getSavedProgramFolderUriList().isNotEmpty() ||
            getSavedProgramFileUriList().isNotEmpty() ||
            hasLinkedDocumentFolders()
    }

    suspend fun loadLibrary(): List<LocalMediaItem> = withContext(Dispatchers.IO) {
        val resultByUri = LinkedHashMap<String, LocalMediaItem>()
        val seenSignatures = HashSet<String>()

        fun addUnique(item: LocalMediaItem) {
            val sig = "${item.category.name}|${item.displayName.lowercase(Locale.ROOT)}|${item.sizeBytes}"
            if (resultByUri.containsKey(item.uri.toString())) return
            if (!item.isCallRecording && !item.isPickedManually && !seenSignatures.add(sig)) return
            resultByUri[item.uri.toString()] = item
        }

        // 1. Saved Call Audio Recordings (always available in app-private storage, no permission required)
        loadCallRecordingItems().forEach(::addUnique)

        // 2. Full Device Storage Scan when All Files Access permission is granted
        if (hasFullFilePermission(appContext)) {
            scanFullExternalStorage().forEach(::addUnique)
        }

        // 3. Manually picked files (all docs, media, images, programs & files)
        loadPickedItems().forEach(::addUnique)

        // 4. Persisted SAF System Folders (legacy fallback if linked earlier)
        loadLinkedFolderDocuments().forEach(::addUnique)

        // 5. Device Audio via MediaStore
        if (hasAudioPermission(appContext) || hasFullFilePermission(appContext)) {
            queryAudioStore().forEach(::addUnique)
        }

        // 6. Device Video via MediaStore
        if (hasVideoPermission(appContext) || hasFullFilePermission(appContext)) {
            queryVideoStore().forEach(::addUnique)
        }

        // 7. Device Downloads & Documents via MediaStore (strictly office/reading Documents — never Programs)
        queryDownloadsDocumentsStore()
            .filter { it.category == MediaCategory.DOCUMENTS }
            .forEach(::addUnique)
        queryDocumentsStore()
            .filter { it.category == MediaCategory.DOCUMENTS }
            .forEach(::addUnique)

        // 8. Programs Section — loaded when user has granted Full File Access or Programs Permission
        if (hasProgramFilePermission()) {
            loadGrantedProgramItems().forEach(::addUnique)
        }

        resultByUri.values.sortedWith(
            compareByDescending<LocalMediaItem> { it.isCallRecording }
                .thenByDescending { it.isPickedManually }
                .thenByDescending { it.dateModifiedSec }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
        )
    }

    /**
     * Scans entire external device storage when All Files Access (MANAGE_EXTERNAL_STORAGE on API 30+,
     * READ_EXTERNAL_STORAGE on API <= 29) is granted, using BFS traversal with per-category caps so
     * Audio, Video, Images, Documents (all types), and Programs are all discovered quickly.
     */
    private fun scanFullExternalStorage(): List<LocalMediaItem> {
        val rootDir = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
            ?: return emptyList()
        if (!rootDir.exists() || !rootDir.isDirectory || !rootDir.canRead()) return emptyList()

        val skippedDirs = setOf(
            "android", "cache", "thumbnails", ".thumbnails", "temp", "tmp",
            "lost.dir", ".trash", ".trashed", "databases", "shared_prefs", "miui", "coloros"
        )
        val maxTotal = 3500
        val maxPerCategory = 700
        val maxDepth = 7
        val maxDirs = 500

        val items = mutableListOf<LocalMediaItem>()
        val categoryCounts = mutableMapOf<MediaCategory, Int>()
        val queue = ArrayDeque<Pair<File, Int>>()
        queue.add(rootDir to 0)
        var scannedDirs = 0

        while (queue.isNotEmpty() && items.size < maxTotal && scannedDirs < maxDirs) {
            val (dir, depth) = queue.removeFirst()
            scannedDirs++
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            // Prioritize Documents & Downloads directories first at root so docs appear immediately
            val orderedChildren = if (depth == 0) {
                children.sortedBy { f ->
                    when (f.name.lowercase(Locale.ROOT)) {
                        "documents" -> 0
                        "download", "downloads" -> 1
                        "dcim" -> 2
                        "pictures" -> 3
                        "music", "recordings", "audiobooks", "podcasts" -> 4
                        "movies" -> 5
                        else -> 6
                    }
                }
            } else {
                children.asList()
            }

            for (child in orderedChildren) {
                if (items.size >= maxTotal) break
                val name = child.name
                if (name.isBlank() || name.startsWith(".") || name.endsWith(".enc", ignoreCase = true)) continue
                if (child.isDirectory) {
                    val lower = name.lowercase(Locale.ROOT)
                    if (depth < maxDepth && lower !in skippedDirs && child.canRead()) {
                        queue.addLast(child to (depth + 1))
                    }
                } else if (child.isFile && child.canRead()) {
                    val resolvedMime = MediaFormatClassifier.inferMimeType(name, null)
                    val classified = MediaFormatClassifier.classify(name, resolvedMime) ?: continue
                    val cat = classified.first
                    val catCount = categoryCounts[cat] ?: 0
                    if (catCount >= maxPerCategory) continue
                    items.add(
                        LocalMediaItem(
                            id = "ext_${child.absolutePath.hashCode()}",
                            uri = Uri.fromFile(child),
                            displayName = name,
                            mimeType = resolvedMime,
                            sizeBytes = child.length().coerceAtLeast(0L),
                            durationMillis = 0L,
                            dateModifiedSec = (child.lastModified() / 1000L).coerceAtLeast(0L),
                            category = cat,
                            kind = classified.second,
                            isPickedManually = false,
                            sourceFilePath = child.absolutePath
                        )
                    )
                    categoryCounts[cat] = catCount + 1
                }
            }
        }
        return items
    }

    private fun loadCallRecordingItems(): List<LocalMediaItem> {
        return CallAudioRecorder.listRecordings(appContext).map { rec ->
            LocalMediaItem(
                id = "callrec_${rec.file.absolutePath.hashCode()}",
                uri = Uri.fromFile(rec.file),
                displayName = rec.displayTitle,
                mimeType = "audio/wav",
                sizeBytes = rec.sizeBytes,
                durationMillis = rec.durationSec * 1000L,
                dateModifiedSec = rec.createdAtMillis / 1000L,
                category = MediaCategory.CALL_RECORDINGS,
                kind = MediaFileKind.AUDIO,
                isPickedManually = false,
                isCallRecording = true,
                sourceFilePath = rec.file.absolutePath
            )
        }
    }

    suspend fun deleteCallRecording(filePath: String): Boolean = withContext(Dispatchers.IO) {
        val file = File(filePath)
        CallAudioRecorder.deleteRecording(file)
    }

    suspend fun exportCallRecording(filePath: String, destUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        CallAudioRecorder.exportRecordingToUri(appContext, File(filePath), destUri)
    }

    suspend fun registerPickedUri(uri: Uri): Result<LocalMediaItem> = withContext(Dispatchers.IO) {
        runCatching {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val item = resolveUriMetadata(uri, isPickedManually = true)
                ?: throw IllegalArgumentException("Unsupported or unreadable file selected.")

            val current = getSavedPickedUriList().toMutableList()
            val uriStr = uri.toString()
            current.remove(uriStr)
            current.add(0, uriStr)
            savePickedUriList(current.take(80))
            item
        }
    }

    suspend fun registerDocumentFolder(treeUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val root = DocumentFile.fromTreeUri(appContext, treeUri)
                ?: throw IllegalArgumentException("Could not open selected folder.")
            val current = getSavedDocFolderUriList().toMutableList()
            val uriStr = treeUri.toString()
            current.remove(uriStr)
            current.add(0, uriStr)
            saveDocFolderUriList(current.take(12))

            var count = 0
            collectTreeMediaItemsFast(treeUri, maxTotal = 2000, maxPerCategory = 450) {
                count++
            }
            count
        }
    }

    suspend fun registerProgramFolder(treeUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val root = DocumentFile.fromTreeUri(appContext, treeUri)
                ?: throw IllegalArgumentException("Could not open selected programs folder.")
            val current = getSavedProgramFolderUriList().toMutableList()
            val uriStr = treeUri.toString()
            current.remove(uriStr)
            current.add(0, uriStr)
            saveProgramFolderUriList(current.take(12))

            var count = 0
            collectTreeMediaItemsFast(treeUri, maxTotal = 400, maxPerCategory = 400) { item ->
                if (item.category == MediaCategory.PROGRAMS) count++
            }
            count
        }
    }

    suspend fun registerProgramFile(uri: Uri): Result<LocalMediaItem> = withContext(Dispatchers.IO) {
        runCatching {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val resolved = resolveUriMetadata(uri, isPickedManually = true, forceProgramFallback = true)
                ?: throw IllegalArgumentException("Could not open selected program file.")
            val programItem = resolved.copy(category = MediaCategory.PROGRAMS, kind = MediaFileKind.TEXT)

            val current = getSavedProgramFileUriList().toMutableList()
            val uriStr = uri.toString()
            current.remove(uriStr)
            current.add(0, uriStr)
            saveProgramFileUriList(current.take(80))
            programItem
        }
    }

    suspend fun revokeProgramFilePermission() = withContext(Dispatchers.IO) {
        val allProgramUris = getSavedProgramFolderUriList() + getSavedProgramFileUriList()
        allProgramUris.forEach { uriStr ->
            runCatching {
                appContext.contentResolver.releasePersistableUriPermission(
                    Uri.parse(uriStr),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        saveProgramFolderUriList(emptyList())
        saveProgramFileUriList(emptyList())
    }

    suspend fun removePickedUri(uri: Uri) = withContext(Dispatchers.IO) {
        val uriStr = uri.toString()
        val updated = getSavedPickedUriList().filterNot { it == uriStr }
        savePickedUriList(updated)
        val updatedProg = getSavedProgramFileUriList().filterNot { it == uriStr }
        saveProgramFileUriList(updatedProg)
    }

    private fun getSavedPickedUriList(): List<String> {
        val raw = prefs.getString(KEY_PICKED_URIS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun savePickedUriList(uris: List<String>) {
        prefs.edit().putString(KEY_PICKED_URIS, uris.joinToString("\n")).apply()
    }

    private fun getSavedDocFolderUriList(): List<String> {
        val raw = prefs.getString(KEY_DOC_FOLDER_URIS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun saveDocFolderUriList(uris: List<String>) {
        prefs.edit().putString(KEY_DOC_FOLDER_URIS, uris.joinToString("\n")).apply()
    }

    private fun getSavedProgramFolderUriList(): List<String> {
        val raw = prefs.getString(KEY_PROGRAM_FOLDER_URIS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun saveProgramFolderUriList(uris: List<String>) {
        prefs.edit().putString(KEY_PROGRAM_FOLDER_URIS, uris.joinToString("\n")).apply()
    }

    private fun getSavedProgramFileUriList(): List<String> {
        val raw = prefs.getString(KEY_PROGRAM_FILE_URIS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun saveProgramFileUriList(uris: List<String>) {
        prefs.edit().putString(KEY_PROGRAM_FILE_URIS, uris.joinToString("\n")).apply()
    }

    private fun loadGrantedProgramItems(): List<LocalMediaItem> {
        val items = mutableListOf<LocalMediaItem>()
        val validFiles = mutableListOf<String>()
        for (uriStr in getSavedProgramFileUriList()) {
            val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
            val resolved = runCatching {
                resolveUriMetadata(uri, isPickedManually = true, forceProgramFallback = true)
            }.getOrNull()
            if (resolved != null) {
                items.add(resolved.copy(category = MediaCategory.PROGRAMS, kind = MediaFileKind.TEXT))
                validFiles.add(uriStr)
            }
        }
        if (validFiles.size != getSavedProgramFileUriList().size) {
            saveProgramFileUriList(validFiles)
        }

        val validFolders = mutableListOf<String>()
        for (uriStr in getSavedProgramFolderUriList()) {
            val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
            val root = runCatching { DocumentFile.fromTreeUri(appContext, treeUri) }.getOrNull()
            if (root != null && root.exists() && root.isDirectory) {
                validFolders.add(uriStr)
                collectTreeMediaItemsFast(treeUri, maxTotal = (400 - items.size).coerceAtLeast(0), maxPerCategory = 400) { item ->
                    if (item.category == MediaCategory.PROGRAMS) {
                        items.add(item)
                    }
                }
            }
        }
        if (validFolders.size != getSavedProgramFolderUriList().size) {
            saveProgramFolderUriList(validFolders)
        }
        return items
    }

    private fun loadLinkedFolderDocuments(): List<LocalMediaItem> {
        val items = mutableListOf<LocalMediaItem>()
        val validUris = mutableListOf<String>()
        val remainingGlobal = 2500
        for (uriStr in getSavedDocFolderUriList()) {
            val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
            val root = runCatching { DocumentFile.fromTreeUri(appContext, treeUri) }.getOrNull()
            if (root != null && root.exists() && root.isDirectory) {
                validUris.add(uriStr)
                collectTreeMediaItemsFast(
                    treeUri = treeUri,
                    maxTotal = (remainingGlobal - items.size).coerceAtLeast(0),
                    maxPerCategory = 450
                ) { item ->
                    items.add(item)
                }
            }
        }
        if (validUris.size != getSavedDocFolderUriList().size) {
            saveDocFolderUriList(validUris)
        }
        return items
    }

    /**
     * Fast single-IPC-per-directory SAF tree scanner using DocumentsContract cursor queries
     * with BFS directory traversal and per-category caps so Documents & Downloads are NEVER
     * starved out when a folder also contains hundreds of photos or videos.
     */
    private fun collectTreeMediaItemsFast(
        treeUri: Uri,
        maxTotal: Int,
        maxPerCategory: Int,
        maxDepth: Int = 6,
        onItem: (LocalMediaItem) -> Unit
    ) {
        if (maxTotal <= 0) return
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (rootDocId.isNullOrBlank()) {
            val root = runCatching { DocumentFile.fromTreeUri(appContext, treeUri) }.getOrNull() ?: return
            collectFolderMediaItemsFallback(root, depth = 0, limit = maxTotal, onItem = onItem)
            return
        }

        val skippedDirs = setOf(
            "android", "cache", "thumbnails", ".thumbnails", "temp", "tmp",
            "lost.dir", ".trash", ".trashed", "databases", "shared_prefs"
        )
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(rootDocId to 0)
        val categoryCounts = mutableMapOf<MediaCategory, Int>()
        var totalCollected = 0
        var scannedDirs = 0

        while (queue.isNotEmpty() && totalCollected < maxTotal && scannedDirs < 300) {
            val (parentDocId, depth) = queue.removeFirst()
            scannedDirs++
            val childrenUri = runCatching {
                DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            }.getOrNull() ?: continue

            val cursorOk = runCatching {
                appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                    while (cursor.moveToNext() && totalCollected < maxTotal) {
                        val docId = if (idIdx >= 0) cursor.getString(idIdx) else null
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                        if (docId.isNullOrBlank() || name.isNullOrBlank()) continue
                        if (name.startsWith(".") || name.endsWith(".enc", ignoreCase = true)) continue

                        val rawMime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                        if (rawMime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            val lowerDir = name.lowercase(Locale.ROOT)
                            if (depth < maxDepth && lowerDir !in skippedDirs) {
                                queue.addLast(docId to (depth + 1))
                            }
                            continue
                        }

                        val resolvedMime = MediaFormatClassifier.inferMimeType(name, rawMime)
                        val classified = MediaFormatClassifier.classify(name, resolvedMime) ?: continue
                        val cat = classified.first
                        val currentCatCount = categoryCounts[cat] ?: 0
                        if (currentCatCount >= maxPerCategory) continue

                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            cursor.getLong(sizeIdx).coerceAtLeast(0L)
                        } else 0L
                        val modMs = if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                            cursor.getLong(modIdx).coerceAtLeast(0L)
                        } else 0L

                        onItem(
                            LocalMediaItem(
                                id = "saf_${docUri.toString().hashCode()}",
                                uri = docUri,
                                displayName = name,
                                mimeType = resolvedMime,
                                sizeBytes = size,
                                durationMillis = 0L,
                                dateModifiedSec = modMs / 1000L,
                                category = cat,
                                kind = classified.second,
                                isPickedManually = false
                            )
                        )
                        categoryCounts[cat] = currentCatCount + 1
                        totalCollected++
                    }
                    true
                } ?: false
            }.getOrDefault(false)

            if (!cursorOk && depth == 0 && totalCollected == 0) {
                val root = runCatching { DocumentFile.fromTreeUri(appContext, treeUri) }.getOrNull()
                if (root != null) {
                    collectFolderMediaItemsFallback(root, depth = 0, limit = maxTotal, onItem = onItem)
                }
                return
            }
        }
    }

    private fun collectFolderMediaItemsFallback(
        dir: DocumentFile,
        depth: Int,
        limit: Int,
        onItem: (LocalMediaItem) -> Unit
    ) {
        if (depth > 4 || limit <= 0) return
        var collected = 0
        val children = runCatching { dir.listFiles() }.getOrNull().orEmpty()
        for (child in children) {
            if (collected >= limit) break
            val name = child.name ?: continue
            if (name.startsWith(".") || name.endsWith(".enc", ignoreCase = true)) continue
            if (child.isDirectory) {
                if (name.equals("Android", ignoreCase = true) || name.equals("cache", ignoreCase = true)) continue
                collectFolderMediaItemsFallback(child, depth + 1, limit - collected) { item ->
                    if (collected < limit) {
                        onItem(item)
                        collected++
                    }
                }
            } else if (child.isFile) {
                val rawMime = child.type
                val resolvedMime = MediaFormatClassifier.inferMimeType(name, rawMime)
                val classified = MediaFormatClassifier.classify(name, resolvedMime) ?: continue
                onItem(
                    LocalMediaItem(
                        id = "saf_${child.uri.toString().hashCode()}",
                        uri = child.uri,
                        displayName = name,
                        mimeType = resolvedMime,
                        sizeBytes = child.length().coerceAtLeast(0L),
                        durationMillis = 0L,
                        dateModifiedSec = (child.lastModified() / 1000L).coerceAtLeast(0L),
                        category = classified.first,
                        kind = classified.second,
                        isPickedManually = false
                    )
                )
                collected++
            }
        }
    }

    private fun loadPickedItems(): List<LocalMediaItem> {
        val validItems = mutableListOf<LocalMediaItem>()
        val validUris = mutableListOf<String>()
        for (uriStr in getSavedPickedUriList()) {
            val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
            val resolved = runCatching { resolveUriMetadata(uri, isPickedManually = true) }.getOrNull()
            if (resolved != null) {
                validItems.add(resolved)
                validUris.add(uriStr)
            }
        }
        if (validUris.size != getSavedPickedUriList().size) {
            savePickedUriList(validUris)
        }
        return validItems
    }

    private fun resolveUriMetadata(
        uri: Uri,
        isPickedManually: Boolean,
        forceProgramFallback: Boolean = false
    ): LocalMediaItem? {
        val resolver = appContext.contentResolver
        var displayName = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
            ?: "Selected File"
        var sizeBytes = 0L

        runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                }
            }
        }

        val rawMime = runCatching { resolver.getType(uri) }.getOrNull()
        val resolvedMime = MediaFormatClassifier.inferMimeType(displayName, rawMime)
        val classified = MediaFormatClassifier.classify(displayName, resolvedMime)
            ?: if (forceProgramFallback) {
                MediaCategory.PROGRAMS to MediaFileKind.TEXT
            } else {
                MediaCategory.DOCUMENTS to MediaFileKind.TEXT
            }

        return LocalMediaItem(
            id = "picked_${uri.toString().hashCode()}",
            uri = uri,
            displayName = displayName,
            mimeType = resolvedMime,
            sizeBytes = sizeBytes,
            durationMillis = 0L,
            dateModifiedSec = System.currentTimeMillis() / 1000L,
            category = classified.first,
            kind = classified.second,
            isPickedManually = isPickedManually
        )
    }

    private fun queryAudioStore(): List<LocalMediaItem> {
        val items = mutableListOf<LocalMediaItem>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_MODIFIED
        )
        val sortOrder = "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"
        runCatching {
            appContext.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)

                while (cursor.moveToNext() && items.size < 250) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    val size = cursor.getLong(sizeCol)
                    if (size <= 0L) continue
                    val rawMime = cursor.getString(mimeCol)
                    val mime = MediaFormatClassifier.inferMimeType(name, rawMime)
                    val duration = cursor.getLong(durCol).coerceAtLeast(0L)
                    val modified = cursor.getLong(modCol).coerceAtLeast(0L)
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        id
                    )
                    items.add(
                        LocalMediaItem(
                            id = "audio_$id",
                            uri = contentUri,
                            displayName = name,
                            mimeType = mime,
                            sizeBytes = size,
                            durationMillis = duration,
                            dateModifiedSec = modified,
                            category = MediaCategory.AUDIO,
                            kind = MediaFileKind.AUDIO
                        )
                    )
                }
            }
        }
        return items
    }

    private fun queryVideoStore(): List<LocalMediaItem> {
        val items = mutableListOf<LocalMediaItem>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.DATE_MODIFIED
        )
        val sortOrder = "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
        runCatching {
            appContext.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)

                while (cursor.moveToNext() && items.size < 250) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    val size = cursor.getLong(sizeCol)
                    if (size <= 0L) continue
                    val rawMime = cursor.getString(mimeCol)
                    val mime = MediaFormatClassifier.inferMimeType(name, rawMime)
                    val duration = cursor.getLong(durCol).coerceAtLeast(0L)
                    val modified = cursor.getLong(modCol).coerceAtLeast(0L)
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        id
                    )
                    items.add(
                        LocalMediaItem(
                            id = "video_$id",
                            uri = contentUri,
                            displayName = name,
                            mimeType = mime,
                            sizeBytes = size,
                            durationMillis = duration,
                            dateModifiedSec = modified,
                            category = MediaCategory.VIDEO,
                            kind = MediaFileKind.VIDEO
                        )
                    )
                }
            }
        }
        return items
    }

    private fun queryDownloadsDocumentsStore(): List<LocalMediaItem> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val items = mutableListOf<LocalMediaItem>()
        val downloadsUri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.DATE_MODIFIED
        )
        val sortOrder = "${MediaStore.Downloads.DATE_MODIFIED} DESC"

        runCatching {
            appContext.contentResolver.query(
                downloadsUri,
                projection,
                "${MediaStore.Downloads.SIZE} > 0",
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)

                while (cursor.moveToNext() && items.size < 250) {
                    val name = cursor.getString(nameCol) ?: continue
                    val rawMime = cursor.getString(mimeCol)
                    val resolvedMime = MediaFormatClassifier.inferMimeType(name, rawMime)
                    val classified = MediaFormatClassifier.classify(name, resolvedMime) ?: continue
                    if (classified.first != MediaCategory.DOCUMENTS) continue

                    val id = cursor.getLong(idCol)
                    val size = cursor.getLong(sizeCol)
                    val modified = cursor.getLong(modCol).coerceAtLeast(0L)
                    val contentUri = ContentUris.withAppendedId(downloadsUri, id)

                    items.add(
                        LocalMediaItem(
                            id = "dl_doc_$id",
                            uri = contentUri,
                            displayName = name,
                            mimeType = resolvedMime,
                            sizeBytes = size,
                            durationMillis = 0L,
                            dateModifiedSec = modified,
                            category = MediaCategory.DOCUMENTS,
                            kind = classified.second
                        )
                    )
                }
            }
        }
        return items
    }

    private fun queryDocumentsStore(): List<LocalMediaItem> {
        val items = mutableListOf<LocalMediaItem>()
        val filesUri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED
        )
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"

        runCatching {
            appContext.contentResolver.query(
                filesUri,
                projection,
                "${MediaStore.Files.FileColumns.SIZE} > 0",
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)

                while (cursor.moveToNext() && items.size < 250) {
                    val name = cursor.getString(nameCol) ?: continue
                    val rawMime = cursor.getString(mimeCol)
                    val resolvedMime = MediaFormatClassifier.inferMimeType(name, rawMime)
                    val classified = MediaFormatClassifier.classify(name, resolvedMime) ?: continue
                    if (classified.first != MediaCategory.DOCUMENTS) continue

                    val id = cursor.getLong(idCol)
                    val size = cursor.getLong(sizeCol)
                    val modified = cursor.getLong(modCol).coerceAtLeast(0L)
                    val contentUri = ContentUris.withAppendedId(filesUri, id)

                    items.add(
                        LocalMediaItem(
                            id = "doc_$id",
                            uri = contentUri,
                            displayName = name,
                            mimeType = resolvedMime,
                            sizeBytes = size,
                            durationMillis = 0L,
                            dateModifiedSec = modified,
                            category = MediaCategory.DOCUMENTS,
                            kind = classified.second
                        )
                    )
                }
            }
        }
        return items
    }

    /**
     * Reads plain text, JSON, code, RTF, OOXML (.docx, .xlsx, .pptx) and ODF (.odt, .ods, .odp)
     * documents cleanly for native in-app reading.
     */
    suspend fun readTextDocument(uri: Uri, prettyJson: Boolean = false): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val input = if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                    File(uri.path!!).inputStream()
                } else {
                    appContext.contentResolver.openInputStream(uri)
                } ?: throw IllegalStateException("Unable to open document stream.")

                var truncated = false
                val rawBytes = input.use { stream ->
                    val buffer = ByteArray(8192)
                    val out = ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        val allowed = (MAX_TEXT_READ_BYTES - total).coerceAtMost(read)
                        if (allowed > 0) {
                            out.write(buffer, 0, allowed)
                            total += allowed
                        }
                        if (total >= MAX_TEXT_READ_BYTES) {
                            truncated = true
                            break
                        }
                    }
                    out.toByteArray()
                }

                // 1. Detect ZIP-based Office / OpenDocument formats by PK magic bytes
                if (rawBytes.size >= 4 &&
                    rawBytes[0] == 0x50.toByte() &&
                    rawBytes[1] == 0x4B.toByte() &&
                    rawBytes[2] == 0x03.toByte() &&
                    rawBytes[3] == 0x04.toByte()
                ) {
                    val extracted = extractZipOfficeDocumentText(rawBytes)
                    if (!extracted.isNullOrBlank()) {
                        return@runCatching extracted
                    }
                }

                // 2. Decode text with BOM awareness (UTF-16LE, UTF-16BE, UTF-8)
                val decodedRaw = decodeTextWithBom(rawBytes)

                // 3. Detect RTF documents
                val processed = if (decodedRaw.trimStart().startsWith("{\\rtf", ignoreCase = true)) {
                    stripRtfToPlainText(decodedRaw)
                } else if (prettyJson) {
                    formatJsonIfValid(decodedRaw)
                } else {
                    decodedRaw
                }

                if (truncated) {
                    "$processed\n\n— Document truncated at 4 MB for smooth preview —"
                } else {
                    processed
                }
            }
        }

    private fun decodeTextWithBom(bytes: ByteArray): String {
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) {
                return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
            }
            if (b0 == 0xFE && b1 == 0xFF) {
                return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
            }
            if (bytes.size >= 3 && b0 == 0xEF && b1 == 0xBB && (bytes[2].toInt() and 0xFF) == 0xBF) {
                return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
            }
        }
        return String(bytes, StandardCharsets.UTF_8)
    }

    private fun extractZipOfficeDocumentText(zipBytes: ByteArray): String? {
        val entries = LinkedHashMap<String, ByteArray>()
        runCatching {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    val interesting = name == "word/document.xml" ||
                        name == "xl/sharedStrings.xml" ||
                        (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml")) ||
                        (name.startsWith("ppt/slides/slide") && name.endsWith(".xml")) ||
                        name == "content.xml"
                    if (interesting && !entry.isDirectory) {
                        val bos = ByteArrayOutputStream()
                        val buf = ByteArray(4096)
                        var n: Int
                        while (zis.read(buf).also { n = it } > 0 && bos.size() < MAX_TEXT_READ_BYTES) {
                            bos.write(buf, 0, n)
                        }
                        entries[name] = bos.toByteArray()
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        // DOCX
        entries["word/document.xml"]?.let { xml ->
            return parseDocxXml(xml)
        }

        // XLSX
        val sheetKeys = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sortedBy { it.substringAfter("sheet").substringBefore(".xml").toIntOrNull() ?: 999 }
        if (sheetKeys.isNotEmpty()) {
            val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseXlsxSharedStrings(it) }.orEmpty()
            return buildString {
                sheetKeys.forEachIndexed { idx, key ->
                    if (idx > 0) append("\n\n")
                    append("=== Sheet ${idx + 1} ===\n")
                    append(parseXlsxSheetXml(entries[key]!!, sharedStrings))
                }
            }.trim()
        }

        // PPTX
        val slideKeys = entries.keys
            .filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
            .sortedBy { it.substringAfter("slide").substringBefore(".xml").toIntOrNull() ?: 999 }
        if (slideKeys.isNotEmpty()) {
            return buildString {
                slideKeys.forEachIndexed { idx, key ->
                    if (idx > 0) append("\n\n")
                    append("=== Slide ${idx + 1} ===\n")
                    append(parseGenericXmlText(entries[key]!!, paragraphTags = setOf("p"), textTags = setOf("t")))
                }
            }.trim()
        }

        // ODT / ODS / ODP
        entries["content.xml"]?.let { xml ->
            return parseGenericXmlText(xml, paragraphTags = setOf("p", "h", "table-row"), textTags = null)
        }

        return null
    }

    private fun parseDocxXml(xmlBytes: ByteArray): String {
        val sb = StringBuilder()
        runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
            var event = parser.eventType
            var inText = false
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        when (tag) {
                            "t" -> inText = true
                            "tab" -> sb.append('\t')
                            "br", "cr" -> sb.append('\n')
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inText) sb.append(parser.text)
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        when (tag) {
                            "t" -> inText = false
                            "p", "tr" -> sb.append('\n')
                            "tc" -> sb.append("  |  ")
                        }
                    }
                }
                event = parser.next()
            }
        }
        return sb.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun parseXlsxSharedStrings(xmlBytes: ByteArray): List<String> {
        val result = mutableListOf<String>()
        runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
            var event = parser.eventType
            var inSi = false
            var inT = false
            val current = StringBuilder()
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        if (tag == "si") {
                            inSi = true
                            current.clear()
                        } else if (inSi && tag == "t") {
                            inT = true
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inSi && inT) current.append(parser.text)
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        if (tag == "t") inT = false
                        else if (tag == "si") {
                            inSi = false
                            result.add(current.toString())
                        }
                    }
                }
                event = parser.next()
            }
        }
        return result
    }

    private fun parseXlsxSheetXml(xmlBytes: ByteArray, sharedStrings: List<String>): String {
        val sb = StringBuilder()
        runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
            var event = parser.eventType
            var cellType = ""
            var inValue = false
            var inInlineText = false
            val rowCells = mutableListOf<String>()
            val cellBuf = StringBuilder()

            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        when (tag) {
                            "row" -> rowCells.clear()
                            "c" -> {
                                cellType = parser.getAttributeValue(null, "t").orEmpty()
                                cellBuf.clear()
                            }
                            "v" -> inValue = true
                            "t" -> inInlineText = true
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inValue || inInlineText) cellBuf.append(parser.text)
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        when (tag) {
                            "v" -> inValue = false
                            "t" -> inInlineText = false
                            "c" -> {
                                val raw = cellBuf.toString().trim()
                                val resolved = if (cellType == "s") {
                                    val idx = raw.toIntOrNull()
                                    if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else raw
                                } else {
                                    raw
                                }
                                if (resolved.isNotEmpty()) rowCells.add(resolved)
                            }
                            "row" -> {
                                if (rowCells.isNotEmpty()) {
                                    sb.append(rowCells.joinToString("  |  ")).append('\n')
                                }
                            }
                        }
                    }
                }
                event = parser.next()
            }
        }
        return sb.toString().trim()
    }

    private fun parseGenericXmlText(
        xmlBytes: ByteArray,
        paragraphTags: Set<String>,
        textTags: Set<String>?
    ): String {
        val sb = StringBuilder()
        runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
            var event = parser.eventType
            var captureText = textTags == null
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        if (textTags != null && tag in textTags) captureText = true
                        if (tag == "tab") sb.append('\t')
                        if (tag == "line-break" || tag == "br") sb.append('\n')
                    }
                    XmlPullParser.TEXT -> {
                        if (captureText) {
                            val txt = parser.text
                            if (!txt.isNullOrEmpty()) sb.append(txt)
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        if (textTags != null && tag in textTags) captureText = false
                        if (tag in paragraphTags) sb.append('\n')
                    }
                }
                event = parser.next()
            }
        }
        return sb.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun stripRtfToPlainText(rtf: String): String {
        val out = StringBuilder()
        var i = 0
        val len = rtf.length
        while (i < len) {
            val ch = rtf[i]
            when (ch) {
                '{', '}' -> i++
                '\\' -> {
                    i++
                    if (i >= len) break
                    val next = rtf[i]
                    when (next) {
                        '\\', '{', '}' -> {
                            out.append(next)
                            i++
                        }
                        '\'' -> {
                            if (i + 2 < len) {
                                val hex = rtf.substring(i + 1, i + 3)
                                val code = hex.toIntOrNull(16)
                                if (code != null) out.append(code.toChar())
                                i += 3
                            } else {
                                i++
                            }
                        }
                        '~' -> {
                            out.append(' ')
                            i++
                        }
                        else -> {
                            val start = i
                            while (i < len && rtf[i].isLetter()) i++
                            val word = rtf.substring(start, i)
                            // Skip optional numeric parameter
                            if (i < len && (rtf[i] == '-' || rtf[i].isDigit())) {
                                i++
                                while (i < len && rtf[i].isDigit()) i++
                            }
                            if (i < len && rtf[i] == ' ') i++
                            when (word) {
                                "par", "line" -> out.append('\n')
                                "tab" -> out.append('\t')
                            }
                        }
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun formatJsonIfValid(raw: String): String {
        val trimmed = raw.trim()
        return runCatching {
            when {
                trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
                trimmed.startsWith("[") -> JSONArray(trimmed).toString(2)
                else -> raw
            }
        }.getOrDefault(raw)
    }

    /**
     * Opens a guaranteed-seekable ParcelFileDescriptor for Android's PdfRenderer.
     * For `content://` URIs, copies the PDF into `cacheDir/media_docs` first so non-seekable
     * document providers (Drive, Downloads, SAF) never fail inside `PdfRenderer`.
     */
    suspend fun openPdfFileDescriptor(item: LocalMediaItem): Result<Pair<ParcelFileDescriptor, File?>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (item.uri.scheme.equals("file", ignoreCase = true) && !item.uri.path.isNullOrBlank()) {
                    val f = File(item.uri.path!!)
                    return@runCatching ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) to null
                }

                // Always copy content:// PDFs to local seekable cache file for 100% reliable PdfRenderer
                val cached = copyUriToCacheFile(item)
                val cachedPfd = ParcelFileDescriptor.open(cached, ParcelFileDescriptor.MODE_READ_ONLY)
                cachedPfd to cached
            }
        }

    /**
     * Copies the document into `cacheDir/media_docs` and builds a FileProvider ACTION_VIEW Intent
     * so external apps (e.g., Docs, Sheets, Office viewers) can open files safely.
     */
    suspend fun buildExternalOpenIntent(item: LocalMediaItem): Result<Intent> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cachedFile = copyUriToCacheFile(item)
                val authority = "${appContext.packageName}.vaultprovider"
                val contentUri = FileProvider.getUriForFile(appContext, authority, cachedFile)
                val mime = MediaFormatClassifier.inferMimeType(item.displayName, item.mimeType)
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }

    private fun copyUriToCacheFile(item: LocalMediaItem): File {
        val cacheDir = File(appContext.cacheDir, MEDIA_DOCS_CACHE_DIR).apply { mkdirs() }
        // Clean stale cached previews older than 12 hours to keep cache small
        val cutoff = System.currentTimeMillis() - 12L * 60L * 60L * 1000L
        cacheDir.listFiles()?.forEach { f ->
            if (f.lastModified() < cutoff) runCatching { f.delete() }
        }

        val safeName = SecurityHardeningHelper.sanitizeFileName(item.displayName, "document")
        val uniquePrefix = item.id.hashCode().toUInt().toString(16)
        val target = SecurityHardeningHelper.ensureInsideDirectory(cacheDir, File(cacheDir, "${uniquePrefix}_$safeName"))
        val input = if (item.uri.scheme.equals("file", ignoreCase = true) && !item.uri.path.isNullOrBlank()) {
            File(item.uri.path!!).inputStream()
        } else {
            appContext.contentResolver.openInputStream(item.uri)
        } ?: throw IllegalStateException("Cannot read selected file.")
        input.use { src ->
            FileOutputStream(target).use { dst ->
                src.copyTo(dst)
            }
        }
        return target
    }
}

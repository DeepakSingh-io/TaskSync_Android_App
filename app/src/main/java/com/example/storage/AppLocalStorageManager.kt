package com.example.storage

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.example.friends.ChatMessageType
import java.io.File

/**
 * Unified WhatsApp-style App Storage Manager (Play-Policy compliant, zero dangerous permissions).
 *
 * Stores all persistent user data inside the app's dedicated storage root
 * (`Android/data/<package>/files/MediaChat`, falling back to `filesDir/MediaChat` if external
 * app storage is unavailable):
 * - `MediaChat/Databases/<uid>/`              -> Local 1:1 & Group chat history backups
 * - `MediaChat/Media/MediaChat Images/`       -> Downloaded & sent photos
 * - `MediaChat/Media/MediaChat Video/`        -> Downloaded & sent videos
 * - `MediaChat/Media/MediaChat Audio/`        -> Downloaded & sent voice notes, audio & recordings
 * - `MediaChat/Media/MediaChat Documents/`    -> Downloaded & sent documents
 * - `MediaChat/Media/MediaChat Statuses/`     -> Downloaded status media
 * - `MediaChat/Vault/<uid>/`                  -> AES-256-GCM encrypted Private Vault + `.nomedia`
 */
object AppLocalStorageManager {
    private const val TAG = "AppLocalStorageManager"
    private const val ROOT_FOLDER = "MediaChat"
    private const val DATABASES_FOLDER = "Databases"
    private const val MEDIA_FOLDER = "Media"
    private const val VAULT_FOLDER = "Vault"

    private const val MEDIA_IMAGES = "MediaChat Images"
    private const val MEDIA_VIDEO = "MediaChat Video"
    private const val MEDIA_AUDIO = "MediaChat Audio"
    private const val MEDIA_DOCUMENTS = "MediaChat Documents"
    private const val MEDIA_STATUSES = "MediaChat Statuses"

    data class SavedAppStorageFile(
        val file: File,
        val contentUri: Uri,
        val displayFolder: String,
        val displayName: String
    )

    fun appStorageRoot(context: Context): File {
        val app = context.applicationContext
        val base = app.getExternalFilesDir(null) ?: app.filesDir
        return File(base, ROOT_FOLDER).apply { if (!exists()) mkdirs() }
    }

    fun databasesDir(context: Context, userId: String): File {
        val safeUser = sanitizeSegment(userId, "user")
        return File(File(appStorageRoot(context), DATABASES_FOLDER), safeUser).apply {
            if (!exists()) mkdirs()
        }
    }

    /**
     * Resolves a chat or group history database JSON file inside `MediaChat/Databases/<uid>/`.
     * Transparently migrates any legacy file from `filesDir/local_chat_history/<uid>/<chatId>.json`.
     */
    fun resolveChatHistoryFile(context: Context, userId: String, chatId: String): File {
        val safeUser = sanitizeSegment(userId, "user")
        val safeChat = sanitizeSegment(chatId, "chat")
        val target = File(databasesDir(context, safeUser), "$safeChat.json")
        if (!target.exists()) {
            val legacy = File(File(File(context.applicationContext.filesDir, "local_chat_history"), safeUser), "$safeChat.json")
            if (legacy.exists() && legacy.isFile && legacy.length() > 0L) {
                runCatching {
                    legacy.copyTo(target, overwrite = false)
                    legacy.delete()
                }.onFailure { err ->
                    Log.w(TAG, "Legacy chat history migration fallback for $safeChat: ${err.message}")
                }
            }
        }
        return target
    }

    fun mediaRootDir(context: Context): File =
        File(appStorageRoot(context), MEDIA_FOLDER).apply { if (!exists()) mkdirs() }

    fun mediaCategorySubfolderName(messageType: ChatMessageType): String = when (messageType) {
        ChatMessageType.IMAGE -> MEDIA_IMAGES
        ChatMessageType.VIDEO -> MEDIA_VIDEO
        ChatMessageType.AUDIO -> MEDIA_AUDIO
        ChatMessageType.DOCUMENT, ChatMessageType.TEXT -> MEDIA_DOCUMENTS
    }

    fun mediaCategoryDir(context: Context, messageType: ChatMessageType): File {
        val sub = mediaCategorySubfolderName(messageType)
        return File(mediaRootDir(context), sub).apply { if (!exists()) mkdirs() }
    }

    fun mediaStatusesDir(context: Context): File =
        File(mediaRootDir(context), MEDIA_STATUSES).apply { if (!exists()) mkdirs() }

    fun mediaCategoryDirForMime(context: Context, mimeType: String?): File {
        val lower = mimeType.orEmpty().lowercase()
        val type = when {
            lower.startsWith("image/") -> ChatMessageType.IMAGE
            lower.startsWith("video/") -> ChatMessageType.VIDEO
            lower.startsWith("audio/") -> ChatMessageType.AUDIO
            else -> ChatMessageType.DOCUMENT
        }
        return mediaCategoryDir(context, type)
    }

    /**
     * Returns the unified Private Vault directory `MediaChat/Vault/<uid>/` with `.nomedia`.
     * Automatically migrates any legacy encrypted `.enc` blobs from `filesDir/vault_data_<uid>/`.
     */
    fun vaultUserDir(context: Context, userId: String): File {
        val uidKey = sanitizeSegment(userId.take(24), "user")
        val vaultRoot = File(appStorageRoot(context), VAULT_FOLDER).apply {
            if (!exists()) mkdirs()
            ensureNomedia(this)
        }
        val targetDir = File(vaultRoot, uidKey).apply {
            if (!exists()) mkdirs()
            ensureNomedia(this)
        }
        migrateLegacyVaultDirIfNeeded(context, uidKey, targetDir)
        return targetDir
    }

    /**
     * Returns the unified Private Vault encrypted index file inside `MediaChat/Vault/<uid>/`.
     * Automatically migrates any legacy index from `filesDir/vault_index_<uid>.enc`.
     */
    fun vaultIndexFile(context: Context, userId: String): File {
        val uidKey = sanitizeSegment(userId.take(24), "user")
        val indexName = "vault_index_$uidKey.enc"
        val target = File(vaultUserDir(context, userId), indexName)
        if (!target.exists()) {
            val legacy = File(context.applicationContext.filesDir, indexName)
            if (legacy.exists() && legacy.isFile && legacy.length() > 0L) {
                runCatching {
                    legacy.copyTo(target, overwrite = false)
                }.onFailure { err ->
                    Log.w(TAG, "Legacy vault index copy warning: ${err.message}")
                }
            }
        }
        return target
    }

    private fun migrateLegacyVaultDirIfNeeded(context: Context, uidKey: String, targetDir: File) {
        val legacyDir = File(context.applicationContext.filesDir, "vault_data_$uidKey")
        if (!legacyDir.exists() || !legacyDir.isDirectory) return
        val legacyFiles = legacyDir.listFiles()?.filter { it.isFile && it.name.endsWith(".enc", ignoreCase = true) }.orEmpty()
        if (legacyFiles.isEmpty()) return
        legacyFiles.forEach { legacyFile ->
            val dest = File(targetDir, legacyFile.name)
            if (!dest.exists()) {
                runCatching {
                    legacyFile.copyTo(dest, overwrite = false)
                    legacyFile.delete()
                }.onFailure { err ->
                    Log.w(TAG, "Legacy vault blob migration warning (${legacyFile.name}): ${err.message}")
                }
            }
        }
    }

    fun createPersistentMediaFileTarget(
        context: Context,
        id: String,
        originalName: String,
        mimeType: String
    ): File {
        val dir = mediaCategoryDirForMime(context, mimeType)
        val safeName = sanitizeMediaFileName(originalName, mimeType)
        return File(dir, "${sanitizeSegment(id.take(24), "media")}_$safeName")
    }

    fun saveMediaToAppStorage(
        context: Context,
        sourceFile: File,
        messageType: ChatMessageType,
        fileName: String?,
        mimeType: String?
    ): SavedAppStorageFile {
        require(sourceFile.exists() && sourceFile.length() > 0L) {
            "Downloaded file is empty or missing."
        }
        val targetDir = mediaCategoryDir(context, messageType)
        val folderSub = mediaCategorySubfolderName(messageType)
        val safeMime = mimeType?.takeIf { it.isNotBlank() } ?: defaultMimeFor(messageType)
        val safeName = sanitizeDisplayName(fileName, messageType, safeMime)

        val destFile = resolveUniqueFile(targetDir, safeName, sourceFile)
        if (sourceFile.canonicalPath != destFile.canonicalPath) {
            sourceFile.copyTo(destFile, overwrite = true)
        }

        val contentUri = runCatching {
            val authority = "${context.applicationContext.packageName}.vaultprovider"
            FileProvider.getUriForFile(context.applicationContext, authority, destFile)
        }.getOrElse {
            Uri.fromFile(destFile)
        }

        return SavedAppStorageFile(
            file = destFile,
            contentUri = contentUri,
            displayFolder = "$ROOT_FOLDER/$MEDIA_FOLDER/$folderSub",
            displayName = destFile.name
        )
    }

    fun computeVaultBytes(context: Context, userId: String): Long {
        val unified = dirSize(vaultUserDir(context, userId))
        val legacy = dirSize(File(context.applicationContext.filesDir, "vault_data_${userId.take(24)}"))
        return unified + legacy
    }

    fun computeMediaAndDatabaseBytes(context: Context): Long {
        val root = appStorageRoot(context)
        return dirSize(File(root, MEDIA_FOLDER)) + dirSize(File(root, DATABASES_FOLDER))
    }

    private fun resolveUniqueFile(dir: File, desiredName: String, sourceFile: File): File {
        val candidate = File(dir, desiredName)
        if (!candidate.exists() || candidate.canonicalPath == sourceFile.canonicalPath) {
            return candidate
        }
        if (candidate.length() == sourceFile.length()) {
            return candidate
        }
        val dot = desiredName.lastIndexOf('.')
        val stem = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        for (i in 1..500) {
            val next = File(dir, "${stem}_$i$ext")
            if (!next.exists()) return next
        }
        return File(dir, "${stem}_${System.currentTimeMillis()}$ext")
    }

    private fun ensureNomedia(dir: File) {
        val nomedia = File(dir, ".nomedia")
        if (!nomedia.exists()) {
            runCatching { nomedia.createNewFile() }
        }
    }

    private fun dirSize(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    private fun sanitizeSegment(raw: String, fallback: String): String {
        val clean = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").trim('_')
        return clean.ifBlank { fallback }
    }

    private fun defaultMimeFor(type: ChatMessageType): String = when (type) {
        ChatMessageType.IMAGE -> "image/jpeg"
        ChatMessageType.VIDEO -> "video/mp4"
        ChatMessageType.AUDIO -> "audio/mp4"
        ChatMessageType.DOCUMENT -> "application/octet-stream"
        ChatMessageType.TEXT -> "text/plain"
    }

    private fun sanitizeMediaFileName(rawName: String, mimeType: String): String {
        val clean = rawName
            .trim()
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
            .take(80)
            .ifBlank { "file_${System.currentTimeMillis()}" }
        if (clean.contains('.')) return clean
        val ext = extensionForMime(mimeType, ChatMessageType.DOCUMENT)
        return "$clean$ext"
    }

    private fun sanitizeDisplayName(
        rawName: String?,
        messageType: ChatMessageType,
        mimeType: String
    ): String {
        val cleaned = rawName
            ?.trim()
            ?.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
            ?.take(120)
            ?.takeIf { it.isNotBlank() }

        val ext = if (cleaned != null && cleaned.contains('.')) {
            ""
        } else {
            extensionForMime(mimeType, messageType)
        }

        val stem = cleaned ?: when (messageType) {
            ChatMessageType.IMAGE -> "MediaChat_IMG_${System.currentTimeMillis()}"
            ChatMessageType.VIDEO -> "MediaChat_VID_${System.currentTimeMillis()}"
            ChatMessageType.AUDIO -> "MediaChat_AUD_${System.currentTimeMillis()}"
            else -> "MediaChat_DOC_${System.currentTimeMillis()}"
        }
        return "$stem$ext"
    }

    private fun extensionForMime(mimeType: String, messageType: ChatMessageType): String = when {
        mimeType.contains("png", ignoreCase = true) -> ".png"
        mimeType.contains("webp", ignoreCase = true) -> ".webp"
        mimeType.contains("jpeg", ignoreCase = true) || mimeType.contains("jpg", ignoreCase = true) -> ".jpg"
        mimeType.contains("mp4", ignoreCase = true) && messageType == ChatMessageType.VIDEO -> ".mp4"
        mimeType.contains("webm", ignoreCase = true) -> ".webm"
        mimeType.contains("mpeg", ignoreCase = true) -> ".mp3"
        mimeType.contains("ogg", ignoreCase = true) -> ".ogg"
        mimeType.contains("mp4", ignoreCase = true) || mimeType.contains("m4a", ignoreCase = true) -> ".m4a"
        mimeType.contains("pdf", ignoreCase = true) -> ".pdf"
        mimeType.contains("wordprocessingml", ignoreCase = true) -> ".docx"
        messageType == ChatMessageType.IMAGE -> ".jpg"
        messageType == ChatMessageType.VIDEO -> ".mp4"
        messageType == ChatMessageType.AUDIO -> ".m4a"
        else -> ".bin"
    }
}

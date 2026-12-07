package com.example.friends

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Zero-permission scoped MediaStore saver that copies downloaded chat attachments
 * (photos, videos, audio, documents) directly into the user's visible local device storage:
 * - Images    -> Pictures/MediaChat
 * - Videos    -> Movies/MediaChat
 * - Audio     -> Music/MediaChat
 * - Documents -> Download/MediaChat
 */
object DeviceMediaStorageSaver {
    private const val TAG = "DeviceMediaStorageSaver"
    private const val FOLDER_NAME = "MediaChat"

    data class SavedDeviceMedia(
        val contentUri: Uri,
        val displayFolder: String,
        val displayName: String
    )

    suspend fun saveToLocalDeviceStorage(
        context: Context,
        sourceFile: File,
        messageType: ChatMessageType,
        fileName: String?,
        mimeType: String?
    ): Result<SavedDeviceMedia> = withContext(Dispatchers.IO) {
        runCatching {
            require(sourceFile.exists() && sourceFile.length() > 0L) {
                "Downloaded file is empty or missing."
            }
            val safeMime = mimeType?.takeIf { it.isNotBlank() } ?: defaultMimeFor(messageType)
            val safeName = sanitizeDisplayName(
                rawName = fileName,
                messageType = messageType,
                mimeType = safeMime
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val (collection, relativePath, folderLabel) = when (messageType) {
                    ChatMessageType.IMAGE -> Triple(
                        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        "${Environment.DIRECTORY_PICTURES}/$FOLDER_NAME",
                        "Pictures/$FOLDER_NAME"
                    )
                    ChatMessageType.VIDEO -> Triple(
                        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        "${Environment.DIRECTORY_MOVIES}/$FOLDER_NAME",
                        "Movies/$FOLDER_NAME"
                    )
                    ChatMessageType.AUDIO -> Triple(
                        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        "${Environment.DIRECTORY_MUSIC}/$FOLDER_NAME",
                        "Music/$FOLDER_NAME"
                    )
                    else -> Triple(
                        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER_NAME",
                        "Downloads/$FOLDER_NAME"
                    )
                }

                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                    put(MediaStore.MediaColumns.MIME_TYPE, safeMime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }

                val resolver = context.contentResolver
                val insertedUri = resolver.insert(collection, values)
                    ?: throw IllegalStateException("Could not create MediaStore entry in $folderLabel")

                try {
                    resolver.openOutputStream(insertedUri)?.use { out ->
                        sourceFile.inputStream().use { input ->
                            input.copyTo(out)
                        }
                    } ?: throw IllegalStateException("Unable to open output stream for $safeName")

                    val completeValues = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    resolver.update(insertedUri, completeValues, null, null)
                } catch (e: Exception) {
                    runCatching { resolver.delete(insertedUri, null, null) }
                    throw e
                }

                SavedDeviceMedia(
                    contentUri = insertedUri,
                    displayFolder = folderLabel,
                    displayName = safeName
                )
            } else {
                // Pre-Android 10 fallback into app-scoped external media directory (no broad storage permission required)
                val envType = when (messageType) {
                    ChatMessageType.IMAGE -> Environment.DIRECTORY_PICTURES
                    ChatMessageType.VIDEO -> Environment.DIRECTORY_MOVIES
                    ChatMessageType.AUDIO -> Environment.DIRECTORY_MUSIC
                    else -> Environment.DIRECTORY_DOWNLOADS
                }
                val baseDir = context.getExternalFilesDir(envType) ?: context.filesDir
                val targetDir = File(baseDir, FOLDER_NAME).apply { mkdirs() }
                val outFile = File(targetDir, safeName)
                sourceFile.copyTo(outFile, overwrite = true)
                SavedDeviceMedia(
                    contentUri = Uri.fromFile(outFile),
                    displayFolder = "$envType/$FOLDER_NAME",
                    displayName = safeName
                )
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed saving downloaded file to local storage: ${err.message}")
        }
    }

    private fun defaultMimeFor(type: ChatMessageType): String = when (type) {
        ChatMessageType.IMAGE -> "image/jpeg"
        ChatMessageType.VIDEO -> "video/mp4"
        ChatMessageType.AUDIO -> "audio/mp4"
        ChatMessageType.DOCUMENT -> "application/octet-stream"
        ChatMessageType.TEXT -> "text/plain"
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

        val ext = when {
            cleaned != null && cleaned.contains('.') -> ""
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

        val stem = cleaned ?: when (messageType) {
            ChatMessageType.IMAGE -> "MediaChat_IMG_${System.currentTimeMillis()}"
            ChatMessageType.VIDEO -> "MediaChat_VID_${System.currentTimeMillis()}"
            ChatMessageType.AUDIO -> "MediaChat_AUD_${System.currentTimeMillis()}"
            else -> "MediaChat_DOC_${System.currentTimeMillis()}"
        }
        return "$stem$ext"
    }
}

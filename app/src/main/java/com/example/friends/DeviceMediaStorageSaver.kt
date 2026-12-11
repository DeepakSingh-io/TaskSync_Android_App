package com.example.friends

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.storage.AppLocalStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * WhatsApp-style App Storage media saver.
 *
 * Everything downloaded from the app (photos, videos, voice notes, documents, call recordings)
 * is stored automatically inside the app's unified local storage structure:
 * - `MediaChat/Media/MediaChat Images`
 * - `MediaChat/Media/MediaChat Video`
 * - `MediaChat/Media/MediaChat Audio`
 * - `MediaChat/Media/MediaChat Documents`
 *
 * Requires zero dangerous storage permissions (Play-Policy compliant).
 */
object DeviceMediaStorageSaver {
    private const val TAG = "DeviceMediaStorageSaver"

    data class SavedDeviceMedia(
        val contentUri: Uri,
        val displayFolder: String,
        val displayName: String,
        val localFilePath: String = ""
    )

    suspend fun saveToLocalDeviceStorage(
        context: Context,
        sourceFile: File,
        messageType: ChatMessageType,
        fileName: String?,
        mimeType: String?
    ): Result<SavedDeviceMedia> = withContext(Dispatchers.IO) {
        runCatching {
            val saved = AppLocalStorageManager.saveMediaToAppStorage(
                context = context,
                sourceFile = sourceFile,
                messageType = messageType,
                fileName = fileName,
                mimeType = mimeType
            )
            SavedDeviceMedia(
                contentUri = saved.contentUri,
                displayFolder = saved.displayFolder,
                displayName = saved.displayName,
                localFilePath = saved.file.absolutePath
            )
        }.onFailure { err ->
            Log.w(TAG, "Failed saving downloaded file to app storage: ${err.message}")
        }
    }
}

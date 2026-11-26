package com.example.friends

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedMediaPayload(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationSec: Int = 0,
    val thumbnailBase64: String? = null
)

/**
 * Handles zero-permission media reading (Photo Picker / SAF), compression, video thumbnail
 * extraction, chunking for Firestore transport, voice recording, and safe FileProvider viewing.
 */
object MediaAttachmentHelper {
    const val MAX_INLINE_RAW_BYTES = 420 * 1024 // ~560 KB Base64 -> fits comfortably inline in 1 MiB doc
    const val CHUNK_RAW_BYTES = 380 * 1024      // ~507 KB Base64 per chunk -> safe under 750 KB rule cap
    const val MAX_TOTAL_RAW_BYTES = 3_800_000   // Up to 10 chunks (~3.8 MB raw audio/video/docx)

    fun compressAvatarToBase64(context: Context, uri: Uri): Result<String> = runCatching {
        val bitmap = decodeScaledBitmap(context, uri, maxDimension = 256)
            ?: error("Could not decode selected photo.")
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 78, out)
        bitmap.recycle()
        val bytes = out.toByteArray()
        require(bytes.size <= 80_000) { "Selected avatar image is too large." }
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun decodeBase64Bitmap(base64: String?): Bitmap? {
        if (base64.isNullOrBlank()) return null
        return runCatching {
            val bytes = Base64.decode(base64, Base64.NO_WRAP)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    fun prepareImagePayload(
        context: Context,
        uri: Uri,
        maxDimension: Int = 1080,
        quality: Int = 74
    ): Result<PreparedMediaPayload> = runCatching {
        val fileName = queryDisplayName(context, uri) ?: "photo_${System.currentTimeMillis()}.jpg"
        val bitmap = decodeScaledBitmap(context, uri, maxDimension)
            ?: error("Unable to read image.")
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bitmap.recycle()
        val bytes = out.toByteArray()
        require(bytes.size <= MAX_TOTAL_RAW_BYTES) { "Image is too large to send." }
        PreparedMediaPayload(
            bytes = bytes,
            fileName = if (fileName.endsWith(".jpg", true) || fileName.endsWith(".jpeg", true)) fileName else "$fileName.jpg",
            mimeType = "image/jpeg",
            sizeBytes = bytes.size.toLong()
        )
    }

    fun prepareBinaryPayload(
        context: Context,
        uri: Uri,
        fallbackMimeType: String,
        extractVideoThumbnail: Boolean = false,
        extractAudioOrVideoDuration: Boolean = false
    ): Result<PreparedMediaPayload> = runCatching {
        val resolver = context.contentResolver
        val fileName = queryDisplayName(context, uri) ?: "file_${System.currentTimeMillis()}"
        val detectedMime = resolver.getType(uri)
            ?: guessMimeFromName(fileName)
            ?: fallbackMimeType

        val bytes = resolver.openInputStream(uri)?.use { input ->
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                total += read
                require(total <= MAX_TOTAL_RAW_BYTES) {
                    "File exceeds the 3.8 MB limit for encrypted cloud sharing. Choose a smaller clip or file."
                }
                baos.write(buf, 0, read)
            }
            baos.toByteArray()
        } ?: error("Could not read selected file.")

        require(bytes.isNotEmpty()) { "Selected file is empty." }

        var durationSec = 0
        var thumbB64: String? = null
        if (extractVideoThumbnail || extractAudioOrVideoDuration) {
            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    durationSec = (durMs / 1000L).toInt().coerceIn(0, 3600)
                    if (extractVideoThumbnail) {
                        val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (frame != null) {
                            val scaled = scaleBitmap(frame, 360)
                            val bos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 70, bos)
                            if (scaled !== frame) scaled.recycle()
                            frame.recycle()
                            val tb = bos.toByteArray()
                            if (tb.size <= 100_000) {
                                thumbB64 = Base64.encodeToString(tb, Base64.NO_WRAP)
                            }
                        }
                    }
                } finally {
                    retriever.release()
                }
            }
        }

        PreparedMediaPayload(
            bytes = bytes,
            fileName = fileName.take(180),
            mimeType = detectedMime.take(110),
            sizeBytes = bytes.size.toLong(),
            durationSec = durationSec,
            thumbnailBase64 = thumbB64
        )
    }

    fun splitRawIntoChunks(raw: ByteArray, chunkSize: Int = CHUNK_RAW_BYTES): List<ByteArray> {
        if (raw.isEmpty()) return emptyList()
        val result = ArrayList<ByteArray>()
        var offset = 0
        while (offset < raw.size) {
            val end = (offset + chunkSize).coerceAtMost(raw.size)
            result.add(raw.copyOfRange(offset, end))
            offset = end
        }
        return result
    }

    fun writeTempMediaFile(
        context: Context,
        id: String,
        originalName: String,
        mimeType: String,
        bytes: ByteArray
    ): File {
        val dir = File(context.cacheDir, "chat_media").apply { mkdirs() }
        val safeName = sanitizeFileName(originalName, mimeType)
        val file = File(dir, "${id.take(24)}_$safeName")
        FileOutputStream(file).use { it.write(bytes) }
        return file
    }

    fun buildOpenDocumentIntent(context: Context, file: File, mimeType: String): Intent {
        val authority = "${context.packageName}.vaultprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, file)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun formatByteSize(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }

    fun formatSeconds(seconds: Int): String {
        val m = (seconds.coerceAtLeast(0)) / 60
        val s = (seconds.coerceAtLeast(0)) % 60
        return "%d:%02d".format(m, s)
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        var sampleSize = 1
        val maxSide = max(boundsOpts.outWidth, boundsOpts.outHeight)
        while (maxSide / sampleSize > maxDimension * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val scaled = scaleBitmap(decoded, maxDimension)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private fun scaleBitmap(src: Bitmap, maxDimension: Int): Bitmap {
        val maxSide = max(src.width, src.height)
        if (maxSide <= maxDimension) return src
        val ratio = maxDimension.toFloat() / maxSide.toFloat()
        val w = (src.width * ratio).roundToInt().coerceAtLeast(1)
        val h = (src.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun guessMimeFromName(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isBlank()) return null
        if (ext == "docx") return "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        if (ext == "doc") return "application/msword"
        if (ext == "pdf") return "application/pdf"
        if (ext == "m4a") return "audio/mp4"
        if (ext == "mp3") return "audio/mpeg"
        if (ext == "mp4") return "video/mp4"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    private fun sanitizeFileName(name: String, mimeType: String): String {
        val cleaned = name.replace(Regex("[^a-zA-Z0-9._\\-]"), "_").take(64).ifBlank { "attachment" }
        if (cleaned.contains('.')) return cleaned
        val ext = when {
            mimeType.contains("wordprocessingml") -> "docx"
            mimeType.contains("pdf") -> "pdf"
            mimeType.startsWith("audio/") -> "m4a"
            mimeType.startsWith("video/") -> "mp4"
            mimeType.startsWith("image/") -> "jpg"
            else -> "bin"
        }
        return "$cleaned.$ext"
    }
}

/**
 * Simple, lifecycle-safe AAC voice recorder for Audio Status and Chat Voice Notes.
 */
class VoiceNoteRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAtMs: Long = 0L

    fun startRecording(): Result<Unit> = runCatching {
        stopAndDiscard()
        val dir = File(context.cacheDir, "chat_media").apply { mkdirs() }
        val file = File(dir, "voice_${System.currentTimeMillis()}.m4a")
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        mr.setAudioSource(MediaRecorder.AudioSource.MIC)
        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        mr.setAudioEncodingBitRate(32_000)
        mr.setAudioSamplingRate(22_050)
        mr.setOutputFile(file.absolutePath)
        mr.prepare()
        mr.start()
        recorder = mr
        outputFile = file
        startedAtMs = System.currentTimeMillis()
    }

    fun stopAndBuildPayload(): Result<PreparedMediaPayload> = runCatching {
        val mr = recorder ?: error("Recorder is not running.")
        val file = outputFile ?: error("No recording file.")
        val durationSec = (((System.currentTimeMillis() - startedAtMs) + 500L) / 1000L).toInt().coerceAtLeast(1)
        runCatching { mr.stop() }
        runCatching { mr.release() }
        recorder = null
        outputFile = null

        val bytes = file.readBytes()
        file.delete()
        require(bytes.isNotEmpty()) { "Recording was empty." }
        require(bytes.size <= MediaAttachmentHelper.MAX_TOTAL_RAW_BYTES) { "Recording too long." }

        PreparedMediaPayload(
            bytes = bytes,
            fileName = "voice_note_${System.currentTimeMillis()}.m4a",
            mimeType = "audio/mp4",
            sizeBytes = bytes.size.toLong(),
            durationSec = durationSec
        )
    }

    fun stopAndDiscard() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { outputFile?.delete() }
        outputFile = null
    }
}

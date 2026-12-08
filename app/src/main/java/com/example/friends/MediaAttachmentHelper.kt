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
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedMediaPayload(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationSec: Int = 0,
    val thumbnailBase64: String? = null,
    val tempFile: File? = null
) {
    val isInlineEligible: Boolean
        get() = tempFile == null && sizeBytes <= MediaAttachmentHelper.MAX_INLINE_RAW_BYTES

    fun cleanupTempFile() {
        runCatching { tempFile?.delete() }
    }
}

/**
 * Handles zero-permission media reading (Photo Picker / SAF), compression, video thumbnail
 * extraction, memory-safe 50 MB chunking for Firestore transport, voice recording, and FileProvider viewing.
 */
object MediaAttachmentHelper {
    const val MAX_INLINE_RAW_BYTES = 420 * 1024        // ~560 KB Base64 -> fits comfortably inline in 1 MiB doc
    const val CHUNK_RAW_BYTES = 500 * 1024             // ~667 KB Base64 per chunk -> safe under 750 KB rule cap
    const val MAX_TOTAL_RAW_BYTES = 50 * 1024 * 1024   // 50 MB limit for chat media/file sharing
    const val MAX_STATUS_VIDEO_RAW_BYTES = 150 * 1024 * 1024 // 150 MB limit for status videos
    const val MAX_CHUNK_COUNT = 120
    const val MAX_STATUS_CHUNK_COUNT = 320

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
        maxDimension: Int? = null,
        quality: Int? = null,
        mediaQuality: MediaShareQuality = MediaShareQuality.STANDARD,
        autoCompress: Boolean = true,
        preserveOriginalFilename: Boolean = true
    ): Result<PreparedMediaPayload> = runCatching {
        val resolvedMaxDim = maxDimension ?: if (autoCompress) {
            when (mediaQuality) {
                MediaShareQuality.DATA_SAVER -> 720
                MediaShareQuality.STANDARD -> 1280
                MediaShareQuality.HIGH -> 1920
            }
        } else {
            2400
        }
        val resolvedQuality = (quality ?: if (autoCompress) mediaQuality.jpegQuality else 94)
            .coerceIn(40, 96)

        val originalName = if (preserveOriginalFilename) queryDisplayName(context, uri) else null
        val fileName = originalName?.takeIf { it.isNotBlank() } ?: "photo_${System.currentTimeMillis()}.jpg"
        val bitmap = decodeScaledBitmap(context, uri, resolvedMaxDim)
            ?: error("Unable to read image.")
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, resolvedQuality, out)
        bitmap.recycle()
        val bytes = out.toByteArray()
        require(bytes.size <= MAX_TOTAL_RAW_BYTES) {
            "Image exceeds the 50 MB limit for cloud sharing."
        }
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
        extractAudioOrVideoDuration: Boolean = false,
        maxTotalBytes: Long = MAX_TOTAL_RAW_BYTES.toLong(),
        preserveOriginalFilename: Boolean = true,
        autoCompressVideo: Boolean = false,
        mediaQuality: MediaShareQuality = MediaShareQuality.STANDARD
    ): Result<PreparedMediaPayload> = runCatching {
        val resolver = context.contentResolver
        val rawDisplayName = queryDisplayName(context, uri)
        val detectedMime = resolver.getType(uri)
            ?: rawDisplayName?.let { guessMimeFromName(it) }
            ?: fallbackMimeType
        val fileName = buildOutgoingFileName(
            originalName = rawDisplayName,
            mimeType = detectedMime,
            preserveOriginalFilename = preserveOriginalFilename
        )

        val dir = File(context.cacheDir, "chat_media").apply { mkdirs() }
        val stagedFile = File(dir, "upload_${System.currentTimeMillis()}_${System.nanoTime()}.tmp")
        var total = 0L
        try {
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stagedFile).use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        total += read
                        require(total <= maxTotalBytes) {
                            val mb = (maxTotalBytes / (1024L * 1024L)).coerceAtLeast(1L)
                            "File exceeds the ${mb} MB limit. Choose a smaller file."
                        }
                        out.write(buf, 0, read)
                    }
                }
            } ?: error("Could not read selected file.")
            require(total > 0L) { "Selected file is empty." }
        } catch (t: Throwable) {
            runCatching { stagedFile.delete() }
            throw t
        }

        // Non-destructive staged video compression (original user file on device is NEVER touched)
        var uploadFile = stagedFile
        var uploadSize = total
        if (autoCompressVideo && detectedMime.startsWith("video/", ignoreCase = true) && total > 1_500_000L) {
            val compressed = runCatching {
                compressVideoCopyToCache(stagedFile, dir, mediaQuality)
            }.getOrNull()
            if (compressed != null && compressed.exists() && compressed.length() in 1L until total) {
                runCatching { stagedFile.delete() }
                uploadFile = compressed
                uploadSize = compressed.length()
            } else {
                runCatching { compressed?.delete() }
            }
        }

        var durationSec = 0
        var thumbB64: String? = null
        if (extractVideoThumbnail || extractAudioOrVideoDuration) {
            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(uploadFile.absolutePath)
                    val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    durationSec = (durMs / 1000L).toInt().coerceAtLeast(0)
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

        if (uploadSize <= MAX_INLINE_RAW_BYTES) {
            val inlineBytes = uploadFile.readBytes()
            runCatching { uploadFile.delete() }
            PreparedMediaPayload(
                bytes = inlineBytes,
                fileName = fileName.take(180),
                mimeType = detectedMime.take(110),
                sizeBytes = inlineBytes.size.toLong(),
                durationSec = durationSec,
                thumbnailBase64 = thumbB64,
                tempFile = null
            )
        } else {
            PreparedMediaPayload(
                bytes = ByteArray(0),
                fileName = fileName.take(180),
                mimeType = detectedMime.take(110),
                sizeBytes = uploadSize,
                durationSec = durationSec,
                thumbnailBase64 = thumbB64,
                tempFile = uploadFile
            )
        }
    }

    internal fun buildOutgoingFileName(
        originalName: String?,
        mimeType: String,
        preserveOriginalFilename: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        if (preserveOriginalFilename && !originalName.isNullOrBlank()) {
            return originalName.trim()
        }
        val ext = originalName
            ?.substringAfterLast('.', "")
            ?.takeIf { it.isNotBlank() && it.length <= 8 && it.all { ch -> ch.isLetterOrDigit() } }
            ?.lowercase()
            ?: when {
                mimeType.startsWith("image/") -> "jpg"
                mimeType.startsWith("video/") -> "mp4"
                mimeType.startsWith("audio/") -> "m4a"
                mimeType.contains("pdf") -> "pdf"
                mimeType.contains("wordprocessingml") -> "docx"
                else -> "bin"
            }
        val prefix = when {
            mimeType.startsWith("image/") -> "photo"
            mimeType.startsWith("video/") -> "video"
            mimeType.startsWith("audio/") -> "audio"
            else -> "document"
        }
        return "${prefix}_${nowMillis}.$ext"
    }

    /**
     * Remuxes a staged MP4/video copy stripping non-essential metadata tracks into a compact MP4
     * in cache when possible, leaving the user's original device file completely untouched.
     * Falls back safely to returning null if the device codec/container is unsupported.
     */
    private fun compressVideoCopyToCache(
        sourceCopy: File,
        cacheDir: File,
        mediaQuality: MediaShareQuality
    ): File? {
        if (mediaQuality == MediaShareQuality.HIGH) return null
        val extractor = android.media.MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        val outFile = File(cacheDir, "compressed_${System.currentTimeMillis()}_${System.nanoTime()}.mp4")
        return try {
            extractor.setDataSource(sourceCopy.absolutePath)
            val trackCount = extractor.trackCount
            if (trackCount <= 0) return null
            val selectedTracks = mutableListOf<Pair<Int, Int>>()
            muxer = android.media.MediaMuxer(outFile.absolutePath, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    val outTrack = muxer.addTrack(format)
                    selectedTracks.add(i to outTrack)
                }
            }
            if (selectedTracks.isEmpty()) return null
            muxer.start()
            val buffer = java.nio.ByteBuffer.allocate(256 * 1024)
            val bufferInfo = android.media.MediaCodec.BufferInfo()
            for ((srcIdx, dstIdx) in selectedTracks) {
                extractor.selectTrack(srcIdx)
                extractor.seekTo(0, android.media.MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                while (true) {
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    bufferInfo.offset = 0
                    bufferInfo.size = sampleSize
                    bufferInfo.presentationTimeUs = extractor.sampleTime
                    bufferInfo.flags = if ((extractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(dstIdx, buffer, bufferInfo)
                    extractor.advance()
                }
                extractor.unselectTrack(srcIdx)
            }
            muxer.stop()
            outFile
        } catch (_: Throwable) {
            runCatching { outFile.delete() }
            null
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    fun calculateChunkCount(totalBytes: Long, chunkSize: Int = CHUNK_RAW_BYTES): Int {
        if (totalBytes <= 0L) return 0
        return ((totalBytes + chunkSize - 1L) / chunkSize.toLong()).toInt()
    }

    suspend fun forEachRawChunk(
        payload: PreparedMediaPayload,
        chunkSize: Int = CHUNK_RAW_BYTES,
        onChunk: suspend (index: Int, totalChunks: Int, rawChunk: ByteArray) -> Unit
    ) {
        val file = payload.tempFile
        if (file != null && file.exists()) {
            val totalSize = file.length()
            val totalChunks = calculateChunkCount(totalSize, chunkSize)
            FileInputStream(file).use { input ->
                val buffer = ByteArray(chunkSize)
                var index = 0
                while (true) {
                    var filled = 0
                    while (filled < chunkSize) {
                        val read = input.read(buffer, filled, chunkSize - filled)
                        if (read == -1) break
                        filled += read
                    }
                    if (filled <= 0) break
                    val chunkBytes = if (filled == chunkSize) buffer.copyOf() else buffer.copyOf(filled)
                    onChunk(index, totalChunks, chunkBytes)
                    index++
                }
            }
        } else {
            val raw = payload.bytes
            val totalChunks = calculateChunkCount(raw.size.toLong(), chunkSize)
            var offset = 0
            var index = 0
            while (offset < raw.size) {
                val end = (offset + chunkSize).coerceAtMost(raw.size)
                onChunk(index, totalChunks, raw.copyOfRange(offset, end))
                offset = end
                index++
            }
        }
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

    fun createTempMediaFileTarget(
        context: Context,
        id: String,
        originalName: String,
        mimeType: String
    ): File {
        val dir = File(context.cacheDir, "chat_media").apply { mkdirs() }
        val safeName = sanitizeFileName(originalName, mimeType)
        return File(dir, "${id.take(24)}_$safeName")
    }

    fun createPersistentMediaFileTarget(
        context: Context,
        id: String,
        originalName: String,
        mimeType: String
    ): File {
        val dir = File(context.filesDir, "chat_media_saved").apply { mkdirs() }
        val safeName = sanitizeFileName(originalName, mimeType)
        return File(dir, "${id.take(24)}_$safeName")
    }

    fun writeTempMediaFile(
        context: Context,
        id: String,
        originalName: String,
        mimeType: String,
        bytes: ByteArray
    ): File {
        val file = createTempMediaFileTarget(context, id, originalName, mimeType)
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

        val fileSize = file.length()
        require(fileSize > 0L) {
            runCatching { file.delete() }
            "Recording was empty."
        }
        if (fileSize > MediaAttachmentHelper.MAX_TOTAL_RAW_BYTES) {
            runCatching { file.delete() }
            throw IllegalArgumentException("Recording exceeds the 50 MB limit for cloud sharing.")
        }

        if (fileSize <= MediaAttachmentHelper.MAX_INLINE_RAW_BYTES) {
            val bytes = file.readBytes()
            runCatching { file.delete() }
            PreparedMediaPayload(
                bytes = bytes,
                fileName = "voice_note_${System.currentTimeMillis()}.m4a",
                mimeType = "audio/mp4",
                sizeBytes = bytes.size.toLong(),
                durationSec = durationSec,
                tempFile = null
            )
        } else {
            PreparedMediaPayload(
                bytes = ByteArray(0),
                fileName = "voice_note_${System.currentTimeMillis()}.m4a",
                mimeType = "audio/mp4",
                sizeBytes = fileSize,
                durationSec = durationSec,
                tempFile = file
            )
        }
    }

    fun stopAndDiscard() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { outputFile?.delete() }
        outputFile = null
    }
}

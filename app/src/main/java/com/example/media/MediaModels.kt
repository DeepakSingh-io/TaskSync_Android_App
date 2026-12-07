package com.example.media

import android.net.Uri
import java.util.Locale

enum class MediaCategory(val label: String) {
    ALL("All"),
    IMAGES("Images"),
    AUDIO("Audio"),
    VIDEO("Video"),
    DOCUMENTS("Documents"),
    PROGRAMS("Programs"),
    CALL_RECORDINGS("Call Recordings")
}

enum class MediaFileKind {
    AUDIO,
    VIDEO,
    IMAGE,
    PDF,
    TEXT,
    EXTERNAL_DOC
}

data class LocalMediaItem(
    val id: String,
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMillis: Long = 0L,
    val dateModifiedSec: Long = 0L,
    val category: MediaCategory,
    val kind: MediaFileKind,
    val isPickedManually: Boolean = false,
    val isCallRecording: Boolean = false,
    val sourceFilePath: String? = null
) {
    val extension: String
        get() = if (isCallRecording) "wav" else displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
}

object MediaFormatClassifier {

    private val AUDIO_EXTENSIONS = setOf("mp3", "wav", "m4a", "aac", "ogg", "flac", "opus", "amr", "wma", "mid", "midi")
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "3gp", "m4v", "avi", "flv", "wmv", "ts")
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "svg")

    // Office, spreadsheets, presentations, OpenDocument, plain text, notes & readable documents
    private val DOCUMENT_TEXT_EXTENSIONS = setOf(
        "docx", "xlsx", "pptx", "odt", "ods", "odp",
        "rtf", "csv", "tsv", "txt", "md", "markdown"
    )
    private val EXTERNAL_DOC_EXTENSIONS = setOf(
        "doc", "xls", "ppt", "epub", "mobi", "azw3", "djvu", "xps",
        "pages", "numbers", "key", "wps", "et", "dps", "msg", "eml",
        "zip", "rar", "7z", "tar", "gz"
    )

    // Dedicated Programs section (code, scripts, web, configs, logs, binaries) — requires Special Programs Permission
    private val PROGRAM_EXTENSIONS = setOf(
        "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx",
        "c", "cpp", "h", "hpp", "cs", "go", "rs", "swift", "dart", "php", "rb",
        "sh", "bash", "bat", "ps1", "sql",
        "html", "htm", "css", "scss", "json", "xml", "yaml", "yml", "toml",
        "gradle", "properties", "ini", "conf", "cfg", "env", "log",
        "apk", "jar", "dex", "bin"
    )

    fun isProgramFile(displayName: String, mimeType: String?): Boolean {
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = mimeType.orEmpty().lowercase(Locale.ROOT)
        return ext in PROGRAM_EXTENSIONS ||
            mime == "application/json" ||
            mime == "application/xml" ||
            mime == "text/xml" ||
            mime == "text/html" ||
            mime == "text/css" ||
            mime == "text/javascript" ||
            mime == "application/javascript" ||
            mime == "application/x-sh" ||
            mime == "application/vnd.android.package-archive"
    }

    fun classify(displayName: String, mimeType: String?): Pair<MediaCategory, MediaFileKind>? {
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = mimeType.orEmpty().lowercase(Locale.ROOT)

        return when {
            ext in VIDEO_EXTENSIONS || mime.startsWith("video/") ->
                MediaCategory.VIDEO to MediaFileKind.VIDEO

            ext in AUDIO_EXTENSIONS || mime.startsWith("audio/") ->
                MediaCategory.AUDIO to MediaFileKind.AUDIO

            ext in IMAGE_EXTENSIONS || mime.startsWith("image/") ->
                MediaCategory.IMAGES to MediaFileKind.IMAGE

            ext == "pdf" || mime == "application/pdf" ->
                MediaCategory.DOCUMENTS to MediaFileKind.PDF

            ext in PROGRAM_EXTENSIONS ->
                MediaCategory.PROGRAMS to MediaFileKind.TEXT

            ext in DOCUMENT_TEXT_EXTENSIONS ||
                mime == "application/rtf" ||
                mime == "text/rtf" ||
                mime == "text/csv" ||
                mime == "text/tab-separated-values" ||
                mime == "text/markdown" ||
                mime.contains("wordprocessingml") ||
                mime.contains("spreadsheetml") ||
                mime.contains("presentationml") ||
                mime.contains("opendocument.text") ||
                mime.contains("opendocument.spreadsheet") ||
                mime.contains("opendocument.presentation") ->
                MediaCategory.DOCUMENTS to MediaFileKind.TEXT

            ext in EXTERNAL_DOC_EXTENSIONS ||
                mime == "application/msword" ||
                mime == "application/vnd.ms-excel" ||
                mime == "application/vnd.ms-powerpoint" ||
                mime == "application/epub+zip" ||
                mime == "application/zip" ||
                mime == "application/x-rar-compressed" ||
                mime == "application/x-7z-compressed" ||
                mime.startsWith("application/vnd.ms-") ||
                mime.startsWith("application/vnd.openxmlformats-") ||
                mime.startsWith("application/vnd.oasis.opendocument.") ->
                MediaCategory.DOCUMENTS to MediaFileKind.EXTERNAL_DOC

            isProgramFile(displayName, mime) ->
                MediaCategory.PROGRAMS to MediaFileKind.TEXT

            mime.startsWith("text/") ->
                MediaCategory.DOCUMENTS to MediaFileKind.TEXT

            else -> null
        }
    }

    fun inferMimeType(displayName: String, rawMime: String?): String {
        val cleaned = rawMime?.trim().orEmpty()
        if (cleaned.isNotEmpty() && cleaned != "application/octet-stream" && cleaned != "*/*") {
            return cleaned
        }
        return when (displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "heic", "heif" -> "image/heic"
            "pdf" -> "application/pdf"
            "txt", "log", "ini", "conf", "cfg", "properties" -> "text/plain"
            "md", "markdown" -> "text/markdown"
            "html", "htm" -> "text/html"
            "csv" -> "text/csv"
            "tsv" -> "text/tab-separated-values"
            "xml" -> "application/xml"
            "json" -> "application/json"
            "rtf" -> "application/rtf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "doc" -> "application/msword"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "xls" -> "application/vnd.ms-excel"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "ppt" -> "application/vnd.ms-powerpoint"
            "odt" -> "application/vnd.oasis.opendocument.text"
            "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
            "odp" -> "application/vnd.oasis.opendocument.presentation"
            "epub" -> "application/epub+zip"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    fun formatDuration(durationMillis: Long): String {
        if (durationMillis <= 0L) return "0:00"
        val totalSeconds = (durationMillis / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }
}

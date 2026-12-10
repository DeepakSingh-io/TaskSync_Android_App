package com.example.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Xml
import androidx.core.content.FileProvider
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
import java.util.zip.ZipInputStream

class MediaRepository(private val appContext: Context) {

    companion object {
        private const val MAX_TEXT_READ_BYTES = 4 * 1024 * 1024 // 4 MB cap for smooth text/OOXML reader
        private const val MEDIA_DOCS_CACHE_DIR = "media_docs"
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

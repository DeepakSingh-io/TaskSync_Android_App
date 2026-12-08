package com.example.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

sealed class HttpFetchResult {
    data class Success(val body: String, val finalUrl: String) : HttpFetchResult()
    data class RateLimited(val retryAfterSeconds: Long?, val message: String) : HttpFetchResult()
    data class Failure(val message: String, val httpCode: Int? = null) : HttpFetchResult()
}

sealed class ApkDownloadOutcome {
    data class Success(val file: File, val bytesWritten: Long) : ApkDownloadOutcome()
    data object Cancelled : ApkDownloadOutcome()
    data class RateLimited(val retryAfterSeconds: Long?, val message: String) : ApkDownloadOutcome()
    data class Failure(val message: String, val httpCode: Int? = null, val isRetryable: Boolean = true) : ApkDownloadOutcome()
}

/**
 * Transport interface for manifest fetching and resumable APK downloading.
 * Injectable for deterministic unit and Robolectric tests.
 */
interface UpdateTransport {
    suspend fun fetchText(url: String, allowedExtraHost: String? = null): HttpFetchResult
    suspend fun downloadFile(
        url: String,
        destPartFile: File,
        expectedTotalBytes: Long,
        allowedExtraHost: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: suspend (bytesDownloaded: Long, totalBytes: Long, isResuming: Boolean) -> Unit = { _, _, _ -> }
    ): ApkDownloadOutcome
}

/**
 * Production HTTPS-only transport backed by [HttpURLConnection].
 * - Manually follows up to 5 HTTPS redirects with host/scheme re-validation on every hop
 * - Detects GitHub API rate limiting (HTTP 403/429 + Retry-After / X-RateLimit-Reset)
 * - Supports HTTP Range resumption for interrupted APK downloads
 * - Never sends or logs private credentials
 */
class HttpUrlConnectionUpdateTransport(
    private val userAgent: String = "MediaChat-Android-Updater/1.0"
) : UpdateTransport {

    companion object {
        private const val MAX_REDIRECTS = 5
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 45_000
        private const val DOWNLOAD_BUFFER_SIZE = 32 * 1024
        private const val MAX_MANIFEST_BYTES = 1 * 1024 * 1024 // 1 MB
    }

    override suspend fun fetchText(
        url: String,
        allowedExtraHost: String?
    ): HttpFetchResult = withContext(Dispatchers.IO) {
        var currentUrl = url
        val originHost = allowedExtraHost ?: runCatching { URI(url).host }.getOrNull()

        try {
            for (hop in 0..MAX_REDIRECTS) {
                currentCoroutineContext().ensureActive()
                UpdateManifestParser.validateSecureUrl(
                    rawUrl = currentUrl,
                    allowedExtraHost = originHost,
                    requireTrustedHost = false
                ).onFailure { err ->
                    return@withContext HttpFetchResult.Failure(err.message ?: "Blocked unsafe update URL.")
                }

                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    useCaches = false
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("Pragma", "no-cache")
                }

                try {
                    val code = conn.responseCode
                    if (isRedirect(code)) {
                        val location = conn.getHeaderField("Location")?.trim()
                        if (location.isNullOrEmpty()) {
                            return@withContext HttpFetchResult.Failure("Redirect missing Location header.", code)
                        }
                        currentUrl = URI(currentUrl).resolve(location).toString()
                        continue
                    }

                    if (code in 200..299) {
                        val body = readCappedText(conn, MAX_MANIFEST_BYTES)
                        return@withContext HttpFetchResult.Success(body, currentUrl)
                    }

                    val errorBody = readErrorBody(conn)
                    val rateLimit = detectRateLimit(code, conn, errorBody)
                    if (rateLimit != null) return@withContext rateLimit

                    return@withContext HttpFetchResult.Failure(
                        message = friendlyHttpError(code, errorBody),
                        httpCode = code
                    )
                } finally {
                    conn.disconnect()
                }
            }
            HttpFetchResult.Failure("Too many redirects while checking for updates.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            HttpFetchResult.Failure("Network error while checking for updates: ${io.localizedMessage ?: "connection failed"}")
        } catch (e: Exception) {
            HttpFetchResult.Failure("Unexpected error while checking for updates: ${e.localizedMessage ?: e.javaClass.simpleName}")
        }
    }

    override suspend fun downloadFile(
        url: String,
        destPartFile: File,
        expectedTotalBytes: Long,
        allowedExtraHost: String?,
        isCancelled: () -> Boolean,
        onProgress: suspend (bytesDownloaded: Long, totalBytes: Long, isResuming: Boolean) -> Unit
    ): ApkDownloadOutcome = withContext(Dispatchers.IO) {
        destPartFile.parentFile?.mkdirs()
        val originHost = allowedExtraHost ?: runCatching { URI(url).host }.getOrNull()

        var existingBytes = if (destPartFile.exists()) destPartFile.length().coerceAtLeast(0L) else 0L
        if (expectedTotalBytes > 0L && existingBytes >= expectedTotalBytes) {
            // Partial file already reached or exceeded expected size — reset cleanly if oversized
            if (existingBytes > expectedTotalBytes) {
                destPartFile.delete()
                existingBytes = 0L
            } else {
                return@withContext ApkDownloadOutcome.Success(destPartFile, existingBytes)
            }
        }

        var attemptResetFor416 = false
        for (resetAttempt in 0..1) {
            var currentUrl = url
            var redirected = false
            try {
                for (hop in 0..MAX_REDIRECTS) {
                    if (isCancelled()) return@withContext ApkDownloadOutcome.Cancelled
                    currentCoroutineContext().ensureActive()

                    UpdateManifestParser.validateSecureUrl(
                        rawUrl = currentUrl,
                        allowedExtraHost = originHost,
                        requireTrustedHost = true
                    ).onFailure { err ->
                        return@withContext ApkDownloadOutcome.Failure(
                            message = err.message ?: "Blocked untrusted APK download URL.",
                            isRetryable = false
                        )
                    }

                    val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        requestMethod = "GET"
                        connectTimeout = CONNECT_TIMEOUT_MS
                        readTimeout = READ_TIMEOUT_MS
                        setRequestProperty("User-Agent", userAgent)
                        setRequestProperty("Accept", "application/octet-stream, application/vnd.android.package-archive")
                        if (existingBytes > 0L) {
                            setRequestProperty("Range", "bytes=$existingBytes-")
                        }
                    }

                    try {
                        val code = conn.responseCode
                        if (isRedirect(code)) {
                            val location = conn.getHeaderField("Location")?.trim()
                            if (location.isNullOrEmpty()) {
                                return@withContext ApkDownloadOutcome.Failure("Download redirect missing Location header.", code)
                            }
                            currentUrl = URI(currentUrl).resolve(location).toString()
                            redirected = true
                            continue
                        }

                        if (code == 416 && existingBytes > 0L && !attemptResetFor416) {
                            destPartFile.delete()
                            existingBytes = 0L
                            attemptResetFor416 = true
                            break
                        }

                        if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                            val errorBody = readErrorBody(conn)
                            val rateLimit = detectRateLimit(code, conn, errorBody)
                            if (rateLimit != null) {
                                return@withContext ApkDownloadOutcome.RateLimited(
                                    retryAfterSeconds = rateLimit.retryAfterSeconds,
                                    message = rateLimit.message
                                )
                            }
                            return@withContext ApkDownloadOutcome.Failure(
                                message = friendlyHttpError(code, errorBody),
                                httpCode = code,
                                isRetryable = code >= 500 || code == 408
                            )
                        }

                        val isResuming = code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L
                        if (!isResuming && existingBytes > 0L) {
                            destPartFile.delete()
                            existingBytes = 0L
                        }

                        val contentLength = conn.contentLengthLong
                        val totalBytes = when {
                            expectedTotalBytes > 0L -> expectedTotalBytes
                            contentLength > 0L && isResuming -> existingBytes + contentLength
                            contentLength > 0L -> contentLength
                            else -> -1L
                        }
                        if (totalBytes > UpdateManifestParser.MAX_APK_SIZE_BYTES) {
                            return@withContext ApkDownloadOutcome.Failure(
                                message = "Remote APK exceeds maximum permitted size.",
                                isRetryable = false
                            )
                        }

                        var downloaded = existingBytes
                        var lastProgressEmitMs = 0L
                        onProgress(downloaded, totalBytes, isResuming)

                        conn.inputStream.use { input ->
                            FileOutputStream(destPartFile, isResuming).use { output ->
                                val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                                while (true) {
                                    if (isCancelled()) return@withContext ApkDownloadOutcome.Cancelled
                                    currentCoroutineContext().ensureActive()

                                    val read = input.read(buffer)
                                    if (read <= 0) break
                                    downloaded += read
                                    if (downloaded > UpdateManifestParser.MAX_APK_SIZE_BYTES) {
                                        destPartFile.delete()
                                        return@withContext ApkDownloadOutcome.Failure(
                                            message = "Downloaded stream exceeded maximum permitted APK size.",
                                            isRetryable = false
                                        )
                                    }
                                    output.write(buffer, 0, read)

                                    val now = System.currentTimeMillis()
                                    if (now - lastProgressEmitMs >= 200L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                        lastProgressEmitMs = now
                                        onProgress(downloaded, totalBytes, isResuming)
                                    }
                                }
                                output.flush()
                            }
                        }

                        onProgress(downloaded, totalBytes, isResuming)
                        return@withContext ApkDownloadOutcome.Success(destPartFile, downloaded)
                    } finally {
                        conn.disconnect()
                    }
                }
                if (attemptResetFor416 && !redirected) {
                    continue
                }
                return@withContext ApkDownloadOutcome.Failure("Too many redirects while downloading APK.")
            } catch (ce: CancellationException) {
                throw ce
            } catch (io: IOException) {
                return@withContext ApkDownloadOutcome.Failure(
                    message = "Download interrupted: ${io.localizedMessage ?: "network connection lost"}",
                    isRetryable = true
                )
            } catch (e: Exception) {
                return@withContext ApkDownloadOutcome.Failure(
                    message = "Download failed: ${e.localizedMessage ?: e.javaClass.simpleName}",
                    isRetryable = false
                )
            }
        }
        ApkDownloadOutcome.Failure("Download failed after range reset.", isRetryable = true)
    }

    private fun isRedirect(code: Int): Boolean =
        code == HttpURLConnection.HTTP_MOVED_PERM ||
            code == HttpURLConnection.HTTP_MOVED_TEMP ||
            code == HttpURLConnection.HTTP_SEE_OTHER ||
            code == 307 ||
            code == 308

    private fun detectRateLimit(code: Int, conn: HttpURLConnection, errorBody: String): HttpFetchResult.RateLimited? {
        val remaining = conn.getHeaderField("X-RateLimit-Remaining")?.trim()?.toIntOrNull()
        val isRateLimited = code == 429 ||
            (code == 403 && (remaining == 0 || errorBody.contains("rate limit", ignoreCase = true)))
        if (!isRateLimited) return null

        val retryAfterHeader = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
        val resetEpochSec = conn.getHeaderField("X-RateLimit-Reset")?.trim()?.toLongOrNull()
        val retryAfterSeconds = when {
            retryAfterHeader != null && retryAfterHeader > 0L -> retryAfterHeader
            resetEpochSec != null -> (resetEpochSec - (System.currentTimeMillis() / 1000L)).coerceAtLeast(30L)
            else -> 60L
        }
        val waitLabel = if (retryAfterSeconds >= 60L) {
            "${(retryAfterSeconds + 59L) / 60L} min"
        } else {
            "${retryAfterSeconds}s"
        }
        return HttpFetchResult.RateLimited(
            retryAfterSeconds = retryAfterSeconds,
            message = "GitHub API rate limit reached. Try again in about $waitLabel."
        )
    }

    private fun readCappedText(conn: HttpURLConnection, maxBytes: Int): String {
        val sb = StringBuilder()
        BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
            val buf = CharArray(4096)
            var total = 0
            while (true) {
                val read = reader.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IOException("Remote manifest exceeded maximum allowed size.")
                }
                sb.append(buf, 0, read)
            }
        }
        return sb.toString()
    }

    private fun readErrorBody(conn: HttpURLConnection): String {
        val stream = conn.errorStream ?: return ""
        return runCatching {
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText().take(512) }
        }.getOrDefault("")
    }

    private fun friendlyHttpError(code: Int, errorBody: String): String = when (code) {
        404 -> "No published update manifest (version.json) found on GitHub Pages (HTTP 404)."
        403 -> "Access denied by update server (HTTP 403)."
        in 500..599 -> "Update server temporarily unavailable (HTTP $code)."
        else -> "Update server returned HTTP $code${errorBody.takeIf { it.isNotBlank() }?.let { "" } ?: ""}."
    }
}

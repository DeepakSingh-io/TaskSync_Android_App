package com.example.update

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/**
 * Strict validator and parser for remote update manifests and public GitHub Releases API payloads.
 * Rejects malformed schemas, non-HTTPS URLs, untrusted/private hosts, invalid checksums, and
 * version downgrades.
 */
object UpdateManifestParser {

    const val MAX_APK_SIZE_BYTES: Long = 512L * 1024L * 1024L // 512 MB safety ceiling
    private const val MAX_VERSION_NAME_LEN = 64
    private const val MAX_RELEASE_NOTES_LEN = 8_192

    private val TRUSTED_GITHUB_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "raw.githubusercontent.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )

    private val GITHUB_REPO_PATTERN = Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$")
    private val SHA256_HEX_PATTERN = Regex("^[0-9a-f]{64}$")
    private val VERSION_CODE_BODY_PATTERN = Regex("""(?im)^\s*versionCode\s*[:=]\s*(\d+)\s*$""")
    private val MIN_VERSION_BODY_PATTERN = Regex("""(?im)^\s*minimumSupportedVersion\s*[:=]\s*(\d+)\s*$""")
    private val MANDATORY_BODY_PATTERN = Regex("""(?im)^\s*mandatory\s*[:=]\s*(true|false)\s*$""")
    private val SHA256_BODY_PATTERN = Regex("""(?im)^\s*(?:apk[_-]?)?sha256\s*[:=]\s*(?:sha256:)?([0-9a-fA-F:\s]{64,95})\s*$""")

    /**
     * Normalizes either a full HTTPS URL or a shorthand public GitHub `owner/repo` slug
     * into a validated HTTPS endpoint URL. Returns null if invalid or insecure.
     */
    fun normalizeEndpointInput(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val candidate = if (GITHUB_REPO_PATTERN.matches(trimmed)) {
            "https://api.github.com/repos/$trimmed/releases/latest"
        } else {
            trimmed
        }
        return if (validateSecureUrl(candidate, allowedExtraHost = null).isSuccess) {
            candidate
        } else {
            null
        }
    }

    /**
     * Strictly validates that [rawUrl] is an HTTPS URL without embedded credentials,
     * does not point to loopback/private/link-local addresses, and (when [requireTrustedHost]
     * is true) matches either a trusted GitHub Releases host or [allowedExtraHost].
     */
    fun validateSecureUrl(
        rawUrl: String,
        allowedExtraHost: String? = null,
        requireTrustedHost: Boolean = false
    ): Result<URI> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048) {
            return Result.failure(IllegalArgumentException("Update URL is empty or too long."))
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Malformed update URL."))

        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "https") {
            return Result.failure(IllegalArgumentException("Only HTTPS update URLs are allowed."))
        }
        if (!uri.userInfo.isNullOrEmpty()) {
            return Result.failure(IllegalArgumentException("Credentials in update URLs are prohibited."))
        }
        val host = uri.host?.lowercase(Locale.US)?.trimEnd('.')
            ?: return Result.failure(IllegalArgumentException("Update URL is missing a valid host."))

        if (isDisallowedHost(host)) {
            return Result.failure(IllegalArgumentException("Private, loopback, or local hosts are not permitted."))
        }
        if (requireTrustedHost) {
            val normalizedExtra = allowedExtraHost?.lowercase(Locale.US)?.trimEnd('.')
            val trusted = host in TRUSTED_GITHUB_HOSTS ||
                host.endsWith(".githubusercontent.com") ||
                host == "deepaksingh-io.github.io" ||
                (normalizedExtra != null && host == normalizedExtra)
            if (!trusted) {
                return Result.failure(
                    IllegalArgumentException("APK download host '$host' is not a trusted update host.")
                )
            }
        }
        return Result.success(uri)
    }

    private fun isDisallowedHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) {
            return true
        }
        if (host.startsWith("[") || host.contains(":")) {
            // Reject raw IPv6 literals (loopback ::1, ULA fc00::/7, link-local fe80::/10, etc.)
            return true
        }
        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { it.toIntOrNull() in 0..255 }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            return a == 0 ||
                a == 10 ||
                a == 127 ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) ||
                (a == 100 && b in 64..127)
        }
        return false
    }

    /**
     * Parses and strictly validates either:
     * 1) A direct update manifest JSON object (`versionCode`, `versionName`, `apkUrl`, `sha256`, ...), OR
     * 2) A GitHub Releases API JSON response (`tag_name`, `assets`, ...), optionally fetching an
     *    attached `update-manifest.json` asset via [fetchManifestAsset].
     */
    suspend fun parseRemotePayload(
        rawJson: String,
        sourceUrl: String,
        fetchManifestAsset: (suspend (String) -> Result<String>)? = null
    ): Result<UpdateManifest> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) {
            return Result.failure(IllegalArgumentException("Remote update response is not a valid JSON object."))
        }
        val sourceHost = runCatching { URI(sourceUrl).host }.getOrNull()
        val root = runCatching { JSONObject(trimmed) }.getOrElse {
            return Result.failure(IllegalArgumentException("Invalid JSON in remote update manifest."))
        }

        // Detect GitHub Releases API response vs direct manifest JSON
        val looksLikeGitHubRelease = root.has("tag_name") && root.has("assets") && !root.has("apkUrl")
        return if (looksLikeGitHubRelease) {
            parseGitHubReleaseObject(root, sourceHost, fetchManifestAsset)
        } else {
            parseDirectManifestObject(root, sourceHost)
        }
    }

    fun parseDirectManifestJson(
        rawJson: String,
        sourceUrl: String
    ): Result<UpdateManifest> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) {
            return Result.failure(IllegalArgumentException("Update manifest must be a JSON object."))
        }
        val sourceHost = runCatching { URI(sourceUrl).host }.getOrNull()
        val root = runCatching { JSONObject(trimmed) }.getOrElse {
            return Result.failure(IllegalArgumentException("Malformed JSON in update manifest."))
        }
        return parseDirectManifestObject(root, sourceHost)
    }

    private fun parseDirectManifestObject(
        obj: JSONObject,
        manifestHost: String?
    ): Result<UpdateManifest> {
        if (!obj.has("versionCode") || obj.isNull("versionCode")) {
            return Result.failure(IllegalArgumentException("Manifest missing required 'versionCode'."))
        }
        val versionCode = when (val raw = obj.opt("versionCode")) {
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull() ?: -1L
            else -> -1L
        }
        if (versionCode <= 0L) {
            return Result.failure(IllegalArgumentException("Manifest 'versionCode' must be a positive integer."))
        }

        val versionName = obj.optString("versionName", "").trim()
        if (versionName.isEmpty() || versionName.length > MAX_VERSION_NAME_LEN) {
            return Result.failure(IllegalArgumentException("Manifest 'versionName' is missing or invalid."))
        }

        val minSupported = if (obj.has("minimumSupportedVersion") && !obj.isNull("minimumSupportedVersion")) {
            when (val raw = obj.opt("minimumSupportedVersion")) {
                is Number -> raw.toLong()
                is String -> raw.trim().toLongOrNull() ?: -1L
                else -> -1L
            }
        } else {
            0L
        }
        if (minSupported < 0L || minSupported > versionCode) {
            return Result.failure(
                IllegalArgumentException("Manifest 'minimumSupportedVersion' must be between 0 and versionCode.")
            )
        }

        val mandatory = when (val raw = obj.opt("mandatory")) {
            null, JSONObject.NULL -> false
            is Boolean -> raw
            else -> return Result.failure(IllegalArgumentException("Manifest 'mandatory' must be a boolean."))
        }

        val apkUrl = obj.optString("apkUrl", "").trim()
        validateSecureUrl(apkUrl, allowedExtraHost = manifestHost, requireTrustedHost = true).onFailure { err ->
            return Result.failure(IllegalArgumentException("Invalid manifest 'apkUrl': ${err.message}"))
        }

        val rawSha = obj.optString("sha256", "").trim()
        val normalizedSha = if (rawSha.isEmpty()) {
            ""
        } else {
            normalizeSha256(rawSha)
                ?: return Result.failure(
                    IllegalArgumentException("Manifest 'sha256' must be a valid 64-character hex SHA-256 digest.")
                )
        }

        val fileSizeBytes = if (obj.has("fileSizeBytes") && !obj.isNull("fileSizeBytes")) {
            when (val raw = obj.opt("fileSizeBytes")) {
                is Number -> raw.toLong()
                is String -> raw.trim().toLongOrNull() ?: -1L
                else -> -1L
            }
        } else {
            0L
        }
        if (fileSizeBytes < 0L || fileSizeBytes > MAX_APK_SIZE_BYTES) {
            return Result.failure(IllegalArgumentException("Manifest 'fileSizeBytes' is out of allowed bounds."))
        }

        val releaseNotes = obj.optString("releaseNotes", "").trim().take(MAX_RELEASE_NOTES_LEN)
        val publishedAt = obj.optString("publishedAt", "").trim().take(64)
        val releasePageUrl = obj.optString("releasePageUrl", "").trim().let { url ->
            if (url.isNotEmpty() && validateSecureUrl(url, allowedExtraHost = manifestHost).isSuccess) url else ""
        }

        return Result.success(
            UpdateManifest(
                versionCode = versionCode,
                versionName = versionName,
                minimumSupportedVersion = minSupported,
                mandatory = mandatory,
                apkUrl = apkUrl,
                sha256 = normalizedSha,
                fileSizeBytes = fileSizeBytes,
                releaseNotes = releaseNotes,
                publishedAt = publishedAt,
                releasePageUrl = releasePageUrl
            )
        )
    }

    private suspend fun parseGitHubReleaseObject(
        release: JSONObject,
        sourceHost: String?,
        fetchManifestAsset: (suspend (String) -> Result<String>)?
    ): Result<UpdateManifest> {
        if (release.optBoolean("draft", false)) {
            return Result.failure(IllegalArgumentException("Draft GitHub releases are ignored."))
        }

        val assets = release.optJSONArray("assets") ?: JSONArray()

        // 1. Prefer an explicit update-manifest.json asset attached to the GitHub Release
        if (fetchManifestAsset != null) {
            val manifestAssetUrl = findAssetDownloadUrl(assets) { name ->
                name.equals("update-manifest.json", ignoreCase = true) ||
                    name.equals("manifest.json", ignoreCase = true)
            }
            if (!manifestAssetUrl.isNullOrBlank()) {
                validateSecureUrl(manifestAssetUrl, allowedExtraHost = sourceHost, requireTrustedHost = true)
                    .onFailure { return Result.failure(it) }
                val assetJson = fetchManifestAsset(manifestAssetUrl).getOrElse {
                    return Result.failure(it)
                }
                return parseDirectManifestJson(assetJson, manifestAssetUrl)
            }
        }

        // 2. Fallback: extract signed APK asset & release metadata directly from the GitHub Release JSON
        val apkAsset = findBestApkAsset(assets)
            ?: return Result.failure(IllegalArgumentException("No signed .apk asset found in the latest GitHub release."))

        val apkUrl = apkAsset.optString("browser_download_url", "").trim()
        validateSecureUrl(apkUrl, allowedExtraHost = sourceHost, requireTrustedHost = true).onFailure { err ->
            return Result.failure(IllegalArgumentException("Invalid GitHub APK asset URL: ${err.message}"))
        }

        val apkSize = apkAsset.optLong("size", 0L)
        if (apkSize <= 0L || apkSize > MAX_APK_SIZE_BYTES) {
            return Result.failure(IllegalArgumentException("GitHub APK asset size is invalid or exceeds limit."))
        }

        val tagName = release.optString("tag_name", "").trim()
        val versionName = tagName.removePrefix("v").removePrefix("V").trim()
            .ifEmpty { release.optString("name", "").trim() }
        if (versionName.isEmpty() || versionName.length > MAX_VERSION_NAME_LEN) {
            return Result.failure(IllegalArgumentException("GitHub release is missing a valid tag/version name."))
        }

        val body = release.optString("body", "")
        val versionCode = VERSION_CODE_BODY_PATTERN.find(body)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?: return Result.failure(
                IllegalArgumentException(
                    "GitHub release must attach 'update-manifest.json' or specify 'versionCode: <integer>' in release notes."
                )
            )
        if (versionCode <= 0L) {
            return Result.failure(IllegalArgumentException("Release 'versionCode' must be positive."))
        }

        val minSupported = MIN_VERSION_BODY_PATTERN.find(body)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        if (minSupported < 0L || minSupported > versionCode) {
            return Result.failure(IllegalArgumentException("Release 'minimumSupportedVersion' is out of bounds."))
        }

        val mandatory = MANDATORY_BODY_PATTERN.find(body)?.groupValues?.getOrNull(1)?.equals("true", ignoreCase = true) == true

        // GitHub Releases API includes `digest: "sha256:<hex>"` on assets; also support `sha256:` in release body
        val rawDigest = apkAsset.optString("digest", "").trim()
            .ifEmpty { SHA256_BODY_PATTERN.find(body)?.groupValues?.getOrNull(1).orEmpty().trim() }
        val normalizedSha = normalizeSha256(rawDigest)
            ?: return Result.failure(
                IllegalArgumentException(
                    "GitHub release is missing a valid APK SHA-256 digest (provide update-manifest.json or 'sha256:' metadata)."
                )
            )

        val releasePageUrl = release.optString("html_url", "").trim().let { url ->
            if (url.isNotEmpty() && validateSecureUrl(url, allowedExtraHost = sourceHost).isSuccess) url else ""
        }

        return Result.success(
            UpdateManifest(
                versionCode = versionCode,
                versionName = versionName,
                minimumSupportedVersion = minSupported,
                mandatory = mandatory,
                apkUrl = apkUrl,
                sha256 = normalizedSha,
                fileSizeBytes = apkSize,
                releaseNotes = body.trim().take(MAX_RELEASE_NOTES_LEN),
                publishedAt = release.optString("published_at", "").trim().take(64),
                releasePageUrl = releasePageUrl
            )
        )
    }

    private fun findAssetDownloadUrl(assets: JSONArray, predicate: (String) -> Boolean): String? {
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "").trim()
            if (predicate(name)) {
                return asset.optString("browser_download_url", "").trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    private fun findBestApkAsset(assets: JSONArray): JSONObject? {
        var fallbackApk: JSONObject? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "").trim()
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (name.contains("universal", ignoreCase = true) || name.contains("release", ignoreCase = true)) {
                return asset
            }
            if (fallbackApk == null) {
                fallbackApk = asset
            }
        }
        return fallbackApk
    }

    fun normalizeSha256(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim()
            .removePrefix("sha256:")
            .removePrefix("SHA256:")
            .replace(":", "")
            .replace(" ", "")
            .lowercase(Locale.US)
        return cleaned.takeIf { SHA256_HEX_PATTERN.matches(it) }
    }

    /**
     * Evaluates version compatibility strictly:
     * - Never downgrades (`remote.versionCode <= installedVersionCode` -> [UpdateCheckResult.UpToDate]).
     * - Marks update mandatory when `manifest.mandatory == true` OR `installedVersionCode < manifest.minimumSupportedVersion`.
     */
    fun evaluateVersionPolicy(
        installedVersionCode: Long,
        installedVersionName: String,
        manifest: UpdateManifest
    ): UpdateCheckResult {
        if (manifest.versionCode <= installedVersionCode) {
            return UpdateCheckResult.UpToDate(
                installedVersionCode = installedVersionCode,
                installedVersionName = installedVersionName,
                latestRemoteVersionCode = manifest.versionCode,
                latestRemoteVersionName = manifest.versionName
            )
        }

        val belowMinSupported = manifest.minimumSupportedVersion > 0L &&
            installedVersionCode < manifest.minimumSupportedVersion
        return if (manifest.mandatory || belowMinSupported) {
            val reason = if (belowMinSupported) {
                "Your current build ($installedVersionCode) is below the minimum supported build (${manifest.minimumSupportedVersion}). An update to v${manifest.versionName} is required."
            } else {
                "MediaChat v${manifest.versionName} is a mandatory security and stability update."
            }
            UpdateCheckResult.MandatoryUpdateRequired(
                manifest = manifest,
                installedVersionCode = installedVersionCode,
                reason = reason
            )
        } else {
            UpdateCheckResult.OptionalUpdateAvailable(
                manifest = manifest,
                installedVersionCode = installedVersionCode
            )
        }
    }
}

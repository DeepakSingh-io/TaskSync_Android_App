package com.example.friends

import android.util.Log
import com.example.BuildConfig
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.PeerConnection
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

enum class TurnRelayStatus {
    TURNIX_READY,
    DIRECT_P2P_ONLY,
    QUOTA_EXHAUSTED,
    NOT_CONFIGURED,
    TEMPORARILY_UNAVAILABLE
}

data class IceServerSpec(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null
)

data class ResolvedIceConfig(
    val iceServers: List<IceServerSpec>,
    val turnRelayStatus: TurnRelayStatus,
    val expiresAtMillis: Long = 0L,
    val userNotice: String? = null
) {
    fun hasTurnRelay(): Boolean = iceServers.any { spec ->
        spec.urls.any { url ->
            url.startsWith("turn:", ignoreCase = true) ||
                url.startsWith("turns:", ignoreCase = true)
        }
    }

    fun toWebRtcIceServers(): List<PeerConnection.IceServer> {
        return iceServers.mapNotNull { spec ->
            val validUrls = spec.urls.map { it.trim() }.filter { it.isNotEmpty() }
            if (validUrls.isEmpty()) return@mapNotNull null
            val builder = PeerConnection.IceServer.builder(validUrls)
            if (!spec.username.isNullOrBlank()) {
                builder.setUsername(spec.username)
            }
            if (!spec.credential.isNullOrBlank()) {
                builder.setPassword(spec.credential)
            }
            builder.createIceServer()
        }
    }
}

internal data class WorkerHttpResponse(
    val statusCode: Int,
    val body: String,
    val retryAfterSeconds: Long? = null
)

internal fun interface WorkerHttpClient {
    fun postIceCredentials(endpointUrl: String, firebaseIdToken: String): WorkerHttpResponse
}

internal fun interface FirebaseIdTokenFetcher {
    suspend fun fetchIdToken(forceRefresh: Boolean): String?
}

/**
 * Obtains short-lived Turnix STUN/TURN (UDP, TCP, TLS) credentials through MediaChat's
 * authenticated Cloudflare Worker proxy.
 *
 * Security & Free-Tier Guarantees:
 * - Never embeds or handles TURNIX_API_TOKEN on Android.
 * - Requires HTTPS and authenticates every request with a Firebase Auth ID token.
 * - Always keeps fast STUN servers enabled alongside Turnix TURN so WebRTC prefers
 *   direct peer-to-peer connections and uses TURN relay only as fallback.
 * - Handles Turnix Free plan 10 GB/month exhaustion (HTTP 429/402) gracefully with
 *   STUN-only fallback and a clear user notice—never paid fallback or auto-upgrade.
 */
class TurnixIceCredentialProvider internal constructor(
    private val endpointUrlProvider: () -> String,
    private val idTokenFetcher: FirebaseIdTokenFetcher,
    private val httpClient: WorkerHttpClient,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val staticFallbackTurnUrlsProvider: () -> String = { BuildConfig.WEBRTC_TURN_URLS },
    private val staticFallbackTurnUserProvider: () -> String = { BuildConfig.WEBRTC_TURN_USERNAME },
    private val staticFallbackTurnCredentialProvider: () -> String = { BuildConfig.WEBRTC_TURN_CREDENTIAL }
) {
    constructor(
        firebaseAuth: FirebaseAuth = FirebaseAuth.getInstance(),
        endpointUrl: String = BuildConfig.TURN_CREDENTIAL_ENDPOINT
    ) : this(
        endpointUrlProvider = { endpointUrl },
        idTokenFetcher = FirebaseIdTokenFetcher { forceRefresh ->
            val user = firebaseAuth.currentUser ?: return@FirebaseIdTokenFetcher null
            runCatching { user.getIdToken(forceRefresh).await()?.token }.getOrNull()
        },
        httpClient = WorkerHttpClient { url, idToken -> executeHttpsPost(url, idToken) }
    )

    private val fetchMutex = Mutex()

    @Volatile
    private var cachedConfig: ResolvedIceConfig? = null

    @Volatile
    private var quotaExhaustedUntilMillis: Long = 0L

    @Volatile
    private var rateLimitedUntilMillis: Long = 0L

    @Volatile
    private var lastQuotaNotice: String? = null

    suspend fun getIceConfig(forceRefresh: Boolean = false): ResolvedIceConfig {
        val now = clockMillis()
        if (!forceRefresh) {
            cachedConfig?.let { cached ->
                if (cached.turnRelayStatus == TurnRelayStatus.TURNIX_READY &&
                    cached.expiresAtMillis > now + CACHE_REFRESH_BUFFER_MS
                ) {
                    return cached
                }
            }
            if (quotaExhaustedUntilMillis > now) {
                return buildStunOnlyConfig(
                    status = TurnRelayStatus.QUOTA_EXHAUSTED,
                    userNotice = lastQuotaNotice ?: DEFAULT_QUOTA_EXHAUSTED_NOTICE
                )
            }
            if (rateLimitedUntilMillis > now) {
                return buildStunOnlyConfig(
                    status = TurnRelayStatus.TEMPORARILY_UNAVAILABLE,
                    userNotice = null
                )
            }
        }

        return fetchMutex.withLock {
            val lockedNow = clockMillis()
            if (!forceRefresh) {
                cachedConfig?.let { cached ->
                    if (cached.turnRelayStatus == TurnRelayStatus.TURNIX_READY &&
                        cached.expiresAtMillis > lockedNow + CACHE_REFRESH_BUFFER_MS
                    ) {
                        return@withLock cached
                    }
                }
                if (quotaExhaustedUntilMillis > lockedNow) {
                    return@withLock buildStunOnlyConfig(
                        status = TurnRelayStatus.QUOTA_EXHAUSTED,
                        userNotice = lastQuotaNotice ?: DEFAULT_QUOTA_EXHAUSTED_NOTICE
                    )
                }
                if (rateLimitedUntilMillis > lockedNow) {
                    return@withLock buildStunOnlyConfig(
                        status = TurnRelayStatus.TEMPORARILY_UNAVAILABLE,
                        userNotice = null
                    )
                }
            }

            val rawEndpoint = endpointUrlProvider().trim()
            if (rawEndpoint.isBlank()) {
                return@withLock buildStaticOrStunOnlyFallback(TurnRelayStatus.NOT_CONFIGURED)
            }
            if (!isValidHttpsEndpoint(rawEndpoint)) {
                logWarn("Ignoring non-HTTPS TURN_CREDENTIAL_ENDPOINT configuration")
                return@withLock buildStaticOrStunOnlyFallback(TurnRelayStatus.NOT_CONFIGURED)
            }

            val firstToken = idTokenFetcher.fetchIdToken(false)
            if (firstToken.isNullOrBlank()) {
                logWarn("Unable to obtain Firebase ID token for TURN credentials; falling back")
                return@withLock buildStaticOrStunOnlyFallback(TurnRelayStatus.TEMPORARILY_UNAVAILABLE)
            }

            logInfo("Fetching temporary TURN/ICE credentials from Worker")
            var response = runCatching {
                withContext(Dispatchers.IO) {
                    httpClient.postIceCredentials(rawEndpoint, firstToken)
                }
            }.getOrNull()

            if (response != null && response.statusCode == 401) {
                logWarn("TURN Worker returned 401; retrying once with refreshed Firebase ID token")
                val refreshedToken = idTokenFetcher.fetchIdToken(true)
                if (!refreshedToken.isNullOrBlank()) {
                    response = runCatching {
                        withContext(Dispatchers.IO) {
                            httpClient.postIceCredentials(rawEndpoint, refreshedToken)
                        }
                    }.getOrNull()
                }
            }

            if (response == null) {
                logWarn("TURN Worker network request failed; falling back to static TURN or STUN-only")
                return@withLock buildStaticOrStunOnlyFallback(TurnRelayStatus.TEMPORARILY_UNAVAILABLE)
            }

            val parsed = parseWorkerResponse(
                statusCode = response.statusCode,
                responseBody = response.body,
                nowMillis = clockMillis()
            )
            val resolved = if (parsed.turnRelayStatus == TurnRelayStatus.TEMPORARILY_UNAVAILABLE &&
                !parsed.hasTurnRelay() &&
                response.statusCode != 429
            ) {
                buildStaticOrStunOnlyFallback(TurnRelayStatus.TEMPORARILY_UNAVAILABLE)
            } else {
                parsed
            }
            when (resolved.turnRelayStatus) {
                TurnRelayStatus.TURNIX_READY -> {
                    cachedConfig = resolved
                    quotaExhaustedUntilMillis = 0L
                    rateLimitedUntilMillis = 0L
                    lastQuotaNotice = null
                    val remainingSec = ((resolved.expiresAtMillis - clockMillis()) / 1000L).coerceAtLeast(0L)
                    logInfo(
                        "TURN credentials resolved (status=TURNIX_READY, servers=${resolved.iceServers.size}, hasRelay=${resolved.hasTurnRelay()}, ttlRemainingSec=$remainingSec)"
                    )
                }
                TurnRelayStatus.QUOTA_EXHAUSTED -> {
                    cachedConfig = null
                    quotaExhaustedUntilMillis = clockMillis() + QUOTA_COOLDOWN_MS
                    lastQuotaNotice = resolved.userNotice ?: DEFAULT_QUOTA_EXHAUSTED_NOTICE
                    logWarn("TURN relay quota exhausted (HTTP ${response.statusCode}); using STUN-only fallback")
                }
                TurnRelayStatus.TEMPORARILY_UNAVAILABLE -> {
                    if (response.statusCode == 429) {
                        val backoffSec = (response.retryAfterSeconds ?: DEFAULT_RATE_LIMIT_COOLDOWN_SEC)
                            .coerceIn(5L, 300L)
                        rateLimitedUntilMillis = clockMillis() + (backoffSec * 1000L)
                    }
                    logWarn("TURN Worker unavailable (HTTP ${response.statusCode}); using fallback (hasRelay=${resolved.hasTurnRelay()})")
                }
                else -> Unit
            }
            resolved
        }
    }

    fun clearCache() {
        cachedConfig = null
        quotaExhaustedUntilMillis = 0L
        rateLimitedUntilMillis = 0L
        lastQuotaNotice = null
    }

    private fun buildStaticOrStunOnlyFallback(defaultStatus: TurnRelayStatus): ResolvedIceConfig {
        val staticUrls = staticFallbackTurnUrlsProvider()
            .split(',')
            .map { it.trim() }
            .filter { isAllowedIceUrl(it) && (it.startsWith("turn:", true) || it.startsWith("turns:", true)) }

        if (staticUrls.isNotEmpty()) {
            val servers = buildDefaultStunServers() + IceServerSpec(
                urls = staticUrls,
                username = staticFallbackTurnUserProvider().trim().ifBlank { null },
                credential = staticFallbackTurnCredentialProvider().trim().ifBlank { null }
            )
            return ResolvedIceConfig(
                iceServers = servers,
                turnRelayStatus = TurnRelayStatus.TURNIX_READY,
                expiresAtMillis = clockMillis() + 30 * 60 * 1000L,
                userNotice = null
            )
        }
        return buildStunOnlyConfig(status = defaultStatus, userNotice = null)
    }

    companion object {
        private const val TAG = "TurnixIceProvider"
        private const val CACHE_REFRESH_BUFFER_MS = 120_000L
        private const val DEFAULT_CREDENTIAL_TTL_MS = 3_600_000L
        private const val QUOTA_COOLDOWN_MS = 10 * 60 * 1000L
        private const val DEFAULT_RATE_LIMIT_COOLDOWN_SEC = 60L
        private const val CONNECT_TIMEOUT_MS = 4_500
        private const val READ_TIMEOUT_MS = 5_500

        const val DEFAULT_QUOTA_EXHAUSTED_NOTICE =
            "Free relay quota (10 GB/month) reached. Direct Wi-Fi calls still work, but strict cellular networks may not connect."

        private val ICE_URL_REGEX = Regex(
            pattern = "^(stun|stuns|turn|turns):[a-zA-Z0-9._:\\-\\[\\]]+(\\?transport=(udp|tcp))?$",
            option = RegexOption.IGNORE_CASE
        )

        fun buildDefaultStunServers(): List<IceServerSpec> = listOf(
            IceServerSpec(urls = listOf("stun:stun.turnix.io:3478")),
            IceServerSpec(urls = listOf("stun:stun.l.google.com:19302")),
            IceServerSpec(urls = listOf("stun:stun.cloudflare.com:3478"))
        )

        fun buildStunOnlyConfig(
            status: TurnRelayStatus = TurnRelayStatus.DIRECT_P2P_ONLY,
            userNotice: String? = null
        ): ResolvedIceConfig = ResolvedIceConfig(
            iceServers = buildDefaultStunServers(),
            turnRelayStatus = status,
            expiresAtMillis = 0L,
            userNotice = userNotice
        )

        fun isValidHttpsEndpoint(endpointUrl: String): Boolean {
            return runCatching {
                val uri = URI(endpointUrl.trim())
                uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
            }.getOrDefault(false)
        }

        fun isAllowedIceUrl(url: String): Boolean {
            return ICE_URL_REGEX.matches(url.trim())
        }

        fun parseWorkerResponse(
            statusCode: Int,
            responseBody: String,
            nowMillis: Long = System.currentTimeMillis()
        ): ResolvedIceConfig {
            val json = runCatching {
                if (responseBody.isBlank()) null else JSONObject(responseBody)
            }.getOrNull()

            val errorCode = json?.optString("error", "").orEmpty()
            val message = json?.optString("message", "").orEmpty().trim().ifBlank { null }
            val quotaFlag = json?.optBoolean("quotaExhausted", false) ?: false

            if (statusCode == 402 ||
                quotaFlag ||
                errorCode.equals("QUOTA_EXHAUSTED", ignoreCase = true) ||
                (statusCode == 429 && !errorCode.equals("RATE_LIMITED", ignoreCase = true))
            ) {
                return buildStunOnlyConfig(
                    status = TurnRelayStatus.QUOTA_EXHAUSTED,
                    userNotice = message ?: DEFAULT_QUOTA_EXHAUSTED_NOTICE
                )
            }

            if (statusCode == 503 && errorCode.equals("TURN_NOT_CONFIGURED", ignoreCase = true)) {
                return buildStunOnlyConfig(
                    status = TurnRelayStatus.NOT_CONFIGURED,
                    userNotice = null
                )
            }

            if (statusCode !in 200..299 || json == null) {
                return buildStunOnlyConfig(
                    status = TurnRelayStatus.TEMPORARILY_UNAVAILABLE,
                    userNotice = null
                )
            }

            val parsedServers = parseIceServerArray(json.optJSONArray("iceServers"))
            val hasTurn = parsedServers.any { spec ->
                spec.urls.any {
                    it.startsWith("turn:", ignoreCase = true) ||
                        it.startsWith("turns:", ignoreCase = true)
                }
            }

            if (parsedServers.isEmpty()) {
                return buildStunOnlyConfig(
                    status = TurnRelayStatus.TEMPORARILY_UNAVAILABLE,
                    userNotice = null
                )
            }

            // Always keep fast STUN servers first so direct P2P is preferred before TURN relay.
            val mergedServers = mergeWithDefaultStun(parsedServers)
            val parsedExpiresAt = parseIsoTimestampMillis(json.optString("expiresAt", ""))
                ?.takeIf { it > nowMillis }
            val ttlFallback = nowMillis + (json.optLong("ttlSeconds", 3600L).coerceIn(300L, 86400L) * 1000L)
            val expiresAtMillis = parsedExpiresAt ?: ttlFallback.takeIf { it > nowMillis }
                ?: (nowMillis + DEFAULT_CREDENTIAL_TTL_MS)

            return ResolvedIceConfig(
                iceServers = mergedServers,
                turnRelayStatus = if (hasTurn) TurnRelayStatus.TURNIX_READY else TurnRelayStatus.DIRECT_P2P_ONLY,
                expiresAtMillis = expiresAtMillis,
                userNotice = null
            )
        }

        private fun parseIceServerArray(array: JSONArray?): List<IceServerSpec> {
            if (array == null) return emptyList()
            val result = mutableListOf<IceServerSpec>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val urls = mutableListOf<String>()
                val urlsArray = item.optJSONArray("urls")
                if (urlsArray != null) {
                    for (u in 0 until urlsArray.length()) {
                        val candidate = urlsArray.optString(u, "").trim()
                        if (isAllowedIceUrl(candidate)) {
                            urls.add(candidate)
                        }
                    }
                } else {
                    val single = item.optString("urls", item.optString("url", "")).trim()
                    if (isAllowedIceUrl(single)) {
                        urls.add(single)
                    }
                }
                if (urls.isEmpty()) continue
                val username = item.optString("username", "").trim().ifBlank { null }
                val credential = item.optString("credential", "").trim().ifBlank { null }
                result.add(
                    IceServerSpec(
                        urls = urls.distinct(),
                        username = username,
                        credential = credential
                    )
                )
            }
            return result
        }

        private fun mergeWithDefaultStun(workerServers: List<IceServerSpec>): List<IceServerSpec> {
            val seenStunUrls = workerServers
                .filter { it.username == null && it.credential == null }
                .flatMap { it.urls }
                .map { it.lowercase(Locale.US) }
                .toSet()

            val extraStun = buildDefaultStunServers().filter { defaultSpec ->
                defaultSpec.urls.none { it.lowercase(Locale.US) in seenStunUrls }
            }
            return extraStun + workerServers
        }

        internal fun parseIsoTimestampMillis(raw: String?): Long? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isBlank()) return null
            // Normalize fractional seconds (e.g. microseconds .123456Z -> milliseconds .123Z)
            val value = trimmed.replace(Regex("\\.(\\d{3})\\d+"), ".$1")
                .replace(Regex("\\.(\\d{1,2})(?=[Zz+-])")) { match ->
                    ".${match.groupValues[1].padEnd(3, '0')}"
                }
                .replace("+00:00", "Z")
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                "yyyy-MM-dd'T'HH:mm:ssXXX"
            )
            for (pattern in patterns) {
                val parsed = runCatching {
                    SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }.parse(value)?.time
                }.getOrNull()
                if (parsed != null && parsed > 0L) return parsed
            }
            return null
        }

        private fun executeHttpsPost(endpointUrl: String, firebaseIdToken: String): WorkerHttpResponse {
            val connection = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                doOutput = true
                setRequestProperty("Authorization", "Bearer $firebaseIdToken")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            return try {
                connection.outputStream.use { os ->
                    os.write("{}".toByteArray(Charsets.UTF_8))
                }
                val code = connection.responseCode
                val retryAfterSec = connection.getHeaderField("Retry-After")
                    ?.trim()
                    ?.toLongOrNull()
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = if (stream != null) {
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                } else {
                    ""
                }
                WorkerHttpResponse(statusCode = code, body = body, retryAfterSeconds = retryAfterSec)
            } finally {
                connection.disconnect()
            }
        }

        private fun logInfo(msg: String) {
            runCatching { Log.i(TAG, msg) }
        }

        private fun logWarn(msg: String) {
            runCatching { Log.w(TAG, msg) }
        }
    }
}

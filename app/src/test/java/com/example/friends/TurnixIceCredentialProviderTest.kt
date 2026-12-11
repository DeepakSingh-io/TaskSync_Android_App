package com.example.friends

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TurnixIceCredentialProviderTest {

    @Test
    fun parsesTurnixWorkerUdpTcpTlsAndKeepsDirectP2pStunServers() {
        val now = 1_750_000_000_000L
        val body = """
            {
              "iceServers": [
                { "urls": ["stun:stun.turnix.io:3478"] },
                {
                  "username": "1750003600:temp_user",
                  "credential": "temp_secret_credential",
                  "urls": [
                    "turn:eu.turnix.io:3478?transport=udp",
                    "turn:eu.turnix.io:3478?transport=tcp",
                    "turns:eu.turnix.io:443?transport=udp",
                    "turns:eu.turnix.io:443?transport=tcp",
                    "http://evil.example.com/blocked"
                  ]
                }
              ],
              "expiresAt": "2030-01-01T00:00:00Z",
              "ttlSeconds": 3600,
              "quotaExhausted": false
            }
        """.trimIndent()

        val resolved = TurnixIceCredentialProvider.parseWorkerResponse(
            statusCode = 200,
            responseBody = body,
            nowMillis = now
        )

        assertEquals(TurnRelayStatus.TURNIX_READY, resolved.turnRelayStatus)
        assertTrue(resolved.hasTurnRelay())
        assertNull(resolved.userNotice)

        val allUrls = resolved.iceServers.flatMap { it.urls }
        assertTrue(allUrls.any { it == "stun:stun.turnix.io:3478" })
        assertTrue(allUrls.any { it == "stun:stun.l.google.com:19302" })
        assertTrue(allUrls.any { it == "turn:eu.turnix.io:3478?transport=udp" })
        assertTrue(allUrls.any { it == "turn:eu.turnix.io:3478?transport=tcp" })
        assertTrue(allUrls.any { it == "turns:eu.turnix.io:443?transport=udp" })
        assertTrue(allUrls.any { it == "turns:eu.turnix.io:443?transport=tcp" })
        assertFalse(allUrls.any { it.startsWith("http:") })

        val turnSpec = resolved.iceServers.first { it.username != null }
        assertEquals("1750003600:temp_user", turnSpec.username)
        assertEquals("temp_secret_credential", turnSpec.credential)
    }

    @Test
    fun cachesTurnixCredentialsUntilRefreshBufferThenRefreshes() = runBlocking {
        var now = 1_750_000_000_000L
        var httpCalls = 0

        val provider = TurnixIceCredentialProvider(
            endpointUrlProvider = { "https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials" },
            idTokenFetcher = { "firebase_id_token_1" },
            httpClient = { _, token ->
                httpCalls++
                assertEquals("firebase_id_token_1", token)
                WorkerHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "iceServers": [
                            {
                              "username": "u_$httpCalls",
                              "credential": "c_$httpCalls",
                              "urls": [
                                "turn:us.turnix.io:3478?transport=udp",
                                "turn:us.turnix.io:3478?transport=tcp",
                                "turns:us.turnix.io:443?transport=tcp"
                              ]
                            }
                          ],
                          "ttlSeconds": 600
                        }
                    """.trimIndent()
                )
            },
            clockMillis = { now },
            staticFallbackTurnUrlsProvider = { "" }
        )

        val first = provider.getIceConfig()
        assertEquals(TurnRelayStatus.TURNIX_READY, first.turnRelayStatus)
        assertEquals(1, httpCalls)

        // Advance 3 minutes (still >120s before 10-minute expiry): cache hit
        now += 180_000L
        val second = provider.getIceConfig()
        assertEquals(1, httpCalls)
        assertEquals("u_1", second.iceServers.first { it.username != null }.username)

        // Advance past refresh buffer (9 minutes elapsed out of 10): refreshes cleanly
        now += 360_000L
        val third = provider.getIceConfig()
        assertEquals(2, httpCalls)
        assertEquals("u_2", third.iceServers.first { it.username != null }.username)
    }

    @Test
    fun handles429QuotaExhaustionWithStunOnlyFallbackAndCooldown() = runBlocking {
        var now = 1_750_000_000_000L
        var httpCalls = 0

        val provider = TurnixIceCredentialProvider(
            endpointUrlProvider = { "https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials" },
            idTokenFetcher = { "firebase_id_token_ok" },
            httpClient = { _, _ ->
                httpCalls++
                WorkerHttpResponse(
                    statusCode = 429,
                    body = """
                        {
                          "error": "QUOTA_EXHAUSTED",
                          "quotaExhausted": true,
                          "message": "Monthly free TURN relay limit (10 GB) has been reached."
                        }
                    """.trimIndent()
                )
            },
            clockMillis = { now },
            staticFallbackTurnUrlsProvider = { "" }
        )

        val first = provider.getIceConfig()
        assertEquals(TurnRelayStatus.QUOTA_EXHAUSTED, first.turnRelayStatus)
        assertFalse(first.hasTurnRelay())
        assertTrue(first.iceServers.isNotEmpty())
        assertNotNull(first.userNotice)
        assertTrue(first.userNotice!!.contains("10 GB"))
        assertEquals(1, httpCalls)

        // During 10-minute cooldown, does NOT hammer the worker
        now += 60_000L
        val duringCooldown = provider.getIceConfig()
        assertEquals(TurnRelayStatus.QUOTA_EXHAUSTED, duringCooldown.turnRelayStatus)
        assertEquals(1, httpCalls)
    }

    @Test
    fun retriesOnceWithForcedFirebaseTokenRefreshOn401() = runBlocking {
        val refreshFlags = mutableListOf<Boolean>()
        var calls = 0

        val provider = TurnixIceCredentialProvider(
            endpointUrlProvider = { "https://mediachat-turn-broker.example.workers.dev/v1/ice-credentials" },
            idTokenFetcher = { forceRefresh ->
                refreshFlags.add(forceRefresh)
                if (forceRefresh) "fresh_token" else "stale_token"
            },
            httpClient = { _, token ->
                calls++
                if (token == "stale_token") {
                    WorkerHttpResponse(401, """{"error":"INVALID_TOKEN"}""")
                } else {
                    WorkerHttpResponse(
                        200,
                        """
                        {
                          "iceServers": [
                            {
                              "username": "u_fresh",
                              "credential": "c_fresh",
                              "urls": ["turns:eu.turnix.io:443?transport=tcp"]
                            }
                          ],
                          "ttlSeconds": 3600
                        }
                        """.trimIndent()
                    )
                }
            },
            staticFallbackTurnUrlsProvider = { "" }
        )

        val resolved = provider.getIceConfig()
        assertEquals(TurnRelayStatus.TURNIX_READY, resolved.turnRelayStatus)
        assertEquals(2, calls)
        assertEquals(listOf(false, true), refreshFlags)
    }

    @Test
    fun rejectsNonHttpsEndpointAndNeverUsesMeteredOpenRelay() = runBlocking {
        var httpCalls = 0
        val provider = TurnixIceCredentialProvider(
            endpointUrlProvider = { "http://insecure.example.com/v1/ice-credentials" },
            idTokenFetcher = { "token" },
            httpClient = { _, _ ->
                httpCalls++
                WorkerHttpResponse(200, "{}")
            },
            staticFallbackTurnUrlsProvider = { "" }
        )

        val resolved = provider.getIceConfig()
        assertEquals(0, httpCalls)
        assertEquals(TurnRelayStatus.NOT_CONFIGURED, resolved.turnRelayStatus)
        assertFalse(resolved.hasTurnRelay())
        assertTrue(resolved.iceServers.flatMap { it.urls }.none { it.contains("openrelay.metered.ca") })
    }

    @Test
    fun defaultBuildConfigUsesDeployedMediachatTurnBrokerEndpoint() {
        assertEquals(
            "https://mediachat-turn-broker.system-runtime-gateway.workers.dev/v1/ice-credentials",
            com.example.BuildConfig.TURN_CREDENTIAL_ENDPOINT
        )
        assertTrue(
            TurnixIceCredentialProvider.isValidHttpsEndpoint(
                com.example.BuildConfig.TURN_CREDENTIAL_ENDPOINT
            )
        )
    }

    @Test
    fun respects429RateLimitRetryAfterCooldownAndRecoversAfterward() = runBlocking {
        var now = 1_750_000_000_000L
        var httpCalls = 0

        val provider = TurnixIceCredentialProvider(
            endpointUrlProvider = { "https://mediachat-turn-broker.system-runtime-gateway.workers.dev/v1/ice-credentials" },
            idTokenFetcher = { "firebase_id_token_ok" },
            httpClient = { _, _ ->
                httpCalls++
                if (httpCalls == 1) {
                    WorkerHttpResponse(
                        statusCode = 429,
                        body = """{"error":"RATE_LIMITED","message":"Too many credential requests."}""",
                        retryAfterSeconds = 45L
                    )
                } else {
                    WorkerHttpResponse(
                        statusCode = 200,
                        body = """
                            {
                              "iceServers": [
                                {
                                  "username": "u_recovered",
                                  "credential": "c_recovered",
                                  "urls": [
                                    "turn:eu.turnix.io:3478?transport=udp",
                                    "turns:eu.turnix.io:443?transport=tcp"
                                  ]
                                }
                              ],
                              "ttlSeconds": 3600
                            }
                        """.trimIndent()
                    )
                }
            },
            clockMillis = { now },
            staticFallbackTurnUrlsProvider = { "" }
        )

        val rateLimited = provider.getIceConfig()
        assertEquals(TurnRelayStatus.TEMPORARILY_UNAVAILABLE, rateLimited.turnRelayStatus)
        assertFalse(rateLimited.hasTurnRelay())
        assertTrue(rateLimited.iceServers.isNotEmpty())
        assertEquals(1, httpCalls)

        // 20s later (inside 45s Retry-After window): skips Worker call to respect rate limit
        now += 20_000L
        val stillCoolingDown = provider.getIceConfig()
        assertEquals(TurnRelayStatus.TEMPORARILY_UNAVAILABLE, stillCoolingDown.turnRelayStatus)
        assertEquals(1, httpCalls)

        // 30s later (50s total > 45s cooldown): retries and succeeds
        now += 30_000L
        val recovered = provider.getIceConfig()
        assertEquals(TurnRelayStatus.TURNIX_READY, recovered.turnRelayStatus)
        assertTrue(recovered.hasTurnRelay())
        assertEquals(2, httpCalls)
    }

    @Test
    fun handlesNetworkExceptionGracefullyWithStunOnlyFallback() = runBlocking {
        val provider = TurnixIceCredentialProvider(
            endpointUrlProvider = { "https://mediachat-turn-broker.system-runtime-gateway.workers.dev/v1/ice-credentials" },
            idTokenFetcher = { "firebase_id_token_ok" },
            httpClient = { _, _ -> throw java.io.IOException("Simulated network timeout") },
            staticFallbackTurnUrlsProvider = { "" }
        )

        val fallback = provider.getIceConfig()
        assertEquals(TurnRelayStatus.TEMPORARILY_UNAVAILABLE, fallback.turnRelayStatus)
        assertFalse(fallback.hasTurnRelay())
        assertTrue(fallback.iceServers.flatMap { it.urls }.any { it.startsWith("stun:") })
        assertTrue(fallback.toWebRtcIceServers().isNotEmpty())
    }

    @Test
    fun fallsBackToConfiguredStaticTurnWhenWorkerNetworkFails() = runBlocking {
        val provider = TurnixIceCredentialProvider(
            endpointUrlProvider = { "https://mediachat-turn-broker.system-runtime-gateway.workers.dev/v1/ice-credentials" },
            idTokenFetcher = { "firebase_id_token_ok" },
            httpClient = { _, _ -> throw java.io.IOException("Simulated worker unreachable") },
            staticFallbackTurnUrlsProvider = { "turn:relay.example.com:3478?transport=udp,turns:relay.example.com:443?transport=tcp" },
            staticFallbackTurnUserProvider = { "static_u" },
            staticFallbackTurnCredentialProvider = { "static_c" }
        )

        val fallback = provider.getIceConfig()
        assertEquals(TurnRelayStatus.TURNIX_READY, fallback.turnRelayStatus)
        assertTrue(fallback.hasTurnRelay())
        val urls = fallback.iceServers.flatMap { it.urls }
        assertTrue(urls.contains("turn:relay.example.com:3478?transport=udp"))
        assertTrue(urls.contains("turns:relay.example.com:443?transport=tcp"))
    }

    @Test
    fun parsesMicrosecondAndUtcOffsetExpiresAtAndBuildsWebRtcIceServers() {
        val now = 1_750_000_000_000L
        val microParsed = TurnixIceCredentialProvider.parseIsoTimestampMillis("2030-01-01T00:00:00.123456Z")
        val offsetParsed = TurnixIceCredentialProvider.parseIsoTimestampMillis("2030-01-01T00:00:00+00:00")
        assertNotNull(microParsed)
        assertNotNull(offsetParsed)
        assertTrue(microParsed!! > now)
        assertTrue(offsetParsed!! > now)

        // Past expiresAt should safely fall back to ttlSeconds
        val body = """
            {
              "iceServers": [
                {
                  "username": "temp_user",
                  "credential": "temp_pass",
                  "urls": [
                    "turn:eu.turnix.io:3478?transport=udp",
                    "turn:eu.turnix.io:3478?transport=tcp",
                    "turns:eu.turnix.io:443?transport=tcp"
                  ]
                }
              ],
              "expiresAt": "2020-01-01T00:00:00.123456Z",
              "ttlSeconds": 1800
            }
        """.trimIndent()

        val resolved = TurnixIceCredentialProvider.parseWorkerResponse(
            statusCode = 200,
            responseBody = body,
            nowMillis = now
        )
        assertEquals(TurnRelayStatus.TURNIX_READY, resolved.turnRelayStatus)
        assertEquals(now + 1_800_000L, resolved.expiresAtMillis)

        val webrtcServers = resolved.toWebRtcIceServers()
        assertTrue(webrtcServers.size >= 4)
        val turnServer = webrtcServers.first { it.username == "temp_user" }
        assertEquals("temp_pass", turnServer.password)
        assertTrue(turnServer.urls.contains("turn:eu.turnix.io:3478?transport=udp"))
        assertTrue(turnServer.urls.contains("turn:eu.turnix.io:3478?transport=tcp"))
        assertTrue(turnServer.urls.contains("turns:eu.turnix.io:443?transport=tcp"))
    }
}


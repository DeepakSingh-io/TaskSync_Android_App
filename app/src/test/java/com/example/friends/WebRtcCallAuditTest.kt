package com.example.friends

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebRtcCallAuditTest {

    @Test
    fun summarizeSdpForLog_identifiesAudioOnlyCall() {
        val audioOnlySdp = """
            v=0
            o=- 12345 2 IN IP4 127.0.0.1
            s=-
            t=0 0
            m=audio 9 UDP/TLS/RTP/SAVPF 111
            c=IN IP4 0.0.0.0
            a=sendrecv
        """.trimIndent()

        assertEquals("audio=sendrecv video=none", WebRtcCallManager.summarizeSdpForLog(audioOnlySdp))
    }

    @Test
    fun summarizeSdpForLog_identifiesBidirectionalVideoCall() {
        val videoSdp = """
            v=0
            o=- 12345 2 IN IP4 127.0.0.1
            s=-
            t=0 0
            m=audio 9 UDP/TLS/RTP/SAVPF 111
            a=sendrecv
            m=video 9 UDP/TLS/RTP/SAVPF 96 97
            a=rtpmap:96 VP8/90000
            a=rtpmap:97 rtx/90000
            a=fmtp:97 apt=96
            a=sendrecv
        """.trimIndent()

        assertEquals("audio=sendrecv video=sendrecv", WebRtcCallManager.summarizeSdpForLog(videoSdp))
    }

    @Test
    fun summarizeSdpForLog_identifiesOneCameraDisabledRecvOnlyThenRenegotiated() {
        val recvOnlyAnswerSdp = """
            v=0
            m=audio 9 UDP/TLS/RTP/SAVPF 111
            a=sendrecv
            m=video 9 UDP/TLS/RTP/SAVPF 96
            a=recvonly
        """.trimIndent()

        assertEquals("audio=sendrecv video=recvonly", WebRtcCallManager.summarizeSdpForLog(recvOnlyAnswerSdp))
    }

    @Test
    fun connectionStatusLabels_distinguishAudioAndVideo() {
        assertEquals("Connecting audio…", WebRtcConnectionStatus.CONNECTING.labelFor(isVideoCall = false))
        assertEquals("Connecting video…", WebRtcConnectionStatus.CONNECTING.labelFor(isVideoCall = true))
        assertEquals("Audio connected", WebRtcConnectionStatus.CONNECTED.labelFor(isVideoCall = false))
        assertEquals("Video connected", WebRtcConnectionStatus.CONNECTED.labelFor(isVideoCall = true))
        assertEquals("Reconnecting video…", WebRtcConnectionStatus.RECONNECTING.labelFor(isVideoCall = true))
    }

    @Test
    fun turnixStunOnlyFallback_preservesDirectP2pWithoutMeteredOpenRelay() {
        val stunOnly = TurnixIceCredentialProvider.buildStunOnlyConfig(
            status = TurnRelayStatus.DIRECT_P2P_ONLY
        )
        val urls = stunOnly.iceServers.flatMap { it.urls }
        assertFalse(stunOnly.hasTurnRelay())
        assertTrue(urls.any { it.startsWith("stun:stun.turnix.io") })
        assertTrue(urls.any { it.startsWith("stun:stun.l.google.com") })
        assertTrue(urls.none { it.contains("openrelay.metered.ca") })
    }
}

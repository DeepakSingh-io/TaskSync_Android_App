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

    @Test
    fun classifyVideoPipeline_distinguishesEveryStallStageAccurately() {
        assertEquals(
            VideoPipelineDiagnosis.CONNECTING,
            WebRtcCallManager.classifyVideoPipeline(
                isConnected = false,
                hasPreviousSample = true,
                isLocalCameraExpected = true,
                deltaLocalCaptured = 0,
                deltaFramesEncoded = 0,
                deltaFramesSent = 0,
                deltaFramesReceived = 0,
                deltaFramesDecoded = 0,
                deltaRemoteSinkFrames = 0,
                totalFramesReceived = 0,
                totalFramesDecoded = 0,
                hasRemoteTrack = false,
                attachedRemoteSinks = 1
            )
        )

        assertEquals(
            VideoPipelineDiagnosis.CAMERA_CAPTURE_STALLED,
            WebRtcCallManager.classifyVideoPipeline(
                isConnected = true,
                hasPreviousSample = true,
                isLocalCameraExpected = true,
                deltaLocalCaptured = 0,
                deltaFramesEncoded = 0,
                deltaFramesSent = 0,
                deltaFramesReceived = 60,
                deltaFramesDecoded = 60,
                deltaRemoteSinkFrames = 60,
                totalFramesReceived = 120,
                totalFramesDecoded = 120,
                hasRemoteTrack = true,
                attachedRemoteSinks = 1
            )
        )

        assertEquals(
            VideoPipelineDiagnosis.ENCODER_STALLED,
            WebRtcCallManager.classifyVideoPipeline(
                isConnected = true,
                hasPreviousSample = true,
                isLocalCameraExpected = true,
                deltaLocalCaptured = 45,
                deltaFramesEncoded = 0,
                deltaFramesSent = 0,
                deltaFramesReceived = 45,
                deltaFramesDecoded = 45,
                deltaRemoteSinkFrames = 45,
                totalFramesReceived = 90,
                totalFramesDecoded = 90,
                hasRemoteTrack = true,
                attachedRemoteSinks = 1
            )
        )

        assertEquals(
            VideoPipelineDiagnosis.DECODER_STALLED,
            WebRtcCallManager.classifyVideoPipeline(
                isConnected = true,
                hasPreviousSample = true,
                isLocalCameraExpected = true,
                deltaLocalCaptured = 45,
                deltaFramesEncoded = 45,
                deltaFramesSent = 45,
                deltaFramesReceived = 45,
                deltaFramesDecoded = 0,
                deltaRemoteSinkFrames = 0,
                totalFramesReceived = 90,
                totalFramesDecoded = 1,
                hasRemoteTrack = true,
                attachedRemoteSinks = 1
            )
        )

        assertEquals(
            VideoPipelineDiagnosis.RENDERER_STALLED,
            WebRtcCallManager.classifyVideoPipeline(
                isConnected = true,
                hasPreviousSample = true,
                isLocalCameraExpected = true,
                deltaLocalCaptured = 45,
                deltaFramesEncoded = 45,
                deltaFramesSent = 45,
                deltaFramesReceived = 45,
                deltaFramesDecoded = 45,
                deltaRemoteSinkFrames = 0,
                totalFramesReceived = 90,
                totalFramesDecoded = 90,
                hasRemoteTrack = true,
                attachedRemoteSinks = 1
            )
        )

        assertEquals(
            VideoPipelineDiagnosis.NETWORK_OR_ICE_STALLED,
            WebRtcCallManager.classifyVideoPipeline(
                isConnected = true,
                hasPreviousSample = true,
                isLocalCameraExpected = true,
                deltaLocalCaptured = 45,
                deltaFramesEncoded = 45,
                deltaFramesSent = 45,
                deltaFramesReceived = 0,
                deltaFramesDecoded = 0,
                deltaRemoteSinkFrames = 0,
                totalFramesReceived = 1,
                totalFramesDecoded = 1,
                hasRemoteTrack = true,
                attachedRemoteSinks = 1
            )
        )

        assertEquals(
            VideoPipelineDiagnosis.HEALTHY,
            WebRtcCallManager.classifyVideoPipeline(
                isConnected = true,
                hasPreviousSample = true,
                isLocalCameraExpected = true,
                deltaLocalCaptured = 60,
                deltaFramesEncoded = 60,
                deltaFramesSent = 60,
                deltaFramesReceived = 60,
                deltaFramesDecoded = 60,
                deltaRemoteSinkFrames = 60,
                totalFramesReceived = 120,
                totalFramesDecoded = 120,
                hasRemoteTrack = true,
                attachedRemoteSinks = 1
            )
        )
    }

    @Test
    fun filterAndOrderVideoCodecs_prioritizesHardwareH264AndVp8ThenSoftwareVp8Vp9AndExcludesAv1() {
        val swCodecs = listOf(
            org.webrtc.VideoCodecInfo("AV1", emptyMap<String, String>(), emptyList<String>()),
            org.webrtc.VideoCodecInfo("VP9", emptyMap<String, String>(), emptyList<String>()),
            org.webrtc.VideoCodecInfo("VP8", emptyMap<String, String>(), emptyList<String>())
        )
        val hwCodecs = listOf(
            org.webrtc.VideoCodecInfo("VP8", emptyMap<String, String>(), emptyList<String>()),
            org.webrtc.VideoCodecInfo("H264", mapOf("profile-level-id" to "42e01f"), emptyList<String>()),
            org.webrtc.VideoCodecInfo("H265", emptyMap<String, String>(), emptyList<String>())
        )

        val ordered = WebRtcCallManager.filterAndOrderVideoCodecs(swCodecs, hwCodecs)
        assertEquals(listOf("H264", "VP8", "VP9"), ordered.map { it.name })
    }

    @Test
    fun filterAndOrderVideoCodecs_fallsBackToSoftwareVp8AndVp9WhenNoHardwareCodecs() {
        val swCodecs = listOf(
            org.webrtc.VideoCodecInfo("AV1", emptyMap<String, String>(), emptyList<String>()),
            org.webrtc.VideoCodecInfo("VP9", emptyMap<String, String>(), emptyList<String>()),
            org.webrtc.VideoCodecInfo("VP8", emptyMap<String, String>(), emptyList<String>())
        )

        val ordered = WebRtcCallManager.filterAndOrderVideoCodecs(swCodecs, emptyList())
        assertEquals(listOf("VP8", "VP9"), ordered.map { it.name })
    }

    @Test
    fun callVideoResolution_usesPracticalDefaultFrameRatesAndBitrates() {
        assertEquals(640, CallVideoResolution.MEDIUM.captureWidth)
        assertEquals(480, CallVideoResolution.MEDIUM.captureHeight)
        assertEquals(24, CallVideoResolution.MEDIUM.captureFps)
        assertEquals(800_000, CallVideoResolution.MEDIUM.maxBitrateBps)

        assertEquals(640, CallVideoResolution.AUTO.captureWidth)
        assertEquals(480, CallVideoResolution.AUTO.captureHeight)
        assertEquals(24, CallVideoResolution.AUTO.captureFps)

        assertEquals(1280, CallVideoResolution.HIGH.captureWidth)
        assertEquals(720, CallVideoResolution.HIGH.captureHeight)
        assertEquals(30, CallVideoResolution.HIGH.captureFps)
    }
}

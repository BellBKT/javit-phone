package com.javit.companion

import com.javit.companion.core.camera.BkEzvizCameraHelper
import com.javit.companion.core.camera.BkIpCamera
import com.javit.companion.core.camera.BkRtspSdpFixProxy
import com.javit.companion.core.satellite.BkSatelliteWavFallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BkV26FeaturesTest {

    @Test
    fun rtspSdpFixProxyPatchesEzvizC6nEmptySpropAndBasicAuth() {
        // Real captured EZVIZ C6N v5.3.2 SDP response!
        val headers = "RTSP/1.0 200 OK\r\nCSeq: 2\r\nContent-Type: application/sdp\r\n" +
            "Content-Base: rtsp://192.168.1.116:554/h264_stream/\r\nContent-Length: 210\r\n\r\n"
        val body = "v=0\r\na=control:rtsp://192.168.1.116:554/h264_stream/\r\n" +
            "m=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\n" +
            "a=fmtp:96 profile-level-id=420029; packetization-mode=1; sprop-parameter-sets=\r\n" +
            "m=audio 0 RTP/AVP 104\r\n"

        val (pHeaders, pBody) = BkRtspSdpFixProxy.patchRtspResponse(
            headers, body, "192.168.1.116:554", "127.0.0.1:45678"
        )
        assertTrue(pHeaders.contains("Content-Base: rtsp://127.0.0.1:45678/h264_stream/"))
        assertTrue(pBody.contains("a=control:rtsp://127.0.0.1:45678/h264_stream/"))
        // Strictly verify CRLF is preserved between a=fmtp and m=audio!
        assertTrue(pBody.contains("sprop-parameter-sets=${BkRtspSdpFixProxy.FALLBACK_H264_SPROP}\r\nm=audio 0 RTP/AVP 104\r\n"))
        assertEquals(pBody.toByteArray(Charsets.ISO_8859_1).size, BkRtspSdpFixProxy.extractContentLength(pHeaders))

        // 401 with Digest + Basic -> keeps Basic, drops Digest so loopback URI rewrite never breaks auth
        val h401 = "RTSP/1.0 401 Unauthorized\r\nCSeq: 1\r\n" +
            "WWW-Authenticate: Digest realm=\"abc\", nonce=\"123\"\r\n" +
            "WWW-Authenticate: Basic realm=\"abc\"\r\n\r\n"
        val (p401, _) = BkRtspSdpFixProxy.patchRtspResponse(h401, "", "192.168.1.116:554", "127.0.0.1:45678")
        assertFalse(p401.contains("Digest"))
        assertTrue(p401.contains("Basic"))
    }

    @Test
    fun ezvizC6nCameraBuildsRtspUrlAndRoundTripsJson() {
        val cam = BkIpCamera(
            id = "c1",
            name = "หน้าบ้าน",
            ip = "192.168.1.50",
            username = "admin",
            password = "ABCDEF",
            port = 554,
            streamPath = "/h264_stream"
        )
        assertEquals("rtsp://admin:ABCDEF@192.168.1.50:554/h264_stream", cam.buildRtspUrl())
        assertEquals("rtsp://192.168.1.50:554/h264_stream", cam.safeDisplayUrl())

        val custom = cam.copy(customRtspUrl = "rtsp://admin:123456@192.168.1.99:554/h264/ch1/main/av_stream")
        assertEquals("rtsp://admin:123456@192.168.1.99:554/h264/ch1/main/av_stream", custom.buildRtspUrl())
        assertTrue(custom.safeDisplayUrl().contains("://***@192.168.1.99"))

        val encoded = BkEzvizCameraHelper.encodeCamerasJson(listOf(cam))
        val decoded = BkEzvizCameraHelper.parseCamerasJson(encoded)
        assertEquals(1, decoded.size)
        assertEquals("หน้าบ้าน", decoded[0].name)
        assertEquals("ABCDEF", decoded[0].password)

        val matched = BkEzvizCameraHelper.findByVoiceQuery(decoded, "ดูกล้องหน้าบ้านให้หน่อย")
        assertNotNull(matched)
        assertEquals("c1", matched?.id)
    }

    @Test
    fun satelliteWavFallbackProducesValidRiffHeader() {
        val pcm = ShortArray(1600) { (it * 10).toShort() }
        val wav = BkSatelliteWavFallback.pcm16ToWavBytes(pcm, 16_000)
        assertEquals(44 + pcm.size * 2, wav.size)
        assertEquals('R'.code.toByte(), wav[0])
        assertEquals('I'.code.toByte(), wav[1])
        assertEquals('F'.code.toByte(), wav[2])
        assertEquals('F'.code.toByte(), wav[3])
        assertEquals('W'.code.toByte(), wav[8])
        assertEquals('A'.code.toByte(), wav[9])
        assertEquals('V'.code.toByte(), wav[10])
        assertEquals('E'.code.toByte(), wav[11])
    }
}

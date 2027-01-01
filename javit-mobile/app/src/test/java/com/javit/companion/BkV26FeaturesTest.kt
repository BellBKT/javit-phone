package com.javit.companion

import com.javit.companion.core.camera.BkEzvizCameraHelper
import com.javit.companion.core.camera.BkIpCamera
import com.javit.companion.core.satellite.BkSatelliteWavFallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BkV26FeaturesTest {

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

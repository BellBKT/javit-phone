package com.javit.companion

import com.javit.companion.core.camera.BkEzvizCameraHelper
import com.javit.companion.core.camera.BkIpCamera
import com.javit.companion.core.satellite.BkSatellitePreRollQueue
import com.javit.companion.core.satellite.BkTwincoreBridge
import com.javit.companion.core.satellite.BkTwincorePayload
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BkV27TwincoreTest {

    @Test
    fun buildsCompactTwincoreUdpJsonPayload() {
        val payload = BkTwincorePayload(
            aiState = "DANCING",
            dnd = false,
            musicPlaying = true,
            trackTitle = "Daft Punk - Get Lucky (Official Audio) 🎵",
            goldThb = 48550,
            goldChgPct = 0.6234,
            btcUsd = 94250,
            oilThb = 35.854,
            timerSec = 295,
            timerLabel = "ต้มมาม่า Noodle",
            satellitesOnline = 2,
            tuyaSummary = "INDOOR:1,PORCH:0,FRONT:0",
            toast = "LIGHT INDOOR ON"
        )
        val raw = BkTwincoreBridge.buildPacketJson(payload)
        val o = JSONObject(raw)
        assertEquals(1, o.getInt("v"))
        assertEquals("DANCING", o.getString("ai"))
        assertFalse(o.getBoolean("dnd"))
        assertTrue(o.getBoolean("music"))
        assertEquals("Daft Punk - Get Lucky (Off", o.getString("track"))
        assertEquals(48550, o.getInt("gold"))
        assertEquals(0.62, o.getDouble("gold_chg"), 0.001)
        assertEquals(94250, o.getInt("btc"))
        assertEquals(35.85, o.getDouble("oil"), 0.001)
        assertEquals(295, o.getInt("timer_sec"))
        assertEquals("Noodle", o.getString("timer_lbl"))
        assertEquals(2, o.getInt("sat_on"))
        assertEquals("INDOOR:1,PORCH:0,FRONT:0", o.getString("tuya"))
        assertEquals("LIGHT INDOOR ON", o.getString("toast"))
        assertTrue("Payload should remain compact for ESP32 UDP buffer", raw.length < 350)
    }

    @Test
    fun mapsThaiSwitchNamesToCrispAsciiLabels() {
        assertEquals("INDOOR", BkTwincoreBridge.mapSwitchToAsciiLabel("ไฟในบ้าน", 0))
        assertEquals("PORCH", BkTwincoreBridge.mapSwitchToAsciiLabel("ไฟระเบียง", 1))
        assertEquals("FRONT", BkTwincoreBridge.mapSwitchToAsciiLabel("ไฟหน้าบ้าน", 2))
        assertEquals("AIRCON", BkTwincoreBridge.mapSwitchToAsciiLabel("แอร์ห้องนอน", 3))
        assertEquals("SW5", BkTwincoreBridge.mapSwitchToAsciiLabel("อุปกรณ์พิเศษ", 4))
    }

    @Test
    fun parsesIncomingTwincoreTouchCommands() {
        assertEquals("double_tap", BkTwincoreBridge.parseIncomingCommand("""{"cmd":"double_tap"}"""))
        assertEquals("ping", BkTwincoreBridge.parseIncomingCommand("""{"cmd":"PING","ip":"192.168.1.140"}"""))
        assertNull(BkTwincoreBridge.parseIncomingCommand(""))
        assertNull(BkTwincoreBridge.parseIncomingCommand("not-json"))
    }

    @Test
    fun satellitePreRollQueuePreservesOrderAndRespectsBound() {
        val q = BkSatellitePreRollQueue(maxSamples = 640)
        q.offer(ShortArray(320) { 1 })
        q.offer(ShortArray(320) { 2 })
        assertEquals(640, q.sampleCount())
        // Third chunk evicts oldest chunk (value 1) -> keeps [2, 3]
        q.offer(ShortArray(320) { 3 })
        assertEquals(640, q.sampleCount())
        val drained = q.drain()
        assertEquals(2, drained.size)
        assertEquals(2.toShort(), drained[0][0])
        assertEquals(3.toShort(), drained[1][0])
        assertEquals(0, q.sampleCount())
    }

    @Test
    fun fuzzyThaiCameraMatcherResolvesSttSlipsAccurately() {
        val cams = listOf(
            BkIpCamera(id = "shop", name = "ร้าน", ip = "192.168.1.116"),
            BkIpCamera(id = "sala", name = "ศาลา", ip = "192.168.1.114")
        )
        // Real captured STT slip: "เป็นกล้องสาขา" -> must match "ศาลา", NOT fall back to "ร้าน"!
        assertEquals("sala", BkEzvizCameraHelper.findByVoiceQuery(cams, "เป็นกล้องสาขา")?.id)
        assertEquals("sala", BkEzvizCameraHelper.findByVoiceQuery(cams, "กล้องสลา")?.id)
        assertEquals("sala", BkEzvizCameraHelper.findByVoiceQuery(cams, "สลับเป็นกล้องศาลา")?.id)
        assertEquals("shop", BkEzvizCameraHelper.findByVoiceQuery(cams, "กล้องร้าน")?.id)
        assertEquals("shop", BkEzvizCameraHelper.findByVoiceQuery(cams, "เปิดกล้องล้าน")?.id)
    }
}

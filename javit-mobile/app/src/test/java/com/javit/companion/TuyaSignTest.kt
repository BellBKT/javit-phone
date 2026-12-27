package com.javit.companion

import com.javit.companion.smarthome.TuyaSign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ported verbatim from javit-robot-es3c28p/firmware/host_tests/test_tuya.cpp
 * to guarantee byte-for-byte signing & scaling parity with the ESP32 firmware.
 */
class TuyaSignTest {
    private val clientId = "1KAD46OrT9HafiKdsXeg"
    private val secret = "4OHBOnWOqaEC1mWXOpVL3yV50s0qGSRC"
    private val t = "1588925778000"
    private val nonce = "5138cc3a9033d69856923fd07b491173"
    private val headers = "area_id:29a33e8796834b1efa6\ncall_id:8afdb70ab2ed11eb85290242ac130003\n"

    @Test fun tuyaEmptyBodyHash() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            TuyaSign.sha256Hex("")
        )
    }

    @Test fun tuyaSignTokenRequest() {
        val url = TuyaSign.sortedUrl("/v1.0/token", listOf("grant_type" to "1"))
        assertEquals("/v1.0/token?grant_type=1", url)
        val s = TuyaSign.stringToSign("GET", "", headers, url)
        assertEquals(
            "9E48A3E93B302EEECC803C7241985D0A34EB944F40FB573C7B5C2A82158AF13E",
            TuyaSign.sign(clientId, secret, "", t, nonce, s)
        )
    }

    @Test fun tuyaSignBusinessRequest() {
        val url = TuyaSign.sortedUrl("/v2.0/apps/schema/users", listOf("page_size" to "50", "page_no" to "1"))
        assertEquals("/v2.0/apps/schema/users?page_no=1&page_size=50", url)
        val s = TuyaSign.stringToSign("GET", "", headers, url)
        assertEquals(
            "AE4481C692AA80B25F3A7E12C3A5FD9BBF6251539DD78E565A1A72A508A88784",
            TuyaSign.sign(clientId, secret, "3f4eda2bdec17232f67c0b188af3eec1", t, nonce, s)
        )
    }

    @Test fun tuyaNoQueryNoSignatureHeaders() {
        assertEquals("/v1.0/devices/abc/status", TuyaSign.sortedUrl("/v1.0/devices/abc/status"))
        val s = TuyaSign.stringToSign("POST", "{}", "", "/v1.0/devices/abc/commands")
        assertEquals(
            "POST\n44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a\n\n/v1.0/devices/abc/commands",
            s
        )
    }

    @Test fun tuyaHostsAndCategories() {
        assertEquals("openapi.tuyaus.com", TuyaSign.hostFor("us"))
        assertEquals("openapi-sg.iotbing.com", TuyaSign.hostFor("sg"))
        assertNull(TuyaSign.hostFor("mars"))
        assertEquals("สวิตช์", TuyaSign.categoryThai("kg"))
        assertEquals("ฮับรีโมต IR", TuyaSign.categoryThai("wnykq"))
        assertEquals("แอร์ (รีโมต IR)", TuyaSign.categoryThai("infrared_ac"))
        assertEquals("ทีวี (รีโมต IR)", TuyaSign.categoryThai("infrared_tv"))
        assertEquals("", TuyaSign.categoryThai("zzz"))
    }

    @Test fun tuyaSwitchCodes() {
        val gang3 = listOf("switch_1", "switch_2", "switch_3", "countdown_1", "relay_status")
        assertEquals(3, TuyaSign.channelCount(gang3))
        assertEquals("switch_2", TuyaSign.switchCode(gang3, 2))
        assertEquals("switch_1", TuyaSign.switchCode(gang3, 0))
        assertEquals("", TuyaSign.switchCode(gang3, 4))

        val plug = listOf("switch", "cur_power", "cur_voltage")
        assertEquals(0, TuyaSign.channelCount(plug))
        assertEquals("switch", TuyaSign.switchCode(plug, 1))

        val bulb = listOf("switch_led", "bright_value_v2", "temp_value_v2", "colour_data_v2")
        assertEquals("switch_led", TuyaSign.switchCode(bulb, 0))
        assertEquals("", TuyaSign.switchCode(bulb, 2))
        assertEquals("bright_value_v2", TuyaSign.brightCode(bulb))
        assertEquals("temp_value_v2", TuyaSign.tempCode(bulb))
        assertEquals("colour_data_v2", TuyaSign.colourCode(bulb))
    }

    @Test fun tuyaLightScalingAndColors() {
        assertEquals(10, TuyaSign.brightToRaw(1, true))
        assertEquals(1000, TuyaSign.brightToRaw(100, true))
        assertEquals(100, TuyaSign.brightFromRaw(1000, true))
        assertEquals(1, TuyaSign.brightFromRaw(10, true))
        assertEquals(255, TuyaSign.brightToRaw(100, false))
        assertEquals(0, TuyaSign.tempToRaw(0, true))
        assertEquals(1000, TuyaSign.tempToRaw(100, true))
        assertEquals(50, TuyaSign.tempFromRaw(500, true))

        val warm = TuyaSign.parseColor("warm")
        assertNotNull(warm); assertTrue(warm!!.isWhite); assertEquals(0, warm.tempPct)
        val warmTh = TuyaSign.parseColor("วอร์มไวท์")
        assertNotNull(warmTh); assertTrue(warmTh!!.isWhite); assertEquals(0, warmTh.tempPct)
        val neutral = TuyaSign.parseColor("neutral")
        assertNotNull(neutral); assertTrue(neutral!!.isWhite); assertEquals(50, neutral.tempPct)
        val daylight = TuyaSign.parseColor("daylight")
        assertNotNull(daylight); assertTrue(daylight!!.isWhite); assertEquals(100, daylight.tempPct)
        val k2700 = TuyaSign.parseColor("2700K")
        assertNotNull(k2700); assertTrue(k2700!!.isWhite); assertEquals(0, k2700.tempPct)
        val k6500 = TuyaSign.parseColor("6500k")
        assertNotNull(k6500); assertTrue(k6500!!.isWhite); assertEquals(100, k6500.tempPct)
        val red = TuyaSign.parseColor("red")
        assertNotNull(red); assertFalse(red!!.isWhite); assertEquals(0, red.h); assertEquals(1000, red.s)
        val greenTh = TuyaSign.parseColor("เขียว")
        assertNotNull(greenTh); assertFalse(greenTh!!.isWhite); assertEquals(120, greenTh.h)
        val blueTh = TuyaSign.parseColor("น้ำเงิน")
        assertNotNull(blueTh); assertFalse(blueTh!!.isWhite); assertEquals(240, blueTh.h)
        val hexGreen = TuyaSign.parseColor("#00FF00")
        assertNotNull(hexGreen); assertFalse(hexGreen!!.isWhite); assertEquals(120, hexGreen.h)
        assertEquals(1000, hexGreen.s); assertEquals(1000, hexGreen.v)
        assertNull(TuyaSign.parseColor("not_a_color"))
        assertEquals("007800ff00ff", TuyaSign.colourV1Hex(120, 1000, 1000))
    }

    @Test fun tuyaAcAndCapabilities() {
        assertEquals(0, TuyaSign.acModeCode("cool"))
        assertEquals(0, TuyaSign.acModeCode("เย็น"))
        assertEquals(1, TuyaSign.acModeCode("heat"))
        assertEquals(2, TuyaSign.acModeCode("auto"))
        assertEquals(3, TuyaSign.acModeCode("fan"))
        assertEquals(4, TuyaSign.acModeCode("ลดความชื้น"))
        assertEquals(-1, TuyaSign.acModeCode("turbo"))
        assertEquals("cool", TuyaSign.acModeName(0))
        assertEquals("dry", TuyaSign.acModeName(4))

        assertEquals(0, TuyaSign.acFanCode("auto"))
        assertEquals(1, TuyaSign.acFanCode("เบา"))
        assertEquals(2, TuyaSign.acFanCode("กลาง"))
        assertEquals(3, TuyaSign.acFanCode("แรง"))
        assertEquals(-1, TuyaSign.acFanCode("ultra"))
        assertEquals("high", TuyaSign.acFanName(3))

        val cHub = TuyaSign.capabilities("wnykq", emptyList())
        assertEquals(1, cHub.size)
        assertTrue(cHub[0].contains("ir_hub"))

        val cAc = TuyaSign.capabilities("infrared_ac", emptyList())
        assertEquals(4, cAc.size)

        val cBulb = TuyaSign.capabilities("dj", listOf("switch_led", "work_mode", "bright_value_v2", "temp_value_v2", "colour_data_v2"))
        assertEquals(4, cBulb.size)

        val cSw = TuyaSign.capabilities("kg", listOf("switch_1", "switch_2", "cur_power"))
        assertEquals(2, cSw.size)
        assertTrue(cSw[0].contains("channel 1-2"))
        assertEquals("power_meter", cSw[1])
    }
}

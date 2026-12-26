package com.javit.companion

import com.javit.companion.core.flasher.BkEspFlasher
import com.javit.companion.core.hardware.BkIrBlaster
import com.javit.companion.core.hardware.BkIrStore
import com.javit.companion.core.hardware.CustomIrButton
import com.javit.companion.storage.AtomicFileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BkIrAndFlasherTest {

    @Test fun irStorePersistsCustomRemotesAndMatchesVoiceQueries() {
        val dir = Files.createTempDirectory("bk-ir").toFile()
        try {
            val store = BkIrStore(AtomicFileStore(File(dir, "ir_remotes.json")))
            val fan = store.addRemote("พัดลมห้องนอน", "fan")
            store.addOrUpdateButton(
                fan.id,
                CustomIrButton(name = "เปิด/ปิด", protocol = "nec", payload = "0x00FF807F")
            )
            store.addOrUpdateButton(
                fan.id,
                CustomIrButton(name = "ส่าย", protocol = "nec_addr_cmd", payload = "00:C0")
            )

            // Reload from disk
            val reloaded = BkIrStore(AtomicFileStore(File(dir, "ir_remotes.json")))
            assertEquals(1, reloaded.remotes.value.size)
            assertEquals(2, reloaded.remotes.value.first().buttons.size)

            val m1 = reloaded.findMatchingButton("พัดลมห้องนอน", "power")
            assertNotNull(m1)
            assertEquals("เปิด/ปิด", m1!!.second.name)

            val m2 = reloaded.findMatchingButton("พัดลม", "swing")
            assertNotNull(m2)
            assertEquals("ส่าย", m2!!.second.name)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun irEncodersSupportNecAddrCmdProntoAndRawTimings() {
        // 1. NEC addr:cmd -> [0x00, 0xFF, 0x45, 0xBA]
        val code = BkIrBlaster.encodeNecAddrCmdToLong("00:45")
        assertEquals(0x00FF45BAL, code)

        val necRes = BkIrBlaster.encodeSignal("nec_addr_cmd", "00:45")
        assertTrue(necRes.isSuccess)
        assertEquals(38_000, necRes.getOrThrow().first)
        assertEquals(67, necRes.getOrThrow().second.size)

        // 2. Pronto Hex (standard 38kHz 006D, 2 once pairs, 0 repeat pairs)
        val pronto = "0000 006D 0002 0000 0156 00AB 0016 0016"
        val prontoRes = BkIrBlaster.encodeProntoHex(pronto)
        assertTrue(prontoRes.isSuccess)
        assertTrue(prontoRes.getOrThrow().first in 37_500..38_500)
        assertEquals(4, prontoRes.getOrThrow().second.size)
        assertTrue(prontoRes.getOrThrow().second[0] in 8800..9200)

        // 3. Raw timings
        val rawRes = BkIrBlaster.encodeRawTimings("9000,4500,562,1687,562", 38_000)
        assertTrue(rawRes.isSuccess)
        assertEquals(5, rawRes.getOrThrow().second.size)
    }

    @Test fun espFlasherSlipEncodingChecksumAndDeflatePayloadMatchSpec() {
        // SLIP escapes 0xC0 -> DB DC and 0xDB -> DB DD
        val slip = BkEspFlasher.slipEncode(byteArrayOf(0x01, 0xC0.toByte(), 0xDB.toByte(), 0x02))
        assertEquals(0xC0.toByte(), slip.first())
        assertEquals(0xC0.toByte(), slip.last())
        assertEquals(8, slip.size)

        // Checksum starts at 0xEF XOR payload bytes
        val cs = BkEspFlasher.espChecksum(byteArrayOf(0x01, 0x02))
        assertEquals(0xEF xor 0x01 xor 0x02, cs)

        // ESP32-S3 FLASH_DEFL_BEGIN is 20 bytes (includes 5th encrypted=0 word); classic ESP32 is 16 bytes
        val s3Begin = BkEspFlasher.buildFlashBeginPayload(65536, 16, 4096, 0x0L, includeEncryptedWord = true)
        assertEquals(20, s3Begin.size)
        val esp32Begin = BkEspFlasher.buildFlashBeginPayload(65536, 16, 4096, 0x0L, includeEncryptedWord = false)
        assertEquals(16, esp32Begin.size)

        // Catalog includes ES3C28P Satellite + Super Mini OLED
        assertTrue(BkEspFlasher.FIRMWARE_CATALOG.any { it.id == "es3c28p_satellite" })
        assertTrue(BkEspFlasher.FIRMWARE_CATALOG.any { it.id == "s3_supermini_oled" })
    }
}

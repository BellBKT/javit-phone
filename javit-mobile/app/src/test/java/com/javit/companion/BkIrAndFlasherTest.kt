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

        // Catalog includes ES3C28P Satellite (with OTA app URL) + Super Mini OLED
        val es3c = BkEspFlasher.FIRMWARE_CATALOG.firstOrNull { it.id == "es3c28p_satellite" }
        assertNotNull(es3c)
        assertNotNull(es3c!!.otaAppUrl)
        assertTrue(es3c.otaAppUrl!!.endsWith("BK-ES3C28P-Satellite-app.bin"))
        assertTrue(BkEspFlasher.FIRMWARE_CATALOG.any { it.id == "s3_supermini_oled" })
    }

    @Test fun cameraPortraitRotationAndSatelliteVersionParsingWork() {
        // Rear camera sensor 90° -> rotate 90° clockwise for portrait
        assertEquals(90, com.javit.companion.core.camera.MotionDiffDetector.computePortraitRotationDeg(90, 0, false))
        // Front camera sensor 270° -> rotate 270° for portrait
        assertEquals(270, com.javit.companion.core.camera.MotionDiffDetector.computePortraitRotationDeg(270, 0, true))

        // Semver comparison for OTA update badge
        assertTrue(com.javit.companion.core.satellite.SatelliteRemoteClient.compareSemver("1.4.4", "1.5.0") < 0)
        assertEquals(0, com.javit.companion.core.satellite.SatelliteRemoteClient.compareSemver("v1.5.0", "1.5.0"))
        assertTrue(com.javit.companion.core.satellite.SatelliteRemoteClient.compareSemver("1.5.1", "1.5.0") > 0)

        // Parse ES3C28P v1.6.0 JSON status (including idle clock timer & night dimming schedule)
        val es3cJson = """{"board":"ES3C28P","fw":"1.6.0","name":"ES3C28P ห้องนอน","ota":true,"wake":"jarvis","wthr":0.55,"vol":85,"mic":5,"rot":1,"brt":75,"inv":1,"idle":45,"nauto":1,"nstart":21,"nend":6,"nbrt":12,"city":"Sichon"}"""
        val parsedEs3c = com.javit.companion.core.satellite.SatelliteRemoteClient.parseStatusJson("192.168.1.40", es3cJson)
        assertEquals("ES3C28P", parsedEs3c.boardType)
        assertEquals("1.6.0", parsedEs3c.firmwareVersion)
        assertEquals("ES3C28P ห้องนอน", parsedEs3c.name)
        assertEquals(1, parsedEs3c.rotation)
        assertEquals(75, parsedEs3c.brightness)
        assertEquals(45, parsedEs3c.idleSec)
        assertEquals(21, parsedEs3c.nightStart)
        assertEquals(6, parsedEs3c.nightEnd)
        assertEquals(12, parsedEs3c.nightBright)
        assertEquals("Sichon", parsedEs3c.city)
        assertTrue(parsedEs3c.nightAuto)
        assertTrue(parsedEs3c.otaSupported)

        // Parse S3 Super Mini v0.5.2 JSON status
        val miniJson = """{"wake":"hiesp","wthr":0.60,"vol":80,"oled":true,"oflip":1,"obrt":70,"lbrt":50,"nauto":1,"nstart":22,"nend":6,"nbrt":10}"""
        val parsedMini = com.javit.companion.core.satellite.SatelliteRemoteClient.parseStatusJson("192.168.1.41", miniJson, "javit-sat")
        assertEquals("S3_SUPER_MINI", parsedMini.boardType)
        assertEquals("hiesp", parsedMini.wake)
        assertEquals(2, parsedMini.rotation) // oflip=1 -> 180°
        assertEquals(70, parsedMini.brightness)
        assertEquals(50, parsedMini.ledBrightness)
        assertTrue(parsedMini.hasOled)

        // Legacy ES3C28P v1.4.3 HTML fallback detection
        val legacyHtml = "<html><title>BK ES3C28P Classic Satellite</title><h2>BK ES3C28P Classic Satellite v1.4.3</h2><form action='/ota'></form></html>"
        val parsedLegacy = com.javit.companion.core.satellite.SatelliteRemoteClient.parseLegacyHtml("192.168.1.42", legacyHtml)
        assertEquals("ES3C28P", parsedLegacy.boardType)
        assertEquals("1.4.3", parsedLegacy.firmwareVersion)
        assertTrue(parsedLegacy.otaSupported)

        // Combined all-in-one javit-phone Release resolves BOTH ES3C28P (1.6.3) and S3 Super Mini (0.5.2) accurately!
        val combinedRelease = org.json.JSONObject(
            """{
                "tag_name": "v1.6.3",
                "assets": [
                    {"name": "BK.apk", "browser_download_url": "https://example.com/BK.apk"},
                    {"name": "BK-ES3C28P-Satellite-app.bin", "browser_download_url": "https://example.com/BK-ES3C28P-Satellite-app.bin"},
                    {"name": "BK-ES3C28P-Satellite-factory.bin", "browser_download_url": "https://example.com/BK-ES3C28P-Satellite-factory.bin"},
                    {"name": "BK-S3-SuperMini-v0.5.2-app.bin", "browser_download_url": "https://example.com/BK-S3-SuperMini-v0.5.2-app.bin"},
                    {"name": "BK-S3-SuperMini-v0.5.2-factory.bin", "browser_download_url": "https://example.com/BK-S3-SuperMini-v0.5.2-factory.bin"}
                ]
            }"""
        )
        val es3cRel = com.javit.companion.core.satellite.SatelliteRemoteClient.parseGithubReleaseAssets("ES3C28P", combinedRelease)
        assertNotNull(es3cRel)
        assertEquals("1.6.3", es3cRel!!.version)
        assertEquals("BK-ES3C28P-Satellite-factory.bin", es3cRel.factoryFileName)
        assertEquals("BK-ES3C28P-Satellite-app.bin", es3cRel.otaAppFileName)

        val miniBundledRel = com.javit.companion.core.satellite.SatelliteRemoteClient.parseGithubReleaseAssets("S3_SUPER_MINI", combinedRelease)
        assertNotNull(miniBundledRel)
        assertEquals("0.5.2", miniBundledRel!!.version)
        assertEquals("BK-S3-SuperMini-v0.5.2-factory.bin", miniBundledRel.factoryFileName)
        assertEquals("BK-S3-SuperMini-v0.5.2-app.bin", miniBundledRel.otaAppFileName)

        // Dynamic GitHub Release asset resolver updates S3 Super Mini catalog automatically for future releases!
        val futureMiniRelease = org.json.JSONObject(
            """{
                "tag_name": "satellite-v0.6.0",
                "assets": [
                    {"name": "JAVIT-satellite-v0.6.0-factory.bin", "browser_download_url": "https://example.com/JAVIT-satellite-v0.6.0-factory.bin"},
                    {"name": "JAVIT-satellite-v0.6.0-app.bin", "browser_download_url": "https://example.com/JAVIT-satellite-v0.6.0-app.bin"}
                ]
            }"""
        )
        val relInfo = com.javit.companion.core.satellite.SatelliteRemoteClient.parseGithubReleaseAssets("S3_SUPER_MINI", futureMiniRelease)
        assertNotNull(relInfo)
        assertEquals("0.6.0", relInfo!!.version)
        assertEquals("JAVIT-satellite-v0.6.0-factory.bin", relInfo.factoryFileName)
        assertEquals("https://example.com/JAVIT-satellite-v0.6.0-factory.bin", relInfo.factoryUrl)

        val baseMini = BkEspFlasher.catalogForBoardType("S3_SUPER_MINI")!!
        val resolvedMini = BkEspFlasher.resolveWithRelease(baseMini, relInfo)
        assertEquals("0.6.0", resolvedMini.latestVersion)
        assertEquals("JAVIT-satellite-v0.6.0-factory.bin", resolvedMini.fileName)
        assertEquals("https://example.com/JAVIT-satellite-v0.6.0-factory.bin", resolvedMini.downloadUrl)
        assertEquals("https://example.com/JAVIT-satellite-v0.6.0-app.bin", resolvedMini.otaAppUrl)

        // Phone auto-night window handles midnight wrap (22:00 -> 06:00) cleanly
        assertTrue(com.javit.companion.core.settings.BkSettingsStore.isHourInWindow(23, 22, 6))
        assertTrue(com.javit.companion.core.settings.BkSettingsStore.isHourInWindow(3, 22, 6))
        assertTrue(!com.javit.companion.core.settings.BkSettingsStore.isHourInWindow(12, 22, 6))
        assertTrue(!com.javit.companion.core.settings.BkSettingsStore.isHourInWindow(6, 22, 6))
    }
}

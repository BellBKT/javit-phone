package com.javit.companion

import com.javit.companion.core.ai.GeminiLiveClient
import com.javit.companion.core.backup.BkBackupManager
import com.javit.companion.core.camera.MotionDiffDetector
import com.javit.companion.core.hardware.BkIrBlaster
import com.javit.companion.core.hardware.ProximityWaveDetector
import com.javit.companion.core.log.BkEventLog
import com.javit.companion.core.memory.BkMemoryStore
import com.javit.companion.core.routines.BkRoutineStore
import com.javit.companion.core.satellite.SatelliteHub
import com.javit.companion.core.settings.BkSettings
import com.javit.companion.core.settings.BkSettingsStore
import com.javit.companion.core.studio.BkWebStudioServer
import com.javit.companion.core.tasks.BkTasksStore
import com.javit.companion.security.SecretStore
import com.javit.companion.smarthome.SmartHomeController
import com.javit.companion.storage.AtomicFileStore
import com.javit.companion.ui.nav.BkScreen
import com.javit.companion.ui.nav.BkScreenParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class V11FeaturesTest {

    @Test fun liveInactivityEntersStandbyAndVideoFrameEncodesJpeg() {
        // A2: 1008 inactivity must enter clean Standby (not reconnect loop!)
        assertEquals(
            GeminiLiveClient.DisconnectAction.STANDBY_IDLE,
            GeminiLiveClient.classifyDisconnect(1008, "Session closed due to client inactivity.", true, 0)
        )
        // C1: Live Camera Vision JPEG payload
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val msg = JSONObject(GeminiLiveClient.buildVideoFrameMessage(fakeJpeg))
        val video = msg.getJSONObject("realtimeInput").getJSONObject("video")
        assertEquals("image/jpeg", video.getString("mimeType"))
        assertTrue(video.getString("data").isNotEmpty())
    }

    @Test fun irBlasterEncodesNecSamsungSonyAndFindsPresets() {
        val samsung = BkIrBlaster.findPreset("tv", "samsung", "power")
        assertNotNull(samsung)
        val nec = BkIrBlaster.encodeNec32(0x20DF10EFL)
        assertEquals(67, nec.size)
        assertEquals(9000, nec[0])
        assertEquals(4500, nec[1])

        val sam = BkIrBlaster.encodeSamsung32(0xE0E040BFL)
        assertEquals(67, sam.size)
        assertEquals(4500, sam[0])

        val sony = BkIrBlaster.encodeSony12(0xA90)
        assertEquals(3 * 27, sony.size)
        assertEquals(2400, sony[0])
    }

    @Test fun proximityWaveDetectorDistinguishesHandWaveFromPocket() {
        val det = ProximityWaveDetector()
        // Quick hand wave (220ms) -> triggers once
        assertFalse(det.onReading(true, 1000L))
        assertTrue(det.onReading(false, 1220L))
        // Immediate second wave within cooldown -> ignored
        assertFalse(det.onReading(true, 1400L))
        assertFalse(det.onReading(false, 1600L))
        // Pocket/face-down for 5 seconds -> ignored!
        assertFalse(det.onReading(true, 4000L))
        assertFalse(det.onReading(false, 9000L))
        // Clean wave after cooldown -> triggers again
        assertFalse(det.onReading(true, 10000L))
        assertTrue(det.onReading(false, 10250L))
    }

    @Test fun motionDiffDetectorDetectsRealMovement() {
        val still = ByteArray(1024) { 40 }
        val slight = ByteArray(1024) { 42 }
        val moved = ByteArray(1024) { 120 }
        assertEquals(0f, MotionDiffDetector.computeMeanDelta(null, still), 0.01f)
        assertTrue(MotionDiffDetector.computeMeanDelta(still, slight) < 5f)
        assertTrue(MotionDiffDetector.computeMeanDelta(still, moved) >= 75f)
    }

    @Test fun routineStoreSeedsDefaultsExecutesAndSchedules() {
        val dir = Files.createTempDirectory("bk-rt").toFile()
        try {
            val scheduled = mutableListOf<String>()
            val executed = mutableListOf<String>()
            val store = BkRoutineStore(
                store = AtomicFileStore(File(dir, "routines.json")),
                onScheduleRoutine = { scheduled += it.id },
                onExecuteRoutine = { r -> executed += r.name; "ok:${r.name}" }
            )
            assertTrue(store.routines.value.size >= 3)
            val runRes = store.runRoutineTool().run(JSONObject("""{"name":"เข้านอน"}"""))
            assertTrue(runRes.getBoolean("ok"))
            assertEquals(listOf("เข้านอน"), executed)

            val createRes = store.manageRoutineTool().run(
                JSONObject("""{"action":"create","name":"เปิดไฟหน้าบ้าน","device_name":"ไฟระเบียง","power":"on","hour":18,"minute":30}""")
            )
            assertTrue(createRes.getBoolean("ok"))
            assertEquals("18:30", createRes.getString("schedule"))
            assertTrue(scheduled.isNotEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun backupZipRoundTripAndBlocksPathTraversal() {
        val dir = Files.createTempDirectory("bk-bak").toFile()
        try {
            val settingsStore = BkSettingsStore(AtomicFileStore(File(dir, "bk_settings.json")))
            settingsStore.save(BkSettings(hudTheme = "mark85", agentName = "จาวิส", agentGender = "female", liveVoiceName = "Zephyr", userName = "พี่เบล"))
            val memStore = BkMemoryStore(AtomicFileStore(File(dir, "ltm.jsonl")))
            memStore.add("ชอบแอร์ 24 องศา")

            val mgr = BkBackupManager(dir)
            val zipBytes = mgr.createBackupZipBytes("1.1.0")
            assertTrue(zipBytes.size > 100)

            // Restore into a fresh directory
            val dstDir = Files.createTempDirectory("bk-restore").toFile()
            try {
                val dstMgr = BkBackupManager(dstDir)
                val res = dstMgr.restoreFromZip(ByteArrayInputStream(zipBytes))
                assertTrue("bk_settings.json" in res.restoredFiles)
                assertTrue("ltm.jsonl" in res.restoredFiles)
                val restoredCfg = BkSettingsStore(AtomicFileStore(File(dstDir, "bk_settings.json"))).load()
                assertEquals("mark85", restoredCfg.hudTheme)
                assertEquals("จาวิส", restoredCfg.agentName)
                assertEquals("female", restoredCfg.agentGender)
                assertEquals("Zephyr", restoredCfg.liveVoiceName)
                assertEquals(1, BkMemoryStore(AtomicFileStore(File(dstDir, "ltm.jsonl"))).items.value.size)

                // Malicious zip-slip entry must be skipped safely!
                val evilBaos = ByteArrayOutputStream()
                ZipOutputStream(evilBaos).use { zos ->
                    zos.putNextEntry(ZipEntry("../evil.txt"))
                    zos.write("hacked".toByteArray())
                    zos.closeEntry()
                }
                val evilRes = dstMgr.restoreFromZip(ByteArrayInputStream(evilBaos.toByteArray()))
                assertTrue(evilRes.restoredFiles.isEmpty())
                assertTrue(evilRes.skippedEntries.contains("../evil.txt"))
            } finally {
                dstDir.deleteRecursively()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun webStudioDispatchesDashboardApiAndBackupZip() {
        val dir = Files.createTempDirectory("bk-studio").toFile()
        try {
            val memVault = object : SecretStore {
                private val map = mutableMapOf<String, String>()
                override fun put(name: String, value: String) { map[name] = value }
                override fun get(name: String): String? = map[name]
            }
            val log = BkEventLog(File(dir, "bk_log.jsonl"))
            log.info("SYSTEM", "hello studio")
            val mem = BkMemoryStore(AtomicFileStore(File(dir, "ltm.jsonl")))
            val tasks = BkTasksStore(AtomicFileStore(File(dir, "tasks.json")))
            val routines = BkRoutineStore(AtomicFileStore(File(dir, "routines.json")))
            val settings = BkSettingsStore(AtomicFileStore(File(dir, "bk_settings.json")))
            val smart = SmartHomeController(memVault, settings, AtomicFileStore(File(dir, "tuya_meta.json")))
            val studio = BkWebStudioServer(
                port = 0,
                log = log,
                memoryStore = mem,
                tasksStore = tasks,
                routineStore = routines,
                smartHome = smart,
                satelliteHub = SatelliteHub(),
                backupManager = BkBackupManager(dir),
                statusProvider = { JSONObject().put("version", "1.1.0") }
            )

            val html = studio.dispatch("GET", "/", "")
            assertEquals(200, html.status)
            assertTrue(String(html.body, Charsets.UTF_8).contains("BK WEB STUDIO"))

            val addMem = studio.dispatch("POST", "/api/memory", """{"text":"บ้านอยู่สิชล"}""")
            assertEquals(200, addMem.status)
            assertEquals(1, mem.items.value.size)

            val bak = studio.dispatch("GET", "/api/backup.zip", "")
            assertEquals(200, bak.status)
            assertEquals("application/zip", bak.contentType)
            assertTrue(bak.body.size > 50)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun nightStandScreenParsesThaiAndEnglish() {
        assertEquals(BkScreen.NightStand, BkScreenParser.parse("night_stand"))
        assertEquals(BkScreen.NightStand, BkScreenParser.parse("โหมดกลางคืน"))
        assertEquals(BkScreen.NightStand, BkScreenParser.parse("นาฬิกาตั้งโต๊ะ"))
    }

    @Test fun cinemaHeroHomeLayoutSettingsDefaultAndPersistCleanly() {
        val dir = Files.createTempDirectory("bk-cinema").toFile()
        try {
            val store = BkSettingsStore(AtomicFileStore(File(dir, "bk_settings.json")))
            val def = store.load()
            assertTrue(def.homeCinemaLayout)
            assertEquals(34, def.homeGlassAlphaPct)
            assertFalse(def.homeShowQuickDock)
            assertFalse(def.homeShowFavoriteApps)
            assertTrue(def.homeTranscriptAutoHide)

            store.update {
                it.copy(
                    homeCinemaLayout = false,
                    homeGlassAlphaPct = 120, // should clamp to 85
                    homeShowQuickDock = true,
                    homeShowFavoriteApps = true,
                    homeTranscriptAutoHide = false
                )
            }
            val reloaded = BkSettingsStore(AtomicFileStore(File(dir, "bk_settings.json"))).load()
            assertFalse(reloaded.homeCinemaLayout)
            assertEquals(85, reloaded.homeGlassAlphaPct)
            assertTrue(reloaded.homeShowQuickDock)
            assertTrue(reloaded.homeShowFavoriteApps)
            assertFalse(reloaded.homeTranscriptAutoHide)
        } finally {
            dir.deleteRecursively()
        }
    }
}

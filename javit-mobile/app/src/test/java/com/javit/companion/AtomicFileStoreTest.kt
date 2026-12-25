package com.javit.companion

import com.javit.companion.core.settings.BkSettings
import com.javit.companion.core.settings.BkSettingsStore
import com.javit.companion.storage.AtomicFileStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AtomicFileStoreTest {
    @Test fun writeCreatesBackupAndReadsLatest() {
        val dir = Files.createTempDirectory("bk-atomic").toFile()
        try {
            val store = AtomicFileStore(File(dir, "state.json"))
            assertTrue(store.writeText("""{"v":1}"""))
            assertTrue(store.writeText("""{"v":2}"""))
            assertEquals("""{"v":2}""", store.readText())
            val bak = File(dir, "state.json.bak")
            assertTrue(bak.exists())
            assertEquals("""{"v":1}""", bak.readText(Charsets.UTF_8))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun recoversFromTmpThenBakWithoutPoisoningBackup() {
        val dir = Files.createTempDirectory("bk-recover").toFile()
        try {
            val primary = File(dir, "ltm.jsonl")
            val tmp = File(dir, "ltm.jsonl.tmp")
            val bak = File(dir, "ltm.jsonl.bak")
            val validJson: (String) -> Boolean = { runCatching { JSONObject(it) }.isSuccess }
            val store = AtomicFileStore(primary)

            primary.writeText("{broken", Charsets.UTF_8)
            bak.writeText("""{"id":1}""", Charsets.UTF_8)
            assertEquals("""{"id":1}""", store.readText(validJson))
            assertEquals("""{"id":1}""", primary.readText(Charsets.UTF_8))
            // .bak MUST remain valid and never be overwritten with "{broken"
            assertEquals("""{"id":1}""", bak.readText(Charsets.UTF_8))

            // A second corruption still recovers from the preserved .bak
            primary.writeText("{broken-again", Charsets.UTF_8)
            assertEquals("""{"id":1}""", store.readText(validJson))

            // .tmp takes precedence over .bak when valid
            primary.writeText("{broken", Charsets.UTF_8)
            tmp.writeText("""{"id":2}""", Charsets.UTF_8)
            assertEquals("""{"id":2}""", store.readText(validJson))
            assertEquals("""{"id":2}""", primary.readText(Charsets.UTF_8))
            assertFalse(tmp.exists())

            // Valid primary cleans up any stale .tmp left behind
            tmp.writeText("""{"id":999}""", Charsets.UTF_8)
            assertEquals("""{"id":2}""", store.readText(validJson))
            assertFalse(tmp.exists())

            assertTrue(store.deleteAll())
            assertNull(store.readText(validJson))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun settingsRoundTripUpdateAndRecovery() {
        val dir = Files.createTempDirectory("bk-settings").toFile()
        try {
            val file = File(dir, "settings.json")
            val settingsStore = BkSettingsStore(AtomicFileStore(file))
            assertEquals(BkSettings(), settingsStore.load())

            val first = BkSettings(phoneMode = false, wakeMode = 2, consolidate = true, tuyaRegion = "us")
            assertTrue(settingsStore.save(first))
            val second = settingsStore.update { it.copy(tuyaRegion = "SG", favoritePackages = listOf("com.example.a")) }
            assertEquals("sg", second.tuyaRegion)
            assertEquals(second, settingsStore.load())

            // Corrupt primary recovers previous valid backup (`first`)
            file.writeText("not-json", Charsets.UTF_8)
            assertEquals(first, settingsStore.load())
        } finally {
            dir.deleteRecursively()
        }
    }
}

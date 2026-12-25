package com.javit.companion.core.backup

import com.javit.companion.storage.AtomicFileStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupRestoreResult(
    val restoredFiles: List<String>,
    val skippedEntries: List<String>
)

/**
 * E3: Safe 1-click Full System Backup & Restore ZIP.
 * Exports/restores non-secret app state (`bk_settings.json`, `ltm.jsonl`, `tasks.json`,
 * `routines.json`, `tuya_meta.json`, `chat_history.json`) with strict allowlist & zip-slip protection.
 * NEVER exports Android Keystore secrets (Gemini API key / Tuya Access Secret).
 */
class BkBackupManager(private val filesDir: File) {

    fun createBackupZipBytes(appVersion: String = "1.1.0"): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            val included = JSONArray()
            for (name in ALLOWED_FILES) {
                val f = File(filesDir, name)
                if (f.exists() && f.isFile && f.length() > 0L && f.length() <= MAX_SINGLE_FILE_BYTES) {
                    val data = f.readBytes()
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(data)
                    zos.closeEntry()
                    included.put(name)
                }
            }
            val manifest = JSONObject()
                .put("app", "BK Phone Main")
                .put("version", appVersion)
                .put("exportedAtMs", System.currentTimeMillis())
                .put("files", included)
                .put("note", "API keys and Tuya secrets stay exclusively inside Android Keystore and are never exported.")
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    fun restoreFromZip(input: InputStream): BackupRestoreResult {
        val restored = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val rawName = entry.name.trim()
                // Strict allowlist blocks any path traversal (`../`) or unknown/secret files
                if (entry.isDirectory || rawName !in ALLOWED_FILES) {
                    if (rawName != "manifest.json" && !entry.isDirectory) skipped += rawName
                    zis.closeEntry()
                    entry = zis.nextEntry
                    continue
                }
                val bytes = readBounded(zis, MAX_SINGLE_FILE_BYTES)
                val text = bytes.toString(Charsets.UTF_8)
                if (isValidContent(rawName, text)) {
                    AtomicFileStore(File(filesDir, rawName)).writeText(text)
                    restored += rawName
                } else {
                    skipped += "$rawName (invalid)"
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return BackupRestoreResult(restored, skipped)
    }

    private fun readBounded(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            require(total <= limit) { "ไฟล์ใน Backup ใหญ่เกินกำหนด" }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun isValidContent(name: String, text: String): Boolean = when (name) {
        "ltm.jsonl" -> text.lines().filter { it.isNotBlank() }.all { runCatching { JSONObject(it) }.isSuccess }
        "tasks.json", "routines.json", "chat_history.json" -> runCatching { JSONArray(text) }.isSuccess
        else -> runCatching { JSONObject(text) }.isSuccess
    }

    companion object {
        val ALLOWED_FILES: Set<String> = setOf(
            "bk_settings.json",
            "ltm.jsonl",
            "tasks.json",
            "routines.json",
            "tuya_meta.json",
            "chat_history.json"
        )
        const val MAX_SINGLE_FILE_BYTES = 2 * 1024 * 1024 // 2 MB per file
    }
}

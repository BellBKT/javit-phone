package com.javit.companion.core.log

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BkLogEntry(
    val tsMs: Long,
    val level: String, // INFO, WARN, ERR
    val tag: String,   // GEMINI, WEB, TUYA, VOICE, SYSTEM
    val message: String,
    val durationMs: Long = -1L
) {
    fun formatLine(): String {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(tsMs))
        val dur = if (durationMs >= 0) " (${durationMs}ms)" else ""
        return "[$time] $level/$tag: $message$dur"
    }
}

/**
 * Privacy-safe local rolling diagnostic log (`bk_log.jsonl`).
 * Auto-rotates at 256 KB so it never fills storage, and strips secrets/keys/tokens before writing.
 */
class BkEventLog(
    private val file: File,
    private val maxBytes: Long = 256L * 1024L,
    private val maxMemoryEntries: Int = 200
) {
    private val lock = Any()
    private val _entries = MutableStateFlow<List<BkLogEntry>>(emptyList())
    val entries: StateFlow<List<BkLogEntry>> = _entries.asStateFlow()

    init {
        loadRecent()
    }

    fun info(tag: String, message: String, durationMs: Long = -1L) = append("INFO", tag, message, durationMs)
    fun warn(tag: String, message: String, durationMs: Long = -1L) = append("WARN", tag, message, durationMs)
    fun error(tag: String, message: String, durationMs: Long = -1L) = append("ERR", tag, message, durationMs)

    fun append(level: String, tag: String, message: String, durationMs: Long = -1L) {
        val safeMsg = scrub(message).take(400)
        val entry = BkLogEntry(
            tsMs = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = safeMsg,
            durationMs = durationMs
        )
        synchronized(lock) {
            val updated = (_entries.value + entry).takeLast(maxMemoryEntries)
            _entries.value = updated
            runCatching {
                file.parentFile?.mkdirs()
                if (file.exists() && file.length() >= maxBytes) {
                    val prev = File(file.parentFile, "${file.name}.prev")
                    if (prev.exists()) prev.delete()
                    file.renameTo(prev)
                }
                val json = JSONObject()
                    .put("t", entry.tsMs)
                    .put("l", entry.level)
                    .put("g", entry.tag)
                    .put("m", entry.message)
                    .apply { if (entry.durationMs >= 0) put("ms", entry.durationMs) }
                file.appendText(json.toString() + "\n", Charsets.UTF_8)
            }
        }
    }

    fun exportText(): String = synchronized(lock) {
        _entries.value.joinToString("\n") { it.formatLine() }
    }

    fun clear() = synchronized(lock) {
        _entries.value = emptyList()
        runCatching {
            if (file.exists()) file.delete()
            val prev = File(file.parentFile, "${file.name}.prev")
            if (prev.exists()) prev.delete()
        }
    }

    private fun loadRecent() {
        synchronized(lock) {
            if (!file.exists()) return
            runCatching {
                val lines = file.readLines(Charsets.UTF_8).takeLast(maxMemoryEntries)
                val parsed = lines.mapNotNull { line ->
                    runCatching {
                        val o = JSONObject(line)
                        BkLogEntry(
                            tsMs = o.optLong("t", 0L),
                            level = o.optString("l", "INFO"),
                            tag = o.optString("g", "SYSTEM"),
                            message = o.optString("m", ""),
                            durationMs = o.optLong("ms", -1L)
                        )
                    }.getOrNull()
                }
                _entries.value = parsed
            }
        }
    }

    companion object {
        private val apiKeyRegex = Regex("AIza[0-9A-Za-z_\\-]{20,}")
        private val bearerRegex = Regex("(?i)(access_token|access_secret|api[_-]?key|secret)\\s*[:=]\\s*[^\\s,;\"'}]+")

        fun scrub(text: String): String {
            var out = apiKeyRegex.replace(text, "[REDACTED_KEY]")
            out = bearerRegex.replace(out) { m -> "${m.groupValues[1]}=[REDACTED]" }
            return out
        }
    }
}

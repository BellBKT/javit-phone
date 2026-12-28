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
 * Auto-rotates at 512 KB so it never fills storage, and strips secrets/keys/tokens before writing.
 */
class BkEventLog(
    private val file: File,
    private val maxBytes: Long = 512L * 1024L,
    private val maxMemoryEntries: Int = 300
) {
    private val lock = Any()
    private val _entries = MutableStateFlow<List<BkLogEntry>>(emptyList())
    val entries: StateFlow<List<BkLogEntry>> = _entries.asStateFlow()

    @Volatile
    private var crashHandlerInstalled = false

    init {
        loadRecent()
    }

    /** Installs a chained JVM uncaught-exception logger so crashes are captured inside `bk_log.jsonl` before exit. */
    fun installUncaughtCrashLogger() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val summary = formatCrashSummary(thread.name, throwable)
                append("ERR", "CRASH", summary)
            }
            prev?.uncaughtException(thread, throwable)
        }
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

        fun formatCrashSummary(threadName: String, t: Throwable): String {
            val topAppFrame = t.stackTrace.firstOrNull { it.className.startsWith("com.javit.companion") }
                ?: t.stackTrace.firstOrNull()
            val loc = topAppFrame?.let { "${it.fileName}:${it.lineNumber}" } ?: "unknown"
            val msg = t.message?.take(140).orEmpty()
            return "thread=$threadName ${t.javaClass.simpleName}: $msg @ $loc"
        }
    }
}

/**
 * Pure unit-testable smart telemetry logging policy so `bk_log.jsonl` captures rich CPU/GPU/FPS/Temp/Wi-Fi
 * diagnostics without ever spamming storage or waking CPU unnecessarily.
 */
class BkTelemetryLogPolicy(
    private val snapshotIntervalMs: Long = 300_000L,  // 5 min periodic summary
    private val alertCooldownMs: Long = 120_000L,     // 2 min cooldown on thermal/load alerts
    private val thermalWarnC: Float = 42.0f
) {
    private var lastSnapshotMs: Long = -1L
    private var lastThermalWarnMs: Long = -1L
    private var lastPerfWarnMs: Long = -1L
    private var lastWifiConnected: Boolean? = null

    data class DiagnosticLogEvent(val level: String, val tag: String, val message: String)

    fun evaluate(
        nowMs: Long,
        cpuPct: Int,
        gpuPct: Int,
        fps: Int,
        tempC: Float,
        freeRamGb: Float,
        batteryPct: Int,
        wifiConnected: Boolean,
        godotActive: Boolean
    ): List<DiagnosticLogEvent> {
        val out = mutableListOf<DiagnosticLogEvent>()
        val tempStr = if (tempC > 1f) String.format(Locale.US, "%.1fC", tempC) else "--"
        val ramStr = String.format(Locale.US, "%.1fG", freeRamGb)
        val wifiStr = if (wifiConnected) "ON" else "OFF"

        // 1. Wi-Fi drop / restore state transition
        val prevWifi = lastWifiConnected
        if (prevWifi != null && prevWifi != wifiConnected) {
            if (!wifiConnected) {
                out += DiagnosticLogEvent("WARN", "NET", "Wi-Fi DISCONNECTED (batt=$batteryPct%)")
            } else {
                out += DiagnosticLogEvent("INFO", "NET", "Wi-Fi RESTORED (batt=$batteryPct%)")
            }
        }
        lastWifiConnected = wifiConnected

        // 2. Thermal warning (>= 42.0°C, 2-min cooldown)
        if (tempC >= thermalWarnC && (lastThermalWarnMs < 0L || nowMs - lastThermalWarnMs >= alertCooldownMs)) {
            lastThermalWarnMs = nowMs
            out += DiagnosticLogEvent(
                "WARN",
                "THERMAL",
                "High temp=$tempStr cpu=$cpuPct% gpu=$gpuPct% fps=$fps batt=$batteryPct%"
            )
        }

        // 3. High CPU/GPU load or Low FPS warning (2-min cooldown)
        val highLoad = cpuPct >= 85 || gpuPct >= 85
        val lowFps = godotActive && fps in 1..17
        if ((highLoad || lowFps) && (lastPerfWarnMs < 0L || nowMs - lastPerfWarnMs >= alertCooldownMs)) {
            lastPerfWarnMs = nowMs
            val reason = if (lowFps) "Low FPS ($fps)" else "High load"
            out += DiagnosticLogEvent(
                "WARN",
                "PERF",
                "$reason: cpu=$cpuPct% gpu=$gpuPct% fps=$fps temp=$tempStr ramFree=$ramStr"
            )
        }

        // 4. Periodic 5-minute baseline/health snapshot
        if (lastSnapshotMs < 0L || nowMs - lastSnapshotMs >= snapshotIntervalMs) {
            lastSnapshotMs = nowMs
            out += DiagnosticLogEvent(
                "INFO",
                "PERF",
                "cpu=$cpuPct% gpu=$gpuPct% fps=$fps temp=$tempStr ramFree=$ramStr batt=$batteryPct% wifi=$wifiStr"
            )
        }
        return out
    }
}

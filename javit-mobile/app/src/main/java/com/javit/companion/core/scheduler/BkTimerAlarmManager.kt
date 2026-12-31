package com.javit.companion.core.scheduler

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

data class BkCountdownTimer(
    val id: String,
    val label: String,
    val durationSec: Int,
    val fireAtMs: Long
) {
    fun remainingSec(nowMs: Long = System.currentTimeMillis()): Int =
        ((fireAtMs - nowMs + 999L) / 1000L).toInt().coerceAtLeast(0)
}

data class BkClockAlarm(
    val id: String,
    val hour: Int,
    val minute: Int,
    val label: String = "นาฬิกาปลุก",
    val enabled: Boolean = true,
    val daily: Boolean = false,
    val lastFiredDayKey: String = ""
) {
    val timeText: String get() = String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
}

/**
 * Pure unit-testable helper for Voice Timers, Clock Alarms, Do Not Disturb (DND) schedule,
 * and pleasant 24kHz chime synthesis (compatible with both Phone AudioTrack and ESP32 Satellites!).
 */
object BkTimerAlarmHelper {
    fun isInDndWindow(curHour: Int, enabled: Boolean, startHour: Int, endHour: Int): Boolean {
        if (!enabled) return false
        val h = curHour.coerceIn(0, 23)
        val s = startHour.coerceIn(0, 23)
        val e = endHour.coerceIn(0, 23)
        if (s == e) return false
        return if (s < e) h in s until e else (h >= s || h < e)
    }

    fun formatCountdown(totalSec: Int): String {
        val sec = totalSec.coerceAtLeast(0)
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun formatDurationThai(totalSec: Int): String {
        val sec = totalSec.coerceAtLeast(1)
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return buildString {
            if (h > 0) append("$h ชั่วโมง ")
            if (m > 0) append("$m นาที ")
            if (s > 0 && h == 0) append("$s วินาที")
        }.trim()
    }

    fun todayKey(cal: Calendar = Calendar.getInstance()): String =
        String.format(Locale.US, "%04d-%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))

    fun parseAlarmsJson(raw: String): List<BkClockAlarm> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id", "").ifBlank { "al_$i" }
                BkClockAlarm(
                    id = id,
                    hour = o.optInt("hour", 7).coerceIn(0, 23),
                    minute = o.optInt("minute", 0).coerceIn(0, 59),
                    label = o.optString("label", "นาฬิกาปลุก").ifBlank { "นาฬิกาปลุก" },
                    enabled = o.optBoolean("enabled", true),
                    daily = o.optBoolean("daily", false),
                    lastFiredDayKey = o.optString("lastFiredDayKey", "")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun encodeAlarmsJson(list: List<BkClockAlarm>): String {
        val arr = JSONArray()
        for (a in list) {
            arr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("hour", a.hour)
                    .put("minute", a.minute)
                    .put("label", a.label)
                    .put("enabled", a.enabled)
                    .put("daily", a.daily)
                    .put("lastFiredDayKey", a.lastFiredDayKey)
            )
        }
        return arr.toString()
    }

    /** Pleasant 3-note Iron-Man glass bell arpeggio (C5-E5-G5-C6) at 24 kHz mono PCM16 (~1.1s). */
    fun synthesizeBellChime24k(): ShortArray {
        val sr = 24_000
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.50)
        val totalSamples = (sr * 1.15).toInt()
        val out = ShortArray(totalSamples)
        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sr.toDouble()
            var mix = 0.0
            for (n in notes.indices) {
                val onset = n * 0.14
                val dt = t - onset
                if (dt >= 0.0) {
                    val env = exp(-dt * 5.2)
                    val f = notes[n]
                    mix += (sin(2.0 * PI * f * dt) + 0.25 * sin(2.0 * PI * f * 2.0 * dt)) * env * 0.32
                }
            }
            out[i] = (mix * 28000.0).coerceIn(-32767.0, 32767.0).toInt().toShort()
        }
        return out
    }
}

package com.javit.companion.smarthome

import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class TuyaColorSpec(
    val isWhite: Boolean = false,
    val tempPct: Int = 50,
    val h: Int = 0,
    val s: Int = 1000,
    val v: Int = 1000
)

/**
 * Pure-Kotlin port of firmware/src/util/TuyaSign.h (Tuya Cloud OpenAPI HMAC-SHA256 signing,
 * region hosts, Thai categories, switch/light/AC scaling, and device capabilities).
 */
object TuyaSign {
    private val hosts = mapOf(
        "us" to "openapi.tuyaus.com",
        "us-e" to "openapi-ueaz.tuyaus.com",
        "eu" to "openapi.tuyaeu.com",
        "eu-w" to "openapi-weaz.tuyaeu.com",
        "in" to "openapi.tuyain.com",
        "cn" to "openapi.tuyacn.com",
        "sg" to "openapi-sg.iotbing.com"
    )

    private val categoriesTh = mapOf(
        "kg" to "สวิตช์",
        "cz" to "ปลั๊ก",
        "pc" to "ปลั๊กพ่วง",
        "tdq" to "เบรกเกอร์",
        "dj" to "หลอดไฟ",
        "dd" to "ไฟเส้น",
        "xdd" to "ไฟเพดาน",
        "fwd" to "ไฟบรรยากาศ",
        "dc" to "ไฟเส้น",
        "tgkg" to "สวิตช์หรี่ไฟ",
        "tgq" to "ตัวหรี่ไฟ",
        "cl" to "ม่าน",
        "clkg" to "สวิตช์ม่าน",
        "fs" to "พัดลม",
        "kt" to "แอร์",
        "ktkzq" to "ตัวควบคุมแอร์",
        "wk" to "ตัวควบคุมอุณหภูมิ",
        "kj" to "เครื่องฟอกอากาศ",
        "cs" to "เครื่องลดความชื้น",
        "jsq" to "เครื่องทำความชื้น",
        "qn" to "ฮีตเตอร์",
        "rs" to "เครื่องทำน้ำอุ่น",
        "sd" to "หุ่นยนต์ดูดฝุ่น",
        "ckmkzq" to "ประตูโรงรถ",
        "wsdcg" to "เซนเซอร์อุณหภูมิ/ความชื้น",
        "mcs" to "เซนเซอร์ประตู/หน้าต่าง",
        "pir" to "เซนเซอร์ตรวจจับคน",
        "ywbj" to "เครื่องตรวจควัน",
        "sj" to "เซนเซอร์น้ำรั่ว",
        "rqbj" to "เครื่องตรวจแก๊ส",
        "wnykq" to "ฮับรีโมต IR",
        "infrared_ac" to "แอร์ (รีโมต IR)",
        "infrared_tv" to "ทีวี (รีโมต IR)",
        "infrared_fan" to "พัดลม (รีโมต IR)",
        "infrared_stb" to "กล่องรับสัญญาณ (รีโมต IR)",
        "infrared_box" to "กล่องทีวี (รีโมต IR)",
        "infrared_air_purifier" to "เครื่องฟอกอากาศ (รีโมต IR)",
        "infrared_projector" to "โปรเจกเตอร์ (รีโมต IR)",
        "infrared_audio" to "เครื่องเสียง (รีโมต IR)",
        "infrared_light" to "ไฟ (รีโมต IR)",
        "infrared_water_heater" to "เครื่องทำน้ำอุ่น (รีโมต IR)",
        "qt" to "อุปกรณ์ IR"
    )

    private val whites = mapOf(
        "warm" to 0, "warmwhite" to 0, "วอร์ม" to 0, "วอร์มไวท์" to 0, "เหลืองนวล" to 0,
        "อบอุ่น" to 0, "ส้มนวล" to 0,
        "neutral" to 50, "natural" to 50, "soft" to 50, "softwhite" to 50, "กลาง" to 50,
        "ขาวนวล" to 50, "ธรรมชาติ" to 50,
        "cool" to 100, "coolwhite" to 100, "daylight" to 100, "white" to 100, "ขาว" to 100,
        "เดย์ไลท์" to 100, "คูลไวท์" to 100, "ขาวเย็น" to 100, "ขาวสว่าง" to 100
    )

    private val hues = mapOf(
        "red" to 0, "แดง" to 0,
        "orange" to 30, "ส้ม" to 30,
        "yellow" to 55, "เหลือง" to 55,
        "green" to 120, "เขียว" to 120,
        "cyan" to 180, "teal" to 180, "ฟ้าอ่อน" to 180, "เขียวอมฟ้า" to 180,
        "sky" to 205, "lightblue" to 205, "ฟ้า" to 205,
        "blue" to 240, "น้ำเงิน" to 240,
        "purple" to 280, "violet" to 280, "ม่วง" to 280,
        "pink" to 320, "magenta" to 320, "ชมพู" to 320
    )

    private val acModes = listOf("cool", "heat", "auto", "fan", "dry")
    private val acFans = listOf("auto", "low", "medium", "high")

    private fun hex(bytes: ByteArray, upper: Boolean): String {
        val digits = if (upper) "0123456789ABCDEF" else "0123456789abcdef"
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(digits[v ushr 4]).append(digits[v and 0x0F])
        }
        return sb.toString()
    }

    fun sha256Hex(body: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(body.toByteArray(Charsets.UTF_8))
        return hex(digest, upper = false)
    }

    fun sortedUrl(path: String, query: List<Pair<String, String>> = emptyList()): String {
        if (query.isEmpty()) return path
        val sorted = query.sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
        return path + "?" + sorted.joinToString("&") { "${it.first}=${it.second}" }
    }

    fun stringToSign(method: String, body: String, signatureHeaders: String, url: String): String {
        return "$method\n${sha256Hex(body)}\n$signatureHeaders\n$url"
    }

    fun sign(
        clientId: String,
        secret: String,
        accessToken: String,
        t: String,
        nonce: String,
        toSign: String
    ): String {
        val msg = clientId + accessToken + t + nonce + toSign
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return hex(mac.doFinal(msg.toByteArray(Charsets.UTF_8)), upper = true)
    }

    fun hostFor(region: String): String? = hosts[region]

    fun categoryThai(code: String): String = categoriesTh[code] ?: ""

    fun switchCode(codes: List<String>, channel: Int): String {
        val n = if (channel < 1) 1 else channel
        val numbered = "switch_$n"
        if (codes.contains(numbered)) return numbered
        if (channel <= 1) {
            for (plain in listOf("switch", "switch_led", "switch_1", "power")) {
                if (codes.contains(plain)) return plain
            }
        }
        return ""
    }

    fun channelCount(codes: List<String>): Int {
        var n = 0
        for (c in codes) {
            if (c.length == 8 && c.startsWith("switch_")) {
                val d = c[7]
                if (d in '1'..'8') n = max(n, d - '0')
            }
        }
        return n
    }

    fun hasCode(codes: List<String>, name: String): Boolean = codes.contains(name)

    fun brightCode(codes: List<String>): String = when {
        hasCode(codes, "bright_value_v2") -> "bright_value_v2"
        hasCode(codes, "bright_value") -> "bright_value"
        else -> ""
    }

    fun tempCode(codes: List<String>): String = when {
        hasCode(codes, "temp_value_v2") -> "temp_value_v2"
        hasCode(codes, "temp_value") -> "temp_value"
        else -> ""
    }

    fun colourCode(codes: List<String>): String = when {
        hasCode(codes, "colour_data_v2") -> "colour_data_v2"
        hasCode(codes, "colour_data") -> "colour_data"
        else -> ""
    }

    fun isIrHubCat(c: String): Boolean = c == "wnykq"
    fun isIrAcCat(c: String): Boolean = c == "infrared_ac"
    fun isIrRemoteCat(c: String): Boolean = c.startsWith("infrared_") || c == "qt"
    fun isWifiAcCat(c: String): Boolean = c == "kt" || c == "ktkzq"

    fun brightToRaw(pct: Int, v2: Boolean): Int {
        val p = pct.coerceIn(1, 100)
        return if (v2) 10 + (p - 1) * 990 / 99 else 25 + (p - 1) * 230 / 99
    }

    fun brightFromRaw(raw: Int, v2: Boolean): Int {
        val lo = if (v2) 10 else 25
        val hi = if (v2) 1000 else 255
        val r = raw.coerceIn(lo, hi)
        return 1 + (r - lo) * 99 / (hi - lo)
    }

    fun tempToRaw(pct: Int, v2: Boolean): Int {
        val p = pct.coerceIn(0, 100)
        return if (v2) p * 10 else p * 255 / 100
    }

    fun tempFromRaw(raw: Int, v2: Boolean): Int {
        val hi = if (v2) 1000 else 255
        val r = raw.coerceIn(0, hi)
        return (r * 100 + hi / 2) / hi
    }

    fun normWord(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch == ' ' || ch == '-' || ch == '_') continue
            sb.append(if (ch in 'A'..'Z') ch.lowercaseChar() else ch)
        }
        return sb.toString()
    }

    fun parseColor(input: String): TuyaColorSpec? {
        val w = normWord(input)
        if (w.isEmpty()) return null
        if (w.length >= 4 && w.endsWith("k")) {
            val k = w.dropLast(1).toLongOrNull()
            if (k != null && k in 1500..10000) {
                val cl = k.coerceIn(2700L, 6500L)
                return TuyaColorSpec(isWhite = true, tempPct = ((cl - 2700L) * 100L / (6500L - 2700L)).toInt())
            }
        }
        whites[w]?.let { return TuyaColorSpec(isWhite = true, tempPct = it) }
        hues[w]?.let { return TuyaColorSpec(isWhite = false, h = it, s = 1000, v = 1000) }

        val hx = if (w.startsWith("#")) w.substring(1) else w
        if (hx.length == 6 && hx.all { it in '0'..'9' || it in 'a'..'f' }) {
            val rgb = hx.toLong(16)
            val r = ((rgb ushr 16) and 255L) / 255.0
            val g = ((rgb ushr 8) and 255L) / 255.0
            val b = (rgb and 255L) / 255.0
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val d = mx - mn
            var h = 0.0
            if (d > 1e-6) {
                h = when (mx) {
                    r -> 60.0 * (((g - b) / d + 6.0) % 6.0)
                    g -> 60.0 * ((b - r) / d + 2.0)
                    else -> 60.0 * ((r - g) / d + 4.0)
                }
            }
            return TuyaColorSpec(
                isWhite = false,
                h = h.roundToInt().coerceIn(0, 360),
                s = ((if (mx > 1e-6) d / mx else 0.0) * 1000.0).roundToInt().coerceIn(0, 1000),
                v = (mx * 1000.0).roundToInt().coerceIn(10, 1000)
            )
        }
        return null
    }

    fun colourV1Hex(h: Int, s1000: Int, v1000: Int): String {
        val sv = (s1000 * 255 / 1000).coerceIn(0, 255)
        val vv = (v1000 * 255 / 1000).coerceIn(10, 255)
        return String.format(Locale.US, "%04x%04x%04x", h.coerceIn(0, 360), sv, vv)
    }

    fun acModeCode(input: String): Int = when (normWord(input)) {
        "0", "cool", "cold", "เย็น", "ทำความเย็น" -> 0
        "1", "heat", "warm", "ร้อน", "อุ่น", "ทำความร้อน" -> 1
        "2", "auto", "อัตโนมัติ", "ออโต้" -> 2
        "3", "fan", "wind", "พัดลม", "ลม" -> 3
        "4", "dry", "dehumidify", "แห้ง", "ลดความชื้น" -> 4
        else -> -1
    }

    fun acModeName(mode: Int): String = acModes.getOrElse(mode) { "" }

    fun acFanCode(input: String): Int = when (normWord(input)) {
        "0", "auto", "อัตโนมัติ", "ออโต้" -> 0
        "1", "low", "quiet", "slow", "เบา", "ต่ำ", "ช้า" -> 1
        "2", "medium", "mid", "middle", "med", "กลาง", "ปานกลาง" -> 2
        "3", "high", "fast", "turbo", "max", "แรง", "สูง", "เร็ว" -> 3
        else -> -1
    }

    fun acFanName(fan: Int): String = acFans.getOrElse(fan) { "" }

    fun capabilities(cat: String, codes: List<String>): List<String> {
        val out = mutableListOf<String>()
        if (isIrHubCat(cat)) {
            out += "ir_hub (controls paired IR devices; do not switch directly)"
            return out
        }
        if (isIrAcCat(cat)) {
            out += "on/off"
            out += "temperature (17-30 C)"
            out += "mode (cool/heat/auto/fan/dry)"
            out += "fan (auto/low/medium/high)"
            return out
        }
        if (isIrRemoteCat(cat)) {
            out += "ir_remote (use action=read for keys, then set with code=<key>)"
            return out
        }
        val n = channelCount(codes)
        if (n > 1) {
            out += "on/off/toggle (channel 1-$n or 0=all)"
        } else if (switchCode(codes, 1).isNotEmpty()) {
            out += "on/off/toggle"
        }
        if (brightCode(codes).isNotEmpty()) out += "brightness (1-100%)"
        if (tempCode(codes).isNotEmpty()) out += "color_temp (warm/neutral/cool or 2700K-6500K)"
        if (colourCode(codes).isNotEmpty()) out += "color (red/green/blue/yellow/orange/purple/pink/cyan or #RRGGBB)"
        if (isWifiAcCat(cat) || hasCode(codes, "temp_set")) {
            out += "temperature (16-30 C)"
            if (hasCode(codes, "mode")) out += "mode (cool/heat/auto/fan/dry)"
            if (hasCode(codes, "wind_speed") || hasCode(codes, "fan_speed") || hasCode(codes, "fan_speed_enum")) {
                out += "fan (auto/low/medium/high)"
            }
        }
        if (hasCode(codes, "control") || hasCode(codes, "percent_control")) out += "curtain (code=control/percent_control)"
        if (hasCode(codes, "cur_power") || hasCode(codes, "cur_voltage") || hasCode(codes, "cur_current")) {
            out += "power_meter"
        }
        if (out.isEmpty() && codes.isNotEmpty()) out += "read_only_sensor"
        return out
    }
}

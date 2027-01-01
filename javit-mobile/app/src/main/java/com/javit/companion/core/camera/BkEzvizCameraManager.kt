package com.javit.companion.core.camera

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class BkIpCamera(
    val id: String,
    val name: String,
    val ip: String,
    val username: String = "admin",
    val password: String = "",
    val port: Int = 554,
    val streamPath: String = "/h264_stream",
    val customRtspUrl: String = ""
) {
    fun buildRtspUrl(): String {
        val custom = customRtspUrl.trim()
        if (custom.startsWith("rtsp://", ignoreCase = true)) return custom
        val cleanIp = ip.trim()
        val cleanPort = port.coerceIn(1, 65535)
        val cleanPath = streamPath.trim().let { if (it.startsWith("/")) it else "/$it" }
        val user = username.trim().ifBlank { "admin" }
        val pass = password.trim()
        val auth = if (pass.isNotEmpty()) {
            "${encodeCred(user)}:${encodeCred(pass)}@"
        } else {
            "${encodeCred(user)}@"
        }
        return "rtsp://$auth$cleanIp:$cleanPort$cleanPath"
    }

    /** Safe display string with password redacted for UI and logs. */
    fun safeDisplayUrl(): String {
        val custom = customRtspUrl.trim()
        if (custom.startsWith("rtsp://", ignoreCase = true)) {
            return custom.replace(Regex("://[^@]+@"), "://***@")
        }
        val cleanPath = streamPath.trim().let { if (it.startsWith("/")) it else "/$it" }
        return "rtsp://${ip.trim()}:${port.coerceIn(1, 65535)}$cleanPath"
    }

    private fun encodeCred(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

enum class RtspConnectMode(val badgeLabel: String) {
    DIRECT_TCP("Direct"),
    PROXY_TCP("Proxy C6N"),
    DIRECT_UDP("UDP")
}

data class BkCameraPreset(
    val path: String,
    val label: String
)

/**
 * Pure unit-testable universal IP / RTSP camera configuration store, multi-brand presets,
 * smart Direct->Proxy->UDP fallback strategy, and Thai voice matcher.
 * Supports EZVIZ C6N (legacy v5.3.2 & newer), TP-Link Tapo, Hikvision/HiLook DVR/NVR, Dahua/Imou, and Reolink/ONVIF.
 */
object BkEzvizCameraHelper {
    val EZVIZ_C6N_PRESETS = listOf(
        "/h264_stream" to "EZVIZ C6N (แนะนำ)",
        "/h264/ch1/main/av_stream" to "EZVIZ HD",
        "/h264/ch1/sub/av_stream" to "EZVIZ Sub"
    )

    val MULTI_BRAND_PRESETS = listOf(
        BkCameraPreset("/h264_stream", "EZVIZ C6N เก่า"),
        BkCameraPreset("/h264/ch1/main/av_stream", "EZVIZ C3/C6/C8 HD"),
        BkCameraPreset("/h264/ch1/sub/av_stream", "EZVIZ C3/C6/C8 Sub"),
        BkCameraPreset("/h265/ch1/main/av_stream", "EZVIZ H.265 (2K/3K)"),
        BkCameraPreset("/stream1", "Tapo HD"),
        BkCameraPreset("/stream2", "Tapo Sub"),
        BkCameraPreset("/Streaming/Channels/101", "Hikvision ช่อง 1"),
        BkCameraPreset("/Streaming/Channels/102", "Hikvision Sub"),
        BkCameraPreset("/cam/realmonitor?channel=1&subtype=0", "Dahua/Imou HD"),
        BkCameraPreset("/cam/realmonitor?channel=1&subtype=1", "Dahua/Imou Sub"),
        BkCameraPreset("/h264Preview_01_main", "Reolink HD")
    )

    /**
     * Decides the next automatic RTSP fallback mode when a connection attempt fails:
     * - Direct TCP first (supports Digest-only newer EZVIZ / Tapo / Dahua / Hikvision natively)
     * - On SDP/sprop/parsing errors (legacy EZVIZ C6N v5.3.2) -> Proxy TCP (BkRtspSdpFixProxy)
     * - On 461 Unsupported Transport -> Direct UDP
     * - On 401 Auth error or unreachable host -> stop immediately and surface clear Thai error
     */
    fun nextFallbackMode(
        current: RtspConnectMode,
        errorCodeName: String,
        causeChain: String
    ): RtspConnectMode? {
        val hay = "$errorCodeName $causeChain".lowercase()
        val isAuthError = hay.contains("401") || hay.contains("unauthorized")
        val isNotFound = hay.contains("404") || hay.contains("not found")
        val isUnreachable = hay.contains("connectexception") ||
            hay.contains("noroutetohost") ||
            hay.contains("unknownhost") ||
            hay.contains("enetunreach")
        if (isAuthError || isNotFound || isUnreachable) return null

        val isUnsupportedTransport = hay.contains("461") || hay.contains("unsupported transport")
        return when (current) {
            RtspConnectMode.DIRECT_TCP -> when {
                isUnsupportedTransport -> RtspConnectMode.DIRECT_UDP
                hay.contains("timeout") -> null
                else -> RtspConnectMode.PROXY_TCP
            }
            RtspConnectMode.PROXY_TCP -> when {
                hay.contains("timeout") -> null
                else -> RtspConnectMode.DIRECT_UDP
            }
            RtspConnectMode.DIRECT_UDP -> null
        }
    }

    fun formatThaiRtspError(errorCodeName: String, causeChain: String): String {
        val hay = "$errorCodeName $causeChain".lowercase()
        return when {
            hay.contains("401") || hay.contains("unauthorized") ->
                "ชื่อผู้ใช้หรือรหัสผ่านไม่ถูกต้อง (401) — ตรวจชื่อผู้ใช้และรหัสผ่านกล้อง"
            hay.contains("404") || hay.contains("not found") ->
                "ไม่พบเส้นทางภาพ (404) — ลองเปลี่ยนโปรไฟล์สตรีมให้ตรงยี่ห้อกล้อง"
            hay.contains("timeout") || hay.contains("connectexception") || hay.contains("noroutetohost") ->
                "ติดต่อกล้องไม่ได้ (Timeout) — ตรวจ IP, พอร์ต 554 และเช็คว่าอยู่ Wi-Fi วงเดียวกัน"
            else ->
                "เชื่อมต่อไม่ได้: $errorCodeName — ตรวจ IP / รหัสผ่าน / ปิดการเข้ารหัสภาพในแอปกล้อง"
        }
    }

    fun parseCamerasJson(raw: String): List<BkIpCamera> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val ip = o.optString("ip", "").trim()
                val custom = o.optString("customRtspUrl", "").trim()
                if (ip.isEmpty() && custom.isEmpty()) return@mapNotNull null
                BkIpCamera(
                    id = o.optString("id", "").ifBlank { "cam_$i" },
                    name = o.optString("name", "กล้อง EZVIZ").trim().ifBlank { "กล้อง EZVIZ" },
                    ip = ip,
                    username = o.optString("username", "admin").trim().ifBlank { "admin" },
                    password = o.optString("password", "").trim(),
                    port = o.optInt("port", 554).coerceIn(1, 65535),
                    streamPath = o.optString("streamPath", "/h264_stream").trim().ifBlank { "/h264_stream" },
                    customRtspUrl = custom
                )
            }
        }.getOrDefault(emptyList())
    }

    fun encodeCamerasJson(list: List<BkIpCamera>): String {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("ip", c.ip)
                    .put("username", c.username)
                    .put("password", c.password)
                    .put("port", c.port)
                    .put("streamPath", c.streamPath)
                    .put("customRtspUrl", c.customRtspUrl)
            )
        }
        return arr.toString()
    }

    fun findByVoiceQuery(cameras: List<BkIpCamera>, query: String): BkIpCamera? {
        if (cameras.isEmpty()) return null
        val q = query.trim().lowercase()
        if (q.isEmpty()) return cameras.first()

        // 1. Exact or direct substring match
        cameras.firstOrNull { it.name.lowercase() == q }?.let { return it }
        cameras.firstOrNull { q.contains(it.name.lowercase()) || it.name.lowercase().contains(q) }?.let { return it }

        // 2. Strip Thai filler words + phonetic normalization + edit-distance fuzzy match
        //    Handles common STT slips like "เป็นกล้องสาขา" / "กล้องสลา" -> "ศาลา", "กล้องล้าน" -> "ร้าน"
        val cleanQ = normalizeThaiPhonetic(stripCameraFiller(q))
        if (cleanQ.isNotEmpty()) {
            var bestCam: BkIpCamera? = null
            var bestScore = 0.0
            for (cam in cameras) {
                val cleanName = normalizeThaiPhonetic(stripCameraFiller(cam.name.lowercase()))
                if (cleanName.isEmpty()) continue
                if (cleanQ == cleanName || cleanQ.contains(cleanName) || cleanName.contains(cleanQ)) {
                    return cam
                }
                val dist = levenshtein(cleanQ, cleanName)
                val maxLen = maxOf(cleanQ.length, cleanName.length)
                val score = 1.0 - (dist.toDouble() / maxLen.toDouble())
                if (score > bestScore) {
                    bestScore = score
                    bestCam = cam
                }
            }
            if (bestCam != null && bestScore >= 0.45) {
                return bestCam
            }
        }
        return cameras.first()
    }

    internal fun stripCameraFiller(raw: String): String {
        var s = raw.trim().lowercase()
        val fillers = listOf(
            "เปิดดู", "เปิด", "สลับเป็น", "สลับไปที่", "สลับไป", "สลับ", "เปลี่ยนเป็น", "เปลี่ยนไป",
            "ดู", "กล้องวงจรปิด", "กล้อง", "มุม", "ห้อง", "ให้หน่อย", "หน่อย", "ครับ", "ค่ะ", "คะ", "เป็น", "ไปที่"
        )
        for (f in fillers) s = s.replace(f, "")
        return s.replace(" ", "").trim()
    }

    /** Normalizes Thai sound-alike consonants & removes tone marks for resilient voice matching. */
    internal fun normalizeThaiPhonetic(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                // Drop Thai tone marks & silent markers
                '\u0E48', '\u0E49', '\u0E4A', '\u0E4B', '\u0E4C', '\u0E47' -> Unit
                // Group Thai homophone consonants
                'ศ', 'ษ', 'ส', 'ซ' -> sb.append('ส')
                'ข', 'ฃ', 'ค', 'ฅ', 'ฆ' -> sb.append('ค')
                'ล', 'ร', 'ฬ' -> sb.append('ล')
                'ท', 'ธ', 'ฑ', 'ฒ', 'ถ', 'ฐ' -> sb.append('ท')
                'พ', 'ภ', 'ผ' -> sb.append('พ')
                'น', 'ณ' -> sb.append('น')
                'ต', 'ฏ' -> sb.append('ต')
                'ด', 'ฎ' -> sb.append('ด')
                'ช', 'ฉ', 'ฌ' -> sb.append('ช')
                'ย', 'ญ' -> sb.append('ย')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    prev[j] + 1,
                    curr[j - 1] + 1,
                    prev[j - 1] + cost
                )
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }
}

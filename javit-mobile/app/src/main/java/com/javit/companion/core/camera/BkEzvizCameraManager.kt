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

/**
 * Pure unit-testable EZVIZ / RTSP IP camera configuration store & voice matcher.
 * Designed around user-configurable EZVIZ C6N (including legacy v5.3.2 build 230818) & Hikvision LAN RTSP cameras.
 */
object BkEzvizCameraHelper {
    val EZVIZ_C6N_PRESETS = listOf(
        "/h264_stream" to "EZVIZ C6N (แนะนำ)",
        "/h264/ch1/main/av_stream" to "HD หลัก (ch1/main)",
        "/h264/ch1/sub/av_stream" to "Sub ลื่นไว (ch1/sub)"
    )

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
        return cameras.firstOrNull { it.name.lowercase() == q }
            ?: cameras.firstOrNull { q.contains(it.name.lowercase()) || it.name.lowercase().contains(q) }
            ?: cameras.first()
    }
}

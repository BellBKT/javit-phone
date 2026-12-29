package com.javit.companion.core.satellite

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Live GitHub Release metadata & resolved `.bin` asset URLs for a satellite board type. */
data class RemoteReleaseInfo(
    val boardType: String,
    val version: String,
    val factoryUrl: String? = null,
    val factoryFileName: String? = null,
    val otaAppUrl: String? = null,
    val otaAppFileName: String? = null
)

/**
 * Unified configuration & status snapshot for ANY BK/JAVIT ESP32 satellite board:
 * - ES3C28P 2.8" Classic Satellite (`v1.4.2+` / full remote API on `v1.5.0+`)
 * - ESP32-S3 Super Mini + OLED (`v0.5.2` / `v0.4.2`)
 */
data class SatelliteBoardConfig(
    val ip: String,
    val boardType: String = BOARD_ES3C28P, // ES3C28P | S3_SUPER_MINI | UNKNOWN
    val name: String = "ESP32 Satellite",
    val firmwareVersion: String = "",
    val otaSupported: Boolean = false,
    val remoteConfigSupported: Boolean = true,
    val ssid: String = "",
    val rssi: Int = 0,
    val bssid: String = "",
    val mainLinked: Boolean = false,
    val wake: String = "jarvis",          // jarvis | hiesp | alexa | off
    val wakeThresh: Float = 0.55f,
    val volume: Int = 85,
    val micGain: Int = 5,                 // ES3C28P (0..7)
    val rotation: Int = 0,                // ES3C28P: 0..3 (0/90/180/270°); S3 Mini: 0 or 2 (0°/180°)
    val brightness: Int = 90,             // 10..100% (ES3C28P LCD / S3 Mini OLED)
    val ledBrightness: Int = 80,          // S3 Mini RGB LED 0..100%
    val invert: Boolean = true,           // ES3C28P IPS panel invert
    val hasOled: Boolean = false,         // S3 Mini SSD1306
    val idleSec: Int = 30,                // ES3C28P screensaver clock+weather delay (0 = off)
    val nightAuto: Boolean = true,        // Auto night dim (ES3C28P v1.6.0+ & S3 Mini v0.5.2)
    val nightStart: Int = 22,
    val nightEnd: Int = 6,
    val nightBright: Int = 15,
    val city: String = "Sichon",          // ES3C28P weather city label
    val lat: Double? = null,              // Optional GPS lat sync from BK Phone
    val lon: Double? = null,              // Optional GPS lon sync from BK Phone
    val followUpSec: Int = 0,             // Follow-up listen window after AI reply (0=off, 4/6/8 sec)
    val meshRoam: Boolean = true,         // Auto-roam to stronger Mesh AP when idle & RSSI < -76 dBm
    val screenMode: Int = 2,              // ES3C28P idle screen: 0=Clock, 1=Market Chart, 2=Auto Rotate
    val tuyaTouch: Boolean = true,        // ES3C28P touchscreen Tuya switch page enabled
    val host: String = "",
    val key: String = ""
) {
    fun boardDisplayName(): String = when (boardType) {
        BOARD_ES3C28P -> "ES3C28P 2.8\" Classic"
        BOARD_S3_MINI -> if (hasOled) "ESP32-S3 Super Mini + OLED" else "ESP32-S3 Super Mini"
        else -> "ESP32 Satellite"
    }

    companion object {
        const val BOARD_ES3C28P = "ES3C28P"
        const val BOARD_S3_MINI = "S3_SUPER_MINI"
        const val BOARD_UNKNOWN = "UNKNOWN"
    }
}

/**
 * HTTP Remote Control & Firmware Version Client for BK/JAVIT ESP32 Satellite Boards.
 * Speaks the unified `/api/status`, `/api/save`, `/api/beep`, `/api/reboot` protocol used by BOTH:
 * - ES3C28P 2.8" Classic Satellite (`v1.5.0+`) + graceful HTML fallback for `v1.4.2–v1.4.4`
 * - ESP32-S3 Super Mini (`v0.5.2` / `v0.4.2`)
 */
class SatelliteRemoteClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun fetchBoardConfig(ip: String, fallbackLabel: String = "", fallbackVersion: String = ""): Result<SatelliteBoardConfig> =
        withContext(Dispatchers.IO) {
            val cleanIp = ip.trim().removePrefix("http://").removePrefix("https://").substringBefore("/")
            if (cleanIp.isBlank()) return@withContext Result.failure(IllegalArgumentException("ไม่มี IP บอร์ด"))

            runCatching {
                // 1. Try unified JSON endpoint `/api/status` (Connection: close prevents ESP32 single-client Keep-Alive deadlock!)
                var statusResp: String? = null
                for (attempt in 1..2) {
                    val statusReq = Request.Builder()
                        .url("http://$cleanIp/api/status")
                        .header("Connection", "close")
                        .get()
                        .build()
                    statusResp = runCatching {
                        http.newCall(statusReq).execute().use { resp ->
                            if (resp.isSuccessful) resp.body?.string().orEmpty() else null
                        }
                    }.getOrNull()
                    if (!statusResp.isNullOrBlank()) break
                    if (attempt == 1) Thread.sleep(250)
                }

                if (!statusResp.isNullOrBlank() && statusResp.trimStart().startsWith("{")) {
                    var parsed = parseStatusJson(cleanIp, statusResp, fallbackLabel, fallbackVersion)
                    if (parsed.firmwareVersion.isBlank()) {
                        // S3 Super Mini v0.5.2 omits `fw` from /api/status -> peek HTML `/` title or infer cleanly
                        val html = runCatching {
                            http.newCall(
                                Request.Builder().url("http://$cleanIp/").header("Connection", "close").get().build()
                            ).execute().use { r ->
                                if (r.isSuccessful) r.body?.string().orEmpty().take(4096) else ""
                            }
                        }.getOrDefault("")
                        val htmlVer = parseVersionFromHtml(html)
                        val inferred = when {
                            htmlVer.isNotBlank() -> htmlVer
                            parsed.boardType == SatelliteBoardConfig.BOARD_S3_MINI && (statusResp.contains("\"oflip\"") || statusResp.contains("\"obrt\"")) -> "0.5.2"
                            parsed.boardType == SatelliteBoardConfig.BOARD_S3_MINI -> "0.4.2"
                            else -> fallbackVersion
                        }
                        if (inferred.isNotBlank()) parsed = parsed.copy(firmwareVersion = inferred)
                    }
                    return@runCatching parsed
                }

                // 2. Fallback: older ES3C28P firmware (v1.4.2–v1.4.4) only serves HTML on `/` + `/ota`
                val html = http.newCall(
                    Request.Builder().url("http://$cleanIp/").header("Connection", "close").get().build()
                ).execute().use { r ->
                    if (!r.isSuccessful) error("บอร์ดตอบกลับ HTTP ${r.code}")
                    r.body?.string().orEmpty()
                }
                parseLegacyHtml(cleanIp, html, fallbackLabel, fallbackVersion)
            }
        }

    suspend fun saveBoardConfig(cfg: SatelliteBoardConfig): Result<String> = withContext(Dispatchers.IO) {
        val cleanIp = cfg.ip.trim().removePrefix("http://").removePrefix("https://").substringBefore("/")
        if (cleanIp.isBlank()) return@withContext Result.failure(IllegalArgumentException("ไม่มี IP บอร์ด"))

        runCatching {
            val form = FormBody.Builder()
                .add("wake", cfg.wake)
                .add("wthr", String.format(Locale.US, "%.2f", cfg.wakeThresh.coerceIn(0.20f, 0.90f)))
                .add("vol", cfg.volume.coerceIn(0, 100).toString())
                .add("fup", cfg.followUpSec.coerceIn(0, 12).toString())
                .add("mroam", if (cfg.meshRoam) "1" else "0")
                .add("host", cfg.host.trim())
                .add("key", cfg.key.trim())

            if (cfg.boardType == SatelliteBoardConfig.BOARD_ES3C28P) {
                form.add("name", cfg.name.trim().ifBlank { "ES3C28P" })
                form.add("mic", cfg.micGain.coerceIn(0, 7).toString())
                form.add("rot", (cfg.rotation and 3).toString())
                form.add("brt", cfg.brightness.coerceIn(10, 100).toString())
                form.add("inv", if (cfg.invert) "1" else "0")
                form.add("idle", cfg.idleSec.coerceIn(0, 600).toString())
                form.add("nauto", if (cfg.nightAuto) "1" else "0")
                form.add("nstart", cfg.nightStart.coerceIn(0, 23).toString())
                form.add("nend", cfg.nightEnd.coerceIn(0, 23).toString())
                form.add("nbrt", cfg.nightBright.coerceIn(5, 100).toString())
                form.add("smode", cfg.screenMode.coerceIn(0, 2).toString())
                form.add("tuya", if (cfg.tuyaTouch) "1" else "0")
                if (cfg.city.isNotBlank()) form.add("city", cfg.city.trim())
                if (cfg.lat != null && cfg.lon != null) {
                    form.add("lat", String.format(Locale.US, "%.4f", cfg.lat))
                    form.add("lon", String.format(Locale.US, "%.4f", cfg.lon))
                }
            } else {
                // ESP32-S3 Super Mini v0.5.2 field names!
                form.add("oflip", if (cfg.rotation == 2 || cfg.rotation == 1) "1" else "0")
                form.add("obrt", cfg.brightness.coerceIn(0, 100).toString())
                form.add("lbrt", cfg.ledBrightness.coerceIn(0, 100).toString())
                form.add("nauto", if (cfg.nightAuto) "1" else "0")
                form.add("nstart", cfg.nightStart.coerceIn(0, 23).toString())
                form.add("nend", cfg.nightEnd.coerceIn(0, 23).toString())
                form.add("nbrt", cfg.nightBright.coerceIn(0, 100).toString())
            }

            val req = Request.Builder()
                .url("http://$cleanIp/api/save")
                .header("Connection", "close")
                .post(form.build())
                .build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("บอร์ดไม่รองรับการตั้งค่าไร้สาย (HTTP ${resp.code}) — แนะนำอัปเดตเฟิร์มแวร์ OTA เป็น v1.5.0 ก่อน")
                val msg = runCatching { JSONObject(body).optString("msg") }.getOrDefault("")
                msg.ifBlank { "บันทึกและใช้งานบนบอร์ดทันทีแล้ว!" }
            }
        }
    }

    suspend fun playTestBeep(ip: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanIp = ip.trim().removePrefix("http://").removePrefix("https://").substringBefore("/")
        runCatching {
            val req = Request.Builder()
                .url("http://$cleanIp/api/beep")
                .header("Connection", "close")
                .post(FormBody.Builder().build())
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                "ส่งเสียงทดสอบไปที่ $cleanIp แล้ว"
            }
        }
    }

    suspend fun rebootBoard(ip: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanIp = ip.trim().removePrefix("http://").removePrefix("https://").substringBefore("/")
        runCatching {
            val req = Request.Builder()
                .url("http://$cleanIp/api/reboot")
                .header("Connection", "close")
                .post(FormBody.Builder().build())
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                "สั่งรีสตาร์ตบอร์ด $cleanIp แล้ว"
            }
        }
    }

    /** Queries GitHub Releases for latest ES3C28P Satellite & S3 Super Mini versions AND live `.bin` asset URLs! */
    suspend fun fetchLatestGithubReleases(): Map<String, RemoteReleaseInfo> = withContext(Dispatchers.IO) {
        val out = mutableMapOf<String, RemoteReleaseInfo>()
        // 1. Primary all-in-one release in BellBKT/javit-phone (contains APK + ES3C28P + S3 Super Mini!)
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/BellBKT/javit-phone/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "BK-Companion/1.6")
                .build()
            http.newCall(req).execute().use { r ->
                if (r.isSuccessful) {
                    val obj = JSONObject(r.body?.string().orEmpty())
                    val manifestObj = fetchManifestFromRelease(obj)
                    parseGithubReleaseAssets(SatelliteBoardConfig.BOARD_ES3C28P, obj, manifestObj)?.let { info ->
                        out[SatelliteBoardConfig.BOARD_ES3C28P] = info
                    }
                    parseGithubReleaseAssets(SatelliteBoardConfig.BOARD_S3_MINI, obj, manifestObj)?.let { info ->
                        out[SatelliteBoardConfig.BOARD_S3_MINI] = info
                    }
                }
            }
        }
        // 2. Fallback: check BellBKT/javit-robot-es3c28p if S3 Super Mini wasn't in javit-phone release
        if (!out.containsKey(SatelliteBoardConfig.BOARD_S3_MINI)) {
            runCatching {
                val req = Request.Builder()
                    .url("https://api.github.com/repos/BellBKT/javit-robot-es3c28p/releases?per_page=10")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "BK-Companion/1.6")
                    .build()
                http.newCall(req).execute().use { r ->
                    if (r.isSuccessful) {
                        val arr = org.json.JSONArray(r.body?.string().orEmpty())
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            val tag = obj.optString("tag_name")
                            if (tag.startsWith("satellite-v", ignoreCase = true)) {
                                val info = parseGithubReleaseAssets(SatelliteBoardConfig.BOARD_S3_MINI, obj)
                                if (info != null) {
                                    out[SatelliteBoardConfig.BOARD_S3_MINI] = info
                                    break
                                }
                            }
                        }
                    }
                }
            }
        }
        out
    }

    /** Convenience wrapper returning just boardType -> version string. */
    suspend fun fetchLatestGithubVersions(): Map<String, String> =
        fetchLatestGithubReleases().mapValues { it.value.version }

    /** Fetches `manifest.json` asset from a GitHub Release when present so board versions never drift from app tag. */
    private fun fetchManifestFromRelease(releaseJson: JSONObject): JSONObject? {
        val assets = releaseJson.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (a.optString("name").equals("manifest.json", ignoreCase = true)) {
                val url = a.optString("browser_download_url")
                if (url.isBlank()) return null
                return runCatching {
                    val req = Request.Builder().url(url).header("User-Agent", "BK-Companion/2.3").build()
                    http.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) JSONObject(resp.body?.string().orEmpty()) else null
                    }
                }.getOrNull()
            }
        }
        return null
    }

    companion object {
        private val VER_REGEX = Regex("""v?(\d+\.\d+\.\d+)""", RegexOption.IGNORE_CASE)

        fun parseGithubReleaseAssets(
            boardType: String,
            releaseJson: JSONObject,
            manifestJson: JSONObject? = null
        ): RemoteReleaseInfo? {
            val tagVer = normalizeVersion(releaseJson.optString("tag_name"))
            var factoryUrl: String? = null
            var factoryName: String? = null
            var appUrl: String? = null
            var appName: String? = null
            val assets = releaseJson.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name")
                    val url = a.optString("browser_download_url")
                    if (!name.endsWith(".bin", ignoreCase = true) || url.isBlank()) continue
                    val lower = name.lowercase(Locale.US)
                    val matchesBoard = when (boardType) {
                        SatelliteBoardConfig.BOARD_ES3C28P ->
                            lower.contains("es3c28p") || (!lower.contains("supermini") && !lower.contains("s3-mini") && !lower.contains("s3_mini"))
                        SatelliteBoardConfig.BOARD_S3_MINI ->
                            !lower.contains("es3c28p") && (
                                lower.contains("supermini") ||
                                    lower.contains("s3-mini") ||
                                    lower.contains("s3_mini") ||
                                    lower.contains("satellite-v")
                                )
                        else -> true
                    }
                    if (!matchesBoard) continue
                    if (lower.contains("factory") && factoryUrl == null) {
                        factoryName = name
                        factoryUrl = url
                    } else if (lower.contains("app") && appUrl == null) {
                        appName = name
                        appUrl = url
                    }
                }
            }
            if (factoryUrl == null && appUrl == null) return null
            val manifestVer = when (boardType) {
                SatelliteBoardConfig.BOARD_ES3C28P -> normalizeVersion(manifestJson?.optString("es3c28p").orEmpty())
                SatelliteBoardConfig.BOARD_S3_MINI -> normalizeVersion(manifestJson?.optString("s3_supermini").orEmpty())
                else -> ""
            }
            val assetVer = normalizeVersion(factoryName.orEmpty()).ifBlank { normalizeVersion(appName.orEmpty()) }
            val ver = when {
                manifestVer.isNotBlank() -> manifestVer
                boardType == SatelliteBoardConfig.BOARD_S3_MINI && assetVer.isNotBlank() -> assetVer
                else -> tagVer.ifBlank { assetVer }
            }
            if (ver.isBlank()) return null
            return RemoteReleaseInfo(
                boardType = boardType,
                version = ver,
                factoryUrl = factoryUrl,
                factoryFileName = factoryName,
                otaAppUrl = appUrl,
                otaAppFileName = appName
            )
        }

        fun normalizeVersion(raw: String): String =
            VER_REGEX.find(raw.trim())?.groupValues?.getOrNull(1) ?: ""

        /**
         * Compares semantic versions (`"1.4.4"` vs `"1.5.0"`).
         * Returns `< 0` when `current` is older than `latest` (update available!), `0` if equal, `> 0` if newer.
         */
        fun compareSemver(current: String, latest: String): Int {
            val c = normalizeVersion(current)
            val l = normalizeVersion(latest)
            if (c.isBlank() || l.isBlank()) return 0
            val cp = c.split('.').map { it.toIntOrNull() ?: 0 }
            val lp = l.split('.').map { it.toIntOrNull() ?: 0 }
            val n = maxOf(cp.size, lp.size)
            for (i in 0 until n) {
                val a = cp.getOrElse(i) { 0 }
                val b = lp.getOrElse(i) { 0 }
                if (a != b) return a.compareTo(b)
            }
            return 0
        }

        fun parseVersionFromHtml(html: String): String {
            if (html.isBlank()) return ""
            val tagRegex = Regex("""<(?:h1|h2|title)[^>]*>([^<]+)</(?:h1|h2|title)>""", RegexOption.IGNORE_CASE)
            for (m in tagRegex.findAll(html)) {
                val ver = normalizeVersion(m.groupValues.getOrNull(1).orEmpty())
                if (ver.isNotBlank()) return ver
            }
            return normalizeVersion(html.take(2000))
        }

        fun parseStatusJson(
            ip: String,
            jsonText: String,
            fallbackLabel: String = "",
            fallbackVersion: String = ""
        ): SatelliteBoardConfig {
            val j = JSONObject(jsonText)
            val explicitBoard = j.optString("board", "").uppercase(Locale.US)
            val isEs3c = explicitBoard.contains("ES3C28P") ||
                j.has("rot") || j.has("brt") || j.has("inv") ||
                fallbackLabel.contains("ES3C28P", ignoreCase = true)
            val boardType = when {
                isEs3c -> SatelliteBoardConfig.BOARD_ES3C28P
                j.has("oflip") || j.has("obrt") || j.has("lbrt") || j.has("oled") -> SatelliteBoardConfig.BOARD_S3_MINI
                fallbackLabel.contains("sat", ignoreCase = true) -> SatelliteBoardConfig.BOARD_S3_MINI
                else -> SatelliteBoardConfig.BOARD_UNKNOWN
            }
            val fw = normalizeVersion(j.optString("fw", "").ifBlank { fallbackVersion })
            val rotation = if (isEs3c) {
                j.optInt("rot", 0) and 3
            } else {
                if (j.optInt("oflip", 1) != 0) 2 else 0
            }
            val brightness = if (isEs3c) {
                j.optInt("brt", 92).coerceIn(10, 100)
            } else {
                j.optInt("obrt", 80).coerceIn(0, 100)
            }
            val defaultName = if (isEs3c) "ES3C28P" else "S3 Super Mini"
            return SatelliteBoardConfig(
                ip = ip,
                boardType = boardType,
                name = j.optString("name", "").ifBlank { fallbackLabel.ifBlank { defaultName } },
                firmwareVersion = fw,
                otaSupported = j.optBoolean("ota", isEs3c),
                remoteConfigSupported = true,
                ssid = j.optString("ssid", ""),
                rssi = j.optInt("rssi", 0),
                bssid = j.optString("bssid", ""),
                mainLinked = j.optBoolean("main", false),
                wake = j.optString("wake", "jarvis").lowercase(Locale.US),
                wakeThresh = j.optDouble("wthr", 0.55).toFloat().coerceIn(0.20f, 0.90f),
                volume = j.optInt("vol", 85).coerceIn(0, 100),
                micGain = j.optInt("mic", 5).coerceIn(0, 7),
                rotation = rotation,
                brightness = brightness,
                ledBrightness = j.optInt("lbrt", 80).coerceIn(0, 100),
                invert = j.optInt("inv", 1) != 0,
                hasOled = j.optBoolean("oled", false),
                idleSec = j.optInt("idle", 30).coerceIn(0, 600),
                nightAuto = j.optInt("nauto", 1) != 0,
                nightStart = j.optInt("nstart", 22).coerceIn(0, 23),
                nightEnd = j.optInt("nend", 6).coerceIn(0, 23),
                nightBright = j.optInt("nbrt", if (isEs3c) 15 else 10).coerceIn(5, 100),
                city = j.optString("city", "Sichon").ifBlank { "Sichon" },
                followUpSec = j.optInt("fup", 0).coerceIn(0, 12),
                meshRoam = j.optInt("mroam", 1) != 0,
                screenMode = j.optInt("smode", 2).coerceIn(0, 2),
                tuyaTouch = j.optInt("tuya", 1) != 0,
                host = j.optString("host", ""),
                key = j.optString("key", "")
            )
        }

        fun parseLegacyHtml(
            ip: String,
            html: String,
            fallbackLabel: String = "",
            fallbackVersion: String = ""
        ): SatelliteBoardConfig {
            val isEs3c = html.contains("ES3C28P", ignoreCase = true) || fallbackLabel.contains("ES3C28P", ignoreCase = true)
            val ver = parseVersionFromHtml(html).ifBlank { normalizeVersion(fallbackVersion) }
            val hasOta = html.contains("action='/ota'", ignoreCase = true) ||
                html.contains("action=\"/ota\"", ignoreCase = true) ||
                isEs3c
            return SatelliteBoardConfig(
                ip = ip,
                boardType = if (isEs3c) SatelliteBoardConfig.BOARD_ES3C28P else SatelliteBoardConfig.BOARD_S3_MINI,
                name = fallbackLabel.ifBlank { if (isEs3c) "ES3C28P" else "S3 Super Mini" },
                firmwareVersion = ver,
                otaSupported = hasOta,
                remoteConfigSupported = false
            )
        }
    }
}

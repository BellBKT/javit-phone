package com.javit.companion.smarthome

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Safe error message for the user/AI: must NEVER contain accessSecret or accessToken. */
class TuyaException(message: String, val apiCode: Int = 0) : IOException(message)

fun interface SmartHomeHttp {
    fun request(method: String, url: String, headers: Map<String, String>, body: String): Pair<Int, String>
}

object HttpTuyaTransport : SmartHomeHttp {
    override fun request(method: String, url: String, headers: Map<String, String>, body: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (method == "POST") {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return code to text
        } finally {
            c.disconnect()
        }
    }
}

/**
 * Tuya Cloud OpenAPI client ported from firmware/src/agent/SmartHome.cpp:
 * - HMAC-SHA256 signed requests (TuyaSign)
 * - Cached access token with single auto-refresh on 1010/1011
 * - Device listing (/v1.0/iot-01/associated-users/devices -> /v1.0/devices fallback)
 * - IR hub remote enrichment + IR AC v2.0 command with v1.0 fallback on 1106
 */
class TuyaCloudClient(
    private val http: SmartHomeHttp = HttpTuyaTransport,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val tokenLock = Any()
    private var cachedToken: String = ""
    private var tokenUntilMs: Long = 0L
    private var tokenFingerprint: String = ""

    fun invalidateToken() = synchronized(tokenLock) {
        cachedToken = ""
        tokenUntilMs = 0L
        tokenFingerprint = ""
    }

    private fun ensureToken(creds: TuyaCredentials): String = synchronized(tokenLock) {
        val fp = TuyaSign.sha256Hex("${creds.accessId}:${creds.region}")
        val now = clockMs()
        if (cachedToken.isNotEmpty() && tokenFingerprint == fp && now < tokenUntilMs) {
            return cachedToken
        }
        cachedToken = ""
        val doc = callSigned(creds, "GET", "/v1.0/token?grant_type=1", "", tokenCall = true, token = "")
        val result = doc.optJSONObject("result")
        val tok = result?.optString("access_token").orEmpty()
        if (tok.isEmpty()) throw TuyaException("Tuya Cloud ไม่ได้ส่ง token กลับมา")
        val expSec = result?.optLong("expire_time", 7200L) ?: 7200L
        val safeMarginSec = if (expSec > 300L) expSec - 120L else expSec
        cachedToken = tok
        tokenUntilMs = now + safeMarginSec * 1000L
        tokenFingerprint = fp
        tok
    }

    private fun callSigned(
        creds: TuyaCredentials,
        method: String,
        pathWithQuery: String,
        body: String,
        tokenCall: Boolean,
        token: String
    ): JSONObject {
        val host = TuyaSign.hostFor(creds.region)
            ?: throw TuyaException("ไม่รู้จัก region Tuya (${creds.region})")
        val t = clockMs().toString()
        val toSign = TuyaSign.stringToSign(method, body, "", pathWithQuery)
        val sig = TuyaSign.sign(creds.accessId, creds.accessSecret, if (tokenCall) "" else token, t, "", toSign)
        val headers = LinkedHashMap<String, String>().apply {
            put("client_id", creds.accessId)
            put("sign", sig)
            put("t", t)
            put("sign_method", "HMAC-SHA256")
            if (!tokenCall) put("access_token", token)
        }
        val (code, resp) = try {
            http.request(method, "https://$host$pathWithQuery", headers, body)
        } catch (e: IOException) {
            throw TuyaException("เชื่อมต่อ Tuya Cloud ไม่ได้")
        }
        if (code != 200) {
            throw TuyaException("Tuya Cloud ตอบ HTTP $code", code)
        }
        val doc = try {
            JSONObject(resp)
        } catch (e: Exception) {
            throw TuyaException("คำตอบจาก Tuya Cloud อ่านไม่ได้")
        }
        if (doc.optBoolean("success", false)) return doc
        val apiCode = doc.optInt("code", 0)
        val msg = doc.optString("msg", "error")
        val hint = when {
            apiCode == 2009 && msg.contains("client", ignoreCase = true) -> " (Access ID ไม่ถูกต้อง)"
            apiCode == 1004 -> " (Access Secret ไม่ถูกต้อง หรือเวลาเครื่องไม่ตรง)"
            apiCode == 1106 -> " (ไม่มีสิทธิ์: ตรวจ IoT Core ใน Service API และการผูก Smart Life)"
            else -> ""
        }
        throw TuyaException("Tuya $apiCode: $msg$hint", apiCode)
    }

    private fun api(creds: TuyaCredentials, method: String, pathWithQuery: String, body: String = ""): JSONObject {
        val tok = ensureToken(creds)
        return try {
            callSigned(creds, method, pathWithQuery, body, tokenCall = false, token = tok)
        } catch (e: TuyaException) {
            if (e.apiCode != 1010 && e.apiCode != 1011) throw e
            invalidateToken()
            val refreshed = ensureToken(creds)
            callSigned(creds, method, pathWithQuery, body, tokenCall = false, token = refreshed)
        }
    }

    fun listDevices(creds: TuyaCredentials, roomHints: Map<String, String> = emptyMap()): List<SmartDevice> {
        val devices = mutableListOf<SmartDevice>()
        var firstErr: TuyaException? = null
        try {
            val d = api(creds, "GET", "/v1.0/iot-01/associated-users/devices?size=50")
            val arr = d.optJSONObject("result")?.optJSONArray("devices")
            addDevices(arr, roomHints, devices)
        } catch (e: TuyaException) {
            firstErr = e
            if (cachedToken.isEmpty()) throw e
        }

        if (devices.isEmpty()) {
            try {
                val d2 = api(creds, "GET", "/v1.0/devices?page_no=1&page_size=50")
                val res = d2.opt("result")
                val arr = when (res) {
                    is JSONObject -> res.optJSONArray("devices")
                    is JSONArray -> res
                    else -> null
                }
                addDevices(arr, roomHints, devices)
            } catch (e: TuyaException) {
                if (firstErr != null) throw TuyaException("${firstErr.message} / ${e.message}", e.apiCode)
                throw e
            }
        }
        return enrichIr(creds, devices)
    }

    fun readDevice(creds: TuyaCredentials, device: SmartDevice): SmartDevice {
        if (device.isIrHub()) return device
        if ((TuyaSign.isIrAcCat(device.category) || device.irCategoryId == 5) && device.irHubId.isNotEmpty()) {
            return readAcStatus(creds, device)
        }
        val doc = api(creds, "GET", "/v1.0/devices/${device.id}/status")
        val st = parseStatusArray(doc.optJSONArray("result"))
        return device.copy(state = st)
    }

    fun sendSwitch(creds: TuyaCredentials, device: SmartDevice, on: Boolean, channel: Int = 1): Boolean {
        val cmds = JSONArray()
        val chCount = device.channels
        if (channel == 0 && chCount > 1) {
            for (ch in 1..chCount) {
                val code = TuyaSign.switchCode(device.statusCodes, ch)
                if (code.isNotEmpty()) cmds.put(JSONObject().put("code", code).put("value", on))
            }
        } else {
            val code = TuyaSign.switchCode(device.statusCodes, channel)
            if (code.isEmpty()) throw TuyaException("อุปกรณ์ ${device.name} ไม่มีช่องสวิตช์ที่สั่งได้")
            cmds.put(JSONObject().put("code", code).put("value", on))
        }
        val body = JSONObject().put("commands", cmds).toString()
        api(creds, "POST", "/v1.0/devices/${device.id}/commands", body)
        return true
    }

    fun sendBrightness(creds: TuyaCredentials, device: SmartDevice, pct: Int): Boolean {
        val bCode = TuyaSign.brightCode(device.statusCodes)
        if (bCode.isEmpty()) throw TuyaException("อุปกรณ์ ${device.name} ไม่รองรับการปรับความสว่าง")
        val v2 = bCode == "bright_value_v2"
        val cmds = JSONArray()
        val swCode = device.primarySwitchCode(1)
        if (swCode.isNotEmpty()) cmds.put(JSONObject().put("code", swCode).put("value", true))
        cmds.put(JSONObject().put("code", bCode).put("value", TuyaSign.brightToRaw(pct, v2)))
        api(creds, "POST", "/v1.0/devices/${device.id}/commands", JSONObject().put("commands", cmds).toString())
        return true
    }

    fun sendColor(creds: TuyaCredentials, device: SmartDevice, colorInput: String): Boolean {
        val spec = TuyaSign.parseColor(colorInput)
            ?: throw TuyaException("ไม่รู้จักสี '$colorInput'")
        val cmds = JSONArray()
        val swCode = device.primarySwitchCode(1)
        if (swCode.isNotEmpty()) cmds.put(JSONObject().put("code", swCode).put("value", true))
        if (spec.isWhite) {
            val tCode = TuyaSign.tempCode(device.statusCodes)
            if (tCode.isEmpty()) throw TuyaException("อุปกรณ์ ${device.name} ไม่รองรับการปรับอุณหภูมิสี")
            if (device.state.containsKey("work_mode")) {
                cmds.put(JSONObject().put("code", "work_mode").put("value", "white"))
            }
            cmds.put(JSONObject().put("code", tCode).put("value", TuyaSign.tempToRaw(spec.tempPct, tCode == "temp_value_v2")))
        } else {
            val cCode = TuyaSign.colourCode(device.statusCodes)
            if (cCode.isEmpty()) throw TuyaException("อุปกรณ์ ${device.name} ไม่รองรับการเปลี่ยนสี RGB")
            if (device.state.containsKey("work_mode")) {
                cmds.put(JSONObject().put("code", "work_mode").put("value", "colour"))
            }
            val value: Any = if (cCode == "colour_data_v2") {
                JSONObject().put("h", spec.h).put("s", spec.s).put("v", spec.v)
            } else {
                TuyaSign.colourV1Hex(spec.h, spec.s, spec.v)
            }
            cmds.put(JSONObject().put("code", cCode).put("value", value))
        }
        api(creds, "POST", "/v1.0/devices/${device.id}/commands", JSONObject().put("commands", cmds).toString())
        return true
    }

    fun sendAc(
        creds: TuyaCredentials,
        device: SmartDevice,
        power: Boolean? = null,
        temp: Int? = null,
        mode: String? = null,
        fan: String? = null
    ): Boolean {
        if (temp != null && temp !in 16..30) throw TuyaException("อุณหภูมิแอร์ต้องอยู่ระหว่าง 16-30 °C")
        val modeCode = mode?.let {
            TuyaSign.acModeCode(it).also { c -> if (c < 0) throw TuyaException("โหมดแอร์ไม่ถูกต้อง: $mode") }
        }
        val fanCode = fan?.let {
            TuyaSign.acFanCode(it).also { c -> if (c < 0) throw TuyaException("ระดับพัดลมไม่ถูกต้อง: $fan") }
        }
        val hasParams = temp != null || modeCode != null || fanCode != null
        val wantPower = when {
            hasParams -> 1
            power == false -> 0
            else -> 1
        }
        var useMode = modeCode ?: device.effectiveAcMode()
        if (temp != null && modeCode == null && useMode == 3) useMode = 0
        val useTemp = temp ?: device.effectiveAcTemp()
        val useWind = fanCode ?: if (device.acWind in 0..3) device.acWind else 0

        if (TuyaSign.isIrAcCat(device.category) || device.irCategoryId == 5) {
            if (device.irHubId.isNotEmpty()) {
                val (url, body) = if (!hasParams) {
                    "/v2.0/infrareds/${device.irHubId}/air-conditioners/${device.id}/command" to
                        JSONObject().put("code", "power").put("value", wantPower).toString()
                } else {
                    val b = JSONObject().put("power", 1).put("mode", useMode)
                    if (useMode != 3) b.put("temp", useTemp)
                    if (useMode != 2 && useMode != 4) b.put("wind", useWind)
                    "/v2.0/infrareds/${device.irHubId}/air-conditioners/${device.id}/scenes/command" to b.toString()
                }
                try {
                    api(creds, "POST", url, body)
                    return true
                } catch (e: TuyaException) {
                    if (e.apiCode != 1106) throw e
                    // Fall back to IoT Core /v1.0/devices/{id}/commands when v2.0 IR API returns 1106
                }
            }
            val cmds = JSONArray()
            if (wantPower == 0) {
                cmds.put(JSONObject().put("code", "PowerOff").put("value", "PowerOff"))
            } else {
                cmds.put(JSONObject().put("code", "PowerOn").put("value", "PowerOn"))
                if (modeCode != null) cmds.put(JSONObject().put("code", "M").put("value", useMode))
                if (temp != null) cmds.put(JSONObject().put("code", "T").put("value", useTemp))
                if (fanCode != null) cmds.put(JSONObject().put("code", "F").put("value", useWind))
            }
            api(creds, "POST", "/v1.0/devices/${device.id}/commands", JSONObject().put("commands", cmds).toString())
            return true
        }

        // Standard Wi-Fi AC
        val cmds = JSONArray()
        val swCode = device.primarySwitchCode(1)
        if (swCode.isNotEmpty()) cmds.put(JSONObject().put("code", swCode).put("value", wantPower == 1))
        if (wantPower == 1) {
            if (temp != null && device.state.containsKey("temp_set")) {
                cmds.put(JSONObject().put("code", "temp_set").put("value", useTemp))
            }
            if (modeCode != null && device.state.containsKey("mode")) {
                cmds.put(JSONObject().put("code", "mode").put("value", TuyaSign.acModeName(useMode)))
            }
            val fanKey = listOf("wind_speed", "fan_speed", "fan_speed_enum").firstOrNull { device.state.containsKey(it) }
            if (fanCode != null && fanKey != null) {
                cmds.put(JSONObject().put("code", fanKey).put("value", TuyaSign.acFanName(useWind)))
            }
        }
        api(creds, "POST", "/v1.0/devices/${device.id}/commands", JSONObject().put("commands", cmds).toString())
        return true
    }

    fun sendRawCommand(creds: TuyaCredentials, device: SmartDevice, code: String, value: Any): Boolean {
        val cmds = JSONArray().put(JSONObject().put("code", code).put("value", value))
        api(creds, "POST", "/v1.0/devices/${device.id}/commands", JSONObject().put("commands", cmds).toString())
        return true
    }

    private fun addDevices(arr: JSONArray?, roomHints: Map<String, String>, out: MutableList<SmartDevice>) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val j = arr.optJSONObject(i) ?: continue
            val id = j.optString("id").trim()
            if (id.isEmpty()) continue
            val name = j.optString("name", id)
            out += SmartDevice(
                id = id,
                name = name,
                category = j.optString("category", ""),
                room = roomHints[id] ?: TuyaConfigImport.inferRoomFromName(name),
                online = j.optBoolean("online", false),
                state = parseStatusArray(j.optJSONArray("status"))
            )
        }
    }

    private fun parseStatusArray(arr: JSONArray?): Map<String, Any?> {
        if (arr == null) return emptyMap()
        val map = LinkedHashMap<String, Any?>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val code = o.optString("code")
            if (code.isNotEmpty()) map[code] = o.opt("value")
        }
        return map
    }

    private fun enrichIr(creds: TuyaCredentials, list: MutableList<SmartDevice>): List<SmartDevice> {
        for (idx in list.indices) {
            val hub = list[idx]
            if (!TuyaSign.isIrHubCat(hub.category)) continue
            val rem = try {
                api(creds, "GET", "/v2.0/infrareds/${hub.id}/remotes")
            } catch (_: TuyaException) {
                continue
            }
            val arr = rem.optJSONArray("result") ?: continue
            val children = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val rid = o.optString("remote_id")
                if (rid.isEmpty()) continue
                val cIdx = list.indexOfFirst { it.id == rid }
                if (cIdx >= 0) {
                    var child = list[cIdx].copy(
                        irHubId = hub.id,
                        irHubName = hub.name,
                        brand = o.optString("brand_name", ""),
                        irCategoryId = o.optInt("category_id", 0)
                    )
                    children += child.name
                    if (TuyaSign.isIrAcCat(child.category) || child.irCategoryId == 5) {
                        child = readAcStatus(creds, child)
                    }
                    list[cIdx] = child
                }
            }
            list[idx] = hub.copy(irChildren = children)
        }
        return list
    }

    private fun readAcStatus(creds: TuyaCredentials, device: SmartDevice): SmartDevice {
        if (device.irHubId.isEmpty()) return device
        return try {
            val doc = api(creds, "GET", "/v2.0/infrareds/${device.irHubId}/remotes/${device.id}/ac/status")
            val res = doc.optJSONObject("result") ?: return device
            fun num(k: String): Int = when (val v = res.opt(k)) {
                is Number -> v.toInt()
                is String -> v.toIntOrNull() ?: -1
                else -> -1
            }
            device.copy(
                hasAcState = true,
                acPower = num("power"),
                acMode = num("mode"),
                acTemp = num("temp"),
                acWind = num("wind")
            )
        } catch (_: TuyaException) {
            device
        }
    }
}

package com.javit.companion.smarthome

import org.json.JSONObject

/** Mirrors esp32s31's SwitchTransport so Local LAN / HA / Zigbee can plug into the same UI later. */
enum class SwitchTransport {
    TUYA_CLOUD,
    TUYA_LOCAL_LAN,
    HOME_ASSISTANT,
    ZIGBEE_DIRECT
}

data class TuyaCredentials(
    val accessId: String,
    val accessSecret: String,
    val region: String = "sg"
)

data class SmartDevice(
    val id: String,
    val name: String,
    val category: String,
    val room: String = "ทั่วไป",
    val online: Boolean = false,
    val state: Map<String, Any?> = emptyMap(),
    val irHubId: String = "",
    val irHubName: String = "",
    val irCategoryId: Int = 0,
    val brand: String = "",
    val irChildren: List<String> = emptyList(),
    val hasAcState: Boolean = false,
    val acPower: Int = -1,
    val acMode: Int = -1,
    val acTemp: Int = -1,
    val acWind: Int = -1,
    val transport: SwitchTransport = SwitchTransport.TUYA_CLOUD,
    val channelNames: Map<Int, String> = emptyMap()
) {
    val statusCodes: List<String> get() = state.keys.toList()
    val typeLabelTh: String get() = TuyaSign.categoryThai(category).ifEmpty { category }
    val channels: Int get() = TuyaSign.channelCount(statusCodes)

    fun channelLabel(channel: Int): String =
        channelNames[channel]?.trim()?.takeIf { it.isNotEmpty() } ?: "ช่อง $channel"

    fun primarySwitchCode(channel: Int = 1): String = TuyaSign.switchCode(statusCodes, channel)

    fun isIrHub(): Boolean = TuyaSign.isIrHubCat(category)

    fun isAc(): Boolean = TuyaSign.isIrAcCat(category) || irCategoryId == 5 ||
        TuyaSign.isWifiAcCat(category) || state.containsKey("temp_set")

    fun isSwitchable(): Boolean = !isIrHub() && primarySwitchCode(1).isNotEmpty()

    fun isOn(channel: Int = 1): Boolean {
        if (isAc()) {
            if (hasAcState) return acPower == 1
            val sw = state["switch"] ?: state["Power"] ?: state[primarySwitchCode(1)]
            return sw == true || sw == 1
        }
        val code = primarySwitchCode(channel)
        if (code.isEmpty()) return false
        return state[code] == true
    }

    fun brightnessPct(): Int? {
        val code = TuyaSign.brightCode(statusCodes)
        if (code.isEmpty()) return null
        val raw = (state[code] as? Number)?.toInt() ?: return null
        return TuyaSign.brightFromRaw(raw, code == "bright_value_v2")
    }

    fun colorTempPct(): Int? {
        val code = TuyaSign.tempCode(statusCodes)
        if (code.isEmpty()) return null
        val raw = (state[code] as? Number)?.toInt() ?: return null
        return TuyaSign.tempFromRaw(raw, code == "temp_value_v2")
    }

    fun effectiveAcTemp(): Int {
        if (acTemp in 16..30) return acTemp
        return ((state["temp_set"] as? Number)?.toInt() ?: 25).coerceIn(16, 30)
    }

    fun effectiveAcMode(): Int {
        if (acMode in 0..4) return acMode
        val parsed = TuyaSign.acModeCode(state["mode"]?.toString().orEmpty())
        return if (parsed >= 0) parsed else 0
    }
}

data class SmartHomeState(
    val configured: Boolean = false,
    val region: String = "sg",
    val accessIdHint: String = "",
    val loading: Boolean = false,
    val devices: List<SmartDevice> = emptyList(),
    val notice: String = "",
    val lastUpdatedMs: Long = 0L
)

data class ImportedTuyaConfig(
    val credentials: TuyaCredentials?,
    val roomByDeviceId: Map<String, String>,
    val localMetadataCount: Int,
    val channelNamesByDeviceId: Map<String, Map<Int, String>> = emptyMap()
)

/**
 * Parses esp32s31's /sdcard/agent/tuya.json format so owners can import board config directly.
 * Secrets are returned separately to be sealed in KeyVault and never stored back in plain JSON.
 */
object TuyaConfigImport {
    fun parse(rawJson: String): ImportedTuyaConfig {
        val cleaned = rawJson.removePrefix("\uFEFF").trim()
        val root = try {
            JSONObject(cleaned)
        } catch (e: Exception) {
            throw IllegalArgumentException("ไฟล์ tuya.json อ่านไม่ได้", e)
        }

        val cloud = root.optJSONObject("cloud")
        val creds = if (cloud != null) {
            val id = cloud.optString("access_id").trim()
            val secret = cloud.optString("access_secret").trim()
            val region = cloud.optString("region", "sg").trim().lowercase().ifEmpty { "sg" }
            val isPlaceholder = id.startsWith("YOUR_", ignoreCase = true) || secret.startsWith("YOUR_", ignoreCase = true)
            if (id.isNotEmpty() && secret.isNotEmpty() && !isPlaceholder && TuyaSign.hostFor(region) != null) {
                TuyaCredentials(id, secret, region)
            } else {
                null
            }
        } else {
            null
        }

        val rooms = LinkedHashMap<String, String>()
        val channelNames = LinkedHashMap<String, Map<Int, String>>()
        val devices = root.optJSONArray("devices")
        var count = 0
        if (devices != null) {
            for (i in 0 until devices.length()) {
                val d = devices.optJSONObject(i) ?: continue
                val id = d.optString("id").trim()
                val room = d.optString("room").trim()
                if (id.isNotEmpty()) {
                    count++
                    if (room.isNotEmpty()) rooms[id] = room
                    val chObj = d.optJSONObject("channels")
                    if (chObj != null) {
                        val map = LinkedHashMap<Int, String>()
                        val keys = chObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val ch = k.toIntOrNull() ?: continue
                            val label = chObj.optString(k).trim()
                            if (ch in 1..8 && label.isNotEmpty()) map[ch] = label
                        }
                        if (map.isNotEmpty()) channelNames[id] = map
                    }
                }
            }
        }
        return ImportedTuyaConfig(creds, rooms, count, channelNames)
    }

    fun inferRoomFromName(name: String): String {
        val candidates = listOf(
            "ห้องนอน", "ห้องนั่งเล่น", "ห้องทำงาน", "ห้องครัว", "ห้องน้ำ",
            "หน้าบ้าน", "หลังบ้าน", "โรงจอดรถ", "ระเบียง", "บันได"
        )
        return candidates.firstOrNull { name.contains(it) } ?: "ทั่วไป"
    }

    fun maskAccessId(id: String): String {
        if (id.length <= 6) return if (id.isEmpty()) "" else "••••"
        return "${id.take(4)}…${id.takeLast(3)}"
    }
}

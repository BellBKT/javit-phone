package com.javit.companion.smarthome

import com.javit.companion.core.agent.Tool
import com.javit.companion.core.settings.BkSettingsStore
import com.javit.companion.security.SecretStore
import com.javit.companion.storage.AtomicFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reactive Smart Home controller shared by Portrait SmartHomeCenter UI and Gemini's smart_home tool.
 * Credentials live ONLY in SecretStore (Android Keystore); only non-secret room metadata is persisted locally.
 */
class SmartHomeController(
    private val vault: SecretStore,
    private val settingsStore: BkSettingsStore,
    private val metaStore: AtomicFileStore,
    private val client: TuyaCloudClient = TuyaCloudClient()
) {
    private val roomHints = LinkedHashMap<String, String>()
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<SmartHomeState> = _state.asStateFlow()

    init {
        loadRoomHints()
    }

    fun configured(): Boolean = currentCredentials() != null

    fun saveCredentials(accessId: String, accessSecret: String, region: String) {
        val id = accessId.trim()
        val secret = accessSecret.trim()
        val reg = region.trim().lowercase().ifEmpty { "sg" }
        vault.put(KEY_ACCESS_ID, id)
        vault.put(KEY_ACCESS_SECRET, secret)
        val settings = settingsStore.load().copy(tuyaRegion = reg)
        settingsStore.save(settings)
        client.invalidateToken()
        _state.value = _state.value.copy(
            configured = id.isNotEmpty() && secret.isNotEmpty(),
            region = reg,
            accessIdHint = TuyaConfigImport.maskAccessId(id),
            notice = if (id.isNotEmpty() && secret.isNotEmpty()) "บันทึก Tuya credentials ลง Keystore แล้ว" else ""
        )
    }

    fun clearCredentials() {
        vault.put(KEY_ACCESS_ID, "")
        vault.put(KEY_ACCESS_SECRET, "")
        client.invalidateToken()
        _state.value = _state.value.copy(
            configured = false,
            accessIdHint = "",
            devices = emptyList(),
            notice = "ลบ Tuya credentials แล้ว"
        )
    }

    /** Imports esp32s31 tuya.json: seals cloud keys into Keystore and keeps only room hints on disk. */
    fun importTuyaJson(rawJson: String): String {
        val parsed = TuyaConfigImport.parse(rawJson)
        parsed.credentials?.let {
            saveCredentials(it.accessId, it.accessSecret, it.region)
        }
        if (parsed.roomByDeviceId.isNotEmpty()) {
            roomHints.putAll(parsed.roomByDeviceId)
            saveRoomHints()
        }
        val msg = buildString {
            append("นำเข้า tuya.json แล้ว")
            if (parsed.credentials != null) append(" · บันทึกกุญแจ Tuya ลง Keystore")
            if (parsed.roomByDeviceId.isNotEmpty()) append(" · ห้อง ${parsed.roomByDeviceId.size} อุปกรณ์")
        }
        _state.value = _state.value.copy(notice = msg)
        return msg
    }

    suspend fun refresh(): Result<List<SmartDevice>> = withContext(Dispatchers.IO) {
        runCatching { refreshBlocking() }
    }

    fun refreshBlocking(): List<SmartDevice> {
        val creds = currentCredentials() ?: throw TuyaException("ยังไม่ได้ตั้งค่า Tuya Access ID / Secret")
        _state.value = _state.value.copy(loading = true, notice = "")
        return try {
            val devices = client.listDevices(creds, roomHints)
            _state.value = _state.value.copy(
                configured = true,
                loading = false,
                devices = devices,
                notice = if (devices.isEmpty()) "ไม่พบอุปกรณ์ในบัญชี Smart Life" else "",
                lastUpdatedMs = System.currentTimeMillis()
            )
            devices
        } catch (e: Exception) {
            _state.value = _state.value.copy(loading = false, notice = e.message ?: "โหลดรายการอุปกรณ์ไม่สำเร็จ")
            throw e
        }
    }

    suspend fun toggleDevice(deviceId: String, channel: Int = 1): Result<Unit> = withContext(Dispatchers.IO) {
        val dev = _state.value.devices.firstOrNull { it.id == deviceId }
            ?: return@withContext Result.failure(TuyaException("ไม่พบอุปกรณ์"))
        setDevicePower(deviceId, !dev.isOn(channel), channel)
    }

    suspend fun setDevicePower(deviceId: String, on: Boolean, channel: Int = 1): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val creds = currentCredentials() ?: throw TuyaException("ยังไม่ได้ตั้งค่า Tuya")
            val dev = _state.value.devices.firstOrNull { it.id == deviceId }
                ?: throw TuyaException("ไม่พบอุปกรณ์")
            if (dev.isAc()) {
                client.sendAc(creds, dev, power = on)
                updateDeviceLocal(dev.copy(hasAcState = true, acPower = if (on) 1 else 0))
            } else {
                client.sendSwitch(creds, dev, on, channel)
                val code = dev.primarySwitchCode(channel)
                val updatedState = dev.state.toMutableMap().apply { if (code.isNotEmpty()) put(code, on) }
                updateDeviceLocal(dev.copy(state = updatedState))
            }
        }.onFailure { e ->
            _state.value = _state.value.copy(notice = e.message ?: "สั่งอุปกรณ์ไม่สำเร็จ")
        }
    }

    suspend fun setBrightness(deviceId: String, pct: Int): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val creds = currentCredentials() ?: throw TuyaException("ยังไม่ได้ตั้งค่า Tuya")
            val dev = _state.value.devices.firstOrNull { it.id == deviceId }
                ?: throw TuyaException("ไม่พบอุปกรณ์")
            client.sendBrightness(creds, dev, pct)
            val bCode = TuyaSign.brightCode(dev.statusCodes)
            val updated = dev.state.toMutableMap().apply {
                val sw = dev.primarySwitchCode(1)
                if (sw.isNotEmpty()) put(sw, true)
                if (bCode.isNotEmpty()) put(bCode, TuyaSign.brightToRaw(pct, bCode == "bright_value_v2"))
            }
            updateDeviceLocal(dev.copy(state = updated))
        }.onFailure { e ->
            _state.value = _state.value.copy(notice = e.message ?: "ปรับความสว่างไม่สำเร็จ")
        }
    }

    suspend fun setAc(
        deviceId: String,
        power: Boolean? = null,
        temp: Int? = null,
        mode: String? = null,
        fan: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val creds = currentCredentials() ?: throw TuyaException("ยังไม่ได้ตั้งค่า Tuya")
            val dev = _state.value.devices.firstOrNull { it.id == deviceId }
                ?: throw TuyaException("ไม่พบอุปกรณ์")
            client.sendAc(creds, dev, power, temp, mode, fan)
            val nextMode = mode?.let { TuyaSign.acModeCode(it) }?.takeIf { it >= 0 } ?: dev.effectiveAcMode()
            val nextFan = fan?.let { TuyaSign.acFanCode(it) }?.takeIf { it >= 0 } ?: dev.acWind
            val nextPower = if (temp != null || mode != null || fan != null) 1 else if (power == false) 0 else 1
            updateDeviceLocal(
                dev.copy(
                    hasAcState = true,
                    acPower = nextPower,
                    acTemp = temp ?: dev.effectiveAcTemp(),
                    acMode = nextMode,
                    acWind = nextFan
                )
            )
        }.onFailure { e ->
            _state.value = _state.value.copy(notice = e.message ?: "สั่งแอร์ไม่สำเร็จ")
        }
    }

    /** Gemini Agent tool mirroring firmware/src/agent/SmartHome.cpp (`smart_home`). */
    fun smartHomeTool(): Tool = Tool(
        name = "smart_home",
        description = "List, read, or control Tuya / Smart Life devices (switches, plugs, lights, brightness/color, AC, IR remotes). " +
            "Call action='list' first if you do not yet know the device name.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "action":{"type":"string","enum":["list","read","set"],"description":"list devices, read one device status, or set/control a device"},
                "name":{"type":"string","description":"Device name or room/device keyword from action=list"},
                "value":{"type":"string","description":"on, off, or toggle (Thai เปิด/ปิด accepted)"},
                "channel":{"type":"integer","description":"Switch channel 1..8, or 0 for all channels"},
                "brightness":{"type":"integer","description":"Light brightness 1..100 percent"},
                "color":{"type":"string","description":"Color name (EN/TH), white temp (warm/neutral/cool/2700K..6500K), or #RRGGBB"},
                "temperature":{"type":"integer","description":"AC target temperature 16..30 C"},
                "mode":{"type":"string","description":"AC mode: cool, heat, auto, fan, dry"},
                "fan":{"type":"string","description":"AC fan speed: auto, low, medium, high"},
                "code":{"type":"string","description":"Raw Tuya DP code for advanced/curtain/IR commands"}
              },
              "required":["action"]
            }"""
        )
    ) { args ->
        runToolBlocking(args)
    }

    internal fun runToolBlocking(args: JSONObject): JSONObject {
        val creds = currentCredentials()
            ?: return JSONObject().put("error", "ยังไม่ได้ตั้งค่า Tuya Cloud ในหน้าตั้งค่าระบบ")
        return try {
            when (args.optString("action").lowercase()) {
                "list" -> {
                    val list = refreshBlocking()
                    JSONObject().put("devices", JSONArray(list.map { deviceSummaryJson(it) }))
                }
                "read" -> {
                    val dev = resolveDevice(creds, args.optString("name"))
                    val updated = client.readDevice(creds, dev)
                    updateDeviceLocal(updated)
                    deviceSummaryJson(updated)
                }
                "set" -> {
                    val dev = resolveDevice(creds, args.optString("name"))
                    val channel = args.optInt("channel", 1)
                    val rawVal = args.optString("value").trim().lowercase()
                    val code = args.optString("code").trim()
                    val hasBright = args.has("brightness") && !args.isNull("brightness")
                    val hasColor = args.optString("color").isNotBlank()
                    val hasAcArgs = (args.has("temperature") && !args.isNull("temperature")) ||
                        args.optString("mode").isNotBlank() || args.optString("fan").isNotBlank()

                    when {
                        code.isNotEmpty() -> {
                            val v: Any = args.opt("value") ?: true
                            client.sendRawCommand(creds, dev, code, v)
                        }
                        dev.isAc() && (hasAcArgs || rawVal.isNotEmpty()) -> {
                            val power = parsePowerWord(rawVal, dev.isOn(1))
                            val temp = if (args.has("temperature") && !args.isNull("temperature")) args.optInt("temperature") else null
                            val mode = args.optString("mode").ifBlank { null }
                            val fan = args.optString("fan").ifBlank { null }
                            client.sendAc(creds, dev, power, temp, mode, fan)
                            val updated = dev.copy(
                                hasAcState = true,
                                acPower = if (hasAcArgs) 1 else if (power == false) 0 else 1,
                                acTemp = temp ?: dev.effectiveAcTemp(),
                                acMode = mode?.let { TuyaSign.acModeCode(it) }?.takeIf { it >= 0 } ?: dev.effectiveAcMode()
                            )
                            updateDeviceLocal(updated)
                        }
                        hasColor -> client.sendColor(creds, dev, args.optString("color"))
                        hasBright -> client.sendBrightness(creds, dev, args.optInt("brightness"))
                        rawVal.isNotEmpty() -> {
                            val targetOn = parsePowerWord(rawVal, dev.isOn(channel))
                                ?: throw TuyaException("value ต้องเป็น on, off หรือ toggle")
                            client.sendSwitch(creds, dev, targetOn, channel)
                            val swCode = dev.primarySwitchCode(channel)
                            val nextState = dev.state.toMutableMap().apply { if (swCode.isNotEmpty()) put(swCode, targetOn) }
                            updateDeviceLocal(dev.copy(state = nextState))
                        }
                        else -> throw TuyaException("ระบุ value (on/off/toggle), brightness, color, หรือ temperature")
                    }
                    JSONObject().put("ok", true).put("name", dev.name)
                }
                else -> JSONObject().put("error", "action ต้องเป็น list, read หรือ set")
            }
        } catch (e: Exception) {
            JSONObject().put("error", e.message ?: "สั่ง Tuya ไม่สำเร็จ")
        }
    }

    private fun resolveDevice(creds: TuyaCredentials, name: String): SmartDevice {
        if (_state.value.devices.isEmpty()) refreshBlocking()
        val list = _state.value.devices
        val key = TuyaSign.normWord(name)
        if (key.isEmpty()) throw TuyaException("กรุณาระบุชื่ออุปกรณ์ Smart Life")
        list.firstOrNull { TuyaSign.normWord(it.name) == key || it.id == name }?.let { return it }
        val partial = list.filter {
            val n = TuyaSign.normWord(it.name)
            val r = TuyaSign.normWord(it.room)
            n.contains(key) || key.contains(n) || (key.length >= 3 && r.contains(key))
        }
        if (partial.size == 1) return partial[0]
        if (partial.size > 1) {
            throw TuyaException("พบหลายอุปกรณ์ตรงกับ '$name': ${partial.joinToString(", ") { it.name }}")
        }
        val allNames = list.joinToString(", ") { it.name }.ifEmpty { "(ไม่มีอุปกรณ์ในบัญชี)" }
        throw TuyaException("ไม่พบอุปกรณ์ชื่อ '$name' — อุปกรณ์ที่มี: $allNames")
    }

    private fun parsePowerWord(word: String, currentlyOn: Boolean): Boolean? = when (word) {
        "on", "true", "1", "เปิด" -> true
        "off", "false", "0", "ปิด" -> false
        "toggle", "สลับ" -> !currentlyOn
        else -> null
    }

    private fun deviceSummaryJson(d: SmartDevice): JSONObject = JSONObject().apply {
        put("id", d.id)
        put("name", d.name)
        put("room", d.room)
        put("type", d.typeLabelTh)
        put("online", d.online)
        if (d.channels > 1) put("channels", d.channels)
        put("can", JSONArray(TuyaSign.capabilities(d.category, d.statusCodes)))
        val st = JSONObject()
        if (d.hasAcState) {
            st.put("power", if (d.acPower == 1) "on" else if (d.acPower == 0) "off" else "unknown")
            if (d.acTemp > 0) st.put("temp", d.acTemp)
            TuyaSign.acModeName(d.acMode).takeIf { it.isNotEmpty() }?.let { st.put("mode", it) }
            TuyaSign.acFanName(d.acWind).takeIf { it.isNotEmpty() }?.let { st.put("fan", it) }
        } else {
            d.state.forEach { (k, v) -> st.put(k, v) }
            d.brightnessPct()?.let { st.put("brightness_pct", it) }
            d.colorTempPct()?.let { st.put("color_temp_pct", it) }
        }
        put("state", st)
    }

    private fun updateDeviceLocal(updated: SmartDevice) {
        val next = _state.value.devices.map { if (it.id == updated.id) updated else it }
        _state.value = _state.value.copy(devices = next, notice = "")
    }

    private fun currentCredentials(): TuyaCredentials? {
        val id = vault.get(KEY_ACCESS_ID)?.trim().orEmpty()
        val secret = vault.get(KEY_ACCESS_SECRET)?.trim().orEmpty()
        if (id.isEmpty() || secret.isEmpty()) return null
        val region = settingsStore.load().tuyaRegion.ifBlank { "sg" }
        return TuyaCredentials(id, secret, region)
    }

    private fun initialState(): SmartHomeState {
        val id = vault.get(KEY_ACCESS_ID)?.trim().orEmpty()
        val secret = vault.get(KEY_ACCESS_SECRET)?.trim().orEmpty()
        val region = settingsStore.load().tuyaRegion.ifBlank { "sg" }
        return SmartHomeState(
            configured = id.isNotEmpty() && secret.isNotEmpty(),
            region = region,
            accessIdHint = TuyaConfigImport.maskAccessId(id)
        )
    }

    private fun loadRoomHints() {
        val raw = metaStore.readText { runCatching { JSONObject(it) }.isSuccess } ?: return
        runCatching {
            val rooms = JSONObject(raw).optJSONObject("rooms") ?: return
            val keys = rooms.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val room = rooms.optString(id).trim()
                if (room.isNotEmpty()) roomHints[id] = room
            }
        }
    }

    private fun saveRoomHints() {
        val rooms = JSONObject()
        roomHints.forEach { (k, v) -> rooms.put(k, v) }
        metaStore.writeText(JSONObject().put("rooms", rooms).toString())
    }

    private companion object {
        const val KEY_ACCESS_ID = "tuya_access_id"
        const val KEY_ACCESS_SECRET = "tuya_access_secret"
    }
}

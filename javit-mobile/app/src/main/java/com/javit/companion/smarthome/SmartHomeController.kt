package com.javit.companion.smarthome

import com.javit.companion.core.agent.Tool
import com.javit.companion.core.log.BkEventLog
import com.javit.companion.core.settings.BkSettingsStore
import com.javit.companion.security.SecretStore
import com.javit.companion.storage.AtomicFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    private val client: TuyaCloudClient = TuyaCloudClient(),
    private val log: BkEventLog? = null
) {
    private val metaLock = Any()
    private val roomHints = LinkedHashMap<String, String>()
    private val channelNameHints = LinkedHashMap<String, MutableMap<Int, String>>()
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<SmartHomeState> = _state.asStateFlow()

    init {
        loadMetadata()
    }

    fun configured(): Boolean = currentCredentials() != null

    fun saveCredentials(accessId: String, accessSecret: String, region: String) {
        val id = accessId.trim()
        val secret = accessSecret.trim()
        val reg = region.trim().lowercase().ifEmpty { "sg" }
        vault.put(KEY_ACCESS_ID, id)
        vault.put(KEY_ACCESS_SECRET, secret)
        settingsStore.update { it.copy(tuyaRegion = reg) }
        client.invalidateToken()
        _state.update {
            it.copy(
                configured = id.isNotEmpty() && secret.isNotEmpty(),
                region = reg,
                accessIdHint = TuyaConfigImport.maskAccessId(id),
                lastUpdatedMs = 0L,
                notice = if (id.isNotEmpty() && secret.isNotEmpty()) "บันทึก Tuya credentials ลง Keystore แล้ว" else ""
            )
        }
    }

    fun clearCredentials() {
        vault.put(KEY_ACCESS_ID, "")
        vault.put(KEY_ACCESS_SECRET, "")
        client.invalidateToken()
        _state.update {
            it.copy(
                configured = false,
                accessIdHint = "",
                devices = emptyList(),
                lastUpdatedMs = 0L,
                notice = "ลบ Tuya credentials แล้ว"
            )
        }
    }

    /** Imports esp32s31 tuya.json: seals cloud keys into Keystore and keeps only room hints on disk. */
    fun importTuyaJson(rawJson: String): String {
        val parsed = TuyaConfigImport.parse(rawJson)
        if (parsed.credentials == null && parsed.roomByDeviceId.isEmpty() && parsed.channelNamesByDeviceId.isEmpty()) {
            throw IllegalArgumentException("ไม่พบกุญแจ Tuya จริงหรือข้อมูลห้องในไฟล์ tuya.json (ตรวจว่าไม่ใช่ไฟล์ตัวอย่าง)")
        }
        parsed.credentials?.let {
            saveCredentials(it.accessId, it.accessSecret, it.region)
        }
        if (parsed.roomByDeviceId.isNotEmpty() || parsed.channelNamesByDeviceId.isNotEmpty()) {
            synchronized(metaLock) {
                roomHints.putAll(parsed.roomByDeviceId)
                parsed.channelNamesByDeviceId.forEach { (devId, map) ->
                    val dst = channelNameHints.getOrPut(devId) { LinkedHashMap() }
                    dst.putAll(map)
                }
                saveMetadataLocked()
            }
        }
        val msg = buildString {
            append("นำเข้า tuya.json แล้ว")
            if (parsed.credentials != null) append(" · บันทึกกุญแจลง Keystore แล้ว (แนะนำลบไฟล์ tuya.json ออกจากเครื่อง)")
            if (parsed.roomByDeviceId.isNotEmpty()) append(" · ห้อง ${parsed.roomByDeviceId.size} อุปกรณ์")
        }
        _state.update { it.copy(notice = msg) }
        return msg
    }

    suspend fun refresh(): Result<List<SmartDevice>> = withContext(Dispatchers.IO) {
        runCatching { refreshBlocking() }
    }

    fun refreshBlocking(): List<SmartDevice> {
        val creds = currentCredentials() ?: throw TuyaException("ยังไม่ได้ตั้งค่า Tuya Access ID / Secret")
        _state.update { it.copy(loading = true, notice = "") }
        val t0 = System.currentTimeMillis()
        return try {
            val (roomsSnapshot, channelsSnapshot) = synchronized(metaLock) {
                LinkedHashMap(roomHints) to channelNameHints.mapValues { LinkedHashMap(it.value) }
            }
            val devices = client.listDevices(creds, roomsSnapshot, channelsSnapshot)
            val dt = System.currentTimeMillis() - t0
            log?.info("TUYA", "Refresh ok (${devices.size} devices)", dt)
            _state.update {
                it.copy(
                    configured = true,
                    loading = false,
                    devices = devices,
                    notice = if (devices.isEmpty()) "ไม่พบอุปกรณ์ในบัญชี Smart Life" else "",
                    lastUpdatedMs = System.currentTimeMillis()
                )
            }
            devices
        } catch (e: Exception) {
            log?.error("TUYA", "Refresh failed: ${e.message}", System.currentTimeMillis() - t0)
            _state.update {
                it.copy(
                    loading = false,
                    lastUpdatedMs = System.currentTimeMillis(),
                    notice = e.message ?: "โหลดรายการอุปกรณ์ไม่สำเร็จ"
                )
            }
            throw e
        }
    }

    fun setChannelNames(deviceId: String, names: Map<Int, String>) {
        val cleaned = LinkedHashMap<Int, String>()
        names.forEach { (ch, raw) ->
            val trimmed = raw.trim()
            if (ch in 1..8 && trimmed.isNotEmpty()) cleaned[ch] = trimmed
        }
        synchronized(metaLock) {
            if (cleaned.isEmpty()) channelNameHints.remove(deviceId)
            else channelNameHints[deviceId] = cleaned
            saveMetadataLocked()
        }
        _state.update { st ->
            st.copy(
                devices = st.devices.map { d ->
                    if (d.id == deviceId) d.copy(channelNames = cleaned.toMap()) else d
                },
                notice = ""
            )
        }
    }

    fun setChannelName(deviceId: String, channel: Int, customName: String) {
        if (channel !in 1..8) return
        val current = synchronized(metaLock) {
            LinkedHashMap(channelNameHints[deviceId].orEmpty())
        }
        val trimmed = customName.trim()
        if (trimmed.isEmpty()) current.remove(channel) else current[channel] = trimmed
        setChannelNames(deviceId, current)
    }

    suspend fun toggleDevice(deviceId: String, channel: Int = 1): Result<Unit> = withContext(Dispatchers.IO) {
        val dev = _state.value.devices.firstOrNull { it.id == deviceId }
            ?: return@withContext Result.failure(TuyaException("ไม่พบอุปกรณ์"))
        setDevicePower(deviceId, !dev.isOn(channel), channel)
    }

    suspend fun setDevicePower(deviceId: String, on: Boolean, channel: Int = 1): Result<Unit> = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val creds = currentCredentials() ?: throw TuyaException("ยังไม่ได้ตั้งค่า Tuya")
            val dev = _state.value.devices.firstOrNull { it.id == deviceId }
                ?: throw TuyaException("ไม่พบอุปกรณ์")
            if (dev.isAc()) {
                client.sendAc(creds, dev, power = on)
                updateDeviceLocal(dev.copy(hasAcState = true, acPower = if (on) 1 else 0))
            } else {
                client.sendSwitch(creds, dev, on, channel)
                updateDeviceLocal(applySwitchStateLocally(dev, on, channel))
            }
            log?.info("TUYA", "${dev.name} ch=$channel -> ${if (on) "ON" else "OFF"}", System.currentTimeMillis() - t0)
            Unit
        }.onFailure { e ->
            log?.error("TUYA", "Power cmd failed ($deviceId ch=$channel): ${e.message}", System.currentTimeMillis() - t0)
            _state.update { it.copy(notice = e.message ?: "สั่งอุปกรณ์ไม่สำเร็จ") }
        }
    }

    suspend fun setBrightness(deviceId: String, pct: Int): Result<Unit> = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val creds = currentCredentials() ?: throw TuyaException("ยังไม่ได้ตั้งค่า Tuya")
            val dev = _state.value.devices.firstOrNull { it.id == deviceId }
                ?: throw TuyaException("ไม่พบอุปกรณ์")
            client.sendBrightness(creds, dev, pct)
            updateDeviceLocal(applyBrightnessLocally(dev, pct))
            log?.info("TUYA", "${dev.name} brightness=$pct%", System.currentTimeMillis() - t0)
            Unit
        }.onFailure { e ->
            log?.error("TUYA", "Brightness failed ($deviceId): ${e.message}", System.currentTimeMillis() - t0)
            _state.update { it.copy(notice = e.message ?: "ปรับความสว่างไม่สำเร็จ") }
        }
    }

    suspend fun setAc(
        deviceId: String,
        power: Boolean? = null,
        temp: Int? = null,
        mode: String? = null,
        fan: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val creds = currentCredentials() ?: throw TuyaException("ยังไม่ได้ตั้งค่า Tuya")
            val dev = _state.value.devices.firstOrNull { it.id == deviceId }
                ?: throw TuyaException("ไม่พบอุปกรณ์")
            client.sendAc(creds, dev, power, temp, mode, fan)
            updateDeviceLocal(applyAcLocally(dev, power, temp, mode, fan))
            log?.info("TUYA", "${dev.name} AC pwr=$power temp=$temp mode=$mode", System.currentTimeMillis() - t0)
            Unit
        }.onFailure { e ->
            log?.error("TUYA", "AC cmd failed ($deviceId): ${e.message}", System.currentTimeMillis() - t0)
            _state.update { it.copy(notice = e.message ?: "สั่งแอร์ไม่สำเร็จ") }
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
                    val (dev, _) = resolveDeviceAndChannel(args.optString("name"), null)
                    val updated = client.readDevice(creds, dev)
                    updateDeviceLocal(updated)
                    deviceSummaryJson(updated)
                }
                "set" -> {
                    val explicitCh = if (args.has("channel") && !args.isNull("channel")) args.optInt("channel") else null
                    val (dev, channel) = resolveDeviceAndChannel(args.optString("name"), explicitCh)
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
                            val nextState = dev.state.toMutableMap().apply { put(code, v) }
                            updateDeviceLocal(dev.copy(state = nextState))
                        }
                        dev.isAc() && (hasAcArgs || rawVal.isNotEmpty()) -> {
                            val power = if (rawVal.isNotEmpty()) {
                                parsePowerWord(rawVal, dev.isOn(1))
                                    ?: throw TuyaException("value ต้องเป็น on, off หรือ toggle")
                            } else {
                                null
                            }
                            val temp = if (args.has("temperature") && !args.isNull("temperature")) args.optInt("temperature") else null
                            val mode = args.optString("mode").ifBlank { null }
                            val fan = args.optString("fan").ifBlank { null }
                            client.sendAc(creds, dev, power, temp, mode, fan)
                            updateDeviceLocal(applyAcLocally(dev, power, temp, mode, fan))
                        }
                        hasColor || hasBright -> {
                            var current = dev
                            if (hasColor) {
                                val color = args.optString("color")
                                client.sendColor(creds, current, color)
                                current = applyColorLocally(current, color)
                            }
                            if (hasBright) {
                                val pct = args.optInt("brightness")
                                client.sendBrightness(creds, current, pct)
                                current = applyBrightnessLocally(current, pct)
                            }
                            updateDeviceLocal(current)
                        }
                        rawVal.isNotEmpty() -> {
                            val targetOn = parsePowerWord(rawVal, dev.isOn(channel))
                                ?: throw TuyaException("value ต้องเป็น on, off หรือ toggle")
                            client.sendSwitch(creds, dev, targetOn, channel)
                            updateDeviceLocal(applySwitchStateLocally(dev, targetOn, channel))
                        }
                        else -> throw TuyaException("ระบุ value (on/off/toggle), brightness, color, หรือ temperature")
                    }
                    JSONObject().apply {
                        put("ok", true)
                        put("name", dev.name)
                        if (dev.channels > 1 && channel in 1..dev.channels) {
                            put("channel", channel)
                            put("channel_name", dev.channelLabel(channel))
                        }
                    }
                }
                else -> JSONObject().put("error", "action ต้องเป็น list, read หรือ set")
            }
        } catch (e: Exception) {
            JSONObject().put("error", e.message ?: "สั่ง Tuya ไม่สำเร็จ")
        }
    }

    private fun applySwitchStateLocally(dev: SmartDevice, on: Boolean, channel: Int): SmartDevice {
        val next = dev.state.toMutableMap()
        if (channel == 0 && dev.channels > 1) {
            for (ch in 1..dev.channels) {
                val code = TuyaSign.switchCode(dev.statusCodes, ch)
                if (code.isNotEmpty()) next[code] = on
            }
        } else {
            val code = dev.primarySwitchCode(channel)
            if (code.isNotEmpty()) next[code] = on
        }
        return dev.copy(state = next)
    }

    private fun applyBrightnessLocally(dev: SmartDevice, pct: Int): SmartDevice {
        val bCode = TuyaSign.brightCode(dev.statusCodes)
        val next = dev.state.toMutableMap().apply {
            val sw = dev.primarySwitchCode(1)
            if (sw.isNotEmpty()) put(sw, true)
            if (bCode.isNotEmpty()) put(bCode, TuyaSign.brightToRaw(pct, bCode == "bright_value_v2"))
        }
        return dev.copy(state = next)
    }

    private fun applyColorLocally(dev: SmartDevice, colorInput: String): SmartDevice {
        val spec = TuyaSign.parseColor(colorInput) ?: return dev
        val next = dev.state.toMutableMap()
        val sw = dev.primarySwitchCode(1)
        if (sw.isNotEmpty()) next[sw] = true
        if (spec.isWhite) {
            val tCode = TuyaSign.tempCode(dev.statusCodes)
            if (next.containsKey("work_mode")) next["work_mode"] = "white"
            if (tCode.isNotEmpty()) next[tCode] = TuyaSign.tempToRaw(spec.tempPct, tCode == "temp_value_v2")
        } else {
            val cCode = TuyaSign.colourCode(dev.statusCodes)
            if (next.containsKey("work_mode")) next["work_mode"] = "colour"
            if (cCode == "colour_data_v2") {
                next[cCode] = JSONObject().put("h", spec.h).put("s", spec.s).put("v", spec.v)
            } else if (cCode.isNotEmpty()) {
                next[cCode] = TuyaSign.colourV1Hex(spec.h, spec.s, spec.v)
            }
        }
        return dev.copy(state = next)
    }

    private fun applyAcLocally(
        dev: SmartDevice,
        power: Boolean?,
        temp: Int?,
        mode: String?,
        fan: String?
    ): SmartDevice {
        val parsedMode = mode?.let { TuyaSign.acModeCode(it) }?.takeIf { it >= 0 }
        var nextMode = parsedMode ?: dev.effectiveAcMode()
        if (temp != null && parsedMode == null && nextMode == 3) nextMode = 0
        val nextFan = fan?.let { TuyaSign.acFanCode(it) }?.takeIf { it >= 0 } ?: dev.acWind
        val nextPower = if (power == false) 0 else 1
        return dev.copy(
            hasAcState = true,
            acPower = nextPower,
            acTemp = temp ?: dev.effectiveAcTemp(),
            acMode = nextMode,
            acWind = nextFan
        )
    }

    private fun resolveDeviceAndChannel(name: String, explicitChannel: Int?): Pair<SmartDevice, Int> {
        if (_state.value.devices.isEmpty()) refreshBlocking()
        val list = _state.value.devices
        val key = TuyaSign.normWord(name)
        if (key.isEmpty()) throw TuyaException("กรุณาระบุชื่ออุปกรณ์ Smart Life")

        // 1. Exact custom channel name match (e.g. "ไฟหน้าบ้าน" on channel 2 of a 3-gang switch)
        if (explicitChannel == null) {
            val exactCh = mutableListOf<Pair<SmartDevice, Int>>()
            for (d in list) {
                for ((ch, label) in d.channelNames) {
                    if (TuyaSign.normWord(label) == key) exactCh += d to ch
                }
            }
            if (exactCh.size == 1) return exactCh[0]
        }

        // 2. Exact device name / ID match
        list.firstOrNull { TuyaSign.normWord(it.name) == key || it.id == name }?.let {
            return it to (explicitChannel ?: 1)
        }

        // 3. Unique partial custom channel name match
        if (explicitChannel == null && key.length >= 2) {
            val partialCh = mutableListOf<Pair<SmartDevice, Int>>()
            for (d in list) {
                for ((ch, label) in d.channelNames) {
                    val nl = TuyaSign.normWord(label)
                    if (nl.isNotEmpty() && (nl.contains(key) || key.contains(nl))) {
                        partialCh += d to ch
                    }
                }
            }
            if (partialCh.size == 1) return partialCh[0]
        }

        // 4. Partial device name / room match
        val partial = list.filter {
            val n = TuyaSign.normWord(it.name)
            val r = TuyaSign.normWord(it.room)
            (n.isNotEmpty() && (n.contains(key) || key.contains(n))) ||
                (key.length >= 3 && r.isNotEmpty() && r.contains(key))
        }
        if (partial.size == 1) return partial[0] to (explicitChannel ?: 1)
        if (partial.size > 1) {
            throw TuyaException("พบหลายอุปกรณ์ตรงกับ '$name': ${partial.joinToString(", ") { it.name }}")
        }
        val allNames = list.flatMap { d ->
            if (d.channels > 1 && d.channelNames.isNotEmpty()) {
                listOf(d.name) + d.channelNames.values
            } else {
                listOf(d.name)
            }
        }.joinToString(", ").ifEmpty { "(ไม่มีอุปกรณ์ในบัญชี)" }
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
        if (d.channels > 1) {
            put("channels", d.channels)
            val chNames = JSONObject()
            for (ch in 1..d.channels.coerceAtMost(8)) {
                chNames.put(ch.toString(), d.channelLabel(ch))
            }
            put("channel_names", chNames)
        }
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
        _state.update { st ->
            st.copy(
                devices = st.devices.map { if (it.id == updated.id) updated else it },
                notice = ""
            )
        }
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

    private fun loadMetadata() {
        val raw = metaStore.readText { runCatching { JSONObject(it) }.isSuccess } ?: return
        runCatching {
            val root = JSONObject(raw)
            synchronized(metaLock) {
                root.optJSONObject("rooms")?.let { rooms ->
                    val keys = rooms.keys()
                    while (keys.hasNext()) {
                        val id = keys.next()
                        val room = rooms.optString(id).trim()
                        if (room.isNotEmpty()) roomHints[id] = room
                    }
                }
                root.optJSONObject("channelNames")?.let { allCh ->
                    val devKeys = allCh.keys()
                    while (devKeys.hasNext()) {
                        val devId = devKeys.next()
                        val devObj = allCh.optJSONObject(devId) ?: continue
                        val map = LinkedHashMap<Int, String>()
                        val chKeys = devObj.keys()
                        while (chKeys.hasNext()) {
                            val k = chKeys.next()
                            val ch = k.toIntOrNull() ?: continue
                            val label = devObj.optString(k).trim()
                            if (ch in 1..8 && label.isNotEmpty()) map[ch] = label
                        }
                        if (map.isNotEmpty()) channelNameHints[devId] = map
                    }
                }
            }
        }
    }

    private fun saveMetadataLocked() {
        val rooms = JSONObject()
        roomHints.forEach { (k, v) -> rooms.put(k, v) }
        val allCh = JSONObject()
        channelNameHints.forEach { (devId, map) ->
            if (map.isNotEmpty()) {
                val devObj = JSONObject()
                map.forEach { (ch, label) -> devObj.put(ch.toString(), label) }
                allCh.put(devId, devObj)
            }
        }
        metaStore.writeText(
            JSONObject()
                .put("rooms", rooms)
                .put("channelNames", allCh)
                .toString()
        )
    }

    private companion object {
        const val KEY_ACCESS_ID = "tuya_access_id"
        const val KEY_ACCESS_SECRET = "tuya_access_secret"
    }
}

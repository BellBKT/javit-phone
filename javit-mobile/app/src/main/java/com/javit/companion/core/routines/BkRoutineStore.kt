package com.javit.companion.core.routines

import com.javit.companion.core.agent.Tool
import com.javit.companion.storage.AtomicFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class RoutineAction(
    val type: String,   // tuya_all_off, tuya_all_on, tuya_switch, ir_preset, night_stand, speak
    val target: String = "",
    val value: String = ""
)

data class BkRoutine(
    val id: String,
    val name: String,
    val voiceTrigger: String = "",
    val scheduleHour: Int = -1,   // -1 = no schedule, 0..23 = daily hour
    val scheduleMinute: Int = 0,
    val scheduleEnabled: Boolean = false,
    val actions: List<RoutineAction> = emptyList()
) {
    fun scheduleLabel(): String = if (scheduleHour in 0..23) {
        String.format(java.util.Locale.US, "%02d:%02d", scheduleHour, scheduleMinute.coerceIn(0, 59))
    } else ""
}

/**
 * D3: Persistent Smart Home Routines / Scenes & Daily Local Schedules (`routines.json`).
 * Executes multi-step actions (Tuya switches, IR Blaster, AMOLED Night Stand, voice announcement).
 */
class BkRoutineStore(
    private val store: AtomicFileStore,
    private val onScheduleRoutine: (BkRoutine) -> Unit = {},
    private val onCancelRoutine: (String) -> Unit = {},
    private val onExecuteRoutine: (BkRoutine) -> String = { "รันรูทีน ${it.name} แล้ว" }
) {
    private val lock = Any()
    private val _routines = MutableStateFlow<List<BkRoutine>>(emptyList())
    val routines: StateFlow<List<BkRoutine>> = _routines.asStateFlow()

    init {
        loadOrSeed()
    }

    fun upsert(routine: BkRoutine): BkRoutine {
        val cleanName = routine.name.trim().take(80)
        require(cleanName.isNotEmpty()) { "ต้องระบุชื่อ Routine" }
        val normalized = routine.copy(
            name = cleanName,
            voiceTrigger = routine.voiceTrigger.trim().take(80),
            scheduleHour = if (routine.scheduleHour in 0..23) routine.scheduleHour else -1,
            scheduleMinute = routine.scheduleMinute.coerceIn(0, 59)
        )
        return synchronized(lock) {
            val current = _routines.value.toMutableList()
            val idx = current.indexOfFirst { it.id == normalized.id }
            if (idx >= 0) current[idx] = normalized else current += normalized
            val updated = current.take(40)
            _routines.value = updated
            saveLocked(updated)
            if (normalized.scheduleEnabled && normalized.scheduleHour in 0..23) {
                onScheduleRoutine(normalized)
            } else {
                onCancelRoutine(normalized.id)
            }
            normalized
        }
    }

    fun setScheduleEnabled(id: String, enabled: Boolean): Boolean = synchronized(lock) {
        var found: BkRoutine? = null
        val updated = _routines.value.map { r ->
            if (r.id == id) {
                val next = r.copy(scheduleEnabled = enabled && r.scheduleHour in 0..23)
                found = next
                next
            } else r
        }
        val target = found ?: return false
        _routines.value = updated
        saveLocked(updated)
        if (target.scheduleEnabled) onScheduleRoutine(target) else onCancelRoutine(target.id)
        true
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val before = _routines.value.size
        val updated = _routines.value.filterNot { it.id == id }
        if (updated.size == before) return false
        onCancelRoutine(id)
        _routines.value = updated
        saveLocked(updated)
        true
    }

    fun findByNameOrTrigger(query: String): BkRoutine? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        val list = _routines.value
        return list.firstOrNull {
            it.id.equals(q, ignoreCase = true) ||
                it.name.equals(q, ignoreCase = true) ||
                (it.voiceTrigger.isNotEmpty() && it.voiceTrigger.equals(q, ignoreCase = true))
        } ?: list.firstOrNull {
            it.name.lowercase().contains(q) ||
                q.contains(it.name.lowercase()) ||
                (it.voiceTrigger.isNotEmpty() && (it.voiceTrigger.lowercase().contains(q) || q.contains(it.voiceTrigger.lowercase())))
        }
    }

    fun runById(id: String): String {
        val r = _routines.value.firstOrNull { it.id == id } ?: return "ไม่พบ Routine ($id)"
        return onExecuteRoutine(r)
    }

    fun rescheduleAllEnabled() {
        _routines.value.filter { it.scheduleEnabled && it.scheduleHour in 0..23 }.forEach {
            onScheduleRoutine(it)
        }
    }

    fun tools(): List<Tool> = listOf(runRoutineTool(), manageRoutineTool())

    fun runRoutineTool(): Tool = Tool(
        name = "run_routine",
        description = "Execute a saved Smart Home Routine / Scene (e.g. 'เข้านอน' / 'goodnight', 'กลับบ้าน', 'ออกจากบ้าน'). " +
            "Can combine turning off/on Tuya lights, IR remote commands, and entering AMOLED Night Stand mode.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "name":{"type":"string","description":"Routine name or trigger phrase, e.g. 'เข้านอน', 'กลับบ้าน', 'goodnight'"}
              },
              "required":["name"]
            }"""
        )
    ) { args ->
        val name = args.optString("name").trim()
        val found = findByNameOrTrigger(name)
        if (found == null) {
            JSONObject()
                .put("error", "ไม่พบ Routine '$name'")
                .put("available", JSONArray(_routines.value.map { it.name }))
        } else {
            val summary = onExecuteRoutine(found)
            JSONObject().put("ok", true).put("routine", found.name).put("result", summary)
        }
    }

    fun manageRoutineTool(): Tool = Tool(
        name = "manage_routine",
        description = "List, create, or schedule daily Smart Home Routines (e.g. turn on porch light every day at 18:30).",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "action":{"type":"string","enum":["list","create","delete"],"description":"list, create, or delete routine"},
                "name":{"type":"string","description":"Routine name"},
                "device_name":{"type":"string","description":"Optional Tuya switch/channel name for create, or 'all'"},
                "power":{"type":"string","enum":["on","off"],"description":"Turn switch on or off"},
                "night_stand":{"type":"boolean","description":"Enter AMOLED Night Stand mode as part of routine"},
                "hour":{"type":"integer","description":"Daily schedule hour 0..23 (optional)"},
                "minute":{"type":"integer","description":"Daily schedule minute 0..59 (optional)"}
              },
              "required":["action"]
            }"""
        )
    ) { args ->
        when (args.optString("action").lowercase()) {
            "list" -> {
                val arr = JSONArray()
                _routines.value.forEach { r ->
                    arr.put(
                        JSONObject()
                            .put("id", r.id)
                            .put("name", r.name)
                            .put("schedule", r.scheduleLabel())
                            .put("schedule_enabled", r.scheduleEnabled)
                            .put("steps", r.actions.size)
                    )
                }
                JSONObject().put("routines", arr).put("count", arr.length())
            }
            "create" -> {
                val name = args.optString("name").trim()
                if (name.isEmpty()) return@Tool JSONObject().put("error", "ต้องระบุชื่อ Routine")
                val actions = mutableListOf<RoutineAction>()
                val dev = args.optString("device_name").trim()
                val pwr = args.optString("power").trim().lowercase()
                if (dev.equals("all", ignoreCase = true) && pwr == "off") {
                    actions += RoutineAction("tuya_all_off")
                } else if (dev.equals("all", ignoreCase = true) && pwr == "on") {
                    actions += RoutineAction("tuya_all_on")
                } else if (dev.isNotEmpty() && pwr.isNotEmpty()) {
                    actions += RoutineAction("tuya_switch", target = dev, value = pwr)
                }
                if (args.optBoolean("night_stand", false)) {
                    actions += RoutineAction("night_stand", value = "on")
                }
                val h = if (args.has("hour") && !args.isNull("hour")) args.optInt("hour", -1) else -1
                val m = args.optInt("minute", 0)
                val item = upsert(
                    BkRoutine(
                        id = "rt_${System.currentTimeMillis()}",
                        name = name,
                        voiceTrigger = name,
                        scheduleHour = h,
                        scheduleMinute = m,
                        scheduleEnabled = h in 0..23,
                        actions = actions
                    )
                )
                JSONObject()
                    .put("ok", true)
                    .put("id", item.id)
                    .put("name", item.name)
                    .put("schedule", item.scheduleLabel())
            }
            "delete" -> {
                val found = findByNameOrTrigger(args.optString("name"))
                if (found == null) JSONObject().put("error", "ไม่พบ Routine ที่ต้องการลบ")
                else JSONObject().put("ok", delete(found.id)).put("deleted", found.name)
            }
            else -> JSONObject().put("error", "action ต้องเป็น list, create หรือ delete")
        }
    }

    private fun loadOrSeed() {
        synchronized(lock) {
            val raw = store.readText { runCatching { JSONArray(it) }.isSuccess }
            if (raw != null) {
                runCatching {
                    val arr = JSONArray(raw)
                    val list = mutableListOf<BkRoutine>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val acts = mutableListOf<RoutineAction>()
                        val aArr = o.optJSONArray("actions")
                        if (aArr != null) {
                            for (j in 0 until aArr.length()) {
                                val ao = aArr.optJSONObject(j) ?: continue
                                acts += RoutineAction(
                                    type = ao.optString("type"),
                                    target = ao.optString("target"),
                                    value = ao.optString("value")
                                )
                            }
                        }
                        val name = o.optString("name").trim()
                        if (name.isNotEmpty()) {
                            list += BkRoutine(
                                id = o.optString("id", "rt_$i"),
                                name = name,
                                voiceTrigger = o.optString("voiceTrigger"),
                                scheduleHour = o.optInt("scheduleHour", -1),
                                scheduleMinute = o.optInt("scheduleMinute", 0),
                                scheduleEnabled = o.optBoolean("scheduleEnabled", false),
                                actions = acts
                            )
                        }
                    }
                    if (list.isNotEmpty()) {
                        _routines.value = list
                        return
                    }
                }
            }
            val defaults = defaultRoutines()
            _routines.value = defaults
            saveLocked(defaults)
        }
    }

    private fun saveLocked(list: List<BkRoutine>) {
        val arr = JSONArray()
        list.forEach { r ->
            val acts = JSONArray()
            r.actions.forEach { a ->
                acts.put(JSONObject().put("type", a.type).put("target", a.target).put("value", a.value))
            }
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("voiceTrigger", r.voiceTrigger)
                    .put("scheduleHour", r.scheduleHour)
                    .put("scheduleMinute", r.scheduleMinute)
                    .put("scheduleEnabled", r.scheduleEnabled)
                    .put("actions", acts)
            )
        }
        store.writeText(arr.toString())
    }

    companion object {
        fun defaultRoutines(): List<BkRoutine> = listOf(
            BkRoutine(
                id = "rt_goodnight",
                name = "เข้านอน",
                voiceTrigger = "จะนอนแล้ว",
                scheduleHour = 23,
                scheduleMinute = 0,
                scheduleEnabled = false,
                actions = listOf(
                    RoutineAction("tuya_all_off"),
                    RoutineAction("night_stand", value = "on")
                )
            ),
            BkRoutine(
                id = "rt_arrive_home",
                name = "กลับบ้าน",
                voiceTrigger = "กลับมาแล้ว",
                scheduleHour = 18,
                scheduleMinute = 30,
                scheduleEnabled = false,
                actions = listOf(
                    RoutineAction("tuya_all_on"),
                    RoutineAction("night_stand", value = "off")
                )
            ),
            BkRoutine(
                id = "rt_leave_home",
                name = "ออกจากบ้าน",
                voiceTrigger = "ออกนอกบ้าน",
                scheduleHour = -1,
                scheduleMinute = 0,
                scheduleEnabled = false,
                actions = listOf(
                    RoutineAction("tuya_all_off")
                )
            )
        )
    }
}

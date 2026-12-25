package com.javit.companion.core.tasks

import com.javit.companion.core.agent.Tool
import com.javit.companion.storage.AtomicFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BkTaskItem(
    val id: String,
    val title: String,
    val dueAtMs: Long = 0L, // 0 = task without alarm; >0 = timed reminder
    val done: Boolean = false,
    val createdMs: Long = System.currentTimeMillis()
)

/**
 * Persistent Tasks & Reminders store (`tasks.json` via AtomicFileStore) + alarm hook.
 */
class BkTasksStore(
    private val store: AtomicFileStore,
    private val onScheduleAlarm: (BkTaskItem) -> Unit = {},
    private val onCancelAlarm: (String) -> Unit = {}
) {
    private val lock = Any()
    private val _tasks = MutableStateFlow<List<BkTaskItem>>(emptyList())
    val tasks: StateFlow<List<BkTaskItem>> = _tasks.asStateFlow()

    init {
        load()
    }

    fun addTask(title: String, dueAtMs: Long = 0L): BkTaskItem {
        val clean = title.trim().take(200)
        require(clean.isNotEmpty()) { "ต้องระบุชื่องานหรือข้อความแจ้งเตือน" }
        return synchronized(lock) {
            val item = BkTaskItem(
                id = "t_${System.currentTimeMillis()}_${_tasks.value.size}",
                title = clean,
                dueAtMs = dueAtMs
            )
            val updated = (_tasks.value + item).takeLast(200)
            _tasks.value = updated
            saveLocked(updated)
            if (dueAtMs > System.currentTimeMillis()) onScheduleAlarm(item)
            item
        }
    }

    fun toggleDone(id: String): Boolean = synchronized(lock) {
        var found = false
        val updated = _tasks.value.map {
            if (it.id == id) {
                found = true
                val next = it.copy(done = !it.done)
                if (next.done) onCancelAlarm(id)
                next
            } else it
        }
        if (found) {
            _tasks.value = updated
            saveLocked(updated)
        }
        found
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val before = _tasks.value.size
        val updated = _tasks.value.filterNot { it.id == id }
        if (updated.size == before) return false
        onCancelAlarm(id)
        _tasks.value = updated
        saveLocked(updated)
        true
    }

    fun tools(): List<Tool> = listOf(addTaskTool(), setReminderTool(), listTasksTool())

    fun addTaskTool(): Tool = Tool(
        name = "add_task",
        description = "Add a to-do task to BK's task list.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "title":{"type":"string","description":"Task description"}
              },
              "required":["title"]
            }"""
        )
    ) { args ->
        val title = args.optString("title").trim()
        if (title.isEmpty()) JSONObject().put("error", "ต้องระบุชื่องาน")
        else {
            val t = addTask(title, 0L)
            JSONObject().put("ok", true).put("id", t.id).put("title", t.title)
        }
    }

    fun setReminderTool(): Tool = Tool(
        name = "set_reminder",
        description = "Set a timed reminder or countdown timer that alerts the user with Android AlarmManager.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "title":{"type":"string","description":"What to remind the user about"},
                "in_minutes":{"type":"number","description":"Minutes from now (e.g. 5, 15, 60)"}
              },
              "required":["title","in_minutes"]
            }"""
        )
    ) { args ->
        val title = args.optString("title").trim()
        val mins = args.optDouble("in_minutes", 0.0)
        if (title.isEmpty() || mins <= 0.0) {
            JSONObject().put("error", "ต้องระบุข้อความเตือนและจำนวนนาทีมากกว่า 0")
        } else {
            val due = System.currentTimeMillis() + (mins * 60_000.0).toLong()
            val item = addTask(title, due)
            val fmt = SimpleDateFormat("HH:mm", Locale.US).format(Date(due))
            JSONObject().put("ok", true).put("id", item.id).put("title", item.title).put("due_time", fmt)
        }
    }

    fun listTasksTool(): Tool = Tool(
        name = "list_tasks",
        description = "List all pending tasks and upcoming reminders saved in BK.",
        parameters = JSONObject("""{"type":"object","properties":{}}""")
    ) { _ ->
        val arr = JSONArray()
        _tasks.value.filter { !it.done }.forEach { t ->
            val o = JSONObject().put("id", t.id).put("title", t.title)
            if (t.dueAtMs > 0L) {
                o.put("due_time", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(t.dueAtMs)))
            }
            arr.put(o)
        }
        JSONObject().put("tasks", arr).put("count", arr.length())
    }

    private fun load() {
        synchronized(lock) {
            val raw = store.readText { runCatching { JSONArray(it) }.isSuccess } ?: return
            runCatching {
                val arr = JSONArray(raw)
                val list = mutableListOf<BkTaskItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title").trim()
                    if (title.isNotEmpty()) {
                        list += BkTaskItem(
                            id = o.optString("id", "t_$i"),
                            title = title,
                            dueAtMs = o.optLong("dueAtMs", 0L),
                            done = o.optBoolean("done", false),
                            createdMs = o.optLong("createdMs", 0L)
                        )
                    }
                }
                _tasks.value = list
            }
        }
    }

    private fun saveLocked(list: List<BkTaskItem>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("title", t.title)
                    .put("dueAtMs", t.dueAtMs)
                    .put("done", t.done)
                    .put("createdMs", t.createdMs)
            )
        }
        store.writeText(arr.toString())
    }
}

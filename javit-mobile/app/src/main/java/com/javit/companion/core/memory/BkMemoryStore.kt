package com.javit.companion.core.memory

import com.javit.companion.core.agent.Tool
import com.javit.companion.storage.AtomicFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ln

data class MemoryItem(
    val id: String,
    val text: String,
    val category: String = "fact", // fact, preference, person, place, note
    val importance: Int = 3,       // 1..5
    val createdMs: Long = System.currentTimeMillis()
)

/**
 * Persistent Long-Term Memory (`ltm.jsonl` via AtomicFileStore) with Thai-capable BM25 retrieval.
 * Mirrors esp32s31's MemoryStore + BM25 search so BK remembers facts across restarts.
 */
class BkMemoryStore(private val store: AtomicFileStore) {
    private val lock = Any()
    private val _items = MutableStateFlow<List<MemoryItem>>(emptyList())
    val items: StateFlow<List<MemoryItem>> = _items.asStateFlow()

    init {
        load()
    }

    fun add(text: String, category: String = "fact", importance: Int = 3): MemoryItem {
        val clean = text.trim().take(320)
        require(clean.isNotEmpty()) { "ข้อความความจำว่างเปล่า" }
        val cat = category.trim().lowercase().ifEmpty { "fact" }
        val imp = importance.coerceIn(1, 5)
        return synchronized(lock) {
            // Avoid exact duplicates
            val existing = _items.value.firstOrNull { it.text.equals(clean, ignoreCase = true) }
            if (existing != null) return existing
            val item = MemoryItem(
                id = "m_${System.currentTimeMillis()}_${_items.value.size}",
                text = clean,
                category = cat,
                importance = imp
            )
            val updated = (_items.value + item).takeLast(500)
            _items.value = updated
            saveLocked(updated)
            item
        }
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val before = _items.value.size
        val updated = _items.value.filterNot { it.id == id }
        if (updated.size == before) return false
        _items.value = updated
        saveLocked(updated)
        true
    }

    fun clear() = synchronized(lock) {
        _items.value = emptyList()
        store.deleteAll()
    }

    /** BM25 search supporting Thai (character 2-grams + 3-grams) and English/numeric words. */
    fun search(query: String, limit: Int = 6): List<MemoryItem> = synchronized(lock) {
        val docs = _items.value
        if (docs.isEmpty()) return emptyList()
        val qTokens = tokenize(query)
        if (qTokens.isEmpty()) return docs.sortedByDescending { it.importance * 10_000L + it.createdMs / 100_000L }.take(limit)

        val tokenizedDocs = docs.map { tokenize("${it.category} ${it.text}") }
        val avgLen = tokenizedDocs.map { it.size }.average().coerceAtLeast(1.0)
        val n = docs.size.toDouble()
        val k1 = 1.5
        val b = 0.75

        val df = HashMap<String, Int>()
        for (toks in tokenizedDocs) {
            for (t in toks.toSet()) df[t] = (df[t] ?: 0) + 1
        }

        val scored = docs.indices.mapNotNull { idx ->
            val toks = tokenizedDocs[idx]
            if (toks.isEmpty()) return@mapNotNull null
            val tf = HashMap<String, Int>()
            for (t in toks) tf[t] = (tf[t] ?: 0) + 1
            var score = 0.0
            for (qt in qTokens) {
                val f = tf[qt] ?: continue
                val d = df[qt] ?: 0
                val idf = ln((n - d + 0.5) / (d + 0.5) + 1.0)
                val norm = f * (k1 + 1.0) / (f + k1 * (1.0 - b + b * (toks.size / avgLen)))
                score += idf * norm
            }
            if (score > 0.0) docs[idx] to (score + docs[idx].importance * 0.08) else null
        }
        scored.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    fun buildCorePromptSummary(maxChars: Int = 900): String = synchronized(lock) {
        val sorted = _items.value.sortedWith(compareByDescending<MemoryItem> { it.importance }.thenByDescending { it.createdMs })
        val sb = StringBuilder()
        for (m in sorted) {
            val line = "- [${m.category}] ${m.text}\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        sb.toString().trim()
    }

    fun tools(): List<Tool> = listOf(saveMemoryTool(), recallMemoryTool())

    fun saveMemoryTool(): Tool = Tool(
        name = "save_memory",
        description = "Save an important long-term fact, preference, name, or note about the user so BK remembers it across future sessions.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "text":{"type":"string","description":"Concise fact or preference to remember"},
                "category":{"type":"string","enum":["fact","preference","person","place","note"],"description":"Memory category"},
                "importance":{"type":"integer","description":"Importance 1..5 (default 3)"}
              },
              "required":["text"]
            }"""
        )
    ) { args ->
        val text = args.optString("text").trim()
        if (text.isEmpty()) JSONObject().put("error", "ต้องระบุข้อความที่จะจำ")
        else {
            val item = add(text, args.optString("category", "fact"), args.optInt("importance", 3))
            JSONObject().put("ok", true).put("id", item.id).put("saved", item.text)
        }
    }

    fun recallMemoryTool(): Tool = Tool(
        name = "recall_memory",
        description = "Search BK's long-term memory (BM25 Thai+EN) for saved facts, preferences, or notes about the user.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "query":{"type":"string","description":"Keywords or topic to search in memory"}
              },
              "required":["query"]
            }"""
        )
    ) { args ->
        val hits = search(args.optString("query"), limit = 6)
        val arr = JSONArray()
        hits.forEach { m ->
            arr.put(JSONObject().put("id", m.id).put("category", m.category).put("text", m.text))
        }
        JSONObject().put("memories", arr).put("count", hits.size)
    }

    private fun load() {
        synchronized(lock) {
            val raw = store.readText { text ->
                text.lines().filter { it.isNotBlank() }.all { runCatching { JSONObject(it) }.isSuccess }
            } ?: return
            val list = mutableListOf<MemoryItem>()
            raw.lines().filter { it.isNotBlank() }.forEach { line ->
                runCatching {
                    val o = JSONObject(line)
                    val text = o.optString("text").trim()
                    if (text.isNotEmpty()) {
                        list += MemoryItem(
                            id = o.optString("id", "m_${list.size}"),
                            text = text,
                            category = o.optString("category", "fact"),
                            importance = o.optInt("importance", 3).coerceIn(1, 5),
                            createdMs = o.optLong("createdMs", 0L)
                        )
                    }
                }
            }
            _items.value = list
        }
    }

    private fun saveLocked(list: List<MemoryItem>) {
        val content = list.joinToString("\n") { m ->
            JSONObject()
                .put("id", m.id)
                .put("text", m.text)
                .put("category", m.category)
                .put("importance", m.importance)
                .put("createdMs", m.createdMs)
                .toString()
        }
        store.writeText(content)
    }

    companion object {
        private val wordRegex = Regex("[a-z0-9]+")
        private val thaiRunRegex = Regex("[\\u0E00-\\u0E7F]+")

        /** Produces Latin/digit words + Thai 2-gram & 3-gram tokens so unspaced Thai retrieves accurately. */
        fun tokenize(input: String): List<String> {
            val low = input.lowercase().trim()
            if (low.isEmpty()) return emptyList()
            val out = ArrayList<String>()
            wordRegex.findAll(low).forEach { out += it.value }
            thaiRunRegex.findAll(low).forEach { m ->
                val run = m.value
                if (run.length <= 2) {
                    out += run
                } else {
                    for (i in 0..run.length - 2) out += run.substring(i, i + 2)
                    if (run.length >= 3) {
                        for (i in 0..run.length - 3) out += run.substring(i, i + 3)
                    }
                }
            }
            return out
        }
    }
}

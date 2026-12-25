package com.javit.companion.data.local

import android.content.Context
import com.javit.companion.data.model.ChatMessage
import com.javit.companion.storage.AtomicFileStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * เก็บประวัติสนทนาไว้ในเครื่อง (รูปแบบ [{r,x,t}] เดิม) ผ่าน AtomicFileStore (.tmp/.bak)
 * เพื่อป้องกันไฟล์เสียหายตอนแบตหมดหรือระบบปิดแอป
 */
class ChatHistoryStore(context: Context) {
    private val store = AtomicFileStore(File(context.filesDir, "chat_history.json"))
    private val maxStored = 250

    fun load(): List<ChatMessage> {
        val raw = store.readText { runCatching { JSONArray(it) }.isSuccess } ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<ChatMessage>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val roleStr = o.optString("r", "a")
                out.add(
                    ChatMessage(
                        role = if (roleStr.startsWith("u")) 'u' else 'a',
                        text = o.optString("x", ""),
                        timestampSec = o.optLong("t", 0L),
                        isHistory = true
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(messages: List<ChatMessage>) {
        try {
            val trimmed = if (messages.size > maxStored) messages.takeLast(maxStored) else messages
            val arr = JSONArray()
            for (m in trimmed) {
                arr.put(JSONObject().apply {
                    put("r", m.role.toString())
                    put("x", m.text)
                    put("t", m.timestampSec)
                })
            }
            store.writeText(arr.toString())
        } catch (_: Exception) {}
    }

    fun clear() {
        store.deleteAll()
    }
}

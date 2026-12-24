package com.javit.companion.data.local

import android.content.Context
import com.javit.companion.data.model.ChatMessage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * เก็บประวัติสนทนาไว้ในเครื่อง (Phase 5) เพื่อให้เปิดแอปดูย้อนหลังได้แม้ยังไม่ต่อบอร์ด
 * และช่วยกรองข้อความซ้ำเมื่อซิงก์ประวัติจาก EpisodicLog ของ ESP32
 */
class ChatHistoryStore(context: Context) {
    private val file = File(context.filesDir, "chat_history.json")
    private val maxStored = 250

    fun load(): List<ChatMessage> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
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
            file.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun clear() {
        try { if (file.exists()) file.delete() } catch (_: Exception) {}
    }
}

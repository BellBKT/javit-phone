package com.javit.companion.data.local

import com.javit.companion.data.model.ChatMessage
import org.json.JSONArray

/** Merges a backed-up chat_history.json into [current]. Throws on a bad file, leaving [current] untouched. */
fun mergeHistory(current: List<ChatMessage>, json: String): List<ChatMessage> {
    val arr = JSONArray(json.removePrefix("\uFEFF"))
    val incoming = (0 until arr.length()).map {
        val o = arr.getJSONObject(it)
        ChatMessage(
            role = if (o.getString("r").startsWith("u")) 'u' else 'a',
            text = o.getString("x"),
            timestampSec = o.optLong("t", 0L),
            isHistory = true
        )
    }
    return (current + incoming)
        .distinctBy { Triple(it.role, it.text, it.timestampSec) }
        .sortedBy { it.timestampSec }
        .takeLast(250)
}

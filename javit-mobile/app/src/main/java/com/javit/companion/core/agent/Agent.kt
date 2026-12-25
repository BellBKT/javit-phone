package com.javit.companion.core.agent

import com.javit.companion.core.ai.GeminiClient
import com.javit.companion.core.ai.GeminiException
import org.json.JSONArray
import org.json.JSONObject

class Tool(
    val name: String,
    val description: String,
    val parameters: JSONObject,
    val run: (JSONObject) -> JSONObject
)

/** role 'u' = user, anything else = assistant */
class Turn(val role: Char, val text: String)

class Agent(
    private val client: GeminiClient,
    tools: List<Tool>,
    private val systemPrompt: () -> String,
    private val maxRounds: Int = 5
) {
    private val tools = tools.associateBy { it.name }

    /** Blocking; call off the main thread. The last turn must be the user's. */
    fun reply(apiKey: String, history: List<Turn>): String {
        val contents = toContents(history)
        val request = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt()))))
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject().put(
                    "thinkingConfig",
                    JSONObject().put("thinkingLevel", "minimal")
                )
            )
        if (tools.isNotEmpty()) {
            val decls = JSONArray()
            tools.values.forEach {
                decls.put(JSONObject().put("name", it.name).put("description", it.description).put("parameters", it.parameters))
            }
            request.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
        }

        var model: String? = null
        repeat(maxRounds) {
            val (content, used) = client.generate(apiKey, request, model)
            model = used // thought signatures belong to one model: stay on it for the whole turn
            val parts = content.getJSONArray("parts")
            val calls = (0 until parts.length()).mapNotNull { parts.getJSONObject(it).optJSONObject("functionCall") }
            if (calls.isEmpty()) {
                val text = (0 until parts.length()).map { parts.getJSONObject(it) }
                    .filter { !it.optBoolean("thought") }
                    .joinToString("") { it.optString("text") }
                    .trim()
                if (text.isEmpty()) throw GeminiException("Gemini ตอบว่างเปล่า")
                return text
            }
            contents.put(content.put("role", "model"))
            val responses = JSONArray()
            for (call in calls) {
                val response = JSONObject().put("name", call.optString("name")).put("response", execute(call))
                if (call.has("id")) response.put("id", call.getString("id"))
                responses.put(JSONObject().put("functionResponse", response))
            }
            contents.put(JSONObject().put("role", "user").put("parts", responses))
        }
        throw GeminiException("เรียก tool เกิน $maxRounds รอบ")
    }

    private fun execute(call: JSONObject): JSONObject {
        val tool = tools[call.optString("name")] ?: return JSONObject().put("error", "unknown tool")
        return try {
            tool.run(call.optJSONObject("args") ?: JSONObject())
        } catch (e: Exception) {
            JSONObject().put("error", e.message ?: "tool failed")
        }
    }

    /** Gemini wants a list that starts with the user; consecutive turns of one side are merged. */
    private fun toContents(history: List<Turn>): JSONArray {
        val out = JSONArray()
        var lastRole = ""
        for (turn in history.takeLast(20).dropWhile { it.role != 'u' }) {
            val role = if (turn.role == 'u') "user" else "model"
            val part = JSONObject().put("text", turn.text)
            if (role == lastRole) {
                out.getJSONObject(out.length() - 1).getJSONArray("parts").put(part)
            } else {
                out.put(JSONObject().put("role", role).put("parts", JSONArray().put(part)))
                lastRole = role
            }
        }
        return out
    }
}

package com.javit.companion.core.agent

import com.javit.companion.core.ai.GeminiClient
import com.javit.companion.core.ai.GeminiException
import com.javit.companion.core.log.BkEventLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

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
    private val maxRounds: Int = 5,
    private val preferredModelProvider: () -> String? = { null },
    private val log: BkEventLog? = null
) {
    private val tools = tools.associateBy { it.name }

    /** Blocking; call off the main thread. The last turn must be the user's. */
    fun reply(apiKey: String, history: List<Turn>): String {
        val contents = toContents(history)
        return runLoop(apiKey, contents)
    }

    /**
     * Native multimodal audio turn: sends 16 kHz mono WAV directly to Gemini `generateContent`
     * with full function-calling support (zero SpeechRecognizer cutoff / zero beep).
     * When [requireWakeWord] is true, returns empty string if the audio was only ambient TV/chatter
     * not directed at BK.
     */
    fun replyAudio(
        apiKey: String,
        history: List<Turn>,
        wavBytes: ByteArray,
        requireWakeWord: Boolean
    ): String {
        val contents = toContents(history)
        val b64 = Base64.getEncoder().encodeToString(wavBytes)
        val audioPart = JSONObject().put(
            "inlineData",
            JSONObject()
                .put("mimeType", "audio/wav")
                .put("data", b64)
        )
        val instruction = if (requireWakeWord) {
            "ฟังเสียงพูดของผู้ใช้ในไฟล์เสียงนี้: ถ้าเสียงเป็นแค่เสียงทีวีหรือคุยกันเองที่ไม่ได้เรียก \"บีเค / BK / จาวิส / Jarvis\" " +
                "และไม่ได้สั่งงานผู้ช่วย ให้ตอบกลับเพียงคำว่า [SILENT] เท่านั้น ห้ามตอบอย่างอื่น " +
                "แต่ถ้าผู้ใช้เรียก BK/บีเค/จาวิส หรือสั่งงาน/ถามคำถามอย่างชัดเจน ให้ดำเนินการเรียก tool ที่จำเป็นแล้วตอบเป็นภาษาไทยสั้นกระชับทันที"
        } else {
            "ฟังเสียงพูดของผู้ใช้ในไฟล์เสียงนี้แล้วตอบหรือเรียก tool ที่เกี่ยวข้องทันทีอย่างกระชับเป็นภาษาไทย " +
                "ถ้าไม่มีคำพูดที่ชัดเจนในเสียงเลยให้ตอบเพียง [SILENT]"
        }
        val userTurn = JSONObject()
            .put("role", "user")
            .put("parts", JSONArray().put(audioPart).put(JSONObject().put("text", instruction)))
        contents.put(userTurn)

        val raw = runLoop(apiKey, contents)
        return if (raw.contains("[SILENT]", ignoreCase = true)) "" else raw
    }

    private fun runLoop(apiKey: String, contents: JSONArray): String {
        val t0 = System.currentTimeMillis()
        val request = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt()))))
            .put("contents", contents)
        if (tools.isNotEmpty()) {
            val decls = JSONArray()
            tools.values.forEach {
                decls.put(JSONObject().put("name", it.name).put("description", it.description).put("parameters", it.parameters))
            }
            request.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
        }

        val preferred = preferredModelProvider()
        val calledTools = mutableListOf<String>()
        var model: String? = null
        try {
            repeat(maxRounds) {
                val (content, used) = client.generate(apiKey, request, pinnedModel = model, preferredModel = preferred)
                model = used // thought signatures belong to one model: stay on it for the whole turn
                val parts = content.getJSONArray("parts")
                val calls = (0 until parts.length()).mapNotNull { parts.getJSONObject(it).optJSONObject("functionCall") }
                if (calls.isEmpty()) {
                    val text = (0 until parts.length()).map { parts.getJSONObject(it) }
                        .filter { !it.optBoolean("thought") }
                        .joinToString("") { it.optString("text") }
                        .trim()
                    if (text.isEmpty()) throw GeminiException("Gemini ตอบว่างเปล่า")
                    val toolInfo = if (calledTools.isEmpty()) "" else " tools=${calledTools.joinToString(",")}"
                    log?.info("GEMINI", "ok model=$used$toolInfo", System.currentTimeMillis() - t0)
                    return text
                }
                contents.put(content.put("role", "model"))
                val responses = JSONArray()
                for (call in calls) {
                    val name = call.optString("name")
                    calledTools += name
                    val response = JSONObject().put("name", name).put("response", execute(call))
                    if (call.has("id")) response.put("id", call.getString("id"))
                    responses.put(JSONObject().put("functionResponse", response))
                }
                contents.put(JSONObject().put("role", "user").put("parts", responses))
            }
            throw GeminiException("เรียก tool เกิน $maxRounds รอบ")
        } catch (e: GeminiException) {
            log?.error("GEMINI", "fail code=${e.code} model=${model ?: preferred ?: "auto"}: ${e.message}", System.currentTimeMillis() - t0)
            throw e
        }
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

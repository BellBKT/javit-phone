package com.javit.companion.core.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HttpReply(val code: Int, val body: String)

fun interface Transport {
    fun post(model: String, apiKey: String, body: String): HttpReply
}

/** Message is safe to show to the user: it never contains the API key. */
class GeminiException(message: String, val code: Int = 0) : IOException(message)

object HttpTransport : Transport {
    override fun post(model: String, apiKey: String, body: String): HttpReply {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val c = url.openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("x-goog-api-key", apiKey)
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            return HttpReply(code, stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "")
        } finally {
            c.disconnect()
        }
    }
}

class GeminiClient(
    private val transport: Transport = HttpTransport,
    // Stable ids from ai.google.dev/gemini-api/docs/models
    val models: List<String> = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite")
) {
    /** Returns the model's `content` object (parts kept as sent, so thoughtSignature survives) and the model used. */
    fun generate(apiKey: String, request: JSONObject, pinnedModel: String? = null): Pair<JSONObject, String> {
        val candidates = if (pinnedModel != null) listOf(pinnedModel) else models
        var last = GeminiException("ไม่มี model ให้เรียก")
        for (model in candidates) {
            val reply = try {
                transport.post(model, apiKey, request.toString())
            } catch (e: IOException) {
                throw GeminiException("เชื่อมต่ออินเทอร์เน็ตไม่ได้")
            } catch (e: IllegalArgumentException) {
                throw GeminiException("API key มีอักขระที่ใช้ไม่ได้")
            }
            if (reply.code in 200..299) return parse(reply.body) to model
            last = GeminiException(explain(reply), reply.code)
            // another model can only help with quota, unknown model or server trouble
            if (reply.code != 429 && reply.code != 404 && reply.code < 500) break
        }
        throw last
    }

    private fun parse(body: String): JSONObject {
        val json = try { JSONObject(body) } catch (e: Exception) { throw GeminiException("คำตอบจาก Gemini อ่านไม่ได้") }
        val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
        val content = candidate?.optJSONObject("content")
        if (content == null || (content.optJSONArray("parts") ?: JSONArray()).length() == 0) {
            val why = candidate?.optString("finishReason").orEmpty()
                .ifEmpty { json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty() }
            throw GeminiException("Gemini ไม่ได้ส่งคำตอบ" + if (why.isEmpty()) "" else " ($why)")
        }
        return content
    }

    private fun explain(reply: HttpReply): String {
        val detail = try {
            JSONObject(reply.body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (e: Exception) { "" }
        val head = when (reply.code) {
            400 -> "คำขอไม่ถูกต้อง (ตรวจ API key)"
            401, 403 -> "API key ใช้ไม่ได้"
            404 -> "ไม่พบ model"
            429 -> "เกินโควต้า Gemini"
            else -> "Gemini ตอบ HTTP ${reply.code}"
        }
        return if (detail.isEmpty()) head else "$head: ${detail.take(200)}"
    }
}

package com.javit.companion.core.ai

import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class HttpReply(val code: Int, val body: String)

fun interface Transport {
    fun post(model: String, apiKey: String, body: String): HttpReply
}

/** Message is safe to show to the user: it never contains the API key. */
class GeminiException(message: String, val code: Int = 0) : IOException(message)

/**
 * OkHttp-backed transport with HTTP/2 connection pooling + Happy Eyeballs (fast IPv4/IPv6 fallback)
 * to avoid dual-stack stalls and repeated TLS handshakes on Thai fiber Wi-Fi networks.
 */
object HttpTransport : Transport {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
        .build()

    override fun post(model: String, apiKey: String, body: String): HttpReply {
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(body.toRequestBody(jsonMedia))
            .build()
        client.newCall(request).execute().use { resp ->
            return HttpReply(resp.code, resp.body?.string().orEmpty())
        }
    }
}

class GeminiClient(
    private val transport: Transport = HttpTransport,
    // Fast text REST fallback order (Live voice uses Gemini 4 Live WebSocket as #1!)
    // gemini-3.5-flash-lite responds in ~1-2s; gemini-3.8-flash kept as fallback so REST never stalls 70s
    val models: List<String> = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.8-flash")
) {
    /** Returns the model's `content` object (parts kept as sent, so thoughtSignature survives) and the model used. */
    fun generate(
        apiKey: String,
        request: JSONObject,
        pinnedModel: String? = null,
        preferredModel: String? = null
    ): Pair<JSONObject, String> {
        val candidates = when {
            pinnedModel != null -> listOf(pinnedModel)
            !preferredModel.isNullOrBlank() -> (listOf(preferredModel.trim()) + models).distinct()
            else -> models
        }
        var last = GeminiException("ไม่มี model ให้เรียก")
        for (model in candidates) {
            val reply = try {
                postWithSingleRetry(model, apiKey, request.toString())
            } catch (e: GeminiException) {
                last = e
                // If one model timed out (e.g. deep-thinking model stalled), try the next faster model!
                if (e.message?.contains("Timeout", ignoreCase = true) == true) continue
                throw e
            }
            if (reply.code in 200..299) return parse(reply.body) to model
            last = GeminiException(explain(reply), reply.code)
            val detail = errorMessage(reply.body).lowercase()
            val modelUnsupported400 = reply.code == 400 &&
                !detail.contains("api key") &&
                !detail.contains("api_key") &&
                (detail.contains("not supported") || detail.contains("unsupported") || detail.contains("not found"))
            // another model can help with quota, unknown/unsupported model, or server trouble
            if (reply.code != 429 && reply.code != 404 && reply.code < 500 && !modelUnsupported400) break
        }
        throw last
    }

    private fun postWithSingleRetry(model: String, apiKey: String, body: String): HttpReply {
        var lastIo: IOException? = null
        repeat(2) { attempt ->
            try {
                return transport.post(model, apiKey, body)
            } catch (e: java.net.SocketTimeoutException) {
                // Do not stall another 15s retrying the same timed-out model; fail fast to next candidate!
                lastIo = e
                throw GeminiException("หมดเวลาการเชื่อมต่อ (${e.javaClass.simpleName})")
            } catch (e: IOException) {
                lastIo = e
                if (attempt == 0) Thread.sleep(250)
            } catch (_: IllegalArgumentException) {
                throw GeminiException("API key มีอักขระที่ใช้ไม่ได้")
            }
        }
        val kind = lastIo?.javaClass?.simpleName ?: "IOException"
        throw GeminiException("เชื่อมต่ออินเทอร์เน็ตไม่ได้ ($kind)")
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

    private fun errorMessage(body: String): String = try {
        JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
    } catch (_: Exception) {
        ""
    }

    private fun explain(reply: HttpReply): String {
        val detail = errorMessage(reply.body)
        val low = detail.lowercase()
        val head = when (reply.code) {
            400 -> if (low.contains("api key") || low.contains("api_key")) "API key ไม่ถูกต้อง" else "คำขอไม่ถูกต้อง"
            401, 403 -> "API key ใช้ไม่ได้"
            404 -> "ไม่พบ model"
            429 -> "เกินโควต้า Gemini"
            else -> "Gemini ตอบ HTTP ${reply.code}"
        }
        return if (detail.isEmpty()) head else "$head: ${detail.take(200)}"
    }
}

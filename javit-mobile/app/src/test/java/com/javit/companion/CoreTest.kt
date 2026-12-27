package com.javit.companion

import com.javit.companion.core.agent.Agent
import com.javit.companion.core.agent.Calc
import com.javit.companion.core.agent.Turn
import com.javit.companion.core.ai.GeminiClient
import com.javit.companion.core.ai.GeminiException
import com.javit.companion.core.ai.HttpReply
import com.javit.companion.core.ai.Transport
import com.javit.companion.data.local.mergeHistory
import com.javit.companion.data.model.ChatMessage
import com.javit.companion.launcher.matchApps
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CALL = """{"candidates":[{"content":{"role":"model","parts":[
 {"functionCall":{"id":"c1","name":"calculate","args":{"expression":"2^10"}},"thoughtSignature":"SIG"}]}}]}"""
private const val ANSWER = """{"candidates":[{"content":{"role":"model","parts":[{"text":"1024"}]}}]}"""

private class Fake(vararg replies: HttpReply) : Transport {
    private val queue = replies.toMutableList()
    val models = mutableListOf<String>()
    val bodies = mutableListOf<String>()
    override fun post(model: String, apiKey: String, body: String): HttpReply {
        models += model
        bodies += body
        return if (queue.size > 1) queue.removeAt(0) else queue[0]
    }
}

class CoreTest {
    private fun agent(t: Fake) = Agent(GeminiClient(t), listOf(Calc.tool), { "sys" })
    private val ask = listOf(Turn('a', "old"), Turn('u', "2^10?"))

    @Test fun calculator() {
        val cases = mapOf(
            "(1500*12)*7%" to 1260.0, "1,234 + 1" to 1235.0, "2^3^2" to 512.0, "10%3" to 1.0,
            "50%" to 0.5, "3x4" to 12.0, "sqrt 16" to 4.0, "sin(30)" to 0.5, "-2^2" to 4.0,
            "1e3+.5" to 1000.5, "round(-2.5)" to -3.0, "200*10%+5" to 25.0
        )
        cases.forEach { (e, v) -> assertEquals(e, v, Calc.evaluate(e), 1e-9) }
        listOf("1/0", "5%0", "(1", "", "foo(2)", "sqrt(-1)", "2 2", "10^999", "(".repeat(100)).forEach {
            assertThrows(it, IllegalArgumentException::class.java) { Calc.evaluate(it) }
        }
    }

    @Test fun toolRoundKeepsSignatureAndId() {
        val t = Fake(HttpReply(200, CALL), HttpReply(200, ANSWER))
        assertEquals("1024", agent(t).reply("k", ask))
        val contents = JSONObject(t.bodies[1]).getJSONArray("contents")
        assertEquals("user", contents.getJSONObject(0).getString("role"))
        assertEquals("SIG", contents.getJSONObject(1).getJSONArray("parts").getJSONObject(0).getString("thoughtSignature"))
        val fr = contents.getJSONObject(2).getJSONArray("parts").getJSONObject(0).getJSONObject("functionResponse")
        assertEquals("c1", fr.getString("id"))
        assertEquals(1024.0, fr.getJSONObject("response").getDouble("result"), 0.0)
    }

    @Test fun toolFailureIsReportedNotThrown() {
        val t = Fake(HttpReply(200, CALL.replace("2^10", "1/0")), HttpReply(200, ANSWER))
        agent(t).reply("k", ask)
        assertTrue(t.bodies[1].contains("division by zero"))
    }

    @Test fun roundLimit() {
        val t = Fake(HttpReply(200, CALL))
        assertThrows(GeminiException::class.java) { agent(t).reply("k", ask) }
        assertEquals(5, t.bodies.size)
    }

    @Test fun quotaFallsBackButBadKeyDoesNot() {
        val quota = Fake(HttpReply(429, "{}"), HttpReply(200, ANSWER))
        assertEquals("1024", agent(quota).reply("k", ask))
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite"), quota.models)
        // Request must not force unsupported thinkingLevel=minimal
        assertTrue(!quota.bodies[0].contains("thinkingLevel"))

        val unsupported400 = Fake(
            HttpReply(400, """{"error":{"message":"Thinking level MINIMAL is not supported for this model"}}"""),
            HttpReply(200, ANSWER)
        )
        assertEquals("1024", agent(unsupported400).reply("k", ask))
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite"), unsupported400.models)

        val badKey400 = Fake(HttpReply(400, """{"error":{"message":"API key not valid. Please pass a valid API key."}}"""))
        val badKeyErr = assertThrows(GeminiException::class.java) { agent(badKey400).reply("k", ask) }
        assertEquals(400, badKeyErr.code)
        assertEquals(1, badKey400.models.size)

        val bad = Fake(HttpReply(403, """{"error":{"message":"denied"}}"""))
        val e = assertThrows(GeminiException::class.java) { agent(bad).reply("k", ask) }
        assertEquals(403, e.code)
        assertEquals(1, bad.models.size)

        // Timeout on first REST model must immediately fall back to next model instead of stalling!
        val tried = mutableListOf<String>()
        val timeoutThenOk = object : Transport {
            override fun post(model: String, apiKey: String, body: String): HttpReply {
                tried += model
                if (tried.size == 1) throw java.net.SocketTimeoutException("read timed out")
                return HttpReply(200, ANSWER)
            }
        }
        assertEquals("1024", Agent(GeminiClient(timeoutThenOk), listOf(Calc.tool), { "sys" }).reply("k", ask))
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite"), tried)
    }

    @Test fun nativeAudioReplyEncodesWavAndHandlesSilentGuard() {
        val okAudio = Fake(HttpReply(200, ANSWER))
        val wav = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x24, 0x00, 0x00, 0x00)
        assertEquals("1024", agent(okAudio).replyAudio("k", emptyList(), wav, requireWakeWord = true))
        val reqJson = JSONObject(okAudio.bodies[0])
        val inline = reqJson.getJSONArray("contents")
            .getJSONObject(0)
            .getJSONArray("parts")
            .getJSONObject(0)
            .getJSONObject("inlineData")
        assertEquals("audio/wav", inline.getString("mimeType"))
        assertTrue(inline.getString("data").isNotEmpty())

        val silentReply = """{"candidates":[{"content":{"role":"model","parts":[{"text":"[SILENT]"}]}}]}"""
        val silent = Fake(HttpReply(200, silentReply))
        assertEquals("", agent(silent).replyAudio("k", emptyList(), wav, requireWakeWord = true))
    }

    @Test fun appMatching() {
        val apps = listOf("LINE", "LINE MAN", "YouTube")
        assertEquals(listOf("LINE"), matchApps(apps, "line") { it })
        assertEquals(listOf("YouTube"), matchApps(apps, "you tube") { it })
        assertEquals(listOf("LINE", "LINE MAN"), matchApps(apps, "lin") { it })
        assertTrue(matchApps(apps, " ") { it }.isEmpty())
    }

    @Test fun historyImport() {
        val now = listOf(ChatMessage(role = 'u', text = "new", timestampSec = 20))
        val merged = mergeHistory(now, """[{"r":"a","x":"old","t":10},{"r":"u","x":"new","t":20}]""")
        assertEquals(listOf("old", "new"), merged.map { it.text })
        assertEquals(merged.size, merged.map { it.id }.distinct().size)
        assertThrows(Exception::class.java) { mergeHistory(now, "not json") }
    }
}

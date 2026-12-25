package com.javit.companion

import com.javit.companion.core.agent.Calc
import com.javit.companion.core.agent.Tool
import com.javit.companion.core.ai.GeminiLiveClient
import com.javit.companion.core.ai.LiveServerEvent
import com.javit.companion.core.ai.LiveToolCall
import com.javit.companion.core.memory.BkMemoryStore
import com.javit.companion.core.satellite.SatelliteProtocol
import com.javit.companion.core.tasks.BkTaskItem
import com.javit.companion.core.tasks.BkTasksStore
import com.javit.companion.core.web.BkWebTools
import com.javit.companion.core.web.LiveHudCard
import com.javit.companion.core.web.WebHttp
import com.javit.companion.storage.AtomicFileStore
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

class V1CoreSystemsTest {

    @Test fun geminiLiveProtocolSetupAudioToolAndParse() {
        // 1. Model fallback order matches ESP32 main board (gemini-4-live first!)
        assertEquals(
            listOf("gemini-4-live", "gemini-3.8-live", "gemini-3.1-flash-live-preview"),
            GeminiLiveClient.buildCandidateOrder("gemini-4-live")
        )
        assertEquals(
            listOf("gemini-3.8-live", "gemini-4-live", "gemini-3.1-flash-live-preview"),
            GeminiLiveClient.buildCandidateOrder("gemini-3.8-live")
        )
        // Non-live preference defaults to live chain
        assertEquals(
            listOf("gemini-4-live", "gemini-3.8-live", "gemini-3.1-flash-live-preview"),
            GeminiLiveClient.buildCandidateOrder("gemini-3.5-flash-lite")
        )

        // 2. Setup message matches ESP32: uppercase Schema types, 0-arg tools omit `parameters`, slidingWindow present
        val zeroArgTool = Tool(
            "get_oil_price",
            "Get Thailand retail fuel prices",
            JSONObject("""{"type":"object","properties":{}}""")
        ) { JSONObject() }
        val setupRaw = GeminiLiveClient.buildSetupMessage(
            modelId = "gemini-4-live",
            voiceName = "Aoede",
            systemPrompt = "คุณคือ BK",
            tools = listOf(Calc.tool, zeroArgTool),
            includeVadTuning = true,
            includeCompression = true,
            resumeHandle = "h_123"
        )
        val setup = JSONObject(setupRaw).getJSONObject("setup")
        assertEquals("models/gemini-4-live", setup.getString("model"))
        assertEquals(
            "Aoede",
            setup.getJSONObject("generationConfig")
                .getJSONObject("speechConfig")
                .getJSONObject("voiceConfig")
                .getJSONObject("prebuiltVoiceConfig")
                .getString("voiceName")
        )
        assertTrue(setup.has("realtimeInputConfig"))
        val cwc = setup.getJSONObject("contextWindowCompression")
        assertEquals(15500, cwc.getInt("triggerTokens"))
        assertEquals(12500, cwc.getJSONObject("slidingWindow").getInt("targetTokens"))
        assertEquals("h_123", setup.getJSONObject("sessionResumption").getString("handle"))

        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        val calcDecl = decls.getJSONObject(0)
        assertEquals("calculate", calcDecl.getString("name"))
        assertEquals("OBJECT", calcDecl.getJSONObject("parameters").getString("type"))
        assertEquals("STRING", calcDecl.getJSONObject("parameters").getJSONObject("properties").getJSONObject("expression").getString("type"))
        val oilDecl = decls.getJSONObject(1)
        assertEquals("get_oil_price", oilDecl.getString("name"))
        assertTrue("0-arg tool must omit empty parameters", !oilDecl.has("parameters"))

        // Quota/Auth/Expired-session circuit breaker classification
        assertEquals(
            GeminiLiveClient.DisconnectAction.STOP_QUOTA,
            GeminiLiveClient.classifyDisconnect(1011, "You exceeded your current quota", false, 0)
        )
        assertEquals(
            GeminiLiveClient.DisconnectAction.STOP_AUTH,
            GeminiLiveClient.classifyDisconnect(403, "API key not valid", false, 0)
        )
        assertEquals(
            GeminiLiveClient.DisconnectAction.CLEAR_RESUME,
            GeminiLiveClient.classifyDisconnect(1008, "BidiGenerateContent session not found or expired", false, 0)
        )
        val txtMsg = JSONObject(GeminiLiveClient.buildClientTextMessage("สวัสดี"))
        assertEquals("สวัสดี", txtMsg.getJSONObject("realtimeInput").getString("text"))

        // 3. 16kHz PCM chunk encoding round-trip
        val samples = shortArrayOf(0, 1024, -2048, 32767)
        val chunkJson = JSONObject(GeminiLiveClient.buildAudioChunkMessage(samples))
        val audio = chunkJson.getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
        val decoded = SatelliteProtocol.bytesToPcm16(Base64.getDecoder().decode(audio.getString("data")))
        assertArrayEquals(samples, decoded)

        // 4. Tool response format
        val call = LiveToolCall("call_42", "calculate", JSONObject().put("expression", "2+2"))
        val toolResp = JSONObject(
            GeminiLiveClient.buildToolResponseMessage(listOf(call to JSONObject().put("result", 4)))
        )
        val fr0 = toolResp.getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("call_42", fr0.getString("id"))
        assertEquals("calculate", fr0.getString("name"))
        assertEquals(4, fr0.getJSONObject("response").getInt("result"))

        // 5. Parse server events (setupComplete, 24kHz audio, transcripts, interrupted, turnComplete, toolCall)
        val pcmBytes = SatelliteProtocol.pcm16ToBytes(shortArrayOf(500, -500))
        val pcmB64 = Base64.getEncoder().encodeToString(pcmBytes)
        val combinedServerMsg = """{
          "setupComplete":{},
          "serverContent":{
            "modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"$pcmB64"}}]},
            "inputTranscription":{"text":"สวัสดีบีเค"},
            "outputTranscription":{"text":"สวัสดีครับ มีอะไรให้ช่วยไหม"},
            "interrupted":true,
            "turnComplete":true
          },
          "toolCall":{"functionCalls":[{"id":"fc1","name":"get_weather","args":{"location":"ชลบุรี"}}]},
          "sessionResumptionUpdate":{"newHandle":"h_next","resumable":true}
        }"""
        val events = GeminiLiveClient.parseServerMessage(combinedServerMsg)
        assertTrue(events.any { it is LiveServerEvent.SetupComplete })
        val audioEv = events.filterIsInstance<LiveServerEvent.Audio24k>().first()
        assertArrayEquals(shortArrayOf(500, -500), audioEv.pcm16)
        assertEquals("สวัสดีบีเค", events.filterIsInstance<LiveServerEvent.InputTranscript>().first().text)
        assertEquals("สวัสดีครับ มีอะไรให้ช่วยไหม", events.filterIsInstance<LiveServerEvent.OutputTranscript>().first().text)
        assertTrue(events.any { it is LiveServerEvent.Interrupted })
        assertTrue(events.any { it is LiveServerEvent.TurnComplete })
        val tc = events.filterIsInstance<LiveServerEvent.ToolCalls>().first().calls.first()
        assertEquals("fc1", tc.id)
        assertEquals("get_weather", tc.name)
        assertEquals("ชลบุรี", tc.args.getString("location"))
        val sh = events.filterIsInstance<LiveServerEvent.SessionHandle>().first()
        assertEquals("h_next", sh.handle)
        assertTrue(sh.resumable)
    }

    @Test fun satelliteProtocolHmacAndPcmRoundTrip() {
        val pcm = shortArrayOf(120, -340, 12345, -23456)
        val payload = SatelliteProtocol.pcm16ToBytes(pcm)
        assertArrayEquals(pcm, SatelliteProtocol.bytesToPcm16(payload))

        // Open mode (empty secret key)
        val openPkt = SatelliteProtocol.buildPacket(SatelliteProtocol.MSG_MIC, 77, payload, "")
        val parsedOpen = SatelliteProtocol.parsePacket(openPkt, openPkt.size, "")
        assertNotNull(parsedOpen)
        assertEquals(SatelliteProtocol.MSG_MIC, parsedOpen!!.type)
        assertEquals(77, parsedOpen.seq)
        assertArrayEquals(payload, parsedOpen.payload)

        // Authenticated HMAC-SHA256 mode
        val secPkt = SatelliteProtocol.buildPacket(SatelliteProtocol.MSG_SPK, 1025, payload, "bk-super-secret")
        val parsedSec = SatelliteProtocol.parsePacket(secPkt, secPkt.size, "bk-super-secret")
        assertNotNull(parsedSec)
        assertEquals(SatelliteProtocol.MSG_SPK, parsedSec!!.type)
        assertEquals(1025, parsedSec.seq)

        // Wrong key must be rejected
        assertNull(SatelliteProtocol.parsePacket(secPkt, secPkt.size, "wrong-key"))

        // Tampered payload byte must fail HMAC verification
        val tampered = secPkt.copyOf()
        tampered[SatelliteProtocol.HEADER_LEN] = (tampered[SatelliteProtocol.HEADER_LEN].toInt() xor 0xFF).toByte()
        assertNull(SatelliteProtocol.parsePacket(tampered, tampered.size, "bk-super-secret"))
    }

    @Test fun memoryStoreThaiBm25RetrievalAndPersistence() {
        val dir = Files.createTempDirectory("bk-mem").toFile()
        try {
            val file = File(dir, "ltm.jsonl")
            val store = BkMemoryStore(AtomicFileStore(file))

            val m1 = store.add("พี่เบลชอบเปิดแอร์ห้องนอน 24 องศา", "preference", 5)
            store.add("ไฟหน้าบ้านอยู่ช่องที่ 1 ของสวิตช์ระเบียง", "fact", 4)
            store.add("รหัส Wi-Fi ออฟฟิศคือ StarkLab2026", "note", 3)

            // Duplicate text is deduplicated
            val dup = store.add("พี่เบลชอบเปิดแอร์ห้องนอน 24 องศา", "preference", 5)
            assertEquals(m1.id, dup.id)
            assertEquals(3, store.items.value.size)

            // Thai unspaced BM25 search finds exact match first
            val acHits = store.search("แอร์ห้องนอน")
            assertTrue(acHits.isNotEmpty())
            assertTrue(acHits.first().text.contains("24 องศา"))

            // English word search
            val wifiHits = store.search("StarkLab2026")
            assertEquals(1, wifiHits.size)
            assertTrue(wifiHits.first().text.contains("Wi-Fi"))

            // Tool round-trip
            val saved = store.saveMemoryTool().run(JSONObject("""{"text":"หมาชื่อเจ้าบีเค","category":"person","importance":4}"""))
            assertTrue(saved.getBoolean("ok"))
            val recalled = store.recallMemoryTool().run(JSONObject("""{"query":"เจ้าบีเค"}"""))
            assertTrue(recalled.getInt("count") >= 1)

            // Reload from disk preserves all entries
            val reloaded = BkMemoryStore(AtomicFileStore(file))
            assertEquals(4, reloaded.items.value.size)
            assertTrue(reloaded.buildCorePromptSummary().contains("24 องศา"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun tasksStoreRemindersCallbacksAndPersistence() {
        val dir = Files.createTempDirectory("bk-tasks").toFile()
        try {
            val file = File(dir, "tasks.json")
            val scheduled = mutableListOf<BkTaskItem>()
            val cancelled = mutableListOf<String>()
            val store = BkTasksStore(
                store = AtomicFileStore(file),
                onScheduleAlarm = { scheduled += it },
                onCancelAlarm = { cancelled += it }
            )

            // Timed reminder via AI tool schedules Android AlarmManager callback
            val remRes = store.setReminderTool().run(JSONObject("""{"title":"ปิดไฟหน้าบ้าน","in_minutes":15}"""))
            assertTrue(remRes.getBoolean("ok"))
            assertEquals(1, scheduled.size)
            assertEquals("ปิดไฟหน้าบ้าน", scheduled.first().title)

            val taskRes = store.addTaskTool().run(JSONObject("""{"title":"ซื้อน้ำดื่ม"}"""))
            assertTrue(taskRes.getBoolean("ok"))

            val listRes = store.listTasksTool().run(JSONObject())
            assertEquals(2, listRes.getInt("count"))

            // Completing the reminder cancels its alarm
            assertTrue(store.toggleDone(scheduled.first().id))
            assertEquals(listOf(scheduled.first().id), cancelled)

            // Reload from disk preserves state
            val reloaded = BkTasksStore(AtomicFileStore(file))
            assertEquals(2, reloaded.tasks.value.size)
            assertEquals(1, reloaded.tasks.value.count { it.done })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun webToolsUsesRealGpsFixAndEmitsHudDataCard() {
        var requestedUrl = ""
        val cards = mutableListOf<LiveHudCard>()
        val http = WebHttp { url ->
            when {
                url.contains("air-quality-api.open-meteo.com") -> 200 to """{"current":{"pm2_5":19.2,"us_aqi_pm2_5":66}}"""
                url.contains("://api.open-meteo.com") -> {
                    requestedUrl = url
                    200 to """{
                        "current":{"temperature_2m":31.4,"apparent_temperature":35.0,"relative_humidity_2m":72,"wind_speed_10m":9.5,"precipitation":0.0,"weather_code":1,"time":"2026-12-25T20:00"},
                        "daily":{"time":["2026-12-25"],"weather_code":[1],"temperature_2m_max":[33.0],"temperature_2m_min":[24.0],"precipitation_probability_max":[10]}
                    }"""
                }
                else -> 404 to ""
            }
        }
        val tools = BkWebTools(
            http = http,
            gpsProvider = { Triple(13.3611, 100.9847, "เมืองชลบุรี ชลบุรี") },
            onDataCard = { cards += it }
        )

        val wx = tools.weatherTool().run(JSONObject())
        assertEquals("เมืองชลบุรี ชลบุรี", wx.getString("location"))
        assertTrue(requestedUrl.contains("latitude=13.3611"))
        assertTrue(requestedUrl.contains("longitude=100.9847"))
        assertEquals(1, cards.size)
        assertEquals("WEATHER", cards.first().kind)
        assertTrue(cards.first().tag.contains("เมืองชลบุรี"))
        assertTrue(cards.first().title.contains("31.4°C"))
    }
}

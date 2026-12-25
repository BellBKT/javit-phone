package com.javit.companion.core.ai

import com.javit.companion.core.agent.Tool
import com.javit.companion.core.log.BkEventLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class LiveConnectionState {
    DISCONNECTED,
    CONNECTING,
    READY,
    ERROR
}

sealed interface LiveServerEvent {
    data object SetupComplete : LiveServerEvent
    data class Audio24k(val pcm16: ShortArray) : LiveServerEvent
    data class InputTranscript(val text: String) : LiveServerEvent
    data class OutputTranscript(val text: String) : LiveServerEvent
    data object Interrupted : LiveServerEvent
    data object TurnComplete : LiveServerEvent
    data class ToolCalls(val calls: List<LiveToolCall>) : LiveServerEvent
    data class SessionHandle(val handle: String, val resumable: Boolean) : LiveServerEvent
    data class GoAway(val timeLeft: String) : LiveServerEvent
}

data class LiveToolCall(
    val id: String,
    val name: String,
    val args: JSONObject
)

/**
 * Real-time Gemini Live API (`BidiGenerateContent`) WebSocket client ported 1:1 from ESP32 `GeminiLiveClient.cpp`:
 * - Exact model fallback chain: `gemini-4-live` -> `gemini-3.8-live` -> `gemini-3.1-flash-live-preview`
 * - Streams 16 kHz mono PCM16 up and receives 24 kHz native human voice down with sub-second latency
 * - True barge-in (`interrupted`), live Thai/EN input+output transcription, and live function calling
 */
class GeminiLiveClient(
    private val log: BkEventLog? = null
) {
    interface Listener {
        fun onReady(modelId: String)
        fun onAudio24k(pcm: ShortArray)
        fun onInputTranscript(text: String)
        fun onOutputTranscript(text: String)
        fun onInterrupted()
        fun onTurnComplete()
        fun onToolCalls(calls: List<LiveToolCall>)
        fun onError(message: String)
        fun onDisconnected(reason: String)
    }

    private val wsClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // WebSocket stays open indefinitely
        .writeTimeout(8, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val _state = MutableStateFlow(LiveConnectionState.DISCONNECTED)
    val state: StateFlow<LiveConnectionState> = _state.asStateFlow()

    private val _activeModel = MutableStateFlow(LIVE_MODELS[0])
    val activeModel: StateFlow<String> = _activeModel.asStateFlow()

    private val _lastLatencyMs = MutableStateFlow(0L)
    val lastLatencyMs: StateFlow<Long> = _lastLatencyMs.asStateFlow()

    private val lock = Any()
    private val generation = AtomicInteger(0)
    private var webSocket: WebSocket? = null
    private var listener: Listener? = null

    private var currentApiKey: String = ""
    private var currentSystemPrompt: () -> String = { "" }
    private var currentTools: List<Tool> = emptyList()
    private var currentVoiceName: String = "Aoede"
    private var candidateModels: List<String> = LIVE_MODELS
    private var candidateIndex = 0
    private var includeVadTuning = true
    private var resumeHandle: String = ""
    private var connectStartMs = 0L
    private var audioStartMs = 0L
    private var gotFirstAudioInTurn = false
    @Volatile private var userWantsOpen = false

    fun isReady(): Boolean = _state.value == LiveConnectionState.READY

    fun connect(
        apiKey: String,
        preferredModel: String,
        voiceName: String,
        tools: List<Tool>,
        systemPrompt: () -> String,
        listener: Listener
    ) {
        val key = apiKey.trim()
        if (key.length < 15) {
            _state.value = LiveConnectionState.ERROR
            listener.onError("ยังไม่ได้ใส่ Gemini API Key")
            return
        }
        synchronized(lock) {
            closeLocked("reconnect")
            userWantsOpen = true
            currentApiKey = key
            currentVoiceName = voiceName.trim().ifEmpty { "Aoede" }
            currentTools = tools
            currentSystemPrompt = systemPrompt
            this.listener = listener
            candidateModels = buildCandidateOrder(preferredModel)
            candidateIndex = 0
            includeVadTuning = true
            resumeHandle = ""
            openCandidateLocked()
        }
    }

    fun disconnect() {
        synchronized(lock) {
            userWantsOpen = false
            closeLocked("user_stop")
            _state.value = LiveConnectionState.DISCONNECTED
        }
    }

    fun sendAudio16k(pcm16: ShortArray, count: Int = pcm16.size): Boolean {
        val ws = synchronized(lock) {
            if (_state.value != LiveConnectionState.READY) return false
            if (audioStartMs == 0L) {
                audioStartMs = System.currentTimeMillis()
                gotFirstAudioInTurn = false
            }
            webSocket
        } ?: return false
        return ws.send(buildAudioChunkMessage(pcm16, count, 16_000))
    }

    fun sendAudioStreamEnd(): Boolean {
        val ws = synchronized(lock) {
            if (_state.value != LiveConnectionState.READY) return false
            webSocket
        } ?: return false
        return ws.send("""{"realtimeInput":{"audioStreamEnd":true}}""")
    }

    fun sendClientText(text: String, turnComplete: Boolean = true): Boolean {
        val ws = synchronized(lock) {
            if (_state.value != LiveConnectionState.READY) return false
            audioStartMs = System.currentTimeMillis()
            gotFirstAudioInTurn = false
            webSocket
        } ?: return false
        return ws.send(buildClientTextMessage(text, turnComplete))
    }

    fun sendToolResponses(responses: List<Pair<LiveToolCall, JSONObject>>): Boolean {
        val ws = synchronized(lock) {
            if (_state.value != LiveConnectionState.READY) return false
            webSocket
        } ?: return false
        return ws.send(buildToolResponseMessage(responses))
    }

    private fun closeLocked(reason: String) {
        generation.incrementAndGet()
        try {
            webSocket?.close(1000, reason)
        } catch (_: Throwable) {}
        webSocket = null
    }

    private fun openCandidateLocked() {
        val myGen = generation.incrementAndGet()
        val modelId = candidateModels[candidateIndex.coerceIn(0, candidateModels.lastIndex)]
        _activeModel.value = modelId
        _state.value = LiveConnectionState.CONNECTING
        connectStartMs = System.currentTimeMillis()
        log?.info("LIVE", "Connecting wss $modelId (vad=$includeVadTuning)")

        val req = Request.Builder()
            .url(WS_URL)
            .header("x-goog-api-key", currentApiKey)
            .build()

        webSocket = wsClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (generation.get() != myGen) {
                    ws.close(1000, "stale")
                    return
                }
                val setupJson = buildSetupMessage(
                    modelId = modelId,
                    voiceName = currentVoiceName,
                    systemPrompt = currentSystemPrompt(),
                    tools = currentTools,
                    includeVadTuning = includeVadTuning,
                    resumeHandle = resumeHandle.ifEmpty { null }
                )
                ws.send(setupJson)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (generation.get() != myGen) return
                handleRawJson(modelId, text)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (generation.get() != myGen) return
                handleRawJson(modelId, bytes.utf8())
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (generation.get() != myGen) return
                handleDisconnect(modelId, code, reason)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (generation.get() != myGen) return
                val code = response?.code ?: 0
                val msg = t.message ?: t.javaClass.simpleName
                handleDisconnect(modelId, code, msg)
            }
        })
    }

    private fun handleRawJson(modelId: String, raw: String) {
        val events = parseServerMessage(raw)
        val cb = listener ?: return
        for (ev in events) {
            when (ev) {
                is LiveServerEvent.SetupComplete -> {
                    val dt = System.currentTimeMillis() - connectStartMs
                    _state.value = LiveConnectionState.READY
                    _lastLatencyMs.value = dt
                    log?.info("LIVE", "Session READY model=$modelId", dt)
                    cb.onReady(modelId)
                }
                is LiveServerEvent.Audio24k -> {
                    if (!gotFirstAudioInTurn && audioStartMs > 0L) {
                        gotFirstAudioInTurn = true
                        val firstAudioMs = System.currentTimeMillis() - audioStartMs
                        _lastLatencyMs.value = firstAudioMs
                        log?.info("LIVE", "First audio 24kHz model=$modelId", firstAudioMs)
                    }
                    cb.onAudio24k(ev.pcm16)
                }
                is LiveServerEvent.InputTranscript -> cb.onInputTranscript(ev.text)
                is LiveServerEvent.OutputTranscript -> cb.onOutputTranscript(ev.text)
                is LiveServerEvent.Interrupted -> {
                    audioStartMs = 0L
                    gotFirstAudioInTurn = false
                    cb.onInterrupted()
                }
                is LiveServerEvent.TurnComplete -> {
                    audioStartMs = 0L
                    gotFirstAudioInTurn = false
                    cb.onTurnComplete()
                }
                is LiveServerEvent.ToolCalls -> {
                    log?.info("LIVE", "ToolCall: ${ev.calls.joinToString(",") { it.name }}")
                    cb.onToolCalls(ev.calls)
                }
                is LiveServerEvent.SessionHandle -> {
                    if (ev.resumable && ev.handle.isNotEmpty()) resumeHandle = ev.handle
                }
                is LiveServerEvent.GoAway -> {
                    log?.warn("LIVE", "GoAway (${ev.timeLeft}), reconnecting seamlessly")
                    synchronized(lock) {
                        if (userWantsOpen) {
                            closeLocked("goAway")
                            openCandidateLocked()
                        }
                    }
                }
            }
        }
    }

    private fun handleDisconnect(modelId: String, code: Int, reason: String) {
        val wasReady = _state.value == LiveConnectionState.READY
        log?.warn("LIVE", "Closed model=$modelId code=$code wasReady=$wasReady reason=${reason.take(140)}")
        val low = reason.lowercase()
        val authError = code == 401 || code == 403 || low.contains("api key") || low.contains("invalid_argument") && low.contains("key")

        synchronized(lock) {
            webSocket = null
            if (!userWantsOpen) {
                _state.value = LiveConnectionState.DISCONNECTED
                return
            }
            if (authError) {
                userWantsOpen = false
                _state.value = LiveConnectionState.ERROR
                listener?.onError("API key ใช้ไม่ได้ ($reason)")
                return
            }
            // If setup was rejected with VAD tuning enabled, retry same model without VAD tuning once (matches ESP32 T108)
            if (!wasReady && includeVadTuning && (code == 1007 || code == 1008 || low.contains("realtimeinputconfig") || low.contains("invalid"))) {
                includeVadTuning = false
                openCandidateLocked()
                return
            }
            // If model was rejected before ready or hit quota, advance to next fallback Live model
            if (!wasReady && candidateIndex + 1 < candidateModels.size) {
                candidateIndex++
                includeVadTuning = true
                resumeHandle = ""
                openCandidateLocked()
                return
            }
            // If session was already live and dropped transiently (e.g. Wi-Fi roam), reconnect with resumeHandle
            if (wasReady) {
                _state.value = LiveConnectionState.CONNECTING
                openCandidateLocked()
                return
            }
            _state.value = LiveConnectionState.ERROR
            listener?.onDisconnected("Gemini Live เชื่อมต่อไม่ได้ ($code ${reason.take(80)})")
        }
    }

    companion object {
        const val WS_URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

        val LIVE_MODELS = listOf(
            "gemini-4-live",
            "gemini-3.8-live",
            "gemini-3.1-flash-live-preview"
        )

        val VOICE_PRESETS = listOf(
            "Aoede" to "Aoede (ผู้หญิง นุ่มนวล ชัดเจน)",
            "Puck" to "Puck (ผู้ชาย ร่าเริง ทันสมัย)",
            "Fenrir" to "Fenrir (ผู้ชาย สุขุม สไตล์ J.A.R.V.I.S.)",
            "Kore" to "Kore (ผู้หญิง สุขุม มืออาชีพ)",
            "Charon" to "Charon (ผู้ชาย ทุ้มลึก)",
            "Zephyr" to "Zephyr (ผู้หญิง สดใส)"
        )

        fun buildCandidateOrder(preferred: String): List<String> {
            val clean = preferred.trim().removePrefix("models/")
            return if (clean.isNotEmpty() && clean.contains("live")) {
                (listOf(clean) + LIVE_MODELS).distinct()
            } else {
                LIVE_MODELS
            }
        }

        fun buildSetupMessage(
            modelId: String,
            voiceName: String,
            systemPrompt: String,
            tools: List<Tool>,
            includeVadTuning: Boolean = true,
            resumeHandle: String? = null
        ): String {
            val cleanModel = if (modelId.startsWith("models/")) modelId else "models/$modelId"
            val genConfig = JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put(
                    "speechConfig",
                    JSONObject().put(
                        "voiceConfig",
                        JSONObject().put(
                            "prebuiltVoiceConfig",
                            JSONObject().put("voiceName", voiceName.ifBlank { "Aoede" })
                        )
                    )
                )

            val setup = JSONObject()
                .put("model", cleanModel)
                .put("generationConfig", genConfig)
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                .put("inputAudioTranscription", JSONObject())
                .put("outputAudioTranscription", JSONObject())
                .put("contextWindowCompression", JSONObject().put("triggerTokens", 24000))

            if (tools.isNotEmpty()) {
                val decls = JSONArray()
                tools.forEach { t ->
                    decls.put(
                        JSONObject()
                            .put("name", t.name)
                            .put("description", t.description)
                            .put("parameters", t.parameters)
                    )
                }
                setup.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
            }

            if (includeVadTuning) {
                setup.put(
                    "realtimeInputConfig",
                    JSONObject().put(
                        "automaticActivityDetection",
                        JSONObject()
                            .put("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                            .put("endOfSpeechSensitivity", "END_SENSITIVITY_LOW")
                            .put("prefixPaddingMs", 300)
                            .put("silenceDurationMs", 900)
                    )
                )
            }

            if (!resumeHandle.isNullOrBlank()) {
                setup.put("sessionResumption", JSONObject().put("handle", resumeHandle))
            }

            return JSONObject().put("setup", setup).toString()
        }

        fun buildAudioChunkMessage(pcm16: ShortArray, count: Int = pcm16.size, sampleRate: Int = 16_000): String {
            val n = count.coerceIn(0, pcm16.size)
            val bytes = ByteArray(n * 2)
            for (i in 0 until n) {
                val v = pcm16[i].toInt()
                bytes[i * 2] = (v and 0xFF).toByte()
                bytes[i * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
            }
            val b64 = Base64.getEncoder().encodeToString(bytes)
            return """{"realtimeInput":{"audio":{"mimeType":"audio/pcm;rate=$sampleRate","data":"$b64"}}}"""
        }

        fun buildClientTextMessage(text: String, turnComplete: Boolean = true): String {
            val turn = JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", text)))
            return JSONObject().put(
                "clientContent",
                JSONObject()
                    .put("turns", JSONArray().put(turn))
                    .put("turnComplete", turnComplete)
            ).toString()
        }

        fun buildToolResponseMessage(responses: List<Pair<LiveToolCall, JSONObject>>): String {
            val arr = JSONArray()
            responses.forEach { (call, result) ->
                val fr = JSONObject()
                    .put("name", call.name)
                    .put("response", result)
                if (call.id.isNotEmpty()) fr.put("id", call.id)
                arr.put(fr)
            }
            return JSONObject().put(
                "toolResponse",
                JSONObject().put("functionResponses", arr)
            ).toString()
        }

        fun parseServerMessage(rawJson: String): List<LiveServerEvent> {
            val out = mutableListOf<LiveServerEvent>()
            val doc = try { JSONObject(rawJson) } catch (_: Exception) { return out }

            if (doc.has("setupComplete")) {
                out += LiveServerEvent.SetupComplete
            }

            doc.optJSONObject("serverContent")?.let { sc ->
                val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val b64 = parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data").orEmpty()
                        if (b64.isNotEmpty()) {
                            runCatching {
                                val rawBytes = Base64.getDecoder().decode(b64)
                                val sampleCount = rawBytes.size / 2
                                if (sampleCount > 0) {
                                    val pcm = ShortArray(sampleCount) { idx ->
                                        val lo = rawBytes[idx * 2].toInt() and 0xFF
                                        val hi = rawBytes[idx * 2 + 1].toInt()
                                        ((hi shl 8) or lo).toShort()
                                    }
                                    out += LiveServerEvent.Audio24k(pcm)
                                }
                            }
                        }
                    }
                }
                sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let {
                    out += LiveServerEvent.InputTranscript(it)
                }
                sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let {
                    out += LiveServerEvent.OutputTranscript(it)
                }
                if (sc.optBoolean("interrupted", false)) {
                    out += LiveServerEvent.Interrupted
                }
                if (sc.optBoolean("turnComplete", false)) {
                    out += LiveServerEvent.TurnComplete
                }
            }

            doc.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { arr ->
                val list = mutableListOf<LiveToolCall>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    if (name.isEmpty()) continue
                    list += LiveToolCall(
                        id = o.optString("id", ""),
                        name = name,
                        args = o.optJSONObject("args") ?: JSONObject()
                    )
                }
                if (list.isNotEmpty()) out += LiveServerEvent.ToolCalls(list)
            }

            doc.optJSONObject("sessionResumptionUpdate")?.let { r ->
                val h = r.optString("newHandle", "")
                if (h.isNotEmpty()) out += LiveServerEvent.SessionHandle(h, r.optBoolean("resumable", false))
            }

            doc.optJSONObject("goAway")?.let { g ->
                out += LiveServerEvent.GoAway(g.optString("timeLeft", ""))
            }

            return out
        }
    }
}

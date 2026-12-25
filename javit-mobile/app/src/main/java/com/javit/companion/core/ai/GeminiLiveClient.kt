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
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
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
 * Real-time Gemini Live API (`BidiGenerateContent`) WebSocket client aligned 1:1 with ESP32 `GeminiLiveClient.cpp`
 * and `AgentSession.cpp` — with strict anti-loop & quota-protection circuit breaker:
 * - Model chain: `gemini-4-live` -> `gemini-3.8-live` -> `gemini-3.1-flash-live-preview`
 * - Exact ESP32 setup schema (uppercase Schema types, omit `parameters` for 0-arg tools, valid `slidingWindow`)
 * - HARD circuit breaker: stops immediately on quota/auth (`1011`/`401`/`403`) and caps retries with backoff
 *   so it can NEVER spin-loop or waste user API quota.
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
        fun onIdleStandby() {}
    }

    private val wsClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false) // Controlled explicitly by our backoff circuit breaker
        .build()

    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "bk-live-retry").apply { isDaemon = true }
    }

    private val _state = MutableStateFlow(LiveConnectionState.DISCONNECTED)
    val state: StateFlow<LiveConnectionState> = _state.asStateFlow()

    private val _activeModel = MutableStateFlow(LIVE_MODELS[0])
    val activeModel: StateFlow<String> = _activeModel.asStateFlow()

    private val _lastLatencyMs = MutableStateFlow(0L)
    val lastLatencyMs: StateFlow<Long> = _lastLatencyMs.asStateFlow()

    private val lock = Any()
    private val generation = AtomicInteger(0)
    private var webSocket: WebSocket? = null
    private var pendingRetry: ScheduledFuture<*>? = null
    private var listener: Listener? = null

    private var currentApiKey: String = ""
    private var currentSystemPrompt: () -> String = { "" }
    private var currentTools: List<Tool> = emptyList()
    private var currentVoiceName: String = "Aoede"
    private var candidateModels: List<String> = LIVE_MODELS
    private var candidateIndex = 0
    private var includeVadTuning = true
    private var includeCompression = true
    private var includeTools = true
    private var resumeHandle: String = ""
    private var connectStartMs = 0L
    private var readyAtMs = 0L
    private var speechEndMs = 0L
    private var gotFirstAudioInTurn = false
    private var consecutiveFailures = 0
    @Volatile private var userWantsOpen = false

    fun isReady(): Boolean = _state.value == LiveConnectionState.READY
    fun isConnectingOrReady(): Boolean = _state.value == LiveConnectionState.CONNECTING || _state.value == LiveConnectionState.READY

    /** Called by LiveAudioPipeline / SatelliteHub when user stops speaking so latency gauge measures true reply time. */
    fun markSpeechEnded() {
        synchronized(lock) {
            speechEndMs = System.currentTimeMillis()
            gotFirstAudioInTurn = false
        }
    }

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
            includeCompression = true
            includeTools = true
            resumeHandle = ""
            consecutiveFailures = 0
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
            webSocket
        } ?: return false
        return ws.send(buildAudioChunkMessage(pcm16, count, 16_000))
    }

    fun sendVideoFrameJpeg(jpegBytes: ByteArray): Boolean {
        if (jpegBytes.isEmpty()) return false
        val ws = synchronized(lock) {
            if (_state.value != LiveConnectionState.READY) return false
            webSocket
        } ?: return false
        return ws.send(buildVideoFrameMessage(jpegBytes))
    }

    fun sendAudioStreamEnd(): Boolean {
        val ws = synchronized(lock) {
            if (_state.value != LiveConnectionState.READY) return false
            speechEndMs = System.currentTimeMillis()
            gotFirstAudioInTurn = false
            webSocket
        } ?: return false
        return ws.send("""{"realtimeInput":{"audioStreamEnd":true}}""")
    }

    fun sendClientText(text: String, turnComplete: Boolean = true): Boolean {
        val ws = synchronized(lock) {
            if (_state.value != LiveConnectionState.READY) return false
            speechEndMs = System.currentTimeMillis()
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
        pendingRetry?.cancel(false)
        pendingRetry = null
        try {
            webSocket?.close(1000, reason)
        } catch (_: Throwable) {}
        webSocket = null
    }

    private fun scheduleOpenLocked(delayMs: Long) {
        val targetGen = generation.get()
        pendingRetry?.cancel(false)
        pendingRetry = scheduler.schedule({
            synchronized(lock) {
                if (!userWantsOpen || generation.get() != targetGen) return@synchronized
                openCandidateLocked()
            }
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun openCandidateLocked() {
        val myGen = generation.incrementAndGet()
        val modelId = candidateModels[candidateIndex.coerceIn(0, candidateModels.lastIndex)]
        _activeModel.value = modelId
        _state.value = LiveConnectionState.CONNECTING
        connectStartMs = System.currentTimeMillis()
        readyAtMs = 0L
        log?.info("LIVE", "Connecting wss $modelId (vad=$includeVadTuning cwc=$includeCompression tools=$includeTools)")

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
                    tools = if (includeTools) currentTools else emptyList(),
                    includeVadTuning = includeVadTuning,
                    includeCompression = includeCompression,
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
                    val now = System.currentTimeMillis()
                    val dt = now - connectStartMs
                    readyAtMs = now
                    _state.value = LiveConnectionState.READY
                    _lastLatencyMs.value = dt
                    log?.info("LIVE", "Session READY model=$modelId", dt)
                    cb.onReady(modelId)
                }
                is LiveServerEvent.Audio24k -> {
                    // Receiving real audio proves the session is truly healthy -> reset failure counter!
                    consecutiveFailures = 0
                    if (!gotFirstAudioInTurn) {
                        gotFirstAudioInTurn = true
                        if (speechEndMs > 0L) {
                            val firstAudioMs = (System.currentTimeMillis() - speechEndMs).coerceIn(1L, 15_000L)
                            _lastLatencyMs.value = firstAudioMs
                            log?.info("LIVE", "First audio 24kHz model=$modelId", firstAudioMs)
                        }
                    }
                    cb.onAudio24k(ev.pcm16)
                }
                is LiveServerEvent.InputTranscript -> {
                    consecutiveFailures = 0
                    speechEndMs = System.currentTimeMillis()
                    gotFirstAudioInTurn = false
                    cb.onInputTranscript(ev.text)
                }
                is LiveServerEvent.OutputTranscript -> {
                    consecutiveFailures = 0
                    cb.onOutputTranscript(ev.text)
                }
                is LiveServerEvent.Interrupted -> {
                    speechEndMs = 0L
                    gotFirstAudioInTurn = false
                    cb.onInterrupted()
                }
                is LiveServerEvent.TurnComplete -> {
                    speechEndMs = 0L
                    gotFirstAudioInTurn = false
                    cb.onTurnComplete()
                }
                is LiveServerEvent.ToolCalls -> {
                    consecutiveFailures = 0
                    log?.info("LIVE", "ToolCall: ${ev.calls.joinToString(",") { it.name }}")
                    cb.onToolCalls(ev.calls)
                }
                is LiveServerEvent.SessionHandle -> {
                    if (ev.resumable && ev.handle.isNotEmpty()) resumeHandle = ev.handle
                }
                is LiveServerEvent.GoAway -> {
                    log?.warn("LIVE", "GoAway (${ev.timeLeft}), reconnecting cleanly")
                    synchronized(lock) {
                        if (userWantsOpen) {
                            closeLocked("goAway")
                            scheduleOpenLocked(800L)
                        }
                    }
                }
            }
        }
    }

    private fun handleDisconnect(modelId: String, code: Int, reason: String) {
        val now = System.currentTimeMillis()
        val wasReady = _state.value == LiveConnectionState.READY
        val readyAgeMs = if (readyAtMs > 0L) now - readyAtMs else 0L
        val healthySession = wasReady && readyAgeMs >= 5_000L
        log?.warn("LIVE", "Closed model=$modelId code=$code readyAge=${readyAgeMs}ms reason=${reason.take(140)}")

        val action = classifyDisconnect(code, reason, healthySession, consecutiveFailures)

        synchronized(lock) {
            webSocket = null
            if (!userWantsOpen) {
                _state.value = LiveConnectionState.DISCONNECTED
                return
            }

            // 1. Hard stop on Auth or Quota (NEVER retry or burn quota!)
            if (action == DisconnectAction.STOP_AUTH) {
                userWantsOpen = false
                _state.value = LiveConnectionState.ERROR
                listener?.onError("API key ใช้ไม่ได้ (${reason.take(80)})")
                return
            }
            if (action == DisconnectAction.STOP_QUOTA) {
                userWantsOpen = false
                _state.value = LiveConnectionState.ERROR
                listener?.onError("เกินโควตา Gemini Live ชั่วคราว กรุณารอสักครู่แล้วค่อยแตะไมค์ใหม่")
                return
            }
            // A2: Server closed due to client inactivity -> sleep cleanly in Standby (save quota & battery!)
            if (action == DisconnectAction.STANDBY_IDLE) {
                userWantsOpen = false
                resumeHandle = ""
                _state.value = LiveConnectionState.DISCONNECTED
                log?.info("LIVE", "Entered Standby after inactivity (quota saved)")
                listener?.onIdleStandby()
                return
            }

            // 2. Hard circuit breaker: NEVER loop more than MAX_RETRIES consecutive failures!
            consecutiveFailures++
            if (consecutiveFailures > MAX_RETRIES) {
                userWantsOpen = false
                _state.value = LiveConnectionState.ERROR
                listener?.onDisconnected("หยุดเชื่อมต่ออัตโนมัติเพื่อประหยัดโควตา ($code ${reason.take(70)})")
                return
            }

            // 3. Stale/expired resumeHandle (code=1008): clear handle and retry once with backoff
            if (action == DisconnectAction.CLEAR_RESUME && resumeHandle.isNotEmpty()) {
                resumeHandle = ""
                _state.value = LiveConnectionState.CONNECTING
                scheduleOpenLocked(1500L)
                return
            }

            // 4. Invalid argument (code=1007): progressively strip optional setup features before switching model
            if (code == 1007) {
                resumeHandle = ""
                when {
                    includeVadTuning || includeCompression -> {
                        includeVadTuning = false
                        includeCompression = false
                        _state.value = LiveConnectionState.CONNECTING
                        scheduleOpenLocked(1500L)
                        return
                    }
                    candidateIndex + 1 < candidateModels.size -> {
                        candidateIndex++
                        includeVadTuning = true
                        includeCompression = true
                        _state.value = LiveConnectionState.CONNECTING
                        scheduleOpenLocked(1500L)
                        return
                    }
                    else -> {
                        userWantsOpen = false
                        _state.value = LiveConnectionState.ERROR
                        listener?.onDisconnected("โมเดลปฏิเสธพารามิเตอร์ ($code ${reason.take(70)})")
                        return
                    }
                }
            }

            // 5. Model unavailable before ready -> try next candidate with 1.5s backoff
            if (!healthySession && candidateIndex + 1 < candidateModels.size) {
                candidateIndex++
                includeVadTuning = true
                includeCompression = true
                resumeHandle = ""
                _state.value = LiveConnectionState.CONNECTING
                scheduleOpenLocked(1500L)
                return
            }

            // 6. Real mid-conversation Wi-Fi hiccup on a previously healthy session -> reconnect with exponential backoff
            if (healthySession) {
                val backoffMs = (2000L shl (consecutiveFailures - 1).coerceAtMost(3)).coerceAtMost(15_000L)
                _state.value = LiveConnectionState.CONNECTING
                scheduleOpenLocked(backoffMs)
                return
            }

            userWantsOpen = false
            _state.value = LiveConnectionState.ERROR
            listener?.onDisconnected("Gemini Live เชื่อมต่อไม่ได้ ($code ${reason.take(80)})")
        }
    }

    enum class DisconnectAction {
        STOP_AUTH,
        STOP_QUOTA,
        STANDBY_IDLE,
        CLEAR_RESUME,
        RETRY_OR_FALLBACK
    }

    companion object {
        const val MAX_RETRIES = 3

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

        fun classifyDisconnect(code: Int, reason: String, healthySession: Boolean, failures: Int): DisconnectAction {
            val low = reason.lowercase(Locale.US)
            if (code == 401 || code == 403 || low.contains("api key") || (low.contains("invalid") && low.contains("key"))) {
                return DisconnectAction.STOP_AUTH
            }
            if (code == 1011 || code == 429 || low.contains("quota") || low.contains("billing") || low.contains("rate limit")) {
                return DisconnectAction.STOP_QUOTA
            }
            if (low.contains("inactivity") || low.contains("idle")) {
                return DisconnectAction.STANDBY_IDLE
            }
            if (code == 1008 && (low.contains("session") || low.contains("expired") || low.contains("not found"))) {
                return DisconnectAction.CLEAR_RESUME
            }
            return DisconnectAction.RETRY_OR_FALLBACK
        }

        fun buildCandidateOrder(preferred: String): List<String> {
            val clean = preferred.trim().removePrefix("models/")
            return if (clean.isNotEmpty() && clean.contains("live")) {
                (listOf(clean) + LIVE_MODELS).distinct()
            } else {
                LIVE_MODELS
            }
        }

        /**
         * Normalizes a tool's JSON Schema to match Google's strict Gemini Live protobuf Schema:
         * - Uppercase type names (`OBJECT`, `STRING`, `INTEGER`, `NUMBER`, `BOOLEAN`, `ARRAY`)
         * - Returns `null` when an `OBJECT` schema has 0 properties (ESP32 omits `parameters` for 0-arg tools!)
         */
        fun normalizeLiveSchema(raw: JSONObject): JSONObject? {
            val out = JSONObject()
            val rawType = raw.optString("type").trim().uppercase(Locale.US)
            if (rawType.isNotEmpty()) out.put("type", rawType)
            raw.optString("description").takeIf { it.isNotEmpty() }?.let { out.put("description", it) }

            val enumArr = raw.optJSONArray("enum")
            if (enumArr != null && enumArr.length() > 0) out.put("enum", enumArr)

            if (rawType == "OBJECT") {
                val props = raw.optJSONObject("properties")
                if (props == null || props.length() == 0) {
                    return null // Gemini Live rejects OBJECT with empty properties!
                }
                val normProps = JSONObject()
                val keys = props.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val propObj = props.optJSONObject(k) ?: continue
                    val normChild = normalizeLiveSchema(propObj) ?: continue
                    normProps.put(k, normChild)
                }
                if (normProps.length() == 0) return null
                out.put("properties", normProps)

                val req = raw.optJSONArray("required")
                if (req != null && req.length() > 0) out.put("required", req)
            } else if (rawType == "ARRAY") {
                raw.optJSONObject("items")?.let { items ->
                    normalizeLiveSchema(items)?.let { out.put("items", it) }
                }
            }
            return out
        }

        fun buildSetupMessage(
            modelId: String,
            voiceName: String,
            systemPrompt: String,
            tools: List<Tool>,
            includeVadTuning: Boolean = true,
            includeCompression: Boolean = true,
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

            if (includeCompression) {
                // Exact ESP32 AgentSession.cpp structure: triggerTokens + slidingWindow.targetTokens!
                setup.put(
                    "contextWindowCompression",
                    JSONObject()
                        .put("triggerTokens", 15500)
                        .put("slidingWindow", JSONObject().put("targetTokens", 12500))
                )
            }

            if (tools.isNotEmpty()) {
                val decls = JSONArray()
                tools.forEach { t ->
                    val fn = JSONObject()
                        .put("name", t.name)
                        .put("description", t.description)
                    val normParams = normalizeLiveSchema(t.parameters)
                    if (normParams != null) {
                        fn.put("parameters", normParams)
                    }
                    decls.put(fn)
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

            val resumeObj = JSONObject()
            if (!resumeHandle.isNullOrBlank()) {
                resumeObj.put("handle", resumeHandle)
            }
            setup.put("sessionResumption", resumeObj)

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

        /** Live Camera Vision JPEG frame -> Gemini 4 Live (`realtimeInput.video`). */
        fun buildVideoFrameMessage(jpegBytes: ByteArray): String {
            val b64 = Base64.getEncoder().encodeToString(jpegBytes)
            return """{"realtimeInput":{"video":{"mimeType":"image/jpeg","data":"$b64"}}}"""
        }

        /** Uses `realtimeInput.text` (compatible with both gemini-4-live and gemini-3.1-flash-live-preview). */
        fun buildClientTextMessage(text: String, turnComplete: Boolean = true): String {
            return JSONObject().put(
                "realtimeInput",
                JSONObject().put("text", text)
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

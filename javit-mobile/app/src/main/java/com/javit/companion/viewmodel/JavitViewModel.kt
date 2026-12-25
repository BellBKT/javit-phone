package com.javit.companion.viewmodel

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javit.companion.core.action.BkActionBus
import com.javit.companion.core.action.LocalCommandRouter
import com.javit.companion.core.action.LocalIntent
import com.javit.companion.core.agent.Agent
import com.javit.companion.core.agent.Calc
import com.javit.companion.core.agent.Tool
import com.javit.companion.core.agent.Turn
import com.javit.companion.core.ai.GeminiClient
import com.javit.companion.core.ai.GeminiException
import com.javit.companion.core.ai.GeminiLiveClient
import com.javit.companion.core.ai.LiveConnectionState
import com.javit.companion.core.ai.LiveToolCall
import com.javit.companion.core.location.BkLocationProvider
import com.javit.companion.core.log.BkEventLog
import com.javit.companion.core.memory.BkMemoryStore
import com.javit.companion.core.satellite.SatelliteHub
import com.javit.companion.core.satellite.SatelliteProtocol
import com.javit.companion.core.settings.BkSettings
import com.javit.companion.core.settings.BkSettingsStore
import com.javit.companion.core.tasks.BkTasksStore
import com.javit.companion.core.web.BkWebTools
import com.javit.companion.core.web.LiveHudCard
import com.javit.companion.data.audio.BkAudioCoordinator
import com.javit.companion.data.audio.JavitAudioEngine
import com.javit.companion.data.audio.LiveAudioPipeline
import com.javit.companion.data.audio.PhoneVoice
import com.javit.companion.data.local.ChatHistoryStore
import com.javit.companion.data.local.mergeHistory
import com.javit.companion.data.model.ChatMessage
import com.javit.companion.data.model.ConnectionStatus
import com.javit.companion.data.model.DiscoveredBoard
import com.javit.companion.data.net.JavitDiscovery
import com.javit.companion.data.net.JavitTcpClient
import com.javit.companion.launcher.installedApps
import com.javit.companion.launcher.matchApps
import com.javit.companion.launcher.openApp
import com.javit.companion.launcher.openAppTool
import com.javit.companion.security.KeyVault
import com.javit.companion.service.BkReminderReceiver
import com.javit.companion.service.JavitBackgroundService
import com.javit.companion.smarthome.SmartHomeController
import com.javit.companion.storage.AtomicFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Context.dataStore by preferencesDataStore(name = "javit_prefs")

class JavitViewModel(application: Application) : AndroidViewModel(application) {
    private val keyHost = stringPreferencesKey("host")
    private val keySecret = stringPreferencesKey("secret")

    // ---- Core Diagnostics, Vault & Persistent Stores ----
    val eventLog = BkEventLog(File(application.filesDir, "bk_log.jsonl"))
    private val vault = KeyVault(application)
    private val settingsStore = BkSettingsStore(AtomicFileStore(File(application.filesDir, "bk_settings.json")))
    private val _settings = MutableStateFlow(settingsStore.load())
    val settings = _settings.asStateFlow()

    val locationProvider = BkLocationProvider(application)
    val memoryStore = BkMemoryStore(AtomicFileStore(File(application.filesDir, "ltm.jsonl")))
    val tasksStore = BkTasksStore(
        store = AtomicFileStore(File(application.filesDir, "tasks.json")),
        onScheduleAlarm = { item -> BkReminderReceiver.schedule(application, item) },
        onCancelAlarm = { id -> BkReminderReceiver.cancel(application, id) }
    )

    // ---- Legacy Companion (optional ES3C28P main-board remote control) ----
    private val client = JavitTcpClient(viewModelScope)
    private val audioEngine = JavitAudioEngine(viewModelScope)
    private val historyStore = ChatHistoryStore(application)

    val connectionStatus = client.status
    val deviceState = client.deviceState
    val mobileVoiceActive = audioEngine.active
    val mobileTalking = audioEngine.talking
    val mobileSpeaking = audioEngine.speaking
    val micTxPackets = audioEngine.micTxPackets
    val spkRxPackets = audioEngine.spkRxPackets

    // ---- Phone Main Unified Action Bus & Smart Home ----
    val actionBus = BkActionBus()
    val smartHome = SmartHomeController(
        vault = vault,
        settingsStore = settingsStore,
        metaStore = AtomicFileStore(File(application.filesDir, "tuya_meta.json"))
    )

    // ---- Floating Holographic Data Cards & Home GPS Weather Badge ----
    private val _liveCard = MutableStateFlow<LiveHudCard?>(null)
    val liveCard = _liveCard.asStateFlow()

    private val _homeWeatherBadge = MutableStateFlow("")
    val homeWeatherBadge = _homeWeatherBadge.asStateFlow()

    private val geminiRestClient = GeminiClient()
    val webTools = BkWebTools(
        geminiClient = geminiRestClient,
        apiKeyProvider = { vault.get("gemini") },
        defaultCityProvider = { _settings.value.weatherCity },
        gpsProvider = {
            locationProvider.resolveCurrentFix()?.let { Triple(it.lat, it.lon, it.labelTh) }
        },
        googleSearchEnabledProvider = { _settings.value.googleSearchEnabled },
        onDataCard = { card -> _liveCard.value = card },
        log = eventLog
    )

    private val allTools: List<Tool> by lazy {
        listOf(
            Calc.tool,
            openAppTool(application),
            actionBus.openScreenTool(),
            actionBus.goHomeTool(),
            smartHome.smartHomeTool()
        ) + webTools.allTools() + memoryStore.tools() + tasksStore.tools()
    }
    private val toolsByName: Map<String, Tool> by lazy { allTools.associateBy { it.name } }

    // ---- Primary Real-Time Voice Engine: Gemini 4 Live WebSocket + 16kHz/24kHz Audio ----
    val liveClient = GeminiLiveClient(log = eventLog)
    val liveState = liveClient.state
    val liveActiveModel = liveClient.activeModel
    val liveLatencyMs = liveClient.lastLatencyMs

    val liveAudio = LiveAudioPipeline(
        context = application,
        onMicChunk16k = { pcm, count ->
            if (liveClient.isReady()) {
                liveClient.sendAudio16k(pcm, count)
            }
        },
        onSpeechOnset = {
            val pm = application.getSystemService(PowerManager::class.java)
            if (pm != null && !pm.isInteractive) {
                JavitBackgroundService.wakeScreenAndOpenApp(application)
            }
        }
    )

    // ---- Multi-Satellite UDP Hub (UDP 47810/47811 for ESP32-S3 Super Mini + ES3C28P) ----
    val satelliteHub = SatelliteHub(
        log = eventLog,
        onSatelliteCtrl = { ip, code -> handleSatelliteCtrl(ip, code) },
        onSatelliteMic16k = { _, pcm ->
            if (liveClient.isReady()) {
                liveClient.sendAudio16k(pcm, pcm.size)
            } else if (_hasApiKey.value && liveState.value == LiveConnectionState.DISCONNECTED) {
                startLiveSession(withPhoneMic = false)
            }
        }
    )
    val satellitePeers = satelliteHub.peers
    val satelliteRunning = satelliteHub.running

    // ---- Fallback Phone Voice (Tap STT / TTS for text chat) ----
    val audio = BkAudioCoordinator(PhoneVoice(application)) { }
    val voice: PhoneVoice get() = audio.voice

    // Fast REST fallback Agent (gemini-3.5-flash-lite primary, 15s timeout -> never stalls 70s!)
    private val restAgent = Agent(
        client = geminiRestClient,
        tools = allTools,
        systemPrompt = { buildSystemPrompt(forLiveVoice = false) },
        log = eventLog
    )

    // ---- Observable UI Flows ----
    private val _wakeEnabled = MutableStateFlow(false)
    val wakeEnabled = _wakeEnabled.asStateFlow()
    private val _wakeStatusText = MutableStateFlow("ปิดอยู่")
    val wakeStatusText = _wakeStatusText.asStateFlow()
    val wakeLiveRms = liveAudio.micRms
    val wakeCapturing = liveAudio.capturing
    val liveSpeakerRms = liveAudio.speakerRms
    val liveSpeaking = liveAudio.speaking

    private val _liveTranscriptIn = MutableStateFlow("")
    val liveTranscriptIn = _liveTranscriptIn.asStateFlow()
    private val _liveTranscriptOut = MutableStateFlow("")
    val liveTranscriptOut = _liveTranscriptOut.asStateFlow()

    private val _modelReloadKey = MutableStateFlow(0)
    val modelReloadKey = _modelReloadKey.asStateFlow()
    private val _usingCustomModel = MutableStateFlow(File(application.filesDir, "custom_avatar.glb").exists())
    val usingCustomModel = _usingCustomModel.asStateFlow()
    private val _host = MutableStateFlow("")
    val host = _host.asStateFlow()
    private val _secretKey = MutableStateFlow("")
    val secretKey = _secretKey.asStateFlow()
    private val _discovered = MutableStateFlow<List<DiscoveredBoard>>(emptyList())
    val discovered = _discovered.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning = _scanning.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages = _messages.asStateFlow()

    private val _phoneMode = MutableStateFlow(_settings.value.phoneMode)
    val phoneMode = _phoneMode.asStateFlow()
    private val _consolidateMemory = MutableStateFlow(_settings.value.consolidate)
    val consolidateMemory = _consolidateMemory.asStateFlow()
    private val _favoritePackages = MutableStateFlow(_settings.value.favoritePackages)
    val favoritePackages = _favoritePackages.asStateFlow()
    private val _hasApiKey = MutableStateFlow(vault.get("gemini") != null)
    val hasApiKey = _hasApiKey.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _notice = MutableStateFlow("")
    val notice = _notice.asStateFlow()
    private val _selfTestReport = MutableStateFlow("")
    val selfTestReport = _selfTestReport.asStateFlow()
    private val _selfTesting = MutableStateFlow(false)
    val selfTesting = _selfTesting.asStateFlow()

    private val outTranscriptBuf = StringBuilder()
    private val inTranscriptBuf = StringBuilder()

    private fun buildSystemPrompt(forLiveVoice: Boolean): String {
        val s = _settings.value
        val now = SimpleDateFormat("EEEE yyyy-MM-dd HH:mm z", Locale.US).format(Date())
        val styleText = when (s.personaStyle) {
            "friendly" -> "เป็นกันเอง อบอุ่น ช่างคุย อธิบายละเอียดเข้าใจง่ายและสนุกสนาน"
            "concise" -> "ตอบสั้นกระชับ ตรงประเด็น ไม่เยิ่นเย้อ"
            else -> "สุขุม ฉลาด รอบรู้ สไตล์ J.A.R.V.I.S. ตอบคำถามอย่างครบถ้วนเป็นธรรมชาติ"
        }
        val userHint = if (s.userName.isNotBlank()) "ชื่อผู้ใช้คือ \"${s.userName}\"." else ""
        val cityHint = if (s.weatherCity.isNotBlank()) "เมืองสำรองสำหรับอากาศคือ ${s.weatherCity}." else ""
        val coreMem = memoryStore.buildCorePromptSummary(700)
        val memBlock = if (coreMem.isNotEmpty()) "\nความจำสำคัญเกี่ยวกับผู้ใช้:\n$coreMem\n" else ""
        val tuyaHint = if (smartHome.configured()) {
            "คุณควบคุมไฟบ้าน/แอร์ Tuya ได้ด้วย tool smart_home (รองรับชื่อช่องที่ผู้ใช้ตั้งเอง) และเปิดหน้าสวิตช์ไฟด้วย open_screen(screen=\"smart_home\")"
        } else {
            "คุณเปิดหน้าสวิตช์ไฟด้วย open_screen(screen=\"smart_home\") ได้"
        }
        val voiceRule = if (forLiveVoice) {
            "ภาษาหลักคือภาษาไทย: ฟังและตอบเป็นภาษาไทยที่ชัดเจน เป็นธรรมชาติ น้ำเสียงสม่ำเสมอ ไม่ต้องอ่านเครื่องหมาย markdown หรือชื่อ tool ออกเสียง."
        } else {
            "ตอบเป็นภาษาไทยชัดเจน อ่านง่าย."
        }
        return "คุณคือ BK ผู้ช่วย AI ประจำเครื่องบนมือถือ (100% Phone-First) บุคลิก: $styleText เวลาปัจจุบัน: $now. $userHint $cityHint $voiceRule\n" +
            "กฎสำคัญมาก (ห้ามละเมิด):\n" +
            "1) คำถามความรู้ทั่วไปทุกเรื่อง (วิทยาศาสตร์ ประวัติศาสตร์ อาหาร การงาน โค้ด คำแนะนำ แปลภาษา ฯลฯ) ให้ตอบจากความรู้ AI ของคุณอย่างละเอียดและฉลาดทันที ห้ามปฏิเสธว่าไม่มีระบบนี้เด็ดขาด!\n" +
            "2) คำถามข้อมูลสด/เรียลไทม์ ให้เรียก tool ที่เกี่ยวข้องทันที ห้ามเดาและห้ามบอกว่ายังไม่ได้เชื่อมต่อ:\n" +
            "- get_weather: สภาพอากาศสด พยากรณ์ 5 วัน และ PM2.5 (ใช้พิกัด GPS จริงของมือถืออัตโนมัติ)\n" +
            "- get_oil_price: ราคาน้ำมันขายปลีกบางจากไทยล่าสุด\n" +
            "- get_market_quote: ราคาทองคำ (พร้อมประมาณทองแท่ง 96.5% บาทละ), BTC, ETH, หุ้นไทย SET/PTT, หุ้นสหรัฐ, USD/THB\n" +
            "- convert_currency: แปลงค่าเงินสด\n" +
            "- get_news: ข่าวล่าสุดประเทศไทยและข่าวตามหัวข้อ\n" +
            "- web_search: ค้นหาข้อมูลสดทุกเรื่องบนอินเทอร์เน็ต (ผลบอล หวย ข้อมูลล่าสุดทุกชนิด)\n" +
            "- calculate: คำนวณตัวเลขทุกครั้ง\n" +
            "- save_memory / recall_memory: บันทึกและค้นความจำระยะยาวของผู้ใช้\n" +
            "- add_task / set_reminder / list_tasks: จดงานและตั้งเตือนเวลาจริง\n" +
            "- open_app / open_screen / go_home: เปิดแอปหรือเปิดหน้าจอ BK ('smart_home','memory','tasks','apps','chat','system')\n" +
            "- $tuyaHint$memBlock"
    }

    // ---- Gemini 4 Live WebSocket Session Lifecycle ----
    fun startLiveSession(withPhoneMic: Boolean = true) {
        val key = vault.get("gemini")
        if (key.isNullOrBlank()) {
            _notice.value = "กรุณาใส่ Gemini API Key ในหน้าตั้งค่าก่อนเริ่มคุยสด"
            return
        }
        val app = getApplication<Application>()
        val s = _settings.value
        _notice.value = ""
        _wakeEnabled.value = withPhoneMic
        _wakeStatusText.value = "กำลังเชื่อม Gemini 4 Live..."
        updateSettings { it.copy(wakeEnabled = withPhoneMic) }

        if (withPhoneMic) {
            JavitBackgroundService.start(app)
            liveAudio.configure(s.micSensitivity, s.micAgcEnabled)
            liveAudio.setMicMuted(false)
            liveAudio.start()
        } else {
            liveAudio.setMicMuted(true)
            liveAudio.start() // Keep 24kHz speaker track ready for phone/satellite mirror
        }

        liveClient.connect(
            apiKey = key,
            preferredModel = s.preferredModel,
            voiceName = s.liveVoiceName,
            tools = allTools,
            systemPrompt = { buildSystemPrompt(forLiveVoice = true) },
            listener = object : GeminiLiveClient.Listener {
                override fun onReady(modelId: String) {
                    _wakeStatusText.value = "เชื่อมต่อ $modelId พร้อมคุยสด"
                    _notice.value = ""
                }

                override fun onAudio24k(pcm: ShortArray) {
                    // Route 24kHz Gemini Live voice directly to active ESP32 Satellite and/or Xiaomi 11T Pro speakers!
                    if (satelliteHub.activePeerIp() != null) {
                        satelliteHub.sendSpeaker24kToActive(pcm)
                    }
                    if (satelliteHub.shouldMirrorOnPhone()) {
                        liveAudio.enqueueSpeaker24k(pcm)
                    }
                }

                override fun onInputTranscript(text: String) {
                    inTranscriptBuf.append(text)
                    _liveTranscriptIn.value = inTranscriptBuf.toString().trim()
                }

                override fun onOutputTranscript(text: String) {
                    outTranscriptBuf.append(text)
                    _liveTranscriptOut.value = outTranscriptBuf.toString().trim()
                }

                override fun onInterrupted() {
                    liveAudio.flushSpeaker()
                    satelliteHub.sendCtrlToActive(SatelliteProtocol.CTRL_SPEAK_END)
                    outTranscriptBuf.clear()
                    _liveTranscriptOut.value = ""
                }

                override fun onTurnComplete() {
                    satelliteHub.sendCtrlToActive(SatelliteProtocol.CTRL_SPEAK_END)
                    val uText = inTranscriptBuf.toString().trim()
                    val aText = outTranscriptBuf.toString().trim()
                    inTranscriptBuf.clear()
                    outTranscriptBuf.clear()
                    if (uText.isNotEmpty()) appendMessage(ChatMessage(role = 'u', text = uText))
                    if (aText.isNotEmpty()) appendMessage(ChatMessage(role = 'a', text = aText))
                }

                override fun onToolCalls(calls: List<LiveToolCall>) {
                    viewModelScope.launch(Dispatchers.IO) {
                        _busy.value = true
                        val replies = calls.map { call ->
                            val tool = toolsByName[call.name]
                            val res = if (tool == null) {
                                JSONObject().put("error", "unknown tool ${call.name}")
                            } else {
                                runCatching { tool.run(call.args) }
                                    .getOrElse { e -> JSONObject().put("error", e.message ?: "tool failed") }
                            }
                            call to res
                        }
                        liveClient.sendToolResponses(replies)
                        _busy.value = false
                    }
                }

                override fun onError(message: String) {
                    liveAudio.stop()
                    _wakeEnabled.value = false
                    _notice.value = message
                    _wakeStatusText.value = "หยุดทำงาน (ตรวจ Log)"
                    updateSettings { it.copy(wakeEnabled = false) }
                    JavitBackgroundService.stop(app)
                }

                override fun onDisconnected(reason: String) {
                    liveAudio.stop()
                    _wakeEnabled.value = false
                    _notice.value = reason
                    _wakeStatusText.value = "หยุดเชื่อมต่อแล้ว"
                    updateSettings { it.copy(wakeEnabled = false) }
                    JavitBackgroundService.stop(app)
                }
            }
        )
    }

    fun stopLiveSession() {
        liveClient.disconnect()
        liveAudio.stop()
        _wakeEnabled.value = false
        _wakeStatusText.value = "ปิดอยู่"
        _liveTranscriptIn.value = ""
        _liveTranscriptOut.value = ""
        updateSettings { it.copy(wakeEnabled = false) }
        JavitBackgroundService.stop(getApplication())
    }

    fun toggleLiveVoice() {
        if (liveState.value == LiveConnectionState.READY || liveState.value == LiveConnectionState.CONNECTING) {
            if (liveSpeaking.value) {
                // Single tap while speaking -> instant barge-in interrupt!
                liveAudio.flushSpeaker()
                return
            }
            stopLiveSession()
        } else {
            startLiveSession(withPhoneMic = true)
        }
    }

    fun setMobileWakeEnabled(enabled: Boolean) {
        if (enabled) startLiveSession(withPhoneMic = true)
        else stopLiveSession()
    }

    fun dismissLiveCard() {
        _liveCard.value = null
    }

    fun toggleAvatarFaceMode() {
        updateSettings { it.copy(avatarFaceMode = !it.avatarFaceMode) }
    }

    private fun handleSatelliteCtrl(ip: String, code: Byte) {
        when (code) {
            SatelliteProtocol.CTRL_START -> {
                eventLog.info("SAT", "Satellite $ip START talking")
                if (!liveClient.isReady() && _hasApiKey.value) {
                    startLiveSession(withPhoneMic = false)
                }
                liveAudio.flushSpeaker()
            }
            SatelliteProtocol.CTRL_STOP -> {
                liveClient.sendAudioStreamEnd()
            }
            SatelliteProtocol.CTRL_INTERRUPT -> {
                liveAudio.flushSpeaker()
                satelliteHub.sendCtrlToActive(SatelliteProtocol.CTRL_SPEAK_END)
            }
        }
    }

    // ---- Settings & Diagnostics ----
    fun updateSettings(transform: (BkSettings) -> BkSettings) {
        val next = settingsStore.update(transform)
        _settings.value = next
        _phoneMode.value = next.phoneMode
        _consolidateMemory.value = next.consolidate
        _favoritePackages.value = next.favoritePackages
        liveAudio.configure(next.micSensitivity, next.micAgcEnabled)
        audio.voice.configureTts(next.ttsSpeed, next.ttsPitch)
        satelliteHub.configure(next.satelliteKey, next.satelliteMirrorPhone)
        if (next.satelliteHubEnabled && !satelliteHub.running.value) satelliteHub.start()
        else if (!next.satelliteHubEnabled && satelliteHub.running.value) satelliteHub.stop()
    }

    fun setPhoneMode(on: Boolean) = updateSettings { it.copy(phoneMode = on) }
    fun setConsolidateMemory(on: Boolean) = updateSettings { it.copy(consolidate = on) }

    fun toggleFavoriteApp(packageName: String) {
        val current = _favoritePackages.value.toMutableList()
        if (packageName in current) current.remove(packageName) else current.add(packageName)
        updateSettings { it.copy(favoritePackages = current) }
    }

    fun setApiKey(key: String) {
        try {
            vault.put("gemini", key.trim())
            _notice.value = ""
            eventLog.info("SYSTEM", "Gemini API key updated")
        } catch (_: Exception) {
            _notice.value = "บันทึก API key ไม่สำเร็จ"
        }
        _hasApiKey.value = vault.get("gemini") != null
    }

    fun refreshHomeWeather(forceGps: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!locationProvider.hasPermission() && _settings.value.weatherCity.isBlank()) {
                _homeWeatherBadge.value = "📍 แตะอนุญาต GPS"
                return@launch
            }
            if (forceGps) locationProvider.resolveCurrentFix(forceRefresh = true)
            val wx = runCatching { webTools.runWeather("") }.getOrNull() ?: return@launch
            if (!wx.has("error")) {
                val loc = wx.optString("location").take(18)
                val temp = wx.optJSONObject("now")?.optDouble("temp_c", Double.NaN) ?: Double.NaN
                if (!temp.isNaN()) {
                    _homeWeatherBadge.value = "📍 ${String.format(Locale.US, "%.0f°C", temp)} $loc"
                }
            }
        }
    }

    fun testTts() {
        val s = _settings.value
        audio.voice.configureTts(s.ttsSpeed, s.ttsPitch)
        audio.voice.speak("สวัสดีครับ บีเคเวอร์ชัน 1.0 พร้อมทำงานด้วย Gemini 4 Live แล้วครับ")
    }

    fun clearEventLog() {
        eventLog.clear()
        eventLog.info("SYSTEM", "Log cleared by user")
    }

    fun runSystemSelfTest() {
        if (_selfTesting.value) return
        _selfTesting.value = true
        _selfTestReport.value = "กำลังทดสอบระบบทั้งหมด..."
        viewModelScope.launch(Dispatchers.IO) {
            val lines = mutableListOf<String>()
            val key = vault.get("gemini")
            if (key.isNullOrBlank()) {
                lines += "❌ Gemini API: ยังไม่ได้ใส่ API Key"
            } else {
                val t0 = System.currentTimeMillis()
                runCatching {
                    restAgent.reply(key, listOf(Turn('u', "ตอบสั้นๆ ว่า OK")))
                }.onSuccess {
                    lines += "✅ Gemini REST Fallback: ผ่าน (${System.currentTimeMillis() - t0}ms)"
                }.onFailure { e ->
                    lines += "❌ Gemini REST: ${e.message}"
                }
            }
            lines += "● Gemini Live สถานะ: ${liveState.value} (${liveActiveModel.value})"

            val gps = locationProvider.resolveCurrentFix()
            lines += if (gps != null) "✅ GPS: ${gps.labelTh} (${String.format(Locale.US, "%.3f,%.3f", gps.lat, gps.lon)})"
            else "⚪ GPS: ยังไม่ได้อนุญาตตำแหน่ง (ใช้เมืองเริ่มต้น)"

            run {
                val t0 = System.currentTimeMillis()
                val wx = webTools.weatherTool().run(JSONObject())
                val dt = System.currentTimeMillis() - t0
                lines += if (wx.has("error")) "❌ อากาศ: ${wx.optString("error")}"
                else "✅ อากาศ (${wx.optString("location")}): ${wx.optJSONObject("now")?.optDouble("temp_c")}°C (${dt}ms)"
            }
            run {
                val t0 = System.currentTimeMillis()
                val oil = webTools.oilPriceTool().run(JSONObject())
                val dt = System.currentTimeMillis() - t0
                lines += if (oil.has("error")) "❌ น้ำมัน: ${oil.optString("error")}"
                else "✅ น้ำมันบางจาก: ${oil.optJSONArray("prices")?.length() ?: 0} ชนิด (${dt}ms)"
            }
            lines += if (satelliteHub.running.value) {
                "✅ Satellite Hub (UDP 47810): เปิดอยู่ (${satellitePeers.value.count { it.isOnline() }} บอร์ดออนไลน์)"
            } else {
                "⚪ Satellite Hub: ปิดอยู่"
            }
            if (smartHome.configured()) {
                val t0 = System.currentTimeMillis()
                runCatching { smartHome.refreshBlocking() }.onSuccess { list ->
                    lines += "✅ Tuya Smart Home: ${list.size} อุปกรณ์ (${System.currentTimeMillis() - t0}ms)"
                }.onFailure { e ->
                    lines += "❌ Tuya: ${e.message}"
                }
            } else {
                lines += "⚪ Tuya: ยังไม่ได้ตั้งค่า"
            }

            _selfTestReport.value = lines.joinToString("\n")
            _selfTesting.value = false
        }
    }

    // ---- Smart Home (Tuya) ----
    fun saveTuyaCredentials(accessId: String, accessSecret: String, region: String) {
        smartHome.saveCredentials(accessId, accessSecret, region)
        refreshSmartHome()
    }

    fun clearTuyaCredentials() = smartHome.clearCredentials()

    fun importTuyaConfig(uri: Uri) {
        viewModelScope.launch {
            _notice.value = try {
                val msg = withContext(Dispatchers.IO) {
                    val stream = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw IllegalArgumentException("เปิดไฟล์ไม่ได้")
                    val bytes = stream.use { it.readBytes() }
                    if (bytes.size > 256 * 1024) throw IllegalArgumentException("ไฟล์ใหญ่เกิน 256 KB")
                    smartHome.importTuyaJson(bytes.toString(Charsets.UTF_8))
                }
                if (smartHome.configured()) smartHome.refresh()
                msg
            } catch (e: Exception) {
                e.message ?: "ไฟล์ tuya.json อ่านไม่ได้"
            }
        }
    }

    fun refreshSmartHome() {
        viewModelScope.launch { smartHome.refresh() }
    }

    fun toggleSmartDevice(deviceId: String, channel: Int = 1) {
        viewModelScope.launch { smartHome.toggleDevice(deviceId, channel) }
    }

    fun setSmartBrightness(deviceId: String, pct: Int) {
        viewModelScope.launch { smartHome.setBrightness(deviceId, pct) }
    }

    fun setSmartAc(deviceId: String, power: Boolean? = null, temp: Int? = null, mode: String? = null, fan: String? = null) {
        viewModelScope.launch { smartHome.setAc(deviceId, power, temp, mode, fan) }
    }

    fun setSmartChannelNames(deviceId: String, names: Map<Int, String>) {
        viewModelScope.launch(Dispatchers.IO) { smartHome.setChannelNames(deviceId, names) }
    }

    // ---- Memory & Tasks UI actions ----
    fun addMemory(text: String, category: String = "fact") {
        viewModelScope.launch(Dispatchers.IO) { runCatching { memoryStore.add(text, category) } }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch(Dispatchers.IO) { memoryStore.delete(id) }
    }

    fun addTask(title: String, inMinutes: Int = 0) {
        viewModelScope.launch(Dispatchers.IO) {
            val due = if (inMinutes > 0) System.currentTimeMillis() + inMinutes * 60_000L else 0L
            runCatching { tasksStore.addTask(title, due) }
        }
    }

    fun toggleTaskDone(id: String) {
        viewModelScope.launch(Dispatchers.IO) { tasksStore.toggleDone(id) }
    }

    fun deleteTask(id: String) {
        viewModelScope.launch(Dispatchers.IO) { tasksStore.delete(id) }
    }

    /** Primary Mic Button: uses Gemini 4 Live real-time voice! */
    fun talk() = toggleLiveVoice()

    private fun askGeminiRest(history: List<ChatMessage>) {
        val key = vault.get("gemini") ?: return
        _busy.value = true
        _notice.value = ""
        viewModelScope.launch {
            try {
                val answer = withContext(Dispatchers.IO) {
                    restAgent.reply(key, history.map { Turn(it.role, it.text) })
                }
                appendMessage(ChatMessage(role = 'a', text = answer))
                if (_settings.value.autoSpeak) audio.speakIfRequested(answer)
                else audio.clearPendingSpeech()
            } catch (e: GeminiException) {
                audio.clearPendingSpeech()
                _notice.value = e.message.orEmpty()
            } finally {
                _busy.value = false
            }
        }
    }

    private fun appendMessage(message: ChatMessage) {
        val updated = (_messages.value + message).takeLast(250)
        _messages.value = updated
        viewModelScope.launch(Dispatchers.IO) { historyStore.save(updated) }
    }

    fun importHistory(uri: Uri) {
        viewModelScope.launch {
            _notice.value = try {
                val text = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)!!
                        .use { it.readBytes().toString(Charsets.UTF_8) }
                }
                val merged = mergeHistory(_messages.value, text)
                _messages.value = merged
                withContext(Dispatchers.IO) { historyStore.save(merged) }
                "นำเข้าประวัติแล้ว (${merged.size} ข้อความ)"
            } catch (_: Exception) {
                "ไฟล์ประวัติอ่านไม่ได้ ข้อมูลเดิมไม่เปลี่ยน"
            }
        }
    }

    init {
        val initCfg = _settings.value
        liveAudio.configure(initCfg.micSensitivity, initCfg.micAgcEnabled)
        audio.voice.configureTts(initCfg.ttsSpeed, initCfg.ttsPitch)
        satelliteHub.configure(initCfg.satelliteKey, initCfg.satelliteMirrorPhone)
        if (initCfg.satelliteHubEnabled) satelliteHub.start()
        eventLog.info("SYSTEM", "BK v1.0.1 started liveModel=${initCfg.preferredModel} voice=${initCfg.liveVoiceName}")

        viewModelScope.launch(Dispatchers.IO) {
            val cached = historyStore.load()
            if (cached.isNotEmpty()) _messages.value = cached
            if (smartHome.configured()) runCatching { smartHome.refreshBlocking() }
            refreshHomeWeather()
        }

        viewModelScope.launch {
            val prefs = getApplication<Application>().dataStore.data.first()
            val savedHost = prefs[keyHost] ?: ""
            val savedSecret = prefs[keySecret] ?: ""
            _host.value = savedHost
            _secretKey.value = savedSecret
            if (savedHost.isNotBlank()) client.connect(savedHost, 47820, savedSecret)
        }

        viewModelScope.launch {
            client.chatEvents.collect { incoming ->
                val list = _messages.value.toMutableList()
                list.add(incoming)
                if (list.size > 250) list.subList(0, list.size - 250).clear()
                _messages.value = list
                viewModelScope.launch(Dispatchers.IO) { historyStore.save(list) }
            }
        }

        // Never auto-open Gemini Live on app launch (prevents unexpected background quota use; user taps Mic when ready)
    }

    fun scanBoards() {
        viewModelScope.launch {
            _scanning.value = true
            _discovered.value = JavitDiscovery.scan()
            _scanning.value = false
        }
    }

    fun connectTo(ip: String, secret: String) {
        val cleanIp = ip.trim()
        val cleanKey = secret.trim()
        _host.value = cleanIp
        _secretKey.value = cleanKey
        viewModelScope.launch {
            getApplication<Application>().dataStore.edit {
                it[keyHost] = cleanIp
                it[keySecret] = cleanKey
            }
        }
        client.connect(cleanIp, 47820, cleanKey)
    }

    fun importCustomGlb(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val dst = File(app.filesDir, "custom_avatar.glb")
                app.contentResolver.openInputStream(uri)?.use { input ->
                    dst.outputStream().use { output -> input.copyTo(output) }
                }
                _usingCustomModel.value = dst.exists()
                _modelReloadKey.value = _modelReloadKey.value + 1
            } catch (_: Exception) {}
        }
    }

    fun resetDefaultGlb() {
        viewModelScope.launch(Dispatchers.IO) {
            val dst = File(getApplication<Application>().filesDir, "custom_avatar.glb")
            if (dst.exists()) dst.delete()
            _usingCustomModel.value = false
            _modelReloadKey.value = _modelReloadKey.value + 1
        }
    }

    fun clearLocalHistory() {
        _messages.value = emptyList()
        viewModelScope.launch(Dispatchers.IO) { historyStore.clear() }
    }

    fun disconnect() {
        audioEngine.stop()
        client.disconnect()
    }

    fun setMobileAudioMode(enabled: Boolean) {
        if (enabled) {
            val ip = _host.value
            if (ip.isNotBlank()) audioEngine.start(ip, _secretKey.value)
        } else {
            audioEngine.stop()
        }
    }

    fun startMobileTalk() {
        if (!audioEngine.active.value && _host.value.isNotBlank()) {
            audioEngine.start(_host.value, _secretKey.value)
        }
        audioEngine.startTalking(autoStopOnSilence = false)
    }

    fun stopMobileTalk() = audioEngine.stopTalking()

    fun sendMessage(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        if (!_phoneMode.value) {
            appendMessage(ChatMessage(role = 'u', text = clean))
            client.sendAsk(clean)
            return
        }
        // 1. Sub-5ms local command router (instant screens / named Tuya switches / clock / app launch)
        if (!_busy.value && tryHandleLocalIntent(clean)) return

        // 2. If Gemini 4 Live WebSocket is ready, send text straight into the Live session (< 0.6s voice + text!)
        if (liveClient.isReady()) {
            appendMessage(ChatMessage(role = 'u', text = clean))
            liveClient.sendClientText(clean, turnComplete = true)
            return
        }

        // 3. Otherwise use fast REST fallback (gemini-3.5-flash-lite, 15s timeout -> never hangs!)
        if (_busy.value || !_hasApiKey.value) return
        appendMessage(ChatMessage(role = 'u', text = clean))
        askGeminiRest(_messages.value)
    }

    private fun tryHandleLocalIntent(text: String): Boolean {
        val intent = LocalCommandRouter.route(text, smartHome.state.value.devices) ?: return false
        when (intent) {
            is LocalIntent.OpenScreen -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                actionBus.openScreen(intent.screen)
                appendMessage(ChatMessage(role = 'a', text = intent.replyTh))
                if (_settings.value.autoSpeak) audio.speakIfRequested(intent.replyTh)
                return true
            }
            is LocalIntent.TellTime -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                val reply = "ตอนนี้เวลา ${SimpleDateFormat("HH:mm", Locale.US).format(Date())} น. ครับ"
                appendMessage(ChatMessage(role = 'a', text = reply))
                if (_settings.value.autoSpeak) audio.speakIfRequested(reply)
                return true
            }
            is LocalIntent.TellDate -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                val reply = "วันนี้${SimpleDateFormat("EEEE ที่ d MMMM yyyy", Locale("th", "TH")).format(Date())} ครับ"
                appendMessage(ChatMessage(role = 'a', text = reply))
                if (_settings.value.autoSpeak) audio.speakIfRequested(reply)
                return true
            }
            is LocalIntent.TellBattery -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                val bm = getApplication<Application>().getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
                val reply = "แบตเตอรี่เหลือ $pct เปอร์เซ็นต์ครับ"
                appendMessage(ChatMessage(role = 'a', text = reply))
                if (_settings.value.autoSpeak) audio.speakIfRequested(reply)
                return true
            }
            is LocalIntent.OpenAppQuery -> {
                val app = getApplication<Application>()
                val found = matchApps(installedApps(app), intent.appName) { it.label }
                if (found.size == 1 && openApp(app, found[0])) {
                    appendMessage(ChatMessage(role = 'u', text = text))
                    val reply = "เปิด ${found[0].label} แล้วครับ"
                    appendMessage(ChatMessage(role = 'a', text = reply))
                    if (_settings.value.autoSpeak) audio.speakIfRequested(reply)
                    return true
                }
                return false
            }
            is LocalIntent.ToggleSwitch -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                _busy.value = true
                viewModelScope.launch {
                    val res = smartHome.setDevicePower(intent.deviceId, intent.on, intent.channel)
                    val reply = if (res.isSuccess) intent.replyTh else res.exceptionOrNull()?.message ?: "สั่งอุปกรณ์ไม่สำเร็จครับ"
                    appendMessage(ChatMessage(role = 'a', text = reply))
                    if (_settings.value.autoSpeak) audio.speakIfRequested(reply)
                    _busy.value = false
                }
                return true
            }
            is LocalIntent.SwitchAll -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                _busy.value = true
                viewModelScope.launch {
                    val targets = smartHome.state.value.devices.filter { it.isSwitchable() && !it.isAc() }
                    var okCount = 0
                    for (d in targets) {
                        val ch = if (d.channels > 1) 0 else 1
                        if (smartHome.setDevicePower(d.id, intent.on, ch).isSuccess) okCount++
                    }
                    val reply = if (okCount > 0) intent.replyTh else "ยังไม่มีสวิตช์ที่สั่งได้ครับ"
                    appendMessage(ChatMessage(role = 'a', text = reply))
                    if (_settings.value.autoSpeak) audio.speakIfRequested(reply)
                    _busy.value = false
                }
                return true
            }
        }
    }

    fun wake() = client.sendCmd("wake")
    fun sleep() = client.sendCmd("sleep")
    fun toggleMic() = client.sendCmd("toggle_mic")
    fun interrupt() = client.sendCmd("interrupt")
    fun setVolume(vol: Int) = client.sendCmd("volume", vol.coerceIn(0, 100))

    override fun onCleared() {
        liveClient.disconnect()
        liveAudio.stop()
        satelliteHub.stop()
        audio.release()
        JavitBackgroundService.stop(getApplication())
        audioEngine.stop()
        client.disconnect()
        super.onCleared()
    }
}

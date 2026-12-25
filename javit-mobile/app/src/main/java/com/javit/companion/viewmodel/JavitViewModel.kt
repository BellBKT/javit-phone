package com.javit.companion.viewmodel

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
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
import com.javit.companion.core.agent.Turn
import com.javit.companion.core.ai.GeminiClient
import com.javit.companion.core.ai.GeminiException
import com.javit.companion.core.log.BkEventLog
import com.javit.companion.core.settings.BkSettings
import com.javit.companion.core.settings.BkSettingsStore
import com.javit.companion.core.web.BkWebTools
import com.javit.companion.data.audio.BkAudioCoordinator
import com.javit.companion.data.audio.JavitAudioEngine
import com.javit.companion.data.audio.JavitWakeListener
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
import com.javit.companion.service.JavitBackgroundService
import com.javit.companion.smarthome.SmartHomeController
import com.javit.companion.storage.AtomicFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Context.dataStore by preferencesDataStore(name = "javit_prefs")

class JavitViewModel(application: Application) : AndroidViewModel(application) {
    private val keyHost = stringPreferencesKey("host")
    private val keySecret = stringPreferencesKey("secret")

    // ---- Core Diagnostics & Persistent Settings ----
    val eventLog = BkEventLog(File(application.filesDir, "bk_log.jsonl"))
    private val vault = KeyVault(application)
    private val settingsStore = BkSettingsStore(AtomicFileStore(File(application.filesDir, "bk_settings.json")))
    private val _settings = MutableStateFlow(settingsStore.load())
    val settings = _settings.asStateFlow()

    // ---- Legacy Companion (kept intact for optional ESP32 board) ----
    private val client = JavitTcpClient(viewModelScope)
    private val audioEngine = JavitAudioEngine(viewModelScope)
    private val historyStore = ChatHistoryStore(application)
    private val wakeListener = JavitWakeListener(
        context = application,
        onSpeechStart = { onFarFieldSpeechStarted() },
        onAudioCaptured = { wav, durMs, peakRms -> onFarFieldAudioCaptured(wav, durMs, peakRms) }
    )

    val connectionStatus = client.status
    val deviceState = client.deviceState
    val mobileVoiceActive = audioEngine.active
    val mobileTalking = audioEngine.talking
    val mobileSpeaking = audioEngine.speaking
    val micTxPackets = audioEngine.micTxPackets
    val spkRxPackets = audioEngine.spkRxPackets
    val wakeStatusText = wakeListener.statusText
    val wakeLiveRms = wakeListener.liveRms
    val wakeCapturing = wakeListener.capturing

    private val _wakeEnabled = MutableStateFlow(false)
    val wakeEnabled = _wakeEnabled.asStateFlow()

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

    // ---- Phone Main (esp32s31-aligned 3-layer core + Unified Action Bus + Full WebTools) ----
    val actionBus = BkActionBus()
    val smartHome = SmartHomeController(
        vault = vault,
        settingsStore = settingsStore,
        metaStore = AtomicFileStore(File(application.filesDir, "tuya_meta.json"))
    )
    val audio = BkAudioCoordinator(PhoneVoice(application)) { pause ->
        val canWake = _phoneMode.value || connectionStatus.value == ConnectionStatus.CONNECTED
        wakeListener.setPaused(pause || !canWake)
    }
    val voice: PhoneVoice get() = audio.voice

    private val geminiClient = GeminiClient()
    val webTools = BkWebTools(
        geminiClient = geminiClient,
        apiKeyProvider = { vault.get("gemini") },
        defaultCityProvider = { _settings.value.weatherCity },
        googleSearchEnabledProvider = { _settings.value.googleSearchEnabled },
        log = eventLog
    )

    private val agent = Agent(
        client = geminiClient,
        tools = listOf(
            Calc.tool,
            openAppTool(application),
            actionBus.openScreenTool(),
            actionBus.goHomeTool(),
            smartHome.smartHomeTool()
        ) + webTools.allTools(),
        systemPrompt = { buildSystemPrompt() },
        preferredModelProvider = { _settings.value.preferredModel },
        log = eventLog
    )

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

    private fun buildSystemPrompt(): String {
        val s = _settings.value
        val now = SimpleDateFormat("EEEE yyyy-MM-dd HH:mm z", Locale.US).format(Date())
        val styleText = when (s.personaStyle) {
            "friendly" -> "เป็นกันเอง อบอุ่น ช่างคุย อธิบายละเอียดเข้าใจง่ายและสนุกสนาน"
            "concise" -> "ตอบสั้นกระชับ ตรงประเด็น ไม่เยิ่นเย้อ"
            else -> "สุขุม ฉลาด รอบรู้ สไตล์ J.A.R.V.I.S. ตอบคำถามอย่างครบถ้วน มีรายละเอียดที่เป็นประโยชน์และเป็นธรรมชาติ"
        }
        val userHint = if (s.userName.isNotBlank()) "ชื่อผู้ใช้คือ \"${s.userName}\"." else ""
        val cityHint = if (s.weatherCity.isNotBlank()) "เมืองเริ่มต้นสำหรับสภาพอากาศคือ ${s.weatherCity}." else ""
        val tuyaHint = if (smartHome.configured()) {
            "คุณควบคุมสวิตช์ไฟ/หลอดไฟ/แอร์ Tuya ได้ด้วย tool smart_home (รองรับชื่อช่องที่ผู้ใช้ตั้งเอง) และเปิดหน้าสวิตช์ไฟด้วย open_screen(screen=\"smart_home\")"
        } else {
            "ผู้ใช้ยังไม่ได้ตั้งค่า Tuya keys แต่คุณเปิดหน้าสวิตช์ไฟด้วย open_screen(screen=\"smart_home\") ได้"
        }
        return "คุณคือ BK ผู้ช่วย AI ประจำเครื่องบนมือถือ (100% Phone-First) บุคลิก: $styleText ตอบเป็นภาษาของผู้ใช้ เวลาปัจจุบัน: $now. $userHint $cityHint " +
            "คุณมีเครื่องมือดึงข้อมูลอินเทอร์เน็ตแบบเรียลไทม์ครบชุด ห้ามบอกว่าไม่มีข้อมูลหรือยังไม่ได้เชื่อมต่อก่อนเรียก tool เด็ดขาด:\n" +
            "- get_weather: สภาพอากาศ พยากรณ์ 5 วัน และค่าฝุ่น PM2.5\n" +
            "- get_oil_price: ราคาน้ำมันขายปลีกไทยล่าสุด (บางจาก บาท/ลิตร)\n" +
            "- get_market_quote: ราคาทองคำ (มีราคาประมาณทองแท่ง 96.5% บาทละด้วย), BTC, ETH, หุ้นไทย SET/PTT, หุ้นสหรัฐ, USD/THB, น้ำมันดิบ\n" +
            "- convert_currency: แปลงค่าเงินสดๆ\n" +
            "- get_news: ข่าวล่าสุดประเทศไทยและข่าวตามหัวข้อ\n" +
            "- web_search: ค้นหาข้อมูลปัจจุบันทุกเรื่องบนอินเทอร์เน็ต (ผลบอล หวย ข้อมูลทั่วไป ความรู้ทุกเรื่อง)\n" +
            "- calculate: คำนวณตัวเลขทุกครั้ง\n" +
            "- open_app: เปิดแอปในเครื่อง, open_screen: เปิดหน้าของ BK ('smart_home','memory','tasks','apps','chat','system'), go_home: กลับหน้าแรก\n" +
            "- $tuyaHint"
    }

    fun updateSettings(transform: (BkSettings) -> BkSettings) {
        val next = settingsStore.update(transform)
        _settings.value = next
        _phoneMode.value = next.phoneMode
        _consolidateMemory.value = next.consolidate
        _favoritePackages.value = next.favoritePackages
        wakeListener.configure(next.micSensitivity, next.micAgcEnabled)
        audio.voice.configureTts(next.ttsSpeed, next.ttsPitch)
        eventLog.info(
            "SYSTEM",
            "settings updated model=${next.preferredModel} micSens=${next.micSensitivity} agc=${next.micAgcEnabled} wakeMode=${next.wakeMode}"
        )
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
            eventLog.error("SYSTEM", "Failed to save Gemini API key")
        }
        _hasApiKey.value = vault.get("gemini") != null
    }

    fun testTts() {
        val s = _settings.value
        audio.voice.configureTts(s.ttsSpeed, s.ttsPitch)
        audio.voice.speak("สวัสดีครับ บีเคพร้อมรับคำสั่งแล้วครับ ทดสอบความเร็วและระดับเสียงพูด")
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

            // 1. Gemini API test
            val key = vault.get("gemini")
            if (key.isNullOrBlank()) {
                lines += "❌ Gemini API: ยังไม่ได้ใส่ API Key"
            } else {
                val t0 = System.currentTimeMillis()
                runCatching {
                    agent.reply(key, listOf(Turn('u', "ตอบสั้นๆ ว่า OK")))
                }.onSuccess {
                    lines += "✅ Gemini (${_settings.value.preferredModel}): ผ่าน (${System.currentTimeMillis() - t0}ms)"
                }.onFailure { e ->
                    lines += "❌ Gemini: ${e.message}"
                }
            }

            // 2. Weather test
            run {
                val t0 = System.currentTimeMillis()
                val wx = webTools.weatherTool().run(org.json.JSONObject())
                val dt = System.currentTimeMillis() - t0
                if (wx.has("error")) lines += "❌ สภาพอากาศ: ${wx.optString("error")}"
                else {
                    val loc = wx.optString("location")
                    val temp = wx.optJSONObject("now")?.optDouble("temp_c", 0.0) ?: 0.0
                    lines += "✅ สภาพอากาศ ($loc): ${"%.1f".format(Locale.US, temp)}°C (${dt}ms)"
                }
            }

            // 3. Oil price test
            run {
                val t0 = System.currentTimeMillis()
                val oil = webTools.oilPriceTool().run(org.json.JSONObject())
                val dt = System.currentTimeMillis() - t0
                if (oil.has("error")) lines += "❌ ราคาน้ำมัน: ${oil.optString("error")}"
                else {
                    val cnt = oil.optJSONArray("prices")?.length() ?: 0
                    lines += "✅ ราคาน้ำมันบางจาก: โหลดได้ $cnt ชนิด (${dt}ms)"
                }
            }

            // 4. Tuya Smart Home test
            if (!smartHome.configured()) {
                lines += "⚪ Tuya Smart Home: ยังไม่ได้ตั้งค่า"
            } else {
                val t0 = System.currentTimeMillis()
                runCatching { smartHome.refreshBlocking() }.onSuccess { list ->
                    lines += "✅ Tuya Smart Home: พบ ${list.size} อุปกรณ์ (${System.currentTimeMillis() - t0}ms)"
                }.onFailure { e ->
                    lines += "❌ Tuya Smart Home: ${e.message}"
                }
            }

            val report = lines.joinToString("\n")
            eventLog.info("SYSTEM", "Self-test done: ${lines.count { it.startsWith("✅") }}/${lines.size} ok")
            _selfTestReport.value = report
            _selfTesting.value = false
        }
    }

    // ---- Smart Home (Tuya) UI actions routed through SmartHomeController ----
    fun saveTuyaCredentials(accessId: String, accessSecret: String, region: String) {
        smartHome.saveCredentials(accessId, accessSecret, region)
        eventLog.info("TUYA", "Credentials saved region=$region")
        refreshSmartHome()
    }

    fun clearTuyaCredentials() {
        smartHome.clearCredentials()
        eventLog.info("TUYA", "Credentials cleared")
    }

    fun importTuyaConfig(uri: Uri) {
        viewModelScope.launch {
            _notice.value = try {
                val msg = withContext(Dispatchers.IO) {
                    val stream = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw IllegalArgumentException("เปิดไฟล์ไม่ได้")
                    val bytes = stream.use { input ->
                        val cap = 256 * 1024
                        val buf = ByteArray(cap + 1)
                        var total = 0
                        while (total <= cap) {
                            val n = input.read(buf, total, buf.size - total)
                            if (n <= 0) break
                            total += n
                        }
                        if (total > cap) throw IllegalArgumentException("ไฟล์ tuya.json ใหญ่เกิน 256 KB")
                        buf.copyOf(total)
                    }
                    smartHome.importTuyaJson(bytes.toString(Charsets.UTF_8))
                }
                if (smartHome.configured()) smartHome.refresh()
                eventLog.info("TUYA", "Imported tuya.json")
                msg
            } catch (e: Exception) {
                eventLog.error("TUYA", "Import failed: ${e.message}")
                e.message ?: "ไฟล์ tuya.json อ่านไม่ได้ ข้อมูลเดิมไม่เปลี่ยน"
            }
        }
    }

    fun refreshSmartHome() {
        viewModelScope.launch {
            val t0 = System.currentTimeMillis()
            val res = smartHome.refresh()
            val dt = System.currentTimeMillis() - t0
            res.onSuccess { eventLog.info("TUYA", "refresh ok count=${it.size}", dt) }
                .onFailure { eventLog.error("TUYA", "refresh fail: ${it.message}", dt) }
        }
    }

    fun toggleSmartDevice(deviceId: String, channel: Int = 1) {
        viewModelScope.launch {
            val t0 = System.currentTimeMillis()
            val res = smartHome.toggleDevice(deviceId, channel)
            val dt = System.currentTimeMillis() - t0
            res.onSuccess { eventLog.info("TUYA", "toggle $deviceId ch=$channel ok", dt) }
                .onFailure { eventLog.error("TUYA", "toggle $deviceId ch=$channel fail: ${it.message}", dt) }
        }
    }

    fun setSmartBrightness(deviceId: String, pct: Int) {
        viewModelScope.launch { smartHome.setBrightness(deviceId, pct) }
    }

    fun setSmartAc(deviceId: String, power: Boolean? = null, temp: Int? = null, mode: String? = null, fan: String? = null) {
        viewModelScope.launch { smartHome.setAc(deviceId, power, temp, mode, fan) }
    }

    fun setSmartChannelNames(deviceId: String, names: Map<Int, String>) {
        viewModelScope.launch(Dispatchers.IO) {
            smartHome.setChannelNames(deviceId, names)
            eventLog.info("TUYA", "Renamed channels for $deviceId (${names.size})")
        }
    }

    /** Mic button: start listening, or stop whatever voice activity is running. */
    fun talk() {
        _notice.value = ""
        audio.toggleTalk(
            onRecognized = { text ->
                eventLog.info("VOICE", "STT ok: ${text.take(80)}")
                setPhoneMode(true)
                sendMessage(text)
            },
            onError = { err ->
                eventLog.warn("VOICE", "STT err: $err")
                _notice.value = err
            }
        )
    }

    private fun askGemini(history: List<ChatMessage>) {
        val key = vault.get("gemini") ?: return
        _busy.value = true
        _notice.value = ""
        viewModelScope.launch {
            try {
                val answer = withContext(Dispatchers.IO) {
                    agent.reply(key, history.map { Turn(it.role, it.text) })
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
        wakeListener.configure(initCfg.micSensitivity, initCfg.micAgcEnabled)
        audio.voice.configureTts(initCfg.ttsSpeed, initCfg.ttsPitch)
        eventLog.info("SYSTEM", "BK v0.9.5 started model=${initCfg.preferredModel} micSens=${initCfg.micSensitivity}")

        viewModelScope.launch(Dispatchers.IO) {
            val cached = historyStore.load()
            if (cached.isNotEmpty()) _messages.value = cached
            if (smartHome.configured()) {
                runCatching { smartHome.refreshBlocking() }
            }
        }
        viewModelScope.launch {
            val prefs = getApplication<Application>().dataStore.data.first()
            val savedHost = prefs[keyHost] ?: ""
            val savedSecret = prefs[keySecret] ?: ""
            _host.value = savedHost
            _secretKey.value = savedSecret
            if (savedHost.isNotBlank()) {
                client.connect(savedHost, 47820, savedSecret)
            }
        }

        viewModelScope.launch {
            client.chatEvents.collect { incoming ->
                val list = _messages.value.toMutableList()
                if (incoming.isHistory) {
                    val dup = list.any {
                        it.role == incoming.role && it.text == incoming.text &&
                            kotlin.math.abs(it.timestampSec - incoming.timestampSec) <= 5
                    }
                    if (dup) return@collect
                    list.add(incoming)
                } else if (list.isNotEmpty() && list.last().role == incoming.role &&
                    (incoming.timestampSec - list.last().timestampSec) <= 3
                ) {
                    val last = list.removeAt(list.lastIndex)
                    list.add(last.copy(text = last.text + incoming.text, timestampSec = incoming.timestampSec))
                } else {
                    list.add(incoming)
                }
                if (list.size > 250) list.subList(0, list.size - 250).clear()
                _messages.value = list
                viewModelScope.launch(Dispatchers.IO) { historyStore.save(list) }
            }
        }

        viewModelScope.launch {
            val hasMic = ContextCompat.checkSelfPermission(
                getApplication(),
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (initCfg.wakeEnabled && hasMic) {
                setMobileWakeEnabled(true)
            }
        }

        viewModelScope.launch {
            combine(
                combine(phoneMode, connectionStatus, busy) { pm, st, b -> Triple(pm, st, b) },
                combine(mobileTalking, mobileSpeaking, audio.listening, audio.speaking) { t, s, pl, ps ->
                    t || s || pl || ps
                }
            ) { (pm, st, isBusy), audioBusy ->
                val canWake = pm || st == ConnectionStatus.CONNECTED
                !canWake || isBusy || audioBusy
            }.collect { shouldPause ->
                wakeListener.setPaused(shouldPause)
            }
        }
    }

    private fun onFarFieldSpeechStarted() {
        // Immediately wake locked/off screen as soon as voice begins
        JavitBackgroundService.wakeScreenAndOpenApp(getApplication())
    }

    private fun onFarFieldAudioCaptured(wavBytes: ByteArray, durationMs: Int, peakRms: Int) {
        viewModelScope.launch {
            eventLog.info("VOICE", "Far-field audio captured ${durationMs}ms peakRms=$peakRms (${wavBytes.size / 1024}KB)")

            if (!_phoneMode.value) {
                if (!audioEngine.active.value && _host.value.isNotBlank()) {
                    audioEngine.start(_host.value, _secretKey.value)
                }
                return@launch
            }

            val key = vault.get("gemini")
            if (key.isNullOrBlank()) {
                _notice.value = "ใส่ Gemini API key ก่อนใช้ฟังระยะไกล"
                return@launch
            }
            if (_busy.value) return@launch

            _busy.value = true
            _notice.value = ""
            try {
                val requireWakeWord = _settings.value.wakeMode == 1
                val historySnapshot = _messages.value.map { Turn(it.role, it.text) }
                val answer = withContext(Dispatchers.IO) {
                    agent.replyAudio(key, historySnapshot, wavBytes, requireWakeWord = requireWakeWord)
                }
                if (answer.isNotBlank()) {
                    appendMessage(ChatMessage(role = 'u', text = "🎙️ (คำสั่งเสียง)"))
                    appendMessage(ChatMessage(role = 'a', text = answer))
                    if (_settings.value.autoSpeak) {
                        audio.requestSpeakNextReply()
                        audio.speakIfRequested(answer)
                    }
                } else {
                    eventLog.info("VOICE", "Ignored ambient audio (wakeMode=1)")
                }
            } catch (e: GeminiException) {
                audio.clearPendingSpeech()
                _notice.value = e.message.orEmpty()
            } finally {
                _busy.value = false
            }
        }
    }

    fun setMobileWakeEnabled(enabled: Boolean) {
        _wakeEnabled.value = enabled
        updateSettings { it.copy(wakeEnabled = enabled) }
        val app = getApplication<Application>()
        if (enabled) {
            JavitBackgroundService.start(app)
            if (!_phoneMode.value && !audioEngine.active.value && _host.value.isNotBlank()) {
                audioEngine.start(_host.value, _secretKey.value)
            }
        } else {
            JavitBackgroundService.stop(app)
        }
        wakeListener.setEnabled(enabled)
        eventLog.info("VOICE", "Hands-free far-field listening=$enabled")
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
        if (clean.isBlank()) {
            audio.clearPendingSpeech()
            return
        }
        if (!_phoneMode.value) {
            appendMessage(ChatMessage(role = 'u', text = clean))
            client.sendAsk(clean)
            return
        }
        // Sub-5ms local fast-intent path (instant screen/switch/app/clock commands!)
        if (!_busy.value && tryHandleLocalIntent(clean)) {
            return
        }
        if (_busy.value || !_hasApiKey.value) {
            audio.clearPendingSpeech()
            return
        }
        appendMessage(ChatMessage(role = 'u', text = clean))
        askGemini(_messages.value)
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
                _notice.value = ""
                viewModelScope.launch {
                    val t0 = System.currentTimeMillis()
                    val res = smartHome.setDevicePower(intent.deviceId, intent.on, intent.channel)
                    val dt = System.currentTimeMillis() - t0
                    res.onSuccess { eventLog.info("TUYA", "voice ${intent.deviceName} ch=${intent.channel} on=${intent.on}", dt) }
                        .onFailure { eventLog.error("TUYA", "voice ${intent.deviceName} fail: ${it.message}", dt) }
                    val reply = if (res.isSuccess) intent.replyTh
                    else res.exceptionOrNull()?.message ?: "สั่งอุปกรณ์ไม่สำเร็จครับ"
                    appendMessage(ChatMessage(role = 'a', text = reply))
                    if (_settings.value.autoSpeak) audio.speakIfRequested(reply)
                    _busy.value = false
                }
                return true
            }
            is LocalIntent.SwitchAll -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                _busy.value = true
                _notice.value = ""
                viewModelScope.launch {
                    val targets = smartHome.state.value.devices.filter { it.isSwitchable() && !it.isAc() }
                    var okCount = 0
                    for (d in targets) {
                        val ch = if (d.channels > 1) 0 else 1
                        if (smartHome.setDevicePower(d.id, intent.on, ch).isSuccess) okCount++
                    }
                    eventLog.info("TUYA", "voice switchAll on=${intent.on} count=$okCount")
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
        audio.release()
        JavitBackgroundService.stop(getApplication())
        wakeListener.destroy()
        audioEngine.stop()
        client.disconnect()
        super.onCleared()
    }
}

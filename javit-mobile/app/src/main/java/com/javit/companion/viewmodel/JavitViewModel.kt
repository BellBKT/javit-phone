package com.javit.companion.viewmodel

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.os.BatteryManager
import com.javit.companion.core.action.BkActionBus
import com.javit.companion.core.action.LocalCommandRouter
import com.javit.companion.core.action.LocalIntent
import com.javit.companion.core.agent.Agent
import com.javit.companion.core.agent.Calc
import com.javit.companion.core.agent.Turn
import com.javit.companion.core.ai.GeminiClient
import com.javit.companion.core.ai.GeminiException
import com.javit.companion.core.settings.BkSettingsStore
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
import kotlinx.coroutines.delay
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

    // ---- Legacy Companion (kept intact for optional ESP32 board) ----
    private val client = JavitTcpClient(viewModelScope)
    private val audioEngine = JavitAudioEngine(viewModelScope)
    private val historyStore = ChatHistoryStore(application)
    private val wakeListener = JavitWakeListener(application) { _, remainder ->
        onMobileWakeTriggered(remainder)
    }

    val connectionStatus = client.status
    val deviceState = client.deviceState
    val mobileVoiceActive = audioEngine.active
    val mobileTalking = audioEngine.talking
    val mobileSpeaking = audioEngine.speaking
    val micTxPackets = audioEngine.micTxPackets
    val spkRxPackets = audioEngine.spkRxPackets
    val wakeStatusText = wakeListener.statusText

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

    // ---- Phone Main (esp32s31-aligned 3-layer core + Unified Action Bus) ----
    private val vault = KeyVault(application)
    private val settingsStore = BkSettingsStore(AtomicFileStore(File(application.filesDir, "bk_settings.json")))
    private val initialSettings = settingsStore.load()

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

    private val agent = Agent(
        client = GeminiClient(),
        tools = listOf(
            Calc.tool,
            openAppTool(application),
            actionBus.openScreenTool(),
            actionBus.goHomeTool(),
            smartHome.smartHomeTool()
        ),
        systemPrompt = {
            val now = SimpleDateFormat("EEEE yyyy-MM-dd HH:mm z", Locale.US).format(Date())
            val tuyaHint = if (smartHome.configured()) {
                "คุณควบคุมสวิตช์ไฟ/หลอดไฟ/แอร์ Tuya ได้ด้วย tool smart_home และเปิดหน้าสวิตช์ไฟด้วย open_screen(screen=\"smart_home\")"
            } else {
                "ผู้ใช้ยังไม่ได้ตั้งค่า Tuya keys แต่คุณยังเปิดหน้าสวิตช์ไฟด้วย open_screen(screen=\"smart_home\") เพื่อให้ผู้ใช้กดตั้งค่าได้"
            }
            "คุณคือ BK ผู้ช่วย AI ประจำเครื่องบนมือถือ (100% Phone-First) สุขุม เป็นมิตร ตอบเป็นภาษาของผู้ใช้ กระชับ เวลาปัจจุบัน: $now. " +
                "ใช้ tool calculate กับการคำนวณทุกครั้ง, open_app เมื่อให้เปิดแอปในเครื่อง, " +
                "open_screen เมื่อผู้ใช้สั่งเปิดหน้าจอของ BK เช่น หน้าสวิตช์ไฟ Tuya ('smart_home'), ความจำ ('memory'), งาน ('tasks'), แอปทั้งหมด ('apps'), แชท ('chat'), ตั้งค่า ('system') และ go_home เมื่อให้กลับหน้าแรก. " +
                "$tuyaHint. ตอนนี้ระบบความจำระยะยาวและตั้งเตือนอัตโนมัติกำลังพัฒนาในรอบถัดไป อย่าอ้างว่าบันทึกความจำหรือตั้งเตือนสำเร็จแล้ว"
        }
    )

    private val _phoneMode = MutableStateFlow(initialSettings.phoneMode)
    val phoneMode = _phoneMode.asStateFlow()
    private val _consolidateMemory = MutableStateFlow(initialSettings.consolidate)
    val consolidateMemory = _consolidateMemory.asStateFlow()
    private val _favoritePackages = MutableStateFlow(initialSettings.favoritePackages)
    val favoritePackages = _favoritePackages.asStateFlow()
    private val _hasApiKey = MutableStateFlow(vault.get("gemini") != null)
    val hasApiKey = _hasApiKey.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _notice = MutableStateFlow("")
    val notice = _notice.asStateFlow()

    fun setPhoneMode(on: Boolean) {
        _phoneMode.value = on
        viewModelScope.launch(Dispatchers.IO) {
            settingsStore.update { it.copy(phoneMode = on) }
        }
    }

    fun setConsolidateMemory(on: Boolean) {
        _consolidateMemory.value = on
        viewModelScope.launch(Dispatchers.IO) {
            settingsStore.update { it.copy(consolidate = on) }
        }
    }

    fun toggleFavoriteApp(packageName: String) {
        val current = _favoritePackages.value.toMutableList()
        if (packageName in current) current.remove(packageName) else current.add(packageName)
        _favoritePackages.value = current
        viewModelScope.launch(Dispatchers.IO) {
            settingsStore.update { it.copy(favoritePackages = current) }
        }
    }

    fun setApiKey(key: String) {
        try {
            vault.put("gemini", key.trim())
            _notice.value = ""
        } catch (_: Exception) {
            _notice.value = "บันทึก API key ไม่สำเร็จ"
        }
        _hasApiKey.value = vault.get("gemini") != null
    }

    // ---- Smart Home (Tuya) UI actions routed through SmartHomeController ----
    fun saveTuyaCredentials(accessId: String, accessSecret: String, region: String) {
        smartHome.saveCredentials(accessId, accessSecret, region)
        refreshSmartHome()
    }

    fun clearTuyaCredentials() {
        smartHome.clearCredentials()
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
                msg
            } catch (e: Exception) {
                e.message ?: "ไฟล์ tuya.json อ่านไม่ได้ ข้อมูลเดิมไม่เปลี่ยน"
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

    /** Mic button: start listening, or stop whatever voice activity is running. */
    fun talk() {
        _notice.value = ""
        audio.toggleTalk(
            onRecognized = { text ->
                setPhoneMode(true)
                sendMessage(text)
            },
            onError = { err -> _notice.value = err }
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
                audio.speakIfRequested(answer)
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
        viewModelScope.launch(Dispatchers.IO) {
            val cached = historyStore.load()
            if (cached.isNotEmpty()) _messages.value = cached
            // Preload Tuya devices in background so Home HUD chips & instant voice switch commands are ready immediately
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
            if (initialSettings.wakeEnabled && hasMic) {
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

    private fun onMobileWakeTriggered(remainderCommand: String) {
        viewModelScope.launch {
            JavitBackgroundService.wakeScreenAndOpenApp(getApplication())
            try {
                val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
                tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 130)
                delay(160)
                tg.release()
            } catch (_: Throwable) {}

            // Phone Main mode (100% standalone, no ESP32 board needed!)
            if (_phoneMode.value) {
                if (!_hasApiKey.value) {
                    _notice.value = "ใส่ Gemini API key ก่อนใช้คำปลุกบนมือถือ"
                    return@launch
                }
                if (remainderCommand.length >= 3) {
                    // One-shot wake + command: e.g. "บีเค เปิดหน้าสวิตช์ไฟ"
                    audio.requestSpeakNextReply()
                    sendMessage(remainderCommand)
                } else {
                    delay(120)
                    talk()
                }
                return@launch
            }

            // Legacy ESP32 Companion mode
            if (!audioEngine.active.value) {
                val ip = _host.value
                if (ip.isBlank()) return@launch
                audioEngine.start(ip, _secretKey.value)
                delay(220)
            }
            audioEngine.startTalking(autoStopOnSilence = true)
        }
    }

    fun setMobileWakeEnabled(enabled: Boolean) {
        _wakeEnabled.value = enabled
        viewModelScope.launch(Dispatchers.IO) {
            settingsStore.update { it.copy(wakeEnabled = enabled) }
        }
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
        // Sub-5ms local fast-intent path (no Gemini round-trip for instant screen/switch/app/clock commands!)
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
                audio.speakIfRequested(intent.replyTh)
                return true
            }
            is LocalIntent.TellTime -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                val reply = "ตอนนี้เวลา ${SimpleDateFormat("HH:mm", Locale.US).format(Date())} น. ครับ"
                appendMessage(ChatMessage(role = 'a', text = reply))
                audio.speakIfRequested(reply)
                return true
            }
            is LocalIntent.TellDate -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                val reply = "วันนี้${SimpleDateFormat("EEEE ที่ d MMMM yyyy", Locale("th", "TH")).format(Date())} ครับ"
                appendMessage(ChatMessage(role = 'a', text = reply))
                audio.speakIfRequested(reply)
                return true
            }
            is LocalIntent.TellBattery -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                val bm = getApplication<Application>().getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
                val reply = "แบตเตอรี่เหลือ $pct เปอร์เซ็นต์ครับ"
                appendMessage(ChatMessage(role = 'a', text = reply))
                audio.speakIfRequested(reply)
                return true
            }
            is LocalIntent.OpenAppQuery -> {
                val app = getApplication<Application>()
                val found = matchApps(installedApps(app), intent.appName) { it.label }
                if (found.size == 1 && openApp(app, found[0])) {
                    appendMessage(ChatMessage(role = 'u', text = text))
                    val reply = "เปิด ${found[0].label} แล้วครับ"
                    appendMessage(ChatMessage(role = 'a', text = reply))
                    audio.speakIfRequested(reply)
                    return true
                }
                return false
            }
            is LocalIntent.ToggleSwitch -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                _busy.value = true
                _notice.value = ""
                viewModelScope.launch {
                    val res = smartHome.setDevicePower(intent.deviceId, intent.on, intent.channel)
                    val reply = if (res.isSuccess) intent.replyTh
                    else res.exceptionOrNull()?.message ?: "สั่งอุปกรณ์ไม่สำเร็จครับ"
                    appendMessage(ChatMessage(role = 'a', text = reply))
                    audio.speakIfRequested(reply)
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
                    val reply = if (okCount > 0) intent.replyTh else "ยังไม่มีสวิตช์ที่สั่งได้ครับ"
                    appendMessage(ChatMessage(role = 'a', text = reply))
                    audio.speakIfRequested(reply)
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

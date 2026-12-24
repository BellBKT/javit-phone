package com.javit.companion.viewmodel

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javit.companion.core.agent.Agent
import com.javit.companion.core.agent.Calc
import com.javit.companion.core.agent.Turn
import com.javit.companion.core.ai.GeminiClient
import com.javit.companion.core.ai.GeminiException
import com.javit.companion.data.audio.JavitAudioEngine
import com.javit.companion.data.local.mergeHistory
import com.javit.companion.data.audio.JavitWakeListener
import com.javit.companion.data.audio.PhoneVoice
import com.javit.companion.data.local.ChatHistoryStore
import com.javit.companion.data.model.ChatMessage
import com.javit.companion.data.model.ConnectionStatus
import com.javit.companion.data.model.DiscoveredBoard
import com.javit.companion.data.net.JavitDiscovery
import com.javit.companion.data.net.JavitTcpClient
import com.javit.companion.launcher.openAppTool
import com.javit.companion.security.KeyVault
import com.javit.companion.service.JavitBackgroundService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val Context.dataStore by preferencesDataStore(name = "javit_prefs")

class JavitViewModel(application: Application) : AndroidViewModel(application) {
    private val keyHost = stringPreferencesKey("host")
    private val keySecret = stringPreferencesKey("secret")

    private val client = JavitTcpClient(viewModelScope)
    private val audioEngine = JavitAudioEngine(viewModelScope)
    private val historyStore = ChatHistoryStore(application)
    private val wakeListener = JavitWakeListener(application) { onMobileWakeTriggered() }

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

    // ---- Phone Main: the phone talks to Gemini itself, no board needed ----
    private val vault = KeyVault(application)
    private val phonePrefs = application.getSharedPreferences("javit_phone", Context.MODE_PRIVATE)
    private val agent = Agent(GeminiClient(), listOf(Calc.tool, openAppTool(application)), {
        val now = SimpleDateFormat("EEEE yyyy-MM-dd HH:mm z", Locale.US).format(Date())
        "คุณคือ BK ผู้ช่วยส่วนตัว สุขุม เป็นมิตร ตอบเป็นภาษาของผู้ใช้ กระชับ เวลาปัจจุบัน: $now. " +
            "ใช้ tool calculate กับการคำนวณทุกครั้ง และ open_app เมื่อผู้ใช้ให้เปิดแอป ตอนนี้คุณยังควบคุมอุปกรณ์ ตั้งเตือน หรือจำข้อมูลข้ามบทสนทนาไม่ได้ อย่าอ้างว่าทำได้"
    })
    private val _phoneMode = MutableStateFlow(phonePrefs.getBoolean("phone_mode", true))
    val phoneMode = _phoneMode.asStateFlow()
    private val _hasApiKey = MutableStateFlow(vault.get("gemini") != null)
    val hasApiKey = _hasApiKey.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _notice = MutableStateFlow("")
    val notice = _notice.asStateFlow()

    fun setPhoneMode(on: Boolean) {
        _phoneMode.value = on
        phonePrefs.edit().putBoolean("phone_mode", on).apply()
    }

    fun setApiKey(key: String) {
        try {
            vault.put("gemini", key.trim())
            _notice.value = ""
        } catch (e: Exception) {
            _notice.value = "บันทึก API key ไม่สำเร็จ"
        }
        _hasApiKey.value = vault.get("gemini") != null
    }

    val voice = PhoneVoice(application)
    private var speakAnswer = false

    /** Mic button: start listening, or stop whatever voice activity is running. */
    fun talk() {
        if (voice.listening.value || voice.speaking.value) {
            voice.stop()
            resumeWake()
            return
        }
        _notice.value = ""
        wakeListener.setPaused(true) // the board wake word would hold the same microphone
        voice.listen { text, error ->
            resumeWake()
            if (text == null) {
                _notice.value = error
            } else {
                setPhoneMode(true)
                speakAnswer = true
                sendMessage(text)
            }
        }
    }

    private fun resumeWake() = wakeListener.setPaused(connectionStatus.value != ConnectionStatus.CONNECTED)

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
                if (speakAnswer) voice.speak(answer)
            } catch (e: GeminiException) {
                _notice.value = e.message.orEmpty()
            } finally {
                speakAnswer = false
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
            } catch (e: Exception) {
                "ไฟล์ประวัติอ่านไม่ได้ ข้อมูลเดิมไม่เปลี่ยน"
            }
        }
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val cached = historyStore.load()
            if (cached.isNotEmpty()) _messages.value = cached
        }
        viewModelScope.launch {
            val prefs = getApplication<Application>().dataStore.data.first()
            val savedHost = prefs[keyHost] ?: ""
            val savedSecret = prefs[keySecret] ?: ""
            _host.value = savedHost
            _secretKey.value = savedSecret
            if (savedHost.isNotBlank()) {
                client.connect(savedHost, 47820, savedSecret)
            } else {
                scanBoards()
            }
        }

        viewModelScope.launch {
            client.chatEvents.collect { incoming ->
                val list = _messages.value.toMutableList()
                // กรองข้อความซ้ำเวลาซิงก์ประวัติย้อนหลังจาก ESP32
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

        // หยุดฟังคำปลุกชั่วคราวเมื่อกำลังส่งเสียง, AI กำลังตอบ, หรือยังไม่ได้เชื่อมต่อบอร์ดหลัก
        viewModelScope.launch {
            combine(connectionStatus, mobileTalking, mobileSpeaking) { st, talk, spk ->
                st != ConnectionStatus.CONNECTED || talk || spk
            }.collect { shouldPause ->
                wakeListener.setPaused(shouldPause)
            }
        }
    }

    private fun onMobileWakeTriggered() {
        viewModelScope.launch {
            // ปลุกหน้าจอมือถือและเด้งเปิดหน้าแรกของแอป (Iron Man 3D) ขึ้นมาเหนือจอล็อคทันที!
            JavitBackgroundService.wakeScreenAndOpenApp(getApplication())

            // ส่งเสียงติ๊งสั้น ๆ ยืนยันว่าได้ยินคำปลุก
            try {
                val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
                tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 140)
                delay(180)
                tg.release()
            } catch (_: Throwable) {}

            // เปิดโหมดมือถืออัตโนมัติถ้ายังไม่เปิด แล้วเริ่มอัดเสียงแบบหยุดเองเมื่อเงียบ (Auto-VAD)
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
        val app = getApplication<Application>()
        if (enabled) {
            JavitBackgroundService.start(app)
            if (!audioEngine.active.value && _host.value.isNotBlank()) {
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

    /** สลับโหมดเสียงระหว่างบอร์ดหลัก (Robot) กับมือถือ (Mobile Handover) */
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
        if (_phoneMode.value && (_busy.value || !_hasApiKey.value)) return
        appendMessage(ChatMessage(role = 'u', text = clean))
        if (_phoneMode.value) askGemini(_messages.value) else client.sendAsk(clean)
    }

    fun wake() = client.sendCmd("wake")
    fun sleep() = client.sendCmd("sleep")
    fun toggleMic() = client.sendCmd("toggle_mic")
    fun interrupt() = client.sendCmd("interrupt")
    fun setVolume(vol: Int) = client.sendCmd("volume", vol.coerceIn(0, 100))

    override fun onCleared() {
        voice.release()
        JavitBackgroundService.stop(getApplication())
        wakeListener.destroy()
        audioEngine.stop()
        client.disconnect()
        super.onCleared()
    }
}

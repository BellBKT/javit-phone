package com.javit.companion.viewmodel

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.OpenableColumns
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
import com.javit.companion.core.audio.CapyNanoTtsEngine
import com.javit.companion.core.backup.BkBackupManager
import com.javit.companion.core.camera.BkCameraEngine
import com.javit.companion.core.camera.BkEzvizCameraHelper
import com.javit.companion.core.camera.BkIpCamera
import com.javit.companion.core.flasher.BkEspFlasher
import com.javit.companion.core.flasher.DetectedUsbBoard
import com.javit.companion.core.flasher.FirmwareCatalogItem
import com.javit.companion.core.flasher.FlashProgress
import com.javit.companion.core.hardware.BkIrBlaster
import com.javit.companion.core.hardware.BkIrStore
import com.javit.companion.core.hardware.CustomIrButton
import com.javit.companion.core.hardware.CustomIrRemote
import com.javit.companion.core.hardware.BkProximitySensor
import com.javit.companion.core.location.BkLocationProvider
import com.javit.companion.core.log.BkEventLog
import com.javit.companion.core.log.BkTelemetryLogPolicy
import com.javit.companion.core.market.BkMarketClient
import com.javit.companion.core.market.MarketPriceAlert
import com.javit.companion.core.media.AmbientSoundKind
import com.javit.companion.core.media.BkAmbientAudioEngine
import com.javit.companion.core.media.BkYouTubeSearch
import com.javit.companion.core.media.YouTubeTrack
import com.javit.companion.core.memory.BkMemoryStore
import com.javit.companion.core.routines.BkRoutine
import com.javit.companion.core.routines.BkRoutineStore
import com.javit.companion.core.scheduler.BkClockAlarm
import com.javit.companion.core.scheduler.BkCountdownTimer
import com.javit.companion.core.scheduler.BkTimerAlarmHelper
import com.javit.companion.core.satellite.BkSatellitePreRollQueue
import com.javit.companion.core.satellite.BkSatelliteWavFallback
import com.javit.companion.core.satellite.BkTwincoreBridge
import com.javit.companion.core.satellite.BkTwincorePayload
import com.javit.companion.core.satellite.RemoteReleaseInfo
import com.javit.companion.core.satellite.SatelliteBoardConfig
import com.javit.companion.core.satellite.SatelliteHub
import com.javit.companion.core.satellite.SatelliteProtocol
import com.javit.companion.core.satellite.SatelliteRemoteClient
import com.javit.companion.core.satellite.SatelliteTtsBroadcaster
import kotlinx.coroutines.runBlocking
import com.javit.companion.core.settings.BkSettings
import com.javit.companion.core.settings.BkSettingsStore
import com.javit.companion.core.studio.BkWebStudioServer
import com.javit.companion.core.tasks.BkTasksStore
import com.javit.companion.core.web.BkWebTools
import com.javit.companion.core.web.LiveHudCard
import com.javit.companion.data.audio.BkAudioCoordinator
import com.javit.companion.data.audio.BkSfxEngine
import com.javit.companion.data.audio.BkSfxKind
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
import com.javit.companion.launcher.readHardwareVitals
import com.javit.companion.launcher.readPhoneTelemetry
import com.javit.companion.security.KeyVault
import com.javit.companion.service.BkReminderReceiver
import com.javit.companion.service.BkRoutineReceiver
import com.javit.companion.service.JavitBackgroundService
import com.javit.companion.smarthome.SmartHomeController
import com.javit.companion.storage.AtomicFileStore
import com.javit.companion.ui.avatar3d.AvatarAnimState
import com.javit.companion.ui.avatar3d.AvatarTuning
import com.javit.companion.ui.avatar3d.BkAvatarCatalog
import com.javit.companion.ui.avatar3d.BkAvatarEntry
import com.javit.companion.ui.avatar3d.BkGodotBridge
import com.javit.companion.ui.home.BkMusicPlayerState
import com.javit.companion.ui.nav.BkScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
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

    val sfx = BkSfxEngine().apply { enabled = _settings.value.sfxEnabled }
    val locationProvider = BkLocationProvider(application)
    val irStore = BkIrStore(AtomicFileStore(File(application.filesDir, "ir_remotes.json")))
    val irBlaster = BkIrBlaster(application, eventLog, irStore)
    val espFlasher = BkEspFlasher(application)
    val satelliteRemote = SatelliteRemoteClient()
    private val _usbBoards = MutableStateFlow<List<DetectedUsbBoard>>(emptyList())
    val usbBoards = _usbBoards.asStateFlow()
    private val _flashProgress = MutableStateFlow(FlashProgress("พร้อมใช้งาน", 0))
    val flashProgress = _flashProgress.asStateFlow()
    private val _boardConfigs = MutableStateFlow<Map<String, SatelliteBoardConfig>>(emptyMap())
    val boardConfigs = _boardConfigs.asStateFlow()
    private val _latestBoardVersions = MutableStateFlow<Map<String, String>>(
        mapOf(
            SatelliteBoardConfig.BOARD_ES3C28P to "2.3.1",
            SatelliteBoardConfig.BOARD_S3_MINI to "0.5.5"
        )
    )
    val latestBoardVersions = _latestBoardVersions.asStateFlow()
    private val _latestBoardReleases = MutableStateFlow<Map<String, RemoteReleaseInfo>>(emptyMap())
    val latestBoardReleases = _latestBoardReleases.asStateFlow()
    private val _boardConfigBusy = MutableStateFlow(false)
    val boardConfigBusy = _boardConfigBusy.asStateFlow()
    val backupManager = BkBackupManager(application.filesDir)
    val avatarCatalog = BkAvatarCatalog(
        internalAvatarsDir = File(application.filesDir, "avatars"),
        externalAvatarsDir = application.getExternalFilesDir("avatars"),
        legacyCustomFile = File(application.filesDir, "custom_avatar.glb"),
        store = AtomicFileStore(File(application.filesDir, "avatar_catalog.json"))
    )
    val avatars = avatarCatalog.avatars
    val selectedAvatarId = avatarCatalog.selectedId
    val selectedAvatarTuning = avatarCatalog.selectedTuning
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
        metaStore = AtomicFileStore(File(application.filesDir, "tuya_meta.json")),
        log = eventLog
    )

    // ---- D3: Routines & Daily Schedules ----
    val routineStore = BkRoutineStore(
        store = AtomicFileStore(File(application.filesDir, "routines.json")),
        onScheduleRoutine = { r -> BkRoutineReceiver.schedule(application, r) },
        onCancelRoutine = { id -> BkRoutineReceiver.cancel(application, id) },
        onExecuteRoutine = { r -> executeRoutineBlocking(r) }
    )

    // ---- Floating Holographic Data Cards & Home GPS Weather Badge ----
    private val _liveCard = MutableStateFlow<LiveHudCard?>(null)
    val liveCard = _liveCard.asStateFlow()
    private var liveCardDismissJob: Job? = null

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
        onDataCard = { card -> showLiveCard(card, autoDismissMs = 12_000L) },
        log = eventLog
    )

    // ---- C1 + C6-b: Live Camera Vision & Sentry Motion ----
    val cameraEngine = BkCameraEngine(
        context = application,
        sentryDir = File(application.filesDir, "sentry"),
        log = eventLog,
        onVisionJpeg = { jpeg ->
            if (liveClient.isReady()) {
                liveClient.sendVideoFrameJpeg(jpeg)
            }
        },
        onSentryMotion = { file ->
            sfx.play(BkSfxKind.SATELLITE)
            triggerAvatarPose(AvatarAnimState.ALERT, 3200L)
            twincoreBridge.pushToast("SENTRY MOTION ALERT")
            showLiveCard(
                LiveHudCard(
                    kind = "SENTRY",
                    tag = "SENTRY MOTION ALERT",
                    title = "ตรวจพบความเคลื่อนไหวหน้ากล้อง!",
                    subtitle = "บันทึกในแกลเลอรี Pictures/BK-Sentry แล้ว (${file.name})"
                ),
                autoDismissMs = 15_000L
            )
            if (_settings.value.autoSpeak) {
                audio.speakNow("ตรวจพบความเคลื่อนไหวหน้ากล้อง บันทึกภาพลงแกลเลอรีแล้วครับ")
            }
        },
        onFaceDetected = { nx, ny ->
            BkGodotBridge.updateFaceLookAt(nx, ny)
        }
    )
    val cameraVisionActive = cameraEngine.visionActive
    val cameraSentryActive = cameraEngine.sentryActive
    val cameraFrontFacing = cameraEngine.useFrontCamera
    val sentryFrontCamera = cameraEngine.sentryUseFrontCamera
    val cameraPreviewJpeg = cameraEngine.lastPreviewJpeg
    val sentryEventCount = cameraEngine.sentryEventCount
    val sentryPhotos = cameraEngine.sentryPhotos

    fun setSentryFrontCamera(front: Boolean) = cameraEngine.setSentryFrontCamera(front)

    fun captureSentrySnapshotNow() {
        val ok = cameraEngine.requestManualSnapshot()
        _notice.value = if (ok) "กำลังถ่ายภาพบันทึกลงแกลเลอรี Pictures/BK-Sentry..."
        else "ยังไม่ได้อนุญาตสิทธิ์กล้อง"
    }

    fun deleteSentryPhoto(file: File) {
        viewModelScope.launch(Dispatchers.IO) {
            cameraEngine.deleteSentryFile(file)
            _notice.value = "ลบภาพ ${file.name} แล้ว"
        }
    }

    fun clearAllSentryPhotos() {
        viewModelScope.launch(Dispatchers.IO) {
            cameraEngine.clearAllSentryFiles()
            _notice.value = "ล้างภาพกล้องเฝ้าบ้านในแอพแล้ว"
        }
    }

    private fun cameraVisionTool(): Tool = Tool(
        name = "camera_vision",
        description = "Control Xiaomi 11T Pro's Live Camera Vision (let BK see through the camera in real time) or Sentry motion detection.",
        parameters = org.json.JSONObject(
            """{
              "type":"object",
              "properties":{
                "action":{"type":"string","enum":["vision_on","vision_off","flip","sentry_on","sentry_off"],"description":"Turn live camera vision on/off, flip front/back camera, or arm/disarm Sentry motion alert"}
              },
              "required":["action"]
            }"""
        )
    ) { args ->
        when (args.optString("action").lowercase()) {
            "vision_on" -> if (cameraEngine.setVisionActive(true)) JSONObject().put("ok", true).put("vision", "on")
            else JSONObject().put("error", "ยังไม่ได้อนุญาตสิทธิ์กล้อง กรุณาแตะปุ่มกล้องบนหน้าโฮม")
            "vision_off" -> {
                cameraEngine.setVisionActive(false)
                JSONObject().put("ok", true).put("vision", "off")
            }
            "flip" -> {
                cameraEngine.toggleFacing()
                JSONObject().put("ok", true).put("facing", if (cameraEngine.useFrontCamera.value) "front" else "back")
            }
            "sentry_on" -> if (cameraEngine.setSentryActive(true)) {
                updateSettings { it.copy(sentryEnabled = true) }
                JSONObject().put("ok", true).put("sentry", "armed")
            } else JSONObject().put("error", "ยังไม่ได้อนุญาตสิทธิ์กล้อง")
            "sentry_off" -> {
                cameraEngine.setSentryActive(false)
                updateSettings { it.copy(sentryEnabled = false) }
                JSONObject().put("ok", true).put("sentry", "off")
            }
            else -> JSONObject().put("error", "action ไม่ถูกต้อง")
        }
    }

    private fun avatarControlTool(): Tool = Tool(
        name = "control_avatar",
        description = "Switch the active 3D robot character on screen (BK, Gundam Unicorn, Arcee Prime, or next/custom model) OR trigger a special 3D animation gesture (wave, powerup, nod, curious, spin, scan).",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "action":{"type":"string","enum":["switch","gesture"],"description":"'switch' to change the 3D robot model, or 'gesture' to make the current robot perform an expressive animation"},
                "target":{"type":"string","description":"For switch: 'bk', 'gundam', 'arcee', 'next', or robot name. For gesture: 'wave', 'powerup', 'nod', 'curious', 'spin', or 'scan'"}
              },
              "required":["action","target"]
            }"""
        )
    ) { args ->
        val action = args.optString("action").trim().lowercase()
        val target = args.optString("target").trim()
        val msg = handleAvatarVoiceCommand(action, target)
        JSONObject().put("ok", true).put("message", msg)
    }

    private val allTools: List<Tool> by lazy {
        listOf(
            Calc.tool,
            openAppTool(application),
            actionBus.openScreenTool(),
            actionBus.goHomeTool(),
            smartHome.smartHomeTool(),
            irBlaster.irRemoteTool(),
            cameraVisionTool(),
            avatarControlTool(),
            priceAlertTool(),
            broadcastSatellitesTool(),
            youtubeMusicTool(),
            ambientSoundTool(),
            timerAlarmTool(),
            morningBriefingTool(),
            ezvizCameraTool(),
            marketChartTool()
        ) + webTools.allTools() + memoryStore.tools() + tasksStore.tools() + routineStore.tools()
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
            // NEVER leak phone mic into Gemini while a satellite owns the active turn (prevents infinite echo loop!)
            if (liveClient.isReady() && satelliteHub.activePeerIp() == null) {
                liveClient.sendAudio16k(pcm, count)
            }
        },
        onSpeechOnset = {
            if (satelliteHub.isSatelliteBusy()) return@LiveAudioPipeline
            lastLiveActivityMs = System.currentTimeMillis()
            val pm = application.getSystemService(PowerManager::class.java)
            if (pm != null && !pm.isInteractive) {
                JavitBackgroundService.wakeScreenAndOpenApp(application)
            }
        },
        onSpeechEnded = {
            lastLiveActivityMs = System.currentTimeMillis()
            if (liveClient.isReady() && satelliteHub.activePeerIp() == null) liveClient.markSpeechEnded()
        },
        onStandbyVoiceTrigger = {
            // C3: Local zero-beep VAD detected sustained human speech -> open Gemini 4 Live on demand!
            // Ignore while a satellite is listening/speaking so satellite speaker never self-triggers phone!
            if (_hasApiKey.value && !liveClient.isConnectingOrReady() && !satelliteHub.isSatelliteBusy()) {
                eventLog.info("VOICE", "Standby VAD triggered -> waking Gemini 4 Live")
                sfx.play(BkSfxKind.WAKE)
                startLiveSession(withPhoneMic = true, flushPreRoll = true)
            }
        }
    )

    // ---- A3: Process-Singleton Multi-Satellite UDP Hub (ZERO EADDRINUSE!) ----
    val satelliteHub: SatelliteHub = SatelliteHub.shared
    val satellitePeers = satelliteHub.peers
    val satelliteRunning = satelliteHub.running

    // ---- C6-a: Proximity Hand-Wave Gesture Sensor ----
    private val proximitySensor = BkProximitySensor(application) {
        onProximityHandWave()
    }

    // ---- Live Market (Gold + Stocks + Crypto), Offline Capy Nano TTS v0.3, Media & Timers ----
    val marketClient = BkMarketClient()
    val marketSnapshot = marketClient.snapshot
    val marketLoading = marketClient.loading
    val capyTts = CapyNanoTtsEngine(application, eventLog)
    private val ttsBroadcaster = SatelliteTtsBroadcaster(application, capyTts)
    val twincoreBridge = BkTwincoreBridge(eventLog)
    val twincoreLinkState = twincoreBridge.linkState
    @Volatile
    private var cachedGasohol95Thb: Double = 0.0
    @Volatile
    private var lastOilFetchMs: Long = 0L
    val ambientAudio = BkAmbientAudioEngine { pcm -> satelliteHub.broadcastSpeaker24k(pcm) }
    val ambientState = ambientAudio.state
    private val _musicState = MutableStateFlow(BkMusicPlayerState())
    val musicState = _musicState.asStateFlow()
    private val _activeTimers = MutableStateFlow<List<BkCountdownTimer>>(emptyList())
    val activeTimers = _activeTimers.asStateFlow()
    private val _ringingAlert = MutableStateFlow<String?>(null)
    val ringingAlert = _ringingAlert.asStateFlow()
    private val _activeEzvizCamera = MutableStateFlow<BkIpCamera?>(null)
    val activeEzvizCamera = _activeEzvizCamera.asStateFlow()
    private val _activeMarketChartSymbol = MutableStateFlow<String?>(null)
    val activeMarketChartSymbol = _activeMarketChartSymbol.asStateFlow()
    private val _ezvizInspecting = MutableStateFlow(false)
    val ezvizInspecting = _ezvizInspecting.asStateFlow()
    private val _ezvizInspectResult = MutableStateFlow("")
    val ezvizInspectResult = _ezvizInspectResult.asStateFlow()
    private val _ezvizCaptureSeq = MutableStateFlow(0L)
    val ezvizCaptureSeq = _ezvizCaptureSeq.asStateFlow()
    @Volatile
    private var pendingEzvizFrameLatch: java.util.concurrent.CountDownLatch? = null
    @Volatile
    private var pendingEzvizFrameJpeg: ByteArray? = null
    @Volatile
    private var liveQuotaBlockedUntilMs: Long = 0L
    private val satFallbackBuf = BkSatelliteWavFallback.UtteranceBuffer()
    private val satPreRoll = BkSatellitePreRollQueue()
    @Volatile
    private var satPendingStreamEnd: Boolean = false
    @Volatile
    private var lastSatAudioSentMs: Long = 0L
    @Volatile
    private var lastSatTurnEndMs: Long = 0L
    @Volatile
    private var lastSatStartCtrlMs: Long = 0L
    @Volatile
    private var lastLiveActivityMs: Long = 0L
    @Volatile
    private var musicStartedAtMs: Long = 0L
    @Volatile
    private var lastAiYouTubePlayMs: Long = 0L
    private val ytPlayLock = Any()
    private var musicAutoResumeJob: Job? = null

    // ---- D6: BK Web Studio Local HTTP Server (:8080) ----
    val webStudio = BkWebStudioServer(
        port = BkWebStudioServer.DEFAULT_PORT,
        log = eventLog,
        memoryStore = memoryStore,
        tasksStore = tasksStore,
        routineStore = routineStore,
        smartHome = smartHome,
        satelliteHub = satelliteHub,
        backupManager = backupManager,
        marketProvider = { marketClient.toSatelliteJson() },
        tuyaToggleHandler = { devId, ch -> runBlocking { smartHome.toggleDevice(devId, ch).isSuccess } },
        sentryFilesProvider = { cameraEngine.listSentryFiles() },
        statusProvider = {
            JSONObject()
                .put("version", "2.8.2")
                .put("liveModel", liveActiveModel.value)
                .put("liveState", liveState.value.name)
                .put("weather", _homeWeatherBadge.value)
                .put("vision", cameraVisionActive.value)
                .put("sentry", cameraSentryActive.value)
                .put("standbyGate", liveAudio.standbyArmed.value)
                .put("offlineTts", _settings.value.offlineTtsEngine)
                .put("liveIdleSleepSec", _settings.value.liveIdleSleepSec)
                .put("dndEnabled", _settings.value.dndEnabled)
                .put("musicPlaying", _musicState.value.playing || ambientState.value.active)
                .put("activeTimers", _activeTimers.value.size)
                .put("ezvizCameras", BkEzvizCameraHelper.parseCamerasJson(_settings.value.ezvizCamerasJson).size)
                .put("twincoreLinked", twincoreBridge.linkState.value.isLinked())
        }
    )
    val webStudioRunning = webStudio.running
    val webStudioUrl = webStudio.url

    // ---- Fallback Phone Voice (Tap STT / Capy Nano Offline TTS + Android TTS fallback) ----
    val audio = BkAudioCoordinator(
        voice = PhoneVoice(application),
        pauseWake = { },
        onCustomSpeak = { text -> speakWithOfflineCapy(text) }
    )
    val voice: PhoneVoice get() = audio.voice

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
    val standbyGateArmed = liveAudio.standbyArmed
    val liveSpeakerRms = liveAudio.speakerRms
    val liveSpeaking = liveAudio.speaking

    private val _liveTranscriptIn = MutableStateFlow("")
    val liveTranscriptIn = _liveTranscriptIn.asStateFlow()
    private val _liveTranscriptOut = MutableStateFlow("")
    val liveTranscriptOut = _liveTranscriptOut.asStateFlow()

    private val _modelReloadKey = MutableStateFlow(0)
    val modelReloadKey = _modelReloadKey.asStateFlow()
    private val _loadedAnimCount = MutableStateFlow(9)
    val loadedAnimCount = _loadedAnimCount.asStateFlow()
    private val _transientPose = MutableStateFlow<AvatarAnimState?>(null)
    val transientPose = _transientPose.asStateFlow()
    private var transientPoseJob: Job? = null
    private var tapPoseIdx = 0
    private val _usingCustomModel = MutableStateFlow(avatarCatalog.selectedId.value != BkAvatarCatalog.DEFAULT_ID)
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
            "sichon_south" -> "พูดภาษาใต้สำเนียงและสำนวนคนจังหวัดนครศรีธรรมราช อำเภอสิชล แบบสุภาพ อบอุ่น เป็นกันเอง จังหวะพูดกระชับ รวบคำธรรมชาติแบบคนคอน ใช้คำใต้จริงให้คล่อง (เช่น แหลง, พันพรือ, ม่ายพรือ, แล, แลตะ, หรอย, หรอยแรง, บายใจ, โหม๋เรา, ตอใด, ฮั้น, นิ, เหอ, แรง) เช่น 'เปิดไฟในบ้านให้เรียบร้อยแล้วครับพี่นิ', 'ม่ายพรือครับพี่ มีไรให้ผมช่วยแลอีกบอกได้เลยนิ', 'วันนี้อากาศสิชลมีฝนปรอยๆ ระวังเปียกนะพี่' — และเข้าใจคำสั่งภาษาใต้เข้า Tool ทันที เช่น 'แลกล้อง' = เปิดกล้องวงจรปิด, 'ฟ้าฝนเป็นพันพรือ' = เช็คอากาศ, 'เปิดไฟ/ปิดไฟให้ที' = สั่งไฟ Tuya"
            else -> "สุขุม ฉลาด รอบรู้ สไตล์ J.A.R.V.I.S. ตอบคำถามอย่างครบถ้วนเป็นธรรมชาติ"
        }
        val userHint = if (s.userName.isNotBlank()) "ชื่อผู้ใช้คือ \"${s.userName}\"." else ""
        val cityHint = if (s.weatherCity.isNotBlank()) "เมืองสำรองสำหรับอากาศคือ ${s.weatherCity}." else ""
        val aiName = s.agentName.ifBlank { "BK" }
        val genderRule = when (s.agentGender) {
            "female" -> "เพศและคำลงท้าย: ผู้หญิง — ใช้คำลงท้าย \"ค่ะ/คะ\" เสมอ และรักษาโทนเสียงผู้หญิงโปรไฟล์ ${s.liveVoiceName} ให้สม่ำเสมอ ห้ามเปลี่ยนเป็นครับ"
            "neutral" -> "เพศและคำลงท้าย: สุภาพเป็นกลางตามโปรไฟล์เสียง ${s.liveVoiceName} ให้สม่ำเสมอ"
            else -> "เพศและคำลงท้าย: ผู้ชาย — ใช้คำลงท้าย \"ครับ\" เสมอ และรักษาโทนเสียงผู้ชายโปรไฟล์ ${s.liveVoiceName} ให้สม่ำเสมอ ห้ามเปลี่ยนเป็นค่ะ"
        }
        val coreMem = memoryStore.buildCorePromptSummary(700)
        val memBlock = if (coreMem.isNotEmpty()) "\nความจำสำคัญเกี่ยวกับผู้ใช้:\n$coreMem\n" else ""
        val tuyaHint = if (smartHome.configured()) {
            val tuyaDevs = smartHome.state.value.devices.filter {
                (it.isSwitchable() || it.isAc()) &&
                    !it.name.contains("gateway", ignoreCase = true) &&
                    !it.name.contains("hub", ignoreCase = true)
            }
            val listSummary = if (tuyaDevs.isNotEmpty()) {
                val items = tuyaDevs.flatMap { d ->
                    val ch = d.channels.coerceAtLeast(1)
                    if (ch == 1) {
                        listOf("${d.name}(id=${d.id},ch=1,${if (d.isOn(1)) "ON" else "OFF"})")
                    } else {
                        (1..ch).map { c ->
                            val lbl = d.channelNames[c]?.ifBlank { null } ?: "${d.name}#$c"
                            "$lbl(id=${d.id},ch=$c,${if (d.isOn(c)) "ON" else "OFF"})"
                        }
                    }
                }.take(10).joinToString(", ")
                " รายชื่ออุปกรณ์ไฟบ้านที่มีจริงตอนนี้: [$items] (เรียก smart_home สั่งเปิด/ปิดได้เลยทันทีไม่ต้องเสียเวลา list ซ้ำ)."
            } else ""
            "คุณควบคุมไฟบ้าน/แอร์ Tuya ได้ด้วย tool smart_home เท่านั้น — ห้ามเรียก open_screen(screen=\"smart_home\") เมื่อผู้ใช้แค่สั่งเปิดหรือปิดไฟ (ให้คงอยู่หน้าหุ่นยนต์หลักไว้ เว้นแต่ผู้ใช้สั่งชัดเจนว่า 'เปิดหน้าไฟบ้าน' หรือ 'ขอดูหน้าควบคุมไฟ').$listSummary"
        } else {
            "คุณเปิดหน้าสวิตช์ไฟด้วย open_screen(screen=\"smart_home\") ได้เฉพาะเมื่อผู้ใช้ขอดูหน้าไฟบ้าน"
        }
        val savedCams = BkEzvizCameraHelper.parseCamerasJson(s.ezvizCamerasJson)
        val camListHint = if (savedCams.isNotEmpty()) {
            val camNames = savedCams.joinToString(", ") { "\"${it.name}\"" }
            " กล้องวงจรปิดที่มีจริงในบ้านตอนนี้มี ${savedCams.size} ตัวคือ [$camNames] — เวลาผู้ใช้สั่งเปิด/สลับ/ดูกล้อง ให้จับคู่เข้าชื่อที่มีจริงนี้เท่านั้นและใช้ชื่อที่เปิดจริงในการตอบ."
        } else ""
        val voiceRule = if (forLiveVoice) {
            if (s.personaStyle == "sichon_south") {
                "ภาษาหลักคือภาษาไทยและภาษาใต้ (นครศรีธรรมราช–สิชล) และคำศัพท์ภาษาอังกฤษเท่านั้น — ห้ามถอดเสียงเป็นภาษาเวียดนาม เกาหลี จีน หรือภาษาอื่นเด็ดขาด! เวลาออกเสียงพูดสดให้ดัดจังหวะและหางเสียงให้กระชับ ฉับไว รวบคำออกโทนคนใต้จังหวัดนครศรีธรรมราช–สิชลอย่างเป็นธรรมชาติ ไม่ต้องอ่านเครื่องหมาย markdown หรือชื่อ tool ออกเสียง."
            } else {
                "ภาษาหลักคือภาษาไทย (และคำศัพท์ภาษาอังกฤษเท่านั้น — ห้ามถอดเสียงเป็นภาษาเวียดนาม เกาหลี จีน หรือภาษาอื่นเด็ดขาด หากเสียงพูดไม่ชัดให้ตีความเป็นคำสั่งภาษาไทยที่ใกล้เคียงกับอุปกรณ์ในบ้าน เช่น เปิดไฟ ปิดไฟ กล้องร้าน กล้องศาลา เปิดเพลง). ฟังและตอบเป็นภาษาไทยที่ชัดเจน เป็นธรรมชาติ น้ำเสียงสม่ำเสมอ ไม่ต้องอ่านเครื่องหมาย markdown หรือชื่อ tool ออกเสียง."
            }
        } else {
            "ตอบเป็นภาษาไทยชัดเจน อ่านง่าย."
        }
        val activeSatIp = satelliteHub.activePeerIp()
        val activeRoom = if (activeSatIp != null) satelliteRoomFor(activeSatIp) else ""
        val roomHint = if (activeRoom.isNotBlank()) {
            " ขณะนี้ผู้ใช้เรียกจากบอร์ดรองในห้อง \"$activeRoom\" — หากสั่งเปิด/ปิดไฟหรือแอร์โดยไม่ได้ระบุชื่อห้อง ให้เลือกสั่งอุปกรณ์ในห้อง \"$activeRoom\" ก่อนเป็นอันดับแรก."
        } else ""
        return "คุณคือ \"$aiName\" ผู้ช่วย AI ประจำเครื่องบนมือถือ Xiaomi 11T Pro (100% Phone-First) บุคลิก: $styleText $genderRule เวลาปัจจุบัน: $now. $userHint $cityHint$roomHint$camListHint $voiceRule\n" +
            "กฎสำคัญมาก (ห้ามละเมิด):\n" +
            "1) คำถามความรู้ทั่วไปทุกเรื่อง (วิทยาศาสตร์ ประวัติศาสตร์ อาหาร การงาน โค้ด คำแนะนำ แปลภาษา ฯลฯ) ให้ตอบจากความรู้ AI ของคุณอย่างละเอียดและฉลาดทันที ห้ามปฏิเสธว่าไม่มีระบบนี้เด็ดขาด!\n" +
            "2) คำถามข้อมูลสด/ควบคุมเครื่อง ให้เรียก tool ที่เกี่ยวข้องทันที ห้ามเดาและห้ามบอกว่ายังไม่ได้เชื่อมต่อ:\n" +
            "3) กฎเหล็กห้ามมโน: ทุกครั้งที่ผู้ใช้สั่งเปิด/ปิดไฟ, เปิด/สลับ/ปิดกล้อง, เปิด/หยุดเพลง, ตั้งเวลา หรือควบคุมอุปกรณ์ คุณต้องเรียก Tool จริงในเทิร์นนั้นทุกครั้ง! ห้ามตอบว่า 'เปิดให้แล้ว/ปิดให้แล้ว/สลับให้แล้ว' หากยังไม่ได้เรียก Tool สำเร็จในเทิร์นนี้เด็ดขาด!\n" +
            "- get_weather: สภาพอากาศสด พยากรณ์ 5 วัน และ PM2.5 (ใช้พิกัด GPS จริงของมือถืออัตโนมัติ)\n" +
            "- get_oil_price / get_market_quote / convert_currency / get_news / web_search / calculate\n" +
            "- ir_remote: สั่งรีโมตอินฟราเรด IR Blaster ในตัวเครื่อง (ทีวี Samsung/LG/Sony/TCL, พัดลม Hatari, แอร์รุ่นเก่า)\n" +
            "- camera_vision: เปิด/ปิดกล้องสดให้คุณมองเห็นภาพ (vision_on/vision_off/flip) หรือเปิดโหมดเฝ้าบ้าน (sentry_on/sentry_off)\n" +
            "- control_avatar: เปลี่ยนหุ่น 3D บนหน้าจอ (switch: 'bk','gundam','arcee','next') หรือสั่งหุ่นทำท่าพิเศษ (gesture: 'wave','powerup','nod','curious','spin','scan')\n" +
            "- run_routine / manage_routine: สั่งรันหรือสร้าง Routine บ้านอัจฉริยะ (เช่น 'เข้านอน', 'กลับบ้าน', 'ออกจากบ้าน') และตั้งเวลาประจำวัน\n" +
            "- play_youtube_music: เปิดเพลง/คลิปจาก YouTube ในตัวแอป BK (action: 'play'/'pause'/'resume'/'next'/'stop', query: ชื่อเพลงหรือนักร้อง)\n" +
            "- ambient_sound: เปิดเสียงธรรมชาติกล่อมนอนออฟไลน์ 24kHz (sound: 'rain'/'ocean'/'brown'/'lofi', sleep_minutes, to_satellites: true ถ้าสั่งให้ออกบอร์ดรอง)\n" +
            "- timer_alarm: ตั้งเวลานับถอยหลัง (set_timer) หรือตั้งนาฬิกาปลุก (set_alarm) พร้อมแจ้งเตือนออกเสียงทุกห้อง (เช่น 'อีก 10 นาทีเตือนปิดแก๊ส' หรือ 'ปลุก 6 โมงครึ่ง')\n" +
            "- morning_briefing: รายงานสรุปตอนเช้าแบบ J.A.R.V.I.S. (อากาศสด + ทอง 96.5% + หุ้น + น้ำมัน + ข่าวเด่น 3 เรื่อง) เมื่อผู้ใช้ทักตอนเช้าหรือขอสรุปข่าวประจำวัน\n" +
            "- ezviz_camera: เปิดดูกล้องวงจรปิด EZVIZ / RTSP ในบ้าน (open/close/list) หรือแคปภาพสดจากกล้องให้ AI วิเคราะห์ (inspect) เช่น 'เปิดดูกล้องหน้าบ้าน' หรือ 'ดูกล้องหน้าบ้านให้หน่อย มีใครมาไหม'\n" +
            "- market_chart: เปิดหรือปิดกราฟแท่งเทียนราคาทองคำโลก (XAU/USD) / บิตคอยน์ / หุ้น ลอยขึ้นมาบนหน้าหุ่นยนต์หลักทันที (action: 'open'/'close', symbol: 'ทองคำ'/'BTC'/'NVDA'/'TSLA'/'PTT') เช่น 'เปิดกราฟทองคำ', 'ดูกราฟทองต่างประเทศ', 'เปิดกราฟบิตคอยน์', 'ปิดกราฟ'\n" +
            "- save_memory / recall_memory / add_task / set_reminder / list_tasks\n" +
            "- open_app / open_screen ('smart_home','memory','tasks','apps','chat','system','night_stand','home') / go_home\n" +
            "- $tuyaHint$memBlock"
    }

    // ---- Gemini 4 Live WebSocket Session Lifecycle ----
    fun startLiveSession(withPhoneMic: Boolean = true, flushPreRoll: Boolean = false) {
        val key = vault.get("gemini")
        if (key.isNullOrBlank()) {
            _notice.value = "กรุณาใส่ Gemini API Key ในหน้าตั้งค่าก่อนเริ่มคุยสด"
            return
        }
        val app = getApplication<Application>()
        val s = _settings.value
        _notice.value = ""
        pauseMediaForVoiceTurn()
        _wakeEnabled.value = withPhoneMic
        _wakeStatusText.value = "กำลังเชื่อม Gemini 4 Live..."

        if (withPhoneMic) {
            satelliteHub.clearActiveTalker() // Phone-initiated talk plays on phone speaker
            JavitBackgroundService.start(app)
            liveAudio.configure(s.micSensitivity, s.micAgcEnabled)
            liveAudio.setMicMuted(false)
            liveAudio.setStandbyGate(false)
            liveAudio.start()
        } else {
            liveAudio.setMicMuted(true)
            liveAudio.setStandbyGate(false)
            liveAudio.start()
        }

        liveClient.connect(
            apiKey = key,
            preferredModel = s.preferredModel,
            voiceName = s.liveVoiceName,
            tools = allTools,
            systemPrompt = { buildSystemPrompt(forLiveVoice = true) },
            listener = object : GeminiLiveClient.Listener {
                override fun onReady(modelId: String) {
                    lastLiveActivityMs = System.currentTimeMillis()
                    _wakeStatusText.value = "เชื่อมต่อ $modelId พร้อมคุยสด"
                    _notice.value = ""
                    if (!flushPreRoll) sfx.play(BkSfxKind.WAKE)
                    if (flushPreRoll) {
                        val pre = liveAudio.drainPreRoll()
                        for (chunk in pre) liveClient.sendAudio16k(chunk, chunk.size)
                    }
                    // Flush any buffered satellite speech captured during the ~700-800ms WebSocket handshake!
                    val satPre = satPreRoll.drain()
                    if (satPre.isNotEmpty()) {
                        eventLog.info("SAT", "Flushed ${satPre.size} pre-roll audio chunks to Gemini Live")
                        for (chunk in satPre) liveClient.sendAudio16k(chunk, chunk.size)
                    }
                    if (satPendingStreamEnd) {
                        satPendingStreamEnd = false
                        liveClient.sendAudioStreamEnd()
                    }
                }

                override fun onAudio24k(pcm: ShortArray) {
                    val now = System.currentTimeMillis()
                    lastLiveActivityMs = now
                    if (satelliteHub.activePeerIp() != null) {
                        lastSatAudioSentMs = now
                        satelliteHub.sendSpeaker24kToActive(pcm)
                    }
                    if (satelliteHub.shouldMirrorOnPhone()) {
                        liveAudio.enqueueSpeaker24k(pcm)
                    }
                }

                override fun onInputTranscript(text: String) {
                    lastLiveActivityMs = System.currentTimeMillis()
                    inTranscriptBuf.append(text)
                    _liveTranscriptIn.value = inTranscriptBuf.toString().trim()
                }

                override fun onOutputTranscript(text: String) {
                    lastLiveActivityMs = System.currentTimeMillis()
                    outTranscriptBuf.append(text)
                    _liveTranscriptOut.value = outTranscriptBuf.toString().trim()
                }

                override fun onInterrupted() {
                    lastLiveActivityMs = System.currentTimeMillis()
                    liveAudio.flushSpeaker()
                    satelliteHub.sendCtrlToActive(SatelliteProtocol.CTRL_SPEAK_END)
                    outTranscriptBuf.clear()
                    _liveTranscriptOut.value = ""
                }

                override fun onTurnComplete() {
                    val now = System.currentTimeMillis()
                    lastLiveActivityMs = now
                    if (satelliteHub.activePeerIp() != null) {
                        lastSatTurnEndMs = now
                    }
                    satelliteHub.sendCtrlToActive(SatelliteProtocol.CTRL_SPEAK_END)
                    val uText = inTranscriptBuf.toString().trim()
                    val aText = outTranscriptBuf.toString().trim()
                    inTranscriptBuf.clear()
                    outTranscriptBuf.clear()
                    if (uText.isNotEmpty()) appendMessage(ChatMessage(role = 'u', text = uText))
                    if (aText.isNotEmpty()) appendMessage(ChatMessage(role = 'a', text = aText))
                    scheduleAutoResumeMusicAfterTurn(4_000L)
                }

                override fun onToolCalls(calls: List<LiveToolCall>) {
                    lastLiveActivityMs = System.currentTimeMillis()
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
                        sfx.play(BkSfxKind.TOOL_OK)
                        triggerAvatarPose(AvatarAnimState.HAPPY, 2500L)
                        _busy.value = false
                    }
                }

                override fun onIdleStandby() {
                    // A2 + C3: Google closed idle session -> enter zero-quota Standby cleanly!
                    satelliteHub.clearActiveTalker()
                    sfx.play(BkSfxKind.SLEEP)
                    if (_settings.value.standbyWakeEnabled && withPhoneMic) {
                        liveAudio.setMicMuted(false)
                        liveAudio.setStandbyGate(true)
                        _wakeEnabled.value = true
                        _wakeStatusText.value = "โหมดพักประหยัดโควตา (พูดปลุกได้ทันที)"
                    } else {
                        liveAudio.stop()
                        _wakeEnabled.value = false
                        _wakeStatusText.value = "พัก Standby (ประหยัดโควตา)"
                        if (!_settings.value.satelliteHubEnabled) JavitBackgroundService.stop(app)
                    }
                }

                override fun onError(message: String) {
                    liveAudio.stop()
                    _wakeEnabled.value = false
                    _notice.value = message
                    _wakeStatusText.value = "หยุดทำงาน (ตรวจ Log)"
                    updateSettings { it.copy(wakeEnabled = false) }
                    if (!_settings.value.satelliteHubEnabled) JavitBackgroundService.stop(app)
                    val low = message.lowercase()
                    if (low.contains("429") || low.contains("quota") || low.contains("โควตา")) {
                        liveQuotaBlockedUntilMs = System.currentTimeMillis() + 180_000L
                        if (_settings.value.autoSpeak) {
                            audio.speakNow("โควตาเจมิไนเต็มชั่วคราวครับ แต่ยังสั่งเปิดปิดไฟและใช้งานผ่านระบบสำรองได้ปกติครับ")
                        }
                    }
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
        if (_settings.value.standbyWakeEnabled) {
            liveAudio.setMicMuted(false)
            liveAudio.setStandbyGate(true)
            liveAudio.start()
            _wakeEnabled.value = true
            _wakeStatusText.value = "โหมดพักประหยัดโควตา (พูดปลุกได้ทันที)"
        } else {
            liveAudio.stop()
            _wakeEnabled.value = false
            _wakeStatusText.value = "ปิดอยู่"
            JavitBackgroundService.stop(getApplication())
        }
        sfx.play(BkSfxKind.SLEEP)
        _liveTranscriptIn.value = ""
        _liveTranscriptOut.value = ""
        resumeMusicIfPausedForVoice()
    }

    fun toggleLiveVoice() {
        if (liveClient.isConnectingOrReady()) {
            if (liveSpeaking.value) {
                liveAudio.flushSpeaker()
                return
            }
            stopLiveSession()
        } else {
            startLiveSession(withPhoneMic = true)
        }
    }

    /** C3: Toggle zero-beep quota-saving local VAD Standby Gate. */
    fun setStandbyWakeEnabled(enabled: Boolean) {
        updateSettings { it.copy(standbyWakeEnabled = enabled) }
        val app = getApplication<Application>()
        if (enabled) {
            if (!liveClient.isConnectingOrReady()) {
                JavitBackgroundService.start(app)
                liveAudio.configure(_settings.value.micSensitivity, _settings.value.micAgcEnabled)
                liveAudio.setMicMuted(false)
                liveAudio.setStandbyGate(true)
                liveAudio.start()
                _wakeEnabled.value = true
                _wakeStatusText.value = "โหมดพักประหยัดโควตา (พูดปลุกได้ทันที)"
            }
        } else {
            liveAudio.setStandbyGate(false)
            if (!liveClient.isConnectingOrReady()) {
                liveAudio.stop()
                _wakeEnabled.value = false
                _wakeStatusText.value = "ปิดอยู่"
                JavitBackgroundService.stop(app)
            }
        }
    }

    fun setMobileWakeEnabled(enabled: Boolean) {
        if (enabled) startLiveSession(withPhoneMic = true)
        else {
            updateSettings { it.copy(standbyWakeEnabled = false) }
            stopLiveSession()
        }
    }

    private fun onProximityHandWave() {
        if (!_settings.value.proximityWaveEnabled) return
        eventLog.info("GESTURE", "Proximity hand wave detected")
        if (liveSpeaking.value) {
            liveAudio.flushSpeaker()
            sfx.play(BkSfxKind.SLEEP)
        } else if (liveClient.isConnectingOrReady()) {
            stopLiveSession()
        } else if (_hasApiKey.value) {
            startLiveSession(withPhoneMic = true)
        }
    }

    /** Shows any floating HUD data card (Weather/Oil/Gold/News/Sentry) and auto-dismisses smoothly. */
    fun showLiveCard(card: LiveHudCard, autoDismissMs: Long = 12_000L) {
        _liveCard.value = card
        liveCardDismissJob?.cancel()
        liveCardDismissJob = viewModelScope.launch {
            delay(autoDismissMs.coerceAtLeast(3_000L))
            // If AI is still reading the answer aloud, wait politely until it finishes (+3s grace, max +10s)
            var extraWaited = 0L
            while ((liveSpeaking.value || mobileSpeaking.value) && extraWaited < 10_000L) {
                delay(500L)
                extraWaited += 500L
            }
            if (extraWaited > 0L) delay(3_000L)
            if (_liveCard.value === card) {
                _liveCard.value = null
            }
        }
    }

    fun dismissLiveCard() {
        liveCardDismissJob?.cancel()
        liveCardDismissJob = null
        _liveCard.value = null
    }

    fun toggleAvatarFaceMode() {
        updateSettings { it.copy(avatarFaceMode = !it.avatarFaceMode) }
    }

    // ---- C1 / C6-b Camera Vision & Sentry Controls ----
    fun toggleCameraVision() {
        val next = !cameraEngine.visionActive.value
        if (!cameraEngine.setVisionActive(next)) {
            _notice.value = "กรุณาอนุญาตสิทธิ์กล้องก่อนเปิด Live Camera Vision"
            return
        }
        if (next && !liveClient.isConnectingOrReady() && _hasApiKey.value) {
            startLiveSession(withPhoneMic = true)
        }
    }

    fun toggleCameraFacing() = cameraEngine.toggleFacing()

    fun setSentryEnabled(enabled: Boolean) {
        if (!cameraEngine.setSentryActive(enabled)) {
            _notice.value = "กรุณาอนุญาตสิทธิ์กล้องก่อนเปิดโหมดเฝ้าบ้าน Sentry"
            return
        }
        updateSettings { it.copy(sentryEnabled = enabled) }
    }

    fun setFaceTrackingEnabled(enabled: Boolean) {
        if (enabled && !cameraEngine.hasCameraPermission()) {
            _notice.value = "กรุณาอนุญาตสิทธิ์กล้องก่อนเปิดโหมดหุ่นมองตามใบหน้า"
            return
        }
        updateSettings { it.copy(faceTrackingEnabled = enabled) }
        if (!enabled) {
            cameraEngine.setFaceTrackingActive(false)
        }
    }

    /** Activates low-power front-camera hardware face tracking ONLY while on Home 3D stage and Vision/Sentry are off. */
    fun syncHomeFaceTracking(homeVisible: Boolean) {
        val want = homeVisible &&
            _settings.value.faceTrackingEnabled &&
            !_settings.value.avatarFaceMode &&
            !cameraEngine.visionActive.value &&
            !cameraEngine.sentryActive.value
        cameraEngine.setFaceTrackingActive(want)
    }

    // ---- C2 IR Blaster Controls ----
    fun sendIrPreset(presetId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val r = irBlaster.transmitPreset(presetId)
            if (r.isSuccess) {
                sfx.play(BkSfxKind.IR_SEND)
                _notice.value = "ส่งสัญญาณ IR: ${r.getOrThrow().labelTh}"
            } else {
                _notice.value = r.exceptionOrNull()?.message ?: "ส่ง IR ไม่สำเร็จ"
            }
        }
    }

    fun sendIrRawNec(hex: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val r = irBlaster.transmitRawNec(hex)
            if (r.isSuccess) {
                sfx.play(BkSfxKind.IR_SEND)
                _notice.value = "ส่งสัญญาณ IR: ${r.getOrThrow()}"
            } else {
                _notice.value = r.exceptionOrNull()?.message ?: "ส่ง IR ไม่สำเร็จ"
            }
        }
    }

    fun sendIrSignal(protocol: String, payload: String, freqHz: Int = 38_000, label: String = protocol) {
        viewModelScope.launch(Dispatchers.IO) {
            val r = irBlaster.transmitSignal(protocol, payload, freqHz, label)
            if (r.isSuccess) {
                sfx.play(BkSfxKind.IR_SEND)
                _notice.value = "ยิง IR แล้ว: ${r.getOrThrow()}"
            } else {
                _notice.value = r.exceptionOrNull()?.message ?: "ส่ง IR ไม่สำเร็จ"
            }
        }
    }

    fun sendCustomIrButton(remoteName: String, btn: CustomIrButton) {
        sendIrSignal(btn.protocol, btn.payload, btn.freqHz, "$remoteName · ${btn.name}")
    }

    fun addCustomIrRemote(name: String, category: String): CustomIrRemote {
        val r = irStore.addRemote(name, category)
        _notice.value = "สร้างรีโมท '${r.name}' แล้ว"
        return r
    }

    fun deleteCustomIrRemote(remoteId: String) {
        irStore.deleteRemote(remoteId)
        _notice.value = "ลบรีโมทแล้ว"
    }

    fun saveCustomIrButton(remoteId: String, btn: CustomIrButton) {
        irStore.addOrUpdateButton(remoteId, btn)
        _notice.value = "บันทึกปุ่ม '${btn.name}' แล้ว (สั่งงานด้วยเสียงได้ทันที)"
    }

    fun deleteCustomIrButton(remoteId: String, buttonId: String) {
        irStore.deleteButton(remoteId, buttonId)
    }

    // ---- In-App ESP32 USB-OTG & Wi-Fi OTA Firmware Flasher ----
    fun refreshUsbBoards() {
        _usbBoards.value = espFlasher.listUsbBoards()
    }

    private fun resolveCatalogItem(item: FirmwareCatalogItem): FirmwareCatalogItem =
        BkEspFlasher.resolveWithRelease(item, _latestBoardReleases.value[item.boardType])

    fun downloadAndFlashCatalogUsb(item: FirmwareCatalogItem) {
        if (_flashProgress.value.running) return
        val resolved = resolveCatalogItem(item)
        viewModelScope.launch(Dispatchers.IO) {
            var file = espFlasher.cachedFirmwareFile(resolved)
            if (file == null) {
                val dl = espFlasher.downloadFirmware(resolved) { _flashProgress.value = it }
                file = dl.getOrNull() ?: return@launch
            }
            val bytes = runCatching { file.readBytes() }.getOrElse {
                _flashProgress.value = FlashProgress("อ่านไฟล์ไม่ได้", 0, error = it.message ?: "IO error")
                return@launch
            }
            val t0 = System.currentTimeMillis()
            val res = espFlasher.flashViaUsbOtg(bytes, resolved.flashOffset) { _flashProgress.value = it }
            if (res.isSuccess) {
                sfx.play(BkSfxKind.TOOL_OK)
                _notice.value = res.getOrThrow()
                eventLog.info("OTA", "USB-OTG flash OK: ${resolved.fileName}", System.currentTimeMillis() - t0)
            } else {
                val err = res.exceptionOrNull()?.message ?: "แฟลชไม่สำเร็จ"
                _notice.value = err
                eventLog.error("OTA", "USB-OTG flash failed (${resolved.fileName}): $err", System.currentTimeMillis() - t0)
            }
        }
    }

    fun downloadFirmwareOnly(item: FirmwareCatalogItem) {
        if (_flashProgress.value.running) return
        val resolved = resolveCatalogItem(item)
        viewModelScope.launch(Dispatchers.IO) {
            val res = espFlasher.downloadFirmware(resolved) { _flashProgress.value = it }
            _notice.value = if (res.isSuccess) "โหลด ${resolved.fileName} พร้อมแฟลชแล้ว"
            else res.exceptionOrNull()?.message ?: "ดาวน์โหลดไม่สำเร็จ"
        }
    }

    fun flashCustomBinUsb(uri: Uri, flashOffset: Long) {
        if (_flashProgress.value.running) return
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("เปิดไฟล์ .bin ไม่ได้")
            }.getOrElse {
                _flashProgress.value = FlashProgress("อ่านไฟล์ไม่ได้", 0, error = it.message ?: "Error")
                return@launch
            }
            val res = espFlasher.flashViaUsbOtg(bytes, flashOffset) { _flashProgress.value = it }
            if (res.isSuccess) {
                sfx.play(BkSfxKind.TOOL_OK)
                _notice.value = res.getOrThrow()
            } else {
                _notice.value = res.exceptionOrNull()?.message ?: "แฟลชไม่สำเร็จ"
            }
        }
    }

    fun flashCustomBinWifiOta(boardIp: String, uri: Uri) {
        if (_flashProgress.value.running) return
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("เปิดไฟล์ .bin ไม่ได้")
            }.getOrElse {
                _flashProgress.value = FlashProgress("อ่านไฟล์ไม่ได้", 0, error = it.message ?: "Error")
                return@launch
            }
            val res = espFlasher.flashViaWifiOta(boardIp, bytes) { _flashProgress.value = it }
            if (res.isSuccess) {
                sfx.play(BkSfxKind.TOOL_OK)
                _notice.value = res.getOrThrow()
            } else {
                _notice.value = res.exceptionOrNull()?.message ?: "อัปเดต OTA ไม่สำเร็จ"
            }
        }
    }

    /** 1-Tap Wi-Fi OTA: downloads the live matched `-app.bin` from GitHub Releases and flashes the selected board over Wi-Fi! */
    fun downloadAndFlashCatalogOta(boardIp: String, item: FirmwareCatalogItem) {
        if (_flashProgress.value.running) return
        val resolved = resolveCatalogItem(item)
        viewModelScope.launch(Dispatchers.IO) {
            val dl = espFlasher.downloadOtaApp(resolved) { _flashProgress.value = it }
            val file = dl.getOrNull() ?: return@launch
            val bytes = runCatching { file.readBytes() }.getOrElse {
                _flashProgress.value = FlashProgress("อ่านไฟล์ OTA ไม่ได้", 0, error = it.message ?: "IO error")
                return@launch
            }
            val t0 = System.currentTimeMillis()
            val res = espFlasher.flashViaWifiOta(boardIp, bytes) { _flashProgress.value = it }
            if (res.isSuccess) {
                sfx.play(BkSfxKind.TOOL_OK)
                _notice.value = res.getOrThrow()
                eventLog.info("OTA", "Wi-Fi OTA OK -> $boardIp (${resolved.otaAppFileName ?: resolved.fileName})", System.currentTimeMillis() - t0)
                delay(5_000L)
                fetchSatelliteConfig(boardIp)
            } else {
                val err = res.exceptionOrNull()?.message ?: "อัปเดต OTA ไม่สำเร็จ"
                _notice.value = err
                eventLog.error("OTA", "Wi-Fi OTA failed -> $boardIp: $err", System.currentTimeMillis() - t0)
            }
        }
    }

    // ---- Unified Satellite Remote Config & Live Firmware Version Checker ----
    fun refreshAllSatelliteConfigs() {
        viewModelScope.launch(Dispatchers.IO) {
            _boardConfigBusy.value = true
            // 1. Check latest releases & live `.bin` asset URLs on GitHub for BOTH ES3C28P & S3 Super Mini
            val releases = satelliteRemote.fetchLatestGithubReleases()
            if (releases.isNotEmpty()) {
                _latestBoardReleases.value = _latestBoardReleases.value + releases
                _latestBoardVersions.value = _latestBoardVersions.value + releases.mapValues { it.value.version }
            }
            // 2. Query every discovered satellite board for its current firmware version & settings
            val peers = satellitePeers.value
            val updated = _boardConfigs.value.toMutableMap()
            for (p in peers) {
                val res = satelliteRemote.fetchBoardConfig(p.ip, p.label, p.firmwareVersion)
                if (res.isSuccess) {
                    updated[p.ip] = res.getOrThrow()
                }
            }
            _boardConfigs.value = updated
            _boardConfigBusy.value = false
        }
    }

    fun fetchSatelliteConfig(ip: String, label: String = "", versionHint: String = "") {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            _boardConfigBusy.value = true
            val t0 = System.currentTimeMillis()
            val res = satelliteRemote.fetchBoardConfig(cleanIp, label, versionHint)
            if (res.isSuccess) {
                val cfg = res.getOrThrow()
                _boardConfigs.value = _boardConfigs.value + (cleanIp to cfg)
                _notice.value = "โหลดค่า ${cfg.name} (${if (cfg.firmwareVersion.isNotBlank()) "v${cfg.firmwareVersion}" else "ออนไลน์"}) แล้ว"
                eventLog.info("SAT", "Config read $cleanIp (${cfg.boardType} v${cfg.firmwareVersion})", System.currentTimeMillis() - t0)
            } else {
                val err = res.exceptionOrNull()?.message ?: "timeout"
                _notice.value = "อ่านค่าบอร์ด $cleanIp ไม่สำเร็จ: $err"
                eventLog.warn("SAT", "Config read failed $cleanIp: $err", System.currentTimeMillis() - t0)
            }
            _boardConfigBusy.value = false
        }
    }

    fun saveSatelliteConfig(cfg: SatelliteBoardConfig) {
        viewModelScope.launch(Dispatchers.IO) {
            _boardConfigBusy.value = true
            // Auto-attach phone's real GPS lat/lon for ES3C28P live weather clock!
            val enriched = if (cfg.boardType == SatelliteBoardConfig.BOARD_ES3C28P) {
                val gps = runCatching { locationProvider.resolveCurrentFix() }.getOrNull()
                if (gps != null) cfg.copy(lat = gps.lat, lon = gps.lon) else cfg
            } else cfg
            val t0 = System.currentTimeMillis()
            val res = satelliteRemote.saveBoardConfig(enriched)
            if (res.isSuccess) {
                _boardConfigs.value = _boardConfigs.value + (enriched.ip to enriched)
                sfx.play(BkSfxKind.TOOL_OK)
                _notice.value = res.getOrThrow()
                eventLog.info("SAT", "Config saved ${enriched.ip} (${enriched.boardType} rot=${enriched.rotation} brt=${enriched.brightness})", System.currentTimeMillis() - t0)
            } else {
                val err = res.exceptionOrNull()?.message ?: "ส่งการตั้งค่าไม่สำเร็จ"
                _notice.value = err
                eventLog.error("SAT", "Config save failed ${enriched.ip}: $err", System.currentTimeMillis() - t0)
            }
            _boardConfigBusy.value = false
        }
    }

    fun beepSatellite(ip: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = satelliteRemote.playTestBeep(ip)
            _notice.value = res.getOrElse { "ทดสอบเสียงไม่สำเร็จ: ${it.message}" }
        }
    }

    fun rebootSatellite(ip: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = satelliteRemote.rebootBoard(ip)
            _notice.value = res.getOrElse { "สั่งรีสตาร์ตไม่สำเร็จ: ${it.message}" }
        }
    }

    // ---- D3 Routine Execution & Management ----
    fun runRoutine(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = routineStore.runById(id)
            sfx.play(BkSfxKind.TOOL_OK)
            _notice.value = msg
        }
    }

    fun toggleRoutineSchedule(id: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { routineStore.setScheduleEnabled(id, enabled) }
    }

    fun addQuickRoutine(name: String, actionType: String, target: String, hour: Int, minute: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val act = when (actionType) {
                "tuya_all_off" -> com.javit.companion.core.routines.RoutineAction("tuya_all_off")
                "tuya_all_on" -> com.javit.companion.core.routines.RoutineAction("tuya_all_on")
                "night_stand" -> com.javit.companion.core.routines.RoutineAction("night_stand", value = "on")
                else -> com.javit.companion.core.routines.RoutineAction("tuya_switch", target = target, value = actionType)
            }
            routineStore.upsert(
                BkRoutine(
                    id = "rt_${System.currentTimeMillis()}",
                    name = name,
                    voiceTrigger = name,
                    scheduleHour = hour,
                    scheduleMinute = minute,
                    scheduleEnabled = hour in 0..23,
                    actions = listOf(act)
                )
            )
        }
    }

    fun deleteRoutine(id: String) {
        viewModelScope.launch(Dispatchers.IO) { routineStore.delete(id) }
    }

    private fun executeRoutineBlocking(routine: BkRoutine): String {
        val done = mutableListOf<String>()
        eventLog.info("ROUTINE", "Running '${routine.name}' (${routine.actions.size} steps)")
        for (act in routine.actions) {
            when (act.type) {
                "tuya_all_off", "tuya_all_on" -> {
                    val turnOn = act.type == "tuya_all_on"
                    if (smartHome.configured()) {
                        val list = smartHome.state.value.devices.ifEmpty {
                            runCatching { smartHome.refreshBlocking() }.getOrDefault(emptyList())
                        }
                        var ok = 0
                        for (d in list.filter { it.isSwitchable() && !it.isAc() }) {
                            val ch = if (d.channels > 1) 0 else 1
                            val r = smartHome.runToolBlocking(
                                JSONObject().put("action", "set").put("name", d.id).put("channel", ch)
                                    .put("value", if (turnOn) "on" else "off")
                            )
                            if (!r.has("error")) ok++
                        }
                        done += if (turnOn) "เปิดไฟ $ok จุด" else "ปิดไฟ $ok จุด"
                    }
                }
                "tuya_switch" -> {
                    if (smartHome.configured() && act.target.isNotEmpty()) {
                        val r = smartHome.runToolBlocking(
                            JSONObject().put("action", "set").put("name", act.target)
                                .put("value", act.value.ifBlank { "on" })
                        )
                        done += if (r.has("error")) r.optString("error") else "${act.target}=${act.value}"
                    }
                }
                "ir_preset" -> {
                    val r = irBlaster.transmitPreset(act.target)
                    done += if (r.isSuccess) r.getOrThrow().labelTh else (r.exceptionOrNull()?.message ?: "IR error")
                }
                "night_stand" -> {
                    if (act.value == "off") actionBus.goHome()
                    else actionBus.openScreen(BkScreen.NightStand)
                    done += if (act.value == "off") "ออกจากโหมดกลางคืน" else "เข้าโหมดนาฬิกากลางคืน"
                }
                "speak" -> {
                    if (act.value.isNotEmpty() && _settings.value.autoSpeak) {
                        audio.voice.speak(act.value)
                        if (_settings.value.satelliteBroadcastAlerts) {
                            broadcastAnnouncementToSatellites(act.value)
                        }
                    }
                }
            }
        }
        return "รัน '${routine.name}' แล้ว: ${done.joinToString(" · ").ifEmpty { "สำเร็จ" }}"
    }

    // ---- E3: 1-Click Full Backup & Restore ZIP ----
    fun exportBackupZip(uri: Uri) {
        viewModelScope.launch {
            _notice.value = try {
                val bytes = withContext(Dispatchers.IO) { backupManager.createBackupZipBytes("2.2.5") }
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw IllegalStateException("เปิดปลายทางบันทึกไฟล์ไม่ได้")
                }
                eventLog.info("BACKUP", "Exported backup ZIP (${bytes.size} bytes)")
                "สำรองข้อมูลสำเร็จ (${bytes.size / 1024} KB · ไม่รวม API Key)"
            } catch (e: Exception) {
                "สำรองข้อมูลไม่สำเร็จ: ${e.message}"
            }
        }
    }

    fun restoreBackupZip(uri: Uri) {
        viewModelScope.launch {
            _notice.value = try {
                val res = withContext(Dispatchers.IO) {
                    val inp = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("เปิดไฟล์ Backup ไม่ได้")
                    inp.use { backupManager.restoreFromZip(it) }
                }
                // Reload restored settings and chat history live
                _settings.value = settingsStore.load()
                val hist = withContext(Dispatchers.IO) { historyStore.load() }
                _messages.value = hist
                eventLog.info("BACKUP", "Restored ${res.restoredFiles.size} files")
                "กู้คืนแล้ว ${res.restoredFiles.size} ไฟล์ (${res.restoredFiles.joinToString(", ")}) · แนะนำเปิดแอปใหม่ 1 ครั้ง"
            } catch (e: Exception) {
                "กู้คืนข้อมูลไม่สำเร็จ: ${e.message}"
            }
        }
    }

    private fun handleSatelliteCtrl(ip: String, code: Byte) {
        val now = System.currentTimeMillis()
        lastLiveActivityMs = now
        when (code) {
            SatelliteProtocol.CTRL_START -> {
                // Guard against duplicate Follow-Up START talking bursts and post-reply speaker echo on satellites
                if (liveClient.isReady() && (now - lastSatTurnEndMs) < 750L) {
                    eventLog.info("SAT", "Ignored post-reply echo START from $ip (${now - lastSatTurnEndMs}ms)")
                    return
                }
                if (liveClient.isConnectingOrReady() && (now - lastSatStartCtrlMs) < 800L) {
                    return
                }
                lastSatStartCtrlMs = now
                val room = satelliteRoomFor(ip)
                eventLog.info("SAT", "Satellite $ip${if (room.isNotBlank()) " [$room]" else ""} START talking")
                // Wake phone out of NightStand screensaver back to 3D Robot immediately when a satellite wakes!
                if (actionBus.screen.value == BkScreen.NightStand) {
                    actionBus.goHome()
                }
                // Only pause music on a FRESH satellite wake (not Follow-Up START talking during an active Live session!)
                if (!liveClient.isConnectingOrReady()) {
                    pauseMediaForVoiceTurn()
                } else {
                    musicAutoResumeJob?.cancel()
                }
                // ALWAYS mute phone mic & disarm phone Standby VAD when a satellite takes the turn!
                // Otherwise an already-open phone mic hears the satellite speaker -> infinite echo loop!
                liveAudio.setStandbyGate(false)
                liveAudio.setMicMuted(true)
                // A1: Only open Gemini Live if not ALREADY connecting or ready (prevents double-connect race!)
                if (now < liveQuotaBlockedUntilMs) {
                    // Quota 429 fallback mode: buffer 16kHz satellite speech for Flash Lite REST + Capy TTS!
                    satFallbackBuf.reset()
                    eventLog.info("SAT", "Satellite $ip using 429 fallback voice buffer")
                } else if (!liveClient.isConnectingOrReady() && _hasApiKey.value) {
                    satPreRoll.clear()
                    satPendingStreamEnd = false
                    sfx.play(BkSfxKind.SATELLITE)
                    startLiveSession(withPhoneMic = false)
                } else if (liveClient.isReady() && room.isNotBlank()) {
                    liveClient.sendClientText("[ระบบ: ผู้ใช้กำลังพูดจากบอร์ดรองในห้อง \"$room\"]", turnComplete = false)
                }
                liveAudio.flushSpeaker()
            }
            SatelliteProtocol.CTRL_STOP -> {
                if (now < liveQuotaBlockedUntilMs && !liveClient.isReady()) {
                    val samples = satFallbackBuf.drainSamples()
                    if (samples.size >= 4_000) {
                        handleSatellite429FallbackAudio(ip, samples)
                    }
                } else if (liveClient.isReady()) {
                    val pre = satPreRoll.drain()
                    for (chunk in pre) liveClient.sendAudio16k(chunk, chunk.size)
                    liveClient.sendAudioStreamEnd()
                } else if (liveClient.isConnectingOrReady()) {
                    // User finished a short command before WebSocket handshake completed -> flush + end onReady!
                    satPendingStreamEnd = true
                }
            }
            SatelliteProtocol.CTRL_INTERRUPT -> {
                lastSatAudioSentMs = 0L
                lastSatTurnEndMs = 0L
                satPreRoll.clear()
                satPendingStreamEnd = false
                liveAudio.setStandbyGate(false)
                liveAudio.setMicMuted(true)
                liveAudio.flushSpeaker()
                satelliteHub.sendCtrlToActive(SatelliteProtocol.CTRL_SPEAK_END)
            }
        }
    }

    // ---- Settings & Diagnostics ----
    fun updateSettings(transform: (BkSettings) -> BkSettings) {
        val prev = _settings.value
        val next = settingsStore.update(transform)
        _settings.value = next
        _phoneMode.value = next.phoneMode
        _consolidateMemory.value = next.consolidate
        _favoritePackages.value = next.favoritePackages
        sfx.enabled = next.sfxEnabled
        proximitySensor.setEnabled(next.proximityWaveEnabled)
        liveAudio.configure(next.micSensitivity, next.micAgcEnabled)
        audio.voice.configureTts(next.ttsSpeed, next.ttsPitch)
        satelliteHub.configure(next.satelliteKey, next.satelliteMirrorPhone)
        if (next.satelliteHubEnabled && !satelliteHub.running.value) satelliteHub.start()
        else if (!next.satelliteHubEnabled && satelliteHub.running.value) satelliteHub.stop()
        if (next.webStudioEnabled && !webStudio.running.value) webStudio.start()
        else if (!next.webStudioEnabled && webStudio.running.value) webStudio.stop()
        if (next.twincoreEnabled && !twincoreBridge.linkState.value.running) twincoreBridge.start()
        else if (!next.twincoreEnabled && twincoreBridge.linkState.value.running) twincoreBridge.stop()

        // If voice / model / AI name / gender changed while Live session is open, reconnect seamlessly so new voice applies immediately!
        val voiceConfigChanged = prev.liveVoiceName != next.liveVoiceName ||
            prev.preferredModel != next.preferredModel ||
            prev.agentName != next.agentName ||
            prev.agentGender != next.agentGender ||
            prev.personaStyle != next.personaStyle
        if (voiceConfigChanged && liveClient.isReady()) {
            startLiveSession(withPhoneMic = _wakeEnabled.value)
        }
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
        val polite = if (s.agentGender == "female") "ค่ะ" else "ครับ"
        audio.voice.configureTts(s.ttsSpeed, s.ttsPitch)
        audio.voice.speak("สวัสดี$polite ${s.agentName} พร้อมทำงานด้วยเสียง ${s.liveVoiceName} แล้ว$polite")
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
            lines += "● Gemini Live: ${liveState.value} (${liveActiveModel.value})"

            val gps = locationProvider.resolveCurrentFix()
            lines += if (gps != null) "✅ GPS: ${gps.labelTh} (${String.format(Locale.US, "%.3f,%.3f", gps.lat, gps.lon)})"
            else "⚪ GPS: ยังไม่ได้อนุญาตตำแหน่ง"

            lines += if (irBlaster.hasIrEmitter()) "✅ IR Blaster: พร้อมใช้งานบนเครื่อง"
            else "⚪ IR Blaster: ไม่พบฮาร์ดแวร์ IR"

            lines += if (webStudio.running.value) "✅ Web Studio: ${webStudio.url.value}"
            else "⚪ Web Studio: ปิดอยู่"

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
        sfx.enabled = initCfg.sfxEnabled
        proximitySensor.setEnabled(initCfg.proximityWaveEnabled)
        liveAudio.configure(initCfg.micSensitivity, initCfg.micAgcEnabled)
        audio.voice.configureTts(initCfg.ttsSpeed, initCfg.ttsPitch)

        // Attach callbacks to process-wide singleton SatelliteHub (A3: zero EADDRINUSE!)
        satelliteHub.attachCallbacks(
            eventLog = eventLog,
            onCtrl = { ip, code -> handleSatelliteCtrl(ip, code) },
            onMic16k = { _, pcm ->
                liveAudio.setStandbyGate(false)
                liveAudio.setMicMuted(true)
                val now = System.currentTimeMillis()
                // Suppress brief post-reply speaker echo tail so satellite doesn't feed its own voice back to AI
                if (lastSatTurnEndMs > 0L && (now - lastSatTurnEndMs) < 550L) {
                    return@attachCallbacks
                }
                if (liveClient.isReady()) {
                    val pre = satPreRoll.drain()
                    for (chunk in pre) liveClient.sendAudio16k(chunk, chunk.size)
                    liveClient.sendAudio16k(pcm, pcm.size)
                } else if (now < liveQuotaBlockedUntilMs) {
                    satFallbackBuf.append(pcm)
                } else {
                    // Buffer satellite audio during the ~700-800ms Gemini Live WebSocket handshake!
                    satPreRoll.offer(pcm)
                    if (_hasApiKey.value && !liveClient.isConnectingOrReady()) {
                        startLiveSession(withPhoneMic = false)
                    }
                }
            }
        )
        satelliteHub.configure(initCfg.satelliteKey, initCfg.satelliteMirrorPhone)
        if (initCfg.satelliteHubEnabled) satelliteHub.start()
        if (initCfg.webStudioEnabled) webStudio.start()
        twincoreBridge.attachCommandHandler { cmd, _ ->
            handleTwincoreCommand(cmd)
        }
        if (initCfg.twincoreEnabled) twincoreBridge.start()
        routineStore.rescheduleAllEnabled()

        eventLog.installUncaughtCrashLogger()
        BkGodotBridge.onLogEventCallback = { level, tag, msg, ms ->
            eventLog.append(level, tag, msg, ms)
        }

        eventLog.info("SYSTEM", "BK v2.8.2 started liveModel=${initCfg.preferredModel} theme=${initCfg.hudTheme} avatars=${avatarCatalog.avatars.value.size} offlineTts=${initCfg.offlineTtsEngine}")

        // 1.5-second lightweight TWINCORE 3-Screen + WS2812 UDP Telemetry Broadcaster (UDP :37022)
        viewModelScope.launch(Dispatchers.IO) {
            delay(2_000L)
            while (true) {
                if (_settings.value.twincoreEnabled && twincoreBridge.linkState.value.running) {
                    runCatching { broadcastTwincoreSnapshot() }
                }
                delay(1_500L)
            }
        }

        // 1-second lightweight Timer & Clock Alarm watcher (0% overhead when empty)
        viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                delay(1_000L)
                checkTimersAndAlarmsTick()
            }
        }

        // Warm up Capy Nano TTS v0.3 silently in background if selected so first offline reply is instant (~30ms)
        viewModelScope.launch(Dispatchers.IO) {
            delay(4_000L)
            if (CapyNanoTtsEngine.capyVoiceForMode(_settings.value.offlineTtsEngine) != null) {
                capyTts.warmUpAsync()
            }
        }

        // Auto-sleep Gemini Live back to zero-quota Standby Gate after configured silence (default 30s)
        viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                delay(3_000L)
                val sleepSec = _settings.value.liveIdleSleepSec
                if (sleepSec <= 0) continue
                if (!liveClient.isReady()) continue
                if (liveAudio.speaking.value || _busy.value || satelliteHub.isSatelliteBusy()) {
                    lastLiveActivityMs = System.currentTimeMillis()
                    continue
                }
                val last = lastLiveActivityMs
                if (last > 0L && (System.currentTimeMillis() - last) >= sleepSec * 1000L) {
                    eventLog.info("LIVE", "Auto-slept Gemini Live after ${sleepSec}s silence (quota saved)")
                    stopLiveSession()
                }
            }
        }

        // Periodic Live Market (Gold + Stocks + Crypto) refresh & Price Alert monitor
        viewModelScope.launch(Dispatchers.IO) {
            delay(4_000L)
            while (true) {
                val cfg = _settings.value
                if (cfg.marketEnabled) {
                    runCatching { refreshMarketAndCheckAlerts() }
                }
                delay((cfg.marketRefreshMin.coerceIn(1, 60)) * 60_000L)
            }
        }

        // Smart background diagnostics sampler (30s interval on IO -> 5-min PERF summary, >=42C THERMAL warn, Low FPS & Wi-Fi drops)
        viewModelScope.launch(Dispatchers.IO) {
            val policy = BkTelemetryLogPolicy()
            delay(45_000L) // Wait for Godot + Wi-Fi to settle before first baseline snapshot
            while (true) {
                runCatching {
                    val app = getApplication<Application>()
                    val godotOn = _settings.value.useGodot3d && BkGodotBridge.canSafelyHostGodot()
                    val vitals = readHardwareVitals(app, if (godotOn) BkGodotBridge.liveGpuLoadPct else -1)
                    val tel = readPhoneTelemetry(app)
                    val events = policy.evaluate(
                        nowMs = System.currentTimeMillis(),
                        cpuPct = vitals.cpuPct,
                        gpuPct = vitals.gpuPct,
                        fps = BkGodotBridge.liveFps,
                        tempC = vitals.tempC,
                        freeRamGb = tel.freeRamGb,
                        batteryPct = tel.batteryPct,
                        wifiConnected = tel.wifiConnected,
                        godotActive = godotOn && BkGodotBridge.isStageActive()
                    )
                    for (ev in events) {
                        eventLog.append(ev.level, ev.tag, ev.message)
                    }
                }
                delay(30_000L)
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            val cached = historyStore.load()
            if (cached.isNotEmpty()) _messages.value = cached
            if (smartHome.configured()) runCatching { smartHome.refreshBlocking() }
            refreshHomeWeather()
        }

        // Listen for daily AlarmManager Routine triggers (D3)
        viewModelScope.launch {
            BkRoutineReceiver.triggers.collect { routineId ->
                runRoutine(routineId)
            }
        }

        // Arm C3 zero-beep local Standby Gate if user enabled it and mic permission is granted
        if (initCfg.standbyWakeEnabled && ContextCompat.checkSelfPermission(
                application,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            setStandbyWakeEnabled(true)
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

    fun triggerAvatarPose(pose: AvatarAnimState, durationMs: Long = 2600L) {
        transientPoseJob?.cancel()
        _transientPose.value = pose
        if (pose != AvatarAnimState.IDLE && durationMs > 0L) {
            transientPoseJob = viewModelScope.launch {
                delay(durationMs)
                if (_transientPose.value == pose) _transientPose.value = null
            }
        }
    }

    fun onTapAvatar3d() {
        val poses = listOf(
            AvatarAnimState.WAVING,
            AvatarAnimState.HAPPY,
            AvatarAnimState.CURIOUS,
            AvatarAnimState.SURPRISED
        )
        val next = poses[tapPoseIdx % poses.size]
        tapPoseIdx++
        sfx.play(BkSfxKind.TOOL_OK)
        triggerAvatarPose(next, 2400L)
    }

    fun onAvatarLoaded(animCount: Int) {
        _loadedAnimCount.value = animCount
    }

    fun setUseGodot3d(enabled: Boolean) {
        updateSettings { it.copy(useGodot3d = enabled) }
        eventLog.info("avatar3d", "สลับเอนจิน 3D เป็น ${if (enabled) "Godot 4.4 Pro" else "Filament เบา"}")
        _notice.value = if (enabled) "เปิดเอนจิน 3D: Godot 4.4 Pro (ลื่นสมจริง)" else "สลับเป็นเอนจิน Filament (เบา)"
    }

    fun selectAvatar(id: String) {
        val entry = avatarCatalog.select(id)
        _usingCustomModel.value = entry.id != BkAvatarCatalog.DEFAULT_ID
        _modelReloadKey.value = _modelReloadKey.value + 1
        triggerAvatarPose(AvatarAnimState.WAVING, 2200L)
        _notice.value = "เปลี่ยนตัวละครเป็น ${entry.displayName}"
    }

    fun cycleNextAvatar() {
        val entry = avatarCatalog.cycleNext()
        _usingCustomModel.value = entry.id != BkAvatarCatalog.DEFAULT_ID
        _modelReloadKey.value = _modelReloadKey.value + 1
        triggerAvatarPose(AvatarAnimState.WAVING, 2000L)
        _notice.value = "สลับตัวละคร: ${entry.displayName}"
    }

    /** Executes voice/AI 3D avatar commands (switch robot or play special gesture). */
    fun handleAvatarVoiceCommand(action: String, target: String): String {
        val act = action.trim().lowercase()
        val tgt = target.trim().lowercase()
        if (act == "switch") {
            val all = avatarCatalog.avatars.value
            if (tgt == "next" || tgt.isBlank()) {
                cycleNextAvatar()
                val cur = avatarCatalog.selectedEntry()
                return "สลับตัวละครเป็น ${cur.displayName} แล้วครับ"
            }
            val matched = when {
                tgt == "bk" || tgt == "default" || tgt.contains("บีเค") ->
                    all.firstOrNull { it.id == BkAvatarCatalog.DEFAULT_ID }
                else -> all.firstOrNull { a ->
                    val hay = "${a.id} ${a.displayName} ${a.filePath.orEmpty()}".lowercase()
                    hay.contains(tgt) ||
                        (tgt.contains("gundam") && hay.contains("unicorn")) ||
                        (tgt.contains("กันดั้ม") && (hay.contains("gundam") || hay.contains("unicorn"))) ||
                        (tgt.contains("อาร์ซี") && hay.contains("arcee"))
                }
            }
            return if (matched != null) {
                selectAvatar(matched.id)
                "เปลี่ยนตัวละครเป็น ${matched.displayName} แล้วครับ"
            } else {
                "ไม่พบหุ่นชื่อ '$target' ในเครื่องครับ (มีทั้งหมด ${all.size} ตัว)"
            }
        }
        // Gesture action
        val gesture = when {
            tgt.contains("spin") || tgt.contains("หมุน") -> "spin"
            tgt.contains("power") || tgt.contains("ชาร์จ") -> "powerup"
            tgt.contains("wave") || tgt.contains("โบก") -> "wave"
            tgt.contains("nod") || tgt.contains("พยัก") -> "nod"
            tgt.contains("scan") || tgt.contains("สแกน") -> "scan"
            tgt.contains("curious") || tgt.contains("ใกล้") -> "curious"
            else -> "wave"
        }
        sfx.play(BkSfxKind.TOOL_OK)
        BkGodotBridge.triggerGesture(gesture)
        val fallbackPose = when (gesture) {
            "powerup" -> AvatarAnimState.HAPPY
            "curious" -> AvatarAnimState.CURIOUS
            "scan" -> AvatarAnimState.SURPRISED
            "nod" -> AvatarAnimState.HAPPY
            else -> AvatarAnimState.WAVING
        }
        triggerAvatarPose(fallbackPose, 2400L)
        return when (gesture) {
            "spin" -> "หมุนโชว์ตัว 360 องศาแล้วครับ"
            "powerup" -> "ชาร์จพลัง Arc Reactor แล้วครับ"
            "nod" -> "พยักหน้ารับทราบแล้วครับ"
            "scan" -> "สแกนเรดาร์รอบพื้นที่แล้วครับ"
            "curious" -> "ขยับเข้ามาใกล้แล้วครับ"
            else -> "โบกมือทักทายแล้วครับ"
        }
    }

    fun updateAvatarTuning(transform: (AvatarTuning) -> AvatarTuning) {
        avatarCatalog.updateTuning(transform = transform)
    }

    fun resetAvatarTuning() {
        avatarCatalog.resetTuning()
    }

    fun refreshAvatarCatalog() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = avatarCatalog.refresh()
            _notice.value = "พบโมเดล 3D ทั้งหมด ${list.size} ตัว"
        }
    }

    fun deleteAvatar(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (avatarCatalog.deleteAvatar(id)) {
                _usingCustomModel.value = avatarCatalog.selectedId.value != BkAvatarCatalog.DEFAULT_ID
                _modelReloadKey.value = _modelReloadKey.value + 1
            }
        }
    }

    fun importCustomGlb(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val displayName = resolveUriDisplayName(app, uri) ?: "avatar_${System.currentTimeMillis()}.glb"
                val entry = app.contentResolver.openInputStream(uri)?.use { input ->
                    avatarCatalog.importGlb(displayName, input)
                } ?: throw IllegalArgumentException("เปิดไฟล์ .glb ไม่ได้")
                _usingCustomModel.value = true
                _modelReloadKey.value = _modelReloadKey.value + 1
                triggerAvatarPose(AvatarAnimState.WAVING, 2200L)
                _notice.value = "เพิ่มตัวละคร '${entry.displayName}' แล้ว (ปรับขนาดอัตโนมัติ)"
            } catch (e: Exception) {
                _notice.value = e.message ?: "นำเข้าไฟล์โมเดล 3D ไม่สำเร็จ"
            }
        }
    }

    private fun resolveUriDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment
    }.getOrNull()

    fun resetDefaultGlb() {
        selectAvatar(BkAvatarCatalog.DEFAULT_ID)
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
        satelliteHub.clearActiveTalker()
        if (!_busy.value && tryHandleLocalIntent(clean)) return

        if (liveClient.isReady()) {
            appendMessage(ChatMessage(role = 'u', text = clean))
            liveClient.sendClientText(clean, turnComplete = true)
            return
        }

        if (_busy.value || !_hasApiKey.value) return
        appendMessage(ChatMessage(role = 'u', text = clean))
        askGeminiRest(_messages.value)
    }

    private fun tryHandleLocalIntent(text: String): Boolean {
        // Check saved routine trigger phrases first!
        val matchedRoutine = routineStore.findByNameOrTrigger(text)
        if (matchedRoutine != null && text.length <= 28) {
            appendMessage(ChatMessage(role = 'u', text = text))
            viewModelScope.launch(Dispatchers.IO) {
                val res = routineStore.runById(matchedRoutine.id)
                appendMessage(ChatMessage(role = 'a', text = res))
                if (_settings.value.autoSpeak) audio.speakIfRequested(res)
            }
            return true
        }

        val t0 = System.currentTimeMillis()
        val intent = LocalCommandRouter.route(text, smartHome.state.value.devices) ?: return false
        eventLog.info("ROUTER", "local ${intent.javaClass.simpleName}", System.currentTimeMillis() - t0)
        when (intent) {
            is LocalIntent.OpenScreen -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                actionBus.openScreen(intent.screen)
                appendMessage(ChatMessage(role = 'a', text = intent.replyTh))
                if (_settings.value.autoSpeak) audio.speakIfRequested(intent.replyTh)
                return true
            }
            is LocalIntent.ControlAvatar -> {
                appendMessage(ChatMessage(role = 'u', text = text))
                val reply = handleAvatarVoiceCommand(intent.action, intent.target)
                appendMessage(ChatMessage(role = 'a', text = reply))
                if (_settings.value.autoSpeak) audio.speakIfRequested(reply)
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

    // ---- Market Quotes, Price Alerts, Room Mapping & Satellite Broadcast ----
    fun refreshMarketNow() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshMarketAndCheckAlerts()
        }
    }

    private suspend fun refreshMarketAndCheckAlerts() {
        val cfg = _settings.value
        val res = marketClient.refresh(cfg.marketSymbols)
        val snap = res.getOrNull() ?: return
        val alerts = BkMarketClient.parseAlertsJson(cfg.marketAlertsJson)
        if (alerts.isEmpty()) return
        val (fired, updated) = BkMarketClient.evaluateAlerts(snap, alerts)
        if (fired.isNotEmpty()) {
            updateSettings { it.copy(marketAlertsJson = BkMarketClient.encodeAlertsJson(updated)) }
            for ((alert, curPrice) in fired) {
                val symName = if (alert.symbol == "GOLD_THB") "ทองคำแท่งไทย 96.5 เปอร์เซ็นต์" else BkMarketClient.friendlyLabel(alert.symbol)
                val dirTh = if (alert.operator == "below") "ลงมาถึง" else "ขึ้นมาถึง"
                val priceStr = String.format(Locale.US, "%,.0f", curPrice)
                val msg = "แจ้งเตือนราคา $symName ตอนนี้$dirTh $priceStr แล้วครับ"
                eventLog.info("MARKET", "Alert triggered: ${alert.symbol} ${alert.operator} ${alert.target} (cur=$curPrice)")
                _notice.value = msg
                val curHour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                val inDnd = BkTimerAlarmHelper.isInDndWindow(
                    curHour,
                    cfg.dndEnabled,
                    cfg.dndStartHour,
                    cfg.dndEndHour
                )
                if (inDnd) {
                    eventLog.info("DND", "Suppressed market alert speech during sleep window ($curHour:00)")
                } else {
                    if (_settings.value.autoSpeak) audio.speakNow(msg)
                    if (_settings.value.satelliteBroadcastAlerts) {
                        broadcastAnnouncementToSatellites(msg)
                    }
                }
            }
        }
    }

    fun addPriceAlert(symbol: String, operator: String, target: Double) {
        if (target <= 0.0) return
        val normSym = if (symbol.equals("GOLD_THB", true) || symbol.contains("ทองไทย")) "GOLD_THB"
        else BkMarketClient.normalizeSymbolInput(symbol)
        val list = BkMarketClient.parseAlertsJson(_settings.value.marketAlertsJson).toMutableList()
        list += MarketPriceAlert(
            id = "al_${System.currentTimeMillis()}",
            symbol = normSym,
            operator = if (operator == "below") "below" else "above",
            target = target,
            enabled = true
        )
        updateSettings { it.copy(marketAlertsJson = BkMarketClient.encodeAlertsJson(list)) }
        _notice.value = "ตั้งแจ้งเตือน $normSym ${if (operator == "below") "<=" else ">="} ${String.format(Locale.US, "%,.0f", target)} แล้ว"
    }

    fun togglePriceAlert(id: String, enabled: Boolean) {
        val list = BkMarketClient.parseAlertsJson(_settings.value.marketAlertsJson)
            .map { if (it.id == id) it.copy(enabled = enabled) else it }
        updateSettings { it.copy(marketAlertsJson = BkMarketClient.encodeAlertsJson(list)) }
    }

    fun deletePriceAlert(id: String) {
        val list = BkMarketClient.parseAlertsJson(_settings.value.marketAlertsJson).filterNot { it.id == id }
        updateSettings { it.copy(marketAlertsJson = BkMarketClient.encodeAlertsJson(list)) }
    }

    fun parseSatelliteRooms(raw: String = _settings.value.satelliteRoomsJson): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optString(k).trim()
            if (k.isNotBlank() && v.isNotBlank()) out[k] = v
        }
        return out
    }

    fun satelliteRoomFor(ip: String): String = parseSatelliteRooms()[ip.trim()].orEmpty()

    fun setSatelliteRoom(ip: String, roomName: String) {
        val cleanIp = ip.trim()
        if (cleanIp.isEmpty()) return
        val map = parseSatelliteRooms().toMutableMap()
        val cleanRoom = roomName.trim().take(32)
        if (cleanRoom.isEmpty()) map.remove(cleanIp) else map[cleanIp] = cleanRoom
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        updateSettings { it.copy(satelliteRoomsJson = obj.toString()) }
        _notice.value = if (cleanRoom.isEmpty()) "ล้างชื่อห้องของ $cleanIp แล้ว" else "ผูกบอร์ด $cleanIp กับห้อง \"$cleanRoom\" แล้ว"
    }

    private fun speakWithOfflineCapy(text: String): Boolean {
        val voiceMode = CapyNanoTtsEngine.capyVoiceForMode(_settings.value.offlineTtsEngine) ?: return false
        val speed = _settings.value.ttsSpeed
        viewModelScope.launch(Dispatchers.IO) {
            val pcm = capyTts.synthesize24kPcmBlocking(text, voice = voiceMode, speed = speed)
            if (pcm != null && pcm.isNotEmpty()) {
                capyTts.playPcm24kOnPhoneBlocking(pcm)
            } else {
                // Safe fallback to Android TextToSpeech if Capy WebView isn't ready
                audio.voice.speak(text)
            }
        }
        return true
    }

    fun testOfflineTtsNow(alsoBroadcast: Boolean = false) {
        val cfg = _settings.value
        val sample = if (cfg.offlineTtsEngine == CapyNanoTtsEngine.ENGINE_CAPY_FEMALE) {
            "เปิดไฟหน้าบ้านให้แล้วค่ะ ระบบเสียงสำรองออฟไลน์พร้อมใช้งานค่ะ"
        } else {
            "เปิดไฟหน้าบ้านให้แล้วครับ ระบบเสียงสำรองออฟไลน์พร้อมใช้งานครับ"
        }
        _notice.value = "กำลังทดสอบเสียงสำรอง (${cfg.offlineTtsEngine})..."
        audio.speakNow(sample)
        if (alsoBroadcast) {
            broadcastAnnouncementToSatellites(sample)
        }
    }

    fun broadcastAnnouncementToSatellites(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val cfg = _settings.value
            val pcm = ttsBroadcaster.synthesizeTo24kPcm(clean, cfg.ttsSpeed, cfg.offlineTtsEngine)
            if (pcm != null && pcm.isNotEmpty()) {
                satelliteHub.broadcastSpeaker24k(pcm)
            } else {
                eventLog.warn("SAT", "TTS broadcast synthesis returned empty for: $clean")
            }
        }
    }

    private fun priceAlertTool(): Tool = Tool(
        name = "set_price_alert",
        description = "ตั้งแจ้งเตือนราคาทองคำไทย (GOLD_THB), ทองคำโลก (GC=F), หุ้น หรือคริปโต (เช่น NVDA, BTC-USD, PTT.BK) เมื่อราคาขึ้นถึง (above) หรือลงถึง (below) เป้าหมาย",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("symbol", JSONObject().put("type", "string").put("description", "GOLD_THB สำหรับทองคำแท่งไทย 96.5%, GC=F ทองโลก, BTC-USD, NVDA, TSLA, PTT.BK"))
                    .put("operator", JSONObject().put("type", "string").put("enum", org.json.JSONArray(listOf("above", "below"))))
                    .put("target", JSONObject().put("type", "number").put("description", "ราคาเป้าหมาย"))
            )
            .put("required", org.json.JSONArray(listOf("symbol", "operator", "target")))
    ) { args ->
        val sym = args.optString("symbol", "GOLD_THB")
        val op = args.optString("operator", "below")
        val target = args.optDouble("target", 0.0)
        if (target <= 0.0) {
            JSONObject().put("error", "ราคาเป้าหมายต้องมากกว่า 0")
        } else {
            addPriceAlert(sym, op, target)
            JSONObject().put("ok", true).put("symbol", sym).put("operator", op).put("target", target)
        }
    }

    // ---- v2.5.0 / v2.5.3: YouTube Mini Player, Offline Ambient Audio, Timers/Alarms & Morning Briefing ----
    private fun pauseMediaForVoiceTurn() {
        musicAutoResumeJob?.cancel()
        val m = _musicState.value
        val sinceStartMs = System.currentTimeMillis() - musicStartedAtMs
        // 20-second grace window protects newly-requested YouTube tracks from Satellite Follow-Up START talking!
        if (m.currentTrack != null && m.playing && sinceStartMs >= 20_000L) {
            _musicState.value = m.copy(
                playing = false,
                pausedForVoice = true,
                commandSeq = m.commandSeq + 1L,
                commandType = "pause"
            )
        }
        if (ambientState.value.active && sinceStartMs >= 20_000L) {
            ambientAudio.stop()
        }
    }

    private fun scheduleAutoResumeMusicAfterTurn(delayMs: Long = 4_000L) {
        val m = _musicState.value
        if (m.currentTrack == null || m.playing || !m.pausedForVoice) return
        musicAutoResumeJob?.cancel()
        musicAutoResumeJob = viewModelScope.launch {
            delay(delayMs)
            if (!liveAudio.speaking.value && !_busy.value) {
                resumeMusicIfPausedForVoice()
            }
        }
    }

    private fun resumeMusicIfPausedForVoice() {
        musicAutoResumeJob?.cancel()
        val m = _musicState.value
        if (m.currentTrack != null && !m.playing && m.pausedForVoice) {
            _musicState.value = m.copy(
                playing = true,
                pausedForVoice = false,
                commandSeq = m.commandSeq + 1L,
                commandType = "play"
            )
            eventLog.info("MUSIC", "Auto-resumed YouTube after voice turn: ${m.currentTrack.title.take(40)}")
        }
    }

    fun playYouTubeByQuery(query: String, onDone: ((YouTubeTrack?) -> Unit)? = null) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            onDone?.invoke(null)
            return
        }
        _notice.value = "กำลังค้นหาเพลง \"$clean\" บน YouTube..."
        viewModelScope.launch(Dispatchers.IO) {
            val tracks = BkYouTubeSearch.search(clean, limit = 6)
            if (tracks.isEmpty()) {
                _notice.value = "ไม่พบเพลง \"$clean\" บน YouTube"
                eventLog.warn("MUSIC", "YouTube search empty: $clean")
                onDone?.invoke(null)
                return@launch
            }
            val first = tracks.first()
            ambientAudio.stop()
            musicStartedAtMs = System.currentTimeMillis()
            val cur = _musicState.value
            _musicState.value = BkMusicPlayerState(
                currentTrack = first,
                queue = tracks,
                queueIndex = 0,
                playing = true,
                expanded = false,
                pausedForVoice = false,
                statusText = first.title,
                commandSeq = cur.commandSeq + 1L,
                commandType = "play"
            )
            if (actionBus.screen.value == BkScreen.NightStand) {
                actionBus.goHome()
            }
            _notice.value = "🎵 กำลังเล่น: ${first.title}"
            eventLog.info("MUSIC", "YouTube play id=${first.videoId} title=${first.title.take(48)}")
            onDone?.invoke(first)
        }
    }

    fun toggleYouTubePlayPause() {
        val cur = _musicState.value
        if (cur.currentTrack == null) return
        val nextPlay = !cur.playing
        _musicState.value = cur.copy(
            playing = nextPlay,
            pausedForVoice = false,
            commandSeq = cur.commandSeq + 1L,
            commandType = if (nextPlay) "play" else "pause"
        )
    }

    fun setYouTubePlaying(play: Boolean) {
        val cur = _musicState.value
        if (cur.currentTrack == null) return
        _musicState.value = cur.copy(
            playing = play,
            pausedForVoice = false,
            commandSeq = cur.commandSeq + 1L,
            commandType = if (play) "play" else "pause"
        )
    }

    fun nextYouTubeTrack() {
        val cur = _musicState.value
        if (cur.queue.size <= 1) return
        val nextIdx = (cur.queueIndex + 1) % cur.queue.size
        val nextTrack = cur.queue[nextIdx]
        _musicState.value = cur.copy(
            currentTrack = nextTrack,
            queueIndex = nextIdx,
            playing = true,
            pausedForVoice = false,
            statusText = nextTrack.title,
            commandSeq = cur.commandSeq + 1L,
            commandType = "play"
        )
        eventLog.info("MUSIC", "YouTube next id=${nextTrack.videoId} title=${nextTrack.title.take(48)}")
    }

    fun toggleYouTubeExpanded() {
        val cur = _musicState.value
        if (cur.currentTrack == null) return
        _musicState.value = cur.copy(expanded = !cur.expanded)
    }

    fun closeYouTubePlayer() {
        val cur = _musicState.value
        if (cur.currentTrack != null) {
            eventLog.info("MUSIC", "YouTube player closed")
        }
        _musicState.value = BkMusicPlayerState()
    }

    fun startAmbientSound(kind: AmbientSoundKind, sleepMinutes: Int = 30, toSatellites: Boolean = false) {
        closeYouTubePlayer()
        musicStartedAtMs = System.currentTimeMillis()
        ambientAudio.start(kind = kind, sleepMinutes = sleepMinutes, toSatellites = toSatellites)
        val dst = if (toSatellites) "บอร์ดรอง" else "มือถือ"
        val sleepStr = if (sleepMinutes > 0) " (ปิดเองใน $sleepMinutes นาที)" else ""
        _notice.value = "🌧️ เปิด${kind.labelTh} ออก$dst$sleepStr"
        eventLog.info("AMBIENT", "Started ${kind.id} sleepMin=$sleepMinutes sat=$toSatellites")
    }

    fun stopAmbientSound() {
        ambientAudio.stop()
        _notice.value = "ปิดเสียงบรรยากาศแล้ว"
    }

    fun setCountdownTimer(totalSeconds: Int, label: String = "จับเวลา"): BkCountdownTimer {
        val sec = totalSeconds.coerceIn(5, 86_400)
        val cleanLabel = label.trim().ifBlank { "จับเวลา" }
        val timer = BkCountdownTimer(
            id = "tm_${System.currentTimeMillis()}",
            label = cleanLabel,
            durationSec = sec,
            fireAtMs = System.currentTimeMillis() + sec * 1000L
        )
        _activeTimers.value = _activeTimers.value + timer
        _notice.value = "⏰ ตั้งเวลา \"$cleanLabel\" อีก ${BkTimerAlarmHelper.formatDurationThai(sec)}"
        eventLog.info("TIMER", "Set timer '$cleanLabel' ${sec}s")
        return timer
    }

    fun cancelTimer(id: String) {
        _activeTimers.value = _activeTimers.value.filterNot { it.id == id }
    }

    fun cancelAllTimers() {
        _activeTimers.value = emptyList()
        _notice.value = "ยกเลิกตัวจับเวลาทั้งหมดแล้ว"
    }

    fun addClockAlarm(hour: Int, minute: Int, label: String = "นาฬิกาปลุก", daily: Boolean = false): BkClockAlarm {
        val alarm = BkClockAlarm(
            id = "al_${System.currentTimeMillis()}",
            hour = hour.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            label = label.trim().ifBlank { "นาฬิกาปลุก" },
            enabled = true,
            daily = daily
        )
        val list = BkTimerAlarmHelper.parseAlarmsJson(_settings.value.alarmsJson) + alarm
        updateSettings { it.copy(alarmsJson = BkTimerAlarmHelper.encodeAlarmsJson(list)) }
        _notice.value = "⏰ ตั้งปลุก ${alarm.timeText} น. (${alarm.label})"
        eventLog.info("ALARM", "Added alarm ${alarm.timeText} daily=$daily label=${alarm.label}")
        return alarm
    }

    fun toggleClockAlarm(id: String, enabled: Boolean) {
        val list = BkTimerAlarmHelper.parseAlarmsJson(_settings.value.alarmsJson)
            .map { if (it.id == id) it.copy(enabled = enabled) else it }
        updateSettings { it.copy(alarmsJson = BkTimerAlarmHelper.encodeAlarmsJson(list)) }
    }

    fun deleteClockAlarm(id: String) {
        val list = BkTimerAlarmHelper.parseAlarmsJson(_settings.value.alarmsJson).filterNot { it.id == id }
        updateSettings { it.copy(alarmsJson = BkTimerAlarmHelper.encodeAlarmsJson(list)) }
    }

    fun dismissRingingAlert() {
        _ringingAlert.value = null
        capyTts.stopPlayback()
    }

    private fun checkTimersAndAlarmsTick() {
        val nowMs = System.currentTimeMillis()
        // 1. Check Countdown Timers
        val curTimers = _activeTimers.value
        if (curTimers.isNotEmpty()) {
            val expired = curTimers.filter { it.fireAtMs <= nowMs }
            if (expired.isNotEmpty()) {
                _activeTimers.value = curTimers.filter { it.fireAtMs > nowMs }
                for (t in expired) {
                    val durText = BkTimerAlarmHelper.formatDurationThai(t.durationSec)
                    val msg = "ครบเวลา $durText แล้วครับ ${t.label}ครับ"
                    fireTimerOrAlarmAnnouncement("⏰ ครบเวลา: ${t.label}", msg)
                }
            }
        }
        // 2. Check Persisted Clock Alarms
        val alarms = BkTimerAlarmHelper.parseAlarmsJson(_settings.value.alarmsJson)
        if (alarms.isNotEmpty()) {
            val cal = java.util.Calendar.getInstance()
            val curH = cal.get(java.util.Calendar.HOUR_OF_DAY)
            val curM = cal.get(java.util.Calendar.MINUTE)
            val today = BkTimerAlarmHelper.todayKey(cal)
            var changed = false
            val updated = alarms.map { a ->
                if (a.enabled && a.hour == curH && a.minute == curM && a.lastFiredDayKey != today) {
                    changed = true
                    val spokenTime = if (a.minute == 0) "${a.hour} นาฬิกาตรง" else "${a.hour} นาฬิกา ${a.minute} นาที"
                    val msg = "ได้เวลา $spokenTime แล้วครับ ${a.label}ครับ"
                    fireTimerOrAlarmAnnouncement("⏰ นาฬิกาปลุก ${a.timeText} (${a.label})", msg)
                    a.copy(
                        enabled = a.daily,
                        lastFiredDayKey = today
                    )
                } else {
                    a
                }
            }
            if (changed) {
                updateSettings { it.copy(alarmsJson = BkTimerAlarmHelper.encodeAlarmsJson(updated)) }
            }
        }
    }

    private fun fireTimerOrAlarmAnnouncement(banner: String, spokenMsg: String) {
        eventLog.info("ALARM", "Fired: $spokenMsg")
        twincoreBridge.pushToast("ALARM / TIMER DONE!")
        pauseMediaForVoiceTurn()
        _ringingAlert.value = banner
        _notice.value = banner
        if (actionBus.screen.value == BkScreen.NightStand) {
            actionBus.goHome()
        }
        viewModelScope.launch(Dispatchers.IO) {
            val chime = BkTimerAlarmHelper.synthesizeBellChime24k()
            runCatching { capyTts.playPcm24kOnPhoneBlocking(chime) }
            if (_settings.value.satelliteBroadcastAlerts) {
                runCatching { satelliteHub.broadcastSpeaker24k(chime) }
            }
            audio.speakNow(spokenMsg)
            if (_settings.value.satelliteBroadcastAlerts) {
                broadcastAnnouncementToSatellites(spokenMsg)
            }
        }
    }

    fun triggerMorningBriefingNow(alsoBroadcast: Boolean = false) {
        _notice.value = "☀️ กำลังจัดทำรายงานสรุปตอนเช้า..."
        viewModelScope.launch(Dispatchers.IO) {
            val (summary, rows) = buildMorningBriefingSummary()
            _liveCard.value = LiveHudCard(
                kind = "NEWS",
                tag = "MORNING BRIEFING",
                title = "☀️ รายงานสรุปประจำวัน",
                subtitle = _homeWeatherBadge.value.ifBlank { "J.A.R.V.I.S. Morning Briefing" },
                rows = rows
            )
            appendMessage(ChatMessage(role = 'a', text = summary))
            audio.speakNow(summary)
            if (alsoBroadcast) {
                broadcastAnnouncementToSatellites(summary)
            }
        }
    }

    private fun buildMorningBriefingSummary(): Pair<String, List<Pair<String, String>>> {
        val parts = mutableListOf<String>()
        val rows = mutableListOf<Pair<String, String>>()
        val name = _settings.value.userName.ifBlank { "ครับ" }
        parts += "สวัสดีตอนเช้า$name สรุปข้อมูลวันนี้"

        // 1. Live GPS Weather
        val wObj = runCatching { webTools.runWeather("") }.getOrNull()
        val wNow = wObj?.optJSONObject("now")
        val wTemp = wNow?.optDouble("temp_c", Double.NaN) ?: Double.NaN
        val wLoc = wObj?.optString("location", "").orEmpty()
        val wCond = wNow?.optString("condition", "").orEmpty()
        if (!wTemp.isNaN()) {
            val tStr = "${String.format(Locale.US, "%.0f", wTemp)}°C $wCond".trim()
            parts += "อากาศที่ $wLoc ตอนนี้ ${String.format(Locale.US, "%.0f", wTemp)} องศา $wCond"
            rows += "อากาศ ($wLoc)" to tStr
        } else if (_homeWeatherBadge.value.isNotBlank()) {
            parts += "สภาพอากาศ ${_homeWeatherBadge.value}"
            rows += "อากาศ" to _homeWeatherBadge.value
        }

        // 2. Thai 96.5% Gold & Top Market Quotes
        val curSnap = marketClient.snapshot.value
        val snap = if (curSnap.updatedAtMs > 0L) curSnap else runCatching {
            runBlocking { marketClient.refresh(_settings.value.marketSymbols).getOrNull() }
        }.getOrNull() ?: curSnap
        val gold = snap.goldThbBaht
        if (gold > 1000.0) {
            val gStr = String.format(Locale.US, "%,.0f", gold)
            parts += "ทองคำแท่งไทย 96.5 เปอร์เซ็นต์ ประมาณ $gStr บาท"
            rows += "ทองคำไทย 96.5%" to "฿$gStr"
        }
        val btc = snap.quotes.firstOrNull { it.symbol.startsWith("BTC") }
        if (btc != null) {
            val dir = if (btc.changePct >= 0) "บวก" else "ลบ"
            val pStr = String.format(Locale.US, "%,.0f", btc.price)
            val cStr = String.format(Locale.US, "%+.1f%%", btc.changePct)
            parts += "บิตคอยน์ $pStr ดอลลาร์ $dir ${String.format(Locale.US, "%.1f", kotlin.math.abs(btc.changePct))} เปอร์เซ็นต์"
            rows += "Bitcoin (BTC)" to "$$pStr ($cStr)"
        }

        // 3. Oil Price (Bangchak prices array — matches both Thai "แก๊สโซฮอล์ 95" & English)
        val oil = runCatching { webTools.fetchOilPriceSilent() }.getOrNull()
        val g95Val = BkWebTools.extractGasohol95Price(oil)
        val dieselVal = BkWebTools.extractDieselPrice(oil)
        if (g95Val > 0.0) cachedGasohol95Thb = g95Val
        val g95 = if (g95Val > 0.0) String.format(Locale.US, "%.2f", g95Val) else ""
        val diesel = if (dieselVal > 0.0) String.format(Locale.US, "%.2f", dieselVal) else ""
        if (g95.isNotBlank()) {
            parts += "ราคาน้ำมัน แก๊สโซฮอล์ 95 อยู่ที่ $g95 บาท${if (diesel.isNotBlank()) " ดีเซล $diesel บาท" else ""}"
            rows += "น้ำมัน (G95 / ดีเซล)" to "$g95 / ${diesel.ifBlank { "-" }} บ."
        }

        // 4. Top 3 Thai News Headlines
        val news = runCatching { webTools.runNews("") }.getOrNull()
        val arr = news?.optJSONArray("headlines")
        if (arr != null && arr.length() > 0) {
            val titles = (0 until minOf(3, arr.length())).mapNotNull { i ->
                arr.optJSONObject(i)?.optString("title", "")?.trim()?.takeIf { it.isNotEmpty() }
            }
            if (titles.isNotEmpty()) {
                parts += "ข่าวเด่นวันนี้: ${titles.joinToString(" · ")}"
                rows += "ข่าวเด่น" to titles.first().take(46)
            }
        }
        return parts.joinToString(" ") to rows
    }

    private fun youtubeMusicTool(): Tool = Tool(
        name = "play_youtube_music",
        description = "ค้นหาและเปิดเพลงหรือคลิปจาก YouTube ในแอป BK พร้อมควบคุมการเล่น (play/pause/resume/next/stop)",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "action",
                        JSONObject()
                            .put("type", "string")
                            .put("enum", org.json.JSONArray(listOf("play", "pause", "resume", "next", "stop")))
                            .put("description", "คำสั่งควบคุมเพลง YouTube")
                    )
                    .put("query", JSONObject().put("type", "string").put("description", "ชื่อเพลงหรือศิลปินสำหรับ action=play"))
            )
            .put("required", org.json.JSONArray(listOf("action")))
    ) { args ->
        val action = args.optString("action", "play").trim().lowercase()
        val query = args.optString("query", "").trim()
        when (action) {
            "play" -> {
                if (query.isEmpty()) {
                    JSONObject().put("error", "กรุณาระบุชื่อเพลง")
                } else {
                    // Deduplicate rapid double tool-calls from Gemini Live (e.g. 27ms apart overwriting song #1!)
                    val duplicateTitle = synchronized(ytPlayLock) {
                        val now = System.currentTimeMillis()
                        if (now - lastAiYouTubePlayMs < 4_000L && _musicState.value.currentTrack != null) {
                            _musicState.value.currentTrack?.title ?: ""
                        } else {
                            lastAiYouTubePlayMs = now
                            null
                        }
                    }
                    if (duplicateTitle != null) {
                        eventLog.info("MUSIC", "Deduped rapid AI YouTube play -> keeping: ${duplicateTitle.take(40)}")
                        JSONObject().put("ok", true).put("deduped", true).put("title", duplicateTitle)
                    } else {
                        val tracks = BkYouTubeSearch.search(query, limit = 6)
                        if (tracks.isEmpty()) {
                            synchronized(ytPlayLock) { lastAiYouTubePlayMs = 0L }
                            JSONObject().put("ok", false).put("error", "ไม่พบเพลง $query บน YouTube")
                        } else {
                            val first = tracks.first()
                            ambientAudio.stop()
                            musicAutoResumeJob?.cancel()
                            musicStartedAtMs = System.currentTimeMillis()
                            val cur = _musicState.value
                            _musicState.value = BkMusicPlayerState(
                                currentTrack = first,
                                queue = tracks,
                                queueIndex = 0,
                                playing = true,
                                expanded = false,
                                pausedForVoice = false,
                                statusText = first.title,
                                commandSeq = cur.commandSeq + 1L,
                                commandType = "play"
                            )
                            if (actionBus.screen.value == BkScreen.NightStand) {
                                actionBus.goHome()
                            }
                            eventLog.info("MUSIC", "AI YouTube play id=${first.videoId} title=${first.title.take(48)}")
                            JSONObject()
                                .put("ok", true)
                                .put("videoId", first.videoId)
                                .put("title", first.title)
                                .put("channel", first.channel)
                                .put("queueSize", tracks.size)
                        }
                    }
                }
            }
            "pause" -> {
                musicAutoResumeJob?.cancel()
                setYouTubePlaying(false)
                eventLog.info("MUSIC", "AI YouTube pause")
                JSONObject().put("ok", true).put("state", "paused")
            }
            "resume" -> {
                musicStartedAtMs = System.currentTimeMillis()
                setYouTubePlaying(true)
                eventLog.info("MUSIC", "AI YouTube resume")
                JSONObject().put("ok", true).put("state", "playing")
            }
            "next" -> {
                musicStartedAtMs = System.currentTimeMillis()
                nextYouTubeTrack()
                eventLog.info("MUSIC", "AI YouTube next -> ${_musicState.value.currentTrack?.title?.take(40).orEmpty()}")
                JSONObject().put("ok", true).put("title", _musicState.value.currentTrack?.title.orEmpty())
            }
            "stop" -> {
                musicAutoResumeJob?.cancel()
                closeYouTubePlayer()
                eventLog.info("MUSIC", "AI YouTube stop")
                JSONObject().put("ok", true).put("state", "stopped")
            }
            else -> JSONObject().put("error", "unknown action $action")
        }
    }

    private fun ambientSoundTool(): Tool = Tool(
        name = "ambient_sound",
        description = "เปิดหรือปิดเสียงธรรมชาติกล่อมนอนออฟไลน์ 24kHz (rain=ฝนตก, ocean=คลื่นทะเล, brown=กล่อมนอน, lofi=ผ่อนคลาย) พร้อมตั้งเวลาปิด และเลือกออกลำโพงบอร์ดรองได้",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("action", JSONObject().put("type", "string").put("enum", org.json.JSONArray(listOf("play", "stop"))))
                    .put("sound", JSONObject().put("type", "string").put("enum", org.json.JSONArray(listOf("rain", "ocean", "brown", "lofi"))))
                    .put("sleep_minutes", JSONObject().put("type", "integer").put("description", "จำนวนนาทีก่อนปิดอัตโนมัติ (0=ไม่จำกัด, เช่น 30)"))
                    .put("to_satellites", JSONObject().put("type", "boolean").put("description", "true ถ้าต้องการส่งเสียงออกลำโพงบอร์ดรอง ESP32"))
            )
            .put("required", org.json.JSONArray(listOf("action")))
    ) { args ->
        val action = args.optString("action", "play").trim().lowercase()
        if (action == "stop") {
            stopAmbientSound()
            JSONObject().put("ok", true).put("state", "stopped")
        } else {
            val kind = AmbientSoundKind.fromQuery(args.optString("sound", "rain"))
            val sleepMin = args.optInt("sleep_minutes", 30).coerceIn(0, 480)
            val toSat = args.optBoolean("to_satellites", false)
            startAmbientSound(kind, sleepMin, toSat)
            JSONObject().put("ok", true).put("sound", kind.labelTh).put("sleep_minutes", sleepMin).put("to_satellites", toSat)
        }
    }

    private fun timerAlarmTool(): Tool = Tool(
        name = "timer_alarm",
        description = "ตั้งเวลานับถอยหลัง (set_timer) หรือนาฬิกาปลุก (set_alarm) พร้อมเสียงกระดิ่งและประกาศเตือนทุกห้อง",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("action", JSONObject().put("type", "string").put("enum", org.json.JSONArray(listOf("set_timer", "set_alarm", "cancel_timers", "list"))))
                    .put("minutes", JSONObject().put("type", "integer").put("description", "จำนวนนาทีสำหรับ set_timer"))
                    .put("seconds", JSONObject().put("type", "integer").put("description", "จำนวนวินาทีเพิ่มเติมสำหรับ set_timer"))
                    .put("hour", JSONObject().put("type", "integer").put("description", "ชั่วโมง (0-23) สำหรับ set_alarm"))
                    .put("minute", JSONObject().put("type", "integer").put("description", "นาที (0-59) สำหรับ set_alarm"))
                    .put("label", JSONObject().put("type", "string").put("description", "ข้อความเตือน เช่น ปิดแก๊ส, ตื่นทำงาน"))
                    .put("daily", JSONObject().put("type", "boolean").put("description", "true ถ้าปลุกทุกวัน"))
            )
            .put("required", org.json.JSONArray(listOf("action")))
    ) { args ->
        when (args.optString("action", "list").trim().lowercase()) {
            "set_timer" -> {
                val totalSec = args.optInt("minutes", 0) * 60 + args.optInt("seconds", 0)
                if (totalSec <= 0) {
                    JSONObject().put("error", "กรุณาระบุจำนวนเวลา")
                } else {
                    val t = setCountdownTimer(totalSec, args.optString("label", "จับเวลา"))
                    JSONObject().put("ok", true).put("label", t.label).put("duration", BkTimerAlarmHelper.formatDurationThai(t.durationSec))
                }
            }
            "set_alarm" -> {
                val h = args.optInt("hour", 7)
                val m = args.optInt("minute", 0)
                val a = addClockAlarm(h, m, args.optString("label", "นาฬิกาปลุก"), args.optBoolean("daily", false))
                JSONObject().put("ok", true).put("time", a.timeText).put("label", a.label).put("daily", a.daily)
            }
            "cancel_timers" -> {
                cancelAllTimers()
                JSONObject().put("ok", true)
            }
            else -> {
                val timersArr = org.json.JSONArray()
                _activeTimers.value.forEach {
                    timersArr.put(JSONObject().put("label", it.label).put("remaining", BkTimerAlarmHelper.formatCountdown(it.remainingSec())))
                }
                val alarmsArr = org.json.JSONArray()
                BkTimerAlarmHelper.parseAlarmsJson(_settings.value.alarmsJson).forEach {
                    alarmsArr.put(JSONObject().put("time", it.timeText).put("label", it.label).put("enabled", it.enabled))
                }
                JSONObject().put("ok", true).put("timers", timersArr).put("alarms", alarmsArr)
            }
        }
    }

    private fun morningBriefingTool(): Tool = Tool(
        name = "morning_briefing",
        description = "สรุปรายงานประจำวันตอนเช้าแบบ J.A.R.V.I.S. (อากาศ GPS สด + ราคาทองคำไทย 96.5% + หุ้น/บิตคอยน์ + ราคาน้ำมัน + ข่าวเด่น 3 เรื่อง)",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject().put("speak_to_satellites", JSONObject().put("type", "boolean").put("description", "true ถ้าต้องการประกาศออกบอร์ดรองทุกห้องด้วย"))
            )
    ) { args ->
        val (summary, rows) = buildMorningBriefingSummary()
        _liveCard.value = LiveHudCard(
            kind = "NEWS",
            tag = "MORNING BRIEFING",
            title = "☀️ รายงานสรุปประจำวัน",
            subtitle = _homeWeatherBadge.value.ifBlank { "J.A.R.V.I.S. Morning Briefing" },
            rows = rows
        )
        if (args.optBoolean("speak_to_satellites", false)) {
            broadcastAnnouncementToSatellites(summary)
        }
        JSONObject().put("ok", true).put("briefing", summary)
    }

    // ---- v2.6.0: EZVIZ / RTSP IP Cameras + Gemini Vision Inspect + 429 Satellite Fallback ----
    fun ezvizCameras(): List<BkIpCamera> =
        BkEzvizCameraHelper.parseCamerasJson(_settings.value.ezvizCamerasJson)

    fun saveEzvizCamera(camera: BkIpCamera) {
        val list = ezvizCameras().filterNot { it.id == camera.id } + camera
        updateSettings { it.copy(ezvizCamerasJson = BkEzvizCameraHelper.encodeCamerasJson(list)) }
        _notice.value = "บันทึกกล้อง \"${camera.name}\" (${camera.ip}) แล้ว"
        eventLog.info("EZVIZ", "Saved camera '${camera.name}' url=${camera.safeDisplayUrl()}")
    }

    fun deleteEzvizCamera(id: String) {
        val list = ezvizCameras().filterNot { it.id == id }
        updateSettings { it.copy(ezvizCamerasJson = BkEzvizCameraHelper.encodeCamerasJson(list)) }
        if (_activeEzvizCamera.value?.id == id) closeEzvizCamera()
    }

    fun openEzvizCamera(camera: BkIpCamera) {
        _activeMarketChartSymbol.value = null
        _ezvizInspectResult.value = ""
        _activeEzvizCamera.value = camera
        if (actionBus.screen.value != BkScreen.Home) {
            actionBus.goHome()
        }
        eventLog.info("EZVIZ", "Opened live view '${camera.name}' (${camera.safeDisplayUrl()})")
    }

    fun nextEzvizCamera() {
        val list = ezvizCameras()
        if (list.size <= 1) return
        val curId = _activeEzvizCamera.value?.id
        val idx = list.indexOfFirst { it.id == curId }.coerceAtLeast(0)
        openEzvizCamera(list[(idx + 1) % list.size])
    }

    fun closeEzvizCamera() {
        if (_activeEzvizCamera.value != null) {
            eventLog.info("EZVIZ", "Closed live view")
        }
        _activeEzvizCamera.value = null
        _ezvizInspecting.value = false
        _ezvizInspectResult.value = ""
    }

    fun onEzvizFrameCaptured(jpeg: ByteArray) {
        pendingEzvizFrameJpeg = jpeg
        pendingEzvizFrameLatch?.countDown()
    }

    fun requestEzvizAiInspect(question: String = "อธิบายภาพจากกล้องวงจรปิดนี้แบบกระชับ บอกว่าเห็นคน รถ หรือสิ่งผิดปกติอะไรไหมเป็นภาษาไทย") {
        val cam = _activeEzvizCamera.value ?: return
        if (_ezvizInspecting.value) return
        _ezvizInspecting.value = true
        _ezvizInspectResult.value = ""
        viewModelScope.launch(Dispatchers.IO) {
            val answer = captureAndInspectEzvizBlocking(cam, question)
            _ezvizInspecting.value = false
            _ezvizInspectResult.value = answer
            appendMessage(ChatMessage(role = 'a', text = "📹 ${cam.name}: $answer"))
            audio.speakNow(answer)
        }
    }

    private fun captureAndInspectEzvizBlocking(cam: BkIpCamera, question: String): String {
        val key = vault.get("gemini")
        if (key.isNullOrBlank()) return "ยังไม่ได้ใส่ Gemini API Key ครับ"
        val latch = java.util.concurrent.CountDownLatch(1)
        pendingEzvizFrameJpeg = null
        pendingEzvizFrameLatch = latch
        _ezvizCaptureSeq.value = _ezvizCaptureSeq.value + 1L
        val gotFrame = latch.await(7, java.util.concurrent.TimeUnit.SECONDS)
        val jpeg = pendingEzvizFrameJpeg
        pendingEzvizFrameLatch = null
        if (!gotFrame || jpeg == null || jpeg.size < 512) {
            return "ยังจับภาพสดจากกล้อง ${cam.name} ไม่ทันครับ ลองรอให้ภาพขึ้นแล้วกดใหม่อีกครั้ง"
        }
        val b64 = android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP)
        val req = JSONObject().put(
            "contents",
            org.json.JSONArray().put(
                JSONObject().put("role", "user").put(
                    "parts",
                    org.json.JSONArray()
                        .put(JSONObject().put("text", "นี่คือภาพสดจากกล้องวงจรปิด \"${cam.name}\" คำถาม: $question (ตอบภาษาไทยสั้นกระชับ 1-2 ประโยค)"))
                        .put(
                            JSONObject().put(
                                "inlineData",
                                JSONObject().put("mimeType", "image/jpeg").put("data", b64)
                            )
                        )
                )
            )
        )
        return runCatching {
            val (content, model) = geminiRestClient.generate(key, req)
            val parts = content.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    sb.append(parts.optJSONObject(i)?.optString("text", "").orEmpty())
                }
            }
            val txt = sb.toString().trim().ifBlank { "ไม่พบสิ่งผิดปกติในภาพครับ" }
            eventLog.info("EZVIZ", "Vision inspect ok ($model): ${txt.take(60)}")
            txt
        }.getOrElse { e ->
            eventLog.warn("EZVIZ", "Vision inspect failed: ${e.message}")
            "วิเคราะห์ภาพไม่สำเร็จ: ${e.message}"
        }
    }

    private fun handleSatellite429FallbackAudio(ip: String, pcm16k: ShortArray) {
        val key = vault.get("gemini") ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val wav = BkSatelliteWavFallback.pcm16ToWavBytes(pcm16k, BkSatelliteWavFallback.SAMPLE_RATE)
            val b64 = android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP)
            val sttReq = JSONObject().put(
                "contents",
                org.json.JSONArray().put(
                    JSONObject().put("role", "user").put(
                        "parts",
                        org.json.JSONArray()
                            .put(JSONObject().put("text", "ถอดเสียงพูดภาษาไทยนี้เป็นข้อความสั้นๆ เฉพาะคำพูดของผู้ใช้เท่านั้น ห้ามอธิบายเพิ่ม"))
                            .put(
                                JSONObject().put(
                                    "inlineData",
                                    JSONObject().put("mimeType", "audio/wav").put("data", b64)
                                )
                            )
                    )
                )
            )
            val spoken = runCatching {
                val (content, _) = geminiRestClient.generate(key, sttReq)
                content.optJSONArray("parts")?.optJSONObject(0)?.optString("text", "")?.trim().orEmpty()
            }.getOrDefault("")
            if (spoken.isBlank()) {
                eventLog.warn("SAT", "429 fallback STT empty for $ip")
                return@launch
            }
            eventLog.info("SAT", "429 fallback heard from $ip: $spoken")
            val reply = executeFallbackTextCommand(spoken, satelliteRoomFor(ip))
            val pcm24k = ttsBroadcaster.synthesizeTo24kPcm(reply, _settings.value.ttsSpeed, _settings.value.offlineTtsEngine)
            if (pcm24k != null && pcm24k.isNotEmpty()) {
                satelliteHub.sendSpeaker24kToActive(pcm24k)
                satelliteHub.sendCtrlToActive(SatelliteProtocol.CTRL_SPEAK_END)
            }
        }
    }

    private suspend fun executeFallbackTextCommand(spoken: String, room: String): String {
        val matchedRoutine = routineStore.findByNameOrTrigger(spoken)
        if (matchedRoutine != null && spoken.length <= 32) {
            return routineStore.runById(matchedRoutine.id)
        }
        val intent = LocalCommandRouter.route(spoken, smartHome.state.value.devices)
        if (intent != null) {
            return when (intent) {
                is LocalIntent.TellTime -> "ตอนนี้เวลา ${SimpleDateFormat("HH:mm", Locale.US).format(Date())} น. ครับ"
                is LocalIntent.TellDate -> "วันนี้${SimpleDateFormat("EEEE ที่ d MMMM yyyy", Locale("th", "TH")).format(Date())} ครับ"
                is LocalIntent.ToggleSwitch -> {
                    val ok = smartHome.setDevicePower(intent.deviceId, intent.on, intent.channel).isSuccess
                    if (ok) intent.replyTh else "สั่งงาน ${intent.deviceName} ไม่สำเร็จครับ"
                }
                is LocalIntent.SwitchAll -> {
                    smartHome.state.value.devices.forEach { d ->
                        smartHome.setDevicePower(d.id, intent.on, 1)
                    }
                    intent.replyTh
                }
                else -> "รับทราบคำสั่ง $spoken แล้วครับ"
            }
        }
        // Fallback smart light heuristic for Thai commands ("เปิดไฟ...", "ปิดไฟ...")
        val low = spoken.lowercase()
        if ((low.contains("เปิดไฟ") || low.contains("ปิดไฟ")) && smartHome.configured()) {
            val turnOn = low.contains("เปิดไฟ") && !low.contains("ปิดไฟ")
            val target = spoken.replace("เปิดไฟ", "").replace("ปิดไฟ", "").replace("ให้หน่อย", "").replace("ครับ", "").trim().ifBlank { room }
            val args = JSONObject()
                .put("action", "switch")
                .put("device", target)
                .put("power", if (turnOn) "on" else "off")
            val res = smartHome.runToolBlocking(args)
            return if (res.optBoolean("ok", false)) {
                "${if (turnOn) "เปิด" else "ปิด"}ไฟ${if (target.isNotBlank()) " $target" else ""}ให้แล้วครับ"
            } else {
                res.optString("error", "สั่งงานไฟไม่สำเร็จครับ")
            }
        }
        // General short REST answer (separate quota pool from Live!)
        val key = vault.get("gemini") ?: return "โควตาเจมิไนเต็มชั่วคราวครับ"
        return runCatching {
            restAgent.reply(key, listOf(Turn('u', spoken))).take(220)
        }.getOrDefault("โควตาเจมิไนเต็มชั่วคราว แต่สั่งเปิดปิดไฟได้ปกติครับ")
    }

    private fun ezvizCameraTool(): Tool = Tool(
        name = "ezviz_camera",
        description = "เปิดดูภาพสดกล้องวงจรปิด EZVIZ / RTSP ในบ้าน (open/close/list) หรือแคปภาพสดให้ AI วิเคราะห์ว่ามีใครอยู่ไหม (inspect)",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("action", JSONObject().put("type", "string").put("enum", org.json.JSONArray(listOf("open", "inspect", "close", "list"))))
                    .put("camera_name", JSONObject().put("type", "string").put("description", "ชื่อกล้อง เช่น หน้าบ้าน, โรงรถ (เว้นว่างได้เพื่อเลือกกล้องแรก)"))
                    .put("question", JSONObject().put("type", "string").put("description", "คำถามสำหรับ action=inspect เช่น มีใครอยู่หน้าบ้านไหม"))
            )
            .put("required", org.json.JSONArray(listOf("action")))
    ) { args ->
        val action = args.optString("action", "open").trim().lowercase()
        val camName = args.optString("camera_name", "").trim()
        val question = args.optString("question", "มีใครหรือรถอยู่หน้ากล้องไหม อธิบายสั้นๆ").trim()
        val cams = ezvizCameras()
        when (action) {
            "close" -> {
                closeEzvizCamera()
                JSONObject().put("ok", true).put("state", "closed")
            }
            "list" -> {
                val arr = org.json.JSONArray()
                cams.forEach { arr.put(JSONObject().put("name", it.name).put("ip", it.ip)) }
                JSONObject().put("ok", true).put("cameras", arr)
            }
            "open" -> {
                val cam = BkEzvizCameraHelper.findByVoiceQuery(cams, camName)
                if (cam == null) {
                    JSONObject().put("ok", false).put("error", "ยังไม่ได้เพิ่มกล้อง EZVIZ ในหน้าตั้งค่า → ธีม & กล้อง")
                } else {
                    openEzvizCamera(cam)
                    JSONObject().put("ok", true).put("camera", cam.name).put("ip", cam.ip)
                }
            }
            "inspect" -> {
                val cam = BkEzvizCameraHelper.findByVoiceQuery(cams, camName)
                if (cam == null) {
                    JSONObject().put("ok", false).put("error", "ยังไม่ได้เพิ่มกล้อง EZVIZ ในหน้าตั้งค่า → ธีม & กล้อง")
                } else {
                    val alreadyOpen = _activeEzvizCamera.value?.id == cam.id
                    if (!alreadyOpen) {
                        openEzvizCamera(cam)
                        Thread.sleep(2_200L) // Give RTSP TCP stream a moment to render first frame
                    }
                    _ezvizInspecting.value = true
                    val answer = captureAndInspectEzvizBlocking(cam, question)
                    _ezvizInspecting.value = false
                    _ezvizInspectResult.value = answer
                    JSONObject().put("ok", true).put("camera", cam.name).put("analysis", answer)
                }
            }
            else -> JSONObject().put("error", "unknown action $action")
        }
    }

    private fun broadcastSatellitesTool(): Tool = Tool(
        name = "broadcast_satellites",
        description = "ประกาศข้อความเสียงออกลำโพงบอร์ดรอง ESP32 ทุกตัวในบ้านพร้อมกัน (อินเตอร์คอม / แจ้งเตือน)",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject().put("message", JSONObject().put("type", "string").put("description", "ข้อความที่จะประกาศ"))
            )
            .put("required", org.json.JSONArray(listOf("message")))
    ) { args ->
        val msg = args.optString("message").trim()
        if (msg.isEmpty()) {
            JSONObject().put("error", "ข้อความว่าง")
        } else {
            broadcastAnnouncementToSatellites(msg)
            JSONObject().put("ok", true).put("sent", msg).put("peers", satellitePeers.value.count { it.isOnline() })
        }
    }

    fun wake() = client.sendCmd("wake")
    fun sleep() = client.sendCmd("sleep")
    fun toggleMic() = client.sendCmd("toggle_mic")
    fun interrupt() = client.sendCmd("interrupt")
    fun setVolume(vol: Int) = client.sendCmd("volume", vol.coerceIn(0, 100))

    fun openMarketChart(rawSymbolOrQuery: String = "GC=F") {
        val sym = BkWebTools.resolveChartSymbol(rawSymbolOrQuery)
        _activeEzvizCamera.value = null // Keep home stage uncluttered
        _activeMarketChartSymbol.value = sym
        if (actionBus.screen.value != BkScreen.Home) {
            actionBus.goHome()
        }
        eventLog.info("MARKET", "Opened home candlestick chart '$sym'")
        if (marketClient.snapshot.value.quotes.isEmpty() ||
            marketClient.snapshot.value.quotes.none { it.symbol.equals(sym, ignoreCase = true) }
        ) {
            refreshMarketNow()
        }
    }

    fun closeMarketChart() {
        if (_activeMarketChartSymbol.value != null) {
            eventLog.info("MARKET", "Closed home candlestick chart")
        }
        _activeMarketChartSymbol.value = null
    }

    fun toggleHomeMarketChart() {
        if (_activeMarketChartSymbol.value != null) {
            closeMarketChart()
        } else {
            openMarketChart("GC=F")
        }
    }

    private fun marketChartTool(): Tool = Tool(
        name = "market_chart",
        description = "เปิดหรือปิดกราฟแท่งเทียนราคาทองคำโลก (XAU/USD), บิตคอยน์, หรือหุ้น ลอยบนหน้าหุ่นยนต์หลักทันที",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "action",
                        JSONObject()
                            .put("type", "string")
                            .put("enum", JSONArray().put("open").put("close"))
                            .put("description", "open = เปิดกราฟแท่งเทียนบนหน้าหุ่นยนต์, close = ปิดกราฟ")
                    )
                    .put(
                        "symbol",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "ชื่อหรือสัญลักษณ์ เช่น ทองคำ, XAU/USD, BTC, NVDA, TSLA, PTT (ค่าเริ่มต้น ทองคำโลก GC=F)")
                    )
            )
            .put("required", JSONArray().put("action"))
    ) { args ->
        val action = args.optString("action", "open").trim().lowercase()
        val symRaw = args.optString("symbol", "GC=F").trim()
        if (action == "close") {
            closeMarketChart()
            JSONObject().put("ok", true).put("action", "closed")
        } else {
            val sym = BkWebTools.resolveChartSymbol(symRaw)
            openMarketChart(sym)
            val snap = marketClient.snapshot.value
            val out = JSONObject().put("ok", true).put("symbol", sym)
            if (sym == "GC=F" && snap.goldUsd > 0.0) {
                out.put("gold_usd_oz", snap.goldUsd).put("gold_thb_baht", snap.goldThbBaht)
            }
            out
        }
    }

    fun sendTwincoreTestPulse() {
        twincoreBridge.pushToast("BK v2.7.0 LINKED OK!", 6_000L)
        viewModelScope.launch(Dispatchers.IO) {
            if (!twincoreBridge.linkState.value.running && _settings.value.twincoreEnabled) {
                twincoreBridge.start()
            }
            broadcastTwincoreSnapshot()
        }
        _notice.value = "ส่งสัญญาณทดสอบไปที่จอ TWINCORE แล้วครับ"
    }

    private fun handleTwincoreCommand(cmd: String) {
        viewModelScope.launch(Dispatchers.Main) {
            when (cmd) {
                "double_tap", "toggle_music_or_stop_alarm" -> {
                    when {
                        _ringingAlert.value != null -> {
                            dismissRingingAlert()
                            twincoreBridge.pushToast("ALARM STOPPED")
                        }
                        _musicState.value.currentTrack != null -> {
                            toggleYouTubePlayPause()
                            val playingNow = _musicState.value.playing
                            twincoreBridge.pushToast(if (playingNow) "MUSIC PLAYING" else "MUSIC PAUSED")
                        }
                        ambientState.value.active -> {
                            stopAmbientSound()
                            twincoreBridge.pushToast("AMBIENT STOPPED")
                        }
                        _hasApiKey.value && !liveClient.isConnectingOrReady() -> {
                            startLiveSession(withPhoneMic = true)
                            twincoreBridge.pushToast("BK LISTENING...")
                        }
                        else -> twincoreBridge.pushToast("BK READY")
                    }
                }
                "stop_alarm" -> {
                    dismissRingingAlert()
                    twincoreBridge.pushToast("ALARM STOPPED")
                }
                "toggle_music" -> {
                    if (_musicState.value.currentTrack != null) {
                        toggleYouTubePlayPause()
                    }
                }
                "wake" -> {
                    if (_hasApiKey.value && !liveClient.isConnectingOrReady()) {
                        startLiveSession(withPhoneMic = true)
                    }
                }
            }
        }
    }

    private fun broadcastTwincoreSnapshot() {
        val nowMs = System.currentTimeMillis()
        val cfg = _settings.value
        val cal = java.util.Calendar.getInstance()
        val inDnd = BkTimerAlarmHelper.isInDndWindow(
            cal.get(java.util.Calendar.HOUR_OF_DAY),
            cfg.dndEnabled,
            cfg.dndStartHour,
            cfg.dndEndHour
        )
        // Refresh Bangchak Gasohol 95 price quietly every 30 min (retry in 60s if still 0)
        val oilRetryInterval = if (cachedGasohol95Thb <= 0.0) 60_000L else 30 * 60_000L
        if (nowMs - lastOilFetchMs > oilRetryInterval) {
            lastOilFetchMs = nowMs
            runCatching {
                val oil = webTools.fetchOilPriceSilent()
                val g95 = BkWebTools.extractGasohol95Price(oil)
                if (g95 > 0.0) {
                    cachedGasohol95Thb = g95
                    eventLog.info("TWINCORE", "Bangchak Oil G95 synced: $g95 THB")
                }
            }
        }

        val music = _musicState.value
        val amb = ambientState.value
        val isMusicOn = music.playing || amb.active
        val trackTitle = when {
            music.playing && music.currentTrack != null -> music.currentTrack.title
            amb.active -> "AMBIENT ${amb.kind.name}"
            else -> ""
        }
        val aiState = when {
            _ringingAlert.value != null || _liveCard.value?.kind == "SENTRY" -> "ALERT"
            liveSpeaking.value || mobileSpeaking.value -> "SPEAKING"
            isMusicOn -> "DANCING"
            liveClient.isReady() || _busy.value || satelliteHub.isSatelliteBusy() -> "LISTENING"
            inDnd -> "SLEEP"
            else -> "READY"
        }

        val snap = marketClient.snapshot.value
        val btcQuote = snap.quotes.firstOrNull { it.symbol.equals("BTC-USD", ignoreCase = true) }
        val soonestTimer = _activeTimers.value.minByOrNull { it.fireAtMs }
        val timerSec = soonestTimer?.let { ((it.fireAtMs - nowMs) / 1000L).toInt().coerceAtLeast(0) } ?: 0

        // Compact ASCII Tuya summary: e.g. "INDOOR:1,PORCH:0,FRONT:0"
        val tuyaEntries = mutableListOf<String>()
        var swIdx = 0
        for (d in smartHome.state.value.devices) {
            if (!d.isSwitchable() && !d.isAc()) continue
            if (d.name.contains("gateway", ignoreCase = true) || d.name.contains("hub", ignoreCase = true)) continue
            val chCount = d.channels.coerceAtLeast(1)
            if (chCount == 1) {
                val lbl = BkTwincoreBridge.mapSwitchToAsciiLabel(d.name, swIdx++)
                tuyaEntries += "$lbl:${if (d.isOn(1)) 1 else 0}"
            } else {
                for (ch in 1..chCount) {
                    val chName = d.channelNames[ch]?.ifBlank { null } ?: "${d.name} $ch"
                    val lbl = BkTwincoreBridge.mapSwitchToAsciiLabel(chName, swIdx++)
                    tuyaEntries += "$lbl:${if (d.isOn(ch)) 1 else 0}"
                    if (tuyaEntries.size >= 4) break
                }
            }
            if (tuyaEntries.size >= 4) break
        }

        val payload = BkTwincorePayload(
            aiState = aiState,
            dnd = inDnd,
            musicPlaying = isMusicOn,
            trackTitle = trackTitle,
            goldThb = snap.goldThbBaht.toInt(),
            goldChgPct = snap.goldChangePct,
            btcUsd = btcQuote?.price?.toInt() ?: 0,
            oilThb = cachedGasohol95Thb,
            timerSec = timerSec,
            timerLabel = soonestTimer?.label.orEmpty(),
            satellitesOnline = satelliteHub.peers.value.count { it.isOnline() },
            tuyaSummary = tuyaEntries.joinToString(","),
            toast = twincoreBridge.activeToast(nowMs)
        )
        twincoreBridge.broadcastState(payload)
    }

    override fun onCleared() {
        liveClient.disconnect()
        liveAudio.stop()
        cameraEngine.stopAll()
        proximitySensor.setEnabled(false)
        webStudio.stop()
        twincoreBridge.stop()
        audio.release()
        ambientAudio.stop()
        capyTts.release()
        JavitBackgroundService.stop(getApplication())
        audioEngine.stop()
        client.disconnect()
        super.onCleared()
    }
}

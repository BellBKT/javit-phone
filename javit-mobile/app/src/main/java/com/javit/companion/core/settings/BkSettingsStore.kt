package com.javit.companion.core.settings

import com.javit.companion.storage.AtomicFileStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent BK Phone Main settings:
 * - preferredModel: primary Gemini Live model ("gemini-4-live")
 * - hudTheme: "cyan" | "mark85" | "emerald" | "violet" (D7)
 * - sfxEnabled: subtle Iron Man Sci-Fi audio cues (D7)
 * - proximityWaveEnabled: hand-wave over top sensor to wake/mute (C6)
 * - standbyWakeEnabled: C3 zero-beep local VAD standby gate (saves Gemini Live quota)
 * - webStudioEnabled: D6 local PC browser studio on port 8080
 * - sentryEnabled: C6-b camera motion sentry mode
 */
data class BkSettings(
    val phoneMode: Boolean = true,
    val wakeMode: Int = 1,
    val wakeEnabled: Boolean = false,
    val consolidate: Boolean = false,
    val tuyaRegion: String = "sg",
    val favoritePackages: List<String> = emptyList(),
    val preferredModel: String = "gemini-4-live",
    val liveVoiceName: String = "Aoede",
    val avatarFaceMode: Boolean = false,
    val satelliteHubEnabled: Boolean = true,
    val satelliteKey: String = "",
    val satelliteMirrorPhone: Boolean = false,
    val hudTheme: String = "cyan",
    val sfxEnabled: Boolean = true,
    val proximityWaveEnabled: Boolean = true,
    val standbyWakeEnabled: Boolean = false,
    val webStudioEnabled: Boolean = true,
    val sentryEnabled: Boolean = false,
    val micSensitivity: Int = 8,
    val micAgcEnabled: Boolean = true,
    val ttsSpeed: Float = 1.05f,
    val ttsPitch: Float = 1.0f,
    val autoSpeak: Boolean = true,
    val weatherCity: String = "",
    val agentName: String = "BK",
    val agentGender: String = "male", // male ("ครับ"), female ("ค่ะ/คะ"), neutral
    val userName: String = "",
    val personaStyle: String = "jarvis",
    val googleSearchEnabled: Boolean = true,
    val phoneIdleClockSec: Int = 0,         // 0=off, 60/180/300/600s auto AMOLED clock screensaver on Home
    val phoneNightAuto: Boolean = false,    // Auto enter AMOLED Night Stand + dim screen during night hours
    val phoneNightStartHour: Int = 22,      // 0..23
    val phoneNightEndHour: Int = 6,         // 0..23
    val phoneNightBrightnessPct: Int = 12,  // 5..60% window brightness in Night Stand
    val useGodot3d: Boolean = true,         // Option 2: Godot 4.4 Pro 3D Stage (false = lightweight Filament fallback)
    val faceTrackingEnabled: Boolean = false, // Optional front-camera hardware face tracking for robot Look-At
    val homeCinemaLayout: Boolean = true,   // Full-Bleed 86% Cinema Hero Home Screen (false = classic boxed layout)
    val homeGlassAlphaPct: Int = 34,        // 0..85% translucent frosted glass alpha for floating HUD overlays
    val homeShowQuickDock: Boolean = false, // Optional bottom quick shortcuts dock (hidden by default for 86% robot stage)
    val homeShowFavoriteApps: Boolean = false, // Optional favorite apps strip on Home (hidden by default for 86% robot stage)
    val homeTranscriptAutoHide: Boolean = true, // Auto-hide live transcript when quiet so robot stage stays unobstructed
    val marketEnabled: Boolean = true,          // Live Gold + Stock + Crypto dashboard & ES3C28P chart feed
    val marketSymbols: String = "GC=F,BTC-USD,NVDA,TSLA,PTT.BK,^SET.BK",
    val marketRefreshMin: Int = 5,              // 1..60 min auto-refresh interval
    val marketAlertsJson: String = "[]",        // Persisted JSON list of MarketPriceAlert
    val satelliteRoomsJson: String = "{}",      // IP -> Room name map for Room-Aware AI & Smart Home
    val satelliteBroadcastAlerts: Boolean = true, // Broadcast routines, reminders & price alerts to all satellites
    val offlineTtsEngine: String = "capy_male", // capy_male | capy_female | android (offline/fallback & broadcast TTS)
    val liveIdleSleepSec: Int = 30,             // Auto-sleep Gemini Live back to Standby after silence (0=off, 20/30/60s)
    val dndEnabled: Boolean = true,             // Silence non-urgent market/broadcast alerts during sleep hours
    val dndStartHour: Int = 23,                 // DND start hour (0..23)
    val dndEndHour: Int = 6,                    // DND end hour (0..23)
    val alarmsJson: String = "[]",              // Persisted JSON list of BkClockAlarm
    val ezvizCamerasJson: String = "[]",        // Persisted JSON list of user-configured EZVIZ / RTSP cameras
    val twincoreEnabled: Boolean = true         // 2-way LAN UDP link to ESP32 TWINCORE (3 screens + WS2812 + Touch)
)

class BkSettingsStore(private val store: AtomicFileStore) {
    private val lock = Any()

    fun load(): BkSettings = synchronized(lock) { loadUnlocked() }

    fun save(settings: BkSettings): Boolean = synchronized(lock) { saveUnlocked(settings) }

    fun update(transform: (BkSettings) -> BkSettings): BkSettings = synchronized(lock) {
        val raw = transform(loadUnlocked())
        val normalized = normalize(raw)
        saveUnlocked(normalized)
        normalized
    }

    private fun normalize(raw: BkSettings): BkSettings = raw.copy(
        wakeMode = raw.wakeMode.coerceIn(0, 2),
        tuyaRegion = raw.tuyaRegion.trim().lowercase().ifBlank { "sg" },
        preferredModel = raw.preferredModel.trim().ifBlank { "gemini-4-live" },
        liveVoiceName = raw.liveVoiceName.trim().ifBlank { "Aoede" },
        satelliteKey = raw.satelliteKey.trim().take(48),
        hudTheme = raw.hudTheme.trim().lowercase().takeIf { it in setOf("cyan", "mark85", "emerald", "violet") } ?: "cyan",
        micSensitivity = raw.micSensitivity.coerceIn(1, 10),
        ttsSpeed = raw.ttsSpeed.coerceIn(0.6f, 1.6f),
        ttsPitch = raw.ttsPitch.coerceIn(0.6f, 1.4f),
        weatherCity = raw.weatherCity.trim().take(48),
        agentName = raw.agentName.trim().take(32).ifBlank { "BK" },
        agentGender = raw.agentGender.trim().lowercase().takeIf { it in setOf("male", "female", "neutral") } ?: "male",
        userName = raw.userName.trim().take(48),
        personaStyle = raw.personaStyle.trim().lowercase().takeIf { it in setOf("jarvis", "friendly", "concise", "sichon_south") } ?: "jarvis",
        phoneIdleClockSec = raw.phoneIdleClockSec.coerceIn(0, 3600),
        phoneNightStartHour = raw.phoneNightStartHour.coerceIn(0, 23),
        phoneNightEndHour = raw.phoneNightEndHour.coerceIn(0, 23),
        phoneNightBrightnessPct = raw.phoneNightBrightnessPct.coerceIn(5, 60),
        homeGlassAlphaPct = raw.homeGlassAlphaPct.coerceIn(0, 85),
        marketSymbols = raw.marketSymbols.trim().take(120).ifBlank { "GC=F,BTC-USD,NVDA,TSLA,PTT.BK,^SET.BK" },
        marketRefreshMin = raw.marketRefreshMin.coerceIn(1, 60),
        offlineTtsEngine = raw.offlineTtsEngine.trim().lowercase()
            .takeIf { it in setOf("capy_male", "capy_female", "android") } ?: "capy_male",
        liveIdleSleepSec = raw.liveIdleSleepSec.coerceIn(0, 180),
        dndStartHour = raw.dndStartHour.coerceIn(0, 23),
        dndEndHour = raw.dndEndHour.coerceIn(0, 23)
    )

    private fun loadUnlocked(): BkSettings {
        val raw = store.readText { runCatching { JSONObject(it) }.isSuccess } ?: return BkSettings()
        return try {
            val o = JSONObject(raw)
            val favs = mutableListOf<String>()
            val arr = o.optJSONArray("favoritePackages")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val pkg = arr.optString(i).trim()
                    if (pkg.isNotEmpty()) favs += pkg
                }
            }
            normalize(
                BkSettings(
                    phoneMode = o.optBoolean("phoneMode", true),
                    wakeMode = o.optInt("wakeMode", 1),
                    wakeEnabled = o.optBoolean("wakeEnabled", false),
                    consolidate = o.optBoolean("consolidate", false),
                    tuyaRegion = o.optString("tuyaRegion", "sg"),
                    favoritePackages = favs,
                    preferredModel = o.optString("preferredModel", "gemini-4-live"),
                    liveVoiceName = o.optString("liveVoiceName", "Aoede"),
                    avatarFaceMode = o.optBoolean("avatarFaceMode", false),
                    satelliteHubEnabled = o.optBoolean("satelliteHubEnabled", true),
                    satelliteKey = o.optString("satelliteKey", ""),
                    satelliteMirrorPhone = o.optBoolean("satelliteMirrorPhone", false),
                    hudTheme = o.optString("hudTheme", "cyan"),
                    sfxEnabled = o.optBoolean("sfxEnabled", true),
                    proximityWaveEnabled = o.optBoolean("proximityWaveEnabled", true),
                    standbyWakeEnabled = o.optBoolean("standbyWakeEnabled", false),
                    webStudioEnabled = o.optBoolean("webStudioEnabled", true),
                    sentryEnabled = o.optBoolean("sentryEnabled", false),
                    micSensitivity = o.optInt("micSensitivity", 8),
                    micAgcEnabled = o.optBoolean("micAgcEnabled", true),
                    ttsSpeed = o.optDouble("ttsSpeed", 1.05).toFloat(),
                    ttsPitch = o.optDouble("ttsPitch", 1.0).toFloat(),
                    autoSpeak = o.optBoolean("autoSpeak", true),
                    weatherCity = o.optString("weatherCity", ""),
                    agentName = o.optString("agentName", "BK"),
                    agentGender = o.optString("agentGender", "male"),
                    userName = o.optString("userName", ""),
                    personaStyle = o.optString("personaStyle", "jarvis"),
                    googleSearchEnabled = o.optBoolean("googleSearchEnabled", true),
                    phoneIdleClockSec = o.optInt("phoneIdleClockSec", 0),
                    phoneNightAuto = o.optBoolean("phoneNightAuto", false),
                    phoneNightStartHour = o.optInt("phoneNightStartHour", 22),
                    phoneNightEndHour = o.optInt("phoneNightEndHour", 6),
                    phoneNightBrightnessPct = o.optInt("phoneNightBrightnessPct", 12),
                    useGodot3d = o.optBoolean("useGodot3d", true),
                    faceTrackingEnabled = o.optBoolean("faceTrackingEnabled", false),
                    homeCinemaLayout = o.optBoolean("homeCinemaLayout", true),
                    homeGlassAlphaPct = o.optInt("homeGlassAlphaPct", 34),
                    homeShowQuickDock = o.optBoolean("homeShowQuickDock", false),
                    homeShowFavoriteApps = o.optBoolean("homeShowFavoriteApps", false),
                    homeTranscriptAutoHide = o.optBoolean("homeTranscriptAutoHide", true),
                    marketEnabled = o.optBoolean("marketEnabled", true),
                    marketSymbols = o.optString("marketSymbols", "GC=F,BTC-USD,NVDA,TSLA,PTT.BK,^SET.BK"),
                    marketRefreshMin = o.optInt("marketRefreshMin", 5),
                    marketAlertsJson = o.optString("marketAlertsJson", "[]"),
                    satelliteRoomsJson = o.optString("satelliteRoomsJson", "{}"),
                    satelliteBroadcastAlerts = o.optBoolean("satelliteBroadcastAlerts", true),
                    offlineTtsEngine = o.optString("offlineTtsEngine", "capy_male"),
                    liveIdleSleepSec = o.optInt("liveIdleSleepSec", 30),
                    dndEnabled = o.optBoolean("dndEnabled", true),
                    dndStartHour = o.optInt("dndStartHour", 23),
                    dndEndHour = o.optInt("dndEndHour", 6),
                    alarmsJson = o.optString("alarmsJson", "[]"),
                    ezvizCamerasJson = o.optString("ezvizCamerasJson", "[]"),
                    twincoreEnabled = o.optBoolean("twincoreEnabled", true)
                )
            )
        } catch (_: Exception) {
            BkSettings()
        }
    }

    private fun saveUnlocked(settings: BkSettings): Boolean {
        val s = normalize(settings)
        val o = JSONObject()
            .put("phoneMode", s.phoneMode)
            .put("wakeMode", s.wakeMode)
            .put("wakeEnabled", s.wakeEnabled)
            .put("consolidate", s.consolidate)
            .put("tuyaRegion", s.tuyaRegion)
            .put("favoritePackages", JSONArray(s.favoritePackages))
            .put("preferredModel", s.preferredModel)
            .put("liveVoiceName", s.liveVoiceName)
            .put("avatarFaceMode", s.avatarFaceMode)
            .put("satelliteHubEnabled", s.satelliteHubEnabled)
            .put("satelliteKey", s.satelliteKey)
            .put("satelliteMirrorPhone", s.satelliteMirrorPhone)
            .put("hudTheme", s.hudTheme)
            .put("sfxEnabled", s.sfxEnabled)
            .put("proximityWaveEnabled", s.proximityWaveEnabled)
            .put("standbyWakeEnabled", s.standbyWakeEnabled)
            .put("webStudioEnabled", s.webStudioEnabled)
            .put("sentryEnabled", s.sentryEnabled)
            .put("micSensitivity", s.micSensitivity)
            .put("micAgcEnabled", s.micAgcEnabled)
            .put("ttsSpeed", s.ttsSpeed.toDouble())
            .put("ttsPitch", s.ttsPitch.toDouble())
            .put("autoSpeak", s.autoSpeak)
            .put("weatherCity", s.weatherCity)
            .put("agentName", s.agentName)
            .put("agentGender", s.agentGender)
            .put("userName", s.userName)
            .put("personaStyle", s.personaStyle)
            .put("googleSearchEnabled", s.googleSearchEnabled)
            .put("phoneIdleClockSec", s.phoneIdleClockSec)
            .put("phoneNightAuto", s.phoneNightAuto)
            .put("phoneNightStartHour", s.phoneNightStartHour)
            .put("phoneNightEndHour", s.phoneNightEndHour)
            .put("phoneNightBrightnessPct", s.phoneNightBrightnessPct)
            .put("useGodot3d", s.useGodot3d)
            .put("faceTrackingEnabled", s.faceTrackingEnabled)
            .put("homeCinemaLayout", s.homeCinemaLayout)
            .put("homeGlassAlphaPct", s.homeGlassAlphaPct)
            .put("homeShowQuickDock", s.homeShowQuickDock)
            .put("homeShowFavoriteApps", s.homeShowFavoriteApps)
            .put("homeTranscriptAutoHide", s.homeTranscriptAutoHide)
            .put("marketEnabled", s.marketEnabled)
            .put("marketSymbols", s.marketSymbols)
            .put("marketRefreshMin", s.marketRefreshMin)
            .put("marketAlertsJson", s.marketAlertsJson)
            .put("satelliteRoomsJson", s.satelliteRoomsJson)
            .put("satelliteBroadcastAlerts", s.satelliteBroadcastAlerts)
            .put("offlineTtsEngine", s.offlineTtsEngine)
            .put("liveIdleSleepSec", s.liveIdleSleepSec)
            .put("dndEnabled", s.dndEnabled)
            .put("dndStartHour", s.dndStartHour)
            .put("dndEndHour", s.dndEndHour)
            .put("alarmsJson", s.alarmsJson)
            .put("ezvizCamerasJson", s.ezvizCamerasJson)
            .put("twincoreEnabled", s.twincoreEnabled)
        return store.writeText(o.toString())
    }

    companion object {
        /** Returns true if `hour` (0..23) falls inside [startHour, endHour), handling midnight wrap (e.g. 22 -> 6). */
        fun isHourInWindow(hour: Int, startHour: Int, endHour: Int): Boolean {
            if (startHour == endHour) return false
            val h = ((hour % 24) + 24) % 24
            val s = ((startHour % 24) + 24) % 24
            val e = ((endHour % 24) + 24) % 24
            return if (s < e) h in s until e else (h >= s || h < e)
        }
    }
}

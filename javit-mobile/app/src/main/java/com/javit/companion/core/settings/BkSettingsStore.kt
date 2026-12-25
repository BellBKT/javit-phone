package com.javit.companion.core.settings

import com.javit.companion.storage.AtomicFileStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent BK Phone Main settings aligned with esp32s31's Settings:
 * - wakeMode: 0 = direct voice (speak anytime), 1 = wake-word guard ("บีเค/จาวิส", TV safe)
 * - micSensitivity: 1..10 (default 8 = far-field ~2-3m)
 * - preferredModel: primary Gemini text/multimodal model
 * - weatherCity: default city for weather lookups (blank = auto/Bangkok)
 * - personaStyle: "jarvis" (สุขุม), "friendly" (เป็นกันเอง), "concise" (กระชับสั้น)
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
    val satelliteMirrorPhone: Boolean = true,
    val micSensitivity: Int = 8,
    val micAgcEnabled: Boolean = true,
    val ttsSpeed: Float = 1.05f,
    val ttsPitch: Float = 1.0f,
    val autoSpeak: Boolean = true,
    val weatherCity: String = "",
    val userName: String = "",
    val personaStyle: String = "jarvis",
    val googleSearchEnabled: Boolean = true
)

class BkSettingsStore(private val store: AtomicFileStore) {
    private val lock = Any()

    fun load(): BkSettings = synchronized(lock) { loadUnlocked() }

    fun save(settings: BkSettings): Boolean = synchronized(lock) { saveUnlocked(settings) }

    /** Atomic read-modify-write so concurrent callers never clobber each other's fields. */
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
        micSensitivity = raw.micSensitivity.coerceIn(1, 10),
        ttsSpeed = raw.ttsSpeed.coerceIn(0.6f, 1.6f),
        ttsPitch = raw.ttsPitch.coerceIn(0.6f, 1.4f),
        weatherCity = raw.weatherCity.trim().take(48),
        userName = raw.userName.trim().take(48),
        personaStyle = raw.personaStyle.trim().lowercase().takeIf { it in setOf("jarvis", "friendly", "concise") } ?: "jarvis"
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
                    satelliteMirrorPhone = o.optBoolean("satelliteMirrorPhone", true),
                    micSensitivity = o.optInt("micSensitivity", 8),
                    micAgcEnabled = o.optBoolean("micAgcEnabled", true),
                    ttsSpeed = o.optDouble("ttsSpeed", 1.05).toFloat(),
                    ttsPitch = o.optDouble("ttsPitch", 1.0).toFloat(),
                    autoSpeak = o.optBoolean("autoSpeak", true),
                    weatherCity = o.optString("weatherCity", ""),
                    userName = o.optString("userName", ""),
                    personaStyle = o.optString("personaStyle", "jarvis"),
                    googleSearchEnabled = o.optBoolean("googleSearchEnabled", true)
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
            .put("micSensitivity", s.micSensitivity)
            .put("micAgcEnabled", s.micAgcEnabled)
            .put("ttsSpeed", s.ttsSpeed.toDouble())
            .put("ttsPitch", s.ttsPitch.toDouble())
            .put("autoSpeak", s.autoSpeak)
            .put("weatherCity", s.weatherCity)
            .put("userName", s.userName)
            .put("personaStyle", s.personaStyle)
            .put("googleSearchEnabled", s.googleSearchEnabled)
        return store.writeText(o.toString())
    }
}

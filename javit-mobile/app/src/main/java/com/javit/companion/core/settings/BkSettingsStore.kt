package com.javit.companion.core.settings

import com.javit.companion.storage.AtomicFileStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent BK Phone Main settings aligned with esp32s31's Settings:
 * - wakeMode: 0 = wake+loud, 1 = wake-only (TV guard), 2 = wake+loud (clock=wake-only)
 * - consolidate: false = remember only when explicitly asked (esp32s31 default)
 * - tuyaRegion: default "sg" (Singapore, Thai Smart Life accounts since 2025-06)
 */
data class BkSettings(
    val phoneMode: Boolean = true,
    val wakeMode: Int = 1,
    val wakeEnabled: Boolean = false,
    val consolidate: Boolean = false,
    val tuyaRegion: String = "sg",
    val favoritePackages: List<String> = emptyList()
)

class BkSettingsStore(private val store: AtomicFileStore) {
    private val lock = Any()

    fun load(): BkSettings = synchronized(lock) { loadUnlocked() }

    fun save(settings: BkSettings): Boolean = synchronized(lock) { saveUnlocked(settings) }

    /** Atomic read-modify-write so concurrent callers never clobber each other's fields. */
    fun update(transform: (BkSettings) -> BkSettings): BkSettings = synchronized(lock) {
        val raw = transform(loadUnlocked())
        val normalized = raw.copy(
            wakeMode = raw.wakeMode.coerceIn(0, 2),
            tuyaRegion = raw.tuyaRegion.trim().lowercase().ifBlank { "sg" }
        )
        saveUnlocked(normalized)
        normalized
    }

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
            BkSettings(
                phoneMode = o.optBoolean("phoneMode", true),
                wakeMode = o.optInt("wakeMode", 1).coerceIn(0, 2),
                wakeEnabled = o.optBoolean("wakeEnabled", false),
                consolidate = o.optBoolean("consolidate", false),
                tuyaRegion = o.optString("tuyaRegion", "sg").lowercase().ifBlank { "sg" },
                favoritePackages = favs
            )
        } catch (_: Exception) {
            BkSettings()
        }
    }

    private fun saveUnlocked(settings: BkSettings): Boolean {
        val o = JSONObject()
            .put("phoneMode", settings.phoneMode)
            .put("wakeMode", settings.wakeMode.coerceIn(0, 2))
            .put("wakeEnabled", settings.wakeEnabled)
            .put("consolidate", settings.consolidate)
            .put("tuyaRegion", settings.tuyaRegion.lowercase().ifBlank { "sg" })
            .put("favoritePackages", JSONArray(settings.favoritePackages))
        return store.writeText(o.toString())
    }
}

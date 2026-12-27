package com.javit.companion.ui.avatar3d

import com.javit.companion.storage.AtomicFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.Locale

data class AvatarTuning(
    val scaleMultiplier: Float = 1.0f,  // 0.50 .. 1.80
    val yOffset: Float = 0.0f,          // -0.80 .. +0.80
    val yawDeg: Float = 0.0f,           // 0, 90, 180, 270
    val proceduralMotion: Boolean = true
)

data class BkAvatarEntry(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val assetPath: String? = null,      // non-null for built-in APK assets
    val filePath: String? = null,       // non-null for user / external GLB files
    val isBuiltIn: Boolean = false,
    val isMixamoBk: Boolean = false,
    val sizeBytes: Long = 0L
)

/**
 * Multi-Avatar 3D Gallery managing:
 * - Built-in `BK ต้นฉบับ (9 ท่าเต็ม)`
 * - Unlimited user / preloaded `.glb` models in `files/avatars/` and `externalFiles/avatars/`
 * - Persistent per-avatar Auto-Fit tuning (size, height, rotation, procedural motion)
 */
class BkAvatarCatalog(
    private val internalAvatarsDir: File,
    private val externalAvatarsDir: File?,
    private val legacyCustomFile: File?,
    private val store: AtomicFileStore
) {
    private val lock = Any()
    private val tuningMap = LinkedHashMap<String, AvatarTuning>()

    private val _avatars = MutableStateFlow<List<BkAvatarEntry>>(BUILT_IN)
    val avatars: StateFlow<List<BkAvatarEntry>> = _avatars.asStateFlow()

    private val _selectedId = MutableStateFlow(DEFAULT_ID)
    val selectedId: StateFlow<String> = _selectedId.asStateFlow()

    private val _selectedTuning = MutableStateFlow(AvatarTuning())
    val selectedTuning: StateFlow<AvatarTuning> = _selectedTuning.asStateFlow()

    init {
        migrateLegacyCustom()
        loadState()
        refresh()
    }

    fun refresh(): List<BkAvatarEntry> = synchronized(lock) {
        val found = mutableListOf<BkAvatarEntry>()
        found += BUILT_IN

        // Deduplicate by filename, preferring the NEWEST file across internal & external folders
        // so updated ADB-pushed models immediately replace older imported copies!
        val bestByName = LinkedHashMap<String, File>()
        listOfNotNull(internalAvatarsDir, externalAvatarsDir).forEach { dir ->
            dir.listFiles { f ->
                f.isFile && f.length() > 64 &&
                    (f.name.endsWith(".glb", ignoreCase = true) || f.name.endsWith(".fbx", ignoreCase = true))
            }?.forEach { file ->
                val key = file.name.lowercase(Locale.US)
                val prev = bestByName[key]
                if (prev == null || file.lastModified() >= prev.lastModified()) {
                    bestByName[key] = file
                }
            }
        }
        bestByName.entries.sortedBy { it.key }.forEach { (key, file) ->
            val isFbx = key.endsWith(".fbx")
            val isMixamoPack = key.contains("animated") || key.contains("mixamo")
            found += BkAvatarEntry(
                id = "file:${file.name}",
                displayName = prettyDisplayName(file.name),
                subtitle = when {
                    isFbx -> "${formatMb(file.length())} · FBX (แปลง + สวม 9 ท่าอัตโนมัติ)"
                    isMixamoPack -> "${formatMb(file.length())} · แอนิเมชันเต็มตัว 7 ท่า"
                    else -> "${formatMb(file.length())} · โมเดลที่เพิ่มเอง"
                },
                filePath = file.absolutePath,
                isBuiltIn = false,
                sizeBytes = file.length()
            )
        }
        _avatars.value = found
        if (found.none { it.id == _selectedId.value }) {
            _selectedId.value = DEFAULT_ID
        }
        _selectedTuning.value = tuningMap[_selectedId.value] ?: AvatarTuning()
        found
    }

    fun selectedEntry(): BkAvatarEntry {
        val id = _selectedId.value
        return _avatars.value.firstOrNull { it.id == id } ?: BUILT_IN.first()
    }

    fun select(id: String): BkAvatarEntry = synchronized(lock) {
        val entry = _avatars.value.firstOrNull { it.id == id } ?: BUILT_IN.first()
        _selectedId.value = entry.id
        _selectedTuning.value = tuningMap[entry.id] ?: AvatarTuning()
        saveStateLocked()
        entry
    }

    fun cycleNext(): BkAvatarEntry = synchronized(lock) {
        val list = _avatars.value
        if (list.isEmpty()) return BUILT_IN.first()
        val idx = list.indexOfFirst { it.id == _selectedId.value }
        val next = list[(idx + 1) % list.size]
        select(next.id)
    }

    fun updateTuning(avatarId: String = _selectedId.value, transform: (AvatarTuning) -> AvatarTuning): AvatarTuning =
        synchronized(lock) {
            val cur = tuningMap[avatarId] ?: AvatarTuning()
            val raw = transform(cur)
            val norm = AvatarTuning(
                scaleMultiplier = raw.scaleMultiplier.coerceIn(0.45f, 2.0f),
                yOffset = raw.yOffset.coerceIn(-0.9f, 0.9f),
                yawDeg = ((raw.yawDeg % 360f) + 360f) % 360f,
                proceduralMotion = raw.proceduralMotion
            )
            tuningMap[avatarId] = norm
            if (avatarId == _selectedId.value) _selectedTuning.value = norm
            saveStateLocked()
            norm
        }

    fun resetTuning(avatarId: String = _selectedId.value): AvatarTuning =
        updateTuning(avatarId) { AvatarTuning() }

    /** Imports a `.glb` or `.fbx` (Mixamo) stream into `files/avatars/` and selects it immediately. */
    fun importGlb(originalFileName: String, input: InputStream): BkAvatarEntry {
        val safe = sanitizeFileName(originalFileName)
        val isFbx = safe.endsWith(".fbx", ignoreCase = true)
        internalAvatarsDir.mkdirs()
        val dst = File(internalAvatarsDir, safe)
        val tmp = File(internalAvatarsDir, "$safe.tmp")
        try {
            tmp.outputStream().use { out -> input.copyTo(out) }
            require(tmp.length() > 64L) { "ไฟล์โมเดลว่างเปล่าหรือเสียหาย" }
            val hdr = ByteArray(24)
            val n = tmp.inputStream().use { it.read(hdr) }
            val headStr = String(hdr, 0, n.coerceAtLeast(0), Charsets.US_ASCII)
            if (isFbx) {
                val validFbx = headStr.startsWith("Kaydara FBX Binary") || headStr.contains("FBX", ignoreCase = true)
                require(validFbx) { "ไฟล์นี้ไม่ใช่รูปแบบ .fbx ที่ถูกต้อง" }
            } else {
                require(headStr.startsWith("glTF")) { "ไฟล์นี้ไม่ใช่รูปแบบ .glb ที่ถูกต้อง" }
            }
            if (dst.exists()) dst.delete()
            check(tmp.renameTo(dst)) { "บันทึกไฟล์โมเดลไม่สำเร็จ" }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
        refresh()
        return select("file:${dst.name}")
    }

    fun deleteAvatar(id: String): Boolean = synchronized(lock) {
        val entry = _avatars.value.firstOrNull { it.id == id } ?: return false
        if (entry.isBuiltIn) return false
        val ok = entry.filePath?.let { File(it).delete() } == true
        tuningMap.remove(id)
        if (_selectedId.value == id) _selectedId.value = DEFAULT_ID
        saveStateLocked()
        refresh()
        ok
    }

    private fun migrateLegacyCustom() {
        val legacy = legacyCustomFile ?: return
        if (!legacy.exists() || legacy.length() <= 64L) return
        runCatching {
            internalAvatarsDir.mkdirs()
            val dst = File(internalAvatarsDir, "custom_imported.glb")
            if (!dst.exists()) legacy.copyTo(dst)
            legacy.delete()
        }
    }

    private fun loadState() {
        synchronized(lock) {
            val raw = store.readText { runCatching { JSONObject(it) }.isSuccess } ?: return
            runCatching {
                val root = JSONObject(raw)
                _selectedId.value = root.optString("selectedId", DEFAULT_ID).ifBlank { DEFAULT_ID }
                val tunings = root.optJSONObject("tunings")
                if (tunings != null) {
                    val keys = tunings.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val o = tunings.optJSONObject(k) ?: continue
                        tuningMap[k] = AvatarTuning(
                            scaleMultiplier = o.optDouble("scale", 1.0).toFloat().coerceIn(0.45f, 2.0f),
                            yOffset = o.optDouble("yOffset", 0.0).toFloat().coerceIn(-0.9f, 0.9f),
                            yawDeg = o.optDouble("yawDeg", 0.0).toFloat(),
                            proceduralMotion = o.optBoolean("procedural", true)
                        )
                    }
                }
            }
        }
    }

    private fun saveStateLocked() {
        val tunings = JSONObject()
        tuningMap.forEach { (k, t) ->
            tunings.put(
                k,
                JSONObject()
                    .put("scale", t.scaleMultiplier.toDouble())
                    .put("yOffset", t.yOffset.toDouble())
                    .put("yawDeg", t.yawDeg.toDouble())
                    .put("procedural", t.proceduralMotion)
            )
        }
        val root = JSONObject()
            .put("selectedId", _selectedId.value)
            .put("tunings", tunings)
        store.writeText(root.toString())
    }

    companion object {
        const val DEFAULT_ID = "builtin:bk"

        val BUILT_IN: List<BkAvatarEntry> = listOf(
            BkAvatarEntry(
                id = "builtin:bk",
                displayName = "BK ต้นฉบับ (9 ท่าเต็ม)",
                subtitle = "3.9 MB · มีแอนิเมชันเต็มตัว 9 ท่า",
                assetPath = "models/bk_avatar.glb",
                isBuiltIn = true,
                isMixamoBk = true,
                sizeBytes = 4_074_456L
            )
        )

        fun sanitizeFileName(raw: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
            val cleaned = base.replace(Regex("[^a-zA-Z0-9._\\-ก-๙]"), "_").ifBlank { "avatar_${System.currentTimeMillis()}" }
            return when {
                cleaned.endsWith(".glb", ignoreCase = true) -> cleaned
                cleaned.endsWith(".fbx", ignoreCase = true) -> cleaned
                else -> "$cleaned.glb"
            }
        }

        fun prettyDisplayName(fileName: String): String {
            val low = fileName.lowercase(Locale.US)
            return when {
                low.contains("hulk_buster") || low.contains("hulkbuster") -> "Iron Man Hulkbuster"
                low.contains("bumblebee") -> "Bumblebee 2007"
                low.contains("gundam_unicorn") -> "Gundam Unicorn"
                low.contains("gundam_thailand") -> "Gundam Thailand"
                low.contains("arcee") -> "Arcee Prime"
                low.contains("love_death") -> "Love Death Robot"
                low.contains("mark_xliv") || low.contains("mark44") -> "Iron Man Mark XLIV"
                else -> fileName
                    .removeSuffix(".glb").removeSuffix(".GLB")
                    .removeSuffix(".fbx").removeSuffix(".FBX")
                    .replace('_', ' ')
                    .replace('-', ' ')
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .split(' ')
                    .filter { it.isNotEmpty() }
                    .joinToString(" ") { w -> w.replaceFirstChar { c -> if (c.isLowerCase()) c.titlecase(Locale.US) else c.toString() } }
                    .take(28)
            }
        }

        private fun formatMb(bytes: Long): String =
            if (bytes >= 1_000_000L) String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
            else "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }
}

package com.javit.companion.ui.avatar3d

import android.os.Handler
import android.os.Looper
import android.util.Log
import org.godotengine.godot.Godot
import org.godotengine.godot.plugin.GodotPlugin
import org.godotengine.godot.plugin.SignalInfo
import org.godotengine.godot.plugin.UsedByGodot
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Snapshot of desired 3D stage state replayed immediately when Godot signals ready. */
data class GodotStageCommand(
    val modelPath: String = "res://models/bk_avatar.glb",
    val isMixamoBk: Boolean = true,
    val scaleMult: Float = 1.0f,
    val yOffset: Float = 0.0f,
    val yawDeg: Float = 0.0f,
    val procedural: Boolean = true,
    val stateName: String = AvatarAnimState.IDLE.clipName,
    val accentR: Float = 0.0f,
    val accentG: Float = 0.90f,
    val accentB: Float = 1.0f,
    val active: Boolean = true
)

/**
 * Thread-safe singleton bridge connecting Jetpack Compose / ViewModel <-> Godot 4.4 GDScript.
 * Prevents startup race conditions by replaying the latest avatar + tuning + state as soon as
 * `bk_stage.gd` calls `onGodotReady()`.
 */
object BkGodotBridge {
    private const val TAG = "BkGodotBridge"
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val lock = Any()

    @Volatile
    private var plugin: BkGodotBridgePlugin? = null

    private val godotReady = AtomicBoolean(false)
    /** Godot 4.4 Android native engine (`libgodot_android.so`) uses process-global C++ singletons that SIGTRAP if initialized twice after destroy. */
    private val engineEverInitialized = AtomicBoolean(false)
    private val engineDestroyedInProcess = AtomicBoolean(false)
    private var current = GodotStageCommand()
    private var lastVoiceEmitMs = 0L
    private var lastFaceEmitMs = 0L
    @Volatile
    private var loadRequestedAtMs: Long = 0L
    @Volatile
    private var lastResumeLogMs: Long = 0L

    /** Returns true only if `libgodot_android.so` can be safely hosted without triggering a second native setup in a zombie process. */
    fun canSafelyHostGodot(): Boolean = !engineDestroyedInProcess.get()

    fun hasEngineEverInitialized(): Boolean = engineEverInitialized.get()

    fun markEngineDestroyed() {
        if (engineEverInitialized.get()) {
            val first = !engineDestroyedInProcess.getAndSet(true)
            if (first) {
                onLogEventCallback?.invoke("WARN", "GODOT", "Activity destroyed -> armed safe process reset / Filament fallback", -1L)
            }
        }
    }

    @Volatile
    var onTapCallback: (() -> Unit)? = null

    @Volatile
    var onLoadedCallback: ((Int) -> Unit)? = null

    @Volatile
    var onStatusLogCallback: ((String) -> Unit)? = null

    /** Structured diagnostic hook (`level`, `tag`, `message`, `durationMs`) wired directly to `BkEventLog`. */
    @Volatile
    var onLogEventCallback: ((String, String, String, Long) -> Unit)? = null

    /** Latest live 3D render metrics pushed every ~2.5s from Godot 4.4 (`-1` when unavailable). */
    @Volatile
    var liveGpuLoadPct: Int = -1

    @Volatile
    var liveFps: Int = 0

    @Volatile
    var lastMetricsAtMs: Long = 0L

    internal fun handleRenderMetrics(fps: Int, gpuLoadPct: Int) {
        liveFps = fps.coerceIn(0, 240)
        liveGpuLoadPct = gpuLoadPct.coerceIn(0, 100)
        lastMetricsAtMs = System.currentTimeMillis()
    }

    /** True while Godot stage is actively visible on Home (false on Night Stand / sub-screens where 4 FPS is intentional). */
    fun isStageActive(): Boolean = synchronized(lock) { current.active }

    /** True when Godot is initialized and expected to be actively animating on Home, yet hasn't ticked for >5.5s. */
    fun isStageStalled(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!godotReady.get()) return false
        val activeNow = synchronized(lock) { current.active }
        if (!activeNow) return false
        val last = lastMetricsAtMs
        return last > 0L && (nowMs - last) > 5_500L
    }

    fun attachPlugin(p: BkGodotBridgePlugin) {
        synchronized(lock) {
            plugin = p
            godotReady.set(false)
            engineEverInitialized.set(true)
        }
        Log.i(TAG, "BkGodotBridgePlugin attached to Godot engine")
    }

    fun detachPlugin(p: BkGodotBridgePlugin) {
        synchronized(lock) {
            if (plugin === p) {
                plugin = null
                godotReady.set(false)
                engineDestroyedInProcess.set(true)
            }
        }
    }

    /** Re-asserts stage visibility & current animation state when returning from another app, overlay, or Settings. */
    fun refreshStageOnResume(force: Boolean = false) {
        val snap: GodotStageCommand
        val p: BkGodotBridgePlugin?
        synchronized(lock) {
            if (!godotReady.get()) return
            if (force && !current.active) {
                current = current.copy(active = true)
            }
            snap = current
            p = plugin
        }
        if (force || snap.active) {
            p?.emitStageActive(true)
            p?.emitAvatarState(snap.stateName)
            val now = System.currentTimeMillis()
            if (now - lastResumeLogMs >= 30_000L) {
                lastResumeLogMs = now
                onLogEventCallback?.invoke("INFO", "GODOT", "Surface resumed (${File(snap.modelPath).name} · ${liveFps}fps)", -1L)
            }
        }
    }

    /** Resolves an avatar catalog entry into a path Godot's `FileAccess` can load directly. */
    fun resolveGodotModelPath(avatar: BkAvatarEntry): String {
        val fp = avatar.filePath
        if (!fp.isNullOrBlank()) {
            val f = File(fp)
            if (f.exists() && f.length() > 64L) return f.absolutePath
        }
        val ap = avatar.assetPath?.trimStart('/')
        return if (!ap.isNullOrBlank()) "res://$ap" else "res://models/bk_avatar.glb"
    }

    fun loadAvatar(avatar: BkAvatarEntry, tuning: AvatarTuning, forceReload: Boolean = false) {
        val path = resolveGodotModelPath(avatar)
        val emitNow: Boolean
        val p: BkGodotBridgePlugin?
        synchronized(lock) {
            val changed = forceReload ||
                current.modelPath != path ||
                current.isMixamoBk != avatar.isMixamoBk
            current = current.copy(
                modelPath = path,
                isMixamoBk = avatar.isMixamoBk,
                scaleMult = tuning.scaleMultiplier,
                yOffset = tuning.yOffset,
                yawDeg = tuning.yawDeg,
                procedural = tuning.proceduralMotion
            )
            emitNow = changed && godotReady.get()
            p = plugin
        }
        if (emitNow) {
            loadRequestedAtMs = System.currentTimeMillis()
            p?.emitAvatarLoad(path, avatar.isMixamoBk, tuning.scaleMultiplier, tuning.yOffset, tuning.yawDeg, tuning.proceduralMotion)
        }
    }

    fun updateTuning(tuning: AvatarTuning) {
        val emitNow: Boolean
        val p: BkGodotBridgePlugin?
        synchronized(lock) {
            val changed = current.scaleMult != tuning.scaleMultiplier ||
                current.yOffset != tuning.yOffset ||
                current.yawDeg != tuning.yawDeg ||
                current.procedural != tuning.proceduralMotion
            current = current.copy(
                scaleMult = tuning.scaleMultiplier,
                yOffset = tuning.yOffset,
                yawDeg = tuning.yawDeg,
                procedural = tuning.proceduralMotion
            )
            emitNow = changed && godotReady.get()
            p = plugin
        }
        if (emitNow) {
            p?.emitAvatarTuning(tuning.scaleMultiplier, tuning.yOffset, tuning.yawDeg, tuning.proceduralMotion)
        }
    }

    fun updateState(state: AvatarAnimState) {
        val name = state.clipName
        val emitNow: Boolean
        val p: BkGodotBridgePlugin?
        synchronized(lock) {
            val changed = current.stateName != name
            current = current.copy(stateName = name)
            emitNow = changed && godotReady.get()
            p = plugin
        }
        if (emitNow) {
            p?.emitAvatarState(name)
        }
    }

    fun updateVoiceRms(rms: Float) {
        if (!godotReady.get()) return
        val now = System.currentTimeMillis()
        if (now - lastVoiceEmitMs < 24L && rms > 0.01f) return // ~42Hz smooth telemetry
        lastVoiceEmitMs = now
        plugin?.emitVoiceRms(rms.coerceIn(0f, 1f))
    }

    fun updateThemeAccent(r: Float, g: Float, b: Float) {
        val emitNow: Boolean
        val p: BkGodotBridgePlugin?
        synchronized(lock) {
            val changed = current.accentR != r || current.accentG != g || current.accentB != b
            current = current.copy(accentR = r, accentG = g, accentB = b)
            emitNow = changed && godotReady.get()
            p = plugin
        }
        if (emitNow) {
            p?.emitThemeAccent(r, g, b)
        }
    }

    fun setStageActive(active: Boolean) {
        val emitNow: Boolean
        val p: BkGodotBridgePlugin?
        synchronized(lock) {
            val changed = current.active != active
            current = current.copy(active = active)
            if (active && changed) {
                lastMetricsAtMs = System.currentTimeMillis()
            }
            emitNow = changed && godotReady.get()
            p = plugin
        }
        if (emitNow) {
            p?.emitStageActive(active)
        }
    }

    /** Triggers a named special gesture on the Godot 4.4 3D robot (wave/powerup/nod/curious/spin/scan). */
    fun triggerGesture(gestureName: String) {
        if (!godotReady.get()) return
        val clean = gestureName.trim().lowercase()
        if (clean.isEmpty()) return
        plugin?.emitAvatarGesture(clean)
    }

    /** Streams normalized front-camera face look-at coordinates (-1..+1) to the 3D robot (~9Hz). */
    fun updateFaceLookAt(nx: Float, ny: Float) {
        if (!godotReady.get()) return
        val now = System.currentTimeMillis()
        if (now - lastFaceEmitMs < 110L) return
        lastFaceEmitMs = now
        plugin?.emitFaceLook(nx.coerceIn(-1f, 1f), ny.coerceIn(-1f, 1f))
    }

    internal fun handleGodotReady() {
        val snap: GodotStageCommand
        val p: BkGodotBridgePlugin?
        synchronized(lock) {
            godotReady.set(true)
            snap = current
            p = plugin
        }
        Log.i(TAG, "Godot 4.4 stage READY -> replaying model=${snap.modelPath} state=${snap.stateName}")
        loadRequestedAtMs = System.currentTimeMillis()
        onLogEventCallback?.invoke("INFO", "GODOT", "Engine READY -> loading ${File(snap.modelPath).name}", -1L)
        p?.emitThemeAccent(snap.accentR, snap.accentG, snap.accentB)
        p?.emitStageActive(snap.active)
        p?.emitAvatarLoad(
            snap.modelPath,
            snap.isMixamoBk,
            snap.scaleMult,
            snap.yOffset,
            snap.yawDeg,
            snap.procedural
        )
        p?.emitAvatarState(snap.stateName)
    }

    internal fun handleAvatarTapped() {
        mainHandler.post { onTapCallback?.invoke() }
    }

    internal fun handleAvatarLoaded(animCount: Int, detail: String) {
        val dt = if (loadRequestedAtMs > 0L) (System.currentTimeMillis() - loadRequestedAtMs).coerceIn(0L, 60_000L) else -1L
        val modelName = synchronized(lock) { File(current.modelPath).name }
        Log.i(TAG, "Godot avatar loaded: $modelName anims=$animCount detail=$detail (${dt}ms)")
        onLogEventCallback?.invoke("INFO", "GODOT", "Loaded $modelName (anims=$animCount · $detail)", dt)
        mainHandler.post {
            onLoadedCallback?.invoke(animCount)
            onStatusLogCallback?.invoke("Godot 4.4 โหลดหุ่นสำเร็จ ($animCount ท่า · $detail)")
        }
    }

    internal fun handleAvatarLoadError(err: String) {
        Log.e(TAG, "Godot avatar load error: $err")
        onLogEventCallback?.invoke("ERR", "GODOT", "Model load failed: $err", -1L)
        mainHandler.post {
            onStatusLogCallback?.invoke("Godot 4.4 โหลดหุ่นผิดพลาด: $err")
        }
    }
}

/**
 * Godot 4.4 runtime Android plugin injected via `MainActivity.getHostPlugins(godot)`.
 * Accessible in GDScript as `Engine.get_singleton("BkGodotBridge")`.
 */
class BkGodotBridgePlugin(godot: Godot) : GodotPlugin(godot) {

    override fun getPluginName(): String = "BkGodotBridge"

    override fun getPluginSignals(): MutableSet<SignalInfo> = mutableSetOf(
        SignalInfo(
            SIG_AVATAR_LOAD,
            String::class.java,
            Boolean::class.javaObjectType,
            Float::class.javaObjectType,
            Float::class.javaObjectType,
            Float::class.javaObjectType,
            Boolean::class.javaObjectType
        ),
        SignalInfo(
            SIG_AVATAR_TUNING,
            Float::class.javaObjectType,
            Float::class.javaObjectType,
            Float::class.javaObjectType,
            Boolean::class.javaObjectType
        ),
        SignalInfo(SIG_AVATAR_STATE, String::class.java),
        SignalInfo(SIG_VOICE_RMS, Float::class.javaObjectType),
        SignalInfo(SIG_STAGE_ACTIVE, Boolean::class.javaObjectType),
        SignalInfo(
            SIG_THEME_ACCENT,
            Float::class.javaObjectType,
            Float::class.javaObjectType,
            Float::class.javaObjectType
        ),
        SignalInfo(SIG_AVATAR_GESTURE, String::class.java),
        SignalInfo(
            SIG_FACE_LOOK,
            Float::class.javaObjectType,
            Float::class.javaObjectType
        )
    )

    override fun onMainDestroy() {
        BkGodotBridge.detachPlugin(this)
        super.onMainDestroy()
    }

    fun emitAvatarLoad(
        path: String,
        isMixamoBk: Boolean,
        scaleMult: Float,
        yOffset: Float,
        yawDeg: Float,
        procedural: Boolean
    ) {
        runCatching {
            emitSignal(SIG_AVATAR_LOAD, path, isMixamoBk, scaleMult, yOffset, yawDeg, procedural)
        }
    }

    fun emitAvatarTuning(scaleMult: Float, yOffset: Float, yawDeg: Float, procedural: Boolean) {
        runCatching {
            emitSignal(SIG_AVATAR_TUNING, scaleMult, yOffset, yawDeg, procedural)
        }
    }

    fun emitAvatarState(stateName: String) {
        runCatching {
            emitSignal(SIG_AVATAR_STATE, stateName)
        }
    }

    fun emitVoiceRms(rms: Float) {
        runCatching {
            emitSignal(SIG_VOICE_RMS, rms)
        }
    }

    fun emitStageActive(active: Boolean) {
        runCatching {
            emitSignal(SIG_STAGE_ACTIVE, active)
        }
    }

    fun emitThemeAccent(r: Float, g: Float, b: Float) {
        runCatching {
            emitSignal(SIG_THEME_ACCENT, r, g, b)
        }
    }

    fun emitAvatarGesture(gestureName: String) {
        runCatching {
            emitSignal(SIG_AVATAR_GESTURE, gestureName)
        }
    }

    fun emitFaceLook(nx: Float, ny: Float) {
        runCatching {
            emitSignal(SIG_FACE_LOOK, nx, ny)
        }
    }

    @UsedByGodot
    fun onGodotReady() {
        BkGodotBridge.handleGodotReady()
    }

    @UsedByGodot
    fun onAvatarTapped() {
        BkGodotBridge.handleAvatarTapped()
    }

    @UsedByGodot
    fun onAvatarLoaded(animCount: Int, detail: String) {
        BkGodotBridge.handleAvatarLoaded(animCount, detail)
    }

    @UsedByGodot
    fun onAvatarLoadError(err: String) {
        BkGodotBridge.handleAvatarLoadError(err)
    }

    @UsedByGodot
    fun onRenderMetrics(fps: Int, gpuLoadPct: Int) {
        BkGodotBridge.handleRenderMetrics(fps, gpuLoadPct)
    }

    companion object {
        const val SIG_AVATAR_LOAD = "avatar_load"
        const val SIG_AVATAR_TUNING = "avatar_tuning"
        const val SIG_AVATAR_STATE = "avatar_state"
        const val SIG_VOICE_RMS = "voice_rms"
        const val SIG_STAGE_ACTIVE = "stage_active"
        const val SIG_THEME_ACCENT = "theme_accent"
        const val SIG_AVATAR_GESTURE = "avatar_gesture"
        const val SIG_FACE_LOOK = "face_look"
    }
}

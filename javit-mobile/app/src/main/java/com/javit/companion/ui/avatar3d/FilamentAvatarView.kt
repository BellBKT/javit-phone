package com.javit.companion.ui.avatar3d

import android.annotation.SuppressLint
import android.content.Context
import android.view.Choreographer
import android.view.MotionEvent
import android.view.TextureView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.filament.Engine
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.View
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.ModelViewer
import com.google.android.filament.utils.Utils
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.hypot

private data class LoadedAvatarHandle(
    val controller: AvatarAnimationController?,
    val rootEntity: Int,
    val rawCenter: FloatArray,
    val rawHalfExtent: FloatArray,
    val isMixamoBk: Boolean,
    val animCount: Int
)

/**
 * Transparent 3D Avatar Renderer (Google Filament) upgraded for BK v1.2.0:
 * - Smart Auto-Fit normalizes ANY `.glb` (from 0.9-unit Arcee to 1,486-unit robots) to fit the screen cleanly
 * - Supports ALL 9 skeletal clips on BK + single-clip speed modulation + 120Hz Procedural Living Motion
 *   so EVEN static 0-animation `.glb` models hover, breathe, lean in, scan, and bounce/nod live to 24kHz voice!
 * - Quick tap on the 3D robot triggers a live greeting/happy gesture; dragging orbits smoothly in 3D.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun FilamentAvatarView(
    avatar: BkAvatarEntry,
    tuning: AvatarTuning,
    targetState: AvatarAnimState,
    voiceRms: Float,
    modelReloadKey: Int,
    active: Boolean = true,
    onTapAvatar: () -> Unit = {},
    onAvatarLoaded: (animCount: Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val latestState by rememberUpdatedState(targetState)
    val latestVoiceRms by rememberUpdatedState(voiceRms)
    val latestTuning by rememberUpdatedState(tuning)
    val isActive by rememberUpdatedState(active)
    val latestTapCb by rememberUpdatedState(onTapAvatar)
    val latestLoadedCb by rememberUpdatedState(onAvatarLoaded)

    val handleRef = remember { mutableStateOf<LoadedAvatarHandle?>(null) }
    val viewerRef = remember { mutableStateOf<ModelViewer?>(null) }
    val texRef = remember { mutableStateOf<TextureView?>(null) }

    LaunchedEffect(targetState, handleRef.value) {
        handleRef.value?.controller?.setState(targetState)
    }

    DisposableEffect(Unit) {
        val choreographer = Choreographer.getInstance()
        var lastFrameNs = 0L
        var elapsedSec = 0f
        val modelMat = FloatArray(16)

        val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                choreographer.postFrameCallback(this)
                if (!isActive) {
                    lastFrameNs = 0L
                    return
                }
                val mv = viewerRef.value ?: return
                val tv = texRef.value ?: return
                if (!tv.isAvailable) return
                if (lastFrameNs == 0L) lastFrameNs = frameTimeNanos
                val dt = ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.1f)
                lastFrameNs = frameTimeNanos
                elapsedSec += dt
                try {
                    val h = handleRef.value
                    if (h != null) {
                        h.controller?.setState(latestState)
                        h.controller?.tick(dt)

                        // Compute Auto-Fit + Procedural Living Motion transform around the robot's true center
                        val basis = AvatarAutoFit.computeBasis(
                            center = h.rawCenter,
                            halfExtent = h.rawHalfExtent,
                            isMixamoBk = h.isMixamoBk,
                            tuning = latestTuning
                        )
                        val intensity = when {
                            !latestTuning.proceduralMotion -> 0f
                            h.animCount >= 2 -> 0f      // Full 9-clip Mixamo already animates full body
                            h.animCount == 1 -> 0.55f   // Single-clip robot + lively voice reaction
                            else -> 1.0f                // 0-clip robot -> full Iron Man holographic living motion!
                        }
                        val pose = AvatarAutoFit.computeProceduralPose(
                            state = latestState,
                            timeSec = elapsedSec,
                            voiceRms = latestVoiceRms,
                            intensity = intensity
                        )
                        AvatarAutoFit.composeModelMatrix(basis, pose, modelMat)
                        val tm = mv.engine.transformManager
                        val rootInst = tm.getInstance(h.rootEntity)
                        if (rootInst != 0) {
                            tm.setTransform(rootInst, modelMat)
                        }
                    }
                    mv.render(frameTimeNanos)
                } catch (_: Throwable) {
                    // Guard against native Filament surface transitions
                }
            }
        }
        choreographer.postFrameCallback(frameCallback)
        onDispose {
            choreographer.removeFrameCallback(frameCallback)
        }
    }

    val loadTag = "${avatar.id}#$modelReloadKey"

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            Utils.init()
            TextureView(ctx).apply {
                texRef.value = this
                isOpaque = false
                val engine = Engine.create()
                val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
                    isOpaque = false
                }
                val mv = ModelViewer(this, engine = engine, uiHelper = uiHelper)
                viewerRef.value = mv

                var downX = 0f
                var downY = 0f
                var downMs = 0L
                setOnTouchListener { _, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = event.x
                            downY = event.y
                            downMs = System.currentTimeMillis()
                        }
                        MotionEvent.ACTION_UP -> {
                            val dist = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                            if (dist < 22.0 && System.currentTimeMillis() - downMs < 260L) {
                                latestTapCb()
                            }
                        }
                    }
                    mv.onTouchEvent(event)
                    true
                }

                // 100% transparent backdrop so any robot floats cleanly inside Stark HUD rings
                mv.scene.skybox = null
                mv.view.blendMode = View.BlendMode.TRANSLUCENT
                mv.renderer.clearOptions = mv.renderer.clearOptions.apply {
                    clear = true
                    clearColor = floatArrayOf(0f, 0f, 0f, 0f)
                }

                val sh = floatArrayOf(
                    1.15f, 1.20f, 1.30f,
                    0.22f, 0.24f, 0.30f,
                    0.15f, 0.17f, 0.22f,
                    0.08f, 0.08f, 0.10f,
                    0.0f, 0.0f, 0.0f,
                    0.0f, 0.0f, 0.0f,
                    0.0f, 0.0f, 0.0f,
                    0.0f, 0.0f, 0.0f,
                    0.0f, 0.0f, 0.0f
                )
                mv.scene.indirectLight = IndirectLight.Builder()
                    .irradiance(3, sh)
                    .intensity(65_000.0f)
                    .build(engine)

                val keyLight = com.google.android.filament.EntityManager.get().create()
                LightManager.Builder(LightManager.Type.DIRECTIONAL)
                    .color(1.0f, 0.98f, 0.95f)
                    .intensity(170_000.0f)
                    .direction(-0.25f, -0.35f, -0.90f)
                    .castShadows(false)
                    .build(engine, keyLight)
                mv.scene.addEntity(keyLight)

                val rimLight = com.google.android.filament.EntityManager.get().create()
                LightManager.Builder(LightManager.Type.DIRECTIONAL)
                    .color(0.15f, 0.92f, 1.0f)
                    .intensity(135_000.0f)
                    .direction(0.60f, 0.20f, 0.76f)
                    .castShadows(false)
                    .build(engine, rimLight)
                mv.scene.addEntity(rimLight)

                tag = loadTag
                val loaded = loadAvatarIntoViewer(ctx, mv, avatar, tuning)
                handleRef.value = loaded
                latestLoadedCb(loaded?.animCount ?: 0)
            }
        },
        update = { view ->
            val prevTag = view.tag as? String
            if (prevTag != loadTag) {
                view.tag = loadTag
                viewerRef.value?.let { mv ->
                    val loaded = loadAvatarIntoViewer(view.context, mv, avatar, tuning)
                    handleRef.value = loaded
                    latestLoadedCb(loaded?.animCount ?: 0)
                }
            }
        }
    )
}

private fun loadAvatarIntoViewer(
    context: Context,
    mv: ModelViewer,
    avatar: BkAvatarEntry,
    tuning: AvatarTuning
): LoadedAvatarHandle? {
    return try {
        val bytes = when {
            avatar.filePath != null -> {
                val f = File(avatar.filePath)
                if (f.exists() && f.length() > 64L) f.readBytes()
                else context.assets.open("models/bk_avatar.glb").use { it.readBytes() }
            }
            avatar.assetPath != null -> context.assets.open(avatar.assetPath).use { it.readBytes() }
            else -> context.assets.open("models/bk_avatar.glb").use { it.readBytes() }
        }
        val buffer = ByteBuffer.allocateDirect(bytes.size).apply {
            put(bytes)
            rewind()
        }
        mv.destroyModel()
        mv.loadModelGlb(buffer)

        val asset = mv.asset ?: return null
        val box = asset.boundingBox
        val center = box.center.copyOf()
        val half = box.halfExtent.copyOf()

        // Apply initial Auto-Fit transform immediately on frame 0
        val basis = AvatarAutoFit.computeBasis(center, half, avatar.isMixamoBk, tuning)
        val initMat = AvatarAutoFit.composeModelMatrix(basis, ProceduralPose())
        val tm = mv.engine.transformManager
        val rootInst = tm.getInstance(asset.root)
        if (rootInst != 0) tm.setTransform(rootInst, initMat)

        val ctrl = mv.animator?.let { AvatarAnimationController(it) }
        LoadedAvatarHandle(
            controller = ctrl,
            rootEntity = asset.root,
            rawCenter = center,
            rawHalfExtent = half,
            isMixamoBk = avatar.isMixamoBk,
            animCount = ctrl?.animationCount ?: 0
        )
    } catch (_: Throwable) {
        null
    }
}

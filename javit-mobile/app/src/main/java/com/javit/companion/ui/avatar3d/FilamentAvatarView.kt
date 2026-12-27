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
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.TransformManager
import com.google.android.filament.View
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.ModelViewer
import com.google.android.filament.utils.Utils
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.hypot
import kotlin.math.sqrt

private data class LoadedAvatarHandle(
    val controller: AvatarAnimationController?,
    val rootEntity: Int,
    val rawCenter: FloatArray,
    val rawHalfExtent: FloatArray,
    val isMixamoBk: Boolean,
    val animCount: Int,
    val boneRig: AvatarBoneRig
)

private data class ViewerLightingHandles(
    val keyLight: Int,
    val rimLight: Int,
    val fillLight: Int
)

/**
 * Transparent 3D Avatar Renderer (Google Filament) upgraded to **Living Motion Pro (v1.6.4)**:
 * - Smart Auto-Fit normalizes ANY `.glb` to fit BK's portrait Stark HUD stage cleanly.
 * - **Skeletal Procedural Bone Layer:** overlays real-time Head + Neck + Upper-Spine Look-At,
 *   organic breathing, subtle idle glances, and 24kHz voice-synced nodding directly onto Mixamo skeletons!
 * - **Interactive Touch Look-At:** touching/dragging turns the robot's head & neck to make eye contact.
 * - **Cinematic Stage Zoom:** smoothly dollys closer during LISTENING/SPEAKING and frames full-body in IDLE.
 * - **3-Point State-Reactive Lighting:** dynamic Stark Cyan/Emerald/Violet/Gold/Crimson rim + hologram under-fill pulsing with voice RMS.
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
    val lightsRef = remember { mutableStateOf<ViewerLightingHandles?>(null) }
    val texRef = remember { mutableStateOf<TextureView?>(null) }
    val livingEngine = remember { AvatarLivingMotionEngine() }

    LaunchedEffect(targetState, handleRef.value) {
        handleRef.value?.controller?.setState(targetState)
    }

    DisposableEffect(Unit) {
        val choreographer = Choreographer.getInstance()
        var lastFrameNs = 0L
        var elapsedSec = 0f
        val modelMat = FloatArray(16)
        val boneTmp = FloatArray(16)
        val boneOut = FloatArray(16)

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
                    val motionEnabled = latestTuning.proceduralMotion
                    val living = livingEngine.step(
                        deltaSec = dt,
                        state = latestState,
                        voiceRms = latestVoiceRms,
                        enabled = motionEnabled
                    )

                    val h = handleRef.value
                    if (h != null) {
                        h.controller?.setState(latestState)
                        h.controller?.applyAnimation(dt)

                        val tm = mv.engine.transformManager
                        tm.openLocalTransformTransaction()
                        try {
                            // Layer A: Procedural Head / Neck / Spine / Jaw overlay on top of Mixamo clips!
                            if (motionEnabled && h.boneRig.hasAnyBone) {
                                applyBoneDelta(tm, h.boneRig.upperSpineEntity, living.upperSpine, boneTmp, boneOut)
                                applyBoneDelta(tm, h.boneRig.neckEntity, living.neck, boneTmp, boneOut)
                                applyBoneDelta(tm, h.boneRig.headEntity, living.head, boneTmp, boneOut)
                                if (h.boneRig.jawEntity != 0 && living.jawPitchDeg > 0.05f) {
                                    applyBoneDelta(
                                        tm,
                                        h.boneRig.jawEntity,
                                        BoneAngles(pitchDeg = living.jawPitchDeg),
                                        boneTmp,
                                        boneOut
                                    )
                                }
                            }

                            // Layer B: Auto-Fit + Cinematic Stage Zoom (+ full-body procedural fallback for 0/1-clip models)
                            val basis = AvatarAutoFit.computeBasis(
                                center = h.rawCenter,
                                halfExtent = h.rawHalfExtent,
                                isMixamoBk = h.isMixamoBk,
                                tuning = latestTuning
                            )
                            val fallbackIntensity = when {
                                !motionEnabled -> 0f
                                h.animCount >= 2 -> 0f
                                h.animCount == 1 -> 0.55f
                                else -> 1.0f
                            }
                            val fallbackPose = AvatarAutoFit.computeProceduralPose(
                                state = latestState,
                                timeSec = elapsedSec,
                                voiceRms = latestVoiceRms,
                                intensity = fallbackIntensity
                            )
                            val combinedPose = ProceduralPose(
                                dx = fallbackPose.dx + living.stagePose.dx,
                                dy = fallbackPose.dy + living.stagePose.dy,
                                dz = fallbackPose.dz + living.stagePose.dz,
                                pitchDeg = fallbackPose.pitchDeg + living.stagePose.pitchDeg,
                                yawDeg = fallbackPose.yawDeg + living.stagePose.yawDeg,
                                rollDeg = fallbackPose.rollDeg + living.stagePose.rollDeg,
                                scalePulse = fallbackPose.scalePulse * living.stagePose.scalePulse
                            )
                            AvatarAutoFit.composeModelMatrix(basis, combinedPose, modelMat)
                            val rootInst = tm.getInstance(h.rootEntity)
                            if (rootInst != 0) {
                                tm.setTransform(rootInst, modelMat)
                            }
                        } finally {
                            tm.commitLocalTransformTransaction()
                        }

                        // Upload final GPU skinning matrices AFTER procedural bone overlay!
                        h.controller?.commitBoneMatrices()
                    }

                    // Layer C: Dynamic 3-Point Stark Lighting (Key + State Rim + Hologram Under-Fill)
                    lightsRef.value?.let { lights ->
                        applyDynamicLighting(mv.engine.lightManager, lights, living.lighting)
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
                setOnTouchListener { v, event ->
                    val w = v.width.coerceAtLeast(1).toFloat()
                    val hPx = v.height.coerceAtLeast(1).toFloat()
                    val nx = ((event.x / w) * 2f - 1f).coerceIn(-1f, 1f)
                    val ny = ((event.y / hPx) * 2f - 1f).coerceIn(-1f, 1f)

                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = event.x
                            downY = event.y
                            downMs = System.currentTimeMillis()
                            livingEngine.onTouchLookAt(nx, ny, holdSec = 3.0f)
                        }
                        MotionEvent.ACTION_MOVE -> {
                            livingEngine.onTouchLookAt(nx, ny, holdSec = 2.6f)
                        }
                        MotionEvent.ACTION_UP -> {
                            val dist = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                            if (dist < 22.0 && System.currentTimeMillis() - downMs < 260L) {
                                livingEngine.onTouchLookAt(nx, ny, holdSec = 3.2f)
                                latestTapCb()
                            }
                        }
                    }
                    mv.onTouchEvent(event)
                    true
                }

                // 100% transparent backdrop + crisp FXAA + temporal dithering for metallic armor
                mv.scene.skybox = null
                mv.view.blendMode = View.BlendMode.TRANSLUCENT
                mv.view.antiAliasing = View.AntiAliasing.FXAA
                mv.view.dithering = View.Dithering.TEMPORAL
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

                val em = EntityManager.get()
                val keyLight = em.create()
                LightManager.Builder(LightManager.Type.DIRECTIONAL)
                    .color(1.0f, 0.98f, 0.95f)
                    .intensity(170_000.0f)
                    .direction(-0.25f, -0.35f, -0.90f)
                    .castShadows(false)
                    .build(engine, keyLight)
                mv.scene.addEntity(keyLight)

                val rimLight = em.create()
                LightManager.Builder(LightManager.Type.DIRECTIONAL)
                    .color(0.15f, 0.92f, 1.0f)
                    .intensity(135_000.0f)
                    .direction(0.60f, 0.20f, 0.76f)
                    .castShadows(false)
                    .build(engine, rimLight)
                mv.scene.addEntity(rimLight)

                // Subtle bottom-up Stark holographic stage under-fill light
                val fillLight = em.create()
                LightManager.Builder(LightManager.Type.DIRECTIONAL)
                    .color(0.15f, 0.92f, 1.0f)
                    .intensity(45_000.0f)
                    .direction(0.0f, 0.88f, -0.47f)
                    .castShadows(false)
                    .build(engine, fillLight)
                mv.scene.addEntity(fillLight)

                lightsRef.value = ViewerLightingHandles(keyLight, rimLight, fillLight)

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

private fun applyBoneDelta(
    tm: TransformManager,
    entity: Int,
    angles: BoneAngles,
    tmpMat: FloatArray,
    outMat: FloatArray
) {
    if (entity == 0) return
    val inst = tm.getInstance(entity)
    if (inst == 0) return
    tm.getTransform(inst, tmpMat)
    AvatarLivingMotionEngine.postMultiplyLocalRotation(
        localMat = tmpMat,
        pitchDeg = angles.pitchDeg,
        yawDeg = angles.yawDeg,
        rollDeg = angles.rollDeg,
        out = outMat
    )
    tm.setTransform(inst, outMat)
}

private fun applyDynamicLighting(
    lm: LightManager,
    handles: ViewerLightingHandles,
    state: AvatarLightingState
) {
    val keyInst = lm.getInstance(handles.keyLight)
    if (keyInst != 0) {
        lm.setIntensity(keyInst, state.keyIntensity)
    }
    val rimInst = lm.getInstance(handles.rimLight)
    if (rimInst != 0) {
        lm.setColor(rimInst, state.rimR, state.rimG, state.rimB)
        lm.setIntensity(rimInst, state.rimIntensity)
        val len = sqrt(state.rimDirX * state.rimDirX + state.rimDirY * state.rimDirY + state.rimDirZ * state.rimDirZ)
            .coerceAtLeast(0.001f)
        lm.setDirection(rimInst, state.rimDirX / len, state.rimDirY / len, state.rimDirZ / len)
    }
    val fillInst = lm.getInstance(handles.fillLight)
    if (fillInst != 0) {
        lm.setColor(fillInst, state.fillR, state.fillG, state.fillB)
        lm.setIntensity(fillInst, state.fillIntensity)
    }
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

        // Discover Mixamo/Humanoid skeleton bones for real-time Head/Neck/Spine Look-At & Voice Nods
        val boneRig = AvatarLivingMotionEngine.discoverBoneRig(
            asset.entities.map { entity -> entity to asset.getName(entity) }
        )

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
            animCount = ctrl?.animationCount ?: 0,
            boneRig = boneRig
        )
    } catch (_: Throwable) {
        null
    }
}

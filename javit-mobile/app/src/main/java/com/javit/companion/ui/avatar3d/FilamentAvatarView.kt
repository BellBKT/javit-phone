package com.javit.companion.ui.avatar3d

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.Matrix
import android.view.Choreographer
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

data class HeadScreenAnchor(
    val nx: Float = 0.5f,
    val ny: Float = 0.28f,
    val scale: Float = 1.0f,
    val visible: Boolean = false
)

/**
 * Transparent 3D BK Avatar (Google Filament) with ZERO black background box,
 * heroic Iron Man rim lighting, 9 Mixamo animations, and real-time `mixamorig:Head`
 * 3D->2D projection so glowing cyan AR eyes & lip-sync mouth lock onto BK's helmet!
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun FilamentAvatarView(
    targetState: AvatarAnimState,
    modelReloadKey: Int,
    active: Boolean = true,
    onHeadAnchor: (HeadScreenAnchor) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val latestState by rememberUpdatedState(targetState)
    val isActive by rememberUpdatedState(active)
    val latestAnchorCb by rememberUpdatedState(onHeadAnchor)
    val controllerRef = remember { mutableStateOf<AvatarAnimationController?>(null) }
    val viewerRef = remember { mutableStateOf<ModelViewer?>(null) }
    val texRef = remember { mutableStateOf<TextureView?>(null) }
    val headEntityRef = remember { mutableIntStateOf(0) }

    LaunchedEffect(targetState, controllerRef.value) {
        controllerRef.value?.setState(targetState)
    }

    DisposableEffect(Unit) {
        val choreographer = Choreographer.getInstance()
        var lastFrameNs = 0L
        val worldMat = FloatArray(16)
        val camProjD = DoubleArray(16)
        val camModelF = FloatArray(16)
        val viewMat = FloatArray(16)
        val projF = FloatArray(16)
        val vpMat = FloatArray(16)
        val pt = FloatArray(4)
        val clip = FloatArray(4)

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
                val dt = (frameTimeNanos - lastFrameNs) / 1_000_000_000f
                lastFrameNs = frameTimeNanos
                try {
                    controllerRef.value?.setState(latestState)
                    controllerRef.value?.tick(dt)
                    mv.render(frameTimeNanos)

                    // Project mixamorig:Head 3D bone to normalized 2D screen coordinates for AR eyes & mouth
                    val headEnt = headEntityRef.intValue
                    if (headEnt != 0) {
                        val tm = mv.engine.transformManager
                        val inst = tm.getInstance(headEnt)
                        if (inst != 0) {
                            tm.getWorldTransform(inst, worldMat)
                            // Offset slightly forward along helmet front (+Z in head space) and center of visor
                            pt[0] = worldMat[12]
                            pt[1] = worldMat[13] + 0.14f
                            pt[2] = worldMat[14] + 0.14f
                            pt[3] = 1f

                            val cam = mv.camera
                            cam.getModelMatrix(camModelF)
                            cam.getViewMatrix(viewMat)
                            cam.getProjectionMatrix(camProjD)
                            for (i in 0..15) projF[i] = camProjD[i].toFloat()

                            Matrix.multiplyMM(vpMat, 0, projF, 0, viewMat, 0)
                            Matrix.multiplyMV(clip, 0, vpMat, 0, pt, 0)
                            if (clip[3] > 0.1f) {
                                val ndcX = clip[0] / clip[3]
                                val ndcY = clip[1] / clip[3]
                                val nx = (ndcX * 0.5f + 0.5f).coerceIn(0.15f, 0.85f)
                                val ny = (0.5f - ndcY * 0.5f).coerceIn(0.08f, 0.65f)
                                // Camera forward dot +Z checks if user rotated BK to face away
                                val facingFront = camModelF[10] > 0.25f
                                latestAnchorCb(HeadScreenAnchor(nx = nx, ny = ny, scale = 1.0f, visible = facingFront))
                            }
                        }
                    }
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
                setOnTouchListener { _, event ->
                    mv.onTouchEvent(event)
                    true
                }

                // 100% transparent backdrop (NO black rectangle box!) so BK floats seamlessly inside Stark HUD rings
                mv.scene.skybox = null
                mv.view.blendMode = View.BlendMode.TRANSLUCENT
                mv.renderer.clearOptions = mv.renderer.clearOptions.apply {
                    clear = true
                    clearColor = floatArrayOf(0f, 0f, 0f, 0f)
                }

                // Brighter hero studio + Stark Cyan rim lighting so BK's navy/white/cyan armor stands out dramatically
                val sh = floatArrayOf(
                    1.10f, 1.15f, 1.25f,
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
                    .intensity(62_000.0f)
                    .build(engine)

                val keyLight = com.google.android.filament.EntityManager.get().create()
                LightManager.Builder(LightManager.Type.DIRECTIONAL)
                    .color(1.0f, 0.98f, 0.95f)
                    .intensity(165_000.0f)
                    .direction(-0.25f, -0.35f, -0.90f)
                    .castShadows(false)
                    .build(engine, keyLight)
                mv.scene.addEntity(keyLight)

                val rimLight = com.google.android.filament.EntityManager.get().create()
                LightManager.Builder(LightManager.Type.DIRECTIONAL)
                    .color(0.15f, 0.92f, 1.0f)
                    .intensity(130_000.0f)
                    .direction(0.60f, 0.20f, 0.76f)
                    .castShadows(false)
                    .build(engine, rimLight)
                mv.scene.addEntity(rimLight)

                tag = modelReloadKey
                val (ctrl, headEnt) = loadGlbModel(ctx, mv)
                controllerRef.value = ctrl
                headEntityRef.intValue = headEnt
            }
        },
        update = { view ->
            val tagKey = view.tag as? Int
            if (tagKey != modelReloadKey) {
                view.tag = modelReloadKey
                viewerRef.value?.let { mv ->
                    val (ctrl, headEnt) = loadGlbModel(view.context, mv)
                    controllerRef.value = ctrl
                    headEntityRef.intValue = headEnt
                }
            }
        }
    )
}

private fun loadGlbModel(context: Context, mv: ModelViewer): Pair<AvatarAnimationController?, Int> {
    return try {
        val customFile = File(context.filesDir, "custom_avatar.glb")
        val isCustom = customFile.exists() && customFile.length() > 64
        val bytes = if (isCustom) {
            customFile.readBytes()
        } else {
            context.assets.open("models/bk_avatar.glb").use { it.readBytes() }
        }
        val buffer = ByteBuffer.allocateDirect(bytes.size).apply {
            put(bytes)
            rewind()
        }
        mv.destroyModel()
        mv.loadModelGlb(buffer)

        var headEntity = 0
        if (isCustom) {
            mv.transformToUnitCube()
        } else {
            val asset = mv.asset
            if (asset != null) {
                val tm = mv.engine.transformManager
                val rootInst = tm.getInstance(asset.root)
                // Heroic closer framing (~24% larger & taller than v0.9.5 so BK dominates the stage!)
                val s = 0.0335f
                val m = floatArrayOf(
                    s, 0f, 0f, 0f,
                    0f, s, 0f, 0f,
                    0f, 0f, s, 0f,
                    0f, -1.56f, -3.72f, 1f
                )
                tm.setTransform(rootInst, m)
                headEntity = asset.getFirstEntityByName("mixamorig:Head")
            }
        }
        val ctrl = mv.animator?.let { AvatarAnimationController(it) }
        ctrl to headEntity
    } catch (_: Exception) {
        null to 0
    }
}

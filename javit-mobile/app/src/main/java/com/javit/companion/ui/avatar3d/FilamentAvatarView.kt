package com.javit.companion.ui.avatar3d

import android.annotation.SuppressLint
import android.content.Context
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

/**
 * Clean transparent 3D BK Avatar (Google Filament) with ZERO black background box,
 * heroic Stark Cyan rim lighting, and 9 Mixamo animations (no mismatched floating 2D eyes).
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun FilamentAvatarView(
    targetState: AvatarAnimState,
    modelReloadKey: Int,
    active: Boolean = true,
    modifier: Modifier = Modifier
) {
    val latestState by rememberUpdatedState(targetState)
    val isActive by rememberUpdatedState(active)
    val controllerRef = remember { mutableStateOf<AvatarAnimationController?>(null) }
    val viewerRef = remember { mutableStateOf<ModelViewer?>(null) }
    val texRef = remember { mutableStateOf<TextureView?>(null) }

    LaunchedEffect(targetState, controllerRef.value) {
        controllerRef.value?.setState(targetState)
    }

    DisposableEffect(Unit) {
        val choreographer = Choreographer.getInstance()
        var lastFrameNs = 0L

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

                // 100% transparent backdrop so BK floats cleanly inside Stark HUD rings
                mv.scene.skybox = null
                mv.view.blendMode = View.BlendMode.TRANSLUCENT
                mv.renderer.clearOptions = mv.renderer.clearOptions.apply {
                    clear = true
                    clearColor = floatArrayOf(0f, 0f, 0f, 0f)
                }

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
                controllerRef.value = loadGlbModel(ctx, mv)
            }
        },
        update = { view ->
            val tagKey = view.tag as? Int
            if (tagKey != modelReloadKey) {
                view.tag = modelReloadKey
                viewerRef.value?.let { mv ->
                    controllerRef.value = loadGlbModel(view.context, mv)
                }
            }
        }
    )
}

private fun loadGlbModel(context: Context, mv: ModelViewer): AvatarAnimationController? {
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

        if (isCustom) {
            mv.transformToUnitCube()
        } else {
            val asset = mv.asset
            if (asset != null) {
                val tm = mv.engine.transformManager
                val rootInst = tm.getInstance(asset.root)
                val s = 0.0335f
                val m = floatArrayOf(
                    s, 0f, 0f, 0f,
                    0f, s, 0f, 0f,
                    0f, 0f, s, 0f,
                    0f, -1.56f, -3.72f, 1f
                )
                tm.setTransform(rootInst, m)
            }
        }
        mv.animator?.let { AvatarAnimationController(it) }
    } catch (_: Exception) {
        null
    }
}

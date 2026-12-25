package com.javit.companion.ui.avatar3d

import android.annotation.SuppressLint
import android.content.Context
import android.view.Choreographer
import android.view.TextureView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Skybox
import com.google.android.filament.utils.ModelViewer
import com.google.android.filament.utils.Utils
import java.io.File
import java.nio.ByteBuffer

/**
 * แสดงผลตัวละคร JAVIT 3D (.glb) ด้วย Google Filament + รองรับหมุนดูด้วยนิ้วและ Cross-Fade 8 Animation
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
                    // กัน native Filament crash เมื่อ Surface เปลี่ยนสถานะ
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
                val mv = ModelViewer(this)
                viewerRef.value = mv
                setOnTouchListener { _, event ->
                    mv.onTouchEvent(event)
                    true
                }

                // Linear RGB matching the Cyber-Void #02060E/#040D1D HUD so BK blends seamlessly with no box border
                val engine = mv.engine
                mv.scene.skybox = Skybox.Builder()
                    .color(0.0008f, 0.0024f, 0.0075f, 1.0f)
                    .build(engine)

                // Ambient IBL + ไฟสตูดิโอ 2 จุด ให้เกราะแดง-ทองของ Iron Man สว่างเงางามแบบในหนัง
                val sh = floatArrayOf(
                    0.95f, 0.98f, 1.05f,
                    0.18f, 0.20f, 0.24f,
                    0.12f, 0.14f, 0.18f,
                    0.06f, 0.06f, 0.08f,
                    0.0f,  0.0f,  0.0f,
                    0.0f,  0.0f,  0.0f,
                    0.0f,  0.0f,  0.0f,
                    0.0f,  0.0f,  0.0f,
                    0.0f,  0.0f,  0.0f,
                )
                mv.scene.indirectLight = IndirectLight.Builder()
                    .irradiance(3, sh)
                    .intensity(52_000.0f)
                    .build(engine)

                val keyLight = com.google.android.filament.EntityManager.get().create()
                LightManager.Builder(LightManager.Type.DIRECTIONAL)
                    .color(1.0f, 0.97f, 0.92f)
                    .intensity(145_000.0f)
                    .direction(-0.30f, -0.40f, -0.86f)
                    .castShadows(false)
                    .build(engine, keyLight)
                mv.scene.addEntity(keyLight)

                val rimLight = com.google.android.filament.EntityManager.get().create()
                LightManager.Builder(LightManager.Type.DIRECTIONAL)
                    .color(0.30f, 0.88f, 1.0f)   // แสงฟ้า Cyan สะท้อนขอบเกราะแนว Arc Reactor
                    .intensity(95_000.0f)
                    .direction(0.65f, 0.20f, 0.72f)
                    .castShadows(false)
                    .build(engine, rimLight)
                mv.scene.addEntity(rimLight)

                tag = modelReloadKey
                loadGlbModel(ctx, mv)?.let { controllerRef.value = it }
            }
        },
        update = { view ->
            val tagKey = view.tag as? Int
            if (tagKey != modelReloadKey) {
                view.tag = modelReloadKey
                viewerRef.value?.let { mv ->
                    loadGlbModel(view.context, mv)?.let { controllerRef.value = it }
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
            // จัดตำแหน่งโมเดล BK ให้ยืนตรงหันหน้าเข้ากล้องเต็มตัวที่จุดหมุน (0, 0, -4)
            // (ไม่ใช้ transformToUnitCube เพราะ skinned Mixamo bbox ก่อนเล่นอนิเมชันทำให้สเกลเพี้ยน)
            val asset = mv.asset
            if (asset != null) {
                val tm = mv.engine.transformManager
                val rootInst = tm.getInstance(asset.root)
                val s = 0.0273f // BK is ~98 units tall in bk_avatar.glb, shown ~2.7 units
                val m = floatArrayOf(
                    s,    0f,   0f,   0f,
                    0f,   s,    0f,   0f,
                    0f,   0f,   s,    0f,
                    0f,  -1.35f, -4.0f, 1f
                )
                tm.setTransform(rootInst, m)
            }
        }
        mv.animator?.let { AvatarAnimationController(it) }
    } catch (_: Exception) {
        null
    }
}

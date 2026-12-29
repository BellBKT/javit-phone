package com.javit.companion.ui.avatar3d

import android.content.Context
import android.content.ContextWrapper
import android.opengl.GLSurfaceView
import android.util.Log
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.allViews
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import com.javit.companion.MainActivity
import kotlinx.coroutines.delay
import org.godotengine.godot.GodotFragment

private const val GODOT_TAG = "GodotAvatarView"
private const val GODOT_FRAGMENT_TAG = "bk_godot_3d_stage"
private const val GODOT_CONTAINER_ID = 0x424B3344 // stable container id ("BK3D")

/**
 * Embedded **Godot Engine 4.4** 3D Robot Stage inside Jetpack Compose:
 * - Waits until `FragmentContainerView` is attached to the Activity window before committing `GodotFragment`.
 * - NEVER sets `SurfaceView.visibility = View.GONE` AND NEVER shifts the SurfaceView off-screen (`translationX = 12000px`),
 *   which causes HyperOS / Android 14 SurfaceFlinger BLAST BufferQueue `QueueBuffer time out` deadlocks inside `eglSwapBuffers()`!
 * - Instead keeps the SurfaceView anchored on-screen at `translationX = 0f` behind Compose (`setZOrderOnTop(false)`),
 *   while `bk_stage.gd` hides all 3D meshes + drops to 4 FPS (~2% GPU) when inactive for instant 0ms zero-freeze resume!
 */
@Composable
fun GodotAvatarView(
    avatar: BkAvatarEntry,
    tuning: AvatarTuning,
    targetState: AvatarAnimState,
    voiceRms: Float,
    accent: Color,
    modelReloadKey: Int,
    active: Boolean,
    onTapAvatar: () -> Unit = {},
    onAvatarLoaded: (animCount: Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val latestTap by rememberUpdatedState(onTapAvatar)
    val latestLoaded by rememberUpdatedState(onAvatarLoaded)
    val latestActive by rememberUpdatedState(active)
    val lastLoadKey = remember { mutableStateOf("") }
    val lastSurfaceActive = remember { mutableStateOf<Boolean?>(null) }

    DisposableEffect(Unit) {
        BkGodotBridge.onTapCallback = { latestTap() }
        BkGodotBridge.onLoadedCallback = { latestLoaded(it) }
        onDispose {
            BkGodotBridge.setStageActive(false)
            BkGodotBridge.onTapCallback = null
            BkGodotBridge.onLoadedCallback = null
        }
    }

    val loadKey = "${avatar.id}|${avatar.filePath ?: avatar.assetPath}"
    LaunchedEffect(loadKey, modelReloadKey) {
        if (lastLoadKey.value != loadKey) {
            lastLoadKey.value = loadKey
            BkGodotBridge.loadAvatar(avatar, tuning, forceReload = false)
        }
    }

    LaunchedEffect(tuning) {
        BkGodotBridge.updateTuning(tuning)
    }

    LaunchedEffect(targetState) {
        BkGodotBridge.updateState(targetState)
    }

    LaunchedEffect(voiceRms) {
        BkGodotBridge.updateVoiceRms(voiceRms)
    }

    LaunchedEffect(accent) {
        BkGodotBridge.updateThemeAccent(accent.red, accent.green, accent.blue)
    }

    val hostContext = LocalContext.current
    LaunchedEffect(active) {
        BkGodotBridge.setStageActive(active)
        if (active) {
            // Returning from Settings / NightStand / external overlay (e.g. Switch Access):
            // force-resume GLSurfaceView once translationX is back on-screen so HyperOS never leaves a frozen frame!
            val activity = hostContext.findFragmentActivity()
            val wakeNow: () -> Unit = {
                val frag = activity?.supportFragmentManager?.findFragmentByTag(GODOT_FRAGMENT_TAG) as? GodotFragment
                if (frag != null) resumeGodotSurface(frag)
                BkGodotBridge.refreshStageOnResume(force = true)
            }
            wakeNow()
            delay(260L)
            wakeNow()

            // Self-healing stall watchdog (strictly rate-limited: max 1 gentle kick per 20s, zero requestLayout jitter!)
            var lastHardKickMs = 0L
            while (true) {
                delay(5_000L)
                val nowMs = System.currentTimeMillis()
                if (BkGodotBridge.isStageStalled(nowMs) && (nowMs - lastHardKickMs) >= 20_000L) {
                    lastHardKickMs = nowMs
                    Log.w(GODOT_TAG, "Detected stalled Godot 3D surface while Home active -> gentle GodotRenderView resume")
                    BkGodotBridge.onLogEventCallback?.invoke("WARN", "GODOT", "Auto-recovered stalled 3D surface", -1L)
                    val frag = activity?.supportFragmentManager?.findFragmentByTag(GODOT_FRAGMENT_TAG) as? GodotFragment
                    if (frag != null) resumeGodotSurface(frag, hardKick = true)
                    BkGodotBridge.refreshStageOnResume(force = true)
                }
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val activity = ctx.findFragmentActivity()
            FragmentContainerView(ctx).apply {
                id = GODOT_CONTAINER_ID
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                // Always keep SurfaceView on-screen at translationX=0 & VISIBLE so HyperOS SurfaceFlinger NEVER deadlocks eglSwapBuffers!
                visibility = View.VISIBLE
                translationX = 0f

                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        if (activity != null) {
                            v.post { attachGodotFragmentIfReady(v, activity, latestActive) }
                        }
                    }

                    override fun onViewDetachedFromWindow(v: View) {
                        // Keep GodotFragment alive across Compose recompositions
                    }
                })
            }
        },
        update = { container ->
            // Keep SurfaceView anchored on-screen at 0f (behind Compose overlays) to prevent BLAST QueueBuffer deadlock!
            if (container.translationX != 0f) {
                container.translationX = 0f
            }
            if (container.visibility != View.VISIBLE) {
                container.visibility = View.VISIBLE
            }
            val activity = container.context.findFragmentActivity() ?: return@AndroidView
            if (container.isAttachedToWindow) {
                val frag = activity.supportFragmentManager.findFragmentByTag(GODOT_FRAGMENT_TAG) as? GodotFragment
                if (frag == null) {
                    container.post { attachGodotFragmentIfReady(container, activity, active) }
                } else if (lastSurfaceActive.value != active) {
                    lastSurfaceActive.value = active
                    if (active) {
                        container.post { resumeGodotSurface(frag) }
                    } else {
                        configureGodotSurface(frag)
                    }
                }
            }
        }
    )
}

private fun attachGodotFragmentIfReady(
    container: View,
    activity: FragmentActivity,
    active: Boolean
) {
    if (!container.isAttachedToWindow || activity.isFinishing || activity.isDestroyed) return
    if (activity.findViewById<View>(GODOT_CONTAINER_ID) == null) return
    val fm = activity.supportFragmentManager
    if (fm.isDestroyed) return
    // Safety guard: never invoke GodotLib.setup() a second time in a zombie process where Godot already tore down!
    if (!BkGodotBridge.canSafelyHostGodot()) {
        Log.w(GODOT_TAG, "Skipping GodotFragment attach because native Godot engine already tore down in this process")
        return
    }

    runCatching {
        container.translationX = 0f
        val existing = fm.findFragmentByTag(GODOT_FRAGMENT_TAG) as? GodotFragment
        if (existing != null) {
            if (existing.isAdded && existing.view != null) {
                (activity as? MainActivity)?.registerGodotFragment(existing)
                configureGodotSurface(existing)
                BkGodotBridge.refreshStageOnResume()
                return
            }
        }
        val frag = GodotFragment()
        (activity as? MainActivity)?.registerGodotFragment(frag)
        fm.beginTransaction()
            .replace(GODOT_CONTAINER_ID, frag, GODOT_FRAGMENT_TAG)
            .commitAllowingStateLoss()
        container.postDelayed({ configureGodotSurface(frag) }, 150L)
        container.postDelayed({ configureGodotSurface(frag) }, 600L)
    }.onFailure { e ->
        Log.e(GODOT_TAG, "Failed to attach GodotFragment", e)
    }
}

private fun configureGodotSurface(frag: GodotFragment) {
    val root = frag.view ?: return
    for (v in root.allViews) {
        if (v is SurfaceView) {
            // Keep Godot behind Compose HUD overlays and ALWAYS View.VISIBLE so EGL never disconnects
            v.setZOrderOnTop(false)
            if (v.visibility != View.VISIBLE) v.visibility = View.VISIBLE
        }
    }
}

/**
 * Wakes Godot 4.4's custom `org.godotengine.godot.gl.GLSurfaceView` (note: NOT `android.opengl.GLSurfaceView`!)
 * via reflection-safe calls to `onActivityResumed()` / `onResume()` / `requestRender()`.
 */
internal fun resumeGodotSurface(frag: GodotFragment, hardKick: Boolean = false) {
    val root = frag.view ?: return
    root.post {
        // 1. Kick Godot 4.4's real GodotRenderView (handles org.godotengine.godot.gl.GLSurfaceView!)
        runCatching {
            val godotObj = frag.godot
            if (godotObj != null) {
                val rv = godotObj.javaClass.methods.firstOrNull { it.name == "getRenderView" && it.parameterCount == 0 }?.invoke(godotObj)
                if (rv != null) {
                    if (hardKick) {
                        rv.javaClass.methods.firstOrNull { it.name == "onActivityPaused" && it.parameterCount == 0 }?.invoke(rv)
                    }
                    rv.javaClass.methods.firstOrNull { it.name == "onActivityResumed" && it.parameterCount == 0 }?.invoke(rv)
                }
            }
        }
        // 2. Also ensure every SurfaceView / custom GLSurfaceView child stays behind Compose & resumes cleanly
        for (v in root.allViews) {
            if (v is GLSurfaceView) {
                if (hardKick) runCatching { v.onPause() }
                runCatching { v.onResume() }
                runCatching { v.requestRender() }
            } else if (v is SurfaceView) {
                if (hardKick) {
                    runCatching { v.javaClass.methods.firstOrNull { it.name == "onPause" && it.parameterCount == 0 }?.invoke(v) }
                }
                runCatching { v.javaClass.methods.firstOrNull { it.name == "onResume" && it.parameterCount == 0 }?.invoke(v) }
                runCatching { v.javaClass.methods.firstOrNull { it.name == "requestRender" && it.parameterCount == 0 }?.invoke(v) }
            }
            if (v is SurfaceView) {
                v.setZOrderOnTop(false)
                if (v.visibility != View.VISIBLE) v.visibility = View.VISIBLE
            }
        }
        if (!hardKick) {
            root.invalidate()
        }
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

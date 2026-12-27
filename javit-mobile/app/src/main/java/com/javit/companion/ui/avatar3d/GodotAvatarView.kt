package com.javit.companion.ui.avatar3d

import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.allViews
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import com.javit.companion.MainActivity
import org.godotengine.godot.GodotFragment

private const val GODOT_TAG = "GodotAvatarView"
private const val GODOT_FRAGMENT_TAG = "bk_godot_3d_stage"
private const val GODOT_CONTAINER_ID = 0x424B3344 // stable container id ("BK3D")
private const val OFFSCREEN_HIDE_PX = 12_000f

/**
 * Embedded **Godot Engine 4.4** 3D Robot Stage inside Jetpack Compose:
 * - Waits until `FragmentContainerView` is attached to the Activity window before committing `GodotFragment`.
 * - NEVER sets `SurfaceView.visibility = View.GONE` (which destroys Android's EGL BufferQueue and causes
 *   permanent black screens when returning from Face Mode / Camera / Settings). Instead keeps EGL alive and
 *   shifts container off-screen (`translationX`) + pauses Godot's `_process()` for instant 0ms resume!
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

    LaunchedEffect(active) {
        BkGodotBridge.setStageActive(active)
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
                // Keep View.VISIBLE always so Android never destroys Godot's EGL SurfaceView BufferQueue!
                visibility = View.VISIBLE
                translationX = if (latestActive) 0f else OFFSCREEN_HIDE_PX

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
            // Slide off-screen instead of View.GONE so returning from Face Mode / Camera NEVER blacks out!
            val targetTx = if (active) 0f else OFFSCREEN_HIDE_PX
            if (container.translationX != targetTx) {
                container.translationX = targetTx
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
                    configureGodotSurface(frag)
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
        container.translationX = if (active) 0f else OFFSCREEN_HIDE_PX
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

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

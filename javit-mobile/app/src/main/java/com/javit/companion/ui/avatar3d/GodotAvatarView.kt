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

/**
 * Embedded **Godot Engine 4.4** 3D Robot Stage inside Jetpack Compose:
 * - Waits until `FragmentContainerView` is attached to the Activity window before committing
 *   `GodotFragment` (avoids `No view found for id` crash during initial Compose layout).
 * - Keeps `GodotFragment` alive across screen switches, toggling `SurfaceView` visibility &
 *   pausing Godot rendering (~0% GPU) for instant 0ms resume on return!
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

    DisposableEffect(Unit) {
        BkGodotBridge.onTapCallback = { latestTap() }
        BkGodotBridge.onLoadedCallback = { latestLoaded(it) }
        onDispose {
            BkGodotBridge.setStageActive(false)
            BkGodotBridge.onTapCallback = null
            BkGodotBridge.onLoadedCallback = null
        }
    }

    LaunchedEffect(avatar.id, avatar.filePath, avatar.assetPath, modelReloadKey) {
        BkGodotBridge.loadAvatar(avatar, tuning, forceReload = modelReloadKey > 0)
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
                visibility = if (latestActive) View.VISIBLE else View.GONE

                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        if (activity != null) {
                            v.post { attachGodotFragmentIfReady(v, activity, latestActive) }
                        }
                    }

                    override fun onViewDetachedFromWindow(v: View) {
                        // Keep GodotFragment instance alive so returning to Home resumes in 0ms
                    }
                })
            }
        },
        update = { container ->
            val targetVis = if (active) View.VISIBLE else View.GONE
            if (container.visibility != targetVis) {
                container.visibility = targetVis
            }
            val activity = container.context.findFragmentActivity() ?: return@AndroidView
            if (container.isAttachedToWindow) {
                val frag = activity.supportFragmentManager.findFragmentByTag(GODOT_FRAGMENT_TAG) as? GodotFragment
                if (frag == null) {
                    container.post { attachGodotFragmentIfReady(container, activity, active) }
                } else {
                    configureGodotSurface(frag, active)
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

    runCatching {
        val existing = fm.findFragmentByTag(GODOT_FRAGMENT_TAG) as? GodotFragment
        if (existing != null) {
            (activity as? MainActivity)?.registerGodotFragment(existing)
            configureGodotSurface(existing, active)
            return
        }
        val frag = GodotFragment()
        (activity as? MainActivity)?.registerGodotFragment(frag)
        fm.beginTransaction()
            .replace(GODOT_CONTAINER_ID, frag, GODOT_FRAGMENT_TAG)
            .commitAllowingStateLoss()
        container.postDelayed({ configureGodotSurface(frag, active) }, 150L)
        container.postDelayed({ configureGodotSurface(frag, active) }, 600L)
    }.onFailure { e ->
        Log.e(GODOT_TAG, "Failed to attach GodotFragment", e)
    }
}

private fun configureGodotSurface(frag: GodotFragment, active: Boolean) {
    val root = frag.view ?: return
    val vis = if (active) View.VISIBLE else View.GONE
    for (v in root.allViews) {
        if (v is SurfaceView) {
            // Keep Godot behind Compose overlays so FloatingHudDataCard & HUD controls render cleanly on top
            v.setZOrderOnTop(false)
            if (v.visibility != vis) v.visibility = vis
        }
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

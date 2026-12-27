package com.javit.companion.ui.avatar3d

import android.content.Context
import android.content.ContextWrapper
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

private const val GODOT_FRAGMENT_TAG = "bk_godot_3d_stage"
private const val GODOT_CONTAINER_ID = 0x424B3344 // stable deterministic container id ("BK3D")

/**
 * Embedded **Godot Engine 4.4** 3D Robot Stage inside Jetpack Compose:
 * - Hosts a single persistent `GodotFragment` (never torn down across screen transitions).
 * - When `active == false` (Camera, Settings, NightStand, Face Mode), hides the `SurfaceView`
 *   immediately and pauses Godot rendering (~0% GPU) for instant 0ms resume on return!
 * - Uses `setZOrderOnTop(false)` so Jetpack Compose HUD cards/buttons float cleanly ABOVE Godot.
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
                visibility = if (active) View.VISIBLE else View.GONE

                if (activity != null) {
                    val fm = activity.supportFragmentManager
                    val existing = fm.findFragmentByTag(GODOT_FRAGMENT_TAG) as? GodotFragment
                    val frag = existing ?: GodotFragment()
                    (activity as? MainActivity)?.registerGodotFragment(frag)
                    if (existing == null) {
                        fm.beginTransaction()
                            .replace(GODOT_CONTAINER_ID, frag, GODOT_FRAGMENT_TAG)
                            .commitNowAllowingStateLoss()
                    }
                    post { configureGodotSurface(frag, active) }
                }
            }
        },
        update = { container ->
            val targetVis = if (active) View.VISIBLE else View.GONE
            if (container.visibility != targetVis) {
                container.visibility = targetVis
            }
            val activity = container.context.findFragmentActivity()
            val frag = activity?.supportFragmentManager?.findFragmentByTag(GODOT_FRAGMENT_TAG) as? GodotFragment
            if (frag != null) {
                configureGodotSurface(frag, active)
            }
        }
    )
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

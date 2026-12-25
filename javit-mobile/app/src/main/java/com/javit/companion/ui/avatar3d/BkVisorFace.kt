package com.javit.companion.ui.avatar3d

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.javit.companion.ui.theme.BkColors
import kotlin.math.PI
import kotlin.math.sin

/**
 * AR-tracked glowing holographic Eyes + Lip-Sync Mouth projected directly onto BK's 3D helmet
 * (`mixamorig:Head`) so BK feels truly alive even though the raw GLB visor mesh has no sculpted eyes/mouth!
 */
@Composable
fun BkArHeadFaceOverlay(
    anchor: HeadScreenAnchor,
    animState: AvatarAnimState,
    accent: Color,
    voiceRms: Float,
    modifier: Modifier = Modifier
) {
    if (!anchor.visible) return
    val inf = rememberInfiniteTransition(label = "arFace")
    val blinkPhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3800, easing = LinearEasing), RepeatMode.Restart),
        label = "blink"
    )
    val pulse by inf.animateFloat(
        initialValue = 0f,
        targetValue = 2f * PI.toFloat(),
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse"
    )

    val isBlinking = blinkPhase > 0.94f && animState != AvatarAnimState.SPEAKING
    val blinkScale = if (isBlinking) 0.14f else 1.0f

    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = size.width * anchor.nx
        val cy = size.height * anchor.ny
        val faceW = (size.minDimension * 0.145f).coerceIn(32.dp.toPx(), 66.dp.toPx())
        val faceH = faceW * 0.62f

        drawVisorFeatures(
            center = Offset(cx, cy),
            visorW = faceW,
            visorH = faceH,
            animState = animState,
            accent = accent,
            voiceRms = voiceRms,
            blinkScale = blinkScale,
            pulse = pulse,
            fullScreenMode = false
        )
    }
}

/**
 * Close-Up 120Hz AMOLED Expressive BK Visor Face Mode (1-tap toggle from 3D mode):
 * Huge glowing cyan eyes that blink & express emotion + live 24kHz Gemini Live voice waveform mouth!
 */
@Composable
fun BkCloseUpVisorFace(
    animState: AvatarAnimState,
    accent: Color,
    voiceRms: Float,
    modifier: Modifier = Modifier
) {
    val inf = rememberInfiniteTransition(label = "visorFace")
    val blinkPhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3600, easing = LinearEasing), RepeatMode.Restart),
        label = "blink"
    )
    val pulse by inf.animateFloat(
        initialValue = 0f,
        targetValue = 2f * PI.toFloat(),
        animationSpec = infiniteRepeatable(tween(950, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse"
    )
    val isBlinking = blinkPhase > 0.94f && animState != AvatarAnimState.SPEAKING
    val blinkScale = if (isBlinking) 0.12f else 1.0f

    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val visorW = (size.minDimension * 0.80f).coerceAtMost(310.dp.toPx())
        val visorH = visorW * 0.68f
        val tl = Offset(cx - visorW / 2f, cy - visorH / 2f)

        // Outer neon visor halo
        drawRoundRect(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.24f), Color.Transparent),
                center = Offset(cx, cy),
                radius = visorW * 0.72f
            ),
            topLeft = Offset(tl.x - 18.dp.toPx(), tl.y - 18.dp.toPx()),
            size = Size(visorW + 36.dp.toPx(), visorH + 36.dp.toPx()),
            cornerRadius = CornerRadius(48.dp.toPx(), 48.dp.toPx())
        )
        // Navy visor housing
        drawRoundRect(
            color = Color(0xE6030E22),
            topLeft = tl,
            size = Size(visorW, visorH),
            cornerRadius = CornerRadius(42.dp.toPx(), 42.dp.toPx())
        )
        drawRoundRect(
            color = accent.copy(alpha = 0.85f),
            topLeft = tl,
            size = Size(visorW, visorH),
            cornerRadius = CornerRadius(42.dp.toPx(), 42.dp.toPx()),
            style = Stroke(2.4.dp.toPx())
        )

        drawVisorFeatures(
            center = Offset(cx, cy),
            visorW = visorW * 0.76f,
            visorH = visorH * 0.76f,
            animState = animState,
            accent = accent,
            voiceRms = voiceRms,
            blinkScale = blinkScale,
            pulse = pulse,
            fullScreenMode = true
        )
    }
}

private fun DrawScope.drawVisorFeatures(
    center: Offset,
    visorW: Float,
    visorH: Float,
    animState: AvatarAnimState,
    accent: Color,
    voiceRms: Float,
    blinkScale: Float,
    pulse: Float,
    fullScreenMode: Boolean
) {
    val eyeSpacing = visorW * 0.26f
    val eyeY = center.y - visorH * 0.12f
    val baseEyeW = visorW * 0.22f
    val baseEyeH = when (animState) {
        AvatarAnimState.HAPPY -> visorH * 0.16f
        AvatarAnimState.THINKING -> visorH * 0.24f
        AvatarAnimState.LISTENING -> visorH * 0.40f
        AvatarAnimState.SURPRISED, AvatarAnimState.ALERT -> visorH * 0.42f
        else -> visorH * 0.34f
    } * blinkScale

    val lookDx = when (animState) {
        AvatarAnimState.THINKING -> sin(pulse) * visorW * 0.06f
        AvatarAnimState.CURIOUS -> visorW * 0.04f
        else -> 0f
    }

    val eyeColor = if (animState == AvatarAnimState.ALERT) BkColors.Crimson else accent

    // Draw Left & Right Glowing Eyes
    listOf(-eyeSpacing, eyeSpacing).forEach { offsetX ->
        val ex = center.x + offsetX + lookDx
        // Soft outer glow
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(eyeColor.copy(alpha = 0.55f), Color.Transparent),
                center = Offset(ex, eyeY),
                radius = baseEyeW * 1.15f
            ),
            topLeft = Offset(ex - baseEyeW * 1.1f, eyeY - baseEyeH * 1.1f),
            size = Size(baseEyeW * 2.2f, (baseEyeH * 2.2f).coerceAtLeast(6f))
        )

        if (animState == AvatarAnimState.HAPPY) {
            // Happy smiling eye arcs (^ ^)
            val p = Path().apply {
                moveTo(ex - baseEyeW * 0.55f, eyeY + baseEyeH * 0.25f)
                quadraticTo(ex, eyeY - baseEyeH * 1.2f, ex + baseEyeW * 0.55f, eyeY + baseEyeH * 0.25f)
            }
            drawPath(p, eyeColor, style = Stroke(width = if (fullScreenMode) 7.dp.toPx() else 2.8.dp.toPx(), cap = StrokeCap.Round))
        } else {
            val corner = baseEyeW * 0.48f
            drawRoundRect(
                color = eyeColor,
                topLeft = Offset(ex - baseEyeW / 2f, eyeY - baseEyeH / 2f),
                size = Size(baseEyeW, baseEyeH.coerceAtLeast(3f)),
                cornerRadius = CornerRadius(corner, corner)
            )
            // Specular highlight dot inside eye
            if (blinkScale > 0.5f) {
                val r = (baseEyeW * 0.16f).coerceAtLeast(1.6f)
                drawCircle(
                    color = Color.White.copy(alpha = 0.92f),
                    radius = r,
                    center = Offset(ex + baseEyeW * 0.16f, eyeY - baseEyeH * 0.20f)
                )
            }
        }
    }

    // Draw Expressive Lip-Sync Mouth (Pulses live with Gemini 4 Live 24kHz audio!)
    val mouthY = center.y + visorH * 0.28f
    val mouthW = visorW * 0.34f
    val strokeW = if (fullScreenMode) 4.5.dp.toPx() else 2.2.dp.toPx()

    if (animState == AvatarAnimState.SPEAKING) {
        val openAmount = (0.18f + voiceRms.coerceIn(0f, 1f) * 0.82f + sin(pulse * 2.6f) * 0.12f)
            .coerceIn(0.12f, 1.0f)
        val openH = visorH * 0.24f * openAmount
        val mouthPath = Path().apply {
            moveTo(center.x - mouthW / 2f, mouthY)
            quadraticTo(center.x, mouthY - openH * 0.35f, center.x + mouthW / 2f, mouthY)
            quadraticTo(center.x, mouthY + openH * 1.25f, center.x - mouthW / 2f, mouthY)
            close()
        }
        drawPath(mouthPath, color = eyeColor.copy(alpha = 0.30f))
        drawPath(mouthPath, color = eyeColor, style = Stroke(width = strokeW, cap = StrokeCap.Round))
    } else if (animState == AvatarAnimState.LISTENING) {
        // Live mini-wave mouth while listening
        val bars = 5
        val barGap = mouthW / (bars + 1)
        for (i in 0 until bars) {
            val bx = center.x - mouthW / 2f + barGap * (i + 1)
            val wave = (0.3f + voiceRms * 0.9f) * (0.6f + 0.4f * sin(pulse * 1.8f + i * 0.9f))
            val h = (visorH * 0.18f * wave).coerceAtLeast(3f)
            drawLine(
                color = eyeColor,
                start = Offset(bx, mouthY - h / 2f),
                end = Offset(bx, mouthY + h / 2f),
                strokeWidth = strokeW,
                cap = StrokeCap.Round
            )
        }
    } else {
        val curveY = when (animState) {
            AvatarAnimState.HAPPY -> mouthY + visorH * 0.16f
            AvatarAnimState.ALERT -> mouthY - visorH * 0.10f
            AvatarAnimState.THINKING -> mouthY
            else -> mouthY + visorH * 0.08f
        }
        val smile = Path().apply {
            moveTo(center.x - mouthW * 0.42f, mouthY)
            quadraticTo(center.x, curveY, center.x + mouthW * 0.42f, mouthY)
        }
        drawPath(smile, color = eyeColor, style = Stroke(width = strokeW, cap = StrokeCap.Round))
    }
}

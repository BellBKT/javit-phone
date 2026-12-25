package com.javit.companion.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp

/**
 * Authentic BK Cyber-Robot HUD palette (matched to BK's navy/white/black/cyan 3D armor
 * and esp32s31's futuristic telemetry HUD aesthetic).
 */
object BkColors {
    val Void = Color(0xFF02060E)
    val DeepNavy = Color(0xFF061326)
    val Panel = Color(0xCC08182E)
    val PanelActive = Color(0xE60B2947)
    val Cyan = Color(0xFF00E5FF)
    val Sky = Color(0xFF38BDF8)
    val Emerald = Color(0xFF00FFA3)
    val Amber = Color(0xFFFFB703)
    val Crimson = Color(0xFFFF4D6D)
    val Border = Color(0xFF163554)
    val BorderGlow = Color(0x8800E5FF)
    val TextPrimary = Color(0xFFEAF6FF)
    val TextSecondary = Color(0xFF88A9C7)
}

fun bkDarkColorScheme(): ColorScheme = darkColorScheme(
    primary = BkColors.Cyan,
    onPrimary = BkColors.Void,
    primaryContainer = Color(0xFF0A2E4D),
    onPrimaryContainer = BkColors.TextPrimary,
    secondary = BkColors.Sky,
    onSecondary = BkColors.Void,
    secondaryContainer = Color(0xFF0E2540),
    onSecondaryContainer = BkColors.TextPrimary,
    background = BkColors.Void,
    onBackground = BkColors.TextPrimary,
    surface = BkColors.DeepNavy,
    onSurface = BkColors.TextPrimary,
    surfaceVariant = Color(0xFF0A1D36),
    onSurfaceVariant = BkColors.TextSecondary,
    outline = BkColors.Border
)

@Composable
fun BkCyberBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF040D1D),
                        BkColors.Void,
                        Color(0xFF030B18)
                    )
                )
            )
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // Subtle cyber perspective grid lines
            val step = 44.dp.toPx()
            val gridColor = Color(0x1200E5FF)
            var x = 0f
            while (x < size.width) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                x += step
            }
            var y = 0f
            while (y < size.height) {
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                y += step
            }
            // Soft cyan atmospheric halo near top-center behind BK
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x2400E5FF), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.42f),
                    radius = size.width * 0.72f
                ),
                radius = size.width * 0.72f,
                center = Offset(size.width * 0.5f, size.height * 0.42f)
            )
        }
        content()
    }
}

/**
 * Animated dual-orbit holographic telemetry ring framed around BK's 3D viewport.
 * Accent color reacts live to AI state (Cyan Idle, Emerald Listening, Amber Thinking, Sky Speaking).
 */
@Composable
fun BkHoloRing(
    accent: Color,
    fast: Boolean,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "bk_hud_ring")
    val angleOuter by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (fast) 4200 else 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "outer_orbit"
    )
    val angleInner by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (fast) 2800 else 11000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "inner_orbit"
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (fast) 750 else 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ring_pulse"
    )

    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val baseR = minOf(size.width, size.height) * 0.46f

        // Corner HUD brackets
        val pad = 8.dp.toPx()
        val len = 18.dp.toPx()
        val bracketCol = accent.copy(alpha = 0.55f)
        val stroke = 2.dp.toPx()
        // Top-left
        drawLine(bracketCol, Offset(pad, pad), Offset(pad + len, pad), stroke)
        drawLine(bracketCol, Offset(pad, pad), Offset(pad, pad + len), stroke)
        // Top-right
        drawLine(bracketCol, Offset(size.width - pad, pad), Offset(size.width - pad - len, pad), stroke)
        drawLine(bracketCol, Offset(size.width - pad, pad), Offset(size.width - pad, pad + len), stroke)
        // Bottom-left
        drawLine(bracketCol, Offset(pad, size.height - pad), Offset(pad + len, size.height - pad), stroke)
        drawLine(bracketCol, Offset(pad, size.height - pad), Offset(pad, size.height - pad - len), stroke)
        // Bottom-right
        drawLine(bracketCol, Offset(size.width - pad, size.height - pad), Offset(size.width - pad - len, size.height - pad), stroke)
        drawLine(bracketCol, Offset(size.width - pad, size.height - pad), Offset(size.width - pad, size.height - pad - len), stroke)

        // Outer segmented orbital arc
        rotate(angleOuter, pivot = Offset(cx, cy)) {
            val tl = Offset(cx - baseR, cy - baseR)
            val sz = Size(baseR * 2f, baseR * 2f)
            drawArc(
                color = accent.copy(alpha = pulse * 0.65f),
                startAngle = 0f,
                sweepAngle = 72f,
                useCenter = false,
                topLeft = tl,
                size = sz,
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = accent.copy(alpha = pulse * 0.65f),
                startAngle = 140f,
                sweepAngle = 86f,
                useCenter = false,
                topLeft = tl,
                size = sz,
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = accent.copy(alpha = pulse * 0.35f),
                startAngle = 265f,
                sweepAngle = 55f,
                useCenter = false,
                topLeft = tl,
                size = sz,
                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        // Inner counter-rotating ring
        val innerR = baseR * 0.86f
        rotate(angleInner, pivot = Offset(cx, cy)) {
            val tl = Offset(cx - innerR, cy - innerR)
            val sz = Size(innerR * 2f, innerR * 2f)
            drawArc(
                color = accent.copy(alpha = 0.28f),
                startAngle = 25f,
                sweepAngle = 110f,
                useCenter = false,
                topLeft = tl,
                size = sz,
                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = accent.copy(alpha = 0.28f),
                startAngle = 210f,
                sweepAngle = 95f,
                useCenter = false,
                topLeft = tl,
                size = sz,
                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
fun BkHudCard(
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val bg = if (active) BkColors.PanelActive else BkColors.Panel
    val border = BorderStroke(
        width = if (active) 1.3.dp else 1.dp,
        color = if (active) BkColors.BorderGlow else BkColors.Border
    )
    if (onClick != null) {
        Card(
            onClick = onClick,
            colors = CardDefaults.cardColors(containerColor = bg),
            border = border,
            shape = RoundedCornerShape(18.dp),
            modifier = modifier
        ) { content() }
    } else {
        Card(
            colors = CardDefaults.cardColors(containerColor = bg),
            border = border,
            shape = RoundedCornerShape(18.dp),
            modifier = modifier
        ) { content() }
    }
}

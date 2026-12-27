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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * D7: Multi-theme Iron Man J.A.R.V.I.S. Holographic HUD palettes (`cyan`, `mark85`, `emerald`, `violet`).
 */
data class BkHudPalette(
    val id: String,
    val labelTh: String,
    val primary: Color,
    val secondary: Color,
    val topBg: Color,
    val panel: Color,
    val panelActive: Color,
    val border: Color,
    val borderGlow: Color
)

fun bkThemePalette(themeId: String): BkHudPalette = when (themeId.lowercase()) {
    "mark85" -> BkHudPalette(
        id = "mark85",
        labelTh = "Mark-85 ทอง-แดง",
        primary = Color(0xFFFFB703),
        secondary = Color(0xFFFF4D6D),
        topBg = Color(0xFF1A0908),
        panel = Color(0xCC210E0B),
        panelActive = Color(0xE63B1810),
        border = Color(0xFF5C2A1A),
        borderGlow = Color(0xBBFFB703)
    )
    "emerald" -> BkHudPalette(
        id = "emerald",
        labelTh = "Stealth เขียว",
        primary = Color(0xFF00FFA3),
        secondary = Color(0xFF22D3EE),
        topBg = Color(0xFF031A14),
        panel = Color(0xCC06221B),
        panelActive = Color(0xE60B3B2E),
        border = Color(0xFF155743),
        borderGlow = Color(0xAA00FFA3)
    )
    "violet" -> BkHudPalette(
        id = "violet",
        labelTh = "Arc ม่วง",
        primary = Color(0xFFC084FC),
        secondary = Color(0xFF38BDF8),
        topBg = Color(0xFF110724),
        panel = Color(0xCC180C2E),
        panelActive = Color(0xE62B1452),
        border = Color(0xFF452473),
        borderGlow = Color(0xAAC084FC)
    )
    else -> BkHudPalette(
        id = "cyan",
        labelTh = "J.A.R.V.I.S. ฟ้า",
        primary = Color(0xFF00E5FF),
        secondary = Color(0xFF38BDF8),
        topBg = Color(0xFF041024),
        panel = Color(0xCC07172E),
        panelActive = Color(0xE60B2B4B),
        border = Color(0xFF163B5E),
        borderGlow = Color(0xAA00E5FF)
    )
}

val LocalBkPalette = compositionLocalOf { bkThemePalette("cyan") }

@Composable
fun ProvideBkHudTheme(themeId: String, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalBkPalette provides bkThemePalette(themeId), content = content)
}

object BkColors {
    val Void = Color(0xFF01050D)
    val DeepNavy = Color(0xFF051226)
    val Panel = Color(0xCC07172E)
    val PanelActive = Color(0xE60B2B4B)
    val Cyan = Color(0xFF00E5FF)
    val Sky = Color(0xFF38BDF8)
    val Emerald = Color(0xFF00FFA3)
    val Amber = Color(0xFFFFB703)
    val Crimson = Color(0xFFFF4D6D)
    val Border = Color(0xFF163B5E)
    val BorderGlow = Color(0xAA00E5FF)
    val TextPrimary = Color(0xFFEAF7FF)
    val TextSecondary = Color(0xFF7FA6C9)
}

fun bkDarkColorScheme(themeId: String = "cyan"): ColorScheme {
    val p = bkThemePalette(themeId)
    return darkColorScheme(
        primary = p.primary,
        onPrimary = BkColors.Void,
        primaryContainer = p.panelActive,
        onPrimaryContainer = BkColors.TextPrimary,
        secondary = p.secondary,
        onSecondary = BkColors.Void,
        secondaryContainer = p.panel,
        onSecondaryContainer = BkColors.TextPrimary,
        background = BkColors.Void,
        onBackground = BkColors.TextPrimary,
        surface = BkColors.DeepNavy,
        onSurface = BkColors.TextPrimary,
        surfaceVariant = p.panel,
        onSurfaceVariant = BkColors.TextSecondary,
        outline = p.border
    )
}

@Composable
fun BkCyberBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val pal = LocalBkPalette.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        pal.topBg,
                        BkColors.Void,
                        pal.topBg.copy(alpha = 0.72f)
                    )
                )
            )
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // Blueprint holographic grid
            val step = 42.dp.toPx()
            val gridColor = pal.primary.copy(alpha = 0.07f)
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

            // Iron Man helmet-style vertical side telemetry tick rulers
            val rulerColor = pal.primary.copy(alpha = 0.26f)
            val tickGap = 16.dp.toPx()
            val startY = size.height * 0.16f
            val endY = size.height * 0.72f
            var ty = startY
            var idx = 0
            while (ty <= endY) {
                val len = if (idx % 4 == 0) 11.dp.toPx() else 5.dp.toPx()
                drawLine(rulerColor, Offset(4.dp.toPx(), ty), Offset(4.dp.toPx() + len, ty), 1.2f)
                drawLine(rulerColor, Offset(size.width - 4.dp.toPx(), ty), Offset(size.width - 4.dp.toPx() - len, ty), 1.2f)
                ty += tickGap
                idx++
            }

            // Soft holographic glow behind center BK core
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(pal.primary.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.43f),
                    radius = size.width * 0.75f
                ),
                radius = size.width * 0.75f,
                center = Offset(size.width * 0.5f, size.height * 0.43f)
            )
        }
        content()
    }
}

/**
 * Multi-layered Iron Man J.A.R.V.I.S. Holographic HUD overlay around BK 3D:
 * - 36-notch rotating degree compass ring
 * - Radar sweep beam
 * - Dual counter-rotating segmented energy arcs
 * - Live 18-bar voice audio spectrum visualizer responding to mic RMS / speaking / thinking
 */
@Composable
fun BkHoloRing(
    accent: Color,
    fast: Boolean,
    rmsLevel: Float = 0f,
    waveActive: Boolean = false,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "bk_jarvis_hud")
    val angleOuter by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (fast) 3600 else 18000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "outer_orbit"
    )
    val angleInner by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (fast) 2400 else 11000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "inner_orbit"
    )
    val radarAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (fast) 2200 else 6500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radar_sweep"
    )
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.30f,
        targetValue = 0.82f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (fast) 650 else 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ring_pulse"
    )

    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height * 0.48f
        val baseR = minOf(size.width, size.height) * 0.46f

        // Corner J.A.R.V.I.S. tactical L-brackets + tiny target dots
        val pad = 6.dp.toPx()
        val len = 20.dp.toPx()
        val bracketCol = accent.copy(alpha = 0.65f)
        val stroke = 2.dp.toPx()
        drawLine(bracketCol, Offset(pad, pad), Offset(pad + len, pad), stroke)
        drawLine(bracketCol, Offset(pad, pad), Offset(pad, pad + len), stroke)
        drawLine(bracketCol, Offset(size.width - pad, pad), Offset(size.width - pad - len, pad), stroke)
        drawLine(bracketCol, Offset(size.width - pad, pad), Offset(size.width - pad, pad + len), stroke)
        drawLine(bracketCol, Offset(pad, size.height - pad), Offset(pad + len, size.height - pad), stroke)
        drawLine(bracketCol, Offset(pad, size.height - pad), Offset(pad, size.height - pad - len), stroke)
        drawLine(bracketCol, Offset(size.width - pad, size.height - pad), Offset(size.width - pad - len, size.height - pad), stroke)
        drawLine(bracketCol, Offset(size.width - pad, size.height - pad), Offset(size.width - pad, size.height - pad - len), stroke)

        // Subtle radar sweep cone inside outer ring
        rotate(radarAngle, pivot = Offset(cx, cy)) {
            drawArc(
                brush = Brush.sweepGradient(
                    0.0f to Color.Transparent,
                    0.82f to Color.Transparent,
                    1.0f to accent.copy(alpha = if (fast) 0.22f else 0.10f),
                    center = Offset(cx, cy)
                ),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = true,
                topLeft = Offset(cx - baseR, cy - baseR),
                size = Size(baseR * 2f, baseR * 2f)
            )
        }

        // Layer 1: 36-tick graduated Iron Man degree compass dial
        rotate(angleOuter * 0.5f, pivot = Offset(cx, cy)) {
            val tickR = baseR * 1.04f
            for (i in 0 until 36) {
                val rad = (i * 10.0) * PI / 180.0
                val major = i % 3 == 0
                val inner = tickR - if (major) 9.dp.toPx() else 4.dp.toPx()
                val sx = cx + (inner * cos(rad)).toFloat()
                val sy = cy + (inner * sin(rad)).toFloat()
                val ex = cx + (tickR * cos(rad)).toFloat()
                val ey = cy + (tickR * sin(rad)).toFloat()
                drawLine(
                    color = accent.copy(alpha = if (major) 0.50f else 0.22f),
                    start = Offset(sx, sy),
                    end = Offset(ex, ey),
                    strokeWidth = if (major) 1.8.dp.toPx() else 1.dp.toPx()
                )
            }
        }

        // Layer 2: Outer segmented high-energy arcs
        rotate(angleOuter, pivot = Offset(cx, cy)) {
            val tl = Offset(cx - baseR, cy - baseR)
            val sz = Size(baseR * 2f, baseR * 2f)
            val arcW = 2.6.dp.toPx()
            drawArc(accent.copy(alpha = pulse * 0.78f), 0f, 68f, false, tl, sz, style = Stroke(arcW, cap = StrokeCap.Round))
            drawArc(accent.copy(alpha = pulse * 0.78f), 125f, 82f, false, tl, sz, style = Stroke(arcW, cap = StrokeCap.Round))
            drawArc(accent.copy(alpha = pulse * 0.45f), 255f, 58f, false, tl, sz, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
        }

        // Layer 3: Inner counter-rotating telemetry ring
        val innerR = baseR * 0.84f
        rotate(angleInner, pivot = Offset(cx, cy)) {
            val tl = Offset(cx - innerR, cy - innerR)
            val sz = Size(innerR * 2f, innerR * 2f)
            drawArc(accent.copy(alpha = 0.36f), 20f, 95f, false, tl, sz, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
            drawArc(accent.copy(alpha = 0.36f), 200f, 95f, false, tl, sz, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
        }

        // Layer 4: Live 18-bar Holographic Voice Audio Spectrum along bottom of stage
        val bars = 18
        val barW = 4.dp.toPx()
        val gap = 4.dp.toPx()
        val totalW = bars * barW + (bars - 1) * gap
        val startX = (size.width - totalW) / 2f
        val baselineY = size.height - 10.dp.toPx()
        val maxBarH = 26.dp.toPx()
        val energy = when {
            rmsLevel > 0.02f -> (0.25f + rmsLevel * 0.85f).coerceIn(0.2f, 1f)
            waveActive -> 0.58f
            else -> 0.14f
        }
        for (i in 0 until bars) {
            val centerFactor = 1f - (kotlin.math.abs(i - (bars - 1) / 2f) / (bars / 2f)) * 0.55f
            val wave = (0.5f + 0.5f * sin(phase + i * 0.65f))
            val h = (4.dp.toPx() + maxBarH * energy * centerFactor * wave).coerceAtLeast(3.dp.toPx())
            val bx = startX + i * (barW + gap)
            drawRoundRect(
                color = accent.copy(alpha = if (waveActive || rmsLevel > 0.02f) 0.85f else 0.30f),
                topLeft = Offset(bx, baselineY - h),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

/** Compact circular Iron Man arc telemetry gauge (PWR / RAM / WIFI / CPU / GPU / TMP). */
@Composable
fun BkTelemetryGauge(
    label: String,
    valueText: String,
    fraction: Float,
    accent: Color,
    modifier: Modifier = Modifier,
    ringSizeDp: Float = 44f
) {
    val compact = ringSizeDp < 40f
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Box(modifier = Modifier.size(ringSizeDp.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = (if (compact) 2.6f else 3.2f).dp.toPx()
                val inset = stroke / 2f
                val sz = Size(size.width - stroke, size.height - stroke)
                val tl = Offset(inset, inset)
                drawArc(
                    color = BkColors.Border.copy(alpha = 0.7f),
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = tl,
                    size = sz,
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
                drawArc(
                    color = accent,
                    startAngle = 135f,
                    sweepAngle = 270f * fraction.coerceIn(0.04f, 1f),
                    useCenter = false,
                    topLeft = tl,
                    size = sz,
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
            }
            Text(
                valueText,
                color = Color.White,
                fontSize = if (compact) 9.sp else 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            label,
            color = Color(0xFFD6EEFF),
            fontSize = if (compact) 8.sp else 9.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = if (compact) 0.5.sp else 0.8.sp
        )
    }
}

/** Stark / Iron Man chamfered octagonal HUD shape with beveled top-left & bottom-right corners. */
fun starkChamferShape(cutDp: Float = 12f) = GenericShape { size, _ ->
    val c = (cutDp * 2.6f).coerceAtMost(size.minDimension * 0.35f)
    moveTo(c, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width, size.height - c)
    lineTo(size.width - c, size.height)
    lineTo(0f, size.height)
    lineTo(0f, c)
    close()
}

@Composable
fun BkHudCard(
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val pal = LocalBkPalette.current
    val bg = if (active) pal.panelActive else pal.panel
    val border = BorderStroke(
        width = if (active) 1.5.dp else 1.dp,
        color = if (active) pal.borderGlow else pal.border
    )
    val shape = starkChamferShape(11f)
    if (onClick != null) {
        Card(
            onClick = onClick,
            colors = CardDefaults.cardColors(containerColor = bg),
            border = border,
            shape = shape,
            modifier = modifier
        ) { content() }
    } else {
        Card(
            colors = CardDefaults.cardColors(containerColor = bg),
            border = border,
            shape = shape,
            modifier = modifier
        ) { content() }
    }
}

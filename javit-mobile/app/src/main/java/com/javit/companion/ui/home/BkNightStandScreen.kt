package com.javit.companion.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javit.companion.core.ai.LiveConnectionState
import com.javit.companion.core.scheduler.BkTimerAlarmHelper
import com.javit.companion.launcher.readPhoneTelemetry
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.LocalBkPalette
import com.javit.companion.viewmodel.JavitViewModel
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * D7: True-Black (#000000) AMOLED Night Stand Clock HUD for overnight bedside charging:
 * - Zero backlit glow on AMOLED + subtle anti-burn-in pixel drift every 60 seconds
 * - Shows large low-glare digital clock, Sichon GPS weather, Tuya light status, charging %, & satellites
 * - Dim voice button lets you talk to BK at night without blinding the room; tap exit or Back to leave
 */
@Composable
fun BkNightStandScreen(
    vm: JavitViewModel,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val pal = LocalBkPalette.current
    val settings by vm.settings.collectAsState()
    val homeWeather by vm.homeWeatherBadge.collectAsState()
    val smartState by vm.smartHome.state.collectAsState()
    val satPeers by vm.satellitePeers.collectAsState()
    val liveState by vm.liveState.collectAsState()
    val liveSpeaking by vm.liveSpeaking.collectAsState()
    val transcriptOut by vm.liveTranscriptOut.collectAsState()

    val now by produceState(Date()) {
        while (true) {
            value = Date()
            delay(1_000)
        }
    }
    val telemetry by produceState(readPhoneTelemetry(context)) {
        while (true) {
            value = readPhoneTelemetry(context)
            delay(10_000)
        }
    }

    // Subtle anti-burn-in drift cycle every 60 seconds
    val minuteTick = remember(now) { (now.time / 60_000L).toInt() }
    val driftOffsets = remember {
        listOf(0 to 0, 10 to -8, -10 to 8, 8 to 10, -8 to -10, 0 to 12, 0 to -12)
    }
    val (dx, dy) = driftOffsets[minuteTick.mod(driftOffsets.size)]

    val lightsOn = remember(smartState.devices) { smartState.devices.count { it.isOn(1) } }
    val onlineSats = remember(satPeers) { satPeers.count { it.isOnline() } }
    val isLive = liveState == LiveConnectionState.READY || liveState == LiveConnectionState.CONNECTING
    val dimAccent = pal.primary.copy(alpha = 0.68f)
    val dimSub = Color(0xFF5D768E)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { onExit() }
            .safeDrawingPadding()
            .padding(22.dp)
    ) {
        // Subtle exit button top-right
        IconButton(
            onClick = onExit,
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            Icon(Icons.Default.Close, contentDescription = "ออกจากโหมดกลางคืน", tint = dimSub)
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .offset { IntOffset(dx.dp.toPx().roundToInt(), dy.dp.toPx().roundToInt()) },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                "${settings.agentName.uppercase()} // NIGHT STAND",
                color = dimSub,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 2.5.sp
            )

            // Large ultra-low-glare AMOLED digital clock
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    SimpleDateFormat("HH:mm", Locale.US).format(now),
                    color = dimAccent,
                    fontSize = 84.sp,
                    fontWeight = FontWeight.ExtraLight,
                    letterSpacing = 3.sp
                )
                Text(
                    SimpleDateFormat("ss", Locale.US).format(now),
                    color = dimSub,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Light,
                    modifier = Modifier.padding(bottom = 14.dp)
                )
            }

            Text(
                SimpleDateFormat("EEEE ที่ d MMMM", Locale("th", "TH")).format(now),
                color = dimSub,
                fontSize = 15.sp
            )

            // GPS Weather (Sichon / Current GPS)
            if (homeWeather.isNotEmpty()) {
                Text(
                    homeWeather,
                    color = BkColors.Emerald.copy(alpha = 0.65f),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(10.dp))

            // Compact low-glare status row: Smart Home lights + Charging + Satellites
            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        Icons.Default.Lightbulb,
                        contentDescription = null,
                        tint = if (lightsOn > 0) BkColors.Amber.copy(alpha = 0.72f) else dimSub,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        if (!smartState.configured) "Tuya -" else if (lightsOn == 0) "ไฟปิดหมด" else "ไฟเปิด $lightsOn",
                        color = if (lightsOn > 0) BkColors.Amber.copy(alpha = 0.72f) else dimSub,
                        fontSize = 12.sp
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        Icons.Default.BatteryChargingFull,
                        contentDescription = null,
                        tint = if (telemetry.charging) BkColors.Emerald.copy(alpha = 0.68f) else dimSub,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        "${telemetry.batteryPct}%${if (telemetry.charging) " CHG" else ""}",
                        color = dimSub,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                if (onlineSats > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Default.Sensors, contentDescription = null, tint = dimAccent, modifier = Modifier.size(16.dp))
                        Text("SAT $onlineSats", color = dimAccent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }

            val activeTimers by vm.activeTimers.collectAsState()
            val nextAlarm = remember(settings.alarmsJson) {
                BkTimerAlarmHelper.parseAlarmsJson(settings.alarmsJson).firstOrNull { it.enabled }
            }
            if (activeTimers.isNotEmpty() || nextAlarm != null) {
                val badgeText = when {
                    activeTimers.isNotEmpty() -> {
                        val t = activeTimers.minByOrNull { it.fireAtMs }!!
                        "⏱ ${BkTimerAlarmHelper.formatCountdown(t.remainingSec())} (${t.label})"
                    }
                    nextAlarm != null -> "⏰ ปลุก ${nextAlarm.timeText} (${nextAlarm.label})"
                    else -> ""
                }
                if (badgeText.isNotEmpty()) {
                    Text(
                        badgeText,
                        color = BkColors.Amber.copy(alpha = 0.65f),
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            if (liveSpeaking && transcriptOut.isNotEmpty()) {
                Text(
                    transcriptOut,
                    color = dimAccent,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier.padding(top = 8.dp, start = 12.dp, end = 12.dp)
                )
            }
        }

        // Bottom low-glare controls: quick voice toggle + return to HUD
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .border(1.2.dp, if (isLive) BkColors.Emerald.copy(alpha = 0.7f) else dimSub, CircleShape)
                    .clickable { vm.toggleLiveVoice() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isLive) Icons.Default.Stop else Icons.Default.Mic,
                    contentDescription = "คุยกับ BK",
                    tint = if (isLive) BkColors.Emerald.copy(alpha = 0.8f) else dimSub
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .border(1.dp, dimSub.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                    .clickable { onExit() }
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text("แตะหน้าจอเพื่อกลับ 3D", color = dimSub, fontSize = 12.sp)
            }
        }
    }
}

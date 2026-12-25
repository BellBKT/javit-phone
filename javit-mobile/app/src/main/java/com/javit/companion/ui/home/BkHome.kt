package com.javit.companion.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.javit.companion.launcher.AppEntry
import com.javit.companion.launcher.installedApps
import com.javit.companion.launcher.isDefaultHomeLauncher
import com.javit.companion.launcher.openApp
import com.javit.companion.launcher.openHomeLauncherSettings
import com.javit.companion.launcher.readPhoneTelemetry
import com.javit.companion.ui.avatar3d.AvatarAnimState
import com.javit.companion.ui.avatar3d.FilamentAvatarView
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.BkCyberBackground
import com.javit.companion.ui.theme.BkHoloRing
import com.javit.companion.ui.theme.BkHudCard
import com.javit.companion.ui.theme.BkTelemetryGauge
import com.javit.companion.viewmodel.JavitViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun start(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        // the phone has no app for this shortcut
    }
}

@Composable
fun BkHome(
    vm: JavitViewModel,
    visible: Boolean,
    onSmartHome: () -> Unit,
    onApps: () -> Unit,
    onChat: () -> Unit,
    onSettings: () -> Unit
) {
    val context = LocalContext.current
    val messages by vm.messages.collectAsState()
    val busy by vm.busy.collectAsState()
    val notice by vm.notice.collectAsState()
    val hasKey by vm.hasApiKey.collectAsState()
    val listening by vm.audio.listening.collectAsState()
    val speaking by vm.audio.speaking.collectAsState()
    val partialText by vm.audio.partialText.collectAsState()
    val rmsLevel by vm.audio.rmsLevel.collectAsState()
    val wakeOn by vm.wakeEnabled.collectAsState()
    val wakeStatus by vm.wakeStatusText.collectAsState()
    val wakeCapturing by vm.wakeCapturing.collectAsState()
    val wakeLiveRms by vm.wakeLiveRms.collectAsState()
    val effectiveListening = listening || wakeCapturing
    val effectiveRms = maxOf(rmsLevel, wakeLiveRms)
    val smartState by vm.smartHome.state.collectAsState()
    val favoritePkgs by vm.favoritePackages.collectAsState()
    val reloadKey by vm.modelReloadKey.collectAsState()
    val device by vm.deviceState.collectAsState()
    val boardTalking by vm.mobileTalking.collectAsState()
    val boardSpeaking by vm.mobileSpeaking.collectAsState()

    val now by produceState(Date()) {
        while (true) {
            value = Date()
            delay(1_000)
        }
    }
    val telemetry by produceState(readPhoneTelemetry(context)) {
        while (true) {
            value = readPhoneTelemetry(context)
            delay(5_000)
        }
    }
    val isLauncher by produceState(isDefaultHomeLauncher(context), visible) {
        value = isDefaultHomeLauncher(context)
    }

    // Load pinned favorite app icons off the main thread
    var favoriteApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    LaunchedEffect(favoritePkgs) {
        if (favoritePkgs.isEmpty()) {
            favoriteApps = emptyList()
        } else {
            val all = withContext(Dispatchers.IO) { installedApps(context) }
            val byPkg = all.associateBy { it.component.packageName }
            favoriteApps = favoritePkgs.mapNotNull { byPkg[it] }.take(6)
        }
    }

    var pendingMicAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pendingMicAction?.invoke()
        pendingMicAction = null
    }
    fun requireMic(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) action() else {
            pendingMicAction = action
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val anim = when {
        effectiveListening -> AvatarAnimState.LISTENING
        busy -> AvatarAnimState.THINKING
        speaking -> AvatarAnimState.SPEAKING
        else -> AvatarAnimState.from(device, boardTalking, boardSpeaking)
    }

    val accent = when {
        effectiveListening -> BkColors.Emerald
        busy -> BkColors.Amber
        speaking -> BkColors.Sky
        else -> BkColors.Cyan
    }
    val stateLabel = when {
        effectiveListening -> "LISTENING"
        busy -> "ANALYZING"
        speaking -> "SPEAKING"
        wakeOn -> "FAR-FIELD ARMED"
        else -> "STANDBY"
    }

    var dragAccum by remember { mutableFloatStateOf(0f) }

    BkCyberBackground(
        modifier = Modifier.pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragStart = { dragAccum = 0f },
                onVerticalDrag = { _, dragAmount ->
                    dragAccum += dragAmount
                    if (dragAccum < -110f) {
                        dragAccum = 0f
                        onApps()
                    }
                }
            )
        }
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // ---- 1. Top J.A.R.V.I.S. Telemetry Header (Clock + Live Arc Gauges) ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(accent)
                        )
                        Text(
                            "BK // $stateLabel",
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp
                        )
                    }
                    Text(
                        SimpleDateFormat("HH:mm:ss", Locale.US).format(now),
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Light,
                        letterSpacing = 1.5.sp,
                        color = BkColors.TextPrimary
                    )
                    Text(
                        SimpleDateFormat("EEE d MMM", Locale("th", "TH")).format(now),
                        fontSize = 11.sp,
                        color = BkColors.TextSecondary
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BkTelemetryGauge(
                        label = if (telemetry.charging) "CHG" else "PWR",
                        valueText = "${telemetry.batteryPct}%",
                        fraction = telemetry.batteryPct / 100f,
                        accent = if (telemetry.batteryPct <= 20) BkColors.Crimson else BkColors.Cyan
                    )
                    BkTelemetryGauge(
                        label = "RAM",
                        valueText = String.format(Locale.US, "%.1fG", telemetry.freeRamGb),
                        fraction = (telemetry.freeRamGb / telemetry.totalRamGb).coerceIn(0f, 1f),
                        accent = BkColors.Sky
                    )
                    BkTelemetryGauge(
                        label = "WIFI",
                        valueText = when {
                            !telemetry.wifiConnected -> "OFF"
                            telemetry.wifiPct >= 0 -> "${telemetry.wifiPct}%"
                            else -> "ON"
                        },
                        fraction = when {
                            !telemetry.wifiConnected -> 0.05f
                            telemetry.wifiPct >= 0 -> telemetry.wifiPct / 100f
                            else -> 0.9f
                        },
                        accent = if (telemetry.wifiConnected) BkColors.Emerald else BkColors.Amber
                    )
                }
            }

            // ---- 2. Tactical Status & Action Strip (Wake Toggle + Default Launcher CTA + SmartHome Live) ----
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    HudPill(
                        text = if (wakeOn) "ฟังอัตโนมัติ (เงียบ): เปิด" else "ฟังอัตโนมัติ: ปิด",
                        icon = if (wakeOn) Icons.Default.GraphicEq else Icons.Default.MicOff,
                        accent = if (wakeOn) BkColors.Emerald else BkColors.TextSecondary,
                        active = wakeOn,
                        onClick = { requireMic { vm.setMobileWakeEnabled(!wakeOn) } }
                    )
                }
                if (!isLauncher) {
                    item {
                        HudPill(
                            text = "ตั้ง BK เป็นหน้าโฮมหลัก",
                            icon = Icons.Default.Home,
                            accent = BkColors.Amber,
                            active = true,
                            onClick = { openHomeLauncherSettings(context) }
                        )
                    }
                }
                if (smartState.configured) {
                    val onCount = smartState.devices.count { it.isOn(1) }
                    item {
                        HudPill(
                            text = if (smartState.devices.isEmpty()) "สวิตช์ไฟ Tuya"
                            else "ไฟบ้าน ($onCount/${smartState.devices.size})",
                            icon = Icons.Default.Lightbulb,
                            accent = BkColors.Cyan,
                            active = onCount > 0,
                            onClick = onSmartHome
                        )
                    }
                }
            }

            // ---- 3. Center Iron Man Holographic 3D BK Stage + Live Audio Spectrum ----
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                FilamentAvatarView(
                    targetState = anim,
                    modelReloadKey = reloadKey,
                    active = visible,
                    modifier = Modifier.fillMaxSize()
                )
                BkHoloRing(
                    accent = accent,
                    fast = effectiveListening || busy || speaking,
                    rmsLevel = effectiveRms,
                    waveActive = effectiveListening || speaking || busy || (wakeOn && wakeLiveRms > 0.08f),
                    modifier = Modifier.fillMaxSize()
                )
            }

            // ---- 4. Holographic Live Subtitle HUD ----
            BkHudCard(
                active = effectiveListening || busy || speaking,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (!hasKey) {
                        Button(onClick = onChat) { Text("ใส่ Gemini API Key เพื่อปลุก BK") }
                    } else {
                        val line = when {
                            listening && partialText.isNotEmpty() -> "กำลังฟัง: $partialText"
                            wakeCapturing -> "กำลังรับเสียงพูดระยะไกล..."
                            listening -> "กำลังฟัง... พูดคำสั่งได้เลย"
                            busy -> "กำลังค้นหาและประมวลผล..."
                            notice.isNotEmpty() -> notice
                            wakeOn -> messages.lastOrNull()?.text ?: "พร้อมรับคำสั่ง — พูดคุยได้เลย ($wakeStatus)"
                            else -> messages.lastOrNull()?.text ?: "แตะไมค์ถามอากาศ ราคาน้ำมัน ราคาทอง หรือสั่งไฟบ้าน"
                        }
                        Text(
                            line,
                            color = if (notice.isNotEmpty() && !listening && !busy) BkColors.Amber else BkColors.TextPrimary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // ---- 5. Pinned Favorite Apps Row (Real Launcher Dock, shown when user pins ★ apps) ----
            if (favoriteApps.isNotEmpty()) {
                BkHudCard(modifier = Modifier.fillMaxWidth()) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(favoriteApps, key = { it.component.flattenToString() }) { app ->
                            val bmp = remember(app.component) { app.icon.toBitmap(72, 72).asImageBitmap() }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .width(52.dp)
                                    .clickable { openApp(context, app) }
                            ) {
                                Image(bmp, contentDescription = app.label, modifier = Modifier.size(34.dp))
                                Text(
                                    app.label,
                                    color = BkColors.TextSecondary,
                                    fontSize = 9.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // ---- 6. Holographic Quick Dock + Arc-Reactor Mic Core ----
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    Shortcut(Icons.Default.Call, "โทรศัพท์") { start(context, Intent(Intent.ACTION_DIAL)) }
                    Shortcut(Icons.AutoMirrored.Filled.Message, "ข้อความ") {
                        start(context, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING))
                    }
                    Shortcut(Icons.Default.PhotoCamera, "กล้อง") {
                        start(context, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
                    }
                    Shortcut(Icons.Default.Lightbulb, "สวิตช์ไฟ Tuya", tint = BkColors.Cyan, onClick = onSmartHome)
                    Shortcut(Icons.Default.Apps, "แอปทั้งหมด", onClick = onApps)
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Shortcut(Icons.Default.Keyboard, "พิมพ์", onClick = onChat)
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(accent.copy(alpha = 0.42f), Color.Transparent)
                            )
                        )
                        .border(2.dp, accent.copy(alpha = 0.9f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    FilledIconButton(
                        onClick = { requireMic { vm.talk() } },
                        enabled = hasKey && !busy,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = accent,
                            contentColor = BkColors.Void
                        ),
                        modifier = Modifier.size(58.dp)
                    ) {
                        Icon(
                            if (listening || speaking) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = if (listening || speaking) "หยุด" else "พูดกับ BK",
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                Shortcut(Icons.Default.Settings, "ตั้งค่า", onClick = onSettings)
            }

            // Swipe-up Launcher cue
            Text(
                "⌃ ปัดขึ้นเพื่อเปิดแอปทั้งหมด",
                color = BkColors.TextSecondary.copy(alpha = 0.65f),
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun HudPill(
    text: String,
    icon: ImageVector,
    accent: Color,
    active: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = if (active) accent.copy(alpha = 0.16f) else BkColors.Panel,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, if (active) accent.copy(alpha = 0.72f) else BkColors.Border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Text(
                text,
                color = if (active) accent else BkColors.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun Shortcut(
    icon: ImageVector,
    label: String,
    tint: Color = BkColors.TextPrimary,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, modifier = Modifier.size(46.dp)) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
    }
}

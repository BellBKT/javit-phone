package com.javit.companion.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.javit.companion.ui.avatar3d.AvatarAnimState
import com.javit.companion.ui.avatar3d.FilamentAvatarView
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.BkCyberBackground
import com.javit.companion.ui.theme.BkHoloRing
import com.javit.companion.ui.theme.BkHudCard
import com.javit.companion.viewmodel.JavitViewModel
import kotlinx.coroutines.delay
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
    val wakeOn by vm.wakeEnabled.collectAsState()
    val wakeStatus by vm.wakeStatusText.collectAsState()
    val reloadKey by vm.modelReloadKey.collectAsState()
    val device by vm.deviceState.collectAsState()
    val boardTalking by vm.mobileTalking.collectAsState()
    val boardSpeaking by vm.mobileSpeaking.collectAsState()

    val now by produceState(Date()) {
        while (true) {
            value = Date()
            delay(5_000)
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
        listening -> AvatarAnimState.LISTENING
        busy -> AvatarAnimState.THINKING
        speaking -> AvatarAnimState.SPEAKING
        else -> AvatarAnimState.from(device, boardTalking, boardSpeaking)
    }

    val accent = when {
        listening -> BkColors.Emerald
        busy -> BkColors.Amber
        speaking -> BkColors.Sky
        else -> BkColors.Cyan
    }
    val stateLabel = when {
        listening -> "LISTENING"
        busy -> "THINKING"
        speaking -> "SPEAKING"
        wakeOn -> "WAKE READY"
        else -> "ONLINE"
    }

    BkCyberBackground {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // ---- Top AI HUD Telemetry Strip ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = BkColors.Panel,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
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
                            color = BkColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                }

                // Hands-free Wake Word Toggle Pill (works 100% Phone-Main without ESP32)
                Surface(
                    onClick = { requireMic { vm.setMobileWakeEnabled(!wakeOn) } },
                    color = if (wakeOn) Color(0xCC063B3A) else BkColors.Panel,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(
                        1.dp,
                        if (wakeOn) BkColors.Emerald.copy(alpha = 0.7f) else BkColors.Border
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            if (wakeOn) Icons.Default.GraphicEq else Icons.Default.MicOff,
                            contentDescription = "ปลุกด้วยเสียง",
                            tint = if (wakeOn) BkColors.Emerald else BkColors.TextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            if (wakeOn) "เรียกด้วยเสียง: เปิด" else "เรียกด้วยเสียง: ปิด",
                            color = if (wakeOn) BkColors.Emerald else BkColors.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // ---- Clock & Date HUD ----
            val battery = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    SimpleDateFormat("HH:mm", Locale.US).format(now),
                    fontSize = 46.sp,
                    fontWeight = FontWeight.Light,
                    letterSpacing = 2.sp,
                    color = BkColors.TextPrimary
                )
                Text(
                    SimpleDateFormat("EEEE d MMMM", Locale("th", "TH")).format(now) + "  ·  แบต $battery%",
                    fontSize = 13.sp,
                    color = BkColors.TextSecondary
                )
            }

            // ---- Seamless 3D BK Stage + Holographic HUD Ring ----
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
                    fast = listening || busy || speaking,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // ---- Glassmorphic Live Subtitle / Status HUD Card ----
            BkHudCard(
                active = listening || busy || speaking,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (!hasKey) {
                        Button(onClick = onChat) { Text("ใส่ Gemini API Key เพื่อปลุก BK") }
                    } else {
                        val line = when {
                            listening && partialText.isNotEmpty() -> "กำลังฟัง: $partialText"
                            listening -> "กำลังฟัง... พูดคำสั่งได้เลย"
                            busy -> "กำลังประมวลผล..."
                            notice.isNotEmpty() -> notice
                            wakeOn -> messages.lastOrNull()?.text ?: "พร้อมรับคำสั่ง — พูด \"บีเค\" หรือ \"จาวิส\" ($wakeStatus)"
                            else -> messages.lastOrNull()?.text ?: "แตะไมค์แล้วพูด เช่น \"เปิดหน้าสวิตช์ไฟ Tuya\""
                        }
                        Text(
                            line,
                            color = if (notice.isNotEmpty() && !listening && !busy) BkColors.Amber else BkColors.TextPrimary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // ---- Glassmorphic Shortcut Dock ----
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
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

            // ---- Primary Command Deck (Keyboard · Glowing Mic Orb · Settings) ----
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Shortcut(Icons.Default.Keyboard, "พิมพ์", onClick = onChat)
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(accent.copy(alpha = 0.35f), Color.Transparent)
                            )
                        )
                        .border(2.dp, accent.copy(alpha = 0.85f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    FilledIconButton(
                        onClick = { requireMic { vm.talk() } },
                        enabled = hasKey && !busy,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = accent,
                            contentColor = BkColors.Void
                        ),
                        modifier = Modifier.size(62.dp)
                    ) {
                        Icon(
                            if (listening || speaking) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = if (listening || speaking) "หยุด" else "พูดกับ BK",
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                Shortcut(Icons.Default.Settings, "ตั้งค่า", onClick = onSettings)
            }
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
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(25.dp))
    }
}

package com.javit.companion.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.javit.companion.ui.avatar3d.AvatarAnimState
import com.javit.companion.ui.avatar3d.FilamentAvatarView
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
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.talk()
    }
    val anim = when {
        listening -> AvatarAnimState.LISTENING
        busy -> AvatarAnimState.THINKING
        speaking -> AvatarAnimState.SPEAKING
        else -> AvatarAnimState.from(device, boardTalking, boardSpeaking)
    }
    val dim = Color(0xFF94A3B8)

    Column(
        Modifier.fillMaxSize().background(Color(0xFF0A1424)).safeDrawingPadding().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(SimpleDateFormat("HH:mm", Locale.US).format(now), fontSize = 48.sp, color = Color.White)
        val battery = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        Text(
            SimpleDateFormat("EEEE d MMMM", Locale("th", "TH")).format(now) + " · แบต $battery%",
            fontSize = 14.sp, color = dim
        )
        FilamentAvatarView(
            targetState = anim,
            modelReloadKey = reloadKey,
            active = visible,
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        if (!hasKey) {
            Button(onClick = onChat) { Text("ใส่ API key เพื่อเริ่มคุย") }
        } else {
            val line = when {
                listening -> "กำลังฟัง..."
                busy -> "กำลังคิด..."
                notice.isNotEmpty() -> notice
                else -> messages.lastOrNull()?.text ?: "แตะไมค์แล้วพูดได้เลย เช่น 'เปิดหน้าสวิตช์ไฟ Tuya'"
            }
            Text(
                line, color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center,
                maxLines = 3, overflow = TextOverflow.Ellipsis
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Shortcut(Icons.Default.Call, "โทรศัพท์") { start(context, Intent(Intent.ACTION_DIAL)) }
            Shortcut(Icons.AutoMirrored.Filled.Message, "ข้อความ") {
                start(context, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING))
            }
            Shortcut(Icons.Default.PhotoCamera, "กล้อง") {
                start(context, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            }
            Shortcut(Icons.Default.Lightbulb, "สวิตช์ไฟ Tuya", onSmartHome)
            Shortcut(Icons.Default.Apps, "แอปทั้งหมด", onApps)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Shortcut(Icons.Default.Keyboard, "พิมพ์", onChat)
            FilledIconButton(
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) vm.talk() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
                enabled = hasKey && !busy,
                modifier = Modifier.size(72.dp)
            ) {
                Icon(
                    if (listening || speaking) Icons.Default.Stop else Icons.Default.Mic,
                    contentDescription = if (listening || speaking) "หยุด" else "พูดกับ BK",
                    modifier = Modifier.size(34.dp)
                )
            }
            Shortcut(Icons.Default.Settings, "ตั้งค่า", onSettings)
        }
    }
}

@Composable
private fun Shortcut(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(52.dp)) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(28.dp))
    }
}

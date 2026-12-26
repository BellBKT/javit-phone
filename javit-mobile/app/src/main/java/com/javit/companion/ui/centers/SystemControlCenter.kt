package com.javit.companion.ui.centers

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.javit.companion.core.hardware.BkIrBlaster
import com.javit.companion.data.model.ConnectionStatus
import com.javit.companion.data.model.DeviceState
import com.javit.companion.launcher.isDefaultHomeLauncher
import com.javit.companion.launcher.openBatterySettings
import com.javit.companion.launcher.openHomeLauncherSettings
import com.javit.companion.launcher.openLockScreenWakePermissions
import com.javit.companion.launcher.openWifiSettings
import com.javit.companion.ui.nav.BkScreen
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.BkCyberBackground
import com.javit.companion.ui.theme.BkHudCard
import com.javit.companion.ui.theme.bkThemePalette
import com.javit.companion.viewmodel.JavitViewModel
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Comprehensive Iron Man HUD Control Center mirroring ESP32's full Settings + live Data Log viewer.
 */
@Composable
fun SystemControlCenter(
    status: ConnectionStatus,
    state: DeviceState,
    vm: JavitViewModel
) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val hasApiKey by vm.hasApiKey.collectAsState()
    val savedHost by vm.host.collectAsState()
    val savedKey by vm.secretKey.collectAsState()
    val boards by vm.discovered.collectAsState()
    val scanning by vm.scanning.collectAsState()
    val customModel by vm.usingCustomModel.collectAsState()
    val smartState by vm.smartHome.state.collectAsState()
    val notice by vm.notice.collectAsState()
    val wakeOn by vm.wakeEnabled.collectAsState()
    val wakeStatus by vm.wakeStatusText.collectAsState()
    val liveRms by vm.wakeLiveRms.collectAsState()
    val logs by vm.eventLog.entries.collectAsState()
    val selfTestReport by vm.selfTestReport.collectAsState()
    val selfTesting by vm.selfTesting.collectAsState()

    var geminiKeyInput by remember { mutableStateOf("") }
    var agentNameInput by remember(settings.agentName) { mutableStateOf(settings.agentName) }
    var userNameInput by remember(settings.userName) { mutableStateOf(settings.userName) }
    var weatherCityInput by remember(settings.weatherCity) { mutableStateOf(settings.weatherCity) }
    var tuyaId by remember { mutableStateOf("") }
    var tuyaSecret by remember { mutableStateOf("") }
    var tuyaRegion by remember(smartState.region) { mutableStateOf(smartState.region) }
    var showBoardTools by remember { mutableStateOf(false) }
    var showLogsExpanded by remember { mutableStateOf(true) }
    var copiedBanner by remember { mutableStateOf("") }

    var ipText by remember(savedHost) { mutableStateOf(savedHost) }
    var keyText by remember(savedKey) { mutableStateOf(savedKey) }

    val glbPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importCustomGlb(uri)
    }
    val historyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importHistory(uri)
    }
    val tuyaJsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importTuyaConfig(uri)
    }
    val backupExportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportBackupZip(uri)
    }
    val backupRestorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restoreBackupZip(uri)
    }

    var pendingCamAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val camPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pendingCamAction?.invoke()
        pendingCamAction = null
    }
    fun requireCamera(action: () -> Unit) {
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (ok) action() else {
            pendingCamAction = action
            camPermission.launch(Manifest.permission.CAMERA)
        }
    }

    var pendingMicAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pendingMicAction?.invoke()
        pendingMicAction = null
    }
    fun requireMic(action: () -> Unit) {
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (ok) action() else {
            pendingMicAction = action
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val isLauncher = remember { isDefaultHomeLauncher(context) }

    BkCyberBackground {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // =========================================================================
            // 1. AI BRAIN, MODEL & LIVE INTERNET TOOLS
            // =========================================================================
            BkHudCard(active = hasApiKey, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(Icons.Default.Psychology, "สมอง AI (Gemini) และค้นหาออนไลน์", BkColors.Cyan)
                    Text(
                        if (hasApiKey) "สถานะ API Key: บันทึกใน Android Keystore แล้ว"
                        else "ยังไม่ได้ใส่ Gemini API Key",
                        fontSize = 12.sp,
                        color = if (hasApiKey) BkColors.Emerald else BkColors.Amber
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = geminiKeyInput,
                            onValueChange = { geminiKeyInput = it },
                            label = { Text(if (hasApiKey) "เปลี่ยน Gemini API Key" else "ใส่ Gemini API Key (AIza...)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                vm.setApiKey(geminiKeyInput)
                                geminiKeyInput = ""
                            },
                            enabled = geminiKeyInput.isNotBlank()
                        ) { Text("บันทึก") }
                    }

                    Text("โมเดลเสียงสด Gemini Live (ลำดับเดียวกับบอร์ดหลัก ESP32):", fontSize = 12.sp, color = BkColors.TextSecondary)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            Triple("gemini-4-live", "Gemini 4 Live", "อันดับ 1 แนะนำ • ตอบสด < 1 วิ เสียงธรรมชาติ + เรียก Tool สด"),
                            Triple("gemini-3.8-live", "Gemini 3.8 Live", "รุ่นสำรอง Live ที่เสถียรมาก"),
                            Triple("gemini-3.1-flash-live-preview", "Gemini 3.1 Flash Live", "รุ่นสำรอง Lite เร็วมาก")
                        ).forEach { (id, title, desc) ->
                            val sel = settings.preferredModel == id
                            FilterChip(
                                selected = sel,
                                onClick = { vm.updateSettings { it.copy(preferredModel = id) } },
                                label = {
                                    Column(Modifier.padding(vertical = 2.dp)) {
                                        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                        Text(desc, fontSize = 10.sp, color = BkColors.TextSecondary)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    Text("เปลี่ยนเสียงพูด AI (Gemini 4 Live 24kHz — เลือกได้ 6 เสียง):", fontSize = 12.sp, color = BkColors.TextSecondary)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            Triple("Aoede", "female", "Aoede • หญิง นุ่มนวล ชัดเจน"),
                            Triple("Kore", "female", "Kore • หญิง สุขุม มืออาชีพ"),
                            Triple("Zephyr", "female", "Zephyr • หญิง สดใส ร่าเริง"),
                            Triple("Fenrir", "male", "Fenrir • ชาย สุขุม J.A.R.V.I.S."),
                            Triple("Puck", "male", "Puck • ชาย ร่าเริง ทันสมัย"),
                            Triple("Charon", "male", "Charon • ชาย ทุ้มลึก น่าเชื่อถือ")
                        ).chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                pair.forEach { (voiceId, defaultGender, label) ->
                                    FilterChip(
                                        selected = settings.liveVoiceName == voiceId,
                                        onClick = {
                                            vm.updateSettings {
                                                it.copy(liveVoiceName = voiceId, agentGender = defaultGender)
                                            }
                                        },
                                        label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    Text("คำลงท้าย / เพศของ AI:", fontSize = 12.sp, color = BkColors.TextSecondary)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("male" to "ชาย (ครับ)", "female" to "หญิง (ค่ะ/คะ)", "neutral" to "กลาง").forEach { (gid, glbl) ->
                            FilterChip(
                                selected = settings.agentGender == gid,
                                onClick = { vm.updateSettings { it.copy(agentGender = gid) } },
                                label = { Text(glbl, fontSize = 11.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Text("บุคลิกการตอบของ BK:", fontSize = 12.sp, color = BkColors.TextSecondary)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("jarvis" to "J.A.R.V.I.S.", "friendly" to "เป็นกันเอง", "concise" to "กระชับสั้น").forEach { (id, lbl) ->
                            FilterChip(
                                selected = settings.personaStyle == id,
                                onClick = { vm.updateSettings { it.copy(personaStyle = id) } },
                                label = { Text(lbl, fontSize = 11.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("ค้นหาเว็บสดด้วย Google Search", color = BkColors.TextPrimary, fontSize = 13.sp)
                            Text("ถ้าคีย์ไม่มีโควต้า Search จะสลับไปใช้ Google News + Wikipedia อัตโนมัติ", fontSize = 11.sp, color = BkColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.googleSearchEnabled,
                            onCheckedChange = { on -> vm.updateSettings { it.copy(googleSearchEnabled = on) } }
                        )
                    }

                    OutlinedTextField(
                        value = agentNameInput,
                        onValueChange = { agentNameInput = it },
                        label = { Text("ตั้งชื่อ AI เอง (เช่น BK, จาวิส, ฟรายเดย์)") },
                        placeholder = { Text("BK") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = userNameInput,
                            onValueChange = { userNameInput = it },
                            label = { Text("ชื่อเรียกผู้ใช้") },
                            placeholder = { Text("เช่น พี่เบล") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = weatherCityInput,
                            onValueChange = { weatherCityInput = it },
                            label = { Text("เมืองอากาศสำรอง") },
                            placeholder = { Text("สิชล / นครศรีธรรมราช") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            vm.updateSettings {
                                it.copy(
                                    agentName = agentNameInput.trim().ifBlank { "BK" },
                                    userName = userNameInput.trim(),
                                    weatherCity = weatherCityInput.trim()
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("บันทึกชื่อ AI ชื่อผู้ใช้ และเมืองสำรอง") }

                    Button(
                        onClick = { vm.runSystemSelfTest() },
                        enabled = !selfTesting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (selfTesting) "กำลังทดสอบ AI + อากาศ + น้ำมัน + Tuya..." else "ทดสอบระบบทั้งหมด (Self-Test)")
                    }
                    if (selfTestReport.isNotEmpty()) {
                        Surface(
                            color = Color(0xFF040D1D),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                selfTestReport,
                                color = BkColors.TextPrimary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }

            // =========================================================================
            // 2. FAR-FIELD MIC, HANDS-FREE WAKE, TTS & HYPEROS LOCK-SCREEN WAKE
            // =========================================================================
            BkHudCard(active = wakeOn, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(Icons.Default.GraphicEq, "ไมโครโฟนระยะไกล ปลุกด้วยเสียง และเสียงพูด", BkColors.Emerald)

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("ปลุกประหยัดโควตา (C3 Local Standby Gate)", color = BkColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("ฟังเสียงในเครื่องแบบเงียบ (ไม่มีเสียงตึ๊กๆ) พอพูดค่อยเปิด Gemini 4 Live พร้อมดึงคำแรกไม่ตกหล่น", fontSize = 11.sp, color = BkColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.standbyWakeEnabled,
                            onCheckedChange = { on -> requireMic { vm.setStandbyWakeEnabled(on) } }
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("โบกมือผ่านหัวเครื่องเพื่อปลุก/เงียบเสียง (C6 Proximity)", color = BkColors.TextPrimary, fontSize = 13.sp)
                            Text("โบกมือผ่านเซ็นเซอร์ด้านบนจอเพื่อเปิด/หยุดคุย หรือสั่งเงียบเสียงพูดทันที", fontSize = 11.sp, color = BkColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.proximityWaveEnabled,
                            onCheckedChange = { on -> vm.updateSettings { it.copy(proximityWaveEnabled = on) } }
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("ฟังอัตโนมัติระยะไกล (เงียบ ไม่มีเสียงตึ๊กๆ)", color = BkColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("สถานะ: $wakeStatus", fontSize = 11.sp, color = if (wakeOn) BkColors.Emerald else BkColors.TextSecondary)
                        }
                        Switch(
                            checked = wakeOn,
                            onCheckedChange = { on -> requireMic { vm.setMobileWakeEnabled(on) } }
                        )
                    }

                    // Live Mic VU Meter Bar so user can verify far-field pickup immediately
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("มาตรวัดเสียงไมค์สด (VU Meter)", fontSize = 11.sp, color = BkColors.TextSecondary)
                            Text(
                                if (wakeOn) "${(liveRms * 100).roundToInt()}%" else "เปิดฟังอัตโนมัติเพื่อดูค่าสด",
                                fontSize = 11.sp,
                                color = if (liveRms > 0.12f) BkColors.Emerald else BkColors.TextSecondary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { if (wakeOn) liveRms.coerceIn(0f, 1f) else 0f },
                            color = if (liveRms > 0.2f) BkColors.Emerald else BkColors.Cyan,
                            trackColor = Color(0xFF0E223D),
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                        )
                    }

                    Text("โหมดปลุกด้วยเสียง:", fontSize = 12.sp, color = BkColors.TextSecondary)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.wakeMode == 0,
                            onClick = { vm.updateSettings { it.copy(wakeMode = 0) } },
                            label = { Text("พูดได้เลย (ไวสุด)", fontSize = 11.sp) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = settings.wakeMode == 1,
                            onClick = { vm.updateSettings { it.copy(wakeMode = 1) } },
                            label = { Text("เรียก \"บีเค\" (กันเสียงทีวี)", fontSize = 11.sp) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("ความไวไมค์ระยะไกล", fontSize = 12.sp, color = BkColors.TextPrimary)
                            Text("ระดับ ${settings.micSensitivity}/10", fontSize = 12.sp, color = BkColors.Cyan, fontWeight = FontWeight.Bold)
                        }
                        Slider(
                            value = settings.micSensitivity.toFloat(),
                            onValueChange = { v -> vm.updateSettings { it.copy(micSensitivity = v.roundToInt()) } },
                            valueRange = 1f..10f,
                            steps = 8
                        )
                        Text("ระดับ 8-10 รับเสียงพูดปกติได้ไกล 2-3 เมตร · ระดับ 4-6 เหมาะกับห้องที่มีเสียงรบกวน", fontSize = 10.sp, color = BkColors.TextSecondary)
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("เร่งเสียงอัตโนมัติ (Software AGC +18dB)", color = BkColors.TextPrimary, fontSize = 13.sp)
                            Text("ขยายเสียงพูดจากระยะไกลให้ชัดก่อนส่งให้ AI", fontSize = 11.sp, color = BkColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.micAgcEnabled,
                            onCheckedChange = { on -> vm.updateSettings { it.copy(micAgcEnabled = on) } }
                        )
                    }

                    HorizontalDivider(color = BkColors.Border)

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("อ่านคำตอบออกเสียงอัตโนมัติ (TTS)", color = BkColors.TextPrimary, fontSize = 13.sp)
                        Switch(
                            checked = settings.autoSpeak,
                            onCheckedChange = { on -> vm.updateSettings { it.copy(autoSpeak = on) } }
                        )
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("ความเร็วเสียงพูด: ${String.format(Locale.US, "%.2fx", settings.ttsSpeed)}", fontSize = 12.sp, color = BkColors.TextSecondary)
                        Text("โทนเสียง: ${String.format(Locale.US, "%.2f", settings.ttsPitch)}", fontSize = 12.sp, color = BkColors.TextSecondary)
                    }
                    Slider(
                        value = settings.ttsSpeed,
                        onValueChange = { v -> vm.updateSettings { it.copy(ttsSpeed = v) } },
                        valueRange = 0.7f..1.5f
                    )
                    Slider(
                        value = settings.ttsPitch,
                        onValueChange = { v -> vm.updateSettings { it.copy(ttsPitch = v) } },
                        valueRange = 0.7f..1.3f
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.testTts() }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("ทดสอบเสียงพูด", fontSize = 12.sp)
                        }
                        Button(onClick = { openLockScreenWakePermissions(context) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("สิทธิ์ปลุกจอดับ", fontSize = 12.sp)
                        }
                    }
                    Text(
                        "เคล็ดลับ HyperOS: แตะ \"สิทธิ์ปลุกจอดับ\" แล้วเปิด \"แสดงบนหน้าจอล็อก\" + \"เปิดหน้าต่างใหม่ขณะทำงานเบื้องหลัง\" เพื่อให้ BK เด้งปลุกจอเองตอนจอดับได้ 100%",
                        fontSize = 10.sp,
                        color = BkColors.Amber
                    )
                }
            }

            // =========================================================================
            // 3. DATA LOG & DIAGNOSTICS (`bk_log.jsonl`)
            // =========================================================================
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { showLogsExpanded = !showLogsExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionHeader(Icons.Default.Terminal, "Data Log ระบบ (${logs.size} รายการ)", BkColors.Sky)
                        Icon(
                            if (showLogsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = BkColors.TextSecondary
                        )
                    }
                    Text(
                        "เก็บไฟล์ bk_log.jsonl อัตโนมัติ (หมุนเวียน 256 KB · ไม่เก็บ API Key/Secret)",
                        fontSize = 11.sp,
                        color = BkColors.TextSecondary
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("BK Data Log", vm.eventLog.exportText()))
                                copiedBanner = "คัดลอก Log ${logs.size} บรรทัดแล้ว"
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("คัดลอก Log", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                vm.clearEventLog()
                                copiedBanner = "ล้าง Log แล้ว"
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("ล้าง Log", fontSize = 12.sp)
                        }
                    }
                    if (copiedBanner.isNotEmpty()) {
                        Text(copiedBanner, fontSize = 11.sp, color = BkColors.Emerald)
                    }
                    if (showLogsExpanded) {
                        Surface(
                            color = Color(0xFF040B18),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 210.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                if (logs.isEmpty()) {
                                    Text("ยังไม่มีบันทึกเหตุการณ์", fontSize = 11.sp, color = BkColors.TextSecondary)
                                } else {
                                    logs.takeLast(35).reversed().forEach { entry ->
                                        val c = when {
                                            entry.level == "ERR" -> BkColors.Crimson
                                            entry.level == "WARN" -> BkColors.Amber
                                            entry.tag == "GEMINI" -> BkColors.Cyan
                                            entry.tag == "WEB" -> BkColors.Emerald
                                            entry.tag == "TUYA" -> BkColors.Sky
                                            else -> BkColors.TextSecondary
                                        }
                                        Text(
                                            entry.formatLine(),
                                            color = c,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            lineHeight = 13.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // =========================================================================
            // 4. TUYA SMART HOME (ANDROID KEYSTORE)
            // =========================================================================
            BkHudCard(active = smartState.configured, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(Icons.Default.Lightbulb, "Tuya Smart Home (Android Keystore)", BkColors.Cyan)
                    Text(
                        if (smartState.configured) "เชื่อมต่อแล้ว (${smartState.region.uppercase()} · ID ${smartState.accessIdHint} · ${smartState.devices.size} อุปกรณ์)"
                        else "ยังไม่ได้ตั้งค่า — กรอก Access ID / Secret หรือนำเข้า tuya.json",
                        fontSize = 12.sp,
                        color = if (smartState.configured) BkColors.Emerald else BkColors.TextSecondary
                    )
                    if (smartState.notice.isNotEmpty()) {
                        Text(smartState.notice, fontSize = 12.sp, color = BkColors.Amber)
                    }
                    OutlinedTextField(
                        value = tuyaId,
                        onValueChange = { tuyaId = it },
                        label = { Text("Tuya Access ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tuyaSecret,
                        onValueChange = { tuyaSecret = it },
                        label = { Text("Tuya Access Secret") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("sg", "us", "eu", "in", "cn").forEach { r ->
                            FilterChip(
                                selected = tuyaRegion == r,
                                onClick = { tuyaRegion = r },
                                label = { Text(r.uppercase(), fontSize = 11.sp) }
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                vm.saveTuyaCredentials(tuyaId, tuyaSecret, tuyaRegion)
                                tuyaId = ""
                                tuyaSecret = ""
                            },
                            enabled = tuyaId.isNotBlank() && tuyaSecret.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("บันทึก Tuya") }
                        if (smartState.configured) {
                            OutlinedButton(onClick = { vm.refreshSmartHome() }) { Text("รีเฟรช") }
                            OutlinedButton(onClick = { vm.clearTuyaCredentials() }) { Text("ลบ") }
                        }
                    }
                    OutlinedButton(
                        onClick = { tuyaJsonPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("นำเข้า tuya.json จาก SD บอร์ด")
                    }
                }
            }

            // =========================================================================
            // 5. LAUNCHER, SYSTEM SHORTCUTS, 3D AVATAR & MEMORY
            // =========================================================================
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(Icons.Default.Home, "หน้าโฮมหลัก (Launcher), ระบบเครื่อง และตัวละคร 3D", BkColors.Sky)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("หน้าโฮมหลักของเครื่อง", color = BkColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(
                                if (isLauncher) "BK เป็นหน้าโฮมหลักอยู่ตอนนี้" else "ยังไม่ได้ตั้ง BK เป็นหน้าโฮมหลัก",
                                fontSize = 11.sp,
                                color = if (isLauncher) BkColors.Emerald else BkColors.Amber
                            )
                        }
                        Button(onClick = { openHomeLauncherSettings(context) }) {
                            Text(if (isLauncher) "สลับกลับ" else "ตั้งเลย")
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { openWifiSettings(context) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("ตั้งค่า Wi-Fi", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = { openBatterySettings(context) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("ไม่จำกัดแบต", fontSize = 11.sp)
                        }
                    }

                    HorizontalDivider(color = BkColors.Border)

                    val allAvatars by vm.avatars.collectAsState()
                    val selAvatarId by vm.selectedAvatarId.collectAsState()
                    val curAv = allAvatars.firstOrNull { it.id == selAvatarId }
                    Text(
                        "ตัวละคร 3D (${allAvatars.size} ตัว): ${curAv?.displayName ?: "BK"}",
                        fontSize = 12.sp,
                        color = BkColors.Cyan,
                        fontWeight = FontWeight.SemiBold
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        allAvatars.forEach { av ->
                            val picked = av.id == selAvatarId
                            Row(
                                Modifier.fillMaxWidth().clickable { vm.selectAvatar(av.id) }.padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${if (picked) "▶ " else ""}${av.displayName}",
                                        color = if (picked) BkColors.Emerald else BkColors.TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = if (picked) FontWeight.Bold else FontWeight.Normal
                                    )
                                    Text(av.subtitle, color = BkColors.TextSecondary, fontSize = 10.sp)
                                }
                                if (!av.isBuiltIn) {
                                    IconButton(onClick = { vm.deleteAvatar(av.id) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "ลบโมเดล", tint = BkColors.TextSecondary, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { glbPicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                            Text("+ เพิ่มไฟล์ .glb", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { vm.refreshAvatarCatalog() }, modifier = Modifier.weight(1f)) {
                            Text("รีเฟรชคลัง", fontSize = 12.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { historyPicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                            Text("นำเข้าประวัติแชท", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = { vm.clearLocalHistory() }, modifier = Modifier.weight(1f)) {
                            Text("ล้างประวัติแชท", fontSize = 11.sp)
                        }
                    }
                    if (notice.isNotEmpty()) Text(notice, fontSize = 12.sp, color = BkColors.Amber)
                }
            }

            // =========================================================================
            // 5.5 MULTI-SATELLITE UDP HUB (ESP32-S3 SUPER MINI + ES3C28P SATELLITE)
            // =========================================================================
            val satPeers by vm.satellitePeers.collectAsState()
            val satRunning by vm.satelliteRunning.collectAsState()
            var satKeyInput by remember(settings.satelliteKey) { mutableStateOf(settings.satelliteKey) }
            BkHudCard(active = satRunning && satPeers.any { it.isOnline() }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(Icons.Default.Sensors, "ศูนย์บอร์ดรอง ESP32 (Multi-Satellite UDP 47810)", BkColors.Cyan)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("เปิดรับบอร์ดรอง S3 Super Mini & ES3C28P", color = BkColors.TextPrimary, fontSize = 13.sp)
                            Text(
                                if (satRunning) "กำลังฟัง UDP :47810 • ออนไลน์ ${satPeers.count { it.isOnline() }} บอร์ด"
                                else "ปิดอยู่",
                                fontSize = 11.sp,
                                color = if (satRunning) BkColors.Emerald else BkColors.TextSecondary
                            )
                        }
                        Switch(
                            checked = settings.satelliteHubEnabled,
                            onCheckedChange = { on -> vm.updateSettings { it.copy(satelliteHubEnabled = on) } }
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("ออกเสียงตอบที่ลำโพงมือถือพร้อมบอร์ดรอง", color = BkColors.TextPrimary, fontSize = 12.sp)
                        Switch(
                            checked = settings.satelliteMirrorPhone,
                            onCheckedChange = { on -> vm.updateSettings { it.copy(satelliteMirrorPhone = on) } }
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = satKeyInput,
                            onValueChange = { satKeyInput = it },
                            label = { Text("รหัสลับ Satellite HMAC (เว้นว่างได้)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = { vm.updateSettings { it.copy(satelliteKey = satKeyInput) } }) {
                            Text("บันทึก")
                        }
                    }
                    if (satPeers.isNotEmpty()) {
                        satPeers.forEach { p ->
                            val on = p.isOnline()
                            Text(
                                "${if (on) "🟢" else "⚪"} ${p.label} (${p.ip}) • MIC ${p.micRxPkts} / SPK ${p.spkTxPkts}",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (on) BkColors.Emerald else BkColors.TextSecondary
                            )
                        }
                    } else {
                        Text(
                            "ยังไม่พบบอร์ดรอง — เปิดบอร์ด ESP32-S3 Super Mini หรือ ES3C28P โหมด Satellite ใน Wi-Fi เดียวกัน จะเชื่อมต่ออัตโนมัติ",
                            fontSize = 11.sp,
                            color = BkColors.TextSecondary
                        )
                    }
                }
            }

            // =========================================================================
            // 5.6 HUD THEMES, AMOLED NIGHT STAND, SFX, CAMERA VISION & SENTRY (C1, C6, D7)
            // =========================================================================
            val visionOn by vm.cameraVisionActive.collectAsState()
            val sentryOn by vm.cameraSentryActive.collectAsState()
            val sentryCount by vm.sentryEventCount.collectAsState()
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(Icons.Default.Palette, "ธีม HUD Iron Man · นาฬิกากลางคืน · กล้อง AI (D7, C1, C6)", BkColors.Amber)

                    Text("เลือกธีมสี HUD:", fontSize = 12.sp, color = BkColors.TextSecondary)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("cyan", "mark85", "emerald", "violet").forEach { tid ->
                            val pal = bkThemePalette(tid)
                            FilterChip(
                                selected = settings.hudTheme == tid,
                                onClick = { vm.updateSettings { it.copy(hudTheme = tid) } },
                                label = { Text(pal.labelTh.substringBefore(" "), fontSize = 11.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("เสียงเอฟเฟกต์ Sci-Fi (SFX)", color = BkColors.TextPrimary, fontSize = 13.sp)
                        Switch(
                            checked = settings.sfxEnabled,
                            onCheckedChange = { on -> vm.updateSettings { it.copy(sfxEnabled = on) } }
                        )
                    }

                    Button(
                        onClick = { vm.actionBus.openScreen(BkScreen.NightStand) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.NightlightRound, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("เปิดโหมดนาฬิกาตั้งโต๊ะกลางคืน (AMOLED Night Stand)")
                    }

                    HorizontalDivider(color = BkColors.Border)

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("กล้อง AI สด (Live Camera Vision → Gemini 4 Live)", color = BkColors.TextPrimary, fontSize = 13.sp)
                            Text("ส่งภาพสด 1fps ให้ BK มองเห็นของ/อ่านฉลากขณะคุย", fontSize = 11.sp, color = BkColors.TextSecondary)
                        }
                        Switch(
                            checked = visionOn,
                            onCheckedChange = { requireCamera { requireMic { vm.toggleCameraVision() } } }
                        )
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("โหมดกล้องเฝ้าบ้าน (Sentry Motion Detection)", color = BkColors.TextPrimary, fontSize = 13.sp)
                            Text(
                                if (sentryOn) "กำลังเฝ้าตรวจความเคลื่อนไหว • จับได้แล้ว $sentryCount ครั้ง"
                                else "ปิดอยู่ (บันทึกภาพลง files/sentry/ เมื่อมีคนเดินผ่าน)",
                                fontSize = 11.sp,
                                color = if (sentryOn) BkColors.Crimson else BkColors.TextSecondary
                            )
                        }
                        Switch(
                            checked = sentryOn,
                            onCheckedChange = { on -> requireCamera { vm.setSentryEnabled(on) } }
                        )
                    }
                }
            }

            // =========================================================================
            // 5.7 BUILT-IN XIAOMI 11T PRO IR BLASTER (C2)
            // =========================================================================
            val hasIr = remember { vm.irBlaster.hasIrEmitter() }
            var rawNecInput by remember { mutableStateOf("") }
            BkHudCard(active = hasIr, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(Icons.Default.SettingsRemote, "รีโมตอินฟราเรดในตัวเครื่อง (IR Blaster C2)", BkColors.Cyan)
                    Text(
                        if (hasIr) "พบหลอดส่ง IR Blaster บนหัวเครื่องพร้อมใช้งาน — หันหัวเครื่องไปที่ทีวี/พัดลม/แอร์"
                        else "ไม่พบฮาร์ดแวร์ IR Blaster บนอุปกรณ์นี้",
                        fontSize = 11.sp,
                        color = if (hasIr) BkColors.Emerald else BkColors.Amber
                    )
                    listOf(
                        listOf("tv_samsung_power", "tv_lg_power", "tv_sony_power"),
                        listOf("tv_tcl_power", "fan_hatari_power", "fan_hatari_speed")
                    ).forEach { rowIds ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowIds.forEach { pid ->
                                val preset = BkIrBlaster.PRESETS.firstOrNull { it.id == pid }
                                if (preset != null) {
                                    OutlinedButton(
                                        onClick = { vm.sendIrPreset(preset.id) },
                                        enabled = hasIr,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(preset.labelTh.replace(" เปิด/ปิด", ""), fontSize = 10.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = rawNecInput,
                            onValueChange = { rawNecInput = it },
                            label = { Text("ส่งรหัส NEC Hex เอง (เช่น 0x20DF10EF)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { vm.sendIrRawNec(rawNecInput) },
                            enabled = hasIr && rawNecInput.isNotBlank()
                        ) { Text("ยิง IR") }
                    }
                }
            }

            // =========================================================================
            // 5.8 SMART HOME ROUTINES & DAILY SCHEDULES (D3)
            // =========================================================================
            val routines by vm.routineStore.routines.collectAsState()
            var newRtName by remember { mutableStateOf("") }
            var newRtTarget by remember { mutableStateOf("") }
            var newRtTime by remember { mutableStateOf("") }
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(Icons.Default.AutoAwesome, "Routines & ตั้งเวลาไฟบ้านประจำวัน (D3)", BkColors.Emerald)
                    routines.forEach { rt ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(rt.name, color = BkColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                val sched = rt.scheduleLabel()
                                Text(
                                    if (sched.isNotEmpty()) "⏰ ทุกวัน $sched (${if (rt.scheduleEnabled) "เปิดตั้งเวลา" else "ปิดตั้งเวลา"}) · ${rt.actions.size} ขั้นตอน"
                                    else "คำสั่งมือ/เสียง · ${rt.actions.size} ขั้นตอน",
                                    fontSize = 11.sp,
                                    color = BkColors.TextSecondary
                                )
                            }
                            if (rt.scheduleHour in 0..23) {
                                Switch(
                                    checked = rt.scheduleEnabled,
                                    onCheckedChange = { on -> vm.toggleRoutineSchedule(rt.id, on) }
                                )
                            }
                            TextButton(onClick = { vm.runRoutine(rt.id) }) { Text("รัน") }
                            IconButton(onClick = { vm.deleteRoutine(rt.id) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Delete, contentDescription = "ลบ", tint = BkColors.TextSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = BkColors.Border)
                    OutlinedTextField(
                        value = newRtName,
                        onValueChange = { newRtName = it },
                        label = { Text("ชื่อ Routine ใหม่ (เช่น เปิดไฟหน้าบ้าน)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newRtTarget,
                            onValueChange = { newRtTarget = it },
                            label = { Text("ชื่อไฟ (เว้นว่าง=ปิดไฟทั้งหมด)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = newRtTime,
                            onValueChange = { newRtTime = it },
                            label = { Text("เวลา HH:mm") },
                            placeholder = { Text("18:30") },
                            singleLine = true,
                            modifier = Modifier.width(108.dp)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val parts = newRtTime.trim().split(":")
                                val h = parts.getOrNull(0)?.toIntOrNull() ?: -1
                                val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
                                val act = if (newRtTarget.isBlank()) "tuya_all_on" else "on"
                                vm.addQuickRoutine(newRtName, act, newRtTarget.trim(), h, m)
                                newRtName = ""; newRtTarget = ""; newRtTime = ""
                            },
                            enabled = newRtName.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("เพิ่ม (เปิดไฟ)", fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = {
                                val parts = newRtTime.trim().split(":")
                                val h = parts.getOrNull(0)?.toIntOrNull() ?: -1
                                val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
                                val act = if (newRtTarget.isBlank()) "tuya_all_off" else "off"
                                vm.addQuickRoutine(newRtName, act, newRtTarget.trim(), h, m)
                                newRtName = ""; newRtTarget = ""; newRtTime = ""
                            },
                            enabled = newRtName.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("เพิ่ม (ปิดไฟ)", fontSize = 11.sp) }
                    }
                }
            }

            // =========================================================================
            // 5.9 BK WEB STUDIO (:8080) & FULL BACKUP/RESTORE ZIP (D6, E3)
            // =========================================================================
            val studioRunning by vm.webStudioRunning.collectAsState()
            val studioUrl by vm.webStudioUrl.collectAsState()
            BkHudCard(active = studioRunning, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(Icons.Default.Computer, "BK Web Studio (คุมจากคอม) & Backup ZIP (D6, E3)", BkColors.Sky)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("เปิดเว็บจัดการ BK บน Wi-Fi บ้าน", color = BkColors.TextPrimary, fontSize = 13.sp)
                            Text(
                                if (studioRunning && studioUrl.isNotEmpty()) "เปิดในคอมได้ที่: $studioUrl"
                                else "ปิดอยู่",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (studioRunning) BkColors.Emerald else BkColors.TextSecondary
                            )
                        }
                        Switch(
                            checked = settings.webStudioEnabled,
                            onCheckedChange = { on -> vm.updateSettings { it.copy(webStudioEnabled = on) } }
                        )
                    }
                    if (studioRunning && studioUrl.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("BK Web Studio URL", studioUrl))
                                copiedBanner = "คัดลอกลิงก์ $studioUrl แล้ว"
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("คัดลอกลิงก์ $studioUrl", fontSize = 12.sp)
                        }
                    }

                    HorizontalDivider(color = BkColors.Border)

                    Text("สำรอง/กู้คืนความจำ งาน Routines ชื่อไฟ Tuya และแชท (ไม่รวม API Key):", fontSize = 11.sp, color = BkColors.TextSecondary)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { backupExportPicker.launch("bk-backup-v1.1.0.zip") },
                            modifier = Modifier.weight(1f)
                        ) { Text("สำรอง (.zip)", fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = { backupRestorePicker.launch(arrayOf("application/zip", "*/*")) },
                            modifier = Modifier.weight(1f)
                        ) { Text("กู้คืน (.zip)", fontSize = 12.sp) }
                    }
                }
            }

            // =========================================================================
            // 6. LEGACY ESP32 COMPANION (OPTIONAL PERIPHERAL)
            // =========================================================================
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { showBoardTools = !showBoardTools },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("อุปกรณ์เสริม ESP32 (Companion / บอร์ดเดิม)", fontWeight = FontWeight.SemiBold, color = BkColors.TextPrimary)
                            Text("สถานะ: ${status.labelTh} · บอร์ดเดิม (Legacy Companion)", fontSize = 11.sp, color = BkColors.TextSecondary)
                        }
                        Icon(
                            if (showBoardTools) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = BkColors.TextSecondary
                        )
                    }

                    if (showBoardTools) {
                        Button(onClick = { vm.scanBoards() }, enabled = !scanning, modifier = Modifier.fillMaxWidth()) {
                            Text(if (scanning) "กำลังค้นหาบอร์ด JAVIT ใน Wi-Fi..." else "ค้นหาบอร์ด JAVIT อัตโนมัติ")
                        }
                        boards.forEach { b ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    ipText = b.ip
                                    vm.connectTo(b.ip, keyText)
                                }.padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${b.name} (${b.ip})", color = BkColors.TextPrimary)
                                Text("v${b.firmware}", color = BkColors.TextSecondary, fontSize = 12.sp)
                            }
                        }
                        OutlinedTextField(
                            value = ipText, onValueChange = { ipText = it },
                            label = { Text("IP บอร์ดหลัก (หรือ javit.local)") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true
                        )
                        OutlinedTextField(
                            value = keyText, onValueChange = { keyText = it },
                            label = { Text("รหัสลับบอร์ด (เว้นว่างได้)") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { vm.connectTo(ipText, keyText) }, modifier = Modifier.weight(1f)) { Text("เชื่อมต่อ") }
                            OutlinedButton(onClick = { vm.disconnect() }, modifier = Modifier.weight(1f)) { Text("ตัดการเชื่อมต่อ") }
                        }
                        Text("Wi-Fi บอร์ด: ${state.rssi} dBm · Satellite: ${if (state.satelliteConnected) "เชื่อมอยู่" else "ไม่เชื่อม"}", fontSize = 12.sp, color = BkColors.TextSecondary)
                        LegacyEsp32Controls(status, state, vm)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(title, fontWeight = FontWeight.Bold, color = tint, fontSize = 14.sp)
    }
}

@Composable
private fun LegacyEsp32Controls(status: ConnectionStatus, state: DeviceState, vm: JavitViewModel) {
    val context = LocalContext.current
    val enabled = status == ConnectionStatus.CONNECTED
    val mobileMode by vm.mobileVoiceActive.collectAsState()
    val talking by vm.mobileTalking.collectAsState()
    val speaking by vm.mobileSpeaking.collectAsState()
    val txPkts by vm.micTxPackets.collectAsState()
    val rxPkts by vm.spkRxPackets.collectAsState()
    var sliderVol by remember(state.volume) { mutableFloatStateOf(state.volume.toFloat()) }
    var hasMicPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMicPerm = granted
        if (granted) vm.setMobileAudioMode(true)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(color = BkColors.Border)
        Text("ควบคุมบอร์ด ES3C28P เดิม", fontWeight = FontWeight.Medium, fontSize = 13.sp, color = BkColors.TextPrimary)
        Text("สถานะบอร์ด: ${state.avatarLabelTh()} • อารมณ์: ${state.emotionLabelTh()}", color = BkColors.TextSecondary, fontSize = 12.sp)
        Text("ระดับเสียงบอร์ด: ${sliderVol.toInt()}%", fontSize = 12.sp, color = BkColors.TextSecondary)
        Slider(
            value = sliderVol,
            onValueChange = { sliderVol = it },
            onValueChangeFinished = { vm.setVolume(sliderVol.toInt()) },
            valueRange = 0f..100f,
            enabled = enabled
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.wake() }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("ปลุก") }
            OutlinedButton(onClick = { vm.sleep() }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("พักจอ") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.interrupt() }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("หยุดเสียง") }
            OutlinedButton(onClick = { vm.toggleMic() }, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text(if (state.muted) "เปิดไมค์บอร์ด" else "ปิดไมค์บอร์ด")
            }
        }
        FilterChip(
            selected = mobileMode,
            onClick = {
                if (mobileMode) vm.setMobileAudioMode(false)
                else if (hasMicPerm) vm.setMobileAudioMode(true)
                else permLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            enabled = enabled,
            label = { Text(if (mobileMode) "เสียงผ่านมือถือ: เปิด" else "เสียงผ่านมือถือ: ปิด", fontSize = 12.sp) }
        )
        if (mobileMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(116.dp)
                    .clip(CircleShape)
                    .background(if (talking) Color(0xFF22C55E) else if (speaking) Color(0xFFA855F7) else Color(0xFF0284C7))
                    .pointerInput(mobileMode) {
                        detectTapGestures(onPress = {
                            vm.startMobileTalk()
                            tryAwaitRelease()
                            vm.stopMobileTalk()
                        })
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when {
                        talking -> "กำลังฟัง..."
                        speaking -> "AI กำลังตอบ\n(กดพูดแทรก)"
                        else -> "กดค้างพูด"
                    },
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("UDP เสียง: MIC $txPkts / SPK $rxPkts", fontSize = 11.sp, color = BkColors.TextSecondary)
                Text("เจ้าของเสียง: ${state.audioOwner}", fontSize = 11.sp, color = BkColors.TextSecondary)
            }
        }
    }
}

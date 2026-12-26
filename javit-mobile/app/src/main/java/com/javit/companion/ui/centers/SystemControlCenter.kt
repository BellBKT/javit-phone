package com.javit.companion.ui.centers

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.javit.companion.core.flasher.BkEspFlasher
import com.javit.companion.core.hardware.BkIrBlaster
import com.javit.companion.core.hardware.BkIrStore
import com.javit.companion.core.hardware.CustomIrButton
import com.javit.companion.data.model.ConnectionStatus
import com.javit.companion.data.model.DeviceState
import com.javit.companion.data.model.DiscoveredBoard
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

private enum class SettingsPage(
    val titleTh: String,
    val icon: ImageVector
) {
    HUB("ตั้งค่าระบบ BK", Icons.Default.Settings),
    AI_BRAIN("สมอง AI · ชื่อ · เสียงพูด", Icons.Default.Psychology),
    VOICE_WAKE("ไมค์ระยะไกล · ปลุกด้วยเสียง", Icons.Default.GraphicEq),
    AVATAR_3D("ตัวละคร 3D · แชท · Launcher", Icons.Default.SmartToy),
    HUD_CAMERA("ธีม HUD · นาฬิกา · กล้อง AI", Icons.Default.Palette),
    TUYA("Tuya Smart Home (ไฟบ้าน)", Icons.Default.Lightbulb),
    ROUTINES("Routines · ตั้งเวลาอัตโนมัติ", Icons.Default.AutoAwesome),
    IR_BLASTER("รีโมตอินฟราเรด · สร้างรีโมตเอง", Icons.Default.SettingsRemote),
    SATELLITE("บอร์ดรอง ESP32 · บอร์ดเดิม", Icons.Default.Sensors),
    ESP_FLASHER("แฟลชเฟิร์มแวร์ ESP32 (USB / Wi-Fi)", Icons.Default.SystemUpdate),
    WEB_BACKUP("Web Studio · สำรองข้อมูล ZIP", Icons.Default.Computer),
    DATA_LOG("Data Log ระบบ (bk_log.jsonl)", Icons.Default.Terminal)
}

/**
 * Modular Iron Man HUD Control Center split into a crisp Settings Hub + 10 Dedicated Sub-Pages.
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
    val smartState by vm.smartHome.state.collectAsState()
    val notice by vm.notice.collectAsState()
    val wakeOn by vm.wakeEnabled.collectAsState()
    val wakeStatus by vm.wakeStatusText.collectAsState()
    val liveRms by vm.wakeLiveRms.collectAsState()
    val logs by vm.eventLog.entries.collectAsState()
    val selfTestReport by vm.selfTestReport.collectAsState()
    val selfTesting by vm.selfTesting.collectAsState()
    val allAvatars by vm.avatars.collectAsState()
    val selAvatarId by vm.selectedAvatarId.collectAsState()
    val satPeers by vm.satellitePeers.collectAsState()
    val satRunning by vm.satelliteRunning.collectAsState()
    val visionOn by vm.cameraVisionActive.collectAsState()
    val sentryOn by vm.cameraSentryActive.collectAsState()
    val sentryCount by vm.sentryEventCount.collectAsState()
    val routines by vm.routineStore.routines.collectAsState()
    val studioRunning by vm.webStudioRunning.collectAsState()
    val studioUrl by vm.webStudioUrl.collectAsState()
    val customRemotes by vm.irStore.remotes.collectAsState()
    val usbBoards by vm.usbBoards.collectAsState()
    val hasIr = remember { vm.irBlaster.hasIrEmitter() }
    val isLauncher = remember { isDefaultHomeLauncher(context) }

    var activePage by remember { mutableStateOf(SettingsPage.HUB) }

    // Hardware/gesture Back inside any Settings sub-page returns cleanly to the Settings Hub
    BackHandler(enabled = activePage != SettingsPage.HUB) {
        activePage = SettingsPage.HUB
    }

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

    BkCyberBackground {
        if (activePage == SettingsPage.HUB) {
            val curAv = allAvatars.firstOrNull { it.id == selAvatarId }
            val onlineSats = satPeers.count { it.isOnline() }
            val pal = bkThemePalette(settings.hudTheme)
            val errCount = logs.count { it.level == "ERR" }

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "เลือกหมวดตั้งค่า (แตะเพื่อเปิดหน้าแยก)",
                    color = BkColors.TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                SettingsHubRow(
                    icon = SettingsPage.AI_BRAIN.icon,
                    tint = BkColors.Cyan,
                    title = SettingsPage.AI_BRAIN.titleTh,
                    subtitle = "${settings.agentName} · ${settings.liveVoiceName} · " +
                        if (hasApiKey) "API Key พร้อม" else "ยังไม่ใส่ API Key",
                    active = hasApiKey,
                    onClick = { activePage = SettingsPage.AI_BRAIN }
                )

                SettingsHubRow(
                    icon = SettingsPage.VOICE_WAKE.icon,
                    tint = BkColors.Emerald,
                    title = SettingsPage.VOICE_WAKE.titleTh,
                    subtitle = buildString {
                        append(if (wakeOn) "ฟังอัตโนมัติ: เปิด" else "ฟังอัตโนมัติ: ปิด")
                        if (settings.standbyWakeEnabled) append(" · ประหยัดโควตา C3")
                        if (settings.proximityWaveEnabled) append(" · โบกมือ C6")
                    },
                    active = wakeOn || settings.standbyWakeEnabled,
                    onClick = { activePage = SettingsPage.VOICE_WAKE }
                )

                SettingsHubRow(
                    icon = SettingsPage.AVATAR_3D.icon,
                    tint = BkColors.Sky,
                    title = SettingsPage.AVATAR_3D.titleTh,
                    subtitle = "หุ่น: ${curAv?.displayName ?: "BK"} (${allAvatars.size} ตัว) · " +
                        if (isLauncher) "เป็นหน้าโฮมหลัก" else "ยังไม่ตั้ง Launcher",
                    active = true,
                    onClick = { activePage = SettingsPage.AVATAR_3D }
                )

                SettingsHubRow(
                    icon = SettingsPage.HUD_CAMERA.icon,
                    tint = BkColors.Amber,
                    title = SettingsPage.HUD_CAMERA.titleTh,
                    subtitle = "ธีม ${pal.labelTh.substringBefore(" ")} · " +
                        when {
                            visionOn -> "กล้อง AI สดเปิดอยู่"
                            sentryOn -> "เฝ้าบ้านจับได้ $sentryCount ครั้ง"
                            else -> "นาฬิกา AMOLED · กล้อง AI"
                        },
                    active = visionOn || sentryOn,
                    onClick = { activePage = SettingsPage.HUD_CAMERA }
                )

                SettingsHubRow(
                    icon = SettingsPage.TUYA.icon,
                    tint = BkColors.Cyan,
                    title = SettingsPage.TUYA.titleTh,
                    subtitle = if (smartState.configured)
                        "เชื่อมแล้ว (${smartState.region.uppercase()}) · ${smartState.devices.size} อุปกรณ์"
                    else "ยังไม่ได้ตั้งค่า Access ID / Secret",
                    active = smartState.configured,
                    onClick = { activePage = SettingsPage.TUYA }
                )

                SettingsHubRow(
                    icon = SettingsPage.ROUTINES.icon,
                    tint = BkColors.Emerald,
                    title = SettingsPage.ROUTINES.titleTh,
                    subtitle = "${routines.size} รายการ · เปิดตั้งเวลา ${routines.count { it.scheduleEnabled }} งาน",
                    active = routines.any { it.scheduleEnabled },
                    onClick = { activePage = SettingsPage.ROUTINES }
                )

                SettingsHubRow(
                    icon = SettingsPage.IR_BLASTER.icon,
                    tint = BkColors.Cyan,
                    title = SettingsPage.IR_BLASTER.titleTh,
                    subtitle = if (hasIr) "รีโมตของฉัน ${customRemotes.size} ชุด · สแกนหารหัสยี่ห้อทั่วไป" else "อุปกรณ์นี้ไม่มีหลอด IR",
                    active = hasIr,
                    onClick = { activePage = SettingsPage.IR_BLASTER }
                )

                SettingsHubRow(
                    icon = SettingsPage.SATELLITE.icon,
                    tint = BkColors.Cyan,
                    title = SettingsPage.SATELLITE.titleTh,
                    subtitle = if (satRunning) "UDP :47810 เปิด · ออนไลน์ $onlineSats บอร์ด"
                    else "ปิดอยู่ · อุปกรณ์เสริม: ${status.labelTh}",
                    active = satRunning && onlineSats > 0,
                    onClick = { activePage = SettingsPage.SATELLITE }
                )

                SettingsHubRow(
                    icon = SettingsPage.ESP_FLASHER.icon,
                    tint = BkColors.Emerald,
                    title = SettingsPage.ESP_FLASHER.titleTh,
                    subtitle = if (usbBoards.isNotEmpty()) "พบ USB-OTG ${usbBoards.size} บอร์ด · พร้อมแฟลช"
                    else "แฟลช ES3C28P Satellite & S3 Super Mini ผ่านมือถือ",
                    active = usbBoards.isNotEmpty(),
                    onClick = {
                        vm.refreshUsbBoards()
                        activePage = SettingsPage.ESP_FLASHER
                    }
                )

                SettingsHubRow(
                    icon = SettingsPage.WEB_BACKUP.icon,
                    tint = BkColors.Sky,
                    title = SettingsPage.WEB_BACKUP.titleTh,
                    subtitle = if (studioRunning && studioUrl.isNotEmpty()) studioUrl
                    else "ปิดอยู่ · สำรอง/กู้คืนไฟล์ .zip",
                    active = studioRunning,
                    onClick = { activePage = SettingsPage.WEB_BACKUP }
                )

                SettingsHubRow(
                    icon = SettingsPage.DATA_LOG.icon,
                    tint = if (errCount > 0) BkColors.Amber else BkColors.Sky,
                    title = SettingsPage.DATA_LOG.titleTh,
                    subtitle = "${logs.size} บรรทัด" + if (errCount > 0) " · พบ ERR $errCount" else " · ปกติ",
                    active = false,
                    onClick = { activePage = SettingsPage.DATA_LOG }
                )

                if (notice.isNotEmpty()) {
                    Text(notice, fontSize = 12.sp, color = BkColors.Amber, modifier = Modifier.padding(4.dp))
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                // Dedicated Sub-Page Header Bar with clear Back button to Settings Hub
                Surface(color = Color(0xFF06152B), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { activePage = SettingsPage.HUB }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "กลับเมนูตั้งค่า",
                            tint = BkColors.Cyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Icon(activePage.icon, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(18.dp))
                        Column(Modifier.weight(1f)) {
                            Text(activePage.titleTh, color = BkColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("แตะแถบนี้หรือกดย้อนกลับ เพื่อกลับหน้ารวมเมนูตั้งค่า", color = BkColors.TextSecondary, fontSize = 10.sp)
                        }
                    }
                }
                HorizontalDivider(color = BkColors.Border)

                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (activePage) {
                        SettingsPage.AI_BRAIN -> AiBrainSettingsPage(
                            vm = vm,
                            hasApiKey = hasApiKey,
                            selfTestReport = selfTestReport,
                            selfTesting = selfTesting
                        )
                        SettingsPage.VOICE_WAKE -> VoiceWakeSettingsPage(
                            vm = vm,
                            context = context,
                            wakeOn = wakeOn,
                            wakeStatus = wakeStatus,
                            liveRms = liveRms,
                            requireMic = ::requireMic
                        )
                        SettingsPage.AVATAR_3D -> AvatarLauncherSettingsPage(
                            vm = vm,
                            context = context,
                            isLauncher = isLauncher,
                            notice = notice,
                            onPickGlb = { glbPicker.launch(arrayOf("*/*")) },
                            onPickHistory = { historyPicker.launch(arrayOf("*/*")) }
                        )
                        SettingsPage.HUD_CAMERA -> HudCameraSettingsPage(
                            vm = vm,
                            visionOn = visionOn,
                            sentryOn = sentryOn,
                            sentryCount = sentryCount,
                            requireCamera = ::requireCamera,
                            requireMic = ::requireMic
                        )
                        SettingsPage.TUYA -> TuyaSettingsPage(
                            vm = vm,
                            onPickTuyaJson = { tuyaJsonPicker.launch(arrayOf("*/*")) }
                        )
                        SettingsPage.ROUTINES -> RoutinesSettingsPage(vm = vm)
                        SettingsPage.IR_BLASTER -> IrBlasterSettingsPage(vm = vm, hasIr = hasIr)
                        SettingsPage.SATELLITE -> SatelliteEsp32SettingsPage(
                            vm = vm,
                            status = status,
                            state = state,
                            savedHost = savedHost,
                            savedKey = savedKey,
                            boards = boards,
                            scanning = scanning
                        )
                        SettingsPage.ESP_FLASHER -> EspFlasherSettingsPage(vm = vm)
                        SettingsPage.WEB_BACKUP -> WebBackupSettingsPage(
                            vm = vm,
                            context = context,
                            studioRunning = studioRunning,
                            studioUrl = studioUrl,
                            onExportZip = { backupExportPicker.launch("bk-backup-v1.3.0.zip") },
                            onRestoreZip = { backupRestorePicker.launch(arrayOf("application/zip", "*/*")) }
                        )
                        SettingsPage.DATA_LOG -> DataLogSettingsPage(vm = vm, context = context)
                        SettingsPage.HUB -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsHubRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    active: Boolean,
    onClick: () -> Unit
) {
    BkHudCard(active = active, modifier = Modifier.fillMaxWidth().clickable { onClick() }) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = BkColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(subtitle, color = if (active) tint else BkColors.TextSecondary, fontSize = 11.sp, maxLines = 1)
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = BkColors.TextSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

// =========================================================================
// PAGE 1: AI BRAIN, MODEL, NAME, 6 VOICES & SELF-TEST
// =========================================================================
@Composable
private fun AiBrainSettingsPage(
    vm: JavitViewModel,
    hasApiKey: Boolean,
    selfTestReport: String,
    selfTesting: Boolean
) {
    val settings by vm.settings.collectAsState()
    var geminiKeyInput by remember { mutableStateOf("") }
    var agentNameInput by remember(settings.agentName) { mutableStateOf(settings.agentName) }
    var userNameInput by remember(settings.userName) { mutableStateOf(settings.userName) }
    var weatherCityInput by remember(settings.weatherCity) { mutableStateOf(settings.weatherCity) }

    BkHudCard(active = hasApiKey, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Key, "Gemini API Key & โมเดลเสียงสด", BkColors.Cyan)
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
                    FilterChip(
                        selected = settings.preferredModel == id,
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
        }
    }

    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.RecordVoiceOver, "เปลี่ยนเสียงพูด · เพศ · บุคลิก AI", BkColors.Cyan)
            Text("เสียงพูด Gemini Live 24kHz (เลือกได้ 6 เสียง):", fontSize = 12.sp, color = BkColors.TextSecondary)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    Triple("Aoede", "female", "Aoede • หญิง นุ่มนวล"),
                    Triple("Kore", "female", "Kore • หญิง สุขุม"),
                    Triple("Zephyr", "female", "Zephyr • หญิง สดใส"),
                    Triple("Fenrir", "male", "Fenrir • ชาย J.A.R.V.I.S."),
                    Triple("Puck", "male", "Puck • ชาย ร่าเริง"),
                    Triple("Charon", "male", "Charon • ชาย ทุ้มลึก")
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

            Text("บุคลิกการตอบ:", fontSize = 12.sp, color = BkColors.TextSecondary)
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
                    Text("ถ้าคีย์ไม่มีโควต้า Search จะสลับไป Google News + Wikipedia อัตโนมัติ", fontSize = 11.sp, color = BkColors.TextSecondary)
                }
                Switch(
                    checked = settings.googleSearchEnabled,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(googleSearchEnabled = on) } }
                )
            }
        }
    }

    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Badge, "ตั้งชื่อ AI · ชื่อผู้ใช้ · ทดสอบระบบ", BkColors.Emerald)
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
}

// =========================================================================
// PAGE 2: FAR-FIELD MIC, HANDS-FREE WAKE, TTS & HYPEROS LOCK-SCREEN WAKE
// =========================================================================
@Composable
private fun VoiceWakeSettingsPage(
    vm: JavitViewModel,
    context: Context,
    wakeOn: Boolean,
    wakeStatus: String,
    liveRms: Float,
    requireMic: (() -> Unit) -> Unit
) {
    val settings by vm.settings.collectAsState()
    BkHudCard(active = wakeOn, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.GraphicEq, "ไมโครโฟนระยะไกล & การปลุกด้วยเสียง", BkColors.Emerald)

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("ปลุกประหยัดโควตา (C3 Local Standby Gate)", color = BkColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("ฟังเสียงในเครื่องแบบเงียบ พอพูดค่อยเปิด Gemini Live พร้อมดึงคำแรกไม่ตกหล่น", fontSize = 11.sp, color = BkColors.TextSecondary)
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
                    label = { Text("เรียก \"${settings.agentName}\" (กันเสียงทีวี)", fontSize = 11.sp) },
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
        }
    }

    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.AutoMirrored.Filled.VolumeUp, "เสียงอ่าน (TTS) & สิทธิ์ปลุกจอดับ HyperOS", BkColors.Cyan)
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
                "เคล็ดลับ HyperOS: แตะ \"สิทธิ์ปลุกจอดับ\" แล้วเปิด \"แสดงบนหน้าจอล็อก\" + \"เปิดหน้าต่างใหม่ขณะทำงานเบื้องหลัง\"",
                fontSize = 10.sp,
                color = BkColors.Amber
            )
        }
    }
}

// =========================================================================
// PAGE 3: 3D AVATAR GALLERY, LAUNCHER, SYSTEM SHORTCUTS & CHAT HISTORY
// =========================================================================
@Composable
private fun AvatarLauncherSettingsPage(
    vm: JavitViewModel,
    context: Context,
    isLauncher: Boolean,
    notice: String,
    onPickGlb: () -> Unit,
    onPickHistory: () -> Unit
) {
    val allAvatars by vm.avatars.collectAsState()
    val selAvatarId by vm.selectedAvatarId.collectAsState()
    val tuning by vm.selectedAvatarTuning.collectAsState()
    val curAv = allAvatars.firstOrNull { it.id == selAvatarId }

    BkHudCard(active = true, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.SmartToy, "คลังตัวละคร 3D (${allAvatars.size} ตัว)", BkColors.Cyan)
            Text(
                "กำลังใช้งาน: ${curAv?.displayName ?: "BK"}",
                fontSize = 12.sp,
                color = BkColors.Emerald,
                fontWeight = FontWeight.SemiBold
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                allAvatars.forEach { av ->
                    val picked = av.id == selAvatarId
                    Surface(
                        color = if (picked) BkColors.Cyan.copy(alpha = 0.14f) else Color(0xFF07162E),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().clickable { vm.selectAvatar(av.id) }
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${if (picked) "▶ " else ""}${av.displayName}",
                                    color = if (picked) BkColors.Emerald else BkColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium
                                )
                                Text(av.subtitle, color = BkColors.TextSecondary, fontSize = 11.sp)
                            }
                            if (!av.isBuiltIn) {
                                IconButton(onClick = { vm.deleteAvatar(av.id) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Delete, contentDescription = "ลบโมเดล", tint = BkColors.TextSecondary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = BkColors.Border)
            Text("ปรับแต่งตัวหุ่นที่เลือก (จำค่าแยกแต่ละตัว):", fontSize = 12.sp, color = BkColors.TextSecondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("ขนาด: ${(tuning.scaleMultiplier * 100).roundToInt()}%", fontSize = 11.sp, color = BkColors.TextPrimary)
                Text("ความสูง: ${String.format(Locale.US, "%+.2f", tuning.yOffset)}", fontSize = 11.sp, color = BkColors.TextPrimary)
                Text("มุมหัน: ${tuning.yawDeg.roundToInt()}°", fontSize = 11.sp, color = BkColors.Cyan)
            }
            Slider(
                value = tuning.scaleMultiplier,
                onValueChange = { s -> vm.updateAvatarTuning { it.copy(scaleMultiplier = s) } },
                valueRange = 0.50f..1.80f
            )
            Slider(
                value = tuning.yOffset,
                onValueChange = { y -> vm.updateAvatarTuning { it.copy(yOffset = y) } },
                valueRange = -0.75f..0.75f
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.updateAvatarTuning { it.copy(yawDeg = (it.yawDeg + 90f) % 360f) } },
                    modifier = Modifier.weight(1f)
                ) { Text("หมุน 90°", fontSize = 12.sp) }
                OutlinedButton(
                    onClick = { vm.resetAvatarTuning() },
                    modifier = Modifier.weight(1f)
                ) { Text("รีเซ็ตพอดีจอ", fontSize = 12.sp) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPickGlb, modifier = Modifier.weight(1f)) {
                    Text("+ เพิ่มไฟล์ .glb", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { vm.refreshAvatarCatalog() }, modifier = Modifier.weight(1f)) {
                    Text("รีเฟรชคลัง", fontSize = 12.sp)
                }
            }
            if (notice.isNotEmpty()) Text(notice, fontSize = 12.sp, color = BkColors.Amber)
        }
    }

    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Home, "หน้าโฮมหลัก (Launcher), ระบบเครื่อง & แชท", BkColors.Sky)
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickHistory, modifier = Modifier.weight(1f)) {
                    Text("นำเข้าประวัติแชท", fontSize = 11.sp)
                }
                OutlinedButton(onClick = { vm.clearLocalHistory() }, modifier = Modifier.weight(1f)) {
                    Text("ล้างประวัติแชท", fontSize = 11.sp)
                }
            }
        }
    }
}

// =========================================================================
// PAGE 4: HUD THEMES, AMOLED NIGHT STAND, SFX, CAMERA VISION & SENTRY
// =========================================================================
@Composable
private fun HudCameraSettingsPage(
    vm: JavitViewModel,
    visionOn: Boolean,
    sentryOn: Boolean,
    sentryCount: Int,
    requireCamera: (() -> Unit) -> Unit,
    requireMic: (() -> Unit) -> Unit
) {
    val settings by vm.settings.collectAsState()
    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Palette, "ธีม HUD Iron Man · นาฬิกากลางคืน · เสียง SFX", BkColors.Amber)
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
        }
    }

    BkHudCard(active = visionOn || sentryOn, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Videocam, "กล้อง AI สด & กล้องเฝ้าบ้าน (C1, C6)", BkColors.Cyan)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("กล้อง AI สด (Live Camera Vision → Gemini Live)", color = BkColors.TextPrimary, fontSize = 13.sp)
                    Text("ส่งภาพสด 1fps ให้ AI มองเห็นของ/อ่านฉลากขณะคุย", fontSize = 11.sp, color = BkColors.TextSecondary)
                }
                Switch(
                    checked = visionOn,
                    onCheckedChange = { requireCamera { requireMic { vm.toggleCameraVision() } } }
                )
            }
            HorizontalDivider(color = BkColors.Border)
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
}

// =========================================================================
// PAGE 5: TUYA SMART HOME (ANDROID KEYSTORE)
// =========================================================================
@Composable
private fun TuyaSettingsPage(
    vm: JavitViewModel,
    onPickTuyaJson: () -> Unit
) {
    val smartState by vm.smartHome.state.collectAsState()
    var tuyaId by remember { mutableStateOf("") }
    var tuyaSecret by remember { mutableStateOf("") }
    var tuyaRegion by remember(smartState.region) { mutableStateOf(smartState.region) }

    BkHudCard(active = smartState.configured, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            OutlinedButton(onClick = onPickTuyaJson, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("นำเข้า tuya.json จาก SD บอร์ด")
            }
        }
    }
}

// =========================================================================
// PAGE 6: SMART HOME ROUTINES & DAILY SCHEDULES
// =========================================================================
@Composable
private fun RoutinesSettingsPage(vm: JavitViewModel) {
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
                    label = { Text("ชื่อไฟ (เว้นว่าง=ทั้งหมด)") },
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
}

// =========================================================================
// PAGE 7: PRO CUSTOM IR REMOTE STUDIO + GENERIC AUTO-SCAN FINDER (C2 PRO)
// =========================================================================
@Composable
private fun IrBlasterSettingsPage(vm: JavitViewModel, hasIr: Boolean) {
    val remotes by vm.irStore.remotes.collectAsState()
    val notice by vm.notice.collectAsState()
    var irTab by remember { mutableIntStateOf(0) } // 0=My Remotes, 1=Auto-Scan Generic, 2=Guide
    var selectedRemoteId by remember(remotes) { mutableStateOf(remotes.firstOrNull()?.id ?: "") }
    val selectedRemote = remotes.firstOrNull { it.id == selectedRemoteId } ?: remotes.firstOrNull()

    // Add Remote inline state
    var newRemoteName by remember { mutableStateOf("") }
    var newRemoteCat by remember { mutableStateOf("fan") }

    // Add Button inline state
    var showAddBtn by remember { mutableStateOf(false) }
    var btnName by remember { mutableStateOf("") }
    var btnProto by remember { mutableStateOf("nec") }
    var btnPayload by remember { mutableStateOf("") }
    var btnFreq by remember { mutableStateOf("38000") }

    // Auto-Scan Finder state
    var scanCat by remember { mutableStateOf("fan") }
    val scanPool = remember(scanCat) { BkIrStore.GENERIC_SCAN_BANK.filter { it.category == scanCat } }
    var scanIdx by remember(scanCat) { mutableIntStateOf(0) }
    val curCandidate = scanPool.getOrNull(scanIdx.coerceIn(0, (scanPool.size - 1).coerceAtLeast(0)))
    var saveBtnLabel by remember(curCandidate) { mutableStateOf(curCandidate?.suggestedBtnName ?: "เปิด/ปิด") }

    // Mode tabs
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0 to "รีโมตของฉัน (${remotes.size})", 1 to "สแกนยี่ห้อทั่วไป", 2 to "วิธีหารหัส").forEach { (idx, lbl) ->
            FilterChip(
                selected = irTab == idx,
                onClick = { irTab = idx },
                label = { Text(lbl, fontSize = 11.sp, maxLines = 1) },
                modifier = Modifier.weight(1f)
            )
        }
    }

    if (!hasIr) {
        BkHudCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                "ไม่พบหลอดส่ง IR Blaster บนอุปกรณ์นี้ (Xiaomi 11T Pro มีหลอดส่ง IR อยู่ด้านบนหัวเครื่อง)",
                color = BkColors.Amber,
                fontSize = 12.sp,
                modifier = Modifier.padding(14.dp)
            )
        }
    }
    if (notice.isNotEmpty()) {
        Text(notice, fontSize = 12.sp, color = BkColors.Emerald, modifier = Modifier.padding(horizontal = 4.dp))
    }

    when (irTab) {
        0 -> {
            // ---- TAB 0: MY CUSTOM REMOTES & CUSTOM BUTTONS ----
            BkHudCard(active = remotes.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(Icons.Default.SettingsRemote, "รีโมตที่คุณสร้างเอง (สั่งด้วยเสียงได้ทุกปุ่ม!)", BkColors.Cyan)
                    if (remotes.isEmpty()) {
                        Text(
                            "ยังไม่มีรีโมตที่สร้างเอง — สร้างรีโมตด้านล่าง หรือกดแท็บ \"สแกนยี่ห้อทั่วไป\" เพื่อลองยิงหารหัสพัดลม/ทีวี/ไฟ LED ได้เลย",
                            fontSize = 12.sp,
                            color = BkColors.TextSecondary
                        )
                    } else {
                        // Remote selector strip
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            remotes.take(4).forEach { rem ->
                                FilterChip(
                                    selected = selectedRemote?.id == rem.id,
                                    onClick = { selectedRemoteId = rem.id },
                                    label = { Text("${rem.name} (${rem.buttons.size})", fontSize = 11.sp, maxLines = 1) }
                                )
                            }
                        }
                        if (remotes.size > 4) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                remotes.drop(4).forEach { rem ->
                                    FilterChip(
                                        selected = selectedRemote?.id == rem.id,
                                        onClick = { selectedRemoteId = rem.id },
                                        label = { Text("${rem.name} (${rem.buttons.size})", fontSize = 11.sp, maxLines = 1) }
                                    )
                                }
                            }
                        }
                    }

                    if (selectedRemote != null) {
                        HorizontalDivider(color = BkColors.Border)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("ปุ่มใน \"${selectedRemote.name}\":", fontWeight = FontWeight.Bold, color = BkColors.TextPrimary, fontSize = 13.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { showAddBtn = !showAddBtn }) {
                                    Text(if (showAddBtn) "ปิดฟอร์ม" else "+ เพิ่มปุ่มเอง", fontSize = 11.sp)
                                }
                                IconButton(
                                    onClick = { vm.deleteCustomIrRemote(selectedRemote.id) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "ลบรีโมต", tint = BkColors.Crimson, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        if (selectedRemote.buttons.isEmpty()) {
                            Text("ยังไม่มีปุ่มในรีโมตนี้ กด \"+ เพิ่มปุ่มเอง\" หรือไปแท็บ \"สแกนยี่ห้อทั่วไป\" แล้วกดบันทึกเข้ามาได้เลย", fontSize = 11.sp, color = BkColors.TextSecondary)
                        } else {
                            selectedRemote.buttons.chunked(2).forEach { pair ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    pair.forEach { btn ->
                                        Surface(
                                            color = Color(0xFF071B36),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f).clickable(enabled = hasIr) {
                                                vm.sendCustomIrButton(selectedRemote.name, btn)
                                            }
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(btn.name, color = BkColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                                                    Text("${btn.protocol.uppercase()} · ${btn.payload.take(14)}", color = BkColors.TextSecondary, fontSize = 9.sp, maxLines = 1)
                                                }
                                                IconButton(
                                                    onClick = { vm.deleteCustomIrButton(selectedRemote.id, btn.id) },
                                                    modifier = Modifier.size(22.dp)
                                                ) {
                                                    Icon(Icons.Default.Close, contentDescription = "ลบปุ่ม", tint = BkColors.TextSecondary, modifier = Modifier.size(14.dp))
                                                }
                                            }
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }

                        if (showAddBtn) {
                            HorizontalDivider(color = BkColors.Border)
                            Text("เพิ่มปุ่มใหม่ใน \"${selectedRemote.name}\":", fontSize = 12.sp, color = BkColors.Emerald, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(
                                value = btnName,
                                onValueChange = { btnName = it },
                                label = { Text("ชื่อปุ่ม (เช่น เปิด/ปิด, ส่าย, เบอร์ 2, เพิ่มเสียง)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("รูปแบบรหัสสัญญาณ:", fontSize = 11.sp, color = BkColors.TextSecondary)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("nec" to "NEC Hex", "nec_addr_cmd" to "Addr:Cmd", "pronto" to "Pronto", "raw" to "Raw µs").forEach { (pid, plbl) ->
                                    FilterChip(
                                        selected = btnProto == pid,
                                        onClick = { btnProto = pid },
                                        label = { Text(plbl, fontSize = 10.sp) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            val hint = when (btnProto) {
                                "nec" -> "เช่น 0x00FF807F"
                                "nec_addr_cmd" -> "เช่น 00:45 (Address:Command)"
                                "pronto" -> "วางรหัส 0000 006D ... จากเว็บ IRDB"
                                else -> "เช่น 9000,4500,562,1687,562"
                            }
                            OutlinedTextField(
                                value = btnPayload,
                                onValueChange = { btnPayload = it },
                                label = { Text("รหัส IR ($hint)") },
                                singleLine = btnProto != "pronto" && btnProto != "raw",
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = btnFreq,
                                onValueChange = { btnFreq = it },
                                label = { Text("ความถี่พาหะ Hz (มาตรฐาน 38000)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        vm.sendIrSignal(btnProto, btnPayload, btnFreq.toIntOrNull() ?: 38_000, btnName.ifBlank { "ทดสอบ" })
                                    },
                                    enabled = hasIr && btnPayload.isNotBlank(),
                                    modifier = Modifier.weight(1f)
                                ) { Text("ยิงทดสอบ", fontSize = 12.sp) }
                                Button(
                                    onClick = {
                                        vm.saveCustomIrButton(
                                            selectedRemote.id,
                                            CustomIrButton(
                                                name = btnName.trim().ifBlank { "ปุ่มใหม่" },
                                                protocol = btnProto,
                                                payload = btnPayload.trim(),
                                                freqHz = btnFreq.toIntOrNull() ?: 38_000
                                            )
                                        )
                                        btnName = ""; btnPayload = ""; showAddBtn = false
                                    },
                                    enabled = btnName.isNotBlank() && btnPayload.isNotBlank(),
                                    modifier = Modifier.weight(1f)
                                ) { Text("บันทึกปุ่มนี้", fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }

            // Create New Remote Card
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(Icons.Default.AddCircleOutline, "สร้างชุดรีโมตใหม่", BkColors.Emerald)
                    OutlinedTextField(
                        value = newRemoteName,
                        onValueChange = { newRemoteName = it },
                        label = { Text("ชื่อรีโมต (เช่น พัดลมห้องนอน, ทีวีห้องรับแขก, ไฟเส้น)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        BkIrStore.CATEGORIES.take(4).forEach { (cid, clbl) ->
                            FilterChip(
                                selected = newRemoteCat == cid,
                                onClick = { newRemoteCat = cid },
                                label = { Text(clbl.replace("ทั่วไป", ""), fontSize = 10.sp, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Button(
                        onClick = {
                            val created = vm.addCustomIrRemote(newRemoteName, newRemoteCat)
                            selectedRemoteId = created.id
                            newRemoteName = ""
                            showAddBtn = true
                        },
                        enabled = newRemoteName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("+ สร้างรีโมตนี้") }
                }
            }
        }

        1 -> {
            // ---- TAB 1: AUTO-SCAN CODE FINDER FOR GENERIC / UNBRANDED APPLIANCES ----
            BkHudCard(active = hasIr, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(Icons.Default.Radar, "ตัวช่วยสแกนหารหัสยี่ห้อทั่วไป / โนเนม", BkColors.Emerald)
                    Text(
                        "หันหัวเครื่องไปที่พัดลม/ทีวี/ไฟ LED แล้วกด \"ยิงลองรหัสนี้\" ไล่ทีละชุด พอเครื่องตอบสนอง (เปิด/ปิด/มีเสียงติ๊ด) กด \"ใช้ได้! บันทึกเป็นปุ่มนี้\" ได้ทันที",
                        fontSize = 11.sp,
                        color = BkColors.TextSecondary
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("fan" to "พัดลม", "tv" to "ทีวี", "led" to "ไฟ LED", "box" to "กล่อง PSI", "ac" to "แอร์").forEach { (cid, clbl) ->
                            FilterChip(
                                selected = scanCat == cid,
                                onClick = { scanCat = cid; scanIdx = 0 },
                                label = { Text(clbl, fontSize = 10.sp, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (curCandidate != null) {
                        Surface(color = Color(0xFF06162E), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("รหัสที่ ${scanIdx + 1} / ${scanPool.size}", color = BkColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text(curCandidate.labelTh, color = BkColors.TextPrimary, fontSize = 12.sp)
                                Text("${curCandidate.protocol.uppercase()} · ${curCandidate.payload} · ${curCandidate.freqHz}Hz", color = BkColors.TextSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { scanIdx = if (scanIdx > 0) scanIdx - 1 else scanPool.lastIndex },
                                modifier = Modifier.weight(0.8f)
                            ) { Text("◀ ก่อนหน้า", fontSize = 11.sp) }
                            Button(
                                onClick = {
                                    vm.sendIrSignal(curCandidate.protocol, curCandidate.payload, curCandidate.freqHz, curCandidate.labelTh)
                                },
                                enabled = hasIr,
                                modifier = Modifier.weight(1.4f)
                            ) { Text("ยิงลองรหัสนี้!", fontSize = 12.sp) }
                            OutlinedButton(
                                onClick = { scanIdx = (scanIdx + 1) % scanPool.size },
                                modifier = Modifier.weight(0.8f)
                            ) { Text("ถัดไป ▶", fontSize = 11.sp) }
                        }

                        HorizontalDivider(color = BkColors.Border)
                        OutlinedTextField(
                            value = saveBtnLabel,
                            onValueChange = { saveBtnLabel = it },
                            label = { Text("ตั้งชื่อปุ่มที่จะบันทึก (เช่น เปิด/ปิด, ส่าย, เบอร์ 1)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                val target = selectedRemote ?: vm.addCustomIrRemote(
                                    BkIrStore.CATEGORIES.firstOrNull { it.first == scanCat }?.second ?: "รีโมตของฉัน",
                                    scanCat
                                ).also { selectedRemoteId = it.id }
                                vm.saveCustomIrButton(
                                    target.id,
                                    CustomIrButton(
                                        name = saveBtnLabel.trim().ifBlank { curCandidate.suggestedBtnName },
                                        protocol = curCandidate.protocol,
                                        payload = curCandidate.payload,
                                        freqHz = curCandidate.freqHz
                                    )
                                )
                                irTab = 0
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("ใช้ได้! บันทึกเข้า \"${selectedRemote?.name ?: "รีโมตใหม่"}\"", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        else -> {
            // ---- TAB 2: HARDWARE HONESTY + HOW TO FIND CODES ----
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(Icons.Default.Info, "ทำไมมือถือเรียนรู้จากรีโมตจริงโดยตรงไม่ได้ & วิธีหารหัสยี่ห้อทั่วไป", BkColors.Amber)
                    Text(
                        "• ฮาร์ดแวร์ Xiaomi 11T Pro มีเฉพาะ \"หลอดส่ง IR (Transmitter)\" ไม่มีตัวรับแสงอินฟราเรด (IR Receiver) ในตัวเครื่อง จึงไม่สามารถจ่อรีโมตจริงใส่หัวมือถือเพื่อก๊อปปี้สัญญาณได้โดยตรง (เป็นข้อจำกัดทางฮาร์ดแวร์ของมือถือทุกรุ่น)\n\n" +
                            "• วิธีแก้ที่ใช้งานได้จริงทันที:\n" +
                            "  1) ใช้แท็บ \"สแกนยี่ห้อทั่วไป\" ในหน้านี้ ไล่ยิงรหัสมาตรฐาน NEC ของพัดลม/ทีวี/ไฟ LED/กล่อง PSI ไทย-จีน พอติดกดบันทึกเป็นปุ่มตั้งชื่อเองได้ทันที\n" +
                            "  2) ก๊อปรหัส Pronto Hex หรือ NEC Address:Command จากฐานข้อมูลฟรีเช่น Flipper-IRDB / RemoteCentral มาวางในแท็บ \"รีโมตของฉัน\" → กด \"ยิงทดสอบ\" → บันทึก\n" +
                            "  3) หากอยากก๊อปปี้รีโมตจริงทุกปุ่ม สามารถต่อเซ็นเซอร์รับ IR ราคา 15 บาท (VS1838B) เข้ากับบอร์ด ESP32 เพื่ออ่านรหัส NEC Hex แล้วนำมากรอกลง BK ได้ 100%\n\n" +
                            "• ทุกปุ่มที่คุณบันทึกใน \"รีโมตของฉัน\" สามารถสั่งงานด้วยเสียงได้ทันที เช่น \"เปิดพัดลมห้องนอน\" หรือ \"กดปุ่มส่าย\"!",
                        fontSize = 12.sp,
                        color = BkColors.TextPrimary,
                        lineHeight = 18.sp
                    )
                }
            }
        }
    }
}

// =========================================================================
// PAGE 11: IN-APP ESP32 USB-OTG & WI-FI OTA FIRMWARE FLASHER
// =========================================================================
@Composable
private fun EspFlasherSettingsPage(vm: JavitViewModel) {
    val usbBoards by vm.usbBoards.collectAsState()
    val progress by vm.flashProgress.collectAsState()
    val satPeers by vm.satellitePeers.collectAsState()
    val notice by vm.notice.collectAsState()

    var customOffsetFactory by remember { mutableStateOf(true) }
    var otaIpInput by remember(satPeers) {
        mutableStateOf(satPeers.firstOrNull { it.isOnline() }?.ip ?: "")
    }
    var showGuide by remember { mutableStateOf(false) }

    val usbBinPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.flashCustomBinUsb(uri, if (customOffsetFactory) 0x0L else 0x10000L)
    }
    val otaBinPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.flashCustomBinWifiOta(otaIpInput, uri)
    }

    // 1. Live USB-OTG Board Detection + Progress
    BkHudCard(active = usbBoards.isNotEmpty() || progress.running, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionHeader(Icons.Default.Usb, "แฟลชบอร์ด ESP32 ผ่านสาย USB-OTG", BkColors.Emerald)
                OutlinedButton(
                    onClick = { vm.refreshUsbBoards() },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text("สแกน USB", fontSize = 11.sp) }
            }

            if (usbBoards.isEmpty()) {
                Text(
                    "ยังไม่พบบอร์ด ESP32 บนพอร์ต USB-OTG\nเสียบสาย USB-C ↔ USB-C (หรือหัวแปลง OTG) จากมือถือไปที่บอร์ด ES3C28P หรือ ESP32-S3 Super Mini แล้วกด \"สแกน USB\"",
                    fontSize = 11.sp,
                    color = BkColors.Amber,
                    lineHeight = 16.sp
                )
            } else {
                usbBoards.forEach { b ->
                    Text("🟢 ${b.labelTh}", fontSize = 12.sp, color = BkColors.Emerald, fontWeight = FontWeight.SemiBold)
                }
            }

            // Progress bar
            if (progress.running || progress.percent > 0 || progress.error.isNotEmpty()) {
                HorizontalDivider(color = BkColors.Border)
                Text(
                    progress.stage,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        progress.error.isNotEmpty() -> BkColors.Crimson
                        progress.done -> BkColors.Emerald
                        else -> BkColors.Cyan
                    }
                )
                if (progress.detail.isNotEmpty()) {
                    Text(progress.detail, fontSize = 11.sp, color = BkColors.TextSecondary, fontFamily = FontFamily.Monospace)
                }
                if (progress.error.isNotEmpty()) {
                    Text("❌ ${progress.error}", fontSize = 11.sp, color = BkColors.Crimson)
                }
                LinearProgressIndicator(
                    progress = { (progress.percent / 100f).coerceIn(0f, 1f) },
                    color = if (progress.done) BkColors.Emerald else BkColors.Cyan,
                    trackColor = Color(0xFF0E223D),
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                )
            }
            if (notice.isNotEmpty()) Text(notice, fontSize = 11.sp, color = BkColors.Amber)
        }
    }

    // 2. Built-in Firmware Catalog (1-Tap Download & Flash!)
    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Memory, "คลังเฟิร์มแวร์พร้อมแฟลช (4 รุ่น)", BkColors.Cyan)
            BkEspFlasher.FIRMWARE_CATALOG.forEach { item ->
                val cached = remember(progress.done, item.id) { vm.espFlasher.cachedFirmwareFile(item) }
                Surface(color = Color(0xFF06162E), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.titleTh, color = BkColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(item.boardTh, color = BkColors.TextPrimary, fontSize = 11.sp)
                        Text(item.descriptionTh, color = BkColors.TextSecondary, fontSize = 11.sp, lineHeight = 15.sp)
                        Text(
                            if (cached != null) "✅ โหลดเก็บในเครื่องแล้ว (${cached.length() / 1024} KB) · Offset 0x${item.flashOffset.toString(16)}"
                            else "☁️ พร้อมดาวน์โหลดจาก GitHub · Offset 0x${item.flashOffset.toString(16)}",
                            color = if (cached != null) BkColors.Emerald else BkColors.TextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { vm.downloadFirmwareOnly(item) },
                                enabled = !progress.running,
                                modifier = Modifier.weight(1f)
                            ) { Text(if (cached != null) "โหลดใหม่" else "ดาวน์โหลดเก็บไว้", fontSize = 11.sp) }
                            Button(
                                onClick = { vm.downloadAndFlashCatalogUsb(item) },
                                enabled = !progress.running,
                                modifier = Modifier.weight(1.2f)
                            ) { Text("⚡ แฟลช USB-OTG", fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
    }

    // 3. Flash Custom .bin via USB-OTG or Wi-Fi OTA
    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.UploadFile, "เลือกไฟล์ .bin เอง (USB-OTG & Wi-Fi OTA)", BkColors.Sky)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = customOffsetFactory,
                    onClick = { customOffsetFactory = true },
                    label = { Text("Factory 0x0 (แนะนำ)", fontSize = 11.sp) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = !customOffsetFactory,
                    onClick = { customOffsetFactory = false },
                    label = { Text("App 0x10000", fontSize = 11.sp) },
                    modifier = Modifier.weight(1f)
                )
            }
            Button(
                onClick = { usbBinPicker.launch(arrayOf("*/*")) },
                enabled = !progress.running,
                modifier = Modifier.fillMaxWidth()
            ) { Text("เลือกไฟล์ .bin แฟลชผ่านสาย USB-OTG") }

            HorizontalDivider(color = BkColors.Border)
            Text("อัปเดตไร้สายผ่าน Wi-Fi OTA (ใช้ไฟล์ -app.bin):", fontSize = 12.sp, color = BkColors.TextSecondary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = otaIpInput,
                    onValueChange = { otaIpInput = it },
                    label = { Text("IP บอร์ด (เช่น 192.168.1.50)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { otaBinPicker.launch(arrayOf("*/*")) },
                    enabled = !progress.running && otaIpInput.isNotBlank()
                ) { Text("ส่ง OTA") }
            }
        }
    }

    // 4. Built-in Thai Flashing & Wiring Guide
    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { showGuide = !showGuide },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionHeader(Icons.Default.MenuBook, "คู่มือการแฟลชและการต่อสายบอร์ดรอง", BkColors.Amber)
                Icon(
                    if (showGuide) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = BkColors.TextSecondary
                )
            }
            if (showGuide) {
                Text(
                    "1) วิธีแฟลชผ่านมือถือ (USB-OTG):\n" +
                        "  • ใช้สาย USB-C ↔ USB-C (หรือหัวแปลง OTG) ต่อมือถือเข้าบอร์ด ESP32-S3\n" +
                        "  • กด \"สแกน USB\" จนขึ้น 🟢 Espressif ESP32-S3 Native USB\n" +
                        "  • เลือกเฟิร์มแวร์ที่ต้องการแล้วกด \"⚡ แฟลช USB-OTG\"\n" +
                        "  • หากขึ้นไม่พบ Bootloader: ให้กดปุ่ม BOOT (GPIO 0) บนบอร์ดค้างไว้ขณะเสียบสาย USB แล้วปล่อยปุ่ม จากนั้นกดแฟลชใหม่\n\n" +
                        "2) ตั้งค่าบอร์ด ES3C28P หลังแฟลชเป็น Satellite:\n" +
                        "  • บอร์ดจะปล่อย Wi-Fi ชื่อ \"BK-ES3C28P-Setup\" ให้เชื่อมแล้วเปิด http://192.168.4.1 เพื่อใส่ชื่อ Wi-Fi บ้าน\n" +
                        "  • บอร์ดจะค้นหามือถือ BK อัตโนมัติผ่าน UDP :47810 แตะหน้าจอ 2.8\" หรือกดปุ่ม BOOT เพื่อพูดคุยได้ทันที!\n\n" +
                        "3) ตารางต่อสาย ESP32-S3 Super Mini (บอร์ดรอง):\n" +
                        "  • ไมค์ INMP441: SCK→GPIO4, WS→GPIO5, SD→GPIO6, L/R→GND, VDD→3.3V\n" +
                        "  • แอมป์ MAX98357A: BCLK→GPIO7, LRC→GPIO8, DIN→GPIO9, VIN→5V\n" +
                        "  • จอ OLED 0.96\" SSD1306: SDA→GPIO1, SCL→GPIO2, VCC→3.3V\n" +
                        "  • ปุ่มกดพูด PTT: GPIO10 ↔ GND",
                    fontSize = 11.sp,
                    color = BkColors.TextPrimary,
                    lineHeight = 17.sp
                )
            }
        }
    }
}

// =========================================================================
// PAGE 8: MULTI-SATELLITE UDP HUB + LEGACY ESP32 COMPANION
// =========================================================================
@Composable
private fun SatelliteEsp32SettingsPage(
    vm: JavitViewModel,
    status: ConnectionStatus,
    state: DeviceState,
    savedHost: String,
    savedKey: String,
    boards: List<DiscoveredBoard>,
    scanning: Boolean
) {
    val settings by vm.settings.collectAsState()
    val satPeers by vm.satellitePeers.collectAsState()
    val satRunning by vm.satelliteRunning.collectAsState()
    var satKeyInput by remember(settings.satelliteKey) { mutableStateOf(settings.satelliteKey) }
    var ipText by remember(savedHost) { mutableStateOf(savedHost) }
    var keyText by remember(savedKey) { mutableStateOf(savedKey) }

    BkHudCard(active = satRunning && satPeers.any { it.isOnline() }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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

    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Memory, "อุปกรณ์เสริม ESP32 เดิม (Legacy Companion)", BkColors.Sky)
            Text("สถานะ: ${status.labelTh} · Wi-Fi บอร์ด: ${state.rssi} dBm", fontSize = 12.sp, color = BkColors.TextSecondary)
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
            LegacyEsp32Controls(status, state, vm)
        }
    }
}

// =========================================================================
// PAGE 9: BK WEB STUDIO (:8080) & FULL BACKUP/RESTORE ZIP
// =========================================================================
@Composable
private fun WebBackupSettingsPage(
    vm: JavitViewModel,
    context: Context,
    studioRunning: Boolean,
    studioUrl: String,
    onExportZip: () -> Unit,
    onRestoreZip: () -> Unit
) {
    val settings by vm.settings.collectAsState()
    var copiedMsg by remember { mutableStateOf("") }

    BkHudCard(active = studioRunning, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Computer, "BK Web Studio (คุมจากคอมผ่าน Wi-Fi)", BkColors.Sky)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("เปิดเว็บจัดการ BK บนพอร์ต :8080", color = BkColors.TextPrimary, fontSize = 13.sp)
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
                        copiedMsg = "คัดลอกลิงก์ $studioUrl แล้ว"
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("คัดลอกลิงก์ $studioUrl", fontSize = 12.sp)
                }
            }
            if (copiedMsg.isNotEmpty()) Text(copiedMsg, fontSize = 11.sp, color = BkColors.Emerald)
        }
    }

    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Backup, "สำรอง / กู้คืนข้อมูลทั้งหมด (.zip)", BkColors.Emerald)
            Text(
                "สำรองความจำ งาน Routines ชื่อไฟ Tuya ประวัติแชท และค่าปรับแต่งตัวหุ่น 3D (ไม่รวม API Key เพื่อความปลอดภัย)",
                fontSize = 12.sp,
                color = BkColors.TextSecondary
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onExportZip, modifier = Modifier.weight(1f)) { Text("สำรอง (.zip)", fontSize = 12.sp) }
                OutlinedButton(onClick = onRestoreZip, modifier = Modifier.weight(1f)) { Text("กู้คืน (.zip)", fontSize = 12.sp) }
            }
        }
    }
}

// =========================================================================
// PAGE 10: FULL-SCREEN DATA LOG VIEWER (`bk_log.jsonl`)
// =========================================================================
@Composable
private fun DataLogSettingsPage(vm: JavitViewModel, context: Context) {
    val logs by vm.eventLog.entries.collectAsState()
    var copiedBanner by remember { mutableStateOf("") }

    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Terminal, "Data Log ระบบ (${logs.size} รายการ)", BkColors.Sky)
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
            if (copiedBanner.isNotEmpty()) Text(copiedBanner, fontSize = 11.sp, color = BkColors.Emerald)

            Surface(
                color = Color(0xFF040B18),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 260.dp)
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (logs.isEmpty()) {
                        Text("ยังไม่มีบันทึกเหตุการณ์", fontSize = 11.sp, color = BkColors.TextSecondary)
                    } else {
                        logs.takeLast(80).reversed().forEach { entry ->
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
                                lineHeight = 14.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String, tint: Color) {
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

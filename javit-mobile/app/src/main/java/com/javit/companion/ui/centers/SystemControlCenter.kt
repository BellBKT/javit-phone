package com.javit.companion.ui.centers

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.javit.companion.core.audio.CapyNanoTtsEngine
import com.javit.companion.core.camera.BkEzvizCameraHelper
import com.javit.companion.core.camera.BkIpCamera
import com.javit.companion.core.flasher.BkEspFlasher
import com.javit.companion.core.media.AmbientSoundKind
import com.javit.companion.core.scheduler.BkTimerAlarmHelper
import com.javit.companion.core.hardware.BkIrBlaster
import com.javit.companion.core.hardware.BkIrStore
import com.javit.companion.core.hardware.CustomIrButton
import com.javit.companion.core.satellite.SatelliteBoardConfig
import com.javit.companion.core.satellite.SatelliteRemoteClient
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class SettingsPage(
    val titleTh: String,
    val icon: ImageVector
) {
    HUB("ตั้งค่าระบบ BK", Icons.Default.Settings),
    AI_API("API Key · โมเดล AI · ชื่อระบบ", Icons.Default.Key),
    AI_VOICE("เสียงพูด AI · บุคลิก · Capy TTS", Icons.Default.RecordVoiceOver),
    VOICE_MIC("ไมค์ระยะไกล · ปลุกเสียง · DND", Icons.Default.GraphicEq),
    MEDIA_ALARM("เพลง YouTube · ปลุก · สรุปเช้า", Icons.Default.MusicNote),
    AVATAR_3D("คลังตัวละคร 3D · Godot", Icons.Default.SmartToy),
    HUD_THEME("ธีม HUD · นาฬิกากลางคืน · SFX", Icons.Default.Palette),
    IP_CAMERA("กล้องวงจรปิด IP / RTSP", Icons.Default.VideoCameraFront),
    AI_CAMERA("กล้อง AI สด & เฝ้าบ้าน Sentry", Icons.Default.Videocam),
    MARKET("กราฟทองโลก · หุ้น · แจ้งเตือน", Icons.Default.ShowChart),
    TUYA("Tuya Smart Home (ไฟบ้าน)", Icons.Default.Lightbulb),
    ROUTINES("Routines · ตั้งเวลาอัตโนมัติ", Icons.Default.AutoAwesome),
    IR_BLASTER("รีโมตอินฟราเรด · สร้างรีโมตเอง", Icons.Default.SettingsRemote),
    SATELLITE("บอร์ดรองเสียง (ES3C28P / S3)", Icons.Default.Sensors),
    TWINCORE("จอโต๊ะคอม TWINCORE (3 จอ)", Icons.Default.Tv),
    ESP_FLASHER("แฟลชเฟิร์มแวร์ ESP32 (OTA / USB)", Icons.Default.SystemUpdate),
    WEB_STUDIO("BK Web Studio (คุมจากคอม)", Icons.Default.Computer),
    BACKUP_LAUNCHER("สำรอง ZIP · หน้าโฮม · แชท", Icons.Default.Backup),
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
    val marketSnap by vm.marketSnapshot.collectAsState()
    val hasIr = remember { vm.irBlaster.hasIrEmitter() }
    val isLauncher = remember { isDefaultHomeLauncher(context) }

    var activePage by remember { mutableStateOf(SettingsPage.HUB) }
    // Hoist ScrollState outside the HUB/SubPage branch so pressing Back NEVER resets scroll to top!
    val hubScrollState = rememberScrollState()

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
            val twincoreState by vm.twincoreLinkState.collectAsState()
            val savedIpCams = remember(settings.ezvizCamerasJson) {
                BkEzvizCameraHelper.parseCamerasJson(settings.ezvizCamerasJson).size
            }
            val goldBadge = when {
                marketSnap.goldUsd > 0.0 -> "\$${String.format(Locale.US, "%,.0f", marketSnap.goldUsd)}"
                marketSnap.goldThbBaht > 0.0 -> "฿${String.format(Locale.US, "%,.0f", marketSnap.goldThbBaht)}"
                settings.marketEnabled -> "ทอง/หุ้น"
                else -> "ปิดอยู่"
            }

            val sections: List<Pair<String, List<HubTileSpec>>> = listOf(
                "สมอง AI & เสียงพูด" to listOf(
                    HubTileSpec(
                        icon = SettingsPage.AI_API.icon,
                        tint = BkColors.Cyan,
                        label = "API & โมเดล",
                        badge = if (hasApiKey) settings.agentName else "ใส่คีย์",
                        active = hasApiKey,
                        onClick = { activePage = SettingsPage.AI_API }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.AI_VOICE.icon,
                        tint = BkColors.Cyan,
                        label = "เสียง & บุคลิก",
                        badge = settings.liveVoiceName,
                        active = true,
                        onClick = { activePage = SettingsPage.AI_VOICE }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.VOICE_MIC.icon,
                        tint = BkColors.Emerald,
                        label = "ไมค์ & ปลุก",
                        badge = if (wakeOn || settings.standbyWakeEnabled) "เปิดอยู่" else "ปิดอยู่",
                        active = wakeOn || settings.standbyWakeEnabled,
                        onClick = { activePage = SettingsPage.VOICE_MIC }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.MEDIA_ALARM.icon,
                        tint = Color(0xFFFF4FD8),
                        label = "เพลง & ปลุกเช้า",
                        badge = if (settings.dndEnabled) "DND เปิด" else "พร้อมใช้",
                        active = false,
                        onClick = { activePage = SettingsPage.MEDIA_ALARM }
                    )
                ),
                "หุ่นยนต์ · หน้าจอ · ตลาดสด" to listOf(
                    HubTileSpec(
                        icon = SettingsPage.AVATAR_3D.icon,
                        tint = BkColors.Sky,
                        label = "หุ่น 3D",
                        badge = curAv?.displayName?.take(9) ?: "${allAvatars.size} ตัว",
                        active = true,
                        onClick = { activePage = SettingsPage.AVATAR_3D }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.HUD_THEME.icon,
                        tint = BkColors.Amber,
                        label = "ธีม & นาฬิกา",
                        badge = pal.labelTh.substringBefore(" ").take(9),
                        active = settings.phoneNightAuto,
                        onClick = { activePage = SettingsPage.HUD_THEME }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.IP_CAMERA.icon,
                        tint = BkColors.Cyan,
                        label = "กล้อง IP/RTSP",
                        badge = if (savedIpCams > 0) "$savedIpCams ตัว" else "เพิ่มกล้อง",
                        active = savedIpCams > 0,
                        onClick = { activePage = SettingsPage.IP_CAMERA }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.AI_CAMERA.icon,
                        tint = if (sentryOn) BkColors.Crimson else BkColors.Sky,
                        label = "กล้อง AI/Sentry",
                        badge = if (sentryOn) "เฝ้าบ้าน" else if (visionOn) "Vision" else "ปิดอยู่",
                        active = visionOn || sentryOn,
                        onClick = { activePage = SettingsPage.AI_CAMERA }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.MARKET.icon,
                        tint = BkColors.Amber,
                        label = "กราฟทอง/หุ้น",
                        badge = goldBadge,
                        active = settings.marketEnabled,
                        onClick = { activePage = SettingsPage.MARKET }
                    )
                ),
                "บ้านอัจฉริยะ & รีโมต" to listOf(
                    HubTileSpec(
                        icon = SettingsPage.TUYA.icon,
                        tint = BkColors.Cyan,
                        label = "ไฟบ้าน Tuya",
                        badge = if (smartState.configured) "${smartState.devices.size} ตัว" else "ตั้งค่า",
                        active = smartState.configured,
                        onClick = { activePage = SettingsPage.TUYA }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.ROUTINES.icon,
                        tint = BkColors.Emerald,
                        label = "Routines",
                        badge = "${routines.size} งาน",
                        active = routines.any { it.scheduleEnabled },
                        onClick = { activePage = SettingsPage.ROUTINES }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.IR_BLASTER.icon,
                        tint = BkColors.Cyan,
                        label = "รีโมต IR",
                        badge = if (hasIr) "${customRemotes.size} ชุด" else "ไม่มี IR",
                        active = hasIr,
                        onClick = { activePage = SettingsPage.IR_BLASTER }
                    )
                ),
                "บอร์ด ESP32 & ระบบ" to listOf(
                    HubTileSpec(
                        icon = SettingsPage.SATELLITE.icon,
                        tint = BkColors.Cyan,
                        label = "บอร์ดรองเสียง",
                        badge = if (satRunning) "$onlineSats ออนไลน์" else "ปิดอยู่",
                        active = satRunning && onlineSats > 0,
                        onClick = { activePage = SettingsPage.SATELLITE }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.TWINCORE.icon,
                        tint = if (twincoreState.isLinked()) BkColors.Emerald else BkColors.Sky,
                        label = "จอ TWINCORE",
                        badge = if (twincoreState.isLinked()) "เชื่อมต่อแล้ว" else if (settings.twincoreEnabled) "รอเชื่อม" else "ปิดอยู่",
                        active = twincoreState.isLinked(),
                        onClick = { activePage = SettingsPage.TWINCORE }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.ESP_FLASHER.icon,
                        tint = BkColors.Emerald,
                        label = "อัปเดต OTA",
                        badge = if (usbBoards.isNotEmpty()) "USB ${usbBoards.size}" else "Wi-Fi/USB",
                        active = usbBoards.isNotEmpty(),
                        onClick = {
                            vm.refreshUsbBoards()
                            activePage = SettingsPage.ESP_FLASHER
                        }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.WEB_STUDIO.icon,
                        tint = BkColors.Sky,
                        label = "Web Studio",
                        badge = if (studioRunning) ":8080 เปิด" else "ปิดอยู่",
                        active = studioRunning,
                        onClick = { activePage = SettingsPage.WEB_STUDIO }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.BACKUP_LAUNCHER.icon,
                        tint = BkColors.Emerald,
                        label = "สำรอง & โฮม",
                        badge = if (isLauncher) "Launcher" else "ZIP / แชท",
                        active = isLauncher,
                        onClick = { activePage = SettingsPage.BACKUP_LAUNCHER }
                    ),
                    HubTileSpec(
                        icon = SettingsPage.DATA_LOG.icon,
                        tint = if (errCount > 0) BkColors.Amber else BkColors.Sky,
                        label = "Log ระบบ",
                        badge = if (errCount > 0) "ERR $errCount" else "${logs.size} แถว",
                        active = false,
                        onClick = { activePage = SettingsPage.DATA_LOG }
                    )
                )
            )

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(hubScrollState)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ศูนย์ควบคุม BK v2.8.2", color = BkColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("18 เมนูย่อย · แตะเลือก", color = BkColors.TextSecondary, fontSize = 11.sp)
                }

                sections.forEach { (groupTitle, groupTiles) ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            groupTitle,
                            color = BkColors.Cyan.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 2.dp)
                        )
                        groupTiles.chunked(3).forEach { rowTiles ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                rowTiles.forEach { t ->
                                    SettingsHubIconTile(
                                        spec = t,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(3 - rowTiles.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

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
                        SettingsPage.AI_API -> AiBrainSettingsPage(
                            vm = vm,
                            hasApiKey = hasApiKey,
                            selfTestReport = selfTestReport,
                            selfTesting = selfTesting,
                            showApiAndIdentity = true,
                            showVoicePersona = false
                        )
                        SettingsPage.AI_VOICE -> {
                            AiBrainSettingsPage(
                                vm = vm,
                                hasApiKey = hasApiKey,
                                selfTestReport = selfTestReport,
                                selfTesting = selfTesting,
                                showApiAndIdentity = false,
                                showVoicePersona = true
                            )
                            VoiceWakeSettingsPage(
                                vm = vm,
                                context = context,
                                wakeOn = wakeOn,
                                wakeStatus = wakeStatus,
                                liveRms = liveRms,
                                requireMic = ::requireMic,
                                showMicWake = false,
                                showOfflineTts = true,
                                showMediaAlarm = false
                            )
                        }
                        SettingsPage.VOICE_MIC -> VoiceWakeSettingsPage(
                            vm = vm,
                            context = context,
                            wakeOn = wakeOn,
                            wakeStatus = wakeStatus,
                            liveRms = liveRms,
                            requireMic = ::requireMic,
                            showMicWake = true,
                            showOfflineTts = false,
                            showMediaAlarm = false
                        )
                        SettingsPage.MEDIA_ALARM -> VoiceWakeSettingsPage(
                            vm = vm,
                            context = context,
                            wakeOn = wakeOn,
                            wakeStatus = wakeStatus,
                            liveRms = liveRms,
                            requireMic = ::requireMic,
                            showMicWake = false,
                            showOfflineTts = false,
                            showMediaAlarm = true
                        )
                        SettingsPage.AVATAR_3D -> AvatarLauncherSettingsPage(
                            vm = vm,
                            context = context,
                            isLauncher = isLauncher,
                            notice = notice,
                            requireCamera = ::requireCamera,
                            onPickGlb = { glbPicker.launch(arrayOf("*/*")) },
                            onPickHistory = { historyPicker.launch(arrayOf("*/*")) },
                            showAvatars = true,
                            showLauncher = false
                        )
                        SettingsPage.HUD_THEME -> HudCameraSettingsPage(
                            vm = vm,
                            visionOn = visionOn,
                            sentryOn = sentryOn,
                            sentryCount = sentryCount,
                            requireCamera = ::requireCamera,
                            requireMic = ::requireMic,
                            showTheme = true,
                            showAiCamera = false,
                            showIpCamera = false
                        )
                        SettingsPage.IP_CAMERA -> HudCameraSettingsPage(
                            vm = vm,
                            visionOn = visionOn,
                            sentryOn = sentryOn,
                            sentryCount = sentryCount,
                            requireCamera = ::requireCamera,
                            requireMic = ::requireMic,
                            showTheme = false,
                            showAiCamera = false,
                            showIpCamera = true
                        )
                        SettingsPage.AI_CAMERA -> HudCameraSettingsPage(
                            vm = vm,
                            visionOn = visionOn,
                            sentryOn = sentryOn,
                            sentryCount = sentryCount,
                            requireCamera = ::requireCamera,
                            requireMic = ::requireMic,
                            showTheme = false,
                            showAiCamera = true,
                            showIpCamera = false
                        )
                        SettingsPage.MARKET -> MarketSettingsPage(vm = vm)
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
                            scanning = scanning,
                            onOpenOtaFlasher = {
                                vm.refreshAllSatelliteConfigs()
                                activePage = SettingsPage.ESP_FLASHER
                            },
                            showSatellites = true,
                            showTwincoreLegacy = false
                        )
                        SettingsPage.TWINCORE -> SatelliteEsp32SettingsPage(
                            vm = vm,
                            status = status,
                            state = state,
                            savedHost = savedHost,
                            savedKey = savedKey,
                            boards = boards,
                            scanning = scanning,
                            onOpenOtaFlasher = {
                                vm.refreshAllSatelliteConfigs()
                                activePage = SettingsPage.ESP_FLASHER
                            },
                            showSatellites = false,
                            showTwincoreLegacy = true
                        )
                        SettingsPage.ESP_FLASHER -> EspFlasherSettingsPage(vm = vm)
                        SettingsPage.WEB_STUDIO -> WebBackupSettingsPage(
                            vm = vm,
                            context = context,
                            studioRunning = studioRunning,
                            studioUrl = studioUrl,
                            onExportZip = { backupExportPicker.launch("bk-backup-v2.8.0.zip") },
                            onRestoreZip = { backupRestorePicker.launch(arrayOf("application/zip", "*/*")) },
                            showWebStudio = true,
                            showBackup = false
                        )
                        SettingsPage.BACKUP_LAUNCHER -> {
                            WebBackupSettingsPage(
                                vm = vm,
                                context = context,
                                studioRunning = studioRunning,
                                studioUrl = studioUrl,
                                onExportZip = { backupExportPicker.launch("bk-backup-v2.8.0.zip") },
                                onRestoreZip = { backupRestorePicker.launch(arrayOf("application/zip", "*/*")) },
                                showWebStudio = false,
                                showBackup = true
                            )
                            AvatarLauncherSettingsPage(
                                vm = vm,
                                context = context,
                                isLauncher = isLauncher,
                                notice = notice,
                                requireCamera = ::requireCamera,
                                onPickGlb = { glbPicker.launch(arrayOf("*/*")) },
                                onPickHistory = { historyPicker.launch(arrayOf("*/*")) },
                                showAvatars = false,
                                showLauncher = true
                            )
                        }
                        SettingsPage.DATA_LOG -> DataLogSettingsPage(vm = vm, context = context)
                        SettingsPage.HUB -> Unit
                    }
                }
            }
        }
    }
}

private data class HubTileSpec(
    val icon: ImageVector,
    val tint: Color,
    val label: String,
    val badge: String,
    val active: Boolean,
    val onClick: () -> Unit
)

@Composable
private fun SettingsHubIconTile(
    spec: HubTileSpec,
    modifier: Modifier = Modifier
) {
    BkHudCard(
        active = spec.active,
        modifier = modifier.clickable { spec.onClick() }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(spec.tint.copy(alpha = if (spec.active) 0.20f else 0.11f))
                    .border(
                        width = 1.dp,
                        color = spec.tint.copy(alpha = if (spec.active) 0.55f else 0.22f),
                        shape = RoundedCornerShape(12.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(spec.icon, contentDescription = spec.label, tint = spec.tint, modifier = Modifier.size(24.dp))
            }
            Text(
                spec.label,
                color = BkColors.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Surface(
                color = if (spec.active) spec.tint.copy(alpha = 0.15f) else Color(0xFF0A1B33),
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    spec.badge,
                    color = if (spec.active) spec.tint else BkColors.TextSecondary,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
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
    selfTesting: Boolean,
    showApiAndIdentity: Boolean = true,
    showVoicePersona: Boolean = true
) {
    val settings by vm.settings.collectAsState()
    var geminiKeyInput by remember { mutableStateOf("") }
    var agentNameInput by remember(settings.agentName) { mutableStateOf(settings.agentName) }
    var userNameInput by remember(settings.userName) { mutableStateOf(settings.userName) }
    var weatherCityInput by remember(settings.weatherCity) { mutableStateOf(settings.weatherCity) }

    if (showApiAndIdentity) {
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
    }

    if (showVoicePersona) {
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

            Text("บุคลิก & ภาษาการตอบ:", fontSize = 12.sp, color = BkColors.TextSecondary)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "jarvis" to "J.A.R.V.I.S.",
                    "friendly" to "เป็นกันเอง",
                    "concise" to "กระชับสั้น",
                    "sichon_south" to "🌴 แหลงใต้ (สิชล)"
                ).chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { (id, lbl) ->
                            FilterChip(
                                selected = settings.personaStyle == id,
                                onClick = { vm.updateSettings { it.copy(personaStyle = id) } },
                                label = { Text(lbl, fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            if (settings.personaStyle == "sichon_south") {
                Text(
                    "🌴 โหมดแหลงใต้ (นครศรีธรรมราช–สิชล): ใช้คำใต้และจังหวะพูดแบบคนคอนในเสียงคุยสด Gemini Live (เข้าใจคำสั่งเช่น \"แลกล้องร้านที\", \"ฟ้าฝนเป็นพันพรือ\", \"ปิดไฟให้ทีนิ\")",
                    fontSize = 10.sp,
                    color = BkColors.Amber
                )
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
    }

    if (showApiAndIdentity) {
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
    requireMic: (() -> Unit) -> Unit,
    showMicWake: Boolean = true,
    showOfflineTts: Boolean = true,
    showMediaAlarm: Boolean = true
) {
    val settings by vm.settings.collectAsState()
    if (showMicWake) {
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

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "ปิดไมค์ Live อัตโนมัติเมื่อเงียบ (ประหยัดโควตา & เข้าพักจอไวขึ้น):",
                    fontSize = 12.sp,
                    color = BkColors.TextSecondary
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "ปิด", 20 to "20 วิ", 30 to "30 วิ", 60 to "60 วิ").forEach { (sec, label) ->
                        FilterChip(
                            selected = settings.liveIdleSleepSec == sec,
                            onClick = { vm.updateSettings { it.copy(liveIdleSleepSec = sec) } },
                            label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Text(
                    if (settings.liveIdleSleepSec > 0)
                        "เมื่อคุยจบและเงียบครบ ${settings.liveIdleSleepSec} วินาที จะพักสาย Gemini Live ลงสู่โหมด Standby ทันที"
                    else
                        "เปิดสาย Gemini Live ค้างไว้จนกว่าจะกดหยุดหรือเซิร์ฟเวอร์ตัดเอง",
                    fontSize = 10.sp,
                    color = BkColors.TextSecondary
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
    }

    if (showOfflineTts) {
    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.AutoMirrored.Filled.VolumeUp, "เสียงพูดออฟไลน์ (Capy Nano TTS) & สิทธิ์ปลุกจอดับ", BkColors.Cyan)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "เครื่องยนต์เสียงสำรอง / ประกาศออกบอร์ดรอง (ออฟไลน์ 100%, 24kHz):",
                    fontSize = 12.sp,
                    color = BkColors.TextSecondary
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        CapyNanoTtsEngine.ENGINE_CAPY_MALE to "Capy ชาย",
                        CapyNanoTtsEngine.ENGINE_CAPY_FEMALE to "Capy หญิง",
                        CapyNanoTtsEngine.ENGINE_ANDROID to "Android เดิม"
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.offlineTtsEngine == mode,
                            onClick = { vm.updateSettings { it.copy(offlineTtsEngine = mode) } },
                            label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Text(
                    "ใช้ Capy Nano TTS v0.3 ออฟไลน์สำหรับตอบกลับตอนโควตาเต็ม / ประกาศแจ้งเตือนราคาทอง / กระจายเสียงออกบอร์ดรองทุกห้อง (หากไม่พร้อมจะสลับกลับ Android TTS อัตโนมัติ)",
                    fontSize = 10.sp,
                    color = BkColors.TextSecondary
                )
            }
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
                OutlinedButton(
                    onClick = { vm.testOfflineTtsNow(alsoBroadcast = false) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("ทดสอบเสียงมือถือ", fontSize = 11.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = { vm.testOfflineTtsNow(alsoBroadcast = true) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Campaign, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("ออกบอร์ดรอง", fontSize = 11.sp, maxLines = 1)
                }
            }
            Button(onClick = { openLockScreenWakePermissions(context) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("ตั้งค่าสิทธิ์ปลุกจอดับ HyperOS", fontSize = 12.sp)
            }
            Text(
                "เคล็ดลับ HyperOS: แตะ \"สิทธิ์ปลุกจอดับ\" แล้วเปิด \"แสดงบนหน้าจอล็อก\" + \"เปิดหน้าต่างใหม่ขณะทำงานเบื้องหลัง\"",
                fontSize = 10.sp,
                color = BkColors.Amber
            )
        }
    }
    }

    // v2.5.0: Quick Media (YouTube + Offline Ambient + Alarms + Morning Briefing) Card
    if (showMediaAlarm) {
    val musicState by vm.musicState.collectAsState()
    val ambientState by vm.ambientState.collectAsState()
    val savedAlarms = remember(settings.alarmsJson) { BkTimerAlarmHelper.parseAlarmsJson(settings.alarmsJson) }
    var ytQuery by remember { mutableStateOf("") }
    var ambientToSat by remember { mutableStateOf(false) }

    BkHudCard(active = musicState.playing || ambientState.active, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.MusicNote, "เพลง YouTube · เสียงกล่อมนอน · นาฬิกาปลุก · สรุปเช้า", Color(0xFFFF4FD8))

            // Quick YouTube search & play
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = ytQuery,
                    onValueChange = { ytQuery = it },
                    label = { Text("ค้นหาเพลง YouTube", fontSize = 11.sp) },
                    placeholder = { Text("เช่น ก้อนหินละเมอ หรือ Lofi", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val q = ytQuery.trim().ifBlank { "เพลงไทยฟังสบายๆ" }
                        vm.playYouTubeByQuery(q)
                        vm.actionBus.goHome()
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }

            // Offline 24kHz Ambient sounds (Phone or Satellites!)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("เสียงธรรมชาติกล่อมนอน (ออฟไลน์ 30 วิ/30 นาที):", fontSize = 11.sp, color = BkColors.TextSecondary)
                FilterChip(
                    selected = ambientToSat,
                    onClick = { ambientToSat = !ambientToSat },
                    label = { Text(if (ambientToSat) "ออกบอร์ดรอง" else "ออกมือถือ", fontSize = 10.sp) }
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    AmbientSoundKind.RAIN to "🌧️ ฝนตก",
                    AmbientSoundKind.OCEAN to "🌊 ทะเล",
                    AmbientSoundKind.LOFI_PAD to "🎧 Lo-Fi"
                ).forEach { (kind, label) ->
                    val on = ambientState.active && ambientState.kind == kind
                    FilterChip(
                        selected = on,
                        onClick = {
                            if (on) vm.stopAmbientSound()
                            else vm.startAmbientSound(kind, sleepMinutes = 30, toSatellites = ambientToSat)
                        },
                        label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(color = BkColors.Border)

            // Alarms & Morning Briefing quick actions
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.triggerMorningBriefingNow(alsoBroadcast = false) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.WbSunny, contentDescription = null, modifier = Modifier.size(16.dp), tint = BkColors.Amber)
                    Spacer(Modifier.width(4.dp))
                    Text("สรุปตอนเช้า", fontSize = 11.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = { vm.setCountdownTimer(60, "ทดสอบจับเวลา") },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(16.dp), tint = BkColors.Cyan)
                    Spacer(Modifier.width(4.dp))
                    Text("จับเวลา 1 นาที", fontSize = 11.sp, maxLines = 1)
                }
            }

            if (savedAlarms.isNotEmpty()) {
                Text("นาฬิกาปลุกที่ตั้งไว้ (${savedAlarms.size}):", fontSize = 11.sp, color = BkColors.TextSecondary)
                savedAlarms.forEach { al ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "⏰ ${al.timeText} น. · ${al.label}${if (al.daily) " (ทุกวัน)" else ""}",
                                fontSize = 12.sp,
                                color = BkColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Switch(checked = al.enabled, onCheckedChange = { vm.toggleClockAlarm(al.id, it) })
                        IconButton(onClick = { vm.deleteClockAlarm(al.id) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Delete, contentDescription = "ลบ", tint = BkColors.Crimson, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            } else {
                Text(
                    "สั่งด้วยเสียงได้เลย เช่น \"ปลุก 6 โมงครึ่ง\", \"อีก 10 นาทีเตือนปิดแก๊ส\", \"เปิดเพลง...\" หรือ \"สวัสดีตอนเช้า\"",
                    fontSize = 10.sp,
                    color = BkColors.TextSecondary
                )
            }
        }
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
    requireCamera: (() -> Unit) -> Unit,
    onPickGlb: () -> Unit,
    onPickHistory: () -> Unit,
    showAvatars: Boolean = true,
    showLauncher: Boolean = true
) {
    val settings by vm.settings.collectAsState()
    val allAvatars by vm.avatars.collectAsState()
    val selAvatarId by vm.selectedAvatarId.collectAsState()
    val tuning by vm.selectedAvatarTuning.collectAsState()
    val curAv = allAvatars.firstOrNull { it.id == selAvatarId }

    if (showAvatars) {
    BkHudCard(active = true, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.SmartToy, "คลังตัวละคร 3D (${allAvatars.size} ตัว)", BkColors.Cyan)
            Surface(
                color = Color(0xFF07162E),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (settings.useGodot3d) "เอนจิน 3D: Godot 4.4 Pro (แนะนำ!)" else "เอนจิน 3D: Google Filament (เบา)",
                            color = if (settings.useGodot3d) BkColors.Cyan else BkColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (settings.useGodot3d) "รองรับ .glb และ Mixamo .fbx + Auto-Retarget 9 ท่า · ฝนรหัส Matrix · จีบ 2 นิ้วซูม · สั่งเสียงเปลี่ยนหุ่น/ท่า"
                            else "โหมดเบาประหยัดแรม (สลับเป็น Godot 4.4 Pro ได้ทุกเมื่อ)",
                            color = BkColors.TextSecondary,
                            fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = settings.useGodot3d,
                        onCheckedChange = { vm.setUseGodot3d(it) }
                    )
                }
            }
            Surface(
                color = Color(0xFF07162E),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "หุ่นหันมองตามใบหน้าจริง (กล้องหน้า ISP)",
                            color = if (settings.faceTrackingEnabled) BkColors.Emerald else BkColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "ใช้ฮาร์ดแวร์กล้องหน้าจับตำแหน่งใบหน้าแบบประหยัดไฟ (ทำงานเฉพาะอยู่หน้าหุ่น 3D)",
                            color = BkColors.TextSecondary,
                            fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = settings.faceTrackingEnabled,
                        onCheckedChange = { on ->
                            if (on) requireCamera { vm.setFaceTrackingEnabled(true) }
                            else vm.setFaceTrackingEnabled(false)
                        }
                    )
                }
            }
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
                    Text("+ เพิ่ม .glb / .fbx", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { vm.refreshAvatarCatalog() }, modifier = Modifier.weight(1f)) {
                    Text("รีเฟรชคลัง", fontSize = 12.sp)
                }
            }
            if (notice.isNotEmpty()) Text(notice, fontSize = 12.sp, color = BkColors.Amber)
        }
    }
    }

    if (showLauncher) {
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
    requireMic: (() -> Unit) -> Unit,
    showTheme: Boolean = true,
    showAiCamera: Boolean = true,
    showIpCamera: Boolean = true
) {
    val settings by vm.settings.collectAsState()
    if (showTheme) {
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

            HorizontalDivider(color = BkColors.Border)
            Text("จัดวางหน้าจอหลัก (Cinema Hero 86%):", fontSize = 12.sp, color = BkColors.Cyan, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("โหมดโชว์หุ่นเต็มจอ Full-Bleed 86% (แนะนำ)", color = BkColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text("ขยายเวที Godot 3D เต็มหน้าจอ + HUD ลอยกระจกใส", fontSize = 10.sp, color = BkColors.TextSecondary)
                }
                Switch(
                    checked = settings.homeCinemaLayout,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(homeCinemaLayout = on) } }
                )
            }
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("ความทึบพื้นหลังการ์ด HUD (Glass)", fontSize = 11.sp, color = BkColors.TextSecondary)
                    Text("${settings.homeGlassAlphaPct}%", fontSize = 11.sp, color = BkColors.Cyan, fontFamily = FontFamily.Monospace)
                }
                Slider(
                    value = settings.homeGlassAlphaPct.toFloat(),
                    onValueChange = { v -> vm.updateSettings { it.copy(homeGlassAlphaPct = v.roundToInt()) } },
                    valueRange = 0f..85f
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("ซ่อนซับไตเติลอัตโนมัติเวลาเงียบ", color = BkColors.TextPrimary, fontSize = 12.sp)
                    Text("โผล่เฉพาะตอนกำลังพูด/ฟัง เพื่อไม่บังตัวหุ่น", fontSize = 10.sp, color = BkColors.TextSecondary)
                }
                Switch(
                    checked = settings.homeTranscriptAutoHide,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(homeTranscriptAutoHide = on) } }
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("แสดงแถบทางลัด (โทร/ข้อความ/กล้อง/ไฟบ้าน/แอป)", color = BkColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.homeShowQuickDock,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(homeShowQuickDock = on) } }
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("แสดงแถบแอปโปรดบนหน้าหลัก", color = BkColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.homeShowFavoriteApps,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(homeShowFavoriteApps = on) } }
                )
            }

            HorizontalDivider(color = BkColors.Border)
            Button(
                onClick = { vm.actionBus.openScreen(BkScreen.NightStand) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.NightlightRound, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("เปิดโหมดนาฬิกาตั้งโต๊ะกลางคืน (AMOLED Night Stand)")
            }

            HorizontalDivider(color = BkColors.Border)
            Text("พักจอมือถือเป็นนาฬิกา AMOLED อัตโนมัติ (เมื่อไม่ได้แตะหน้าโฮม):", fontSize = 11.sp, color = BkColors.Cyan, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(0 to "ปิด", 60 to "1 นาที", 180 to "3 นาที", 300 to "5 นาที", 600 to "10 นาที").forEach { (sec, lbl) ->
                    FilterChip(
                        selected = settings.phoneIdleClockSec == sec,
                        onClick = { vm.updateSettings { it.copy(phoneIdleClockSec = sec) } },
                        label = { Text(lbl, fontSize = 9.sp, maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("เข้านาฬิกากลางคืน + หรี่แสงจอมือถืออัตโนมัติ", color = BkColors.Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (settings.phoneNightAuto) "ทำงาน ${"%02d".format(settings.phoneNightStartHour)}:00 – ${"%02d".format(settings.phoneNightEndHour)}:00 น. (แสงจอ ${settings.phoneNightBrightnessPct}% · แตะจอตื่นทันที)"
                        else "ปิดอยู่ (แตะปุ่มด้านบนเพื่อเข้าเองได้ตลอดเวลา)",
                        fontSize = 10.sp,
                        color = BkColors.TextSecondary
                    )
                }
                Switch(
                    checked = settings.phoneNightAuto,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(phoneNightAuto = on) } }
                )
            }
            if (settings.phoneNightAuto) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(color = Color(0xFF071A34), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { vm.updateSettings { it.copy(phoneNightStartHour = (it.phoneNightStartHour + 23) % 24) } },
                                modifier = Modifier.size(28.dp)
                            ) { Icon(Icons.Default.Remove, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp)) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("เริ่มกลางคืน", fontSize = 9.sp, color = BkColors.TextSecondary)
                                Text("${"%02d".format(settings.phoneNightStartHour)}:00", fontSize = 12.sp, color = BkColors.TextPrimary, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            }
                            IconButton(
                                onClick = { vm.updateSettings { it.copy(phoneNightStartHour = (it.phoneNightStartHour + 1) % 24) } },
                                modifier = Modifier.size(28.dp)
                            ) { Icon(Icons.Default.Add, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp)) }
                        }
                    }
                    Surface(color = Color(0xFF071A34), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { vm.updateSettings { it.copy(phoneNightEndHour = (it.phoneNightEndHour + 23) % 24) } },
                                modifier = Modifier.size(28.dp)
                            ) { Icon(Icons.Default.Remove, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp)) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("สิ้นสุดกลางคืน", fontSize = 9.sp, color = BkColors.TextSecondary)
                                Text("${"%02d".format(settings.phoneNightEndHour)}:00", fontSize = 12.sp, color = BkColors.TextPrimary, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            }
                            IconButton(
                                onClick = { vm.updateSettings { it.copy(phoneNightEndHour = (it.phoneNightEndHour + 1) % 24) } },
                                modifier = Modifier.size(28.dp)
                            ) { Icon(Icons.Default.Add, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp)) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("ความสว่างจอมือถือตอนกลางคืน", fontSize = 11.sp, color = BkColors.TextSecondary)
                    Text("${settings.phoneNightBrightnessPct}%", fontSize = 11.sp, color = BkColors.Amber, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = settings.phoneNightBrightnessPct.toFloat(),
                    onValueChange = { v -> vm.updateSettings { it.copy(phoneNightBrightnessPct = v.roundToInt()) } },
                    valueRange = 5f..60f
                )
            }

            HorizontalDivider(color = BkColors.Border)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("โหมดห้ามรบกวนตอนนอน (Do Not Disturb)", color = BkColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (settings.dndEnabled) "ปิดเสียงเตือนราคาทอง/ประกาศช่วง ${"%02d".format(settings.dndStartHour)}:00 – ${"%02d".format(settings.dndEndHour)}:00 น. (นาฬิกาปลุกยังดังปกติ)"
                        else "ปิดอยู่ (แจ้งเตือนออกเสียงได้ตลอด 24 ชม.)",
                        fontSize = 10.sp,
                        color = BkColors.TextSecondary
                    )
                }
                Switch(
                    checked = settings.dndEnabled,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(dndEnabled = on) } }
                )
            }
            if (settings.dndEnabled) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(color = Color(0xFF071A34), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { vm.updateSettings { it.copy(dndStartHour = (it.dndStartHour + 23) % 24) } },
                                modifier = Modifier.size(28.dp)
                            ) { Icon(Icons.Default.Remove, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp)) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("เริ่มเงียบ", fontSize = 9.sp, color = BkColors.TextSecondary)
                                Text("${"%02d".format(settings.dndStartHour)}:00", fontSize = 12.sp, color = BkColors.TextPrimary, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            }
                            IconButton(
                                onClick = { vm.updateSettings { it.copy(dndStartHour = (it.dndStartHour + 1) % 24) } },
                                modifier = Modifier.size(28.dp)
                            ) { Icon(Icons.Default.Add, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp)) }
                        }
                    }
                    Surface(color = Color(0xFF071A34), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { vm.updateSettings { it.copy(dndEndHour = (it.dndEndHour + 23) % 24) } },
                                modifier = Modifier.size(28.dp)
                            ) { Icon(Icons.Default.Remove, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp)) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("สิ้นสุดเงียบ", fontSize = 9.sp, color = BkColors.TextSecondary)
                                Text("${"%02d".format(settings.dndEndHour)}:00", fontSize = 12.sp, color = BkColors.TextPrimary, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            }
                            IconButton(
                                onClick = { vm.updateSettings { it.copy(dndEndHour = (it.dndEndHour + 1) % 24) } },
                                modifier = Modifier.size(28.dp)
                            ) { Icon(Icons.Default.Add, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp)) }
                        }
                    }
                }
            }
        }
    }
    }

    val context = LocalContext.current
    val sentryPhotos by vm.sentryPhotos.collectAsState()
    val sentryFront by vm.sentryFrontCamera.collectAsState()
    var previewPhoto by remember { mutableStateOf<File?>(null) }

    if (showAiCamera) {
    BkHudCard(active = visionOn || sentryOn, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Videocam, "กล้อง AI สด & กล้องเฝ้าบ้าน (C1, C6)", BkColors.Cyan)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("กล้อง AI สด (Live Camera Vision แนวตั้งเต็มจอ)", color = BkColors.TextPrimary, fontSize = 13.sp)
                    Text("แสดงภาพสดแนวตั้งใหญ่เต็มเวที + ส่งให้ Gemini Live วิเคราะห์แบบเรียลไทม์", fontSize = 11.sp, color = BkColors.TextSecondary)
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
                        if (sentryOn) "🔴 กำลังเฝ้าตรวจ (${if (sentryFront) "กล้องหน้า" else "กล้องหลัง"}) • เก็บภาพแล้ว ${sentryPhotos.size} รูป"
                        else "ปิดอยู่ (${if (sentryFront) "กล้องหน้า" else "กล้องหลัง"}) • เก็บภาพแล้ว ${sentryPhotos.size} รูป",
                        fontSize = 11.sp,
                        color = if (sentryOn) BkColors.Crimson else BkColors.TextSecondary
                    )
                }
                Switch(
                    checked = sentryOn,
                    onCheckedChange = { on -> requireCamera { vm.setSentryEnabled(on) } }
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = sentryFront,
                    onClick = { vm.setSentryFrontCamera(true) },
                    label = { Text("กล้องหน้า (แนะนำเวลาตั้งจอ)", fontSize = 11.sp, maxLines = 1) },
                    modifier = Modifier.weight(1.2f)
                )
                FilterChip(
                    selected = !sentryFront,
                    onClick = { vm.setSentryFrontCamera(false) },
                    label = { Text("กล้องหลัง", fontSize = 11.sp, maxLines = 1) },
                    modifier = Modifier.weight(0.8f)
                )
            }

            Surface(color = Color(0xFF06162E), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    "📁 ที่เก็บภาพ: แกลเลอรีมือถือ → อัลบั้ม \"${vm.cameraEngine.publicGalleryPathLabel()}\"\n🌐 ดูภาพย้อนหลังผ่านเว็บมือถือหลักได้ที่ BK Web Studio (:8080)",
                    color = BkColors.Emerald,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(10.dp)
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { requireCamera { vm.captureSentrySnapshotNow() } },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("ถ่ายทดสอบ", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val i = Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(i)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("เปิดแกลเลอรี", fontSize = 11.sp)
                }
                if (sentryPhotos.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { vm.clearAllSentryPhotos() },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "ล้างภาพ", tint = BkColors.Crimson, modifier = Modifier.size(16.dp))
                    }
                }
            }

            if (sentryPhotos.isEmpty()) {
                Text(
                    "ยังไม่มีภาพที่จับได้ — เปิดสวิตช์กล้องเฝ้าบ้าน หรือกด \"ถ่ายทดสอบ\" เพื่อเช็กว่าภาพเข้าแกลเลอรี Pictures/BK-Sentry ทันที",
                    fontSize = 11.sp,
                    color = BkColors.TextSecondary
                )
            } else {
                Text("ภาพที่บันทึกไว้ในแอพ (แตะเพื่อขยายดู):", fontSize = 11.sp, color = BkColors.Cyan, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sentryPhotos, key = { it.absolutePath }) { file ->
                        val thumb = remember(file.absolutePath, file.lastModified()) {
                            runCatching {
                                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                                BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
                            }.getOrNull()
                        }
                        val timeLbl = remember(file.lastModified()) {
                            SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(file.lastModified()))
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(86.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF040D1D))
                                .border(1.dp, BkColors.Border, RoundedCornerShape(8.dp))
                                .clickable { previewPhoto = file }
                                .padding(4.dp)
                        ) {
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb,
                                    contentDescription = file.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(6.dp))
                                )
                            } else {
                                Box(Modifier.fillMaxWidth().height(104.dp), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.BrokenImage, contentDescription = null, tint = BkColors.TextSecondary)
                                }
                            }
                            Text(timeLbl, fontSize = 9.sp, color = BkColors.TextSecondary, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
                        }
                    }
                }
            }
        }
    }
    }

    // v2.6.1: User-Configurable EZVIZ / RTSP IP Cameras
    if (showIpCamera) {
    val savedEzvizCams = remember(settings.ezvizCamerasJson) {
        BkEzvizCameraHelper.parseCamerasJson(settings.ezvizCamerasJson)
    }
    var editingCamId by remember { mutableStateOf<String?>(null) }
    var ezName by remember { mutableStateOf("") }
    var ezIp by remember { mutableStateOf("") }
    var ezUser by remember { mutableStateOf("admin") }
    var ezPass by remember { mutableStateOf("") }
    var showEzPass by remember { mutableStateOf(true) }
    var ezPort by remember { mutableStateOf("554") }
    var ezPath by remember { mutableStateOf("/h264_stream") }
    var ezCustomUrl by remember { mutableStateOf("") }

    BkHudCard(active = savedEzvizCams.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.VideoCameraFront, "กล้องวงจรปิด IP / RTSP (${savedEzvizCams.size} ตัว)", BkColors.Cyan)
            Text(
                "รองรับ EZVIZ ทุกรุ่น (C6N เก่า/ใหม่, กล้องภายนอก C3/C3W/C3N/C8C/H3/H8), TP-Link Tapo, Hikvision/HiLook DVR, Dahua/Imou และ ONVIF/RTSP ทุกยี่ห้อ (สลับ Direct/Proxy/UDP อัตโนมัติ)",
                fontSize = 11.sp,
                color = BkColors.TextSecondary
            )

            if (savedEzvizCams.isNotEmpty()) {
                savedEzvizCams.forEach { cam ->
                    Surface(
                        color = Color(0xFF06162E),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("📹 ${cam.name}", color = BkColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(cam.safeDisplayUrl(), color = BkColors.Cyan, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(
                                    onClick = { vm.openEzvizCamera(cam) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("ดูสด", fontSize = 11.sp)
                                }
                                IconButton(
                                    onClick = {
                                        editingCamId = cam.id
                                        ezName = cam.name
                                        ezIp = cam.ip
                                        ezUser = cam.username
                                        ezPass = cam.password
                                        ezPort = cam.port.toString()
                                        ezPath = cam.streamPath
                                        ezCustomUrl = cam.customRtspUrl
                                        showEzPass = true
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "แก้ไข", tint = BkColors.Amber, modifier = Modifier.size(16.dp))
                                }
                                IconButton(onClick = { vm.deleteEzvizCamera(cam.id) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Default.Delete, contentDescription = "ลบ", tint = BkColors.Crimson, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = BkColors.Border)
            Text(
                if (editingCamId != null) "กำลังแก้ไขกล้อง \"$ezName\":" else "เพิ่มกล้อง IP / RTSP ใหม่:",
                fontSize = 11.sp,
                color = if (editingCamId != null) BkColors.Amber else BkColors.Cyan,
                fontWeight = FontWeight.SemiBold
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = ezName,
                    onValueChange = { ezName = it },
                    label = { Text("ชื่อกล้อง", fontSize = 11.sp) },
                    placeholder = { Text("เช่น หน้าบ้าน", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = ezIp,
                    onValueChange = { ezIp = it },
                    label = { Text("IP กล้อง", fontSize = 11.sp) },
                    placeholder = { Text("192.168.1.116", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1.1f)
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = ezUser,
                    onValueChange = { ezUser = it },
                    label = { Text("ชื่อผู้ใช้", fontSize = 11.sp) },
                    placeholder = { Text("admin", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(0.78f)
                )
                OutlinedTextField(
                    value = ezPass,
                    onValueChange = { ezPass = it },
                    label = { Text("รหัสผ่าน / รหัส 6 ตัว", fontSize = 10.sp) },
                    placeholder = { Text("ABCDEF", fontSize = 11.sp) },
                    visualTransformation = if (showEzPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showEzPass = !showEzPass }, modifier = Modifier.size(28.dp)) {
                            Icon(
                                if (showEzPass) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                contentDescription = "แสดง/ซ่อนรหัส",
                                tint = BkColors.Cyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1.22f)
                )
                OutlinedTextField(
                    value = ezPort,
                    onValueChange = { ezPort = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("พอร์ต", fontSize = 11.sp) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(0.55f)
                )
            }
            Text("เลือกยี่ห้อ / โปรไฟล์สตรีม (แตะเพื่อเติมอัตโนมัติ):", fontSize = 10.sp, color = BkColors.TextSecondary)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BkEzvizCameraHelper.MULTI_BRAND_PRESETS.forEach { preset ->
                    FilterChip(
                        selected = ezPath == preset.path && ezCustomUrl.isBlank(),
                        onClick = { ezPath = preset.path; ezCustomUrl = "" },
                        label = { Text(preset.label, fontSize = 10.sp, maxLines = 1) }
                    )
                }
            }
            OutlinedTextField(
                value = ezPath,
                onValueChange = { ezPath = it; if (ezCustomUrl.isNotBlank()) ezCustomUrl = "" },
                label = { Text("เส้นทางสตรีม (Stream Path — แก้เลขช่อง DVR ได้)", fontSize = 10.sp) },
                placeholder = { Text("/h264_stream หรือ /stream1 หรือ /Streaming/Channels/101", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = ezCustomUrl,
                onValueChange = { ezCustomUrl = it },
                label = { Text("หรือวาง RTSP URL เต็มเอง (ไม่บังคับ)", fontSize = 10.sp) },
                placeholder = { Text("rtsp://user:pass@192.168.1.157:554/Streaming/Channels/101", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (editingCamId != null) {
                    OutlinedButton(
                        onClick = {
                            editingCamId = null
                            ezName = ""; ezIp = ""; ezUser = "admin"; ezPass = ""; ezCustomUrl = ""
                        },
                        modifier = Modifier.weight(0.45f)
                    ) {
                        Text("ยกเลิก", fontSize = 12.sp)
                    }
                }
                Button(
                    onClick = {
                        val ipClean = ezIp.trim()
                        val customClean = ezCustomUrl.trim()
                        if (ipClean.isNotEmpty() || customClean.startsWith("rtsp://", ignoreCase = true)) {
                            val cam = BkIpCamera(
                                id = editingCamId ?: "ez_${System.currentTimeMillis()}",
                                name = ezName.trim().ifBlank { "กล้องหน้าบ้าน" },
                                ip = ipClean,
                                username = ezUser.trim().ifBlank { "admin" },
                                password = ezPass.trim(),
                                port = ezPort.toIntOrNull() ?: 554,
                                streamPath = ezPath.trim().ifBlank { "/h264_stream" },
                                customRtspUrl = customClean
                            )
                            vm.saveEzvizCamera(cam)
                            editingCamId = null
                            ezName = ""; ezIp = ""; ezUser = "admin"; ezPass = ""; ezCustomUrl = ""
                        }
                    },
                    enabled = ezIp.isNotBlank() || ezCustomUrl.trim().startsWith("rtsp://", ignoreCase = true),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(if (editingCamId != null) Icons.Default.Save else Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (editingCamId != null) "บันทึกการแก้ไข" else "บันทึกกล้อง IP", fontSize = 12.sp)
                }
            }
            Text(
                "สั่งด้วยเสียงได้เลย: \"เปิดดูกล้องหน้าบ้าน\" หรือ \"ดูกล้องหน้าบ้านให้หน่อย มีใครมาไหม\"",
                fontSize = 10.sp,
                color = BkColors.Emerald
            )
        }
    }
    }

    previewPhoto?.let { file ->
        val fullBmp = remember(file.absolutePath) {
            runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
        }
        AlertDialog(
            onDismissRequest = { previewPhoto = null },
            containerColor = Color(0xF506142A),
            title = {
                Column {
                    Text(file.name, fontSize = 13.sp, color = BkColors.Cyan, fontWeight = FontWeight.Bold)
                    Text("Pictures/BK-Sentry", fontSize = 10.sp, color = BkColors.Emerald)
                }
            },
            text = {
                if (fullBmp != null) {
                    Image(
                        bitmap = fullBmp,
                        contentDescription = file.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(10.dp))
                    )
                } else {
                    Text("เปิดไฟล์ภาพไม่สำเร็จ", color = BkColors.Amber)
                }
            },
            confirmButton = {
                TextButton(onClick = { previewPhoto = null }) { Text("ปิด") }
            },
            dismissButton = {
                TextButton(onClick = {
                    vm.deleteSentryPhoto(file)
                    previewPhoto = null
                }) { Text("ลบภาพนี้", color = BkColors.Crimson) }
            }
        )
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
// PAGE 11: IN-APP ESP32 WI-FI OTA (BOARD PICKER + VERSION CHECK) & USB-OTG FLASHER
// =========================================================================
@Composable
private fun EspFlasherSettingsPage(vm: JavitViewModel) {
    val usbBoards by vm.usbBoards.collectAsState()
    val progress by vm.flashProgress.collectAsState()
    val satPeers by vm.satellitePeers.collectAsState()
    val boardConfigs by vm.boardConfigs.collectAsState()
    val latestVersions by vm.latestBoardVersions.collectAsState()
    val latestReleases by vm.latestBoardReleases.collectAsState()
    val boardBusy by vm.boardConfigBusy.collectAsState()
    val notice by vm.notice.collectAsState()

    LaunchedEffect(Unit) {
        vm.refreshUsbBoards()
        vm.refreshAllSatelliteConfigs()
    }

    var customOffsetFactory by remember { mutableStateOf(true) }
    var selectedBoardIp by remember(satPeers) {
        mutableStateOf(satPeers.firstOrNull { it.isOnline() }?.ip ?: satPeers.firstOrNull()?.ip ?: "")
    }
    var otaIpInput by remember(selectedBoardIp) { mutableStateOf(selectedBoardIp) }
    var showGuide by remember { mutableStateOf(false) }

    val usbBinPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.flashCustomBinUsb(uri, if (customOffsetFactory) 0x0L else 0x10000L)
    }
    val otaBinPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.flashCustomBinWifiOta(otaIpInput, uri)
    }

    // 1. WI-FI OTA BOARD PICKER + LIVE FIRMWARE VERSION CHECKER
    BkHudCard(active = satPeers.any { it.isOnline() } || progress.running, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionHeader(Icons.Default.Wifi, "อัปเดตไร้สาย Wi-Fi OTA (เลือกบอร์ด)", BkColors.Cyan)
                OutlinedButton(
                    onClick = { vm.refreshAllSatelliteConfigs() },
                    enabled = !boardBusy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text(if (boardBusy) "กำลังเช็ก..." else "เช็กเวอร์ชัน", fontSize = 11.sp) }
            }

            if (satPeers.isEmpty()) {
                Text(
                    "ยังไม่พบบอร์ดรองในวง Wi-Fi — เปิดบอร์ด ES3C28P หรือ S3 Super Mini ใน Wi-Fi เดียวกัน บอร์ดจะโผล่ให้เลือกตรงนี้อัตโนมัติ (หรือกรอก IP ด้านล่าง)",
                    fontSize = 11.sp,
                    color = BkColors.TextSecondary,
                    lineHeight = 16.sp
                )
            } else {
                Text("แตะเลือกบอร์ดที่ต้องการอัปเดต:", fontSize = 11.sp, color = BkColors.TextSecondary)
                satPeers.forEach { peer ->
                    val cfg = boardConfigs[peer.ip]
                    val boardType = cfg?.boardType ?: if (peer.label.contains("ES3C28P", ignoreCase = true)) {
                        SatelliteBoardConfig.BOARD_ES3C28P
                    } else {
                        SatelliteBoardConfig.BOARD_S3_MINI
                    }
                    val curVer = cfg?.firmwareVersion?.ifBlank { peer.firmwareVersion } ?: peer.firmwareVersion
                    val latestVer = latestVersions[boardType]
                        ?: BkEspFlasher.catalogForBoardType(boardType)?.latestVersion.orEmpty()
                    val hasUpdate = curVer.isNotBlank() && latestVer.isNotBlank() &&
                        SatelliteRemoteClient.compareSemver(curVer, latestVer) < 0
                    val upToDate = curVer.isNotBlank() && latestVer.isNotBlank() &&
                        SatelliteRemoteClient.compareSemver(curVer, latestVer) >= 0
                    val isSelected = otaIpInput.trim() == peer.ip

                    Surface(
                        color = if (isSelected) BkColors.Cyan.copy(alpha = 0.16f) else Color(0xFF06162E),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) BkColors.Cyan else BkColors.Border,
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                selectedBoardIp = peer.ip
                                otaIpInput = peer.ip
                                if (cfg == null) vm.fetchSatelliteConfig(peer.ip, peer.label, peer.firmwareVersion)
                            }
                    ) {
                        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${if (peer.isOnline()) "🟢" else "⚪"} ${cfg?.name ?: peer.label}",
                                    color = if (isSelected) BkColors.Cyan else BkColors.TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    when {
                                        hasUpdate -> "✨ มีเวอร์ชันใหม่!"
                                        upToDate -> "✅ ล่าสุดแล้ว"
                                        else -> "แตะเช็กเวอร์ชัน"
                                    },
                                    color = when {
                                        hasUpdate -> BkColors.Amber
                                        upToDate -> BkColors.Emerald
                                        else -> BkColors.TextSecondary
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                "${cfg?.boardDisplayName() ?: boardType} · IP: ${peer.ip}",
                                fontSize = 11.sp,
                                color = BkColors.TextSecondary,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                "เวอร์ชันปัจจุบัน: ${if (curVer.isNotBlank()) "v$curVer" else "กำลังอ่าน..."}  →  ล่าสุด: ${if (latestVer.isNotBlank()) "v$latestVer" else "-"}",
                                fontSize = 11.sp,
                                color = if (hasUpdate) BkColors.Amber else BkColors.Emerald,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            // Matched 1-Tap OTA Action for the selected board
            val selCfg = boardConfigs[otaIpInput.trim()]
            val selPeer = satPeers.firstOrNull { it.ip == otaIpInput.trim() }
            val selType = selCfg?.boardType ?: if (selPeer?.label?.contains("ES3C28P", ignoreCase = true) == true) {
                SatelliteBoardConfig.BOARD_ES3C28P
            } else if (selPeer != null) {
                SatelliteBoardConfig.BOARD_S3_MINI
            } else {
                SatelliteBoardConfig.BOARD_ES3C28P
            }
            val rawCatalog = BkEspFlasher.catalogForBoardType(selType)
            val matchedCatalog = rawCatalog?.let { BkEspFlasher.resolveWithRelease(it, latestReleases[selType]) }
            val canWifiOta = selCfg?.otaSupported ?: (selType == SatelliteBoardConfig.BOARD_ES3C28P)

            if (otaIpInput.isNotBlank() && matchedCatalog != null) {
                val latestV = latestVersions[selType] ?: matchedCatalog.latestVersion
                if (canWifiOta && matchedCatalog.otaAppUrl != null) {
                    Button(
                        onClick = { vm.downloadAndFlashCatalogOta(otaIpInput, matchedCatalog) },
                        enabled = !progress.running,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("🚀 อัปเดต Wi-Fi OTA v$latestV ให้ ${selCfg?.name ?: selPeer?.label ?: otaIpInput}", fontSize = 12.sp)
                    }
                } else {
                    Text(
                        "บอร์ด ${selCfg?.boardDisplayName() ?: "ESP32-S3 Super Mini"} (Flash 4MB + คำปลุก 3 คำ) อัปเดตผ่านสาย USB-OTG บนมือถือได้ทันทีโดยไม่ต้องต่อคอม (ระบบดึงไฟล์ v$latestV ล่าสุดจาก GitHub อัตโนมัติแล้ว!)",
                        fontSize = 11.sp,
                        color = BkColors.Amber,
                        lineHeight = 16.sp
                    )
                    Button(
                        onClick = { vm.downloadAndFlashCatalogUsb(matchedCatalog) },
                        enabled = !progress.running,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("⚡ ดาวน์โหลด & แฟลช S3 Super Mini v$latestV (USB-OTG)", fontSize = 12.sp)
                    }
                }
            }

            // Fallback manual IP + custom -app.bin OTA picker
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = otaIpInput,
                    onValueChange = { otaIpInput = it },
                    label = { Text("IP บอร์ด (เลือกด้านบนหรือพิมพ์เอง)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = { otaBinPicker.launch(arrayOf("*/*")) },
                    enabled = !progress.running && otaIpInput.isNotBlank()
                ) { Text("เลือก .bin") }
            }

            // Shared Live Progress Bar (for BOTH Wi-Fi OTA and USB-OTG!)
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

    // 2. Live USB-OTG Board Detection
    BkHudCard(active = usbBoards.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionHeader(Icons.Default.Usb, "แฟลชผ่านสาย USB-OTG (ครั้งแรก/กู้บอร์ด)", BkColors.Emerald)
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
        }
    }

    // 3. Built-in Firmware Catalog (1-Tap Download & Flash!)
    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Memory, "คลังเฟิร์มแวร์พร้อมแฟลช (${BkEspFlasher.FIRMWARE_CATALOG.size} รุ่น)", BkColors.Cyan)
            BkEspFlasher.FIRMWARE_CATALOG.forEach { rawItem ->
                val item = remember(latestReleases, rawItem.id) {
                    BkEspFlasher.resolveWithRelease(rawItem, latestReleases[rawItem.boardType])
                }
                val cached = remember(progress.done, item.fileName) { vm.espFlasher.cachedFirmwareFile(item) }
                val latestTag = item.latestVersion.ifBlank { latestVersions[item.boardType].orEmpty() }
                Surface(color = Color(0xFF06162E), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(item.titleTh, color = BkColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            if (latestTag.isNotBlank()) {
                                Text("v$latestTag", color = BkColors.Emerald, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            }
                        }
                        Text(item.boardTh, color = BkColors.TextPrimary, fontSize = 11.sp)
                        Text(item.descriptionTh, color = BkColors.TextSecondary, fontSize = 11.sp, lineHeight = 15.sp)
                        Text(
                            if (cached != null) "✅ โหลดแล้ว: ${item.fileName} (${cached.length() / 1024} KB)"
                            else "☁️ ล่าสุดจาก GitHub: ${item.fileName}",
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

    // 4. Flash Custom .bin via USB-OTG
    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.UploadFile, "เลือกไฟล์ .bin เอง (USB-OTG)", BkColors.Sky)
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
                        "  • บอร์ดจะปล่อย Wi-Fi ชื่อ \"BK-ES3C28P-Setup\" ให้เชื่อมแล้วเปิด http://192.168.4.1 เพื่อเลือก Wi-Fi บ้าน\n" +
                        "  • บอร์ดจะค้นหามือถือ BK อัตโนมัติผ่าน UDP :47810 แตะหน้าจอ 2.8\" กดปุ่ม GPIO 21↔GND หรือปุ่ม BOOT เพื่อพูดคุยได้ทันที!\n\n" +
                        "3) ตารางต่อสาย ESP32-S3 Super Mini (บอร์ดรอง v0.5.2):\n" +
                        "  • ไมค์ INMP441: SCK→GP4, WS→GP5, SD→GP6, L/R→GND, VDD→3.3V\n" +
                        "  • แอมป์ MAX98357A: BCLK→GP7, LRC→GP8, DIN→GP9, SD→GP10, VIN→5V\n" +
                        "  • จอ OLED 0.96\" SSD1306: SDA→GP11, SCL→GP12, VCC→3.3V\n" +
                        "  • ปุ่มกดพูด PTT: GP1 ↔ GND · LED สถานะ: GP48 (บนบอร์ด)",
                    fontSize = 11.sp,
                    color = BkColors.TextPrimary,
                    lineHeight = 17.sp
                )
            }
        }
    }
}

// =========================================================================
// PAGE 8: MULTI-SATELLITE UDP HUB + IN-APP BOARD REMOTE CONFIG + LEGACY ESP32
// =========================================================================
@Composable
private fun SatelliteEsp32SettingsPage(
    vm: JavitViewModel,
    status: ConnectionStatus,
    state: DeviceState,
    savedHost: String,
    savedKey: String,
    boards: List<DiscoveredBoard>,
    scanning: Boolean,
    onOpenOtaFlasher: () -> Unit = {},
    showSatellites: Boolean = true,
    showTwincoreLegacy: Boolean = true
) {
    val settings by vm.settings.collectAsState()
    val satPeers by vm.satellitePeers.collectAsState()
    val satRunning by vm.satelliteRunning.collectAsState()
    val boardConfigs by vm.boardConfigs.collectAsState()
    val latestVersions by vm.latestBoardVersions.collectAsState()
    val boardBusy by vm.boardConfigBusy.collectAsState()
    val notice by vm.notice.collectAsState()

    var satKeyInput by remember(settings.satelliteKey) { mutableStateOf(settings.satelliteKey) }
    var ipText by remember(savedHost) { mutableStateOf(savedHost) }
    var keyText by remember(savedKey) { mutableStateOf(savedKey) }
    var editingBoardIp by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(satPeers.size) {
        if (satPeers.isNotEmpty()) vm.refreshAllSatelliteConfigs()
    }

    if (showSatellites) {
    BkHudCard(active = satRunning && satPeers.any { it.isOnline() }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionHeader(Icons.Default.Sensors, "ศูนย์บอร์ดรอง ESP32 (UDP 47810)", BkColors.Cyan)
                OutlinedButton(
                    onClick = { vm.refreshAllSatelliteConfigs() },
                    enabled = !boardBusy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text(if (boardBusy) "กำลังอ่าน..." else "รีเฟรชบอร์ด", fontSize = 11.sp) }
            }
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
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("ประกาศแจ้งเตือน / Routine / ราคาทอง ออกทุกบอร์ด", color = BkColors.TextPrimary, fontSize = 12.sp)
                    Text("ส่งเสียงประกาศพร้อมกันทุกบอร์ดรองที่ออนไลน์อยู่", color = BkColors.TextSecondary, fontSize = 10.sp)
                }
                Switch(
                    checked = settings.satelliteBroadcastAlerts,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(satelliteBroadcastAlerts = on) } }
                )
            }
            if (satPeers.any { it.isOnline() }) {
                OutlinedButton(
                    onClick = { vm.broadcastAnnouncementToSatellites("ทดสอบระบบประกาศเสียงออกบอร์ดรองทุกตัวในบ้านครับ") },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Campaign, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("📢 ทดสอบประกาศเสียงออกบอร์ดรองทุกตัว", fontSize = 11.sp)
                }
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
            if (notice.isNotEmpty()) {
                Text(notice, fontSize = 11.sp, color = BkColors.Emerald)
            }

            if (satPeers.isNotEmpty()) {
                HorizontalDivider(color = BkColors.Border)
                Text("บอร์ดรองที่เชื่อมต่อ (แตะเพื่อตั้งค่าคำปลุก/หมุนจอ/ปรับแสงจากแอพได้เลย):", fontSize = 11.sp, color = BkColors.Cyan)
                satPeers.forEach { p ->
                    val on = p.isOnline()
                    val cfg = boardConfigs[p.ip]
                    val boardType = cfg?.boardType ?: if (p.label.contains("ES3C28P", ignoreCase = true)) {
                        SatelliteBoardConfig.BOARD_ES3C28P
                    } else {
                        SatelliteBoardConfig.BOARD_S3_MINI
                    }
                    val curVer = cfg?.firmwareVersion?.ifBlank { p.firmwareVersion } ?: p.firmwareVersion
                    val latestVer = latestVersions[boardType]
                        ?: BkEspFlasher.catalogForBoardType(boardType)?.latestVersion.orEmpty()
                    val hasUpdate = curVer.isNotBlank() && latestVer.isNotBlank() &&
                        SatelliteRemoteClient.compareSemver(curVer, latestVer) < 0
                    val isEditing = editingBoardIp == p.ip

                    val roomTag = vm.satelliteRoomFor(p.ip)
                    Surface(
                        color = if (isEditing) BkColors.Cyan.copy(alpha = 0.14f) else Color(0xFF06162E),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, if (isEditing) BkColors.Cyan else BkColors.Border, RoundedCornerShape(10.dp))
                    ) {
                        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${if (on) "🟢" else "⚪"} ${cfg?.name ?: p.label}" + if (roomTag.isNotBlank()) " · [$roomTag]" else "",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (on) BkColors.Emerald else BkColors.TextSecondary
                                    )
                                    Text(
                                        "${p.ip} · FW: ${if (curVer.isNotBlank()) "v$curVer" else "?"} ${if (hasUpdate) "→ ✨ v$latestVer" else if (latestVer.isNotBlank()) "(ล่าสุด)" else ""}",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (hasUpdate) BkColors.Amber else BkColors.TextSecondary
                                    )
                                }
                                Text("MIC ${p.micRxPkts} / SPK ${p.spkTxPkts}", fontSize = 10.sp, color = BkColors.TextSecondary, fontFamily = FontFamily.Monospace)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = {
                                        if (isEditing) {
                                            editingBoardIp = null
                                        } else {
                                            editingBoardIp = p.ip
                                            vm.fetchSatelliteConfig(p.ip, p.label, p.firmwareVersion)
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.weight(1.2f)
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isEditing) "ซ่อนตั้งค่า" else "ตั้งค่าบอร์ด", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = { vm.beepSatellite(p.ip) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) { Text("🔔 เสียง", fontSize = 11.sp) }
                                OutlinedButton(
                                    onClick = onOpenOtaFlasher,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) { Text(if (hasUpdate) "✨ OTA" else "OTA", fontSize = 11.sp, color = if (hasUpdate) BkColors.Amber else BkColors.Cyan) }
                            }
                        }
                    }

                    // Inline Remote Config Editor right below the selected board!
                    if (isEditing) {
                        val liveCfg = cfg ?: SatelliteBoardConfig(ip = p.ip, boardType = boardType, name = p.label)
                        SatelliteRemoteConfigEditor(
                            initialCfg = liveCfg,
                            initialRoom = vm.satelliteRoomFor(p.ip),
                            busy = boardBusy,
                            onSave = { updated -> vm.saveSatelliteConfig(updated) },
                            onSaveRoom = { newRoom -> vm.setSatelliteRoom(p.ip, newRoom) },
                            onBeep = { vm.beepSatellite(p.ip) },
                            onReboot = { vm.rebootSatellite(p.ip) },
                            onOpenOta = onOpenOtaFlasher
                        )
                    }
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
    }

    if (showTwincoreLegacy) {
    val twincoreState by vm.twincoreLinkState.collectAsState()
    BkHudCard(active = twincoreState.isLinked(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Tv, "จอโต๊ะคอม TWINCORE (3 จอ + WS2812 + ปุ่มทัช)", BkColors.Emerald)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    val linked = twincoreState.isLinked()
                    Text("เปิดการเชื่อมต่อ 2 ทางผ่าน Wi-Fi", color = BkColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (linked) "🟢 เชื่อมต่อแล้ว (${twincoreState.peerIp}) · UDP :37022 / :37023"
                        else "ส่งสถานะ AI, เพลง, ทองไทย 96.5%, BTC, น้ำมัน G95, Tuya, Timer ไปยังบอร์ด TWINCORE",
                        color = if (linked) BkColors.Emerald else BkColors.TextSecondary,
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = settings.twincoreEnabled,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(twincoreEnabled = on) } }
                )
            }
            if (settings.twincoreEnabled) {
                Button(
                    onClick = { vm.sendTwincoreTestPulse() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Tv, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("🖥️ ทดสอบส่งข้อมูล & Pop-up ไปจอ TWINCORE", fontSize = 12.sp)
                }
            }
            Text(
                "แตะปุ่ม TTP223: 1 ครั้ง = โบกมือ/สลับหน้า · 2 ครั้ง = Play/Pause เพลงหรือปิดเสียงปลุก · ค้าง 1 วิ = ปรับแสงไฟ",
                fontSize = 10.sp,
                color = BkColors.TextSecondary
            )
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
    onRestoreZip: () -> Unit,
    showWebStudio: Boolean = true,
    showBackup: Boolean = true
) {
    val settings by vm.settings.collectAsState()
    var copiedMsg by remember { mutableStateOf("") }

    if (showWebStudio) {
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
    }

    if (showBackup) {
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
}

// =========================================================================
// PAGE 10: FULL-SCREEN DATA LOG VIEWER (`bk_log.jsonl`)
// =========================================================================
@Composable
private fun DataLogSettingsPage(vm: JavitViewModel, context: Context) {
    val logs by vm.eventLog.entries.collectAsState()
    var copiedBanner by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("ALL") }

    val filtered = remember(logs, selectedFilter) {
        when (selectedFilter) {
            "ALL" -> logs
            "ERR" -> logs.filter { it.level == "ERR" || it.level == "WARN" }
            "PERF" -> logs.filter { it.tag == "PERF" || it.tag == "THERMAL" || it.tag == "NET" }
            "GODOT" -> logs.filter { it.tag == "GODOT" || it.tag == "avatar3d" }
            "LIVE" -> logs.filter { it.tag == "LIVE" || it.tag == "GEMINI" || it.tag == "VOICE" }
            "SAT" -> logs.filter { it.tag == "SAT" || it.tag == "OTA" }
            else -> logs.filter { it.tag == selectedFilter }
        }
    }

    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(Icons.Default.Terminal, "Data Log ระบบ (${filtered.size}/${logs.size} รายการ)", BkColors.Sky)
            Text(
                "เก็บไฟล์ bk_log.jsonl อัตโนมัติ (หมุนเวียน 512 KB · รวม PERF/ความร้อน/Godot/Tuya/Crash · ไม่เก็บ API Key)",
                fontSize = 11.sp,
                color = BkColors.TextSecondary
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val filters = listOf(
                    "ALL" to "ทั้งหมด",
                    "ERR" to "ERR/WARN",
                    "PERF" to "CPU/ร้อน",
                    "GODOT" to "Godot 3D",
                    "LIVE" to "AI/เสียง",
                    "TUYA" to "Tuya",
                    "SAT" to "บอร์ด/OTA",
                    "ROUTER" to "Router"
                )
                items(filters) { (key, label) ->
                    FilterChip(
                        selected = selectedFilter == key,
                        onClick = { selectedFilter = key },
                        label = { Text(label, fontSize = 10.sp) }
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val export = if (selectedFilter == "ALL") vm.eventLog.exportText()
                        else filtered.joinToString("\n") { it.formatLine() }
                        cm?.setPrimaryClip(ClipData.newPlainText("BK Data Log", export))
                        copiedBanner = "คัดลอก Log ${filtered.size} บรรทัดแล้ว"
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
                    if (filtered.isEmpty()) {
                        Text("ยังไม่มีบันทึกเหตุการณ์ในหมวดนี้", fontSize = 11.sp, color = BkColors.TextSecondary)
                    } else {
                        filtered.takeLast(100).reversed().forEach { entry ->
                            val c = when {
                                entry.level == "ERR" || entry.tag == "CRASH" -> BkColors.Crimson
                                entry.level == "WARN" || entry.tag == "THERMAL" -> BkColors.Amber
                                entry.tag == "GODOT" || entry.tag == "GEMINI" || entry.tag == "LIVE" -> BkColors.Cyan
                                entry.tag == "PERF" || entry.tag == "WEB" || entry.tag == "ROUTER" -> BkColors.Emerald
                                entry.tag == "TUYA" || entry.tag == "SAT" || entry.tag == "OTA" -> BkColors.Sky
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
private fun SatelliteRemoteConfigEditor(
    initialCfg: SatelliteBoardConfig,
    initialRoom: String = "",
    busy: Boolean,
    onSave: (SatelliteBoardConfig) -> Unit,
    onSaveRoom: (String) -> Unit = {},
    onBeep: () -> Unit,
    onReboot: () -> Unit,
    onOpenOta: () -> Unit
) {
    var draft by remember(initialCfg) { mutableStateOf(initialCfg) }
    var roomDraft by remember(initialRoom, initialCfg.ip) { mutableStateOf(initialRoom) }
    val isEs3c = draft.boardType == SatelliteBoardConfig.BOARD_ES3C28P

    Surface(
        color = Color(0xFF041022),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, BkColors.Cyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("⚙ ตั้งค่า ${draft.boardDisplayName()}", color = BkColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                    if (draft.firmwareVersion.isNotBlank()) "v${draft.firmwareVersion}" else "",
                    color = BkColors.Emerald,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            if (!draft.remoteConfigSupported) {
                Text(
                    "บอร์ดนี้ยังเป็นเฟิร์มแวร์รุ่นเก่า (v${draft.firmwareVersion.ifBlank { "1.4.x" }}) ที่ยังไม่มี API ตั้งค่าจากแอพ — กด \"อัปเดต OTA เป็น v1.5.0\" 1 ครั้ง แล้วจะตั้งคำปลุก/หมุนจอ/ปรับแสงจากแอพนี้ได้ทันที!",
                    fontSize = 11.sp,
                    color = BkColors.Amber,
                    lineHeight = 16.sp
                )
                Button(onClick = onOpenOta, modifier = Modifier.fillMaxWidth()) {
                    Text("🚀 ไปหน้าอัปเดต OTA เป็น v1.5.0")
                }
            } else {
                if (isEs3c) {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { draft = draft.copy(name = it.take(22)) },
                    label = { Text("ชื่อบอร์ด (เช่น ES3C28P ห้องนอน)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 0. Room-Aware Smart Home Binding (stored on BK Phone Hub)
            Text("ชื่อห้องประจำบอร์ด (เวลาสั่ง \"เปิดไฟ\" จะรู้ว่าห้องไหน):", fontSize = 11.sp, color = BkColors.Cyan)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = roomDraft,
                    onValueChange = { roomDraft = it.take(28) },
                    label = { Text("เช่น ห้องนอน / ห้องนั่งเล่น") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = { onSaveRoom(roomDraft) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) { Text("ผูกห้อง", fontSize = 11.sp) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("ห้องนั่งเล่น", "ห้องนอน", "ห้องทำงาน", "ห้องครัว").forEach { r ->
                    FilterChip(
                        selected = roomDraft == r,
                        onClick = {
                            roomDraft = r
                            onSaveRoom(r)
                        },
                        label = { Text(r, fontSize = 9.sp, maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 1. Offline Wake Word Picker
            Text("คำปลุกออฟไลน์ (ESP-SR WakeNet9):", fontSize = 11.sp, color = BkColors.TextSecondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("jarvis" to "Jarvis", "hiesp" to "Hi ESP", "alexa" to "Alexa", "off" to "ปิด").forEach { (wid, wlbl) ->
                    FilterChip(
                        selected = draft.wake == wid,
                        onClick = { draft = draft.copy(wake = wid) },
                        label = { Text(wlbl, fontSize = 10.sp, maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Wake sensitivity
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("ความไวคำปลุก (ค่าน้อย = เรียกติดง่าย)", fontSize = 11.sp, color = BkColors.TextSecondary)
                Text(String.format(Locale.US, "%.2f", draft.wakeThresh), fontSize = 11.sp, color = BkColors.Cyan, fontFamily = FontFamily.Monospace)
            }
            Slider(
                value = draft.wakeThresh.coerceIn(0.20f, 0.90f),
                onValueChange = { draft = draft.copy(wakeThresh = it) },
                valueRange = 0.20f..0.90f,
                steps = 13
            )

            // 2. Screen Rotation
            Text(if (isEs3c) "หมุนหน้าจอ 2.8\" (มีผลทันที):" else "หมุนหน้าจอ OLED 0.96\":", fontSize = 11.sp, color = BkColors.TextSecondary)
            if (isEs3c) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0 to "0° ตั้ง", 1 to "90° ซ้าย", 2 to "180° กลับ", 3 to "270° ขวา").forEach { (rot, rlbl) ->
                        FilterChip(
                            selected = draft.rotation == rot,
                            onClick = { draft = draft.copy(rotation = rot) },
                            label = { Text(rlbl, fontSize = 10.sp, maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = draft.rotation == 0,
                        onClick = { draft = draft.copy(rotation = 0) },
                        label = { Text("0° ปกติ", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = draft.rotation == 2,
                        onClick = { draft = draft.copy(rotation = 2) },
                        label = { Text("180° กลับหัว", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 3. Screen Brightness
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (isEs3c) "ความสว่างหน้าจอ LCD" else "ความสว่างจอ OLED", fontSize = 11.sp, color = BkColors.TextSecondary)
                Text("${draft.brightness}%", fontSize = 11.sp, color = BkColors.Amber, fontWeight = FontWeight.Bold)
            }
            Slider(
                value = draft.brightness.toFloat(),
                onValueChange = { draft = draft.copy(brightness = it.roundToInt()) },
                valueRange = if (isEs3c) 10f..100f else 0f..100f
            )

            if (!isEs3c) {
                // S3 Super Mini LED brightness
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("ความสว่างไฟ LED สถานะ", fontSize = 11.sp, color = BkColors.TextSecondary)
                    Text("${draft.ledBrightness}%", fontSize = 11.sp, color = BkColors.Cyan, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = draft.ledBrightness.toFloat(),
                    onValueChange = { draft = draft.copy(ledBrightness = it.roundToInt()) },
                    valueRange = 0f..100f
                )
            } else {
                // ES3C28P Screensaver Clock+Weather Timer
                Text("โหมดพักจอเป็น นาฬิกา + วันที่ + สภาพอากาศ:", fontSize = 11.sp, color = BkColors.TextSecondary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0 to "ปิด", 15 to "15 วิ", 30 to "30 วิ", 60 to "1 นาที", 120 to "2 นาที").forEach { (sec, slbl) ->
                        FilterChip(
                            selected = draft.idleSec == sec,
                            onClick = { draft = draft.copy(idleSec = sec) },
                            label = { Text(slbl, fontSize = 9.sp, maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                OutlinedTextField(
                    value = draft.city,
                    onValueChange = { draft = draft.copy(city = it.take(28)) },
                    label = { Text("ชื่อเมืองแสดงสภาพอากาศ (อังกฤษ เช่น Sichon)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                // ES3C28P IPS Invert + Mic Gain
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("กลับสีหน้าจอ IPS (พื้นดำแท้)", fontSize = 11.sp, color = BkColors.TextPrimary)
                    Switch(
                        checked = draft.invert,
                        onCheckedChange = { draft = draft.copy(invert = it) }
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("ความไวไมโครโฟนบอร์ด (Mic Gain)", fontSize = 11.sp, color = BkColors.TextSecondary)
                    Text("ระดับ ${draft.micGain}/7", fontSize = 11.sp, color = BkColors.Emerald, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = draft.micGain.toFloat(),
                    onValueChange = { draft = draft.copy(micGain = it.roundToInt()) },
                    valueRange = 0f..7f,
                    steps = 6
                )
            }

            // Shared Auto Night Dimming Schedule (BOTH ES3C28P v1.6.0+ & S3 Super Mini v0.5.2!)
            HorizontalDivider(color = BkColors.Border)

            // Follow-up Conversation Mode (BOTH boards!)
            Text("คุยต่อเนื่องหลัง AI ตอบจบ (ไม่ต้องเรียกคำปลุกซ้ำ):", fontSize = 11.sp, color = BkColors.Cyan, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(0 to "ปิด", 4 to "4 วิ", 6 to "6 วิ", 8 to "8 วิ").forEach { (sec, flbl) ->
                    FilterChip(
                        selected = draft.followUpSec == sec,
                        onClick = { draft = draft.copy(followUpSec = sec) },
                        label = { Text(flbl, fontSize = 10.sp, maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Mesh Auto-Roam (BOTH boards!)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("สลับ Mesh Wi-Fi ตัวใกล้สุดอัตโนมัติ (Auto-Roam)", fontSize = 11.sp, color = BkColors.TextPrimary)
                    Text(
                        if (draft.rssi != 0) "สัญญาณตอนนี้: ${draft.rssi} dBm" + if (draft.bssid.isNotBlank()) " · ${draft.bssid}" else ""
                        else "สแกนหาตัวแรงกว่าเมื่อ RSSI ต่ำกว่า -76 dBm",
                        fontSize = 9.sp,
                        color = BkColors.TextSecondary,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Switch(
                    checked = draft.meshRoam,
                    onCheckedChange = { draft = draft.copy(meshRoam = it) }
                )
            }

            if (isEs3c) {
                // ES3C28P Idle Screen Mode (Clock / Gold-Stock Chart / Auto Rotate) + Tuya Touch Switches
                Text("โหมดหน้าพักจอ 2.8\" (นาฬิกา & กราฟทอง-หุ้น):", fontSize = 11.sp, color = BkColors.Amber, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0 to "นาฬิกา", 1 to "กราฟทอง", 2 to "สลับอัตโนมัติ").forEach { (m, mlbl) ->
                        FilterChip(
                            selected = draft.screenMode == m,
                            onClick = { draft = draft.copy(screenMode = m) },
                            label = { Text(mlbl, fontSize = 10.sp, maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("ปุ่มแตะคุมไฟ Tuya บนจอ 2.8\"", fontSize = 11.sp, color = BkColors.TextPrimary)
                        Text("ปัด/แตะแถบด้านล่างเพื่อเปิด-ปิดไฟบ้านจากจอบอร์ดได้", fontSize = 9.sp, color = BkColors.TextSecondary)
                    }
                    Switch(
                        checked = draft.tuyaTouch,
                        onCheckedChange = { draft = draft.copy(tuyaTouch = it) }
                    )
                }
            }

            HorizontalDivider(color = BkColors.Border)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("หรี่แสงหน้าจออัตโนมัติตอนกลางคืน", fontSize = 12.sp, color = BkColors.Amber, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (draft.nightAuto) "ทำงาน ${"%02d".format(draft.nightStart)}:00 – ${"%02d".format(draft.nightEnd)}:00 น. (ความสว่าง ${draft.nightBright}%)"
                        else "ปิดอยู่",
                        fontSize = 10.sp,
                        color = BkColors.TextSecondary
                    )
                }
                Switch(
                    checked = draft.nightAuto,
                    onCheckedChange = { draft = draft.copy(nightAuto = it) }
                )
            }
            if (draft.nightAuto) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(color = Color(0xFF071A34), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { draft = draft.copy(nightStart = (draft.nightStart + 23) % 24) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Remove, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp))
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("เริ่มกลางคืน", fontSize = 9.sp, color = BkColors.TextSecondary)
                                Text("${"%02d".format(draft.nightStart)}:00", fontSize = 12.sp, color = BkColors.TextPrimary, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            }
                            IconButton(onClick = { draft = draft.copy(nightStart = (draft.nightStart + 1) % 24) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Add, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    Surface(color = Color(0xFF071A34), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { draft = draft.copy(nightEnd = (draft.nightEnd + 23) % 24) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Remove, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp))
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("สิ้นสุดกลางคืน", fontSize = 9.sp, color = BkColors.TextSecondary)
                                Text("${"%02d".format(draft.nightEnd)}:00", fontSize = 12.sp, color = BkColors.TextPrimary, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            }
                            IconButton(onClick = { draft = draft.copy(nightEnd = (draft.nightEnd + 1) % 24) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Add, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("ความสว่างตอนกลางคืน", fontSize = 11.sp, color = BkColors.TextSecondary)
                    Text("${draft.nightBright}%", fontSize = 11.sp, color = BkColors.Amber, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = draft.nightBright.toFloat(),
                    onValueChange = { draft = draft.copy(nightBright = it.roundToInt()) },
                    valueRange = 5f..60f
                )
            }

            // 4. Speaker Volume
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("ความดังลำโพงบอร์ด", fontSize = 11.sp, color = BkColors.TextSecondary)
                Text("${draft.volume}%", fontSize = 11.sp, color = BkColors.Emerald, fontWeight = FontWeight.Bold)
            }
            Slider(
                value = draft.volume.toFloat(),
                onValueChange = { draft = draft.copy(volume = it.roundToInt()) },
                valueRange = 0f..100f
            )

            // Action Buttons
            Button(
                onClick = { onSave(draft) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (busy) "กำลังส่งไปที่บอร์ด..." else "💾 บันทึกส่งไปบอร์ด (มีผลทันที)", fontSize = 12.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onBeep, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("🔔 ทดสอบเสียง", fontSize = 11.sp)
                }
                OutlinedButton(onClick = onReboot, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("🔄 รีสตาร์ตบอร์ด", fontSize = 11.sp)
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

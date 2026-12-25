package com.javit.companion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.javit.companion.data.model.ChatMessage
import com.javit.companion.data.model.ConnectionStatus
import com.javit.companion.data.model.DeviceState
import com.javit.companion.launcher.AppDrawer
import com.javit.companion.launcher.isDefaultHomeLauncher
import com.javit.companion.launcher.openHomeLauncherSettings
import com.javit.companion.ui.centers.MemoryCenter
import com.javit.companion.ui.centers.SmartHomeCenter
import com.javit.companion.ui.centers.TasksCenter
import com.javit.companion.ui.home.BkHome
import com.javit.companion.ui.nav.BkScreen
import com.javit.companion.ui.nav.titleTh
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.bkDarkColorScheme
import com.javit.companion.viewmodel.JavitViewModel

class MainActivity : ComponentActivity() {
    private var homeSignal by mutableIntStateOf(0)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homeSignal++
        applyWindowMode(intent)
    }

    /** As the home screen BK must not sit on top of the lock screen or keep the display on unless voice-woken. */
    private fun applyWindowMode(intent: Intent?) {
        val voiceWake = intent?.getBooleanExtra(com.javit.companion.service.JavitBackgroundService.EXTRA_VOICE_WAKE, false) == true
        val companion = !voiceWake && intent?.hasCategory(Intent.CATEGORY_HOME) != true
        if (companion) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(companion || voiceWake)
            setTurnScreenOn(companion || voiceWake)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindowMode(intent)
        setContent {
            MaterialTheme(colorScheme = bkDarkColorScheme()) {
                JavitCompanionApp(homeSignal)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JavitCompanionApp(homeSignal: Int = 0, vm: JavitViewModel = viewModel()) {
    val activeScreen by vm.actionBus.screen.collectAsState()
    val favoritePkgs by vm.favoritePackages.collectAsState()
    val connStatus by vm.connectionStatus.collectAsState()
    val devState by vm.deviceState.collectAsState()

    LaunchedEffect(homeSignal) {
        if (homeSignal > 0) vm.actionBus.goHome()
    }

    if (activeScreen is BkScreen.Apps) {
        AppDrawer(
            onClose = { vm.actionBus.goHome() },
            initialQuery = (activeScreen as BkScreen.Apps).query.orEmpty(),
            favoritePackages = favoritePkgs.toSet(),
            onToggleFavorite = { vm.toggleFavoriteApp(it) }
        )
    }

    Box(Modifier.fillMaxSize()) {
        // Home (and its Filament 3D engine) stays alive underneath to avoid create/destroy crashes
        BkHome(
            vm = vm,
            visible = activeScreen == BkScreen.Home,
            onSmartHome = { vm.actionBus.openScreen(BkScreen.SmartHome()) },
            onApps = { vm.actionBus.openScreen(BkScreen.Apps()) },
            onChat = { vm.actionBus.openScreen(BkScreen.Chat) },
            onSettings = { vm.actionBus.openScreen(BkScreen.System) }
        )

        if (activeScreen != BkScreen.Home && activeScreen !is BkScreen.Apps) {
            BackHandler { vm.actionBus.goHome() }
            Scaffold(
                containerColor = BkColors.Void,
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color(0xFF040D1D),
                            titleContentColor = BkColors.TextPrimary,
                            navigationIconContentColor = BkColors.Cyan
                        ),
                        title = { Text(activeScreen.titleTh(), fontWeight = FontWeight.Bold) },
                        navigationIcon = {
                            IconButton(onClick = { vm.actionBus.goHome() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "กลับหน้าหลัก")
                            }
                        },
                        actions = {
                            if (activeScreen == BkScreen.System) {
                                Text("บอร์ด: ${connStatus.labelTh}", fontSize = 12.sp, color = BkColors.TextSecondary, modifier = Modifier.padding(end = 14.dp))
                            }
                        }
                    )
                },
                bottomBar = {
                    NavigationBar(containerColor = Color(0xFF040D1D)) {
                        NavigationBarItem(
                            selected = activeScreen is BkScreen.SmartHome,
                            onClick = { vm.actionBus.openScreen(BkScreen.SmartHome()) },
                            icon = { Icon(Icons.Default.Lightbulb, null) },
                            label = { Text("ไฟบ้าน") }
                        )
                        NavigationBarItem(
                            selected = activeScreen == BkScreen.Chat,
                            onClick = { vm.actionBus.openScreen(BkScreen.Chat) },
                            icon = { Icon(Icons.AutoMirrored.Filled.Chat, null) },
                            label = { Text("แชท") }
                        )
                        NavigationBarItem(
                            selected = activeScreen is BkScreen.Memory,
                            onClick = { vm.actionBus.openScreen(BkScreen.Memory()) },
                            icon = { Icon(Icons.Default.Memory, null) },
                            label = { Text("ความจำ") }
                        )
                        NavigationBarItem(
                            selected = activeScreen == BkScreen.Tasks,
                            onClick = { vm.actionBus.openScreen(BkScreen.Tasks) },
                            icon = { Icon(Icons.Default.Checklist, null) },
                            label = { Text("งาน") }
                        )
                        NavigationBarItem(
                            selected = activeScreen == BkScreen.System,
                            onClick = { vm.actionBus.openScreen(BkScreen.System) },
                            icon = { Icon(Icons.Default.Settings, null) },
                            label = { Text("ระบบ") }
                        )
                    }
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when (val screen = activeScreen) {
                        is BkScreen.SmartHome -> SmartHomeCenter(
                            vm = vm,
                            initialRoomFilter = screen.filterRoom,
                            onOpenSystem = { vm.actionBus.openScreen(BkScreen.System) }
                        )
                        BkScreen.Chat -> ChatScreen(vm)
                        is BkScreen.Memory -> MemoryCenter(vm, screen.query)
                        BkScreen.Tasks -> TasksCenter(vm)
                        BkScreen.System -> SystemScreen(connStatus, devState, vm)
                        BkScreen.Home, is BkScreen.Apps -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatScreen(vm: JavitViewModel) {
    val msgs by vm.messages.collectAsState()
    val status by vm.connectionStatus.collectAsState()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(msgs.size) {
        if (msgs.isNotEmpty()) listState.animateScrollToItem(msgs.lastIndex)
    }

    val phoneMode by vm.phoneMode.collectAsState()
    val hasKey by vm.hasApiKey.collectAsState()
    val busy by vm.busy.collectAsState()
    val notice by vm.notice.collectAsState()
    var keyInput by remember { mutableStateOf("") }
    var editKey by remember { mutableStateOf(false) }
    val canSend = input.isNotBlank() &&
        if (phoneMode) hasKey && !busy else status == ConnectionStatus.CONNECTED

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(selected = phoneMode, onClick = { vm.setPhoneMode(true) }, label = { Text("Phone Main") })
            FilterChip(selected = !phoneMode, onClick = { vm.setPhoneMode(false) }, label = { Text("บอร์ด ESP32") })
            Spacer(Modifier.weight(1f))
            if (phoneMode && hasKey) TextButton(onClick = { editKey = !editKey }) { Text("API key") }
        }
        if (phoneMode && (!hasKey || editKey)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    label = { Text("Gemini API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        vm.setApiKey(keyInput)
                        keyInput = ""
                        editKey = false
                    },
                    enabled = keyInput.isNotBlank()
                ) { Text("บันทึก") }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (notice.isNotEmpty()) {
            Text(notice, color = Color(0xFFF59E0B), fontSize = 12.sp, modifier = Modifier.padding(12.dp))
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            items(msgs, key = { it.id }) { msg ->
                ChatBubble(msg)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("พิมพ์คุยกับ BK เช่น 'เปิดหน้าสวิตช์ไฟ Tuya'") },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = {
                    vm.sendMessage(input)
                    input = ""
                },
                enabled = canSend
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun ChatBubble(msg: ChatMessage) {
    val isUser = msg.role == 'u'
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isUser) Color(0xFF0284C7) else Color(0xFF1E293B),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.widthIn(max = 290.dp)
        ) {
            Text(msg.text, modifier = Modifier.padding(12.dp), color = Color.White, fontSize = 15.sp)
        }
    }
}

@Composable
private fun SystemScreen(status: ConnectionStatus, state: DeviceState, vm: JavitViewModel) {
    val savedHost by vm.host.collectAsState()
    val savedKey by vm.secretKey.collectAsState()
    val boards by vm.discovered.collectAsState()
    val scanning by vm.scanning.collectAsState()
    val customModel by vm.usingCustomModel.collectAsState()
    val smartState by vm.smartHome.state.collectAsState()
    val notice by vm.notice.collectAsState()

    var tuyaId by remember { mutableStateOf("") }
    var tuyaSecret by remember { mutableStateOf("") }
    var tuyaRegion by remember(smartState.region) { mutableStateOf(smartState.region) }
    var showBoardTools by remember { mutableStateOf(false) }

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

    val context = LocalContext.current
    val isLauncher = remember { isDefaultHomeLauncher(context) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---- 0. Default Home Launcher Setting ----
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("หน้าโฮมหลักของเครื่อง (Launcher)", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(
                        if (isLauncher) "BK เป็นหน้าโฮมหลักอยู่ตอนนี้ (กดเปลี่ยนกลับได้ตลอด)"
                        else "ยังไม่ได้ตั้ง BK เป็นหน้าโฮมหลัก — กดเพื่อตั้งให้ทำงานแทนหน้าโฮมเดิม",
                        fontSize = 12.sp,
                        color = Color.Gray
                    )
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { openHomeLauncherSettings(context) }) {
                    Text(if (isLauncher) "สลับกลับ" else "ตั้งเลย")
                }
            }
        }

        // ---- 1. Tuya Smart Home (Android Keystore) ----
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Tuya Smart Home (Android Keystore)", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text(
                    if (smartState.configured) "เชื่อมต่อแล้ว (${smartState.region} · ID ${smartState.accessIdHint})"
                    else "ยังไม่ได้ตั้งค่า — กรอก Access ID / Secret หรือนำเข้า tuya.json",
                    fontSize = 12.sp,
                    color = Color.Gray
                )
                if (smartState.notice.isNotEmpty()) {
                    Text(smartState.notice, fontSize = 12.sp, color = Color(0xFFF59E0B))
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
                        OutlinedButton(onClick = { vm.clearTuyaCredentials() }) { Text("ลบกุญแจ") }
                    }
                }
                OutlinedButton(
                    onClick = { tuyaJsonPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("นำเข้า tuya.json จาก SD บอร์ด (เก็บ Secret ใน Keystore)")
                }
            }
        }

        // ---- 2. BK 3D Model & Chat History ----
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ตัวละคร BK 3D (.glb) และประวัติแชท", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                Text("โมเดลปัจจุบัน: ${if (customModel) "ไฟล์ .glb ที่ผู้ใช้เลือกเอง" else "BK เริ่มต้น"}", fontSize = 12.sp, color = Color.Gray)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { glbPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f)
                    ) { Text("เปลี่ยนโมเดล .glb", fontSize = 12.sp) }
                    if (customModel) {
                        OutlinedButton(
                            onClick = { vm.resetDefaultGlb() },
                            modifier = Modifier.weight(1f)
                        ) { Text("ใช้โมเดลเริ่มต้น", fontSize = 12.sp) }
                    }
                }
                OutlinedButton(
                    onClick = { historyPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("นำเข้าประวัติแชทที่สำรองไว้ (chat_history.json)") }
                if (notice.isNotEmpty()) Text(notice, fontSize = 12.sp, color = Color(0xFFF59E0B))
                OutlinedButton(
                    onClick = { vm.clearLocalHistory() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("ล้างประวัติแชทในเครื่อง") }
            }
        }

        // ---- 3. Legacy ESP32 Board & Companion Controls (Optional Peripheral) ----
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth().clickable { showBoardTools = !showBoardTools },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("อุปกรณ์เสริม ESP32 (Companion / บอร์ดเดิม)", fontWeight = FontWeight.SemiBold)
                        Text("สถานะ: ${status.labelTh}", fontSize = 12.sp, color = Color.Gray)
                    }
                    Icon(
                        if (showBoardTools) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null
                    )
                }

                if (showBoardTools) {
                    Button(onClick = { vm.scanBoards() }, enabled = !scanning, modifier = Modifier.fillMaxWidth()) {
                        Text(if (scanning) "กำลังค้นหาบอร์ด JAVIT ใน Wi-Fi..." else "ค้นหาบอร์ด JAVIT อัตโนมัติ")
                    }
                    if (boards.isNotEmpty()) {
                        boards.forEach { b ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    ipText = b.ip
                                    vm.connectTo(b.ip, keyText)
                                }.padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${b.name} (${b.ip})")
                                Text("v${b.firmware}", color = Color.Gray, fontSize = 12.sp)
                            }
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
                    Text("Wi-Fi บอร์ด: ${state.rssi} dBm · Satellite: ${if (state.satelliteConnected) "เชื่อมอยู่" else "ไม่เชื่อม"}", fontSize = 12.sp, color = Color.Gray)
                    LegacyBoardControls(status, state, vm)
                }
            }
        }
    }
}

@Composable
private fun LegacyBoardControls(status: ConnectionStatus, state: DeviceState, vm: JavitViewModel) {
    val context = LocalContext.current
    val enabled = status == ConnectionStatus.CONNECTED
    val mobileMode by vm.mobileVoiceActive.collectAsState()
    val talking by vm.mobileTalking.collectAsState()
    val speaking by vm.mobileSpeaking.collectAsState()
    val txPkts by vm.micTxPackets.collectAsState()
    val rxPkts by vm.spkRxPackets.collectAsState()
    val wakeOn by vm.wakeEnabled.collectAsState()
    val wakeStatus by vm.wakeStatusText.collectAsState()
    var sliderVol by remember(state.volume) { mutableFloatStateOf(state.volume.toFloat()) }
    var hasMicPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    var pendingPermAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMicPerm = granted
        if (granted) pendingPermAction?.invoke()
        pendingPermAction = null
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text("ควบคุมบอร์ด ES3C28P เดิม", fontWeight = FontWeight.Medium, fontSize = 13.sp)
        Text("สถานะบอร์ด: ${state.avatarLabelTh()} • อารมณ์: ${state.emotionLabelTh()}", color = Color.Gray, fontSize = 12.sp)
        Text("ระดับเสียงบอร์ด: ${sliderVol.toInt()}%", fontSize = 12.sp)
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = mobileMode,
                onClick = {
                    if (mobileMode) vm.setMobileAudioMode(false)
                    else if (hasMicPerm) vm.setMobileAudioMode(true)
                    else {
                        pendingPermAction = { vm.setMobileAudioMode(true) }
                        permLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                enabled = enabled,
                label = { Text(if (mobileMode) "เสียงผ่านมือถือ: เปิด" else "เสียงผ่านมือถือ: ปิด", fontSize = 12.sp) }
            )
            FilterChip(
                selected = wakeOn,
                onClick = {
                    if (hasMicPerm) vm.setMobileWakeEnabled(!wakeOn)
                    else {
                        pendingPermAction = { vm.setMobileWakeEnabled(true) }
                        permLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                enabled = enabled,
                label = { Text(if (wakeOn) "คำปลุกบอร์ด: $wakeStatus" else "คำปลุกบอร์ด: ปิด", fontSize = 12.sp) }
            )
        }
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
                Text("UDP เสียง: MIC $txPkts / SPK $rxPkts", fontSize = 11.sp, color = Color.Gray)
                Text("เจ้าของเสียง: ${state.audioOwner}", fontSize = 11.sp, color = Color.Gray)
            }
        }
    }
}

package com.javit.companion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.javit.companion.data.model.ChatMessage
import com.javit.companion.launcher.AppDrawer
import com.javit.companion.data.model.ConnectionStatus
import com.javit.companion.data.model.DeviceState
import com.javit.companion.ui.avatar3d.AvatarAnimState
import com.javit.companion.ui.avatar3d.FilamentAvatarView
import com.javit.companion.viewmodel.JavitViewModel

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyWindowMode(intent)
    }

    /** As the home screen BK must not sit on top of the lock screen or keep the display on. */
    private fun applyWindowMode(intent: Intent?) {
        val companion = intent?.hasCategory(Intent.CATEGORY_HOME) != true
        if (companion) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(companion)
            setTurnScreenOn(companion)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindowMode(intent)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF38BDF8))) {
                JavitCompanionApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JavitCompanionApp(vm: JavitViewModel = viewModel()) {
    var tab by remember { mutableIntStateOf(0) }
    var showApps by remember { mutableStateOf(false) }
    if (showApps) AppDrawer(onClose = { showApps = false })
    val connStatus by vm.connectionStatus.collectAsState()
    val devState by vm.deviceState.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("BK", fontWeight = FontWeight.Bold) },
                actions = {
                    TextButton(onClick = { showApps = true }) { Text("แอป") }
                    val dotColor = when (connStatus) {
                        ConnectionStatus.CONNECTED -> Color(0xFF22C55E)
                        ConnectionStatus.CONNECTING -> Color(0xFFF59E0B)
                        else -> Color(0xFFEF4444)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 14.dp)
                    ) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor))
                        Spacer(Modifier.width(6.dp))
                        Text(connStatus.labelTh, fontSize = 12.sp)
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.Home, null) }, label = { Text("หน้าหลัก") }
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 },
                    icon = { Icon(Icons.AutoMirrored.Filled.Chat, null) }, label = { Text("แชท") }
                )
                NavigationBarItem(
                    selected = tab == 2, onClick = { tab = 2 },
                    icon = { Icon(Icons.Default.Mic, null) }, label = { Text("เสียง") }
                )
                NavigationBarItem(
                    selected = tab == 3, onClick = { tab = 3 },
                    icon = { Icon(Icons.Default.Tune, null) }, label = { Text("ควบคุม") }
                )
                NavigationBarItem(
                    selected = tab == 4, onClick = { tab = 4 },
                    icon = { Icon(Icons.Default.SettingsEthernet, null) }, label = { Text("ระบบ") }
                )
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            // เก็บ HomeScreen (และ Filament 3D Engine) ไว้ตลอดไม่สร้าง-ทำลายซ้ำเมื่อสลับแท็บ (แก้แอปเด้งปิด!)
            HomeScreen(connStatus, devState, vm, isVisible = (tab == 0))
            if (tab != 0) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when (tab) {
                        1 -> ChatScreen(vm)
                        2 -> VoiceScreen(connStatus, devState, vm)
                        3 -> ControlScreen(devState, vm)
                        4 -> SystemScreen(connStatus, devState, vm)
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceScreen(status: ConnectionStatus, state: DeviceState, vm: JavitViewModel) {
    val context = LocalContext.current
    val mobileMode by vm.mobileVoiceActive.collectAsState()
    val talking by vm.mobileTalking.collectAsState()
    val speaking by vm.mobileSpeaking.collectAsState()
    val txPkts by vm.micTxPackets.collectAsState()
    val rxPkts by vm.spkRxPackets.collectAsState()

    var hasMicPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMicPerm = granted
        if (granted) vm.setMobileAudioMode(true)
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // สลับโหมดเสียง (Handover Mode: Robot <-> Mobile)
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("โหมดช่องทางเสียง (Handover)", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !mobileMode,
                        onClick = { vm.setMobileAudioMode(false) },
                        label = { Text("โหมดหุ่นยนต์ (ESP32)") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = mobileMode,
                        onClick = {
                            if (hasMicPerm) vm.setMobileAudioMode(true)
                            else permLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        enabled = status == ConnectionStatus.CONNECTED,
                        label = { Text("โหมดมือถือ (Mobile)") },
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    if (mobileMode) "ใช้ไมค์และลำโพงมือถือ (บอร์ดหลักจะปิดไมค์อัตโนมัติป้องกันเสียงซ้ำ)"
                    else "ใช้ไมค์และลำโพงของบอร์ดหลัก ES3C28P ตามปกติ",
                    fontSize = 12.sp, color = Color.Gray
                )
            }
        }

        // ปุ่มกดค้างเพื่อพูด (Push-to-Talk + Barge-in)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val circleColor = when {
                !mobileMode -> Color(0xFF334155)
                talking -> Color(0xFF22C55E)
                speaking -> Color(0xFFA855F7)
                else -> Color(0xFF0284C7)
            }
            Box(
                modifier = Modifier
                    .size(170.dp)
                    .clip(CircleShape)
                    .background(circleColor)
                    .pointerInput(mobileMode) {
                        if (!mobileMode) return@pointerInput
                        detectTapGestures(
                            onPress = {
                                vm.startMobileTalk()
                                tryAwaitRelease()
                                vm.stopMobileTalk()
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        if (talking) Icons.Default.GraphicEq else Icons.Default.Mic,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when {
                            !mobileMode -> "เปิดโหมดมือถือก่อน"
                            talking -> "กำลังฟัง..."
                            speaking -> "AI กำลังตอบ\n(กดเพื่อพูดแทรก)"
                            else -> "กดค้างเพื่อพูด"
                        },
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("สถานะบอร์ด: ${state.avatarLabelTh()} • อารมณ์: ${state.emotionLabelTh()}", color = Color.Gray, fontSize = 13.sp)
        }

        Card(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("UDP เสียง: MIC $txPkts / SPK $rxPkts", fontSize = 12.sp, color = Color.Gray)
                Text("เจ้าของเสียง: ${state.audioOwner}", fontSize = 12.sp, color = Color.Gray)
            }
        }
    }
}

@Composable
private fun HomeScreen(status: ConnectionStatus, state: DeviceState, vm: JavitViewModel, isVisible: Boolean = true) {
    val context = LocalContext.current
    val msgs by vm.messages.collectAsState()
    val mobileMode by vm.mobileVoiceActive.collectAsState()
    val mobileTalking by vm.mobileTalking.collectAsState()
    val mobileSpeaking by vm.mobileSpeaking.collectAsState()
    val wakeOn by vm.wakeEnabled.collectAsState()
    val wakeStatus by vm.wakeStatusText.collectAsState()
    val reloadKey by vm.modelReloadKey.collectAsState()
    var previewAnim by remember { mutableStateOf<AvatarAnimState?>(null) }

    var hasMicPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    val homePermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val micOk = res[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        hasMicPerm = micOk
        if (micOk) vm.setMobileAudioMode(true)
    }
    fun requestMicAndNotif() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        homePermLauncher.launch(perms.toTypedArray())
    }

    val phoneBusy by vm.busy.collectAsState()
    val autoAnim = if (phoneBusy) AvatarAnimState.THINKING else AvatarAnimState.from(state, mobileTalking, mobileSpeaking)
    val activeAnim = previewAnim ?: autoAnim

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // หน้าต่างแสดงผลตัวละคร JAVIT 3D (65–70% ของจอ) + วงแหวน JARVIS / Arc Reactor HUD ซ้อนทับด้านบนให้เห็นชัดเจน 100%
        Card(
            modifier = Modifier.fillMaxWidth().weight(0.68f),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0A2040))
        ) {
            Box(Modifier.fillMaxSize()) {
                FilamentAvatarView(
                    targetState = activeAnim,
                    modelReloadKey = reloadKey,
                    active = isVisible,
                    modifier = Modifier.fillMaxSize()
                )
                // วาดวงแหวนโฮโลแกรม JARVIS HUD ทับด้านบน (ไม่บังการแตะหมุนหุ่น เพราะ Canvas ไม่มี pointerInput)
                StarkHudOverlay(
                    animState = activeAnim,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    color = Color(0xAA020C1B),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp)
                ) {
                    Text(
                        "${state.avatarLabelTh()} • ${activeAnim.labelTh}",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        fontSize = 12.sp,
                        color = Color(0xFF7DD3FC)
                    )
                }
                if (previewAnim != null) {
                    TextButton(
                        onClick = { previewAnim = null },
                        modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                    ) { Text("กลับอัตโนมัติ", fontSize = 11.sp, color = Color(0xFF38BDF8)) }
                }
                Text(
                    "BK // ONLINE",
                    fontSize = 10.sp,
                    color = Color(0xAA7DD3FC),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp)
                )
            }
        }

        // แถบทดสอบ 8 ท่า Animation (แตะเพื่อลองดูท่า 3D ได้ทันที)
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(AvatarAnimState.entries) { anim ->
                FilterChip(
                    selected = activeAnim == anim,
                    onClick = { previewAnim = if (previewAnim == anim) null else anim },
                    label = { Text(anim.clipName, fontSize = 11.sp) }
                )
            }
        }

        // ปุ่มพูดไมค์มือถือ + สวิตช์คำปลุก "จาวิส / Jarvis" วางตรงหน้าหลักเลย!
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val connected = status == ConnectionStatus.CONNECTED
            val pttColor = when {
                !connected -> Color(0xFF334155)
                mobileTalking -> Color(0xFF22C55E)
                mobileSpeaking -> Color(0xFFA855F7)
                else -> Color(0xFF0284C7)
            }
            Box(
                modifier = Modifier
                    .weight(1.35f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(pttColor)
                    .pointerInput(connected, hasMicPerm, mobileMode) {
                        if (!connected) return@pointerInput
                        detectTapGestures(
                            onPress = {
                                if (!hasMicPerm) {
                                    requestMicAndNotif()
                                    return@detectTapGestures
                                }
                                if (!mobileMode) vm.setMobileAudioMode(true)
                                vm.startMobileTalk()
                                tryAwaitRelease()
                                vm.stopMobileTalk()
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (mobileTalking) Icons.Default.GraphicEq else Icons.Default.Mic,
                        contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when {
                            !connected -> "ยังไม่เชื่อมต่อ"
                            mobileTalking -> "กำลังฟัง..."
                            mobileSpeaking -> "AI พูดอยู่ (กดแทรก)"
                            else -> "กดค้างพูดกับจาวิท"
                        },
                        color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp
                    )
                }
            }

            FilterChip(
                selected = wakeOn,
                onClick = {
                    if (!hasMicPerm) {
                        requestMicAndNotif()
                    } else {
                        vm.setMobileWakeEnabled(!wakeOn)
                    }
                },
                enabled = connected,
                leadingIcon = { Icon(Icons.Default.RecordVoiceOver, null, modifier = Modifier.size(16.dp)) },
                label = { Text(if (wakeOn) "คำปลุก: เปิด" else "คำปลุก: ปิด", fontSize = 12.sp) },
                modifier = Modifier.weight(1f).height(46.dp)
            )
        }

        Card(Modifier.fillMaxWidth().weight(0.18f), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(10.dp)) {
                val last = msgs.lastOrNull()
                if (wakeOn) {
                    Text("โหมดคำปลุกมือถือ: $wakeStatus", color = Color(0xFF38BDF8), fontSize = 11.sp)
                }
                if (last == null) {
                    Text("บทสนทนาล่าสุด: ยังไม่มีข้อความ", color = Color.Gray, fontSize = 12.sp)
                } else {
                    Text(
                        "${if (last.role == 'u') "คุณ" else "BK"}: ${last.text}",
                        fontSize = 12.sp,
                        maxLines = 2
                    )
                }
            }
        }
    }
}

/** ลวดลายวงแหวนโฮโลแกรมแนว Iron Man / JARVIS HUD (วาดทับบน 3D โดยเว้นตรงกลางให้หุ่นเด่นชัด) */
@Composable
private fun StarkHudOverlay(animState: AvatarAnimState, modifier: Modifier = Modifier) {
    val hudColor = when (animState) {
        AvatarAnimState.LISTENING -> Color(0xFF22D3EE)
        AvatarAnimState.THINKING -> Color(0xFFF59E0B)
        AvatarAnimState.SPEAKING -> Color(0xFF38BDF8)
        AvatarAnimState.HAPPY -> Color(0xFF34D399)
        AvatarAnimState.ALERT -> Color(0xFFEF4444)
        AvatarAnimState.SURPRISED -> Color(0xFFFBBF24)
        else -> Color(0xFF00E5FF)
    }

    val infinite = rememberInfiniteTransition(label = "stark_hud")
    val rotCw by infinite.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(22000, easing = LinearEasing), RepeatMode.Restart),
        label = "cw"
    )
    val rotCcw by infinite.animateFloat(
        initialValue = 360f, targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart),
        label = "ccw"
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val center = Offset(w * 0.5f, h * 0.48f)
        val minDim = minOf(w, h)

        // 1. วงแหวน Arc Reactor / JARVIS HUD ชั้นนอกสุด (หมุนตามเข็ม)
        val rOuter = minDim * 0.46f
        rotate(rotCw, pivot = center) {
            for (deg in 0 until 360 step 90) {
                drawArc(
                    color = hudColor.copy(alpha = 0.50f),
                    startAngle = deg + 8f,
                    sweepAngle = 58f,
                    useCenter = false,
                    topLeft = Offset(center.x - rOuter, center.y - rOuter),
                    size = Size(rOuter * 2, rOuter * 2),
                    style = Stroke(width = 4f, cap = StrokeCap.Round)
                )
            }
            for (deg in 0 until 360 step 12) {
                val rad = Math.toRadians(deg.toDouble())
                val inner = rOuter - 12f
                val outer = rOuter - 2f
                drawLine(
                    color = hudColor.copy(alpha = 0.35f),
                    start = Offset(center.x + (inner * kotlin.math.cos(rad)).toFloat(), center.y + (inner * kotlin.math.sin(rad)).toFloat()),
                    end = Offset(center.x + (outer * kotlin.math.cos(rad)).toFloat(), center.y + (outer * kotlin.math.sin(rad)).toFloat()),
                    strokeWidth = 2f
                )
            }
        }

        // 2. วงแหวนชั้นกลางแบบเส้นประเรืองแสง (หมุนทวนเข็ม)
        val rMid = minDim * 0.37f
        rotate(rotCcw, pivot = center) {
            for (deg in 0 until 360 step 45) {
                drawArc(
                    color = hudColor.copy(alpha = 0.38f),
                    startAngle = deg + 5f,
                    sweepAngle = 24f,
                    useCenter = false,
                    topLeft = Offset(center.x - rMid, center.y - rMid),
                    size = Size(rMid * 2, rMid * 2),
                    style = Stroke(width = 2.5f, cap = StrokeCap.Round)
                )
            }
        }

        // 3. แท่นวงแหวนโฮโลแกรมใต้เท้าหุ่น
        val padY = h * 0.88f
        drawOval(
            color = hudColor.copy(alpha = 0.55f),
            topLeft = Offset(w * 0.18f, padY - 14f),
            size = Size(w * 0.64f, 28f),
            style = Stroke(width = 2.5f)
        )
        drawOval(
            color = hudColor.copy(alpha = 0.25f),
            topLeft = Offset(w * 0.26f, padY - 8f),
            size = Size(w * 0.48f, 16f),
            style = Stroke(width = 1.5f)
        )

        // 4. กรอบมุม HUD 4 มุม (สีฟ้า Cyan + จุดทอง Stark)
        val m = 12f
        val arm = 26f
        val cCol = hudColor.copy(alpha = 0.72f)
        drawLine(cCol, Offset(m, m), Offset(m + arm, m), 3f)
        drawLine(cCol, Offset(m, m), Offset(m, m + arm), 3f)
        drawLine(cCol, Offset(w - m, m), Offset(w - m - arm, m), 3f)
        drawLine(cCol, Offset(w - m, m), Offset(w - m, m + arm), 3f)
        drawLine(cCol, Offset(m, h - m), Offset(m + arm, h - m), 3f)
        drawLine(cCol, Offset(m, h - m), Offset(m, h - m - arm), 3f)
        drawLine(cCol, Offset(w - m, h - m), Offset(w - m - arm, h - m), 3f)
        drawLine(cCol, Offset(w - m, h - m), Offset(w - m, h - m - arm), 3f)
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
                placeholder = { Text("พิมพ์คุยกับ BK...") },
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
private fun ControlScreen(state: DeviceState, vm: JavitViewModel) {
    val status by vm.connectionStatus.collectAsState()
    val enabled = status == ConnectionStatus.CONNECTED
    var sliderVol by remember(state.volume) { mutableFloatStateOf(state.volume.toFloat()) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("ควบคุมบอร์ดหลัก ES3C28P", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ระดับเสียงลำโพง: ${sliderVol.toInt()}%")
                Slider(
                    value = sliderVol,
                    onValueChange = { sliderVol = it },
                    onValueChangeFinished = { vm.setVolume(sliderVol.toInt()) },
                    valueRange = 0f..100f,
                    enabled = enabled
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { vm.wake() }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("ปลุก") }
            OutlinedButton(onClick = { vm.sleep() }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("พักหน้าจอ") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { vm.interrupt() }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("หยุดเสียง AI") }
            OutlinedButton(onClick = { vm.toggleMic() }, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text(if (state.muted) "เปิดไมค์บอร์ด" else "ปิดไมค์บอร์ด")
            }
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

    var ipText by remember(savedHost) { mutableStateOf(savedHost) }
    var keyText by remember(savedKey) { mutableStateOf(savedKey) }

    val glbPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importCustomGlb(uri)
    }

    val historyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importHistory(uri)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(onClick = { vm.scanBoards() }, enabled = !scanning, modifier = Modifier.fillMaxWidth()) {
            Text(if (scanning) "กำลังค้นหาบอร์ด JAVIT ใน Wi-Fi..." else "ค้นหาบอร์ด JAVIT อัตโนมัติ")
        }

        if (boards.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("บอร์ดที่พบในเครือข่าย:", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    boards.forEach { b ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                ipText = b.ip
                                vm.connectTo(b.ip, keyText)
                            }.padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${b.name} (${b.ip})")
                            Text("v${b.firmware}", color = Color.Gray, fontSize = 12.sp)
                        }
                    }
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
            label = { Text("รหัสลับ (เว้นว่างได้ถ้าบอร์ดไม่ได้ตั้ง)") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { vm.connectTo(ipText, keyText) }, modifier = Modifier.weight(1f)) { Text("เชื่อมต่อ") }
            OutlinedButton(onClick = { vm.disconnect() }, modifier = Modifier.weight(1f)) { Text("ตัดการเชื่อมต่อ") }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("สถานะ: ${status.labelTh}")
                Text("สัญญาณ Wi-Fi บอร์ด: ${state.rssi} dBm")
                Text("บอร์ดลูก (Satellite): ${if (state.satelliteConnected) "เชื่อมต่ออยู่" else "ไม่ได้เชื่อมต่อ"}")
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ตัวละคร 3D (.glb) และประวัติแชท", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                Text("โมเดลปัจจุบัน: ${if (customModel) "ไฟล์ .glb ที่ผู้ใช้เลือกเอง" else "JAVIT 3D เริ่มต้น (8 Animation)"}", fontSize = 12.sp, color = Color.Gray)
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
                val notice by vm.notice.collectAsState()
                if (notice.isNotEmpty()) Text(notice, fontSize = 12.sp, color = Color.Gray)
                OutlinedButton(
                    onClick = { vm.clearLocalHistory() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("ล้างประวัติแชทในเครื่อง (ไม่ลบความจำบนบอร์ด)") }
            }
        }
    }
}

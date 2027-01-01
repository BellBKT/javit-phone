package com.javit.companion

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import androidx.core.view.allViews
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import com.javit.companion.core.ai.LiveConnectionState
import com.javit.companion.core.settings.BkSettingsStore
import com.javit.companion.ui.avatar3d.BkGodotBridge
import com.javit.companion.ui.avatar3d.BkGodotBridgePlugin
import com.javit.companion.ui.avatar3d.resumeGodotSurface
import org.godotengine.godot.Godot
import org.godotengine.godot.GodotFragment
import org.godotengine.godot.GodotHost
import org.godotengine.godot.plugin.GodotPlugin
import kotlinx.coroutines.delay
import java.util.Calendar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.javit.companion.data.model.ChatMessage
import com.javit.companion.data.model.ConnectionStatus
import com.javit.companion.launcher.AppDrawer
import com.javit.companion.service.JavitBackgroundService
import com.javit.companion.ui.centers.MemoryCenter
import com.javit.companion.ui.centers.SmartHomeCenter
import com.javit.companion.ui.centers.SystemControlCenter
import com.javit.companion.ui.centers.TasksCenter
import com.javit.companion.ui.home.BkHome
import com.javit.companion.ui.home.BkNightStandScreen
import com.javit.companion.ui.nav.BkScreen
import com.javit.companion.ui.nav.titleTh
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.ProvideBkHudTheme
import com.javit.companion.ui.theme.bkDarkColorScheme
import com.javit.companion.viewmodel.JavitViewModel

class MainActivity : FragmentActivity(), GodotHost {
    private var homeSignal by mutableIntStateOf(0)
    private var lastUserTouchMs by mutableLongStateOf(System.currentTimeMillis())
    private var godotFragmentRef: GodotFragment? = null

    fun registerGodotFragment(fragment: GodotFragment) {
        godotFragmentRef = fragment
    }

    override fun getActivity(): Activity = this

    override fun getGodot(): Godot? = godotFragmentRef?.godot

    override fun getHostPlugins(engine: Godot): Set<GodotPlugin> {
        val plugin = BkGodotBridgePlugin(engine)
        BkGodotBridge.attachPlugin(plugin)
        return setOf(plugin)
    }

    override fun getCommandLine(): List<String> = listOf(
        "--rendering-method", "gl_compatibility"
    )

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.action == MotionEvent.ACTION_DOWN) {
            lastUserTouchMs = System.currentTimeMillis()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        lastUserTouchMs = System.currentTimeMillis()
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homeSignal++
        applyWindowMode(intent)
        wakeGodotSurface()
    }

    override fun onResume() {
        super.onResume()
        wakeGodotSurface()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            wakeGodotSurface()
        }
    }

    private fun wakeGodotSurface() {
        val frag = godotFragmentRef ?: return
        val root = frag.view ?: return
        resumeGodotSurface(frag)
        BkGodotBridge.refreshStageOnResume()
        // Second delayed kick ensures HyperOS SurfaceFlinger sees the resumed GL thread after Activity transition settles
        root.postDelayed({
            if (!isFinishing && !isDestroyed) {
                resumeGodotSurface(frag)
                BkGodotBridge.refreshStageOnResume()
            }
        }, 300L)
    }

    private fun setNightStandWindowMode(active: Boolean, brightnessPct: Int, dimNow: Boolean) {
        if (active) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val lp = window.attributes
        val target = if (active && dimNow) {
            (brightnessPct.coerceIn(5, 60) / 100f)
        } else {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        if (lp.screenBrightness != target) {
            lp.screenBrightness = target
            window.attributes = lp
        }
    }

    /** As the home screen BK must not sit on top of the lock screen or keep the display on unless voice-woken. */
    private fun applyWindowMode(intent: Intent?) {
        val voiceWake = intent?.getBooleanExtra(JavitBackgroundService.EXTRA_VOICE_WAKE, false) == true
        val companion = !voiceWake && intent?.hasCategory(Intent.CATEGORY_HOME) != true
        if (companion) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(companion || voiceWake)
            setTurnScreenOn(companion || voiceWake)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Pass null to prevent FragmentManager from auto-restoring a dead GodotFragment before Compose mounts its container
        // (prevents GodotLib.setup() SIGTRAP double-init crash after Recents clear / Launcher restart!)
        super.onCreate(null)
        applyWindowMode(intent)
        setContent {
            JavitCompanionApp(
                homeSignal = homeSignal,
                lastUserTouchMs = lastUserTouchMs,
                onMarkInteraction = { lastUserTouchMs = System.currentTimeMillis() },
                onApplyNightStandWindow = { active, pct, dimNow -> setNightStandWindowMode(active, pct, dimNow) }
            )
        }
    }

    override fun onDestroy() {
        val hadGodot = godotFragmentRef != null || BkGodotBridge.hasEngineEverInitialized()
        if (hadGodot) {
            BkGodotBridge.markEngineDestroyed()
        }
        godotFragmentRef = null
        super.onDestroy()
        // Godot 4.4's native C++ engine (`libgodot_android.so`) cannot be re-initialized in the same zombie Linux process
        // after Activity destroy (Recents swipe). Exiting cleanly here lets Android spawn a fresh process on next Home tap!
        if (hadGodot && isFinishing) {
            window?.decorView?.postDelayed({
                Process.killProcess(Process.myPid())
            }, 120L)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JavitCompanionApp(
    homeSignal: Int = 0,
    lastUserTouchMs: Long = System.currentTimeMillis(),
    onMarkInteraction: () -> Unit = {},
    onApplyNightStandWindow: (active: Boolean, brightnessPct: Int, dimNow: Boolean) -> Unit = { _, _, _ -> },
    vm: JavitViewModel = viewModel()
) {
    val activeScreen by vm.actionBus.screen.collectAsState()
    val openedByAi by vm.actionBus.openedByAi.collectAsState()
    val settings by vm.settings.collectAsState()
    val favoritePkgs by vm.favoritePackages.collectAsState()
    val connStatus by vm.connectionStatus.collectAsState()
    val devState by vm.deviceState.collectAsState()
    val visionActive by vm.cameraVisionActive.collectAsState()
    val liveState by vm.liveState.collectAsState()
    val liveSpeaking by vm.liveSpeaking.collectAsState()
    val latestTouchMs by rememberUpdatedState(lastUserTouchMs)

    LaunchedEffect(homeSignal) {
        if (homeSignal > 0) vm.actionBus.goHome()
    }

    // Auto-wake from NightStand screensaver back to the 3D Robot Home whenever a voice turn starts!
    LaunchedEffect(activeScreen, liveState, liveSpeaking) {
        if (activeScreen == BkScreen.NightStand &&
            (liveSpeaking || liveState == LiveConnectionState.CONNECTING || liveState == LiveConnectionState.READY)
        ) {
            onMarkInteraction()
            vm.actionBus.goHome()
        }
    }

    // Auto-return to 3D Robot Home after 12s of idle when a sub-screen (e.g. SmartHome) was opened by AI voice tool!
    LaunchedEffect(activeScreen, openedByAi, liveSpeaking) {
        if (!openedByAi || activeScreen == BkScreen.Home || activeScreen == BkScreen.NightStand) return@LaunchedEffect
        val openedAt = System.currentTimeMillis()
        while (true) {
            delay(1_500L)
            if (liveSpeaking) continue
            val now = System.currentTimeMillis()
            val lastActivity = maxOf(openedAt, latestTouchMs)
            if (now - lastActivity >= 12_000L) {
                vm.actionBus.goHome()
                break
            }
        }
    }

    val musicState by vm.musicState.collectAsState()
    val activeEzvizCam by vm.activeEzvizCamera.collectAsState()
    // Auto-Idle AMOLED Clock Screensaver & Auto-Night Stand Schedule on Phone Home!
    LaunchedEffect(
        activeScreen,
        settings.phoneIdleClockSec,
        settings.phoneNightAuto,
        settings.phoneNightStartHour,
        settings.phoneNightEndHour,
        visionActive,
        liveState,
        liveSpeaking,
        musicState.playing,
        activeEzvizCam
    ) {
        if (activeScreen != BkScreen.Home) return@LaunchedEffect
        val autoEnabled = settings.phoneIdleClockSec > 0 || settings.phoneNightAuto
        if (!autoEnabled) return@LaunchedEffect
        while (true) {
            delay(2_000L)
            if (visionActive || activeEzvizCam != null || liveSpeaking || musicState.playing || liveState == LiveConnectionState.READY || liveState == LiveConnectionState.CONNECTING) {
                continue
            }
            val now = System.currentTimeMillis()
            val idleMs = now - latestTouchMs
            val curHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val inNightWindow = settings.phoneNightAuto && BkSettingsStore.isHourInWindow(
                curHour,
                settings.phoneNightStartHour,
                settings.phoneNightEndHour
            )
            val hitIdle = settings.phoneIdleClockSec > 0 && idleMs >= settings.phoneIdleClockSec * 1000L
            val hitNight = inNightWindow && idleMs >= 30_000L
            if (hitIdle || hitNight) {
                vm.actionBus.openScreen(BkScreen.NightStand)
                break
            }
        }
    }

    // Apply low-glare window brightness while in AMOLED Night Stand during night hours (restore immediately on exit!)
    LaunchedEffect(
        activeScreen,
        settings.phoneNightAuto,
        settings.phoneNightStartHour,
        settings.phoneNightEndHour,
        settings.phoneNightBrightnessPct
    ) {
        if (activeScreen == BkScreen.NightStand) {
            val curHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val dimNow = !settings.phoneNightAuto || BkSettingsStore.isHourInWindow(
                curHour,
                settings.phoneNightStartHour,
                settings.phoneNightEndHour
            )
            onApplyNightStandWindow(true, settings.phoneNightBrightnessPct, dimNow)
        } else {
            onApplyNightStandWindow(false, settings.phoneNightBrightnessPct, false)
        }
    }

    ProvideBkHudTheme(settings.hudTheme) {
    MaterialTheme(colorScheme = bkDarkColorScheme(settings.hudTheme)) {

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

        if (activeScreen == BkScreen.NightStand) {
            BackHandler {
                onMarkInteraction()
                vm.actionBus.goHome()
            }
            BkNightStandScreen(
                vm = vm,
                onExit = {
                    onMarkInteraction()
                    vm.actionBus.goHome()
                }
            )
        } else if (activeScreen != BkScreen.Home && activeScreen !is BkScreen.Apps) {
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
                                Text("v2.6.2", fontSize = 11.sp, color = BkColors.Cyan, modifier = Modifier.padding(end = 14.dp))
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
                        BkScreen.System -> SystemControlCenter(connStatus, devState, vm)
                        BkScreen.Home, BkScreen.NightStand, is BkScreen.Apps -> Unit
                    }
                }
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
                placeholder = { Text("ถามอากาศ ราคาน้ำมัน ราคาทอง หรือสั่งไฟบ้าน...") },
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

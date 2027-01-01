package com.javit.companion.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.javit.companion.core.ai.LiveConnectionState
import com.javit.companion.core.scheduler.BkTimerAlarmHelper
import com.javit.companion.core.web.LiveHudCard
import com.javit.companion.launcher.AppEntry
import com.javit.companion.launcher.installedApps
import com.javit.companion.launcher.isDefaultHomeLauncher
import com.javit.companion.launcher.openApp
import com.javit.companion.launcher.openHomeLauncherSettings
import com.javit.companion.launcher.readHardwareVitals
import com.javit.companion.launcher.readPhoneTelemetry
import com.javit.companion.ui.avatar3d.AvatarAnimState
import com.javit.companion.ui.avatar3d.BkAvatarCatalog
import com.javit.companion.ui.avatar3d.BkCloseUpVisorFace
import com.javit.companion.ui.avatar3d.BkGodotBridge
import com.javit.companion.ui.avatar3d.FilamentAvatarView
import com.javit.companion.ui.avatar3d.GodotAvatarView
import com.javit.companion.ui.nav.BkScreen
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.BkCyberBackground
import com.javit.companion.ui.theme.BkHoloRing
import com.javit.companion.ui.theme.BkHudCard
import com.javit.companion.ui.theme.BkTelemetryGauge
import com.javit.companion.ui.theme.LocalBkPalette
import com.javit.companion.viewmodel.JavitViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun start(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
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
    val pal = LocalBkPalette.current
    val settings by vm.settings.collectAsState()
    val messages by vm.messages.collectAsState()
    val busy by vm.busy.collectAsState()
    val notice by vm.notice.collectAsState()
    val hasKey by vm.hasApiKey.collectAsState()
    val liveState by vm.liveState.collectAsState()
    val liveModel by vm.liveActiveModel.collectAsState()
    val liveLatencyMs by vm.liveLatencyMs.collectAsState()
    val liveSpeaking by vm.liveSpeaking.collectAsState()
    val liveCapturing by vm.wakeCapturing.collectAsState()
    val standbyArmed by vm.standbyGateArmed.collectAsState()
    val visionActive by vm.cameraVisionActive.collectAsState()
    val sentryActive by vm.cameraSentryActive.collectAsState()
    val cameraFrontFacing by vm.cameraFrontFacing.collectAsState()
    val cameraPreview by vm.cameraPreviewJpeg.collectAsState()
    val transcriptIn by vm.liveTranscriptIn.collectAsState()
    val transcriptOut by vm.liveTranscriptOut.collectAsState()
    val liveCard by vm.liveCard.collectAsState()
    val homeWeather by vm.homeWeatherBadge.collectAsState()
    val satPeers by vm.satellitePeers.collectAsState()
    val smartState by vm.smartHome.state.collectAsState()
    val musicState by vm.musicState.collectAsState()
    val ambientState by vm.ambientState.collectAsState()
    val activeTimers by vm.activeTimers.collectAsState()
    val ringingAlert by vm.ringingAlert.collectAsState()
    val activeEzvizCamera by vm.activeEzvizCamera.collectAsState()
    val ezvizInspecting by vm.ezvizInspecting.collectAsState()
    val ezvizInspectResult by vm.ezvizInspectResult.collectAsState()
    val ezvizCaptureSeq by vm.ezvizCaptureSeq.collectAsState()
    val activeMarketChartSymbol by vm.activeMarketChartSymbol.collectAsState()
    val marketSnap by vm.marketSnapshot.collectAsState()
    val marketLoading by vm.marketLoading.collectAsState()
    var timerTickNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(activeTimers.isNotEmpty(), ambientState.sleepEndMs) {
        if (activeTimers.isEmpty() && ambientState.sleepEndMs <= 0L) return@LaunchedEffect
        while (true) {
            timerTickNowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    val favoritePkgs by vm.favoritePackages.collectAsState()
    val reloadKey by vm.modelReloadKey.collectAsState()
    val avatars by vm.avatars.collectAsState()
    val selectedAvatarId by vm.selectedAvatarId.collectAsState()
    val avatarTuning by vm.selectedAvatarTuning.collectAsState()
    val loadedAnimCount by vm.loadedAnimCount.collectAsState()
    val transientPose by vm.transientPose.collectAsState()
    val selectedAvatar = remember(avatars, selectedAvatarId) {
        avatars.firstOrNull { it.id == selectedAvatarId } ?: BkAvatarCatalog.BUILT_IN.first()
    }
    var showAvatarSheet by remember { mutableStateOf(false) }
    val glbPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importCustomGlb(uri)
    }
    val device by vm.deviceState.collectAsState()
    val boardTalking by vm.mobileTalking.collectAsState()
    val boardSpeaking by vm.mobileSpeaking.collectAsState()

    val isLiveReady = liveState == LiveConnectionState.READY
    val isLiveConnecting = liveState == LiveConnectionState.CONNECTING
    val effectiveListening = liveCapturing && isLiveReady && !liveSpeaking
    val onlineSats = remember(satPeers) { satPeers.count { it.isOnline() } }

    val isLauncher by produceState(isDefaultHomeLauncher(context), visible) {
        value = isDefaultHomeLauncher(context)
    }

    var favoriteApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    LaunchedEffect(favoritePkgs) {
        if (favoritePkgs.isEmpty()) favoriteApps = emptyList()
        else {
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

    var pendingCameraAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val camPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pendingCameraAction?.invoke()
        pendingCameraAction = null
    }
    fun requireCamera(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) action() else {
            pendingCameraAction = action
            camPermission.launch(Manifest.permission.CAMERA)
        }
    }

    val locPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) {
            vm.refreshHomeWeather(forceGps = true)
        }
    }

    // Sync optional low-power front-camera hardware face tracking ONLY when actively viewing the 3D stage on Home
    LaunchedEffect(visible, settings.faceTrackingEnabled, settings.avatarFaceMode, visionActive, sentryActive) {
        vm.syncHomeFaceTracking(visible)
    }
    DisposableEffect(Unit) {
        onDispose { vm.syncHomeFaceTracking(false) }
    }

    // Ask Android GPS permission once automatically on launch so weather reflects user's real location (not Bangkok!)
    LaunchedEffect(Unit) {
        if (!vm.locationProvider.hasPermission()) {
            locPermission.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        } else {
            vm.refreshHomeWeather(forceGps = true)
        }
    }

    // Anti-twitch listening hold collected directly off-composition -> ZERO 31Hz Compose recompositions!
    var stableListening by remember { mutableStateOf(false) }
    LaunchedEffect(effectiveListening) {
        if (!effectiveListening) {
            stableListening = false
            return@LaunchedEffect
        }
        var lastSpeechMs = 0L
        vm.wakeLiveRms.collect { rms ->
            val nowMs = System.currentTimeMillis()
            if (rms > 0.18f) {
                lastSpeechMs = nowMs
                if (!stableListening) stableListening = true
            } else if (stableListening && nowMs - lastSpeechMs >= 1800L) {
                stableListening = false
            }
        }
    }

    val anim = when {
        liveSpeaking -> AvatarAnimState.SPEAKING
        busy || isLiveConnecting -> AvatarAnimState.THINKING
        stableListening -> AvatarAnimState.LISTENING
        transientPose != null -> transientPose!!
        musicState.playing || ambientState.active -> AvatarAnimState.DANCING
        else -> AvatarAnimState.from(device, boardTalking, boardSpeaking)
    }

    val accent = when {
        liveSpeaking -> pal.secondary
        busy || isLiveConnecting -> BkColors.Amber
        musicState.playing -> Color(0xFFFF4FD8)
        isLiveReady -> BkColors.Emerald
        standbyArmed -> pal.primary
        else -> pal.primary
    }
    val stateLabel = when {
        liveSpeaking -> "SPEAKING 24KHZ"
        busy -> "ANALYZING TOOLS"
        isLiveConnecting -> "CONNECTING LIVE"
        musicState.playing -> "MUSIC // YOUTUBE"
        ambientState.active -> "AMBIENT // ${ambientState.kind.id.uppercase()}"
        isLiveReady -> "LIVE // ${liveModel.removePrefix("gemini-").uppercase()}"
        standbyArmed -> "STANDBY GATE (ZERO QUOTA)"
        else -> "STANDBY"
    }

    var dragAccum by remember { mutableFloatStateOf(0f) }
    val glassAlpha = (settings.homeGlassAlphaPct.coerceIn(0, 85) / 100f)
    val glassBg = Color(0xFF040F22).copy(alpha = glassAlpha)
    val topGlassBg = Color(0xFF030B1A).copy(alpha = (glassAlpha + 0.36f).coerceIn(0.64f, 0.92f))
    val glassBorder = pal.primary.copy(alpha = (0.28f + glassAlpha * 0.60f).coerceIn(0.32f, 0.78f))
    val useGodotSafe = settings.useGodot3d && BkGodotBridge.canSafelyHostGodot()
    val godotStageActive = useGodotSafe && visible && !settings.avatarFaceMode && !visionActive

    // Stream live voice RMS directly to Godot 4.4 bridge WITHOUT recomposing BkHome 31 times/second!
    LaunchedEffect(godotStageActive) {
        if (!godotStageActive) return@LaunchedEffect
        combine(vm.wakeLiveRms, vm.liveSpeakerRms) { m, s -> maxOf(m, s) }.collect { rms ->
            BkGodotBridge.updateVoiceRms(rms)
        }
    }

    val showTranscript = !settings.homeTranscriptAutoHide ||
        !hasKey ||
        liveSpeaking ||
        isLiveConnecting ||
        busy ||
        (isLiveReady && transcriptIn.isNotEmpty()) ||
        notice.isNotEmpty()

    var lastShownCard by remember { mutableStateOf<com.javit.companion.core.web.LiveHudCard?>(null) }
    if (liveCard != null) lastShownCard = liveCard

    BkCyberBackground(
        modifier = Modifier.fillMaxSize()
    ) {
        // ---- LAYER 0: Full-Bleed 100% Edge-to-Edge 3D Stage (Cinema Hero 86%!) ----
        // Keeping GodotAvatarView permanently mounted at root prevents any SurfaceView/Fragment recreation!
        // If Android ever reused a zombie process after Recents clear, seamlessly fall back to Filament so robot NEVER blacks out!
        if (useGodotSafe) {
            GodotAvatarView(
                avatar = selectedAvatar,
                tuning = avatarTuning,
                targetState = anim,
                voiceRms = 0f,
                accent = accent,
                modelReloadKey = reloadKey,
                active = godotStageActive,
                onTapAvatar = { vm.onTapAvatar3d() },
                onAvatarLoaded = { vm.onAvatarLoaded(it) },
                modifier = if (settings.homeCinemaLayout) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                        .padding(top = 128.dp, bottom = 216.dp)
                }
            )
        } else if (!visionActive && !settings.avatarFaceMode) {
            BkLegacyFilamentStage(
                vm = vm,
                avatar = selectedAvatar,
                tuning = avatarTuning,
                anim = anim,
                accent = accent,
                reloadKey = reloadKey,
                active = visible && !settings.avatarFaceMode && !visionActive,
                fast = liveSpeaking || busy || isLiveConnecting,
                waveActive = isLiveReady || liveSpeaking || busy,
                cinemaLayout = settings.homeCinemaLayout
            )
        }

        // ---- LAYER 1: Close-Up Visor Face OR Portrait Live AI Camera Viewfinder ----
        if (!visionActive && settings.avatarFaceMode) {
            BkLegacyVisorStage(
                vm = vm,
                anim = anim,
                accent = accent,
                fast = liveSpeaking || busy || isLiveConnecting,
                waveActive = isLiveReady || liveSpeaking || busy
            )
        } else if (visionActive) {
            val previewBmp = remember(cameraPreview) {
                cameraPreview?.let { bytes ->
                    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                }
            }
            BkHudCard(
                active = true,
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(top = 118.dp, bottom = 102.dp, start = 10.dp, end = 10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF030A16))
                ) {
                    if (previewBmp != null) {
                        Image(
                            bitmap = previewBmp,
                            contentDescription = "Live AI Camera",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(
                            Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(color = pal.primary, modifier = Modifier.size(32.dp), strokeWidth = 2.dp)
                            Text("กำลังเปิดกล้อง AI แนวตั้ง...", color = pal.primary, fontSize = 13.sp)
                        }
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(Color(0xA6030C1A))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(Modifier.size(9.dp).clip(CircleShape).background(BkColors.Crimson))
                            Text(
                                "AI VISION LIVE · ${if (cameraFrontFacing) "กล้องหน้า" else "กล้องหลัง"}",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                        }
                        Surface(
                            color = Color(0xCCDC2626),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.clickable { vm.toggleCameraVision() }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "ปิดกล้อง", tint = Color.White, modifier = Modifier.size(14.dp))
                                Text("ปิดกล้อง", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0xB8030C1A))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { vm.toggleCameraFacing() },
                            border = BorderStroke(1.dp, pal.primary),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Cameraswitch, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("สลับกล้อง", color = Color.White, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { vm.captureSentrySnapshotNow() },
                            border = BorderStroke(1.dp, BkColors.Emerald),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = BkColors.Emerald, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("ถ่ายเก็บไว้", color = BkColors.Emerald, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // ---- LAYER 2: Top Subtle Cinema Scrim + High-Contrast Floating HUD (Clock + 3 Arc Gauges + Mode Pills) ----
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(178.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xE6020814),
                            Color(0xA6020814),
                            Color(0x40020814),
                            Color.Transparent
                        )
                    )
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // High-contrast translucent Clock + Date + GPS Weather badge (X=4%, Y=4%)
                Surface(
                    color = topGlassBg,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, glassBorder),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
                            Text(
                                "${settings.agentName.uppercase()} // $stateLabel",
                                color = Color(0xFF7CEEFF),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BkIsolatedClockRow(cinemaLayout = settings.homeCinemaLayout)
                        if (homeWeather.isNotEmpty()) {
                            Text(
                                homeWeather,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF42FFB8),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable {
                                    if (!vm.locationProvider.hasPermission()) {
                                        locPermission.launch(
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION
                                            )
                                        )
                                    } else {
                                        vm.refreshHomeWeather(forceGps = true)
                                    }
                                }
                            )
                        }
                    }
                }

                Spacer(Modifier.width(8.dp))

                // 3 Circular Arc Gauges (PWR / RAM / WIFI) in isolated IO-polled cluster -> ZERO main-thread Binder stalls!
                Surface(
                    color = topGlassBg,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, glassBorder)
                ) {
                    BkIsolatedTelemetryRow(
                        isLiveReady = isLiveReady,
                        liveLatencyMs = liveLatencyMs
                    )
                }
            }

            // Horizontal Mode Pills Strip (X=4%, Y=13%, translucent Glass)
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                item {
                    HudPill(
                        text = when {
                            isLiveReady -> "Gemini Live: เปิด"
                            isLiveConnecting -> "กำลังต่อ Live..."
                            else -> "คุยสด Live"
                        },
                        icon = if (isLiveReady) Icons.Default.GraphicEq else Icons.Default.MicOff,
                        accent = if (isLiveReady) BkColors.Emerald else BkColors.TextSecondary,
                        active = isLiveReady || isLiveConnecting,
                        glassAlpha = glassAlpha,
                        onClick = { requireMic { vm.toggleLiveVoice() } }
                    )
                }
                item {
                    HudPill(
                        text = if (visionActive) "กล้อง AI: เปิดอยู่" else "กล้อง AI สด",
                        icon = Icons.Default.Videocam,
                        accent = if (visionActive) BkColors.Crimson else pal.primary,
                        active = visionActive,
                        glassAlpha = glassAlpha,
                        onClick = { requireCamera { requireMic { vm.toggleCameraVision() } } }
                    )
                }
                item {
                    HudPill(
                        text = "หุ่น: ${selectedAvatar.displayName.take(15)} (${avatars.size})",
                        icon = Icons.Default.SmartToy,
                        accent = pal.primary,
                        active = true,
                        glassAlpha = glassAlpha,
                        onClick = { showAvatarSheet = true }
                    )
                }
                item {
                    HudPill(
                        text = "แชทข้อความ",
                        icon = Icons.Default.Keyboard,
                        accent = BkColors.Sky,
                        active = false,
                        glassAlpha = glassAlpha,
                        onClick = onChat
                    )
                }
                item {
                    HudPill(
                        text = if (activeMarketChartSymbol != null) "ปิดกราฟทอง" else "กราฟทอง/หุ้น",
                        icon = Icons.Default.ShowChart,
                        accent = BkColors.Amber,
                        active = activeMarketChartSymbol != null,
                        glassAlpha = glassAlpha,
                        onClick = { vm.toggleHomeMarketChart() }
                    )
                }
                item {
                    HudPill(
                        text = "นาฬิกากลางคืน",
                        icon = Icons.Default.NightlightRound,
                        accent = pal.secondary,
                        active = false,
                        glassAlpha = glassAlpha,
                        onClick = { vm.actionBus.openScreen(BkScreen.NightStand) }
                    )
                }
                item {
                    HudPill(
                        text = if (standbyArmed) "ปลุกประหยัดโควตา: เปิด" else "ปลุกประหยัดโควตา",
                        icon = Icons.Default.Hearing,
                        accent = if (standbyArmed) BkColors.Emerald else BkColors.TextSecondary,
                        active = standbyArmed,
                        glassAlpha = glassAlpha,
                        onClick = { requireMic { vm.setStandbyWakeEnabled(!settings.standbyWakeEnabled) } }
                    )
                }
                item {
                    HudPill(
                        text = if (settings.avatarFaceMode) "โหมด: หน้า BK ใกล้" else "โหมด: หุ่น 3D",
                        icon = Icons.Default.Visibility,
                        accent = BkColors.Amber,
                        active = settings.avatarFaceMode,
                        glassAlpha = glassAlpha,
                        onClick = { vm.toggleAvatarFaceMode() }
                    )
                }
                if (smartState.configured) {
                    val onCount = smartState.devices.count { it.isOn(1) }
                    item {
                        HudPill(
                            text = if (smartState.devices.isEmpty()) "ไฟบ้าน Tuya"
                            else "ไฟบ้าน ($onCount/${smartState.devices.size})",
                            icon = Icons.Default.Lightbulb,
                            accent = BkColors.Cyan,
                            active = onCount > 0,
                            glassAlpha = glassAlpha,
                            onClick = onSmartHome
                        )
                    }
                }
                if (sentryActive) {
                    item {
                        HudPill(
                            text = "Sentry เฝ้าบ้าน",
                            icon = Icons.Default.Security,
                            accent = BkColors.Crimson,
                            active = true,
                            glassAlpha = glassAlpha,
                            onClick = onSettings
                        )
                    }
                }
                if (activeTimers.isNotEmpty()) {
                    val nearest = activeTimers.minByOrNull { it.fireAtMs }
                    if (nearest != null) {
                        val remStr = BkTimerAlarmHelper.formatCountdown(nearest.remainingSec(timerTickNowMs))
                        item {
                            HudPill(
                                text = "⏱ $remStr ${nearest.label.take(10)}",
                                icon = Icons.Default.Timer,
                                accent = BkColors.Amber,
                                active = true,
                                glassAlpha = glassAlpha,
                                onClick = { vm.cancelTimer(nearest.id) }
                            )
                        }
                    }
                }
                if (onlineSats > 0) {
                    item {
                        HudPill(
                            text = "บอร์ดรอง ($onlineSats)",
                            icon = Icons.Default.Sensors,
                            accent = BkColors.Cyan,
                            active = true,
                            glassAlpha = glassAlpha,
                            onClick = onSettings
                        )
                    }
                }
                if (!isLauncher) {
                    item {
                        HudPill(
                            text = "ตั้งเป็นหน้าโฮมหลัก",
                            icon = Icons.Default.Home,
                            accent = BkColors.Amber,
                            active = true,
                            glassAlpha = glassAlpha,
                            onClick = { openHomeLauncherSettings(context) }
                        )
                    }
                }
            }
        }

        // ---- LAYER 3: Bottom Floating Overlay (Auto-Hide Transcript + Optional Docks + 3-Button Arc-Reactor Mic Row) ----
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { dragAccum = 0f },
                        onVerticalDrag = { _, dragAmount ->
                            dragAccum += dragAmount
                            if (dragAccum < -95f) {
                                dragAccum = 0f
                                onApps()
                            }
                        }
                    )
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            // Lazy-loaded Live Candlestick Market Chart Overlay (XAU/USD international gold + watchlist)
            val chartSym = activeMarketChartSymbol
            if (chartSym != null) {
                BkMarketChartOverlay(
                    selectedSymbol = chartSym,
                    snapshot = marketSnap,
                    loading = marketLoading,
                    onSelectSymbol = { vm.openMarketChart(it) },
                    onRefresh = { vm.refreshMarketNow() },
                    onClose = { vm.closeMarketChart() },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Lazy-loaded EZVIZ / RTSP Live Camera Overlay (0 MB RAM when closed!)
            val ezCam = activeEzvizCamera
            if (ezCam != null) {
                BkEzvizViewerOverlay(
                    camera = ezCam,
                    cameraCount = vm.ezvizCameras().size,
                    inspecting = ezvizInspecting,
                    inspectResult = ezvizInspectResult,
                    captureRequestSeq = ezvizCaptureSeq,
                    onCapturedFrameJpeg = { vm.onEzvizFrameCaptured(it) },
                    onInspectNow = { vm.requestEzvizAiInspect() },
                    onNextCamera = { vm.nextEzvizCamera() },
                    onClose = { vm.closeEzvizCamera() },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Active Alarm / Timer Ringing Banner (1-tap dismiss)
            if (ringingAlert != null) {
                Surface(
                    color = Color(0xF02B0B14),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.5.dp, BkColors.Crimson),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            ringingAlert ?: "",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { vm.dismissRingingAlert() },
                            colors = ButtonDefaults.buttonColors(containerColor = BkColors.Crimson),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text("ปิดเสียงเตือน", fontSize = 11.sp, color = Color.White)
                        }
                    }
                }
            }

            // Full-Width Glowing Neon Equalizer Strip for Ambient Audio (YouTube already includes it inside its unified slim HUD card!)
            if (ambientState.active && musicState.currentTrack == null) {
                Surface(
                    color = Color(0xCC060C1E),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color(0xFFFF4FD8).copy(alpha = 0.72f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "♫ AMBIENT MODE · DANCING",
                                color = Color(0xFFFF7CE5),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.0.sp
                            )
                            Text(
                                ambientState.kind.labelTh,
                                color = BkColors.Cyan,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BkNeonMusicVisualizer(
                            active = true,
                            accent = BkColors.Cyan,
                            barCount = 28,
                            modifier = Modifier.fillMaxWidth().height(26.dp)
                        )
                    }
                }
            }

            // Lazy YouTube Mini Player + Neon Audio Visualizer (0 MB RAM when closed!)
            if (musicState.currentTrack != null) {
                BkYouTubeMiniPlayer(
                    state = musicState,
                    accent = accent,
                    onTogglePlayPause = { vm.toggleYouTubePlayPause() },
                    onNext = { vm.nextYouTubeTrack() },
                    onToggleExpand = { vm.toggleYouTubeExpanded() },
                    onClose = { vm.closeYouTubePlayer() },
                    onTrackEnded = { vm.nextYouTubeTrack() },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Active Offline Ambient Sound Bar (Rain / Ocean / Brown / Lo-Fi)
            if (ambientState.active) {
                val sleepRem = if (ambientState.sleepEndMs > 0L) {
                    val s = ((ambientState.sleepEndMs - timerTickNowMs) / 1000L).toInt().coerceAtLeast(0)
                    " · ปิดใน ${BkTimerAlarmHelper.formatCountdown(s)}"
                } else ""
                Surface(
                    color = Color(0xE8041226),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, BkColors.Cyan.copy(alpha = 0.65f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BkNeonMusicVisualizer(
                            active = true,
                            accent = BkColors.Cyan,
                            barCount = 6,
                            modifier = Modifier.width(34.dp).height(20.dp)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${ambientState.kind.labelTh} (${if (ambientState.toSatellites) "บอร์ดรอง" else "มือถือ"})$sleepRem",
                                color = BkColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text("เสียงธรรมชาติออฟไลน์ 24kHz · ไม่มีโฆษณา", color = BkColors.Cyan, fontSize = 9.sp)
                        }
                        IconButton(onClick = { vm.stopAmbientSound() }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "ปิดเสียง", tint = BkColors.Crimson, modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }

            // Floating Holographic Data Card (Weather / Oil / Gold / News / Sentry) — auto-dismisses smoothly!
            androidx.compose.animation.AnimatedVisibility(
                visible = liveCard != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier.fillMaxWidth()
            ) {
                val card = lastShownCard
                if (card != null) {
                    FloatingHudDataCard(
                        card = card,
                        onDismiss = { vm.dismissLiveCard() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Auto-Hide Live Transcript (Y≈85% — hidden when quiet so 3D robot stage stays 86% clear!)
            androidx.compose.animation.AnimatedVisibility(
                visible = showTranscript,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    color = Color(0xFF040F22).copy(alpha = (glassAlpha + 0.16f).coerceIn(0.32f, 0.85f)),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        1.dp,
                        if (isLiveReady || liveSpeaking || busy) accent.copy(alpha = 0.65f) else glassBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!hasKey) {
                            Button(onClick = onSettings) { Text("ใส่ Gemini API Key เพื่อปลุก BK") }
                        } else {
                            val line = when {
                                liveSpeaking && transcriptOut.isNotEmpty() -> transcriptOut
                                transcriptIn.isNotEmpty() && isLiveReady -> "คุณ: $transcriptIn"
                                isLiveConnecting -> "กำลังเชื่อมต่อ $liveModel..."
                                busy -> "กำลังดึงข้อมูลและเรียกเครื่องมือ..."
                                notice.isNotEmpty() -> notice
                                isLiveReady -> messages.lastOrNull()?.text ?: "Gemini Live พร้อมแล้ว พูดคุยกับ ${settings.agentName} ได้ทันที!"
                                else -> messages.lastOrNull()?.text ?: "แตะปุ่มไมค์กลางเพื่อคุยสดกับ ${settings.agentName}"
                            }
                            Text(
                                line,
                                color = if (notice.isNotEmpty() && !isLiveReady && !busy) BkColors.Amber else BkColors.TextPrimary,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Optional Favorite Apps Strip (hidden by default in Cinema Hero 86% spec; toggleable in Settings)
            if ((settings.homeShowFavoriteApps || !settings.homeCinemaLayout) && favoriteApps.isNotEmpty()) {
                Surface(
                    color = glassBg,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, glassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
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

            // Optional Quick Shortcuts Dock (hidden by default in Cinema Hero 86% spec; toggleable in Settings)
            if (settings.homeShowQuickDock || !settings.homeCinemaLayout) {
                Surface(
                    color = glassBg,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, glassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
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
                        Shortcut(Icons.Default.Lightbulb, "ไฟบ้าน Tuya", tint = BkColors.Cyan, onClick = onSmartHome)
                        Shortcut(Icons.Default.Apps, "แอปทั้งหมด", onClick = onApps)
                    }
                }
            }

            // Bottom Row: Left = CPU/GPU/Temp Hardware Gauges (tap opens Chat) · Right = Arc-Reactor Mic + Settings
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onChat,
                    color = topGlassBg,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, glassBorder)
                ) {
                    BkIsolatedHardwareVitalsRow(godotActive = godotStageActive)
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(accent.copy(alpha = 0.45f), Color.Transparent)
                                )
                            )
                            .border(2.dp, accent.copy(alpha = 0.92f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        FilledIconButton(
                            onClick = { requireMic { vm.toggleLiveVoice() } },
                            enabled = hasKey,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = accent,
                                contentColor = BkColors.Void
                            ),
                            modifier = Modifier.size(54.dp)
                        ) {
                            Icon(
                                if (isLiveReady || isLiveConnecting) Icons.Default.Stop else Icons.Default.Mic,
                                contentDescription = if (isLiveReady) "หยุดคุยสด" else "เริ่มคุยสด Gemini 4 Live",
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Surface(
                        color = topGlassBg,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, glassBorder)
                    ) {
                        Shortcut(Icons.Default.Settings, "ตั้งค่า", onClick = onSettings)
                    }
                }
            }
        }

        if (showAvatarSheet) {
            AvatarGalleryDialog(
                avatars = avatars,
                selectedId = selectedAvatar.id,
                tuning = avatarTuning,
                loadedAnimCount = loadedAnimCount,
                onSelect = { vm.selectAvatar(it) },
                onImport = { glbPicker.launch(arrayOf("*/*")) },
                onRefresh = { vm.refreshAvatarCatalog() },
                onDelete = { vm.deleteAvatar(it) },
                onUpdateTuning = { vm.updateAvatarTuning(it) },
                onResetTuning = { vm.resetAvatarTuning() },
                onTestPose = { vm.triggerAvatarPose(it, 2600L) },
                onDismiss = { showAvatarSheet = false }
            )
        }
    }
}

@Composable
private fun AvatarGalleryDialog(
    avatars: List<com.javit.companion.ui.avatar3d.BkAvatarEntry>,
    selectedId: String,
    tuning: com.javit.companion.ui.avatar3d.AvatarTuning,
    loadedAnimCount: Int,
    onSelect: (String) -> Unit,
    onImport: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: (String) -> Unit,
    onUpdateTuning: ((com.javit.companion.ui.avatar3d.AvatarTuning) -> com.javit.companion.ui.avatar3d.AvatarTuning) -> Unit,
    onResetTuning: () -> Unit,
    onTestPose: (AvatarAnimState) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF006142A),
        titleContentColor = Color.White,
        textContentColor = BkColors.TextPrimary,
        title = {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("คลังตัวละคร 3D (${avatars.size} ตัว)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        when {
                            loadedAnimCount >= 2 -> "โมเดลนี้มีแอนิเมชันเต็มตัว $loadedAnimCount ท่า"
                            loadedAnimCount == 1 -> "มีแอนิเมชัน 1 ท่า + โมชัน AI อัตโนมัติ"
                            else -> "โมเดลนิ่ง → เปิดโมชัน AI อัตโนมัติแล้ว (ขยับตามเสียง)"
                        },
                        color = BkColors.Emerald,
                        fontSize = 11.sp
                    )
                }
                IconButton(onClick = onRefresh, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "รีเฟรชรายการ", tint = BkColors.Cyan)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Avatar selection list
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(avatars, key = { it.id }) { av ->
                        val isSel = av.id == selectedId
                        FilterChip(
                            selected = isSel,
                            onClick = { onSelect(av.id) },
                            label = {
                                Column(Modifier.padding(vertical = 2.dp)) {
                                    Text(av.displayName, fontSize = 12.sp, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal)
                                    Text(av.subtitle, fontSize = 9.sp, color = BkColors.TextSecondary)
                                }
                            }
                        )
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onImport, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("เพิ่ม .glb / .fbx", fontSize = 12.sp)
                    }
                    val selEntry = avatars.firstOrNull { it.id == selectedId }
                    if (selEntry != null && !selEntry.isBuiltIn) {
                        OutlinedButton(onClick = { onDelete(selEntry.id) }) {
                            Text("ลบตัวนี้", fontSize = 12.sp)
                        }
                    }
                }

                HorizontalDivider(color = BkColors.Border)

                // Per-avatar Auto-Fit fine-tune controls
                Text("ปรับขนาดและตำแหน่งให้พอดีจอ (บันทึกแยกแต่ละตัว):", fontSize = 11.sp, color = BkColors.Cyan)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("ขนาด: ${(tuning.scaleMultiplier * 100).toInt()}%", fontSize = 11.sp)
                    Text("สูง/ต่ำ: ${String.format(Locale.US, "%+.2f", tuning.yOffset)}", fontSize = 11.sp)
                }
                Slider(
                    value = tuning.scaleMultiplier,
                    onValueChange = { v -> onUpdateTuning { it.copy(scaleMultiplier = v) } },
                    valueRange = 0.45f..1.85f
                )
                Slider(
                    value = tuning.yOffset,
                    onValueChange = { v -> onUpdateTuning { it.copy(yOffset = v) } },
                    valueRange = -0.8f..0.8f
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { onUpdateTuning { it.copy(yawDeg = (it.yawDeg + 90f) % 360f) } },
                        modifier = Modifier.weight(1f)
                    ) { Text("หมุน 90° (${tuning.yawDeg.toInt()}°)", fontSize = 11.sp) }
                    OutlinedButton(
                        onClick = onResetTuning,
                        modifier = Modifier.weight(1f)
                    ) { Text("Auto-Fit เดิม", fontSize = 11.sp) }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("ขยับท่าทางอัตโนมัติ (Living Motion)", fontSize = 12.sp)
                    Switch(
                        checked = tuning.proceduralMotion,
                        onCheckedChange = { on -> onUpdateTuning { it.copy(proceduralMotion = on) } }
                    )
                }

                // Test all 9 poses right away!
                Text("ทดสอบท่าทาง:", fontSize = 11.sp, color = BkColors.TextSecondary)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(AvatarAnimState.entries) { st ->
                        AssistChip(
                            onClick = { onTestPose(st) },
                            label = { Text(st.labelTh, fontSize = 10.sp) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("เสร็จสิ้น") }
        }
    )
}

@Composable
private fun FloatingHudDataCard(
    card: LiveHudCard,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    BkHudCard(active = true, modifier = modifier) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    card.tag,
                    color = BkColors.Cyan,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(22.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "ปิดการ์ด", tint = BkColors.TextSecondary, modifier = Modifier.size(14.dp))
                }
            }
            Text(
                card.title,
                color = BkColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (card.subtitle.isNotEmpty()) {
                Text(
                    card.subtitle,
                    color = BkColors.TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (card.rows.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    card.rows.take(4).forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(k, color = BkColors.TextSecondary, fontSize = 11.sp)
                            Text(v, color = BkColors.Emerald, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HudPill(
    text: String,
    icon: ImageVector,
    accent: Color,
    active: Boolean,
    glassAlpha: Float = 0.34f,
    onClick: () -> Unit
) {
    val pillBg = if (active) {
        Color(0xFF041428).copy(alpha = (glassAlpha + 0.44f).coerceIn(0.74f, 0.94f))
    } else {
        Color(0xFF030D1E).copy(alpha = (glassAlpha + 0.38f).coerceIn(0.68f, 0.92f))
    }
    val borderCol = if (active) accent.copy(alpha = 0.90f) else Color(0x8838BDF8)
    val iconTint = if (active) accent else Color(0xFF9BE7FF)
    val textCol = if (active) Color.White else Color(0xFFEAF6FF)
    Surface(
        onClick = onClick,
        color = pillBg,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, borderCol)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(14.dp))
            Text(
                text,
                color = textCol,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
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

/** Isolated clock composable so ticking every 10s (HH:mm) or 1s (HH:mm:ss) never recomposes BkHome or Godot! */
@Composable
private fun BkIsolatedClockRow(cinemaLayout: Boolean) {
    val now by produceState(Date(), cinemaLayout) {
        val periodMs = if (cinemaLayout) 10_000L else 1_000L
        while (true) {
            value = Date()
            delay(periodMs)
        }
    }
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text(
            SimpleDateFormat(if (cinemaLayout) "HH:mm" else "HH:mm:ss", Locale.US).format(now),
            fontSize = if (cinemaLayout) 23.sp else 26.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 1.0.sp,
            color = Color.White
        )
        Text(
            SimpleDateFormat("EEE d MMM", Locale("th", "TH")).format(now),
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFFE2F1FF),
            modifier = Modifier.padding(bottom = 3.dp)
        )
    }
}

/** Isolated telemetry row polled on Dispatchers.IO every 15s (zero Main Thread Binder stalls & zero full-screen recomposition!). */
@Composable
private fun BkIsolatedTelemetryRow(
    isLiveReady: Boolean,
    liveLatencyMs: Long
) {
    val context = LocalContext.current
    val telemetry by produceState(remember { readPhoneTelemetry(context) }) {
        while (true) {
            delay(15_000L)
            value = withContext(Dispatchers.IO) { readPhoneTelemetry(context) }
        }
    }
    Row(
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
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
            label = if (isLiveReady && liveLatencyMs > 0) "LIVE" else "WIFI",
            valueText = when {
                isLiveReady && liveLatencyMs in 1..9999 -> "${liveLatencyMs}m"
                !telemetry.wifiConnected -> "OFF"
                telemetry.wifiPct >= 0 -> "${telemetry.wifiPct}%"
                else -> "ON"
            },
            fraction = when {
                isLiveReady -> 1f
                !telemetry.wifiConnected -> 0.05f
                telemetry.wifiPct >= 0 -> telemetry.wifiPct / 100f
                else -> 0.9f
            },
            accent = if (isLiveReady || telemetry.wifiConnected) BkColors.Emerald else BkColors.Amber
        )
    }
}

/** Isolated bottom-left Hardware Vitals Gauges (CPU % · GPU % · Temp °C) polled on IO every 3s! */
@Composable
private fun BkIsolatedHardwareVitalsRow(godotActive: Boolean) {
    val context = LocalContext.current
    val vitals by produceState(
        remember { readHardwareVitals(context, if (godotActive) BkGodotBridge.liveGpuLoadPct else -1) },
        godotActive
    ) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                readHardwareVitals(context, if (godotActive) BkGodotBridge.liveGpuLoadPct else -1)
            }
            delay(3_000L)
        }
    }
    val cpuAccent = when {
        vitals.cpuPct >= 80 -> BkColors.Crimson
        vitals.cpuPct >= 55 -> BkColors.Amber
        else -> BkColors.Cyan
    }
    val gpuAccent = when {
        vitals.gpuPct >= 80 -> BkColors.Crimson
        vitals.gpuPct >= 55 -> BkColors.Amber
        else -> BkColors.Sky
    }
    val tempAccent = when {
        vitals.tempC >= 43f -> BkColors.Crimson
        vitals.tempC >= 38f -> BkColors.Amber
        else -> BkColors.Emerald
    }
    val tempText = if (vitals.tempC > 1f) "${vitals.tempC.toInt()}°" else "--"
    val tempFrac = if (vitals.tempC > 1f) ((vitals.tempC - 20f) / 35f).coerceIn(0.08f, 1f) else 0.1f

    Row(
        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BkTelemetryGauge(
            label = "CPU",
            valueText = "${vitals.cpuPct}%",
            fraction = vitals.cpuPct / 100f,
            accent = cpuAccent,
            ringSizeDp = 36f
        )
        BkTelemetryGauge(
            label = "GPU",
            valueText = "${vitals.gpuPct}%",
            fraction = vitals.gpuPct / 100f,
            accent = gpuAccent,
            ringSizeDp = 36f
        )
        BkTelemetryGauge(
            label = "TMP",
            valueText = tempText,
            fraction = tempFrac,
            accent = tempAccent,
            ringSizeDp = 36f
        )
    }
}

@Composable
private fun BkLegacyFilamentStage(
    vm: JavitViewModel,
    avatar: com.javit.companion.ui.avatar3d.BkAvatarEntry,
    tuning: com.javit.companion.ui.avatar3d.AvatarTuning,
    anim: AvatarAnimState,
    accent: Color,
    reloadKey: Int,
    active: Boolean,
    fast: Boolean,
    waveActive: Boolean,
    cinemaLayout: Boolean
) {
    val micRms by vm.wakeLiveRms.collectAsState()
    val spkRms by vm.liveSpeakerRms.collectAsState()
    val rms = maxOf(micRms, spkRms)
    Box(
        modifier = if (cinemaLayout) Modifier.fillMaxSize()
        else Modifier.fillMaxSize().safeDrawingPadding().padding(top = 128.dp, bottom = 216.dp)
    ) {
        BkHoloRing(
            accent = accent,
            fast = fast,
            rmsLevel = rms,
            waveActive = waveActive,
            modifier = Modifier.fillMaxSize()
        )
        FilamentAvatarView(
            avatar = avatar,
            tuning = tuning,
            targetState = anim,
            voiceRms = rms,
            modelReloadKey = reloadKey,
            active = active,
            onTapAvatar = { vm.onTapAvatar3d() },
            onAvatarLoaded = { vm.onAvatarLoaded(it) },
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun BkLegacyVisorStage(
    vm: JavitViewModel,
    anim: AvatarAnimState,
    accent: Color,
    fast: Boolean,
    waveActive: Boolean
) {
    val micRms by vm.wakeLiveRms.collectAsState()
    val spkRms by vm.liveSpeakerRms.collectAsState()
    val rms = maxOf(micRms, spkRms)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(top = 118.dp, bottom = 104.dp),
        contentAlignment = Alignment.Center
    ) {
        BkHoloRing(
            accent = accent,
            fast = fast,
            rmsLevel = rms,
            waveActive = waveActive,
            modifier = Modifier.fillMaxSize()
        )
        BkCloseUpVisorFace(
            animState = anim,
            accent = accent,
            voiceRms = rms,
            modifier = Modifier.fillMaxSize()
        )
    }
}

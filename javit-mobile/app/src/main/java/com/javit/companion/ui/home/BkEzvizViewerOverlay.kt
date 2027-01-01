package com.javit.companion.ui.home

import android.graphics.Bitmap
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import com.javit.companion.core.camera.BkIpCamera
import com.javit.companion.core.camera.BkRtspSdpFixProxy
import com.javit.companion.ui.theme.BkColors
import java.io.ByteArrayOutputStream

/**
 * Lazy-loaded Media3 ExoPlayer RTSP Live Viewer for EZVIZ C6N (including legacy v5.3.2 build 230818)
 * and Hikvision LAN cameras. Releases ExoPlayer completely on close (0 MB RAM, 0% CPU when idle!)
 * and supports instant live JPEG frame capture from TextureView for Gemini Vision AI inspection!
 */
@OptIn(UnstableApi::class)
@Composable
fun BkEzvizViewerOverlay(
    camera: BkIpCamera,
    cameraCount: Int,
    inspecting: Boolean,
    inspectResult: String,
    captureRequestSeq: Long,
    onCapturedFrameJpeg: (ByteArray) -> Unit,
    onInspectNow: () -> Unit,
    onNextCamera: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var textureRef by remember { mutableStateOf<TextureView?>(null) }
    var statusText by remember(camera.id) { mutableStateOf("กำลังเชื่อมต่อ RTSP (${camera.ip})...") }
    var isPlaying by remember(camera.id) { mutableStateOf(false) }
    var errorText by remember(camera.id) { mutableStateOf("") }
    var reloadNonce by remember(camera.id) { mutableIntStateOf(0) }
    var lastHandledCaptureSeq by remember { mutableLongStateOf(0L) }
    val latestOnCapture by rememberUpdatedState(onCapturedFrameJpeg)

    val rtspProxy = remember(camera.id, reloadNonce) {
        runCatching { BkRtspSdpFixProxy(camera.buildRtspUrl()) }.getOrNull()
    }

    val player = remember(camera.id, reloadNonce) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f // Keep LAN CCTV muted so it never triggers mic echo
            playWhenReady = true
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_BUFFERING -> {
                            statusText = "กำลังดึงภาพสด RTSP..."
                            errorText = ""
                        }
                        Player.STATE_READY -> {
                            statusText = "สด · EZVIZ LAN RTSP"
                            isPlaying = true
                            errorText = ""
                        }
                        Player.STATE_ENDED -> {
                            isPlaying = false
                            statusText = "สตรีมจบแล้ว"
                        }
                        else -> Unit
                    }
                }

                override fun onRenderedFirstFrame() {
                    isPlaying = true
                    statusText = "สด · EZVIZ LAN RTSP"
                }

                override fun onPlayerError(error: PlaybackException) {
                    isPlaying = false
                    errorText = "เชื่อมต่อไม่ได้: ${error.errorCodeName} (ตรวจ IP / รหัส 6 ตัว / LAN Live View)"
                    statusText = "เชื่อมต่อไม่สำเร็จ"
                }
            })
            runCatching {
                val url = rtspProxy?.localRtspUrl ?: camera.buildRtspUrl()
                val mediaSource = RtspMediaSource.Factory()
                    .setForceUseRtpTcp(true)
                    .setTimeoutMs(8_000L)
                    .createMediaSource(MediaItem.fromUri(url))
                setMediaSource(mediaSource)
                prepare()
            }.onFailure { e ->
                errorText = e.message ?: "URL RTSP ไม่ถูกต้อง"
            }
        }
    }

    DisposableEffect(player, rtspProxy) {
        onDispose {
            runCatching {
                player.clearVideoTextureView(textureRef)
                player.release()
            }
            runCatching { rtspProxy?.close() }
        }
    }

    // Capture a live JPEG frame whenever requested by user button or AI voice tool ("ดูกล้องหน้าบ้านให้หน่อย")
    LaunchedEffect(captureRequestSeq, isPlaying, textureRef) {
        if (captureRequestSeq == 0L || captureRequestSeq == lastHandledCaptureSeq) return@LaunchedEffect
        val tv = textureRef ?: return@LaunchedEffect
        if (!isPlaying) return@LaunchedEffect
        lastHandledCaptureSeq = captureRequestSeq
        val bmp: Bitmap? = runCatching { tv.getBitmap(640, 360) ?: tv.bitmap }.getOrNull()
        if (bmp != null) {
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            bmp.recycle()
            latestOnCapture(baos.toByteArray())
        }
    }

    Surface(
        color = Color(0xF5030B18),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.5.dp, BkColors.Cyan.copy(alpha = 0.85f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth()) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF06152B))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isPlaying) BkColors.Emerald else if (errorText.isNotEmpty()) BkColors.Crimson else BkColors.Amber)
                    )
                    Column {
                        Text(
                            "📹 ${camera.name}",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            statusText,
                            color = if (errorText.isNotEmpty()) BkColors.Crimson else BkColors.Cyan,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    color = Color(0xCCDC2626),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.clickable { onClose() }
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "ปิดกล้อง", tint = Color.White, modifier = Modifier.size(14.dp))
                        Text("ปิด", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Live 16:9 RTSP TextureView
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(215.dp)
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).also { tv ->
                            textureRef = tv
                            player.setVideoTextureView(tv)
                        }
                    },
                    update = { tv ->
                        textureRef = tv
                        player.setVideoTextureView(tv)
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (!isPlaying && errorText.isEmpty()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CircularProgressIndicator(color = BkColors.Cyan, modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                        Text("กำลังดึงภาพจาก ${camera.ip}...", color = BkColors.Cyan, fontSize = 11.sp)
                    }
                }
                if (errorText.isNotEmpty()) {
                    Text(
                        errorText,
                        color = BkColors.Amber,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            if (inspectResult.isNotBlank()) {
                Surface(
                    color = Color(0xFF071B36),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "🤖 AI วิเคราะห์ภาพ: $inspectResult",
                        color = BkColors.Emerald,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }

            // Bottom action buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF06152B))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onInspectNow,
                    enabled = isPlaying && !inspecting,
                    modifier = Modifier.weight(1.3f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(if (inspecting) "AI กำลังดู..." else "ให้ AI ส่องดูภาพนี้", fontSize = 11.sp, maxLines = 1)
                }
                if (cameraCount > 1) {
                    OutlinedButton(
                        onClick = onNextCamera,
                        modifier = Modifier.weight(0.8f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.SwitchVideo, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("สลับ", fontSize = 11.sp)
                    }
                }
                OutlinedButton(
                    onClick = { reloadNonce++ },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "รีเฟรช", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

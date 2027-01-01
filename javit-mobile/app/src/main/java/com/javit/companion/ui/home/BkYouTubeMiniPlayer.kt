package com.javit.companion.ui.home

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.javit.companion.core.media.YouTubeTrack
import com.javit.companion.ui.theme.BkColors
import kotlin.math.PI
import kotlin.math.sin

data class BkMusicPlayerState(
    val currentTrack: YouTubeTrack? = null,
    val queue: List<YouTubeTrack> = emptyList(),
    val queueIndex: Int = 0,
    val playing: Boolean = false,
    val expanded: Boolean = false,
    val pausedForVoice: Boolean = false,
    val statusText: String = "",
    val commandSeq: Long = 0L,
    val commandType: String = "" // "play" | "pause" | "volume"
)

/**
 * Lazy-loaded, zero-idle-RAM in-app YouTube Mini Player loading `https://m.youtube.com/watch?v=<id>`
 * so ALL official music videos (GMM, RS, VEVO, etc.) play reliably without `/embed/` Error 150/153 blocks!
 * Completely destroys the WebView when closed.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BkYouTubeMiniPlayer(
    state: BkMusicPlayerState,
    accent: Color,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onToggleExpand: () -> Unit,
    onClose: () -> Unit,
    onTrackEnded: () -> Unit,
    modifier: Modifier = Modifier
) {
    val track = state.currentTrack ?: return
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var lastLoadedVideoId by remember { mutableStateOf("") }
    var lastCmdSeq by remember { mutableLongStateOf(0L) }

    val latestOnEnded by rememberUpdatedState(onTrackEnded)
    val latestPlaying by rememberUpdatedState(state.playing)

    DisposableEffect(Unit) {
        onDispose {
            val wv = webViewRef
            webViewRef = null
            runCatching {
                wv?.stopLoading()
                wv?.loadUrl("about:blank")
                wv?.destroy()
            }
        }
    }

    // Load new video URL whenever videoId changes
    LaunchedEffect(track.videoId, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (lastLoadedVideoId != track.videoId) {
            lastLoadedVideoId = track.videoId
            wv.loadUrl(track.watchUrl)
        }
    }

    // Dispatch Play/Pause commands cleanly to the HTML5 <video> inside m.youtube.com
    LaunchedEffect(state.commandSeq, state.playing, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (state.commandSeq == lastCmdSeq) return@LaunchedEffect
        lastCmdSeq = state.commandSeq
        val js = if (state.playing) {
            """
            (function(){
              window.__bkShouldPlay = true;
              var skip = document.querySelector('.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern');
              if (skip) skip.click();
              var unmute = document.querySelector('.ytp-unmute');
              if (unmute) unmute.click();
              var bigPlay = document.querySelector('.ytp-large-play-button, button[aria-label*="Play"], button[aria-label*="เล่น"]');
              var v = document.querySelector('video');
              if (v) {
                v.muted = false;
                v.volume = 1.0;
                if (v.paused) {
                  v.play().catch(function(){ if (bigPlay) bigPlay.click(); });
                }
              } else if (bigPlay) {
                bigPlay.click();
              }
            })();
            """.trimIndent()
        } else {
            "(function(){window.__bkShouldPlay=false;var v=document.querySelector('video');if(v){v.pause();}})();"
        }
        runCatching { wv.evaluateJavascript(js, null) }
    }

    Surface(
        color = Color(0xFA041022),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (state.playing) Color(0xFFFF4FD8).copy(alpha = 0.78f) else accent.copy(alpha = 0.65f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Keep the exact same AndroidView slot always mounted!
            // - Collapsed (default): sits behind the opaque ~88dp music HUD (real full-width x 88dp size -> Chromium NEVER blocks autoplay!)
            // - Expanded (optional tap): reveals 178dp MV preview above the controls without reloading the song!
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            userAgentString =
                                "Mozilla/5.0 (Linux; Android 14; Xiaomi 11T Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                        }
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onEnded() {
                                    post { latestOnEnded() }
                                }
                            },
                            "BkYtBridge"
                        )
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                val shouldPlay = latestPlaying
                                // Live-tracked autoplay + unmute + auto-skip ads + end detection
                                val hookJs = """
                                    (function(){
                                      window.__bkShouldPlay = ${if (shouldPlay) "true" else "false"};
                                      if (window.__bkYtHooked) return;
                                      window.__bkYtHooked = true;
                                      var firedEnd = false;
                                      function tick(){
                                        try {
                                          var skip = document.querySelector('.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern');
                                          if (skip) skip.click();
                                          var unmute = document.querySelector('.ytp-unmute');
                                          if (unmute) unmute.click();
                                          var v = document.querySelector('video');
                                          if (v) {
                                            if (!v.__bkEndBound) {
                                              v.__bkEndBound = true;
                                              v.addEventListener('ended', function(){
                                                if (!firedEnd && window.BkYtBridge) { firedEnd = true; window.BkYtBridge.onEnded(); }
                                              });
                                            }
                                            if (window.__bkShouldPlay && v.paused && !v.ended) {
                                              v.muted = false;
                                              v.volume = 1.0;
                                              v.play().catch(function(){
                                                var bp = document.querySelector('.ytp-large-play-button, button[aria-label*="Play"], button[aria-label*="เล่น"]');
                                                if (bp) bp.click();
                                              });
                                            }
                                          }
                                        } catch(e){}
                                      }
                                      setTimeout(tick, 350);
                                      setTimeout(tick, 1000);
                                      setTimeout(tick, 2200);
                                      setInterval(tick, 2000);
                                    })();
                                """.trimIndent()
                                runCatching { view?.evaluateJavascript(hookJs, null) }
                            }
                        }
                        webViewRef = this
                        lastLoadedVideoId = track.videoId
                        loadUrl(track.watchUrl)
                    }
                },
                modifier = if (state.expanded) {
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(178.dp)
                        .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                } else {
                    Modifier.matchParentSize()
                }
            )

            // Front Opaque Ultra-Slim HUD Card: 28-Bar Full-Width Neon Equalizer + Single-Row Controls (~88dp total!)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (state.expanded) 178.dp else 0.dp)
                    .background(Color(0xFA041022))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // Full-width 28-bar Neon Equalizer Strip
                BkNeonMusicVisualizer(
                    active = state.playing,
                    accent = BkColors.Cyan,
                    barCount = 28,
                    modifier = Modifier.fillMaxWidth().height(26.dp)
                )

                // Compact Single-Row Music Control Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onTogglePlayPause() },
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Text(
                            text = track.title,
                            color = BkColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = buildString {
                            append(if (state.playing) "♫ MUSIC · DANCING" else if (state.pausedForVoice) "พักชั่วคราวตอนคุย" else "หยุดชั่วคราว")
                            if (track.channel.isNotBlank()) append(" · ${track.channel}")
                            if (track.duration.isNotBlank()) append(" (${track.duration})")
                        }
                        Text(
                            text = sub,
                            color = if (state.playing) Color(0xFFFF7CE5) else accent,
                            fontSize = 9.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = if (state.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "เล่น/หยุด",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (state.queue.size > 1) {
                        IconButton(onClick = onNext, modifier = Modifier.size(28.dp)) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = "เพลงถัดไป",
                                tint = BkColors.Cyan,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    IconButton(onClick = onToggleExpand, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = if (state.expanded) Icons.Default.KeyboardArrowDown else Icons.Default.OndemandVideo,
                            contentDescription = "ย่อ/ขยายวิดีโอ",
                            tint = BkColors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(track.watchUrl))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.OpenInNew,
                            contentDescription = "เปิดในแอป YouTube",
                            tint = BkColors.Amber,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    IconButton(onClick = onClose, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "ปิดเพลง",
                            tint = BkColors.Crimson,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Animated Neon Iron-Man Audio Spectrum Visualizer rendered purely in Compose when music is active
 * (0% CPU when music is off — not even composed!).
 */
@Composable
fun BkNeonMusicVisualizer(
    active: Boolean,
    accent: Color,
    barCount: Int = 14,
    modifier: Modifier = Modifier
) {
    val phase = if (active) {
        val inf = rememberInfiniteTransition(label = "bk_viz")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 950, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "bk_viz_phase"
        ).value
    } else {
        0f
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Bottom
    ) {
        for (i in 0 until barCount) {
            val frac = if (active) {
                val w1 = sin(phase + i * 0.72f)
                val w2 = sin(phase * 1.7f - i * 0.45f)
                (0.24f + 0.76f * ((w1 * 0.6f + w2 * 0.4f + 1f) * 0.5f)).coerceIn(0.18f, 1f)
            } else {
                0.20f
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(frac)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFFFF4FD8), accent)
                        )
                    )
            )
        }
    }
}

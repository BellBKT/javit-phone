package com.javit.companion.core.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.javit.companion.core.log.BkEventLog
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Offline 24 kHz Thai + English Neural TTS powered by **Capy Nano TTS v0.3** (`redeian/capy-nano-tts`, Apache-2.0).
 * Runs completely offline inside a lazy hidden Android WebView (V8 JIT, ~1.99 MB assets, zero ONNX Runtime bloat)
 * and outputs native 24 kHz mono PCM16 matching both Phone speaker playback and ESP32 Satellite UDP `:47811`.
 */
class CapyNanoTtsEngine(
    private val context: Context,
    private val log: BkEventLog? = null
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val initStarted = AtomicBoolean(false)
    private val readyLatch = CountDownLatch(1)
    @Volatile
    private var readyOk = false
    @Volatile
    private var readyError = ""
    @Volatile
    private var webView: WebView? = null
    @Volatile
    private var activeTrack: AudioTrack? = null

    private val reqSeq = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, PendingResult>()

    private class PendingResult {
        val latch = CountDownLatch(1)
        @Volatile var pcm: ShortArray? = null
        @Volatile var ms: Long = 0L
        @Volatile var error: String = ""
    }

    fun warmUpAsync() {
        if (!initStarted.compareAndSet(false, true)) return
        mainHandler.post { initWebViewOnMain() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initWebViewOnMain() {
        try {
            val wv = WebView(context.applicationContext)
            wv.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                allowFileAccess = false
                allowContentAccess = false
                // NOTE: Do NOT set blockNetworkLoads = true because Android WebView blocks https://capy.local
                // BEFORE shouldInterceptRequest runs. Offline isolation is strictly enforced below (host != HOST -> 403).
            }
            wv.addJavascriptInterface(JsBridge(), "CapyAndroid")
            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    if (uri.host != HOST) {
                        return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                    }
                    val rel = uri.path?.trimStart('/')?.ifBlank { "bridge.html" } ?: "bridge.html"
                    if (rel.contains("..")) return null
                    return try {
                        // Android AAPT2 automatically unpacks `.gz` assets (e.g. text.bin.gz -> text.bin);
                        // Capy's index.js checks gzip magic bytes and seamlessly accepts uncompressed buffers.
                        val stream = try {
                            context.assets.open("capy/$rel")
                        } catch (_: Throwable) {
                            if (rel.endsWith(".gz")) {
                                context.assets.open("capy/${rel.removeSuffix(".gz")}")
                            } else {
                                throw java.io.FileNotFoundException(rel)
                            }
                        }
                        val isText = rel.endsWith(".html") || rel.endsWith(".js")
                        val mime = when {
                            rel.endsWith(".html") -> "text/html"
                            rel.endsWith(".js") -> "text/javascript"
                            else -> "application/octet-stream"
                        }
                        val headers = mapOf(
                            "Access-Control-Allow-Origin" to "*",
                            "Cache-Control" to "no-store"
                        )
                        WebResourceResponse(mime, if (isText) "UTF-8" else null, 200, "OK", headers, stream)
                    } catch (_: Throwable) {
                        WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                    }
                }
            }
            webView = wv
            wv.loadUrl("https://$HOST/bridge.html")
        } catch (t: Throwable) {
            readyError = t.message ?: "WebView init failed"
            readyOk = false
            readyLatch.countDown()
            log?.warn("TTS", "Capy Nano WebView init failed: $readyError")
        }
    }

    /**
     * Synthesizes Thai/English text to a 24 kHz mono PCM16 ShortArray offline.
     * Safe to call from any background thread (never call on Android main thread!).
     */
    fun synthesize24kPcmBlocking(
        text: String,
        voice: String = VOICE_MALE,
        speed: Float = 1.05f,
        timeoutSec: Long = 10L
    ): ShortArray? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        warmUpAsync()
        if (!readyLatch.await(8, TimeUnit.SECONDS) || !readyOk) {
            return null
        }
        val wv = webView ?: return null
        val id = reqSeq.getAndIncrement()
        val holder = PendingResult()
        pending[id] = holder

        val safeText = JSONObject.quote(clean)
        val safeVoice = if (voice.equals(VOICE_FEMALE, ignoreCase = true)) VOICE_FEMALE else VOICE_MALE
        val safeSpeed = speed.coerceIn(0.75f, 1.45f)
        val js = "window.capySynthesize($id, $safeText, '$safeVoice', $safeSpeed);"
        mainHandler.post {
            runCatching { wv.evaluateJavascript(js, null) }.onFailure { e ->
                holder.error = e.message ?: "evaluateJavascript failed"
                holder.latch.countDown()
            }
        }

        val done = holder.latch.await(timeoutSec, TimeUnit.SECONDS)
        pending.remove(id)
        if (!done) {
            log?.warn("TTS", "Capy Nano synthesis timed out (${clean.take(24)})")
            return null
        }
        val pcm = holder.pcm
        if (pcm != null && pcm.isNotEmpty()) {
            log?.info("TTS", "Capy Nano ($safeVoice) ok samples=${pcm.size}", holder.ms)
        } else if (holder.error.isNotBlank()) {
            log?.warn("TTS", "Capy Nano error: ${holder.error}")
        }
        return pcm
    }

    /** Plays a 24 kHz mono PCM16 buffer directly on the phone speaker (blocking until finished or stopped). */
    fun playPcm24kOnPhoneBlocking(pcm: ShortArray): Boolean {
        if (pcm.isEmpty()) return false
        stopPlayback()
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minBuf * 2)
                .build()
        } catch (_: Throwable) {
            return false
        }
        activeTrack = track
        return try {
            track.play()
            var offset = 0
            while (offset < pcm.size && activeTrack === track) {
                val n = minOf(2400, pcm.size - offset)
                val written = track.write(pcm, offset, n)
                if (written <= 0) break
                offset += written
            }
            // Brief tail drain so last syllable never clips
            val tailMs = 120L
            Thread.sleep(tailMs)
            true
        } catch (_: Throwable) {
            false
        } finally {
            if (activeTrack === track) activeTrack = null
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    fun stopPlayback() {
        val t = activeTrack
        activeTrack = null
        if (t != null) {
            runCatching { t.pause() }
            runCatching { t.flush() }
            runCatching { t.stop() }
        }
    }

    fun release() {
        stopPlayback()
        mainHandler.post {
            val wv = webView
            webView = null
            runCatching { wv?.destroy() }
        }
    }

    private inner class JsBridge {
        @JavascriptInterface
        fun onReady(ok: Boolean, err: String) {
            readyOk = ok
            readyError = err
            readyLatch.countDown()
            if (ok) {
                log?.info("TTS", "Capy Nano TTS v0.3 engine READY (24kHz offline)")
            } else {
                log?.warn("TTS", "Capy Nano TTS v0.3 load failed: $err")
            }
        }

        @JavascriptInterface
        fun onResult(reqId: Int, pcmB64: String, ms: Int, err: String) {
            val holder = pending[reqId] ?: return
            holder.ms = ms.toLong()
            holder.error = err
            if (err.isBlank() && pcmB64.isNotBlank()) {
                holder.pcm = runCatching {
                    val bytes = Base64.decode(pcmB64, Base64.DEFAULT)
                    bytesToPcm16(bytes)
                }.getOrNull()
            }
            holder.latch.countDown()
        }
    }

    companion object {
        const val HOST = "capy.local"
        const val SAMPLE_RATE = 24_000
        const val VOICE_MALE = "male"
        const val VOICE_FEMALE = "female"

        const val ENGINE_CAPY_MALE = "capy_male"
        const val ENGINE_CAPY_FEMALE = "capy_female"
        const val ENGINE_ANDROID = "android"

        fun capyVoiceForMode(mode: String): String? = when (mode.trim().lowercase()) {
            ENGINE_CAPY_MALE -> VOICE_MALE
            ENGINE_CAPY_FEMALE -> VOICE_FEMALE
            else -> null
        }

        fun bytesToPcm16(leBytes: ByteArray): ShortArray {
            val count = leBytes.size / 2
            val out = ShortArray(count)
            val bb = ByteBuffer.wrap(leBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                out[i] = bb.short
            }
            return out
        }
    }
}

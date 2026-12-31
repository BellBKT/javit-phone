package com.javit.companion.core.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class AmbientSoundKind(val id: String, val labelTh: String) {
    RAIN("rain", "เสียงฝนตก"),
    OCEAN("ocean", "เสียงคลื่นทะเล"),
    BROWN("brown", "เสียงกล่อมนอน (Brown Noise)"),
    LOFI_PAD("lofi", "เสียงผ่อนคลาย Lo-Fi Pad");

    companion object {
        fun fromQuery(raw: String): AmbientSoundKind {
            val low = raw.lowercase()
            return when {
                low.contains("ทะเล") || low.contains("คลื่น") || low.contains("ocean") || low.contains("wave") -> OCEAN
                low.contains("brown") || low.contains("กล่อม") || low.contains("noise") || low.contains("นอน") -> BROWN
                low.contains("lofi") || low.contains("lo-fi") || low.contains("โลไฟ") || low.contains("ผ่อนคลาย") || low.contains("สมาธิ") -> LOFI_PAD
                else -> RAIN
            }
        }
    }
}

data class AmbientPlaybackState(
    val active: Boolean = false,
    val kind: AmbientSoundKind = AmbientSoundKind.RAIN,
    val toSatellites: Boolean = false,
    val sleepEndMs: Long = 0L,
    val volume: Float = 0.55f
)

/**
 * 100% offline procedural 24kHz ambient sound generator (Rain / Ocean / Brown Noise / Lo-Fi Pad)
 * with zero APK asset bloat, zero internet dependency, optional Sleep Timer fade-out, and optional
 * direct 24kHz PCM streaming to ESP32 Satellite speakers!
 */
class BkAmbientAudioEngine(
    private val onStreamChunkToSatellites: (ShortArray) -> Unit
) {
    private val _state = MutableStateFlow(AmbientPlaybackState())
    val state: StateFlow<AmbientPlaybackState> = _state.asStateFlow()

    @Volatile
    private var worker: Thread? = null
    @Volatile
    private var running = false
    @Volatile
    private var currentVolume = 0.55f

    fun start(
        kind: AmbientSoundKind,
        sleepMinutes: Int = 0,
        toSatellites: Boolean = false,
        volume: Float = currentVolume
    ) {
        stop()
        val vol = volume.coerceIn(0.10f, 1.0f)
        currentVolume = vol
        val sleepEnd = if (sleepMinutes > 0) System.currentTimeMillis() + sleepMinutes * 60_000L else 0L
        _state.value = AmbientPlaybackState(
            active = true,
            kind = kind,
            toSatellites = toSatellites,
            sleepEndMs = sleepEnd,
            volume = vol
        )
        running = true
        val t = Thread({ runLoop(kind, sleepEnd, toSatellites) }, "bk-ambient-24k")
        t.isDaemon = true
        worker = t
        t.start()
    }

    fun setVolume(vol: Float) {
        val v = vol.coerceIn(0.10f, 1.0f)
        currentVolume = v
        _state.value = _state.value.copy(volume = v)
    }

    fun stop() {
        running = false
        worker?.interrupt()
        worker = null
        if (_state.value.active) {
            _state.value = _state.value.copy(active = false, sleepEndMs = 0L)
        }
    }

    private fun runLoop(kind: AmbientSoundKind, sleepEndMs: Long, toSatellites: Boolean) {
        val sr = 24_000
        val chunkSamples = 2_400 // 100ms chunks for low latency & clean fade/stop
        val pcm = ShortArray(chunkSamples)
        val rng = Random()

        val track = if (!toSatellites) createPhoneTrack(sr) else null
        runCatching { track?.play() }

        // Pink / brown / wave filter states
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0
        var brown = 0.0
        var sampleIndex = 0L
        val satAccumulator = ShortArray(sr) // 1.0s smooth packet batch for satellites
        var satPos = 0

        try {
            while (running && !Thread.currentThread().isInterrupted) {
                val now = System.currentTimeMillis()
                var sleepGain = 1.0
                if (sleepEndMs > 0L) {
                    val rem = sleepEndMs - now
                    if (rem <= 0L) break
                    if (rem < 5_000L) sleepGain = (rem / 5_000.0).coerceIn(0.0, 1.0)
                }
                val gain = (currentVolume * sleepGain).coerceIn(0.0, 1.0)

                for (i in 0 until chunkSamples) {
                    val tSec = sampleIndex.toDouble() / sr.toDouble()
                    sampleIndex++
                    val white = rng.nextDouble() * 2.0 - 1.0
                    val sample = when (kind) {
                        AmbientSoundKind.RAIN -> {
                            b0 = 0.99765 * b0 + white * 0.0990460
                            b1 = 0.96300 * b1 + white * 0.2965164
                            b2 = 0.57000 * b2 + white * 1.0526913
                            val pink = (b0 + b1 + b2 + white * 0.1848) * 0.14
                            val swell = 0.85 + 0.15 * sin(2.0 * PI * 0.11 * tSec)
                            val drop = if (rng.nextInt(900) == 0) (rng.nextDouble() - 0.5) * 0.25 else 0.0
                            (pink * swell + drop)
                        }
                        AmbientSoundKind.OCEAN -> {
                            brown = (brown + white * 0.04).coerceIn(-1.0, 1.0) * 0.994
                            b0 = 0.97 * b0 + white * 0.12
                            val waveEnv = 0.28 + 0.72 * (0.5 - 0.5 * cos(2.0 * PI * (tSec / 7.5)))
                            (brown * 0.45 + b0 * 0.22) * waveEnv
                        }
                        AmbientSoundKind.BROWN -> {
                            brown = (brown + white * 0.032).coerceIn(-1.0, 1.0) * 0.996
                            brown * 0.65
                        }
                        AmbientSoundKind.LOFI_PAD -> {
                            // Warm Cmaj9 breathing drone + subtle vinyl/rain hush
                            val env = 0.72 + 0.28 * sin(2.0 * PI * 0.09 * tSec)
                            val c3 = sin(2.0 * PI * 130.81 * tSec) * 0.22
                            val g3 = sin(2.0 * PI * 196.00 * tSec) * 0.16
                            val b3 = sin(2.0 * PI * 246.94 * tSec) * 0.12
                            val d4 = sin(2.0 * PI * 293.66 * tSec) * 0.09 * (0.6 + 0.4 * sin(2.0 * PI * 0.15 * tSec))
                            b0 = 0.98 * b0 + white * 0.03
                            (c3 + g3 + b3 + d4) * env * 0.45 + b0 * 0.08
                        }
                    }
                    val scaled = (sample * gain * 26000.0).coerceIn(-32767.0, 32767.0)
                    pcm[i] = scaled.toInt().toShort()
                }

                if (track != null) {
                    val w = track.write(pcm, 0, chunkSamples)
                    if (w < 0) break
                } else {
                    // Stream cleanly to satellites in ~0.8s bursts at real-time pace
                    val copyLen = minOf(chunkSamples, satAccumulator.size - satPos)
                    System.arraycopy(pcm, 0, satAccumulator, satPos, copyLen)
                    satPos += copyLen
                    if (satPos >= 19_200) { // 800ms
                        val batch = satAccumulator.copyOf(satPos)
                        satPos = 0
                        onStreamChunkToSatellites(batch)
                        Thread.sleep(760L)
                    }
                }
            }
        } catch (_: InterruptedException) {
            // Normal stop
        } catch (_: Throwable) {
            // Safe exit
        } finally {
            running = false
            runCatching { track?.stop() }
            runCatching { track?.release() }
            _state.value = _state.value.copy(active = false, sleepEndMs = 0L)
        }
    }

    private fun createPhoneTrack(sr: Int): AudioTrack? = runCatching {
        val minBuf = AudioTrack.getMinBufferSize(
            sr,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sr)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuf * 2)
            .build()
    }.getOrNull()
}

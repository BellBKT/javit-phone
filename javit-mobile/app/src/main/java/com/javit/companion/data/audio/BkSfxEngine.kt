package com.javit.companion.data.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.sin

enum class BkSfxKind {
    WAKE,      // Ascending Stark cyan chime (520 -> 880 Hz)
    SLEEP,     // Descending gentle chime (680 -> 380 Hz)
    TOOL_OK,   // Crisp dual ping (740 -> 1040 Hz)
    SATELLITE, // Subtle telemetry blip (640 -> 960 Hz)
    IR_SEND    // Short tactical click-chirp (1200 Hz)
}

/**
 * D7: Lightweight synthesized J.A.R.V.I.S. holographic Sci-Fi SFX engine (zero audio files needed).
 */
class BkSfxEngine {
    @Volatile var enabled: Boolean = true
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bk-sfx").apply { isDaemon = true }
    }

    fun play(kind: BkSfxKind) {
        if (!enabled) return
        executor.execute {
            runCatching { playSync(kind) }
        }
    }

    private fun playSync(kind: BkSfxKind) {
        val sampleRate = 24_000
        val pcm = when (kind) {
            BkSfxKind.WAKE -> renderChirp(sampleRate, 520.0, 920.0, 140, 0.16)
            BkSfxKind.SLEEP -> renderChirp(sampleRate, 660.0, 360.0, 140, 0.14)
            BkSfxKind.TOOL_OK -> renderDoublePing(sampleRate, 760.0, 1080.0, 65, 0.14)
            BkSfxKind.SATELLITE -> renderDoublePing(sampleRate, 620.0, 940.0, 55, 0.12)
            BkSfxKind.IR_SEND -> renderChirp(sampleRate, 1180.0, 1340.0, 70, 0.12)
        }
        val bytes = pcm.size * 2
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(bytes.coerceAtLeast(1024))
            .build()
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((pcm.size * 1000L / sampleRate) + 35L)
        } finally {
            runCatching { track.stop(); track.release() }
        }
    }

    private fun renderChirp(sr: Int, f0: Double, f1: Double, ms: Int, gain: Double): ShortArray {
        val n = sr * ms / 1000
        var phase = 0.0
        return ShortArray(n) { i ->
            val t = i.toDouble() / n.coerceAtLeast(1)
            val env = sin(PI * t) // smooth fade in/out -> zero click
            val freq = f0 + (f1 - f0) * t
            phase += 2.0 * PI * freq / sr
            (sin(phase) * env * gain * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun renderDoublePing(sr: Int, f1: Double, f2: Double, toneMs: Int, gain: Double): ShortArray {
        val a = renderChirp(sr, f1, f1 * 1.03, toneMs, gain)
        val gap = ShortArray(sr * 25 / 1000)
        val b = renderChirp(sr, f2, f2 * 1.03, toneMs, gain)
        return a + gap + b
    }
}

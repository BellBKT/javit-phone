package com.javit.companion.data.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Far-field 100% silent hands-free audio listener with Pre-Roll Ring Buffer + Software AGC:
 * - Zero Google SpeechRecognizer polling -> ZERO "ตึ๊กๆ" chimes on Xiaomi HyperOS.
 * - Uses full-gain AudioSource.MIC with configurable sensitivity (1..10, default 8 = ~2-3m far-field).
 * - Maintains a 0.8s pre-roll ring buffer so the FIRST syllable is NEVER cut off.
 * - Continues recording until 1.1s of silence, applies automatic gain boost (AGC) for distant voices,
 *   and delivers clean 16 kHz mono WAV directly to Gemini Native Audio.
 */
class JavitWakeListener(
    private val context: Context,
    private val onSpeechStart: () -> Unit,
    private val onAudioCaptured: (wavBytes: ByteArray, durationMs: Int, peakRms: Int) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger(0)
    private val recordLock = Any()

    @Volatile private var enabled = false
    @Volatile private var paused = false
    @Volatile private var activeRecord: AudioRecord? = null
    @Volatile private var lastTriggerMs = 0L
    @Volatile private var sensitivity = 8 // 1..10 (10 = most sensitive)
    @Volatile private var agcEnabled = true

    private var workerThread: Thread? = null

    private val _statusText = MutableStateFlow("ปิดอยู่")
    val statusText = _statusText.asStateFlow()

    private val _liveRms = MutableStateFlow(0f)
    val liveRms = _liveRms.asStateFlow()

    private val _capturing = MutableStateFlow(false)
    val capturing = _capturing.asStateFlow()

    private val restartRunnable = Runnable {
        if (enabled && !paused) startVadLoop()
    }

    fun configure(sensitivityLevel: Int, enableAgc: Boolean) {
        sensitivity = sensitivityLevel.coerceIn(1, 10)
        agcEnabled = enableAgc
    }

    fun setEnabled(on: Boolean) {
        mainHandler.post {
            enabled = on
            if (on) {
                if (!hasMicPermission()) {
                    _statusText.value = "ยังไม่ได้อนุญาตไมโครโฟน"
                    enabled = false
                    return@post
                }
                if (!paused) startVadLoop()
                else _statusText.value = "พักชั่วคราว..."
            } else {
                stopVadLoop()
                _liveRms.value = 0f
                _capturing.value = false
                _statusText.value = "ปิดอยู่"
            }
        }
    }

    fun setPaused(shouldPause: Boolean) {
        mainHandler.post {
            if (paused == shouldPause) return@post
            paused = shouldPause
            if (paused) {
                stopVadLoop()
                _liveRms.value = 0f
                _capturing.value = false
                if (enabled) _statusText.value = "พักชั่วคราว..."
            } else if (enabled) {
                scheduleRestart(500L)
            }
        }
    }

    fun destroy() {
        mainHandler.post {
            enabled = false
            stopVadLoop()
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (enabled && !paused) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun stopVadLoop() {
        mainHandler.removeCallbacks(restartRunnable)
        generation.incrementAndGet()
        synchronized(recordLock) {
            try { activeRecord?.stop() } catch (_: Throwable) {}
            try { activeRecord?.release() } catch (_: Throwable) {}
            activeRecord = null
        }
        workerThread?.interrupt()
        workerThread = null
    }

    private fun startVadLoop() {
        if (!enabled || paused || !hasMicPermission()) return
        stopVadLoop()
        val myGen = generation.incrementAndGet()
        val t = Thread({ runSilentFarFieldLoop(myGen) }, "bk-farfield-vad").apply {
            isDaemon = true
        }
        workerThread = t
        t.start()
    }

    private fun createAudioRecord(bufferBytes: Int): AudioRecord? {
        // MIC gives full far-field gain on Xiaomi HyperOS (unlike VOICE_RECOGNITION which attenuates distant voices)
        val sources = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )
        for (src in sources) {
            val rec = try {
                AudioRecord(
                    src,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes
                )
            } catch (_: Throwable) {
                null
            }
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) return rec
            try { rec?.release() } catch (_: Throwable) {}
        }
        return null
    }

    /** Sensitivity 1..10 -> (minRmsFloor, noiseMultiplier). Level 8 ≈ 200 RMS (2-3m normal speech). */
    private fun thresholds(): Pair<Double, Double> {
        val s = sensitivity.coerceIn(1, 10)
        val minRms = when (s) {
            10 -> 100.0
            9 -> 140.0
            8 -> 195.0
            7 -> 270.0
            6 -> 360.0
            5 -> 480.0
            4 -> 620.0
            3 -> 780.0
            2 -> 960.0
            else -> 1150.0
        }
        val mult = (3.1 - (s - 1) * 0.13).coerceIn(1.85, 3.1)
        return minRms to mult
    }

    private fun runSilentFarFieldLoop(myGen: Int) {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            _statusText.value = "ไมโครโฟนไม่พร้อมใช้งาน"
            return
        }
        val bufferBytes = maxOf(minBuf * 2, FRAME_SAMPLES * 2 * 4)
        val recorder = createAudioRecord(bufferBytes)
        if (recorder == null) {
            _statusText.value = "เปิดไมค์ไม่สำเร็จ"
            return
        }

        synchronized(recordLock) {
            if (generation.get() != myGen || !enabled || paused) {
                try { recorder.release() } catch (_: Throwable) {}
                return
            }
            activeRecord = recorder
        }

        val frame = ShortArray(FRAME_SAMPLES)
        val preRoll = ArrayDeque<ShortArray>(PRE_ROLL_FRAMES + 2)
        val capturedSamples = ArrayList<Short>(SAMPLE_RATE * 4)

        var noiseFloor = 120.0
        var warmupFrames = WARMUP_FRAMES
        var speechFrames = 0
        var recording = false
        var silenceFrames = 0
        var recordedFrames = 0
        var peakRms = 0.0

        var readyWav: ByteArray? = null
        var readyDurationMs = 0

        try {
            recorder.startRecording()
            _statusText.value = "ฟังระยะไกล (เงียบ · ระดับ $sensitivity)"

            while (generation.get() == myGen && enabled && !paused && !Thread.currentThread().isInterrupted) {
                val read = recorder.read(frame, 0, frame.size)
                if (read <= 0) {
                    if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) break
                    continue
                }

                var sumSq = 0.0
                for (i in 0 until read) {
                    val v = frame[i].toDouble()
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / read)
                _liveRms.value = (rms / 2400.0).toFloat().coerceIn(0f, 1f)

                val copy = frame.copyOf(read)
                if (!recording) {
                    if (preRoll.size >= PRE_ROLL_FRAMES) preRoll.removeFirst()
                    preRoll.addLast(copy)

                    if (warmupFrames > 0) {
                        warmupFrames--
                        noiseFloor = (noiseFloor * 0.7) + (rms * 0.3)
                        continue
                    }

                    val (minRms, mult) = thresholds()
                    val triggerThreshold = maxOf(minRms, noiseFloor * mult)
                    val now = System.currentTimeMillis()
                    if (rms >= triggerThreshold && now - lastTriggerMs >= COOLDOWN_MS) {
                        speechFrames++
                        if (rms > peakRms) peakRms = rms
                        if (speechFrames >= TRIGGER_FRAMES) {
                            recording = true
                            _capturing.value = true
                            _statusText.value = "กำลังรับเสียงพูด..."
                            silenceFrames = 0
                            recordedFrames = 0
                            capturedSamples.clear()
                            preRoll.forEach { chunk ->
                                for (s in chunk) capturedSamples.add(s)
                            }
                            preRoll.clear()
                            mainHandler.post {
                                if (enabled && !paused) onSpeechStart()
                            }
                        }
                    } else {
                        speechFrames = (speechFrames - 1).coerceAtLeast(0)
                        val clamped = rms.coerceAtMost(triggerThreshold)
                        noiseFloor = (noiseFloor * 0.96) + (clamped * 0.04)
                    }
                } else {
                    for (s in copy) capturedSamples.add(s)
                    recordedFrames++
                    if (rms > peakRms) peakRms = rms

                    val (minRms, mult) = thresholds()
                    val keepAliveThreshold = maxOf(minRms * 0.65, noiseFloor * (mult * 0.72))
                    if (rms >= keepAliveThreshold) {
                        silenceFrames = 0
                    } else {
                        silenceFrames++
                    }

                    val reachedSilence = silenceFrames >= END_SILENCE_FRAMES && recordedFrames >= MIN_SPEECH_FRAMES
                    val reachedMax = recordedFrames >= MAX_CAPTURE_FRAMES
                    if (reachedSilence || reachedMax) {
                        lastTriggerMs = System.currentTimeMillis()
                        val rawPcm = ShortArray(capturedSamples.size) { capturedSamples[it] }
                        val boosted = if (agcEnabled) applySoftwareAgc(rawPcm) else rawPcm
                        readyWav = encodePcm16Wav(boosted, SAMPLE_RATE)
                        readyDurationMs = (rawPcm.size * 1000) / SAMPLE_RATE
                        break
                    }
                }
            }
        } catch (_: Throwable) {
            // Interrupted or released on pause/stop
        } finally {
            _capturing.value = false
            _liveRms.value = 0f
            synchronized(recordLock) {
                if (activeRecord === recorder) activeRecord = null
            }
            try { recorder.stop() } catch (_: Throwable) {}
            try { recorder.release() } catch (_: Throwable) {}
        }

        val wav = readyWav
        if (wav != null && generation.get() == myGen && enabled && !paused) {
            val peakInt = peakRms.roundToInt()
            mainHandler.post {
                if (enabled && !paused) {
                    _statusText.value = "กำลังส่งเสียงให้ BK..."
                    onAudioCaptured(wav, readyDurationMs, peakInt)
                }
            }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 640 // 40ms
        private const val PRE_ROLL_FRAMES = 20 // 800ms before speech starts
        private const val WARMUP_FRAMES = 8 // 320ms ambient calibration
        private const val TRIGGER_FRAMES = 4 // 160ms voice onset
        private const val MIN_SPEECH_FRAMES = 10 // at least 400ms after trigger
        private const val END_SILENCE_FRAMES = 27 // ~1.08s trailing silence
        private const val MAX_CAPTURE_FRAMES = 225 // 9s max single utterance
        private const val COOLDOWN_MS = 1_500L

        /** Normalizes quiet far-field speech up to crisp level (capped at 10x so silent rooms don't hiss). */
        fun applySoftwareAgc(samples: ShortArray): ShortArray {
            if (samples.isEmpty()) return samples
            var peak = 0
            for (s in samples) {
                val a = abs(s.toInt())
                if (a > peak) peak = a
            }
            if (peak < 40) return samples
            val targetPeak = 24_000.0
            val gain = (targetPeak / peak.toDouble()).coerceIn(1.0, 10.0)
            if (gain <= 1.05) return samples
            return ShortArray(samples.size) { i ->
                (samples[i] * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }

        /** Encodes 16-bit signed little-endian mono PCM into a standard RIFF WAV container. */
        fun encodePcm16Wav(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
            val dataSize = samples.size * 2
            val out = ByteArrayOutputStream(44 + dataSize)
            fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
            fun writeIntLE(v: Int) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
                out.write((v ushr 16) and 0xFF)
                out.write((v ushr 24) and 0xFF)
            }
            fun writeShortLE(v: Int) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
            }

            writeAscii("RIFF")
            writeIntLE(36 + dataSize)
            writeAscii("WAVE")
            writeAscii("fmt ")
            writeIntLE(16) // PCM fmt chunk size
            writeShortLE(1) // PCM format
            writeShortLE(1) // mono
            writeIntLE(sampleRate)
            writeIntLE(sampleRate * 2) // byteRate
            writeShortLE(2) // blockAlign
            writeShortLE(16) // bitsPerSample
            writeAscii("data")
            writeIntLE(dataSize)
            for (s in samples) writeShortLE(s.toInt())
            return out.toByteArray()
        }
    }
}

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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * 100% silent hands-free Voice Activity Detector (VAD) using raw AudioRecord PCM16.
 * Unlike looping Android SpeechRecognizer (which triggers HyperOS/Google start-stop "ติ๊กๆ" chimes
 * every few seconds), AudioRecord listens completely silently with zero system beeps and only
 * activates speech recognition once sustained speech energy above the adaptive ambient floor is heard.
 */
class JavitWakeListener(
    private val context: Context,
    private val onWakeDetected: (keyword: String, remainderCommand: String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger(0)
    private val recordLock = Any()

    @Volatile private var enabled = false
    @Volatile private var paused = false
    @Volatile private var activeRecord: AudioRecord? = null
    @Volatile private var lastTriggerMs = 0L

    private var workerThread: Thread? = null

    private val _statusText = MutableStateFlow("ปิดอยู่")
    val statusText = _statusText.asStateFlow()

    private val restartRunnable = Runnable {
        if (enabled && !paused) startVadLoop()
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
                if (enabled) _statusText.value = "พักชั่วคราว..."
            } else if (enabled) {
                scheduleRestart(900L)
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
            try {
                activeRecord?.stop()
            } catch (_: Throwable) {}
            try {
                activeRecord?.release()
            } catch (_: Throwable) {}
            activeRecord = null
        }
        workerThread?.interrupt()
        workerThread = null
    }

    private fun startVadLoop() {
        if (!enabled || paused || !hasMicPermission()) return
        stopVadLoop()
        val myGen = generation.incrementAndGet()
        val t = Thread({ runSilentVad(myGen) }, "bk-silent-vad").apply {
            isDaemon = true
        }
        workerThread = t
        t.start()
    }

    private fun createAudioRecord(bufferBytes: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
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
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            try {
                rec?.release()
            } catch (_: Throwable) {}
        }
        return null
    }

    private fun runSilentVad(myGen: Int) {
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
            _statusText.value = "เปิดไมค์แบบเงียบไม่สำเร็จ"
            return
        }

        synchronized(recordLock) {
            if (generation.get() != myGen || !enabled || paused) {
                try {
                    recorder.release()
                } catch (_: Throwable) {}
                return
            }
            activeRecord = recorder
        }

        val frame = ShortArray(FRAME_SAMPLES)
        var noiseFloor = INITIAL_NOISE_FLOOR
        var warmupFrames = WARMUP_FRAMES
        var speechFrames = 0
        var triggered = false

        try {
            recorder.startRecording()
            _statusText.value = "ฟังอัตโนมัติ (เงียบ)"

            while (generation.get() == myGen && enabled && !paused && !Thread.currentThread().isInterrupted) {
                val read = recorder.read(frame, 0, frame.size)
                if (read <= 0) {
                    if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) break
                    continue
                }

                var sumSq = 0.0
                for (i in 0 until read) {
                    val s = frame[i].toDouble()
                    sumSq += s * s
                }
                val rms = sqrt(sumSq / read)

                if (warmupFrames > 0) {
                    warmupFrames--
                    noiseFloor = (noiseFloor * 0.75) + (rms * 0.25)
                    continue
                }

                val threshold = maxOf(MIN_SPEECH_RMS, noiseFloor * SPEECH_MULTIPLIER)
                val now = System.currentTimeMillis()
                if (rms >= threshold && now - lastTriggerMs >= COOLDOWN_MS) {
                    speechFrames++
                    if (speechFrames >= REQUIRED_SPEECH_FRAMES) {
                        lastTriggerMs = now
                        triggered = true
                        break
                    }
                } else {
                    speechFrames = (speechFrames - 1).coerceAtLeast(0)
                    // Gently track steady ambient noise (fan / AC) without letting speech raise it fast
                    val clamped = rms.coerceAtMost(threshold)
                    noiseFloor = (noiseFloor * 0.96) + (clamped * 0.04)
                }
            }
        } catch (_: Throwable) {
            // Interrupted or released on pause/stop
        } finally {
            synchronized(recordLock) {
                if (activeRecord === recorder) activeRecord = null
            }
            try {
                recorder.stop()
            } catch (_: Throwable) {}
            try {
                recorder.release()
            } catch (_: Throwable) {}
        }

        if (triggered && generation.get() == myGen && enabled && !paused) {
            mainHandler.post {
                if (enabled && !paused) {
                    _statusText.value = "ได้ยินเสียงพูด — กำลังฟัง..."
                    onWakeDetected("vad", "")
                }
            }
        }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 640 // 40ms
        const val WARMUP_FRAMES = 10  // 400ms ambient calibration
        const val INITIAL_NOISE_FLOOR = 280.0
        const val MIN_SPEECH_RMS = 1150.0
        const val SPEECH_MULTIPLIER = 3.2
        const val REQUIRED_SPEECH_FRAMES = 6 // 240ms sustained voice
        const val COOLDOWN_MS = 3_000L
    }
}

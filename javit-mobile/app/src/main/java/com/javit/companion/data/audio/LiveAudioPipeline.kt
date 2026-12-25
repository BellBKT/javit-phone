package com.javit.companion.data.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Full-duplex low-latency audio pipeline for Gemini 4 Live on Xiaomi 11T Pro:
 * - Capture: 16 kHz mono PCM16 (40ms = 640 samples) with hardware AEC + NS + AGC + software boost
 * - C3 Zero-Beep Quota-Saving Standby Gate: when `standbyGate = true`, mic stays open locally with
 *   ZERO beep and buffers the last 1.2s of audio in a pre-roll ring; only when sustained human speech
 *   (>= 120ms) is detected does it wake Gemini 4 Live and flush the pre-roll so zero syllables are lost!
 * - A5 End-of-Speech Detector: notifies `onSpeechEnded` when user finishes a phrase so latency is accurate.
 * - Playback: 24 kHz mono PCM16 AudioTrack streaming Gemini's native voice with instant `flushSpeaker()` barge-in.
 */
class LiveAudioPipeline(
    private val context: Context,
    private val onMicChunk16k: (pcm16: ShortArray, count: Int) -> Unit,
    private val onSpeechOnset: () -> Unit = {},
    private val onSpeechEnded: () -> Unit = {},
    private val onStandbyVoiceTrigger: () -> Unit = {}
) {
    private val _capturing = MutableStateFlow(false)
    val capturing: StateFlow<Boolean> = _capturing.asStateFlow()

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val _micRms = MutableStateFlow(0f)
    val micRms: StateFlow<Float> = _micRms.asStateFlow()

    private val _speakerRms = MutableStateFlow(0f)
    val speakerRms: StateFlow<Float> = _speakerRms.asStateFlow()

    private val _standbyArmed = MutableStateFlow(false)
    val standbyArmed: StateFlow<Boolean> = _standbyArmed.asStateFlow()

    private val running = AtomicBoolean(false)
    private val gen = AtomicInteger(0)
    private val speakerQueue = LinkedBlockingQueue<ShortArray>(96)
    private val preRollLock = Any()
    private val preRoll = ArrayDeque<ShortArray>(PRE_ROLL_FRAMES)

    @Volatile private var micMuted = false
    @Volatile private var standbyGate = false
    @Volatile private var sensitivity = 8 // 1..10
    @Volatile private var agcBoost = true
    @Volatile private var lastSpeakerWriteMs = 0L

    private var recordThread: Thread? = null
    private var playThread: Thread? = null
    private var activeRecord: AudioRecord? = null
    private var activeTrack: AudioTrack? = null

    fun configure(micSensitivity: Int, enableAgc: Boolean) {
        sensitivity = micSensitivity.coerceIn(1, 10)
        agcBoost = enableAgc
    }

    fun setMicMuted(muted: Boolean) {
        micMuted = muted
        if (muted) _micRms.value = 0f
    }

    /** C3: When true, mic listens locally (ZERO beep, ZERO WebSocket quota) and triggers wake on sustained speech. */
    fun setStandbyGate(enabled: Boolean) {
        standbyGate = enabled
        _standbyArmed.value = enabled && running.get()
        if (!enabled) {
            synchronized(preRollLock) { preRoll.clear() }
        }
    }

    /** Drains buffered pre-roll speech frames (up to ~1.2s) right after Gemini Live reaches READY. */
    fun drainPreRoll(): List<ShortArray> = synchronized(preRollLock) {
        val list = preRoll.toList()
        preRoll.clear()
        list
    }

    fun start(): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        if (running.getAndSet(true)) {
            _standbyArmed.value = standbyGate
            return true
        }
        val myGen = gen.incrementAndGet()
        _standbyArmed.value = standbyGate

        playThread = Thread({ runPlaybackLoop(myGen) }, "bk-live-spk-24k").apply {
            isDaemon = true
            start()
        }
        recordThread = Thread({ runCaptureLoop(myGen) }, "bk-live-mic-16k").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stop() {
        running.set(false)
        standbyGate = false
        _standbyArmed.value = false
        gen.incrementAndGet()
        speakerQueue.clear()
        synchronized(preRollLock) { preRoll.clear() }
        try { activeRecord?.stop() } catch (_: Throwable) {}
        try { activeRecord?.release() } catch (_: Throwable) {}
        activeRecord = null
        try { activeTrack?.pause(); activeTrack?.flush(); activeTrack?.release() } catch (_: Throwable) {}
        activeTrack = null
        recordThread?.interrupt()
        playThread?.interrupt()
        recordThread = null
        playThread = null
        _capturing.value = false
        _speaking.value = false
        _micRms.value = 0f
        _speakerRms.value = 0f
    }

    fun enqueueSpeaker24k(pcm: ShortArray) {
        if (!running.get() || pcm.isEmpty()) return
        if (!speakerQueue.offer(pcm)) {
            speakerQueue.poll()
            speakerQueue.offer(pcm)
        }
    }

    /** Instant barge-in: drops queued speaker audio immediately when user interrupts BK. */
    fun flushSpeaker() {
        speakerQueue.clear()
        try {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.play()
        } catch (_: Throwable) {}
        _speaking.value = false
        _speakerRms.value = 0f
    }

    private fun runCaptureLoop(myGen: Int) {
        val minBuf = AudioRecord.getMinBufferSize(
            MIC_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(MIC_FRAME_SAMPLES * 4)

        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC
        )
        var rec: AudioRecord? = null
        for (src in sources) {
            val candidate = try {
                AudioRecord(
                    src,
                    MIC_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            } catch (_: Throwable) { null }
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                rec = candidate
                break
            }
            try { candidate?.release() } catch (_: Throwable) {}
        }
        val recorder = rec ?: return
        activeRecord = recorder

        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        var agc: AutomaticGainControl? = null
        try {
            val sid = recorder.audioSessionId
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sid)?.apply { enabled = true }
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sid)?.apply { enabled = true }
            }
            if (AutomaticGainControl.isAvailable()) {
                agc = AutomaticGainControl.create(sid)?.apply { enabled = true }
            }
        } catch (_: Throwable) {}

        val buf = ShortArray(MIC_FRAME_SAMPLES)
        var lastOnsetMs = 0L
        var lastTriggerMs = 0L
        var speechFrames = 0
        var inSpeech = false
        var lastVoiceMs = 0L

        try {
            recorder.startRecording()
            _capturing.value = true

            while (running.get() && gen.get() == myGen && !Thread.currentThread().isInterrupted) {
                val read = recorder.read(buf, 0, buf.size)
                if (read <= 0) continue
                if (micMuted) {
                    _micRms.value = 0f
                    speechFrames = 0
                    inSpeech = false
                    continue
                }

                val swGain = if (agcBoost) {
                    (0.8 + sensitivity * 0.18).coerceIn(1.0, 2.6)
                } else 1.0

                var sumSq = 0.0
                val out = if (swGain > 1.05) {
                    ShortArray(read) { i ->
                        val v = (buf[i] * swGain).roundToInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        sumSq += v.toDouble() * v.toDouble()
                        v.toShort()
                    }
                } else {
                    for (i in 0 until read) {
                        val v = buf[i].toDouble()
                        sumSq += v * v
                    }
                    buf
                }

                val rms = sqrt(sumSq / read)
                _micRms.value = (rms / 2400.0).toFloat().coerceIn(0f, 1f)

                val now = System.currentTimeMillis()
                val triggerRms = (1200.0 - sensitivity * 95.0).coerceIn(180.0, 1000.0)
                val isVoice = rms >= triggerRms

                if (isVoice) {
                    speechFrames++
                    lastVoiceMs = now
                    if (!inSpeech && speechFrames >= 2) {
                        inSpeech = true
                        if (now - lastOnsetMs > 2500L) {
                            lastOnsetMs = now
                            onSpeechOnset()
                        }
                    }
                } else {
                    speechFrames = 0
                    if (inSpeech && now - lastVoiceMs >= 550L) {
                        inSpeech = false
                        onSpeechEnded()
                    }
                }

                if (standbyGate) {
                    // C3: Keep rolling 1.2s pre-roll so the user's opening words are never cut off
                    val copy = if (out === buf) buf.copyOf(read) else out
                    synchronized(preRollLock) {
                        while (preRoll.size >= PRE_ROLL_FRAMES) preRoll.removeFirst()
                        preRoll.addLast(copy)
                    }
                    // Require >= 4 consecutive voiced frames (~160ms) to ignore coughs/knocks/clicks
                    if (speechFrames >= 4 && now - lastTriggerMs > 3000L && !_speaking.value) {
                        lastTriggerMs = now
                        standbyGate = false
                        _standbyArmed.value = false
                        onStandbyVoiceTrigger()
                    }
                } else {
                    onMicChunk16k(out, read)
                }
            }
        } catch (_: Throwable) {
        } finally {
            _capturing.value = false
            _standbyArmed.value = false
            _micRms.value = 0f
            try { aec?.release() } catch (_: Throwable) {}
            try { ns?.release() } catch (_: Throwable) {}
            try { agc?.release() } catch (_: Throwable) {}
            try { recorder.stop() } catch (_: Throwable) {}
            try { recorder.release() } catch (_: Throwable) {}
            if (activeRecord === recorder) activeRecord = null
        }
    }

    private fun runPlaybackLoop(myGen: Int) {
        val minBuf = AudioTrack.getMinBufferSize(
            SPK_RATE,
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
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SPK_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minBuf * 3)
                .build()
        } catch (_: Throwable) {
            null
        } ?: return

        activeTrack = track
        try {
            track.play()
            while (running.get() && gen.get() == myGen && !Thread.currentThread().isInterrupted) {
                val chunk = speakerQueue.poll(120, TimeUnit.MILLISECONDS)
                if (chunk == null) {
                    if (_speaking.value && System.currentTimeMillis() - lastSpeakerWriteMs > 320L) {
                        _speaking.value = false
                        _speakerRms.value = 0f
                    }
                    continue
                }
                lastSpeakerWriteMs = System.currentTimeMillis()
                _speaking.value = true

                var peak = 0
                for (s in chunk) {
                    val a = abs(s.toInt())
                    if (a > peak) peak = a
                }
                _speakerRms.value = (peak / 18_000f).coerceIn(0.08f, 1f)

                track.write(chunk, 0, chunk.size)
            }
        } catch (_: Throwable) {
        } finally {
            _speaking.value = false
            _speakerRms.value = 0f
            try { track.pause(); track.flush(); track.release() } catch (_: Throwable) {}
            if (activeTrack === track) activeTrack = null
        }
    }

    private companion object {
        const val MIC_RATE = 16_000
        const val SPK_RATE = 24_000
        const val MIC_FRAME_SAMPLES = 640 // 40ms
        const val PRE_ROLL_FRAMES = 30    // 1.2 seconds rolling pre-roll
    }
}

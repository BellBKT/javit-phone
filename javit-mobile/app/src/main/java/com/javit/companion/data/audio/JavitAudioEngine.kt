package com.javit.companion.data.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * เอนจินรับ-ส่งเสียง 2 ทางกับบอร์ดหลัก JAVIT ES3C28P ผ่านโปรโตคอล Satellite UDP (พอร์ต 47810)
 * - ขาส่ง (ไมค์มือถือ): 16 kHz, 16-bit mono PCM (20ms = 640 bytes/packet)
 * - ขารับ (เสียงตอบจาก Gemini): 24 kHz, 16-bit mono PCM (20ms = 960 bytes/packet)
 * - รองรับ HMAC-SHA256 tag (8 ไบต์) ตรงกับ SatelliteProtocol.h บน ESP32
 */
class JavitAudioEngine(private val scope: CoroutineScope) {
    companion object {
        private const val MAIN_UDP_PORT = 47810
        private const val LOCAL_UDP_PORT = 47811
        private const val MIC_RATE = 16000
        private const val SPK_RATE = 24000
        private const val MIC_FRAME_SAMPLES = 320   // 20 ms
        private const val MIC_FRAME_BYTES = MIC_FRAME_SAMPLES * 2
        private const val SPK_PREBUF_BYTES = 5760   // ~120 ms jitter buffer @ 24 kHz 16-bit (กันเสียงกระตุก)
        private const val HEADER_LEN = 8
        private const val TAG_LEN = 8

        private const val MSG_HELLO: Byte = 1
        private const val MSG_HELLO_ACK: Byte = 2
        private const val MSG_MIC: Byte = 3
        private const val MSG_SPK: Byte = 4
        private const val MSG_CTRL: Byte = 5
        private const val MSG_PING: Byte = 6
        private const val MSG_PONG: Byte = 7

        private const val CTRL_START: Byte = 1
        private const val CTRL_STOP: Byte = 2
        private const val CTRL_INTERRUPT: Byte = 3
        private const val CTRL_SPEAK_START: Byte = 4
        private const val CTRL_SPEAK_END: Byte = 5
    }

    private val _active = MutableStateFlow(false)
    val active = _active.asStateFlow()

    private val _talking = MutableStateFlow(false)
    val talking = _talking.asStateFlow()

    private val _speaking = MutableStateFlow(false)
    val speaking = _speaking.asStateFlow()

    private val _micTxPackets = MutableStateFlow(0L)
    val micTxPackets = _micTxPackets.asStateFlow()

    private val _spkRxPackets = MutableStateFlow(0L)
    val spkRxPackets = _spkRxPackets.asStateFlow()

    private var socket: DatagramSocket? = null
    private var mainAddr: InetAddress? = null
    private var sharedKey: String = ""
    private var rxJob: Job? = null
    private var pingJob: Job? = null
    private var micJob: Job? = null
    private var audioTrack: AudioTrack? = null

    private val txSeq = AtomicInteger(0)
    private val isStreamingMic = AtomicBoolean(false)
    private val txCount = AtomicLong(0)
    private val rxCount = AtomicLong(0)
    private val sendLock = Any()

    // Jitter Buffer สำหรับพักเสียงตอบ 120 ms ก่อนเริ่มเล่น (แก้เสียงกระตุกจาก Wi-Fi)
    private val spkPrebuf = ArrayList<ByteArray>(8)
    private var spkPrebufBytes = 0
    private var spkBuffering = true

    /** เปิดโหมดเสียงมือถือ (Handover -> Mobile Mode) */
    fun start(host: String, key: String = "") {
        stop()
        if (host.isBlank()) return
        sharedKey = key

        scope.launch(Dispatchers.IO) {
            try {
                val addr = InetAddress.getByName(host)
                // ผูกพอร์ต 47811 (kSatPort) เพื่อให้รับเสียงตอบ 24 kHz จากบอร์ดหลักได้ตรงพอร์ต
                val sock = try {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        bind(java.net.InetSocketAddress(LOCAL_UDP_PORT))
                        soTimeout = 250
                    }
                } catch (_: Throwable) {
                    DatagramSocket().apply { soTimeout = 250 }
                }
                mainAddr = addr
                socket = sock
                _active.value = true

                // สร้าง AudioTrack 24 kHz mono 16-bit (USAGE_MEDIA ออกลำโพงหลักชัดเจนและเสถียรทุกรุ่น)
                val minBuf = AudioTrack.getMinBufferSize(
                    SPK_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SPK_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minBuf * 4, 32768))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    audioTrack = track
                    track.play()
                } else {
                    track.release()
                }

                // ส่ง HELLO ลงทะเบียน IP/Port ของมือถือกับบอร์ดหลัก
                val name = "javit-mobile".toByteArray(Charsets.UTF_8)
                sendPacket(MSG_HELLO, name, name.size)

                // รักษาการเชื่อมต่อ UDP (PING ทุก 3 วิ)
                pingJob = scope.launch(Dispatchers.IO) {
                    while (isActive && _active.value) {
                        delay(3000)
                        if (!isStreamingMic.get()) {
                            sendPacket(MSG_PING, null, 0)
                        }
                    }
                }

                // ลูปรับเสียงตอบ 24 kHz จากบอร์ดหลัก
                rxJob = scope.launch(Dispatchers.IO) {
                    val buf = ByteArray(1200)
                    var lastSpkMs = 0L
                    while (isActive && _active.value) {
                        try {
                            val pkt = DatagramPacket(buf, buf.size)
                            sock.receive(pkt)
                            handlePacket(pkt.data, pkt.length) {
                                lastSpkMs = System.currentTimeMillis()
                            }
                        } catch (_: SocketTimeoutException) {
                            if (_speaking.value && System.currentTimeMillis() - lastSpkMs > 450L) {
                                _speaking.value = false
                            }
                        } catch (_: Exception) {
                            if (!_active.value) break
                        }
                    }
                }
            } catch (_: Throwable) {
                stop()
            }
        }
    }

    /** ปิดโหมดเสียงมือถือ (Handover กลับ -> Robot Mode) */
    fun stop() {
        stopTalking()
        _active.value = false
        _speaking.value = false
        rxJob?.cancel(); rxJob = null
        pingJob?.cancel(); pingJob = null
        micJob?.cancel(); micJob = null
        try { audioTrack?.stop(); audioTrack?.release() } catch (_: Exception) {}
        audioTrack = null
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        mainAddr = null
    }

    /** กดเริ่มพูดจากไมค์มือถือ (autoStopOnSilence=true สำหรับโหมดคำปลุก จบประโยคเองเมื่อเงียบ 1.5 วิ) */
    @SuppressLint("MissingPermission")
    fun startTalking(autoStopOnSilence: Boolean = false) {
        if (!_active.value || isStreamingMic.getAndSet(true)) return
        _talking.value = true

        val wasSpeaking = _speaking.value
        _speaking.value = false
        spkPrebuf.clear()
        spkPrebufBytes = 0
        spkBuffering = true
        if (wasSpeaking) {
            try { audioTrack?.pause(); audioTrack?.flush(); audioTrack?.play() } catch (_: Exception) {}
        }

        micJob = scope.launch(Dispatchers.IO) {
            sendCtrl(if (wasSpeaking) CTRL_INTERRUPT else CTRL_START)

            val minBuf = AudioRecord.getMinBufferSize(
                MIC_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            var recorder: AudioRecord? = null
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            try {
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    MIC_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf * 2, MIC_FRAME_BYTES * 8)
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    stopTalking()
                    return@launch
                }
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                }
                if (NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                }
                recorder.startRecording()

                val pcmBuf = ByteArray(MIC_FRAME_BYTES)
                val startMs = System.currentTimeMillis()
                var lastVoiceMs = startMs
                var heardSpeech = false

                while (isActive && isStreamingMic.get() && _active.value) {
                    val read = recorder.read(pcmBuf, 0, pcmBuf.size)
                    if (read > 0) {
                        sendPacket(MSG_MIC, pcmBuf, read)
                        _micTxPackets.value = txCount.incrementAndGet()

                        if (autoStopOnSilence) {
                            // คำนวณ RMS ของเฟรม 16-bit PCM เพื่อตรวจจับการหยุดพูดอัตโนมัติ
                            var sumSq = 0.0
                            val samples = read / 2
                            var i = 0
                            while (i + 1 < read) {
                                val s = ((pcmBuf[i + 1].toInt() shl 8) or (pcmBuf[i].toInt() and 0xFF)).toShort().toDouble()
                                sumSq += s * s
                                i += 2
                            }
                            val rms = kotlin.math.sqrt(sumSq / samples.coerceAtLeast(1))
                            val now = System.currentTimeMillis()
                            if (now - startMs > 250L && rms > 550.0) {
                                heardSpeech = true
                                lastVoiceMs = now
                            }
                            val silenceDone = heardSpeech && (now - lastVoiceMs >= 1500L)
                            val noSpeech = !heardSpeech && (now - startMs >= 5000L)
                            val maxReached = (now - startMs >= 15000L)
                            if (silenceDone || noSpeech || maxReached) {
                                break
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // จบการอัดอย่างปลอดภัย
            } finally {
                try { aec?.release() } catch (_: Throwable) {}
                try { ns?.release() } catch (_: Throwable) {}
                try { recorder?.stop(); recorder?.release() } catch (_: Throwable) {}
                if (autoStopOnSilence && isStreamingMic.getAndSet(false)) {
                    _talking.value = false
                    sendCtrl(CTRL_STOP)
                }
            }
        }
    }

    /** ปล่อยปุ่มพูด -> แจ้งบอร์ดหลักส่งให้ Gemini ตอบ */
    fun stopTalking() {
        if (!isStreamingMic.getAndSet(false)) return
        _talking.value = false
        micJob?.cancel()
        micJob = null
        scope.launch(Dispatchers.IO) {
            sendCtrl(CTRL_STOP)
        }
    }

    private fun sendCtrl(code: Byte) {
        val p = byteArrayOf(code)
        sendPacket(MSG_CTRL, p, 1)
        Thread.sleep(3)
        sendPacket(MSG_CTRL, p, 1)
    }

    private fun computeTag(data: ByteArray, length: Int): ByteArray {
        if (sharedKey.isEmpty()) return ByteArray(TAG_LEN)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(sharedKey.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        mac.update(data, 0, length)
        return mac.doFinal().copyOf(TAG_LEN)
    }

    private fun sendPacket(type: Byte, payload: ByteArray?, payloadLen: Int) {
        val sock = socket ?: return
        val addr = mainAddr ?: return
        val len = payloadLen.coerceIn(0, 960)
        val total = HEADER_LEN + len + TAG_LEN
        val pkt = ByteArray(total)

        val seq = txSeq.getAndIncrement() and 0xFFFF
        val bb = ByteBuffer.wrap(pkt, 0, HEADER_LEN).order(ByteOrder.LITTLE_ENDIAN)
        bb.put('J'.code.toByte())
        bb.put('V'.code.toByte())
        bb.put(1.toByte())
        bb.put(type)
        bb.putShort(seq.toShort())
        bb.putShort(len.toShort())

        if (len > 0 && payload != null) {
            System.arraycopy(payload, 0, pkt, HEADER_LEN, len)
        }
        val tag = computeTag(pkt, HEADER_LEN + len)
        System.arraycopy(tag, 0, pkt, HEADER_LEN + len, TAG_LEN)

        synchronized(sendLock) {
            try {
                sock.send(DatagramPacket(pkt, total, addr, MAIN_UDP_PORT))
            } catch (_: Exception) {}
        }
    }

    private fun handlePacket(buf: ByteArray, pktLen: Int, onSpkAudio: () -> Unit) {
        if (pktLen < HEADER_LEN + TAG_LEN) return
        if (buf[0] != 'J'.code.toByte() || buf[1] != 'V'.code.toByte() || buf[2] != 1.toByte()) return

        val bb = ByteBuffer.wrap(buf, 0, HEADER_LEN).order(ByteOrder.LITTLE_ENDIAN)
        val type = bb.get(3)
        val len = bb.getShort(6).toInt() and 0xFFFF
        if (pktLen != HEADER_LEN + len + TAG_LEN) return

        val expected = computeTag(buf, HEADER_LEN + len)
        var diff = 0
        for (i in 0 until TAG_LEN) {
            diff = diff or (expected[i].toInt() xor buf[HEADER_LEN + len + i].toInt())
        }
        if (diff != 0) return

        when (type) {
            MSG_SPK -> {
                if (!isStreamingMic.get() && len > 0) {
                    _speaking.value = true
                    onSpkAudio()
                    if (spkBuffering) {
                        val copy = buf.copyOfRange(HEADER_LEN, HEADER_LEN + len)
                        spkPrebuf.add(copy)
                        spkPrebufBytes += len
                        if (spkPrebufBytes >= SPK_PREBUF_BYTES) {
                            spkBuffering = false
                            for (chunk in spkPrebuf) {
                                audioTrack?.write(chunk, 0, chunk.size)
                            }
                            spkPrebuf.clear()
                            spkPrebufBytes = 0
                        }
                    } else {
                        audioTrack?.write(buf, HEADER_LEN, len)
                    }
                    _spkRxPackets.value = rxCount.incrementAndGet()
                }
            }
            MSG_CTRL -> {
                if (len >= 1) {
                    when (buf[HEADER_LEN]) {
                        CTRL_SPEAK_START -> {
                            _speaking.value = true
                            spkPrebuf.clear()
                            spkPrebufBytes = 0
                            spkBuffering = true
                        }
                        CTRL_SPEAK_END -> {
                            // ปล่อยเสียงที่ค้างใน Jitter Buffer ให้เล่นจนจบประโยค
                            if (spkPrebuf.isNotEmpty()) {
                                for (chunk in spkPrebuf) {
                                    audioTrack?.write(chunk, 0, chunk.size)
                                }
                                spkPrebuf.clear()
                                spkPrebufBytes = 0
                            }
                            spkBuffering = true
                            _speaking.value = false
                        }
                    }
                }
            }
            MSG_HELLO_ACK, MSG_PONG -> { /* ลิงก์ยังปกติ */ }
        }
    }
}

package com.javit.companion.core.satellite

import com.javit.companion.core.log.BkEventLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class SatellitePeer(
    val ip: String,
    val label: String,
    val lastSeenMs: Long,
    val micRxPkts: Long,
    val spkTxPkts: Long,
    val active: Boolean
) {
    fun isOnline(nowMs: Long = System.currentTimeMillis()): Boolean = (nowMs - lastSeenMs) <= 15_000L
}

/**
 * Process-wide Multi-Satellite UDP Host on Xiaomi 11T Pro (UDP 47810 in / UDP 47811 out).
 * Fixes A1, A3, A4:
 * - Process singleton + `reuseAddress = true` prevents EADDRINUSE across Activity/ViewModel recreations.
 * - Debounces duplicate UDP `CTRL_START` bursts within 350ms so Gemini Live never double-connects.
 * - Automatically sends `CTRL_SPEAK_START` before the first 24kHz audio chunk of each turn so S3 Super Mini
 *   OLED/LED & echo-gate stay 100% synced, followed by `CTRL_SPEAK_END` at turn end.
 */
class SatelliteHub(
    @Volatile private var log: BkEventLog? = null,
    @Volatile private var onSatelliteCtrl: (ip: String, ctrlCode: Byte) -> Unit = { _, _ -> },
    @Volatile private var onSatelliteMic16k: (ip: String, pcm16: ShortArray) -> Unit = { _, _ -> }
) {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _peers = MutableStateFlow<List<SatellitePeer>>(emptyList())
    val peers: StateFlow<List<SatellitePeer>> = _peers.asStateFlow()

    private val runningFlag = AtomicBoolean(false)
    private val seqGen = AtomicInteger(0)
    private val peerMap = ConcurrentHashMap<String, PeerState>()

    @Volatile private var secretKey: String = ""
    @Volatile private var activeTalkerIp: String? = null
    @Volatile private var mirrorPhoneSpeaker: Boolean = true
    @Volatile private var speakStartSentForTurn: Boolean = false
    @Volatile private var lastStartCtrlMs: Long = 0L
    private var socket: DatagramSocket? = null
    private var rxThread: Thread? = null

    private data class PeerState(
        val address: InetAddress,
        val ip: String,
        var label: String,
        var lastSeenMs: Long,
        var micRxPkts: Long = 0L,
        var spkTxPkts: Long = 0L
    )

    fun attachCallbacks(
        eventLog: BkEventLog?,
        onCtrl: (ip: String, ctrlCode: Byte) -> Unit,
        onMic16k: (ip: String, pcm16: ShortArray) -> Unit
    ) {
        log = eventLog
        onSatelliteCtrl = onCtrl
        onSatelliteMic16k = onMic16k
    }

    fun configure(key: String, mirrorOnPhone: Boolean) {
        secretKey = key.trim()
        mirrorPhoneSpeaker = mirrorOnPhone
    }

    fun shouldMirrorOnPhone(): Boolean = mirrorPhoneSpeaker || activeTalkerIp == null

    fun activePeerIp(): String? {
        val ip = activeTalkerIp ?: return null
        val p = peerMap[ip] ?: return null
        return if (System.currentTimeMillis() - p.lastSeenMs <= 15_000L) ip else null
    }

    fun start(): Boolean {
        if (runningFlag.getAndSet(true)) return true
        return try {
            val ds = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 500
                bind(InetSocketAddress(SatelliteProtocol.MAIN_PORT))
            }
            socket = ds
            _running.value = true
            log?.info("SAT", "Multi-Satellite Hub listening UDP :${SatelliteProtocol.MAIN_PORT}")
            rxThread = Thread({ rxLoop(ds) }, "bk-sat-hub").apply {
                isDaemon = true
                start()
            }
            true
        } catch (e: Exception) {
            runningFlag.set(false)
            _running.value = false
            log?.error("SAT", "Failed to bind UDP :${SatelliteProtocol.MAIN_PORT}: ${e.message}")
            false
        }
    }

    fun stop() {
        runningFlag.set(false)
        _running.value = false
        try { socket?.close() } catch (_: Throwable) {}
        socket = null
        rxThread?.interrupt()
        rxThread = null
        activeTalkerIp = null
        speakStartSentForTurn = false
    }

    fun sendCtrlToActive(ctrlCode: Byte) {
        if (ctrlCode == SatelliteProtocol.CTRL_SPEAK_END) {
            speakStartSentForTurn = false
        }
        val ip = activePeerIp() ?: return
        val peer = peerMap[ip] ?: return
        sendRaw(peer.address, SatelliteProtocol.MSG_CTRL, byteArrayOf(ctrlCode))
    }

    /** Sends CTRL_SPEAK_START once per turn, then streams 24kHz Gemini voice to active satellite. */
    fun sendSpeaker24kToActive(pcm24k: ShortArray) {
        val ip = activePeerIp() ?: return
        val peer = peerMap[ip] ?: return
        if (!speakStartSentForTurn) {
            speakStartSentForTurn = true
            sendRaw(peer.address, SatelliteProtocol.MSG_CTRL, byteArrayOf(SatelliteProtocol.CTRL_SPEAK_START))
        }
        var pos = 0
        var burst = 0
        while (pos < pcm24k.size) {
            val n = minOf(SatelliteProtocol.SPK_FRAME_SAMPLES, pcm24k.size - pos)
            if (burst > 0) {
                try { Thread.sleep(1) } catch (_: InterruptedException) { break }
            }
            val payload = SatelliteProtocol.pcm16ToBytes(pcm24k, pos, n)
            if (sendRaw(peer.address, SatelliteProtocol.MSG_SPK, payload)) {
                peer.spkTxPkts++
            }
            pos += n
            burst++
        }
    }

    private fun sendRaw(dst: InetAddress, type: Byte, payload: ByteArray): Boolean {
        val ds = socket ?: return false
        if (ds.isClosed) return false
        return try {
            val pkt = SatelliteProtocol.buildPacket(type, seqGen.getAndIncrement() and 0xFFFF, payload, secretKey)
            ds.send(DatagramPacket(pkt, pkt.size, dst, SatelliteProtocol.SAT_PORT))
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun rxLoop(ds: DatagramSocket) {
        val buf = ByteArray(SatelliteProtocol.MAX_PACKET + 32)
        val dp = DatagramPacket(buf, buf.size)
        var lastPublishMs = 0L

        while (runningFlag.get() && !ds.isClosed && !Thread.currentThread().isInterrupted) {
            try {
                dp.length = buf.size
                ds.receive(dp)
                val parsed = SatelliteProtocol.parsePacket(dp.data, dp.length, secretKey) ?: continue
                val addr = dp.address
                val ip = addr.hostAddress ?: continue
                val now = System.currentTimeMillis()

                val peer = peerMap.computeIfAbsent(ip) {
                    val idx = peerMap.size + 1
                    log?.info("SAT", "Satellite #$idx linked: $ip")
                    PeerState(addr, ip, "บอร์ดรอง #$idx", now)
                }
                peer.lastSeenMs = now

                when (parsed.type) {
                    SatelliteProtocol.MSG_HELLO -> {
                        val helloName = String(parsed.payload, Charsets.UTF_8).trim()
                        if (helloName.isNotEmpty() && helloName.length <= 32) {
                            peer.label = helloName
                        }
                        sendRaw(addr, SatelliteProtocol.MSG_HELLO_ACK, "javit-main".toByteArray(Charsets.US_ASCII))
                        publishPeers()
                    }
                    SatelliteProtocol.MSG_PING -> {
                        sendRaw(addr, SatelliteProtocol.MSG_PONG, ByteArray(0))
                    }
                    SatelliteProtocol.MSG_CTRL -> {
                        if (parsed.payload.isNotEmpty()) {
                            val code = parsed.payload[0]
                            if (code == SatelliteProtocol.CTRL_START) {
                                // A1: Debounce ESP32's redundant UDP CTRL_START burst (sent twice ~40ms apart)
                                if (now - lastStartCtrlMs < 350L && activeTalkerIp == ip) {
                                    continue
                                }
                                lastStartCtrlMs = now
                                activeTalkerIp = ip
                                speakStartSentForTurn = false
                            }
                            onSatelliteCtrl(ip, code)
                            publishPeers()
                        }
                    }
                    SatelliteProtocol.MSG_MIC -> {
                        if (parsed.payload.size >= 2) {
                            peer.micRxPkts++
                            activeTalkerIp = ip
                            onSatelliteMic16k(ip, SatelliteProtocol.bytesToPcm16(parsed.payload))
                        }
                    }
                }

                if (now - lastPublishMs > 1500L) {
                    lastPublishMs = now
                    publishPeers()
                }
            } catch (_: SocketTimeoutException) {
                val now = System.currentTimeMillis()
                if (now - lastPublishMs > 3000L) {
                    lastPublishMs = now
                    publishPeers()
                }
            } catch (_: Throwable) {
                if (!runningFlag.get()) break
            }
        }
    }

    private fun publishPeers() {
        val now = System.currentTimeMillis()
        val active = activeTalkerIp
        _peers.value = peerMap.values
            .filter { now - it.lastSeenMs <= 120_000L }
            .sortedBy { it.ip }
            .map {
                SatellitePeer(
                    ip = it.ip,
                    label = it.label,
                    lastSeenMs = it.lastSeenMs,
                    micRxPkts = it.micRxPkts,
                    spkTxPkts = it.spkTxPkts,
                    active = it.ip == active
                )
            }
    }

    companion object {
        /** Single process-wide hub so Activity/ViewModel recreations never collide on UDP :47810. */
        val shared: SatelliteHub by lazy { SatelliteHub() }
    }
}

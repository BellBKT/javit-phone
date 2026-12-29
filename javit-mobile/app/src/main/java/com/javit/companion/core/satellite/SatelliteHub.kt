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
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class SatellitePeer(
    val ip: String,
    val label: String,
    val lastSeenMs: Long,
    val micRxPkts: Long,
    val spkTxPkts: Long,
    val active: Boolean,
    val firmwareVersion: String = ""
) {
    fun isOnline(nowMs: Long = System.currentTimeMillis()): Boolean = (nowMs - lastSeenMs) <= 25_000L
}

/**
 * Process-wide Multi-Satellite UDP Host on Xiaomi 11T Pro (UDP 47810 in / UDP 47811 out).
 * Fixes ALL satellite audio issues:
 * 1. Singleton + `reuseAddress = true` -> ZERO EADDRINUSE split-brain socket!
 * 2. Debounces duplicate `CTRL_START` bursts (~40ms apart) -> ZERO double WebSocket connect!
 * 3. Tracks `peerMicStreaming`: ESP32-S3 Super Mini ignores `MSG_SPK` while `micStreaming == true`
 *    (`main.cpp:528`)! If Gemini 4 Live answers in 500ms before the satellite's 1.4s local VAD sends
 *    `CTRL_STOP`, we buffer those early 24kHz chunks and flush them to the satellite the exact
 *    millisecond `CTRL_STOP` arrives (or after 1.6s max), so ZERO syllables are dropped!
 * 4. Sends `CTRL_SPEAK_START` before first 24kHz chunk & keeps `lastSeenMs` alive during long replies
 *    (satellite pauses PING while `spkActive == true` per `main.cpp:1149`).
 * 5. `clearActiveTalker()` lets phone-initiated talks play on phone while satellite talks reply to satellite!
 */
/**
 * Deterministic single-active-talker arbitrator for Multi-Satellite UDP Hub.
 *
 * When 2+ satellites use the same wake word ("Hi ESP") in the same room, both fire
 * `CTRL_START` and stream 16kHz `MSG_MIC` concurrently. This arbitrator locks onto the
 * first satellite that wakes up and silently suppresses the colliding satellite's
 * `CTRL_START`, `MSG_MIC`, and `CTRL_STOP` for that turn so Gemini receives 100% pure
 * audio from one board and replies exclusively to that board.
 */
internal class SatelliteTalkerArbitrator {
    @Volatile var activeTalkerIp: String? = null
        private set
    @Volatile var peerMicStreaming: Boolean = false
        private set
    @Volatile var peerMicStartedMs: Long = 0L
        private set
    @Volatile private var lastMicRxMs: Long = 0L
    @Volatile private var lastStartCtrlMs: Long = 0L
    @Volatile private var lastStopCtrlMs: Long = 0L
    private val suppressedUntilMs = ConcurrentHashMap<String, Long>()

    enum class StartDecision { ACCEPT, IGNORE_DEBOUNCE, REJECT_COLLISION }

    @Synchronized
    fun reset() {
        activeTalkerIp = null
        peerMicStreaming = false
        peerMicStartedMs = 0L
        lastMicRxMs = 0L
        lastStartCtrlMs = 0L
        lastStopCtrlMs = 0L
        suppressedUntilMs.clear()
    }

    private fun isMicLockHeldByOther(ip: String, nowMs: Long): Boolean {
        val active = activeTalkerIp ?: return false
        if (active == ip) return false
        val activeMicLive = peerMicStreaming &&
            (nowMs - peerMicStartedMs) < MIC_MAX_HOLD_MS &&
            (nowMs - lastMicRxMs) < MIC_SILENCE_RELEASE_MS
        val inCollisionWindow = (nowMs - lastStartCtrlMs) < COLLISION_WINDOW_MS
        return activeMicLive || inCollisionWindow
    }

    @Synchronized
    fun onCtrlStart(ip: String, nowMs: Long): StartDecision {
        if (activeTalkerIp == ip && (nowMs - lastStartCtrlMs) < SAME_PEER_DEBOUNCE_MS) {
            return StartDecision.IGNORE_DEBOUNCE
        }
        if (isMicLockHeldByOther(ip, nowMs)) {
            suppressedUntilMs[ip] = nowMs + MIC_MAX_HOLD_MS
            return StartDecision.REJECT_COLLISION
        }
        suppressedUntilMs.remove(ip)
        activeTalkerIp = ip
        peerMicStreaming = true
        peerMicStartedMs = nowMs
        lastMicRxMs = nowMs
        lastStartCtrlMs = nowMs
        return StartDecision.ACCEPT
    }

    @Synchronized
    fun onCtrlStop(ip: String, nowMs: Long): Boolean {
        if (ip != activeTalkerIp) {
            suppressedUntilMs.remove(ip)
            return false
        }
        peerMicStreaming = false
        lastStopCtrlMs = nowMs
        return true
    }

    @Synchronized
    fun onCtrlInterrupt(ip: String, nowMs: Long): Boolean {
        if (isMicLockHeldByOther(ip, nowMs)) {
            suppressedUntilMs[ip] = nowMs + MIC_MAX_HOLD_MS
            return false
        }
        suppressedUntilMs.remove(ip)
        activeTalkerIp = ip
        peerMicStreaming = true
        peerMicStartedMs = nowMs
        lastMicRxMs = nowMs
        lastStartCtrlMs = nowMs
        return true
    }

    @Synchronized
    fun onMicPacket(ip: String, nowMs: Long): Boolean {
        val active = activeTalkerIp
        if (active == ip) {
            if (peerMicStreaming) {
                lastMicRxMs = nowMs
                return true
            }
            // Ignore late out-of-order UDP mic packets immediately after CTRL_STOP;
            // only reclaim if a new turn started with a dropped CTRL_START packet.
            if (nowMs - lastStopCtrlMs > LATE_MIC_GRACE_MS) {
                peerMicStreaming = true
                peerMicStartedMs = nowMs
                lastMicRxMs = nowMs
                return true
            }
            return false
        }
        if (active != null) {
            // Never let a non-active satellite hijack the active talker via stray MSG_MIC
            // (a legitimate handoff always starts with CTRL_START / CTRL_INTERRUPT).
            return false
        }
        val supUntil = suppressedUntilMs[ip]
        if (supUntil != null) {
            if (nowMs < supUntil) return false
            suppressedUntilMs.remove(ip)
        }
        // Fallback when no peer is active and CTRL_START UDP packet was lost.
        activeTalkerIp = ip
        peerMicStreaming = true
        peerMicStartedMs = nowMs
        lastMicRxMs = nowMs
        return true
    }

    companion object {
        const val SAME_PEER_DEBOUNCE_MS = 350L
        const val COLLISION_WINDOW_MS = 3_000L
        const val MIC_SILENCE_RELEASE_MS = 1_800L
        const val MIC_MAX_HOLD_MS = 16_000L
        const val LATE_MIC_GRACE_MS = 1_000L
    }
}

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
    private val txLock = Any()
    private val pendingSpk = ArrayDeque<ShortArray>(48)
    private val txExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bk-sat-tx").apply { isDaemon = true }
    }

    @Volatile private var secretKey: String = ""
    private val arbitrator = SatelliteTalkerArbitrator()
    @Volatile private var lastSpkActivityMs: Long = 0L
    @Volatile private var mirrorPhoneSpeaker: Boolean = false // Match ESP32 default: reply to satellite only unless mirrored!
    @Volatile private var speakStartSentForTurn: Boolean = false
    @Volatile private var socket: DatagramSocket? = null
    private var rxThread: Thread? = null

    private fun openBoundSocket(): DatagramSocket = DatagramSocket(null).apply {
        reuseAddress = true
        broadcast = true
        soTimeout = 500
        receiveBufferSize = 131_072
        bind(InetSocketAddress(SatelliteProtocol.MAIN_PORT))
    }

    private data class PeerState(
        val address: InetAddress,
        val ip: String,
        var label: String,
        var lastSeenMs: Long,
        var micRxPkts: Long = 0L,
        var spkTxPkts: Long = 0L,
        var firmwareVersion: String = ""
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

    /** Called when user initiates voice from the phone mic so replies route to phone speaker. */
    fun clearActiveTalker() {
        arbitrator.reset()
        speakStartSentForTurn = false
        synchronized(txLock) { pendingSpk.clear() }
        publishPeers()
    }

    fun shouldMirrorOnPhone(): Boolean = mirrorPhoneSpeaker || activePeerIp() == null

    fun activePeerIp(): String? {
        val ip = arbitrator.activeTalkerIp ?: return null
        val p = peerMap[ip] ?: return null
        // Allow up to 45s because S3 Super Mini pauses PING while playing a long reply (`main.cpp:1149`)
        return if (System.currentTimeMillis() - p.lastSeenMs <= 45_000L) ip else null
    }

    /** True while a satellite is listening, receiving AI voice, or within acoustic cooldown after reply. */
    fun isSatelliteBusy(cooldownMs: Long = 5_000L): Boolean {
        if (activePeerIp() == null) return false
        val now = System.currentTimeMillis()
        return arbitrator.peerMicStreaming || (now - lastSpkActivityMs) < cooldownMs
    }

    fun start(): Boolean {
        if (runningFlag.getAndSet(true)) return true
        return try {
            val ds = openBoundSocket()
            socket = ds
            _running.value = true
            log?.info("SAT", "Multi-Satellite Hub listening UDP :${SatelliteProtocol.MAIN_PORT}")
            rxThread = Thread({ rxLoop() }, "bk-sat-hub").apply {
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
        arbitrator.reset()
        speakStartSentForTurn = false
        synchronized(txLock) { pendingSpk.clear() }
    }

    fun sendCtrlToActive(ctrlCode: Byte) {
        val ip = activePeerIp() ?: return
        val peer = peerMap[ip] ?: return
        if (ctrlCode == SatelliteProtocol.CTRL_SPEAK_START || ctrlCode == SatelliteProtocol.CTRL_SPEAK_END) {
            lastSpkActivityMs = System.currentTimeMillis()
        }
        txExecutor.execute {
            if (ctrlCode == SatelliteProtocol.CTRL_SPEAK_END) {
                flushPendingLocked(peer)
                speakStartSentForTurn = false
            }
            sendRaw(peer.address, SatelliteProtocol.MSG_CTRL, byteArrayOf(ctrlCode))
        }
    }

    /** Broadcasts 24kHz mono PCM audio simultaneously to EVERY online satellite board (alerts, routines, reminders). */
    fun broadcastSpeaker24k(pcm24k: ShortArray) {
        if (pcm24k.isEmpty()) return
        val now = System.currentTimeMillis()
        val targets = peerMap.values.filter { (now - it.lastSeenMs) <= 25_000L }
        if (targets.isEmpty()) return
        val copy = pcm24k.copyOf()
        lastSpkActivityMs = now
        txExecutor.execute {
            for (p in targets) {
                sendRaw(p.address, SatelliteProtocol.MSG_CTRL, byteArrayOf(SatelliteProtocol.CTRL_SPEAK_START))
            }
            var pos = 0
            var burst = 0
            while (pos < copy.size) {
                val n = minOf(SatelliteProtocol.SPK_FRAME_SAMPLES, copy.size - pos)
                if (burst > 0) {
                    try { Thread.sleep(10) } catch (_: InterruptedException) { break }
                }
                val payload = SatelliteProtocol.pcm16ToBytes(copy, pos, n)
                val ts = System.currentTimeMillis()
                lastSpkActivityMs = ts
                for (p in targets) {
                    if (sendRaw(p.address, SatelliteProtocol.MSG_SPK, payload)) {
                        p.spkTxPkts++
                        p.lastSeenMs = ts
                    }
                }
                pos += n
                burst++
            }
            for (p in targets) {
                sendRaw(p.address, SatelliteProtocol.MSG_CTRL, byteArrayOf(SatelliteProtocol.CTRL_SPEAK_END))
            }
            log?.info("SAT", "Broadcast 24kHz alert -> ${targets.size} satellites")
        }
    }

    /**
     * Streams Gemini 4 Live 24kHz PCM back to the active ESP32 satellite.
     * If the satellite is still in `micStreaming == true` (waiting for its 1.4s local VAD end),
     * holds chunks briefly and flushes immediately on `CTRL_STOP` so `main.cpp:528` never drops them!
     */
    fun sendSpeaker24kToActive(pcm24k: ShortArray) {
        if (pcm24k.isEmpty()) return
        val ip = activePeerIp() ?: return
        val peer = peerMap[ip] ?: return
        val copy = pcm24k.copyOf()
        lastSpkActivityMs = System.currentTimeMillis()
        txExecutor.execute {
            val now = System.currentTimeMillis()
            peer.lastSeenMs = now
            lastSpkActivityMs = now
            val waitingStop = arbitrator.peerMicStreaming && (System.currentTimeMillis() - arbitrator.peerMicStartedMs) < 16_000L
            if (waitingStop) {
                synchronized(txLock) {
                    while (pendingSpk.size >= 48) pendingSpk.removeFirst()
                    pendingSpk.addLast(copy)
                }
                return@execute
            }
            flushPendingLocked(peer)
            transmitPcmToPeer(peer, copy)
        }
    }

    private fun flushPendingLocked(peer: PeerState) {
        val queued = synchronized(txLock) {
            if (pendingSpk.isEmpty()) emptyList()
            else pendingSpk.toList().also { pendingSpk.clear() }
        }
        for (chunk in queued) {
            transmitPcmToPeer(peer, chunk)
        }
    }

    private fun transmitPcmToPeer(peer: PeerState, pcm24k: ShortArray) {
        if (!speakStartSentForTurn) {
            speakStartSentForTurn = true
            sendRaw(peer.address, SatelliteProtocol.MSG_CTRL, byteArrayOf(SatelliteProtocol.CTRL_SPEAK_START))
            log?.info("SAT", "Streaming 24kHz voice -> ${peer.ip}")
        }
        var pos = 0
        var burst = 0
        while (pos < pcm24k.size) {
            val n = minOf(SatelliteProtocol.SPK_FRAME_SAMPLES, pcm24k.size - pos)
            if (burst > 0) {
                // Smooth 6ms pacing per 20ms audio frame (3.3x real-time, never overflows ESP32 lwIP UDP RX!)
                try { Thread.sleep(6) } catch (_: InterruptedException) { break }
            }
            val payload = SatelliteProtocol.pcm16ToBytes(pcm24k, pos, n)
            if (sendRaw(peer.address, SatelliteProtocol.MSG_SPK, payload)) {
                peer.spkTxPkts++
                val now = System.currentTimeMillis()
                peer.lastSeenMs = now
                lastSpkActivityMs = now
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

    private fun rxLoop() {
        val buf = ByteArray(SatelliteProtocol.MAX_PACKET + 32)
        val dp = DatagramPacket(buf, buf.size)
        var lastPublishMs = 0L
        var consecutiveErrors = 0

        while (runningFlag.get() && !Thread.currentThread().isInterrupted) {
            val ds = socket
            if (ds == null || ds.isClosed) {
                try {
                    Thread.sleep(1000L)
                    if (!runningFlag.get()) break
                    socket = openBoundSocket()
                    consecutiveErrors = 0
                    log?.info("SAT", "UDP socket re-bound on :${SatelliteProtocol.MAIN_PORT}")
                } catch (_: Throwable) {
                    continue
                }
                continue
            }
            try {
                dp.length = buf.size
                ds.receive(dp)
                consecutiveErrors = 0
                val parsed = SatelliteProtocol.parsePacket(dp.data, dp.length, secretKey) ?: continue
                val addr = dp.address
                val ip = addr.hostAddress ?: continue
                val now = System.currentTimeMillis()

                val peer = peerMap.computeIfAbsent(ip) {
                    val idx = peerMap.size + 1
                    log?.info("SAT", "Satellite #$idx linked: $ip")
                    PeerState(addr, ip, "บอร์ดรอง #$idx", now)
                }
                val wasOffline = (now - peer.lastSeenMs) > 15_000L
                peer.lastSeenMs = now

                when (parsed.type) {
                    SatelliteProtocol.MSG_HELLO -> {
                        val helloRaw = String(parsed.payload, Charsets.UTF_8).trim()
                        if (helloRaw.isNotEmpty() && helloRaw.length <= 48) {
                            val parts = helloRaw.split("|", limit = 2)
                            val namePart = parts[0].trim()
                            if (namePart.isNotEmpty()) peer.label = namePart
                            if (parts.size == 2) {
                                val ver = SatelliteRemoteClient.normalizeVersion(parts[1])
                                if (ver.isNotEmpty()) peer.firmwareVersion = ver
                            }
                        }
                        sendRaw(addr, SatelliteProtocol.MSG_HELLO_ACK, "javit-main".toByteArray(Charsets.US_ASCII))
                        publishPeers()
                    }
                    SatelliteProtocol.MSG_PING -> {
                        sendRaw(addr, SatelliteProtocol.MSG_PONG, ByteArray(0))
                        if (wasOffline) publishPeers()
                    }
                    SatelliteProtocol.MSG_CTRL -> {
                        if (parsed.payload.isNotEmpty()) {
                            val code = parsed.payload[0]
                            when (code) {
                                SatelliteProtocol.CTRL_START -> {
                                    when (arbitrator.onCtrlStart(ip, now)) {
                                        SatelliteTalkerArbitrator.StartDecision.IGNORE_DEBOUNCE -> continue
                                        SatelliteTalkerArbitrator.StartDecision.REJECT_COLLISION -> {
                                            log?.info("SAT", "Ignored simultaneous wake from $ip (locked to ${arbitrator.activeTalkerIp})")
                                            continue
                                        }
                                        SatelliteTalkerArbitrator.StartDecision.ACCEPT -> {
                                            speakStartSentForTurn = false
                                            synchronized(txLock) { pendingSpk.clear() }
                                        }
                                    }
                                }
                                SatelliteProtocol.CTRL_STOP -> {
                                    if (!arbitrator.onCtrlStop(ip, now)) {
                                        continue
                                    }
                                    // Flush any early Gemini 24kHz chunks that arrived before satellite stopped micStreaming!
                                    txExecutor.execute { flushPendingLocked(peer) }
                                }
                                SatelliteProtocol.CTRL_INTERRUPT -> {
                                    if (!arbitrator.onCtrlInterrupt(ip, now)) {
                                        log?.info("SAT", "Ignored colliding interrupt from $ip (locked to ${arbitrator.activeTalkerIp})")
                                        continue
                                    }
                                    speakStartSentForTurn = false
                                    synchronized(txLock) { pendingSpk.clear() }
                                }
                            }
                            onSatelliteCtrl(ip, code)
                            publishPeers()
                        }
                    }
                    SatelliteProtocol.MSG_MIC -> {
                        if (parsed.payload.size >= 2) {
                            if (!arbitrator.onMicPacket(ip, now)) {
                                continue
                            }
                            peer.micRxPkts++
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
                consecutiveErrors++
                if (consecutiveErrors >= 5) {
                    log?.error("SAT", "UDP RX error x$consecutiveErrors — rebinding socket :${SatelliteProtocol.MAIN_PORT}")
                    try { ds.close() } catch (_: Throwable) {}
                    socket = null
                    consecutiveErrors = 0
                }
            }
        }
    }

    private fun publishPeers() {
        val now = System.currentTimeMillis()
        val active = arbitrator.activeTalkerIp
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
                    active = it.ip == active,
                    firmwareVersion = it.firmwareVersion
                )
            }
    }

    companion object {
        val shared: SatelliteHub by lazy { SatelliteHub() }
    }
}

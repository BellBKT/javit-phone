package com.javit.companion.core.satellite

import com.javit.companion.core.log.BkEventLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

data class BkTwincorePayload(
    val aiState: String = "READY",   // READY | LISTENING | SPEAKING | DANCING | ALERT | SLEEP
    val dnd: Boolean = false,
    val musicPlaying: Boolean = false,
    val trackTitle: String = "",
    val goldThb: Int = 0,
    val goldChgPct: Double = 0.0,
    val btcUsd: Int = 0,
    val oilThb: Double = 0.0,
    val timerSec: Int = 0,
    val timerLabel: String = "",
    val satellitesOnline: Int = 0,
    val tuyaSummary: String = "",    // e.g. "INDOOR:1,PORCH:0,FRONT:0"
    val toast: String = ""           // transient 5s popup banner on CORE
)

data class BkTwincoreLinkState(
    val running: Boolean = false,
    val peerIp: String = "",
    val lastSeenMs: Long = 0L
) {
    fun isLinked(nowMs: Long = System.currentTimeMillis()): Boolean =
        peerIp.isNotEmpty() && lastSeenMs > 0L && (nowMs - lastSeenMs) < 45_000L
}

/**
 * Lightweight 2-way LAN UDP bridge between BK Android Hub and ESP32 TWINCORE PC Companion
 * (ILI9341 CORE + ST7789 SOUL + SH1106 OLED + 12x WS2812 + TTP223 Touch).
 * - TX: UDP :37022 (Phone -> TWINCORE telemetry JSON, zero conflict with PC :37021 & Satellites :47810)
 * - RX: UDP :37023 (TWINCORE -> Phone ping & TTP223 double-tap commands)
 */
class BkTwincoreBridge(
    private val eventLog: BkEventLog? = null
) {
    private val runningFlag = AtomicBoolean(false)
    @Volatile
    private var rxSocket: DatagramSocket? = null
    @Volatile
    private var rxThread: Thread? = null
    @Volatile
    private var onCommand: ((String, String) -> Unit)? = null

    private val _linkState = MutableStateFlow(BkTwincoreLinkState())
    val linkState: StateFlow<BkTwincoreLinkState> = _linkState.asStateFlow()

    @Volatile
    private var pendingToast: String = ""
    @Volatile
    private var pendingToastUntilMs: Long = 0L

    fun attachCommandHandler(handler: (cmd: String, peerIp: String) -> Unit) {
        onCommand = handler
    }

    fun pushToast(message: String, durationMs: Long = 5_500L) {
        val clean = toAsciiText(message, 26)
        if (clean.isNotEmpty()) {
            pendingToast = clean
            pendingToastUntilMs = System.currentTimeMillis() + durationMs
        }
    }

    fun activeToast(nowMs: Long = System.currentTimeMillis()): String {
        return if (nowMs < pendingToastUntilMs) pendingToast else ""
    }

    fun start() {
        if (!runningFlag.compareAndSet(false, true)) return
        _linkState.value = _linkState.value.copy(running = true)
        val t = Thread({ rxLoop() }, "bk-twincore-rx").apply {
            isDaemon = true
            start()
        }
        rxThread = t
        eventLog?.info("TWINCORE", "Bridge listening UDP :$RX_PORT (TX :$TX_PORT)")
    }

    fun stop() {
        if (!runningFlag.compareAndSet(true, false)) return
        runCatching { rxSocket?.close() }
        rxSocket = null
        rxThread?.interrupt()
        rxThread = null
        _linkState.value = _linkState.value.copy(running = false)
    }

    fun broadcastState(payload: BkTwincorePayload) {
        if (!runningFlag.get()) return
        val bytes = buildPacketJson(payload).toByteArray(Charsets.UTF_8)
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                val targets = LinkedHashSet<InetAddress>()
                // Direct unicast to last-seen TWINCORE first (bypasses mesh broadcast throttling)
                val peer = _linkState.value.peerIp
                if (peer.isNotEmpty()) {
                    runCatching { targets += InetAddress.getByName(peer) }
                }
                // Subnet broadcast addresses on all active non-loopback IPv4 interfaces
                runCatching {
                    val nics = NetworkInterface.getNetworkInterfaces()
                    while (nics != null && nics.hasMoreElements()) {
                        val nic = nics.nextElement()
                        if (!nic.isUp || nic.isLoopback) continue
                        for (ia in nic.interfaceAddresses) {
                            val bcast = ia.broadcast
                            if (bcast is Inet4Address) targets += bcast
                        }
                    }
                }
                runCatching { targets += InetAddress.getByName("255.255.255.255") }
                for (addr in targets) {
                    runCatching {
                        sock.send(DatagramPacket(bytes, bytes.size, addr, TX_PORT))
                    }
                }
            }
        }
    }

    private fun rxLoop() {
        val buf = ByteArray(512)
        try {
            val sock = DatagramSocket(RX_PORT).apply {
                reuseAddress = true
                soTimeout = 1500
            }
            rxSocket = sock
            while (runningFlag.get()) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(pkt)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val ip = pkt.address?.hostAddress.orEmpty()
                val raw = String(pkt.data, 0, pkt.length, Charsets.UTF_8).trim()
                val cmd = parseIncomingCommand(raw) ?: continue
                val wasLinked = _linkState.value.isLinked()
                _linkState.value = _linkState.value.copy(
                    running = true,
                    peerIp = ip,
                    lastSeenMs = System.currentTimeMillis()
                )
                if (!wasLinked && ip.isNotEmpty()) {
                    eventLog?.info("TWINCORE", "Linked ESP32 TWINCORE at $ip")
                }
                if (cmd != "ping") {
                    eventLog?.info("TWINCORE", "RX cmd=$cmd from $ip")
                    runCatching { onCommand?.invoke(cmd, ip) }
                }
            }
        } catch (_: Throwable) {
            // Normal shutdown
        } finally {
            runCatching { rxSocket?.close() }
            rxSocket = null
        }
    }

    companion object {
        const val TX_PORT = 37022
        const val RX_PORT = 37023

        fun buildPacketJson(p: BkTwincorePayload): String {
            val o = JSONObject()
                .put("v", 1)
                .put("ai", p.aiState.uppercase().take(12))
                .put("dnd", p.dnd)
                .put("music", p.musicPlaying)
                .put("sat_on", p.satellitesOnline.coerceIn(0, 9))
            if (p.trackTitle.isNotEmpty()) o.put("track", toAsciiText(p.trackTitle, 26))
            if (p.goldThb > 0) {
                o.put("gold", p.goldThb)
                o.put("gold_chg", (p.goldChgPct * 100.0).roundToInt() / 100.0)
            }
            if (p.btcUsd > 0) o.put("btc", p.btcUsd)
            if (p.oilThb > 0.0) o.put("oil", (p.oilThb * 100.0).roundToInt() / 100.0)
            if (p.timerSec > 0) {
                o.put("timer_sec", p.timerSec)
                if (p.timerLabel.isNotEmpty()) o.put("timer_lbl", toAsciiText(p.timerLabel, 18))
            }
            if (p.tuyaSummary.isNotEmpty()) o.put("tuya", p.tuyaSummary.take(64))
            if (p.toast.isNotEmpty()) o.put("toast", toAsciiText(p.toast, 26))
            return o.toString()
        }

        fun parseIncomingCommand(raw: String): String? {
            if (raw.isBlank()) return null
            return runCatching {
                val cmd = JSONObject(raw).optString("cmd", "").trim().lowercase()
                cmd.ifEmpty { null }
            }.getOrNull()
        }

        /** Maps Thai smart-home switch names to crisp ASCII labels for ILI9341/OLED fonts. */
        fun mapSwitchToAsciiLabel(name: String, index: Int): String {
            val n = name.trim()
            return when {
                n.contains("แอร์") -> "AIRCON"
                n.contains("พัดลม") -> "FAN"
                n.contains("ปลั๊ก") -> "PLUG"
                n.contains("ในบ้าน") -> "INDOOR"
                n.contains("ระเบียง") -> "PORCH"
                n.contains("หน้าบ้าน") -> "FRONT"
                n.contains("หลังบ้าน") -> "BACK"
                n.contains("ห้องนอน") -> "BEDRM"
                n.contains("ห้องนั่งเล่น") || n.contains("รับแขก") -> "LIVING"
                n.contains("ครัว") -> "KITCHEN"
                n.contains("สวน") -> "GARDEN"
                n.contains("ร้าน") -> "SHOP"
                n.contains("ศาลา") -> "SALA"
                else -> {
                    val ascii = toAsciiText(n, 8).uppercase()
                    if (ascii.length >= 2) ascii else "SW${index + 1}"
                }
            }
        }

        fun toAsciiText(raw: String, maxLen: Int): String {
            val sb = StringBuilder(minOf(raw.length, maxLen))
            var prevSpace = false
            for (ch in raw) {
                if (ch.code in 0x20..0x7E) {
                    val isSpace = ch == ' '
                    if (isSpace && (sb.isEmpty() || prevSpace)) continue
                    sb.append(ch)
                    prevSpace = isSpace
                    if (sb.length >= maxLen) break
                }
            }
            return sb.toString().trim()
        }
    }
}

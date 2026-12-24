package com.javit.companion.data.net

import com.javit.companion.data.model.DiscoveredBoard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * ค้นหาบอร์ดหลัก JAVIT ES3C28P อัตโนมัติใน Wi-Fi เดียวกันผ่าน UDP Broadcast พอร์ต 47820
 */
object JavitDiscovery {
    private const val DISCOVERY_PORT = 47820
    private const val QUERY = "JAVIT_DISCOVER"

    suspend fun scan(timeoutMs: Int = 2500): List<DiscoveredBoard> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, DiscoveredBoard>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 400
            }
            val reqBytes = QUERY.toByteArray(Charsets.UTF_8)
            val bcast = InetAddress.getByName("255.255.255.255")
            // ส่ง 2 ครั้งกันแพ็กเก็ตหล่นบน Wi-Fi
            repeat(2) {
                socket.send(DatagramPacket(reqBytes, reqBytes.size, bcast, DISCOVERY_PORT))
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(512)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    socket.receive(pkt)
                    val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8).trim()
                    val json = JSONObject(text)
                    if (json.optString("t") == "discover_ack") {
                        val ip = json.optString("ip").ifBlank { pkt.address.hostAddress ?: "" }
                        if (ip.isNotBlank()) {
                            found[ip] = DiscoveredBoard(
                                name = json.optString("name", "JAVIT"),
                                ip = ip,
                                port = json.optInt("port", DISCOVERY_PORT),
                                udpPort = json.optInt("udp_port", 47810),
                                firmware = json.optString("fw", ""),
                                keyRequired = json.optBoolean("key_set", false)
                            )
                        }
                    }
                } catch (_: SocketTimeoutException) {
                    // รอรอบถัดไปจนครบ timeoutMs
                } catch (_: Exception) {
                    // ข้ามแพ็กเก็ตที่ไม่ใช่ JSON
                }
            }
        } catch (_: Exception) {
            // คืนรายการที่เจอเท่าที่ได้
        } finally {
            socket?.close()
        }
        found.values.toList()
    }
}

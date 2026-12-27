package com.javit.companion.data.net

import com.javit.companion.data.model.ChatMessage
import com.javit.companion.data.model.ConnectionStatus
import com.javit.companion.data.model.DeviceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * TCP JSON-Lines Client สำหรับเชื่อมต่อบอร์ดหลัก JAVIT ES3C28P พอร์ต 47820
 * รองรับ Auto-Reconnect, Ping/Pong Heartbeat และ ACK คำสั่ง
 */
class JavitTcpClient(private val scope: CoroutineScope) {
    private val _status = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    val status = _status.asStateFlow()

    private val _deviceState = MutableStateFlow(DeviceState())
    val deviceState = _deviceState.asStateFlow()

    private val _chatEvents = MutableSharedFlow<ChatMessage>(extraBufferCapacity = 64)
    val chatEvents = _chatEvents.asSharedFlow()

    private val _ackEvents = MutableSharedFlow<Pair<Int, Boolean>>(extraBufferCapacity = 16)
    val ackEvents = _ackEvents.asSharedFlow()

    private var connJob: Job? = null
    private var writer: BufferedWriter? = null
    private val writeLock = Any()
    private val nextCmdId = AtomicInteger(1)

    fun connect(host: String, port: Int = 47820, key: String = "") {
        disconnect()
        if (host.isBlank()) return

        connJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                var socket: Socket? = null
                try {
                    _status.value = ConnectionStatus.CONNECTING
                    socket = Socket()
                    socket.tcpNoDelay = true
                    socket.connect(InetSocketAddress(host, port), 4000)
                    socket.soTimeout = 15000

                    val w = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                    val r = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    synchronized(writeLock) { writer = w }

                    // ส่ง hello เพื่อยืนยันตัวตน (รองรับทั้งแบบมีรหัสลับและไม่มีรหัสลับ)
                    sendRaw(JSONObject().apply {
                        put("t", "hello")
                        put("key", key)
                    })

                    // Heartbeat ping ทุก 5 วินาที
                    val pingJob = launch(Dispatchers.IO) {
                        while (isActive) {
                            delay(5000)
                            sendRaw(JSONObject().put("t", "ping"))
                        }
                    }

                    try {
                        while (isActive) {
                            val line = r.readLine() ?: break
                            handleLine(line.trim())
                        }
                    } finally {
                        pingJob.cancel()
                    }
                } catch (_: Exception) {
                    // จะลองเชื่อมต่อใหม่หลังพัก 3 วิ
                } finally {
                    synchronized(writeLock) { writer = null }
                    try { socket?.close() } catch (_: Exception) {}
                    if (_status.value != ConnectionStatus.AUTH_FAILED) {
                        _status.value = ConnectionStatus.DISCONNECTED
                    } else {
                        break // ถ้ารหัสผิดให้หยุดรอผู้ใช้แก้รหัส
                    }
                }
                delay(3000)
            }
        }
    }

    fun disconnect() {
        connJob?.cancel()
        connJob = null
        synchronized(writeLock) { writer = null }
        _status.value = ConnectionStatus.DISCONNECTED
    }

    private fun handleLine(line: String) {
        if (line.isBlank()) return
        val json = try { JSONObject(line) } catch (_: Exception) { return }
        when (json.optString("t")) {
            "hello_ack" -> {
                if (json.optBoolean("ok", false)) {
                    _status.value = ConnectionStatus.CONNECTED
                    requestHistory(20)
                } else {
                    _status.value = ConnectionStatus.AUTH_FAILED
                }
            }
            "state" -> {
                _status.value = ConnectionStatus.CONNECTED
                _deviceState.value = DeviceState(
                    avatar = json.optString("avatar", "idle"),
                    emotion = json.optString("emotion", "neutral"),
                    volume = json.optInt("vol", 80),
                    muted = json.optBoolean("muted", false),
                    rssi = json.optInt("rssi", 0),
                    satelliteConnected = json.optBoolean("sat", false),
                    audioOwner = json.optString("owner", "robot")
                )
            }
            "chat", "history" -> {
                val roleStr = json.optString("role", "a")
                val role = if (roleStr.startsWith("u")) 'u' else 'a'
                val text = json.optString("text", "")
                if (text.isNotBlank()) {
                    _chatEvents.tryEmit(
                        ChatMessage(
                            role = role,
                            text = text,
                            timestampSec = json.optLong("ts", System.currentTimeMillis() / 1000L),
                            isHistory = json.optString("t") == "history"
                        )
                    )
                }
            }
            "ack" -> {
                _ackEvents.tryEmit(json.optInt("id", 0) to json.optBoolean("ok", false))
            }
        }
    }

    private fun sendRaw(obj: JSONObject) {
        val line = obj.toString() + "\n"
        synchronized(writeLock) {
            try {
                writer?.write(line)
                writer?.flush()
            } catch (_: Exception) {}
        }
    }

    fun sendAsk(text: String): Int {
        val id = nextCmdId.getAndIncrement()
        scope.launch(Dispatchers.IO) {
            sendRaw(JSONObject().apply {
                put("t", "ask")
                put("id", id)
                put("text", text)
            })
        }
        return id
    }

    fun sendCmd(action: String, value: Int = 0): Int {
        val id = nextCmdId.getAndIncrement()
        scope.launch(Dispatchers.IO) {
            sendRaw(JSONObject().apply {
                put("t", "cmd")
                put("id", id)
                put("do", action)
                put("val", value)
            })
        }
        return id
    }

    fun requestHistory(count: Int = 20) {
        val id = nextCmdId.getAndIncrement()
        scope.launch(Dispatchers.IO) {
            sendRaw(JSONObject().apply {
                put("t", "get_history")
                put("id", id)
                put("n", count)
            })
        }
    }
}

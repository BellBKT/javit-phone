package com.javit.companion.data.model

enum class ConnectionStatus(val labelTh: String) {
    DISCONNECTED("ไม่ได้เชื่อมต่อ"),
    CONNECTING("กำลังเชื่อมต่อ..."),
    CONNECTED("เชื่อมต่อแล้ว"),
    AUTH_FAILED("รหัสลับไม่ถูกต้อง")
}

data class DiscoveredBoard(
    val name: String,
    val ip: String,
    val port: Int = 47820,
    val udpPort: Int = 47810,
    val firmware: String = "",
    val keyRequired: Boolean = false
)

data class DeviceState(
    val avatar: String = "idle",
    val emotion: String = "neutral",
    val volume: Int = 80,
    val muted: Boolean = false,
    val rssi: Int = 0,
    val satelliteConnected: Boolean = false,
    val audioOwner: String = "robot"
) {
    fun avatarLabelTh(): String = when (avatar) {
        "boot" -> "กำลังเริ่มระบบ"
        "connecting" -> "กำลังต่อ Gemini..."
        "idle" -> "พร้อมใช้งาน"
        "listening" -> "กำลังฟัง..."
        "thinking" -> "กำลังคิด..."
        "speaking" -> "กำลังพูด..."
        "sleep" -> "พักหน้าจอ"
        "error" -> "พบข้อผิดพลาด"
        "setup" -> "ยังไม่ได้ตั้งค่า"
        else -> avatar
    }

    fun emotionLabelTh(): String = when (emotion) {
        "happy" -> "มีความสุข"
        "excited" -> "ตื่นเต้น"
        "love" -> "รัก / อบอุ่น"
        "sad" -> "เศร้า"
        "worried" -> "เป็นห่วง"
        "angry" -> "โกรธ"
        "surprised" -> "ตกใจ / ว้าว"
        "sleepy" -> "ง่วงนอน"
        "thinking" -> "กำลังครุ่นคิด"
        "curious" -> "สงสัย / สนใจ"
        "confused" -> "งง"
        "shy" -> "เขิน"
        "wink" -> "ขยิบตา"
        else -> "ปกติ"
    }
}

data class ChatMessage(
    val id: Long = System.nanoTime(),
    val role: Char,          // 'u' = ผู้ใช้, 'a' = JAVIT
    val text: String,
    val timestampSec: Long = System.currentTimeMillis() / 1000L,
    val isHistory: Boolean = false
)

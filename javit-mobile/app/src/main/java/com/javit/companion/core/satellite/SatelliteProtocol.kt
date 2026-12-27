package com.javit.companion.core.satellite

import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Exact Kotlin port of `firmware/src/satellite/SatelliteProtocol.h` (v1):
 *   [Header: 8 B] [Payload: 0..960 B] [HMAC-SHA256 Tag: 8 B]
 *
 * 100% wire-compatible with both:
 *   - ESP32-S3 Super Mini satellite firmware
 *   - ES3C28P (former main board) switched to satellite mode
 */
object SatelliteProtocol {
    const val MAIN_PORT = 47810 // Host (BK Phone) listens here
    const val SAT_PORT = 47811  // Satellite boards listen here

    const val MAGIC_0: Byte = 'J'.code.toByte()
    const val MAGIC_1: Byte = 'V'.code.toByte()
    const val VERSION: Byte = 1

    const val MIC_RATE = 16_000
    const val SPK_RATE = 24_000
    const val MIC_FRAME_SAMPLES = 320 // 20ms = 640 bytes
    const val SPK_FRAME_SAMPLES = 480 // 20ms = 960 bytes
    const val MAX_PAYLOAD = 960
    const val HEADER_LEN = 8
    const val TAG_LEN = 8
    const val MAX_PACKET = HEADER_LEN + MAX_PAYLOAD + TAG_LEN

    const val MSG_HELLO: Byte = 1
    const val MSG_HELLO_ACK: Byte = 2
    const val MSG_MIC: Byte = 3
    const val MSG_SPK: Byte = 4
    const val MSG_CTRL: Byte = 5
    const val MSG_PING: Byte = 6
    const val MSG_PONG: Byte = 7

    const val CTRL_START: Byte = 1
    const val CTRL_STOP: Byte = 2
    const val CTRL_INTERRUPT: Byte = 3
    const val CTRL_SPEAK_START: Byte = 4
    const val CTRL_SPEAK_END: Byte = 5
    const val CTRL_ERROR: Byte = 6

    data class Packet(
        val type: Byte,
        val seq: Int,
        val payload: ByteArray
    )

    fun computeTag(key: String, data: ByteArray, offset: Int, length: Int): ByteArray {
        if (key.isEmpty()) return ByteArray(TAG_LEN)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        mac.update(data, offset, length)
        return mac.doFinal().copyOf(TAG_LEN)
    }

    fun buildPacket(type: Byte, seq: Int, payload: ByteArray = ByteArray(0), key: String = ""): ByteArray {
        val len = payload.size.coerceAtMost(MAX_PAYLOAD)
        val total = HEADER_LEN + len + TAG_LEN
        val out = ByteArray(total)
        out[0] = MAGIC_0
        out[1] = MAGIC_1
        out[2] = VERSION
        out[3] = type
        out[4] = (seq and 0xFF).toByte()
        out[5] = ((seq ushr 8) and 0xFF).toByte()
        out[6] = (len and 0xFF).toByte()
        out[7] = ((len ushr 8) and 0xFF).toByte()
        if (len > 0) System.arraycopy(payload, 0, out, HEADER_LEN, len)
        val tag = computeTag(key, out, 0, HEADER_LEN + len)
        System.arraycopy(tag, 0, out, HEADER_LEN + len, TAG_LEN)
        return out
    }

    fun parsePacket(buf: ByteArray, length: Int = buf.size, key: String = ""): Packet? {
        if (length < HEADER_LEN + TAG_LEN || length > buf.size) return null
        if (buf[0] != MAGIC_0 || buf[1] != MAGIC_1 || buf[2] != VERSION) return null
        val type = buf[3]
        val seq = (buf[4].toInt() and 0xFF) or ((buf[5].toInt() and 0xFF) shl 8)
        val payloadLen = (buf[6].toInt() and 0xFF) or ((buf[7].toInt() and 0xFF) shl 8)
        if (payloadLen > MAX_PAYLOAD || length != HEADER_LEN + payloadLen + TAG_LEN) return null

        val expected = computeTag(key, buf, 0, HEADER_LEN + payloadLen)
        var diff = 0
        val tagOffset = HEADER_LEN + payloadLen
        for (i in 0 until TAG_LEN) {
            diff = diff or (expected[i].toInt() xor buf[tagOffset + i].toInt())
        }
        if (diff != 0) return null

        val payload = if (payloadLen > 0) buf.copyOfRange(HEADER_LEN, HEADER_LEN + payloadLen) else ByteArray(0)
        return Packet(type, seq, payload)
    }

    fun bytesToPcm16(bytes: ByteArray): ShortArray {
        val n = bytes.size / 2
        val bb = ByteBuffer.wrap(bytes, 0, n * 2).order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(n) { bb.short }
    }

    fun pcm16ToBytes(pcm: ShortArray, offset: Int = 0, count: Int = pcm.size): ByteArray {
        val n = count.coerceIn(0, pcm.size - offset)
        val out = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = pcm[offset + i].toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        return out
    }
}

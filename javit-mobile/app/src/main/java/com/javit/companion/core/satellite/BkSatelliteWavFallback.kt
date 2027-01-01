package com.javit.companion.core.satellite

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Lightweight 0-MB-bloat PCM16 -> WAV encoder used when Gemini Live hits quota 429 so ESP32 Satellite
 * voice commands (e.g. "เปิดไฟหน้าบ้าน") can seamlessly fall back to separate-quota Flash Lite REST +
 * LocalCommandRouter + Capy Nano TTS v0.3!
 */
object BkSatelliteWavFallback {
    const val SAMPLE_RATE = 16_000
    const val MAX_SAMPLES = SAMPLE_RATE * 6 // Up to 6 seconds per fallback utterance

    fun pcm16ToWavBytes(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataBytes = samples.size * 2
        val totalLen = 36 + dataBytes
        val bb = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        // RIFF header
        bb.put('R'.code.toByte()); bb.put('I'.code.toByte()); bb.put('F'.code.toByte()); bb.put('F'.code.toByte())
        bb.putInt(totalLen)
        bb.put('W'.code.toByte()); bb.put('A'.code.toByte()); bb.put('V'.code.toByte()); bb.put('E'.code.toByte())
        // fmt chunk
        bb.put('f'.code.toByte()); bb.put('m'.code.toByte()); bb.put('t'.code.toByte()); bb.put(' '.code.toByte())
        bb.putInt(16) // PCM fmt chunk size
        bb.putShort(1) // PCM format
        bb.putShort(1) // Mono
        bb.putInt(sampleRate)
        bb.putInt(sampleRate * 2) // Byte rate
        bb.putShort(2) // Block align
        bb.putShort(16) // Bits per sample
        // data chunk
        bb.put('d'.code.toByte()); bb.put('a'.code.toByte()); bb.put('t'.code.toByte()); bb.put('a'.code.toByte())
        bb.putInt(dataBytes)
        for (s in samples) bb.putShort(s)
        return bb.array()
    }

    class UtteranceBuffer {
        private val lock = Any()
        private val out = ByteArrayOutputStream(32_768)
        private var sampleCount = 0

        fun reset() = synchronized(lock) {
            out.reset()
            sampleCount = 0
        }

        fun append(pcm: ShortArray) = synchronized(lock) {
            if (sampleCount >= MAX_SAMPLES) return@synchronized
            val take = minOf(pcm.size, MAX_SAMPLES - sampleCount)
            val tmp = ByteArray(take * 2)
            for (i in 0 until take) {
                val s = pcm[i].toInt()
                tmp[i * 2] = (s and 0xFF).toByte()
                tmp[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
            }
            out.write(tmp)
            sampleCount += take
        }

        fun drainSamples(): ShortArray = synchronized(lock) {
            val raw = out.toByteArray()
            out.reset()
            sampleCount = 0
            val n = raw.size / 2
            val res = ShortArray(n)
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until n) res[i] = bb.short
            res
        }
    }
}

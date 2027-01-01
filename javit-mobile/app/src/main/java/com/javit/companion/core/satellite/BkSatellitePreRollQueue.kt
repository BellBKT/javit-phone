package com.javit.companion.core.satellite

import java.util.ArrayDeque

/**
 * Thread-safe bounded pre-roll audio ring queue for ESP32 Satellite 16kHz PCM chunks.
 * Buffers up to ~2.5 seconds of speech while Gemini Live WebSocket finishes its ~700-800ms
 * handshake on wake, preventing clipped first words (e.g. "เปิดไฟ" -> "ไฟ") and misheard foreign text.
 */
class BkSatellitePreRollQueue(
    private val maxSamples: Int = 40_000 // 2.5s @ 16kHz mono
) {
    private val lock = Any()
    private val chunks = ArrayDeque<ShortArray>()
    private var totalSamples = 0

    fun offer(pcm: ShortArray) {
        if (pcm.isEmpty()) return
        val copy = pcm.copyOf()
        synchronized(lock) {
            chunks.addLast(copy)
            totalSamples += copy.size
            while (totalSamples > maxSamples && chunks.isNotEmpty()) {
                totalSamples -= chunks.removeFirst().size
            }
        }
    }

    fun drain(): List<ShortArray> = synchronized(lock) {
        if (chunks.isEmpty()) return emptyList()
        val out = ArrayList<ShortArray>(chunks.size)
        while (chunks.isNotEmpty()) out += chunks.removeFirst()
        totalSamples = 0
        out
    }

    fun clear() = synchronized(lock) {
        chunks.clear()
        totalSamples = 0
    }

    fun sampleCount(): Int = synchronized(lock) { totalSamples }
}

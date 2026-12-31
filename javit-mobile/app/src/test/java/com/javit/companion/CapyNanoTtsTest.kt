package com.javit.companion

import com.javit.companion.core.audio.CapyNanoTtsEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CapyNanoTtsTest {

    @Test
    fun mapsOfflineEngineModesToCapyVoices() {
        assertEquals(CapyNanoTtsEngine.VOICE_MALE, CapyNanoTtsEngine.capyVoiceForMode("capy_male"))
        assertEquals(CapyNanoTtsEngine.VOICE_FEMALE, CapyNanoTtsEngine.capyVoiceForMode("capy_female"))
        assertNull(CapyNanoTtsEngine.capyVoiceForMode("android"))
        assertNull(CapyNanoTtsEngine.capyVoiceForMode(""))
    }

    @Test
    fun decodesLittleEndianPcm16BytesAccurately() {
        val expected = shortArrayOf(0, 1234, -5678, Short.MAX_VALUE, Short.MIN_VALUE)
        val buf = ByteBuffer.allocate(expected.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        expected.forEach { buf.putShort(it) }
        val decoded = CapyNanoTtsEngine.bytesToPcm16(buf.array())
        assertArrayEquals(expected, decoded)
    }
}

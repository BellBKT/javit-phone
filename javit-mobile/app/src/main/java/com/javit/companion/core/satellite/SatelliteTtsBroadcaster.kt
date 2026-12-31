package com.javit.companion.core.satellite

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.javit.companion.core.audio.CapyNanoTtsEngine
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Synthesizes Thai/English speech offline into a 24kHz mono PCM16 buffer so announcements,
 * routines, reminders, local commands, and gold/stock price alerts can be played or broadcast
 * simultaneously to ALL online ESP32 satellite boards with zero Gemini API quota cost!
 *
 * Uses **Capy Nano TTS v0.3** (24kHz native) first when enabled, seamlessly falling back to Android TTS.
 */
class SatelliteTtsBroadcaster(
    private val context: Context,
    private val capyEngine: CapyNanoTtsEngine? = null
) {

    fun synthesizeTo24kPcm(
        text: String,
        speed: Float = 1.05f,
        engineMode: String = CapyNanoTtsEngine.ENGINE_CAPY_MALE
    ): ShortArray? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val capyVoice = CapyNanoTtsEngine.capyVoiceForMode(engineMode)
        if (capyVoice != null && capyEngine != null) {
            val pcm = capyEngine.synthesize24kPcmBlocking(clean, voice = capyVoice, speed = speed)
            if (pcm != null && pcm.isNotEmpty()) return pcm
        }
        val outFile = File(context.cacheDir, "bk_bcast_${System.currentTimeMillis()}.wav")
        var tts: TextToSpeech? = null
        return try {
            val initLatch = CountDownLatch(1)
            var initOk = false
            tts = TextToSpeech(context.applicationContext) { status ->
                initOk = (status == TextToSpeech.SUCCESS)
                initLatch.countDown()
            }
            if (!initLatch.await(4, TimeUnit.SECONDS) || !initOk) return null
            val th = Locale("th", "TH")
            if (tts.isLanguageAvailable(th) >= TextToSpeech.LANG_AVAILABLE) {
                tts.language = th
            }
            tts.setSpeechRate(speed.coerceIn(0.7f, 1.5f))

            val synthLatch = CountDownLatch(1)
            var synthOk = false
            val uid = "bk_bcast_${System.nanoTime()}"
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == uid) {
                        synthOk = true
                        synthLatch.countDown()
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (utteranceId == uid) synthLatch.countDown()
                }
            })
            val rc = tts.synthesizeToFile(clean, null, outFile, uid)
            if (rc != TextToSpeech.SUCCESS) return null
            if (!synthLatch.await(12, TimeUnit.SECONDS) || !synthOk || !outFile.exists()) return null

            decodeWavTo24kMono(outFile.readBytes())
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { tts?.stop(); tts?.shutdown() }
            runCatching { outFile.delete() }
        }
    }

    companion object {
        fun decodeWavTo24kMono(wav: ByteArray): ShortArray? {
            if (wav.size < 44) return null
            if (wav[0] != 'R'.code.toByte() || wav[1] != 'I'.code.toByte() ||
                wav[2] != 'F'.code.toByte() || wav[3] != 'F'.code.toByte()
            ) return null

            val bb = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 12
            var channels = 1
            var sampleRate = 24_000
            var bitsPerSample = 16
            var dataOffset = -1
            var dataSize = 0

            while (pos + 8 <= wav.size) {
                val id = String(wav, pos, 4, Charsets.US_ASCII)
                val size = bb.getInt(pos + 4)
                val body = pos + 8
                if (id == "fmt " && body + 16 <= wav.size) {
                    channels = bb.getShort(body + 2).toInt().coerceAtLeast(1)
                    sampleRate = bb.getInt(body + 4).coerceAtLeast(8_000)
                    bitsPerSample = bb.getShort(body + 14).toInt()
                } else if (id == "data") {
                    dataOffset = body
                    dataSize = size.coerceAtMost(wav.size - body).coerceAtLeast(0)
                    break
                }
                pos = body + size + (size and 1)
            }
            if (dataOffset < 0 || dataSize < 2 || bitsPerSample != 16) return null

            val totalFrames = dataSize / (2 * channels)
            val mono = ShortArray(totalFrames)
            for (f in 0 until totalFrames) {
                var sum = 0
                for (c in 0 until channels) {
                    sum += bb.getShort(dataOffset + (f * channels + c) * 2).toInt()
                }
                mono[f] = (sum / channels).toShort()
            }
            if (sampleRate == SatelliteProtocol.SPK_RATE) return mono

            val outLen = ((totalFrames.toDouble() * SatelliteProtocol.SPK_RATE) / sampleRate.toDouble()).roundToInt()
                .coerceAtLeast(1)
            val out = ShortArray(outLen)
            val ratio = (totalFrames - 1).toDouble() / (outLen - 1).coerceAtLeast(1).toDouble()
            for (i in 0 until outLen) {
                val src = i * ratio
                val idx = src.toInt().coerceIn(0, mono.lastIndex)
                val next = (idx + 1).coerceAtMost(mono.lastIndex)
                val frac = src - idx
                val v = mono[idx] * (1.0 - frac) + mono[next] * frac
                out[i] = v.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            return out
        }
    }
}

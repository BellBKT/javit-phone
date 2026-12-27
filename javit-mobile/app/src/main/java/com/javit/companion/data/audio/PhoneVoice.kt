package com.javit.companion.data.audio

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Voice using the phone's own Android speech services. Call from the main thread.
 * Includes live partial results, post-TTS settle delay (prevents ERROR_NO_MATCH 7),
 * and partial-transcript recovery when recognizer cuts off early.
 */
class PhoneVoice(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var pendingStart: Runnable? = null
    private var ttsReady = false
    private var delivered = false
    private var lastPartial = ""

    private val _listening = MutableStateFlow(false)
    val listening = _listening.asStateFlow()
    private val _speaking = MutableStateFlow(false)
    val speaking = _speaking.asStateFlow()
    private val _partialText = MutableStateFlow("")
    val partialText = _partialText.asStateFlow()
    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel = _rmsLevel.asStateFlow()

    private val tts = TextToSpeech(context) { status -> ttsReady = status == TextToSpeech.SUCCESS }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { _speaking.value = true }
            override fun onDone(utteranceId: String?) { _speaking.value = false }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { _speaking.value = false }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { _speaking.value = false }
        })
    }

    /** [onEnd] gets the recognised text, or null with a friendly Thai message. */
    fun listen(onEnd: (text: String?, error: String) -> Unit) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onEnd(null, "เครื่องนี้ไม่มีบริการแปลงเสียงเป็นข้อความ (ติดตั้งแอป Google ก่อน)")
            return
        }
        val wasSpeaking = _speaking.value
        stop()
        delivered = false
        lastPartial = ""
        _partialText.value = ""
        _listening.value = true

        val startTask = Runnable {
            if (delivered) return@Runnable
            try {
                val r = SpeechRecognizer.createSpeechRecognizer(context)
                recognizer = r
                r.setRecognitionListener(object : RecognitionListener {
                    override fun onPartialResults(partialResults: Bundle?) {
                        val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        if (p.isNotEmpty()) {
                            lastPartial = p
                            _partialText.value = p
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        if (delivered) return
                        delivered = true
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty().ifEmpty { lastPartial }
                        cleanupRecognizer()
                        if (text.isEmpty()) onEnd(null, "ยังไม่ได้ยินคำพูด ลองพูดใหม่อีกครั้ง")
                        else onEnd(text, "")
                    }

                    override fun onError(error: Int) {
                        if (delivered) return
                        delivered = true
                        val recovered = lastPartial
                        cleanupRecognizer()
                        if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                            recovered.isNotEmpty()
                        ) {
                            onEnd(recovered, "")
                            return
                        }
                        onEnd(null, friendlyErrorTh(error))
                    }

                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {
                        // Normalize typical Android mic RMS (-2..10 dB) into 0..1 for HUD visualizer
                        _rmsLevel.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3200L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2600L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2000L)
                }
                r.startListening(intent)
            } catch (_: Throwable) {
                if (!delivered) {
                    delivered = true
                    cleanupRecognizer()
                    onEnd(null, "เปิดไมค์ไม่สำเร็จ ลองแตะอีกครั้ง")
                }
            }
        }
        pendingStart = startTask
        // Brief settle delay prevents Android audio-focus race (especially right after TTS or wake listener stops)
        mainHandler.postDelayed(startTask, if (wasSpeaking) 220L else 120L)
    }

    @Volatile private var speechRate: Float = 1.05f
    @Volatile private var speechPitch: Float = 1.0f

    fun configureTts(rate: Float, pitch: Float) {
        speechRate = rate.coerceIn(0.6f, 1.6f)
        speechPitch = pitch.coerceIn(0.6f, 1.4f)
        if (ttsReady) {
            tts.setSpeechRate(speechRate)
            tts.setPitch(speechPitch)
        }
    }

    fun speak(text: String) {
        if (!ttsReady) return
        tts.language = Locale("th", "TH")
        tts.setSpeechRate(speechRate)
        tts.setPitch(speechPitch)
        tts.speak(text.take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, "bk")
    }

    /** Stops both listening and speaking. */
    fun stop() {
        delivered = true
        pendingStart?.let { mainHandler.removeCallbacks(it) }
        pendingStart = null
        cleanupRecognizer()
        tts.stop()
        _speaking.value = false
    }

    fun release() {
        stop()
        tts.shutdown()
    }

    private fun cleanupRecognizer() {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Throwable) {}
        recognizer = null
        _listening.value = false
        _partialText.value = ""
        _rmsLevel.value = 0f
        lastPartial = ""
    }

    private fun friendlyErrorTh(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH -> "ยังไม่ได้ยินคำพูด ลองพูดใหม่อีกครั้ง"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "หมดเวลารอเสียงพูด ลองแตะไมค์แล้วพูดใหม่"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "ระบบแปลงเสียงต่อเน็ตไม่เสถียร ลองใหม่อีกครั้ง"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ไมค์กำลังรีเซ็ต รอสักครู่แล้วแตะใหม่"
        SpeechRecognizer.ERROR_AUDIO -> "ไม่สามารถรับเสียงจากไมค์ได้"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ยังไม่ได้อนุญาตสิทธิ์ไมโครโฟน"
        else -> "ฟังไม่สำเร็จ ลองอีกครั้ง (รหัส $error)"
    }
}

package com.javit.companion.data.audio

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Voice using only the phone's own Android speech services. Call from the main thread. */
class PhoneVoice(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null
    private var ttsReady = false
    private val _listening = MutableStateFlow(false)
    val listening = _listening.asStateFlow()
    private val _speaking = MutableStateFlow(false)
    val speaking = _speaking.asStateFlow()

    private val tts = TextToSpeech(context) { status -> ttsReady = status == TextToSpeech.SUCCESS }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { _speaking.value = true }
            override fun onDone(utteranceId: String?) { _speaking.value = false }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { _speaking.value = false }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { _speaking.value = false }
        })
    }

    /** [onEnd] gets the recognised text, or null with a message for the user. */
    fun listen(onEnd: (text: String?, error: String) -> Unit) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onEnd(null, "เครื่องนี้ไม่มีบริการแปลงเสียงเป็นข้อความ (ติดตั้งแอป Google ก่อน)")
            return
        }
        stop()
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                _listening.value = false
                if (text.isNullOrBlank()) onEnd(null, "ไม่ได้ยิน ลองอีกครั้ง") else onEnd(text, "")
            }
            override fun onError(error: Int) {
                _listening.value = false
                onEnd(null, "ฟังไม่สำเร็จ ลองอีกครั้ง (รหัส $error)")
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        _listening.value = true
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
        )
    }

    fun speak(text: String) {
        if (!ttsReady) return
        tts.language = Locale("th", "TH")
        tts.speak(text.take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, "bk")
    }

    /** Stops both listening and speaking. */
    fun stop() {
        recognizer?.destroy()
        recognizer = null
        _listening.value = false
        tts.stop()
        _speaking.value = false
    }

    fun release() {
        stop()
        tts.shutdown()
    }
}

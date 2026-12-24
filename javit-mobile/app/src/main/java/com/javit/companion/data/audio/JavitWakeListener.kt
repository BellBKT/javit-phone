package com.javit.companion.data.audio

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * ตัวจับคำปลุกบนมือถือ (รองรับทั้งไทย-อังกฤษ: "จาวิส", "จาวิท", "Jarvis", "Hi ESP")
 * v0.5.0: ปิดเสียง "ตึ๊งๆ" ของ Google SpeechRecognizer ชั่วคราวตอนรีสตาร์ท + ยืดเวลาฟังต่อรอบ
 */
class JavitWakeListener(
    private val context: Context,
    private val onWakeDetected: (String) -> Unit
) {
    companion object {
        private val WAKE_KEYWORDS = listOf(
            "จาวิส", "จาวิท", "จาร์วิส", "จาวิช", "ชาวิส",
            "jarvis", "javit", "hi esp", "hey jarvis", "ok jarvis"
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var recognizer: SpeechRecognizer? = null
    private var enabled = false
    private var paused = false
    private var listening = false
    private var mutedBeep = false

    private val _statusText = MutableStateFlow("ปิดอยู่")
    val statusText = _statusText.asStateFlow()

    private val restartRunnable = Runnable {
        if (enabled && !paused) startListeningInternal()
    }

    private val unmuteRunnable = Runnable {
        restoreBeepVolume()
    }

    fun setEnabled(on: Boolean) {
        mainHandler.post {
            enabled = on
            if (on) {
                if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                    _statusText.value = "เครื่องนี้ไม่รองรับ SpeechRecognizer"
                    enabled = false
                    return@post
                }
                if (!paused) startListeningInternal()
            } else {
                stopInternal()
                restoreBeepVolume()
                _statusText.value = "ปิดอยู่"
            }
        }
    }

    fun setPaused(shouldPause: Boolean) {
        mainHandler.post {
            if (paused == shouldPause) return@post
            paused = shouldPause
            if (paused) {
                stopInternal()
                restoreBeepVolume()
                if (enabled) _statusText.value = "พักชั่วคราว..."
            } else if (enabled) {
                scheduleRestart(700L)
            }
        }
    }

    fun destroy() {
        mainHandler.post {
            enabled = false
            stopInternal()
            restoreBeepVolume()
        }
    }

    /** ปิดเสียง STREAM_MUSIC + NOTIFICATION + SYSTEM ชั่วคราว 550 ms เฉพาะจังหวะเริ่ม/จบของ SpeechRecognizer (กันเสียง "ตึ๊งๆ" ของ Google) */
    private fun suppressBeepTemporarily(durationMs: Long = 550L) {
        try {
            if (!mutedBeep) {
                audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                audioManager?.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
                audioManager?.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
                mutedBeep = true
            }
            mainHandler.removeCallbacks(unmuteRunnable)
            mainHandler.postDelayed(unmuteRunnable, durationMs)
        } catch (_: Throwable) {}
    }

    private fun restoreBeepVolume() {
        mainHandler.removeCallbacks(unmuteRunnable)
        if (!mutedBeep) return
        mutedBeep = false
        try {
            audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            audioManager?.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0)
            audioManager?.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0)
        } catch (_: Throwable) {}
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (enabled && !paused) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun stopInternal() {
        mainHandler.removeCallbacks(restartRunnable)
        listening = false
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Throwable) {}
        recognizer = null
    }

    private fun startListeningInternal() {
        if (!enabled || paused || listening) return
        stopInternal()
        try {
            suppressBeepTemporarily()
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    listening = true
                    _statusText.value = "รอฟัง \"จาวิส / Jarvis\" (เงียบ)"
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    listening = false
                    suppressBeepTemporarily(400L)
                }

                override fun onError(error: Int) {
                    listening = false
                    suppressBeepTemporarily(400L)
                    val waitMs = when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 2000L
                        SpeechRecognizer.ERROR_AUDIO -> 2000L
                        else -> 1200L
                    }
                    scheduleRestart(waitMs)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    checkMatches(partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION))
                }

                override fun onResults(results: Bundle?) {
                    listening = false
                    if (!checkMatches(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION))) {
                        scheduleRestart(600L)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            recognizer = sr

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 10000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 10000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 15000L)
            }
            sr.startListening(intent)
        } catch (_: Throwable) {
            listening = false
            restoreBeepVolume()
            scheduleRestart(1500L)
        }
    }

    private fun checkMatches(matches: List<String>?): Boolean {
        if (matches.isNullOrEmpty() || !enabled || paused) return false
        for (raw in matches) {
            val low = raw.lowercase()
            val hit = WAKE_KEYWORDS.firstOrNull { low.contains(it) }
            if (hit != null) {
                stopInternal()
                restoreBeepVolume()
                _statusText.value = "ได้ยิน \"$hit\"!"
                onWakeDetected(hit)
                return true
            }
        }
        return false
    }
}

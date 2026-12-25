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
 * ตัวจับคำปลุกบนมือถือ (ทำงานได้ทั้ง Phone Main 100% โดยไม่ต้องมี ESP32 และโหมด Companion)
 * รองรับคำปลุก: "บีเค", "BK", "จาวิส", "จาวิท", "Jarvis", "Javit"
 * และรองรับพูดคำสั่งต่อในประโยคเดียว เช่น "บีเค เปิดหน้าสวิตช์ไฟ"
 */
class JavitWakeListener(
    private val context: Context,
    private val onWakeDetected: (keyword: String, remainderCommand: String) -> Unit
) {
    companion object {
        private val WAKE_KEYWORDS = listOf(
            "บีเค", "บี เค", "เฮ้บีเค", "เฮ้ บีเค", "bk", "hey bk", "ok bk",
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
                else _statusText.value = "พักชั่วคราว..."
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
                scheduleRestart(750L)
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

    private fun suppressBeepTemporarily(durationMs: Long = 500L) {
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
                    _statusText.value = "รอคำว่า \"บีเค / จาวิส\""
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    listening = false
                    suppressBeepTemporarily(380L)
                }

                override fun onError(error: Int) {
                    listening = false
                    suppressBeepTemporarily(380L)
                    val waitMs = when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1800L
                        SpeechRecognizer.ERROR_AUDIO -> 1800L
                        else -> 1000L
                    }
                    scheduleRestart(waitMs)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    // Only trigger early on pure wake word if no trailing command yet
                    val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    checkMatches(list, allowImmediate = true)
                }

                override fun onResults(results: Bundle?) {
                    listening = false
                    if (!checkMatches(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION), allowImmediate = false)) {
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
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 8000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 8000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 12000L)
            }
            sr.startListening(intent)
        } catch (_: Throwable) {
            listening = false
            restoreBeepVolume()
            scheduleRestart(1500L)
        }
    }

    private fun checkMatches(matches: List<String>?, allowImmediate: Boolean): Boolean {
        if (matches.isNullOrEmpty() || !enabled || paused) return false
        for (raw in matches) {
            val low = raw.lowercase()
            val hit = WAKE_KEYWORDS.firstOrNull { low.contains(it) } ?: continue
            val idx = low.indexOf(hit)
            val tail = raw.substring((idx + hit.length).coerceAtMost(raw.length)).trim()
            // On partial results, wait for final result if the user is still speaking a trailing command
            if (allowImmediate && tail.length in 1..2) continue
            stopInternal()
            restoreBeepVolume()
            _statusText.value = "ได้ยิน \"$hit\"!"
            onWakeDetected(hit, tail)
            return true
        }
        return false
    }
}

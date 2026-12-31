package com.javit.companion.data.audio

import kotlinx.coroutines.flow.StateFlow

/**
 * Dedicated Phone-Main Audio Pipeline Coordinator mirroring esp32s31's audioTask separation.
 * Owns listen/speak toggling, barge-in stop, and wake-listener handoff without tangling ViewModel.
 */
class BkAudioCoordinator(
    val voice: PhoneVoice,
    private val pauseWake: (Boolean) -> Unit,
    private val onCustomSpeak: ((String) -> Boolean)? = null
) {
    val listening: StateFlow<Boolean> = voice.listening
    val speaking: StateFlow<Boolean> = voice.speaking
    val partialText: StateFlow<String> = voice.partialText
    val rmsLevel: StateFlow<Float> = voice.rmsLevel

    @Volatile
    private var speakNextReply: Boolean = false

    fun requestSpeakNextReply() {
        speakNextReply = true
    }

    fun toggleTalk(onRecognized: (String) -> Unit, onError: (String) -> Unit) {
        if (voice.listening.value || voice.speaking.value) {
            speakNextReply = false
            voice.stop()
            pauseWake(false)
            return
        }
        pauseWake(true)
        voice.listen { text, error ->
            pauseWake(false)
            if (text == null) {
                speakNextReply = false
                onError(error)
            } else {
                speakNextReply = true
                onRecognized(text)
            }
        }
    }

    fun speakIfRequested(text: String) {
        val shouldSpeak = speakNextReply
        speakNextReply = false
        if (shouldSpeak && text.isNotBlank()) {
            speakNow(text)
        }
    }

    fun speakNow(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (onCustomSpeak?.invoke(clean) != true) {
            voice.speak(clean)
        }
    }

    fun clearPendingSpeech() {
        speakNextReply = false
    }

    fun stopAll() {
        speakNextReply = false
        voice.stop()
        pauseWake(false)
    }

    fun release() {
        speakNextReply = false
        voice.release()
    }
}

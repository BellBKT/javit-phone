package com.javit.companion.ui.avatar3d

import com.google.android.filament.gltfio.Animator
import com.javit.companion.data.model.DeviceState

enum class AvatarAnimState(val clipName: String, val labelTh: String) {
    IDLE("IDLE", "พัก / พร้อมใช้"),
    LISTENING("LISTENING", "กำลังฟัง"),
    THINKING("THINKING", "กำลังคิด"),
    SPEAKING("SPEAKING", "กำลังพูด"),
    HAPPY("HAPPY", "มีความสุข"),
    CURIOUS("CURIOUS", "สงสัย / สนใจ"),
    ALERT("ALERT", "แจ้งเตือน"),
    SURPRISED("SURPRISED", "ตกใจ / ว้าว"),
    WAVING("WAVING", "โบกมือทักทาย");

    companion object {
        fun from(
            state: DeviceState,
            mobileTalking: Boolean,
            mobileSpeaking: Boolean
        ): AvatarAnimState {
            if (mobileTalking) return LISTENING
            if (mobileSpeaking) return SPEAKING

            when (state.avatar) {
                "listening" -> return LISTENING
                "thinking" -> return THINKING
                "error" -> return ALERT
                "speaking" -> {
                    return when (state.emotion) {
                        "happy", "excited", "love" -> HAPPY
                        "surprised" -> SURPRISED
                        "curious", "confused" -> CURIOUS
                        "worried", "angry" -> ALERT
                        else -> SPEAKING
                    }
                }
            }

            return when (state.emotion) {
                "happy", "excited", "love" -> HAPPY
                "surprised" -> SURPRISED
                "curious", "confused" -> CURIOUS
                "thinking" -> THINKING
                "worried", "angry" -> ALERT
                else -> IDLE
            }
        }
    }
}

/**
 * Controls playback and 250ms cross-fade between embedded `.glb` skeletal animations:
 * - Multi-clip models (e.g. BK with 9 Mixamo clips): switches across all 9 clips smoothly.
 * - Single-clip models (e.g. Love Death Robots `Scene`): loops smoothly & adapts speed to AI state.
 * - 0-clip models (e.g. Hulkbuster, Bumblebee, Gundam, Arcee): reports `hasEmbeddedClips = false`
 *   so FilamentAvatarView runs the 120Hz Procedural Living Motion Engine!
 */
class AvatarAnimationController(private val animator: Animator) {
    private val clipIndexByName = mutableMapOf<String, Int>()
    private var currentIndex: Int = -1
    private var previousIndex: Int = -1
    private var currentTimeSec: Float = 0f
    private var previousTimeSec: Float = 0f
    private var blendElapsedSec: Float = 0f
    private val blendDurationSec: Float = 0.25f

    private var currentState: AvatarAnimState = AvatarAnimState.IDLE

    val animationCount: Int = animator.animationCount
    val hasEmbeddedClips: Boolean = animationCount > 0
    val hasMultiClips: Boolean = animationCount >= 2

    init {
        for (i in 0 until animator.animationCount) {
            val name = animator.getAnimationName(i).trim().uppercase()
            if (name.isNotEmpty()) clipIndexByName[name] = i
        }
        currentIndex = findClipIndex(AvatarAnimState.IDLE)
    }

    private fun findClipIndex(state: AvatarAnimState): Int {
        if (animator.animationCount == 0) return -1
        if (animator.animationCount == 1) return 0
        clipIndexByName[state.clipName]?.let { return it }
        clipIndexByName.entries.firstOrNull { it.key.contains(state.clipName) }?.let { return it.value }
        // Semantic fallbacks for 6- or 7-clip Mixamo merged models
        val fallbacks = when (state) {
            AvatarAnimState.WAVING -> listOf("HAPPY", "AGREE", "SPEAKING", "IDLE")
            AvatarAnimState.SURPRISED -> listOf("ALERT", "POINT", "HAPPY", "IDLE")
            AvatarAnimState.CURIOUS -> listOf("THINKING", "STANDING", "LISTENING", "IDLE")
            AvatarAnimState.SPEAKING -> listOf("TALK", "HAPPY", "AGREE", "IDLE")
            AvatarAnimState.HAPPY -> listOf("AGREE", "LISTENING", "IDLE")
            AvatarAnimState.ALERT -> listOf("POINT", "SPEAKING", "IDLE")
            AvatarAnimState.THINKING -> listOf("NOD", "CURIOUS", "IDLE")
            AvatarAnimState.LISTENING -> listOf("MUSIC", "IDLE")
            AvatarAnimState.IDLE -> listOf("BREATH", "STAND")
        }
        for (fb in fallbacks) {
            clipIndexByName[fb]?.let { return it }
            clipIndexByName.entries.firstOrNull { it.key.contains(fb) }?.let { return it.value }
        }
        return clipIndexByName["IDLE"] ?: 0
    }

    fun setState(target: AvatarAnimState) {
        if (target == currentState) return
        currentState = target
        val nextIdx = findClipIndex(target)
        if (nextIdx < 0 || nextIdx == currentIndex) return
        previousIndex = currentIndex
        previousTimeSec = currentTimeSec
        currentIndex = nextIdx
        currentTimeSec = 0f
        blendElapsedSec = 0f
    }

    fun tick(deltaSec: Float) {
        if (animator.animationCount == 0 || currentIndex < 0) return
        // Single-clip models modulate speed slightly by state so they respond visibly to voice!
        val speed = if (!hasMultiClips) {
            when (currentState) {
                AvatarAnimState.SPEAKING, AvatarAnimState.HAPPY, AvatarAnimState.WAVING -> 1.35f
                AvatarAnimState.LISTENING, AvatarAnimState.CURIOUS -> 1.15f
                AvatarAnimState.ALERT, AvatarAnimState.SURPRISED -> 1.55f
                AvatarAnimState.THINKING -> 0.70f
                AvatarAnimState.IDLE -> 0.85f
            }
        } else 1.0f

        val dt = deltaSec.coerceIn(0f, 0.1f) * speed
        val dur = animator.getAnimationDuration(currentIndex).coerceAtLeast(0.05f)
        currentTimeSec = (currentTimeSec + dt) % dur

        animator.applyAnimation(currentIndex, currentTimeSec)

        if (previousIndex >= 0 && blendElapsedSec < blendDurationSec) {
            blendElapsedSec += deltaSec.coerceIn(0f, 0.1f)
            val prevDur = animator.getAnimationDuration(previousIndex).coerceAtLeast(0.05f)
            previousTimeSec = (previousTimeSec + deltaSec.coerceIn(0f, 0.1f)) % prevDur
            val alpha = (1f - (blendElapsedSec / blendDurationSec)).coerceIn(0f, 1f)
            if (alpha > 0.01f) {
                animator.applyCrossFade(previousIndex, previousTimeSec, alpha)
            } else {
                previousIndex = -1
            }
        }
        animator.updateBoneMatrices()
    }
}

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
    SURPRISED("SURPRISED", "ตกใจ / ว้าว");

    companion object {
        /** แปลงสถานะ + อารมณ์จาก ESP32 และโหมดเสียงมือถือ เป็น Animation 3D ที่เหมาะสม */
        fun from(
            state: DeviceState,
            mobileTalking: Boolean,
            mobileSpeaking: Boolean
        ): AvatarAnimState {
            if (mobileTalking) return LISTENING
            if (mobileSpeaking) return SPEAKING

            // 1. สถานะหลักของระบบสนทนามาก่อน
            when (state.avatar) {
                "listening" -> return LISTENING
                "thinking" -> return THINKING
                "error" -> return ALERT
                "speaking" -> {
                    // ขณะพูด ถ้ามีอารมณ์เด่นให้แสดงอารมณ์นั้นได้
                    return when (state.emotion) {
                        "happy", "excited", "love" -> HAPPY
                        "surprised" -> SURPRISED
                        "curious", "confused" -> CURIOUS
                        "worried", "angry" -> ALERT
                        else -> SPEAKING
                    }
                }
            }

            // 2. ตอน Idle แสดงตามอารมณ์ล่าสุด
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
 * ควบคุมการเล่นและ Cross-Fade ระหว่าง Animation Clip ในไฟล์ .glb อย่างนุ่มนวล (250 ms)
 */
class AvatarAnimationController(private val animator: Animator) {
    private val clipIndexByName = mutableMapOf<String, Int>()
    private var currentIndex: Int = 0
    private var previousIndex: Int = -1
    private var currentTimeSec: Float = 0f
    private var previousTimeSec: Float = 0f
    private var blendElapsedSec: Float = 0f
    private val blendDurationSec: Float = 0.25f

    private var currentState: AvatarAnimState = AvatarAnimState.IDLE

    init {
        for (i in 0 until animator.animationCount) {
            val name = animator.getAnimationName(i).trim().uppercase()
            if (name.isNotEmpty()) clipIndexByName[name] = i
        }
        currentIndex = findClipIndex(AvatarAnimState.IDLE)
    }

    private fun findClipIndex(state: AvatarAnimState): Int {
        if (animator.animationCount == 0) return -1
        clipIndexByName[state.clipName]?.let { return it }
        // ค้นหาแบบมีชื่อส่วนหนึ่งตรงกัน (เผื่อโมเดลจาก Blender ตั้งชื่อเช่น "Armature|IDLE")
        clipIndexByName.entries.firstOrNull { it.key.contains(state.clipName) }?.let { return it.value }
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
        val dt = deltaSec.coerceIn(0f, 0.1f)
        val dur = animator.getAnimationDuration(currentIndex).coerceAtLeast(0.05f)
        currentTimeSec = (currentTimeSec + dt) % dur

        animator.applyAnimation(currentIndex, currentTimeSec)

        if (previousIndex >= 0 && blendElapsedSec < blendDurationSec) {
            blendElapsedSec += dt
            val prevDur = animator.getAnimationDuration(previousIndex).coerceAtLeast(0.05f)
            previousTimeSec = (previousTimeSec + dt) % prevDur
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

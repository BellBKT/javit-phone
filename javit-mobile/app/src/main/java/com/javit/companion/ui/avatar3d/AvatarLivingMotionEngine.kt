package com.javit.companion.ui.avatar3d

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Discovered skeleton bone entities inside any loaded `.glb` (Mixamo, Blender, Unity Humanoid, Sketchfab).
 * Values of `0` indicate that bone is not present in the model (safe no-op).
 */
data class AvatarBoneRig(
    val headEntity: Int = 0,
    val neckEntity: Int = 0,
    val upperSpineEntity: Int = 0,
    val jawEntity: Int = 0
) {
    val hasHeadRig: Boolean get() = headEntity != 0 || neckEntity != 0
    val hasAnyBone: Boolean get() = headEntity != 0 || neckEntity != 0 || upperSpineEntity != 0 || jawEntity != 0
}

/** Local Euler angle deltas (degrees) applied procedurally on top of embedded skeletal clips. */
data class BoneAngles(
    val pitchDeg: Float = 0f,
    val yawDeg: Float = 0f,
    val rollDeg: Float = 0f
)

/** Per-frame dynamic 3-point lighting state (Stark holographic cinematic rim + under-fill + key). */
data class AvatarLightingState(
    val keyIntensity: Float = 170_000f,
    val rimR: Float = 0.15f,
    val rimG: Float = 0.92f,
    val rimB: Float = 1.00f,
    val rimIntensity: Float = 135_000f,
    val rimDirX: Float = 0.60f,
    val rimDirY: Float = 0.20f,
    val rimDirZ: Float = 0.76f,
    val fillR: Float = 0.10f,
    val fillG: Float = 0.75f,
    val fillB: Float = 0.95f,
    val fillIntensity: Float = 45_000f
)

/** Complete per-frame output of Filament Living Motion Pro (Option 1). */
data class LivingMotionFrame(
    val head: BoneAngles = BoneAngles(),
    val neck: BoneAngles = BoneAngles(),
    val upperSpine: BoneAngles = BoneAngles(),
    val jawPitchDeg: Float = 0f,
    val stagePose: ProceduralPose = ProceduralPose(),
    val lighting: AvatarLightingState = AvatarLightingState()
)

/**
 * Pure-Kotlin 120Hz Living Motion Pro Engine for Google Filament 3D Robots:
 * - **Interactive Touch Look-At:** smoothly turns Head + Neck + subtle Spine follow-through toward the user's touch.
 * - **Voice-Synced Speech Realism:** smoothed 24kHz RMS envelope drives natural speaking nods, torso emphasis, and rim-light pulse.
 * - **Organic Idle Life:** multi-harmonic eye/head glances + gentle chest breathing so Mixamo loops never feel robotic.
 * - **Cinematic Stage Zoom:** critically-damped dolly-in when LISTENING/SPEAKING and hero framing when IDLE.
 * - **3-Point State-Reactive Lighting:** dynamic Stark Cyan / Emerald / Violet / Gold / Crimson rim + under-fill glow.
 */
class AvatarLivingMotionEngine {
    private var elapsedSec: Float = 0f
    private var smoothRms: Float = 0f

    // Interactive touch Look-At target in normalized viewport space (-1..+1)
    private var touchLookX: Float = 0f
    private var touchLookY: Float = 0f
    private var touchLookWeight: Float = 0f
    private var touchHoldRemainingSec: Float = 0f

    // Smoothed bone angles
    private var headYaw: Float = 0f
    private var headPitch: Float = 0f
    private var headRoll: Float = 0f
    private var spinePitch: Float = 0f
    private var spineYaw: Float = 0f
    private var jawPitch: Float = 0f

    // Smoothed cinematic stage camera framing
    private var stageDz: Float = 0f
    private var stageDy: Float = 0f
    private var stageYaw: Float = 0f

    // Smoothed rim lighting RGB + intensity
    private var rimR: Float = 0.15f
    private var rimG: Float = 0.92f
    private var rimB: Float = 1.00f
    private var rimIntensity: Float = 135_000f
    private var fillIntensity: Float = 45_000f
    private var keyIntensity: Float = 170_000f

    /**
     * Feeds a screen touch/drag point normalized to `nx in [-1, 1]` (left..right) and `ny in [-1, 1]` (top..bottom).
     * The robot smoothly turns its head to look at the finger and holds eye contact for ~2.8 seconds.
     */
    fun onTouchLookAt(normX: Float, normY: Float, holdSec: Float = 2.8f) {
        touchLookX = normX.coerceIn(-1f, 1f)
        touchLookY = normY.coerceIn(-1f, 1f)
        touchHoldRemainingSec = holdSec.coerceIn(0.4f, 6.0f)
    }

    /** Steps all living-motion layers forward by `deltaSec` and returns the complete frame pose & lighting. */
    fun step(
        deltaSec: Float,
        state: AvatarAnimState,
        voiceRms: Float,
        enabled: Boolean = true
    ): LivingMotionFrame {
        val dt = deltaSec.coerceIn(0f, 0.1f)
        elapsedSec += dt

        // 1. Asymmetric voice RMS envelope (fast attack for speech syllables, smooth release)
        val rawRms = voiceRms.coerceIn(0f, 1f)
        val rmsSpeed = if (rawRms > smoothRms) 16f else 5.5f
        smoothRms = damp(smoothRms, rawRms, rmsSpeed, dt)

        // 2. Touch Look-At gaze decay
        if (touchHoldRemainingSec > 0f) {
            touchHoldRemainingSec = (touchHoldRemainingSec - dt).coerceAtLeast(0f)
            touchLookWeight = damp(touchLookWeight, 1f, 10f, dt)
        } else {
            touchLookWeight = damp(touchLookWeight, 0f, 2.6f, dt)
        }

        // 3. Target procedural head + upper torso angles by AI state
        val t = elapsedSec
        var targetHeadYaw = 0f
        var targetHeadPitch = 0f
        var targetHeadRoll = 0f
        var targetSpinePitch = 0f
        var targetSpineYaw = 0f
        var targetJaw = 0f

        if (enabled) {
            // Subtle organic chest breathing across all states
            val breath = sin(t * 1.65f)
            targetSpinePitch = breath * 1.9f

            when (state) {
                AvatarAnimState.IDLE -> {
                    // Non-repeating multi-harmonic subtle gaze glances
                    targetHeadYaw = sin(t * 0.43f) * 8.5f + sin(t * 1.07f) * 3.5f
                    targetHeadPitch = sin(t * 0.61f) * 3.2f + breath * 1.1f
                    targetHeadRoll = sin(t * 0.37f) * 2.2f
                    targetSpineYaw = sin(t * 0.31f) * 3.0f
                }
                AvatarAnimState.LISTENING -> {
                    // Attentive head tilt + subtle lean-in + reacts gently to user's voice
                    targetHeadYaw = sin(t * 0.9f) * 4.5f
                    targetHeadPitch = 4.0f + smoothRms * 5.0f + sin(t * 2.1f) * 1.5f
                    targetHeadRoll = 6.2f + sin(t * 0.75f) * 2.0f
                    targetSpinePitch += 3.2f + smoothRms * 1.8f
                    targetSpineYaw = sin(t * 0.7f) * 2.5f
                }
                AvatarAnimState.THINKING -> {
                    // Reflective upward-sideways look
                    targetHeadYaw = 11.0f * sin(t * 0.65f) + 6.0f
                    targetHeadPitch = -7.5f + sin(t * 1.1f) * 2.5f
                    targetHeadRoll = -4.5f + cos(t * 0.65f) * 2.0f
                    targetSpinePitch += -1.5f
                    targetSpineYaw = 4.0f * sin(t * 0.55f)
                }
                AvatarAnimState.SPEAKING -> {
                    // Conversational 24kHz voice-reactive nodding & expression
                    val energy = 0.25f + smoothRms * 0.75f
                    val nodWave = sin(t * 5.6f) * 5.5f + sin(t * 3.1f) * 2.8f
                    targetHeadPitch = nodWave * energy + smoothRms * 4.5f
                    targetHeadYaw = sin(t * 1.75f) * 9.5f * (0.5f + 0.5f * energy)
                    targetHeadRoll = sin(t * 2.3f) * 3.8f * energy
                    targetSpinePitch += 2.0f + smoothRms * 3.2f
                    targetSpineYaw = sin(t * 1.2f) * 4.2f * energy
                    targetJaw = (smoothRms * 22.0f).coerceIn(0f, 24f)
                }
                AvatarAnimState.HAPPY, AvatarAnimState.WAVING -> {
                    targetHeadYaw = sin(t * 2.2f) * 10.0f
                    targetHeadPitch = -2.5f + sin(t * 4.4f) * 4.5f
                    targetHeadRoll = sin(t * 2.2f) * 5.5f
                    targetSpinePitch += 1.5f
                    targetSpineYaw = sin(t * 1.8f) * 4.0f
                }
                AvatarAnimState.DANCING -> {
                    targetHeadYaw = sin(t * 3.1f) * 9.5f
                    targetHeadPitch = sin(t * 6.2f) * 6.5f + 1.5f
                    targetHeadRoll = sin(t * 3.1f) * 7.2f
                    targetSpinePitch += abs(sin(t * 6.2f)) * 3.2f
                    targetSpineYaw = sin(t * 3.1f) * 7.0f
                }
                AvatarAnimState.CURIOUS -> {
                    targetHeadYaw = 9.0f + sin(t * 0.9f) * 4.0f
                    targetHeadPitch = 2.5f
                    targetHeadRoll = 9.0f
                    targetSpinePitch += 2.2f
                }
                AvatarAnimState.ALERT, AvatarAnimState.SURPRISED -> {
                    targetHeadYaw = sin(t * 6.5f) * 7.0f
                    targetHeadPitch = -5.0f + sin(t * 4.0f) * 2.0f
                    targetHeadRoll = 0f
                    targetSpinePitch += -2.5f
                }
            }

            // Blend interactive Touch Look-At seamlessly over idle/state gaze
            if (touchLookWeight > 0.005f) {
                val lookYaw = touchLookX * 26.0f
                val lookPitch = touchLookY * 15.0f
                val w = touchLookWeight
                targetHeadYaw = lerp(targetHeadYaw, lookYaw, w * 0.88f)
                targetHeadPitch = lerp(targetHeadPitch, lookPitch, w * 0.82f)
                targetSpineYaw = lerp(targetSpineYaw, lookYaw * 0.28f, w * 0.70f)
            }
        }

        // Clamp strictly within natural human/android joint limits (anti-twist safety)
        targetHeadYaw = targetHeadYaw.coerceIn(-28f, 28f)
        targetHeadPitch = targetHeadPitch.coerceIn(-18f, 18f)
        targetHeadRoll = targetHeadRoll.coerceIn(-12f, 12f)
        targetSpinePitch = targetSpinePitch.coerceIn(-7f, 8f)
        targetSpineYaw = targetSpineYaw.coerceIn(-9f, 9f)

        val headSpeed = if (state == AvatarAnimState.SPEAKING) 9.5f else 5.8f
        headYaw = damp(headYaw, targetHeadYaw, headSpeed, dt)
        headPitch = damp(headPitch, targetHeadPitch, headSpeed, dt)
        headRoll = damp(headRoll, targetHeadRoll, 5.2f, dt)
        spinePitch = damp(spinePitch, targetSpinePitch, 4.0f, dt)
        spineYaw = damp(spineYaw, targetSpineYaw, 4.0f, dt)
        jawPitch = damp(jawPitch, targetJaw, 18.0f, dt)

        // 4. Smooth cinematic stage zoom/presence (dolly-in during active conversation)
        val (goalDz, goalDy, goalStageYaw) = if (!enabled) {
            Triple(0f, 0f, 0f)
        } else {
            when (state) {
                AvatarAnimState.IDLE -> Triple(0f, 0f, 0f)
                AvatarAnimState.LISTENING -> Triple(0.26f, -0.05f, 0f)
                AvatarAnimState.SPEAKING -> Triple(0.20f + smoothRms * 0.05f, -0.04f, 0f)
                AvatarAnimState.THINKING -> Triple(-0.08f, 0.01f, 4.5f)
                AvatarAnimState.HAPPY, AvatarAnimState.WAVING, AvatarAnimState.DANCING -> Triple(0.16f, 0.02f, 0f)
                AvatarAnimState.CURIOUS -> Triple(0.18f, -0.03f, 3.5f)
                AvatarAnimState.ALERT, AvatarAnimState.SURPRISED -> Triple(0.12f, 0f, 0f)
            }
        }
        stageDz = damp(stageDz, goalDz, 3.0f, dt)
        stageDy = damp(stageDy, goalDy, 3.0f, dt)
        stageYaw = damp(stageYaw, goalStageYaw, 2.8f, dt)

        // 5. Dynamic 3-Point Stark Lighting synced to AI state + 24kHz voice RMS
        val (tRimR, tRimG, tRimB, baseRimInt, baseFillInt, baseKeyInt) = when (state) {
            AvatarAnimState.IDLE -> LightingTarget(0.15f, 0.92f, 1.00f, 130_000f + sin(t * 1.7f) * 14_000f, 42_000f, 168_000f)
            AvatarAnimState.LISTENING -> LightingTarget(0.10f, 1.00f, 0.65f, 155_000f + smoothRms * 55_000f, 58_000f + smoothRms * 22_000f, 178_000f)
            AvatarAnimState.THINKING -> LightingTarget(0.55f, 0.42f, 1.00f, 165_000f + sin(t * 3.4f) * 28_000f, 62_000f, 162_000f)
            AvatarAnimState.SPEAKING -> LightingTarget(0.30f, 0.95f, 1.00f, 155_000f + smoothRms * 95_000f, 55_000f + smoothRms * 40_000f, 175_000f + smoothRms * 25_000f)
            AvatarAnimState.HAPPY, AvatarAnimState.WAVING -> LightingTarget(1.00f, 0.80f, 0.24f, 175_000f, 64_000f, 185_000f)
            AvatarAnimState.DANCING -> LightingTarget(0.96f, 0.30f, 0.88f, 185_000f + abs(sin(t * 6.2f)) * 35_000f, 68_000f, 182_000f)
            AvatarAnimState.CURIOUS -> LightingTarget(0.20f, 0.85f, 1.00f, 150_000f, 52_000f, 174_000f)
            AvatarAnimState.ALERT, AvatarAnimState.SURPRISED -> LightingTarget(1.00f, 0.22f, 0.18f, 190_000f + abs(sin(t * 8.0f)) * 45_000f, 72_000f, 168_000f)
        }
        rimR = damp(rimR, tRimR, 4.5f, dt)
        rimG = damp(rimG, tRimG, 4.5f, dt)
        rimB = damp(rimB, tRimB, 4.5f, dt)
        rimIntensity = damp(rimIntensity, baseRimInt, 8.0f, dt)
        fillIntensity = damp(fillIntensity, baseFillInt, 8.0f, dt)
        keyIntensity = damp(keyIntensity, baseKeyInt, 6.0f, dt)

        // Subtle orbiting rim light sweep when THINKING, steady hero rim otherwise
        val rimAngle = if (state == AvatarAnimState.THINKING) t * 1.4f else 0.68f + sin(t * 0.45f) * 0.12f
        val rimDirX = cos(rimAngle) * 0.85f
        val rimDirZ = sin(rimAngle) * 0.85f

        // Anatomical split: 65% Head / 35% Neck so rotation looks smooth & natural!
        return LivingMotionFrame(
            head = BoneAngles(
                pitchDeg = headPitch * 0.65f,
                yawDeg = headYaw * 0.65f,
                rollDeg = headRoll * 0.65f
            ),
            neck = BoneAngles(
                pitchDeg = headPitch * 0.35f,
                yawDeg = headYaw * 0.35f,
                rollDeg = headRoll * 0.35f
            ),
            upperSpine = BoneAngles(
                pitchDeg = spinePitch,
                yawDeg = spineYaw,
                rollDeg = 0f
            ),
            jawPitchDeg = jawPitch,
            stagePose = ProceduralPose(
                dy = stageDy,
                dz = stageDz,
                yawDeg = stageYaw
            ),
            lighting = AvatarLightingState(
                keyIntensity = keyIntensity,
                rimR = rimR,
                rimG = rimG,
                rimB = rimB,
                rimIntensity = rimIntensity,
                rimDirX = rimDirX,
                rimDirY = 0.22f,
                rimDirZ = rimDirZ,
                fillR = rimR,
                fillG = rimG,
                fillB = rimB,
                fillIntensity = fillIntensity
            )
        )
    }

    private data class LightingTarget(
        val r: Float,
        val g: Float,
        val b: Float,
        val rimInt: Float,
        val fillInt: Float,
        val keyInt: Float
    )

    companion object {
        private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

        private fun damp(current: Float, target: Float, speed: Float, dt: Float): Float {
            if (dt <= 0f) return current
            val factor = 1f - exp((-speed * dt).toDouble()).toFloat()
            return current + (target - current) * factor.coerceIn(0f, 1f)
        }

        /**
         * Matches skeleton bone names across Mixamo (`mixamorig:Head`, `mixamorigHead`),
         * Blender (`Head`, `Spine.002`), Unity Humanoid (`UpperChest`), and Sketchfab rigs.
         */
        fun discoverBoneRig(entitiesWithNames: Iterable<Pair<Int, String?>>): AvatarBoneRig {
            var head = 0
            var neck = 0
            var spine2 = 0
            var spine1 = 0
            var spine = 0
            var jaw = 0

            for ((entity, rawName) in entitiesWithNames) {
                if (entity == 0 || rawName.isNullOrBlank()) continue
                val n = normalizeBoneName(rawName)
                if (n.isBlank()) continue
                // Skip tip/helper/end/eye bones
                if (n.contains("end") || n.contains("top") || n.contains("nub") || n.contains("eye")) continue

                when {
                    head == 0 && (n == "head" || n.endsWith("_head") || n == "bip01head") -> head = entity
                    neck == 0 && (n == "neck" || n == "neck1" || n.endsWith("_neck") || n == "bip01neck") -> neck = entity
                    spine2 == 0 && (n == "spine2" || n == "upperchest" || n == "chest" || n == "spine02" || n == "spine002") -> spine2 = entity
                    spine1 == 0 && (n == "spine1" || n == "spine01" || n == "spine001") -> spine1 = entity
                    spine == 0 && (n == "spine" || n == "torso") -> spine = entity
                    jaw == 0 && (n == "jaw" || n.endsWith("_jaw")) -> jaw = entity
                }
            }
            val chosenSpine = when {
                spine2 != 0 -> spine2
                spine1 != 0 -> spine1
                else -> spine
            }
            return AvatarBoneRig(
                headEntity = head,
                neckEntity = neck,
                upperSpineEntity = chosenSpine,
                jawEntity = jaw
            )
        }

        internal fun normalizeBoneName(raw: String): String {
            var s = raw.trim().lowercase()
            s = s.substringAfterLast(':')
            s = s.removePrefix("mixamorig_")
            s = s.removePrefix("mixamorig")
            s = s.replace(".", "").replace("-", "_").replace(" ", "")
            return s.trim('_')
        }

        /**
         * Post-multiplies a column-major 4x4 local bone transform by an Euler delta rotation `R_y * R_x * R_z`:
         *   `out = localMat * R_delta`
         * Preserves the bone's local translation (`out[12..14] == localMat[12..14]`) so joints NEVER detach!
         */
        fun postMultiplyLocalRotation(
            localMat: FloatArray,
            pitchDeg: Float,
            yawDeg: Float,
            rollDeg: Float,
            out: FloatArray = FloatArray(16)
        ): FloatArray {
            if (abs(pitchDeg) < 0.01f && abs(yawDeg) < 0.01f && abs(rollDeg) < 0.01f) {
                localMat.copyInto(out, 0, 0, 16)
                return out
            }
            val ry = (yawDeg * PI / 180.0).toFloat()
            val rx = (pitchDeg * PI / 180.0).toFloat()
            val rz = (rollDeg * PI / 180.0).toFloat()

            val cy = cos(ry); val sy = sin(ry)
            val cx = cos(rx); val sx = sin(rx)
            val cz = cos(rz); val sz = sin(rz)

            // Column-major rotation matrix R = R_y * R_x * R_z
            val r00 = cy * cz + sy * sx * sz
            val r10 = cx * sz
            val r20 = -sy * cz + cy * sx * sz

            val r01 = -cy * sz + sy * sx * cz
            val r11 = cx * cz
            val r21 = sy * sz + cy * sx * cz

            val r02 = sy * cx
            val r12 = -sx
            val r22 = cy * cx

            // Copy localMat first in case localMat === out
            val a00 = localMat[0]; val a10 = localMat[1]; val a20 = localMat[2]; val a30 = localMat[3]
            val a01 = localMat[4]; val a11 = localMat[5]; val a21 = localMat[6]; val a31 = localMat[7]
            val a02 = localMat[8]; val a12 = localMat[9]; val a22 = localMat[10]; val a32 = localMat[11]

            // Column 0
            out[0] = a00 * r00 + a01 * r10 + a02 * r20
            out[1] = a10 * r00 + a11 * r10 + a12 * r20
            out[2] = a20 * r00 + a21 * r10 + a22 * r20
            out[3] = a30 * r00 + a31 * r10 + a32 * r20

            // Column 1
            out[4] = a00 * r01 + a01 * r11 + a02 * r21
            out[5] = a10 * r01 + a11 * r11 + a12 * r21
            out[6] = a20 * r01 + a21 * r11 + a22 * r21
            out[7] = a30 * r01 + a31 * r11 + a32 * r21

            // Column 2
            out[8] = a00 * r02 + a01 * r12 + a02 * r22
            out[9] = a10 * r02 + a11 * r12 + a12 * r22
            out[10] = a20 * r02 + a21 * r12 + a22 * r22
            out[11] = a30 * r02 + a31 * r12 + a32 * r22

            // Column 3 (translation preserved untouched!)
            out[12] = localMat[12]
            out[13] = localMat[13]
            out[14] = localMat[14]
            out[15] = localMat[15]
            return out
        }
    }
}

package com.javit.companion.ui.avatar3d

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class AutoFitBasis(
    val scale: Float,
    val pivotX: Float,
    val pivotY: Float,
    val pivotZ: Float,
    val stageX: Float,
    val stageY: Float,
    val stageZ: Float,
    val baseYawDeg: Float
)

data class ProceduralPose(
    val dx: Float = 0f,
    val dy: Float = 0f,
    val dz: Float = 0f,
    val pitchDeg: Float = 0f,
    val yawDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val scalePulse: Float = 1f
)

/**
 * Pure 3D math engine for:
 * 1. Smart Auto-Fit Normalization: fits ANY `.glb` (from 0.9-unit Arcee to 1486-unit Love Death Robot)
 *    to fill BK's portrait Stark HUD stage cleanly and rotates around the model's TRUE bounding-box center!
 * 2. 120Hz Procedural Living Motion: brings even 0-animation static `.glb` robots to life with
 *    Iron Man holographic hover, breathing, listening lean-in, thinking scan, 24kHz voice-reactive
 *    speaking bounce/nod, and happy/waving gesture animations!
 */
object AvatarAutoFit {
    // Matches BK's empirically proven portrait stage framing on phone:
    // BK animated height = 96.14 * 0.0335 = 3.22 units, feet at -1.54, head at +1.68 (centerY = +0.07)
    private const val TARGET_HERO_HEIGHT = 3.22f
    private const val TARGET_MAX_WIDTH = 2.25f
    private const val STAGE_Z = -3.72f
    private const val STAGE_CENTER_Y = 0.06f

    /**
     * Computes hero auto-fit basis from Filament `asset.boundingBox` (`center[3]`, `halfExtent[3]`).
     */
    fun computeBasis(
        center: FloatArray,
        halfExtent: FloatArray,
        isMixamoBk: Boolean,
        tuning: AvatarTuning
    ): AutoFitBasis {
        if (isMixamoBk) {
            val s = 0.0335f * tuning.scaleMultiplier
            return AutoFitBasis(
                scale = s,
                pivotX = 0f,
                pivotY = 0f,
                pivotZ = 0f,
                stageX = 0f,
                stageY = -1.56f * tuning.scaleMultiplier + tuning.yOffset,
                stageZ = STAGE_Z,
                baseYawDeg = tuning.yawDeg
            )
        }

        val hx = halfExtent.getOrElse(0) { 0.5f }.coerceAtLeast(0.0001f)
        val hy = halfExtent.getOrElse(1) { 0.5f }.coerceAtLeast(0.0001f)
        val hz = halfExtent.getOrElse(2) { 0.5f }.coerceAtLeast(0.0001f)
        val widthSpan = (hx * 2f).coerceAtLeast(0.001f)
        val heightSpan = (hy * 2f).coerceAtLeast(maxOf(widthSpan, hz * 2f) * 0.45f)

        val scaleByHeight = TARGET_HERO_HEIGHT / heightSpan
        val scaleByWidth = TARGET_MAX_WIDTH / widthSpan
        val fitScale = minOf(scaleByHeight, scaleByWidth) * tuning.scaleMultiplier

        return AutoFitBasis(
            scale = fitScale,
            pivotX = center.getOrElse(0) { 0f },
            pivotY = center.getOrElse(1) { 0f },
            pivotZ = center.getOrElse(2) { 0f },
            stageX = 0f,
            stageY = STAGE_CENTER_Y + tuning.yOffset,
            stageZ = STAGE_Z,
            baseYawDeg = tuning.yawDeg
        )
    }

    fun computeProceduralPose(
        state: AvatarAnimState,
        timeSec: Float,
        voiceRms: Float,
        intensity: Float = 1.0f
    ): ProceduralPose {
        if (intensity <= 0.01f) return ProceduralPose()
        val rms = voiceRms.coerceIn(0f, 1f)
        val raw = when (state) {
            AvatarAnimState.IDLE -> ProceduralPose(
                dy = sin(timeSec * 1.9f) * 0.048f,
                yawDeg = sin(timeSec * 0.75f) * 8.5f,
                rollDeg = sin(timeSec * 1.1f) * 1.6f,
                scalePulse = 1f + sin(timeSec * 1.9f) * 0.008f
            )
            AvatarAnimState.LISTENING -> ProceduralPose(
                dy = sin(timeSec * 2.8f) * 0.035f + rms * 0.03f,
                dz = 0.14f,
                pitchDeg = 5.5f + rms * 4.0f,
                yawDeg = sin(timeSec * 1.5f) * 5.0f,
                rollDeg = 3.5f * sin(timeSec * 1.8f),
                scalePulse = 1f + rms * 0.018f
            )
            AvatarAnimState.THINKING -> ProceduralPose(
                dy = 0.08f + sin(timeSec * 2.2f) * 0.055f,
                pitchDeg = -4.0f + sin(timeSec * 1.4f) * 2.5f,
                yawDeg = sin(timeSec * 1.15f) * 20.0f,
                rollDeg = cos(timeSec * 1.15f) * 3.2f,
                scalePulse = 1f
            )
            AvatarAnimState.SPEAKING -> {
                val talkEnergy = 0.28f + rms * 0.72f
                ProceduralPose(
                    dy = 0.03f + kotlin.math.abs(sin(timeSec * 7.2f)) * 0.075f * talkEnergy,
                    dz = 0.06f * talkEnergy,
                    pitchDeg = sin(timeSec * 6.0f) * 6.5f * talkEnergy,
                    yawDeg = sin(timeSec * 2.4f) * 11.0f,
                    rollDeg = sin(timeSec * 3.8f) * 3.2f * talkEnergy,
                    scalePulse = 1f + 0.028f * rms
                )
            }
            AvatarAnimState.HAPPY, AvatarAnimState.WAVING, AvatarAnimState.DANCING -> ProceduralPose(
                dy = kotlin.math.abs(sin(timeSec * 6.5f)) * 0.13f,
                pitchDeg = sin(timeSec * 6.5f) * 5.0f,
                yawDeg = sin(timeSec * 3.6f) * 24.0f,
                rollDeg = sin(timeSec * 6.5f) * 6.5f,
                scalePulse = 1f + kotlin.math.abs(sin(timeSec * 6.5f)) * 0.025f
            )
            AvatarAnimState.CURIOUS -> ProceduralPose(
                dy = sin(timeSec * 2.4f) * 0.04f,
                dz = 0.10f,
                pitchDeg = 4.0f,
                yawDeg = 12.0f + sin(timeSec * 1.2f) * 5.0f,
                rollDeg = 8.5f,
                scalePulse = 1f
            )
            AvatarAnimState.ALERT, AvatarAnimState.SURPRISED -> ProceduralPose(
                dx = sin(timeSec * 22.0f) * 0.035f,
                dy = 0.07f + sin(timeSec * 12.0f) * 0.04f,
                pitchDeg = -5.5f,
                yawDeg = sin(timeSec * 14.0f) * 6.0f,
                scalePulse = 1.03f
            )
        }
        return ProceduralPose(
            dx = raw.dx * intensity,
            dy = raw.dy * intensity,
            dz = raw.dz * intensity,
            pitchDeg = raw.pitchDeg * intensity,
            yawDeg = raw.yawDeg * intensity,
            rollDeg = raw.rollDeg * intensity,
            scalePulse = 1f + (raw.scalePulse - 1f) * intensity
        )
    }

    /**
     * Composes a column-major 4x4 matrix rotating cleanly around the model's own bounding-box pivot:
     *   M = T(stage + pose) * R_y(yaw) * R_x(pitch) * R_z(roll) * S(scale) * T(-pivot)
     */
    fun composeModelMatrix(
        basis: AutoFitBasis,
        pose: ProceduralPose,
        out: FloatArray = FloatArray(16)
    ): FloatArray {
        val s = basis.scale * pose.scalePulse
        val ry = ((basis.baseYawDeg + pose.yawDeg) * PI / 180.0).toFloat()
        val rx = (pose.pitchDeg * PI / 180.0).toFloat()
        val rz = (pose.rollDeg * PI / 180.0).toFloat()

        val cy = cos(ry); val sy = sin(ry)
        val cx = cos(rx); val sx = sin(rx)
        val cz = cos(rz); val sz = sin(rz)

        val r00 = (cy * cz + sy * sx * sz) * s
        val r01 = (-cy * sz + sy * sx * cz) * s
        val r02 = (sy * cx) * s

        val r10 = (cx * sz) * s
        val r11 = (cx * cz) * s
        val r12 = (-sx) * s

        val r20 = (-sy * cz + cy * sx * sz) * s
        val r21 = (sy * sz + cy * sx * cz) * s
        val r22 = (cy * cx) * s

        // Column 0
        out[0] = r00; out[1] = r10; out[2] = r20; out[3] = 0f
        // Column 1
        out[4] = r01; out[5] = r11; out[6] = r21; out[7] = 0f
        // Column 2
        out[8] = r02; out[9] = r12; out[10] = r22; out[11] = 0f
        // Column 3: stage + pose - (R*S) * pivot
        out[12] = basis.stageX + pose.dx - (r00 * basis.pivotX + r01 * basis.pivotY + r02 * basis.pivotZ)
        out[13] = basis.stageY + pose.dy - (r10 * basis.pivotX + r11 * basis.pivotY + r12 * basis.pivotZ)
        out[14] = basis.stageZ + pose.dz - (r20 * basis.pivotX + r21 * basis.pivotY + r22 * basis.pivotZ)
        out[15] = 1f
        return out
    }
}

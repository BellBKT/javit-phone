package com.javit.companion.core.hardware

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * Pure state machine for C6-a hand-wave detection:
 * A valid wave = object comes near -> leaves within 80..950 ms (cooldown 1200 ms).
 * Resting the phone face-down or in a pocket stays near > 950 ms and is safely ignored!
 */
class ProximityWaveDetector(
    private val minNearMs: Long = 60L,
    private val maxNearMs: Long = 950L,
    private val cooldownMs: Long = 1200L
) {
    private var nearSinceMs: Long = 0L
    private var lastWaveMs: Long = 0L

    fun onReading(isNear: Boolean, nowMs: Long): Boolean {
        if (isNear) {
            if (nearSinceMs == 0L) nearSinceMs = nowMs
            return false
        }
        val start = nearSinceMs
        nearSinceMs = 0L
        if (start == 0L) return false
        val dur = nowMs - start
        if (dur in minNearMs..maxNearMs && nowMs - lastWaveMs >= cooldownMs) {
            lastWaveMs = nowMs
            return true
        }
        return false
    }

    fun reset() {
        nearSinceMs = 0L
    }
}

/**
 * C6-a: Android Proximity Sensor listener so waving a hand over Xiaomi 11T Pro's top bezel
 * instantly wakes/toggles Gemini 4 Live or mutes BK without touching the screen.
 */
class BkProximitySensor(
    context: Context,
    private val onWave: () -> Unit
) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val proximity = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    private val detector = ProximityWaveDetector()
    private var registered = false

    fun isAvailable(): Boolean = proximity != null

    fun setEnabled(enabled: Boolean) {
        val sm = sensorManager ?: return
        val s = proximity ?: return
        if (enabled && !registered) {
            detector.reset()
            registered = sm.registerListener(this, s, SensorManager.SENSOR_DELAY_UI)
        } else if (!enabled && registered) {
            sm.unregisterListener(this)
            registered = false
            detector.reset()
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val maxR = proximity?.maximumRange ?: 5f
        val isNear = event.values.isNotEmpty() && event.values[0] < (maxR * 0.5f).coerceAtLeast(1f)
        if (detector.onReading(isNear, System.currentTimeMillis())) {
            onWave()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

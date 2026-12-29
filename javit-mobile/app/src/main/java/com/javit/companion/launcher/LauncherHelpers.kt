package com.javit.companion.launcher

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import java.io.File
import kotlin.math.roundToInt

data class PhoneTelemetry(
    val batteryPct: Int,
    val charging: Boolean,
    val freeRamGb: Float,
    val totalRamGb: Float,
    val wifiPct: Int,
    val wifiConnected: Boolean,
    val cpuPct: Int = 0,
    val gpuPct: Int = 0,
    val tempC: Float = 0f
)

data class HardwareVitals(
    val cpuPct: Int,
    val gpuPct: Int,
    val tempC: Float
)

private object HardwareVitalsSampler {
    @Volatile private var lastCpuTimeMs: Long = -1L
    @Volatile private var lastWallTimeMs: Long = -1L

    fun sample(context: Context, godotGpuLoadPct: Int): HardwareVitals {
        val tempC = readDeviceTempC(context)
        val cpuPct = readCpuLoadPct()
        val gpuPct = readGpuLoadPct(context, godotGpuLoadPct, cpuPct)
        return HardwareVitals(cpuPct = cpuPct, gpuPct = gpuPct, tempC = tempC)
    }

    private fun readDeviceTempC(context: Context): Float {
        // 1. Battery temperature via sticky ACTION_BATTERY_CHANGED (100% readable on all Android / HyperOS phones, tenths of °C)
        try {
            val intent = context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val raw = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            if (raw in 50..950) return raw / 10f
        } catch (_: Exception) {}

        // 2. Fallback: first readable thermal_zone temp
        for (i in 0..4) {
            try {
                val txt = File("/sys/class/thermal/thermal_zone$i/temp").readText().trim()
                val v = txt.toFloatOrNull() ?: continue
                val c = if (v > 200f) v / 1000f else v
                if (c in 15f..95f) return c
            } catch (_: Exception) {}
        }
        return 0f
    }

    private fun readCpuLoadPct(): Int {
        // 1. Live multi-core CPU clock scaling percentage (world-readable on Qualcomm/Snapdragon Android 14+)
        var freqPctSum = 0f
        var freqCores = 0
        for (core in 0..7) {
            try {
                val cur = File("/sys/devices/system/cpu/cpu$core/cpufreq/scaling_cur_freq").readText().trim().toLongOrNull() ?: continue
                val max = File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq").readText().trim().toLongOrNull() ?: continue
                if (max > 0L && cur >= 0L) {
                    freqPctSum += (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f) * 100f
                    freqCores++
                }
            } catch (_: Exception) {}
        }
        val freqPct = if (freqCores > 0) (freqPctSum / freqCores).roundToInt() else -1

        // 2. Process CPU utilization delta (always readable on every Android device)
        val procCpuMs = Process.getElapsedCpuTime()
        val wallMs = SystemClock.elapsedRealtime()
        var procPct = -1
        if (lastCpuTimeMs >= 0L && wallMs > lastWallTimeMs) {
            val dCpu = (procCpuMs - lastCpuTimeMs).coerceAtLeast(0L)
            val dWall = (wallMs - lastWallTimeMs).coerceAtLeast(1L)
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            // Scale to 0..100% of total SoC capacity (and reflect active workload smoothly)
            procPct = ((dCpu * 100f) / (dWall * cores)).roundToInt().coerceIn(0, 100)
        }
        lastCpuTimeMs = procCpuMs
        lastWallTimeMs = wallMs

        return when {
            freqPct >= 0 && procPct >= 0 -> ((freqPct * 0.65f) + (procPct * 0.35f)).roundToInt().coerceIn(1, 100)
            freqPct >= 0 -> freqPct.coerceIn(1, 100)
            procPct >= 0 -> procPct.coerceIn(1, 100)
            else -> 0
        }
    }

    @Volatile
    private var kgslBlocked = false

    private fun readGpuLoadPct(context: Context, godotGpuLoadPct: Int, cpuFallback: Int): Int {
        // 1. Direct Qualcomm Adreno KGSL busy percentage (cached once if SELinux denies access to avoid logcat spam!)
        if (!kgslBlocked) {
            try {
                val raw = File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage").readText().trim()
                val num = raw.replace("%", "").trim().toIntOrNull()
                if (num != null && num in 0..100) return num
                kgslBlocked = true
            } catch (_: Exception) {
                kgslBlocked = true
            }
        }

        // 2. Real-time Godot 4.4 render budget utilization telemetry reported by BkGodotBridge!
        if (godotGpuLoadPct in 0..100) return godotGpuLoadPct

        // 3. Android 11+ PowerManager thermal headroom estimate fallback
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                val headroom = pm?.getThermalHeadroom(10) ?: Float.NaN
                if (!headroom.isNaN() && headroom >= 0f) {
                    return (headroom * 100f).roundToInt().coerceIn(5, 100)
                }
            } catch (_: Exception) {}
        }
        return (cpuFallback * 0.7f).roundToInt().coerceIn(0, 100)
    }
}

/** Samples live CPU%, GPU%, and device temperature (°C) on Dispatchers.IO for the bottom-left HUD gauges. */
fun readHardwareVitals(context: Context, godotGpuLoadPct: Int = -1): HardwareVitals =
    HardwareVitalsSampler.sample(context, godotGpuLoadPct)

/** Checks whether BK (`com.javit.companion`) is currently set as the phone's default Home Launcher. */
fun isDefaultHomeLauncher(context: Context): Boolean {
    return try {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        resolved?.activityInfo?.packageName == context.packageName
    } catch (_: Exception) {
        false
    }
}

/** Opens Android's Default Home App chooser so the user can make BK the real system launcher in 1 tap. */
fun openHomeLauncherSettings(context: Context) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {}
    }
}

/**
 * Reads real hardware telemetry from the phone for the Iron Man J.A.R.V.I.S. HUD gauges.
 * Uses ConnectivityManager NetworkCapabilities for Wi-Fi detection so Android 10–15 / HyperOS
 * reports live Wi-Fi status & RSSI without requiring ACCESS_FINE_LOCATION permission.
 */
fun readPhoneTelemetry(context: Context): PhoneTelemetry {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    val batteryPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: 100
    val status = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS) ?: -1
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)
    val gb = 1024f * 1024f * 1024f
    val totalGb = (memInfo.totalMem / gb).coerceAtLeast(1f)
    val freeGb = (memInfo.availMem / gb).coerceIn(0f, totalGb)

    var wifiPct = -1
    var wifiConnected = false
    try {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNet = cm?.activeNetwork
        val caps = if (activeNet != null) cm.getNetworkCapabilities(activeNet) else null
        if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            wifiConnected = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val sig = caps.signalStrength
                if (sig != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && sig > -120 && sig < 0) {
                    wifiPct = rssiToPercent(sig)
                }
            }
        }
        // Fallback RSSI read via WifiManager (often returns valid RSSI even when networkId == -1 on Android 12+)
        if (wifiPct < 0) {
            @Suppress("DEPRECATION")
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val info = wm?.connectionInfo
            if (info != null && info.rssi > -120 && info.rssi < 0) {
                if (wifiConnected || info.networkId != -1) {
                    wifiConnected = true
                    wifiPct = rssiToPercent(info.rssi)
                }
            }
        }
    } catch (_: Exception) {}

    return PhoneTelemetry(
        batteryPct = batteryPct,
        charging = charging,
        freeRamGb = freeGb,
        totalRamGb = totalGb,
        wifiPct = wifiPct,
        wifiConnected = wifiConnected
    )
}

/** Opens Xiaomi HyperOS/MIUI Other Permissions (Show on Lock Screen & Background Pop-ups) or App Info. */
fun openLockScreenWakePermissions(context: Context) {
    try {
        val miui = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
            putExtra("extra_pkgname", context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(miui)
    } catch (_: Exception) {
        try {
            val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(details)
        } catch (_: Exception) {}
    }
}

fun openWifiSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
}

fun openBatterySettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        openLockScreenWakePermissions(context)
    }
}

private fun rssiToPercent(rssi: Int): Int =
    (((rssi + 100) * 100) / 50).coerceIn(5, 100)

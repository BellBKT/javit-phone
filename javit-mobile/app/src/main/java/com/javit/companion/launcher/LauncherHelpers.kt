package com.javit.companion.launcher

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings

data class PhoneTelemetry(
    val batteryPct: Int,
    val charging: Boolean,
    val freeRamGb: Float,
    val totalRamGb: Float,
    val wifiPct: Int,
    val wifiConnected: Boolean
)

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

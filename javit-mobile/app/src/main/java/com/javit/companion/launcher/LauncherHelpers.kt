package com.javit.companion.launcher

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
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

/** Reads real hardware telemetry from the Xiaomi 11T Pro for the Iron Man J.A.R.V.I.S. HUD gauges. */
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

    var wifiPct = 0
    var wifiConnected = false
    try {
        @Suppress("DEPRECATION")
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val info = wm?.connectionInfo
        if (info != null && info.networkId != -1 && info.rssi > -120) {
            wifiConnected = true
            wifiPct = WifiManager.calculateSignalLevel(info.rssi, 100).coerceIn(0, 100)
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

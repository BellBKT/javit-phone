package com.javit.companion.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.Locale

data class GpsFix(
    val lat: Double,
    val lon: Double,
    val labelTh: String,
    val updatedMs: Long
)

/**
 * Uses the Xiaomi 11T Pro's real GPS / Network Location + Android Geocoder
 * so live weather & Home HUD automatically reflect where the user actually is.
 */
class BkLocationProvider(private val context: Context) {
    @Volatile private var cached: GpsFix? = null

    fun hasPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    /** Blocking; call off the main thread. Returns cached fix if fresh (< 10 min). */
    @SuppressLint("MissingPermission")
    fun resolveCurrentFix(): GpsFix? {
        if (!hasPermission()) return null
        val now = System.currentTimeMillis()
        cached?.takeIf { now - it.updatedMs < 10 * 60_000L }?.let { return it }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return cached
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }

        var best: Location? = null
        for (p in providers) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time || (loc.accuracy < best.accuracy && now - loc.time < 30 * 60_000L)) {
                best = loc
            }
        }
        val loc = best ?: return cached
        val label = reverseGeocodeThai(loc.latitude, loc.longitude) ?: "ตำแหน่ง GPS ปัจจุบัน"
        val fix = GpsFix(loc.latitude, loc.longitude, label, now)
        cached = fix
        return fix
    }

    @Suppress("DEPRECATION")
    private fun reverseGeocodeThai(lat: Double, lon: Double): String? = runCatching {
        if (!Geocoder.isPresent()) return@runCatching null
        val geocoder = Geocoder(context, Locale("th", "TH"))
        val list = geocoder.getFromLocation(lat, lon, 1) ?: return@runCatching null
        val addr = list.firstOrNull() ?: return@runCatching null
        val sub = addr.subLocality?.trim().orEmpty()
        val loc = addr.locality?.trim().orEmpty()
        val admin = addr.adminArea?.trim().orEmpty()
        listOf(sub, loc, admin)
            .filter { it.isNotEmpty() }
            .distinct()
            .take(2)
            .joinToString(" ")
            .ifEmpty { null }
    }.getOrNull()
}

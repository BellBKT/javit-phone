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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class GpsFix(
    val lat: Double,
    val lon: Double,
    val labelTh: String,
    val updatedMs: Long
)

/**
 * Uses the Xiaomi 11T Pro's real GPS / Fused / Network Location + Thai Geocoder
 * so live weather & Home HUD automatically show the user's real tambon/amphoe/province.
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

    fun clearCache() {
        cached = null
    }

    /** Blocking; call off the main thread. Returns cached fix if fresh (< 10 min) unless forceRefresh=true. */
    @SuppressLint("MissingPermission")
    fun resolveCurrentFix(forceRefresh: Boolean = false): GpsFix? {
        if (!hasPermission()) return null
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            cached?.takeIf { now - it.updatedMs < 10 * 60_000L }?.let { return it }
        }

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

        // If no last-known fix yet, actively ask Android 11+ for one fresh location fix (up to 4s)
        if (best == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val activeProvider = providers.firstOrNull { p ->
                runCatching { lm.isProviderEnabled(p) }.getOrDefault(false)
            }
            if (activeProvider != null) {
                val latch = CountDownLatch(1)
                val ref = AtomicReference<Location?>(null)
                runCatching {
                    lm.getCurrentLocation(activeProvider, null, context.mainExecutor) { loc ->
                        ref.set(loc)
                        latch.countDown()
                    }
                    latch.await(4, TimeUnit.SECONDS)
                }
                best = ref.get()
            }
        }

        val loc = best ?: return cached
        val label = reverseGeocodeThai(loc.latitude, loc.longitude)
            ?: String.format(Locale.US, "GPS %.3f, %.3f", loc.latitude, loc.longitude)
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
        val subAdmin = addr.subAdminArea?.trim().orEmpty()
        val loc = addr.locality?.trim().orEmpty()
        val admin = addr.adminArea?.trim().orEmpty()
        listOf(sub, subAdmin, loc, admin)
            .filter { it.isNotEmpty() }
            .distinct()
            .take(3)
            .joinToString(" ")
            .ifEmpty { null }
    }.getOrNull()
}

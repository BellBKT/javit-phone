package com.javit.companion.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.javit.companion.MainActivity
import com.javit.companion.R
import com.javit.companion.core.satellite.SatelliteHub

/**
 * Foreground Service ประเภท microphone เพื่อคงการเชื่อมต่อ Wi-Fi และไมค์ระยะไกลไว้
 * แม้ผู้ใช้จะพับแอปลงหรือล็อกหน้าจอมือถือ พร้อมปลุกจอดับบน Android 10–15 / HyperOS
 * ด้วย Full-Screen Intent Notification + WakeLock
 */
class JavitBackgroundService : Service() {
    companion object {
        private const val CHANNEL_ID = "javit_wake_channel"
        private const val WAKE_POPUP_CHANNEL_ID = "bk_voice_wake_popup"
        private const val NOTIF_ID = 47820
        private const val WAKE_POPUP_NOTIF_ID = 47821
        const val EXTRA_VOICE_WAKE = "bk_voice_wake"

        fun start(context: Context) {
            val intent = Intent(context, JavitBackgroundService::class.java)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Throwable) {}
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, JavitBackgroundService::class.java))
            } catch (_: Throwable) {}
        }

        private fun ensureWakePopupChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(WAKE_POPUP_CHANNEL_ID) == null) {
                    val ch = NotificationChannel(
                        WAKE_POPUP_CHANNEL_ID,
                        "BK ปลุกหน้าจอด้วยเสียง",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "ปลุกหน้าจอมือถือขึ้นมาเมื่อเรียก BK ขณะจอดับ"
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                        setSound(null, null)
                        enableVibration(false)
                    }
                    nm.createNotificationChannel(ch)
                }
            }
        }

        /** ปลุกหน้าจอมือถือและเด้งเปิดหน้าแรกของแอป BK ขึ้นมาเหนือหน้าจอล็อก (รองรับ Android 14 / HyperOS) */
        @Suppress("DEPRECATION")
        fun wakeScreenAndOpenApp(context: Context) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val screenWasOff = pm?.isInteractive == false

            try {
                val screenLock = pm?.newWakeLock(
                    PowerManager.FULL_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "bk:wake_screen"
                )
                screenLock?.acquire(8000L)
            } catch (_: Throwable) {}

            val openIntent = Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_VOICE_WAKE, true)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            }

            if (screenWasOff) {
                // Official Android 10-15 sanctioned full-screen wake over lock screen
                try {
                    ensureWakePopupChannel(context)
                    val fullScreenPi = PendingIntent.getActivity(
                        context,
                        WAKE_POPUP_NOTIF_ID,
                        openIntent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    val wakeNotif = NotificationCompat.Builder(context, WAKE_POPUP_CHANNEL_ID)
                        .setSmallIcon(R.mipmap.ic_launcher)
                        .setContentTitle("BK กำลังรับคำสั่งเสียง")
                        .setContentText("แตะเพื่อเปิด BK")
                        .setPriority(NotificationCompat.PRIORITY_MAX)
                        .setCategory(NotificationCompat.CATEGORY_CALL)
                        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                        .setFullScreenIntent(fullScreenPi, true)
                        .setAutoCancel(true)
                        .setSilent(true)
                        .setTimeoutAfter(4000L)
                        .build()
                    val nm = context.getSystemService(NotificationManager::class.java)
                    nm?.notify(WAKE_POPUP_NOTIF_ID, wakeNotif)
                } catch (_: Throwable) {}
            }

            try {
                context.startActivity(openIntent)
            } catch (_: Throwable) {}
        }
    }

    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private fun acquireConnectivityLocks() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (cpuWakeLock == null) {
                cpuWakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bk:bg_wake")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (cpuWakeLock?.isHeld != true) cpuWakeLock?.acquire()
        } catch (_: Throwable) {}

        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wifiLock == null && wm != null) {
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "bk:sat_wifi")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld != true) wifiLock?.acquire()

            if (multicastLock == null && wm != null) {
                multicastLock = wm.createMulticastLock("bk:sat_multicast")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld != true) multicastLock?.acquire()
        } catch (_: Throwable) {}
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        ensureWakePopupChannel(this)
        val notif = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Throwable) {
            startForeground(NOTIF_ID, notif)
        }

        acquireConnectivityLocks()
        SatelliteHub.shared.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        acquireConnectivityLocks()
        SatelliteHub.shared.start()
        return START_STICKY
    }

    override fun onDestroy() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Throwable) {}
        multicastLock = null
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Throwable) {}
        wifiLock = null
        try {
            if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release()
        } catch (_: Throwable) {}
        cpuWakeLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                "BK ไมค์รับเสียงเบื้องหลัง",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "คงการเชื่อมต่อและฟังเสียงระยะไกลแบบเงียบแม้พับแอปหรือล็อกจอ"
                setSound(null, null)
            }
            nm?.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("BK กำลังฟังระยะไกล (เงียบ)")
            .setContentText("พร้อมรับเสียงพูดและปลุกหน้าจอเมื่อคุณพูดกับ BK")
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }
}

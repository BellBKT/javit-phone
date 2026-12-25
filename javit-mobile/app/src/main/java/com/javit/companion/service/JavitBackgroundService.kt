package com.javit.companion.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.javit.companion.MainActivity
import com.javit.companion.R

/**
 * Foreground Service ประเภท microphone เพื่อคงการเชื่อมต่อ Wi-Fi และไมค์คำปลุกไว้
 * แม้ผู้ใช้จะพับแอปลงหรือล็อคหน้าจอมือถือ (และช่วยปลุกหน้าจอเด้งเปิดหน้าแรกเมื่อได้ยินคำปลุก!)
 */
class JavitBackgroundService : Service() {
    companion object {
        private const val CHANNEL_ID = "javit_wake_channel"
        private const val NOTIF_ID = 47820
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

        /** ปลุกหน้าจอมือถือและเด้งเปิดหน้าแรกของแอป BK ขึ้นมาเหนือหน้าจอล็อค */
        @Suppress("DEPRECATION")
        fun wakeScreenAndOpenApp(context: Context) {
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                val screenLock = pm?.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "bk:wake_screen"
                )
                screenLock?.acquire(6000L)
            } catch (_: Throwable) {}

            try {
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    putExtra(EXTRA_VOICE_WAKE, true)
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    )
                }
                context.startActivity(openIntent)
            } catch (_: Throwable) {}
        }
    }

    private var cpuWakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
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

        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            cpuWakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "javit:bg_wake")
            cpuWakeLock?.acquire(4 * 60 * 60 * 1000L) // สูงสุด 4 ชม. ต่อครั้งเพื่อประหยัดแบต
        } catch (_: Throwable) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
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
                "JAVIT คำปลุกเบื้องหลัง",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "คงการเชื่อมต่อและฟังคำปลุก จาวิส / Jarvis เมื่อพับแอปหรือล็อคจอ"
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
            .setContentTitle("BK กำลังฟังอัตโนมัติ (เงียบ)")
            .setContentText("พร้อมรับเสียงพูดและปลุกหน้าจอเมื่อคุณพูดกับ BK")
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }
}

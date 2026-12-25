package com.javit.companion.service

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.javit.companion.MainActivity
import com.javit.companion.R
import com.javit.companion.core.tasks.BkTaskItem

/**
 * Fires timed BK reminders via Android AlarmManager (works even when screen is off).
 */
class BkReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "ถึงเวลาที่ตั้งเตือนไว้แล้ว" }
        val id = intent.getStringExtra(EXTRA_ID).orEmpty()
        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(JavitBackgroundService.EXTRA_VOICE_WAKE, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            context,
            id.hashCode(),
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("⏰ BK แจ้งเตือน")
            .setContentText(title)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .build()
        val nm = context.getSystemService(NotificationManager::class.java)
        nm?.notify(id.hashCode(), notif)
        JavitBackgroundService.wakeScreenAndOpenApp(context)
    }

    companion object {
        private const val CHANNEL_ID = "bk_reminders_channel"
        private const val EXTRA_TITLE = "bk_rem_title"
        private const val EXTRA_ID = "bk_rem_id"

        fun schedule(context: Context, item: BkTaskItem) {
            if (item.dueAtMs <= System.currentTimeMillis()) return
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, BkReminderReceiver::class.java).apply {
                putExtra(EXTRA_TITLE, item.title)
                putExtra(EXTRA_ID, item.id)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                item.id.hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.dueAtMs, pi)
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.dueAtMs, pi)
                }
            } catch (_: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.dueAtMs, pi)
            }
        }

        fun cancel(context: Context, taskId: String) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, BkReminderReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context,
                taskId.hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            ) ?: return
            am.cancel(pi)
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    nm.createNotificationChannel(
                        NotificationChannel(CHANNEL_ID, "BK การแจ้งเตือนและตั้งเวลา", NotificationManager.IMPORTANCE_HIGH)
                    )
                }
            }
        }
    }
}

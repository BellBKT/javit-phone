package com.javit.companion.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.javit.companion.core.routines.BkRoutine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.Calendar

/**
 * D3: Fires daily Smart Home Routines via Android AlarmManager (reschedules automatically for next day).
 */
class BkRoutineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ROUTINE_ID).orEmpty()
        val hour = intent.getIntExtra(EXTRA_HOUR, -1)
        val minute = intent.getIntExtra(EXTRA_MINUTE, 0)
        if (id.isNotEmpty()) {
            _triggers.tryEmit(id)
            // Reschedule for tomorrow at the exact same time
            if (hour in 0..23) {
                scheduleDaily(context, id, hour, minute)
            }
        }
    }

    companion object {
        private const val EXTRA_ROUTINE_ID = "bk_routine_id"
        private const val EXTRA_HOUR = "bk_routine_hour"
        private const val EXTRA_MINUTE = "bk_routine_min"

        private val _triggers = MutableSharedFlow<String>(extraBufferCapacity = 8)
        val triggers = _triggers.asSharedFlow()

        fun schedule(context: Context, routine: BkRoutine) {
            if (!routine.scheduleEnabled || routine.scheduleHour !in 0..23) {
                cancel(context, routine.id)
                return
            }
            scheduleDaily(context, routine.id, routine.scheduleHour, routine.scheduleMinute)
        }

        private fun scheduleDaily(context: Context, id: String, hour: Int, minute: Int) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis() + 5_000L) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
            val intent = Intent(context, BkRoutineReceiver::class.java).apply {
                putExtra(EXTRA_ROUTINE_ID, id)
                putExtra(EXTRA_HOUR, hour)
                putExtra(EXTRA_MINUTE, minute)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                ("routine_$id").hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                }
            } catch (_: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
            }
        }

        fun cancel(context: Context, routineId: String) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, BkRoutineReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context,
                ("routine_$routineId").hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            ) ?: return
            am.cancel(pi)
        }
    }
}

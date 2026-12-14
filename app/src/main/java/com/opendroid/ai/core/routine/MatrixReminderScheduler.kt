package com.opendroid.ai.core.routine

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Schedules persistent local reminders via AlarmManager so reminders created by Matrix
 * fire notifications even when Google Calendar write permission is unavailable.
 */
object MatrixReminderScheduler {
    private const val TAG = "MatrixReminderScheduler"
    const val CHANNEL_ID = "matrix_reminders_channel"
    const val EXTRA_TITLE = "reminder_title"
    const val EXTRA_BODY = "reminder_body"

    fun scheduleReminder(
        context: Context,
        title: String,
        triggerAtMillis: Long,
        repeatIntervalMillis: Long? = null
    ): Boolean {
        return try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
            val intent = Intent(context, MatrixReminderReceiver::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_BODY, "Matrix reminder: $title")
            }
            val requestCode = (title.hashCode() xor (triggerAtMillis and 0xFFFF).toInt())
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val safeTime = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 5_000L)
            if (repeatIntervalMillis != null && repeatIntervalMillis > 0L) {
                alarmManager.setRepeating(
                    AlarmManager.RTC_WAKEUP,
                    safeTime,
                    repeatIntervalMillis,
                    pendingIntent
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTime, pendingIntent)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTime, pendingIntent)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to schedule local reminder: ${e.message}")
            false
        }
    }
}

class MatrixReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(MatrixReminderScheduler.EXTRA_TITLE) ?: "Reminder"
        val body = intent.getStringExtra(MatrixReminderScheduler.EXTRA_BODY) ?: title
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                MatrixReminderScheduler.CHANNEL_ID,
                "Matrix Reminders",
                NotificationManager.IMPORTANCE_HIGH
            )
            manager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(context, MatrixReminderScheduler.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        runCatching {
            manager.notify((System.currentTimeMillis() and 0x7FFFFFFF).toInt(), notification)
        }
    }
}

package com.bondhu.assistant.reminders

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.bondhu.assistant.BondhuApp
import com.bondhu.assistant.MainActivity
import com.bondhu.assistant.R
import com.bondhu.assistant.data.AppLogsStore

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(ReminderScheduler.EXTRA_REMINDER_ID) ?: return
        val title = intent.getStringExtra(ReminderScheduler.EXTRA_REMINDER_TITLE) ?: "Daily Reminder"
        val category = intent.getStringExtra(ReminderScheduler.EXTRA_REMINDER_CATEGORY) ?: "MEDICINE"

        val logs = AppLogsStore(context)
        logs.logActivity("Reminder rang: $title", "REMINDER")

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            id.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val emoji = when (category) {
            "MEDICINE" -> "💊"
            "APPOINTMENT" -> "🩺"
            else -> "⏰"
        }

        val notif = NotificationCompat.Builder(context, BondhuApp.CHANNEL_REMINDERS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("$emoji Bondhu Reminder")
            .setContentText(title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(title))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(id.hashCode(), notif)

        // Reschedule for tomorrow if daily
        val item = logs.loadReminders().firstOrNull { it.id == id }
        if (item != null && item.repeatDaily && item.enabled) {
            ReminderScheduler.schedule(context, item)
        }
    }
}

package com.bondhu.assistant.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bondhu.assistant.data.AppLogsStore

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val reminders = AppLogsStore(context).loadReminders()
            reminders.filter { it.enabled }.forEach { ReminderScheduler.schedule(context, it) }
        }
    }
}

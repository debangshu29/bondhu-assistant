package com.bondhu.assistant

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.bondhu.assistant.core.BondhuEngine

class BondhuApp : Application() {
    lateinit var engine: BondhuEngine
        private set

    override fun onCreate() {
        super.onCreate()
        createChannels()
        engine = BondhuEngine(this)
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val assistantChannel = NotificationChannel(
                CHANNEL_ASSISTANT,
                getString(R.string.channel_assistant),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the cute floating Bondhu character ready on screen."
            }
            val reminderChannel = NotificationChannel(
                CHANNEL_REMINDERS,
                getString(R.string.channel_reminders),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Medicine, appointment, and daily family reminders."
                enableVibration(true)
            }
            nm.createNotificationChannel(assistantChannel)
            nm.createNotificationChannel(reminderChannel)
        }
    }

    companion object {
        const val CHANNEL_ASSISTANT = "bondhu_assistant_channel"
        const val CHANNEL_REMINDERS = "bondhu_reminders_channel"
    }
}

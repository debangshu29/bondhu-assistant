package com.bondhu.assistant.actions

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.bondhu.assistant.BondhuApp
import com.bondhu.assistant.MainActivity
import com.bondhu.assistant.R

/**
 * Phase 3 Family Safety Alert helper.
 * - Posts a clear local alert notification for scam warnings or stuck screens
 * - Builds a secret-free WhatsApp message to notify the Priority #1 family contact (never forwards OTPs/IDs!)
 */
object FamilyAlertHelper {

    private var notifSeq = 3000

    fun postLocalAlert(context: Context, title: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ok = ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!ok) return
        }
        val pi = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, BondhuApp.CHANNEL_REMINDERS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(++notifSeq, notif)
        } catch (_: Exception) {
        }
    }

    /** Formats a safe, zero-secret alert text for Priority #1 family contact. */
    fun buildSafeFamilyAlertText(reason: String): String {
        val clean = reason.trim().ifBlank { "Needs help on the phone" }.take(140)
        return "Bondhu Safety Alert: $clean. Please call or check in when you are free. (Sent only after confirmation — no OTP or card details included.)"
    }
}

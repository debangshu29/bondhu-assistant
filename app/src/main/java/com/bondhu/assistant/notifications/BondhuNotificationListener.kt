package com.bondhu.assistant.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

/**
 * Offline NotificationListenerService capturing incoming WhatsApp & SMS alerts ONLY.
 * Zero network calls, zero old-chat access, OTP/bank alerts masked from spoken output.
 */
class BondhuNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val appName = classifyMessagingApp(pkg) ?: return

        val extras = sbn.notification.extras ?: return
        if ((sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = bigText.ifBlank {
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        }
        if (text.isBlank()) return
        // Ignore generic summary strings like "3 new messages"
        if (Regex("""^\d+\s+new\s+messages?$""", RegexOption.IGNORE_CASE).matches(text.trim())) return

        val replyHandle = extractReplyHandle(sbn.notification, sender, appName)

        MessageInbox.addIncoming(
            appName = appName,
            packageName = pkg,
            sender = sender,
            text = text,
            notificationKey = sbn.key ?: "",
            replyHandle = replyHandle
        )
    }

    private fun extractReplyHandle(
        notification: Notification,
        sender: String,
        appName: String
    ): QuickReplyHandle? {
        val count = NotificationCompat.getActionCount(notification)
        for (i in 0 until count) {
            val action = NotificationCompat.getAction(notification, i) ?: continue
            val inputs = action.remoteInputs ?: continue
            val firstInput = inputs.firstOrNull() ?: continue
            val pi = action.actionIntent ?: continue
            return QuickReplyHandle(
                sender = sender,
                appName = appName,
                pendingIntent = pi,
                remoteInput = firstInput,
                timestampMs = System.currentTimeMillis()
            )
        }
        return null
    }

    private fun classifyMessagingApp(pkg: String): String? = when (pkg) {
        "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.android.mms" -> "SMS"
        else -> if (pkg.contains("messaging") || pkg.contains("sms")) "SMS" else null
    }

    companion object {
        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val cn = ComponentName(context, BondhuNotificationListener::class.java)
            return flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString())
        }
    }
}

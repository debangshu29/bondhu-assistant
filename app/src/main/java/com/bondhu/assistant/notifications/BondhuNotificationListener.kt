package com.bondhu.assistant.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

/**
 * Offline NotificationListenerService capturing incoming WhatsApp & SMS alerts across OEMs.
 * Zero network calls, zero old-chat access, OTP/bank alerts masked from spoken output.
 */
class BondhuNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
    }

    override fun onListenerDisconnected() {
        isConnected = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val notif = sbn.notification ?: return
        val appName = classifyMessagingApp(pkg, notif.category) ?: return

        val extras = notif.extras ?: return
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = bigText.ifBlank {
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        }
        if (text.isBlank()) return
        if (Regex("""^\d+\s+new\s+messages?$""", RegexOption.IGNORE_CASE).matches(text.trim())) return

        val replyHandle = extractReplyHandle(notif, sender, appName)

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

    private fun classifyMessagingApp(pkg: String, category: String?): String? = when {
        pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b" -> "WhatsApp"
        pkg in setOf(
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.android.mms",
            "com.oneplus.mms",
            "com.coloros.mms",
            "com.vivo.mms",
            "com.oppo.mms",
            "com.xiaomi.mms",
            "com.truecaller"
        ) -> "SMS"
        pkg.contains("messaging") || pkg.contains("sms") || pkg.contains(".mms") -> "SMS"
        category == Notification.CATEGORY_MESSAGE && pkg != packageName -> "Message"
        else -> null
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set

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

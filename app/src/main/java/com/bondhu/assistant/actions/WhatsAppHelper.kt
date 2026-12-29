package com.bondhu.assistant.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.app.RemoteInput
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import com.bondhu.assistant.accessibility.PendingGoalType
import com.bondhu.assistant.notifications.MessageInbox
import java.net.URLEncoder

/**
 * Handles WhatsApp messages (silent RemoteInput reply first, or direct WhatsApp intent
 * targeting com.whatsapp directly so Chrome never intercepts) and WhatsApp voice/video calls.
 */
object WhatsAppHelper {

    private fun resolveWhatsAppPackage(context: Context): String? {
        val pm = context.packageManager
        return listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
            pm.getLaunchIntentForPackage(it) != null
        }
    }

    fun sendMessage(
        context: Context,
        contactName: String,
        phoneNumber: String,
        messageText: String
    ): String {
        // 1. Try instant silent reply via active WhatsApp notification
        val handle = MessageInbox.findReplyHandle(contactName)
        if (handle != null && handle.appName == "WhatsApp") {
            return try {
                val intent = Intent()
                val bundle = Bundle().apply {
                    putCharSequence(handle.remoteInput.resultKey, messageText)
                }
                RemoteInput.addResultsToIntent(arrayOf(handle.remoteInput), intent, bundle)
                handle.pendingIntent.send(context, 0, intent)
                "$contactName-কে WhatsApp মেসেজ পাঠিয়ে দিয়েছি।"
            } catch (_: Exception) {
                openPrefilledChat(context, contactName, phoneNumber, messageText)
            }
        }
        return openPrefilledChat(context, contactName, phoneNumber, messageText)
    }

    private fun openPrefilledChat(
        context: Context,
        contactName: String,
        phoneNumber: String,
        messageText: String
    ): String {
        val waDigits = ContactsHelper.toWhatsAppDigits(phoneNumber)
        if (waDigits.isBlank()) {
            return "$contactName-এর ফোন নম্বর খুঁজে পাইনি।"
        }
        val waPkg = resolveWhatsAppPackage(context)
        return try {
            val encoded = URLEncoder.encode(messageText, "UTF-8")
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$waDigits&text=$encoded")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (waPkg != null) setPackage(waPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val helperOn = BondhuAccessibilityService.isEnabled(context)
            if (helperOn) {
                BondhuAccessibilityService.armGoal(PendingGoalType.WA_SEND_MESSAGE, messageText)
            }
            context.startActivity(intent)
            if (helperOn) {
                "$contactName-কে WhatsApp-এ মেসেজ লিখে পাঠাচ্ছি।"
            } else {
                "$contactName-এর চ্যাটে মেসেজ লিখে দিয়েছি। সবুজ Send বাটনে ট্যাপ করুন (বা Family Setup-এ Auto-Tap Helper চালু করুন)।"
            }
        } catch (_: Exception) {
            "WhatsApp খুলতে পারিনি।"
        }
    }

    fun startCall(
        context: Context,
        contactName: String,
        phoneNumber: String,
        isVideo: Boolean
    ): String {
        val waDigits = ContactsHelper.toWhatsAppDigits(phoneNumber)
        if (waDigits.isBlank()) {
            return "$contactName-এর ফোন নম্বর খুঁজে পাইনি।"
        }
        val waPkg = resolveWhatsAppPackage(context)
        return try {
            val helperOn = BondhuAccessibilityService.isEnabled(context)
            if (helperOn) {
                BondhuAccessibilityService.armGoal(
                    if (isVideo) PendingGoalType.WA_VIDEO_CALL else PendingGoalType.WA_VOICE_CALL
                )
            }
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$waDigits")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (waPkg != null) setPackage(waPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            val kind = if (isVideo) "video call" else "voice call"
            if (helperOn) {
                "$contactName-কে WhatsApp $kind করছি।"
            } else {
                "$contactName-এর WhatsApp চ্যাট খুলে দিয়েছি। উপরে ${if (isVideo) "ক্যামেরা" else "ফোন"} চিহ্নে ট্যাপ করুন।"
            }
        } catch (_: Exception) {
            "WhatsApp খুলতে পারিনি।"
        }
    }
}

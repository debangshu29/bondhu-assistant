package com.bondhu.assistant.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.app.RemoteInput
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import com.bondhu.assistant.accessibility.PendingWaGoalType
import com.bondhu.assistant.notifications.MessageInbox
import java.net.URLEncoder

/**
 * Handles WhatsApp messages (silent notification RemoteInput reply first, or direct prefilled chat)
 * and WhatsApp voice/video calls (always called ONLY after user confirms YES).
 */
object WhatsAppHelper {

    fun sendMessage(
        context: Context,
        contactName: String,
        phoneNumber: String,
        messageText: String
    ): String {
        // 1. Try instant silent reply via active WhatsApp notification (doesn't even open the app!)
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
        // 2. Otherwise open WhatsApp chat pre-filled (and auto-tap Send if optional helper is ON)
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
        return try {
            val encoded = URLEncoder.encode(messageText, "UTF-8")
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$waDigits&text=$encoded")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val helperOn = BondhuAccessibilityService.isEnabled(context)
            if (helperOn) {
                BondhuAccessibilityService.armGoal(PendingWaGoalType.SEND_MESSAGE)
            }
            context.startActivity(intent)
            if (helperOn) {
                "$contactName-কে WhatsApp-এ মেসেজ পাঠাচ্ছি।"
            } else {
                "$contactName-এর চ্যাটে মেসেজ লিখে দিয়েছি। সবুজ Send বাটনে একবার ট্যাপ করুন।"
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
        return try {
            val helperOn = BondhuAccessibilityService.isEnabled(context)
            if (helperOn) {
                BondhuAccessibilityService.armGoal(
                    if (isVideo) PendingWaGoalType.VIDEO_CALL else PendingWaGoalType.VOICE_CALL
                )
            }
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$waDigits")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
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

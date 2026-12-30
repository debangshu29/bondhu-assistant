package com.bondhu.assistant.core

import android.content.Context
import com.bondhu.assistant.actions.ContactsHelper
import com.bondhu.assistant.actions.FamilyAlertHelper
import com.bondhu.assistant.ai.FreeAiRouter
import com.bondhu.assistant.data.AppLogsStore
import com.bondhu.assistant.data.AppPrefs
import com.bondhu.assistant.data.VaultStore
import com.bondhu.assistant.notifications.MessageInbox
import com.bondhu.assistant.privacy.PrivacyGatekeeper
import com.bondhu.assistant.privacy.ScamCheckResult
import com.bondhu.assistant.privacy.ScamLevel
import com.bondhu.assistant.privacy.ScamShield
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Messaging, OTP, Read-Aloud, and Scam-Shield handlers extracted from BondhuEngine.
 */
internal object BondhuMessageHandlers {

    fun triggerFillOtp(respond: (String) -> Unit, askConfirm: (String, String, String) -> Unit) {
        val otp = MessageInbox.getFreshOtpOrNull()
        if (otp == null) {
            respond("এই ফোনে গত ২ মিনিটে কোনো নতুন OTP আসেনি। হয়তো কার্ডটি অন্য ফোন নম্বরে যুক্ত আছে।")
            return
        }
        askConfirm(
            "${otp.sender} থেকে একটি OTP পেয়েছি। বসিয়ে Submit করব? Yes বা No বলুন।",
            "SUBMIT_OTP",
            "Fill & Submit OTP"
        )
    }

    fun queueWhatsAppReply(
        appContext: Context,
        prefs: AppPrefs,
        vaultStore: VaultStore,
        senderName: String,
        replyText: String,
        askConfirm: (String, String, String) -> Unit
    ) {
        val contact = ContactsHelper.findByName(appContext, senderName, prefs, vaultStore)
        val phone = contact?.phoneNumber.orEmpty()
        askConfirm(
            "$senderName-কে WhatsApp-এ লিখব: \"$replyText\"। পাঠাব? Yes বা No বলুন।",
            "WA_SEND:$senderName|$phone|$replyText",
            "Send to $senderName"
        )
    }

    fun readUnreadMessagesAloud(logsStore: AppLogsStore, respond: (String) -> Unit) {
        val safeUnread = MessageInbox.unreadSafeMessages()
        val sensitiveCount = MessageInbox.messages.value.count { !it.isRead && it.isSensitiveOtpOrBank }
        if (safeUnread.isEmpty() && sensitiveCount == 0) {
            respond("কোনো নতুন মেসেজ নেই। (No new messages.)")
            return
        }
        val parts = mutableListOf<String>()
        safeUnread.take(3).forEach { msg ->
            if (msg.scamLevel == ScamLevel.SCAM.name) {
                parts.add("WARNING: Scam message detected from ${msg.sender} (${msg.scamReason}). Link hidden for your safety — do NOT click or share OTP")
            } else {
                parts.add("${msg.sender} sent a ${msg.appName} message: ${msg.text.take(160)}")
            }
            MessageInbox.markRead(msg.id)
        }
        if (sensitiveCount > 0) {
            parts.add("$sensitiveCount OTP or bank message was kept private and not read aloud.")
        }
        logsStore.logActivity("Read ${safeUnread.size.coerceAtMost(3)} message(s) aloud", "OFFLINE")
        respond(parts.joinToString(". "))
    }

    fun readSingleMessage(
        sender: String,
        appName: String,
        text: String,
        isSensitive: Boolean,
        id: String,
        respond: (String) -> Unit
    ) {
        val item = MessageInbox.messages.value.firstOrNull { it.id == id }
        MessageInbox.markRead(id)
        when {
            isSensitive -> respond("এই মেসেজে OTP বা ব্যাংকের তথ্য আছে — নিরাপত্তার জন্য জোরে পড়ছি না।")
            item?.scamLevel == ScamLevel.SCAM.name -> respond("সাবধান! $sender থেকে আসা এই মেসেজটি স্ক্যাম (${item.scamReason})। নিরাপত্তার জন্য লিংকটি পড়ছি না — ক্লিক করবেন না বা OTP দেবেন না।")
            else -> respond("$sender sent a $appName message: ${text.take(220)}")
        }
    }

    fun simulateTestMessages() {
        MessageInbox.addIncoming(
            appName = "SMS",
            packageName = "com.bondhu.test",
            sender = "Didi (Test)",
            text = "I will reach home by 7 PM today.",
            notificationKey = "test_safe_${System.currentTimeMillis()}",
            replyHandle = null
        )
        MessageInbox.addIncoming(
            appName = "SMS",
            packageName = "com.bondhu.test",
            sender = "BANK-TEST",
            text = "Your OTP for login is 482910. Do not share.",
            notificationKey = "test_otp_${System.currentTimeMillis()}",
            replyHandle = null
        )
        MessageInbox.addIncoming(
            appName = "SMS",
            packageName = "com.bondhu.test",
            sender = "VK-PWRBIL (Test)",
            text = "URGENT: Your electricity will be disconnected tonight. Update KYC now: http://bit.ly/pay-now-kyc",
            notificationKey = "test_scam_${System.currentTimeMillis()}",
            replyHandle = null
        )
    }

    fun checkScamWithAi(
        appContext: Context,
        scope: CoroutineScope,
        prefs: AppPrefs,
        vaultStore: VaultStore,
        logsStore: AppLogsStore,
        aiRouter: FreeAiRouter,
        rawText: String,
        messageId: String? = null,
        onResult: (ScamCheckResult) -> Unit
    ) {
        val offline = ScamShield.analyzeOffline(rawText)
        onResult(offline)
        scope.launch {
            val sanitized = PrivacyGatekeeper.sanitizeForCloud(
                rawText = rawText,
                vaultEntries = vaultStore.loadEntries(),
                emergencyPhone = prefs.emergencyContactPhone
            )
            val prompt = ScamShield.buildAiVerificationPrompt(sanitized.sanitizedText)
            val aiRes = aiRouter.ask(userPrompt = prompt, conversationContext = "")
            val finalResult = if (aiRes.success) {
                ScamShield.parseAiVerdict(aiRes.text, offline)
            } else {
                offline
            }
            if (messageId != null) {
                MessageInbox.updateScamResult(
                    id = messageId,
                    level = finalResult.level,
                    reason = finalResult.reasons.firstOrNull().orEmpty()
                )
            }
            logsStore.logActivity(
                "Scam check: ${finalResult.level.name} (${if (finalResult.checkedByAi) "AI" else "Offline"})",
                "PRIVACY"
            )
            if (finalResult.level == ScamLevel.SCAM) {
                FamilyAlertHelper.postLocalAlert(
                    appContext,
                    "⚠ Bondhu Scam Check: SCAM",
                    finalResult.advice
                )
            }
            onResult(finalResult)
        }
    }
}

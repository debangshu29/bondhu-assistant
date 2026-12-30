package com.bondhu.assistant.notifications

import android.app.PendingIntent
import androidx.core.app.RemoteInput
import com.bondhu.assistant.model.IncomingMessageItem
import com.bondhu.assistant.privacy.ScamLevel
import com.bondhu.assistant.privacy.ScamShield
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class QuickReplyHandle(
    val sender: String,
    val appName: String,
    val pendingIntent: PendingIntent,
    val remoteInput: RemoteInput,
    val timestampMs: Long
)

data class FreshOtp(
    val sender: String,
    val code: String,
    val receivedAtMs: Long
) {
    fun isFresh(): Boolean = System.currentTimeMillis() - receivedAtMs < 2 * 60 * 1000L
}

/**
 * Strictly offline, bounded in-memory message inbox for recent WhatsApp & SMS notifications.
 * Automatically flags OTP / PIN / bank-balance alerts so Bondhu NEVER reads secrets aloud.
 * Keeps the latest OTP strictly in RAM for up to 2 minutes for user-confirmed filling.
 */
object MessageInbox {
    private const val MAX_ITEMS = 25

    private val OTP_BANK_REGEX = Regex(
        """(?i)(\botp\b|\bpin\b|\bcvv\b|one[- ]time password|verification code|debited|credited|a/c\s*xx|available balance|avl bal|net ?banking|upi pin|ওটিপি|পিন)"""
    )
    // Context-aware OTP extraction: prefers digits explicitly near "OTP / code / ওটিপি"
    // and NEVER mistakenly picks card last-4 ("ending 4321") or Rs/INR amounts ("Rs 1250")!
    private val OTP_NEAR_LABEL_BEFORE = Regex(
        """(?i)(?:otp|one[- ]time\s*(?:password|passcode|code)|verification\s*code|passcode|security\s*code|ওটিপি)[^0-9]{0,24}\b(\d{4,8})\b"""
    )
    private val OTP_NEAR_LABEL_AFTER = Regex(
        """(?i)\b(\d{4,8})\b[^0-9]{0,18}(?:is\s+(?:your|the)\s+(?:otp|code|verification)|otp|ওটিপি)"""
    )
    private val OTP_EXCLUDED_CONTEXT = Regex(
        """(?i)(?:ending|last|xx|a/c|acct|rs\.?|inr|₹|amt|amount|debited|credited|bal|balance)\s*(?:with|in|of|no\.?|:)?\s*(\d{4,8})"""
    )
    private val OTP_CODE_REGEX = Regex("""\b(\d{4,8})\b""")

    /** Pure, unit-testable smart OTP extractor. */
    fun extractOtpCode(text: String): String? {
        val clean = text.trim()
        if (clean.isBlank()) return null
        val excluded = OTP_EXCLUDED_CONTEXT.findAll(clean).map { it.groupValues[1] }.toSet()
        OTP_NEAR_LABEL_BEFORE.findAll(clean).map { it.groupValues[1] }.firstOrNull { it !in excluded }?.let { return it }
        OTP_NEAR_LABEL_AFTER.findAll(clean).map { it.groupValues[1] }.firstOrNull { it !in excluded }?.let { return it }
        return OTP_CODE_REGEX.findAll(clean)
            .map { it.groupValues[1] }
            .firstOrNull { it !in excluded }
    }

    private val _messages = MutableStateFlow<List<IncomingMessageItem>>(emptyList())
    val messages: StateFlow<List<IncomingMessageItem>> = _messages.asStateFlow()

    private val replyHandles = ConcurrentHashMap<String, QuickReplyHandle>()
    @Volatile
    var latestOtp: FreshOtp? = null
        private set

    var onNewSafeMessage: ((IncomingMessageItem) -> Unit)? = null
    var onOtpArrived: ((FreshOtp) -> Unit)? = null
    var onScamDetected: ((IncomingMessageItem) -> Unit)? = null

    fun looksSensitive(text: String): Boolean = OTP_BANK_REGEX.containsMatchIn(text)

    fun addIncoming(
        appName: String,
        packageName: String,
        sender: String,
        text: String,
        notificationKey: String,
        replyHandle: QuickReplyHandle?
    ) {
        val cleanSender = sender.trim().ifBlank { appName }
        val cleanText = text.trim()
        if (cleanText.isBlank()) return

        val now = System.currentTimeMillis()
        val recentDup = _messages.value.firstOrNull {
            it.sender == cleanSender && it.text == cleanText && (now - it.timestampMs) < 20_000L
        }
        if (recentDup != null) return

        val sensitive = looksSensitive(cleanText)
        val scamCheck = if (!sensitive) ScamShield.analyzeOffline(cleanText) else null
        val item = IncomingMessageItem(
            id = UUID.randomUUID().toString(),
            appName = appName,
            packageName = packageName,
            sender = cleanSender,
            text = cleanText,
            timestampMs = now,
            isSensitiveOtpOrBank = sensitive,
            isRead = false,
            notificationKey = notificationKey,
            scamLevel = scamCheck?.level?.name ?: "SAFE",
            scamReason = scamCheck?.reasons?.firstOrNull().orEmpty()
        )
        _messages.value = (listOf(item) + _messages.value).take(MAX_ITEMS)
        if (replyHandle != null && !sensitive && scamCheck?.level == ScamLevel.SAFE) {
            replyHandles[cleanSender.lowercase()] = replyHandle
        }

        if (sensitive && (cleanText.contains("otp", ignoreCase = true) || cleanText.contains("verification code", ignoreCase = true) || cleanText.contains("ওটিপি"))) {
            val code = extractOtpCode(cleanText)
            if (code != null) {
                val otp = FreshOtp(cleanSender, code, now)
                latestOtp = otp
                onOtpArrived?.invoke(otp)
            }
        } else if (scamCheck != null && scamCheck.level == ScamLevel.SCAM) {
            onScamDetected?.invoke(item)
        } else if (!sensitive) {
            onNewSafeMessage?.invoke(item)
        }
    }

    fun updateScamResult(id: String, level: ScamLevel, reason: String) {
        _messages.value = _messages.value.map {
            if (it.id == id) it.copy(scamLevel = level.name, scamReason = reason) else it
        }
    }

    fun scamAlertCount(): Int = _messages.value.count { !it.isRead && it.scamLevel == ScamLevel.SCAM.name }

    fun getFreshOtpOrNull(): FreshOtp? {
        val otp = latestOtp ?: return null
        return if (otp.isFresh()) otp else {
            latestOtp = null
            null
        }
    }

    fun clearOtp() {
        latestOtp = null
    }

    fun unreadCount(): Int = _messages.value.count { !it.isRead }

    fun unreadSafeMessages(): List<IncomingMessageItem> =
        _messages.value.filter { !it.isRead && !it.isSensitiveOtpOrBank }

    fun markRead(id: String) {
        _messages.value = _messages.value.map { if (it.id == id) it.copy(isRead = true) else it }
    }

    fun clearAll() {
        _messages.value = emptyList()
        replyHandles.clear()
        latestOtp = null
    }

    fun findReplyHandle(senderQuery: String): QuickReplyHandle? {
        val q = senderQuery.trim().lowercase()
        if (q.isBlank()) return null
        val match = replyHandles.entries.firstOrNull {
            it.key == q || it.key.contains(q) || q.contains(it.key)
        }?.value ?: return null
        return if (System.currentTimeMillis() - match.timestampMs < 2 * 60 * 60 * 1000L) match else null
    }
}

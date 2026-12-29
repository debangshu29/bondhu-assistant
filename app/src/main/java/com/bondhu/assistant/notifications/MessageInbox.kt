package com.bondhu.assistant.notifications

import android.app.PendingIntent
import androidx.core.app.RemoteInput
import com.bondhu.assistant.model.IncomingMessageItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class QuickReplyHandle(
    val sender: String,
    val appName: String,
    val pendingIntent: PendingIntent,
    val remoteInput: RemoteInput,
    val timestampMs: Long
)

/**
 * Strictly offline, bounded in-memory message inbox for recent WhatsApp & SMS notifications.
 * Automatically flags OTP / PIN / bank-balance alerts so Bondhu NEVER reads secrets aloud.
 */
object MessageInbox {
    private const val MAX_ITEMS = 25

    private val OTP_BANK_REGEX = Regex(
        """(?i)(\botp\b|\bpin\b|\bcvv\b|one[- ]time password|verification code|debited|credited|a/c\s*xx|available balance|avl bal|net ?banking|upi pin|ওটিপি|পিন)"""
    )

    private val _messages = MutableStateFlow<List<IncomingMessageItem>>(emptyList())
    val messages: StateFlow<List<IncomingMessageItem>> = _messages.asStateFlow()

    private val replyHandles = mutableMapOf<String, QuickReplyHandle>()
    var onNewSafeMessage: ((IncomingMessageItem) -> Unit)? = null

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

        // Avoid duplicate notifications for exact same sender + text within 20s
        val now = System.currentTimeMillis()
        val recentDup = _messages.value.firstOrNull {
            it.sender == cleanSender && it.text == cleanText && (now - it.timestampMs) < 20_000L
        }
        if (recentDup != null) return

        val sensitive = looksSensitive(cleanText)
        val item = IncomingMessageItem(
            id = UUID.randomUUID().toString(),
            appName = appName,
            packageName = packageName,
            sender = cleanSender,
            text = cleanText,
            timestampMs = now,
            isSensitiveOtpOrBank = sensitive,
            isRead = false,
            notificationKey = notificationKey
        )
        _messages.value = (listOf(item) + _messages.value).take(MAX_ITEMS)
        if (replyHandle != null && !sensitive) {
            replyHandles[cleanSender.lowercase()] = replyHandle
        }
        if (!sensitive) {
            onNewSafeMessage?.invoke(item)
        }
    }

    fun unreadCount(): Int = _messages.value.count { !it.isRead }

    fun unreadSafeMessages(): List<IncomingMessageItem> =
        _messages.value.filter { !it.isRead && !it.isSensitiveOtpOrBank }

    fun markAllRead() {
        _messages.value = _messages.value.map { it.copy(isRead = true) }
    }

    fun markRead(id: String) {
        _messages.value = _messages.value.map { if (it.id == id) it.copy(isRead = true) else it }
    }

    fun clearAll() {
        _messages.value = emptyList()
        replyHandles.clear()
    }

    fun findReplyHandle(senderQuery: String): QuickReplyHandle? {
        val q = senderQuery.trim().lowercase()
        if (q.isBlank()) return null
        val match = replyHandles.entries.firstOrNull {
            it.key == q || it.key.contains(q) || q.contains(it.key)
        }?.value ?: return null
        // Expire reply handles older than 2 hours
        return if (System.currentTimeMillis() - match.timestampMs < 2 * 60 * 60 * 1000L) match else null
    }
}

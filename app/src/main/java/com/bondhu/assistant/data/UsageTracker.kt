package com.bondhu.assistant.data

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DailyUsageSnapshot(
    val dateKey: String,
    val whisperCalls: Int,
    val whisperSeconds: Float,
    val groqChatCalls: Int,
    val geminiCalls: Int,
    val openRouterCalls: Int,
    val offlineSavedCalls: Int
)

/**
 * Tracks daily AI & voice usage per phone so the family can see exact limits used
 * (auto-resets every day at midnight).
 */
class UsageTracker(context: Context) {
    private val prefs = context.getSharedPreferences("bondhu_usage_v1", Context.MODE_PRIVATE)

    private val dateFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    }

    private fun todayKey(): String = dateFormat.get()!!.format(Date())

    private fun ensureToday(): String {
        val today = todayKey()
        val saved = prefs.getString(KEY_DATE, "")
        if (saved != today) {
            prefs.edit()
                .clear()
                .putString(KEY_DATE, today)
                .apply()
        }
        return today
    }

    fun recordWhisper(durationSeconds: Float) {
        ensureToday()
        prefs.edit()
            .putInt(KEY_WHISPER_CALLS, prefs.getInt(KEY_WHISPER_CALLS, 0) + 1)
            .putFloat(KEY_WHISPER_SECS, prefs.getFloat(KEY_WHISPER_SECS, 0f) + durationSeconds.coerceAtLeast(0.5f))
            .apply()
    }

    fun recordChatCall(providerId: String) {
        ensureToday()
        val key = when (providerId) {
            "gemini" -> KEY_GEMINI_CALLS
            "groq" -> KEY_GROQ_CHAT_CALLS
            "openrouter" -> KEY_OPENROUTER_CALLS
            else -> return
        }
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
    }

    fun recordOfflineSaved() {
        ensureToday()
        prefs.edit().putInt(KEY_OFFLINE_SAVED, prefs.getInt(KEY_OFFLINE_SAVED, 0) + 1).apply()
    }

    fun snapshot(): DailyUsageSnapshot {
        val today = ensureToday()
        return DailyUsageSnapshot(
            dateKey = today,
            whisperCalls = prefs.getInt(KEY_WHISPER_CALLS, 0),
            whisperSeconds = prefs.getFloat(KEY_WHISPER_SECS, 0f),
            groqChatCalls = prefs.getInt(KEY_GROQ_CHAT_CALLS, 0),
            geminiCalls = prefs.getInt(KEY_GEMINI_CALLS, 0),
            openRouterCalls = prefs.getInt(KEY_OPENROUTER_CALLS, 0),
            offlineSavedCalls = prefs.getInt(KEY_OFFLINE_SAVED, 0)
        )
    }

    fun resetToday() {
        prefs.edit().clear().putString(KEY_DATE, todayKey()).apply()
    }

    companion object {
        private const val KEY_DATE = "date"
        private const val KEY_WHISPER_CALLS = "whisper_calls"
        private const val KEY_WHISPER_SECS = "whisper_secs"
        private const val KEY_GROQ_CHAT_CALLS = "groq_chat_calls"
        private const val KEY_GEMINI_CALLS = "gemini_calls"
        private const val KEY_OPENROUTER_CALLS = "openrouter_calls"
        private const val KEY_OFFLINE_SAVED = "offline_saved"
    }
}

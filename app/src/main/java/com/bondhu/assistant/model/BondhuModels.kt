package com.bondhu.assistant.model

enum class BondhuState {
    IDLE,
    LISTENING,
    THINKING,
    WORKING,
    SPEAKING,
    CONFIRMING,
    ERROR
}

enum class ListeningMode(
    val id: String,
    val label: String,
    val subtitle: String,
    val silenceTimeoutMs: Long,
    val graceExtensionMs: Long
) {
    FAST(
        id = "fast",
        label = "Fast (2s pause)",
        subtitle = "Replies quickly after a short pause",
        silenceTimeoutMs = 2000L,
        graceExtensionMs = 1500L
    ),
    PATIENT(
        id = "patient",
        label = "Patient (3.5s pause)",
        subtitle = "Recommended — gives extra time to think",
        silenceTimeoutMs = 3500L,
        graceExtensionMs = 2500L
    ),
    MANUAL(
        id = "manual",
        label = "Manual (Tap Done)",
        subtitle = "Waits until you tap Done (30s max)",
        silenceTimeoutMs = 30000L,
        graceExtensionMs = 0L
    );

    companion object {
        fun fromId(id: String?): ListeningMode =
            entries.firstOrNull { it.id == id } ?: PATIENT
    }
}

enum class LanguagePref(
    val id: String,
    val label: String,
    val speechLocale: String,
    val ttsLocale: String
) {
    BENGALI_ENGLISH(
        id = "bn_en",
        label = "বাংলা + Banglish (Default)",
        speechLocale = "bn-IN",
        ttsLocale = "bn-IN"
    ),
    BENGALI_ONLY(
        id = "bn",
        label = "বাংলা (Bengali)",
        speechLocale = "bn-IN",
        ttsLocale = "bn-IN"
    ),
    ENGLISH_ONLY(
        id = "en",
        label = "English (India)",
        speechLocale = "en-IN",
        ttsLocale = "en-IN"
    );

    companion object {
        fun fromId(id: String?): LanguagePref =
            entries.firstOrNull { it.id == id } ?: BENGALI_ENGLISH
    }
}

enum class AiProviderType(
    val id: String,
    val displayName: String,
    val defaultModel: String,
    val fallbackModels: List<String>,
    val keyHint: String,
    val signupUrl: String
) {
    GEMINI(
        id = "gemini",
        displayName = "Gemini (8 Free Models)",
        defaultModel = "gemini-3.8-flash",
        fallbackModels = listOf(
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-4-hydrogen",
            "gemini-helium",
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash"
        ),
        keyHint = "1 free key rotates across all 8 free Gemini models",
        signupUrl = "https://aistudio.google.com/apikey"
    ),
    GROQ(
        id = "groq",
        displayName = "Groq (~1,000/day Free!)",
        defaultModel = "openai/gpt-oss-120b",
        fallbackModels = listOf("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b"),
        keyHint = "Biggest free daily limit — no card required",
        signupUrl = "https://console.groq.com/keys"
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter (Free Router)",
        defaultModel = "openrouter/free",
        fallbackModels = listOf("openrouter/free"),
        keyHint = "Auto-picks any working free model",
        signupUrl = "https://openrouter.ai/keys"
    );

    companion object {
        fun fromId(id: String?): AiProviderType =
            entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

data class AiProviderConfig(
    val type: AiProviderType,
    val enabled: Boolean,
    val apiKey: String,
    val backupApiKey: String = "",
    val apiKeys: List<String> = listOfNotNull(
        apiKey.trim().takeIf { it.isNotBlank() },
        backupApiKey.trim().takeIf { it.isNotBlank() }
    ).distinct(),
    val model: String
) {
    /** Always returns all configured non-blank keys in order (Key #1, #2, #3, ...). */
    fun allKeys(): List<String> {
        val merged = (apiKeys + listOf(apiKey, backupApiKey))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        return merged
    }
}

data class VaultEntry(
    val id: String,
    val placeholderKey: String, // e.g. FULL_NAME_1, ADDRESS_1, PHONE_1
    val label: String,          // e.g. "Baba's Full Name", "Home Address"
    val category: String,       // "NAME", "PHONE", "ADDRESS", "EMAIL", "ID", "NOTE"
    val secretValue: String     // Never sent to AI server
)

data class ReminderItem(
    val id: String,
    val title: String,
    val hour: Int,
    val minute: Int,
    val category: String, // "MEDICINE", "APPOINTMENT", "DAILY"
    val repeatDaily: Boolean = true,
    val enabled: Boolean = true,
    val lastTakenDate: String = ""
)

data class ActivityLogItem(
    val id: String,
    val timestampMs: Long,
    val summary: String,
    val source: String // "OFFLINE", "AI", "REMINDER", "FAMILY", "PRIVACY"
)

data class NetworkAuditItem(
    val id: String,
    val timestampMs: Long,
    val provider: String,
    val model: String,
    val sanitizedPayload: String,
    val redactionCount: Int,
    val status: String // "OK", "BLOCKED_OFFLINE", "FALLBACK", "ERROR"
)

data class EmergencyContact(
    val id: String,
    val name: String,
    val phone: String
)

data class VaultCard(
    val id: String,
    val nickname: String,
    val bankName: String,
    val cardType: String, // "DEBIT" or "CREDIT"
    val holderName: String,
    val cardNumber: String,
    val expiry: String,   // MM/YY
    val cvv: String
)

data class PendingConfirmation(
    val promptText: String,
    val onYesAction: String, // CALL_EMERGENCY_NEXT, DIAL_CONTACT, WA_SEND, WA_CALL, SUBMIT_OTP
    val label: String
)

data class IncomingMessageItem(
    val id: String,
    val appName: String,       // "WhatsApp" or "SMS"
    val packageName: String,
    val sender: String,
    val text: String,
    val timestampMs: Long,
    val isSensitiveOtpOrBank: Boolean = false,
    val isRead: Boolean = false,
    val notificationKey: String = "",
    val scamLevel: String = "SAFE",   // "SAFE", "SUSPICIOUS", "SCAM"
    val scamReason: String = ""
)

data class AssistantUiSnapshot(
    val state: BondhuState = BondhuState.IDLE,
    val heardText: String = "",
    val replyText: String = "নমস্কার! আমি বন্ধু। Talk করতে আমার গায়ে ট্যাপ করুন।",
    val countdownProgress: Float = 0f,
    val countdownSecondsLeft: Int = 0,
    val activeTaskSummary: String = "",
    val pendingConfirmation: PendingConfirmation? = null,
    val isFloatingActive: Boolean = false,
    val unreadMessageCount: Int = 0,
    val scamAlertCount: Int = 0
)

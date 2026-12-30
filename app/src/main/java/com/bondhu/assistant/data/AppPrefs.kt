package com.bondhu.assistant.data

import android.content.Context
import com.bondhu.assistant.model.LanguagePref
import com.bondhu.assistant.model.ListeningMode

class AppPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("bondhu_prefs", Context.MODE_PRIVATE)

    var languagePref: LanguagePref
        get() = LanguagePref.fromId(prefs.getString(KEY_LANGUAGE, LanguagePref.BENGALI_ENGLISH.id))
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value.id).apply()

    var listeningMode: ListeningMode
        get() = ListeningMode.fromId(prefs.getString(KEY_LISTENING_MODE, ListeningMode.PATIENT.id))
        set(value) = prefs.edit().putString(KEY_LISTENING_MODE, value.id).apply()

    var speechRate: Float
        get() = prefs.getFloat(KEY_SPEECH_RATE, 0.85f).coerceIn(0.65f, 1.2f)
        set(value) = prefs.edit().putFloat(KEY_SPEECH_RATE, value.coerceIn(0.65f, 1.2f)).apply()

    var offlineOnlyMode: Boolean
        get() = prefs.getBoolean(KEY_OFFLINE_ONLY, false)
        set(value) = prefs.edit().putBoolean(KEY_OFFLINE_ONLY, value).apply()

    var autoListenFollowUp: Boolean
        get() = prefs.getBoolean(KEY_AUTO_FOLLOWUP, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_FOLLOWUP, value).apply()

    var floatingEnabled: Boolean
        get() = prefs.getBoolean(KEY_FLOATING_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_FLOATING_ENABLED, value).apply()

    var biometricEnabled: Boolean
        get() = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, value).apply()

    var updateManifestUrl: String
        get() = prefs.getString(KEY_UPDATE_URL, DEFAULT_UPDATE_URL) ?: DEFAULT_UPDATE_URL
        set(value) = prefs.edit().putString(KEY_UPDATE_URL, value.trim()).apply()

    // Phase 2: Default false = "Read only when I ask"
    var autoAnnounceMessages: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ANNOUNCE, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_ANNOUNCE, value).apply()

    // v0.7.0: Use Groq whisper-large-v3-turbo when a Groq key is configured (huge Banglish/name accuracy!)
    var useGroqWhisper: Boolean
        get() = prefs.getBoolean(KEY_USE_GROQ_WHISPER, true)
        set(value) = prefs.edit().putBoolean(KEY_USE_GROQ_WHISPER, value).apply()

    // v4.1: Optional voice-test logging (records raw -> cleaned Whisper transcript in Activity Log)
    var voiceDebugLogging: Boolean
        get() = prefs.getBoolean(KEY_VOICE_DEBUG_LOG, false)
        set(value) = prefs.edit().putBoolean(KEY_VOICE_DEBUG_LOG, value).apply()

    // Phase 4: Max allowed auto-filled card payment in INR (default ₹5,000)
    var maxPaymentLimitRs: Int
        get() = prefs.getInt(KEY_MAX_PAYMENT_RS, 5000).coerceIn(100, 100000)
        set(value) = prefs.edit().putInt(KEY_MAX_PAYMENT_RS, value.coerceIn(100, 100000)).apply()

    var emergencyContactName: String
        get() = prefs.getString(KEY_EMERGENCY_NAME, "Family") ?: "Family"
        set(value) = prefs.edit().putString(KEY_EMERGENCY_NAME, value).apply()

    var emergencyContactPhone: String
        get() = prefs.getString(KEY_EMERGENCY_PHONE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_EMERGENCY_PHONE, value).apply()

    var bubbleX: Int
        get() = prefs.getInt(KEY_BUBBLE_X, -1)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_X, value).apply()

    var bubbleY: Int
        get() = prefs.getInt(KEY_BUBBLE_Y, 420)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_Y, value).apply()

    companion object {
        private const val KEY_LANGUAGE = "language"
        private const val KEY_LISTENING_MODE = "listening_mode"
        private const val KEY_SPEECH_RATE = "speech_rate"
        private const val KEY_OFFLINE_ONLY = "offline_only"
        private const val KEY_AUTO_FOLLOWUP = "auto_followup"
        private const val KEY_FLOATING_ENABLED = "floating_enabled"
        private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"
        private const val KEY_UPDATE_URL = "update_manifest_url"
        private const val KEY_AUTO_ANNOUNCE = "auto_announce_messages"
        private const val KEY_USE_GROQ_WHISPER = "use_groq_whisper"
        private const val KEY_VOICE_DEBUG_LOG = "voice_debug_log"
        private const val KEY_MAX_PAYMENT_RS = "max_payment_limit_rs"
        const val DEFAULT_UPDATE_URL =
            "https://raw.githubusercontent.com/debangshu29/bondhu-assistant/updates/update.json"
        private const val KEY_EMERGENCY_NAME = "emergency_name"
        private const val KEY_EMERGENCY_PHONE = "emergency_phone"
        private const val KEY_BUBBLE_X = "bubble_x"
        private const val KEY_BUBBLE_Y = "bubble_y"
    }
}

package com.bondhu.assistant.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.bondhu.assistant.data.AppPrefs
import java.util.Locale
import java.util.UUID

/**
 * Calm, clear Android TextToSpeech wrapper (uses near-zero RAM on 4 GB phones).
 * Automatically chooses Bengali (bn-IN / bn-BD) or Indian English (en-IN) voices.
 * Null-safe against devices that invoke onInit before the constructor returns.
 */
class BondhuSpeaker(
    context: Context,
    private val prefs: AppPrefs,
    private val onStartSpeaking: () -> Unit,
    private val onFinishSpeaking: () -> Unit
) {
    private var ready = false
    private var tts: TextToSpeech? = null

    init {
        try {
            val engine = TextToSpeech(context.applicationContext) { status ->
                ready = (status == TextToSpeech.SUCCESS)
                if (ready) {
                    applyLanguage(prefs.languagePref.ttsLocale)
                }
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    onStartSpeaking()
                }

                override fun onDone(utteranceId: String?) {
                    onFinishSpeaking()
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    onFinishSpeaking()
                }
            })
            tts = engine
        } catch (_: Exception) {
            ready = false
        }
    }

    private fun applyLanguage(localeTag: String) {
        val engine = tts ?: return
        val candidates = if (localeTag.startsWith("bn")) {
            listOf(Locale("bn", "IN"), Locale("bn", "BD"), Locale("en", "IN"))
        } else {
            listOf(Locale("en", "IN"), Locale.UK, Locale.US)
        }
        try {
            for (loc in candidates) {
                val res = engine.isLanguageAvailable(loc)
                if (res >= TextToSpeech.LANG_AVAILABLE) {
                    engine.language = loc
                    break
                }
            }
            engine.setSpeechRate(prefs.speechRate)
            engine.setPitch(1.06f)
        } catch (_: Exception) {
        }
    }

    fun speak(text: String) {
        val clean = text
            .replace(Regex("[*_#`]+"), "")
            .trim()
        val engine = tts
        if (clean.isEmpty() || !ready || engine == null) {
            onFinishSpeaking()
            return
        }
        val hasBengali = clean.any { it in '\u0980'..'\u09FF' }
        applyLanguage(if (hasBengali) "bn-IN" else prefs.languagePref.ttsLocale)
        engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    fun stop() {
        if (ready) tts?.stop()
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
    }
}

package com.bondhu.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.bondhu.assistant.core.ContextCoordinator
import com.bondhu.assistant.data.AppPrefs
import com.bondhu.assistant.model.ListeningMode

/**
 * Smart Hybrid Listening Engine (turn-by-turn, lightweight on 4 GB RAM).
 * - Tap once to start talking in Bengali, English, or Banglish
 * - Tap "Done ✓" anytime for instant sending
 * - Otherwise waits gently according to ListeningMode (Fast 2s / Patient 3.5s / Manual 30s)
 * - Adds extra grace time when a sentence sounds unfinished ("আমি বলছিলাম যে...", "and...")
 * - Emits live countdown progress (0..1) so Bondhu's glowing ring shows patience visually
 */
class SmartHybridListener(
    private val context: Context,
    private val prefs: AppPrefs,
    private val onPartial: (String) -> Unit,
    private val onCountdown: (progress: Float, secondsLeft: Int) -> Unit,
    private val onFinalText: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var isActive = false
    private var accumulatedText = ""
    private var currentChunkText = ""
    private var silenceStartMs = 0L
    private var totalListenStartMs = 0L
    private var activeTimeoutMs = 3500L
    private var busyRetryCount = 0
    private var activeLocaleOverride: String? = null

    private val maxSessionMs = 30000L

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isActive) return
            val now = System.currentTimeMillis()
            val combined = combinedText()

            if (now - totalListenStartMs >= maxSessionMs) {
                finishNow()
                return
            }

            if (silenceStartMs > 0L) {
                val elapsed = now - silenceStartMs
                val ratio = (elapsed.toFloat() / activeTimeoutMs.toFloat()).coerceIn(0f, 1f)
                val secLeft = ((activeTimeoutMs - elapsed).coerceAtLeast(0L) / 1000L + 1L).toInt()
                onCountdown(ratio, secLeft)
                if (elapsed >= activeTimeoutMs) {
                    finishNow()
                    return
                }
            } else {
                onCountdown(0f, 0)
            }
            mainHandler.postDelayed(this, 80L)
        }
    }

    fun startListening(localeOverride: String? = null) {
        mainHandler.post {
            stopInternal(clearBuffer = true)
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onError("Voice recognition is not available on this phone.")
                return@post
            }
            isActive = true
            accumulatedText = ""
            currentChunkText = ""
            totalListenStartMs = System.currentTimeMillis()
            silenceStartMs = 0L
            busyRetryCount = 0
            activeLocaleOverride = localeOverride
            activeTimeoutMs = prefs.listeningMode.silenceTimeoutMs
            onCountdown(0f, 0)
            launchRecognizer()
            mainHandler.post(tickRunnable)
        }
    }

    /** User tapped the big "Done ✓" button — immediately submit whatever was heard! */
    fun finishNow() {
        mainHandler.post {
            if (!isActive) return@post
            val text = combinedText()
            stopInternal(clearBuffer = true)
            if (text.isNotBlank()) {
                onFinalText(text)
            } else {
                onError("No speech heard. Tap Bondhu to try again.")
            }
        }
    }

    fun cancel() {
        mainHandler.post { stopInternal(clearBuffer = true) }
    }

    fun destroy() {
        mainHandler.post {
            stopInternal(clearBuffer = true)
            recognizer?.destroy()
            recognizer = null
        }
    }

    private fun launchRecognizer() {
        try {
            recognizer?.destroy()
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}

                override fun onBeginningOfSpeech() {
                    // User resumed talking — reset patience countdown!
                    silenceStartMs = 0L
                    onCountdown(0f, 0)
                }

                override fun onRmsChanged(rmsdB: Float) {
                    if (rmsdB > 2.8f) {
                        silenceStartMs = 0L
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    scheduleSilenceCheck()
                }

                override fun onError(error: Int) {
                    if (!isActive) return
                    val text = combinedText()
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            if (text.isNotBlank()) {
                                scheduleSilenceCheck()
                                // Keep session alive gently in Patient/Manual mode so they can continue speaking
                                if (prefs.listeningMode != ListeningMode.FAST &&
                                    System.currentTimeMillis() - totalListenStartMs < maxSessionMs - 2000L
                                ) {
                                    mainHandler.postDelayed({ if (isActive) launchRecognizer() }, 180L)
                                }
                            } else if (System.currentTimeMillis() - totalListenStartMs >= 8000L) {
                                stopInternal(clearBuffer = true)
                                onError("আমি কিছু শুনতে পাইনি। আবার ট্যাপ করে বলুন।")
                            } else {
                                mainHandler.postDelayed({ if (isActive) launchRecognizer() }, 200L)
                            }
                        }
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                            // Auto-retry quietly after a short breather instead of failing with "Voice service busy"!
                            if (busyRetryCount < 2) {
                                busyRetryCount++
                                mainHandler.postDelayed({ if (isActive) launchRecognizer() }, 650L)
                            } else {
                                stopInternal(clearBuffer = true)
                                onError("মাইক একটু ব্যস্ত — দয়া করে আবার ট্যাপ করুন।")
                            }
                        }
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            stopInternal(clearBuffer = true)
                            onError("Microphone permission is needed so Bondhu can hear you.")
                        }
                        else -> {
                            if (text.isNotBlank()) finishNow()
                            else {
                                stopInternal(clearBuffer = true)
                                onError("মাইক শুনতে পারেনি। আবার ট্যাপ করে বলুন।")
                            }
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (!isActive) return
                    val piece = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (piece.isNotBlank()) {
                        accumulatedText = listOf(accumulatedText, piece)
                            .filter { it.isNotBlank() }
                            .joinToString(" ")
                        currentChunkText = ""
                        onPartial(combinedText())
                    }
                    scheduleSilenceCheck()

                    // In Patient / Manual mode, keep listening seamlessly in case the elder pauses to think
                    val elapsedSession = System.currentTimeMillis() - totalListenStartMs
                    if (prefs.listeningMode != ListeningMode.FAST && elapsedSession < maxSessionMs - 2500L) {
                        mainHandler.postDelayed({ if (isActive) launchRecognizer() }, 150L)
                    } else if (prefs.listeningMode == ListeningMode.FAST && combinedText().isNotBlank()) {
                        scheduleSilenceCheck()
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!isActive) return
                    val piece = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (piece.isNotBlank()) {
                        currentChunkText = piece
                        silenceStartMs = 0L
                        onPartial(combinedText())
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            recognizer = sr

            val chosenLocale = activeLocaleOverride ?: prefs.languagePref.speechLocale
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, chosenLocale)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, chosenLocale)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            }
            sr.startListening(intent)
        } catch (_: Exception) {
            stopInternal(clearBuffer = true)
            onError("Could not start microphone. Please try again.")
        }
    }

    private fun scheduleSilenceCheck() {
        val text = combinedText()
        if (text.isBlank()) return
        val base = prefs.listeningMode.silenceTimeoutMs
        val extra = if (ContextCoordinator.looksUnfinished(text)) {
            prefs.listeningMode.graceExtensionMs
        } else {
            0L
        }
        activeTimeoutMs = base + extra
        if (silenceStartMs == 0L) {
            silenceStartMs = System.currentTimeMillis()
        }
    }

    private fun combinedText(): String =
        listOf(accumulatedText, currentChunkText)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" ")

    private fun stopInternal(clearBuffer: Boolean) {
        isActive = false
        mainHandler.removeCallbacks(tickRunnable)
        silenceStartMs = 0L
        onCountdown(0f, 0)
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
        if (clearBuffer) {
            accumulatedText = ""
            currentChunkText = ""
        }
    }
}

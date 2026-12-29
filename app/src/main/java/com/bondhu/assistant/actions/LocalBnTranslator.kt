package com.bondhu.assistant.actions

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 100% On-Device Offline Bengali -> English Translator powered by Google ML Kit.
 * - ~30 MB model downloaded once on first internet connection and cached forever on phone
 * - Runs in ~20ms locally with zero AI API credits and zero privacy leak
 * - Preserves Bondhu's ability to match natural Bengali sentences OFFLINE!
 */
class LocalBnTranslator {

    private var translator: Translator? = null
    private val _status = MutableStateFlow("Not ready yet")
    val status: StateFlow<String> = _status.asStateFlow()

    @Volatile
    private var isModelReady = false

    init {
        initTranslator()
    }

    private fun initTranslator() {
        try {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.BENGALI)
                .setTargetLanguage(TranslateLanguage.ENGLISH)
                .build()
            translator = Translation.getClient(options)
            downloadIfNeeded(allowMobileData = true)
        } catch (_: Exception) {
            _status.value = "Unavailable on this device"
        }
    }

    fun downloadIfNeeded(allowMobileData: Boolean = true) {
        val client = translator ?: return
        _status.value = "Preparing offline BN→EN pack (~30 MB)…"
        val conditions = if (allowMobileData) {
            DownloadConditions.Builder().build()
        } else {
            DownloadConditions.Builder().requireWifi().build()
        }
        client.downloadModelIfNeeded(conditions)
            .addOnSuccessListener {
                isModelReady = true
                _status.value = "Ready offline ✓"
            }
            .addOnFailureListener {
                isModelReady = false
                _status.value = "Waiting for internet (downloads once)"
            }
    }

    /** Translates Bengali text to English locally in ~20ms; returns null if model isn't ready yet. */
    suspend fun translateBnToEn(text: String): String? {
        if (!BengaliPhonetic.containsBengali(text)) return null
        val client = translator ?: return null
        if (!isModelReady) return null
        return suspendCancellableCoroutine { cont ->
            client.translate(text)
                .addOnSuccessListener { translated ->
                    if (cont.isActive) cont.resume(translated?.trim()?.takeIf { it.isNotBlank() })
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(null)
                }
        }
    }

    fun close() {
        try {
            translator?.close()
        } catch (_: Exception) {
        }
        translator = null
    }
}

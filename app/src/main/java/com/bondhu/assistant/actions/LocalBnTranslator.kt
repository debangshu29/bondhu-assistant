package com.bondhu.assistant.actions

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * v3.0 Zero-Bloat Replacement for Google ML Kit Translate (~50 MB APK bloat removed!).
 * Why removed:
 *   1. ML Kit added ~50 MB of native libraries + 30 MB model download on 4 GB phones
 *   2. It produced garbled translations ("stomach square in a stomach square") on noisy Bengali speech
 *   3. Gemini Vision + BengaliPhonetic + BilingualConfirm already understand Bengali/Banglish natively!
 * Keeps API compatibility cleanly so Family Setup UI compiles and stays tiny (~15 MB APK!).
 */
class LocalBnTranslator {

    private val _status = MutableStateFlow("Native Bengali mode (ML Kit bloat removed ✓)")
    val status: StateFlow<String> = _status.asStateFlow()

    @Suppress("UNUSED_PARAMETER")
    fun downloadIfNeeded(allowMobileData: Boolean = true) {
        _status.value = "Native Bengali mode (0 MB extra download ✓)"
    }

    suspend fun translateBnToEn(text: String): String? = null

    fun close() {}
}

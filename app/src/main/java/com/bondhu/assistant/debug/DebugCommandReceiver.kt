package com.bondhu.assistant.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.bondhu.assistant.BondhuApp
import com.bondhu.assistant.BuildConfig
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Emulator / QA-only command injector (STRICTLY active only in BuildConfig.DEBUG).
 * Zero UI clutter on your parents' phone! Lets automated QA type commands directly:
 *   adb shell am broadcast -a com.bondhu.assistant.DEBUG_CMD --es text "Open YouTube"
 *   adb shell am broadcast -a com.bondhu.assistant.DEBUG_VISION_TEST
 */
class DebugCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!BuildConfig.DEBUG) return
        val engine = (context.applicationContext as BondhuApp).engine
        when (intent.action) {
            ACTION_DEBUG_CMD -> {
                val cmd = intent.getStringExtra("text")?.trim().orEmpty()
                if (cmd.isNotBlank()) {
                    Log.i(TAG, "Injected command: $cmd")
                    engine.handleUserSpeech(cmd)
                }
            }
            ACTION_DEBUG_VISION_TEST -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.Main).launch {
                    try {
                        val svc = BondhuAccessibilityService.instance
                        if (svc == null) {
                            Log.w(TAG, "VISION_TEST: AccessibilityService not connected")
                        } else {
                            val frame = svc.captureVisionFrame(
                                vaultEntries = engine.vaultStore.loadEntries(),
                                cards = engine.vaultStore.loadCards()
                            )
                            if (frame == null) {
                                Log.w(TAG, "VISION_TEST: captureVisionFrame returned null")
                            } else {
                                Log.i(
                                    TAG,
                                    "VISION_TEST_OK pkg=${frame.packageName} size=${frame.widthPx}x${frame.heightPx} bytes=${frame.jpegBytesCount} marks=${frame.markCount} badges=${frame.badgeCount}"
                                )
                                // Save JPEG strictly in cacheDir so emulator QA can pull & visually inspect SoM boxes!
                                val out = java.io.File(context.cacheDir, "debug_som_frame.jpg")
                                out.writeBytes(android.util.Base64.decode(frame.jpegBase64, android.util.Base64.NO_WRAP))
                                Log.i(TAG, "VISION_TEST_SAVED path=${out.absolutePath}")
                            }
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "BondhuDebug"
        const val ACTION_DEBUG_CMD = "com.bondhu.assistant.DEBUG_CMD"
        const val ACTION_DEBUG_VISION_TEST = "com.bondhu.assistant.DEBUG_VISION_TEST"
    }
}

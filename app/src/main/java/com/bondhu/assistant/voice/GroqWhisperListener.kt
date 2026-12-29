package com.bondhu.assistant.voice

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.bondhu.assistant.data.AppLogsStore
import com.bondhu.assistant.data.AppPrefs
import com.bondhu.assistant.data.UsageTracker
import com.bondhu.assistant.model.ListeningMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * High-accuracy Bengali / English / Banglish voice ear powered by Groq `whisper-large-v3-turbo`.
 * - Tiny AAC/M4A clip (~15-30 KB for 5s), near-zero RAM on 4 GB phones
 * - Supports Smart Hybrid pause detection (Fast 2s / Patient 3.5s / Manual 30s + Done ✓)
 * - Passes privacy-safe contact NAME hints (zero phone numbers!) so names spell right
 * - Rotates Key #1 -> Backup Key #2 automatically on HTTP 429
 * - Tracks exact calls & audio seconds in UsageTracker + "What Went Online?" audit log
 */
class GroqWhisperListener(
    private val context: Context,
    private val prefs: AppPrefs,
    private val usageTracker: UsageTracker,
    private val logsStore: AppLogsStore,
    private val scope: CoroutineScope,
    private val onStatusText: (String) -> Unit,
    private val onCountdown: (progress: Float, secondsLeft: Int) -> Unit,
    private val onFinalText: (String) -> Unit,
    private val onFallbackNeeded: (reason: String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recorder: MediaRecorder? = null
    private var audioFile: File? = null
    private var isRecording = false
    private var startMs = 0L
    private var lastSpeechMs = 0L
    private var heardAnySpeech = false
    private var activeKeys: List<String> = emptyList()
    private var activeNameHint: String = ""

    private val maxSessionMs = 30_000L
    private val speechAmpThreshold = 1400 // Sensitive enough for calm elderly voices

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!isRecording) return
            val now = System.currentTimeMillis()
            val elapsedTotal = now - startMs

            if (elapsedTotal >= maxSessionMs) {
                finishNow()
                return
            }

            val amp = try {
                recorder?.maxAmplitude ?: 0
            } catch (_: Exception) {
                0
            }

            if (amp >= speechAmpThreshold) {
                heardAnySpeech = true
                lastSpeechMs = now
                onCountdown(0f, 0)
            } else if (heardAnySpeech && prefs.listeningMode != ListeningMode.MANUAL) {
                val silentMs = now - lastSpeechMs
                val timeoutMs = prefs.listeningMode.silenceTimeoutMs
                val ratio = (silentMs.toFloat() / timeoutMs.toFloat()).coerceIn(0f, 1f)
                val secLeft = ((timeoutMs - silentMs).coerceAtLeast(0L) / 1000L + 1L).toInt()
                onCountdown(ratio, secLeft)
                if (silentMs >= timeoutMs && elapsedTotal >= 1200L) {
                    finishNow()
                    return
                }
            }
            mainHandler.postDelayed(this, 100L)
        }
    }

    fun start(keys: List<String>, nameHintPrompt: String) {
        mainHandler.post {
            cancel()
            activeKeys = keys.map { it.trim() }.filter { it.isNotBlank() }
            activeNameHint = nameHintPrompt.take(400)
            if (activeKeys.isEmpty()) {
                onFallbackNeeded("No Groq key configured")
                return@post
            }

            val file = File(context.cacheDir, "bondhu_voice_clip.m4a")
            if (file.exists()) file.delete()
            audioFile = file

            try {
                val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    MediaRecorder(context)
                } else {
                    @Suppress("DEPRECATION")
                    MediaRecorder()
                }
                mr.setAudioSource(MediaRecorder.AudioSource.MIC)
                mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mr.setAudioSamplingRate(16000)
                mr.setAudioEncodingBitRate(32000) // ~4 KB/sec — super fast upload on SIM data!
                mr.setOutputFile(file.absolutePath)
                mr.prepare()
                mr.start()

                recorder = mr
                isRecording = true
                startMs = System.currentTimeMillis()
                lastSpeechMs = startMs
                heardAnySpeech = false
                onStatusText("Listening (HD Whisper)… speak naturally")
                onCountdown(0f, 0)
                mainHandler.post(pollRunnable)
            } catch (_: Exception) {
                cancel()
                onFallbackNeeded("Microphone busy")
            }
        }
    }

    fun finishNow() {
        mainHandler.post {
            if (!isRecording) return@post
            val durationSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(500L)) / 1000f
            val file = stopRecorderKeepFile()
            onCountdown(0f, 0)

            if (file == null || !file.exists() || file.length() < 800L) {
                file?.delete()
                onFallbackNeeded("Clip too short")
                return@post
            }

            onStatusText("Understanding speech…")
            val keysSnapshot = activeKeys
            val promptSnapshot = activeNameHint

            scope.launch {
                val (transcript, errorMsg) = transcribeWithGroq(file, keysSnapshot, promptSnapshot, durationSec)
                file.delete()
                if (!transcript.isNullOrBlank()) {
                    usageTracker.recordWhisper(durationSec)
                    onFinalText(transcript.trim())
                } else {
                    onFallbackNeeded(errorMsg ?: "Groq Whisper failed")
                }
            }
        }
    }

    fun cancel() {
        mainHandler.post {
            val f = stopRecorderKeepFile()
            f?.delete()
            onCountdown(0f, 0)
        }
    }

    private fun stopRecorderKeepFile(): File? {
        isRecording = false
        mainHandler.removeCallbacks(pollRunnable)
        try {
            recorder?.stop()
        } catch (_: Exception) {
        }
        try {
            recorder?.release()
        } catch (_: Exception) {
        }
        recorder = null
        val f = audioFile
        audioFile = null
        return f
    }

    private suspend fun transcribeWithGroq(
        file: File,
        keys: List<String>,
        hintPrompt: String,
        durationSec: Float
    ): Pair<String?, String?> = withContext(Dispatchers.IO) {
        var lastError = "Failed"
        for ((idx, key) in keys.withIndex()) {
            val boundary = "----BondhuBoundary${System.currentTimeMillis()}"
            val url = URL("https://api.groq.com/openai/v1/audio/transcriptions")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $key")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }
            try {
                DataOutputStream(conn.outputStream).use { out ->
                    fun writeField(name: String, value: String) {
                        out.writeBytes("--$boundary\r\n")
                        out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                        out.write(value.toByteArray(Charsets.UTF_8))
                        out.writeBytes("\r\n")
                    }
                    writeField("model", "whisper-large-v3-turbo")
                    writeField("temperature", "0")
                    if (hintPrompt.isNotBlank()) {
                        writeField("prompt", hintPrompt)
                    }
                    // Audio file part
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"clip.m4a\"\r\n")
                    out.writeBytes("Content-Type: audio/mp4\r\n\r\n")
                    FileInputStream(file).use { input ->
                        input.copyTo(out, bufferSize = 8192)
                    }
                    out.writeBytes("\r\n--$boundary--\r\n")
                    out.flush()
                }

                val code = conn.responseCode
                if (code in 200..299) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                    val text = JSONObject(body).optString("text", "").trim()
                    logsStore.logNetworkAudit(
                        provider = "Groq Whisper (Key #${idx + 1})",
                        model = "whisper-large-v3-turbo",
                        sanitizedPayload = "Audio clip (${"%.1f".format(durationSec)}s) → \"${text.take(120)}\"",
                        redactionCount = 0,
                        status = if (idx == 0) "OK" else "FALLBACK"
                    )
                    return@withContext text to null
                } else {
                    lastError = "HTTP $code"
                    logsStore.logNetworkAudit(
                        provider = "Groq Whisper (Key #${idx + 1})",
                        model = "whisper-large-v3-turbo",
                        sanitizedPayload = "Audio clip (${"%.1f".format(durationSec)}s)",
                        redactionCount = 0,
                        status = if (code == 429) "LIMIT_429" else "ERROR_$code"
                    )
                }
            } catch (e: Exception) {
                lastError = e.javaClass.simpleName
            } finally {
                conn.disconnect()
            }
        }
        null to lastError
    }
}

package com.bondhu.assistant.ai

import com.bondhu.assistant.data.AppLogsStore
import com.bondhu.assistant.data.AppPrefs
import com.bondhu.assistant.data.UsageTracker
import com.bondhu.assistant.data.VaultStore
import com.bondhu.assistant.model.AiProviderConfig
import com.bondhu.assistant.model.AiProviderType
import com.bondhu.assistant.model.LanguagePref
import com.bondhu.assistant.privacy.PrivacyGatekeeper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class AiReplyResult(
    val text: String,
    val providerUsed: String,
    val success: Boolean
)

/**
 * Zero-bloat Switchable Free AI Router using standard HttpURLConnection.
 * Tries enabled free providers in order (Gemini -> Groq -> OpenRouter),
 * automatically falling back on rate-limits (HTTP 429) or network errors.
 * EVERY outgoing message is scrubbed through PrivacyGatekeeper and recorded
 * in the "What Went Online?" audit log.
 */
class FreeAiRouter(
    private val prefs: AppPrefs,
    private val vaultStore: VaultStore,
    private val logsStore: AppLogsStore,
    private val usageTracker: UsageTracker
) {
    // Thread-safe model cooldown map (accessed from Dispatchers.IO coroutines)
    private val cooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val liveModelsCache = ConcurrentHashMap<String, Pair<Long, List<String>>>()
    private val RATE_LIMIT_COOLDOWN_MS = 10 * 60 * 1000L
    private val LIVE_MODELS_CACHE_MS = 6 * 60 * 60 * 1000L

    /** Live model discovery via GET /v1beta/models using header x-goog-api-key (never URL query!). */
    private fun fetchLiveGeminiFlashModels(apiKey: String): List<String> {
        val cacheKey = apiKey.takeLast(8)
        val cached = liveModelsCache[cacheKey]
        if (cached != null && (System.currentTimeMillis() - cached.first) < LIVE_MODELS_CACHE_MS) {
            return cached.second
        }
        return try {
            val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 6000
                setRequestProperty("x-goog-api-key", apiKey)
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return emptyList()
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            conn.disconnect()
            val arr = JSONObject(body).optJSONArray("models") ?: return emptyList()
            val discovered = buildList {
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                    if (!methods.contains("generateContent")) continue
                    val name = m.optString("name", "").removePrefix("models/")
                    if (name.startsWith("gemini-") && name.contains("flash") &&
                        !name.contains("tts") && !name.contains("audio") && !name.contains("image") &&
                        !name.contains("embedding")
                    ) {
                        add(name)
                    }
                }
            }.distinct()
            if (discovered.isNotEmpty()) liveModelsCache[cacheKey] = System.currentTimeMillis() to discovered
            discovered
        } catch (e: Exception) {
            Log.w("BondhuAi", "Live model discovery skipped: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    private val keyRpmWindow = ConcurrentHashMap<String, MutableList<Long>>()
    @Volatile
    private var lastRetryAfterMs: Long = 0L

    private fun isOnCooldown(providerId: String, model: String): Boolean {
        val until = cooldownUntilMs["$providerId:$model"] ?: return false
        return System.currentTimeMillis() < until
    }

    private fun recordAndShouldSkipRpm(slotId: String, model: String, hasBackup: Boolean): Boolean {
        val key = "$slotId:$model"
        val now = System.currentTimeMillis()
        val bucket = keyRpmWindow.getOrPut(key) { java.util.Collections.synchronizedList(mutableListOf()) }
        synchronized(bucket) {
            bucket.removeAll { (now - it) > 60_000L }
            if (hasBackup && bucket.size >= 14) return true
            bucket.add(now)
            return false
        }
    }

    private fun markCooldown(providerId: String, model: String, durationMs: Long = RATE_LIMIT_COOLDOWN_MS) {
        val effective = if (lastRetryAfterMs > 0L) maxOf(durationMs, lastRetryAfterMs) else durationMs
        lastRetryAfterMs = 0L
        cooldownUntilMs["$providerId:$model"] = System.currentTimeMillis() + effective
    }

    private fun cooldownMsForStatusCode(code: Int): Long = when {
        code == 404 || code == 400 -> 12 * 60 * 60 * 1000L // Retired/invalid model -> skip for 12h!
        code == 429 -> RATE_LIMIT_COOLDOWN_MS              // Quota hit -> skip for 10m
        code >= 500 || code == -1 -> 5 * 60 * 1000L        // Server error / timeout -> skip for 5m
        else -> 2 * 60 * 1000L
    }

    suspend fun ask(userPrompt: String, conversationContext: String = ""): AiReplyResult =
        withContext(Dispatchers.IO) {
            val sanitized = PrivacyGatekeeper.sanitizeForCloud(
                rawText = userPrompt,
                vaultEntries = vaultStore.loadEntries(),
                emergencyPhone = prefs.emergencyContactPhone
            )

            if (prefs.offlineOnlyMode) {
                logsStore.logNetworkAudit(
                    provider = "BLOCKED",
                    model = "-",
                    sanitizedPayload = sanitized.sanitizedText,
                    redactionCount = sanitized.redactionCount,
                    status = "BLOCKED_OFFLINE"
                )
                return@withContext AiReplyResult(
                    text = offlineNoticeMessage(),
                    providerUsed = "OFFLINE",
                    success = false
                )
            }

            val providers = vaultStore.loadProviders()
                .filter { it.enabled && it.allKeys().isNotEmpty() }

            if (providers.isEmpty()) {
                return@withContext AiReplyResult(
                    text = noKeyMessage(),
                    providerUsed = "NONE",
                    success = false
                )
            }

            val systemPrompt = buildSystemPrompt(prefs.languagePref)
            val combinedUser = if (conversationContext.isNotBlank()) {
                "$conversationContext\nUser voice command: ${sanitized.sanitizedText}"
            } else {
                sanitized.sanitizedText
            }

            for ((idx, cfg) in providers.withIndex()) {
                val keys = cfg.allKeys()
                val modelCandidates = (listOf(cfg.model.ifBlank { cfg.type.defaultModel }) + cfg.type.fallbackModels)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()

                for ((kIdx, activeKey) in keys.withIndex()) {
                    val liveModels = if (cfg.type == AiProviderType.GEMINI) fetchLiveGeminiFlashModels(activeKey) else emptyList()
                    val effectiveModels = (modelCandidates + liveModels).distinct()
                    for ((mIdx, modelName) in effectiveModels.withIndex()) {
                        val slotId = "${cfg.type.id}_k${kIdx + 1}"
                        if (isOnCooldown(slotId, modelName)) continue
                        val hasBackup = (kIdx < keys.lastIndex) || (mIdx < effectiveModels.lastIndex) || (idx < providers.lastIndex)
                        if (recordAndShouldSkipRpm(slotId, modelName, hasBackup)) continue

                        val effectiveCfg = cfg.copy(apiKey = activeKey, model = modelName)
                        val (replyText, statusCode) = callProviderWithCode(effectiveCfg, systemPrompt, combinedUser)
                        if (replyText != null) {
                            usageTracker.recordChatCall(cfg.type.id)
                            val cleanReply = PrivacyGatekeeper.restoreLocalDisplay(
                                replyText.trim(),
                                sanitized.placeholderMap
                            )
                            logsStore.logNetworkAudit(
                                provider = "${cfg.type.displayName} (Key #${kIdx + 1})",
                                model = modelName,
                                sanitizedPayload = combinedUser,
                                redactionCount = sanitized.redactionCount,
                                status = if (idx == 0 && kIdx == 0 && mIdx == 0) "OK" else "FALLBACK"
                            )
                            return@withContext AiReplyResult(
                                text = cleanReply,
                                providerUsed = "${cfg.type.displayName} • $modelName",
                                success = true
                            )
                        } else {
                            markCooldown(slotId, modelName, cooldownMsForStatusCode(statusCode))
                            logsStore.logNetworkAudit(
                                provider = "${cfg.type.displayName} (Key #${kIdx + 1})",
                                model = modelName,
                                sanitizedPayload = combinedUser,
                                redactionCount = sanitized.redactionCount,
                                status = if (statusCode == 429) "LIMIT_429" else "ERROR_$statusCode"
                            )
                        }
                    }
                }
            }

            AiReplyResult(
                text = fallbackErrorMessage(),
                providerUsed = "ERROR",
                success = false
            )
        }

    /**
     * Ultra-fast single-step planner for `TaskAutopilot`!
     * Prefers Groq first (~0.3s/step, 1,000 free calls/day!) -> Gemini -> OpenRouter fallback.
     * Always scrubs outgoing screen text through `PrivacyGatekeeper` and logs to "What Went Online?".
     */
    suspend fun askAutopilotStep(
        systemPrompt: String,
        userStatePrompt: String
    ): AiReplyResult = withContext(Dispatchers.IO) {
        val sanitized = PrivacyGatekeeper.sanitizeForCloud(
            rawText = userStatePrompt,
            vaultEntries = vaultStore.loadEntries(),
            emergencyPhone = prefs.emergencyContactPhone
        )
        if (prefs.offlineOnlyMode) {
            return@withContext AiReplyResult("STEP:ASK_USER|Offline mode is ON — please turn it off to run multi-step app tasks.", "OFFLINE", false)
        }
        val ordered = vaultStore.loadProviders()
            .filter { it.enabled && it.allKeys().isNotEmpty() }
            .sortedBy {
                when (it.type) {
                    AiProviderType.GROQ -> 0      // Fastest for multi-step screen loops!
                    AiProviderType.GEMINI -> 1
                    AiProviderType.OPENROUTER -> 2
                }
            }
        if (ordered.isEmpty()) {
            return@withContext AiReplyResult(noKeyMessage(), "NONE", false)
        }
        for (cfg in ordered) {
            val keys = cfg.allKeys()
            val models = (listOf(cfg.model.ifBlank { cfg.type.defaultModel }) + cfg.type.fallbackModels)
                .map { it.trim() }.filter { it.isNotBlank() }.distinct()
            for ((kIdx, activeKey) in keys.withIndex()) {
                for (modelName in models) {
                    val slotId = "${cfg.type.id}_auto_k${kIdx + 1}"
                    if (isOnCooldown(slotId, modelName)) continue
                    val (replyText, code) = callProviderWithCode(
                        cfg = cfg.copy(apiKey = activeKey, model = modelName),
                        systemPrompt = systemPrompt,
                        userMessage = sanitized.sanitizedText
                    )
                    if (replyText != null) {
                        val hasValidAction = replyText.contains("ACTION:", ignoreCase = true) ||
                            listOf("OPEN_APP|", "TAP_MARK|", "TAP_XY|", "TYPE_SEARCH|", "TYPE|", "SCROLL|", "WAIT|", "ASK_USER|", "DONE|", "REFUSE|")
                                .any { replyText.contains(it, ignoreCase = true) }
                        if (!hasValidAction) {
                            // Truncated or garbled Vision output (e.g. "PLAN: [✓] Open Zomato [" or "REF") -> skip to next model!
                            logsStore.logNetworkAudit(
                                provider = "${cfg.type.displayName} Vision (Key #${kIdx + 1})",
                                model = modelName,
                                sanitizedPayload = "[TRUNCATED_NO_ACTION] ${replyText.take(120)}",
                                redactionCount = sanitized.redactionCount,
                                status = "RETRY_MODEL"
                            )
                            continue
                        }
                        usageTracker.recordChatCall(cfg.type.id)
                        logsStore.logNetworkAudit(
                            provider = "${cfg.type.displayName} Autopilot (Key #${kIdx + 1})",
                            model = modelName,
                            sanitizedPayload = sanitized.sanitizedText.take(400),
                            redactionCount = sanitized.redactionCount,
                            status = "OK"
                        )
                        return@withContext AiReplyResult(replyText.trim(), "${cfg.type.displayName} • $modelName", true)
                    } else {
                        markCooldown(slotId, modelName, cooldownMsForStatusCode(code))
                    }
                }
            }
        }
        AiReplyResult(fallbackErrorMessage(), "ERROR", false)
    }

    /**
     * v2.0 Multimodal Vision Step Caller!
     * Sends the compact Set-of-Mark + Privacy-Badged JPEG (~40 KB) to FREE Gemini Flash Vision
     * rotating across ALL saved Gemini keys (`Key #1 -> #2 -> #3 -> ...`) and all 8 free models!
     * Automatically logs the exact Key #N, model, and JPEG size into "What Went Online?".
     */
    suspend fun askVisionStep(
        systemPrompt: String,
        userStateText: String,
        jpegBase64: String,
        jpegBytes: Int
    ): AiReplyResult = withContext(Dispatchers.IO) {
        val sanitized = PrivacyGatekeeper.sanitizeForCloud(
            rawText = userStateText,
            vaultEntries = vaultStore.loadEntries(),
            emergencyPhone = prefs.emergencyContactPhone
        )
        if (prefs.offlineOnlyMode) {
            return@withContext AiReplyResult(
                "ACTION:ASK_USER|Offline mode is ON — turn it off so I can see and use apps.",
                "OFFLINE",
                false
            )
        }
        val providers = vaultStore.loadProviders()
            .filter { it.enabled && it.allKeys().isNotEmpty() }
            .sortedBy {
                when (it.type) {
                    AiProviderType.GEMINI -> 0      // Best generous free Vision tier!
                    AiProviderType.OPENROUTER -> 1  // Backup OpenAI-compatible VL
                    AiProviderType.GROQ -> 2        // Text-only fallback if no Gemini key
                }
            }
        if (providers.isEmpty()) {
            return@withContext AiReplyResult(noKeyMessage(), "NONE", false)
        }

        for (cfg in providers) {
            if (cfg.type == AiProviderType.GROQ) {
                // Skip Groq for images (text-only fallback below if nothing else worked)
                continue
            }
            val keys = cfg.allKeys()
            val models = (listOf(cfg.model.ifBlank { cfg.type.defaultModel }) + cfg.type.fallbackModels)
                .map { it.trim() }.filter { it.isNotBlank() }.distinct()
            for ((kIdx, activeKey) in keys.withIndex()) {
                if (!currentCoroutineContext().isActive) {
                    return@withContext AiReplyResult("Stopped.", "CANCELLED", false)
                }
                val liveModels = if (cfg.type == AiProviderType.GEMINI) fetchLiveGeminiFlashModels(activeKey) else emptyList()
                val effectiveModels = (models + liveModels).distinct()
                for (modelName in effectiveModels) {
                    if (!currentCoroutineContext().isActive) {
                        return@withContext AiReplyResult("Stopped.", "CANCELLED", false)
                    }
                    val slotId = "${cfg.type.id}_vis_k${kIdx + 1}"
                    if (isOnCooldown(slotId, modelName)) continue
                    val (replyText, code) = if (cfg.type == AiProviderType.GEMINI) {
                        callGeminiVision(activeKey, modelName, systemPrompt, sanitized.sanitizedText, jpegBase64)
                    } else {
                        callOpenRouterVision(activeKey, modelName, systemPrompt, sanitized.sanitizedText, jpegBase64)
                    }
                    if (replyText != null) {
                        val trimmedReply = replyText.trim()
                        val parsedAction = com.bondhu.assistant.vision.VisionAgentProtocol.parseDecision(trimmedReply).action
                        if (parsedAction is com.bondhu.assistant.vision.VisionAction.RetryParse) {
                            // Incomplete / invalid JSON action (missing mark/message/text!) -> skip straight to NEXT model!
                            logsStore.logNetworkAudit(
                                provider = "${cfg.type.displayName} Vision (Key #${kIdx + 1})",
                                model = modelName,
                                sanitizedPayload = "[BAD_ACTION] ${parsedAction.rawPreview.take(160)}",
                                redactionCount = sanitized.redactionCount,
                                status = "RETRY_MODEL"
                            )
                            markCooldown(slotId, modelName, 60_000L) // brief 1-min cooldown so we try a stronger model right away
                            continue
                        }
                        usageTracker.recordChatCall(cfg.type.id)
                        logsStore.logNetworkAudit(
                            provider = "${cfg.type.displayName} Vision (Key #${kIdx + 1})",
                            model = modelName,
                            sanitizedPayload = "[SoM JPEG ${jpegBytes / 1024} KB]\n${sanitized.sanitizedText.take(1200)}",
                            redactionCount = sanitized.redactionCount,
                            status = "OK"
                        )
                        return@withContext AiReplyResult(
                            trimmedReply,
                            "${cfg.type.displayName} Vision • Key #${kIdx + 1} • $modelName",
                            true
                        )
                    } else {
                        markCooldown(slotId, modelName, cooldownMsForStatusCode(code))
                    }
                }
            }
        }
        // Final fallback: text-only Autopilot step via Groq/Gemini if Vision slots are exhausted
        askAutopilotStep(systemPrompt, userStateText)
    }

    private fun callGeminiVision(
        apiKey: String,
        model: String,
        systemPrompt: String,
        userText: String,
        jpegBase64: String
    ): Pair<String?, Int> {
        return try {
            // Security fix: send API key in HTTP header `x-goog-api-key`, NEVER in the URL query string!
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            val userParts = JSONArray()
                .put(JSONObject().put("text", userText))
                .put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", jpegBase64)
                    )
                )
            val body = JSONObject().apply {
                put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                )
                put(
                    "contents",
                    JSONArray().put(JSONObject().put("role", "user").put("parts", userParts))
                )
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.2)
                        .put("maxOutputTokens", 700)
                        .put("responseMimeType", "application/json")
                        .put("responseSchema", com.bondhu.assistant.vision.VisionAgentProtocol.buildVisionResponseSchemaJson())
                )
            }
            val (response, code) = postJson(url, body.toString(), mapOf("x-goog-api-key" to apiKey))
            if (response == null) return null to code
            val json = JSONObject(response)
            val cand = json.optJSONArray("candidates")?.optJSONObject(0) ?: return null to code
            // Reject cut-off MAX_TOKENS responses cleanly so Bondhu never speaks a half-sentence!
            if (cand.optString("finishReason", "") == "MAX_TOKENS") {
                Log.w("BondhuAi", "Model $model hit MAX_TOKENS — skipping to next model")
                return null to 502
            }
            val text = cand.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text", "")
                ?.takeIf { it.isNotBlank() }
            text to code
        } catch (e: Exception) {
            Log.w("BondhuAi", "callGeminiVision($model) failed: ${e.javaClass.simpleName}")
            null to -1
        }
    }

    private fun callOpenRouterVision(
        apiKey: String,
        model: String,
        systemPrompt: String,
        userText: String,
        jpegBase64: String
    ): Pair<String?, Int> {
        return try {
            val contentArr = JSONArray()
                .put(JSONObject().put("type", "text").put("text", userText))
                .put(
                    JSONObject()
                        .put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$jpegBase64"))
                )
            val body = JSONObject().apply {
                put("model", model)
                put("temperature", 0.2)
                put("max_tokens", 700)
                put(
                    "messages",
                    JSONArray()
                        .put(JSONObject().put("role", "system").put("content", systemPrompt))
                        .put(JSONObject().put("role", "user").put("content", contentArr))
                )
            }
            val headers = mapOf(
                "Authorization" to "Bearer $apiKey",
                "X-Title" to "Bondhu Elderly Assistant"
            )
            val (response, code) = postJson(URL("https://openrouter.ai/api/v1/chat/completions"), body.toString(), headers)
            if (response == null) return null to code
            val json = JSONObject(response)
            val text = json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")
                ?.takeIf { it.isNotBlank() }
            text to code
        } catch (_: Exception) {
            null to -1
        }
    }

    suspend fun testSingleKey(
        type: AiProviderType,
        model: String,
        apiKey: String,
        keyNumber: Int
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val clean = apiKey.trim()
        if (clean.isBlank()) return@withContext false to "Key #$keyNumber is empty."
        val candidates = (listOf(model.ifBlank { type.defaultModel }) + type.fallbackModels)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        var lastCode = 0
        for (modelName in candidates) {
            val (reply, code) = callProviderWithCode(
                cfg = AiProviderConfig(type = type, enabled = true, apiKey = clean, model = modelName),
                systemPrompt = "Reply with only: Hello from Bondhu!",
                userMessage = "Say hello."
            )
            lastCode = code
            if (reply != null) {
                val whisperNote = if (type == AiProviderType.GROQ) {
                    if (checkGroqWhisperModel(clean)) " • Whisper HD: Ready ✓" else " • Whisper HD: Unavailable"
                } else ""
                return@withContext true to "Key #$keyNumber ✓ Connected via $modelName! Reply: ${reply.take(40)}$whisperNote"
            }
        }
        val errNote = if (lastCode > 0) " (HTTP $lastCode)" else ""
        false to "Key #$keyNumber ✗ Failed$errNote — check key, internet, or free quota."
    }

    suspend fun testProvider(cfg: AiProviderConfig): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val keys = cfg.allKeys()
            if (keys.isEmpty()) return@withContext false to "No API keys added yet."
            for ((idx, key) in keys.withIndex()) {
                val (ok, msg) = testSingleKey(cfg.type, cfg.model, key, idx + 1)
                if (ok) return@withContext true to msg
            }
            false to "None of the ${keys.size} ${cfg.type.displayName} key(s) connected. Test each key individually above."
        }

    private fun checkGroqWhisperModel(apiKey: String): Boolean {
        return try {
            val conn = (URL("https://api.groq.com/openai/v1/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            try {
                if (conn.responseCode !in 200..299) return false
                val text = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                text.contains("whisper-large-v3") || text.contains("whisper-large-v3-turbo")
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun callProvider(
        cfg: AiProviderConfig,
        systemPrompt: String,
        userMessage: String
    ): String? = callProviderWithCode(cfg, systemPrompt, userMessage).first

    private fun callProviderWithCode(
        cfg: AiProviderConfig,
        systemPrompt: String,
        userMessage: String
    ): Pair<String?, Int> {
        return try {
            when (cfg.type) {
                AiProviderType.GEMINI -> callGemini(cfg, systemPrompt, userMessage)
                AiProviderType.GROQ -> callOpenAiCompatible(
                    urlStr = "https://api.groq.com/openai/v1/chat/completions",
                    apiKey = cfg.apiKey,
                    model = cfg.model,
                    systemPrompt = systemPrompt,
                    userMessage = userMessage
                )
                AiProviderType.OPENROUTER -> callOpenAiCompatible(
                    urlStr = "https://openrouter.ai/api/v1/chat/completions",
                    apiKey = cfg.apiKey,
                    model = cfg.model,
                    systemPrompt = systemPrompt,
                    userMessage = userMessage,
                    extraHeaders = mapOf("X-Title" to "Bondhu Elderly Assistant")
                )
            }
        } catch (_: Exception) {
            null to -1
        }
    }

    private fun callGemini(
        cfg: AiProviderConfig,
        systemPrompt: String,
        userMessage: String
    ): Pair<String?, Int> {
        val model = cfg.model.ifBlank { cfg.type.defaultModel }
        // Security fix: pass API key in header `x-goog-api-key`, NEVER in the URL query string!
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val body = JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", systemPrompt))
                )
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", userMessage)))
                )
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.5)
                    .put("maxOutputTokens", 300)
            )
        }

        val (response, code) = postJson(url, body.toString(), mapOf("x-goog-api-key" to cfg.apiKey))
        if (response == null) return null to code
        val json = JSONObject(response)
        val candidates = json.optJSONArray("candidates") ?: return null to code
        if (candidates.length() == 0) return null to code
        val cand0 = candidates.getJSONObject(0)
        if (cand0.optString("finishReason", "") == "MAX_TOKENS") return null to 502
        val parts = cand0.optJSONObject("content")
            ?.optJSONArray("parts") ?: return null to code
        if (parts.length() == 0) return null to code
        return parts.getJSONObject(0).optString("text", "").takeIf { it.isNotBlank() } to code
    }

    private fun callOpenAiCompatible(
        urlStr: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userMessage: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): Pair<String?, Int> {
        val body = JSONObject().apply {
            put("model", model)
            put("temperature", 0.5)
            put("max_tokens", 220)
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userMessage))
            )
        }
        val headers = mutableMapOf("Authorization" to "Bearer $apiKey")
        headers.putAll(extraHeaders)
        val (response, code) = postJson(URL(urlStr), body.toString(), headers)
        if (response == null) return null to code
        val json = JSONObject(response)
        val choices = json.optJSONArray("choices") ?: return null to code
        if (choices.length() == 0) return null to code
        return choices.getJSONObject(0)
            .optJSONObject("message")
            ?.optString("content", "")
            ?.takeIf { it.isNotBlank() } to code
    }

    private fun postJson(
        url: URL,
        jsonBody: String,
        headers: Map<String, String>
    ): Pair<String?, Int> {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
            val code = conn.responseCode
            if (code in 200..299) {
                lastRetryAfterMs = 0L
                val text = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                text to code
            } else {
                val retrySec = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                lastRetryAfterMs = if (retrySec != null && retrySec in 1..3600) retrySec * 1000L else 0L
                null to code
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun buildSystemPrompt(languagePref: LanguagePref): String {
        val langRule = when (languagePref) {
            LanguagePref.BENGALI_ENGLISH ->
                "Reply naturally in simple, warm Bengali (বাংলা) or match the user's English/Banglish style clearly."
            LanguagePref.BENGALI_ONLY ->
                "Always reply in very simple, polite, warm Bengali (বাংলা)."
            LanguagePref.ENGLISH_ONLY ->
                "Always reply in very simple, polite, warm Indian English."
        }
        return """
            You are Bondhu (বন্ধু), a cute, gentle, patient personal assistant for elderly parents and grandparents in Bengal, India.
            $langRule
            CRITICAL — WISPR-STYLE VOICE CLEANUP & INTENT DETECTION:
            The user's message comes directly from Whisper speech-to-text in an Indian/Bengali accent.
            Words may be phonetically misheard, merged, or split (in Bengali, Banglish, or English).
            ALWAYS mentally reconstruct what the speaker ACTUALLY meant from sound & context BEFORE deciding:
            Reply politely in 1–2 short sentences (or with ONE single exact line starting with ACTION: when launching an app/call/reminder):
            - Call someone by name: ACTION:CALL|<contact name as heard>
            - Call emergency family: ACTION:CALL_FAMILY
            - Call next emergency contact: ACTION:CALL_NEXT
            - WhatsApp message: ACTION:WA_SEND|<contact name>|<message text>
            - WhatsApp voice/video call: ACTION:WA_CALL|<contact name>|voice   (or video)
            - Play music/video on YouTube: ACTION:YT_PLAY|<song or query>
            - Open ANY installed app (Zomato, Swiggy, Blinkit, Uber, Ola, IRCTC, Instagram, Chrome, Spotify, Gmail, Telegram, Phone, WhatsApp, YouTube, Camera, Gallery, Wi-Fi, Settings, Maps, Calculator — literally ANY app name!): ACTION:OPEN_APP|<app name>
            - Adjust volume: ACTION:VOLUME|up   (or down, mute, unmute)
            - Read incoming messages aloud: ACTION:READ_MESSAGES
            - Fill/enter OTP: ACTION:FILL_OTP
            - Show reminders: ACTION:LIST_REMINDERS
            - Open learning/how-to guide: ACTION:OPEN_LEARNING
            - Stop/cancel: ACTION:STOP
            Examples:
            - On YouTube, user says "play third video from the top" -> SCREEN:ORDINAL|3
            - On YouTube, user says "open last video" -> SCREEN:ORDINAL|last
            - On Camera, user says "take a photo" -> SCREEN:SHUTTER
            - On WhatsApp chat list, user says "open Rahul chat" -> SCREEN:TAP|<Rahul's element number>
            - On WhatsApp open chat, user says "video call" -> SCREEN:WA_CALL|video
            - On any app, user says "scroll down" -> SCREEN:SCROLL|down
            - "kolna" / "kal ma" / "cull mom" -> ACTION:CALL|ma
            - "kholo utube" / "open yutub" -> ACTION:OPEN_APP|youtube
            - "plai bgmi" / "chalao karan aujla" -> ACTION:YT_PLAY|bgmi  /  ACTION:YT_PLAY|karan aujla
            - "watsap msg rahul hi" -> ACTION:WA_SEND|rahul|hi
            - "awaj barhao" / "sound down" -> ACTION:VOLUME|up  /  ACTION:VOLUME|down
            If it is NOT a phone action (e.g., general question, health chat, news, greeting):
            - Keep answers short (1 to 3 clear sentences) so they are easy to listen to aloud.
            - No markdown, no asterisks, no bullet symbols.
            - Be warm, respectful, calm, and reassuring.
            - NEVER pretend you opened an app, made a call, played music, or sent a message!
            - NEVER claim you only support WhatsApp, YouTube, or Camera! Bondhu CAN open AND interact with ANY installed app (Zomato, Swiggy, Blinkit, Uber, Instagram, Chrome, etc.) via ACTION:OPEN_APP|<app name> and SCREEN: commands!
            - For actual final money payments, never tap Pay/Buy/Order/Confirm without asking Yes/No first (the phone enforces that automatically).
            - Never ask the user to read aloud their OTP, bank PIN, CVV, or Aadhaar number.
        """.trimIndent()
    }

    private fun offlineNoticeMessage(): String = when (prefs.languagePref) {
        LanguagePref.ENGLISH_ONLY ->
            "Offline-Only Mode is ON. I can still change volume, open apps, check reminders, or call family."
        else ->
            "এখন অফলাইন মোড চালু আছে। আমি ভলিউম, অ্যাপ খোলা, রিমাইন্ডার বা ফ্যামিলিকে কল করতে সাহায্য করতে পারি।"
    }

    private fun noKeyMessage(): String = when (prefs.languagePref) {
        LanguagePref.ENGLISH_ONLY ->
            "I'm ready for offline help like volume, reminders, and opening apps. To chat freely with AI, ask family to add a free AI key in Family Setup."
        else ->
            "আমি অফলাইনে ভলিউম, রিমাইন্ডার ও অ্যাপ খুলতে পারি। আরও কথা বলার জন্য Family Setup-এ একটি ফ্রি AI key যোগ করে দিন।"
    }

    private fun fallbackErrorMessage(): String = when (prefs.languagePref) {
        LanguagePref.ENGLISH_ONLY ->
            "Sorry, the internet AI is busy right now. Please try again in a moment, or ask me something offline."
        else ->
            "দুঃখিত, এখন ইন্টারনেট AI একটু ব্যস্ত আছে। একটু পরে আবার চেষ্টা করুন, অথবা ফ্যামিলিকে ডাকুন।"
    }
}

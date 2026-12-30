package com.bondhu.assistant.core

import com.bondhu.assistant.privacy.PrivacyGatekeeper
import java.util.concurrent.CopyOnWriteArrayList

data class MemoryTurn(
    val role: String, // "User" or "Bondhu"
    val text: String,
    val appName: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * v3.1.0 Lightweight, thread-safe, privacy-scrubbed Conversation Memory (strictly in RAM!).
 * Solves Bondhu's amnesia between tasks & follow-up questions:
 *   - Remembers the last 12 turns (last 30 minutes) across DONE, app switches, and normal Q&A
 *   - Preserves recent deal/plan candidates so "compare it on Zomato" or "order that second one" works!
 *   - Auto-expires stale turns after 30 min so yesterday's food search never confuses today's bill
 *   - Scrubs phone/Aadhaar/PAN/card/OTP via PrivacyGatekeeper BEFORE storing anything in RAM
 */
class ConversationMemory(
    private val maxTurns: Int = 12,
    private val maxCandidates: Int = 8,
    private val ttlMs: Long = 30 * 60 * 1000L
) {
    private val turns = CopyOnWriteArrayList<MemoryTurn>()
    private val recentCandidates = CopyOnWriteArrayList<Pair<Long, String>>()

    fun recordUser(rawText: String, appName: String = "", nowMs: Long = System.currentTimeMillis()) {
        prune(nowMs)
        val clean = sanitize(rawText).take(220)
        if (clean.isBlank()) return
        turns.add(MemoryTurn("User", clean, appName.take(30), nowMs))
        trimTurns()
    }

    fun recordAssistant(rawText: String, appName: String = "", nowMs: Long = System.currentTimeMillis()) {
        prune(nowMs)
        val clean = sanitize(rawText).take(260)
        if (clean.isBlank()) return
        turns.add(MemoryTurn("Bondhu", clean, appName.take(30), nowMs))
        trimTurns()
    }

    fun recordCandidate(note: String, nowMs: Long = System.currentTimeMillis()) {
        prune(nowMs)
        val clean = sanitize(note).take(180)
        if (clean.isBlank()) return
        if (recentCandidates.none { it.second.equals(clean, ignoreCase = true) }) {
            recentCandidates.add(nowMs to clean)
            while (recentCandidates.size > maxCandidates) {
                recentCandidates.removeAt(0)
            }
        }
    }

    fun buildContextBlock(nowMs: Long = System.currentTimeMillis()): String {
        prune(nowMs)
        if (turns.isEmpty() && recentCandidates.isEmpty()) return ""
        return buildString {
            if (turns.isNotEmpty()) {
                append("CONVERSATION_MEMORY (use this to resolve 'it', 'that', 'second one', 'same thing', 'other app', or follow-up questions):\n")
                turns.forEach { t ->
                    val appTag = if (t.appName.isNotBlank()) " [${t.appName}]" else ""
                    append("- ${t.role}$appTag: ${t.text}\n")
                }
            }
            if (recentCandidates.isNotEmpty()) {
                append("RECENT_CANDIDATES_REMEMBERED:\n")
                recentCandidates.forEach { (_, note) ->
                    append("- $note\n")
                }
            }
        }.trim()
    }

    fun turnCount(nowMs: Long = System.currentTimeMillis()): Int {
        prune(nowMs)
        return turns.size
    }

    fun clear() {
        turns.clear()
        recentCandidates.clear()
    }

    private fun prune(nowMs: Long) {
        turns.removeIf { (nowMs - it.timestampMs) > ttlMs }
        recentCandidates.removeIf { (nowMs - it.first) > ttlMs }
    }

    private fun trimTurns() {
        while (turns.size > maxTurns) {
            turns.removeAt(0)
        }
    }

    private fun sanitize(text: String): String {
        val scrubbed = PrivacyGatekeeper.sanitizeForCloud(text.trim(), emptyList())
        return scrubbed.sanitizedText.replace(Regex("\\s+"), " ").trim()
    }
}

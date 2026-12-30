package com.bondhu.assistant.core

import android.content.Context
import android.util.Log
import com.bondhu.assistant.model.VaultEntry
import com.bondhu.assistant.privacy.PrivacyGatekeeper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AppLesson(
    val id: String,
    val packageName: String, // e.g. "com.application.zomato" or "global"
    val appLabel: String,
    val lessonText: String,
    val kind: String,        // NAVIGATION, ACTION_FIX, STUCK_AVOID, USER_CORRECTION, AI_LESSON
    val hitCount: Int = 1,
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Pure, unit-testable self-learning lesson book (NO weights retraining hype — real persistent app memory!).
 * Records what worked, what failed, and user corrections per app (100% privacy-scrubbed & capped at 60 items).
 * Top 5 relevant lessons are injected into VisionAgentRunner's prompt on every future run!
 */
class AppLessonsMemory(private val context: Context? = null) {

    private val inMemory = mutableListOf<AppLesson>()

    init {
        if (context != null) loadFromPrefs()
    }

    @Synchronized
    fun recordLesson(
        packageName: String,
        rawLesson: String,
        kind: String,
        vaultEntries: List<VaultEntry> = emptyList(),
        emergencyPhone: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): AppLesson? {
        val pkg = packageName.trim().lowercase().ifBlank { "global" }
        val cleanInput = rawLesson.trim().replace(Regex("\\s+"), " ").take(140)
        if (cleanInput.length < 8) return null
        // Strictly scrub phone numbers, Aadhaar, PAN, emails, cards, OTPs, and Vault values BEFORE saving!
        val scrubbed = PrivacyGatekeeper.sanitizeForCloud(
            rawText = cleanInput,
            vaultEntries = vaultEntries,
            emergencyPhone = emergencyPhone
        ).sanitizedText.trim()
        if (scrubbed.length < 8) return null

        val appLabel = friendlyLabel(pkg)
        val normKey = normalizeForDedupe(scrubbed)

        val existingIdx = inMemory.indexOfFirst {
            it.packageName == pkg && (normalizeForDedupe(it.lessonText) == normKey || isHighOverlap(it.lessonText, scrubbed))
        }
        val saved = if (existingIdx >= 0) {
            val prev = inMemory[existingIdx]
            prev.copy(
                lessonText = scrubbed,
                hitCount = prev.hitCount + 1,
                updatedAtMs = nowMs
            ).also { inMemory[existingIdx] = it }
        } else {
            AppLesson(
                id = UUID.randomUUID().toString(),
                packageName = pkg,
                appLabel = appLabel,
                lessonText = scrubbed,
                kind = kind,
                hitCount = 1,
                updatedAtMs = nowMs
            ).also { inMemory.add(it) }
        }

        // Enforce compact cap (keep highest-reinforced & newest lessons!)
        if (inMemory.size > MAX_LESSONS) {
            val sorted = inMemory.sortedWith(compareByDescending<AppLesson> { it.hitCount }.thenByDescending { it.updatedAtMs })
            inMemory.clear()
            inMemory.addAll(sorted.take(MAX_LESSONS))
        }
        persist()
        return saved
    }

    @Synchronized
    fun allLessons(): List<AppLesson> =
        inMemory.sortedWith(compareByDescending<AppLesson> { it.hitCount }.thenByDescending { it.updatedAtMs })

    @Synchronized
    fun deleteLesson(id: String) {
        inMemory.removeAll { it.id == id }
        persist()
    }

    @Synchronized
    fun clearAll() {
        inMemory.clear()
        persist()
    }

    @Synchronized
    fun formatForPrompt(currentPackage: String, maxItems: Int = 5): String {
        val pkg = currentPackage.trim().lowercase()
        val relevant = inMemory
            .filter { it.packageName == pkg || it.packageName == "global" }
            .sortedWith(
                compareByDescending<AppLesson> { if (it.packageName == pkg) 1 else 0 }
                    .thenByDescending { it.hitCount }
                    .thenByDescending { it.updatedAtMs }
            )
            .take(maxItems)
        if (relevant.isEmpty()) return ""
        return buildString {
            append("LEARNED_LESSONS_FROM_PAST_RUNS (do NOT repeat these mistakes!):\n")
            relevant.forEach { l ->
                val seen = if (l.hitCount > 1) " [${l.hitCount}×]" else ""
                append("- [${l.appLabel}] ${l.lessonText}$seen\n")
            }
        }.trim()
    }

    private fun friendlyLabel(pkg: String): String = when {
        pkg == "global" -> "All Apps"
        pkg.contains("zomato") -> "Zomato"
        pkg.contains("swiggy") -> "Swiggy"
        pkg.contains("flipkart") -> "Flipkart"
        pkg.contains("amazon") -> "Amazon"
        pkg.contains("ownly") -> "Ownly"
        pkg.contains("grofers") || pkg.contains("blinkit") -> "Blinkit"
        pkg.contains("zepto") -> "Zepto"
        pkg.contains("jiomart") -> "JioMart"
        pkg.contains("myjio") -> "MyJio"
        else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }.ifBlank { "App" }
    }

    private fun normalizeForDedupe(text: String): String =
        text.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun isHighOverlap(a: String, b: String): Boolean {
        val sa = normalizeForDedupe(a).split(" ").filter { it.length >= 4 }.toSet()
        val sb = normalizeForDedupe(b).split(" ").filter { it.length >= 4 }.toSet()
        if (sa.size < 3 || sb.size < 3) return false
        val shared = sa.intersect(sb).size
        return shared.toFloat() / minOf(sa.size, sb.size).toFloat() >= 0.72f
    }

    private fun loadFromPrefs() {
        val ctx = context ?: return
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LESSONS, "").orEmpty()
        if (raw.isBlank()) return
        try {
            val arr = JSONArray(raw)
            inMemory.clear()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                inMemory.add(
                    AppLesson(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        packageName = o.optString("packageName", "global"),
                        appLabel = o.optString("appLabel", "App"),
                        lessonText = o.optString("lessonText", ""),
                        kind = o.optString("kind", "AI_LESSON"),
                        hitCount = o.optInt("hitCount", 1).coerceAtLeast(1),
                        updatedAtMs = o.optLong("updatedAtMs", 0L)
                    )
                )
            }
        } catch (e: Exception) {
            Log.w("BondhuLessons", "Failed to load lessons: ${e.javaClass.simpleName}")
        }
    }

    private fun persist() {
        val ctx = context ?: return
        val arr = JSONArray()
        inMemory.forEach { l ->
            arr.put(JSONObject().apply {
                put("id", l.id)
                put("packageName", l.packageName)
                put("appLabel", l.appLabel)
                put("lessonText", l.lessonText)
                put("kind", l.kind)
                put("hitCount", l.hitCount)
                put("updatedAtMs", l.updatedAtMs)
            })
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_LESSONS, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "bondhu_lessons_mem"
        private const val KEY_LESSONS = "lessons_v1"
        private const val MAX_LESSONS = 60

        /** Detects negative/correction feedback from user replies so Bondhu auto-saves a CORRECTION lesson! */
        fun isUserCorrection(reply: String): Boolean {
            val low = reply.trim().lowercase()
            return listOf(
                "wrong", "not that", "not this", "no that", "mistake", "incorrect",
                "you chose wrong", "black price", "yellow price", "too expensive", "over budget",
                "ভুল", "ওটা না", "এটা না", "সেটা না", "ঠিক নয়", "বেশি দাম", "বাজেটের বাইরে"
            ).any { low.contains(it) }
        }
    }
}

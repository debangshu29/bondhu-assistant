package com.bondhu.assistant.actions

import java.util.Locale

data class SmartSearchPlan(
    val appName: String,
    val searchText: String,
    val wantsCheapest: Boolean,
    val minRating: Float?,
    val needsClarification: Boolean,
    val clarificationQuestion: String
)

/**
 * Phase 4 Smart Pre-Search Clarification & Visible Filtered Search Planner.
 * - Broad product searches (e.g. "open Amazon and search laptop") ask ONE helpful
 *   follow-up question first ("Any budget/brand preference? Or search just 'laptop'?")
 * - Qualified searches (e.g. "cheapest biryani 4+ rating on Zomato") go straight to
 *   visible search + sort/rating filter guidance!
 */
object SmartSearchAssistant {

    private val BROAD_PRODUCTS = setOf(
        "laptop", "phone", "mobile", "smartphone", "tv", "television",
        "fridge", "refrigerator", "ac", "washing machine", "watch", "smartwatch",
        "shoes", "shoe", "shirt", "saree", "kurta", "headphones", "earbuds", "tablet",
        "fan", "mixer", "microwave", "camera", "bag", "backpack", "bedsheet"
    )

    private val GENERIC_CONTINUE_PHRASES = setOf(
        "no", "no thanks", "nope", "nah", "না", "না থাক", "ঠিক আছে", "okay", "ok",
        "just search", "only", "anything", "skip", "search it", "go ahead", "শুধু", "যেকোনো"
    )

    fun isGenericContinueAnswer(reply: String): Boolean {
        val low = reply.trim().lowercase(Locale.ROOT)
        return low in GENERIC_CONTINUE_PHRASES ||
            low.startsWith("no just") || low.startsWith("no only") || low.startsWith("just ") || low.startsWith("only ")
    }

    fun buildPlan(appName: String, rawQuery: String): SmartSearchPlan {
        val clean = rawQuery.trim()
        val low = clean.lowercase(Locale.ROOT)

        val wantsCheapest = low.contains("cheap") || low.contains("lowest") ||
            low.contains("low price") || low.contains("budget") ||
            low.contains("সস্তা") || low.contains("কম দাম")

        val minRating = extractMinRating(low)

        // Strip filter descriptors from the raw text sent to the app's search box
        val searchBoxText = clean
            .replace(Regex("""(?i)\b(?:cheapest|lowest\s+price|low\s+to\s+high|best|rating|rated|above|or\s+above|stars?|star|four|4\.0\+?|4\+|3\.5\+?|from\s+the|that\s+have|with|under\s+rs\.?\s*\d+)\b"""), " ")
            .replace(Regex("""(?i)(?:সস্তা|কম\s+দাম|স্টার)"""), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { clean }

        val words = searchBoxText.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
        val hasBudgetOrSpec = Regex("""(?i)(\d+\s*(?:k|gb|tb|inch|rs|₹|lakh)|under|below|above|hp|dell|lenovo|asus|apple|samsung|oneplus|realme|redmi|sony|lg|nike|adidas|veg|non[- ]?veg|chicken|mutton)""").containsMatchIn(low)
        val isBroad = words.size == 1 && words.first() in BROAD_PRODUCTS && !wantsCheapest && minRating == null && !hasBudgetOrSpec

        val question = if (isBroad) {
            "$appName-এ '${searchBoxText}' সার্চ করার আগে বলুন — কোনো নির্দিষ্ট budget, brand বা specification চাই? নাকি শুধু '$searchBoxText' লিখেই সার্চ করব?"
        } else {
            ""
        }

        return SmartSearchPlan(
            appName = appName.trim(),
            searchText = searchBoxText,
            wantsCheapest = wantsCheapest,
            minRating = minRating,
            needsClarification = isBroad,
            clarificationQuestion = question
        )
    }

    private fun extractMinRating(low: String): Float? {
        Regex("""(\d(?:\.\d)?)\s*\+""").find(low)?.let {
            return it.groupValues[1].toFloatOrNull()?.takeIf { r -> r in 1f..5f }
        }
        Regex("""(\d(?:\.\d)?)\s*(?:or\s+above|above|star|স্টার)""").find(low)?.let {
            return it.groupValues[1].toFloatOrNull()?.takeIf { r -> r in 1f..5f }
        }
        if (low.contains("four or above") || low.contains("four star") || low.contains("four plus")) return 4.0f
        if (low.contains("three point five") || low.contains("3.5")) return 3.5f
        return null
    }
}

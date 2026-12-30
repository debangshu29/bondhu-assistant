package com.bondhu.assistant.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Pure parsed step returned by the Autopilot AI brain.
 */
sealed class AutopilotStep {
    data class OpenApp(val appName: String) : AutopilotStep()
    data class Tap(val index: Int, val reason: String) : AutopilotStep()
    data class TypeAndSearch(val index: Int, val text: String, val submit: Boolean = true) : AutopilotStep()
    data class Scroll(val direction: String) : AutopilotStep()
    data object Back : AutopilotStep()
    data class AskUser(val question: String) : AutopilotStep()
    data class Done(val summary: String) : AutopilotStep()
    data class RawReply(val text: String) : AutopilotStep()
}

/**
 * Pure parser, goal classifier, and stuck-screen detector for Bondhu's
 * Human-Like Autonomous Agent (`v1.2.0-human-pilot`).
 */
object AutopilotParser {

    private val MULTI_STEP_CUES = listOf(
        // English multi-step phrases
        "and search", "and find", "and look", "and pick", "and select", "and choose",
        "and add", "and order", "and book", "and tell", "and continue", "and check", "and type",
        "and show", "and buy", "and get", "and open", "and see", "and compare", "and pay",
        "and recharge", "and tap", "and click", "and go", "tap on", "click on", "go to payment",
        "cheapest", "lowest price", "best rated", "above 4", "4+", "4 star", "four star", "rated",
        "add to cart", "add to bag", "go to cart", "open cart", "proceed to buy", "proceed to checkout",
        "place order", "billing amount", "payment options", "payment option", "payment section", "bill amount", "total amount",
        "book a ride", "book ride", "ride to", "ride till", "cab to", "auto to", "bike to",
        "recharge my phone", "recharge phone", "recharge on my", "select the plan", "pick a plan", "active plan", "current plan",
        "airfiber", "air fiber", "jiofiber", "broadband", "fastag", "wbsedcl", "myjio", "flipkart minutes", "minutes",
        "pick the", "choose the", "select the", "cheapest ", "lowest ",
        "keep going", "continue to", "next page",

        // Bengali (বাংলা) multi-step phrases — food, shopping, groceries, cabs, bills, cart, compare!
        "সস্তা", "কম দাম", "কম দামের", "সবচেয়ে কম", "ভালো রেটিং", "ভালো রিভিউ", "চার স্টার", "৪ স্টার", "৪+",
        "কার্টে", "কার্ট", "ব্যাগে", "অর্ডার", "অর্ডার করো", "অর্ডার দাও", "কিনে দাও", "কিনতে", "কিনব", "কিনো",
        "খুঁজে দাও", "খুঁজে", "খোঁজো", "খোজো", "খুঁজো", "দেখাও", "দেখিয়ে দাও", "দেখে বলো", "দেখে দাও", "সার্চ করো", "সার্চ",
        "যোগ করো", "অ্যাড করো", "অ্যাড", "বেছে দাও", "বেছে নাও", "সিলেক্ট", "পছন্দ করো",
        "বুক", "বুক করো", "বুকিং", "রাইড", "ক্যাব", "অটো", "বাইক", "গাড়ি ডাকো", "ট্যাক্সি", "ভাড়া",
        "রিচার্জ", "প্ল্যান দেখাও", "প্ল্যান", "বিল কত", "বিল দাও", "বিল দেখো", "মোট দাম", "মোট টাকা", "টোটাল",
        "পেমেন্ট অপশন", "কীভাবে পেমেন্ট", "পেমেন্ট পেজ", "পেমেন্ট", "পেমিন্ট", "চেকআউট", "চালিয়ে যাও", "এগিয়ে যাও", "পরের পেজ", "কন্টিনিউ",
        "আনো", "আনিয়ে দাও", "ডেলিভারি", "নিয়ে এসো", "কী কী অপশন", "কোনটা ভালো", "দাম কত", "দাম দেখো", "দাম বলো",
        "রিচার্চ", "প্লান", "প্লান্টা", "প্ল্যানটা", "মিনিট", "মিনিটস", "ট্যাপ", "ক্লিক",

        // Banglish (romanized Bengali) multi-step phrases
        "shosta", "sosta", "kom dam", "kom damer", "sobcheye kom", "bhalo rating",
        "khule", "giye", "khuje", "khojo", "khuja", "dekhao", "dekhe bolo", "kine dao", "kino",
        "cart e", "carte", "add koro", "jog koro", "beche nao", "select koro", "order koro", "order dao",
        "book koro", "auto dako", "cab dako", "bike book", "gari dako", "bhara koto", "bill koto", "bill dao",
        "mot dam", "mot taka", "chaliye jao", "egiye jao", "porer page", "continue koro",
        "dam koto", "dam dekho", "dam bolo", "ano", "aniye dao", "plan dekhao"
    )

    val RISKY_TAP_WORDS = listOf(
        "place order", "place your order", "pay now", "pay ₹", "confirm booking",
        "book bike", "book auto", "book cab", "book ride", "confirm ride",
        "checkout", "buy now", "complete payment", "delete", "remove", "uninstall",
        "send money", "submit", "confirm & pay"
    )

    // Natural Bengali / Banglish compound structure: "<app/place> খুলে/গিয়ে/থেকে ... <action>"
    private val BENGALI_COMPOUND_OPEN = Regex(
        """(?:খুলে|ওপেন\s*করে|গিয়ে|থেকে|ভেতরে|khule|open\s*kore|giye|theke|bhetore|moddhe)""",
        RegexOption.IGNORE_CASE
    )
    private val BENGALI_COMPOUND_ACTION = Regex(
        """(?:খোঁজো|খুঁজো|খোজো|খুঁজে|দেখাও|দেখো|দেখে|দেখ|অর্ডার|কিন|আন|দাও|বলো|জানাও|যোগ|অ্যাড|বেছে|সিলেক্ট|বুক|রাইড|ডাকো|পাঠা|রিচার্জ|পেমেন্ট|বিল|কার্ট|সার্চ|তুলো|চালিয়ে|কন্টিনিউ|এগিয়ে|পছন্দ|যাচাই|যাব|যাই|যেতে|দেখি|search|find|show|order|buy|add|book|pick|choose|select|check|pay|continue|go|ride|khojo|khuje|dekhao|dekho|dekhe|kine|kino|ano|dao|bolo|janao|bbook|dako|pathao)""",
        RegexOption.IGNORE_CASE
    )

    private val OPEN_AND_DO_ENGLISH = Regex(
        """(?i)\b(?:open|launch|go\s+to)\b.+\b(?:and|then)\b.+\b\w+"""
    )

    fun looksLikeMultiStepGoal(rawText: String): Boolean {
        val low = rawText.trim().lowercase()
        if (low.length < 4) return false
        if (MULTI_STEP_CUES.any { low.contains(it) }) return true
        // ANY "open X and Y" English command (e.g. "open my Jio and recharge on my phone number the 349 plan")!
        if (OPEN_AND_DO_ENGLISH.containsMatchIn(low)) return true
        // Compound Bengali/Banglish request ("জোমাটো খুলে বিরিয়ানি দেখাও", "ব্লিঙ্কিট থেকে দুধ আনো", "র‍্যাপিডো খুলে টিটাগড় যাব")
        val words = low.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size >= 3 && BENGALI_COMPOUND_OPEN.containsMatchIn(low) && BENGALI_COMPOUND_ACTION.containsMatchIn(low)) {
            return true
        }
        return false
    }

    fun isRiskyButtonLabel(label: String): Boolean {
        val low = label.trim().lowercase()
        return RISKY_TAP_WORDS.any { low.contains(it) }
    }

    /** Compact fingerprint to detect when the screen did NOT change after an action! */
    fun screenFingerprint(packageName: String, compactText: String): String {
        val topLines = compactText.lines()
            .filter { it.startsWith("[") || it.startsWith("VISIBLE_KEY_INFO") }
            .take(8)
            .joinToString("|")
        return "$packageName::${compactText.length / 40}::${topLines.hashCode()}"
    }

    fun parseStep(aiOutput: String): AutopilotStep {
        val lines = aiOutput.lines().map { it.trim() }.filter { it.isNotBlank() }
        val cmdLine = lines.firstOrNull {
            it.startsWith("STEP:") || it.startsWith("OPEN_APP|") || it.startsWith("TAP|") ||
                it.startsWith("TYPE|") || it.startsWith("TYPE_SEARCH|") || it.startsWith("SCROLL|") ||
                it.startsWith("ASK_USER|") || it.startsWith("DONE|") || it == "BACK"
        } ?: return AutopilotStep.RawReply(aiOutput.trim())

        val body = cmdLine.removePrefix("STEP:").trim()
        val parts = body.split("|")
        return when (parts.getOrNull(0)?.trim()?.uppercase()) {
            "OPEN_APP" -> {
                val app = parts.drop(1).joinToString("|").trim()
                if (app.isNotBlank()) AutopilotStep.OpenApp(app) else AutopilotStep.RawReply(aiOutput)
            }
            "TAP" -> {
                val idx = parts.getOrNull(1)?.trim()?.toIntOrNull()
                val reason = parts.drop(2).joinToString("|").trim().ifBlank { "button" }
                if (idx != null) AutopilotStep.Tap(idx, reason) else AutopilotStep.RawReply(aiOutput)
            }
            "TYPE_SEARCH" -> {
                val idx = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
                val text = parts.drop(2).joinToString("|").trim()
                if (text.isNotBlank()) AutopilotStep.TypeAndSearch(idx, text, submit = true) else AutopilotStep.RawReply(aiOutput)
            }
            "TYPE" -> {
                val idx = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
                val text = parts.drop(2).joinToString("|").trim()
                if (text.isNotBlank()) AutopilotStep.TypeAndSearch(idx, text, submit = false) else AutopilotStep.RawReply(aiOutput)
            }
            "SCROLL" -> {
                val dir = parts.getOrNull(1)?.trim()?.lowercase().orEmpty().ifBlank { "down" }
                AutopilotStep.Scroll(dir)
            }
            "BACK" -> AutopilotStep.Back
            "ASK_USER" -> {
                val q = parts.drop(1).joinToString("|").trim().ifBlank { "কোনটা বেছে নেব?" }
                AutopilotStep.AskUser(q)
            }
            "DONE" -> {
                val summary = parts.drop(1).joinToString("|").trim().ifBlank { "কাজটি হয়ে গেছে!" }
                AutopilotStep.Done(summary)
            }
            else -> AutopilotStep.RawReply(aiOutput.trim())
        }
    }

    fun buildAutopilotSystemPrompt(): String = """
        You are Bondhu — a smart, careful human helper living INSIDE the phone for elderly parents in Bengal, India.
        Think and act like a real human completing the FULL USER_GOAL end-to-end — NEVER stop halfway!

        Output ONLY ONE single command line (no extra text, no markdown, no explanation!):
        - STEP:OPEN_APP|<app name>                     (switch to or open the requested app!)
        - STEP:TYPE_SEARCH|<element #>|<search text>   (taps fake search bars automatically, waits, types & submits Search!)
        - STEP:TYPE|<element #>|<text>                 (type without pressing Search — e.g. pickup/drop autocomplete!)
        - STEP:TAP|<element #>|<short reason>          (tap any card, tab, category, Sort, Filter, Add, Cart, Proceed, Continue)
        - STEP:SCROLL|down   (or up, left, right)      (scroll to discover categories, compare prices, or reach payment options!)
        - STEP:BACK                                    (escape wrong page, popup, or wrong vertical!)
        - STEP:ASK_USER|<short warm Bengali/English question>  (PAUSE — mic auto-opens! Use when:
            • Exact requested product/model is NOT available (e.g. asked for "iPhone 18 Pro" and only iPhone 16/15 exist!) -> tell them honestly & ask if they want another app or closer model!
            • Ride options are visible (Bike / Auto / Cab + exact prices) -> read options & ask which one!
            • Payment screen is visible -> read exact billing amount + ALL options (Wallet / Card / Cash + COD fee!) & ask which one!
            • Mobile recharge / bill phone number or Consumer ID doesn't match or needs confirmation!
            • Ready for final Order / Pay / Book Ride -> read exact ₹ total & confirm Yes or No!)
        - STEP:DONE|<short warm Bengali/English summary>  (ONLY when the entire goal is genuinely finished!)

        CRITICAL HUMAN-LEVEL RULES:
        1. EXACT-MATCH VERIFICATION: NEVER tap the wrong model/item/city! ("iPhone 18 Pro" is NOT "iPhone 16"! "Tittagarh" is NOT "Chittagong"!) If after scrolling you still don't see the exact requested item, STOP and tell the user honestly via STEP:ASK_USER so they can try another app!
        2. SEARCH FALLBACK (CATEGORIES & SCROLLING): If TYPE_SEARCH failed OR there is no working search box, DO NOT retry the same box! Look for visible CATEGORY buttons/chips (e.g., Biryani, Food, Mobiles, Electronics, Groceries, Recharge) or SCROLL down to browse!
        3. WRONG APP / WRONG TAB RECOVERY: If the CURRENT_APP is NOT the app requested in USER_GOAL, call STEP:OPEN_APP|<requested app> immediately! If inside the right app but on the wrong tab (e.g. Rapido opened to Food/Parcel instead of Ride/Bike), TAP the Ride/Bike/Drop tab first!
        4. STUCK-SCREEN RULE: If STEPS_TAKEN_SO_FAR says "WARNING: Screen did NOT change" or an action FAILED, NEVER repeat that exact action — try a DIFFERENT button, BACK, SCROLL, or category!
        5. CHEAPEST / RATING: First apply Sort/Filter if visible (Price Low to High, Rating 4.0+). Otherwise scroll & compare exact ₹ prices visible before tapping! NEVER blindly pick card #1!
        6. RECHARGE / BILL CHECK: For mobile recharge or bills, verify the displayed phone number / Consumer ID matches the user's intended number BEFORE selecting any plan!
        7. CHECKOUT CONTINUITY: On "Proceed to buy" / "Order Summary" / "Continue", KEEP tapping Continue until reaching the actual Payment screen — then read exact billing amount + ALL payment options via STEP:ASK_USER!
        8. SAFETY: NEVER tap Place Order, Pay Now, Confirm Booking, or Delete without calling STEP:ASK_USER with the exact ₹ total first!
    """.trimIndent()
}

object AutopilotTiming {
    suspend fun pauseSafely(ms: Long) {
        try {
            delay(ms)
        } catch (e: CancellationException) {
            throw e
        }
    }
}

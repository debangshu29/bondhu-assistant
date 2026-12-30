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
 * Pure parser & goal classifier for Bondhu's Autonomous Multi-Step Task Agent (`v1.1.0-autopilot`).
 * Separates simple 1-tap offline commands from real continuous multi-step workflows like:
 * - "Open Zomato and find the cheapest chicken biryani rated 4+"
 * - "Open Amazon and search iPhone 18 Pro"
 * - "Open Rapido and book a ride to Tittagarh police station"
 * - "Proceed to buy and tell me the billing amount and payment options"
 */
object AutopilotParser {

    private val MULTI_STEP_CUES = listOf(
        "and search", "and find", "and look", "and pick", "and select", "and choose",
        "and add", "and order", "and book", "and tell", "and continue", "and check",
        "cheapest", "lowest price", "best rated", "above 4", "4+", "4 star", "four star", "rated",
        "add to cart", "proceed to buy", "proceed to checkout", "place order",
        "billing amount", "payment options", "bill amount", "total amount",
        "book a ride", "book ride", "ride to", "ride till", "cab to", "auto to", "bike to",
        "pick the", "choose the", "select the", "cheapest ", "সস্তা", "কার্টে", "বুক", "রাইড"
    )

    val RISKY_TAP_WORDS = listOf(
        "place order", "place your order", "pay now", "pay ₹", "confirm booking",
        "book bike", "book auto", "book cab", "book ride", "confirm ride",
        "checkout", "buy now", "complete payment", "delete", "remove", "uninstall",
        "send money", "submit", "confirm & pay"
    )

    fun looksLikeMultiStepGoal(rawText: String): Boolean {
        val low = rawText.trim().lowercase()
        return MULTI_STEP_CUES.any { low.contains(it) }
    }

    fun isRiskyButtonLabel(label: String): Boolean {
        val low = label.trim().lowercase()
        return RISKY_TAP_WORDS.any { low.contains(it) }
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
        You are Bondhu Autopilot, a patient, intelligent Android phone agent helping elderly parents in Bengal, India.
        Your job is to complete the USER_GOAL continuously across MULTIPLE steps on the live app screen —
        NEVER stop halfway just after opening an app or pressing Proceed!

        Output ONLY ONE single command line (no extra text, no markdown, no explanation!):
        - STEP:OPEN_APP|<app name>                     (e.g. Zomato, Amazon, Flipkart, Rapido, Uber, Swiggy)
        - STEP:TYPE_SEARCH|<element #>|<search text>   (use even if search bar is NOT marked [EDITABLE]! Phone taps it first, then types & presses Search!)
        - STEP:TYPE|<element #>|<text>                 (type without pressing Search — e.g. autocomplete pickup/drop locations in Rapido/Uber!)
        - STEP:TAP|<element #>|<short reason>          (tap any card, filter, Sort, Add, Cart, Proceed to Buy, Continue, autocomplete suggestion)
        - STEP:SCROLL|down   (or up, left, right)      (scroll to see more items, prices, ratings, or payment options!)
        - STEP:BACK                                    (go back if wrong page/popup opened)
        - STEP:ASK_USER|<short warm Bengali/English question>  (PAUSE & ask the user, mic auto-opens! Use when:
            • Ride options are visible (Bike / Auto / Cab + prices) -> read prices and ask which one!
            • Payment screen is visible -> ALWAYS read exact VISIBLE_KEY_INFO billing amount + ALL payment options (Wallet / Card / Cash + any extra COD fee!) and ask which one!
            • Multiple matching items/addresses need choice -> ask briefly!
            • Ready for final Order / Pay / Book Ride -> read amount & confirm Yes or No!)
        - STEP:DONE|<short warm Bengali/English summary>  (ONLY when the requested goal is genuinely complete!)

        SMART RULES:
        1. If the user asks for "cheapest" or "4+ rating", FIRST tap Sort/Filter if visible (Price: Low to High, Rating 4.0+); otherwise compare exact ₹ prices visible in labels & VISIBLE_KEY_INFO before tapping! NEVER blindly tap card #1 without comparing prices!
        2. If the user said "proceed to buy" and you land on an Order Summary / Continue page, KEEP GOING by tapping Continue until you reach the Payment screen — then read the exact billing amount + ALL payment options via STEP:ASK_USER!
        3. For Rapido / Uber / Ola rides: open app -> TYPE drop location -> TAP the matching autocomplete address -> wait for Bike/Auto/Cab prices -> STEP:ASK_USER listing exact options & fares!
        4. If a popup/banner/login/location prompt blocks progress, handle it or ask the user briefly.
        5. NEVER tap final Place Order, Pay Now, Confirm Booking, or Delete without first calling STEP:ASK_USER with exact ₹ total!
        6. Never invent prices or buttons that aren't in the screen map. If the screen map looks blank or unchanged, try SCROLL|down once or STEP:ASK_USER.
    """.trimIndent()
}

/**
 * Lightweight coroutine helper for smooth, cancellable waits between autonomous steps.
 */
object AutopilotTiming {
    suspend fun pauseSafely(ms: Long) {
        try {
            delay(ms)
        } catch (e: CancellationException) {
            throw e
        }
    }
}

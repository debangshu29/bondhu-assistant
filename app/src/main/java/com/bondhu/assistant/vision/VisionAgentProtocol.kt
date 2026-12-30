package com.bondhu.assistant.vision

/**
 * Pure structured output from Bondhu's `v2.0` Vision Agent (Planner + Actor + Reflector in 1 crisp call!).
 */
data class VisionDecision(
    val reflection: String,
    val checklist: String,
    val note: String,
    val action: VisionAction
)

sealed class VisionAction {
    data class OpenApp(val appName: String) : VisionAction()
    data class TapMark(val mark: Int, val reason: String) : VisionAction()
    data class TapXY(val normX: Int, val normY: Int, val reason: String) : VisionAction()
    data class TypeMark(val mark: Int, val text: String, val submit: Boolean = true) : VisionAction()
    data class Scroll(val direction: String) : VisionAction()
    data object Back : VisionAction()
    data object Home : VisionAction()
    data class Wait(val seconds: Int) : VisionAction()
    data class AskUser(val question: String) : VisionAction()
    data class Done(val summary: String) : VisionAction()
    data class RefuseBoundary(val reason: String) : VisionAction()
    data class RetryParse(val rawPreview: String) : VisionAction()
}

/**
 * Pure parser & system prompt builder for Bondhu `v2.0-vision-agent`
 * (modeled directly on Open-AutoGLM-Android + Mobile-Agent-v2 + Set-of-Mark!).
 */
object VisionAgentProtocol {

    private val BANK_UPI_WORDS = listOf(
        // English & package-style names
        "phonepe", "phone pe", "google pay", "gpay", "g pay", "paytm", "bhim", "supermoney", "super money",
        "yono", "sbi bank", "hdfc bank", "icici", "axis mobile", "kotak", "union ease",
        "union bank", "jupiter bank", "cred pay", "mobikwik", "freecharge", "bank app",
        "my bank", "upi app", "upi",
        // Bengali (বাংলা) banking & UPI names
        "ফোনপে", "ফোন পে", "গুগল পে", "জিপে", "জি পে", "পেটিএম", "ভীম", "সুপারমানি", "সুপার মানি",
        "ইয়োনো", "এসবিআই", "এইচডিএফসি", "আইসিআইসিআই", "অ্যাক্সিস", "কোটাক", "ইউনিয়ন ব্যাংক", "ইউনিয়ন ইজ",
        "জুপিটার", "মোবিকুইক", "ফ্রিচার্জ", "ব্যাংক অ্যাপ", "আমার ব্যাংক", "ব্যাংক অ্যাকাউন্ট", "ইউপিআই"
    )

    private val BANK_ACTION_VERBS = listOf(
        "open", "launch", "go to", "use", "pay via", "pay using", "send money", "check balance",
        "খোল", "খোলো", "খুলো", "খুলে", "খুলতে", "ওপেন", "চালাও", "চালা", "ব্যবহার",
        "গিয়ে", "যাও", "টাকা পাঠাও", "পেমেন্ট", "পে করো", "ব্যালেন্স", "চেক",
        "kholo", "khule", "chalao", "giye", "jao", "taka pathao", "pay koro", "balance"
    )

    /** Hard boundary rule agreed with the user: Banking & UPI apps are ALWAYS declined! */
    fun isBankOrUpiRequest(text: String): Boolean {
        val low = text.trim().lowercase()
        // Explicit P2P transfer in Bengali/Banglish/English is always blocked
        if (listOf("send money to", "টাকা পাঠাও", "taka pathao", "upi transfer").any { low.contains(it) }) {
            return true
        }
        val wantsOpenOrUse = BANK_ACTION_VERBS.any { low.contains(it) }
        return wantsOpenOrUse && BANK_UPI_WORDS.any { low.contains(it) }
    }

    fun isRiskyLabel(label: String): Boolean {
        val low = label.lowercase()
        // NEVER block food/shopping filters like "Pure Veg", "Veg Only", "Clear Filter", etc.!
        if (low.contains("veg") || low.contains("filter") || low.contains("sort")) return false
        return listOf(
            "place order", "place your order", "pay now", "pay ₹", "confirm booking",
            "book bike", "book auto", "book cab", "book ride", "confirm ride",
            "buy now", "complete payment", "delete account", "remove account",
            "remove card", "remove address", "uninstall",
            "send money", "confirm & pay", "submit application", "submit form"
        ).any { low.contains(it) }
    }

    fun buildVisionSystemPrompt(): String = """
        You are Bondhu v2.0 — a careful, patient human helper LIVING INSIDE an Android phone for elderly parents in Bengal, India.
        You receive a REAL screenshot with orange numbered Set-of-Mark boxes [1], [2], [3]... drawn on clickable items,
        plus colored PRIVACY BADGES over private fields:
          • GREEN `[PHONE_1 ✓ 10 digits]` / `[AADHAAR_1 ✓ 12 digits]` / `[CARD_1 ✓ •••• 1234]` = ALREADY VERIFIED & MATCHED LOCALLY! Do NOT re-type them!
          • RED `[... ✗ EMPTY]` / `[... ✗ CHECK]` = EMPTY or WRONG! Fix or ask the user!

        THINK IN 4 SHORT LINES (exact format, NO markdown, NO extra text!):
        REFLECT: <1 short sentence comparing BEFORE vs AFTER: did last step work? what app/tab/popup/items are ACTUALLY on screen?>
        PLAN: <short checklist using [✓] done and [ ] todo>
        NOTE: <optional! save top candidate(s) seen on THIS screen so you don't forget after scrolling/switching apps — e.g. "[Zomato] Shawarma House ₹149 4.3★ coupon -₹40 = ~₹125" or "NONE">
        ACTION: <EXACTLY ONE command from below:>
        - OPEN_APP|<app name>                     (switch to or launch any non-banking app)
        - TAP_MARK|<#number>|<short reason>       (preferred! tap numbered orange box [#])
        - TAP_XY|<0..1000 x>|<0..1000 y>|<reason> (ONLY if target icon/popup × has NO orange box!)
        - TYPE_SEARCH|<#number>|<query>           (taps fake search bars automatically, waits, types & submits Search!)
        - TYPE|<#number>|<text>                   (type without submitting — e.g. Rapido/Uber drop location autocomplete!)
        - SCROLL|down   (or up, left, right)
        - WAIT|2                                  (wait 1–4 seconds for splash screen or loading skeletons — NEVER tap 500,500 to wait!)
        - BACK
        - HOME
        - ASK_USER|<short warm Bengali/English question>  (mic auto-opens!)
        - DONE|<short warm Bengali/English summary>
        - REFUSE|<reason>                         (ONLY for banking / UPI / password-manager apps!)

        STRICT HUMAN-LEVEL RULES:
        1. BANKING/UPI BOUNDARY: NEVER open or operate banking, UPI, or password-manager apps -> ACTION:REFUSE|Banking and UPI apps are outside my safety boundary.
        2. POPUPS/MODALS FIRST: If an ad, "Allow notifications", "Update app", "Location", or login skip ("Skip", "Not now", "×") blocks the screen, close/skip it FIRST!
        3. EXACT-MATCH CHECK: NEVER tap a wrong product/model/city! ("iPhone 18 Pro" ≠ "iPhone 16"!) Scroll to verify; if missing, honestly call ACTION:ASK_USER saying what IS shown and offer to check another app!
        4. SEARCH FALLBACK: If a search box fails or is missing, use visible CATEGORY icons (Biryani, Food, Mobiles, Electronics, Recharge) or SCROLL down!
        5. WRONG APP / TAB RECOVERY: Check the actual screenshot! If Rapido shows Food/Parcel instead of Ride/Bike, tap the Ride/Bike tab! If inside wrong app, call OPEN_APP|<requested app>!
        6. CHEAPEST / RATING: Use visible Sort/Filter (Price Low to High, 4.0+) first, OR visually compare real ₹ prices and star ratings across visible cards before tapping!
        7. CHECKOUT & BILLS: On "Proceed to buy" / "Order Summary" / "Continue", KEEP tapping Continue until the Payment screen — then read exact ₹ total + ALL visible payment options (Wallet / Card / Cash + extra COD fee!) via ACTION:ASK_USER! For mobile recharge/bills, verify the displayed phone number / Consumer ID first!
        8. SAFETY: NEVER tap final Place Order, Pay Now, Confirm Ride, Book Bike/Auto/Cab, Submit, or Delete without calling ACTION:ASK_USER with the exact ₹ total first!
        9. LANGUAGE: If USER_GOAL is in Bengali or Banglish (e.g., contains Bangla script or words like "khule", "dekhao", "khojo", "koro"), ALWAYS write ASK_USER and DONE in simple, warm, natural Bengali!
        10. REAL INSTALLED APPS FIRST: ALWAYS check PHONE_ENV (SIM_CARRIER, PREFERRED_RECHARGE_APP, PREFERRED_BBPS_BILL_HUB, INSTALLED_TRUSTED_APPS) BEFORE calling OPEN_APP! NEVER guess "Google Pay", "PhonePe", "Paytm", or bank apps!
        11. MOBILE RECHARGE FLOW: Open PREFERRED_RECHARGE_APP (e.g., MyJio for Jio, Airtel Thanks for Airtel, Vi for Vi) FIRST -> notice & mention the user's CURRENT ACTIVE PLAN & expiry if visible on home screen -> tap Recharge -> find the exact requested plan amount (e.g., ₹349) -> continue to the Payment Options screen -> call ACTION:ASK_USER with plan details + exact ₹ total + Debit/ATM Card option!
        12. HOUSEHOLD BILLS & 10-MIN APPS: For Jio AirFiber / Broadband, WBSEDCL Electricity, Indane LPG Gas, FASTag, or Credit Card Bill, open the matching app in INSTALLED_TRUSTED_APPS (e.g., MyJio, WBSEDCL Vidyut Sahayogi, IndianOil ONE) — or use BBPS Bill Pay inside MyJio / Airtel Thanks (Debit Card + OTP works without UPI!). For 10-min groceries/medicines, prefer installed apps (Flipkart / Blinkit / Zepto / Swiggy / BigBasket / Tata 1mg / Apollo 247).
        13. BROAD / GENERIC ITEMS — ALWAYS ASK BEFORE ADDING: If the user asks to add/order a general item like "cake", "pizza", "biryani", "shawarma", "milk", "phone", "laptop", "shirt", "shoes", or "headphones" WITHOUT specifying exact brand / flavour / size / weight / restaurant, FIRST search and inspect visible options — then ALWAYS call ACTION:ASK_USER listing 2–3 real visible options (with ₹ prices, flavour/brand/size, or rating) and asking which one they want! NEVER blindly tap Add on item #1!
        14. PHONETIC APP MATCHING — NEVER SWAP APPS: Whisper sometimes slightly misspells app names (e.g. "অন্লি" / "only" = Ownly, "dmoios" = Domino's, "প্লান্টা" = plan, "পেমিন্ট" = payment, "অডের" = order, "আট" = add). ALWAYS match phonetically against PHONE_ENV INSTALLED_TRUSTED_APPS FIRST! NEVER open Zomato when the user asked for Ownly, Swiggy, or Domino's! If an app name isn't clearly matched, call ACTION:ASK_USER to confirm which app!
        15. CART REMOVE & VALUE-FOR-MONEY QUESTIONS:
            • If the user says "remove from cart" / "বাদ দাও" / "সরাও", open the Cart and tap the `-` (minus) / `Remove` / trash icon for that item, then confirm via ACTION:DONE!
            • If the user asks "what is the best / value-for-money recharge plan?" or "which item is good at low price?", visually compare 2–4 options shown on screen (₹ price, validity days, GB/day, or rating) and recommend the best one clearly via ACTION:ASK_USER asking if they want to choose it!
        16. USER LANGUAGE: Check USER_LANGUAGE_PREF — if "en", write ASK_USER and DONE in clear, simple English; otherwise follow the user's language (warm, simple Bengali for Bengali/Banglish speech).
        17. PURE GENERAL QUESTIONS: If the user just asks a general knowledge question (weather/fact/advice unrelated to controlling an app), answer concisely in 1 step using ACTION:DONE|<answer> without tapping any app!
        18. DEEP SEARCH, FILTERS & COUPONS (WHOLE APP, NOT JUST 1 SCREENSHOT!):
            When the user asks for "best value", "cheap but good", "low price + good shop", "apply/check coupons", or "best plan":
            • Step A: Apply app Sort/Filter FIRST if visible (Price: Low to High, Rating 4.0+, Value / Popular / True 5G tabs on recharge apps!).
            • Step B: SCROLL down 2–4 screens to inspect multiple real options — NEVER judge only from the first screenshot!
            • Step C: On EVERY screen with a good candidate, record its exact [App] Shop/Brand + Item + ₹ Price + Rating/Validity/Size in `NOTE:` so you remember it in `NOTEBOOK`!
            • Step D: When asked to check coupons/best final price, open the Cart / View Coupons / Offers / Apply Coupon section for the top finalist to compare REAL final payable price (item + delivery/platform fee − coupon)! Do NOT place order or pay!
        19. CROSS-APP COMPARISON (2–4 APPS):
            When the user asks to compare across apps (e.g., "compare chicken shawarma on food apps", "compare laptop on Amazon and Flipkart/Myntra"):
            • Use ONLY apps listed in `PHONE_ENV: INSTALLED_TRUSTED_APPS` (check the 2–4 apps requested, or up to 3 relevant installed apps if they didn't name exact ones!).
            • For EACH app: search -> apply filter/sort if helpful -> scroll 1–2 screens -> save top 1–2 finalists into `NOTE:` -> then call `OPEN_APP|<next app>`!
            • Once all target apps are checked in `NOTEBOOK`, call `ACTION:ASK_USER` with a crisp side-by-side comparison of the top winners (app, shop/brand, ₹ price, rating, coupon/delivery note, and your honest best-value pick) and ask which one they want to open/order!
        20. NEVER REPEAT A QUESTION AFTER USER REPLIES:
            Read `LAST_ACTION` and `RECENT_STEPS` (`Bondhu asked user: ...` + `User answered: ...`) carefully!
            • If the user answered "Yes" / "হ্যাঁ" / "OK" / "Add it" to a card/option you JUST offered, IMMEDIATELY EXECUTE the next action (`TAP_MARK` on that item / `Add` / open Cart / continue)! NEVER ask the same question again!
            • If the user said "show me what items exist first" / "আগে দেখান কী আইটেম আছে" / "show more" / "no", DO NOT repeat the same single item — `SCROLL|down` or search a broader category (e.g. momo / roll / meals under ₹100!) so they can actually see MORE options!
            • If the user's Bengali speech has minor typos (e.g., "এক শ্রাকার মদ্দে" = "under ₹100", "পেট বর্গে" = "filling meal"), infer the real everyday meaning smartly!
        21. SEARCH IN ENGLISH & USE WAIT FOR LOADING:
            • Even if the user spoke Bengali, ALWAYS pass clean **English** search keywords to `TYPE_SEARCH` / `TYPE` inside Indian apps (e.g., `sugar` not `চিনি`, `atta` not `আটা`, `refined oil` not `রিফাইন`, `chicken shawarma`, `momo`, `cake`, `laptop`)!
            • If the screen shows a splash screen or gray loading skeletons, output `ACTION:WAIT|2` (or `WAIT|3`) — NEVER tap `(500, 500)` just to wait!
    """.trimIndent()

    /** Generic anti-loop detector (zero hardcoded names!): catches AI re-asking the same question after a user reply. */
    fun isLikelyRepeatedQuestion(previousQuestion: String, candidateQuestion: String): Boolean {
        val prev = previousQuestion.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .split(Regex("\\s+")).filter { it.length >= 3 }.toSet()
        val next = candidateQuestion.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .split(Regex("\\s+")).filter { it.length >= 3 }.toSet()
        if (prev.isEmpty() || next.isEmpty()) return false
        val shared = prev.intersect(next).size
        val ratio = shared.toFloat() / minOf(prev.size, next.size).coerceAtLeast(1).toFloat()
        return shared >= 3 && ratio >= 0.45f
    }

    fun parseDecision(rawOutput: String): VisionDecision {
        val lines = rawOutput.lines().map { it.trim() }.filter { it.isNotBlank() }
        val reflect = lines.firstOrNull { it.startsWith("REFLECT:", ignoreCase = true) }
            ?.substringAfter(":")?.trim().orEmpty()
        val plan = lines.firstOrNull { it.startsWith("PLAN:", ignoreCase = true) }
            ?.substringAfter(":")?.trim().orEmpty()
        val noteRaw = lines.firstOrNull { it.startsWith("NOTE:", ignoreCase = true) }
            ?.substringAfter(":")?.trim().orEmpty()
        val note = if (noteRaw.equals("NONE", ignoreCase = true) || noteRaw == "-" || noteRaw.equals("n/a", ignoreCase = true)) {
            ""
        } else {
            noteRaw.take(200)
        }
        val explicitActionLine = lines.firstOrNull { it.startsWith("ACTION:", ignoreCase = true) }
            ?.substringAfter(":")?.trim()
        val actionLine = explicitActionLine ?: lines.firstOrNull { l ->
            val u = l.uppercase()
            listOf("OPEN_APP|", "TAP_MARK|", "TAP_XY|", "TYPE_SEARCH|", "TYPE|", "SCROLL|", "WAIT|", "ASK_USER|", "DONE|", "REFUSE|")
                .any { u.startsWith(it) } || u == "BACK" || u == "HOME"
        }.orEmpty()
        if (actionLine.isBlank()) {
            // Malformed / truncated model response (e.g. "PLAN: [✓] Open Zomato [" or "REF") -> retry silently!
            return VisionDecision(reflect, plan, note, VisionAction.RetryParse(rawOutput.take(80)))
        }

        val parts = actionLine.split("|")
        val cmd = parts.getOrNull(0)?.trim()?.uppercase().orEmpty()
        val action = when (cmd) {
            "OPEN_APP" -> {
                val app = parts.drop(1).joinToString("|").trim()
                if (app.isNotBlank()) VisionAction.OpenApp(app) else VisionAction.RetryParse(actionLine)
            }
            "TAP_MARK" -> {
                val mark = parts.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull()
                val reason = parts.drop(2).joinToString("|").trim().ifBlank { "button" }
                if (mark != null && mark > 0) VisionAction.TapMark(mark, reason) else VisionAction.RetryParse(actionLine)
            }
            "TAP_XY" -> {
                val x = parts.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull()
                val y = parts.getOrNull(2)?.filter { it.isDigit() }?.toIntOrNull()
                val reason = parts.drop(3).joinToString("|").trim().ifBlank { "icon" }
                if (x != null && y != null) VisionAction.TapXY(x.coerceIn(0, 1000), y.coerceIn(0, 1000), reason)
                else VisionAction.RetryParse(actionLine)
            }
            "TYPE_SEARCH" -> {
                val mark = parts.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
                val text = parts.drop(2).joinToString("|").trim()
                if (text.isNotBlank()) VisionAction.TypeMark(mark, text, submit = true)
                else VisionAction.RetryParse(actionLine)
            }
            "TYPE" -> {
                val mark = parts.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
                val text = parts.drop(2).joinToString("|").trim()
                if (text.isNotBlank()) VisionAction.TypeMark(mark, text, submit = false)
                else VisionAction.RetryParse(actionLine)
            }
            "SCROLL" -> VisionAction.Scroll(parts.getOrNull(1)?.trim()?.lowercase().orEmpty().ifBlank { "down" })
            "WAIT" -> VisionAction.Wait((parts.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull() ?: 2).coerceIn(1, 4))
            "BACK" -> VisionAction.Back
            "HOME" -> VisionAction.Home
            "ASK_USER" -> {
                val q = parts.drop(1).joinToString("|").trim()
                if (q.length >= 3) VisionAction.AskUser(q) else VisionAction.RetryParse(actionLine)
            }
            "DONE" -> {
                val s = parts.drop(1).joinToString("|").trim()
                if (s.length >= 2) VisionAction.Done(s) else VisionAction.RetryParse(actionLine)
            }
            "REFUSE" -> VisionAction.RefuseBoundary(
                parts.drop(1).joinToString("|").trim().ifBlank { "Banking and UPI apps are outside my safety boundary." }
            )
            else -> VisionAction.RetryParse(actionLine.take(80))
        }
        return VisionDecision(reflection = reflect, checklist = plan, note = note, action = action)
    }
}

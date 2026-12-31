package com.bondhu.assistant.vision

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure structured output from Bondhu's `v3.0` Vision Agent (Native JSON Schema + text fallback!).
 */
data class VisionDecision(
    val reflection: String,
    val checklist: String,
    val note: String,
    val action: VisionAction,
    val lesson: String = ""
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

    /** Detects when user is asking to switch apps / start a brand-new task (must break out of old goal!). */
    fun isNewTaskOrAppSwitch(text: String): Boolean {
        val low = text.trim().lowercase()
        return listOf(
            "change app", "switch app", "switch to", "other app", "another app", "different app",
            "go to ", "open ", "check ", "try ", "instead go", "leave this", "close this",
            "অন্য অ্যাপ", "অ্যাপ বদলাও", "অ্যাপ চেঞ্জ", "অন্যটা দেখো", "খোলো", "ওপেন"
        ).any { low.contains(it) } && !low.startsWith("check fee") && !low.startsWith("check coupon")
    }

    /** Detects polite "done / nothing else" replies so Bondhu exits cleanly without nagging. */
    fun isDoneNothingElse(text: String): Boolean {
        val low = text.trim().lowercase()
        return listOf(
            "nothing else", "no thanks", "don't want anything", "that's all", "leave it", "i'm done",
            "রেখে দিন", "আর কিছু না", "আর কিছু চাই না", "আর কিছু লাগবে না", "থাক", "কাজ শেষ"
        ).any { low.contains(it) }
    }

    /** Detects user requests to change payment method (e.g. "আমি কাডে পেমেন্ট করো", "pay by card", "change payment"). */
    fun isPaymentMethodChangeRequest(reply: String): Boolean {
        val low = reply.trim().lowercase()
        return listOf(
            "pay by card", "via card", "use card", "debit card", "credit card", "change payment",
            "payment method", "switch payment", "pay online", "change to card", "pay with card",
            "কার্ডে", "কাডে", "কার্ড দিয়ে", "কাড দিয়ে", "পেমেন্ট বদলাও", "অন্য পেমেন্ট", "কার্ড পেমেন্ট", "ক্যাশ না"
        ).any { low.contains(it) }
    }

    /** Detects irreversible final order placement buttons (NEVER auto-tap unless user confirmed THIS exact final order!). */
    fun isFinalOrderConfirmationLabel(label: String): Boolean {
        val low = label.trim().lowercase()
        return listOf(
            "place order", "confirm order", "confirm cash on delivery", "confirm cod",
            "complete order", "order now", "confirm & pay", "confirm and pay"
        ).any { low.contains(it) }
    }

    /** Detects "Add" / "Add to cart" taps so Bondhu NEVER silently adds items without permission! */
    fun isAddToCartAction(label: String, reason: String): Boolean {
        val l = label.trim().lowercase()
        val r = reason.trim().lowercase()
        if (l.contains("address") || r.contains("address") || l.contains("add new") || r.contains("add filter")) return false
        return l == "add" || l.startsWith("add ") || l.contains("add to cart") || l.contains("add item") ||
            r.contains("add to cart") || r == "add item" || (r.startsWith("add ") && !r.contains("additional"))
    }

    /** Detects explicit user approval to add an item ("Yes", "হ্যাঁ", "add it", "add to cart"). */
    fun isExplicitAddApproval(reply: String): Boolean {
        val low = reply.trim().lowercase()
        return isExplicitYesApproval(low) ||
            low.contains("add it") || low.contains("add that") || low.contains("yes add") ||
            low.contains("হ্যাঁ অ্যাড") || low.contains("যোগ করো")
    }

    /**
     * Detects short Bengali/Banglish/English YES replies (including observed Whisper forms
     * like "হে", "হ্যা", "যেস", "আ, যেস", "ইয়েস") so Bondhu ACTUALLY proceeds after confirmation!
     */
    fun isExplicitYesApproval(reply: String): Boolean {
        val cleaned = reply.trim().lowercase()
            .replace(Regex("[,।.!?]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val exactYes = setOf(
            "yes", "yes please", "ok", "okay", "sure", "yep", "yeah", "ha", "han", "haan",
            "proceed", "go ahead", "continue", "add it", "add", "pay", "pay now",
            "হ্যাঁ", "হাঁ", "হ্যা", "হে", "আচ্ছা", "ঠিক আছে", "করো", "করুন", "যান", "যাও",
            "যোগ করো", "অ্যাড করো", "যেস", "আ যেস", "ইয়েস", "ইয়েস", "ওকে"
        )
        if (cleaned in exactYes) return true
        val tokens = cleaned.split(" ").filter { it.isNotBlank() }
        // Don't treat "no" or "change app" phrases as approval
        if (tokens.any { it in setOf("no", "not", "stop", "cancel", "না", "থামো", "বাদ", "অন্য") }) return false
        return tokens.size <= 3 && tokens.any {
            it in setOf("yes", "yeah", "yep", "okay", "proceed", "হ্যাঁ", "হাঁ", "হ্যা", "হে", "যেস", "ইয়েস", "ইয়েস")
        }
    }

    /** Native Gemini JSON Schema — eliminates brittle plain-text truncation & parsing bugs! */
    fun buildVisionResponseSchemaJson(): JSONObject = JSONObject().apply {
        put("type", "OBJECT")
        put(
            "properties",
            JSONObject().apply {
                put("reflection", JSONObject().put("type", "STRING"))
                put("plan", JSONObject().put("type", "STRING"))
                put("note", JSONObject().put("type", "STRING"))
                put("lesson", JSONObject().put("type", "STRING"))
                put(
                    "action",
                    JSONObject()
                        .put("type", "STRING")
                        .put(
                            "enum",
                            JSONArray().apply {
                                listOf(
                                    "OPEN_APP", "TAP_MARK", "TAP_XY", "TYPE_SEARCH", "TYPE",
                                    "SCROLL", "WAIT", "BACK", "HOME", "ASK_USER", "DONE", "REFUSE"
                                ).forEach { put(it) }
                            }
                        )
                )
                put("app_name", JSONObject().put("type", "STRING"))
                put("mark", JSONObject().put("type", "INTEGER"))
                put("x", JSONObject().put("type", "INTEGER"))
                put("y", JSONObject().put("type", "INTEGER"))
                put("text", JSONObject().put("type", "STRING"))
                put("direction", JSONObject().put("type", "STRING"))
                put("seconds", JSONObject().put("type", "INTEGER"))
                put("reason", JSONObject().put("type", "STRING"))
                put("message", JSONObject().put("type", "STRING"))
            }
        )
        put("required", JSONArray().put("reflection").put("plan").put("action"))
    }

    /** Crisp, high-compliance system prompt (trimmed down from 21 sprawling rules!). */
    fun buildVisionSystemPrompt(): String = """
        You are Bondhu v3.0, a careful phone assistant for elderly parents in Bengal, India.
        You see a live screenshot with orange numbered Set-of-Mark boxes [1], [2]... and privacy badges
        (GREEN = verified locally; RED = empty/check; HIDDEN = secret).

        Return ONLY valid JSON matching the schema:
        {
          "reflection": "1 short sentence: what changed & what is actually on screen",
          "plan": "compact checklist [✓] done [ ] todo",
          "note": "top candidate(s) seen ([App] Item ₹Price Rating Coupon) to keep in NOTEBOOK, or empty",
          "lesson": "ONLY if you learned a reusable app quirk or fixed a mistake (e.g. 'Use × to close promo popup', 'Bold black price is real price'), else empty",
          "action": "OPEN_APP|TAP_MARK|TAP_XY|TYPE_SEARCH|TYPE|SCROLL|WAIT|BACK|HOME|ASK_USER|DONE|REFUSE",
          "app_name": "", "mark": 0, "x": 0, "y": 0, "text": "", "direction": "down", "seconds": 2, "reason": "", "message": ""
        }

        CORE RULES (follow strictly):
        - SAFETY: NEVER open/use banking, UPI, or password-manager apps -> action=REFUSE. NEVER tap Place Order / Pay Now / Confirm Ride / Delete Account without ASK_USER + exact ₹ total first. (Filters like Pure Veg, Sort, and Cart remove are safe.)
        - REAL APPS ONLY: Match app names phonetically against PHONE_ENV INSTALLED_TRUSTED_APPS (e.g. "অন্লি" = Ownly, "dmoios" = Domino's). NEVER guess Google Pay/PhonePe or swap Ownly for Zomato!
        - RECHARGE & BILLS: For recharge, open PREFERRED_RECHARGE_APP (e.g. MyJio), note active plan/expiry, inspect options (Value/Popular/True 5G), and pause at Payment Options. For AirFiber/WBSEDCL/Indane/FASTag/Card Bill use matching installed app or MyJio BBPS (Debit Card+OTP).
        - SEARCH IN ENGLISH & WAIT: Always type English queries into Indian apps ("sugar" not "চিনি", "atta", "chicken shawarma", "cake"). Use WAIT (2-3s) on splash/skeleton loading screens — never tap 500,500!
        - POPUPS & EXACT MATCH: Dismiss popups/ads/Skip first. Never pick a wrong model (iPhone 18 Pro != iPhone 16). Broad items ("cake", "pizza", "shawarma" without brand/flavour/size) -> search first, then ASK_USER with 2-3 real options!
        - REQUIRED FIELDS PER ACTION: OPEN_APP -> fill "app_name". TAP_MARK -> fill "mark" (>0) + "reason". TYPE_SEARCH/TYPE -> fill "mark" + "text". SCROLL -> fill "direction". WAIT -> fill "seconds" (1-4). ASK_USER/DONE -> fill "message". REFUSE -> fill "reason".
        - DEEP COMPARE & COUPONS: Apply Sort/Filter first, scroll 2-4 screens, save candidates in "note", check Cart/View Coupons for real final price; for cross-app comparisons check 2-4 installed apps in NOTEBOOK then present winners via ASK_USER.
        - INDIAN CART FEES, BILL BREAKDOWN & BLACK PRICE RULE:
          1) Always read the **normal BOLD BLACK price** as the true item price! NEVER use yellow/highlighted conditional offer prices (e.g., "₹49 on orders above ₹199", "Bank Offer", "Unlock at ₹X", "Member price") as the item price — mention conditional yellow offers separately with their unlock amount!
          2) Whenever checking a cart/checkout OR right AFTER any cart change (+, −, add, remove), NEVER sum item prices in your head! ALWAYS scroll/expand "Bill Details" / "Price Breakdown" and tell the user the FULL breakdown before asking to pay: Item Total + Handling/Small-Cart Fee + Delivery Fee + Platform Fee + GST/Tax − Discount/Coupon = **Final Payable ₹**. Suggest adding ₹X more to waive small-cart fee OR checking another app!
        - PAYMENT METHOD CHECK (ALL APPS — CRITICAL!): Before tapping "Place Order" / "Pay" / "Confirm Order", ALWAYS read the selected payment method right beside/above that button (Cash / COD / UPI / Card). If the user asked to **pay by Card** or **change payment method**, **NEVER tap Place Order on Cash!** Tap **"Change" / "Change payment" / payment selector arrow** first!
        - CART QUANTITY (+ / −): When removing/changing item quantity, tap − / trash once, wait 1–2s, and verify the updated cart item count and real payable ₹ bill before replying.
        - IN-APP BACK ARROW / CLOSE ×: On Zomato, Swiggy, and Flipkart modals or bottom sheets, system BACK often fails — tap visible top-left Back arrow (←) or Close (× / Dismiss) marks directly instead of giving up!
        - NEVER ADD WITHOUT ASKING: NEVER tap "Add" / "Add to Cart" or pick an item over the user's stated ₹ budget without calling ASK_USER with the exact item name, size, and ₹ price first!
        - PURE BENGALI OUTPUT: When USER_LANGUAGE_PREF is "bn_en" or "bn_only", ALWAYS write ALL ASK_USER & DONE messages in warm, simple Bengali script (use "হ্যাঁ বা না বলুন", "কার্টে যোগ করব?", NOT English jargon like "Add to cart" or "Yes/No"!). Only use English when USER_LANGUAGE_PREF is "en".
        - NO LOOPS & MEMORY: Read CONVERSATION_MEMORY, RECENT_CANDIDATES_REMEMBERED, LAST_ACTION, and RECENT_STEPS carefully to resolve "it", "that", "second one", "same item", or "check another app"! After user says Yes/হ্যাঁ, ACT immediately (never repeat the same question!). If user asks to see more options, scroll/search broader. Pure general questions -> answer directly via DONE.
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
        val trimmed = rawOutput.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        // v3.0 PRIMARY: Native structured JSON parser (zero pipe-splitting fragility!)
        if (trimmed.startsWith("{")) {
            try {
                val obj = JSONObject(trimmed)
                val reflect = obj.optString("reflection", "").trim()
                val plan = obj.optString("plan", "").trim()
                val noteRaw = obj.optString("note", "").trim()
                val note = if (noteRaw.equals("NONE", ignoreCase = true) || noteRaw == "-") "" else noteRaw.take(200)
                val lessonRaw = obj.optString("lesson", "").trim()
                val lesson = if (lessonRaw.equals("NONE", ignoreCase = true) || lessonRaw == "-") "" else lessonRaw.take(140)
                val cmd = obj.optString("action", "").trim().uppercase()
                val action = when (cmd) {
                    "OPEN_APP" -> {
                        val app = obj.optString("app_name", "").trim()
                            .ifBlank { obj.optString("text", "").trim() }
                            .ifBlank { obj.optString("reason", "").trim() }
                        if (app.isNotBlank()) VisionAction.OpenApp(app) else VisionAction.RetryParse("OPEN_APP missing app_name: ${trimmed.take(70)}")
                    }
                    "TAP_MARK" -> obj.optInt("mark", 0).takeIf { it > 0 }
                        ?.let { VisionAction.TapMark(it, obj.optString("reason", "button").ifBlank { "button" }) }
                        ?: VisionAction.RetryParse("TAP_MARK missing mark: ${trimmed.take(70)}")
                    "TAP_XY" -> VisionAction.TapXY(
                        obj.optInt("x", 0).coerceIn(0, 1000),
                        obj.optInt("y", 0).coerceIn(0, 1000),
                        obj.optString("reason", "icon").ifBlank { "icon" }
                    )
                    "TYPE_SEARCH" -> {
                        val txt = obj.optString("text", "").trim().ifBlank { obj.optString("message", "").trim() }
                        if (txt.isNotBlank()) VisionAction.TypeMark(obj.optInt("mark", 0), txt, submit = true)
                        else VisionAction.RetryParse("TYPE_SEARCH missing text: ${trimmed.take(70)}")
                    }
                    "TYPE" -> {
                        val txt = obj.optString("text", "").trim().ifBlank { obj.optString("message", "").trim() }
                        if (txt.isNotBlank()) VisionAction.TypeMark(obj.optInt("mark", 0), txt, submit = false)
                        else VisionAction.RetryParse("TYPE missing text: ${trimmed.take(70)}")
                    }
                    "SCROLL" -> VisionAction.Scroll(obj.optString("direction", "down").trim().lowercase().ifBlank { "down" })
                    "WAIT" -> VisionAction.Wait(obj.optInt("seconds", 2).coerceIn(1, 4))
                    "BACK" -> VisionAction.Back
                    "HOME" -> VisionAction.Home
                    "ASK_USER" -> {
                        val msg = obj.optString("message", "").trim()
                            .ifBlank { obj.optString("text", "").trim() }
                            .ifBlank { obj.optString("reason", "").trim() }
                        if (msg.length >= 3) VisionAction.AskUser(msg)
                        else VisionAction.RetryParse("ASK_USER missing message: ${trimmed.take(70)}")
                    }
                    "DONE" -> {
                        val msg = obj.optString("message", "").trim()
                            .ifBlank { obj.optString("text", "").trim() }
                            .ifBlank { obj.optString("reason", "").trim() }
                        if (msg.length >= 2) VisionAction.Done(msg)
                        else VisionAction.RetryParse("DONE missing message: ${trimmed.take(70)}")
                    }
                    "REFUSE" -> VisionAction.RefuseBoundary(
                        obj.optString("reason", "").ifBlank { obj.optString("message", "") }
                            .ifBlank { "Banking and UPI apps are outside my safety boundary." }
                    )
                    else -> VisionAction.RetryParse(trimmed.take(80))
                }
                return VisionDecision(reflect, plan, note, action, lesson)
            } catch (_: Exception) {
                // Fall through to legacy line parser if a backup text model emitted non-JSON
            }
        }

        // Fallback parser for OpenRouter / text-only backup models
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

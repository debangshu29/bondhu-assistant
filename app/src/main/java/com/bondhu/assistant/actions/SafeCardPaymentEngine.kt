package com.bondhu.assistant.actions

import com.bondhu.assistant.accessibility.ScreenElement
import com.bondhu.assistant.model.VaultCard
import com.bondhu.assistant.privacy.AppTrustLevel
import com.bondhu.assistant.privacy.AppTrustReport

data class PlannedCardFieldFill(
    val elementIndex: Int,
    val fieldName: String,
    val value: String
)

sealed class PaymentGateDecision {
    data object Allowed : PaymentGateDecision()
    data class HardBlocked(val reason: String) : PaymentGateDecision()
    data class NeedsWarningOverride(val warning: String) : PaymentGateDecision()
}

/**
 * Phase 4 Dynamic Smart Card Payment Engine (NO rigid hardcoded app list!).
 * - Strictly 100% offline (card number, expiry, CVV NEVER leave the phone or reach AI!)
 * - Works on ANY Play Store / OEM / official app (WowEats, KFC, GoMechanic, Cars24,
 *   Yatri Sathi, inDrive, Meesho, Ixigo, Cleartrip, BookMyShow, Urban Company, Amazon, etc.)
 * - Unknown / sideloaded APKs show a strong warning first (user can override ONLY if amount <= limit!)
 * - HARD CAP (default ₹5,000, configurable by family): ALWAYS refuses when amount > limit!
 * - Blocks P2P person-to-person money transfers (allows only verified biller/checkout payments!)
 * - 3-minute no-auto-retry guard (prevents double-payments)
 * - Never stores or touches physical ATM/UPI PINs
 */
object SafeCardPaymentEngine {

    private var lastAttemptKey: String = ""
    private var lastAttemptMs: Long = 0L
    private const val RETRY_COOLDOWN_MS = 3 * 60 * 1000L

    fun maskedCardSummary(card: VaultCard): String {
        val last4 = card.cardNumber.filter { it.isDigit() }.takeLast(4).ifBlank { "****" }
        val bank = card.bankName.trim().ifBlank { card.nickname.ifBlank { "Card" } }
        return "$bank ${card.cardType.lowercase().replaceFirstChar { it.uppercase() }} (ending $last4)"
    }

    fun pickCard(cards: List<VaultCard>, hint: String): VaultCard? {
        if (cards.isEmpty()) return null
        val low = hint.trim().lowercase()
        if (low.isBlank()) return cards.first()
        return cards.firstOrNull {
            it.nickname.lowercase().contains(low) ||
                it.bankName.lowercase().contains(low) ||
                it.cardType.lowercase().contains(low) ||
                it.cardNumber.takeLast(4) == low.filter { ch -> ch.isDigit() }
        } ?: cards.first()
    }

    /**
     * Evaluates all dynamic safety gates in order:
     * 1. Hard-blocked password/ID apps -> NEVER
     * 2. P2P person-to-person money transfers -> NEVER
     * 3. Spending Cap (`amount > maxLimitRs`) -> HARD BLOCK (cannot be overridden by voice!)
     * 4. Duplicate retry within 3 min -> HARD BLOCK
     * 5. Unknown/sideloaded APK -> WARN first (user can override ONLY when amount <= maxLimitRs!)
     */
    fun evaluateGate(
        trust: AppTrustReport,
        amountRs: Int?,
        maxLimitRs: Int,
        isP2PTransfer: Boolean = false,
        userOverrodeWarning: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): PaymentGateDecision {
        if (trust.level == AppTrustLevel.HARD_BLOCKED) {
            return PaymentGateDecision.HardBlocked(trust.reason)
        }
        if (isP2PTransfer) {
            return PaymentGateDecision.HardBlocked(
                "নিরাপত্তার জন্য অন্য কাউকে সরাসরি টাকা পাঠানো (Send Money / P2P) আমি করি না। শুধু ভেরিফায়েড বিল বা অর্ডার পেমেন্টে সাহায্য করি।"
            )
        }
        // HARD SPENDING CAP — CANNOT be overridden even if user insists!
        if (amountRs != null && amountRs > maxLimitRs) {
            return PaymentGateDecision.HardBlocked(
                "এই পেমেন্টটি (₹$amountRs) আপনার সেট করা সীমা (₹$maxLimitRs)-র বেশি! আমি এটি করতে পারব না — দয়া করে নিজে পেমেন্টটি সম্পন্ন করুন।"
            )
        }
        val key = "${trust.packageName}:${amountRs ?: -1}"
        if (key == lastAttemptKey && (nowMs - lastAttemptMs) < RETRY_COOLDOWN_MS) {
            return PaymentGateDecision.HardBlocked(
                "এই একই পেমেন্ট একটু আগেই চেষ্টা করা হয়েছে। ডাবল পেমেন্ট এড়াতে নিজে থেকে আবার চেষ্টা করছি না!"
            )
        }
        if (!trust.isTrusted && !userOverrodeWarning) {
            val amtNote = amountRs?.let { " (₹$it)" }.orEmpty()
            return PaymentGateDecision.NeedsWarningOverride(
                "সাবধান! ${trust.reason} এই অ্যাপে$amtNote কার্ড বসানো ঝুঁকিপূর্ণ হতে পারে। তবুও কি এগিয়ে যাব? Yes বা No বলুন।"
            )
        }
        return PaymentGateDecision.Allowed
    }

    fun recordAttempt(packageName: String, amountRs: Int?, nowMs: Long = System.currentTimeMillis()) {
        lastAttemptKey = "$packageName:${amountRs ?: -1}"
        lastAttemptMs = nowMs
    }

    fun resetRetryGuardForTest() {
        lastAttemptKey = ""
        lastAttemptMs = 0L
    }

    fun planCardFill(elements: List<ScreenElement>, card: VaultCard): List<PlannedCardFieldFill> {
        val plan = mutableListOf<PlannedCardFieldFill>()
        for (el in elements) {
            if (!el.isEditable) continue
            val low = el.label.trim().lowercase()
            // NEVER touch OTP or ATM/UPI PIN boxes during card entry!
            if (low.contains("otp") || low.contains("pin") || low.contains("password")) continue
            when {
                (low.contains("card number") || low.contains("card no") || low.contains("debit card") || low.contains("credit card")) &&
                    card.cardNumber.isNotBlank() ->
                    plan.add(PlannedCardFieldFill(el.index, "Card Number", card.cardNumber.filter { it.isDigit() }))
                (low.contains("name on card") || low.contains("cardholder") || low.contains("holder name")) &&
                    card.holderName.isNotBlank() ->
                    plan.add(PlannedCardFieldFill(el.index, "Cardholder Name", card.holderName.trim()))
                (low.contains("expiry") || low.contains("valid thru") || low.contains("mm/yy") || low.contains("exp")) &&
                    card.expiry.isNotBlank() ->
                    plan.add(PlannedCardFieldFill(el.index, "Expiry", card.expiry.trim()))
                (low.contains("cvv") || low.contains("cvc") || low.contains("security code")) &&
                    card.cvv.isNotBlank() ->
                    plan.add(PlannedCardFieldFill(el.index, "CVV", card.cvv.filter { it.isDigit() }))
            }
        }
        return plan
    }
}

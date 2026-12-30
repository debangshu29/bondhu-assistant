package com.bondhu.assistant.actions

import com.bondhu.assistant.accessibility.ScreenElement
import com.bondhu.assistant.model.VaultCard
import com.bondhu.assistant.privacy.OfficialSourceWhitelist

data class PlannedCardFieldFill(
    val elementIndex: Int,
    val fieldName: String,
    val value: String
)

/**
 * Phase 4 Safe On-Device Card Payment Engine.
 * - Strictly 100% offline (card number, expiry, CVV NEVER leave the phone or reach AI!)
 * - Official-source whitelist ONLY (blocks unknown apps)
 * - Spending cap guard (default Rs 5,000, configurable by family)
 * - No auto-retry guard (blocks double-payment within 3 minutes for same app+amount!)
 * - Never stores or asks for physical ATM PINs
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

    /** Returns null if payment is ALLOWED, or a clear Bengali/English block reason if refused! */
    fun checkSafetyGate(
        packageName: String,
        amountRs: Int?,
        maxLimitRs: Int,
        nowMs: Long = System.currentTimeMillis()
    ): String? {
        if (!OfficialSourceWhitelist.isTrustedPackageForPayment(packageName)) {
            return "নিরাপত্তার জন্য শুধু অফিসিয়াল অ্যাপে কার্ড বসানো যায়। এই অ্যাপটি ($packageName) whitelist-এ নেই।"
        }
        if (amountRs != null && amountRs > maxLimitRs) {
            return "এই পেমেন্টটি (₹$amountRs) আপনার সেট করা সীমা (₹$maxLimitRs)-র বেশি! নিরাপত্তার জন্য অটো-পে করছি না — ফ্যামিলির সাথে কথা বলুন।"
        }
        val key = "$packageName:${amountRs ?: -1}"
        if (key == lastAttemptKey && (nowMs - lastAttemptMs) < RETRY_COOLDOWN_MS) {
            return "এই একই পেমেন্ট একটু আগেই চেষ্টা করা হয়েছে। ডাবল পেমেন্ট এড়াতে নিজে থেকে আবার চেষ্টা করছি না!"
        }
        return null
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

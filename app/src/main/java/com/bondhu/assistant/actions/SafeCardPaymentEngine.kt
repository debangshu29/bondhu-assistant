package com.bondhu.assistant.actions

import android.content.Context
import com.bondhu.assistant.accessibility.ScreenElement
import com.bondhu.assistant.model.VaultCard
import com.bondhu.assistant.privacy.AppTrustLevel
import com.bondhu.assistant.privacy.AppTrustReport
import java.util.concurrent.ConcurrentHashMap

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
 * v3.0 Hardened Dynamic Smart Card Payment Engine:
 * - Strictly 100% offline (card number, expiry, CVV NEVER leave the phone or reach AI!)
 * - Tracks ALL recent payment attempts (per package+amount) in a thread-safe map AND persists to SharedPreferences
 *   so Samsung process kills or alternating payments CANNOT defeat the 3-minute double-payment guard!
 * - HARD CAP (default ₹5,000, configurable by family): ALWAYS refuses when amount > limit!
 * - If amountRs == null (couldn't read ₹ total safely), refuses blind auto-fill -> requires user warning override!
 * - Blocks P2P person-to-person money transfers
 * - Never stores or touches physical ATM/UPI PINs
 */
object SafeCardPaymentEngine {

    private val recentAttempts = ConcurrentHashMap<String, Long>()
    private const val RETRY_COOLDOWN_MS = 3 * 60 * 1000L
    private const val PREFS_NAME = "bondhu_pay_guard"
    private const val KEY_ATTEMPTS = "recent_attempts_v2"
    private var appPrefsContext: Context? = null

    fun bindPersistence(context: Context) {
        appPrefsContext = context.applicationContext
        loadPersistedAttempts()
    }

    private fun loadPersistedAttempts() {
        val ctx = appPrefsContext ?: return
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_ATTEMPTS, "").orEmpty()
        val now = System.currentTimeMillis()
        raw.split(";").forEach { entry ->
            val idx = entry.lastIndexOf('=')
            if (idx > 0) {
                val k = entry.substring(0, idx)
                val ts = entry.substring(idx + 1).toLongOrNull() ?: return@forEach
                if ((now - ts) < RETRY_COOLDOWN_MS) recentAttempts[k] = ts
            }
        }
    }

    private fun persistAttempts() {
        val ctx = appPrefsContext ?: return
        val now = System.currentTimeMillis()
        recentAttempts.entries.removeIf { (now - it.value) >= RETRY_COOLDOWN_MS }
        val serialized = recentAttempts.entries.joinToString(";") { "${it.key}=${it.value}" }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ATTEMPTS, serialized).apply()
    }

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
     * 1. Hard-blocked banking/UPI/password/ID apps -> NEVER
     * 2. P2P person-to-person money transfers -> NEVER
     * 3. Spending Cap (`amount > maxLimitRs`) -> HARD BLOCK (cannot be overridden by voice!)
     * 4. Missing readable ₹ amount (`amountRs == null`) -> WARN first (cannot silently bypass cap!)
     * 5. Duplicate retry within 3 min (persistent, multi-key!) -> HARD BLOCK
     * 6. Unknown/sideloaded APK -> WARN first (user can override ONLY when amount <= maxLimitRs!)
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
                "For safety, I never send person-to-person (P2P) money transfers. I only assist verified bills or checkout orders."
            )
        }
        // HARD SPENDING CAP — CANNOT be overridden even if user insists!
        if (amountRs != null && amountRs > maxLimitRs) {
            return PaymentGateDecision.HardBlocked(
                "This payment (₹$amountRs) exceeds your safety limit (₹$maxLimitRs). Please complete it manually."
            )
        }
        val key = "${trust.packageName}:${amountRs ?: -1}"
        val prevMs = recentAttempts[key]
        if (prevMs != null && (nowMs - prevMs) < RETRY_COOLDOWN_MS) {
            return PaymentGateDecision.HardBlocked(
                "This exact payment was already attempted less than 3 minutes ago. Blocking retry to prevent double payment."
            )
        }
        if (amountRs == null && !userOverrodeWarning) {
            return PaymentGateDecision.NeedsWarningOverride(
                "I could not read the exact ₹ total on this screen, so I cannot verify your ₹$maxLimitRs safety cap. Still fill card details? Yes or No."
            )
        }
        if (!trust.isTrusted && !userOverrodeWarning) {
            val amtNote = amountRs?.let { " (₹$it)" }.orEmpty()
            return PaymentGateDecision.NeedsWarningOverride(
                "Warning: ${trust.reason} Filling card details in this app$amtNote may be risky. Proceed anyway? Yes or No."
            )
        }
        return PaymentGateDecision.Allowed
    }

    fun recordAttempt(packageName: String, amountRs: Int?, nowMs: Long = System.currentTimeMillis()) {
        val key = "$packageName:${amountRs ?: -1}"
        recentAttempts[key] = nowMs
        persistAttempts()
    }

    fun resetRetryGuardForTest() {
        recentAttempts.clear()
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

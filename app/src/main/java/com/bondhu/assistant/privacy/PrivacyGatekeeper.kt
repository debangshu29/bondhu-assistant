package com.bondhu.assistant.privacy

import com.bondhu.assistant.model.VaultEntry

data class SanitizedResult(
    val sanitizedText: String,
    val redactionCount: Int,
    val placeholderMap: Map<String, String> // placeholder -> original value (kept strictly in RAM only)
)

/**
 * Local Privacy Gatekeeper.
 * Every single prompt passes through here BEFORE leaving the phone for any free AI server.
 * - Replaces saved Vault values with safe placeholders ([FULL_NAME_1], [ADDRESS_1], [PHONE_1]...)
 * - Strips patterns matching cards, Aadhaar, PAN, phone numbers, emails, OTPs, and PINs
 * - Holds a hard-blocked app list (banking/UPI/gov ID/password managers) for Phases 2–4
 */
object PrivacyGatekeeper {

    private val CARD_REGEX = Regex("""\b(?:\d[ -]?){13,19}\b""")
    private val AADHAAR_REGEX = Regex("""\b\d{4}[ -]?\d{4}[ -]?\d{4}\b""")
    private val PAN_REGEX = Regex("""\b[A-Za-z]{5}\d{4}[A-Za-z]\b""")
    private val PHONE_REGEX = Regex("""(?:\+?91[ -]?)?\b[6-9]\d{9}\b""")
    private val EMAIL_REGEX = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")
    private val OTP_CONTEXT_REGEX = Regex(
        """(?i)(otp|pin|cvv|password|passcode|কোড|পিন|ওটিপি)\s*(is|হল|:|=|-)?\s*(\d{3,8})"""
    )

    /** Apps Bondhu must NEVER capture screenshots from or read sensitive content out of. */
    val HARD_BLOCKED_PACKAGES: Set<String> = setOf(
        // Major Indian UPI & Wallets
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app",                         // PhonePe
        "net.one97.paytm",                         // Paytm
        "in.org.npci.upiapp",                      // BHIM
        "money.super.payments",                    // SuperMoney
        "com.supermoney.app",                      // SuperMoney alt
        "com.mobikwik_new",                        // MobiKwik
        "com.freecharge.android",                  // Freecharge
        "com.dreamplug.androidapp",                // CRED
        "indwin.c3.shareapp",                      // Slice
        "money.jupiter",                           // Jupiter
        "com.nextbillion.groww",                   // Groww
        "com.zerodha.kite3",                       // Zerodha Kite
        // Major Indian Banks
        "com.sbi.lotusintouch",                    // YONO SBI
        "com.sbi.SBIFreedomPlus",                  // YONO Lite
        "com.snapwork.hdfc",                       // HDFC MobileBanking
        "com.csam.icici.bank.imobile",             // iMobile ICICI
        "com.axis.mobile",                         // Axis Mobile
        "com.msf.kbank.mobile",                    // Kotak811
        "com.unionbank.ecommerce.mobile.android",  // Union Ease / Vyom
        "com.canarabank.mobility",                 // Canara ai1
        "com.Version1",                            // PNB One
        "com.bankofbaroda.mconnect",               // bob World
        "com.fedmobile",                           // FedMobile
        "com.indusind.indusmobile",                // IndusMobile
        "com.idbi.mpassbook",                      // IDBI
        // Gov ID, Password Managers & Authenticators
        "com.digilocker.android",                  // DigiLocker
        "com.lastpass.lpandroid",                  // LastPass
        "com.x8bit.bitwarden",                     // Bitwarden
        "com.onepassword.android",                 // 1Password
        "com.google.android.apps.authenticator2",  // Google Authenticator
        "com.authy.authy",                         // Authy
        "com.azure.authenticator",                 // Microsoft Authenticator
        "com.samsung.android.samsungpass",         // Samsung Pass
        "proton.android.pass"                      // Proton Pass
    )

    private val BLOCKED_PKG_KEYWORDS = listOf(
        "mobilebanking", "netbanking", "upiapp", "mpassbook", "supermoney",
        "unionease", "unionbank", "vyom", "authenticator", "passwordmanager",
        "bitwarden", "lastpass", "1password", "digilocker"
    )

    fun isBlockedPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (HARD_BLOCKED_PACKAGES.contains(packageName)) return true
        val low = packageName.lowercase()
        return BLOCKED_PKG_KEYWORDS.any { low.contains(it) }
    }

    /**
     * Screen-level payment/PIN intelligence (so normal shopping apps like Amazon, Flipkart,
     * Zomato, and Swiggy stay 100% USABLE — only their wallet/UPI/card/PIN screens are shielded!).
     */
    fun isSensitivePaymentScreen(packageName: String?, screenText: String): Boolean {
        if (isBlockedPackage(packageName)) return true
        val low = screenText.lowercase()
        val strongCues = listOf(
            "upi pin", "enter upi pin", "enter mpin", "mpin", "enter pin",
            "cvv", "card number", "expiry date", "net banking", "netbanking",
            "enter your password", "enter password", "account number", "ifsc",
            "amazon pay upi", "select a bank account", "link bank account",
            "verify your bank", "razorpay", "cashfree", "debit card", "credit card"
        )
        return strongCues.any { low.contains(it) }
    }

    fun sanitizeForCloud(
        rawText: String,
        vaultEntries: List<VaultEntry>,
        emergencyPhone: String = ""
    ): SanitizedResult {
        var text = rawText
        var count = 0
        val replacements = mutableMapOf<String, String>()

        // 1. Replace exact Vault values first (longest first so partial matches don't clash)
        val sortedVault = vaultEntries
            .filter { it.secretValue.length >= 3 }
            .sortedByDescending { it.secretValue.length }

        for (entry in sortedVault) {
            val idx = text.indexOf(entry.secretValue, ignoreCase = true)
            if (idx >= 0) {
                val token = "[${entry.placeholderKey}]"
                text = text.replace(entry.secretValue, token, ignoreCase = true)
                replacements[token] = entry.secretValue
                count++
            }
        }

        if (emergencyPhone.length >= 8 && text.contains(emergencyPhone)) {
            text = text.replace(emergencyPhone, "[EMERGENCY_PHONE]")
            replacements["[EMERGENCY_PHONE]"] = emergencyPhone
            count++
        }

        // 2. Pattern-based scrubbers (safety net for anything not yet saved in Vault)
        text = OTP_CONTEXT_REGEX.replace(text) { m ->
            count++
            "${m.groupValues[1]} [SECRET_HIDDEN]"
        }
        text = CARD_REGEX.replace(text) {
            count++
            "[CARD_HIDDEN]"
        }
        text = AADHAAR_REGEX.replace(text) {
            count++
            "[AADHAAR_HIDDEN]"
        }
        text = PAN_REGEX.replace(text) {
            count++
            "[PAN_HIDDEN]"
        }
        text = PHONE_REGEX.replace(text) {
            count++
            "[PHONE_HIDDEN]"
        }
        text = EMAIL_REGEX.replace(text) {
            count++
            "[EMAIL_HIDDEN]"
        }

        return SanitizedResult(
            sanitizedText = text,
            redactionCount = count,
            placeholderMap = replacements
        )
    }

    /** Restores safe non-ID placeholders (like [CONTACT_1] display names) only on-device if needed. */
    fun restoreLocalDisplay(reply: String, placeholderMap: Map<String, String>): String {
        var out = reply
        placeholderMap.forEach { (token, original) ->
            // Never speak raw Aadhaar/PAN/phone accidentally echoed back
            if (!token.contains("AADHAAR") && !token.contains("PAN") && !token.contains("CARD")) {
                out = out.replace(token, original)
            }
        }
        return out
    }
}

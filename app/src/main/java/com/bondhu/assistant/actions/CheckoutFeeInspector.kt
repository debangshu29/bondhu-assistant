package com.bondhu.assistant.actions

data class CheckoutFeeReport(
    val totalAmountRs: Int?,
    val codExtraFeeRs: Int?,
    val hasCashOption: Boolean,
    val hasCardOption: Boolean,
    val hasExtraCashFee: Boolean,
    val feeReason: String
) {
    fun buildWarningMessage(appName: String): String {
        val feeText = codExtraFeeRs?.let { "₹$it" } ?: "an extra fee"
        val totalText = totalAmountRs?.let { " (Total ₹$it)" }.orEmpty()
        return "$appName-এ Cash on Delivery-তে অতিরিক্ত $feeText ফি লাগবে$totalText। Card বা Wallet-এ দিলে এই খরচ বাঁচবে। কোনটা নেবেন — Cash না Card?"
    }
}

/**
 * Phase 4 Local Checkout Fee & Total Inspector.
 * Runs 100% ON-DEVICE on raw checkout screen text (zero AI upload!) so Bondhu catches
 * hidden COD / cash handling / convenience / platform fees BEFORE selecting Cash!
 */
object CheckoutFeeInspector {

    private val TOTAL_REGEX = Regex(
        """(?i)(?:grand\s+total|total\s+payable|amount\s+payable|to\s+pay|order\s+total|total(?:\s+amount)?|pay\s+now)\D{0,18}(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?)"""
    )
    private val FALLBACK_RS_REGEX = Regex("""(?i)(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?)""")
    private val COD_FEE_REGEX = Regex(
        """(?i)(cash\s+handling\s+fee|cod\s+(?:fee|charge|charges)|cash\s+on\s+delivery\s+(?:fee|charge)|pay\s+on\s+delivery\s+fee|convenience\s+fee|handling\s+fee|platform\s+fee)\D{0,20}(?:₹|rs\.?|inr)?\s*(\d{1,4})"""
    )
    private val COD_FEE_GENERIC_REGEX = Regex(
        """(?i)(extra\s+fee\s+for\s+(?:cod|cash)|additional\s+charge\s+for\s+cash|cod\s+fee\s+applicable|cash\s+handling\s+charge)"""
    )

    fun inspect(screenText: String): CheckoutFeeReport {
        val clean = screenText.trim()
        val low = clean.lowercase()

        val total = TOTAL_REGEX.find(clean)?.groupValues?.get(1)?.toRsInt()
            ?: FALLBACK_RS_REGEX.findAll(clean).mapNotNull { it.groupValues[1].toRsInt() }.maxOrNull()

        val feeMatch = COD_FEE_REGEX.find(clean)
        val codFee = feeMatch?.groupValues?.get(2)?.toIntOrNull()
        val feeReason = feeMatch?.groupValues?.get(1)?.trim().orEmpty()
        val hasExtra = (codFee != null && codFee > 0) || COD_FEE_GENERIC_REGEX.containsMatchIn(clean)

        val hasCash = low.contains("cash on delivery") || low.contains("pay on delivery") ||
            Regex("""(?i)\bcod\b""").containsMatchIn(clean) || low.contains("cash")
        val hasCard = low.contains("credit card") || low.contains("debit card") ||
            low.contains("add card") || low.contains("card")

        return CheckoutFeeReport(
            totalAmountRs = total,
            codExtraFeeRs = codFee,
            hasCashOption = hasCash,
            hasCardOption = hasCard,
            hasExtraCashFee = hasExtra,
            feeReason = if (feeReason.isNotBlank()) feeReason else if (hasExtra) "extra Cash/COD fee" else ""
        )
    }

    private fun String.toRsInt(): Int? {
        val normalized = replace(",", "").substringBefore(".")
        return normalized.toIntOrNull()?.takeIf { it in 1..10_00_000 }
    }
}

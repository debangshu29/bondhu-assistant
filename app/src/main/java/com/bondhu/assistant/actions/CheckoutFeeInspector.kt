package com.bondhu.assistant.actions

data class CheckoutFeeReport(
    val totalAmountRs: Int?,
    val codExtraFeeRs: Int?,
    val hasCashOption: Boolean,
    val hasCardOption: Boolean,
    val hasUpiOption: Boolean,
    val walletLabel: String?,
    val deliveryAddressHint: String?,
    val hasExtraCashFee: Boolean,
    val feeReason: String,
    val smallCartFeeRs: Int? = null,
    val freeDeliveryShortfallRs: Int? = null,
    val isVerifiedBillScreen: Boolean,
    val isP2PTransferScreen: Boolean
) {
    fun availableOptionsList(): List<String> = buildList {
        if (!walletLabel.isNullOrBlank()) add(walletLabel)
        if (hasCardOption) add("Card (ATM/Credit)")
        if (hasCashOption) add("Cash on Delivery")
        if (hasUpiOption) add("UPI")
    }

    fun smartFeeAdvice(): String? {
        val fee = smallCartFeeRs ?: codExtraFeeRs ?: return null
        if (fee <= 0) return null
        return if (freeDeliveryShortfallRs != null && freeDeliveryShortfallRs > 0) {
            "Extra fee of ₹$fee detected. Add ₹$freeDeliveryShortfallRs more to waive it, or ask me to check another app!"
        } else {
            "Extra fee of ₹$fee detected on this small cart — you can add more items to reduce it or ask me to check another app!"
        }
    }

    fun buildOptionsPrompt(appName: String): String {
        val opts = availableOptionsList()
        val addrPart = if (!deliveryAddressHint.isNullOrBlank()) {
            "ডেলিভারি ঠিকানা দেখাচ্ছে: '$deliveryAddressHint'। ঠিকানাটি কি ঠিক আছে? "
        } else ""
        val amtPart = totalAmountRs?.let { "মোট ₹$it। " }.orEmpty()
        return if (opts.isNotEmpty()) {
            "$addrPart$appName-এ $amtPart" +
                "পেমেন্ট অপশন আছে: ${opts.joinToString(", ")}। কোনটা দিয়ে পেমেন্ট করবেন?"
        } else {
            "$addrPart$appName-এ $amtPart" +
                "কোনো পেমেন্ট অপশন স্পষ্ট দেখা যাচ্ছে না — পেমেন্ট পেজটি খুলে বলুন 'Pay'।"
        }
    }

    fun buildWarningMessage(appName: String): String {
        val feeText = codExtraFeeRs?.let { "₹$it" } ?: "an extra fee"
        val totalText = totalAmountRs?.let { " (Total ₹$it)" }.orEmpty()
        return "$appName-এ Cash on Delivery-তে অতিরিক্ত $feeText ফি লাগবে$totalText। ATM/Credit Card বা Wallet-এ দিলে এই ফি লাগবে না। তবুও কি Cash-এ দেবেন (বলুন 'Cash is okay'), নাকি Card ব্যবহার করবেন?"
    }
}

/**
 * Phase 4 Local Checkout Option, Address, Fee & Verified-Bill Inspector.
 * Runs 100% ON-DEVICE on raw screen text (zero AI upload!).
 * - Detects ALL available payment options (Wallet name, Card, Cash, UPI)
 * - Extracts visible delivery address for mandatory user re-verification
 * - Detects hidden COD / cash handling / convenience / platform fees BEFORE choosing Cash
 * - Distinguishes verified bill payments (electricity/gas/LIC/recharge with Consumer ID)
 *   from P2P person-to-person money transfers (which Bondhu strictly blocks!)
 */
object CheckoutFeeInspector {

    private val TOTAL_REGEX = Regex(
        """(?i)(?:grand\s+total|total\s+payable|amount\s+payable|to\s+pay|order\s+total|bill\s+amount|total(?:\s+amount)?|pay\s+now)\D{0,18}(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?)"""
    )
    private val FALLBACK_RS_REGEX = Regex("""(?i)(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?)""")
    private val COD_FEE_REGEX = Regex(
        """(?i)(cash\s+handling\s+fee|cod\s+(?:fee|charge|charges)|cash\s+on\s+delivery\s+(?:fee|charge)|pay\s+on\s+delivery\s+fee|convenience\s+fee|handling\s+fee|platform\s+fee|small\s+cart\s+fee)\D{0,20}(?:₹|rs\.?|inr)?\s*(\d{1,4})"""
    )
    private val SMALL_CART_FEE_REGEX = Regex(
        """(?i)(?:small\s+cart\s+fee|handling\s+(?:fee|charge)|delivery\s+fee)\D{0,18}(?:₹|rs\.?|inr)\s*(\d{1,4})"""
    )
    private val FREE_DELIVERY_SHORTFALL_REGEX = Regex(
        """(?i)add\s+(?:items?\s+worth\s+)?(?:₹|rs\.?|inr)\s*(\d{1,4})\s+more\s+(?:for|to\s+get|to\s+unlock)\s+free\s+delivery"""
    )
    private val COD_FEE_GENERIC_REGEX = Regex(
        """(?i)(extra\s+fee\s+for\s+(?:cod|cash)|additional\s+charge\s+for\s+cash|cod\s+fee\s+applicable|cash\s+handling\s+charge)"""
    )
    private val WALLET_REGEX = Regex(
        """(?i)(amazon\s+pay(?:\s+balance|\s+wallet)?|flipkart\s+wallet|zomato\s+(?:credits|money|wallet)|swiggy\s+money|ola\s+money|bigbasket\s+wallet|bb\s+wallet|paytm\s+wallet|mobikwik\s+wallet|freecharge\s+wallet|[a-z]+\s+wallet)"""
    )
    private val ADDRESS_REGEX = Regex(
        """(?im)(?:deliver(?:ing)?\s+to|delivery\s+address|shipping\s+address|address)\s*[:\-]?\s*([^\n]{8,95})"""
    )

    private val P2P_BLOCK_CUES = listOf(
        "send money to", "pay anyone", "pay contact", "to mobile number",
        "to bank account", "enter upi id", "scan & pay", "transfer money to friend",
        "pay to phone number", "bank transfer"
    )
    private val VERIFIED_BILL_CUES = listOf(
        "consumer number", "consumer no", "ca number", "customer id",
        "biller", "bill amount", "due date", "electricity bill", "gas bill",
        "lpg", "lic", "insurance premium", "mobile recharge", "postpaid bill",
        "broadband bill", "credit card bill", "water bill", "linked mobile"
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
            low.contains("atm card") || low.contains("add card") || low.contains("card")
        val hasUpi = low.contains("upi") || low.contains("gpay") || low.contains("phonepe")

        val walletLabel = WALLET_REGEX.find(clean)?.groupValues?.get(1)?.trim()?.replace(Regex("\\s+"), " ")
        val addressHint = ADDRESS_REGEX.find(clean)?.groupValues?.get(1)?.trim()?.take(80)

        val isP2P = P2P_BLOCK_CUES.any { low.contains(it) }
        val isBill = !isP2P && VERIFIED_BILL_CUES.count { low.contains(it) } >= 1
        val smallCartFee = SMALL_CART_FEE_REGEX.find(clean)?.groupValues?.get(1)?.toIntOrNull()
        val shortfall = FREE_DELIVERY_SHORTFALL_REGEX.find(clean)?.groupValues?.get(1)?.toIntOrNull()

        return CheckoutFeeReport(
            totalAmountRs = total,
            codExtraFeeRs = codFee,
            hasCashOption = hasCash,
            hasCardOption = hasCard,
            hasUpiOption = hasUpi,
            walletLabel = walletLabel,
            deliveryAddressHint = addressHint,
            hasExtraCashFee = hasExtra,
            feeReason = if (feeReason.isNotBlank()) feeReason else if (hasExtra) "extra Cash/COD fee" else "",
            smallCartFeeRs = smallCartFee,
            freeDeliveryShortfallRs = shortfall,
            isVerifiedBillScreen = isBill,
            isP2PTransferScreen = isP2P
        )
    }

    private fun String.toRsInt(): Int? {
        val normalized = replace(",", "").substringBefore(".")
        return normalized.toIntOrNull()?.takeIf { it in 1..10_00_000 }
    }
}

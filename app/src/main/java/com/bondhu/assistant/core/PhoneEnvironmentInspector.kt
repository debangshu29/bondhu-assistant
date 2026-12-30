package com.bondhu.assistant.core

import android.content.Context
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.bondhu.assistant.model.BillCategory
import com.bondhu.assistant.model.HouseholdBillProfile
import com.bondhu.assistant.privacy.OfficialSourceWhitelist

data class PhoneEnvironmentSnapshot(
    val simCarrier: String,
    val installedTrustedApps: List<Pair<String, String>>, // (packageName, friendlyLabel)
    val bestRechargeApp: Pair<String, String>?,
    val bestBbpsBillHub: Pair<String, String>?
)

/**
 * 100% local, zero-secret environment detector!
 * Fixes the real-world bug where Gemini guessed "Google Pay" even though MyJio was installed!
 * Reads:
 *   1. Active SIM carrier (Jio / Airtel / Vi / BSNL) — safely handles missing permission
 *   2. Actually-installed official telecom, electricity, gas, grocery, pharmacy & ride apps
 *   3. Masked summary of enabled Household Bills (NEVER sends raw Consumer IDs or phone numbers!)
 */
object PhoneEnvironmentInspector {

    fun inspect(context: Context): PhoneEnvironmentSnapshot {
        val carrier = detectSimCarrier(context)
        val pm = context.packageManager
        val installed = OfficialSourceWhitelist.TRUSTED_PAYMENT_PACKAGES.entries
            .filter { (pkg, _) -> pm.getLaunchIntentForPackage(pkg) != null }
            .map { (pkg, label) -> pkg to label }

        val bestRecharge = pickBestRechargeApp(carrier, installed)
        val bestBbpsHub = installed.firstOrNull { (pkg, _) ->
            pkg == "com.jio.myjio" || pkg == "com.myairtelapp"
        }
        return PhoneEnvironmentSnapshot(
            simCarrier = carrier,
            installedTrustedApps = installed,
            bestRechargeApp = bestRecharge,
            bestBbpsBillHub = bestBbpsHub
        )
    }

    /** Pure carrier-to-app selector (unit-testable!). */
    fun pickBestRechargeApp(
        carrier: String,
        installedApps: List<Pair<String, String>>
    ): Pair<String, String>? {
        val low = carrier.lowercase()
        val preferredPkg = when {
            low.contains("jio") -> "com.jio.myjio"
            low.contains("airtel") -> "com.myairtelapp"
            low.contains("vi") || low.contains("vodafone") || low.contains("idea") -> "com.mventus.selfcare.activity"
            else -> null
        }
        if (preferredPkg != null) {
            installedApps.firstOrNull { it.first == preferredPkg }?.let { return it }
        }
        return installedApps.firstOrNull { (pkg, _) ->
            pkg == "com.jio.myjio" || pkg == "com.myairtelapp" || pkg == "com.mventus.selfcare.activity"
        }
    }

    /** Builds compact, strictly secret-free context passed to Vision Agent every step. */
    fun buildPromptContext(
        env: PhoneEnvironmentSnapshot,
        bills: List<HouseholdBillProfile>
    ): String = buildString {
        append("SIM_CARRIER: ${env.simCarrier.ifBlank { "Unknown" }}\n")
        if (env.bestRechargeApp != null) {
            append("PREFERRED_RECHARGE_APP: ${env.bestRechargeApp.second} (${env.bestRechargeApp.first})\n")
        }
        if (env.bestBbpsBillHub != null) {
            append("PREFERRED_BBPS_BILL_HUB (Debit Card+OTP, no UPI needed): ${env.bestBbpsBillHub.second}\n")
        }
        val appNames = env.installedTrustedApps.joinToString(", ") { it.second }
        append("INSTALLED_TRUSTED_APPS: ${appNames.ifBlank { "(none detected — check launcher)" }}\n")
        val activeBills = bills.filter { it.enabled && it.category != BillCategory.HEALTH_INSURANCE }
        if (activeBills.isNotEmpty()) {
            val summary = activeBills.take(10).joinToString("; ") { b ->
                val prov = b.provider.takeIf { it.isNotBlank() }?.let { " | $it" }.orEmpty()
                "[${b.nickname} | ${b.category.id} | ${b.billingCycle.id}$prov | ID:${b.maskedConsumerSummary()}]"
            }
            append("HOUSEHOLD_BILLS_MASKED: $summary\n")
        }
        append("RULE: NEVER guess or open Google Pay / PhonePe / Paytm / bank apps! Use ONLY apps from INSTALLED_TRUSTED_APPS / PREFERRED_RECHARGE_APP / PREFERRED_BBPS_BILL_HUB!\n")
    }.trim()

    fun normalizeCarrierName(raw: String?): String {
        val low = raw?.trim()?.lowercase().orEmpty()
        return when {
            low.isBlank() -> "Unknown"
            low.contains("jio") -> "Jio"
            low.contains("airtel") -> "Airtel"
            low.contains("vodafone") || low.contains("idea") || low == "vi" || low.contains("vi india") -> "Vi"
            low.contains("bsnl") -> "BSNL"
            else -> raw!!.trim().take(24)
        }
    }

    private fun detectSimCarrier(context: Context): String {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                val subMgr = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                val list = subMgr?.activeSubscriptionInfoList
                val first = list?.firstOrNull()
                val name = first?.carrierName?.toString() ?: first?.displayName?.toString()
                if (!name.isNullOrBlank()) return normalizeCarrierName(name)
            }
        } catch (_: SecurityException) {
            // Permission not granted yet; fall back to TelephonyManager below
        } catch (_: Exception) {
        }
        return try {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            val raw = tm?.networkOperatorName?.takeIf { it.isNotBlank() } ?: tm?.simOperatorName
            normalizeCarrierName(raw)
        } catch (_: Exception) {
            "Unknown"
        }
    }
}

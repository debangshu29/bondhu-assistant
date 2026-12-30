package com.bondhu.assistant.core

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.bondhu.assistant.model.BillCategory
import com.bondhu.assistant.model.HouseholdBillProfile
import com.bondhu.assistant.model.VaultEntry
import com.bondhu.assistant.privacy.OfficialSourceWhitelist
import com.bondhu.assistant.privacy.PrivacyGatekeeper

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

        // Dynamically scan ALL launchable user-installed apps (NO hardcoded limit — catches Myntra, Meesho,
        // Urban Company, Airtel, WowEats, BookMyShow, Ixigo, etc. automatically!), excluding banks/UPI & self!
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = try {
            pm.queryIntentActivities(launcherIntent, 0)
        } catch (_: Exception) {
            emptyList()
        }
        val discovered = linkedMapOf<String, String>()
        // First add verified whitelist hits so labels are crisp ("MyJio", "WBSEDCL Vidyut Sahayogi", etc.)
        OfficialSourceWhitelist.TRUSTED_PAYMENT_PACKAGES.forEach { (pkg, label) ->
            if (pm.getLaunchIntentForPackage(pkg) != null) {
                discovered[pkg] = label
            }
        }
        // Then add ALL remaining user-installed third-party apps (excluding banking/UPI/password apps & self)
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || discovered.containsKey(pkg)) continue
            if (PrivacyGatekeeper.isBlockedPackage(pkg)) continue
            val isSys = ((ri.activityInfo?.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isSys) continue
            val label = try {
                ri.loadLabel(pm).toString().trim().ifBlank { pkg.substringAfterLast('.') }
            } catch (_: Exception) {
                pkg.substringAfterLast('.')
            }
            discovered[pkg] = label
        }

        val installed = discovered.entries.map { it.key to it.value }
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

    /**
     * 100% LOCAL verification against saved Household Bills & Vault phone numbers!
     * Tells the Vision Agent ONLY `✓ MATCHES` or `✗ CHECK` — ZERO raw digits ever leave the phone!
     */
    fun buildLocalIdMatchReport(
        screenText: String,
        bills: List<HouseholdBillProfile>,
        vaultEntries: List<VaultEntry>
    ): String {
        val screenDigits = screenText.filter { it.isDigit() }
        if (screenDigits.length < 4) return ""
        val matches = mutableListOf<String>()
        for (b in bills.filter { it.enabled }) {
            val idDigits = b.consumerId.filter { it.isDigit() }
            if (idDigits.length >= 6 && screenDigits.contains(idDigits)) {
                matches.add("${b.nickname} Consumer ID ✓ MATCHES")
            }
            val phDigits = b.registeredPhone.filter { it.isDigit() }.takeLast(10)
            if (phDigits.length == 10 && screenDigits.contains(phDigits)) {
                matches.add("${b.nickname} Mobile ✓ MATCHES")
            }
        }
        for (e in vaultEntries.filter { it.category == "PHONE" }) {
            val phDigits = e.secretValue.filter { it.isDigit() }.takeLast(10)
            if (phDigits.length == 10 && screenDigits.contains(phDigits) && matches.none { it.contains("Mobile ✓") }) {
                matches.add("Saved ${e.label} Mobile ✓ MATCHES")
            }
        }
        return matches.distinct().joinToString("; ")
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
        val ignoreLabels = listOf(
            "print service", "enhance-x", "smartthings", "thinq", "simcity", "carrom", "tennis clash",
            "play games", "smart tutor", "tips", "voice recorder", "clock", "notes", "note", "files",
            "expert raw", "pinterest", "linkedin", "copilot", "claude", "chatgpt", "translate", "lens",
            "wallet", "union ease", "calculator", "sheets", "excel", "word", "drive"
        )
        val appNames = env.installedTrustedApps
            .map { it.second }
            .filter { name -> ignoreLabels.none { name.lowercase().contains(it) } }
            .distinct()
            .take(32)
            .joinToString(", ")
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

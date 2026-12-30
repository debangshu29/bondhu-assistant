package com.bondhu.assistant.privacy

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build

enum class AppTrustLevel {
    KNOWN_OFFICIAL,         // Verified official package ID from OfficialSourceWhitelist
    TRUSTED_STORE,          // Pre-installed OEM/Android system app
    PLAY_STORE_UNVERIFIED,  // From Play Store / OEM store, NOT yet in verified list (soft payment warning!)
    UNKNOWN_SOURCE,         // Sideloaded APK or suspected brand-clone/phishing app (strong warning!)
    HARD_BLOCKED            // Password managers / DigiLocker — never read or auto-fill
}

data class AppTrustReport(
    val packageName: String,
    val appLabel: String,
    val level: AppTrustLevel,
    val installerSource: String,
    val reason: String
) {
    /** True ONLY for verified official packages or pre-installed system apps (not arbitrary Play Store clones!). */
    val isTrusted: Boolean
        get() = level == AppTrustLevel.TRUSTED_STORE || level == AppTrustLevel.KNOWN_OFFICIAL

    /** True for any legitimate non-blocked store app suitable for normal browsing & ordering. */
    val isSafeToBrowse: Boolean
        get() = level != AppTrustLevel.HARD_BLOCKED && level != AppTrustLevel.UNKNOWN_SOURCE
}

/**
 * Dynamic, non-hardcoded app legitimacy checker (works for WowEats, KFC, Burger King,
 * GoMechanic, Cars24, Yatri Sathi, inDrive, Meesho, Ixigo, Yatra, Cleartrip, BookMyShow,
 * Urban Company, and ANY future app installed on the phone!).
 *
 * v4.0 Hardening:
 * - No longer blindly treats EVERY Play Store app as equal to a verified official app.
 * - Flags possible brand-clone / phishing impersonators (e.g., "Zomato Offers", "SBI KYC Update")
 *   whose package name does not match OfficialSourceWhitelist!
 */
object AppLegitimacyChecker {

    private val TRUSTED_INSTALLERS = setOf(
        "com.android.vending",              // Google Play Store
        "com.google.android.feedback",
        "com.samsung.android.app.samsungapps", // Samsung Galaxy Store
        "com.amazon.venezia",               // Amazon Appstore
        "com.xiaomi.discover",              // Xiaomi GetApps
        "com.xiaomi.mipicks",
        "com.heytap.market",                // Oppo / OnePlus App Market
        "com.oppo.market",
        "com.vivo.appstore",                // Vivo V-Appstore
        "com.huawei.appmarket"
    )

    private val BRAND_CLONE_KEYWORDS = listOf(
        "amazon", "flipkart", "zomato", "swiggy", "blinkit", "zepto", "jiomart",
        "myjio", "airtel", "indane", "indianoil", "bharatgas", "hpgas", "wbsedcl",
        "cesc", "irctc", "lic digital", "uber", "rapido", "ola cabs",
        "sbi ", "yono", "hdfc", "icici", "axis bank", "union bank", "kyc update",
        "income tax", "aadhaar", "pan card", "free cash", "loan approve"
    )

    private val SYSTEM_DIALOG_PACKAGES = setOf(
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.systemui",
        "com.android.credentialmanager",
        "com.google.android.gms",
        "android"
    )

    fun isSystemDialogPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return packageName in SYSTEM_DIALOG_PACKAGES ||
            packageName.contains("permissioncontroller", ignoreCase = true) ||
            packageName.contains("biometric", ignoreCase = true)
    }

    fun isLikelyBrandClone(packageName: String, appLabel: String): Boolean {
        if (OfficialSourceWhitelist.TRUSTED_PAYMENT_PACKAGES.containsKey(packageName)) return false
        val lowLabel = appLabel.trim().lowercase()
        val lowPkg = packageName.trim().lowercase()
        // Allow legitimate companion apps from official Google/Microsoft/OEM prefixes
        if (lowPkg.startsWith("com.google.") || lowPkg.startsWith("com.android.") || lowPkg.startsWith("com.samsung.")) {
            return false
        }
        return BRAND_CLONE_KEYWORDS.any { lowLabel.contains(it) }
    }

    fun evaluate(context: Context, packageName: String): AppTrustReport {
        if (packageName.isBlank()) {
            return AppTrustReport("", "Unknown app", AppTrustLevel.UNKNOWN_SOURCE, "", "No active app detected")
        }
        val pm = context.packageManager
        val appLabel = try {
            val ai = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(ai).toString().trim().ifBlank { packageName }
        } catch (_: Exception) {
            packageName
        }

        if (PrivacyGatekeeper.isBlockedPackage(packageName)) {
            return AppTrustReport(
                packageName, appLabel, AppTrustLevel.HARD_BLOCKED, "protected",
                "Protected banking/UPI/ID/password app — Bondhu never reads or fills here."
            )
        }

        val isSystemApp = try {
            val ai = pm.getApplicationInfo(packageName, 0)
            (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        } catch (_: Exception) {
            false
        }

        val installer = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(packageName).installingPackageName.orEmpty()
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(packageName).orEmpty()
            }
        } catch (_: Exception) {
            ""
        }

        return evaluateSignals(
            packageName = packageName,
            appLabel = appLabel,
            installerPackage = installer,
            isSystemApp = isSystemApp
        )
    }

    /** Pure helper so unit tests can verify every install-source & clone scenario! */
    fun evaluateSignals(
        packageName: String,
        appLabel: String,
        installerPackage: String,
        isSystemApp: Boolean
    ): AppTrustReport {
        if (OfficialSourceWhitelist.TRUSTED_PAYMENT_PACKAGES.containsKey(packageName)) {
            return AppTrustReport(
                packageName, appLabel, AppTrustLevel.KNOWN_OFFICIAL, installerPackage.ifBlank { "official" },
                "$appLabel is a verified official app."
            )
        }
        if (isLikelyBrandClone(packageName, appLabel)) {
            return AppTrustReport(
                packageName, appLabel, AppTrustLevel.UNKNOWN_SOURCE, installerPackage.ifBlank { "clone_check" },
                "$appLabel looks like an unofficial copy or look-alike of a well-known brand/bank (package: $packageName)."
            )
        }
        if (isSystemApp) {
            return AppTrustReport(
                packageName, appLabel, AppTrustLevel.TRUSTED_STORE, "system",
                "$appLabel is a pre-installed system app."
            )
        }
        if (installerPackage in TRUSTED_INSTALLERS) {
            val storeName = if (installerPackage == "com.android.vending") "Google Play Store" else "official phone app store"
            return AppTrustReport(
                packageName, appLabel, AppTrustLevel.PLAY_STORE_UNVERIFIED, installerPackage,
                "$appLabel was installed from $storeName, but is not on Bondhu's verified official list — double-check before entering card details."
            )
        }
        return AppTrustReport(
            packageName,
            appLabel,
            AppTrustLevel.UNKNOWN_SOURCE,
            installerPackage.ifBlank { "sideload" },
            "$appLabel was NOT installed from Google Play Store (${installerPackage.ifBlank { "unknown APK source" }})."
        )
    }

    fun buildAiReputationPrompt(appLabel: String, packageName: String): String {
        return """
            Is the Android app "$appLabel" (package: $packageName) a legitimate, well-known service/brand in India, or is it suspicious/unknown?
            Reply with ONLY ONE single line:
            LEGIT|<short 1-sentence reason>
            or
            RISKY|<short 1-sentence reason>
        """.trimIndent()
    }
}

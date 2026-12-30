package com.bondhu.assistant.privacy

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build

enum class AppTrustLevel {
    TRUSTED_STORE,   // Installed from Google Play / OEM store / pre-installed system app
    KNOWN_OFFICIAL,  // Also recognized from verified official list
    UNKNOWN_SOURCE,  // Sideloaded APK / unknown browser download — WARN strongly!
    HARD_BLOCKED     // Password managers / DigiLocker — never read or auto-fill
}

data class AppTrustReport(
    val packageName: String,
    val appLabel: String,
    val level: AppTrustLevel,
    val installerSource: String,
    val reason: String
) {
    val isTrusted: Boolean
        get() = level == AppTrustLevel.TRUSTED_STORE || level == AppTrustLevel.KNOWN_OFFICIAL
}

/**
 * Dynamic, non-hardcoded app legitimacy checker (works for WowEats, KFC, Burger King,
 * GoMechanic, Cars24, Yatri Sathi, inDrive, Meesho, Ixigo, Yatra, Cleartrip, BookMyShow,
 * Urban Company, and ANY future app installed on the phone!).
 *
 * Uses real Android PackageManager install-source & system-app metadata (never locks the
 * user to a fixed list of apps!).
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

        // Password managers & DigiLocker stay hard-blocked
        if (packageName in setOf(
                "com.digilocker.android",
                "com.lastpass.lpandroid",
                "com.x8bit.bitwarden",
                "com.onepassword.android"
            )
        ) {
            return AppTrustReport(
                packageName, appLabel, AppTrustLevel.HARD_BLOCKED, "protected",
                "Protected ID/password manager — Bondhu never reads or fills here."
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

    /** Pure helper so unit tests can verify every install-source scenario! */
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
        if (installerPackage in TRUSTED_INSTALLERS) {
            val storeName = if (installerPackage == "com.android.vending") "Google Play Store" else "official phone app store"
            return AppTrustReport(
                packageName, appLabel, AppTrustLevel.TRUSTED_STORE, installerPackage,
                "$appLabel was installed from $storeName."
            )
        }
        if (isSystemApp) {
            return AppTrustReport(
                packageName, appLabel, AppTrustLevel.TRUSTED_STORE, "system",
                "$appLabel is a pre-installed system app."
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

package com.bondhu.assistant.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import com.bondhu.assistant.notifications.BondhuNotificationListener

enum class HealthIssueType {
    ACCESSIBILITY_KILLED_BY_OS,
    NOTIF_LISTENER_KILLED_BY_OS,
    BATTERY_RESTRICTED
}

data class ServiceHealthReport(
    val accessibilityEnabled: Boolean,
    val accessibilityAlive: Boolean,
    val notifListenerEnabled: Boolean,
    val notifListenerAlive: Boolean,
    val batteryUnrestricted: Boolean,
    val isSamsungDevice: Boolean,
    val issues: List<HealthIssueType>
) {
    val hasCriticalKill: Boolean
        get() = issues.any {
            it == HealthIssueType.ACCESSIBILITY_KILLED_BY_OS ||
                it == HealthIssueType.NOTIF_LISTENER_KILLED_BY_OS
        }
}

/**
 * Detects silent background kills (especially Samsung One UI killing AccessibilityService or
 * NotificationListenerService while the Settings toggle still appears ON!).
 */
object ServiceHealthChecker {

    fun evaluate(
        accessibilityEnabled: Boolean,
        accessibilityAlive: Boolean,
        notifListenerEnabled: Boolean,
        notifListenerAlive: Boolean,
        batteryUnrestricted: Boolean,
        manufacturer: String
    ): ServiceHealthReport {
        val isSamsung = manufacturer.contains("samsung", ignoreCase = true)
        val issues = mutableListOf<HealthIssueType>()
        if (accessibilityEnabled && !accessibilityAlive) {
            issues.add(HealthIssueType.ACCESSIBILITY_KILLED_BY_OS)
        }
        if (notifListenerEnabled && !notifListenerAlive) {
            issues.add(HealthIssueType.NOTIF_LISTENER_KILLED_BY_OS)
        }
        if (!batteryUnrestricted && (isSamsung || accessibilityEnabled || notifListenerEnabled)) {
            issues.add(HealthIssueType.BATTERY_RESTRICTED)
        }
        return ServiceHealthReport(
            accessibilityEnabled = accessibilityEnabled,
            accessibilityAlive = accessibilityAlive,
            notifListenerEnabled = notifListenerEnabled,
            notifListenerAlive = notifListenerAlive,
            batteryUnrestricted = batteryUnrestricted,
            isSamsungDevice = isSamsung,
            issues = issues
        )
    }

    fun check(context: Context): ServiceHealthReport {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val unrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
        return evaluate(
            accessibilityEnabled = BondhuAccessibilityService.isEnabled(context),
            accessibilityAlive = BondhuAccessibilityService.instance != null,
            notifListenerEnabled = BondhuNotificationListener.isEnabled(context),
            notifListenerAlive = BondhuNotificationListener.isConnected,
            batteryUnrestricted = unrestricted,
            manufacturer = Build.MANUFACTURER.orEmpty()
        )
    }

    fun openBatterySettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    fun openAppDetailsSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }
}

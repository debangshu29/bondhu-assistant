package com.bondhu.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.bondhu.assistant.privacy.PrivacyGatekeeper

enum class PendingWaGoalType {
    SEND_MESSAGE,
    VOICE_CALL,
    VIDEO_CALL
}

data class PendingWaGoal(
    val type: PendingWaGoalType,
    val expiresAtMs: Long
)

/**
 * Optional, strictly safety-gated WhatsApp-only Accessibility helper.
 * - Hard-blocked on ALL banking, UPI, gov ID, and password apps.
 * - Does NOTHING unless Bondhu explicitly arms a confirmed goal after user says YES.
 * - Automatically expires after 12 seconds so it never taps unexpectedly.
 */
class BondhuAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val goal = activeGoal ?: return
        if (System.currentTimeMillis() > goal.expiresAtMs) {
            activeGoal = null
            return
        }
        val pkg = event?.packageName?.toString() ?: return
        if (PrivacyGatekeeper.isBlockedPackage(pkg)) {
            activeGoal = null
            return
        }
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return

        val root = rootInActiveWindow ?: return
        val clicked = when (goal.type) {
            PendingWaGoalType.SEND_MESSAGE ->
                clickById(root, "$pkg:id/send") || clickByDesc(root, "Send")
            PendingWaGoalType.VOICE_CALL ->
                clickByDesc(root, "Voice call") || clickByDesc(root, "Audio call") || clickByDesc(root, "Call")
            PendingWaGoalType.VIDEO_CALL ->
                clickByDesc(root, "Video call")
        }
        if (clicked) {
            activeGoal = null
        }
    }

    override fun onInterrupt() {
        activeGoal = null
    }

    private fun clickById(root: AccessibilityNodeInfo, viewId: String): Boolean {
        val nodes = root.findAccessibilityNodeInfosByViewId(viewId) ?: return false
        for (node in nodes) {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            var p = node.parent
            while (p != null) {
                if (p.isClickable && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                p = p.parent
            }
        }
        return false
    }

    private fun clickByDesc(root: AccessibilityNodeInfo, targetDesc: String): Boolean {
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            val desc = n.contentDescription?.toString().orEmpty()
            if (desc.equals(targetDesc, ignoreCase = true) ||
                desc.contains(targetDesc, ignoreCase = true)
            ) {
                if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                val parent = n.parent
                if (parent != null && parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { q.add(it) }
            }
        }
        return false
    }

    companion object {
        @Volatile
        private var activeGoal: PendingWaGoal? = null

        fun armGoal(type: PendingWaGoalType, timeoutMs: Long = 12_000L) {
            activeGoal = PendingWaGoal(type, System.currentTimeMillis() + timeoutMs)
        }

        fun clearGoal() {
            activeGoal = null
        }

        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val cn = ComponentName(context, BondhuAccessibilityService::class.java)
            return flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString())
        }
    }
}

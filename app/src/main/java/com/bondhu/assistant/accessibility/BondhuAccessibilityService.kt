package com.bondhu.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.bondhu.assistant.privacy.PrivacyGatekeeper

enum class PendingGoalType {
    WA_SEND_MESSAGE,
    WA_VOICE_CALL,
    WA_VIDEO_CALL,
    YT_PLAY_FIRST,
    FILL_AND_SUBMIT_OTP
}

data class PendingAccessibilityGoal(
    val type: PendingGoalType,
    val payload: String = "",
    val notBeforeMs: Long = 0L,
    val expiresAtMs: Long
)

/**
 * Optional, strictly safety-gated helper service.
 * - Hard-blocked on password managers and untrusted screens unless explicitly armed after YES.
 * - WhatsApp mode: types message into chat box if needed, then taps Send / Voice / Video Call.
 * - OTP mode: fills confirmed fresh OTP ONLY after user explicitly says YES to fill & submit.
 * - Auto-expires after 15 seconds so it never taps unexpectedly.
 */
class BondhuAccessibilityService : AccessibilityService() {

    private var lastActionMs = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val goal = activeGoal ?: return
        val now = System.currentTimeMillis()
        if (now > goal.expiresAtMs) {
            activeGoal = null
            return
        }
        if (now < goal.notBeforeMs) return
        if (now - lastActionMs < 450L) return

        val pkg = event?.packageName?.toString() ?: return
        val root = rootInActiveWindow ?: return

        when (goal.type) {
            PendingGoalType.WA_SEND_MESSAGE -> {
                if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return
                if (PrivacyGatekeeper.isBlockedPackage(pkg)) {
                    activeGoal = null
                    return
                }
                // If chat message box exists and is empty, fill it first
                if (goal.payload.isNotBlank()) {
                    val entryNodes = root.findAccessibilityNodeInfosByViewId("$pkg:id/entry")
                    val entry = entryNodes?.firstOrNull()
                    if (entry != null && entry.text.isNullOrBlank()) {
                        val args = Bundle().apply {
                            putCharSequence(
                                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                goal.payload
                            )
                        }
                        entry.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        lastActionMs = now
                        return
                    }
                }
                val sent = clickById(root, "$pkg:id/send") ||
                    clickByDesc(root, listOf("Send", "পাঠান"))
                if (sent) {
                    activeGoal = null
                    lastActionMs = now
                }
            }

            PendingGoalType.WA_VOICE_CALL -> {
                if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return
                val called = clickById(root, "$pkg:id/menuitem_call") ||
                    clickByDesc(root, listOf("Voice call", "Audio call", "Call"))
                if (called) {
                    activeGoal = null
                    lastActionMs = now
                }
            }

            PendingGoalType.WA_VIDEO_CALL -> {
                if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return
                val called = clickById(root, "$pkg:id/menuitem_video_call") ||
                    clickByDesc(root, listOf("Video call"))
                if (called) {
                    activeGoal = null
                    lastActionMs = now
                }
            }

            PendingGoalType.YT_PLAY_FIRST -> {
                if (pkg != "com.google.android.youtube") return
                // If YouTube already opened the watch player (e.g. via MEDIA_PLAY_FROM_SEARCH), stop cleanly!
                if (isYouTubeVideoPlayingScreen(root)) {
                    activeGoal = null
                    return
                }
                // Click the first real video result item inside YouTube search results
                val clicked = clickFirstYouTubeVideo(root, goal.payload)
                if (clicked) {
                    activeGoal = null
                    lastActionMs = now
                }
            }

            PendingGoalType.FILL_AND_SUBMIT_OTP -> {
                // Only run after explicit user YES confirmation; tries first editable OTP field + Submit/Verify
                val otp = goal.payload
                if (otp.isBlank()) {
                    activeGoal = null
                    return
                }
                val filled = fillOtpInput(root, otp)
                if (filled) {
                    clickByText(root, listOf("Submit", "Verify", "Confirm", "Proceed", "Continue", "OK", "সাবমিট"))
                    activeGoal = null
                    lastActionMs = now
                }
            }
        }
    }

    override fun onInterrupt() {
        activeGoal = null
    }

    private fun isYouTubeVideoPlayingScreen(root: AccessibilityNodeInfo): Boolean {
        val ids = listOf(
            "com.google.android.youtube:id/player_fragment_container",
            "com.google.android.youtube:id/watch_player"
        )
        for (id in ids) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            if (!nodes.isNullOrEmpty()) return true
        }
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            val d = n.contentDescription?.toString().orEmpty()
            if (d.equals("Pause video", ignoreCase = true) || d.equals("Play video", ignoreCase = true) ||
                d.equals("Minimise player", ignoreCase = true) || d.equals("Minimize player", ignoreCase = true)
            ) {
                return true
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        return false
    }

    private fun clickFirstYouTubeVideo(root: AccessibilityNodeInfo, query: String): Boolean {
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        val minTop = (screenH * 0.16f).toInt()
        val maxBottom = (screenH * 0.88f).toInt()
        val queryWords = query.lowercase()
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in setOf("song", "music", "video", "play", "open", "the", "and") }
        val skipPhrases = listOf(
            "sponsored", "ad ", "search", "voice search", "filter", "navigate up", "back",
            "cast", "more actions", "subscribe", "share", "menu", "clear", "shorts"
        )

        val candidates = mutableListOf<AccessibilityNodeInfo>()
        val fallbackLargeCards = mutableListOf<AccessibilityNodeInfo>()
        val rect = Rect()

        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            if (n.isClickable && n.isVisibleToUser) {
                n.getBoundsInScreen(rect)
                val w = rect.width()
                val h = rect.height()
                val inResultsBand = rect.top >= minTop && rect.top <= maxBottom && w >= screenW * 0.55f && h >= dpPx(72)
                if (inResultsBand) {
                    val combined = collectSubtreeLabel(n).lowercase()
                    val isSkip = skipPhrases.any { combined.startsWith(it) || combined == it.trim() } ||
                        combined.contains("sponsored") || combined.contains("install")
                    if (!isSkip) {
                        val hasVideoMeta = combined.contains("view") ||
                            combined.contains("ago") ||
                            combined.contains("minute") ||
                            combined.contains("second") ||
                            combined.contains("hour") ||
                            combined.contains("go to channel") ||
                            combined.contains("play video")
                        val matchesQuery = queryWords.isNotEmpty() && queryWords.any { combined.contains(it) }
                        if (hasVideoMeta || matchesQuery) {
                            candidates.add(n)
                        } else if (h >= dpPx(140)) {
                            fallbackLargeCards.add(n)
                        }
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }

        // Prefer first card matching metadata/query, sorted top-to-bottom on screen
        val bestList = (if (candidates.isNotEmpty()) candidates else fallbackLargeCards)
            .sortedBy { node ->
                val r = Rect()
                node.getBoundsInScreen(r)
                r.top
            }
        for (node in bestList) {
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        return false
    }

    private fun collectSubtreeLabel(node: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(node)
        var visited = 0
        while (stack.isNotEmpty() && visited < 28) {
            val cur = stack.removeFirst()
            visited++
            cur.contentDescription?.let { if (it.isNotBlank()) sb.append(it).append(' ') }
            cur.text?.let { if (it.isNotBlank()) sb.append(it).append(' ') }
            for (i in 0 until cur.childCount) cur.getChild(i)?.let { stack.add(it) }
        }
        return sb.toString().trim()
    }

    private fun dpPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    private fun fillOtpInput(root: AccessibilityNodeInfo, otp: String): Boolean {
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            if (n.isEditable && n.isFocusable) {
                val hint = (n.hintText?.toString().orEmpty() + " " + n.contentDescription?.toString().orEmpty()).lowercase()
                if (hint.contains("otp") || hint.contains("code") || hint.contains("pin") || n.text.isNullOrBlank()) {
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, otp)
                    }
                    if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        return false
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

    private fun clickByDesc(root: AccessibilityNodeInfo, targets: List<String>): Boolean {
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            val desc = n.contentDescription?.toString().orEmpty()
            if (targets.any { desc.equals(it, ignoreCase = true) || desc.contains(it, ignoreCase = true) }) {
                if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                n.parent?.let { p ->
                    if (p.isClickable && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        return false
    }

    private fun clickByText(root: AccessibilityNodeInfo, targets: List<String>): Boolean {
        for (t in targets) {
            val nodes = root.findAccessibilityNodeInfosByText(t) ?: continue
            for (n in nodes) {
                if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                n.parent?.let { p ->
                    if (p.isClickable && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                }
            }
        }
        return false
    }

    companion object {
        @Volatile
        private var activeGoal: PendingAccessibilityGoal? = null

        fun armGoal(
            type: PendingGoalType,
            payload: String = "",
            timeoutMs: Long = 15_000L,
            delayMs: Long = 0L
        ) {
            val now = System.currentTimeMillis()
            activeGoal = PendingAccessibilityGoal(type, payload, now + delayMs, now + timeoutMs)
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

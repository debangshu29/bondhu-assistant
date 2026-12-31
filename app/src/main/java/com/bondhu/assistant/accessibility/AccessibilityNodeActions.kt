package com.bondhu.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.DisplayMetrics
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Pure/focused AccessibilityNodeInfo action & query helpers extracted from BondhuAccessibilityService
 * so the service itself stays small, readable, and easy to maintain.
 */
internal object AccessibilityNodeActions {

    private const val TAG = "BondhuA11y"

    fun dpPx(dm: DisplayMetrics, dp: Int): Int = (dp * dm.density).toInt()

    fun dispatchSimpleGesture(service: AccessibilityService, path: Path, durationMs: Long): Boolean {
        return try {
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            service.dispatchGesture(gesture, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "dispatchGesture failed: ${e.javaClass.simpleName}")
            false
        }
    }

    fun tapNodeOrGesture(service: AccessibilityService, node: AccessibilityNodeInfo?, bounds: Rect): Boolean {
        if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        var p = node?.parent
        var hops = 0
        while (p != null && hops < 3) {
            if (p.isClickable && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            p = p.parent
            hops++
        }
        if (!bounds.isEmpty) {
            val path = Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }
            return dispatchSimpleGesture(service, path, 70L)
        }
        return false
    }

    fun findBestEditableInput(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var focusedInput: AccessibilityNodeInfo? = null
        var searchInput: AccessibilityNodeInfo? = null
        var anyInput: AccessibilityNodeInfo? = null
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            if (n.isVisibleToUser && n.isEditable) {
                if (n.isFocused) focusedInput = n
                val desc = (n.hintText?.toString().orEmpty() + " " + n.contentDescription?.toString().orEmpty()).lowercase()
                if (desc.contains("search") || desc.contains("find") || desc.contains("where") ||
                    desc.contains("drop") || desc.contains("destination") || desc.contains("dish") ||
                    desc.contains("product") || desc.contains("location")
                ) {
                    searchInput = n
                }
                if (anyInput == null) anyInput = n
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        return focusedInput ?: searchInput ?: anyInput
    }

    /**
     * Collapses repeated accessibility text (e.g. "Add to cart Add to cart" -> "Add to cart",
     * "Pay ₹144 Pay ₹144" -> "Pay ₹144") so Bondhu never stutters button names aloud.
     */
    fun dedupeRepeatedLabel(raw: String): String {
        val clean = raw.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return clean
        val words = clean.split(" ")
        if (words.size >= 2 && words.size % 2 == 0) {
            val half = words.size / 2
            val first = words.subList(0, half).joinToString(" ")
            val second = words.subList(half, words.size).joinToString(" ")
            if (first.equals(second, ignoreCase = true)) return first
        }
        return clean
    }

    fun collectRichLabel(node: AccessibilityNodeInfo): String {
        val seen = linkedSetOf<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(node)
        var visited = 0
        var totalLen = 0
        while (stack.isNotEmpty() && visited < 40 && totalLen < 160) {
            val cur = stack.removeFirst()
            visited++
            listOf(cur.hintText, cur.contentDescription, cur.text).forEach { cs ->
                val part = cs?.toString()?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                if (part.isNotBlank() && seen.none { it.equals(part, ignoreCase = true) }) {
                    seen.add(part)
                    totalLen += part.length + 1
                }
            }
            for (i in 0 until cur.childCount) cur.getChild(i)?.let { stack.add(it) }
        }
        return dedupeRepeatedLabel(seen.joinToString(" "))
    }

    fun collectSubtreeLabel(node: AccessibilityNodeInfo): String {
        val seen = linkedSetOf<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(node)
        var visited = 0
        while (stack.isNotEmpty() && visited < 28) {
            val cur = stack.removeFirst()
            visited++
            listOf(cur.contentDescription, cur.text).forEach { cs ->
                val part = cs?.toString()?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                if (part.isNotBlank() && seen.none { it.equals(part, ignoreCase = true) }) {
                    seen.add(part)
                }
            }
            for (i in 0 until cur.childCount) cur.getChild(i)?.let { stack.add(it) }
        }
        return dedupeRepeatedLabel(seen.joinToString(" "))
    }

    fun clickCameraShutter(service: AccessibilityService, root: AccessibilityNodeInfo, pkg: String): Boolean {
        val idSuffixes = listOf(
            "shutter_button", "camera_shutter_button", "btn_shutter",
            "capture_button", "photo_shutter_button", "v9_shutter_button_internal"
        )
        for (suffix in idSuffixes) {
            if (clickById(root, "$pkg:id/$suffix")) return true
        }
        val descHits = listOf(
            "Shutter", "Take photo", "Take picture", "Capture", "Take a photo",
            "Camera button", "Photo button", "Click photo", "Snap"
        )
        if (clickByDesc(root, descHits)) return true

        val dm = service.resources.displayMetrics
        val centerX = dm.widthPixels / 2
        val minTop = (dm.heightPixels * 0.68f).toInt()
        val rect = Rect()
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var best: Pair<AccessibilityNodeInfo, Rect>? = null
        var bestDist = Int.MAX_VALUE
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            if (n.isClickable && n.isVisibleToUser) {
                n.getBoundsInScreen(rect)
                if (rect.top >= minTop && rect.width() >= dpPx(dm, 48) && rect.height() >= dpPx(dm, 48)) {
                    val dist = kotlin.math.abs(rect.centerX() - centerX)
                    if (dist < dpPx(dm, 90) && dist < bestDist) {
                        bestDist = dist
                        best = n to Rect(rect)
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        if (best != null) {
            return tapNodeOrGesture(service, best.first, best.second)
        }
        if (BondhuAccessibilityService.isCameraPackage(pkg)) {
            val path = Path().apply { moveTo(dm.widthPixels / 2f, dm.heightPixels * 0.855f) }
            return dispatchSimpleGesture(service, path, 90L)
        }
        return false
    }

    fun isYouTubeVideoPlayingScreen(root: AccessibilityNodeInfo): Boolean {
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

    fun clickOrdinalContentCard(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        ordinal: Int,
        query: String
    ): Boolean {
        val cards = findContentCards(service.resources.displayMetrics, root, query)
        if (cards.isEmpty()) return false
        val target = if (ordinal == -1) cards.last() else cards.getOrNull((ordinal - 1).coerceAtLeast(0)) ?: cards.first()
        val r = Rect()
        target.first.getBoundsInScreen(r)
        return tapNodeOrGesture(service, target.first, r)
    }

    fun findContentCards(
        dm: DisplayMetrics,
        root: AccessibilityNodeInfo,
        query: String
    ): List<Pair<AccessibilityNodeInfo, String>> {
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        val minTop = (screenH * 0.14f).toInt()
        val maxBottom = (screenH * 0.89f).toInt()
        val queryWords = query.lowercase()
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in setOf("song", "music", "video", "play", "open", "the", "and") }
        val skipPhrases = listOf(
            "sponsored", "ad ", "search", "voice search", "filter", "navigate up", "back",
            "cast", "more actions", "subscribe", "share", "menu", "clear", "shorts", "home", "subscriptions", "library"
        )

        val preferred = mutableListOf<Pair<AccessibilityNodeInfo, String>>()
        val fallbackLarge = mutableListOf<Pair<AccessibilityNodeInfo, String>>()
        val rect = Rect()
        val seenTops = mutableListOf<Int>()

        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            if (n.isClickable && n.isVisibleToUser) {
                n.getBoundsInScreen(rect)
                val w = rect.width()
                val h = rect.height()
                val inBand = rect.top >= minTop && rect.top <= maxBottom && w >= screenW * 0.52f && h >= dpPx(dm, 64)
                if (inBand) {
                    val combined = collectSubtreeLabel(n)
                    val low = combined.lowercase()
                    val isSkip = skipPhrases.any { low.startsWith(it) || low == it.trim() } ||
                        low.contains("sponsored") || low.contains("install now")
                    if (!isSkip) {
                        val hasMeta = low.contains("view") || low.contains("ago") || low.contains("minute") ||
                            low.contains("second") || low.contains("hour") || low.contains("go to channel") ||
                            low.contains("play video") || combined.length >= 22
                        val matchesQuery = queryWords.isNotEmpty() && queryWords.any { low.contains(it) }
                        if (hasMeta || matchesQuery) {
                            preferred.add(n to combined)
                        } else if (h >= dpPx(dm, 130)) {
                            fallbackLarge.add(n to combined)
                        }
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }

        val rawSorted = (if (preferred.isNotEmpty()) preferred else fallbackLarge)
            .sortedBy { (node, _) ->
                val r = Rect()
                node.getBoundsInScreen(r)
                r.top
            }

        val unique = mutableListOf<Pair<AccessibilityNodeInfo, String>>()
        for (item in rawSorted) {
            item.first.getBoundsInScreen(rect)
            if (seenTops.none { kotlin.math.abs(it - rect.top) < dpPx(dm, 48) }) {
                seenTops.add(rect.top)
                unique.add(item)
            }
        }
        return unique
    }

    fun fillOtpInput(root: AccessibilityNodeInfo, otp: String): Boolean {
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

    fun clickById(root: AccessibilityNodeInfo, viewId: String): Boolean {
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

    fun clickByDesc(root: AccessibilityNodeInfo, targets: List<String>): Boolean {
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

    fun clickByText(root: AccessibilityNodeInfo, targets: List<String>): Boolean {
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

    /**
     * Tries tapping an in-app Back arrow (`←` / Navigate up) or Close/Cross (`×` / Dismiss) button!
     * Fixes Zomato/Swiggy/Flipkart bottom sheets & full-screen overlays where Android system BACK does nothing.
     */
    fun tryTapInAppBackOrClose(service: AccessibilityService, root: AccessibilityNodeInfo): Boolean {
        val dm = service.resources.displayMetrics
        val topBand = (dm.heightPixels * 0.22f).toInt()
        val rect = Rect()
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var bestBack: Pair<AccessibilityNodeInfo, Rect>? = null
        var bestClose: Pair<AccessibilityNodeInfo, Rect>? = null
        val backKeywords = listOf("navigate up", "back", "arrow_back", "btn_back", "toolbar_back", "go back", "←", "‹")
        val closeKeywords = listOf("close", "dismiss", "cancel", "cross", "ic_close", "btn_close", "×", "✕", "✖")
        var visited = 0
        while (q.isNotEmpty() && visited < 380) {
            val n = q.removeFirst()
            visited++
            if (n.isVisibleToUser) {
                val desc = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
                val text = n.text?.toString()?.trim()?.lowercase().orEmpty()
                val resId = n.viewIdResourceName?.lowercase().orEmpty()
                val combined = "$desc $text $resId"
                n.getBoundsInScreen(rect)
                val reasonableSize = rect.width() in dpPx(dm, 16)..dpPx(dm, 120) &&
                    rect.height() in dpPx(dm, 16)..dpPx(dm, 120)
                if (reasonableSize) {
                    if (bestClose == null && closeKeywords.any { combined.contains(it) } &&
                        !combined.contains("cancel order") && !combined.contains("close account")
                    ) {
                        bestClose = n to Rect(rect)
                    } else if (bestBack == null && rect.top <= topBand && backKeywords.any { combined.contains(it) }) {
                        bestBack = n to Rect(rect)
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        val chosen = bestClose ?: bestBack ?: return false
        return tapNodeOrGesture(service, chosen.first, chosen.second)
    }
}

package com.bondhu.assistant.accessibility

import android.graphics.Rect
import android.util.DisplayMetrics
import android.view.accessibility.AccessibilityNodeInfo
import com.bondhu.assistant.privacy.PrivacyGatekeeper

/**
 * Screen-tree scanning & privacy-filtered snapshot builders extracted from BondhuAccessibilityService.
 * Produces rich Set-of-Mark snapshots (for Vision Agent), local-only payment snapshots (never sent online),
 * and compact legacy maps for Vault form-fill.
 */
internal object AccessibilityScreenMapper {

    fun captureRichScreenMap(
        root: AccessibilityNodeInfo,
        dm: DisplayMetrics
    ): ScreenSnapshot? {
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isBlank()) return null
        if (PrivacyGatekeeper.isBlockedPackage(pkg)) {
            return ScreenSnapshot(pkg, isBlocked = true, emptyList(), "")
        }

        val screenH = dm.heightPixels.coerceAtLeast(1)
        val collected = mutableListOf<ScreenElement>()
        val sensitiveReadOnly = mutableListOf<ScreenElement>()
        val infoSnippets = linkedSetOf<String>()
        val rect = Rect()
        val seenKeys = mutableSetOf<String>()

        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var visited = 0
        while (q.isNotEmpty() && visited < 750 && collected.size < 65) {
            val n = q.removeFirst()
            visited++
            if (n.isVisibleToUser) {
                val interactive = n.isClickable || n.isEditable || n.isScrollable
                if (interactive) {
                    n.getBoundsInScreen(rect)
                    if (rect.width() >= AccessibilityNodeActions.dpPx(dm, 20) &&
                        rect.height() >= AccessibilityNodeActions.dpPx(dm, 20)
                    ) {
                        val label = AccessibilityNodeActions.collectRichLabel(n).take(160)
                        val isUseful = label.isNotBlank() || n.isEditable ||
                            (n.isClickable && rect.width() >= AccessibilityNodeActions.dpPx(dm, 90) &&
                                rect.height() >= AccessibilityNodeActions.dpPx(dm, 56))
                        if (isUseful) {
                            val dedupe = "${rect.left / 18}:${rect.top / 18}:${label.take(28)}"
                            if (seenKeys.add(dedupe)) {
                                val role = when {
                                    n.isEditable -> "input"
                                    n.isScrollable && !n.isClickable -> "scroll"
                                    rect.height() >= AccessibilityNodeActions.dpPx(dm, 95) &&
                                        rect.width() >= AccessibilityNodeActions.dpPx(dm, 180) -> "card"
                                    else -> "btn"
                                }
                                collected.add(
                                    ScreenElement(
                                        index = 0,
                                        role = role,
                                        label = label.ifBlank { "(button)" },
                                        bounds = Rect(rect),
                                        isEditable = n.isEditable,
                                        isScrollable = n.isScrollable,
                                        nodeRef = n
                                    )
                                )
                            }
                        }
                    }
                } else {
                    val txt = n.text?.toString()?.trim().orEmpty()
                    // PRIVACY FIX (v4.2): ALWAYS collect read-only TextViews displaying Aadhaar/PAN/Card/Phone
                    // so PrivacyBadgeBuilder paints over them in the JPEG even when NOT clickable!
                    if (txt.length >= 4 && com.bondhu.assistant.vision.PrivacyBadgeBuilder.containsSensitiveLiteral(txt)) {
                        n.getBoundsInScreen(rect)
                        if (!rect.isEmpty && sensitiveReadOnly.size < 24) {
                            sensitiveReadOnly.add(
                                ScreenElement(
                                    index = 0,
                                    role = "text",
                                    label = txt.take(120),
                                    bounds = Rect(rect),
                                    isEditable = false,
                                    isScrollable = false,
                                    nodeRef = null
                                )
                            )
                        }
                    } else if (infoSnippets.size < 18 && txt.length in 2..90 && (
                            txt.contains("₹") || txt.contains("Rs", ignoreCase = true) ||
                                txt.contains("total", ignoreCase = true) ||
                                txt.contains("amount", ignoreCase = true) ||
                                txt.contains("fee", ignoreCase = true) ||
                                txt.contains("rating", ignoreCase = true) ||
                                txt.contains("deliver", ignoreCase = true) ||
                                txt.contains("address", ignoreCase = true) ||
                                txt.contains("cash", ignoreCase = true) ||
                                txt.contains("wallet", ignoreCase = true) ||
                                txt.contains("card", ignoreCase = true) ||
                                Regex("""\b[345]\.\d\b""").containsMatchIn(txt)
                            )
                    ) {
                        infoSnippets.add(txt)
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }

        val sorted = collected
            .sortedWith(compareBy({ it.bounds.top / 36 }, { it.bounds.left }))
            .mapIndexed { idx, e -> e.copy(index = idx + 1) }

        val lines = buildString {
            append("CURRENT_APP: $pkg\n")
            if (infoSnippets.isNotEmpty()) {
                append("VISIBLE_KEY_INFO: ${infoSnippets.joinToString(" | ")}\n")
            }
            sorted.forEach { el ->
                val yPct = ((el.bounds.centerY().toFloat() / screenH) * 100).toInt().coerceIn(0, 100)
                val editTag = if (el.isEditable) " [EDITABLE]" else ""
                append("[${el.index}] ${el.role}$editTag \"${el.label}\" (y=${yPct}%)\n")
            }
        }
        if (PrivacyGatekeeper.isSensitivePaymentScreen(pkg, lines)) {
            return ScreenSnapshot(pkg, isBlocked = true, emptyList(), "")
        }
        return ScreenSnapshot(pkg, isBlocked = false, sorted, lines.trim(), sensitiveReadOnly)
    }

    fun captureLocalOnlyScreenElements(root: AccessibilityNodeInfo): Pair<String, List<ScreenElement>>? {
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isBlank() || PrivacyGatekeeper.isBlockedPackage(pkg)) return null

        val collected = mutableListOf<ScreenElement>()
        val rect = Rect()
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var visited = 0
        while (q.isNotEmpty() && visited < 460 && collected.size < 60) {
            val n = q.removeFirst()
            visited++
            val label = buildString {
                n.hintText?.let { if (it.isNotBlank()) append(it).append(' ') }
                n.contentDescription?.let { if (it.isNotBlank()) append(it).append(' ') }
                n.text?.let { if (it.isNotBlank()) append(it) }
            }.trim().take(120)
            if (n.isVisibleToUser && (n.isEditable || n.isClickable || label.isNotBlank())) {
                n.getBoundsInScreen(rect)
                collected.add(
                    ScreenElement(
                        index = collected.size + 1,
                        role = if (n.isEditable) "input" else if (n.isClickable) "btn" else "text",
                        label = label,
                        bounds = Rect(rect),
                        isEditable = n.isEditable,
                        isScrollable = n.isScrollable,
                        nodeRef = n
                    )
                )
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        return pkg to collected
    }

    fun captureScreenMap(root: AccessibilityNodeInfo, dm: DisplayMetrics): ScreenSnapshot? {
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isBlank()) return null
        if (PrivacyGatekeeper.isBlockedPackage(pkg)) {
            return ScreenSnapshot(pkg, isBlocked = true, emptyList(), "")
        }

        val screenH = dm.heightPixels.coerceAtLeast(1)
        val collected = mutableListOf<ScreenElement>()
        val rect = Rect()
        val seenKeys = mutableSetOf<String>()

        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var visited = 0
        while (q.isNotEmpty() && visited < 420 && collected.size < 45) {
            val n = q.removeFirst()
            visited++
            val interactive = n.isClickable || n.isEditable || n.isScrollable
            if (interactive && n.isVisibleToUser) {
                n.getBoundsInScreen(rect)
                if (rect.width() >= AccessibilityNodeActions.dpPx(dm, 24) &&
                    rect.height() >= AccessibilityNodeActions.dpPx(dm, 24)
                ) {
                    val label = AccessibilityNodeActions.collectSubtreeLabel(n).take(90)
                    val isUseful = label.isNotBlank() || n.isEditable ||
                        (n.isClickable && rect.width() >= AccessibilityNodeActions.dpPx(dm, 120) &&
                            rect.height() >= AccessibilityNodeActions.dpPx(dm, 80))
                    if (isUseful) {
                        val dedupe = "${rect.left / 20}:${rect.top / 20}:${label.take(24)}"
                        if (seenKeys.add(dedupe)) {
                            val role = when {
                                n.isEditable -> "input"
                                n.isScrollable && !n.isClickable -> "scroll"
                                rect.height() >= AccessibilityNodeActions.dpPx(dm, 110) &&
                                    rect.width() >= AccessibilityNodeActions.dpPx(dm, 200) -> "card"
                                else -> "btn"
                            }
                            collected.add(
                                ScreenElement(
                                    index = 0,
                                    role = role,
                                    label = label.ifBlank { "(button)" },
                                    bounds = Rect(rect),
                                    isEditable = n.isEditable,
                                    isScrollable = n.isScrollable,
                                    nodeRef = n
                                )
                            )
                        }
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }

        val sorted = collected
            .sortedWith(compareBy({ it.bounds.top / 40 }, { it.bounds.left }))
            .mapIndexed { idx, e -> e.copy(index = idx + 1) }

        val lines = buildString {
            append("CURRENT_APP: $pkg\n")
            sorted.forEach { el ->
                val yPct = ((el.bounds.centerY().toFloat() / screenH) * 100).toInt().coerceIn(0, 100)
                append("[${el.index}] ${el.role} \"${el.label}\" (y=${yPct}%)\n")
            }
        }
        if (PrivacyGatekeeper.isSensitivePaymentScreen(pkg, lines)) {
            return ScreenSnapshot(pkg, isBlocked = true, emptyList(), "")
        }
        return ScreenSnapshot(pkg, isBlocked = false, sorted, lines.trim())
    }
}

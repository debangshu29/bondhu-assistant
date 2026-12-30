package com.bondhu.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.bondhu.assistant.model.VaultCard
import com.bondhu.assistant.model.VaultEntry
import com.bondhu.assistant.overlay.FloatingBondhuService
import com.bondhu.assistant.privacy.PrivacyGatekeeper
import com.bondhu.assistant.vision.PrivacyBadgeBuilder
import com.bondhu.assistant.vision.VisionFrame
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

enum class PendingGoalType {
    WA_SEND_MESSAGE,
    WA_VOICE_CALL,
    WA_VIDEO_CALL,
    YT_PLAY_FIRST,
    YT_PLAY_ORDINAL,
    CAMERA_TAKE_PHOTO,
    VISIBLE_IN_APP_SEARCH,
    FILL_AND_SUBMIT_OTP
}

data class PendingAccessibilityGoal(
    val type: PendingGoalType,
    val payload: String = "",
    val notBeforeMs: Long = 0L,
    val expiresAtMs: Long
)

data class ScreenElement(
    val index: Int,
    val role: String,
    val label: String,
    val bounds: Rect,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val nodeRef: AccessibilityNodeInfo?
)

data class ScreenSnapshot(
    val packageName: String,
    val isBlocked: Boolean,
    val elements: List<ScreenElement>,
    val compactText: String
)

/**
 * Universal, privacy-gated On-Screen App Pilot for ALL Android apps (excluding banking/UPI/password apps!).
 * - Reads a compact numbered map of visible interactive elements on ANY app screen
 * - Executes real taps (`ACTION_CLICK` with `dispatchGesture` finger-tap fallback!), typing, scrolling,
 *   Back, Home, ordinal card taps ("1st", "3rd", "last"), Camera shutter, and WhatsApp chat/call actions
 * - Auto-expires queued goals after 15-20s so it never taps unexpectedly
 */
class BondhuAccessibilityService : AccessibilityService() {

    private var lastActionMs = 0L
    private var lastScreenshotMs = 0L
    private var lastCapturedElements: List<ScreenElement> = emptyList()
    private var lastCapturedPackage: String = ""
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        instance = this
        val goal = activeGoal ?: return
        val now = System.currentTimeMillis()
        if (now > goal.expiresAtMs) {
            activeGoal = null
            return
        }
        if (now < goal.notBeforeMs) return
        if (now - lastActionMs < 450L) return

        val pkg = event?.packageName?.toString() ?: return
        // Safety wall: if a pure banking/UPI/password app opens while an automated Bondhu goal is running,
        // abort immediately and step out to Home so Bondhu never interacts with banking screens!
        if (PrivacyGatekeeper.isBlockedPackage(pkg)) {
            activeGoal = null
            performGlobalAction(GLOBAL_ACTION_HOME)
            return
        }
        val root = getTargetAppRoot() ?: rootInActiveWindow ?: return

        when (goal.type) {
            PendingGoalType.WA_SEND_MESSAGE -> {
                if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return
                if (PrivacyGatekeeper.isBlockedPackage(pkg)) {
                    activeGoal = null
                    return
                }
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
                if (isYouTubeVideoPlayingScreen(root)) {
                    activeGoal = null
                    return
                }
                val clicked = clickOrdinalContentCard(root, ordinal = 1, query = goal.payload)
                if (clicked) {
                    activeGoal = null
                    lastActionMs = now
                }
            }

            PendingGoalType.YT_PLAY_ORDINAL -> {
                if (pkg != "com.google.android.youtube") return
                val ord = goal.payload.toIntOrNull() ?: 1
                val clicked = clickOrdinalContentCard(root, ordinal = ord, query = "")
                if (clicked) {
                    activeGoal = null
                    lastActionMs = now
                }
            }

            PendingGoalType.CAMERA_TAKE_PHOTO -> {
                if (!isCameraPackage(pkg)) return
                val clicked = clickCameraShutterInternal(root, pkg)
                if (clicked) {
                    activeGoal = null
                    lastActionMs = now
                }
            }

            PendingGoalType.VISIBLE_IN_APP_SEARCH -> {
                // Only run on non-blocked apps; visibly taps Search -> types query -> submits!
                if (pkg == packageName || pkg == "com.android.systemui") return
                val q = goal.payload.trim()
                if (q.isBlank()) {
                    activeGoal = null
                    return
                }
                val done = tryVisibleSearch(root, q)
                if (done) {
                    activeGoal = null
                    lastActionMs = now
                }
            }

            PendingGoalType.FILL_AND_SUBMIT_OTP -> {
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

    // =========================================================================
    // UNIVERSAL SCREEN READING & DIRECT CONTROL (works on ANY non-blocked app!)
    // =========================================================================

    private fun getTargetAppRoot(): AccessibilityNodeInfo? {
        try {
            val allWindows = windows
            if (!allWindows.isNullOrEmpty()) {
                for (w in allWindows) {
                    val r = w.root ?: continue
                    val pkg = r.packageName?.toString().orEmpty()
                    if (pkg.isBlank() || pkg == packageName || pkg == "com.android.systemui") continue
                    if (w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) {
                        return r
                    }
                }
            }
        } catch (_: Exception) {
        }
        val active = rootInActiveWindow ?: return null
        val pkg = active.packageName?.toString().orEmpty()
        return if (pkg == packageName) null else active
    }

    fun getActiveAppPackage(): String {
        return getTargetAppRoot()?.packageName?.toString().orEmpty()
    }

    /**
     * Rich screen snapshot for `TaskAutopilot` (up to 70 interactive nodes + INFO price/rating/total lines!).
     * Captures exact prices (₹), ratings (4.2★), delivery addresses, billing totals, and real editability.
     * Strictly blocked on banking/UPI/password/PIN screens via `PrivacyGatekeeper`.
     */
    fun captureRichScreenMap(): ScreenSnapshot? {
        val root = getTargetAppRoot() ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isBlank()) return null
        if (PrivacyGatekeeper.isBlockedPackage(pkg)) {
            lastCapturedElements = emptyList()
            lastCapturedPackage = pkg
            return ScreenSnapshot(pkg, isBlocked = true, emptyList(), "")
        }

        val dm = resources.displayMetrics
        val screenH = dm.heightPixels.coerceAtLeast(1)
        val collected = mutableListOf<ScreenElement>()
        val infoSnippets = linkedSetOf<String>()
        val rect = Rect()
        val seenKeys = mutableSetOf<String>()

        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var visited = 0
        while (q.isNotEmpty() && visited < 650 && collected.size < 70) {
            val n = q.removeFirst()
            visited++
            if (n.isVisibleToUser) {
                val interactive = n.isClickable || n.isEditable || n.isScrollable
                if (interactive) {
                    n.getBoundsInScreen(rect)
                    if (rect.width() >= dpPx(20) && rect.height() >= dpPx(20)) {
                        val label = collectRichLabel(n).take(160)
                        val isUseful = label.isNotBlank() || n.isEditable ||
                            (n.isClickable && rect.width() >= dpPx(90) && rect.height() >= dpPx(56))
                        if (isUseful) {
                            val dedupe = "${rect.left / 18}:${rect.top / 18}:${label.take(28)}"
                            if (seenKeys.add(dedupe)) {
                                val role = when {
                                    n.isEditable -> "input"
                                    n.isScrollable && !n.isClickable -> "scroll"
                                    rect.height() >= dpPx(95) && rect.width() >= dpPx(180) -> "card"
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
                } else if (infoSnippets.size < 18) {
                    val txt = n.text?.toString()?.trim().orEmpty()
                    if (txt.length in 2..90 && (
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

        lastCapturedElements = sorted
        lastCapturedPackage = pkg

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
            lastCapturedElements = emptyList()
            return ScreenSnapshot(pkg, isBlocked = true, emptyList(), "")
        }
        return ScreenSnapshot(pkg, isBlocked = false, sorted, lines.trim())
    }

    /**
     * Bulletproof search-box typer that works on Amazon, Flipkart, Zomato, Swiggy, Rapido, Uber, Ola!
     * If `[index]` is a FAKE clickable search bar (not `isEditable`), taps it FIRST, waits for the
     * real EditText screen to slide open, types `text`, and submits IME Enter/Search automatically!
     */
    fun smartTypeAndSubmit(
        index: Int,
        text: String,
        submitSearch: Boolean = true
    ): Boolean {
        val el = getElementByIndex(index)
        val node = el?.nodeRef

        // Case A: Element IS already a real editable input!
        if (el != null && el.isEditable && node != null) {
            return fillAndMaybeSubmit(node, text, submitSearch)
        }

        // Case B: Element is a fake clickable search bar (Amazon/Flipkart/Zomato/Rapido!) -> tap it FIRST!
        if (el != null) {
            tapNodeOrGesture(node, el.bounds)
        }

        // Poll up to 5 x 350ms (1.75s) for slower search-screen transitions on 4 GB RAM phones!
        for (attempt in 1..5) {
            try {
                Thread.sleep(350L)
            } catch (_: InterruptedException) {
                return false
            }
            val freshRoot = getTargetAppRoot() ?: continue
            val realInput = findBestEditableInput(freshRoot)
            if (realInput != null) {
                return fillAndMaybeSubmit(realInput, text, submitSearch)
            }
        }
        return false
    }

    /** Tries to type into ANY currently focused or visible search box even without an index! */
    fun typeIntoBestOpenInput(text: String, submitSearch: Boolean = true): Boolean {
        val root = getTargetAppRoot() ?: return false
        val input = findBestEditableInput(root) ?: return false
        return fillAndMaybeSubmit(input, text, submitSearch)
    }

    private fun findBestEditableInput(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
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

    /** Taps a normalized 0..1000 coordinate directly (for unlabelled custom icons, popup ×, etc.). */
    fun tapNormalized(normX: Int, normY: Int): Boolean {
        val dm = resources.displayMetrics
        val x = (normX.coerceIn(0, 1000) / 1000f) * dm.widthPixels
        val y = (normY.coerceIn(0, 1000) / 1000f) * dm.heightPixels
        val path = Path().apply { moveTo(x, y) }
        return dispatchSimpleGesture(path, 75L)
    }

    /**
     * Silent live screenshot (Android 11+ / API 30) with:
     * - HARD privacy block BEFORE calling takeScreenshot() on banking/UPI/password apps!
     * - Overlay temporarily hidden (65ms) and ALWAYS restored in success & failure callbacks!
     * - >= 450ms rate-limit cooldown (avoids ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT)
     * - Immediate HardwareBuffer.close() & Bitmap.recycle() (zero leaks on 4 GB RAM!)
     * - Smart Labeled Placeholder Badges painted over sensitive fields + Set-of-Mark numbered boxes!
     */
    suspend fun captureVisionFrame(
        vaultEntries: List<VaultEntry>,
        cards: List<VaultCard>
    ): VisionFrame? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val snap = captureRichScreenMap() ?: return null
        if (snap.isBlocked || PrivacyGatekeeper.isBlockedPackage(snap.packageName)) return null

        // Enforce Android's screenshot interval cooldown cleanly
        val now = SystemClock.uptimeMillis()
        val waitMs = (480L - (now - lastScreenshotMs)).coerceAtLeast(0L)
        if (waitMs > 0L) {
            kotlinx.coroutines.delay(waitMs)
        }
        lastScreenshotMs = SystemClock.uptimeMillis()

        // Hide Floating Bondhu bubble & card briefly so it never photographs itself!
        FloatingBondhuService.setTemporarilyHidden(true)
        kotlinx.coroutines.delay(75L)

        val dm = resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        val elements = snap.elements
        val pkg = snap.packageName

        val badges = elements.mapNotNull { el ->
            PrivacyBadgeBuilder.buildBadgeForElement(el, vaultEntries, cards)
        }

        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            FloatingBondhuService.setTemporarilyHidden(false)
                            val hb = result.hardwareBuffer
                            var softCopy: Bitmap? = null
                            try {
                                val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
                                if (hw == null) {
                                    if (cont.isActive) cont.resume(null)
                                    return
                                }
                                softCopy = hw.copy(Bitmap.Config.ARGB_8888, false)
                                hw.recycle()
                                if (softCopy == null) {
                                    if (cont.isActive) cont.resume(null)
                                    return
                                }
                                val frame = PrivacyBadgeBuilder.annotateAndEncodeJpeg(
                                    source = softCopy,
                                    screenW = screenW,
                                    screenH = screenH,
                                    elements = elements,
                                    badges = badges
                                ).copy(packageName = pkg)
                                if (cont.isActive) cont.resume(frame)
                            } catch (_: Exception) {
                                if (cont.isActive) cont.resume(null)
                            } finally {
                                softCopy?.recycle()
                                hb.close()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            FloatingBondhuService.setTemporarilyHidden(false)
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (_: Exception) {
                FloatingBondhuService.setTemporarilyHidden(false)
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private fun fillAndMaybeSubmit(node: AccessibilityNodeInfo, text: String, submit: Boolean): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var typed = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

        // Stage 3 fallback: Clipboard ACTION_PASTE (fixes stubborn React Native / Flutter / Amazon / Flipkart inputs!)
        if (!typed) {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val prev = cm.primaryClip
                cm.setPrimaryClip(ClipData.newPlainText("bondhu_input", text))
                typed = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                if (prev != null) {
                    mainHandler.postDelayed({
                        try {
                            cm.setPrimaryClip(prev)
                        } catch (e: Exception) {
                            android.util.Log.w("BondhuA11y", "Clipboard restore skipped: ${e.javaClass.simpleName}")
                        }
                    }, 350L)
                }
            } catch (e: Exception) {
                android.util.Log.w("BondhuA11y", "Clipboard paste fallback failed: ${e.javaClass.simpleName}")
            }
        }
        if (!typed) return false

        if (submit) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Non-blocking postDelayed instead of Thread.sleep(250L)!
                mainHandler.postDelayed({
                    try {
                        node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    } catch (e: Exception) {
                        android.util.Log.w("BondhuA11y", "IME Enter failed: ${e.javaClass.simpleName}")
                    }
                }, 220L)
            }
        }
        return true
    }

    private fun collectRichLabel(node: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(node)
        var visited = 0
        while (stack.isNotEmpty() && visited < 40) {
            val cur = stack.removeFirst()
            visited++
            cur.hintText?.let { if (it.isNotBlank() && sb.length < 160) sb.append(it).append(' ') }
            cur.contentDescription?.let { if (it.isNotBlank() && sb.length < 160) sb.append(it).append(' ') }
            cur.text?.let { if (it.isNotBlank() && sb.length < 160) sb.append(it).append(' ') }
            for (i in 0 until cur.childCount) cur.getChild(i)?.let { stack.add(it) }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Reads visible elements & raw text STRICTLY ON-DEVICE IN RAM (never sent to AI!).
     * Used exclusively by Phase 4 CheckoutFeeInspector and SafeCardPaymentEngine.
     */
    fun captureLocalOnlyScreenElements(): Pair<String, List<ScreenElement>>? {
        val root = getTargetAppRoot() ?: return null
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
        lastCapturedElements = collected
        lastCapturedPackage = pkg
        return pkg to collected
    }

    private fun tryVisibleSearch(root: AccessibilityNodeInfo, query: String): Boolean {
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var firstEditable: AccessibilityNodeInfo? = null
        var searchTrigger: AccessibilityNodeInfo? = null
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            if (!n.isVisibleToUser) continue
            val desc = (n.hintText?.toString().orEmpty() + " " + n.contentDescription?.toString().orEmpty() + " " + n.text?.toString().orEmpty()).lowercase()
            if (n.isEditable && (desc.contains("search") || desc.contains("find") || desc.contains("dish") || desc.contains("product") || desc.contains("restaurant") || desc.contains("item"))) {
                firstEditable = n
                break
            }
            if (n.isEditable && firstEditable == null) {
                firstEditable = n
            }
            if (searchTrigger == null && n.isClickable && (desc.contains("search") || desc.contains("find"))) {
                searchTrigger = n
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        if (firstEditable != null) {
            firstEditable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
            }
            val typed = firstEditable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (typed) {
                // Submit via Android IME Enter / Search action!
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    firstEditable.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
                return true
            }
        }
        if (searchTrigger != null) {
            val r = Rect()
            searchTrigger.getBoundsInScreen(r)
            tapNodeOrGesture(searchTrigger, r)
            // Keep goal armed so once the real search bar opens, the next event types the query!
            return false
        }
        return false
    }

    fun captureScreenMap(): ScreenSnapshot? {
        val root = getTargetAppRoot() ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isBlank()) return null
        if (PrivacyGatekeeper.isBlockedPackage(pkg)) {
            lastCapturedElements = emptyList()
            lastCapturedPackage = pkg
            return ScreenSnapshot(pkg, isBlocked = true, emptyList(), "")
        }

        val dm = resources.displayMetrics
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
                if (rect.width() >= dpPx(24) && rect.height() >= dpPx(24)) {
                    val label = collectSubtreeLabel(n).take(90)
                    val isUseful = label.isNotBlank() || n.isEditable ||
                        (n.isClickable && rect.width() >= dpPx(120) && rect.height() >= dpPx(80))
                    if (isUseful) {
                        val dedupe = "${rect.left / 20}:${rect.top / 20}:${label.take(24)}"
                        if (seenKeys.add(dedupe)) {
                            val role = when {
                                n.isEditable -> "input"
                                n.isScrollable && !n.isClickable -> "scroll"
                                rect.height() >= dpPx(110) && rect.width() >= dpPx(200) -> "card"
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

        lastCapturedElements = sorted
        lastCapturedPackage = pkg

        val lines = buildString {
            append("CURRENT_APP: $pkg\n")
            sorted.forEach { el ->
                val yPct = ((el.bounds.centerY().toFloat() / screenH) * 100).toInt().coerceIn(0, 100)
                append("[${el.index}] ${el.role} \"${el.label}\" (y=${yPct}%)\n")
            }
        }
        // Smart screen-level payment/PIN check (so Amazon shopping works normally,
        // while Amazon Pay UPI / PIN / CVV / Card screens stay strictly private!)
        if (PrivacyGatekeeper.isSensitivePaymentScreen(pkg, lines)) {
            lastCapturedElements = emptyList()
            lastCapturedPackage = pkg
            return ScreenSnapshot(pkg, isBlocked = true, emptyList(), "")
        }
        return ScreenSnapshot(pkg, isBlocked = false, sorted, lines.trim())
    }

    fun getElementByIndex(index: Int): ScreenElement? =
        lastCapturedElements.firstOrNull { it.index == index }

    fun tapElementByIndex(index: Int): Pair<Boolean, String> {
        val el = getElementByIndex(index) ?: return false to "Could not find item #$index on screen."
        val ok = tapNodeOrGesture(el.nodeRef, el.bounds)
        return ok to el.label
    }

    fun typeIntoElement(index: Int, text: String): Boolean {
        val el = getElementByIndex(index) ?: return false
        val node = el.nodeRef ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun tapLabelOnCurrentScreen(query: String): Pair<Boolean, String> {
        val root = getTargetAppRoot() ?: return false to "No app open"
        if (PrivacyGatekeeper.isBlockedPackage(root.packageName?.toString())) {
            return false to "Blocked for privacy"
        }
        val clean = query.trim().lowercase()
        if (clean.isBlank()) return false to ""

        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, String>>()
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            if (n.isClickable && n.isVisibleToUser) {
                val label = collectSubtreeLabel(n)
                val low = label.lowercase()
                if (low.contains(clean)) {
                    candidates.add(n to label)
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        val best = candidates.minByOrNull { (_, lbl) -> lbl.length } ?: return false to ""
        val r = Rect()
        best.first.getBoundsInScreen(r)
        return tapNodeOrGesture(best.first, r) to best.second
    }

    fun scrollCurrentScreen(direction: String): Boolean {
        val root = getTargetAppRoot() ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if (PrivacyGatekeeper.isBlockedPackage(pkg)) return false

        val dir = direction.lowercase()
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val topY = dm.heightPixels * 0.24f
        val botY = dm.heightPixels * 0.78f
        val midY = dm.heightPixels * 0.50f
        val leftX = dm.widthPixels * 0.18f
        val rightX = dm.widthPixels * 0.82f

        // 1. ALWAYS prefer real finger-swipe gestures first!
        //    Fixes tiny horizontal chip-bar hijacking on YouTube/Zomato/Amazon so EVERY scroll moves ~55% reliably!
        val path = Path()
        val durationMs = when (dir) {
            "left", "right" -> 340L
            else -> 420L
        }
        when (dir) {
            "up", "top" -> {
                path.moveTo(cx, topY)
                path.lineTo(cx, botY)
            }
            "left" -> {
                path.moveTo(leftX, midY)
                path.lineTo(rightX, midY)
            }
            "right" -> {
                path.moveTo(rightX, midY)
                path.lineTo(leftX, midY)
            }
            else -> {
                path.moveTo(cx, botY)
                path.lineTo(cx, topY)
            }
        }
        if (dispatchSimpleGesture(path, durationMs)) return true

        // 2. Fallback: only scroll the LARGEST main-feed scrollable container (never a tiny chip row!)
        if (dir == "left" || dir == "right") return false
        val action = if (dir == "up" || dir == "top") {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        val rect = Rect()
        var bestContainer: AccessibilityNodeInfo? = null
        var bestArea = 0L
        while (q.isNotEmpty()) {
            val n = q.removeFirst()
            if (n.isScrollable && n.isVisibleToUser) {
                n.getBoundsInScreen(rect)
                val area = rect.width().toLong() * rect.height().toLong()
                if (rect.height() >= dm.heightPixels * 0.42f && area > bestArea) {
                    bestArea = area
                    bestContainer = n
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        return bestContainer?.performAction(action) ?: false
    }

    /** Cleanly disables Accessibility Service via official Android API so banking/UPI apps open immediately! */
    fun pauseForBanking() {
        activeGoal = null
        disableSelf()
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    /** Taps the Nth (1-based) or LAST (`ordinal == -1`) visible content card on ANY app screen! */
    fun tapOrdinalItemOnCurrentScreen(ordinal: Int): Pair<Boolean, String> {
        val root = getTargetAppRoot() ?: return false to ""
        if (PrivacyGatekeeper.isBlockedPackage(root.packageName?.toString())) return false to "BLOCKED"
        val cards = findContentCards(root, query = "")
        if (cards.isEmpty()) return false to ""
        val target = if (ordinal == -1) cards.last() else cards.getOrNull((ordinal - 1).coerceAtLeast(0)) ?: return false to ""
        val r = Rect()
        target.first.getBoundsInScreen(r)
        val ok = tapNodeOrGesture(target.first, r)
        return ok to target.second.take(60)
    }

    fun clickShutterOnCurrentCamera(): Boolean {
        val root = getTargetAppRoot() ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        return clickCameraShutterInternal(root, pkg)
    }

    fun clickWhatsAppCallOnCurrentScreen(isVideo: Boolean): Boolean {
        val root = getTargetAppRoot() ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return false
        return if (isVideo) {
            clickById(root, "$pkg:id/menuitem_video_call") || clickByDesc(root, listOf("Video call"))
        } else {
            clickById(root, "$pkg:id/menuitem_call") || clickByDesc(root, listOf("Voice call", "Audio call"))
        }
    }

    private fun tapNodeOrGesture(node: AccessibilityNodeInfo?, bounds: Rect): Boolean {
        if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        // Try clickable parent
        var p = node?.parent
        var hops = 0
        while (p != null && hops < 3) {
            if (p.isClickable && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            p = p.parent
            hops++
        }
        // Gesture tap fallback at exact center of the element (works on custom Camera shutters & feeds!)
        if (!bounds.isEmpty) {
            val path = Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }
            return dispatchSimpleGesture(path, 70L)
        }
        return false
    }

    private fun dispatchSimpleGesture(path: Path, durationMs: Long): Boolean {
        return try {
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    private fun clickCameraShutterInternal(root: AccessibilityNodeInfo, pkg: String): Boolean {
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

        // Fallback: tap a centered button in the bottom 28% of the screen (standard camera shutter zone!)
        val dm = resources.displayMetrics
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
                if (rect.top >= minTop && rect.width() >= dpPx(48) && rect.height() >= dpPx(48)) {
                    val dist = kotlin.math.abs(rect.centerX() - centerX)
                    if (dist < dpPx(90) && dist < bestDist) {
                        bestDist = dist
                        best = n to Rect(rect)
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        if (best != null) {
            return tapNodeOrGesture(best.first, best.second)
        }
        // Final hardware-agnostic gesture tap on bottom-center shutter circle ONLY inside camera packages
        if (isCameraPackage(pkg)) {
            val path = Path().apply {
                moveTo(dm.widthPixels / 2f, dm.heightPixels * 0.855f)
            }
            return dispatchSimpleGesture(path, 90L)
        }
        return false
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

    private fun clickOrdinalContentCard(root: AccessibilityNodeInfo, ordinal: Int, query: String): Boolean {
        val cards = findContentCards(root, query)
        if (cards.isEmpty()) return false
        val target = if (ordinal == -1) cards.last() else cards.getOrNull((ordinal - 1).coerceAtLeast(0)) ?: cards.first()
        val r = Rect()
        target.first.getBoundsInScreen(r)
        return tapNodeOrGesture(target.first, r)
    }

    private fun findContentCards(root: AccessibilityNodeInfo, query: String): List<Pair<AccessibilityNodeInfo, String>> {
        val dm = resources.displayMetrics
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
                val inBand = rect.top >= minTop && rect.top <= maxBottom && w >= screenW * 0.52f && h >= dpPx(64)
                if (inBand) {
                    val combined = collectSubtreeLabel(n)
                    val low = combined.lowercase()
                    val isSkip = skipPhrases.any { low.startsWith(it) || low == it.trim() } ||
                        low.contains("sponsored") || low.contains("install now")
                    if (!isSkip) {
                        val hasMeta = low.contains("view") ||
                            low.contains("ago") ||
                            low.contains("minute") ||
                            low.contains("second") ||
                            low.contains("hour") ||
                            low.contains("go to channel") ||
                            low.contains("play video") ||
                            combined.length >= 22
                        val matchesQuery = queryWords.isNotEmpty() && queryWords.any { low.contains(it) }
                        if (hasMeta || matchesQuery) {
                            preferred.add(n to combined)
                        } else if (h >= dpPx(130)) {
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

        // Dedupe overlapping nested clickable nodes that represent the same video/chat card
        val unique = mutableListOf<Pair<AccessibilityNodeInfo, String>>()
        for (item in rawSorted) {
            item.first.getBoundsInScreen(rect)
            if (seenTops.none { kotlin.math.abs(it - rect.top) < dpPx(48) }) {
                seenTops.add(rect.top)
                unique.add(item)
            }
        }
        return unique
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

    private fun dpPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    companion object {
        @Volatile
        private var activeGoal: PendingAccessibilityGoal? = null

        @Volatile
        var instance: BondhuAccessibilityService? = null
            private set

        fun isCameraPackage(pkg: String): Boolean {
            val low = pkg.lowercase()
            return low.contains("camera") || low.contains("oplus.camera") ||
                low.contains("googlecamera") || low.contains("miui.camera")
        }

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

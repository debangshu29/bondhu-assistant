package com.bondhu.assistant.core

import android.content.Context
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import com.bondhu.assistant.actions.PhoneActions
import com.bondhu.assistant.ai.FreeAiRouter
import com.bondhu.assistant.data.AppLogsStore
import com.bondhu.assistant.data.AppPrefs
import com.bondhu.assistant.data.VaultStore
import com.bondhu.assistant.model.BondhuState
import com.bondhu.assistant.model.LanguagePref
import com.bondhu.assistant.privacy.PrivacyGatekeeper
import com.bondhu.assistant.vision.VisionAction
import com.bondhu.assistant.vision.VisionAgentProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Self-contained Multimodal Vision Agent runner extracted from BondhuEngine.
 * Handles Set-of-Mark screenshot capture, privacy gating, deal notebook memory,
 * Add-to-Cart permission checks, risky-action pauses, anti-loop checks, and clean task switching.
 */
internal class VisionAgentRunner(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val prefs: AppPrefs,
    private val vaultStore: VaultStore,
    private val logsStore: AppLogsStore,
    private val aiRouter: FreeAiRouter,
    private val conversationMemory: ConversationMemory,
    private val appLessons: AppLessonsMemory,
    private val onStateUpdate: (BondhuState, String, String) -> Unit,
    private val onSetIdleState: () -> Unit,
    private val onClearSummary: () -> Unit,
    private val respond: (String, Boolean) -> Unit
) {
    private enum class GateKind { NONE, ADD_TO_CART, RISKY_ACTION, FINAL_ORDER }

    var goal: String = ""
    var waitingForAnswer: Boolean = false
    var addApproved: Boolean = false
    var riskyApproved: Boolean = false
    var finalOrderApproved: Boolean = false
    private var pendingGateKind: GateKind = GateKind.NONE
    private var wantsCardOrPaymentChange: Boolean = false

    private var checklist: String = ""
    private var lastAskedQuestion: String = ""
    private var lastUserReply: String = ""
    private val history = CopyOnWriteArrayList<String>()
    private val notebook = CopyOnWriteArrayList<String>()
    private var job: Job? = null
    private val maxSteps = 45

    private fun tr(bn: String, en: String): String =
        if (prefs.languagePref == LanguagePref.ENGLISH_ONLY) en else bn

    fun reset() {
        job?.cancel()
        job = null
        goal = ""
        checklist = ""
        lastAskedQuestion = ""
        lastUserReply = ""
        addApproved = false
        riskyApproved = false
        finalOrderApproved = false
        pendingGateKind = GateKind.NONE
        wantsCardOrPaymentChange = false
        waitingForAnswer = false
        history.clear()
        notebook.clear()
    }

    fun cancelActiveJob() {
        job?.cancel()
        job = null
    }

    fun recordUserReply(reply: String) {
        waitingForAnswer = false
        lastUserReply = reply
        // CRITICAL SAFETY FIX (v4.3.1): ALWAYS clear ALL previous approvals first so approving
        // "Add cream roll" can NEVER leak into silently approving "Place Order" / COD later!
        addApproved = false
        riskyApproved = false
        finalOrderApproved = false

        val askedChangePayment = VisionAgentProtocol.isPaymentMethodChangeRequest(reply)
        if (askedChangePayment) {
            wantsCardOrPaymentChange = true
        }
        val approved = !askedChangePayment && VisionAgentProtocol.isExplicitYesApproval(reply)
        when (pendingGateKind) {
            GateKind.ADD_TO_CART -> if (!askedChangePayment && VisionAgentProtocol.isExplicitAddApproval(reply)) addApproved = true
            GateKind.RISKY_ACTION -> if (approved) riskyApproved = true
            GateKind.FINAL_ORDER -> if (approved) finalOrderApproved = true
            GateKind.NONE -> { /* do NOT pre-arm any approval when no gate was asked! */ }
        }
        pendingGateKind = GateKind.NONE
        if (AppLessonsMemory.isUserCorrection(reply) && lastAskedQuestion.isNotBlank()) {
            val pkg = BondhuAccessibilityService.instance?.getActiveAppPackage().orEmpty().ifBlank { "global" }
            appLessons.recordLesson(
                packageName = pkg,
                rawLesson = "User corrected Bondhu (asked: ${lastAskedQuestion.take(40)} -> replied: ${reply.take(60)})",
                kind = "USER_CORRECTION",
                vaultEntries = vaultStore.loadEntries(),
                emergencyPhone = prefs.emergencyContactPhone
            )
        }
        history.add("User answered: \"$reply\"")
    }

    fun start(newGoal: String, resume: Boolean) {
        job?.cancel()
        if (!resume) {
            goal = newGoal
            checklist = "[ ] Start goal: $newGoal"
            lastAskedQuestion = ""
            lastUserReply = ""
            addApproved = false
            riskyApproved = false
            finalOrderApproved = false
            pendingGateKind = GateKind.NONE
            wantsCardOrPaymentChange = false
            history.clear()
            notebook.clear()
        }
        waitingForAnswer = false
        logsStore.logActivity("Vision Agent ${if (resume) "resumed" else "started"}: ${newGoal.take(80)}", "VISION")

        job = scope.launch {
            val sysPrompt = VisionAgentProtocol.buildVisionSystemPrompt()
            var lastFingerprint = ""
            var lastEnvPkg = ""
            var cachedEnvSnapshot: PhoneEnvironmentSnapshot? = null
            var cachedEnvAtMs = 0L
            var cachedEnvContext = ""
            var stuckCount = 0
            var parseRetries = 0
            var justWaited = false
            var lastActionDesc = if (resume && lastUserReply.isNotBlank()) {
                "RESUMED AFTER USER REPLY -> Bondhu previously asked: \"${lastAskedQuestion.take(160)}\" | User answered: \"${lastUserReply.take(120)}\" (DO NOT repeat that question — ACT on the user's answer NOW!)"
            } else {
                "None (first step)"
            }

            for (stepNum in 1..maxSteps) {
                val svc = BondhuAccessibilityService.instance
                if (svc == null) {
                    respond(tr("অ্যাপে কাজ করতে Family Setup → Auto-Tap Helper চালু করুন।", "Please turn on Auto-Tap Helper in Family Setup to control apps."), false)
                    return@launch
                }

                onStateUpdate(BondhuState.WORKING, tr("Step $stepNum: দেখছি ও ভাবছি…", "Step $stepNum: Looking & thinking…"), goal.take(65))

                val activePkg = svc.getActiveAppPackage()
                if (PrivacyGatekeeper.isBlockedPackage(activePkg)) {
                    logsStore.logActivity("Vision Agent stopped on banking/UPI app: $activePkg", "PRIVACY")
                    reset()
                    respond(tr("ব্যাংক বা UPI অ্যাপ আমার নিরাপত্তার সীমার বাইরে — আমি থেমে গেছি। দয়া করে নিজে কাজ করুন।", "Banking and UPI apps are outside my safety boundary, so I stopped. Please continue manually."), false)
                    return@launch
                }

                val visionFrame = svc.captureVisionFrame(
                    vaultEntries = vaultStore.loadEntries(),
                    cards = vaultStore.loadCards()
                )
                val richSnap = if (visionFrame == null) svc.captureRichScreenMap() else null
                if (richSnap != null && richSnap.isBlocked) {
                    logsStore.logActivity("Vision Agent shielded payment/PIN screen: ${richSnap.packageName}", "PRIVACY")
                    goal = ""
                    checklist = ""
                    respond(tr("এটি ব্যাংক/PIN বা পেমেন্ট স্ক্রিন — নিরাপত্তার জন্য থেমে গেছি।", "This is a banking, PIN, or payment screen — stopped for your safety."), false)
                    return@launch
                }

                val curPkg = visionFrame?.packageName?.ifBlank { activePkg } ?: activePkg
                val legendText = visionFrame?.marksLegend ?: richSnap?.compactText.orEmpty()
                val fp = AutopilotParser.screenFingerprint(curPkg, legendText)
                if (!justWaited) {
                    if (fp == lastFingerprint && stepNum > 1) stuckCount++ else stuckCount = 0
                }
                justWaited = false
                lastFingerprint = fp

                if (stuckCount >= 3) {
                    waitingForAnswer = true
                    onClearSummary()
                    val appShort = curPkg.substringAfterLast('.').ifBlank { "the screen" }
                    appLessons.recordLesson(
                        packageName = curPkg,
                        rawLesson = "Screen got stuck 3x after '$lastActionDesc'; try in-app ←/× or category instead.",
                        kind = "STUCK_AVOID",
                        vaultEntries = vaultStore.loadEntries(),
                        emergencyPhone = prefs.emergencyContactPhone
                    )
                    logsStore.logActivity("Vision Agent stuck after 3 tries on $curPkg", "VISION")
                    respond(tr("'$appShort'-এর একই স্ক্রিনে ৩ বার চেষ্টা করেছি কিন্তু পেজটি বদলায়নি। অন্যভাবে বা অন্য অ্যাপে চেষ্টা করব?", "Tried 3 times on '$appShort' but the screen didn't change. Want me to try another way or app?"), true)
                    return@launch
                }

                val stuckNote = if (stuckCount >= 2) {
                    "\nWARNING: Screen did NOT change after last 2 actions! Do NOT repeat that step — try a different mark, TAP_XY, category, BACK, SCROLL, or ASK_USER!\n"
                } else ""

                val nowEnvMs = System.currentTimeMillis()
                val savedBills = vaultStore.loadHouseholdBills()
                if (cachedEnvSnapshot == null || (nowEnvMs - cachedEnvAtMs) > 60_000L) {
                    val fresh = PhoneEnvironmentInspector.inspect(appContext)
                    cachedEnvSnapshot = fresh
                    cachedEnvAtMs = nowEnvMs
                    cachedEnvContext = PhoneEnvironmentInspector.buildPromptContext(fresh, savedBills)
                }
                val idCheckNote = PhoneEnvironmentInspector.buildLocalIdMatchReport(
                    screenText = legendText,
                    bills = savedBills,
                    vaultEntries = vaultStore.loadEntries()
                )
                val includeFullEnv = stepNum == 1 || curPkg != lastEnvPkg
                lastEnvPkg = curPkg

                val memBlock = conversationMemory.buildContextBlock()
                val lessonsBlock = appLessons.formatForPrompt(curPkg)
                val stateText = buildString {
                    append("USER_GOAL: $goal\n")
                    append("USER_LANGUAGE_PREF: ${prefs.languagePref.id}\n")
                    append("CURRENT_APP: $curPkg\n")
                    if (includeFullEnv) {
                        append("PHONE_ENV:\n$cachedEnvContext\n")
                    } else {
                        append("PHONE_ENV: (unchanged from step 1)\n")
                    }
                    if (lessonsBlock.isNotBlank()) append("$lessonsBlock\n")
                    if (idCheckNote.isNotBlank()) append("LOCAL_ID_MATCH: $idCheckNote\n")
                    if (memBlock.isNotBlank()) append("$memBlock\n")
                    append("PREVIOUS_PLAN: $checklist\n")
                    if (notebook.isNotEmpty()) {
                        append("NOTEBOOK (saved candidates across scrolls & apps — compare ALL before answering!):\n")
                        append(notebook.takeLast(18).joinToString("\n") { "- $it" })
                        append("\n")
                    }
                    if (wantsCardOrPaymentChange) {
                        append("CRITICAL_USER_PAYMENT_INTENT: User asked to CHANGE PAYMENT / PAY BY CARD — DO NOT tap Place Order on Cash/COD! Tap 'Change payment' / payment method selector FIRST!\n")
                    }
                    if (lastActionDesc.isNotBlank()) append("LAST_ACTION: $lastActionDesc\n")
                    if (history.isNotEmpty()) {
                        append("RECENT_STEPS:\n${history.takeLast(10).joinToString("\n")}\n")
                    }
                    if (stuckNote.isNotBlank()) append(stuckNote)
                    if (visionFrame != null) {
                        append("MARKS_LEGEND (${visionFrame.markCount} orange boxes, ${visionFrame.badgeCount} privacy badges):\n")
                        append(visionFrame.marksLegend.take(2600))
                    } else {
                        append("TEXT_MAP (screenshot unavailable):\n")
                        append(richSnap?.compactText?.take(3000) ?: "(No app window visible)")
                    }
                }

                val aiRes = if (visionFrame != null) {
                    aiRouter.askVisionStep(sysPrompt, stateText, visionFrame.jpegBase64, visionFrame.jpegBytesCount)
                } else {
                    aiRouter.askAutopilotStep(sysPrompt, stateText)
                }

                if (!isActive) return@launch
                if (!aiRes.success) {
                    goal = ""
                    logsStore.logActivity("Vision Agent AI error step $stepNum: ${aiRes.providerUsed}", "ERROR")
                    respond(aiRes.text, false)
                    return@launch
                }

                val decision = VisionAgentProtocol.parseDecision(aiRes.text)
                if (decision.lesson.isNotBlank()) {
                    appLessons.recordLesson(
                        packageName = curPkg,
                        rawLesson = decision.lesson,
                        kind = "AI_LESSON",
                        vaultEntries = vaultStore.loadEntries(),
                        emergencyPhone = prefs.emergencyContactPhone
                    )
                    logsStore.logActivity("Learned tip: ${decision.lesson.take(70)}", "LEARN")
                }
                if (decision.checklist.isNotBlank()) checklist = decision.checklist
                if (decision.note.isNotBlank() && notebook.none { it.equals(decision.note, ignoreCase = true) }) {
                    notebook.add(decision.note)
                    conversationMemory.recordCandidate(decision.note)
                    if (notebook.size > 18) notebook.removeAt(0)
                    logsStore.logActivity("Saved note #$stepNum: ${decision.note.take(80)}", "COMPARE")
                }
                if (decision.reflection.isNotBlank()) {
                    logsStore.logActivity("Reflect #$stepNum: ${decision.reflection.take(80)}", "VISION")
                }

                when (val act = decision.action) {
                    is VisionAction.OpenApp -> {
                        if (VisionAgentProtocol.isBankOrUpiRequest("open ${act.appName}")) {
                            respond("ব্যাংক বা UPI অ্যাপ আমার নিরাপত্তার সীমার বাইরে।", false)
                            return@launch
                        }
                        val msg = PhoneActions.openAnyInstalledApp(appContext, act.appName)
                        lastActionDesc = "OPEN_APP ${act.appName} -> $msg"
                        history.add("S$stepNum [$curPkg]: $lastActionDesc")
                        logsStore.logActivity("S$stepNum: OPEN_APP ${act.appName}", "VISION")
                        onStateUpdate(BondhuState.WORKING, msg, goal.take(65))
                        AutopilotTiming.pauseSafely(2100L)
                    }
                    is VisionAction.TapMark -> {
                        val el = svc.getElementByIndex(act.mark)
                        val rawLabel = el?.label.orEmpty().ifBlank { act.reason }
                        val label = com.bondhu.assistant.accessibility.AccessibilityNodeActions.dedupeRepeatedLabel(rawLabel)
                        val isFinalOrder = VisionAgentProtocol.isFinalOrderConfirmationLabel(label) ||
                            VisionAgentProtocol.isFinalOrderConfirmationLabel(act.reason)

                        // HARD LOCK: If user asked to pay by CARD / change payment, NEVER tap Place Order / Confirm COD!
                        if (wantsCardOrPaymentChange && isFinalOrder) {
                            lastActionDesc = "BLOCKED_PLACE_ORDER: User requested CARD / Change payment! Do NOT tap '$label' while Cash/COD is selected — tap 'Change' / 'Change payment' / payment selector instead!"
                            history.add("Safety: Blocked '$label' because user wants Card/change payment")
                            logsStore.logActivity("S$stepNum: Blocked '$label' (user wants Card!)", "SAFETY")
                            AutopilotTiming.pauseSafely(250L)
                            continue
                        }

                        if (VisionAgentProtocol.isAddToCartAction(label, act.reason) && !addApproved) {
                            pendingGateKind = GateKind.ADD_TO_CART
                            lastAskedQuestion = tr("কার্টে যোগ করব? হ্যাঁ বা না বলুন।", "Should I add this to your cart? Yes or No.")
                            waitingForAnswer = true
                            onClearSummary()
                            logsStore.logActivity("S$stepNum: Asked before Add '${label.take(35)}'", "SAFETY")
                            respond(tr("কার্টে যোগ করব? হ্যাঁ বা না বলুন।", "Should I add '${label.take(45)}' to your cart? Yes or No."), true)
                            return@launch
                        }
                        if (VisionAgentProtocol.isAddToCartAction(label, act.reason)) {
                            addApproved = false
                        }
                        if (isFinalOrder && !finalOrderApproved) {
                            pendingGateKind = GateKind.FINAL_ORDER
                            lastAskedQuestion = tr("এখন অর্ডারটি প্লেস করব? হ্যাঁ বা না বলুন।", "Should I place this final order now? Yes or No.")
                            waitingForAnswer = true
                            onClearSummary()
                            logsStore.logActivity("S$stepNum: Paused before FINAL order '${label.take(40)}'", "SAFETY")
                            respond(tr("এখন অর্ডারটি চূড়ান্তভাবে প্লেস করব? (বিল ও পেমেন্ট মাধ্যম ঠিক আছে তো?) হ্যাঁ বা না বলুন।", "Should I place this final order ('${label.take(45)}') now? Yes or No."), true)
                            return@launch
                        }
                        if (isFinalOrder) {
                            finalOrderApproved = false
                        } else if (VisionAgentProtocol.isRiskyLabel(label) || VisionAgentProtocol.isRiskyLabel(act.reason)) {
                            if (!riskyApproved) {
                                pendingGateKind = GateKind.RISKY_ACTION
                                lastAskedQuestion = tr("পরের ধাপ: '${label.take(40)}' — এগিয়ে যাব? হ্যাঁ বা না বলুন।", "Next button is '${label.take(45)}' — should I continue? Yes or No.")
                                waitingForAnswer = true
                                onClearSummary()
                                logsStore.logActivity("S$stepNum: Paused before risky '${label.take(40)}'", "SAFETY")
                                respond(lastAskedQuestion, true)
                                return@launch
                            }
                            riskyApproved = false
                            logsStore.logActivity("S$stepNum: Approved risky tap '${label.take(40)}'", "SAFETY")
                        }
                        // Always clear stale approvals whenever any tap actually executes
                        addApproved = false
                        riskyApproved = false
                        finalOrderApproved = false
                        if (label.contains("change", ignoreCase = true) || label.contains("payment", ignoreCase = true) || label.contains("card", ignoreCase = true)) {
                            wantsCardOrPaymentChange = false
                        }
                        onSetIdleState()
                        AutopilotTiming.pauseSafely(180L)
                        val (ok, tapped) = svc.tapElementByIndex(act.mark)
                        val cleanTapped = com.bondhu.assistant.accessibility.AccessibilityNodeActions.dedupeRepeatedLabel(tapped)
                        lastActionDesc = "TAP_MARK #${act.mark} \"${cleanTapped.take(35)}\" (${if (ok) "OK" else "FAILED"})"
                        history.add("S$stepNum [$curPkg]: $lastActionDesc")
                        logsStore.logActivity("S$stepNum [$curPkg]: $lastActionDesc", "VISION")
                        AutopilotTiming.pauseSafely(1500L)
                    }
                    is VisionAction.TapXY -> {
                        if (VisionAgentProtocol.isRiskyLabel(act.reason)) {
                            if (!riskyApproved) {
                                pendingGateKind = GateKind.RISKY_ACTION
                                lastAskedQuestion = tr("পরের কাজটি: '${act.reason}' — এগিয়ে যাব? হ্যাঁ বা না বলুন।", "Next action is '${act.reason}' — should I continue? Yes or No.")
                                waitingForAnswer = true
                                onClearSummary()
                                respond(lastAskedQuestion, true)
                                return@launch
                            }
                            riskyApproved = false
                            logsStore.logActivity("S$stepNum: Approved risky TAP_XY '${act.reason}'", "SAFETY")
                        }
                        addApproved = false
                        riskyApproved = false
                        finalOrderApproved = false
                        onSetIdleState()
                        AutopilotTiming.pauseSafely(180L)
                        val ok = svc.tapNormalized(act.normX, act.normY)
                        lastActionDesc = "TAP_XY (${act.normX},${act.normY}) \"${act.reason}\" (${if (ok) "OK" else "FAILED"})"
                        history.add("S$stepNum [$curPkg]: $lastActionDesc")
                        logsStore.logActivity("S$stepNum [$curPkg]: $lastActionDesc", "VISION")
                        AutopilotTiming.pauseSafely(1500L)
                    }
                    is VisionAction.TypeMark -> {
                        onSetIdleState()
                        AutopilotTiming.pauseSafely(180L)
                        val ok = withContext(Dispatchers.IO) {
                            val byIdx = if (act.mark > 0) svc.smartTypeAndSubmit(act.mark, act.text, act.submit) else false
                            if (byIdx) true else svc.typeIntoBestOpenInput(act.text, act.submit)
                        }
                        if (!ok) {
                            appLessons.recordLesson(
                                packageName = curPkg,
                                rawLesson = "Direct search box typing failed; tap category tab or scroll instead.",
                                kind = "ACTION_FIX",
                                vaultEntries = vaultStore.loadEntries(),
                                emergencyPhone = prefs.emergencyContactPhone
                            )
                        }
                        lastActionDesc = "TYPE \"${act.text}\" submit=${act.submit} (${if (ok) "OK" else "FAILED — try category or scroll!"})"
                        history.add("S$stepNum [$curPkg]: $lastActionDesc")
                        logsStore.logActivity("S$stepNum [$curPkg]: $lastActionDesc", "VISION")
                        AutopilotTiming.pauseSafely(if (ok) 1900L else 950L)
                    }
                    is VisionAction.Scroll -> {
                        onSetIdleState()
                        AutopilotTiming.pauseSafely(180L)
                        val ok = svc.scrollCurrentScreen(act.direction)
                        lastActionDesc = "SCROLL ${act.direction} (${if (ok) "OK" else "FAILED"})"
                        history.add("S$stepNum [$curPkg]: $lastActionDesc")
                        logsStore.logActivity("S$stepNum [$curPkg]: $lastActionDesc", "VISION")
                        AutopilotTiming.pauseSafely(1200L)
                    }
                    is VisionAction.Wait -> {
                        justWaited = true
                        lastActionDesc = "WAIT ${act.seconds}s (let screen finish loading)"
                        logsStore.logActivity("S$stepNum [$curPkg]: WAIT ${act.seconds}s", "VISION")
                        AutopilotTiming.pauseSafely(act.seconds * 1000L)
                    }
                    is VisionAction.RetryParse -> {
                        parseRetries++
                        logsStore.logActivity("S$stepNum: Retrying AI ($parseRetries/3): ${act.rawPreview.take(90)}", "VISION")
                        if (parseRetries >= 3) {
                            waitingForAnswer = true
                            onClearSummary()
                            respond("AI থেকে অসম্পূর্ণ উত্তর এসেছে — আবার চেষ্টা করব?", true)
                            return@launch
                        }
                        lastActionDesc = "PREVIOUS_OUTPUT_WAS_INVALID (\"${act.rawPreview}\"). Output valid JSON ending with an action!"
                        AutopilotTiming.pauseSafely(350L)
                    }
                    VisionAction.Back -> {
                        // On Zomato/Swiggy/Flipkart modals & overlays, system BACK often does nothing.
                        // If stuck on the same screen, try tapping an in-app back arrow (←) or close (×) button!
                        val usedInApp = if (stuckCount >= 1) svc.tryTapInAppBackOrClose() else false
                        if (usedInApp) {
                            appLessons.recordLesson(
                                packageName = curPkg,
                                rawLesson = "System BACK didn't exit; tap visible in-app ← or × button instead.",
                                kind = "NAVIGATION",
                                vaultEntries = vaultStore.loadEntries(),
                                emergencyPhone = prefs.emergencyContactPhone
                            )
                        } else {
                            svc.goBack()
                        }
                        lastActionDesc = if (usedInApp) "BACK (tapped in-app ← / ×)" else "BACK"
                        history.add("S$stepNum [$curPkg]: $lastActionDesc")
                        logsStore.logActivity("S$stepNum [$curPkg]: $lastActionDesc", "VISION")
                        AutopilotTiming.pauseSafely(1150L)
                    }
                    VisionAction.Home -> {
                        svc.goHome()
                        lastActionDesc = "HOME"
                        history.add("S$stepNum [$curPkg]: HOME")
                        logsStore.logActivity("S$stepNum [$curPkg]: HOME", "VISION")
                        AutopilotTiming.pauseSafely(1150L)
                    }
                    is VisionAction.AskUser -> {
                        val isResumedFirstStep = lastAskedQuestion.isNotBlank() &&
                            lastUserReply.isNotBlank() &&
                            stepNum == 1 &&
                            resume
                        if (isResumedFirstStep && VisionAgentProtocol.isLikelyRepeatedQuestion(lastAskedQuestion, act.question)) {
                            lastActionDesc = "BLOCKED_REPEAT_QUESTION: User already replied \"${lastUserReply.take(80)}\" to \"${lastAskedQuestion.take(80)}\". You MUST perform a concrete TAP_MARK, SCROLL, or OPEN_APP NOW — do NOT call ASK_USER with the same option again!"
                            history.add("System: Blocked repeated ASK_USER after user replied \"$lastUserReply\"")
                            lastUserReply = ""
                            AutopilotTiming.pauseSafely(250L)
                            continue
                        }
                        lastAskedQuestion = act.question
                        lastUserReply = ""
                        history.add("Bondhu asked user: \"${act.question.take(140)}\"")
                        conversationMemory.recordAssistant(act.question, curPkg.substringAfterLast('.'))
                        waitingForAnswer = true
                        onClearSummary()
                        logsStore.logActivity("S$stepNum ASK_USER: ${act.question.take(70)}", "VISION")
                        respond(act.question, true)
                        return@launch
                    }
                    is VisionAction.Done -> {
                        conversationMemory.recordAssistant(act.summary, curPkg.substringAfterLast('.'))
                        reset()
                        onClearSummary()
                        logsStore.logActivity("Vision DONE: ${act.summary.take(70)}", "VISION")
                        respond(act.summary, false)
                        return@launch
                    }
                    is VisionAction.RefuseBoundary -> {
                        reset()
                        onClearSummary()
                        logsStore.logActivity("Vision REFUSED boundary: ${act.reason.take(60)}", "PRIVACY")
                        respond(tr("ব্যাংক বা UPI অ্যাপ আমার নিরাপত্তার সীমার বাইরে — দয়া করে নিজে কাজটি করুন।", "Banking and UPI apps are outside my safety boundary — please complete this manually."), false)
                        return@launch
                    }
                }
            }

            waitingForAnswer = true
            onClearSummary()
            respond(tr("অনেকগুলো ধাপ হয়ে গেছে — আমি কি চালিয়ে যাব? Yes বা No বলুন।", "We've completed many steps — should I keep going? Yes or No."), true)
        }
    }
}

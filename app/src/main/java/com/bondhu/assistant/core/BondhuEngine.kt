package com.bondhu.assistant.core

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import com.bondhu.assistant.accessibility.PendingGoalType
import com.bondhu.assistant.actions.BilingualConfirm
import com.bondhu.assistant.actions.CheckoutFeeInspector
import com.bondhu.assistant.actions.ConfirmChoice
import com.bondhu.assistant.actions.ContactsHelper
import com.bondhu.assistant.actions.FamilyAlertHelper
import com.bondhu.assistant.actions.OfflineCommand
import com.bondhu.assistant.actions.OfflineIntentMatcher
import com.bondhu.assistant.actions.PaymentGateDecision
import com.bondhu.assistant.actions.PhoneActions
import com.bondhu.assistant.actions.PlannedCardFieldFill
import com.bondhu.assistant.actions.PlannedFieldFill
import com.bondhu.assistant.actions.SafeCardPaymentEngine
import com.bondhu.assistant.actions.SearchDeepLinks
import com.bondhu.assistant.actions.SmartSearchAssistant
import com.bondhu.assistant.actions.SmartSearchPlan
import com.bondhu.assistant.actions.VaultFormFiller
import com.bondhu.assistant.actions.WhatsAppHelper
import com.bondhu.assistant.ai.FreeAiRouter
import com.bondhu.assistant.data.AppLogsStore
import com.bondhu.assistant.data.AppPrefs
import com.bondhu.assistant.data.UsageTracker
import com.bondhu.assistant.data.VaultStore
import com.bondhu.assistant.model.AiProviderType
import com.bondhu.assistant.model.AssistantUiSnapshot
import com.bondhu.assistant.model.BondhuState
import com.bondhu.assistant.model.EmergencyContact
import com.bondhu.assistant.model.LanguagePref
import com.bondhu.assistant.model.PendingConfirmation
import com.bondhu.assistant.notifications.MessageInbox
import com.bondhu.assistant.privacy.AppLegitimacyChecker
import com.bondhu.assistant.privacy.OfficialSourceWhitelist
import com.bondhu.assistant.privacy.PrivacyGatekeeper
import com.bondhu.assistant.privacy.ScamCheckResult
import com.bondhu.assistant.privacy.ScamLevel
import com.bondhu.assistant.privacy.ScamShield
import com.bondhu.assistant.reminders.ReminderScheduler
import com.bondhu.assistant.vision.VisionAction
import com.bondhu.assistant.vision.VisionAgentProtocol
import com.bondhu.assistant.voice.BondhuSpeaker
import com.bondhu.assistant.voice.GroqWhisperListener
import com.bondhu.assistant.voice.SmartHybridListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Shared singleton brain used by BOTH the Home Screen and the Floating Bondhu Character.
 * v0.4.0 adds: direct CALL_PHONE dialing, priority emergency contact chain (1 -> 2 -> 3 -> 4),
 * YouTube search & play, smarter WhatsApp matching, OTP arrived notice + confirmed fill/submit,
 * and reliable auto-announce.
 */
class BondhuEngine(private val appContext: Context) {
    val prefs = AppPrefs(appContext)
    val vaultStore = VaultStore(appContext)
    val logsStore = AppLogsStore(appContext)
    val usageTracker = UsageTracker(appContext)
    val aiRouter = FreeAiRouter(prefs, vaultStore, logsStore, usageTracker)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var usingWhisperForSession = false

    private val _ui = MutableStateFlow(AssistantUiSnapshot(isFloatingActive = prefs.floatingEnabled))
    val ui: StateFlow<AssistantUiSnapshot> = _ui.asStateFlow()

    var onOpenLearningRequested: (() -> Unit)? = null
    var onOpenMessagesRequested: (() -> Unit)? = null

    private var activeTaskJob: Job? = null
    private var activeContextText: String = ""
    private var expectFollowUpAfterSpeak: Boolean = false
    private var emergencyCallIndex: Int = -1
    private var pendingFormFillPlan: List<PlannedFieldFill> = emptyList()
    private var pendingCardFillPlan: List<PlannedCardFieldFill> = emptyList()
    private var pendingCardPayPkg: String = ""
    private var pendingCardPayAmount: Int? = null
    private var pendingCashAppName: String = ""

    // v4.3: Thread-safe ConversationMemory + On-Device Self-Learning AppLessonsMemory + VisionAgentRunner
    val conversationMemory = ConversationMemory()
    val appLessons = AppLessonsMemory(appContext)
    private val visionRunner = VisionAgentRunner(
        appContext = appContext,
        scope = scope,
        prefs = prefs,
        vaultStore = vaultStore,
        logsStore = logsStore,
        aiRouter = aiRouter,
        conversationMemory = conversationMemory,
        appLessons = appLessons,
        onStateUpdate = { state, reply, summary ->
            _ui.update { it.copy(state = state, replyText = reply, activeTaskSummary = summary) }
        },
        onSetIdleState = { _ui.update { it.copy(state = BondhuState.IDLE) } },
        onClearSummary = { _ui.update { it.copy(activeTaskSummary = "") } },
        respond = ::respond
    )
    private var lastStartTalkMs: Long = 0L

    init {
        SafeCardPaymentEngine.bindPersistence(appContext)
        com.bondhu.assistant.reminders.BillAlarmScheduler.syncAll(appContext, vaultStore.loadHouseholdBills())
        scope.launch {
            MessageInbox.messages.collectLatest { list ->
                _ui.update {
                    it.copy(
                        unreadMessageCount = list.count { m -> !m.isRead },
                        scamAlertCount = list.count { m -> !m.isRead && m.scamLevel == ScamLevel.SCAM.name }
                    )
                }
            }
        }
        // Phase 3: Warn loudly & alert locally whenever an incoming SMS/WhatsApp looks like a SCAM!
        MessageInbox.onScamDetected = { item ->
            mainHandler.post {
                val warn = "সাবধান! ${item.sender} থেকে একটি সন্দেহজনক স্ক্যাম মেসেজ এসেছে (${item.scamReason})। কোনো লিংকে ক্লিক করবেন না বা OTP দেবেন না।"
                logsStore.logActivity("SCAM WARNING from ${item.sender}: ${item.scamReason}", "PRIVACY")
                FamilyAlertHelper.postLocalAlert(
                    appContext,
                    "⚠ Bondhu Scam Warning (${item.sender})",
                    "Possible scam detected: ${item.scamReason}. Do NOT click links or share OTP."
                )
                val st = _ui.value.state
                if (st != BondhuState.LISTENING && st != BondhuState.CONFIRMING) {
                    respond(warn, openFollowUp = false)
                }
            }
        }
        // Auto-announce incoming safe messages (never OTP/bank!) whenever not actively listening/confirming
        MessageInbox.onNewSafeMessage = { item ->
            mainHandler.post {
                val st = _ui.value.state
                if (prefs.autoAnnounceMessages && st != BondhuState.LISTENING && st != BondhuState.CONFIRMING) {
                    val announce = "${item.sender} sent a ${item.appName} message: ${item.text.take(180)}"
                    logsStore.logActivity("Auto-read ${item.appName} from ${item.sender}", "OFFLINE")
                    respond(announce, openFollowUp = false)
                }
            }
        }
        // Notice OTP silently without reading the secret digits aloud!
        MessageInbox.onOtpArrived = { otp ->
            mainHandler.post {
                val st = _ui.value.state
                if (st != BondhuState.LISTENING) {
                    val notice = "একটি OTP এসেছে (${otp.sender})। আপনি নিজে না দেখলে বলুন 'Fill OTP', আমি বসিয়ে দেব।"
                    logsStore.logActivity("OTP arrived from ${otp.sender} (digits hidden)", "PRIVACY")
                    respond(notice, openFollowUp = false)
                }
            }
        }
    }

    private val speaker = BondhuSpeaker(
        context = appContext,
        prefs = prefs,
        onStartSpeaking = {
            mainHandler.post {
                _ui.update {
                    it.copy(
                        state = if (it.pendingConfirmation != null) BondhuState.CONFIRMING else BondhuState.SPEAKING
                    )
                }
            }
        },
        onFinishSpeaking = {
            mainHandler.post {
                val awaitingConfirm = _ui.value.pendingConfirmation != null
                if (awaitingConfirm) {
                    _ui.update { it.copy(state = BondhuState.CONFIRMING) }
                    if (prefs.autoListenFollowUp) {
                        val useBnConfirm = prefs.languagePref != LanguagePref.ENGLISH_ONLY
                        // 750ms breather prevents Android ERROR_RECOGNIZER_BUSY right after TTS!
                        mainHandler.postDelayed({ startTalking(isFollowUp = true, preferBengali = useBnConfirm) }, 750L)
                    }
                } else if (expectFollowUpAfterSpeak && prefs.autoListenFollowUp) {
                    expectFollowUpAfterSpeak = false
                    mainHandler.postDelayed({ startTalking(isFollowUp = true) }, 750L)
                } else {
                    _ui.update { it.copy(state = BondhuState.IDLE) }
                }
            }
        }
    )

    private val listener = SmartHybridListener(
        context = appContext,
        prefs = prefs,
        onPartial = { text -> _ui.update { it.copy(heardText = text) } },
        onCountdown = { progress, secondsLeft ->
            _ui.update { it.copy(countdownProgress = progress, countdownSecondsLeft = secondsLeft) }
        },
        onFinalText = { text -> handleUserSpeech(text) },
        onError = { message ->
            _ui.update {
                it.copy(
                    state = BondhuState.ERROR,
                    replyText = message,
                    countdownProgress = 0f,
                    countdownSecondsLeft = 0
                )
            }
            mainHandler.postDelayed({
                if (_ui.value.state == BondhuState.ERROR) {
                    _ui.update { it.copy(state = BondhuState.IDLE) }
                }
            }, 3500L)
        }
    )

    fun emergencyContacts(): List<EmergencyContact> =
        vaultStore.loadEmergencyContacts(prefs.emergencyContactName, prefs.emergencyContactPhone)

    fun primaryEmergencyName(): String =
        emergencyContacts().firstOrNull()?.name ?: prefs.emergencyContactName.ifBlank { "Family" }

    fun onBondhuTapped() {
        when (_ui.value.state) {
            BondhuState.LISTENING -> finishListeningNow()
            BondhuState.SPEAKING -> {
                speaker.stop()
                startTalking()
            }
            else -> startTalking()
        }
    }

    private val whisperListener = GroqWhisperListener(
        context = appContext,
        prefs = prefs,
        usageTracker = usageTracker,
        logsStore = logsStore,
        scope = scope,
        onStatusText = { msg -> _ui.update { it.copy(heardText = msg) } },
        onCountdown = { progress, secondsLeft ->
            _ui.update { it.copy(countdownProgress = progress, countdownSecondsLeft = secondsLeft) }
        },
        onFinalText = { text ->
            usingWhisperForSession = false
            handleUserSpeech(text)
        },
        onNoSpeech = { message ->
            usingWhisperForSession = false
            _ui.update {
                it.copy(
                    state = BondhuState.SPEAKING,
                    replyText = message,
                    heardText = "",
                    countdownProgress = 0f,
                    countdownSecondsLeft = 0
                )
            }
            speaker.speak(message)
            mainHandler.postDelayed({
                if (_ui.value.state == BondhuState.SPEAKING) {
                    _ui.update { it.copy(state = BondhuState.IDLE) }
                }
            }, 3500L)
        },
        onFallbackNeeded = { reason ->
            // Log exact reason visibly and fall back smoothly to Android's built-in mic!
            usingWhisperForSession = false
            logsStore.logActivity("Whisper fallback ($reason) → phone mic", "OFFLINE")
            mainHandler.post {
                if (_ui.value.state == BondhuState.LISTENING) {
                    _ui.update { it.copy(heardText = "Using phone mic ($reason)…") }
                    val confirmLocale = if (_ui.value.pendingConfirmation != null && prefs.languagePref != LanguagePref.ENGLISH_ONLY) "bn-IN" else null
                    listener.startListening(confirmLocale)
                }
            }
        }
    )

    private fun groqKeys(): List<String> {
        val cfg = vaultStore.loadProviders().firstOrNull { it.type == AiProviderType.GROQ } ?: return emptyList()
        return cfg.allKeys()
    }

    fun startTalking(isFollowUp: Boolean = false, preferBengali: Boolean = false) {
        val now = System.currentTimeMillis()
        // Double-tap debounce (500 ms) so rapid mascot taps never overlap audio sessions
        if (!isFollowUp && (now - lastStartTalkMs) < 500L) return
        lastStartTalkMs = now
        speaker.stop()
        expectFollowUpAfterSpeak = false
        _ui.update {
            it.copy(
                state = BondhuState.LISTENING,
                heardText = if (isFollowUp) "" else it.heardText,
                countdownProgress = 0f,
                countdownSecondsLeft = 0
            )
        }
        val keys = groqKeys()
        if (prefs.useGroqWhisper && !prefs.offlineOnlyMode && keys.isNotEmpty()) {
            usingWhisperForSession = true
            val hint = buildString {
                append(ContactsHelper.readNameHintsForWhisper(appContext, prefs, vaultStore))
                append(" Ownly, Domino's, Zomato, Swiggy, Flipkart, Minutes, MyJio, Amazon, Blinkit, Zepto, Meesho, ")
                append("Myntra, Urban Company, Airtel, WBSEDCL, Indane, FASTag, AirFiber, shawarma, biryani, pizza, ")
                append("১০০ টাকা, ১৫০ টাকা, ২০০ টাকা, অর্ডার, কার্টে, অ্যাড করো, শাওয়ার্মা, বিরিয়ানি, চিকেন, ")
                append("কম দামের মধ্যে, রেখে দিন, আর কিছু না, অন্য অ্যাপ খোলো, recharge, plan, 349.")
            }.take(400)
            // Force "bn" (or "en") so Whisper NEVER hallucinates Korean/Hindi/Russian on Banglish speech!
            val langCode = when {
                preferBengali -> "bn"
                prefs.languagePref == LanguagePref.ENGLISH_ONLY -> "en"
                else -> "bn"
            }
            whisperListener.start(keys, hint, langCode)
        } else {
            usingWhisperForSession = false
            val localeOverride = if (preferBengali) "bn-IN" else null
            listener.startListening(localeOverride)
        }
    }

    fun finishListeningNow() {
        if (usingWhisperForSession) whisperListener.finishNow() else listener.finishNow()
    }

    fun stopAll() {
        usingWhisperForSession = false
        whisperListener.cancel()
        listener.cancel()
        speaker.stop()
        activeTaskJob?.cancel()
        activeTaskJob = null
        visionRunner.reset()
        activeContextText = ""
        expectFollowUpAfterSpeak = false
        BondhuAccessibilityService.clearGoal()
        _ui.update {
            it.copy(
                state = BondhuState.IDLE,
                pendingConfirmation = null,
                activeTaskSummary = "",
                countdownProgress = 0f,
                countdownSecondsLeft = 0,
                replyText = "ঠিক আছে, থেমে গেছি। (Okay, stopped.)"
            )
        }
    }

    fun confirmPendingYes() {
        val pending = _ui.value.pendingConfirmation ?: return
        _ui.update { it.copy(pendingConfirmation = null, state = BondhuState.WORKING) }
        val action = pending.onYesAction
        when {
            action.startsWith("CALL_EMERGENCY_IDX:") -> {
                val idx = action.removePrefix("CALL_EMERGENCY_IDX:").toIntOrNull() ?: 0
                val contacts = emergencyContacts()
                val target = contacts.getOrNull(idx)
                if (target == null) {
                    respond("আর কোনো emergency contact সেভ করা নেই।")
                    return
                }
                emergencyCallIndex = idx
                val reply = PhoneActions.placeDirectCall(appContext, target.phone, target.name)
                logsStore.logActivity("Calling emergency #${idx + 1}: ${target.name}", "FAMILY")
                val hasNext = idx + 1 < contacts.size
                val hint = if (hasNext) " না ধরলে বলুন 'Call next' — ${contacts[idx + 1].name}-কে কল করব।" else ""
                respond(reply + hint)
            }
            action.startsWith("DIAL_CONTACT:") -> {
                val parts = action.removePrefix("DIAL_CONTACT:").split("|", limit = 2)
                val name = parts.getOrNull(0).orEmpty()
                val phone = parts.getOrNull(1).orEmpty()
                val reply = PhoneActions.placeDirectCall(appContext, phone, name)
                logsStore.logActivity("Called $name", "OFFLINE")
                respond(reply)
            }
            action.startsWith("WA_CALL:") -> {
                val parts = action.removePrefix("WA_CALL:").split("|", limit = 3)
                val name = parts.getOrNull(0).orEmpty()
                val phone = parts.getOrNull(1).orEmpty()
                val isVideo = parts.getOrNull(2) == "true"
                val reply = WhatsAppHelper.startCall(appContext, name, phone, isVideo)
                logsStore.logActivity("WhatsApp ${if (isVideo) "video" else "voice"} call to $name", "WHATSAPP")
                respond(reply)
            }
            action.startsWith("WA_SEND:") -> {
                val parts = action.removePrefix("WA_SEND:").split("|", limit = 3)
                val name = parts.getOrNull(0).orEmpty()
                val phone = parts.getOrNull(1).orEmpty()
                val text = parts.getOrNull(2).orEmpty()
                val reply = WhatsAppHelper.sendMessage(appContext, name, phone, text)
                logsStore.logActivity("Sent WhatsApp message to $name", "WHATSAPP")
                respond(reply)
            }
            action == "SUBMIT_OTP" -> {
                val otp = MessageInbox.getFreshOtpOrNull()
                if (otp == null) {
                    respond("নতুন কোনো OTP পাওয়া যায়নি বা সময় শেষ হয়ে গেছে।")
                    return
                }
                if (!BondhuAccessibilityService.isEnabled(appContext)) {
                    respond("Auto-Tap Helper বন্ধ আছে। OTP কোডটি হলো: ${otp.code.toCharArray().joinToString(" ")}।")
                    return
                }
                BondhuAccessibilityService.armGoal(PendingGoalType.FILL_AND_SUBMIT_OTP, otp.code)
                logsStore.logActivity("Filled & submitted OTP from ${otp.sender}", "PRIVACY")
                MessageInbox.clearOtp()
                respond("OTP বসিয়ে Submit করার চেষ্টা করছি। ব্যাংক পেজ লক থাকলে দয়া করে নিজে লিখুন।")
            }
            action.startsWith("SCREEN_TAP:") -> {
                val idx = action.removePrefix("SCREEN_TAP:").toIntOrNull() ?: return
                val svc = BondhuAccessibilityService.instance
                if (svc == null) {
                    respond("Auto-Tap Helper চালু নেই।")
                    return
                }
                val (ok, label) = svc.tapElementByIndex(idx)
                logsStore.logActivity("Confirmed tap on \"${label.take(40)}\"", "SCREEN")
                respond(if (ok) "ঠিক আছে, '${label.take(35)}'-এ ট্যাপ করেছি।" else "ট্যাপ করতে পারিনি।")
            }
            action.startsWith("SCREEN_WA_CALL:") -> {
                val isVideo = action.removePrefix("SCREEN_WA_CALL:") == "video"
                val svc = BondhuAccessibilityService.instance
                val ok = svc?.clickWhatsAppCallOnCurrentScreen(isVideo) == true
                logsStore.logActivity("WhatsApp ${if (isVideo) "video" else "voice"} call (current chat)", "WHATSAPP")
                respond(if (ok) "WhatsApp ${if (isVideo) "video" else "voice"} call শুরু করছি।" else "কল বাটনটি খুঁজে পাইনি।")
            }
            action == "FILL_FORM_CONFIRMED" -> {
                val svc = BondhuAccessibilityService.instance
                val plan = pendingFormFillPlan
                pendingFormFillPlan = emptyList()
                if (svc == null || plan.isEmpty()) {
                    respond("ফর্ম পূরণ করার মতো কিছু পাওয়া যায়নি।")
                    return
                }
                var filled = 0
                for (step in plan) {
                    if (svc.typeIntoElement(step.elementIndex, step.secretValue)) {
                        filled++
                    }
                }
                logsStore.logActivity("Filled $filled Vault field(s) offline (never sent to AI)", "PRIVACY")
                respond("$filled টি ঘর নিরাপদে পূরণ করে দিয়েছি (অফলাইনে)। দয়া করে দেখে নিয়ে নিজে Submit করুন।")
            }
            action == "CARD_FILL_CONFIRMED" -> {
                val svc = BondhuAccessibilityService.instance
                val plan = pendingCardFillPlan
                val pkg = pendingCardPayPkg
                val amt = pendingCardPayAmount
                pendingCardFillPlan = emptyList()
                if (svc == null || plan.isEmpty()) {
                    respond("কার্ড বসানোর ঘরগুলো এখন আর দেখা যাচ্ছে না।")
                    return
                }
                SafeCardPaymentEngine.recordAttempt(pkg, amt)
                var filled = 0
                for (step in plan) {
                    if (svc.typeIntoElement(step.elementIndex, step.value)) filled++
                }
                val appLabel = OfficialSourceWhitelist.friendlyNameForPackage(pkg)
                logsStore.logActivity("Offline card fill ($filled field(s)) on $appLabel — never sent to AI", "PRIVACY")
                respond("$appLabel-এ কার্ডের তথ্য অফলাইনে বসিয়ে দিয়েছি ($filled টি ঘর)। OTP এলে আমি চুপচাপ জানাব — আপনি বললে তবেই বসাব।")
            }
            action.startsWith("OVERRIDE_CARD_PAY:") -> {
                val hint = action.removePrefix("OVERRIDE_CARD_PAY:")
                handlePayWithCard(hint, userOverrodeWarning = true)
            }
            action == "CASH_SELECT_CONFIRMED" -> {
                val svc = BondhuAccessibilityService.instance
                val tapped = svc?.tapLabelOnCurrentScreen("cash on delivery")?.first == true ||
                    svc?.tapLabelOnCurrentScreen("pay on delivery")?.first == true ||
                    svc?.tapLabelOnCurrentScreen("cash")?.first == true
                logsStore.logActivity("Selected Cash/COD on $pendingCashAppName", "PAYMENT")
                respond(
                    if (tapped) "Cash on Delivery বেছে নিয়েছি। দয়া করে মোট টাকা দেখে নিয়ে নিজে অর্ডার কনফার্ম করুন।"
                    else "Cash বাটনটি খুঁজে পাইনি — দয়া করে স্ক্রিনে Cash বেছে নিন।"
                )
            }
            else -> respond("Done!")
        }
    }

    fun confirmPendingNo() {
        _ui.update { it.copy(pendingConfirmation = null) }
        logsStore.logActivity("User declined confirmation", "OFFLINE")
        respond("ঠিক আছে, বাতিল করেছি। (Okay, cancelled.)")
    }

    fun triggerHelpCallFamily() {
        val contacts = emergencyContacts()
        if (contacts.isEmpty()) {
            respond("Family Setup → Emergency Contacts-এ আগে অন্তত একটি নম্বর যোগ করে দিন।")
            return
        }
        val first = contacts.first()
        emergencyCallIndex = 0
        askConfirm(
            prompt = "${first.name}-কে সরাসরি কল করব? Yes বা No বলুন।",
            action = "CALL_EMERGENCY_IDX:0",
            label = "Call ${first.name}"
        )
    }

    fun triggerCallNextEmergency() {
        val contacts = emergencyContacts()
        val nextIdx = emergencyCallIndex + 1
        if (contacts.isEmpty() || nextIdx >= contacts.size) {
            respond("সব emergency contact-কে কল করা হয়ে গেছে। (No more saved contacts.)")
            return
        }
        val next = contacts[nextIdx]
        askConfirm(
            prompt = "পরের জন ${next.name}-কে কল করব? Yes বা No বলুন।",
            action = "CALL_EMERGENCY_IDX:$nextIdx",
            label = "Call ${next.name}"
        )
    }

    fun triggerFillOtp() = BondhuMessageHandlers.triggerFillOtp(::respond, ::askConfirm)

    fun queueWhatsAppReply(senderName: String, replyText: String) =
        BondhuMessageHandlers.queueWhatsAppReply(appContext, prefs, vaultStore, senderName, replyText, ::askConfirm)

    fun readUnreadMessagesAloud() = BondhuMessageHandlers.readUnreadMessagesAloud(logsStore, ::respond)

    fun readSingleMessage(sender: String, appName: String, text: String, isSensitive: Boolean, id: String) =
        BondhuMessageHandlers.readSingleMessage(sender, appName, text, isSensitive, id, ::respond)

    fun simulateTestMessages() = BondhuMessageHandlers.simulateTestMessages()

    fun checkScamWithAi(
        rawText: String,
        messageId: String? = null,
        onResult: (ScamCheckResult) -> Unit
    ) = BondhuMessageHandlers.checkScamWithAi(appContext, scope, prefs, vaultStore, logsStore, aiRouter, rawText, messageId, onResult)

    /**
     * v2.0.0 Multimodal Vision Agent Loop (modeled on Open-AutoGLM-Android + Mobile-Agent-v2 + Set-of-Mark!):
     * 1. Takes silent live screenshot (hide Bondhu overlay first, hard-blocked on bank/UPI/password apps!)
     * 2. Paints Smart Labeled Placeholder Badges over secrets + Set-of-Mark numbered boxes [1][2][3]...
     * 3. Sends ONE compact ~40 KB JPEG + Planner checklist to FREE Gemini Flash Vision (rotates ALL keys!)
     * 4. Reflects BEFORE vs AFTER every step, handles popups, verifies exact models/numbers/₹ totals
     * 5. Pauses & auto-opens mic on ASK_USER or before ANY risky Order/Pay/Book/Delete button!
     */
    private fun startAutopilotLoop(goal: String, resume: Boolean) {
        activeTaskJob?.cancel()
        visionRunner.start(goal, resume)
    }

    /** Phase 4: Opens the chosen app visibly on screen and hands off to Autopilot (or simple search)! */
    private fun launchVisibleInAppSearch(plan: SmartSearchPlan) {
        // v4.2 FAST PATH: Jump straight to search results via official Android deep-link (saves 3–5 slow Vision steps!)
        val jumpedDirect = SearchDeepLinks.tryOpenDirectSearch(appContext, plan.appName, plan.searchText)
        if (BondhuAccessibilityService.isEnabled(appContext) && !prefs.offlineOnlyMode) {
            val extra = buildString {
                if (plan.wantsCheapest) append(" cheapest lowest price")
                if (plan.minRating != null) append(" rated ${plan.minRating}+")
            }
            val goalText = if (jumpedDirect) {
                "Inspect the open ${plan.appName} search results for ${plan.searchText}$extra"
            } else {
                "Open ${plan.appName} and search ${plan.searchText}$extra"
            }
            startAutopilotLoop(goalText, resume = false)
            return
        }
        if (jumpedDirect) {
            logsStore.logActivity("Direct search deep-link on ${plan.appName}: ${plan.searchText}", "SEARCH")
            respond(
                if (prefs.languagePref == LanguagePref.ENGLISH_ONLY) {
                    "Opened ${plan.appName} search results for '${plan.searchText}'."
                } else {
                    "${plan.appName}-এ '${plan.searchText}' সার্চ করে দিয়েছি।"
                }
            )
            return
        }
        if (BondhuAccessibilityService.isEnabled(appContext)) {
            BondhuAccessibilityService.armGoal(
                type = PendingGoalType.VISIBLE_IN_APP_SEARCH,
                payload = plan.searchText,
                timeoutMs = 20_000L,
                delayMs = 1_600L
            )
        }
        val openMsg = PhoneActions.openAnyInstalledApp(appContext, plan.appName)
        val filterHint = buildString {
            if (plan.wantsCheapest) append(" দাম কম-থেকে-বেশি")
            if (plan.minRating != null) append(" ${plan.minRating}+ রেটিং")
        }
        logsStore.logActivity("Visible search on ${plan.appName}: ${plan.searchText}$filterHint", "SEARCH")
        val tail = if (filterHint.isNotBlank()) " এরপর ফিল্টারে$filterHint দেখুন।" else ""
        val helperNote = if (!BondhuAccessibilityService.isEnabled(appContext)) " (সার্চ বক্সে নিজে লিখতে Auto-Tap Helper চালু করুন।)" else ""
        respond("$openMsg '${plan.searchText}' সার্চ করছি (স্ক্রিনেই দেখতে পাবেন)।$tail$helperNote")
    }

    private fun handleListPaymentOptions() =
        BondhuPaymentHandlers.listPaymentOptions(appContext, logsStore, ::respond)

    private fun handleCheckCheckoutFees() =
        BondhuPaymentHandlers.checkCheckoutFees(appContext, ::respond)

    private fun handlePayWithCash(allowExtraFee: Boolean) =
        BondhuPaymentHandlers.payWithCash(
            appContext = appContext,
            allowExtraFee = allowExtraFee,
            setCashAppName = { pendingCashAppName = it },
            respond = ::respond,
            askConfirm = ::askConfirm
        )

    private fun handlePayWithCard(cardHint: String, userOverrodeWarning: Boolean) =
        BondhuPaymentHandlers.payWithCard(
            appContext = appContext,
            prefs = prefs,
            vaultStore = vaultStore,
            logsStore = logsStore,
            cardHint = cardHint,
            userOverrodeWarning = userOverrodeWarning,
            setPendingPlan = { plan, pkg, amt ->
                pendingCardFillPlan = plan
                pendingCardPayPkg = pkg
                pendingCardPayAmount = amt
            },
            respond = ::respond,
            askConfirm = ::askConfirm
        )

    private fun handleBillOrServiceShortcut(category: String) =
        BondhuPaymentHandlers.billOrServiceShortcut(appContext, vaultStore, logsStore, category, ::respond)

    fun triggerFillForm() =
        BondhuPaymentHandlers.triggerFillForm(
            vaultStore = vaultStore,
            logsStore = logsStore,
            setFormPlan = { pendingFormFillPlan = it },
            respond = ::respond,
            askConfirm = ::askConfirm
        )

    /** Phase 3: Queues a secret-free safety alert to Priority Emergency Contact #1 (always asks Yes/No!). */
    fun triggerAlertFamily(reason: String) {
        val primary = emergencyContacts().firstOrNull()
        if (primary == null) {
            respond("Family Setup → Emergency Contacts-এ আগে অন্তত একটি নম্বর যোগ করুন।")
            return
        }
        val safeMsg = FamilyAlertHelper.buildSafeFamilyAlertText(reason)
        FamilyAlertHelper.postLocalAlert(appContext, "Bondhu Family Alert", reason)
        askConfirm(
            prompt = "${primary.name}-কে WhatsApp-এ safety alert পাঠাব? Yes বা No বলুন।",
            action = "WA_SEND:${primary.name}|${primary.phone}|$safeMsg",
            label = "Alert ${primary.name}"
        )
    }

    fun speakText(text: String) = respond(text)
    fun speakReminderTest(title: String) = respond("এখন $title-এর সময় হয়েছে।")

    fun setFloatingActive(active: Boolean) {
        prefs.floatingEnabled = active
        _ui.update { it.copy(isFloatingActive = active) }
    }

    private fun askConfirm(prompt: String, action: String, label: String) {
        _ui.update {
            it.copy(
                state = BondhuState.CONFIRMING,
                replyText = prompt,
                pendingConfirmation = PendingConfirmation(prompt, action, label)
            )
        }
        speaker.speak(prompt)
    }

    fun handleUserSpeech(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        // Reset memory explicitly if user asks for a brand-new topic
        val lowReset = trimmed.lowercase()
        if (lowReset in setOf("new topic", "forget conversation", "forget chat", "start fresh", "নতুন কথা", "আগের কথা ভুলে যাও", "ভুলে যাও")) {
            conversationMemory.clear()
            stopAll()
            respond(
                if (prefs.languagePref == LanguagePref.ENGLISH_ONLY) "Okay, I cleared our previous conversation. What would you like to do next?"
                else "ঠিক আছে, আগের কথা ভুলে নতুন করে শুরু করছি। কী করব বলুন?"
            )
            return
        }

        // Record every user utterance into privacy-scrubbed cross-turn memory!
        val curAppLabel = BondhuAccessibilityService.instance?.getActiveAppPackage()
            ?.substringAfterLast('.').orEmpty()
        conversationMemory.recordUser(trimmed, curAppLabel)

        scope.launch {
            // Step 1: Bilingual YES/NO confirmation check (works in Bengali, English, AND Banglish!)
            if (_ui.value.pendingConfirmation != null) {
                when (BilingualConfirm.parse(trimmed, null)) {
                    ConfirmChoice.YES -> {
                        confirmPendingYes()
                        return@launch
                    }
                    ConfirmChoice.NO -> {
                        confirmPendingNo()
                        return@launch
                    }
                    ConfirmChoice.UNKNOWN -> { /* fall through to normal handling */ }
                }
            }

            // Step 2.1: HARD BOUNDARY RULE — Banking & UPI apps are ALWAYS declined!
            if (VisionAgentProtocol.isBankOrUpiRequest(trimmed)) {
                logsStore.logActivity("Refused banking/UPI request: ${trimmed.take(55)}", "PRIVACY")
                val msg = if (prefs.languagePref == LanguagePref.ENGLISH_ONLY) {
                    "Banking and UPI apps are outside my safety boundary. Please open it yourself (say 'Banking mode' first if needed)."
                } else {
                    "ব্যাংক বা UPI অ্যাপ আমার নিরাপত্তার সীমার বাইরে। দয়া করে সেটি নিজে খুলুন (দরকার হলে আগে 'Banking mode' বলুন)।"
                }
                respond(msg)
                return@launch
            }

            // Step 2.2: If Vision Agent paused to ask a question, either resume OR cleanly break out on new app/stop!
            if (visionRunner.waitingForAnswer && visionRunner.goal.isNotBlank() && _ui.value.pendingConfirmation == null) {
                val low = trimmed.lowercase()
                if (low in setOf("stop", "cancel", "no stop", "থামো", "বাদ দাও", "বন্ধ করো") ||
                    VisionAgentProtocol.isDoneNothingElse(trimmed)
                ) {
                    stopAll()
                    respond(
                        if (prefs.languagePref == LanguagePref.ENGLISH_ONLY) "Okay, I've stopped. Let me know whenever you need anything else."
                        else "ঠিক আছে, রেখে দিলাম। আবার দরকার হলে বলবেন।"
                    )
                    return@launch
                }
                if (VisionAgentProtocol.isNewTaskOrAppSwitch(trimmed)) {
                    logsStore.logActivity("Switched task from old goal -> ${trimmed.take(50)}", "VISION")
                    visionRunner.reset()
                } else {
                    visionRunner.recordUserReply(trimmed)
                    startAutopilotLoop(visionRunner.goal, resume = true)
                    return@launch
                }
            }

            // Step 3: Native offline intent matching (zero ML Kit bloat!)
            val offlineCmd = OfflineIntentMatcher.match(trimmed)

            // v2.3.0 AI-BRAIN ARCHITECTURE:
            // Make the Multimodal Vision Agent the DEFAULT brain for EVERY real task when Auto-Tap Helper is ON!
            // No more brittle keyword lists silently falling back to single-step chat that hallucinates Zomato!
            // Only instant local hardware/phone commands (Call, WhatsApp, Volume, Camera, Open single app, Reminder, etc.)
            // bypass Vision for zero-latency offline execution.
            val helperReady = BondhuAccessibilityService.isEnabled(appContext)
            val wordCount = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }.size
            val isSimpleChatGreeting = trimmed.lowercase() in setOf(
                "hi", "hello", "hey", "namaskar", "good morning", "good evening", "good night",
                "thanks", "thank you", "ok", "okay", "bye", "হ্যালো", "নমস্কার", "ধন্যবাদ", "হাই"
            )
            val isComplexGoal = helperReady &&
                !prefs.offlineOnlyMode &&
                offlineCmd == null &&
                !isSimpleChatGreeting &&
                wordCount >= 2

            val isAlsoExplicitMultiStep = helperReady &&
                !prefs.offlineOnlyMode &&
                AutopilotParser.looksLikeMultiStepGoal(trimmed) &&
                offlineCmd !is OfflineCommand.CallContactByName &&
                offlineCmd !is OfflineCommand.WhatsAppCall &&
                offlineCmd !is OfflineCommand.WhatsAppSend &&
                offlineCmd !is OfflineCommand.CallFamily &&
                offlineCmd !is OfflineCommand.CallNextFamily &&
                offlineCmd !is OfflineCommand.OpenCamera &&
                offlineCmd !is OfflineCommand.TakePhoto &&
                offlineCmd !is OfflineCommand.OpenGallery &&
                offlineCmd !is OfflineCommand.AdjustVolume &&
                offlineCmd !is OfflineCommand.OpenWifi &&
                offlineCmd !is OfflineCommand.OpenDisplayTextSize &&
                offlineCmd !is OfflineCommand.ReadMessages &&
                offlineCmd !is OfflineCommand.FillOtp &&
                offlineCmd !is OfflineCommand.FillForm &&
                offlineCmd !is OfflineCommand.CheckScam &&
                offlineCmd !is OfflineCommand.AlertFamily &&
                offlineCmd !is OfflineCommand.QuickAddReminder &&
                offlineCmd !is OfflineCommand.ListReminders &&
                offlineCmd !is OfflineCommand.InstantReply &&
                offlineCmd !is OfflineCommand.PauseHelperForBanking &&
                offlineCmd !is OfflineCommand.StopSpeakingOrCancel &&
                offlineCmd !is OfflineCommand.PlayYouTube

            if (isComplexGoal || isAlsoExplicitMultiStep) {
                startAutopilotLoop(trimmed, resume = false)
                return@launch
            }

            val decision = ContextCoordinator.decide(
                activeTask = activeContextText,
                newUtterance = trimmed,
                isQuickOfflineCommand = offlineCmd != null
            )

            when (decision) {
                FollowUpDecision.CANCEL -> {
                    stopAll()
                    speaker.speak("ঠিক আছে, থেমে গেছি।")
                }
                FollowUpDecision.PARALLEL_QUICK -> {
                    if (offlineCmd != null) {
                        usageTracker.recordOfflineSaved()
                        executeOfflineCommand(offlineCmd, trimmed)
                    }
                }
                FollowUpDecision.MERGE_CONTEXT -> {
                    activeTaskJob?.cancel()
                    val promptForAi = trimmed
                    val merged = if (activeContextText.isNotBlank()) "$activeContextText. $promptForAi" else promptForAi
                    activeContextText = merged
                    _ui.update {
                        it.copy(
                            state = BondhuState.THINKING,
                            heardText = trimmed,
                            activeTaskSummary = trimmed.take(80)
                        )
                    }
                    activeTaskJob = scope.launch {
                        // Capture compact live screen map of the CURRENT open app (hard-blocked on banks/UPI/PIN screens!)
                        val snap = BondhuAccessibilityService.instance?.captureScreenMap()
                        if (snap != null && snap.isBlocked) {
                            _ui.update { it.copy(activeTaskSummary = "") }
                            logsStore.logActivity("Shielded payment/banking screen: ${snap.packageName}", "PRIVACY")
                            respond("এটি ব্যাংক বা পেমেন্ট স্ক্রিন — নিরাপত্তার জন্য আমি এটা পড়ছি না বা ট্যাপ করছি না। বেরিয়ে যেতে বলুন 'Go back' বা ব্যাংক অ্যাপ খুলতে বলুন 'Banking mode'।")
                            return@launch
                        }
                        val memBlock = conversationMemory.buildContextBlock()
                        val screenContext = buildString {
                            if (memBlock.isNotBlank()) append("$memBlock\n")
                            if (snap != null && snap.elements.isNotEmpty()) {
                                append(snap.compactText.take(2400))
                            }
                        }.trim()
                        val result = aiRouter.ask(userPrompt = merged, conversationContext = screenContext)
                        activeContextText = ""
                        if (result.success) {
                            conversationMemory.recordAssistant(result.text, snap?.packageName?.substringAfterLast('.').orEmpty())
                        }
                        logsStore.logActivity("Asked: ${trimmed.take(55)}", if (result.success) "AI" else "PRIVACY")
                        _ui.update { it.copy(activeTaskSummary = "") }
                        if (result.success && tryHandleStructuredAiAction(result.text)) {
                            return@launch
                        }
                        respond(result.text, openFollowUp = result.text.trim().endsWith("?"))
                    }
                }
            }
        }
    }

    private fun executeOfflineCommand(cmd: OfflineCommand, rawText: String) {
        when (cmd) {
            OfflineCommand.StopSpeakingOrCancel -> stopAll()
            is OfflineCommand.AdjustVolume -> {
                val reply = PhoneActions.adjustVolume(appContext, cmd.direction)
                logsStore.logActivity("Adjusted volume", "OFFLINE")
                respond(reply)
            }
            OfflineCommand.OpenWifi -> {
                logsStore.logActivity("Opened Wi-Fi panel", "OFFLINE")
                respond(PhoneActions.openWifiPanel(appContext))
            }
            OfflineCommand.OpenDisplayTextSize -> {
                logsStore.logActivity("Opened Display / Text Size settings", "OFFLINE")
                respond(PhoneActions.openDisplaySettings(appContext))
            }
            OfflineCommand.OpenGallery -> {
                logsStore.logActivity("Opened Photos / Gallery", "OFFLINE")
                respond(PhoneActions.openGallery(appContext))
            }
            OfflineCommand.OpenCamera -> {
                logsStore.logActivity("Opened Camera", "OFFLINE")
                respond(PhoneActions.openCamera(appContext))
            }
            OfflineCommand.TakePhoto -> {
                logsStore.logActivity("Take photo command", "SCREEN")
                respond(PhoneActions.takePhoto(appContext))
            }
            OfflineCommand.PauseHelperForBanking -> {
                val svc = BondhuAccessibilityService.instance
                if (svc == null) {
                    respond("Auto-Tap Helper আগেই বন্ধ আছে — ব্যাংক ও পেমেন্ট অ্যাপ স্বাভাবিকভাবেই খুলবে!")
                } else {
                    svc.pauseForBanking()
                    logsStore.logActivity("Paused Auto-Tap Helper for Banking Mode", "PRIVACY")
                    respond("Auto-Tap Helper বন্ধ করে দিয়েছি! এখন যেকোনো ব্যাংক বা পেমেন্ট অ্যাপ খুলে কাজ করুন। পরে Family Setup থেকে আবার চালু করে নেবেন।")
                }
            }
            is OfflineCommand.SmartAppSearch -> {
                val plan = SmartSearchAssistant.buildPlan(cmd.appName, cmd.query)
                launchVisibleInAppSearch(plan.copy(needsClarification = false))
            }
            OfflineCommand.CheckCheckoutFees -> handleCheckCheckoutFees()
            OfflineCommand.ListPaymentOptions -> handleListPaymentOptions()
            OfflineCommand.PayWithCash -> handlePayWithCash(allowExtraFee = false)
            OfflineCommand.ForcePayCash -> handlePayWithCash(allowExtraFee = true)
            is OfflineCommand.PayWithCard -> handlePayWithCard(cmd.cardHint, userOverrodeWarning = false)
            is OfflineCommand.BillOrServiceShortcut -> handleBillOrServiceShortcut(cmd.category)
            is OfflineCommand.ScrollScreen -> {
                val svc = BondhuAccessibilityService.instance
                if (svc == null) {
                    respond("স্ক্রল করতে Family Setup → Auto-Tap Helper চালু করুন।")
                } else {
                    // Collapse Floating Bondhu card FIRST (180ms) so the swipe lands straight on the app!
                    _ui.update { it.copy(state = BondhuState.IDLE, replyText = "স্ক্রল করছি…") }
                    mainHandler.postDelayed({
                        val ok = svc.scrollCurrentScreen(cmd.direction)
                        logsStore.logActivity("Scrolled ${cmd.direction}", "SCREEN")
                        val label = when (cmd.direction) {
                            "up" -> "উপরে"
                            "left" -> "বামে"
                            "right" -> "ডানে"
                            else -> "নিচে"
                        }
                        _ui.update {
                            it.copy(
                                state = BondhuState.IDLE,
                                replyText = if (ok) "$label স্ক্রল করেছি।" else "এই স্ক্রিনে স্ক্রল করা যাচ্ছে না।"
                            )
                        }
                    }, 180L)
                }
            }
            OfflineCommand.GoBack -> {
                val svc = BondhuAccessibilityService.instance
                if (svc == null) respond("Auto-Tap Helper চালু নেই।") else {
                    svc.goBack()
                    logsStore.logActivity("Pressed Back", "SCREEN")
                    respond("পিছনে গেছি।")
                }
            }
            OfflineCommand.GoHome -> {
                val svc = BondhuAccessibilityService.instance
                if (svc == null) respond("Auto-Tap Helper চালু নেই।") else {
                    svc.goHome()
                    logsStore.logActivity("Went Home", "SCREEN")
                    respond("Home screen-এ এসেছি।")
                }
            }
            is OfflineCommand.TapOrdinalItem -> {
                val svc = BondhuAccessibilityService.instance
                val labelWord = if (cmd.ordinal == -1) "last" else "#${cmd.ordinal}"
                if (cmd.openYouTubeFirst || (svc != null && svc.getActiveAppPackage() != "com.google.android.youtube" && rawText.lowercase().contains("video") && svc.getActiveAppPackage().contains("bondhu"))) {
                    if (BondhuAccessibilityService.isEnabled(appContext)) {
                        BondhuAccessibilityService.armGoal(PendingGoalType.YT_PLAY_ORDINAL, cmd.ordinal.toString(), timeoutMs = 18_000L, delayMs = 1_600L)
                        PhoneActions.openAppByPackage(appContext, "com.google.android.youtube", "YouTube")
                        respond("YouTube খুলে $labelWord ভিডিও চালাচ্ছি।")
                    } else {
                        respond(PhoneActions.openAppByPackage(appContext, "com.google.android.youtube", "YouTube") + " নিজে ট্যাপ করতে Auto-Tap Helper চালু করুন।")
                    }
                } else if (svc == null) {
                    respond("স্ক্রিনে ট্যাপ করতে Family Setup → Auto-Tap Helper চালু করুন।")
                } else {
                    val (ok, label) = svc.tapOrdinalItemOnCurrentScreen(cmd.ordinal)
                    logsStore.logActivity("Tapped $labelWord item: ${label.take(40)}", "SCREEN")
                    respond(if (ok) "$labelWord টি খুলে দিয়েছি: ${label.take(40)}" else "এই স্ক্রিনে $labelWord নম্বর আইটেমটি খুঁজে পাইনি।")
                }
            }
            OfflineCommand.OpenPhoneApp -> {
                logsStore.logActivity("Opened Phone app", "OFFLINE")
                respond(PhoneActions.openPhoneApp(appContext))
            }
            OfflineCommand.OpenSettings -> {
                logsStore.logActivity("Opened Settings", "OFFLINE")
                respond(PhoneActions.openSettings(appContext))
            }
            is OfflineCommand.OpenApp -> {
                logsStore.logActivity("Opened ${cmd.friendlyName}", "OFFLINE")
                respond(PhoneActions.openAppByPackage(appContext, cmd.packageName, cmd.friendlyName))
            }
            is OfflineCommand.OpenAnyApp -> {
                logsStore.logActivity("Opened app: ${cmd.appName}", "OFFLINE")
                respond(PhoneActions.openAnyInstalledApp(appContext, cmd.appName))
            }
            is OfflineCommand.PlayYouTube -> {
                logsStore.logActivity("Played on YouTube: ${cmd.query}", "OFFLINE")
                respond(PhoneActions.playOnYouTube(appContext, cmd.query))
            }
            OfflineCommand.CallFamily -> triggerHelpCallFamily()
            OfflineCommand.CallNextFamily -> triggerCallNextEmergency()
            OfflineCommand.FillOtp -> triggerFillOtp()
            OfflineCommand.FillForm -> triggerFillForm()
            is OfflineCommand.AlertFamily -> triggerAlertFamily(cmd.reason)
            is OfflineCommand.CheckScam -> {
                val latest = MessageInbox.messages.value.firstOrNull { !it.isSensitiveOtpOrBank }
                val textToCheck = latest?.text ?: cmd.text
                if (latest == null) {
                    onOpenMessagesRequested?.invoke()
                    respond("কোন মেসেজ বা লিংকটি চেক করতে চান, Messages → Check Scam-এ পেস্ট করুন।")
                } else {
                    checkScamWithAi(textToCheck, latest.id) { res ->
                        if (res.checkedByAi || res.level != ScamLevel.SAFE) {
                            respond(res.advice)
                        }
                    }
                    val off = ScamShield.analyzeOffline(textToCheck)
                    if (off.level == ScamLevel.SAFE) {
                        respond("যাচাই করছি: '${latest.sender}'-এর মেসেজটি AI দিয়ে দেখছি…")
                    }
                }
            }
            is OfflineCommand.CallContactByName -> {
                val contact = ContactsHelper.findByName(appContext, cmd.query, prefs, vaultStore)
                if (contact == null) {
                    respond("ফোনবুকে '${cmd.query}' খুঁজে পাইনি। Contacts permission চালু আছে কি দেখুন।")
                } else {
                    askConfirm(
                        prompt = "${contact.displayName}-কে সরাসরি কল করব? Yes বা No বলুন।",
                        action = "DIAL_CONTACT:${contact.displayName}|${contact.phoneNumber}",
                        label = "Call ${contact.displayName}"
                    )
                }
            }
            is OfflineCommand.WhatsAppCall -> {
                val contact = ContactsHelper.findByName(appContext, cmd.query, prefs, vaultStore)
                if (contact == null) {
                    respond("ফোনবুকে '${cmd.query}' খুঁজে পাইনি।")
                } else {
                    val kind = if (cmd.isVideo) "video call" else "voice call"
                    askConfirm(
                        prompt = "${contact.displayName}-কে WhatsApp $kind করব? Yes বা No বলুন।",
                        action = "WA_CALL:${contact.displayName}|${contact.phoneNumber}|${cmd.isVideo}",
                        label = "WhatsApp $kind"
                    )
                }
            }
            is OfflineCommand.WhatsAppSend -> {
                val contact = ContactsHelper.findByName(appContext, cmd.query, prefs, vaultStore)
                if (contact == null) {
                    respond("ফোনবুকে '${cmd.query}' খুঁজে পাইনি।")
                } else {
                    askConfirm(
                        prompt = "${contact.displayName}-কে WhatsApp-এ লিখব: \"${cmd.message}\"। পাঠাব? Yes বা No বলুন।",
                        action = "WA_SEND:${contact.displayName}|${contact.phoneNumber}|${cmd.message}",
                        label = "Send to ${contact.displayName}"
                    )
                }
            }
            OfflineCommand.ReadMessages -> readUnreadMessagesAloud()
            OfflineCommand.OpenLearning -> {
                onOpenLearningRequested?.invoke()
                respond("চলুন, ধাপে ধাপে শিখি! (Let's learn step by step!)")
            }
            OfflineCommand.ListReminders -> {
                val list = logsStore.loadReminders().filter { it.enabled }
                val reply = if (list.isEmpty()) {
                    "কোনো রিমাইন্ডার সেট করা নেই। Reminders বাটনে ট্যাপ করে যোগ করতে পারবেন।"
                } else {
                    val summary = list.take(3).joinToString(", ") {
                        val h = if (it.hour == 0) 12 else if (it.hour > 12) it.hour - 12 else it.hour
                        val ampm = if (it.hour >= 12) "PM" else "AM"
                        "${it.title} $h:${"%02d".format(it.minute)} $ampm"
                    }
                    "আপনার রিমাইন্ডার: $summary।"
                }
                logsStore.logActivity("Checked reminders", "OFFLINE")
                respond(reply)
            }
            is OfflineCommand.QuickAddReminder -> {
                val saved = logsStore.addReminder(cmd.title, cmd.hour, cmd.minute, "MEDICINE")
                ReminderScheduler.schedule(appContext, saved)
                val h = if (cmd.hour == 0) 12 else if (cmd.hour > 12) cmd.hour - 12 else cmd.hour
                val ampm = if (cmd.hour >= 12) "PM" else "AM"
                logsStore.logActivity("Added reminder: ${cmd.title} ($h:${"%02d".format(cmd.minute)} $ampm)", "REMINDER")
                respond("ঠিক আছে! প্রতিদিন $h:${"%02d".format(cmd.minute)} $ampm-এ মনে করিয়ে দেব: ${cmd.title}।")
            }
            is OfflineCommand.InstantReply -> {
                logsStore.logActivity("Quick answer: ${rawText.take(40)}", "OFFLINE")
                respond(cmd.text)
            }
        }
    }

    /**
     * Safety net when an unusual Bengali/Banglish sentence slips past offline rules to AI:
     * AI replies with e.g. `ACTION:CALL|Maa`, `ACTION:WA_SEND|Rahul|hello`, `ACTION:YT_PLAY|music`,
     * and Bondhu executes it LOCALLY with mandatory Yes/No confirmation!
     */
    private fun tryHandleStructuredAiAction(aiText: String): Boolean {
        val line = aiText.lines().firstOrNull { it.trim().startsWith("ACTION:") }?.trim() ?: return false
        val body = line.removePrefix("ACTION:")
        val parts = body.split("|")
        return when (parts.getOrNull(0)?.uppercase()) {
            "CALL" -> {
                val target = parts.getOrNull(1)?.trim().orEmpty()
                if (target.isBlank()) return false
                executeOfflineCommand(OfflineCommand.CallContactByName(target), target)
                true
            }
            "CALL_FAMILY" -> {
                executeOfflineCommand(OfflineCommand.CallFamily, "call family")
                true
            }
            "CALL_NEXT" -> {
                executeOfflineCommand(OfflineCommand.CallNextFamily, "call next")
                true
            }
            "WA_SEND" -> {
                val target = parts.getOrNull(1)?.trim().orEmpty()
                val msg = parts.drop(2).joinToString("|").trim()
                if (target.isBlank() || msg.isBlank()) return false
                executeOfflineCommand(OfflineCommand.WhatsAppSend(target, msg), body)
                true
            }
            "WA_CALL" -> {
                val target = parts.getOrNull(1)?.trim().orEmpty()
                val isVideo = parts.getOrNull(2)?.equals("video", ignoreCase = true) == true
                if (target.isBlank()) return false
                executeOfflineCommand(OfflineCommand.WhatsAppCall(target, isVideo), body)
                true
            }
            "YT_PLAY" -> {
                val query = parts.drop(1).joinToString("|").trim().ifBlank { "music" }
                executeOfflineCommand(OfflineCommand.PlayYouTube(query), query)
                true
            }
            "VOLUME" -> {
                val dir = when (parts.getOrNull(1)?.trim()?.lowercase()) {
                    "up", "raise", "increase", "louder" -> AudioManager.ADJUST_RAISE
                    "down", "lower", "decrease", "quieter" -> AudioManager.ADJUST_LOWER
                    "mute", "silent" -> AudioManager.ADJUST_MUTE
                    "unmute", "on" -> AudioManager.ADJUST_UNMUTE
                    else -> return false
                }
                executeOfflineCommand(OfflineCommand.AdjustVolume(dir), body)
                true
            }
            "READ_MESSAGES" -> {
                executeOfflineCommand(OfflineCommand.ReadMessages, "read messages")
                true
            }
            "FILL_OTP" -> {
                executeOfflineCommand(OfflineCommand.FillOtp, "fill otp")
                true
            }
            "LIST_REMINDERS" -> {
                executeOfflineCommand(OfflineCommand.ListReminders, "reminders")
                true
            }
            "OPEN_LEARNING" -> {
                executeOfflineCommand(OfflineCommand.OpenLearning, "learn")
                true
            }
            "STOP" -> {
                executeOfflineCommand(OfflineCommand.StopSpeakingOrCancel, "stop")
                true
            }
            "OPEN_APP" -> {
                val app = parts.getOrNull(1)?.trim().orEmpty()
                val low = app.lowercase()
                if (low.isBlank()) return false
                when {
                    low == "phone" || low == "dialer" -> executeOfflineCommand(OfflineCommand.OpenPhoneApp, low)
                    low == "whatsapp" -> executeOfflineCommand(OfflineCommand.OpenApp("com.whatsapp", "WhatsApp"), low)
                    low == "youtube" -> executeOfflineCommand(OfflineCommand.OpenApp("com.google.android.youtube", "YouTube"), low)
                    low == "camera" -> executeOfflineCommand(OfflineCommand.OpenCamera, low)
                    low == "photo" || low == "photos" || low == "gallery" -> executeOfflineCommand(OfflineCommand.OpenGallery, low)
                    low == "wifi" || low == "wi-fi" -> executeOfflineCommand(OfflineCommand.OpenWifi, low)
                    low == "display" || low.contains("text size") || low.contains("font size") -> executeOfflineCommand(OfflineCommand.OpenDisplayTextSize, low)
                    low == "settings" || low == "setting" -> executeOfflineCommand(OfflineCommand.OpenSettings, low)
                    else -> executeOfflineCommand(OfflineCommand.OpenAnyApp(app), app)
                }
                true
            }
            else -> false
        }
    }

    private fun respond(text: String, openFollowUp: Boolean = false) {
        expectFollowUpAfterSpeak = openFollowUp
        _ui.update {
            it.copy(
                state = BondhuState.SPEAKING,
                replyText = text,
                countdownProgress = 0f,
                countdownSecondsLeft = 0
            )
        }
        speaker.speak(text)
    }

    fun shutdown() {
        whisperListener.cancel()
        listener.destroy()
        speaker.shutdown()
    }
}

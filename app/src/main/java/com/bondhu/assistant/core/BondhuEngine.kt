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
import com.bondhu.assistant.actions.LocalBnTranslator
import com.bondhu.assistant.actions.OfflineCommand
import com.bondhu.assistant.actions.OfflineIntentMatcher
import com.bondhu.assistant.actions.PaymentGateDecision
import com.bondhu.assistant.actions.PhoneActions
import com.bondhu.assistant.actions.PlannedCardFieldFill
import com.bondhu.assistant.actions.PlannedFieldFill
import com.bondhu.assistant.actions.SafeCardPaymentEngine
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
    val bnTranslator = LocalBnTranslator()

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
    private var pendingSearchPlan: SmartSearchPlan? = null
    private var pendingCardFillPlan: List<PlannedCardFieldFill> = emptyList()
    private var pendingCardPayPkg: String = ""
    private var pendingCardPayAmount: Int? = null
    private var pendingCashAppName: String = ""

    // v3.1: Thread-safe Vision Agent memory + Cross-Turn ConversationMemory + Persistent Card Guard + Tap Debounce
    val conversationMemory = ConversationMemory()
    private var autopilotGoal: String = ""
    private var autopilotChecklist: String = ""
    private var autopilotLastAskedQuestion: String = ""
    private var autopilotLastUserReply: String = ""
    private var autopilotAddApproved: Boolean = false
    private val autopilotHistory = CopyOnWriteArrayList<String>()
    private val autopilotNotebook = CopyOnWriteArrayList<String>()
    private var autopilotWaitingForAnswer: Boolean = false
    private var autopilotJob: Job? = null
    private var lastStartTalkMs: Long = 0L
    private val maxAutopilotSteps = 45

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
                        // 750ms breather prevents Android ERROR_RECOGNIZER_BUSY right after TTS!
                        mainHandler.postDelayed({ startTalking(isFollowUp = true, preferBengali = true) }, 750L)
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
                    listener.startListening(if (_ui.value.pendingConfirmation != null) "bn-IN" else null)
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
                append("Pepper Barbecue Chicken, cake, flavour, cart, remove, recharge, value for money, plan, 349.")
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
        autopilotJob?.cancel()
        autopilotJob = null
        autopilotGoal = ""
        autopilotChecklist = ""
        autopilotLastAskedQuestion = ""
        autopilotLastUserReply = ""
        autopilotAddApproved = false
        autopilotHistory.clear()
        autopilotNotebook.clear()
        autopilotWaitingForAnswer = false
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

    fun triggerFillOtp() {
        val otp = MessageInbox.getFreshOtpOrNull()
        if (otp == null) {
            respond("এই ফোনে গত ২ মিনিটে কোনো নতুন OTP আসেনি। হয়তো কার্ডটি অন্য ফোন নম্বরে যুক্ত আছে।")
            return
        }
        askConfirm(
            prompt = "${otp.sender} থেকে একটি OTP পেয়েছি। বসিয়ে Submit করব? Yes বা No বলুন।",
            action = "SUBMIT_OTP",
            label = "Fill & Submit OTP"
        )
    }

    fun queueWhatsAppReply(senderName: String, replyText: String) {
        val contact = ContactsHelper.findByName(appContext, senderName, prefs, vaultStore)
        val phone = contact?.phoneNumber.orEmpty()
        askConfirm(
            prompt = "$senderName-কে WhatsApp-এ লিখব: \"$replyText\"। পাঠাব? Yes বা No বলুন।",
            action = "WA_SEND:$senderName|$phone|$replyText",
            label = "Send to $senderName"
        )
    }

    fun readUnreadMessagesAloud() {
        val safeUnread = MessageInbox.unreadSafeMessages()
        val sensitiveCount = MessageInbox.messages.value.count { !it.isRead && it.isSensitiveOtpOrBank }
        if (safeUnread.isEmpty() && sensitiveCount == 0) {
            respond("কোনো নতুন মেসেজ নেই। (No new messages.)")
            return
        }
        val parts = mutableListOf<String>()
        safeUnread.take(3).forEach { msg ->
            if (msg.scamLevel == ScamLevel.SCAM.name) {
                parts.add("WARNING: Scam message detected from ${msg.sender} (${msg.scamReason}). Link hidden for your safety — do NOT click or share OTP")
            } else {
                parts.add("${msg.sender} sent a ${msg.appName} message: ${msg.text.take(160)}")
            }
            MessageInbox.markRead(msg.id)
        }
        if (sensitiveCount > 0) {
            parts.add("$sensitiveCount OTP or bank message was kept private and not read aloud.")
        }
        logsStore.logActivity("Read ${safeUnread.size.coerceAtMost(3)} message(s) aloud", "OFFLINE")
        respond(parts.joinToString(". "))
    }

    fun readSingleMessage(sender: String, appName: String, text: String, isSensitive: Boolean, id: String) {
        val item = MessageInbox.messages.value.firstOrNull { it.id == id }
        MessageInbox.markRead(id)
        when {
            isSensitive -> respond("এই মেসেজে OTP বা ব্যাংকের তথ্য আছে — নিরাপত্তার জন্য জোরে পড়ছি না।")
            item?.scamLevel == ScamLevel.SCAM.name -> respond("সাবধান! $sender থেকে আসা এই মেসেজটি স্ক্যাম (${item.scamReason})। নিরাপত্তার জন্য লিংকটি পড়ছি না — ক্লিক করবেন না বা OTP দেবেন না।")
            else -> respond("$sender sent a $appName message: ${text.take(220)}")
        }
    }

    fun simulateTestMessages() {
        MessageInbox.addIncoming(
            appName = "SMS",
            packageName = "com.bondhu.test",
            sender = "Didi (Test)",
            text = "I will reach home by 7 PM today.",
            notificationKey = "test_safe_${System.currentTimeMillis()}",
            replyHandle = null
        )
        MessageInbox.addIncoming(
            appName = "SMS",
            packageName = "com.bondhu.test",
            sender = "BANK-TEST",
            text = "Your OTP for login is 482910. Do not share.",
            notificationKey = "test_otp_${System.currentTimeMillis()}",
            replyHandle = null
        )
        MessageInbox.addIncoming(
            appName = "SMS",
            packageName = "com.bondhu.test",
            sender = "VK-PWRBIL (Test)",
            text = "URGENT: Your electricity will be disconnected tonight. Update KYC now: http://bit.ly/pay-now-kyc",
            notificationKey = "test_scam_${System.currentTimeMillis()}",
            replyHandle = null
        )
    }

    /** Phase 3: Checks any SMS/WhatsApp/link offline first, then verifies via sanitized Free AI! */
    fun checkScamWithAi(
        rawText: String,
        messageId: String? = null,
        onResult: (ScamCheckResult) -> Unit
    ) {
        val offline = ScamShield.analyzeOffline(rawText)
        onResult(offline)
        scope.launch {
            val sanitized = PrivacyGatekeeper.sanitizeForCloud(
                rawText = rawText,
                vaultEntries = vaultStore.loadEntries(),
                emergencyPhone = prefs.emergencyContactPhone
            )
            val prompt = ScamShield.buildAiVerificationPrompt(sanitized.sanitizedText)
            val aiRes = aiRouter.ask(userPrompt = prompt, conversationContext = "")
            val finalResult = if (aiRes.success) {
                ScamShield.parseAiVerdict(aiRes.text, offline)
            } else {
                offline
            }
            if (messageId != null) {
                MessageInbox.updateScamResult(
                    id = messageId,
                    level = finalResult.level,
                    reason = finalResult.reasons.firstOrNull().orEmpty()
                )
            }
            logsStore.logActivity(
                "Scam check: ${finalResult.level.name} (${if (finalResult.checkedByAi) "AI" else "Offline"})",
                "PRIVACY"
            )
            if (finalResult.level == ScamLevel.SCAM) {
                FamilyAlertHelper.postLocalAlert(
                    appContext,
                    "⚠ Bondhu Scam Check: SCAM",
                    finalResult.advice
                )
            }
            onResult(finalResult)
        }
    }

    /**
     * v2.0.0 Multimodal Vision Agent Loop (modeled on Open-AutoGLM-Android + Mobile-Agent-v2 + Set-of-Mark!):
     * 1. Takes silent live screenshot (hide Bondhu overlay first, hard-blocked on bank/UPI/password apps!)
     * 2. Paints Smart Labeled Placeholder Badges over secrets + Set-of-Mark numbered boxes [1][2][3]...
     * 3. Sends ONE compact ~40 KB JPEG + Planner checklist to FREE Gemini Flash Vision (rotates ALL keys!)
     * 4. Reflects BEFORE vs AFTER every step, handles popups, verifies exact models/numbers/₹ totals
     * 5. Pauses & auto-opens mic on ASK_USER or before ANY risky Order/Pay/Book/Delete button!
     */
    private fun startAutopilotLoop(goal: String, resume: Boolean) {
        autopilotJob?.cancel()
        activeTaskJob?.cancel()
        if (!resume) {
            autopilotGoal = goal
            autopilotChecklist = "[ ] Start goal: $goal"
            autopilotLastAskedQuestion = ""
            autopilotLastUserReply = ""
            autopilotHistory.clear()
            autopilotNotebook.clear()
        }
        autopilotWaitingForAnswer = false
        logsStore.logActivity("Vision Agent ${if (resume) "resumed" else "started"}: ${goal.take(80)}", "VISION")

        autopilotJob = scope.launch {
            val sysPrompt = VisionAgentProtocol.buildVisionSystemPrompt()
            var lastFingerprint = ""
            var stuckCount = 0
            var parseRetries = 0
            var justWaited = false
            var lastActionDesc = if (resume && autopilotLastUserReply.isNotBlank()) {
                "RESUMED AFTER USER REPLY -> Bondhu previously asked: \"${autopilotLastAskedQuestion.take(160)}\" | User answered: \"${autopilotLastUserReply.take(120)}\" (DO NOT repeat that question — ACT on the user's answer NOW!)"
            } else {
                "None (first step)"
            }

            for (stepNum in 1..maxAutopilotSteps) {
                val svc = BondhuAccessibilityService.instance
                if (svc == null) {
                    respond("অ্যাপে কাজ করতে Family Setup → Auto-Tap Helper চালু করুন।")
                    return@launch
                }

                _ui.update {
                    it.copy(
                        state = BondhuState.WORKING,
                        replyText = "Step $stepNum: দেখছি ও ভাবছি…",
                        activeTaskSummary = goal.take(65)
                    )
                }

                // Step A: Privacy gate check FIRST (never even photograph banking/UPI/password apps!)
                val activePkg = svc.getActiveAppPackage()
                if (com.bondhu.assistant.privacy.PrivacyGatekeeper.isBlockedPackage(activePkg)) {
                    logsStore.logActivity("Vision Agent stopped on banking/UPI app: $activePkg", "PRIVACY")
                    autopilotGoal = ""
                    autopilotChecklist = ""
                    autopilotHistory.clear()
                    respond("ব্যাংক বা UPI অ্যাপ আমার নিরাপত্তার সীমার বাইরে — আমি থেমে গেছি। দয়া করে নিজে কাজ করুন।")
                    return@launch
                }

                // Step B: Capture real Set-of-Mark + Privacy-Badged JPEG (~40 KB, overlay hidden!)
                val visionFrame = svc.captureVisionFrame(
                    vaultEntries = vaultStore.loadEntries(),
                    cards = vaultStore.loadCards()
                )
                val richSnap = if (visionFrame == null) svc.captureRichScreenMap() else null
                if (richSnap != null && richSnap.isBlocked) {
                    logsStore.logActivity("Vision Agent shielded payment/PIN screen: ${richSnap.packageName}", "PRIVACY")
                    autopilotGoal = ""
                    autopilotChecklist = ""
                    respond("এটি ব্যাংক/PIN বা পেমেন্ট স্ক্রিন — নিরাপত্তার জন্য থেমে গেছি।")
                    return@launch
                }

                val curPkg = visionFrame?.packageName?.ifBlank { activePkg } ?: activePkg
                val legendText = visionFrame?.marksLegend ?: richSnap?.compactText.orEmpty()
                val fp = AutopilotParser.screenFingerprint(curPkg, legendText)
                // Do NOT penalize stuckCount right after an intentional WAIT step!
                if (!justWaited) {
                    if (fp == lastFingerprint && stepNum > 1) stuckCount++ else stuckCount = 0
                }
                justWaited = false
                lastFingerprint = fp

                if (stuckCount >= 3) {
                    autopilotWaitingForAnswer = true
                    _ui.update { it.copy(activeTaskSummary = "") }
                    val appShort = curPkg.substringAfterLast('.').ifBlank { "the screen" }
                    logsStore.logActivity("Vision Agent stuck after 3 tries on $curPkg", "VISION")
                    respond("'$appShort'-এর একই স্ক্রিনে ৩ বার চেষ্টা করেছি কিন্তু পেজটি বদলায়নি। অন্যভাবে বা অন্য অ্যাপে চেষ্টা করব?", openFollowUp = true)
                    return@launch
                }

                val stuckNote = if (stuckCount >= 2) {
                    "\nWARNING: Screen did NOT change after last 2 actions! Do NOT repeat that step — try a different mark, TAP_XY, category, BACK, SCROLL, or ASK_USER!\n"
                } else ""

                // v2.2.0: Local SIM carrier + ALL installed non-banking apps + masked ID match check (zero secrets!)
                val envSnapshot = PhoneEnvironmentInspector.inspect(appContext)
                val savedBills = vaultStore.loadHouseholdBills()
                val envContext = PhoneEnvironmentInspector.buildPromptContext(envSnapshot, savedBills)
                val idCheckNote = PhoneEnvironmentInspector.buildLocalIdMatchReport(
                    screenText = legendText,
                    bills = savedBills,
                    vaultEntries = vaultStore.loadEntries()
                )

                val memBlock = conversationMemory.buildContextBlock()
                val stateText = buildString {
                    append("USER_GOAL: $autopilotGoal\n")
                    append("USER_LANGUAGE_PREF: ${prefs.languagePref.id}\n")
                    append("CURRENT_APP: $curPkg\n")
                    append("PHONE_ENV:\n$envContext\n")
                    if (idCheckNote.isNotBlank()) append("LOCAL_ID_MATCH: $idCheckNote\n")
                    if (memBlock.isNotBlank()) append("$memBlock\n")
                    append("PREVIOUS_PLAN: $autopilotChecklist\n")
                    if (autopilotNotebook.isNotEmpty()) {
                        append("NOTEBOOK (saved candidates across scrolls & apps — compare ALL before answering!):\n")
                        append(autopilotNotebook.takeLast(18).joinToString("\n") { "- $it" })
                        append("\n")
                    }
                    append("LAST_ACTION: $lastActionDesc\n")
                    if (autopilotHistory.isNotEmpty()) {
                        append("RECENT_STEPS:\n${autopilotHistory.takeLast(10).joinToString("\n")}\n")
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
                    autopilotGoal = ""
                    logsStore.logActivity("Vision Agent AI error step $stepNum: ${aiRes.providerUsed}", "ERROR")
                    respond(aiRes.text)
                    return@launch
                }

                val decision = VisionAgentProtocol.parseDecision(aiRes.text)
                if (decision.checklist.isNotBlank()) autopilotChecklist = decision.checklist
                if (decision.note.isNotBlank() && autopilotNotebook.none { it.equals(decision.note, ignoreCase = true) }) {
                    autopilotNotebook.add(decision.note)
                    conversationMemory.recordCandidate(decision.note)
                    if (autopilotNotebook.size > 18) autopilotNotebook.removeAt(0)
                    logsStore.logActivity("Saved note #$stepNum: ${decision.note.take(80)}", "COMPARE")
                }
                if (decision.reflection.isNotBlank()) {
                    logsStore.logActivity("Reflect #$stepNum: ${decision.reflection.take(80)}", "VISION")
                }

                when (val act = decision.action) {
                    is VisionAction.OpenApp -> {
                        if (VisionAgentProtocol.isBankOrUpiRequest("open ${act.appName}")) {
                            respond("ব্যাংক বা UPI অ্যাপ আমার নিরাপত্তার সীমার বাইরে।")
                            return@launch
                        }
                        val msg = PhoneActions.openAnyInstalledApp(appContext, act.appName)
                        lastActionDesc = "OPEN_APP ${act.appName} -> $msg"
                        autopilotHistory.add("S$stepNum [$curPkg]: $lastActionDesc")
                        logsStore.logActivity("S$stepNum: OPEN_APP ${act.appName}", "VISION")
                        _ui.update { it.copy(state = BondhuState.WORKING, replyText = msg) }
                        AutopilotTiming.pauseSafely(2100L)
                    }
                    is VisionAction.TapMark -> {
                        val el = svc.getElementByIndex(act.mark)
                        val label = el?.label.orEmpty().ifBlank { act.reason }
                        if (VisionAgentProtocol.isAddToCartAction(label, act.reason) && !autopilotAddApproved) {
                            autopilotLastAskedQuestion = "Should I add '${label.take(45)}' to your cart? Yes or No."
                            autopilotWaitingForAnswer = true
                            _ui.update { it.copy(activeTaskSummary = "") }
                            logsStore.logActivity("S$stepNum: Asked before Add '${label.take(35)}'", "SAFETY")
                            respond(
                                if (prefs.languagePref == LanguagePref.ENGLISH_ONLY) {
                                    "Should I add '${label.take(45)}' to your cart? Yes or No."
                                } else {
                                    "'${label.take(45)}' কার্টে যোগ করব? Yes বা No বলুন।"
                                },
                                openFollowUp = true
                            )
                            return@launch
                        }
                        if (VisionAgentProtocol.isAddToCartAction(label, act.reason)) {
                            autopilotAddApproved = false // consume one-time approval immediately
                        }
                        if (VisionAgentProtocol.isRiskyLabel(label) || VisionAgentProtocol.isRiskyLabel(act.reason)) {
                            autopilotWaitingForAnswer = true
                            _ui.update { it.copy(activeTaskSummary = "") }
                            logsStore.logActivity("S$stepNum: Paused before risky '${label.take(40)}'", "SAFETY")
                            respond("পরের বাটনটি হলো '${label.take(45)}' — আমি কি এগিয়ে যাব? Yes বা No বলুন।", openFollowUp = true)
                            return@launch
                        }
                        _ui.update { it.copy(state = BondhuState.IDLE) }
                        AutopilotTiming.pauseSafely(180L)
                        val (ok, tapped) = svc.tapElementByIndex(act.mark)
                        lastActionDesc = "TAP_MARK #${act.mark} \"${tapped.take(35)}\" (${if (ok) "OK" else "FAILED"})"
                        autopilotHistory.add("S$stepNum [$curPkg]: $lastActionDesc")
                        logsStore.logActivity("S$stepNum [$curPkg]: $lastActionDesc", "VISION")
                        AutopilotTiming.pauseSafely(1500L)
                    }
                    is VisionAction.TapXY -> {
                        if (VisionAgentProtocol.isRiskyLabel(act.reason)) {
                            autopilotWaitingForAnswer = true
                            _ui.update { it.copy(activeTaskSummary = "") }
                            respond("পরের কাজটি হলো '${act.reason}' — আমি কি এগিয়ে যাব? Yes বা No বলুন।", openFollowUp = true)
                            return@launch
                        }
                        _ui.update { it.copy(state = BondhuState.IDLE) }
                        AutopilotTiming.pauseSafely(180L)
                        val ok = svc.tapNormalized(act.normX, act.normY)
                        lastActionDesc = "TAP_XY (${act.normX},${act.normY}) \"${act.reason}\" (${if (ok) "OK" else "FAILED"})"
                        autopilotHistory.add("S$stepNum [$curPkg]: $lastActionDesc")
                        logsStore.logActivity("S$stepNum [$curPkg]: $lastActionDesc", "VISION")
                        AutopilotTiming.pauseSafely(1500L)
                    }
                    is VisionAction.TypeMark -> {
                        _ui.update { it.copy(state = BondhuState.IDLE) }
                        AutopilotTiming.pauseSafely(180L)
                        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val byIdx = if (act.mark > 0) svc.smartTypeAndSubmit(act.mark, act.text, act.submit) else false
                            if (byIdx) true else svc.typeIntoBestOpenInput(act.text, act.submit)
                        }
                        lastActionDesc = "TYPE \"${act.text}\" submit=${act.submit} (${if (ok) "OK" else "FAILED — try category or scroll!"})"
                        autopilotHistory.add("S$stepNum [$curPkg]: $lastActionDesc")
                        logsStore.logActivity("S$stepNum [$curPkg]: $lastActionDesc", "VISION")
                        AutopilotTiming.pauseSafely(if (ok) 1900L else 950L)
                    }
                    is VisionAction.Scroll -> {
                        _ui.update { it.copy(state = BondhuState.IDLE) }
                        AutopilotTiming.pauseSafely(180L)
                        val ok = svc.scrollCurrentScreen(act.direction)
                        lastActionDesc = "SCROLL ${act.direction} (${if (ok) "OK" else "FAILED"})"
                        autopilotHistory.add("S$stepNum [$curPkg]: $lastActionDesc")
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
                            autopilotWaitingForAnswer = true
                            _ui.update { it.copy(activeTaskSummary = "") }
                            respond("AI থেকে অসম্পূর্ণ উত্তর এসেছে — আবার চেষ্টা করব?", openFollowUp = true)
                            return@launch
                        }
                        lastActionDesc = "PREVIOUS_OUTPUT_WAS_INVALID (\"${act.rawPreview}\"). Output ALL 4 lines ending with a valid ACTION: command!"
                        AutopilotTiming.pauseSafely(350L)
                    }
                    VisionAction.Back -> {
                        svc.goBack()
                        lastActionDesc = "BACK"
                        autopilotHistory.add("S$stepNum [$curPkg]: BACK")
                        logsStore.logActivity("S$stepNum [$curPkg]: BACK", "VISION")
                        AutopilotTiming.pauseSafely(1150L)
                    }
                    VisionAction.Home -> {
                        svc.goHome()
                        lastActionDesc = "HOME"
                        autopilotHistory.add("S$stepNum [$curPkg]: HOME")
                        logsStore.logActivity("S$stepNum [$curPkg]: HOME", "VISION")
                        AutopilotTiming.pauseSafely(1150L)
                    }
                    is VisionAction.AskUser -> {
                        val isResumedFirstStep = autopilotLastAskedQuestion.isNotBlank() &&
                            autopilotLastUserReply.isNotBlank() &&
                            stepNum == 1 &&
                            resume
                        if (isResumedFirstStep && VisionAgentProtocol.isLikelyRepeatedQuestion(autopilotLastAskedQuestion, act.question)) {
                            // Anti-loop safety net (100% generic!): nudge AI once to ACT instead of re-asking the same question!
                            lastActionDesc = "BLOCKED_REPEAT_QUESTION: User already replied \"${autopilotLastUserReply.take(80)}\" to \"${autopilotLastAskedQuestion.take(80)}\". You MUST perform a concrete TAP_MARK, SCROLL, or OPEN_APP NOW — do NOT call ASK_USER with the same option again!"
                            autopilotHistory.add("System: Blocked repeated ASK_USER after user replied \"$autopilotLastUserReply\"")
                            autopilotLastUserReply = ""
                            AutopilotTiming.pauseSafely(250L)
                            continue
                        }
                        autopilotLastAskedQuestion = act.question
                        autopilotLastUserReply = ""
                        autopilotHistory.add("Bondhu asked user: \"${act.question.take(140)}\"")
                        conversationMemory.recordAssistant(act.question, curPkg.substringAfterLast('.'))
                        autopilotWaitingForAnswer = true
                        _ui.update { it.copy(activeTaskSummary = "") }
                        logsStore.logActivity("S$stepNum ASK_USER: ${act.question.take(70)}", "VISION")
                        respond(act.question, openFollowUp = true)
                        return@launch
                    }
                    is VisionAction.Done -> {
                        conversationMemory.recordAssistant(act.summary, curPkg.substringAfterLast('.'))
                        autopilotGoal = ""
                        autopilotChecklist = ""
                        autopilotLastAskedQuestion = ""
                        autopilotLastUserReply = ""
                        autopilotAddApproved = false
                        autopilotHistory.clear()
                        autopilotNotebook.clear()
                        autopilotWaitingForAnswer = false
                        _ui.update { it.copy(activeTaskSummary = "") }
                        logsStore.logActivity("Vision DONE: ${act.summary.take(70)}", "VISION")
                        respond(act.summary, openFollowUp = false)
                        return@launch
                    }
                    is VisionAction.RefuseBoundary -> {
                        autopilotGoal = ""
                        autopilotChecklist = ""
                        autopilotNotebook.clear()
                        autopilotWaitingForAnswer = false
                        _ui.update { it.copy(activeTaskSummary = "") }
                        logsStore.logActivity("Vision REFUSED boundary: ${act.reason.take(60)}", "PRIVACY")
                        respond("ব্যাংক বা UPI অ্যাপ আমার নিরাপত্তার সীমার বাইরে — দয়া করে নিজে কাজটি করুন।", openFollowUp = false)
                        return@launch
                    }
                }
            }

            autopilotWaitingForAnswer = true
            _ui.update { it.copy(activeTaskSummary = "") }
            respond("অনেকগুলো ধাপ হয়ে গেছে — আমি কি চালিয়ে যাব? Yes বা No বলুন।", openFollowUp = true)
        }
    }

    /** Phase 4: Opens the chosen app visibly on screen and hands off to Autopilot (or simple search)! */
    private fun launchVisibleInAppSearch(plan: SmartSearchPlan) {
        if (BondhuAccessibilityService.isEnabled(appContext) && !prefs.offlineOnlyMode) {
            val extra = buildString {
                if (plan.wantsCheapest) append(" cheapest lowest price")
                if (plan.minRating != null) append(" rated ${plan.minRating}+")
            }
            startAutopilotLoop("Open ${plan.appName} and search ${plan.searchText}$extra", resume = false)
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

    /** Phase 4: Lists ALL available payment options (Wallet / Card / Cash) + verifies delivery address! */
    private fun handleListPaymentOptions() {
        val svc = BondhuAccessibilityService.instance
        if (svc == null) {
            respond("পেমেন্ট অপশন দেখতে Family Setup → Auto-Tap Helper চালু করুন।")
            return
        }
        val local = svc.captureLocalOnlyScreenElements()
        if (local == null) {
            respond("এই পেমেন্ট স্ক্রিনটি নিরাপত্তা কারণে লক করা আছে।")
            return
        }
        val (pkg, els) = local
        val report = CheckoutFeeInspector.inspect(els.joinToString("\n") { it.label })
        val trust = AppLegitimacyChecker.evaluate(appContext, pkg)
        if (report.isP2PTransferScreen) {
            logsStore.logActivity("Blocked P2P transfer screen on ${trust.appLabel}", "PRIVACY")
            respond("নিরাপত্তার জন্য অন্য কাউকে সরাসরি টাকা পাঠানো (Send Money / P2P) আমি করি না। শুধু ভেরিফায়েড বিল বা অর্ডার পেমেন্টে সাহায্য করি।")
            return
        }
        val trustNote = if (!trust.isTrusted) " (সতর্কতা: এই অ্যাপটি Play Store থেকে ইনস্টল করা নয়!) " else ""
        respond(trustNote + report.buildOptionsPrompt(trust.appLabel), openFollowUp = true)
    }

    /** Phase 4: Checks checkout fees 100% locally before choosing Cash vs Card! */
    private fun handleCheckCheckoutFees() {
        val svc = BondhuAccessibilityService.instance
        if (svc == null) {
            respond("চেকআউট ফি দেখতে Family Setup → Auto-Tap Helper চালু করুন।")
            return
        }
        val local = svc.captureLocalOnlyScreenElements()
        if (local == null) {
            respond("এই পেমেন্ট স্ক্রিনটি নিরাপত্তা কারণে লক করা আছে।")
            return
        }
        val (pkg, els) = local
        val report = CheckoutFeeInspector.inspect(els.joinToString("\n") { it.label })
        val trust = AppLegitimacyChecker.evaluate(appContext, pkg)
        if (report.hasExtraCashFee) {
            respond(report.buildWarningMessage(trust.appLabel), openFollowUp = true)
        } else {
            respond(report.buildOptionsPrompt(trust.appLabel), openFollowUp = true)
        }
    }

    private fun handlePayWithCash(allowExtraFee: Boolean) {
        val svc = BondhuAccessibilityService.instance
        if (svc == null) {
            respond("Cash বেছে নিতে Family Setup → Auto-Tap Helper চালু করুন।")
            return
        }
        val local = svc.captureLocalOnlyScreenElements()
        if (local == null) {
            respond("এই স্ক্রিনটি পড়তে পারছি না — দয়া করে নিজে Cash বেছে নিন।")
            return
        }
        val (pkg, els) = local
        val report = CheckoutFeeInspector.inspect(els.joinToString("\n") { it.label })
        val trust = AppLegitimacyChecker.evaluate(appContext, pkg)
        pendingCashAppName = trust.appLabel
        if (report.hasExtraCashFee && !allowExtraFee) {
            // MANDATORY Phase 4 fee warning BEFORE picking Cash — user can still reply "Cash is okay"!
            respond(report.buildWarningMessage(trust.appLabel), openFollowUp = true)
            return
        }
        val addrNote = report.deliveryAddressHint?.let { " ডেলিভারি ঠিকানা: '$it'।" }.orEmpty()
        val feeNote = if (report.hasExtraCashFee && allowExtraFee) {
            " (অতিরিক্ত ${report.codExtraFeeRs?.let { "₹$it" } ?: "ফি"} সহ)"
        } else ""
        val totalStr = report.totalAmountRs?.let { " (₹$it)" }.orEmpty()
        askConfirm(
            prompt = "${trust.appLabel}-এ Cash on Delivery$totalStr$feeNote বেছে নেব?$addrNote Yes বা No বলুন।",
            action = "CASH_SELECT_CONFIRMED",
            label = "Choose Cash"
        )
    }

    private fun handlePayWithCard(cardHint: String, userOverrodeWarning: Boolean) {
        val svc = BondhuAccessibilityService.instance
        if (svc == null) {
            respond("কার্ড বসানোর জন্য Family Setup → Auto-Tap Helper চালু করুন।")
            return
        }
        val cards = vaultStore.loadCards()
        val chosen = SafeCardPaymentEngine.pickCard(cards, cardHint)
        if (chosen == null) {
            respond("Family Setup → Vault-এ আগে একটি Debit বা Credit কার্ড সেভ করে দিন।")
            return
        }
        val local = svc.captureLocalOnlyScreenElements()
        if (local == null) {
            respond("ব্যাংক বা লক করা পেমেন্ট স্ক্রিনটি অটো-ফিল করা যায় না — দয়া করে নিজে লিখুন বা ফ্যামিলিকে ডাকুন।")
            return
        }
        val (pkg, els) = local
        val report = CheckoutFeeInspector.inspect(els.joinToString("\n") { it.label })
        val trust = AppLegitimacyChecker.evaluate(appContext, pkg)
        val decision = SafeCardPaymentEngine.evaluateGate(
            trust = trust,
            amountRs = report.totalAmountRs,
            maxLimitRs = prefs.maxPaymentLimitRs,
            isP2PTransfer = report.isP2PTransferScreen,
            userOverrodeWarning = userOverrodeWarning
        )
        when (decision) {
            is PaymentGateDecision.HardBlocked -> {
                logsStore.logActivity("Blocked payment on ${trust.appLabel}: ${decision.reason.take(60)}", "PRIVACY")
                FamilyAlertHelper.postLocalAlert(appContext, "Bondhu Payment Stopped", decision.reason)
                respond(decision.reason)
                return
            }
            is PaymentGateDecision.NeedsWarningOverride -> {
                logsStore.logActivity("Unknown-source warning on ${trust.appLabel} (${trust.installerSource})", "PRIVACY")
                askConfirm(
                    prompt = decision.warning,
                    action = "OVERRIDE_CARD_PAY:$cardHint",
                    label = "Confirm Payment"
                )
                return
            }
            PaymentGateDecision.Allowed -> { /* proceed safely below */ }
        }
        val plan = SafeCardPaymentEngine.planCardFill(els, chosen)
        if (plan.isEmpty()) {
            respond("এই স্ক্রিনে কার্ড নম্বর/CVV ঘরগুলো দেখতে পাচ্ছি না। কার্ড অপশনটি খুললে আবার বলুন 'Pay with card'।")
            return
        }
        pendingCardFillPlan = plan
        pendingCardPayPkg = pkg
        pendingCardPayAmount = report.totalAmountRs
        val amtText = report.totalAmountRs?.let { " ₹$it দিতে" } ?: ""
        val addrNote = report.deliveryAddressHint?.let { " ডেলিভারি ঠিকানা: '$it'।" }.orEmpty()
        val masked = SafeCardPaymentEngine.maskedCardSummary(chosen)
        askConfirm(
            prompt = "${trust.appLabel}-এ$amtText $masked কার্ডের তথ্য অফলাইনে বসাব?$addrNote (কোনো তথ্য AI-তে যাবে না, OTP এলে আগে জিজ্ঞেস করব!) Yes বা No বলুন।",
            action = "CARD_FILL_CONFIRMED",
            label = "Fill $masked"
        )
    }

    private fun handleBillOrServiceShortcut(category: String) {
        val env = PhoneEnvironmentInspector.inspect(appContext)
        if (category == "INCOME_TAX") {
            val bill = vaultStore.loadHouseholdBills().firstOrNull { it.category == com.bondhu.assistant.model.BillCategory.INCOME_TAX }
            val dueText = if (bill?.dueMonth != null && bill.dueDay != null) {
                "Reminder set for ${bill.dueDay}/${bill.dueMonth} every year."
            } else {
                "You can set the yearly Income Tax reminder inside Family Setup → Bills."
            }
            respond("Income Tax is a yearly reminder (incometax.gov.in). $dueText")
            return
        }
        if (category == "CREDIT_CARD_BILL") {
            val bbpsHub = env.bestBbpsBillHub
            if (bbpsHub != null) {
                logsStore.logActivity("Opened BBPS hub ${bbpsHub.second} for Credit Card Bill", "PAYMENT")
                respond(PhoneActions.openAppByPackage(appContext, bbpsHub.first, bbpsHub.second) + " Go to Bill Pay (BBPS) → Credit Card Bill to pay with Debit Card + OTP (or use your card issuer's official portal).")
            } else {
                respond("For Credit Card bills, use your card issuer's official Quick-Pay / BillDesk portal or BBPS inside MyJio/Airtel Thanks (RuPay/Debit Card + OTP). For bank apps, say 'Banking mode' first.")
            }
            return
        }
        if (category == "RECHARGE" && env.bestRechargeApp != null) {
            val (pkg, label) = env.bestRechargeApp
            logsStore.logActivity("Opened SIM-matched recharge app: $label (${env.simCarrier})", "PAYMENT")
            respond(PhoneActions.openAppByPackage(appContext, pkg, label) + " (Detected SIM: ${env.simCarrier}.) Check your active plan, pick your recharge plan, and say 'Check fees' or 'Pay with card' at checkout.")
            return
        }
        val candidates = OfficialSourceWhitelist.CATEGORY_APP_CANDIDATES[category].orEmpty()
        val installed = candidates.firstOrNull { (pkg, _) ->
            appContext.packageManager.getLaunchIntentForPackage(pkg) != null
        } ?: env.bestBbpsBillHub
        if (installed != null) {
            logsStore.logActivity("Opened official $category app: ${installed.second}", "PAYMENT")
            respond(PhoneActions.openAppByPackage(appContext, installed.first, installed.second) + " When you reach the payment page, say 'Check fees' or 'Pay with card'.")
        } else {
            val suggestions = candidates.joinToString(" / ") { it.second }.ifBlank { "MyJio / official provider app" }
            respond("Could not find an official app for $category. Please install $suggestions (for safety I never use unknown payment links).")
        }
    }

    /** Phase 3: Safely matches editable form fields on ANY allowed app against the offline Vault. */
    fun triggerFillForm() {
        val svc = BondhuAccessibilityService.instance
        if (svc == null) {
            respond("ফর্ম পূরণ করতে Family Setup → Auto-Tap Helper চালু করুন।")
            return
        }
        val snap = svc.captureScreenMap()
        if (snap == null || snap.elements.isEmpty()) {
            respond("এই স্ক্রিনে কোনো ফর্ম খুঁজে পাইনি।")
            return
        }
        if (snap.isBlocked) {
            logsStore.logActivity("Blocked form-fill on payment/banking screen: ${snap.packageName}", "PRIVACY")
            respond("এটি ব্যাংক বা পেমেন্ট স্ক্রিন — নিরাপত্তার জন্য এখানে অটো-ফিল করছি না।")
            return
        }
        val plan = VaultFormFiller.planFormFill(snap.elements, vaultStore.loadEntries())
        if (plan.isEmpty()) {
            respond("এই ফর্মের কোনো ঘরের সাথে Vault-এর তথ্য মেলেনি।")
            return
        }
        pendingFormFillPlan = plan
        val fieldsSummary = plan.joinToString(", ") { it.safeMask }
        askConfirm(
            prompt = "আমি অফলাইনে এই ঘরগুলো পূরণ করতে পারি: $fieldsSummary। পূরণ করব? (Submit করব না!) Yes বা No বলুন।",
            action = "FILL_FORM_CONFIRMED",
            label = "Fill ${plan.size} field(s)"
        )
    }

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
            // Step 1: Translate Bengali -> English LOCALLY on phone (~20ms, 0 API credits!)
            val localEnglish = bnTranslator.translateBnToEn(trimmed)

            // Step 2: Bilingual YES/NO confirmation check (works in Bengali, English, AND Banglish!)
            if (_ui.value.pendingConfirmation != null) {
                when (BilingualConfirm.parse(trimmed, localEnglish)) {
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
            if (VisionAgentProtocol.isBankOrUpiRequest(trimmed) ||
                (localEnglish != null && VisionAgentProtocol.isBankOrUpiRequest(localEnglish))
            ) {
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
            if (autopilotWaitingForAnswer && autopilotGoal.isNotBlank() && _ui.value.pendingConfirmation == null) {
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
                    // Break OUT of the old trapped goal while keeping ConversationMemory intact!
                    logsStore.logActivity("Switched task from old goal -> ${trimmed.take(50)}", "VISION")
                    autopilotGoal = ""
                    autopilotChecklist = ""
                    autopilotLastAskedQuestion = ""
                    autopilotLastUserReply = ""
                    autopilotAddApproved = false
                    autopilotHistory.clear()
                    autopilotNotebook.clear()
                    autopilotWaitingForAnswer = false
                    // Fall through to handle the new command freshly!
                } else {
                    autopilotWaitingForAnswer = false
                    autopilotLastUserReply = trimmed
                    if (VisionAgentProtocol.isExplicitAddApproval(trimmed)) {
                        autopilotAddApproved = true
                    }
                    autopilotHistory.add("User answered: \"$trimmed\"")
                    startAutopilotLoop(autopilotGoal, resume = true)
                    return@launch
                }
            }

            // Step 2.5: Phase 4 Smart Pre-Search Clarification reply ("no, just laptop" or "HP under 40k")
            val waitingSearch = pendingSearchPlan
            if (waitingSearch != null && _ui.value.pendingConfirmation == null) {
                pendingSearchPlan = null
                val finalQuery = if (SmartSearchAssistant.isGenericContinueAnswer(trimmed)) {
                    waitingSearch.searchText
                } else {
                    "${waitingSearch.searchText} $trimmed"
                }
                launchVisibleInAppSearch(waitingSearch.copy(searchText = finalQuery, needsClarification = false))
                return@launch
            }

            // Step 3: Dual-pass offline intent matching!
            // Pass A: Original text (preserves exact contact names like "রাহুল" / "মা"!)
            // Pass B: ML Kit offline English translation (catches ANY natural Bengali phrasing!)
            val offlineCmd = OfflineIntentMatcher.match(trimmed)
                ?: localEnglish?.let { OfflineIntentMatcher.match(it) }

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
                (AutopilotParser.looksLikeMultiStepGoal(trimmed) ||
                    (localEnglish != null && AutopilotParser.looksLikeMultiStepGoal(localEnglish))) &&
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
                // v2.4.1: Do NOT append garbled ML Kit translations ("stomach square"!) to Vision Agent!
                // Gemini Vision understands noisy Bengali/Banglish speech directly much better than offline ML Kit.
                startAutopilotLoop(trimmed, resume = false)
                return@launch
            }

            val decision = ContextCoordinator.decide(
                activeTask = activeContextText,
                newUtterance = localEnglish ?: trimmed,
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
                    val promptForAi = if (localEnglish != null && localEnglish.lowercase() != trimmed.lowercase()) {
                        "$trimmed (English meaning: $localEnglish)"
                    } else {
                        trimmed
                    }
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
                        if (result.success && tryHandleScreenCommand(result.text)) {
                            return@launch
                        }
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
                if (plan.needsClarification) {
                    pendingSearchPlan = plan
                    respond(plan.clarificationQuestion, openFollowUp = true)
                } else {
                    launchVisibleInAppSearch(plan)
                }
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
     * Universal on-screen command executor for ANY non-blocked Android app!
     * Stops and asks Yes/No confirmation before tapping risky payment/order/delete/submit buttons!
     */
    private fun tryHandleScreenCommand(aiText: String): Boolean {
        val line = aiText.lines().firstOrNull { it.trim().startsWith("SCREEN:") }?.trim() ?: return false
        val body = line.removePrefix("SCREEN:")
        val parts = body.split("|")
        val svc = BondhuAccessibilityService.instance
        val riskyWords = listOf("pay", "buy", "order", "purchase", "checkout", "transfer", "delete", "remove", "uninstall", "send money", "confirm", "submit")

        return when (parts.getOrNull(0)?.uppercase()) {
            "ASK" -> {
                val question = parts.drop(1).joinToString("|").trim().ifBlank { "কোনটা ট্যাপ করব?" }
                respond(question, openFollowUp = true)
                true
            }
            "SCROLL" -> {
                val dir = parts.getOrNull(1)?.trim()?.lowercase().orEmpty().ifBlank { "down" }
                if (svc == null) {
                    respond("Auto-Tap Helper চালু নেই।")
                } else {
                    _ui.update { it.copy(state = BondhuState.IDLE, replyText = "স্ক্রল করছি…") }
                    mainHandler.postDelayed({
                        val ok = svc.scrollCurrentScreen(dir)
                        logsStore.logActivity("Scrolled $dir (AI)", "SCREEN")
                        _ui.update {
                            it.copy(
                                state = BondhuState.IDLE,
                                replyText = if (ok) "স্ক্রল করেছি।" else "এই স্ক্রিনে স্ক্রল করা যাচ্ছে না।"
                            )
                        }
                    }, 180L)
                }
                true
            }
            "BACK" -> {
                if (svc != null) svc.goBack()
                respond("পিছনে গেছি।")
                true
            }
            "HOME" -> {
                if (svc != null) svc.goHome()
                respond("Home screen-এ এসেছি।")
                true
            }
            "SHUTTER" -> {
                respond(PhoneActions.takePhoto(appContext))
                true
            }
            "ORDINAL" -> {
                val token = parts.getOrNull(1)?.trim()?.lowercase().orEmpty()
                val ord = if (token == "last") -1 else token.toIntOrNull() ?: 1
                if (svc == null) {
                    respond("Auto-Tap Helper চালু নেই।")
                } else {
                    val (ok, label) = svc.tapOrdinalItemOnCurrentScreen(ord)
                    logsStore.logActivity("AI tapped ordinal $token: ${label.take(40)}", "SCREEN")
                    respond(if (ok) "খুলে দিয়েছি: ${label.take(40)}" else "আইটেমটি খুঁজে পাইনি।")
                }
                true
            }
            "WA_CALL" -> {
                val kind = if (parts.getOrNull(1)?.trim()?.equals("voice", ignoreCase = true) == true) "voice" else "video"
                askConfirm(
                    prompt = "এই WhatsApp চ্যাটে $kind call করব? Yes বা No বলুন।",
                    action = "SCREEN_WA_CALL:$kind",
                    label = "WhatsApp $kind call"
                )
                true
            }
            "TYPE" -> {
                val idx = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: return false
                val text = parts.drop(2).joinToString("|").trim()
                if (svc == null || text.isBlank()) {
                    respond("Auto-Tap Helper চালু নেই।")
                } else {
                    _ui.update { it.copy(state = BondhuState.IDLE) }
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        kotlinx.coroutines.delay(180L)
                        val ok = svc.smartTypeAndSubmit(idx, text, submitSearch = true)
                        logsStore.logActivity("Smart typed into #$idx: $text", "SCREEN")
                        mainHandler.post {
                            respond(if (ok) "লিখে সার্চ করেছি: \"$text\"" else "বক্সে লিখতে পারিনি।")
                        }
                    }
                }
                true
            }
            "TAP" -> {
                val idx = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: return false
                if (svc == null) {
                    respond("Auto-Tap Helper চালু নেই।")
                    return true
                }
                val el = svc.getElementByIndex(idx)
                val label = el?.label.orEmpty()
                if (riskyWords.any { label.lowercase().contains(it) }) {
                    askConfirm(
                        prompt = "'${label.take(40)}' বাটনে ট্যাপ করব? Yes বা No বলুন।",
                        action = "SCREEN_TAP:$idx",
                        label = "Tap ${label.take(20)}"
                    )
                } else {
                    val (ok, tappedLabel) = svc.tapElementByIndex(idx)
                    logsStore.logActivity("AI tapped #$idx: ${tappedLabel.take(40)}", "SCREEN")
                    respond(if (ok) "ট্যাপ করেছি: ${tappedLabel.take(35)}" else "ট্যাপ করতে পারিনি।")
                }
                true
            }
            else -> false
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
        bnTranslator.close()
        listener.destroy()
        speaker.shutdown()
    }
}

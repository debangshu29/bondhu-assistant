package com.bondhu.assistant.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.bondhu.assistant.actions.OfflineCommand
import com.bondhu.assistant.actions.OfflineIntentMatcher
import com.bondhu.assistant.actions.PhoneActions
import com.bondhu.assistant.ai.FreeAiRouter
import com.bondhu.assistant.data.AppLogsStore
import com.bondhu.assistant.data.AppPrefs
import com.bondhu.assistant.data.VaultStore
import com.bondhu.assistant.model.AssistantUiSnapshot
import com.bondhu.assistant.model.BondhuState
import com.bondhu.assistant.model.PendingConfirmation
import com.bondhu.assistant.reminders.ReminderScheduler
import com.bondhu.assistant.voice.BondhuSpeaker
import com.bondhu.assistant.voice.SmartHybridListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Shared singleton brain used by BOTH the Home Screen and the Floating Bondhu Character.
 * Ensures zero duplicated speech engines and ultra-low RAM usage on 4 GB devices.
 */
class BondhuEngine(private val appContext: Context) {
    val prefs = AppPrefs(appContext)
    val vaultStore = VaultStore(appContext)
    val logsStore = AppLogsStore(appContext)
    val aiRouter = FreeAiRouter(prefs, vaultStore, logsStore)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _ui = MutableStateFlow(AssistantUiSnapshot(isFloatingActive = prefs.floatingEnabled))
    val ui: StateFlow<AssistantUiSnapshot> = _ui.asStateFlow()

    private var activeTaskJob: Job? = null
    private var activeContextText: String = ""
    private var expectFollowUpAfterSpeak: Boolean = false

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
                        mainHandler.postDelayed({ startTalking(isFollowUp = true) }, 350L)
                    }
                } else if (expectFollowUpAfterSpeak && prefs.autoListenFollowUp) {
                    expectFollowUpAfterSpeak = false
                    mainHandler.postDelayed({ startTalking(isFollowUp = true) }, 450L)
                } else {
                    _ui.update { it.copy(state = BondhuState.IDLE) }
                }
            }
        }
    )

    private val listener = SmartHybridListener(
        context = appContext,
        prefs = prefs,
        onPartial = { text ->
            _ui.update { it.copy(heardText = text) }
        },
        onCountdown = { progress, secondsLeft ->
            _ui.update { it.copy(countdownProgress = progress, countdownSecondsLeft = secondsLeft) }
        },
        onFinalText = { text ->
            handleUserSpeech(text)
        },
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

    /** User tapped the cute Bondhu character (or big Talk button). */
    fun onBondhuTapped() {
        when (_ui.value.state) {
            BondhuState.LISTENING -> finishListeningNow()
            BondhuState.SPEAKING -> {
                // Natural barge-in: tap while speaking stops voice & listens immediately
                speaker.stop()
                startTalking()
            }
            else -> startTalking()
        }
    }

    fun startTalking(isFollowUp: Boolean = false) {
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
        listener.startListening()
    }

    fun finishListeningNow() {
        listener.finishNow()
    }

    fun stopAll() {
        listener.cancel()
        speaker.stop()
        activeTaskJob?.cancel()
        activeTaskJob = null
        activeContextText = ""
        expectFollowUpAfterSpeak = false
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
        when {
            pending.onYesAction == "CALL_EMERGENCY" -> {
                val reply = PhoneActions.dialPhone(
                    appContext,
                    prefs.emergencyContactPhone,
                    prefs.emergencyContactName
                )
                logsStore.logActivity("Called ${prefs.emergencyContactName}", "FAMILY")
                respond(reply, openFollowUp = false)
            }
            else -> {
                respond("Done!", openFollowUp = false)
            }
        }
    }

    fun confirmPendingNo() {
        _ui.update { it.copy(pendingConfirmation = null) }
        logsStore.logActivity("User declined confirmation", "OFFLINE")
        respond("ঠিক আছে, বাতিল করেছি। (Okay, cancelled.)", openFollowUp = false)
    }

    fun triggerHelpCallFamily() {
        val name = prefs.emergencyContactName
        val phone = prefs.emergencyContactPhone
        if (phone.isBlank()) {
            respond(
                "Family Setup-এ আগে $name-এর ফোন নম্বর যোগ করে দিন।",
                openFollowUp = false
            )
            return
        }
        val prompt = "$name-কে ফোন করার স্ক্রিন খুলব? Yes বা No বলুন।"
        _ui.update {
            it.copy(
                state = BondhuState.CONFIRMING,
                replyText = prompt,
                pendingConfirmation = PendingConfirmation(
                    promptText = prompt,
                    onYesAction = "CALL_EMERGENCY",
                    label = "Call $name"
                )
            )
        }
        speaker.speak(prompt)
    }

    fun setFloatingActive(active: Boolean) {
        prefs.floatingEnabled = active
        _ui.update { it.copy(isFloatingActive = active) }
    }

    fun speakReminderTest(title: String) {
        respond("এখন $title-এর সময় হয়েছে।", openFollowUp = false)
    }

    /** Handles finalized text from voice (or typed input) through the Context Coordinator. */
    fun handleUserSpeech(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        // Handle pending Yes/No confirmation first
        if (_ui.value.pendingConfirmation != null) {
            val low = trimmed.lowercase()
            when {
                low in setOf("yes", "yeah", "ok", "okay", "হ্যাঁ", "হ্যা", "আচ্ছা", "ঠিক আছে", "করো") ||
                    low.contains("yes") || low.contains("হ্যাঁ") -> {
                    confirmPendingYes()
                    return
                }
                low in setOf("no", "nope", "cancel", "না", "থাক", "বাদ দাও", "বন্ধ করো") ||
                    low.contains("no") || low.contains("না") -> {
                    confirmPendingNo()
                    return
                }
            }
        }

        val offlineCmd = OfflineIntentMatcher.match(trimmed)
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
                // Execute quick offline task immediately without losing any active AI thought
                if (offlineCmd != null) {
                    executeOfflineCommand(offlineCmd, trimmed)
                }
            }
            FollowUpDecision.MERGE_CONTEXT -> {
                // Cancel previous in-flight AI call and merge both thoughts into one complete prompt
                activeTaskJob?.cancel()
                val merged = if (activeContextText.isNotBlank()) {
                    "$activeContextText. $trimmed"
                } else {
                    trimmed
                }
                activeContextText = merged
                _ui.update {
                    it.copy(
                        state = BondhuState.THINKING,
                        heardText = trimmed,
                        activeTaskSummary = merged.take(80)
                    )
                }
                activeTaskJob = scope.launch {
                    val result = aiRouter.ask(userPrompt = merged, conversationContext = "")
                    activeContextText = ""
                    logsStore.logActivity("Asked: ${trimmed.take(55)}", if (result.success) "AI" else "PRIVACY")
                    _ui.update { it.copy(activeTaskSummary = "") }
                    respond(result.text, openFollowUp = result.text.trim().endsWith("?"))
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
                val reply = PhoneActions.openWifiPanel(appContext)
                logsStore.logActivity("Opened Wi-Fi panel", "OFFLINE")
                respond(reply)
            }
            OfflineCommand.OpenDisplayTextSize -> {
                val reply = PhoneActions.openDisplaySettings(appContext)
                logsStore.logActivity("Opened Display / Text Size settings", "OFFLINE")
                respond(reply)
            }
            OfflineCommand.OpenGallery -> {
                val reply = PhoneActions.openGallery(appContext)
                logsStore.logActivity("Opened Photos / Gallery", "OFFLINE")
                respond(reply)
            }
            OfflineCommand.OpenCamera -> {
                val reply = PhoneActions.openCamera(appContext)
                logsStore.logActivity("Opened Camera", "OFFLINE")
                respond(reply)
            }
            OfflineCommand.OpenSettings -> {
                val reply = PhoneActions.openSettings(appContext)
                logsStore.logActivity("Opened Settings", "OFFLINE")
                respond(reply)
            }
            is OfflineCommand.OpenApp -> {
                val reply = PhoneActions.openAppByPackage(appContext, cmd.packageName, cmd.friendlyName)
                logsStore.logActivity("Opened ${cmd.friendlyName}", "OFFLINE")
                respond(reply)
            }
            OfflineCommand.CallFamily -> triggerHelpCallFamily()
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
                val reply = "ঠিক আছে! প্রতিদিন $h:${"%02d".format(cmd.minute)} $ampm-এ মনে করিয়ে দেব: ${cmd.title}।"
                logsStore.logActivity("Added reminder: ${cmd.title} ($h:${"%02d".format(cmd.minute)} $ampm)", "REMINDER")
                respond(reply)
            }
            is OfflineCommand.InstantReply -> {
                logsStore.logActivity("Quick answer: ${rawText.take(40)}", "OFFLINE")
                respond(cmd.text)
            }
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
        listener.destroy()
        speaker.shutdown()
    }
}

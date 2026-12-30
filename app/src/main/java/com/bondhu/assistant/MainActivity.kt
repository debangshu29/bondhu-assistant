package com.bondhu.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.bondhu.assistant.model.LanguagePref
import com.bondhu.assistant.notifications.BondhuNotificationListener
import com.bondhu.assistant.overlay.FloatingBondhuService
import com.bondhu.assistant.reminders.ReminderScheduler
import com.bondhu.assistant.ui.screens.FamilySetupScreen
import com.bondhu.assistant.ui.screens.HomeScreen
import com.bondhu.assistant.ui.screens.LearningScreen
import com.bondhu.assistant.ui.screens.MessagesScreen
import com.bondhu.assistant.ui.screens.RemindersScreen
import com.bondhu.assistant.ui.theme.BondhuTheme

private enum class AppScreen {
    HOME,
    REMINDERS,
    MESSAGES,
    LEARNING,
    FAMILY_SETUP
}

class MainActivity : FragmentActivity() {
    override fun onResume() {
        super.onResume()
        val engine = (application as BondhuApp).engine
        // Keep Floating Bondhu bubble alive & in sync after app updates or system restarts!
        if (engine.prefs.floatingEnabled && Settings.canDrawOverlays(this)) {
            if (!FloatingBondhuService.isServiceRunning) {
                FloatingBondhuService.start(this)
            }
            engine.setFloatingActive(true)
        } else if (!FloatingBondhuService.isServiceRunning) {
            engine.setFloatingActive(false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val engine = (application as BondhuApp).engine

        setContent {
            BondhuTheme {
                val snapshot by engine.ui.collectAsState()
                var screen by remember { mutableStateOf(AppScreen.HOME) }
                var reminders by remember { mutableStateOf(engine.logsStore.loadReminders()) }
                var emergencyName by remember { mutableStateOf(engine.primaryEmergencyName()) }
                var offlineOnly by remember { mutableStateOf(engine.prefs.offlineOnlyMode) }
                var listeningLabel by remember { mutableStateOf(engine.prefs.listeningMode.label) }
                var isBengaliSpeech by remember {
                    mutableStateOf(engine.prefs.languagePref != LanguagePref.ENGLISH_ONLY)
                }

                // Fix system Back button: always return to Home instead of closing the app!
                BackHandler(enabled = screen != AppScreen.HOME) {
                    screen = AppScreen.HOME
                }

                val callPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { _ -> }

                val micPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        engine.onBondhuTapped()
                    }
                }

                val notifPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { _ -> }

                LaunchedEffect(Unit) {
                    engine.onOpenLearningRequested = { screen = AppScreen.LEARNING }
                    engine.onOpenMessagesRequested = { screen = AppScreen.MESSAGES }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val hasNotif = ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!hasNotif) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }

                val contactsPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { _ -> }

                fun handleTalk() {
                    val hasContacts = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.READ_CONTACTS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!hasContacts) {
                        contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                    }
                    val hasCall = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.CALL_PHONE
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!hasCall) {
                        callPermissionLauncher.launch(Manifest.permission.CALL_PHONE)
                    }
                    val hasMic = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasMic) {
                        engine.onBondhuTapped()
                    } else {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }

                fun handleToggleFloating(enable: Boolean) {
                    if (enable) {
                        if (Settings.canDrawOverlays(this@MainActivity)) {
                            FloatingBondhuService.start(this@MainActivity)
                        } else {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                            startActivity(intent)
                        }
                    } else {
                        engine.setFloatingActive(false)
                        FloatingBondhuService.stop(this@MainActivity)
                    }
                }

                when (screen) {
                    AppScreen.HOME -> {
                        val health = com.bondhu.assistant.core.ServiceHealthChecker.check(this@MainActivity)
                        val warnText = when {
                            com.bondhu.assistant.core.HealthIssueType.ACCESSIBILITY_KILLED_BY_OS in health.issues ->
                                "Auto-Tap Helper stopped — tap to turn back ON"
                            com.bondhu.assistant.core.HealthIssueType.NOTIF_LISTENER_KILLED_BY_OS in health.issues ->
                                "Message Reader stopped — tap to turn back ON"
                            else -> null
                        }
                        HomeScreen(
                            snapshot = snapshot,
                            nextReminder = reminders.firstOrNull { it.enabled },
                            emergencyName = emergencyName,
                            offlineOnlyMode = offlineOnly,
                            listeningModeLabel = listeningLabel,
                            isBengaliSpeech = isBengaliSpeech,
                            onToggleQuickLanguage = {
                                val next = if (isBengaliSpeech) LanguagePref.ENGLISH_ONLY else LanguagePref.BENGALI_ENGLISH
                                engine.prefs.languagePref = next
                                isBengaliSpeech = next != LanguagePref.ENGLISH_ONLY
                            },
                            onTalkTap = { handleTalk() },
                            onDoneTap = { engine.finishListeningNow() },
                            onStopTap = { engine.stopAll() },
                            onYesTap = { engine.confirmPendingYes() },
                            onNoTap = { engine.confirmPendingNo() },
                            onCallFamilyTap = {
                                val hasCall = ContextCompat.checkSelfPermission(
                                    this@MainActivity,
                                    Manifest.permission.CALL_PHONE
                                ) == PackageManager.PERMISSION_GRANTED
                                if (!hasCall) {
                                    callPermissionLauncher.launch(Manifest.permission.CALL_PHONE)
                                }
                                engine.triggerHelpCallFamily()
                            },
                            onOpenReminders = {
                                reminders = engine.logsStore.loadReminders()
                                screen = AppScreen.REMINDERS
                            },
                            onOpenMessages = { screen = AppScreen.MESSAGES },
                            onOpenLearning = { screen = AppScreen.LEARNING },
                            onOpenFamilySetup = { screen = AppScreen.FAMILY_SETUP },
                            onToggleFloating = { handleToggleFloating(it) },
                            healthWarningText = warnText,
                            onFixHealthWarning = {
                                val target = if (com.bondhu.assistant.core.HealthIssueType.ACCESSIBILITY_KILLED_BY_OS in health.issues) {
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                } else {
                                    Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                                }
                                startActivity(target)
                            }
                        )
                    }

                    AppScreen.MESSAGES -> MessagesScreen(
                        listenerEnabled = BondhuNotificationListener.isEnabled(this@MainActivity),
                        onBack = { screen = AppScreen.HOME },
                        onOpenListenerSettings = {
                            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                        },
                        onReadAllAloud = { engine.readUnreadMessagesAloud() },
                        onReadSingle = { msg ->
                            engine.readSingleMessage(
                                sender = msg.sender,
                                appName = msg.appName,
                                text = msg.text,
                                isSensitive = msg.isSensitiveOtpOrBank,
                                id = msg.id
                            )
                        },
                        onTestAutoRead = { engine.simulateTestMessages() },
                        onCheckScam = { text, msgId, onResult ->
                            engine.checkScamWithAi(text, msgId, onResult)
                        },
                        onAlertFamily = { reason ->
                            engine.triggerAlertFamily(reason)
                            screen = AppScreen.HOME
                        },
                        onQueueReply = { sender, text ->
                            engine.queueWhatsAppReply(sender, text)
                            screen = AppScreen.HOME
                        }
                    )

                    AppScreen.LEARNING -> LearningScreen(
                        mascotState = snapshot.state,
                        onBack = { screen = AppScreen.HOME },
                        onReadAloud = { text -> engine.speakText(text) }
                    )

                    AppScreen.REMINDERS -> RemindersScreen(
                        reminders = reminders,
                        onBack = { screen = AppScreen.HOME },
                        onAdd = { title, hour, minute, category ->
                            val saved = engine.logsStore.addReminder(title, hour, minute, category)
                            ReminderScheduler.schedule(this@MainActivity, saved)
                            engine.logsStore.logActivity("Added reminder: $title", "REMINDER")
                            reminders = engine.logsStore.loadReminders()
                        },
                        onDelete = { id ->
                            ReminderScheduler.cancel(this@MainActivity, id)
                            engine.logsStore.deleteReminder(id)
                            reminders = engine.logsStore.loadReminders()
                        },
                        onMarkTaken = { id, dateKey ->
                            engine.logsStore.markReminderTaken(id, dateKey)
                            reminders = engine.logsStore.loadReminders()
                        },
                        onTestSpeak = { title -> engine.speakReminderTest(title) }
                    )

                    AppScreen.FAMILY_SETUP -> FamilySetupScreen(
                        activity = this@MainActivity,
                        engine = engine,
                        onBack = {
                            emergencyName = engine.primaryEmergencyName()
                            offlineOnly = engine.prefs.offlineOnlyMode
                            listeningLabel = engine.prefs.listeningMode.label
                            isBengaliSpeech = engine.prefs.languagePref != LanguagePref.ENGLISH_ONLY
                            screen = AppScreen.HOME
                        },
                        onSettingsChanged = {
                            emergencyName = engine.primaryEmergencyName()
                            offlineOnly = engine.prefs.offlineOnlyMode
                            listeningLabel = engine.prefs.listeningMode.label
                            isBengaliSpeech = engine.prefs.languagePref != LanguagePref.ENGLISH_ONLY
                        }
                    )
                }
            }
        }
    }
}

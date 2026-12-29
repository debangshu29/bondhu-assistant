package com.bondhu.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.fragment.app.FragmentActivity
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
import com.bondhu.assistant.overlay.FloatingBondhuService
import com.bondhu.assistant.reminders.ReminderScheduler
import com.bondhu.assistant.ui.screens.FamilySetupScreen
import com.bondhu.assistant.ui.screens.HomeScreen
import com.bondhu.assistant.ui.screens.RemindersScreen
import com.bondhu.assistant.ui.theme.BondhuTheme

private enum class AppScreen {
    HOME,
    REMINDERS,
    FAMILY_SETUP
}

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val engine = (application as BondhuApp).engine

        setContent {
            BondhuTheme {
                val snapshot by engine.ui.collectAsState()
                var screen by remember { mutableStateOf(AppScreen.HOME) }
                var reminders by remember { mutableStateOf(engine.logsStore.loadReminders()) }
                var emergencyName by remember { mutableStateOf(engine.prefs.emergencyContactName) }
                var offlineOnly by remember { mutableStateOf(engine.prefs.offlineOnlyMode) }
                var listeningLabel by remember { mutableStateOf(engine.prefs.listeningMode.label) }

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

                fun handleTalk() {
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
                        FloatingBondhuService.stop(this@MainActivity)
                    }
                }

                when (screen) {
                    AppScreen.HOME -> HomeScreen(
                        snapshot = snapshot,
                        nextReminder = reminders.firstOrNull { it.enabled },
                        emergencyName = emergencyName,
                        offlineOnlyMode = offlineOnly,
                        listeningModeLabel = listeningLabel,
                        onTalkTap = { handleTalk() },
                        onDoneTap = { engine.finishListeningNow() },
                        onStopTap = { engine.stopAll() },
                        onYesTap = { engine.confirmPendingYes() },
                        onNoTap = { engine.confirmPendingNo() },
                        onCallFamilyTap = { engine.triggerHelpCallFamily() },
                        onOpenReminders = {
                            reminders = engine.logsStore.loadReminders()
                            screen = AppScreen.REMINDERS
                        },
                        onOpenFamilySetup = { screen = AppScreen.FAMILY_SETUP },
                        onToggleFloating = { handleToggleFloating(it) }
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
                            emergencyName = engine.prefs.emergencyContactName
                            offlineOnly = engine.prefs.offlineOnlyMode
                            listeningLabel = engine.prefs.listeningMode.label
                            screen = AppScreen.HOME
                        },
                        onSettingsChanged = {
                            emergencyName = engine.prefs.emergencyContactName
                            offlineOnly = engine.prefs.offlineOnlyMode
                            listeningLabel = engine.prefs.listeningMode.label
                        }
                    )
                }
            }
        }
    }
}

package com.bondhu.assistant.ui.screens

import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import com.bondhu.assistant.core.BondhuEngine
import com.bondhu.assistant.model.EmergencyContact
import com.bondhu.assistant.model.LanguagePref
import com.bondhu.assistant.model.ListeningMode
import com.bondhu.assistant.notifications.BondhuNotificationListener
import com.bondhu.assistant.security.BiometricHelper
import com.bondhu.assistant.ui.theme.BondhuColors
import com.bondhu.assistant.update.BondhuUpdater
import com.bondhu.assistant.update.UpdateCheckResult
import com.bondhu.assistant.update.UpdateInfo
import kotlinx.coroutines.launch
import java.io.File

@Composable
internal fun GeneralSettingsTab(
    activity: FragmentActivity,
    engine: BondhuEngine,
    onSettingsChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lang by remember { mutableStateOf(engine.prefs.languagePref) }
    var mode by remember { mutableStateOf(engine.prefs.listeningMode) }
    var speed by remember { mutableFloatStateOf(engine.prefs.speechRate) }
    var offlineOnly by remember { mutableStateOf(engine.prefs.offlineOnlyMode) }
    var autoFollowUp by remember { mutableStateOf(engine.prefs.autoListenFollowUp) }
    var autoAnnounce by remember { mutableStateOf(engine.prefs.autoAnnounceMessages) }
    var useGroqWhisper by remember { mutableStateOf(engine.prefs.useGroqWhisper) }
    var biometricEnabled by remember { mutableStateOf(engine.prefs.biometricEnabled) }
    var emergencyName by remember { mutableStateOf(engine.prefs.emergencyContactName) }
    var emergencyPhone by remember { mutableStateOf(engine.prefs.emergencyContactPhone) }
    var savedMsg by remember { mutableStateOf("") }

    var updateUrl by remember { mutableStateOf(engine.prefs.updateManifestUrl) }
    var updateStatus by remember { mutableStateOf("") }
    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var isDownloading by remember { mutableStateOf(false) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }

    SectionCard("Language (Bengali / English / Banglish)") {
        val translatorStatus by engine.bnTranslator.status.collectAsState()
        LanguagePref.entries.forEach { option ->
            FilterChip(
                selected = lang == option,
                onClick = {
                    lang = option
                    engine.prefs.languagePref = option
                    onSettingsChanged()
                },
                label = { Text(option.label) },
                modifier = Modifier.fillMaxWidth()
            )
        }
        Text(
            text = "Offline BN→EN Translator (ML Kit): $translatorStatus",
            style = MaterialTheme.typography.labelMedium,
            color = if (translatorStatus.contains("Ready")) BondhuColors.LeafGreen else BondhuColors.MutedInk
        )
        if (!translatorStatus.contains("Ready")) {
            OutlinedButton(
                onClick = { engine.bnTranslator.downloadIfNeeded(allowMobileData = true) }
            ) {
                Text("Download Offline BN→EN Pack (~30 MB)")
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Groq Whisper HD Ears", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Uses full whisper-large-v3 (auto-falls back to turbo + offline mic) with AI cleanup for much better Bengali, Banglish & name hearing.",
                    style = MaterialTheme.typography.labelMedium,
                    color = BondhuColors.MutedInk
                )
            }
            Switch(
                checked = useGroqWhisper,
                onCheckedChange = {
                    useGroqWhisper = it
                    engine.prefs.useGroqWhisper = it
                },
                colors = SwitchDefaults.colors(checkedTrackColor = BondhuColors.CalmTeal)
            )
        }
    }

    SectionCard("Smart Hybrid Listening Pace") {
        ListeningMode.entries.forEach { option ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        mode = option
                        engine.prefs.listeningMode = option
                        onSettingsChanged()
                    },
                colors = CardDefaults.cardColors(
                    containerColor = if (mode == option) BondhuColors.WarmPeach else BondhuColors.CreamBg
                )
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(option.label, style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                    Text(option.subtitle, style = MaterialTheme.typography.labelMedium, color = BondhuColors.MutedInk)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Auto-listen after questions", style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = autoFollowUp,
                onCheckedChange = {
                    autoFollowUp = it
                    engine.prefs.autoListenFollowUp = it
                }
            )
        }
    }

    SectionCard("Voice & Privacy") {
        Text("Speaking speed: ${"%.2f".format(speed)}×", style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = speed,
            onValueChange = {
                speed = it
                engine.prefs.speechRate = it
            },
            valueRange = 0.65f..1.15f
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Offline-Only Mode", style = MaterialTheme.typography.titleMedium)
                Text("Blocks ALL internet AI calls immediately.", style = MaterialTheme.typography.labelMedium, color = BondhuColors.MutedInk)
            }
            Switch(
                checked = offlineOnly,
                onCheckedChange = {
                    offlineOnly = it
                    engine.prefs.offlineOnlyMode = it
                    onSettingsChanged()
                },
                colors = SwitchDefaults.colors(checkedTrackColor = BondhuColors.LeafGreen)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Allow Fingerprint / Face", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (BiometricHelper.isAvailable(activity)) "Use phone biometric + PIN to unlock."
                    else "No fingerprint/face enrolled on this phone.",
                    style = MaterialTheme.typography.labelMedium,
                    color = BondhuColors.MutedInk
                )
            }
            Switch(
                checked = biometricEnabled,
                onCheckedChange = {
                    biometricEnabled = it
                    engine.prefs.biometricEnabled = it
                },
                colors = SwitchDefaults.colors(checkedTrackColor = BondhuColors.CalmTeal)
            )
        }
        var capText by remember { mutableStateOf(engine.prefs.maxPaymentLimitRs.toString()) }
        Spacer(modifier = Modifier.height(4.dp))
        OutlinedTextField(
            value = capText,
            onValueChange = { next ->
                val digits = next.filter { it.isDigit() }.take(6)
                capText = digits
                digits.toIntOrNull()?.let { engine.prefs.maxPaymentLimitRs = it }
            },
            label = { Text("Max Auto-Fill Payment Limit (₹)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            "Safety: Verified apps & hard cap • Card stays 100% offline • Persistent 3-min retry guard • COD fee warnings • OTP always asks first.",
            style = MaterialTheme.typography.labelMedium,
            color = BondhuColors.MutedInk
        )
    }

    SectionCard("App Updates (In-App)") {
        val currentName = remember { BondhuUpdater.installedVersionName(context) }
        val currentCode = remember { BondhuUpdater.installedVersionCode(context) }
        Text(
            "Current version: $currentName (build $currentCode)",
            style = MaterialTheme.typography.bodyMedium,
            color = BondhuColors.MutedInk
        )
        OutlinedTextField(
            value = updateUrl,
            onValueChange = {
                updateUrl = it
                engine.prefs.updateManifestUrl = it
            },
            label = { Text("Update URL (update.json)") },
            placeholder = { Text("https://raw.githubusercontent.com/debangshu29/bondhu-assistant/updates/update.json") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    engine.prefs.updateManifestUrl = updateUrl
                    updateStatus = "Checking for update…"
                    availableUpdate = null
                    downloadedApk = null
                    scope.launch {
                        when (val res = BondhuUpdater.checkForUpdate(context, updateUrl)) {
                            is UpdateCheckResult.Available -> {
                                availableUpdate = res.info
                                updateStatus = "Update found: ${res.info.versionName} (build ${res.installedCode} → ${res.info.versionCode})"
                            }
                            is UpdateCheckResult.UpToDate -> {
                                updateStatus = "You already have the latest version (${res.currentVersion}, build ${res.currentCode}) ✓"
                            }
                            is UpdateCheckResult.Error -> {
                                updateStatus = res.message
                            }
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.CalmTeal)
            ) {
                Icon(Icons.Rounded.SystemUpdate, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Check Update")
            }
        }
        val upd = availableUpdate
        if (upd != null) {
            if (isDownloading) {
                LinearProgressIndicator(
                    progress = { downloadProgress },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Downloading… ${(downloadProgress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
            } else if (downloadedApk != null) {
                Button(
                    onClick = {
                        val msg = BondhuUpdater.launchInstaller(context, downloadedApk!!)
                        if (msg != null) updateStatus = msg
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.LeafGreen)
                ) {
                    Text("Install Update Now")
                }
            } else {
                Button(
                    onClick = {
                        isDownloading = true
                        downloadProgress = 0f
                        updateStatus = "Downloading ${upd.versionName}…"
                        scope.launch {
                            val result = BondhuUpdater.downloadAndVerify(context, upd) { p ->
                                downloadProgress = p
                            }
                            isDownloading = false
                            result.onSuccess { file ->
                                downloadedApk = file
                                val msg = BondhuUpdater.launchInstaller(context, file)
                                updateStatus = msg ?: "Ready to install ${upd.versionName}!"
                            }.onFailure { err ->
                                updateStatus = err.message ?: "Download failed."
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.Marigold)
                ) {
                    Text("Download & Install ${upd.versionName}")
                }
            }
        }
        if (updateStatus.isNotBlank()) {
            Text(updateStatus, style = MaterialTheme.typography.labelMedium, color = BondhuColors.Ink)
        }
    }

    SectionCard("Calls, Messages & Auto-Tap Helper") {
        val lifecycleOwner = LocalLifecycleOwner.current
        var notifOn by remember { mutableStateOf(BondhuNotificationListener.isEnabled(context)) }
        var helperOn by remember { mutableStateOf(BondhuAccessibilityService.isEnabled(context)) }
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    notifOn = BondhuNotificationListener.isEnabled(context)
                    helperOn = BondhuAccessibilityService.isEnabled(context)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Auto-announce new messages", style = MaterialTheme.typography.titleMedium)
                Text("OFF = Read only when asked (recommended). OTP/bank alerts are always skipped.", style = MaterialTheme.typography.labelMedium, color = BondhuColors.MutedInk)
            }
            Switch(
                checked = autoAnnounce,
                onCheckedChange = {
                    autoAnnounce = it
                    engine.prefs.autoAnnounceMessages = it
                },
                colors = SwitchDefaults.colors(checkedTrackColor = BondhuColors.CalmTeal)
            )
        }
        OutlinedButton(
            onClick = { context.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (notifOn) "Message Reader: ON ✓" else "Enable Offline Message Reader")
        }
        OutlinedButton(
            onClick = { context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (helperOn) "Auto-Tap Helper: ON ✓" else "Enable Auto-Tap Helper (All Apps)")
        }
        if (helperOn) {
            OutlinedButton(
                onClick = {
                    BondhuAccessibilityService.instance?.pauseForBanking()
                    helperOn = false
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Pause Helper for Banking Apps")
            }
        }
        Text(
            "In Accessibility → Installed apps → Bondhu: turn ON the main 'Bondhu' switch only (keep 'Bondhu shortcut' OFF). Bank/UPI apps block ALL Accessibility helpers for fraud safety — tap 'Pause Helper for Banking Apps' (or say 'Banking mode') to pause in 1 tap!",
            style = MaterialTheme.typography.labelMedium,
            color = BondhuColors.MutedInk
        )
    }

    SectionCard("Emergency Contacts (Priority Order)") {
        var emergencyList by remember {
            mutableStateOf(
                engine.vaultStore.loadEmergencyContacts(
                    engine.prefs.emergencyContactName,
                    engine.prefs.emergencyContactPhone
                )
            )
        }

        val contactPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult()
        ) { result ->
            val dataUri = result.data?.data ?: return@rememberLauncherForActivityResult
            try {
                context.contentResolver.query(
                    dataUri,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    ),
                    null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)?.trim().orEmpty().ifBlank { "Family" }
                        val phone = cursor.getString(1)?.trim().orEmpty()
                        if (phone.isNotBlank()) {
                            val updated = emergencyList + EmergencyContact(
                                java.util.UUID.randomUUID().toString(), name, phone
                            )
                            emergencyList = updated
                            engine.vaultStore.saveEmergencyContacts(updated)
                            engine.prefs.emergencyContactName = updated.first().name
                            engine.prefs.emergencyContactPhone = updated.first().phone
                            onSettingsChanged()
                            savedMsg = "Added $name from phone contacts ✓"
                        }
                    }
                }
            } catch (_: Exception) {
                savedMsg = "Could not read contact."
            }
        }

        Text(
            "Priority #1 is called first. If unanswered, say 'Call next' to step through #2, #3, #4…",
            style = MaterialTheme.typography.labelMedium,
            color = BondhuColors.MutedInk
        )

        emergencyList.forEachIndexed { idx, c ->
            Card(colors = CardDefaults.cardColors(containerColor = BondhuColors.CreamBg)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("#${idx + 1}  ${c.name}", style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                        Text(c.phone, style = MaterialTheme.typography.labelMedium, color = BondhuColors.MutedInk)
                    }
                    if (idx > 0) {
                        IconButton(onClick = {
                            val m = emergencyList.toMutableList()
                            val tmp = m[idx - 1]; m[idx - 1] = m[idx]; m[idx] = tmp
                            emergencyList = m
                            engine.vaultStore.saveEmergencyContacts(m)
                            engine.prefs.emergencyContactName = m.first().name
                            engine.prefs.emergencyContactPhone = m.first().phone
                            onSettingsChanged()
                        }) { Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move up") }
                    }
                    if (idx < emergencyList.lastIndex) {
                        IconButton(onClick = {
                            val m = emergencyList.toMutableList()
                            val tmp = m[idx + 1]; m[idx + 1] = m[idx]; m[idx] = tmp
                            emergencyList = m
                            engine.vaultStore.saveEmergencyContacts(m)
                            engine.prefs.emergencyContactName = m.first().name
                            engine.prefs.emergencyContactPhone = m.first().phone
                            onSettingsChanged()
                        }) { Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move down") }
                    }
                    IconButton(onClick = {
                        val m = emergencyList.filterNot { it.id == c.id }
                        emergencyList = m
                        engine.vaultStore.saveEmergencyContacts(m)
                        engine.prefs.emergencyContactName = m.firstOrNull()?.name ?: "Family"
                        engine.prefs.emergencyContactPhone = m.firstOrNull()?.phone ?: ""
                        onSettingsChanged()
                    }) { Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = BondhuColors.HelpCoral) }
                }
            }
        }

        OutlinedButton(
            onClick = {
                val pick = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
                contactPickerLauncher.launch(pick)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.Contacts, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Pick From Phone Contacts")
        }

        OutlinedTextField(
            value = emergencyName,
            onValueChange = { emergencyName = it },
            label = { Text("Or type Name (e.g. Debangshu / Didi)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = emergencyPhone,
            onValueChange = { emergencyPhone = it },
            label = { Text("Phone number") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                if (emergencyPhone.isNotBlank()) {
                    val updated = emergencyList + EmergencyContact(
                        java.util.UUID.randomUUID().toString(),
                        emergencyName.trim().ifBlank { "Family" },
                        emergencyPhone.trim()
                    )
                    emergencyList = updated
                    engine.vaultStore.saveEmergencyContacts(updated)
                    engine.prefs.emergencyContactName = updated.first().name
                    engine.prefs.emergencyContactPhone = updated.first().phone
                    emergencyName = ""
                    emergencyPhone = ""
                    onSettingsChanged()
                    savedMsg = "Emergency contact added offline ✓"
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.LeafGreen)
        ) {
            Text("Add Contact Manually")
        }
        if (savedMsg.isNotBlank()) Text(savedMsg, color = BondhuColors.LeafGreen)
    }
}

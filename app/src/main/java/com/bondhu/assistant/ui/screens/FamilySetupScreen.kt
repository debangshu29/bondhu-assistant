package com.bondhu.assistant.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import com.bondhu.assistant.core.BondhuEngine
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FamilySetupScreen(
    activity: FragmentActivity,
    engine: BondhuEngine,
    onBack: () -> Unit,
    onSettingsChanged: () -> Unit
) {
    var hasPin by remember { mutableStateOf(engine.vaultStore.hasFamilyPin()) }
    var unlocked by remember { mutableStateOf(false) }
    val canUseBiometric = remember {
        BiometricHelper.isAvailable(activity) && engine.prefs.biometricEnabled
    }

    if (!unlocked) {
        PinGate(
            isCreateMode = !hasPin,
            showBiometric = hasPin && canUseBiometric,
            onRequestBiometric = { onError ->
                BiometricHelper.showPrompt(
                    activity = activity,
                    onSuccess = { unlocked = true },
                    onError = onError
                )
            },
            onBack = onBack,
            onSubmit = { pin ->
                if (!hasPin) {
                    if (pin.length >= 4) {
                        engine.vaultStore.setFamilyPin(pin)
                        hasPin = true
                        unlocked = true
                        true
                    } else false
                } else {
                    val ok = engine.vaultStore.verifyFamilyPin(pin)
                    if (ok) unlocked = true
                    ok
                }
            }
        )
        return
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("General", "Free AI", "Vault", "History", "Online Log")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BondhuColors.CreamBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(top = 12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = BondhuColors.Ink)
            }
            Text("Family Setup", style = MaterialTheme.typography.headlineSmall, color = BondhuColors.Ink)
        }

        ScrollableTabRow(
            selectedTabIndex = selectedTab,
            containerColor = BondhuColors.CreamBg,
            contentColor = BondhuColors.MarigoldDark,
            edgePadding = 12.dp
        ) {
            tabs.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title, fontWeight = FontWeight.SemiBold) }
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (selectedTab) {
                0 -> GeneralSettingsTab(activity, engine, onSettingsChanged)
                1 -> FreeAiTab(engine)
                2 -> OfflineVaultTab(engine)
                3 -> ActivityHistoryTab(engine)
                4 -> OnlineAuditTab(engine)
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PinGate(
    isCreateMode: Boolean,
    showBiometric: Boolean,
    onRequestBiometric: ((String) -> Unit) -> Unit,
    onBack: () -> Unit,
    onSubmit: (String) -> Boolean
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    // Offer fingerprint / face right away when unlocking (PIN always stays available)
    LaunchedEffect(showBiometric) {
        if (showBiometric) {
            onRequestBiometric { err -> error = err }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BondhuColors.CreamBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Rounded.Lock, contentDescription = null, tint = BondhuColors.MarigoldDark)
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = if (isCreateMode) "Create Family PIN" else "Enter Family PIN",
            style = MaterialTheme.typography.headlineMedium,
            color = BondhuColors.Ink
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (isCreateMode) {
                "Keeps settings, free AI keys, and the private Vault safe. After setup, you can also use Fingerprint / Face."
            } else {
                "Unlock with your Fingerprint / Face or your Family PIN."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = BondhuColors.MutedInk
        )
        if (showBiometric) {
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedButton(
                onClick = { onRequestBiometric { err -> error = err } },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(18.dp)
            ) {
                Icon(Icons.Rounded.Fingerprint, contentDescription = null, tint = BondhuColors.CalmTeal)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Unlock with Fingerprint / Face", fontWeight = FontWeight.SemiBold, color = BondhuColors.CalmTeal)
            }
        }
        Spacer(modifier = Modifier.height(18.dp))
        OutlinedTextField(
            value = pin,
            onValueChange = { if (it.length <= 8) pin = it.filter { c -> c.isDigit() } },
            label = { Text("4–8 digit PIN") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (error.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(error, color = BondhuColors.HelpCoral, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(modifier = Modifier.height(18.dp))
        Button(
            onClick = {
                if (!onSubmit(pin)) {
                    error = if (isCreateMode) "Please enter at least 4 digits." else "Wrong PIN. Try again."
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.Marigold)
        ) {
            Text(if (isCreateMode) "Save PIN & Open" else "Unlock with PIN", fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = onBack) { Text("Back to Bondhu") }
    }
}

@Composable
private fun GeneralSettingsTab(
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
    var biometricEnabled by remember { mutableStateOf(engine.prefs.biometricEnabled) }
    var emergencyName by remember { mutableStateOf(engine.prefs.emergencyContactName) }
    var emergencyPhone by remember { mutableStateOf(engine.prefs.emergencyContactPhone) }
    var savedMsg by remember { mutableStateOf("") }

    // In-app updater state
    var updateUrl by remember { mutableStateOf(engine.prefs.updateManifestUrl) }
    var updateStatus by remember { mutableStateOf("") }
    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var isDownloading by remember { mutableStateOf(false) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }

    SectionCard("Language (Bengali / English / Banglish)") {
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

    SectionCard("Phase 2: Calls, Messages & WhatsApp") {
        val notifOn = BondhuNotificationListener.isEnabled(context)
        val helperOn = BondhuAccessibilityService.isEnabled(context)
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
            onClick = {
                context.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (notifOn) "Message Reader: ON ✓" else "Enable Offline Message Reader")
        }
        OutlinedButton(
            onClick = {
                context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (helperOn) "WhatsApp Auto-Tap Helper: ON ✓" else "Optional: WhatsApp Auto-Tap Helper")
        }
        Text(
            "Accessibility helper is strictly limited to WhatsApp and only runs for 12s after you confirm Yes.",
            style = MaterialTheme.typography.labelMedium,
            color = BondhuColors.MutedInk
        )
    }

    SectionCard("Emergency Family Contact") {
        OutlinedTextField(
            value = emergencyName,
            onValueChange = { emergencyName = it },
            label = { Text("Name (e.g. Debangshu / Didi)") },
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
                engine.prefs.emergencyContactName = emergencyName.trim().ifBlank { "Family" }
                engine.prefs.emergencyContactPhone = emergencyPhone.trim()
                onSettingsChanged()
                savedMsg = "Emergency contact saved offline ✓"
            },
            colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.LeafGreen)
        ) {
            Text("Save Contact")
        }
        if (savedMsg.isNotBlank()) Text(savedMsg, color = BondhuColors.LeafGreen)
    }
}

@Composable
private fun FreeAiTab(engine: BondhuEngine) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var providers by remember { mutableStateOf(engine.vaultStore.loadProviders()) }
    var statusMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = BondhuColors.CalmTealSoft)
    ) {
        Text(
            text = "1 free Gemini key tries all 8 free Gemini models in priority order (skipping limit-hit models automatically), then Groq (~1,000/day free!) and OpenRouter. Keys stay encrypted offline.",
            style = MaterialTheme.typography.bodyMedium,
            color = BondhuColors.Ink,
            modifier = Modifier.padding(14.dp)
        )
    }

    providers.forEachIndexed { index, cfg ->
        SectionCard(cfg.type.displayName) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(cfg.type.keyHint, style = MaterialTheme.typography.labelMedium, color = BondhuColors.MutedInk, modifier = Modifier.weight(1f))
                Switch(
                    checked = cfg.enabled,
                    onCheckedChange = { checked ->
                        val updated = providers.toMutableList()
                        updated[index] = cfg.copy(enabled = checked)
                        providers = updated
                        engine.vaultStore.saveProviders(updated)
                    }
                )
            }
            Text(
                text = "Auto-rotation: ${cfg.type.fallbackModels.joinToString(" → ")}",
                style = MaterialTheme.typography.labelMedium,
                color = BondhuColors.CalmTeal
            )
            OutlinedButton(
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(cfg.type.signupUrl))
                    context.startActivity(intent)
                }
            ) {
                Icon(Icons.Rounded.OpenInBrowser, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Get Free Key (${cfg.type.name})")
            }
            OutlinedTextField(
                value = cfg.apiKey,
                onValueChange = { key ->
                    val updated = providers.toMutableList()
                    updated[index] = cfg.copy(apiKey = key)
                    providers = updated
                    engine.vaultStore.saveProviders(updated)
                },
                label = { Text("Free API Key") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = cfg.model,
                onValueChange = { model ->
                    val updated = providers.toMutableList()
                    updated[index] = cfg.copy(model = model)
                    providers = updated
                    engine.vaultStore.saveProviders(updated)
                },
                label = { Text("Model name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            statusMap = statusMap + (cfg.type.id to "Testing…")
                            val (_, msg) = engine.aiRouter.testProvider(cfg)
                            statusMap = statusMap + (cfg.type.id to msg)
                        }
                    }
                ) {
                    Text("Test Connection")
                }
            }
            statusMap[cfg.type.id]?.let { msg ->
                Text(msg, style = MaterialTheme.typography.labelMedium, color = BondhuColors.CalmTeal)
            }
        }
    }
}

@Composable
private fun OfflineVaultTab(engine: BondhuEngine) {
    var entries by remember { mutableStateOf(engine.vaultStore.loadEntries()) }
    var showAdd by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = BondhuColors.LeafSoft)
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, contentDescription = null, tint = BondhuColors.LeafGreen)
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "Encrypted offline Vault (AES-256). Any matching value is replaced with [PLACEHOLDER] before free AI ever sees a prompt. Never store ATM PINs here.",
                style = MaterialTheme.typography.bodyMedium,
                color = BondhuColors.Ink
            )
        }
    }

    Button(
        onClick = { showAdd = true },
        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.Marigold),
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(Icons.Rounded.Add, contentDescription = null)
        Spacer(modifier = Modifier.width(6.dp))
        Text("Add Vault Item (Name / Phone / Address / ID)")
    }

    entries.forEach { entry ->
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "[${entry.placeholderKey}]",
                        style = MaterialTheme.typography.labelLarge,
                        color = BondhuColors.CalmTeal
                    )
                    Text(entry.label, style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                    Text(
                        text = maskPreview(entry.secretValue),
                        style = MaterialTheme.typography.labelMedium,
                        color = BondhuColors.MutedInk
                    )
                }
                IconButton(onClick = {
                    engine.vaultStore.deleteEntry(entry.id)
                    entries = engine.vaultStore.loadEntries()
                }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = BondhuColors.HelpCoral)
                }
            }
        }
    }

    if (showAdd) {
        val categories = listOf("ADDRESS", "PHONE", "FULL_NAME", "EMAIL", "AADHAAR", "PAN")
        var selectedCat by remember { mutableStateOf("ADDRESS") }
        var label by remember { mutableStateOf("") }
        var secret by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add Encrypted Vault Item") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Placeholder: [${engine.vaultStore.nextPlaceholderKey(selectedCat)}]", color = BondhuColors.CalmTeal)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        categories.take(3).forEach { cat ->
                            FilterChip(selected = selectedCat == cat, onClick = { selectedCat = cat }, label = { Text(cat.take(5)) })
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        categories.drop(3).forEach { cat ->
                            FilterChip(selected = selectedCat == cat, onClick = { selectedCat = cat }, label = { Text(cat.take(5)) })
                        }
                    }
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = { Text("Friendly label (e.g. Home Address)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = { Text("Real private value (stays offline)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (label.isNotBlank() && secret.isNotBlank()) {
                        engine.vaultStore.upsertEntry(
                            placeholderKey = engine.vaultStore.nextPlaceholderKey(selectedCat),
                            label = label,
                            category = selectedCat,
                            secretValue = secret
                        )
                        entries = engine.vaultStore.loadEntries()
                        showAdd = false
                    }
                }) { Text("Save Offline") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ActivityHistoryTab(engine: BondhuEngine) {
    var items by remember { mutableStateOf(engine.logsStore.loadActivity()) }
    val fmt = remember { SimpleDateFormat("dd MMM, h:mm a", Locale.ENGLISH) }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Recent Activity (${items.size})", style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = {
            engine.logsStore.clearActivity()
            items = emptyList()
        }) { Text("Clear") }
    }

    if (items.isEmpty()) {
        Text("Nothing logged yet.", color = BondhuColors.MutedInk)
    } else {
        items.forEach { log ->
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard)) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                    Text("${fmt.format(Date(log.timestampMs))} • ${log.source}", style = MaterialTheme.typography.labelMedium, color = BondhuColors.MarigoldDark)
                    Text(log.summary, style = MaterialTheme.typography.bodyMedium, color = BondhuColors.Ink)
                }
            }
        }
    }
}

@Composable
private fun OnlineAuditTab(engine: BondhuEngine) {
    var items by remember { mutableStateOf(engine.logsStore.loadNetworkAudit()) }
    val fmt = remember { SimpleDateFormat("dd MMM, h:mm:ss a", Locale.ENGLISH) }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = BondhuColors.WarmPeach)
    ) {
        Text(
            text = "What Went Online? Every single prompt sent to any free AI server is recorded here verbatim (after PrivacyGatekeeper masking) so you can verify zero IDs, phone numbers, or OTPs leaked.",
            style = MaterialTheme.typography.bodyMedium,
            color = BondhuColors.Ink,
            modifier = Modifier.padding(14.dp)
        )
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Outgoing Calls (${items.size})", style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = {
            engine.logsStore.clearNetworkAudit()
            items = emptyList()
        }) { Text("Clear") }
    }

    if (items.isEmpty()) {
        Text("Zero data has been sent online yet. ✨", color = BondhuColors.LeafGreen)
    } else {
        items.forEach { entry ->
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard)) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "${fmt.format(Date(entry.timestampMs))} • ${entry.provider} (${entry.status})",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (entry.status == "ERROR") BondhuColors.HelpCoral else BondhuColors.CalmTeal
                    )
                    if (entry.redactionCount > 0) {
                        Text(
                            text = "🛡 Redacted ${entry.redactionCount} sensitive item(s) before sending",
                            style = MaterialTheme.typography.labelMedium,
                            color = BondhuColors.LeafGreen
                        )
                    }
                    Text(entry.sanitizedPayload, style = MaterialTheme.typography.bodyMedium, color = BondhuColors.Ink)
                }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
            content()
        }
    }
}

private fun maskPreview(secret: String): String =
    if (secret.length <= 4) "••••" else "•••• ${secret.takeLast(4)}"

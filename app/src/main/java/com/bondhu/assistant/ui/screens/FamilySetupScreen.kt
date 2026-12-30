package com.bondhu.assistant.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.CreditCard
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import com.bondhu.assistant.core.BondhuEngine
import com.bondhu.assistant.model.EmergencyContact
import com.bondhu.assistant.model.LanguagePref
import com.bondhu.assistant.model.ListeningMode
import com.bondhu.assistant.model.VaultCard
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
    val tabs = listOf("General", "Bills", "Free AI", "Vault", "History", "Online Log")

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
            // v3.0: Loud Vault Keystore warning (never silently lose encrypted entries/keys!)
            val vaultErr = com.bondhu.assistant.security.CryptoVault.lastDecryptError
            if (vaultErr != null) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = BondhuColors.HelpCoralSoft),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("⚠ Vault Recovery Warning", fontWeight = FontWeight.Bold, color = BondhuColors.HelpCoral)
                        Text(vaultErr, style = MaterialTheme.typography.bodySmall, color = BondhuColors.Ink)
                        TextButton(onClick = { com.bondhu.assistant.security.CryptoVault.clearDecryptError() }) {
                            Text("Dismiss")
                        }
                    }
                }
            }
            when (selectedTab) {
                0 -> GeneralSettingsTab(activity, engine, onSettingsChanged)
                1 -> HouseholdBillsTab(engine)
                2 -> FreeAiTab(engine)
                3 -> OfflineVaultTab(engine)
                4 -> ActivityHistoryTab(engine)
                5 -> OnlineAuditTab(engine)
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
    var useGroqWhisper by remember { mutableStateOf(engine.prefs.useGroqWhisper) }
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
            "Phase 4 Safety: Official apps only • Card stays 100% offline • No auto-retry • COD fee warnings • OTP always asks first.",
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

    SectionCard("Phase 2: Calls, Messages & WhatsApp") {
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
            Text(if (helperOn) "Auto-Tap Helper: ON ✓" else "Enable Auto-Tap Helper (All Apps)")
        }
        if (helperOn) {
            OutlinedButton(
                onClick = {
                    com.bondhu.assistant.accessibility.BondhuAccessibilityService.instance?.pauseForBanking()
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

@Composable
private fun FreeAiTab(engine: BondhuEngine) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var providers by remember { mutableStateOf(engine.vaultStore.loadProviders()) }
    var keyDrafts by remember {
        mutableStateOf(
            providers.associate { cfg ->
                val list = cfg.allKeys().toMutableList()
                if (list.isEmpty()) list.add("")
                cfg.type.id to list.toList()
            }
        )
    }
    var keyStatusMap by remember { mutableStateOf<Map<String, Pair<Boolean, String>>>(emptyMap()) }
    var usage by remember { mutableStateOf(engine.usageTracker.snapshot()) }

    fun saveKeyList(providerIndex: Int, newList: List<String>) {
        val cfg = providers[providerIndex]
        keyDrafts = keyDrafts + (cfg.type.id to newList)
        val clean = newList.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val updated = providers.toMutableList()
        updated[providerIndex] = cfg.copy(
            apiKey = clean.getOrNull(0).orEmpty(),
            backupApiKey = clean.getOrNull(1).orEmpty(),
            apiKeys = clean
        )
        providers = updated
        engine.vaultStore.saveProviders(updated)
    }

    SectionCard("Today's Usage & Limit Tracker (${usage.dateKey})") {
        val minUsed = "%.1f".format(usage.whisperSeconds / 60f)
        val pctCalls = (usage.whisperCalls.coerceAtMost(100))
        Text("• Groq Whisper voice: ${usage.whisperCalls} / 100 calls (${"%.1f".format(usage.whisperSeconds)}s = $minUsed min / 120 min)", style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(progress = { (pctCalls / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = BondhuColors.CalmTeal)
        Text("• Groq Chat: ${usage.groqChatCalls} / 1,000 calls", style = MaterialTheme.typography.bodyMedium)
        Text("• Gemini Chat: ${usage.geminiCalls} calls today (rotates 8 models)", style = MaterialTheme.typography.bodyMedium)
        Text("• OpenRouter: ${usage.openRouterCalls} / 50 calls", style = MaterialTheme.typography.bodyMedium)
        Text("• Offline commands saved: ${usage.offlineSavedCalls} (₹0, 0 limits used!)", style = MaterialTheme.typography.bodyMedium, color = BondhuColors.LeafGreen)
        Text(
            "Tip: At ~6s per voice command, 1 free Groq key ≈ 10 min of commands/day. Add a 2nd account's Backup Key below to double it!",
            style = MaterialTheme.typography.labelMedium,
            color = BondhuColors.MutedInk
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { usage = engine.usageTracker.snapshot() }) { Text("Refresh") }
            TextButton(onClick = {
                engine.usageTracker.resetToday()
                usage = engine.usageTracker.snapshot()
            }) { Text("Reset Counter") }
        }
    }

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
            val keysForProvider = keyDrafts[cfg.type.id] ?: listOf("")
            keysForProvider.forEachIndexed { kIdx, keyVal ->
                val statusKey = "${cfg.type.id}_$kIdx"
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = keyVal,
                            onValueChange = { next ->
                                val mut = keysForProvider.toMutableList()
                                mut[kIdx] = next
                                saveKeyList(index, mut)
                            },
                            label = { Text("API Key #${kIdx + 1}") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    keyStatusMap = keyStatusMap + (statusKey to (true to "Key #${kIdx + 1}: Testing…"))
                                    val result = engine.aiRouter.testSingleKey(cfg.type, cfg.model, keyVal, kIdx + 1)
                                    keyStatusMap = keyStatusMap + (statusKey to result)
                                }
                            }
                        ) {
                            Text("Test", maxLines = 1)
                        }
                        IconButton(
                            onClick = {
                                val mut = keysForProvider.toMutableList()
                                if (mut.size > 1) {
                                    mut.removeAt(kIdx)
                                } else {
                                    mut[0] = ""
                                }
                                // Clear stale status lines for shifted indices cleanly
                                keyStatusMap = keyStatusMap.filterKeys { !it.startsWith("${cfg.type.id}_") }
                                saveKeyList(index, mut)
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = "Remove key",
                                tint = BondhuColors.HelpCoral
                            )
                        }
                    }
                    keyStatusMap[statusKey]?.let { (ok, msg) ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (msg.endsWith("Testing…")) BondhuColors.MutedInk
                            else if (ok) BondhuColors.LeafGreen
                            else BondhuColors.HelpCoral
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        saveKeyList(index, keysForProvider + "")
                    }
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Key")
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            keysForProvider.forEachIndexed { kIdx, keyVal ->
                                if (keyVal.isNotBlank()) {
                                    val sk = "${cfg.type.id}_$kIdx"
                                    keyStatusMap = keyStatusMap + (sk to (true to "Key #${kIdx + 1}: Testing…"))
                                    val res = engine.aiRouter.testSingleKey(cfg.type, cfg.model, keyVal, kIdx + 1)
                                    keyStatusMap = keyStatusMap + (sk to res)
                                }
                            }
                        }
                    }
                ) {
                    Text("Test All")
                }
            }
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
        }
    }
}

@Composable
private fun OfflineVaultTab(engine: BondhuEngine) {
    var entries by remember { mutableStateOf(engine.vaultStore.loadEntries()) }
    var cards by remember { mutableStateOf(engine.vaultStore.loadCards()) }
    var showAdd by remember { mutableStateOf(false) }
    var showAddCard by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = BondhuColors.LeafSoft)
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, contentDescription = null, tint = BondhuColors.LeafGreen)
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "Encrypted offline Vault (AES-256). Real values NEVER leave this phone for free AI. Never store physical ATM PINs.",
                style = MaterialTheme.typography.bodyMedium,
                color = BondhuColors.Ink
            )
        }
    }

    // Encrypted 2-Card Vault (Credit / Debit — NO ATM PIN!)
    SectionCard("Saved Cards (Max 2 • Encrypted Offline)") {
        Text(
            "Only used after you confirm 'Yes' on official sources. Physical ATM PIN is never stored.",
            style = MaterialTheme.typography.labelMedium,
            color = BondhuColors.MutedInk
        )
        cards.forEach { card ->
            Card(colors = CardDefaults.cardColors(containerColor = BondhuColors.CreamBg)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.CreditCard, contentDescription = null, tint = BondhuColors.CalmTeal)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${card.nickname} • ${card.cardType}", style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                        Text(
                            "${card.bankName} • •••• ${card.cardNumber.takeLast(4)} • Exp ${card.expiry}",
                            style = MaterialTheme.typography.labelMedium,
                            color = BondhuColors.MutedInk
                        )
                    }
                    IconButton(onClick = {
                        val updated = cards.filterNot { it.id == card.id }
                        cards = updated
                        engine.vaultStore.saveCards(updated)
                    }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete card", tint = BondhuColors.HelpCoral)
                    }
                }
            }
        }
        if (cards.size < 2) {
            OutlinedButton(
                onClick = { showAddCard = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Add Credit / Debit Card (${cards.size}/2)")
            }
        }
    }

    if (showAddCard) {
        var cardType by remember { mutableStateOf("DEBIT") }
        var nickname by remember { mutableStateOf("") }
        var bankName by remember { mutableStateOf("") }
        var holderName by remember { mutableStateOf("") }
        var cardNumber by remember { mutableStateOf("") }
        var expiry by remember { mutableStateOf("") }
        var cvv by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddCard = false },
            title = { Text("Add Card (Encrypted Offline)") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = cardType == "DEBIT", onClick = { cardType = "DEBIT" }, label = { Text("Debit Card") })
                        FilterChip(selected = cardType == "CREDIT", onClick = { cardType = "CREDIT" }, label = { Text("Credit Card") })
                    }
                    OutlinedTextField(value = nickname, onValueChange = { nickname = it }, label = { Text("Nickname (e.g. Baba HDFC)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = bankName, onValueChange = { bankName = it }, label = { Text("Bank name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = holderName, onValueChange = { holderName = it }, label = { Text("Name on card") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = cardNumber, onValueChange = { cardNumber = it.filter { c -> c.isDigit() }.take(19) }, label = { Text("Card number") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = expiry, onValueChange = { expiry = it.take(5) }, label = { Text("MM/YY") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = cvv, onValueChange = { cvv = it.filter { c -> c.isDigit() }.take(4) }, label = { Text("CVV") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Text("Never enter your physical ATM PIN here.", style = MaterialTheme.typography.labelMedium, color = BondhuColors.HelpCoral)
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (cardNumber.length >= 12 && expiry.isNotBlank() && cvv.length >= 3) {
                        val updated = cards + VaultCard(
                            id = java.util.UUID.randomUUID().toString(),
                            nickname = nickname.ifBlank { "$bankName $cardType" },
                            bankName = bankName,
                            cardType = cardType,
                            holderName = holderName,
                            cardNumber = cardNumber,
                            expiry = expiry,
                            cvv = cvv
                        )
                        cards = updated
                        engine.vaultStore.saveCards(updated)
                        showAddCard = false
                    }
                }) { Text("Save Card Offline") }
            },
            dismissButton = { TextButton(onClick = { showAddCard = false }) { Text("Cancel") } }
        )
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
    val context = LocalContext.current
    var items by remember { mutableStateOf(engine.logsStore.loadActivity()) }
    var copiedMsg by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("dd MMM, h:mm:ss a", Locale.ENGLISH) }

    val fullText = remember(items) {
        items.joinToString("\n") { log ->
            "[${fmt.format(Date(log.timestampMs))}] [${log.source}] ${log.summary}"
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Recent Activity (${items.size})", style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = {
            engine.logsStore.clearActivity()
            items = emptyList()
            copiedMsg = ""
        }) { Text("Clear") }
    }

    if (items.isNotEmpty()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Bondhu Activity Log", fullText))
                    copiedMsg = "Copied all ${items.size} entries! Paste anywhere to send."
                },
                modifier = Modifier.weight(1f)
            ) { Text("Copy All") }
            OutlinedButton(
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Bondhu Activity History")
                        putExtra(Intent.EXTRA_TEXT, fullText)
                    }
                    context.startActivity(Intent.createChooser(send, "Share Activity Log"))
                },
                modifier = Modifier.weight(1f)
            ) { Text("Share") }
        }
        if (copiedMsg.isNotBlank()) {
            Text(copiedMsg, style = MaterialTheme.typography.labelMedium, color = BondhuColors.LeafGreen)
        }
    }

    if (items.isEmpty()) {
        Text("Nothing logged yet.", color = BondhuColors.MutedInk)
    } else {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    }
}

@Composable
private fun OnlineAuditTab(engine: BondhuEngine) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(engine.logsStore.loadNetworkAudit()) }
    var copiedMsg by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("dd MMM, h:mm:ss a", Locale.ENGLISH) }

    val fullText = remember(items) {
        items.joinToString("\n\n---\n") { e ->
            "[${fmt.format(Date(e.timestampMs))}] ${e.provider} | ${e.model} | ${e.status} (redacted=${e.redactionCount})\n${e.sanitizedPayload}"
        }
    }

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
            copiedMsg = ""
        }) { Text("Clear") }
    }

    if (items.isNotEmpty()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Bondhu Online Log", fullText))
                    copiedMsg = "Copied all ${items.size} entries! Paste anywhere to send."
                },
                modifier = Modifier.weight(1f)
            ) { Text("Copy All") }
            OutlinedButton(
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Bondhu Online Audit Log")
                        putExtra(Intent.EXTRA_TEXT, fullText)
                    }
                    context.startActivity(Intent.createChooser(send, "Share Online Log"))
                },
                modifier = Modifier.weight(1f)
            ) { Text("Share") }
        }
        if (copiedMsg.isNotBlank()) {
            Text(copiedMsg, style = MaterialTheme.typography.labelMedium, color = BondhuColors.LeafGreen)
        }
    }

    if (items.isEmpty()) {
        Text("Zero data has been sent online yet. ✨", color = BondhuColors.LeafGreen)
    } else {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

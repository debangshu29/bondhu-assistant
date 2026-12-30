package com.bondhu.assistant.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.bondhu.assistant.R
import com.bondhu.assistant.core.BondhuEngine
import com.bondhu.assistant.security.BiometricHelper
import com.bondhu.assistant.security.CryptoVault
import com.bondhu.assistant.ui.theme.BondhuColors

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
    val tabs = listOf(
        stringResource(R.string.tab_general),
        stringResource(R.string.tab_bills),
        stringResource(R.string.tab_free_ai),
        stringResource(R.string.tab_vault),
        stringResource(R.string.tab_history),
        stringResource(R.string.tab_online_log)
    )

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
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = BondhuColors.Ink
                )
            }
            Text(
                stringResource(R.string.family_setup_title),
                style = MaterialTheme.typography.headlineSmall,
                color = BondhuColors.Ink
            )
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
            val vaultErr = CryptoVault.lastDecryptError
            if (vaultErr != null) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = BondhuColors.HelpCoralSoft),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            "⚠ ${stringResource(R.string.vault_warning_title)}",
                            fontWeight = FontWeight.Bold,
                            color = BondhuColors.HelpCoral
                        )
                        Text(vaultErr, style = MaterialTheme.typography.bodySmall, color = BondhuColors.Ink)
                        TextButton(onClick = { CryptoVault.clearDecryptError() }) {
                            Text(stringResource(R.string.action_dismiss))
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
    val shortErr = stringResource(R.string.pin_err_short)
    val wrongErr = stringResource(R.string.pin_err_wrong)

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
            text = stringResource(if (isCreateMode) R.string.pin_create_title else R.string.pin_enter_title),
            style = MaterialTheme.typography.headlineMedium,
            color = BondhuColors.Ink
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(if (isCreateMode) R.string.pin_create_desc else R.string.pin_enter_desc),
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
                Text(stringResource(R.string.pin_biometric_btn), fontWeight = FontWeight.SemiBold, color = BondhuColors.CalmTeal)
            }
        }
        Spacer(modifier = Modifier.height(18.dp))
        OutlinedTextField(
            value = pin,
            onValueChange = { if (it.length <= 8) pin = it.filter { c -> c.isDigit() } },
            label = { Text(stringResource(R.string.pin_label)) },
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
                    error = if (isCreateMode) shortErr else wrongErr
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.Marigold)
        ) {
            Text(
                stringResource(if (isCreateMode) R.string.pin_save_open else R.string.pin_unlock_btn),
                fontWeight = FontWeight.Bold
            )
        }
        TextButton(onClick = onBack) { Text(stringResource(R.string.pin_back_to_bondhu)) }
    }
}

@Composable
internal fun SectionCard(title: String, content: @Composable () -> Unit) {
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

internal fun maskPreview(secret: String): String =
    if (secret.length <= 4) "••••" else "•••• ${secret.takeLast(4)}"

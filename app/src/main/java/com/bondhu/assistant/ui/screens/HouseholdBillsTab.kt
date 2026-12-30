package com.bondhu.assistant.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.bondhu.assistant.R
import com.bondhu.assistant.core.BondhuEngine
import com.bondhu.assistant.core.PhoneEnvironmentInspector
import com.bondhu.assistant.model.BillCategory
import com.bondhu.assistant.model.BillingCycle
import com.bondhu.assistant.model.HouseholdBillProfile
import com.bondhu.assistant.reminders.BillAlarmScheduler
import com.bondhu.assistant.ui.theme.BondhuColors
import java.util.UUID

/**
 * Dynamic, offline-encrypted Household Bills & Official Apps manager (Family Setup -> Bills).
 * - Shows auto-detected SIM carrier & installed official apps (no more guessing Google Pay!)
 * - Supports Monthly/Quarterly toggle (e.g. WBSEDCL), Jio AirFiber, LPG, FASTag, Credit Card,
 *   10-min groceries/medicines, Health Insurance (auto-debit info), yearly Income Tax reminder,
 *   and optional dormant LIC Premium ready whenever needed later.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HouseholdBillsTab(engine: BondhuEngine) {
    val context = LocalContext.current
    val env = remember { PhoneEnvironmentInspector.inspect(context) }
    var bills by remember { mutableStateOf(engine.vaultStore.loadHouseholdBills()) }
    var editingBill by remember { mutableStateOf<HouseholdBillProfile?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    fun persist(updated: List<HouseholdBillProfile>) {
        bills = updated
        engine.vaultStore.saveHouseholdBills(updated)
        BillAlarmScheduler.syncAll(context, updated)
    }

    // Check Samsung / Android battery optimization so One UI stops killing Bondhu in the background!
    val pm = remember { context.getSystemService(PowerManager::class.java) }
    val ignoringBattery = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
        } else true
    }
    if (!ignoringBattery) {
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = BondhuColors.HelpCoralSoft),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Battery Saver Warning (Samsung / One UI)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = BondhuColors.HelpCoral
                )
                Text(
                    "Set Bondhu battery usage to Unrestricted so Android doesn't kill the Floating Button or Bill Alarms in the background.",
                    style = MaterialTheme.typography.bodySmall,
                    color = BondhuColors.Ink
                )
                OutlinedButton(
                    onClick = {
                        try {
                            val i = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(i)
                        } catch (_: Exception) {
                        }
                    }
                ) {
                    Text("Open Battery Settings")
                }
            }
        }
    }

    // Top live detector card
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Phone & Official Apps Detected",
                style = MaterialTheme.typography.titleMedium,
                color = BondhuColors.Ink,
                fontWeight = FontWeight.Bold
            )
            Text(
                "SIM Carrier: ${env.simCarrier}",
                style = MaterialTheme.typography.bodyMedium,
                color = BondhuColors.Ink
            )
            Text(
                "Recharge App: ${env.bestRechargeApp?.second ?: "Not installed (install MyJio / Airtel Thanks / Vi)"}",
                style = MaterialTheme.typography.bodyMedium,
                color = BondhuColors.MutedInk
            )
            Text(
                "BBPS Bill Hub (Debit Card + OTP): ${env.bestBbpsBillHub?.second ?: "Not installed (MyJio / Airtel Thanks recommended)"}",
                style = MaterialTheme.typography.bodyMedium,
                color = BondhuColors.MutedInk
            )
            val appNames = if (env.installedTrustedApps.isEmpty()) {
                "None detected yet on this device"
            } else {
                env.installedTrustedApps.joinToString(", ") { it.second }
            }
            Text(
                "Detected Apps (all non-banking apps): $appNames",
                style = MaterialTheme.typography.bodySmall,
                color = BondhuColors.MarigoldDark
            )
            Text(
                "How this helps: When you save a Mobile Number or Consumer ID below (encrypted on-phone), Bondhu checks that the app screen (MyJio, WBSEDCL, Indane, etc.) MATCHES your saved ID before paying — without ever sending the full ID to AI!",
                style = MaterialTheme.typography.bodySmall,
                color = BondhuColors.MutedInk
            )
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Household Bills",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = BondhuColors.Ink,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Button(
            onClick = { showAddDialog = true },
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.Marigold)
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null)
            Spacer(modifier = Modifier.width(4.dp))
            Text("Add Bill", maxLines = 1, softWrap = false)
        }
    }

    bills.forEach { bill ->
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (bill.enabled) BondhuColors.SoftCard else BondhuColors.CreamBg
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            bill.nickname,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (bill.enabled) BondhuColors.Ink else BondhuColors.MutedInk
                        )
                        Text(
                            buildString {
                                append(bill.category.displayName)
                                append(" • ${bill.billingCycle.label}")
                                if (!bill.enabled) append(" • Inactive")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = BondhuColors.MutedInk
                        )
                    }
                    Switch(
                        checked = bill.enabled,
                        onCheckedChange = { checked ->
                            persist(bills.map { if (it.id == bill.id) it.copy(enabled = checked) else it })
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = BondhuColors.CalmTeal)
                    )
                }

                val meta = buildString {
                    if (bill.provider.isNotBlank()) append("Provider: ${bill.provider}")
                    if (bill.consumerId.isNotBlank()) {
                        if (isNotEmpty()) append(" • ")
                        append("ID: ${bill.maskedConsumerSummary()}")
                    }
                    if (bill.typicalAmountRs != null) {
                        if (isNotEmpty()) append(" • ")
                        append("~₹${bill.typicalAmountRs}")
                    }
                    if (bill.dueMonth != null && bill.dueDay != null) {
                        if (isNotEmpty()) append(" • ")
                        append("Due: ${bill.dueDay}/${bill.dueMonth}")
                    } else if (bill.dueDay != null) {
                        if (isNotEmpty()) append(" • ")
                        append("Due day: ${bill.dueDay}")
                    }
                }
                if (meta.isNotBlank()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = BondhuColors.Ink)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (bill.category == BillCategory.ELECTRICITY) {
                        FilterChip(
                            selected = bill.billingCycle == BillingCycle.MONTHLY,
                            onClick = {
                                persist(bills.map { if (it.id == bill.id) it.copy(billingCycle = BillingCycle.MONTHLY) else it })
                            },
                            label = { Text("Monthly") }
                        )
                        FilterChip(
                            selected = bill.billingCycle == BillingCycle.QUARTERLY,
                            onClick = {
                                persist(bills.map { if (it.id == bill.id) it.copy(billingCycle = BillingCycle.QUARTERLY) else it })
                            },
                            label = { Text("Quarterly") }
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(onClick = { editingBill = bill }) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit", tint = BondhuColors.MarigoldDark)
                    }
                    IconButton(onClick = { persist(bills.filterNot { it.id == bill.id }) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = BondhuColors.HelpCoral)
                    }
                }
            }
        }
    }

    if (editingBill != null) {
        BillEditorDialog(
            initial = editingBill!!,
            onDismiss = { editingBill = null },
            onSave = { updated ->
                persist(bills.map { if (it.id == updated.id) updated else it })
                editingBill = null
            }
        )
    }

    if (showAddDialog) {
        val blank = HouseholdBillProfile(
            id = UUID.randomUUID().toString(),
            nickname = "",
            category = BillCategory.MOBILE_PREPAID,
            provider = "",
            billingCycle = BillingCycle.MONTHLY,
            enabled = true
        )
        BillEditorDialog(
            initial = blank,
            onDismiss = { showAddDialog = false },
            onSave = { created ->
                persist(bills + created.copy(nickname = created.nickname.ifBlank { created.category.displayName }))
                showAddDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BillEditorDialog(
    initial: HouseholdBillProfile,
    onDismiss: () -> Unit,
    onSave: (HouseholdBillProfile) -> Unit
) {
    var nickname by remember { mutableStateOf(initial.nickname) }
    var category by remember { mutableStateOf(initial.category) }
    var provider by remember { mutableStateOf(initial.provider) }
    var consumerId by remember { mutableStateOf(initial.consumerId) }
    var phone by remember { mutableStateOf(initial.registeredPhone) }
    var cycle by remember { mutableStateOf(initial.billingCycle) }
    var amountText by remember { mutableStateOf(initial.typicalAmountRs?.toString().orEmpty()) }
    var dueDayText by remember { mutableStateOf(initial.dueDay?.toString().orEmpty()) }
    var dueMonthText by remember { mutableStateOf(initial.dueMonth?.toString().orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BondhuColors.SoftCard,
        title = { Text(if (initial.nickname.isBlank()) "Add Household Bill" else "Edit Bill") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it },
                    label = { Text("Label (e.g. Baba's Jio / Home WBSEDCL)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Category", style = MaterialTheme.typography.labelMedium, color = BondhuColors.MutedInk)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        BillCategory.MOBILE_PREPAID to "Mobile",
                        BillCategory.BROADBAND_AIRFIBER to "AirFiber",
                        BillCategory.ELECTRICITY to "Electricity",
                        BillCategory.GAS_LPG to "LPG Gas",
                        BillCategory.CREDIT_CARD_BILL to "Card Bill",
                        BillCategory.FASTAG to "FASTag",
                        BillCategory.LIC to "LIC",
                        BillCategory.INCOME_TAX to "ITR"
                    ).forEach { (cat, shortLabel) ->
                        FilterChip(
                            selected = category == cat,
                            onClick = {
                                category = cat
                                cycle = cat.defaultCycle
                            },
                            label = { Text(shortLabel) }
                        )
                    }
                }
                OutlinedTextField(
                    value = provider,
                    onValueChange = { provider = it },
                    label = { Text("Provider (e.g. Jio, WBSEDCL, Indane)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = consumerId,
                    onValueChange = { consumerId = it },
                    label = { Text("Consumer / Account / Policy ID (Offline Encrypted)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Registered Mobile (Optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Billing Cycle — how often this bill comes (e.g. Monthly for Mobile/AirFiber, Monthly or Quarterly for Electricity, Yearly for ITR).",
                    style = MaterialTheme.typography.labelMedium,
                    color = BondhuColors.MutedInk
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BillingCycle.entries.forEach { c ->
                        FilterChip(
                            selected = cycle == c,
                            onClick = { cycle = c },
                            label = { Text(c.label) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Typical ₹") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = dueDayText,
                        onValueChange = { dueDayText = it.filter { ch -> ch.isDigit() }.take(2) },
                        label = { Text("Due Day") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    if (cycle == BillingCycle.YEARLY) {
                        OutlinedTextField(
                            value = dueMonthText,
                            onValueChange = { dueMonthText = it.filter { ch -> ch.isDigit() }.take(2) },
                            label = { Text("Month") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initial.copy(
                            nickname = nickname.trim().ifBlank { category.displayName },
                            category = category,
                            provider = provider.trim(),
                            consumerId = consumerId.trim(),
                            registeredPhone = phone.trim(),
                            billingCycle = cycle,
                            typicalAmountRs = amountText.toIntOrNull()?.takeIf { it > 0 },
                            dueDay = dueDayText.toIntOrNull()?.takeIf { it in 1..28 },
                            dueMonth = dueMonthText.toIntOrNull()?.takeIf { it in 1..12 },
                            reminderOnly = category.defaultReminderOnly
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.Marigold)
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

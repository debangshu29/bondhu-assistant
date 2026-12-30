package com.bondhu.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Shield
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.bondhu.assistant.R
import com.bondhu.assistant.core.BondhuEngine
import com.bondhu.assistant.model.VaultCard
import com.bondhu.assistant.ui.theme.BondhuColors

@Composable
internal fun OfflineVaultTab(engine: BondhuEngine) {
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

    SectionCard(stringResource(R.string.sec_saved_cards)) {
        Text(
            "Only used after you confirm 'Yes' on verified apps. Physical ATM PIN is never stored.",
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
            OutlinedButton(onClick = { showAddCard = true }, modifier = Modifier.fillMaxWidth()) {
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
                }) { Text(stringResource(R.string.btn_save_card_offline)) }
            },
            dismissButton = { TextButton(onClick = { showAddCard = false }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }

    Button(
        onClick = { showAdd = true },
        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.Marigold),
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(Icons.Rounded.Add, contentDescription = null)
        Spacer(modifier = Modifier.width(6.dp))
        Text(stringResource(R.string.btn_add_vault_item))
    }

    entries.forEach { entry ->
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("[${entry.placeholderKey}]", style = MaterialTheme.typography.labelLarge, color = BondhuColors.CalmTeal)
                    Text(entry.label, style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                    Text(maskPreview(entry.secretValue), style = MaterialTheme.typography.labelMedium, color = BondhuColors.MutedInk)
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
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.take(3).forEach { cat ->
                            FilterChip(selected = selectedCat == cat, onClick = { selectedCat = cat }, label = { Text(cat.take(5)) })
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.drop(3).forEach { cat ->
                            FilterChip(selected = selectedCat == cat, onClick = { selectedCat = cat }, label = { Text(cat.take(5)) })
                        }
                    }
                    OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Friendly label (e.g. Home Address)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = secret, onValueChange = { secret = it }, label = { Text("Real private value (stays offline)") }, modifier = Modifier.fillMaxWidth())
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
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }
}

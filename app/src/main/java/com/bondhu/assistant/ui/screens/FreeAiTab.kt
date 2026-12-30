package com.bondhu.assistant.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.bondhu.assistant.R
import com.bondhu.assistant.core.BondhuEngine
import com.bondhu.assistant.ui.theme.BondhuColors
import kotlinx.coroutines.launch

@Composable
internal fun FreeAiTab(engine: BondhuEngine) {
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
        val pctCalls = usage.whisperCalls.coerceAtMost(100)
        Text("• Groq Whisper voice: ${usage.whisperCalls} / 100 calls (${"%.1f".format(usage.whisperSeconds)}s = $minUsed min / 120 min)", style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(progress = { (pctCalls / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = BondhuColors.CalmTeal)
        Text("• Groq Chat: ${usage.groqChatCalls} / 1,000 calls", style = MaterialTheme.typography.bodyMedium)
        Text("• Gemini Chat: ${usage.geminiCalls} calls today (rotates live free models)", style = MaterialTheme.typography.bodyMedium)
        Text("• OpenRouter: ${usage.openRouterCalls} / 50 calls", style = MaterialTheme.typography.bodyMedium)
        Text("• Offline commands saved: ${usage.offlineSavedCalls} (₹0, 0 limits used!)", style = MaterialTheme.typography.bodyMedium, color = BondhuColors.LeafGreen)
        Text(
            "Tip: At ~6s per voice command, 1 free Groq key ≈ 10 min of commands/day. Add a 2nd account's Backup Key below to double it!",
            style = MaterialTheme.typography.labelMedium,
            color = BondhuColors.MutedInk
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { usage = engine.usageTracker.snapshot() }) {
                Text(stringResource(R.string.action_refresh))
            }
            TextButton(onClick = {
                engine.usageTracker.resetToday()
                usage = engine.usageTracker.snapshot()
            }) { Text(stringResource(R.string.btn_reset_counter)) }
        }
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = BondhuColors.CalmTealSoft)
    ) {
        Text(
            text = "1 free Gemini key auto-discovers active free models and skips limit-hit models automatically, then falls back to Groq (~1,000/day free!) and OpenRouter. Keys stay encrypted offline.",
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
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cfg.type.signupUrl)))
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
                            Text(stringResource(R.string.action_test), maxLines = 1)
                        }
                        IconButton(
                            onClick = {
                                val mut = keysForProvider.toMutableList()
                                if (mut.size > 1) mut.removeAt(kIdx) else mut[0] = ""
                                keyStatusMap = keyStatusMap.filterKeys { !it.startsWith("${cfg.type.id}_") }
                                saveKeyList(index, mut)
                            }
                        ) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Remove key", tint = BondhuColors.HelpCoral)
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
                OutlinedButton(onClick = { saveKeyList(index, keysForProvider + "") }) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.btn_add_key))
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
                    Text(stringResource(R.string.action_test_all))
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

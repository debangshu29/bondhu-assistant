package com.bondhu.assistant.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import com.bondhu.assistant.R
import com.bondhu.assistant.core.BondhuEngine
import com.bondhu.assistant.ui.theme.BondhuColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ActivityHistoryTab(engine: BondhuEngine) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(engine.logsStore.loadActivity()) }
    var copiedMsg by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("dd MMM, h:mm:ss a", Locale.ENGLISH) }

    val fullText = remember(items) {
        items.joinToString("\n") { log ->
            "[${fmt.format(Date(log.timestampMs))}] [${log.source}] ${log.summary}"
        }
    }

    // Self-Learned App Lessons section (view, delete, or clear — 100% transparent & privacy-scrubbed!)
    var lessons by remember { mutableStateOf(engine.appLessons.allLessons()) }
    if (lessons.isNotEmpty()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Learned Tips (${lessons.size})", style = MaterialTheme.typography.titleMedium, color = BondhuColors.CalmTeal)
            TextButton(onClick = {
                engine.appLessons.clearAll()
                lessons = emptyList()
            }) { Text(stringResource(R.string.action_clear)) }
        }
        lessons.take(15).forEach { l ->
            Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = BondhuColors.CalmTealSoft)) {
                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${l.appLabel} • ${l.kind} (${l.hitCount}×)", style = MaterialTheme.typography.labelMedium, color = BondhuColors.CalmTeal)
                        Text(l.lessonText, style = MaterialTheme.typography.bodySmall, color = BondhuColors.Ink)
                    }
                    TextButton(onClick = {
                        engine.appLessons.deleteLesson(l.id)
                        lessons = engine.appLessons.allLessons()
                    }) { Text(stringResource(R.string.action_delete), color = BondhuColors.HelpCoral) }
                }
            }
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Recent Activity (${items.size})", style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = {
            engine.logsStore.clearActivity()
            items = emptyList()
            copiedMsg = ""
        }) { Text(stringResource(R.string.action_clear)) }
    }

    if (items.isNotEmpty()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Bondhu Activity Log", fullText))
                    copiedMsg = "Copied all ${items.size} entries! Paste anywhere to send."
                },
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.action_copy_all)) }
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
            ) { Text(stringResource(R.string.action_share)) }
        }
        if (copiedMsg.isNotBlank()) {
            Text(copiedMsg, style = MaterialTheme.typography.labelMedium, color = BondhuColors.LeafGreen)
        }
    }

    if (items.isEmpty()) {
        Text(stringResource(R.string.history_empty), color = BondhuColors.MutedInk)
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
internal fun OnlineAuditTab(engine: BondhuEngine) {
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
        }) { Text(stringResource(R.string.action_clear)) }
    }

    if (items.isNotEmpty()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Bondhu Online Log", fullText))
                    copiedMsg = "Copied all ${items.size} entries! Paste anywhere to send."
                },
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.action_copy_all)) }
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
            ) { Text(stringResource(R.string.action_share)) }
        }
        if (copiedMsg.isNotBlank()) {
            Text(copiedMsg, style = MaterialTheme.typography.labelMedium, color = BondhuColors.LeafGreen)
        }
    }

    if (items.isEmpty()) {
        Text(stringResource(R.string.audit_empty), color = BondhuColors.LeafGreen)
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

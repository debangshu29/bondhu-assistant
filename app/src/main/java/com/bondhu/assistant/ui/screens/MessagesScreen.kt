package com.bondhu.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bondhu.assistant.R
import com.bondhu.assistant.model.IncomingMessageItem
import com.bondhu.assistant.notifications.MessageInbox
import com.bondhu.assistant.privacy.ScamCheckResult
import com.bondhu.assistant.privacy.ScamLevel
import com.bondhu.assistant.ui.theme.BondhuColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MessagesScreen(
    listenerEnabled: Boolean,
    onBack: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onReadAllAloud: () -> Unit,
    onReadSingle: (IncomingMessageItem) -> Unit,
    onTestAutoRead: () -> Unit,
    onCheckScam: (text: String, messageId: String?, onResult: (ScamCheckResult) -> Unit) -> Unit,
    onAlertFamily: (reason: String) -> Unit,
    onQueueReply: (sender: String, text: String) -> Unit
) {
    val messages by MessageInbox.messages.collectAsState()
    val fmt = remember { SimpleDateFormat("h:mm a", Locale.ENGLISH) }
    var replyTarget by remember { mutableStateOf<IncomingMessageItem?>(null) }
    var showScamDialog by remember { mutableStateOf(false) }
    var scamDraftText by remember { mutableStateOf("") }
    var scamResult by remember { mutableStateOf<ScamCheckResult?>(null) }
    var scamMessageId by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BondhuColors.CreamBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = BondhuColors.Ink)
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.messages_title), style = MaterialTheme.typography.headlineSmall, color = BondhuColors.Ink)
            }
            if (messages.isNotEmpty()) {
                IconButton(onClick = { MessageInbox.clearAll() }) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear", tint = BondhuColors.MutedInk)
                }
            }
        }

        Text(
            text = "Offline reader + AI Scam Shield — OTP & bank alerts stay private.",
            style = MaterialTheme.typography.labelMedium,
            color = BondhuColors.LeafGreen,
            modifier = Modifier.padding(start = 12.dp, bottom = 12.dp)
        )

        if (!listenerEnabled) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = BondhuColors.WarmPeach)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = BondhuColors.MarigoldDark)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Turn on Message Reader", style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                    }
                    Text(
                        "Allow Bondhu to read incoming WhatsApp & SMS notifications offline so it can speak them aloud and warn about scam messages.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = BondhuColors.Ink
                    )
                    Button(
                        onClick = onOpenListenerSettings,
                        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.Marigold)
                    ) {
                        Text("Enable Notification Access", fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onReadAllAloud,
                modifier = Modifier
                    .weight(1.3f)
                    .height(54.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.CalmTeal)
            ) {
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Read Aloud", fontWeight = FontWeight.Bold, maxLines = 1)
            }
            OutlinedButton(
                onClick = onTestAutoRead,
                modifier = Modifier
                    .weight(0.7f)
                    .height(54.dp),
                shape = RoundedCornerShape(18.dp)
            ) {
                Text("Test", fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = {
                scamDraftText = ""
                scamResult = null
                scamMessageId = null
                showScamDialog = true
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.HelpCoral)
        ) {
            Icon(Icons.Rounded.Shield, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Check Scam / Suspicious Link", fontWeight = FontWeight.Bold, maxLines = 1)
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (messages.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard)
            ) {
                Text(
                    text = "No incoming WhatsApp or SMS messages yet.\nTap 'Check Scam' to paste any suspicious message/link, or tap 'Test' to try safe, OTP, and scam samples!",
                    style = MaterialTheme.typography.bodyLarge,
                    color = BondhuColors.MutedInk,
                    modifier = Modifier.padding(22.dp)
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(messages, key = { it.id }) { msg ->
                    val isScam = msg.scamLevel == ScamLevel.SCAM.name
                    val isSuspicious = msg.scamLevel == ScamLevel.SUSPICIOUS.name
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = when {
                                isScam -> BondhuColors.HelpCoralSoft
                                isSuspicious -> BondhuColors.WarmPeach
                                msg.isSensitiveOtpOrBank -> BondhuColors.WarmPeach
                                !msg.isRead -> BondhuColors.SoftCard
                                else -> BondhuColors.CreamBg
                            }
                        )
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${msg.sender} • ${msg.appName}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = BondhuColors.Ink,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = fmt.format(Date(msg.timestampMs)),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = BondhuColors.MutedInk
                                )
                            }
                            if (isScam || isSuspicious) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (isScam) BondhuColors.HelpCoral else BondhuColors.MarigoldDark
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = Color.White)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isScam) "SCAM WARNING" else "SUSPICIOUS",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                if (msg.scamReason.isNotBlank()) {
                                    Text(
                                        text = msg.scamReason,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isScam) BondhuColors.HelpCoral else BondhuColors.MarigoldDark
                                    )
                                }
                            }
                            if (msg.isSensitiveOtpOrBank) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = BondhuColors.MarigoldDark)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        "Hidden for safety (OTP / Bank alert) — not read aloud.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = BondhuColors.MarigoldDark
                                    )
                                }
                            } else {
                                Text(msg.text, style = MaterialTheme.typography.bodyLarge, color = BondhuColors.Ink)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = { onReadSingle(msg) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Read", maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            scamDraftText = msg.text
                                            scamMessageId = msg.id
                                            scamResult = null
                                            showScamDialog = true
                                            onCheckScam(msg.text, msg.id) { res -> scamResult = res }
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Rounded.Shield, contentDescription = null)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("AI Check", maxLines = 1)
                                    }
                                    if (!isScam && !isSuspicious && msg.appName == "WhatsApp") {
                                        Button(
                                            onClick = { replyTarget = msg },
                                            colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.LeafGreen),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null)
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Reply", maxLines = 1)
                                        }
                                    }
                                }
                                if (isScam || isSuspicious) {
                                    Button(
                                        onClick = {
                                            onAlertFamily("Received suspicious ${msg.appName} message from ${msg.sender}: ${msg.scamReason}")
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.HelpCoral),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Alert Family (Asks Yes/No First)", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showScamDialog) {
        AlertDialog(
            onDismissRequest = { showScamDialog = false },
            title = { Text("Scam & Link Checker") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = scamDraftText,
                        onValueChange = { scamDraftText = it },
                        label = { Text("Paste SMS, WhatsApp message, or link") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val res = scamResult
                    if (res != null) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = when (res.level) {
                                ScamLevel.SCAM -> BondhuColors.HelpCoralSoft
                                ScamLevel.SUSPICIOUS -> BondhuColors.WarmPeach
                                ScamLevel.SAFE -> BondhuColors.LeafSoft
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${res.level.name} (${res.score}/100) ${if (res.checkedByAi) "• AI Verified" else "• Offline check…"}",
                                    fontWeight = FontWeight.Bold,
                                    color = when (res.level) {
                                        ScamLevel.SCAM -> BondhuColors.HelpCoral
                                        ScamLevel.SUSPICIOUS -> BondhuColors.MarigoldDark
                                        ScamLevel.SAFE -> BondhuColors.LeafGreen
                                    }
                                )
                                Text(res.advice, style = MaterialTheme.typography.bodyMedium, color = BondhuColors.Ink)
                                if (res.reasons.isNotEmpty()) {
                                    Text(
                                        res.reasons.joinToString("\n• ", prefix = "• "),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = BondhuColors.MutedInk
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (scamDraftText.isNotBlank()) {
                            onCheckScam(scamDraftText.trim(), scamMessageId) { res ->
                                scamResult = res
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.HelpCoral)
                ) { Text("Check Now") }
            },
            dismissButton = {
                Row {
                    val res = scamResult
                    if (res != null && res.level != ScamLevel.SAFE) {
                        TextButton(onClick = {
                            onAlertFamily("Scam check flagged (${res.level.name}): ${res.reasons.firstOrNull().orEmpty()}")
                            showScamDialog = false
                        }) { Text("Alert Family", color = BondhuColors.HelpCoral) }
                    }
                    TextButton(onClick = { showScamDialog = false }) { Text("Close") }
                }
            }
        )
    }

    val target = replyTarget
    if (target != null) {
        var draft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { replyTarget = null },
            title = { Text("Reply to ${target.sender}") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("Your message (asks Yes/No first)") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (draft.isNotBlank()) {
                        onQueueReply(target.sender, draft.trim())
                        replyTarget = null
                    }
                }) { Text("Confirm Reply") }
            },
            dismissButton = {
                TextButton(onClick = { replyTarget = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

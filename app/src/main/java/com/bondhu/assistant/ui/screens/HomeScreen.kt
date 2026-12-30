package com.bondhu.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bondhu.assistant.R
import com.bondhu.assistant.model.AssistantUiSnapshot
import com.bondhu.assistant.model.BondhuState
import com.bondhu.assistant.model.ReminderItem
import com.bondhu.assistant.ui.mascot.BondhuMascot
import com.bondhu.assistant.ui.theme.BondhuColors

@Composable
fun HomeScreen(
    snapshot: AssistantUiSnapshot,
    nextReminder: ReminderItem?,
    emergencyName: String,
    offlineOnlyMode: Boolean,
    listeningModeLabel: String,
    isBengaliSpeech: Boolean,
    onToggleQuickLanguage: () -> Unit,
    onTalkTap: () -> Unit,
    onDoneTap: () -> Unit,
    onStopTap: () -> Unit,
    onYesTap: () -> Unit,
    onNoTap: () -> Unit,
    onCallFamilyTap: () -> Unit,
    onOpenReminders: () -> Unit,
    onOpenMessages: () -> Unit,
    onOpenLearning: () -> Unit,
    onOpenFamilySetup: () -> Unit,
    onToggleFloating: (Boolean) -> Unit,
    healthWarningText: String? = null,
    onFixHealthWarning: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BondhuColors.CreamBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Minimal warm header with small locked Family Setup button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = stringResource(R.string.home_brand_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = BondhuColors.Ink
                )
                Text(
                    text = if (offlineOnlyMode) "Offline-Only Mode" else listeningModeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (offlineOnlyMode) BondhuColors.LeafGreen else BondhuColors.MutedInk
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1-tap BN / EN quick voice switch right on Home Screen!
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (isBengaliSpeech) BondhuColors.CalmTeal else BondhuColors.Marigold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onToggleQuickLanguage)
                ) {
                    Text(
                        text = if (isBengaliSpeech) "বাংলা" else "EN",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = BondhuColors.WarmPeach,
                    modifier = Modifier.size(48.dp)
                ) {
                    IconButton(onClick = onOpenFamilySetup) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Family Setup",
                            tint = BondhuColors.Ink
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Compact Samsung/OS silent-kill alert directly on Home Screen so parents see it immediately!
        if (!healthWarningText.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = BondhuColors.HelpCoralSoft,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onFixHealthWarning?.invoke() }
            ) {
                Text(
                    text = "⚠ $healthWarningText",
                    style = MaterialTheme.typography.labelLarge,
                    color = BondhuColors.HelpCoral,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }

        // Cute animated Bondhu mascot!
        BondhuMascot(
            state = snapshot.state,
            countdownProgress = snapshot.countdownProgress,
            size = 210.dp,
            onClick = onTalkTap
        )

        // Short calm state badge
        val badgeText = when (snapshot.state) {
            BondhuState.IDLE -> stringResource(R.string.home_tap_to_talk)
            BondhuState.LISTENING -> if (snapshot.countdownSecondsLeft > 0) {
                "Listening… replying in ${snapshot.countdownSecondsLeft}s"
            } else {
                stringResource(R.string.home_listening)
            }
            BondhuState.THINKING -> stringResource(R.string.home_thinking)
            BondhuState.WORKING -> stringResource(R.string.home_working)
            BondhuState.SPEAKING -> stringResource(R.string.home_speaking)
            BondhuState.CONFIRMING -> "Please confirm: Yes or No?"
            BondhuState.ERROR -> "Let's try again"
        }
        Surface(
            shape = RoundedCornerShape(50),
            color = when (snapshot.state) {
                BondhuState.LISTENING -> BondhuColors.CalmTealSoft
                BondhuState.ERROR -> BondhuColors.HelpCoralSoft
                BondhuState.CONFIRMING -> BondhuColors.WarmPeach
                else -> Color(0xFFF6EBDC)
            }
        ) {
            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelLarge,
                color = when (snapshot.state) {
                    BondhuState.LISTENING -> BondhuColors.CalmTeal
                    BondhuState.ERROR -> BondhuColors.HelpCoral
                    else -> BondhuColors.Ink
                },
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp)
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Large readable speech bubble
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (snapshot.heardText.isNotBlank() && snapshot.state == BondhuState.LISTENING) {
                    Text(
                        text = snapshot.heardText,
                        style = MaterialTheme.typography.headlineSmall,
                        color = BondhuColors.CalmTeal,
                        textAlign = TextAlign.Center
                    )
                } else {
                    Text(
                        text = snapshot.replyText,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 29.sp),
                        color = BondhuColors.Ink,
                        textAlign = TextAlign.Center
                    )
                    if (snapshot.heardText.isNotBlank() && snapshot.state != BondhuState.IDLE) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "You: \"${snapshot.heardText}\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = BondhuColors.MutedInk,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Primary action area: Confirm YES/NO, or Listening Done/Stop, or Huge TALK button
        when {
            snapshot.pendingConfirmation != null -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onYesTap,
                        modifier = Modifier
                            .weight(1f)
                            .height(66.dp),
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.LeafGreen)
                    ) {
                        Text("YES / হ্যাঁ", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = onNoTap,
                        modifier = Modifier
                            .weight(1f)
                            .height(66.dp),
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.HelpCoral)
                    ) {
                        Text("NO / না", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            snapshot.state == BondhuState.LISTENING -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onDoneTap,
                        modifier = Modifier
                            .weight(1.3f)
                            .height(66.dp),
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.LeafGreen)
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(26.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Done ✓", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = onStopTap,
                        modifier = Modifier
                            .weight(0.9f)
                            .height(66.dp),
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.HelpCoral)
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stop", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            else -> {
                Button(
                    onClick = onTalkTap,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp),
                    shape = RoundedCornerShape(26.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.Marigold)
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(30.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (snapshot.state == BondhuState.SPEAKING) "Tap to Interrupt" else "Talk • কথা বলুন",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // 2 Big friendly shortcut cards: Reminders & Call Family
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(
                modifier = Modifier
                    .weight(1f)
                    .height(116.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onOpenReminders),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = BondhuColors.LeafSoft)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Alarm,
                        contentDescription = null,
                        tint = BondhuColors.LeafGreen,
                        modifier = Modifier.size(30.dp)
                    )
                    Column {
                        Text("Reminders", style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                        Text(
                            text = nextReminder?.let {
                                val h = if (it.hour == 0) 12 else if (it.hour > 12) it.hour - 12 else it.hour
                                val ap = if (it.hour >= 12) "PM" else "AM"
                                "$h:${"%02d".format(it.minute)} $ap"
                            } ?: "Add medicine",
                            style = MaterialTheme.typography.labelMedium,
                            color = BondhuColors.MutedInk,
                            maxLines = 1
                        )
                    }
                }
            }

            Card(
                modifier = Modifier
                    .weight(1f)
                    .height(116.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onCallFamilyTap),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = BondhuColors.HelpCoralSoft)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Call,
                        contentDescription = null,
                        tint = BondhuColors.HelpCoral,
                        modifier = Modifier.size(30.dp)
                    )
                    Column {
                        Text(stringResource(R.string.home_help_call), style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                        Text(
                            text = emergencyName,
                            style = MaterialTheme.typography.labelMedium,
                            color = BondhuColors.MutedInk,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Phase 2 shortcut row: Messages & Learn
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(
                modifier = Modifier
                    .weight(1f)
                    .height(108.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onOpenMessages),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = BondhuColors.CalmTealSoft)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MarkChatUnread,
                        contentDescription = null,
                        tint = BondhuColors.CalmTeal,
                        modifier = Modifier.size(28.dp)
                    )
                    Column {
                        Text(stringResource(R.string.home_messages), style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                        Text(
                            text = when {
                                snapshot.scamAlertCount > 0 -> "⚠ ${snapshot.scamAlertCount} scam alert"
                                snapshot.unreadMessageCount > 0 -> "${snapshot.unreadMessageCount} new"
                                else -> "Read & Scam Check"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = when {
                                snapshot.scamAlertCount > 0 -> BondhuColors.HelpCoral
                                snapshot.unreadMessageCount > 0 -> BondhuColors.CalmTeal
                                else -> BondhuColors.MutedInk
                            },
                            maxLines = 1
                        )
                    }
                }
            }

            Card(
                modifier = Modifier
                    .weight(1f)
                    .height(108.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onOpenLearning),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = BondhuColors.WarmPeach)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Icon(
                        imageVector = Icons.Rounded.School,
                        contentDescription = null,
                        tint = BondhuColors.MarigoldDark,
                        modifier = Modifier.size(28.dp)
                    )
                    Column {
                        Text(stringResource(R.string.home_learn), style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                        Text(
                            text = stringResource(R.string.home_learn_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            color = BondhuColors.MutedInk,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Cute Floating Character switch card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(BondhuColors.WarmPeach),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Widgets, contentDescription = null, tint = BondhuColors.MarigoldDark)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(stringResource(R.string.home_floating_title), style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                        Text(
                            stringResource(R.string.home_floating_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            color = BondhuColors.MutedInk
                        )
                    }
                }
                Switch(
                    checked = snapshot.isFloatingActive,
                    onCheckedChange = onToggleFloating,
                    colors = SwitchDefaults.colors(checkedTrackColor = BondhuColors.LeafGreen)
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}

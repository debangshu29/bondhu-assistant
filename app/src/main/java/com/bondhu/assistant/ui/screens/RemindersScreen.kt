package com.bondhu.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bondhu.assistant.R
import com.bondhu.assistant.model.ReminderItem
import com.bondhu.assistant.ui.theme.BondhuColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RemindersScreen(
    reminders: List<ReminderItem>,
    onBack: () -> Unit,
    onAdd: (title: String, hour: Int, minute: Int, category: String) -> Unit,
    onDelete: (String) -> Unit,
    onMarkTaken: (String, String) -> Unit,
    onTestSpeak: (String) -> Unit
) {
    var showAdd by remember { mutableStateOf(false) }
    val todayKey = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }

    Scaffold(
        containerColor = BondhuColors.CreamBg,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAdd = true },
                containerColor = BondhuColors.LeafGreen
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add reminder", tint = MaterialTheme.colorScheme.onTertiary)
            }
        }
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = BondhuColors.Ink)
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.reminders_title), style = MaterialTheme.typography.headlineSmall, color = BondhuColors.Ink)
            }
            Text(
                text = "Stored strictly on this phone — never sent online.",
                style = MaterialTheme.typography.labelMedium,
                color = BondhuColors.LeafGreen,
                modifier = Modifier.padding(start = 12.dp, bottom = 14.dp)
            )

            if (reminders.isEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard)
                ) {
                    Text(
                        text = "No reminders yet.\nTap + to add a medicine or doctor reminder, or say:\n\"Remind me medicine at 8 PM\".",
                        style = MaterialTheme.typography.bodyLarge,
                        color = BondhuColors.MutedInk,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(reminders, key = { it.id }) { item ->
                        val h = if (item.hour == 0) 12 else if (item.hour > 12) item.hour - 12 else item.hour
                        val ampm = if (item.hour >= 12) "PM" else "AM"
                        val takenToday = item.lastTakenDate == todayKey
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (takenToday) BondhuColors.LeafSoft else BondhuColors.SoftCard
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "$h:${"%02d".format(item.minute)} $ampm",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = BondhuColors.MarigoldDark,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(item.title, style = MaterialTheme.typography.titleMedium, color = BondhuColors.Ink)
                                    if (takenToday) {
                                        Text("Done today ✓", style = MaterialTheme.typography.labelMedium, color = BondhuColors.LeafGreen)
                                    }
                                }
                                IconButton(onClick = { onTestSpeak(item.title) }) {
                                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "Speak", tint = BondhuColors.CalmTeal)
                                }
                                IconButton(onClick = { onMarkTaken(item.id, todayKey) }) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = "Mark done", tint = BondhuColors.LeafGreen)
                                }
                                IconButton(onClick = { onDelete(item.id) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = BondhuColors.HelpCoral)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        var title by remember { mutableStateOf("") }
        var hour by remember { mutableIntStateOf(8) }
        var minute by remember { mutableIntStateOf(0) }
        var isPm by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add Reminder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("What? (e.g. Morning tablet)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(onClick = { hour = if (hour <= 1) 12 else hour - 1 }) { Text("-") }
                        Text("Hr: $hour", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { hour = if (hour >= 12) 1 else hour + 1 }) { Text("+") }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(onClick = { minute = (minute + 55) % 60 }) { Text("-") }
                        Text("Min: ${"%02d".format(minute)}", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { minute = (minute + 5) % 60 }) { Text("+") }
                    }
                    Button(
                        onClick = { isPm = !isPm },
                        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.CalmTeal)
                    ) {
                        Text(if (isPm) "PM (Afternoon / Night)" else "AM (Morning)")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val h24 = when {
                            isPm && hour < 12 -> hour + 12
                            !isPm && hour == 12 -> 0
                            else -> hour
                        }
                        if (title.isNotBlank()) {
                            onAdd(title.trim(), h24, minute, "MEDICINE")
                            showAdd = false
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text("Cancel") }
            }
        )
    }
}

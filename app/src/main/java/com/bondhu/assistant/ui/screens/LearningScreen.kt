package com.bondhu.assistant.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bondhu.assistant.R
import com.bondhu.assistant.core.LearningGuides
import com.bondhu.assistant.core.LearningLesson
import com.bondhu.assistant.model.BondhuState
import com.bondhu.assistant.ui.mascot.BondhuMascot
import com.bondhu.assistant.ui.theme.BondhuColors

@Composable
fun LearningScreen(
    mascotState: BondhuState,
    onBack: () -> Unit,
    onReadAloud: (String) -> Unit
) {
    var activeLesson by remember { mutableStateOf<LearningLesson?>(null) }
    var stepIndex by remember { mutableIntStateOf(0) }

    // Back button inside a lesson returns to the lesson list first!
    BackHandler(enabled = activeLesson != null) {
        activeLesson = null
        stepIndex = 0
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BondhuColors.CreamBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                if (activeLesson != null) {
                    activeLesson = null
                    stepIndex = 0
                } else {
                    onBack()
                }
            }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.cd_back), tint = BondhuColors.Ink)
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = activeLesson?.title ?: stringResource(R.string.learning_title),
                style = MaterialTheme.typography.headlineSmall,
                color = BondhuColors.Ink
            )
        }

        val lesson = activeLesson
        if (lesson == null) {
            Text(
                text = "Tap any lesson — Bondhu will explain it slowly, step by step.",
                style = MaterialTheme.typography.bodyMedium,
                color = BondhuColors.MutedInk,
                modifier = Modifier.padding(start = 12.dp, bottom = 14.dp)
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(LearningGuides.lessons, key = { it.id }) { item ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .clickable {
                                activeLesson = item
                                stepIndex = 0
                                val first = item.steps.first()
                                onReadAloud("${item.title}. ${first.instruction}")
                            },
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard)
                    ) {
                        Row(
                            modifier = Modifier.padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(item.emoji, fontSize = 34.sp)
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.titleLarge, color = BondhuColors.Ink)
                                Text(item.summary, style = MaterialTheme.typography.bodyMedium, color = BondhuColors.MutedInk)
                            }
                        }
                    }
                }
            }
        } else {
            val step = lesson.steps[stepIndex]
            val progress = (stepIndex + 1).toFloat() / lesson.steps.size.toFloat()

            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
                color = BondhuColors.LeafGreen
            )
            Spacer(modifier = Modifier.height(10.dp))

            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    BondhuMascot(
                        state = mascotState,
                        size = 135.dp
                    )
                    Text(
                        text = "${step.emoji}  ${step.title} (${stepIndex + 1}/${lesson.steps.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = BondhuColors.MarigoldDark
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = BondhuColors.SoftCard)
                    ) {
                        Text(
                            text = step.instruction,
                            style = MaterialTheme.typography.headlineSmall.copy(lineHeight = 32.sp),
                            color = BondhuColors.Ink,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = { onReadAloud(step.instruction) },
                        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.CalmTeal),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.height(54.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Read Step Aloud", fontWeight = FontWeight.Bold)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            if (stepIndex > 0) {
                                stepIndex--
                                onReadAloud(lesson.steps[stepIndex].instruction)
                            }
                        },
                        enabled = stepIndex > 0,
                        modifier = Modifier
                            .weight(1f)
                            .height(60.dp),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text("Back", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = {
                            if (stepIndex < lesson.steps.lastIndex) {
                                stepIndex++
                                onReadAloud(lesson.steps[stepIndex].instruction)
                            } else {
                                onReadAloud("বাহ! আপনি দারুণ শিখেছেন! (Well done!)")
                                activeLesson = null
                                stepIndex = 0
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BondhuColors.LeafGreen),
                        modifier = Modifier
                            .weight(1.3f)
                            .height(60.dp),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text(
                            text = if (stepIndex < lesson.steps.lastIndex) "Next →" else "Finished ✓",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

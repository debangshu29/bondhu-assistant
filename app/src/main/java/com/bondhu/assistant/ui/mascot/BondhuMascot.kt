package com.bondhu.assistant.ui.mascot

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.os.PowerManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bondhu.assistant.model.BondhuState
import com.bondhu.assistant.ui.theme.BondhuColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Cute animated Bondhu (বন্ধু) mascot drawn with lightweight Compose Canvas.
 * Respects Android Power Saver mode (freezes infinite idle animations when battery saver is ON).
 */
@Composable
fun BondhuMascot(
    state: BondhuState,
    countdownProgress: Float = 0f,
    size: Dp = 220.dp,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val powerSave = remember {
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    }
    val transition = rememberInfiniteTransition(label = "bondhu_anim")

    val breathRaw by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (state == BondhuState.SPEAKING) 520 else 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath"
    )
    val breath = if (powerSave && state == BondhuState.IDLE) 0.5f else breathRaw

    val blinkPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "blink"
    )

    val orbit by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbit"
    )

    val wave by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave"
    )

    val clickableMod = if (onClick != null) {
        modifier.clickable(
            indication = null,
            interactionSource = remember { MutableInteractionSource() },
            onClick = onClick
        )
    } else modifier

    Box(
        modifier = clickableMod
            .size(size)
            .semantics { contentDescription = "Bondhu assistant mascot, state $state" }
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f + (0.02f - breath * 0.032f) * h
            val bodyRadius = w * 0.34f

            // State-reactive ring color
            val ringColor = when (state) {
                BondhuState.IDLE -> BondhuColors.Marigold.copy(alpha = 0.25f)
                BondhuState.LISTENING -> BondhuColors.CalmTeal
                BondhuState.THINKING -> BondhuColors.Marigold
                BondhuState.WORKING -> BondhuColors.LeafGreen
                BondhuState.SPEAKING -> BondhuColors.Marigold
                BondhuState.CONFIRMING -> Color(0xFFE07A22)
                BondhuState.ERROR -> BondhuColors.HelpCoral
            }

            // 1. Soft background halo glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(ringColor.copy(alpha = 0.30f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = w * 0.50f
                ),
                radius = w * 0.50f,
                center = Offset(cx, cy)
            )

            // 2. Listening ripple waves
            if (state == BondhuState.LISTENING) {
                val r1 = bodyRadius + w * 0.05f + wave * w * 0.11f
                drawCircle(
                    color = BondhuColors.CalmTeal.copy(alpha = (1f - wave) * 0.55f),
                    radius = r1,
                    center = Offset(cx, cy),
                    style = Stroke(width = w * 0.018f)
                )
                val w2 = (wave + 0.5f) % 1f
                val r2 = bodyRadius + w * 0.05f + w2 * w * 0.11f
                drawCircle(
                    color = BondhuColors.CalmTeal.copy(alpha = (1f - w2) * 0.42f),
                    radius = r2,
                    center = Offset(cx, cy),
                    style = Stroke(width = w * 0.014f)
                )
            }

            // 3. Smart Hybrid patience countdown ring
            if (state == BondhuState.LISTENING && countdownProgress > 0.02f) {
                val arcRadius = bodyRadius + w * 0.085f
                drawArc(
                    color = BondhuColors.Marigold,
                    startAngle = -90f,
                    sweepAngle = 360f * (1f - countdownProgress),
                    useCenter = false,
                    topLeft = Offset(cx - arcRadius, cy - arcRadius),
                    size = Size(arcRadius * 2, arcRadius * 2),
                    style = Stroke(width = w * 0.026f, cap = StrokeCap.Round)
                )
            }

            // 4. Orbiting sparkle dots while thinking / working
            if (state == BondhuState.THINKING || state == BondhuState.WORKING) {
                val orbitR = bodyRadius + w * 0.095f
                for (i in 0..2) {
                    val angle = ((orbit + i * 120f) * PI / 180.0).toFloat()
                    val dx = cx + cos(angle) * orbitR
                    val dy = cy + sin(angle) * orbitR
                    drawCircle(
                        color = if (i == 0) BondhuColors.LeafGreen else BondhuColors.Marigold,
                        radius = w * (if (i == 0) 0.026f else 0.019f),
                        center = Offset(dx, dy)
                    )
                }
            }

            // 5. Soft shadow underneath Bondhu
            drawOval(
                color = Color(0x228C5A28),
                topLeft = Offset(cx - bodyRadius * 0.72f, h * 0.84f),
                size = Size(bodyRadius * 1.44f, h * 0.075f)
            )

            // 6. Cute head tilt slightly when confirming or thinking
            val tilt = when (state) {
                BondhuState.CONFIRMING -> -5f + breath * 4f
                BondhuState.THINKING -> -4f
                BondhuState.LISTENING -> 2f - breath * 4f
                else -> 0f
            }

            rotate(degrees = tilt, pivot = Offset(cx, cy)) {
                // 7. Twin green sprout leaves on top!
                val sway = if (state == BondhuState.LISTENING) -6f + breath * 12f else -3f + breath * 6f
                drawSprout(cx, cy - bodyRadius * 0.96f, w, sway)

                // 8. Chubby warm cream puffball body
                val bodyW = bodyRadius * (2.05f + if (state == BondhuState.SPEAKING) breath * 0.05f else 0f)
                val bodyH = bodyRadius * (1.82f + if (state == BondhuState.SPEAKING) (1f - breath) * 0.04f else breath * 0.02f)
                val bodyLeft = cx - bodyW / 2f
                val bodyTop = cy - bodyH / 2f

                // Body gradient fill
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color(0xFFFFFEF9), Color(0xFFFFF1DA)),
                        startY = bodyTop,
                        endY = bodyTop + bodyH
                    ),
                    topLeft = Offset(bodyLeft, bodyTop),
                    size = Size(bodyW, bodyH),
                    cornerRadius = CornerRadius(bodyH * 0.48f, bodyH * 0.48f)
                )

                // Soft marigold outline
                drawRoundRect(
                    color = if (state == BondhuState.LISTENING) BondhuColors.CalmTeal else Color(0xFFE9A04A),
                    topLeft = Offset(bodyLeft, bodyTop),
                    size = Size(bodyW, bodyH),
                    cornerRadius = CornerRadius(bodyH * 0.48f, bodyH * 0.48f),
                    style = Stroke(width = w * 0.022f)
                )

                // Tiny cute paws/ears peeking on the sides
                val earOffset = bodyW * 0.48f
                drawCircle(
                    color = Color(0xFFFFE0B2),
                    radius = w * 0.055f,
                    center = Offset(cx - earOffset, cy + bodyH * 0.04f)
                )
                drawCircle(
                    color = Color(0xFFFFE0B2),
                    radius = w * 0.055f,
                    center = Offset(cx + earOffset, cy + bodyH * 0.04f)
                )

                // Soft forehead glossy highlight
                drawOval(
                    color = Color.White.copy(alpha = 0.65f),
                    topLeft = Offset(cx - bodyW * 0.24f, bodyTop + bodyH * 0.10f),
                    size = Size(bodyW * 0.22f, bodyH * 0.10f)
                )

                // 9. Rosy blush cheeks
                val cheekAlpha = if (state == BondhuState.SPEAKING || state == BondhuState.LISTENING) 0.55f else 0.38f
                drawOval(
                    color = BondhuColors.CheekPink.copy(alpha = cheekAlpha),
                    topLeft = Offset(cx - bodyW * 0.36f, cy + bodyH * 0.04f),
                    size = Size(bodyW * 0.16f, bodyH * 0.11f)
                )
                drawOval(
                    color = BondhuColors.CheekPink.copy(alpha = cheekAlpha),
                    topLeft = Offset(cx + bodyW * 0.20f, cy + bodyH * 0.04f),
                    size = Size(bodyW * 0.16f, bodyH * 0.11f)
                )

                // 10. Expressive eyes (blink naturally, staying open even if animations are disabled!)
                val isBlinking = blinkPhase in 0.48f..0.54f && state != BondhuState.LISTENING
                val eyeShiftX = if (state == BondhuState.THINKING) (breath - 0.5f) * w * 0.04f else 0f
                val eyeShiftY = if (state == BondhuState.THINKING) -w * 0.015f else 0f
                val eyeY = cy - bodyH * 0.08f + eyeShiftY
                val eyeSpacing = bodyW * 0.21f
                val eyeColor = Color(0xFF3A2B24)

                if (state == BondhuState.SPEAKING && breath > 0.45f) {
                    // Happy smiling crescent eyes when chatting!
                    drawHappyArcEye(cx - eyeSpacing, eyeY, w * 0.048f, eyeColor)
                    drawHappyArcEye(cx + eyeSpacing, eyeY, w * 0.048f, eyeColor)
                } else if (isBlinking || state == BondhuState.ERROR) {
                    // Gentle closed blinking line
                    val lw = w * 0.046f
                    drawLine(
                        color = eyeColor,
                        start = Offset(cx - eyeSpacing - lw, eyeY),
                        end = Offset(cx - eyeSpacing + lw, eyeY),
                        strokeWidth = w * 0.022f,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = eyeColor,
                        start = Offset(cx + eyeSpacing - lw, eyeY),
                        end = Offset(cx + eyeSpacing + lw, eyeY),
                        strokeWidth = w * 0.022f,
                        cap = StrokeCap.Round
                    )
                } else {
                    val eyeRx = w * (if (state == BondhuState.LISTENING || state == BondhuState.CONFIRMING) 0.048f else 0.042f)
                    val eyeRy = eyeRx * 1.18f
                    drawCuteEye(cx - eyeSpacing + eyeShiftX, eyeY, eyeRx, eyeRy, eyeColor)
                    drawCuteEye(cx + eyeSpacing + eyeShiftX, eyeY, eyeRx, eyeRy, eyeColor)
                }

                // 11. Mouth animation per state
                val mouthY = cy + bodyH * 0.14f
                when (state) {
                    BondhuState.SPEAKING -> {
                        val openH = bodyH * (0.07f + breath * 0.09f)
                        drawOval(
                            color = Color(0xFF5A372B),
                            topLeft = Offset(cx - bodyW * 0.08f, mouthY - openH / 2f),
                            size = Size(bodyW * 0.16f, openH)
                        )
                    }
                    BondhuState.LISTENING -> {
                        // Cute attentive little "o" smile
                        drawOval(
                            color = BondhuColors.CalmTeal,
                            topLeft = Offset(cx - bodyW * 0.045f, mouthY - bodyH * 0.03f),
                            size = Size(bodyW * 0.09f, bodyH * 0.085f),
                            style = Stroke(width = w * 0.02f)
                        )
                    }
                    BondhuState.ERROR -> {
                        val path = Path().apply {
                            moveTo(cx - bodyW * 0.08f, mouthY + bodyH * 0.04f)
                            quadraticBezierTo(cx, mouthY - bodyH * 0.03f, cx + bodyW * 0.08f, mouthY + bodyH * 0.04f)
                        }
                        drawPath(path, color = eyeColor, style = Stroke(width = w * 0.022f, cap = StrokeCap.Round))
                    }
                    else -> {
                        val path = Path().apply {
                            moveTo(cx - bodyW * 0.095f, mouthY - bodyH * 0.01f)
                            quadraticBezierTo(cx, mouthY + bodyH * 0.09f, cx + bodyW * 0.095f, mouthY - bodyH * 0.01f)
                        }
                        drawPath(path, color = eyeColor, style = Stroke(width = w * 0.023f, cap = StrokeCap.Round))
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawSprout(baseX: Float, baseY: Float, w: Float, swayDeg: Float) {
    rotate(degrees = swayDeg, pivot = Offset(baseX, baseY + w * 0.02f)) {
        // Stem
        val stem = Path().apply {
            moveTo(baseX, baseY + w * 0.03f)
            quadraticBezierTo(baseX + w * 0.01f, baseY - w * 0.04f, baseX + w * 0.005f, baseY - w * 0.07f)
        }
        drawPath(stem, color = Color(0xFF4A8E51), style = Stroke(width = w * 0.024f, cap = StrokeCap.Round))

        // Right leaf
        val rightLeaf = Path().apply {
            moveTo(baseX + w * 0.005f, baseY - w * 0.055f)
            cubicTo(
                baseX + w * 0.045f, baseY - w * 0.135f,
                baseX + w * 0.135f, baseY - w * 0.125f,
                baseX + w * 0.14f, baseY - w * 0.065f
            )
            cubicTo(
                baseX + w * 0.10f, baseY - w * 0.025f,
                baseX + w * 0.04f, baseY - w * 0.025f,
                baseX + w * 0.005f, baseY - w * 0.055f
            )
            close()
        }
        drawPath(rightLeaf, color = Color(0xFF5FB867))

        // Left leaf
        val leftLeaf = Path().apply {
            moveTo(baseX, baseY - w * 0.045f)
            cubicTo(
                baseX - w * 0.04f, baseY - w * 0.115f,
                baseX - w * 0.115f, baseY - w * 0.105f,
                baseX - w * 0.12f, baseY - w * 0.055f
            )
            cubicTo(
                baseX - w * 0.08f, baseY - w * 0.02f,
                baseX - w * 0.03f, baseY - w * 0.02f,
                baseX, baseY - w * 0.045f
            )
            close()
        }
        drawPath(leftLeaf, color = Color(0xFF7FD182))
    }
}

private fun DrawScope.drawCuteEye(cx: Float, cy: Float, rx: Float, ry: Float, color: Color) {
    drawOval(
        color = color,
        topLeft = Offset(cx - rx, cy - ry),
        size = Size(rx * 2, ry * 2)
    )
    // Primary big sparkle
    drawCircle(
        color = Color.White,
        radius = rx * 0.40f,
        center = Offset(cx - rx * 0.28f, cy - ry * 0.30f)
    )
    // Tiny secondary twinkle
    drawCircle(
        color = Color.White.copy(alpha = 0.85f),
        radius = rx * 0.20f,
        center = Offset(cx + rx * 0.30f, cy + ry * 0.32f)
    )
}

private fun DrawScope.drawHappyArcEye(cx: Float, cy: Float, r: Float, color: Color) {
    val path = Path().apply {
        moveTo(cx - r, cy + r * 0.2f)
        quadraticBezierTo(cx, cy - r * 0.9f, cx + r, cy + r * 0.2f)
    }
    drawPath(path, color = color, style = Stroke(width = r * 0.46f, cap = StrokeCap.Round))
}

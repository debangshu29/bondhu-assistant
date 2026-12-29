package com.bondhu.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object BondhuColors {
    val CreamBg = Color(0xFFFFF8EE)
    val SoftCard = Color(0xFFFFFFFF)
    val WarmPeach = Color(0xFFFFE5C2)
    val Marigold = Color(0xFFF0962C)
    val MarigoldDark = Color(0xFFC96F0A)
    val LeafGreen = Color(0xFF4F9A58)
    val LeafSoft = Color(0xFFE4F4E5)
    val CalmTeal = Color(0xFF1F7A7A)
    val CalmTealSoft = Color(0xFFE0F2F1)
    val HelpCoral = Color(0xFFD65146)
    val HelpCoralSoft = Color(0xFFFFE8E5)
    val Ink = Color(0xFF2B211A)
    val MutedInk = Color(0xFF6B5C50)
    val Border = Color(0xFFEBDCC8)
    val CheekPink = Color(0xFFFF9A91)
}

private val BondhuLightScheme = lightColorScheme(
    primary = BondhuColors.Marigold,
    onPrimary = Color.White,
    primaryContainer = BondhuColors.WarmPeach,
    onPrimaryContainer = BondhuColors.Ink,
    secondary = BondhuColors.CalmTeal,
    onSecondary = Color.White,
    secondaryContainer = BondhuColors.CalmTealSoft,
    onSecondaryContainer = BondhuColors.Ink,
    tertiary = BondhuColors.LeafGreen,
    onTertiary = Color.White,
    background = BondhuColors.CreamBg,
    onBackground = BondhuColors.Ink,
    surface = BondhuColors.SoftCard,
    onSurface = BondhuColors.Ink,
    surfaceVariant = Color(0xFFF7ECE0),
    onSurfaceVariant = BondhuColors.MutedInk,
    error = BondhuColors.HelpCoral,
    onError = Color.White,
    outline = BondhuColors.Border
)

// Slightly larger, calmer typography designed for elderly readability
private val BondhuTypography = Typography(
    displaySmall = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun BondhuTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = BondhuLightScheme,
        typography = BondhuTypography,
        content = content
    )
}

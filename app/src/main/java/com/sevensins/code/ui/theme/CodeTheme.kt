package com.sevensins.code.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.sevensins.code.R

object CodeColors {
    val Bg = Color(0xFF0B0D11)
    val Surface = Color(0xFF12151C)
    val SurfaceElevated = Color(0xFF1A1F29)
    val SurfaceMuted = Color(0xFF151922)
    val Border = Color(0xFF252C3A)
    val BorderStrong = Color(0xFF343E52)

    val TextPrimary = Color(0xFFE6EDF3)
    val TextSecondary = Color(0xFF8B949E)
    val TextMuted = Color(0xFF6E7681)

    val Accent = Color(0xFF5E9EFF)
    val AccentDim = Color(0xFF1B2E4B)
    val Success = Color(0xFF3FB950)
    val SuccessDim = Color(0xFF12281A)
    val Danger = Color(0xFFF85149)
    val DangerDim = Color(0xFF2E1418)
    val Warning = Color(0xFFD29922)
    val WarningDim = Color(0xFF2B2111)
    val Thought = Color(0xFFA371F7)
    val ThoughtDim = Color(0xFF1F1630)
}

val AppTextFamily = FontFamily(
    Font(R.font.app_text, FontWeight.Normal),
    Font(R.font.app_text, FontWeight.Medium),
    Font(R.font.app_text, FontWeight.SemiBold),
    Font(R.font.app_text, FontWeight.Bold)
)

val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.Bold)
)

private val DarkScheme = darkColorScheme(
    primary = CodeColors.Accent,
    onPrimary = Color(0xFF08101C),
    primaryContainer = CodeColors.AccentDim,
    onPrimaryContainer = CodeColors.TextPrimary,
    secondary = CodeColors.Thought,
    onSecondary = Color(0xFF0E091A),
    background = CodeColors.Bg,
    onBackground = CodeColors.TextPrimary,
    surface = CodeColors.Surface,
    onSurface = CodeColors.TextPrimary,
    surfaceVariant = CodeColors.SurfaceElevated,
    onSurfaceVariant = CodeColors.TextSecondary,
    outline = CodeColors.Border,
    outlineVariant = CodeColors.Border,
    error = CodeColors.Danger,
    onError = Color(0xFF1E0808)
)

private val CodeTypography = Typography(
    titleLarge = TextStyle(fontFamily = AppTextFamily, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 25.sp),
    titleMedium = TextStyle(fontFamily = AppTextFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    titleSmall = TextStyle(fontFamily = AppTextFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
    bodyLarge = TextStyle(fontFamily = AppTextFamily, fontWeight = FontWeight.Normal, fontSize = 14.5.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontFamily = AppTextFamily, fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontFamily = AppTextFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelMedium = TextStyle(fontFamily = AppTextFamily, fontWeight = FontWeight.Medium, fontSize = 11.5.sp, lineHeight = 15.sp),
    labelSmall = TextStyle(fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Medium, fontSize = 10.5.sp, lineHeight = 14.sp)
)

@Composable
fun SevensinsCodeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        typography = CodeTypography,
        content = content
    )
}

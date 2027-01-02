package com.sevensins.code.ui.theme

import android.app.Activity
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.sevensins.code.R
import com.sevensins.code.data.AppFontFamily
import com.sevensins.code.data.CodeFontFamily
import com.sevensins.code.data.ProgressBarStyle
import com.sevensins.code.data.ThemeMode
import com.sevensins.code.data.ThemePalette

class StatusColors(
    val success: Color,
    val warning: Color,
    val fullAccess: Color = Color(0xFFE67E22)
)

internal val StatusLight = StatusColors(
    success = Color(0xFF157A3E),
    warning = Color(0xFF9A6A00),
    fullAccess = Color(0xFFD35400)
)

internal val StatusDark = StatusColors(
    success = Color(0xFF83D69F),
    warning = Color(0xFFF0C97A),
    fullAccess = Color(0xFFFFB26B)
)

val LocalStatusColors = staticCompositionLocalOf { StatusDark }
val LocalCodeFontFamily = staticCompositionLocalOf<FontFamily> { JetBrainsMonoFamily }
val LocalProgressBarStyle = staticCompositionLocalOf { ProgressBarStyle.SQUIGGLY }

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

private val BlueLight = lightColorScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD4E3FF),
    onPrimaryContainer = Color(0xFF001A41),
    secondary = Color(0xFF555F71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD9E2F9),
    onSecondaryContainer = Color(0xFF121C2B),
    tertiary = Color(0xFF4A5560),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD9DFE6),
    onTertiaryContainer = Color(0xFF141B22),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF9F9FF),
    onBackground = Color(0xFF1A1B20),
    surface = Color(0xFFFAFAFC),
    onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFE0E2EC),
    onSurfaceVariant = Color(0xFF44474E),
    outline = Color(0xFF75777F),
    outlineVariant = Color(0xFFC4C6D0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F4FA),
    surfaceContainer = Color(0xFFEDEEF4),
    surfaceContainerHigh = Color(0xFFE7E9EF),
    surfaceContainerHighest = Color(0xFFE2E2E9)
)

private val BlueDark = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062168),
    primaryContainer = Color(0xFF0B57D0),
    onPrimaryContainer = Color(0xFFD1E4FF),
    secondary = Color(0xFFBCC7DC),
    onSecondary = Color(0xFF263141),
    secondaryContainer = Color(0xFF3C4758),
    onSecondaryContainer = Color(0xFFD8E3F9),
    tertiary = Color(0xFFB9C2CD),
    onTertiary = Color(0xFF232B33),
    tertiaryContainer = Color(0xFF39424C),
    onTertiaryContainer = Color(0xFFD8DEE6),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE2E2E9),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFE2E2E9),
    surfaceVariant = Color(0xFF44474E),
    onSurfaceVariant = Color(0xFFC4C6D0),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474E),
    surfaceContainerLowest = Color(0xFF0C0E13),
    surfaceContainerLow = Color(0xFF191C21),
    surfaceContainer = Color(0xFF1D2025),
    surfaceContainerHigh = Color(0xFF272A30),
    surfaceContainerHighest = Color(0xFF32353B)
)

private fun ThemePalette.toColorScheme(dark: Boolean): ColorScheme = when (this) {
    ThemePalette.BLUE -> if (dark) BlueDark else BlueLight
    ThemePalette.EMERALD -> if (dark) BlueDark.copy(
        primary = Color(0xFF80DA9D), onPrimary = Color(0xFF00391B),
        primaryContainer = Color(0xFF00522A), onPrimaryContainer = Color(0xFF9CF7B8)
    ) else BlueLight.copy(
        primary = Color(0xFF006D3A), onPrimary = Color.White,
        primaryContainer = Color(0xFF9CF7B8), onPrimaryContainer = Color(0xFF00210E)
    )
    ThemePalette.ROSE -> if (dark) BlueDark.copy(
        primary = Color(0xFFFFB1C8), onPrimary = Color(0xFF5E1133),
        primaryContainer = Color(0xFF7B2949), onPrimaryContainer = Color(0xFFFFD9E2)
    ) else BlueLight.copy(
        primary = Color(0xFF984061), onPrimary = Color.White,
        primaryContainer = Color(0xFFFFD9E2), onPrimaryContainer = Color(0xFF3E001D)
    )
    ThemePalette.AMBER -> if (dark) BlueDark.copy(
        primary = Color(0xFFF5BF6A), onPrimary = Color(0xFF452B00),
        primaryContainer = Color(0xFF633F00), onPrimaryContainer = Color(0xFFFFDDB0)
    ) else BlueLight.copy(
        primary = Color(0xFF825500), onPrimary = Color.White,
        primaryContainer = Color(0xFFFFDDB0), onPrimaryContainer = Color(0xFF291800)
    )
    ThemePalette.VIOLET -> if (dark) BlueDark.copy(
        primary = Color(0xFFCFBCFF), onPrimary = Color(0xFF381E72),
        primaryContainer = Color(0xFF4F378A), onPrimaryContainer = Color(0xFFE9DDFF)
    ) else BlueLight.copy(
        primary = Color(0xFF6750A4), onPrimary = Color.White,
        primaryContainer = Color(0xFFE9DDFF), onPrimaryContainer = Color(0xFF22005D)
    )
    ThemePalette.SLATE -> if (dark) BlueDark.copy(
        primary = Color(0xFFBCC7D8), onPrimary = Color(0xFF26313F),
        primaryContainer = Color(0xFF3D4756), onPrimaryContainer = Color(0xFFD8E3F4)
    ) else BlueLight.copy(
        primary = Color(0xFF4B5B70), onPrimary = Color.White,
        primaryContainer = Color(0xFFD8E3F4), onPrimaryContainer = Color(0xFF0E1C2B)
    )
}

private fun ColorScheme.amoledSurfaces(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceVariant = Color(0xFF1D1D22),
    surfaceContainerLowest = Color(0xFF0C0C10),
    surfaceContainerLow = Color(0xFF121217),
    surfaceContainer = Color(0xFF17171D),
    surfaceContainerHigh = Color(0xFF202028),
    surfaceContainerHighest = Color(0xFF2A2A34),
    outlineVariant = Color(0xFF363642)
)

// Official MD3 Expressive corner scale (4 / 8 / 12 / 16 / 28dp)
private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private fun AppFontFamily.resolve(): FontFamily = when (this) {
    AppFontFamily.SYSTEM -> FontFamily.Default
    AppFontFamily.APP -> AppTextFamily
    AppFontFamily.SANS -> FontFamily.SansSerif
    AppFontFamily.SERIF -> FontFamily.Serif
    AppFontFamily.MONO -> JetBrainsMonoFamily
}

private fun CodeFontFamily.resolve(): FontFamily = when (this) {
    CodeFontFamily.JETBRAINS -> JetBrainsMonoFamily
    CodeFontFamily.SYSTEM_MONO -> FontFamily.Monospace
}

private object NoIndicationNodeFactory : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node() {}
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = 0
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SevensinsCodeTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    palette: ThemePalette = ThemePalette.BLUE,
    appFontFamily: AppFontFamily = AppFontFamily.APP,
    codeFontFamily: CodeFontFamily = CodeFontFamily.JETBRAINS,
    progressBarStyle: ProgressBarStyle = ProgressBarStyle.SQUIGGLY,
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val context = LocalContext.current
    val base = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> palette.toColorScheme(dark)
    }
    val colorScheme = if (themeMode == ThemeMode.AMOLED) base.amoledSurfaces() else base
    val typography = remember(appFontFamily) { Typography(fontFamily = appFontFamily.resolve()) }
    val resolvedCodeFont = remember(codeFontFamily) { codeFontFamily.resolve() }

    val view = LocalView.current
    DisposableEffect(dark, view) {
        val window = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.isAppearanceLightStatusBars = !dark
        controller?.isAppearanceLightNavigationBars = !dark
        onDispose {}
    }

    CompositionLocalProvider(
        LocalStatusColors provides if (dark) StatusDark else StatusLight,
        LocalCodeFontFamily provides resolvedCodeFont,
        LocalProgressBarStyle provides progressBarStyle
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            typography = typography,
            shapes = ExpressiveShapes
        ) {
            CompositionLocalProvider(
                LocalRippleConfiguration provides null,
                LocalIndication provides NoIndicationNodeFactory,
                content = content
            )
        }
    }
}

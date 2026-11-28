package com.nothing.files.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nothing.files.data.Density
import com.nothing.files.data.Settings
import com.nothing.files.data.ThemeMode

val NothingRed = Color(0xFFD71921)

@Immutable
data class NfColors(
    val bg: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val line: Color,
    val text: Color,
    val textDim: Color,
    val textFaint: Color,
    val accent: Color,
    val danger: Color,
    val dark: Boolean,
)

private val Dark = NfColors(
    bg = Color(0xFF000000), surface = Color(0xFF101010), surfaceHigh = Color(0xFF1B1B1B),
    line = Color(0xFF262626), text = Color(0xFFF2F2F0), textDim = Color(0xFF9A9A98), textFaint = Color(0xFF5C5C5A),
    accent = NothingRed, danger = NothingRed, dark = true,
)
private val Light = NfColors(
    bg = Color(0xFFF4F4F2), surface = Color(0xFFFFFFFF), surfaceHigh = Color(0xFFE9E9E6),
    line = Color(0xFFDADAD6), text = Color(0xFF0E0E0E), textDim = Color(0xFF5E5E5C), textFaint = Color(0xFF9C9C98),
    accent = NothingRed, danger = NothingRed, dark = false,
)

@Immutable
data class NfDims(val rowHeight: Dp, val padH: Dp, val iconBox: Dp)

val LocalNf = staticCompositionLocalOf { Dark }
val LocalDims = staticCompositionLocalOf { NfDims(64.dp, 20.dp, 40.dp) }
val LocalReduceMotion = staticCompositionLocalOf { false }

object Nf {
    val c: NfColors @Composable get() = LocalNf.current
    val d: NfDims @Composable get() = LocalDims.current
}

/** Chiffres tabulaires pour des tailles et pourcentages bien alignés. */
val Tabular = "tnum"

@Composable
fun NothingTheme(settings: Settings, content: @Composable () -> Unit) {
    val dark = when (settings.theme) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val base = if (dark) Dark else Light
    val c = if (settings.redAccent) base else base.copy(accent = base.text)
    val dims = when (settings.density) {
        Density.COMPACT -> NfDims(52.dp, 16.dp, 34.dp)
        Density.STANDARD -> NfDims(64.dp, 20.dp, 40.dp)
        Density.COMFORTABLE -> NfDims(76.dp, 22.dp, 46.dp)
    }
    val scheme = if (dark) darkColorScheme(
        primary = c.accent, onPrimary = Color.White, background = c.bg, onBackground = c.text,
        surface = c.bg, onSurface = c.text, surfaceVariant = c.surfaceHigh, onSurfaceVariant = c.textDim,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surfaceHigh, surfaceContainerHighest = c.surfaceHigh,
        surfaceContainerLow = c.surface, outline = c.line, outlineVariant = c.line, error = c.danger,
        secondaryContainer = c.surfaceHigh, onSecondaryContainer = c.text,
    ) else lightColorScheme(
        primary = c.accent, onPrimary = Color.White, background = c.bg, onBackground = c.text,
        surface = c.bg, onSurface = c.text, surfaceVariant = c.surfaceHigh, onSurfaceVariant = c.textDim,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surfaceHigh,
        surfaceContainerLow = c.surface, outline = c.line, outlineVariant = c.line, error = c.danger,
        secondaryContainer = c.surfaceHigh, onSecondaryContainer = c.text,
    )
    val f = FontFamily.Default
    val typo = Typography(
        headlineMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 28.sp, letterSpacing = (-0.5).sp),
        titleLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 20.sp, letterSpacing = (-0.2).sp),
        titleMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 16.sp),
        bodyLarge = TextStyle(fontFamily = f, fontSize = 16.sp),
        bodyMedium = TextStyle(fontFamily = f, fontSize = 14.sp),
        bodySmall = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, letterSpacing = 0.2.sp, fontFeatureSettings = Tabular),
        labelLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 14.sp, letterSpacing = 0.4.sp),
        labelMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.4.sp),
        labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 1.6.sp),
    )
    CompositionLocalProvider(LocalNf provides c, LocalDims provides dims, LocalReduceMotion provides settings.reduceMotion) {
        MaterialTheme(colorScheme = scheme, typography = typo, content = content)
    }
}

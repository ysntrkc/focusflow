package dev.ysntrkc.focusflow.ui.theme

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
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.ysntrkc.focusflow.ui.resources.Res
import dev.ysntrkc.focusflow.ui.resources.atkinson_bold
import dev.ysntrkc.focusflow.ui.resources.atkinson_light
import dev.ysntrkc.focusflow.ui.resources.atkinson_regular
import dev.ysntrkc.focusflow.ui.resources.atkinson_semibold
import org.jetbrains.compose.resources.Font

enum class ThemeChoice { SYSTEM, LIGHT, DARK }

/** The colour tokens of design §2.6; the values match `web/src/index.css`. */
@Immutable
data class FocusColors(
    val isDark: Boolean,
    val ground: Color,
    val surface: Color,
    val surfaceSunken: Color,
    val line: Color,
    val ink: Color,
    val inkSoft: Color,
    val inkFaint: Color,
    val hema: Color,
    val hemaInk: Color,
    val hemaSoft: Color,
    val eosin: Color,
    val sage: Color,
    val dab: Color,
    val danger: Color,
)

val LightColors = FocusColors(
    isDark = false,
    ground = Color(0xFFF4F5F8),
    surface = Color(0xFFFFFFFF),
    surfaceSunken = Color(0xFFECEEF4),
    line = Color(0xFFE1E4EC),
    ink = Color(0xFF1B1C2A),
    inkSoft = Color(0xFF5B5E72),
    inkFaint = Color(0xFF6B6E82),
    hema = Color(0xFF3D3A8C),
    hemaInk = Color(0xFFFFFFFF),
    hemaSoft = Color(0xFFE4E3F7),
    eosin = Color(0xFFC2486F),
    sage = Color(0xFF2F7D5B),
    dab = Color(0xFF8C5A2E),
    danger = Color(0xFFB3261E),
)

val DarkColors = FocusColors(
    isDark = true,
    ground = Color(0xFF0F1117),
    surface = Color(0xFF1A1D28),
    surfaceSunken = Color(0xFF13151D),
    line = Color(0xFF262A38),
    ink = Color(0xFFE7E8EF),
    inkSoft = Color(0xFFA3A6B8),
    inkFaint = Color(0xFF8A8EA3),
    hema = Color(0xFFA39FF5),
    hemaInk = Color(0xFF10121A),
    hemaSoft = Color(0xFF25244A),
    eosin = Color(0xFFF08DAA),
    sage = Color(0xFF7CC9A3),
    dab = Color(0xFFD29A63),
    danger = Color(0xFFF2B8B5),
)

private val LocalFocusColors = staticCompositionLocalOf { LightColors }

/** Shorthand for the tokens Material's colour scheme has no name for. */
object Focus {
    val colors: FocusColors
        @Composable get() = LocalFocusColors.current
}

@Composable
fun ThemeChoice.isDark(): Boolean = when (this) {
    ThemeChoice.SYSTEM -> isSystemInDarkTheme()
    ThemeChoice.LIGHT -> false
    ThemeChoice.DARK -> true
}

@Composable
fun FocusTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) DarkColors else LightColors
    CompositionLocalProvider(LocalFocusColors provides colors) {
        MaterialTheme(colorScheme = materialColors(colors), typography = typography(), content = content)
    }
}

private fun materialColors(c: FocusColors) = (if (c.isDark) darkColorScheme() else lightColorScheme()).copy(
    primary = c.hema,
    onPrimary = c.hemaInk,
    primaryContainer = c.hemaSoft,
    onPrimaryContainer = c.hema,
    secondary = c.sage,
    secondaryContainer = c.hemaSoft,
    onSecondaryContainer = c.hema,
    tertiary = c.eosin,
    background = c.ground,
    onBackground = c.ink,
    surface = c.surface,
    onSurface = c.ink,
    surfaceVariant = c.surfaceSunken,
    onSurfaceVariant = c.inkSoft,
    surfaceContainerLowest = c.surface,
    surfaceContainerLow = c.surface,
    surfaceContainer = c.surface,
    surfaceContainerHigh = c.surface,
    surfaceContainerHighest = c.surfaceSunken,
    outline = c.inkFaint,
    outlineVariant = c.line,
    error = c.danger,
    onError = if (c.isDark) c.hemaInk else Color.White,
    inverseSurface = c.ink,
    inverseOnSurface = c.ground,
    inversePrimary = c.hemaSoft,
)

@Composable
private fun atkinson() = FontFamily(
    Font(Res.font.atkinson_light, FontWeight.Light),
    Font(Res.font.atkinson_regular, FontWeight.Normal),
    Font(Res.font.atkinson_semibold, FontWeight.SemiBold),
    Font(Res.font.atkinson_bold, FontWeight.Bold),
)

/** Digits keep one width, so a running clock does not shift. */
const val TABULAR = "tnum"

@Composable
private fun typography(): Typography {
    val family = atkinson()
    fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, spacing: Float = 0f) =
        TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.em)
    return Typography(
        displayLarge = style(80, 84, FontWeight.Light, -0.02f).copy(fontFeatureSettings = TABULAR),
        headlineMedium = style(26, 32, FontWeight.Bold, -0.01f),
        headlineSmall = style(22, 28, FontWeight.Bold, -0.01f),
        titleLarge = style(20, 26, FontWeight.SemiBold),
        titleMedium = style(16, 24, FontWeight.SemiBold),
        titleSmall = style(14, 20, FontWeight.SemiBold),
        bodyLarge = style(16, 24),
        bodyMedium = style(14, 20),
        bodySmall = style(13, 18),
        labelLarge = style(14, 20, FontWeight.SemiBold),
        labelMedium = style(12, 16, FontWeight.SemiBold),
        labelSmall = style(12, 16, FontWeight.SemiBold),
    )
}

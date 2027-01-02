package com.example.spectrum.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.spectrum.SpectrumTheme
import com.example.spectrum.Wallpapers

/**
 * Prism Neon OLED Design Tokens:
 * Pure obsidian canvas, smoked-glass surfaces, crisp hairline borders,
 * live Spectrum theme color sync, and Aurora celestial rainbow palette.
 */
object PrismColors {
    val Obsidian = Color(0xFF06060A)
    val Surface1 = Color(0xFF101018)
    val Surface2 = Color(0xFF181824)
    val Surface3 = Color(0xFF222232)
    val BorderSubtle = Color(0xFF252536)
    val BorderStrong = Color(0xFF35354B)

    val TextPrimary = Color(0xFFF4F4FA)
    val TextSecondary = Color(0xFF9898B0)
    val TextTertiary = Color(0xFF66667E)

    val SpektremCyan = Color(0xFF38BDF8)
    val AuroraAmber = Color(0xFFFF9F43)
    val LabMint = Color(0xFF2DD4BF)
    val SystemViolet = Color(0xFFA78BFA)

    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFFB7185)
    val OnAccent = Color(0xFF06060A)

    /** Refined celestial rainbow palette reserved exclusively for Aurora. */
    val AuroraRainbowColors = listOf(
        Color(0xFF38BDF8), // Electric Cyan
        Color(0xFFA78BFA), // Prism Violet
        Color(0xFFF472B6), // Aurora Rose
        Color(0xFFFFB04D), // Solar Amber
        Color(0xFF2DD4BF)  // Celestial Mint
    )

    /** High-luminance pastel rainbow for crisp OLED headlines in Aurora Rainbow mode. */
    val AuroraTitleBrush: Brush = Brush.horizontalGradient(
        listOf(
            Color(0xFF93E5FF),
            Color(0xFFD4C5FF),
            Color(0xFFFFB3D9),
            Color(0xFFFFD699),
            Color(0xFF99F6E4)
        )
    )

    val AuroraRainbowBrush: Brush = Brush.horizontalGradient(AuroraRainbowColors)
    val AuroraRainbowSoftBrush: Brush = Brush.horizontalGradient(AuroraRainbowColors.map { it.copy(alpha = 0.16f) })
    val AuroraRainbowLockedBrush: Brush = Brush.horizontalGradient(AuroraRainbowColors.map { it.copy(alpha = 0.42f) })
    val AuroraRainbowBorderBrush: Brush = Brush.horizontalGradient(AuroraRainbowColors.map { it.copy(alpha = 0.68f) })
    val AuroraRainbowBorderSubtleBrush: Brush = Brush.horizontalGradient(AuroraRainbowColors.map { it.copy(alpha = 0.36f) })

    /** Harmonious prism hue per bottom tab when Aurora Rainbow UI mode is active. */
    val AuroraTabAccents = listOf(
        Color(0xFF38BDF8), // Studio: Electric Cyan
        Color(0xFFA78BFA), // Customize: Prism Violet
        Color(0xFFF472B6), // Director: Aurora Rose
        Color(0xFF2DD4BF)  // System: Celestial Mint
    )

    /** Maps the user's chosen Spectrum theme to a crisp, legible OLED UI accent. */
    fun forSpectrumTheme(theme: SpectrumTheme): Color = when (theme) {
        SpectrumTheme.ICE -> Color(0xFF38BDF8)
        SpectrumTheme.MONO -> Color(0xFFF4F4FA)
        SpectrumTheme.EMBER -> Color(0xFFFF6B42)
        SpectrumTheme.MINT -> Color(0xFF38D1AD)
        SpectrumTheme.VIOLET -> Color(0xFFA78BFA)
    }

    /** Integer ARGB color for RemoteViews widgets matching [SpectrumTheme] (OLED dark or crisp light). */
    fun spectrumArgb(theme: SpectrumTheme, isDark: Boolean = true): Int = if (isDark) {
        when (theme) {
            SpectrumTheme.ICE -> 0xFF38BDF8.toInt()
            SpectrumTheme.MONO -> 0xFFF4F4FA.toInt()
            SpectrumTheme.EMBER -> 0xFFFF6B42.toInt()
            SpectrumTheme.MINT -> 0xFF38D1AD.toInt()
            SpectrumTheme.VIOLET -> 0xFFA78BFA.toInt()
        }
    } else {
        when (theme) {
            SpectrumTheme.ICE -> 0xFF0284C7.toInt()
            SpectrumTheme.MONO -> 0xFF181822.toInt()
            SpectrumTheme.EMBER -> 0xFFDC4C1F.toInt()
            SpectrumTheme.MINT -> 0xFF0D9488.toInt()
            SpectrumTheme.VIOLET -> 0xFF6D28D9.toInt()
        }
    }

    /** Rainbow ARGB stops for multi-color Aurora Braille widget spans in Dark Mode. */
    val AuroraRainbowArgb = intArrayOf(
        0xFF38BDF8.toInt(),
        0xFFA78BFA.toInt(),
        0xFFF472B6.toInt(),
        0xFFFFB04D.toInt(),
        0xFF2DD4BF.toInt()
    )

    /** High-contrast jewel-tone rainbow ARGB stops for Aurora Braille widget spans in Light Mode. */
    val AuroraRainbowLightArgb = intArrayOf(
        0xFF0284C7.toInt(),
        0xFF7C3AED.toInt(),
        0xFFDB2777.toInt(),
        0xFFD97706.toInt(),
        0xFF0D9488.toInt()
    )

    fun forKind(kind: Wallpapers.Kind, spectrumTheme: SpectrumTheme = SpectrumTheme.ICE): Color =
        if (kind == Wallpapers.Kind.SPECTRUM) forSpectrumTheme(spectrumTheme) else AuroraAmber
}

val LocalPrismAccent = compositionLocalOf { PrismColors.SpektremCyan }
val LocalPrismRainbow = compositionLocalOf { false }

val PrismTypography = Typography(
    headlineLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp,
        color = PrismColors.TextPrimary
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.3).sp,
        color = PrismColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = PrismColors.TextPrimary
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = PrismColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        color = PrismColors.TextSecondary
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = PrismColors.TextSecondary
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.5.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.8.sp,
        color = PrismColors.TextSecondary
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = PrismColors.TextPrimary
    )
)

private val PrismDarkColorScheme = darkColorScheme(
    primary = PrismColors.SpektremCyan,
    onPrimary = PrismColors.OnAccent,
    secondary = PrismColors.LabMint,
    onSecondary = PrismColors.OnAccent,
    tertiary = PrismColors.SystemViolet,
    background = PrismColors.Obsidian,
    onBackground = PrismColors.TextPrimary,
    surface = PrismColors.Surface1,
    onSurface = PrismColors.TextPrimary,
    surfaceVariant = PrismColors.Surface2,
    onSurfaceVariant = PrismColors.TextSecondary,
    outline = PrismColors.BorderSubtle,
    error = PrismColors.Danger
)

/**
 * Static OLED Material 3 theme. Never mutates root ColorScheme on tab switches,
 * preventing full-app MaterialTheme recomposition cascades.
 */
@Composable
fun PrismNeonTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = PrismDarkColorScheme,
        typography = PrismTypography,
        content = content
    )
}

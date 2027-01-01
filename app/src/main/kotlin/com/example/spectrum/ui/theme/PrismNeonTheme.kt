package com.example.spectrum.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.spectrum.Wallpapers

/**
 * Prism Neon OLED Design Tokens:
 * Pure obsidian canvas, smoked-glass surfaces, crisp hairline borders, and adaptive neon accents.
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

    fun forKind(kind: Wallpapers.Kind): Color =
        if (kind == Wallpapers.Kind.SPECTRUM) SpektremCyan else AuroraAmber
}

val LocalPrismAccent = compositionLocalOf { PrismColors.SpektremCyan }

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

@Composable
fun PrismNeonTheme(
    accent: Color = PrismColors.SpektremCyan,
    content: @Composable () -> Unit
) {
    val animatedAccent by animateColorAsState(
        targetValue = accent,
        animationSpec = tween(durationMillis = 320),
        label = "prismAccent"
    )
    val scheme = darkColorScheme(
        primary = animatedAccent,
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
    CompositionLocalProvider(LocalPrismAccent provides animatedAccent) {
        MaterialTheme(
            colorScheme = scheme,
            typography = PrismTypography,
            content = content
        )
    }
}

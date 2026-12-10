package com.techpulse.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * TechPulse design tokens. Every screen reads colour, type, shape and spacing from here:
 * MaterialTheme for the standard roles, [TechPulseTheme.tokens] for brand extras (violet accent,
 * hairline borders, elevated card surfaces, status colours, the signature gradient).
 */

// Brand
private val Electric = Color(0xFF4D8DFF)      // electric blue (dark scheme)
private val ElectricDeep = Color(0xFF1F63F0)  // electric blue (light scheme, AA on white)
private val Violet = Color(0xFF9B7BFF)
private val VioletDeep = Color(0xFF6D4AE8)

private val DarkColors = darkColorScheme(
    primary = Electric,
    onPrimary = Color(0xFF020817),
    primaryContainer = Color(0xFF0F2350),
    onPrimaryContainer = Color(0xFFD6E4FF),
    secondary = Violet,
    onSecondary = Color(0xFF12052E),
    secondaryContainer = Color(0xFF241A45),
    onSecondaryContainer = Color(0xFFE6DEFF),
    tertiary = Color(0xFF2DD4BF),
    background = Color(0xFF07080A),
    onBackground = Color(0xFFEDEEF1),
    surface = Color(0xFF07080A),
    onSurface = Color(0xFFEDEEF1),
    surfaceVariant = Color(0xFF16181D),
    onSurfaceVariant = Color(0xFF9AA0AC),
    surfaceContainerLowest = Color(0xFF050608),
    surfaceContainerLow = Color(0xFF0E1013),
    surfaceContainer = Color(0xFF121418),
    surfaceContainerHigh = Color(0xFF181B20),
    surfaceContainerHighest = Color(0xFF1F2228),
    inverseSurface = Color(0xFFEDEEF1),
    inverseOnSurface = Color(0xFF111316),
    outline = Color(0xFF353943),
    outlineVariant = Color(0xFF1F2229),
    error = Color(0xFFFF6B72),
    onError = Color(0xFF2A0306),
    errorContainer = Color(0xFF3B0E13),
    onErrorContainer = Color(0xFFFFD9DC),
    scrim = Color(0xCC000000),
)

private val LightColors = lightColorScheme(
    primary = ElectricDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDFE9FF),
    onPrimaryContainer = Color(0xFF07214F),
    secondary = VioletDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAE3FF),
    onSecondaryContainer = Color(0xFF22105C),
    tertiary = Color(0xFF0F9F8E),
    background = Color(0xFFF6F7F9),
    onBackground = Color(0xFF0C0E12),
    surface = Color(0xFFF6F7F9),
    onSurface = Color(0xFF0C0E12),
    surfaceVariant = Color(0xFFECEEF2),
    onSurfaceVariant = Color(0xFF586070),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF1F3F6),
    surfaceContainerHigh = Color(0xFFEAECF0),
    surfaceContainerHighest = Color(0xFFE3E6EB),
    inverseSurface = Color(0xFF15171B),
    inverseOnSurface = Color(0xFFF1F2F4),
    outline = Color(0xFFC9CED6),
    outlineVariant = Color(0xFFE3E6EB),
    error = Color(0xFFD92D3A),
    onError = Color.White,
    errorContainer = Color(0xFFFFE1E3),
    onErrorContainer = Color(0xFF410008),
    scrim = Color(0x99000000),
)

/** Brand tokens Material 3 has no role for. */
@Immutable
data class TechPulseTokens(
    val isDark: Boolean,
    val accent: Color,
    val accentViolet: Color,
    /** Hairline borders around cards and fields. */
    val border: Color,
    val borderStrong: Color,
    /** Card surface (one step above the background). */
    val card: Color,
    /** Card surface for unread / emphasised items. */
    val cardElevated: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val textFaint: Color,
    /** Electric blue to violet: used sparingly (brand mark, primary CTA, AI badge). */
    val brandGradient: Brush,
    /** Very soft wash behind hero headers. */
    val heroWash: Brush,
)

private fun tokens(dark: Boolean): TechPulseTokens {
    val accent = if (dark) Electric else ElectricDeep
    val violet = if (dark) Violet else VioletDeep
    return TechPulseTokens(
        isDark = dark,
        accent = accent,
        accentViolet = violet,
        border = if (dark) Color(0xFF1E2128) else Color(0xFFE4E7EC),
        borderStrong = if (dark) Color(0xFF2C3039) else Color(0xFFD3D8E0),
        card = if (dark) Color(0xFF0E1013) else Color.White,
        cardElevated = if (dark) Color(0xFF13161B) else Color.White,
        success = if (dark) Color(0xFF34D399) else Color(0xFF0E9F6E),
        warning = if (dark) Color(0xFFFBBF24) else Color(0xFFB7791F),
        danger = if (dark) Color(0xFFFF6B72) else Color(0xFFD92D3A),
        textFaint = if (dark) Color(0xFF6B717D) else Color(0xFF8A91A0),
        brandGradient = Brush.linearGradient(listOf(accent, violet)),
        heroWash = Brush.verticalGradient(
            listOf(accent.copy(alpha = if (dark) 0.10f else 0.07f), violet.copy(alpha = 0.0f)),
        ),
    )
}

val LocalTechPulseTokens = staticCompositionLocalOf { tokens(true) }

/** Priority accent colours, legible on both schemes. */
@Immutable
data class PriorityColors(val critical: Color, val high: Color, val normal: Color, val low: Color)

val LocalPriorityColors = staticCompositionLocalOf {
    PriorityColors(Color(0xFFFF6B72), Color(0xFFFBBF24), Color(0xFF4D8DFF), Color(0xFF8A8D99))
}

/** 4-pt spacing scale shared by every screen. */
object Spacing {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
    /** Horizontal screen gutter. */
    val gutter = 20.dp
}

private val Sans = FontFamily.Default

private val AppTypography = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-1.0).sp),
        headlineLarge = t.headlineLarge.copy(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.8).sp),
        headlineMedium = t.headlineMedium.copy(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.6).sp),
        headlineSmall = t.headlineSmall.copy(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp),
        titleLarge = t.titleLarge.copy(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.2).sp),
        titleMedium = t.titleMedium.copy(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = (-0.1).sp),
        titleSmall = t.titleSmall.copy(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
        bodyLarge = t.bodyLarge.copy(fontFamily = Sans, fontSize = 16.sp, lineHeight = 25.sp, letterSpacing = 0.1.sp),
        bodyMedium = t.bodyMedium.copy(fontFamily = Sans, fontSize = 14.sp, lineHeight = 21.sp, letterSpacing = 0.1.sp),
        bodySmall = t.bodySmall.copy(fontFamily = Sans, fontSize = 12.5.sp, lineHeight = 18.sp, letterSpacing = 0.15.sp),
        labelLarge = t.labelLarge.copy(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 0.1.sp),
        labelMedium = t.labelMedium.copy(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.2.sp),
        labelSmall = t.labelSmall.copy(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.4.sp),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun TechPulseTheme(dark: Boolean, content: @Composable () -> Unit) {
    val priority = if (dark) PriorityColors(Color(0xFFFF6B72), Color(0xFFFBBF24), Electric, Color(0xFF8A8D99))
    else PriorityColors(Color(0xFFD92D3A), Color(0xFFB7791F), ElectricDeep, Color(0xFF7A808C))
    CompositionLocalProvider(
        LocalTechPulseTokens provides tokens(dark),
        LocalPriorityColors provides priority,
    ) {
        val scheme = if (dark) DarkColors else LightColors
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes) {
            // Screens draw their own backgrounds, so set the default text/icon colour explicitly.
            CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
        }
    }
}

object TechPulseTheme {
    val tokens: TechPulseTokens
        @Composable @ReadOnlyComposable get() = LocalTechPulseTokens.current
}

/** Small uppercase overline used for section labels and metadata. */
val Overline = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 1.1.sp)

/** Monospace label for technical metadata (version, server URL). */
val MonoLabel = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 0.3.sp)

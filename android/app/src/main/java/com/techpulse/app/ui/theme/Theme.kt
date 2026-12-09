package com.techpulse.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Indigo = Color(0xFF7C8CFF)
private val IndigoDeep = Color(0xFF4F5BD5)
private val Teal = Color(0xFF4FD1C5)

private val DarkColors = darkColorScheme(
    primary = Indigo,
    onPrimary = Color(0xFF0B0D1A),
    primaryContainer = Color(0xFF262B52),
    onPrimaryContainer = Color(0xFFDDE1FF),
    secondary = Teal,
    onSecondary = Color(0xFF00201D),
    secondaryContainer = Color(0xFF113B37),
    onSecondaryContainer = Color(0xFFB4F1EA),
    background = Color(0xFF0E0F13),
    onBackground = Color(0xFFE6E7EC),
    surface = Color(0xFF0E0F13),
    onSurface = Color(0xFFE6E7EC),
    surfaceVariant = Color(0xFF1C1E25),
    onSurfaceVariant = Color(0xFFA7AAB6),
    surfaceContainerLowest = Color(0xFF0A0B0E),
    surfaceContainerLow = Color(0xFF14161B),
    surfaceContainer = Color(0xFF181A20),
    surfaceContainerHigh = Color(0xFF1F2128),
    surfaceContainerHighest = Color(0xFF262830),
    outline = Color(0xFF3A3D48),
    outlineVariant = Color(0xFF2A2C34),
    error = Color(0xFFFF8A80),
)

private val LightColors = lightColorScheme(
    primary = IndigoDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E3FF),
    onPrimaryContainer = Color(0xFF131A5C),
    secondary = Color(0xFF00897B),
    background = Color(0xFFF8F8FB),
    onBackground = Color(0xFF15161B),
    surface = Color(0xFFF8F8FB),
    onSurface = Color(0xFF15161B),
    surfaceVariant = Color(0xFFEDEEF3),
    onSurfaceVariant = Color(0xFF5A5D69),
    surfaceContainerLow = Color(0xFFF1F2F6),
    surfaceContainer = Color(0xFFECEDF2),
    surfaceContainerHigh = Color(0xFFE6E7ED),
    outline = Color(0xFFC6C8D2),
    outlineVariant = Color(0xFFE0E1E8),
)

private val AppTypography = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.copy(lineHeight = 24.sp),
        bodyMedium = t.bodyMedium.copy(lineHeight = 21.sp),
        labelSmall = t.labelSmall.copy(fontFamily = FontFamily.Default, letterSpacing = 0.4.sp),
    )
}

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
)

/** Priority accent colours, legible on both schemes. */
@Immutable
data class PriorityColors(val critical: Color, val high: Color, val normal: Color, val low: Color)

val LocalPriorityColors = staticCompositionLocalOf {
    PriorityColors(Color(0xFFFF6B6B), Color(0xFFFFB454), Color(0xFF7C8CFF), Color(0xFF8A8D99))
}

@Composable
fun TechPulseTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}

val MonoLabel = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 0.3.sp)

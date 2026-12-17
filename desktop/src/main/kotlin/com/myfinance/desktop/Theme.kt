package com.myfinance.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class FinancePalette(
    val incomeBg: Color,
    val incomeFg: Color,
    val expenseBg: Color,
    val expenseFg: Color,
    val debtBg: Color,
    val debtFg: Color,
    val flowBg: Color,
    val flowFg: Color,
    val oweBg: Color,
    val oweFg: Color,
    val saveBg: Color,
    val saveFg: Color
)

private val LightPalette = FinancePalette(
    incomeBg = Color(0xFFD9FBE8),
    incomeFg = Color(0xFF047857),
    expenseBg = Color(0xFFFFE4D6),
    expenseFg = Color(0xFFC2410C),
    debtBg = Color(0xFFD9F6F4),
    debtFg = Color(0xFF0F766E),
    flowBg = Color(0xFFE0E7FF),
    flowFg = Color(0xFF4338CA),
    oweBg = Color(0xFFFCE7F3),
    oweFg = Color(0xFFBE185D),
    saveBg = Color(0xFFEDE9FE),
    saveFg = Color(0xFF6D28D9)
)

private val DarkPalette = FinancePalette(
    incomeBg = Color(0xFF064E3B),
    incomeFg = Color(0xFF6EE7B7),
    expenseBg = Color(0xFF7C2D12),
    expenseFg = Color(0xFFFDBA74),
    debtBg = Color(0xFF134E4A),
    debtFg = Color(0xFF5EEAD4),
    flowBg = Color(0xFF312E81),
    flowFg = Color(0xFFC7D2FE),
    oweBg = Color(0xFF831843),
    oweFg = Color(0xFFF9A8D4),
    saveBg = Color(0xFF4C1D95),
    saveFg = Color(0xFFDDD6FE)
)

val LocalFinanceColors = staticCompositionLocalOf { LightPalette }

private val LightColors = lightColorScheme(
    primary = Color(0xFF4F46E5),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E7FF),
    onPrimaryContainer = Color(0xFF1E1B4B),
    secondary = Color(0xFF0D9488),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF134E4A),
    tertiary = Color(0xFFEA580C),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFEDD5),
    onTertiaryContainer = Color(0xFF7C2D12),
    background = Color(0xFFF3F5FF),
    onBackground = Color(0xFF1E1B4B),
    surface = Color.White,
    onSurface = Color(0xFF1E1B4B),
    surfaceVariant = Color(0xFFE8ECFF),
    onSurfaceVariant = Color(0xFF433E73),
    outline = Color(0xFFC7C9F5),
    error = Color(0xFFE11D48)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA5B4FC),
    onPrimary = Color(0xFF1E1B4B),
    primaryContainer = Color(0xFF3730A3),
    onPrimaryContainer = Color(0xFFE0E7FF),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF042F2E),
    secondaryContainer = Color(0xFF115E59),
    tertiary = Color(0xFFFDBA74),
    onTertiary = Color(0xFF431407),
    tertiaryContainer = Color(0xFF9A3412),
    background = Color(0xFF12122A),
    onBackground = Color(0xFFE8E9FF),
    surface = Color(0xFF1C1C38),
    onSurface = Color(0xFFE8E9FF),
    surfaceVariant = Color(0xFF2A2A4A),
    onSurfaceVariant = Color(0xFFC7C9F5),
    outline = Color(0xFF4C4C78),
    error = Color(0xFFFB7185)
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp)
)

private val Type = Typography(
    headlineMedium = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun MyFinanceTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    CompositionLocalProvider(LocalFinanceColors provides if (dark) DarkPalette else LightPalette) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = Type,
            shapes = AppShapes,
            content = content
        )
    }
}

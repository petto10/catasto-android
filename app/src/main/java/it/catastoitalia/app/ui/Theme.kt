package it.catastoitalia.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val light = lightColorScheme(
    primary = Color(0xFF245C49),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD1EBDB),
    onPrimaryContainer = Color(0xFF0D3428),
    secondary = Color(0xFF52685B),
    secondaryContainer = Color(0xFFE0ECE1),
    onSecondaryContainer = Color(0xFF20352A),
    tertiary = Color(0xFF6D5E16),
    tertiaryContainer = Color(0xFFFFEEAA),
    onTertiaryContainer = Color(0xFF372D00),
    background = Color(0xFFF3F6F0),
    onBackground = Color(0xFF18231D),
    surface = Color(0xFFFAFCF7),
    onSurface = Color(0xFF18231D),
    surfaceVariant = Color(0xFFE4EBE2),
    onSurfaceVariant = Color(0xFF45574C),
    surfaceContainer = Color(0xFFEAF0E8),
    surfaceContainerHigh = Color(0xFFE3EBE1),
    outline = Color(0xFF758578),
    outlineVariant = Color(0xFFCDD8CE),
)

private val dark = darkColorScheme(
    primary = Color(0xFF9AD6BA),
    onPrimary = Color(0xFF053829),
    primaryContainer = Color(0xFF204D3C),
    onPrimaryContainer = Color(0xFFC5EAD6),
    secondary = Color(0xFFB4CCBC),
    secondaryContainer = Color(0xFF35493D),
    onSecondaryContainer = Color(0xFFD8EBDD),
    tertiary = Color(0xFFF0D976),
    tertiaryContainer = Color(0xFF4F4414),
    onTertiaryContainer = Color(0xFFFFEEA5),
    background = Color(0xFF101A15),
    onBackground = Color(0xFFE3EBE3),
    surface = Color(0xFF18241E),
    onSurface = Color(0xFFE3EBE3),
    surfaceVariant = Color(0xFF27382E),
    onSurfaceVariant = Color(0xFFBBCDC0),
    surfaceContainer = Color(0xFF1E2C24),
    surfaceContainerHigh = Color(0xFF29392F),
    outline = Color(0xFF83988C),
    outlineVariant = Color(0xFF3B4D42),
)

private val typography = Typography(
    headlineLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 31.sp, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
)

@Composable
fun CatastoTheme(
    darkMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val useDark = when (darkMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (useDark) dark else light,
        typography = typography,
        content = content,
    )
}

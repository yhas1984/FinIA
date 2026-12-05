package com.gastos.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Tema vigente antes de la 2.0. Se usa tal cual fuera de España (ReformGate=false)
 * para que la reforma no cambie fuentes, colores ni pantallas.
 */
val LegacyTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 57.sp, lineHeight = 64.sp, letterSpacing = (-0.25).sp),
    displayMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 45.sp, lineHeight = 52.sp, letterSpacing = 0.sp),
    displaySmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = 0.sp),
    headlineLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = 0.sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = 0.sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 24.sp, lineHeight = 32.sp, letterSpacing = 0.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = 0.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.15.sp),
    titleSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.5.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.25.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp)
)

internal val LegacyLightColorScheme = lightColorScheme(
    primary = Color(0xFF6750A4), onPrimary = Color.White,
    primaryContainer = Color(0xFFF0EAF9), onPrimaryContainer = Color(0xFF3B2469),
    secondary = Color(0xFF247154), onSecondary = Color.White,
    secondaryContainer = Color(0xFFF0EAF9), onSecondaryContainer = Color(0xFF3B2469),
    tertiary = Color(0xFF247154), tertiaryContainer = Color(0xFFE5F4EB),
    background = Color(0xFFFCFAFF), onBackground = Color(0xFF25212E),
    surface = Color.White, onSurface = Color(0xFF25212E),
    surfaceVariant = Color(0xFFF3F0F7), onSurfaceVariant = Color(0xFF6B6478),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF3F0F7),
    surfaceContainerHighest = Color.White,
    outlineVariant = Color(0xFFECE6F1), error = Color(0xFFB3261E), errorContainer = Color(0xFFFCE9E7)
)

internal val LegacyDarkColorScheme = darkColorScheme(
    primary = Color(0xFFCDB7F7), onPrimary = Color(0xFF2B1947),
    primaryContainer = Color(0xFF2D243E), onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFF8BD6B1), onSecondary = Color(0xFF003923),
    secondaryContainer = Color(0xFF2D243E), onSecondaryContainer = Color(0xFFEADDFF),
    tertiary = Color(0xFF8BD6B1), tertiaryContainer = Color(0xFF193B2B),
    background = Color(0xFF10131A), onBackground = Color(0xFFEFEBF5),
    surface = Color(0xFF1D2026), onSurface = Color(0xFFEFEBF5),
    surfaceVariant = Color(0xFF29252F), onSurfaceVariant = Color(0xFFBCB4C8),
    surfaceContainerLowest = Color(0xFF10131A), surfaceContainerLow = Color(0xFF1D2026),
    surfaceContainer = Color(0xFF1D2026), surfaceContainerHigh = Color(0xFF29252F),
    surfaceContainerHighest = Color(0xFF29252F),
    outlineVariant = Color(0xFF36303F), error = Color(0xFFFFB4AB), errorContainer = Color(0xFF57241F)
)

package com.gastos.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.gastos.common.design.EssentialLayout

private val DarkColorScheme = darkColorScheme(
    primary = FinPrimaryDark, onPrimary = FinOnPrimaryDark,
    primaryContainer = FinPrimaryContainerDark, onPrimaryContainer = FinOnPrimaryContainerDark,
    secondary = FinIncomeDark, onSecondary = FinOnIncomeDark,
    secondaryContainer = FinPrimaryContainerDark, onSecondaryContainer = FinOnPrimaryContainerDark,
    tertiary = FinExpenseDark, onTertiary = FinOnExpenseDark,
    tertiaryContainer = FinExpenseContainerDark, onTertiaryContainer = FinOnExpenseContainerDark,
    background = FinBackgroundDark, onBackground = FinOnBackgroundDark,
    surface = FinSurfaceDark, onSurface = FinOnSurfaceDark,
    surfaceVariant = FinSurfaceVariantDark, onSurfaceVariant = FinOnSurfaceVariantDark,
    surfaceContainerLowest = FinBackgroundDark, surfaceContainerLow = FinSurfaceDark,
    surfaceContainer = FinSurfaceDark, surfaceContainerHigh = FinSurfaceVariantDark,
    surfaceContainerHighest = FinSurfaceVariantDark,
    outline = FinOutlineDark, outlineVariant = FinOutlineVariantDark,
    error = FinExpenseDark, onError = FinOnExpenseDark,
    errorContainer = FinExpenseContainerDark, onErrorContainer = FinOnExpenseContainerDark
)

private val LightColorScheme = lightColorScheme(
    primary = FinPrimaryLight, onPrimary = FinOnPrimaryLight,
    primaryContainer = FinPrimaryContainerLight, onPrimaryContainer = FinOnPrimaryContainerLight,
    secondary = FinIncomeLight, onSecondary = FinOnIncomeLight,
    secondaryContainer = FinPrimaryContainerLight, onSecondaryContainer = FinOnPrimaryContainerLight,
    tertiary = FinExpenseLight, onTertiary = FinOnExpenseLight,
    tertiaryContainer = FinExpenseContainerLight, onTertiaryContainer = FinOnExpenseContainerLight,
    background = FinBackgroundLight, onBackground = FinOnBackgroundLight,
    surface = FinSurfaceLight, onSurface = FinOnSurfaceLight,
    surfaceVariant = FinSurfaceVariantLight, onSurfaceVariant = FinOnSurfaceVariantLight,
    surfaceContainerLowest = FinSurfaceLight, surfaceContainerLow = FinSurfaceLight,
    surfaceContainer = FinSurfaceLight, surfaceContainerHigh = FinSurfaceVariantLight,
    surfaceContainerHighest = FinSurfaceLight,
    outline = FinOutlineLight, outlineVariant = FinOutlineVariantLight,
    error = FinExpenseLight, onError = FinOnExpenseLight,
    errorContainer = FinExpenseContainerLight, onErrorContainer = FinOnExpenseContainerLight
)

@Composable
fun GastosEIngresosTheme(
    darkMode: String = "system",
    content: @Composable () -> Unit
) {
    val useDark = when (darkMode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }

    val colorScheme = if (useDark) DarkColorScheme else LightColorScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            @Suppress("DEPRECATION")
            window.statusBarColor = colorScheme.background.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = colorScheme.background.toArgb()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !useDark
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !useDark
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = androidx.compose.material3.Shapes(
            small = EssentialLayout.fieldShape,
            medium = EssentialLayout.cardShape,
            large = EssentialLayout.cardShape,
            extraLarge = RoundedCornerShape(24.dp)
        ),
        content = content
    )
}

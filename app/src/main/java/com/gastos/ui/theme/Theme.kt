package com.gastos.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.gastos.common.design.EssentialLayout
import com.gastos.common.design.ExtendedColors
import com.gastos.common.design.LocalExtendedColors
import com.gastos.common.design.LocalReformEnabled

internal val ReformDarkColorScheme = darkColorScheme(
    primary = FinPrimaryDark, onPrimary = FinOnPrimaryDark,
    primaryContainer = FinPrimaryContainerDark, onPrimaryContainer = FinOnPrimaryContainerDark,
    secondary = FinIncomeDark, onSecondary = FinOnIncomeDark,
    secondaryContainer = FinIncomeContainerDark, onSecondaryContainer = FinOnIncomeContainerDark,
    tertiary = FinExpenseDark, onTertiary = FinOnExpenseDark,
    tertiaryContainer = FinExpenseContainerDark, onTertiaryContainer = FinOnExpenseContainerDark,
    background = FinBackgroundDark, onBackground = FinOnBackgroundDark,
    surface = FinSurfaceDark, onSurface = FinOnSurfaceDark,
    surfaceVariant = FinSurfaceVariantDark, onSurfaceVariant = FinOnSurfaceVariantDark,
    surfaceContainerLowest = FinBackgroundDark, surfaceContainerLow = FinSurfaceDark,
    surfaceContainer = FinSurfaceDark, surfaceContainerHigh = FinSurfaceVariantDark,
    surfaceContainerHighest = FinSurfaceVariantDark,
    outline = FinOutlineDark, outlineVariant = FinOutlineVariantDark,
    inverseSurface = FinInverseSurfaceDark, inverseOnSurface = FinInverseOnSurfaceDark,
    inversePrimary = FinInversePrimaryDark,
    error = FinExpenseDark, onError = FinOnExpenseDark,
    errorContainer = FinExpenseContainerDark, onErrorContainer = FinOnExpenseContainerDark
)

internal val ReformLightColorScheme = lightColorScheme(
    primary = FinPrimaryLight, onPrimary = FinOnPrimaryLight,
    primaryContainer = FinPrimaryContainerLight, onPrimaryContainer = FinOnPrimaryContainerLight,
    secondary = FinIncomeLight, onSecondary = FinOnIncomeLight,
    secondaryContainer = FinIncomeContainerLight, onSecondaryContainer = FinOnIncomeContainerLight,
    tertiary = FinExpenseLight, onTertiary = FinOnExpenseLight,
    tertiaryContainer = FinExpenseContainerLight, onTertiaryContainer = FinOnExpenseContainerLight,
    background = FinBackgroundLight, onBackground = FinOnBackgroundLight,
    surface = FinSurfaceLight, onSurface = FinOnSurfaceLight,
    surfaceVariant = FinSurfaceVariantLight, onSurfaceVariant = FinOnSurfaceVariantLight,
    surfaceContainerLowest = FinSurfaceLight, surfaceContainerLow = FinSurfaceLight,
    surfaceContainer = FinSurfaceLight, surfaceContainerHigh = FinSurfaceVariantLight,
    surfaceContainerHighest = FinSurfaceLight,
    outline = FinOutlineLight, outlineVariant = FinOutlineVariantLight,
    inverseSurface = FinInverseSurfaceLight, inverseOnSurface = FinInverseOnSurfaceLight,
    inversePrimary = FinInversePrimaryLight,
    error = FinExpenseLight, onError = FinOnExpenseLight,
    errorContainer = FinExpenseContainerLight, onErrorContainer = FinOnExpenseContainerLight
)

@Composable
fun GastosEIngresosTheme(
    darkMode: String = "system",
    reformEnabled: Boolean = false,
    content: @Composable () -> Unit
) {
    val useDark = when (darkMode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }

    val colorScheme = when {
        reformEnabled && useDark -> ReformDarkColorScheme
        reformEnabled -> ReformLightColorScheme
        useDark -> LegacyDarkColorScheme
        else -> LegacyLightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            if (reformEnabled) {
                @Suppress("DEPRECATION")
                window.statusBarColor = colorScheme.background.toArgb()
                @Suppress("DEPRECATION")
                window.navigationBarColor = colorScheme.background.toArgb()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
            }
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !useDark
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !useDark
        }
    }

    val extended = when {
        reformEnabled && useDark -> ExtendedColors(FinWarningContainerDark, FinOnWarningContainerDark)
        reformEnabled -> ExtendedColors(FinWarningContainerLight, FinOnWarningContainerLight)
        else -> ExtendedColors(colorScheme.errorContainer, colorScheme.onErrorContainer)
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = if (reformEnabled) Typography else LegacyTypography,
        shapes = androidx.compose.material3.Shapes(
            small = EssentialLayout.fieldShape,
            medium = EssentialLayout.cardShape,
            large = EssentialLayout.cardShape,
            extraLarge = RoundedCornerShape(24.dp)
        )
    ) {
        CompositionLocalProvider(
            LocalExtendedColors provides extended,
            LocalReformEnabled provides reformEnabled
        ) {
            content()
        }
    }
}

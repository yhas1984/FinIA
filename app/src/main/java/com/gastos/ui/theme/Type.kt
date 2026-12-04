package com.gastos.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.gastos.R

/**
 * Tipografía FinAI 2.0: Space Grotesk (titulares y cifras) + Manrope (cuerpo y etiquetas).
 * Ambos TTFs se incluyen en res/font con licencia SIL OFL (assets/fonts).
 */
val SpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk_semibold, FontWeight.SemiBold)
)

val Manrope = FontFamily(
    Font(R.font.manrope_400, FontWeight.Normal),
    Font(R.font.manrope_500, FontWeight.Medium),
    Font(R.font.manrope_600, FontWeight.SemiBold),
    Font(R.font.manrope_700, FontWeight.Bold)
)

/** Cifras tabulares: los importes no bailan al cambiar de dígito. */
private const val TabularFigures = "tnum"

private fun heading(
    size: Int,
    lineHeight: Int,
    weight: FontWeight = FontWeight.SemiBold,
    tracking: Double = 0.0
) = TextStyle(
    fontFamily = SpaceGrotesk,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.sp,
    fontFeatureSettings = TabularFigures
)

private fun text(
    size: Int,
    lineHeight: Int,
    weight: FontWeight = FontWeight.Normal,
    tracking: Double = 0.1
) = TextStyle(
    fontFamily = Manrope,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.sp,
    fontFeatureSettings = TabularFigures
)

val Typography = Typography(
    displayLarge = heading(52, 60, tracking = -0.5),
    displayMedium = heading(44, 52, tracking = -0.4),
    displaySmall = heading(36, 44, tracking = -0.3),
    headlineLarge = heading(30, 38, tracking = -0.2),
    headlineMedium = heading(26, 34, tracking = -0.2),
    headlineSmall = heading(22, 30, tracking = -0.1),
    titleLarge = heading(20, 28, tracking = -0.1),
    titleMedium = heading(16, 24),
    titleSmall = heading(14, 20),
    bodyLarge = text(16, 24, tracking = 0.15),
    bodyMedium = text(14, 20, tracking = 0.1),
    bodySmall = text(12, 16, tracking = 0.2),
    labelLarge = text(14, 20, FontWeight.Medium, tracking = 0.1),
    labelMedium = text(12, 16, FontWeight.Medium, tracking = 0.3),
    labelSmall = text(11, 16, FontWeight.Medium, tracking = 0.3)
)

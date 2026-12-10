package com.gastos.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.gastos.R

/**
 * Tipografía FinAI 2.0 (spec §2.2): Space Grotesk en titulares, cifras y botones;
 * Manrope en cuerpo, etiquetas y navegación. TTFs SIL OFL en res/font y
 * licencias en assets/fonts.
 */
val SpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk_regular, FontWeight.Normal),
    Font(R.font.space_grotesk_medium, FontWeight.Medium),
    Font(R.font.space_grotesk_semibold, FontWeight.SemiBold),
    Font(R.font.space_grotesk_bold, FontWeight.Bold)
)

val Manrope = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold)
)

/** Cifras tabulares: importes, porcentajes y fechas no bailan al cambiar de dígito. */
private const val TNUM = "tnum"

private fun space(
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
    fontFeatureSettings = TNUM
)

private fun manrope(
    size: Int,
    lineHeight: Int,
    weight: FontWeight = FontWeight.Normal,
    tracking: Double = 0.0
) = TextStyle(
    fontFamily = Manrope,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.sp,
    fontFeatureSettings = TNUM
)

/** Importe de tarjeta (spec: `amountMedium`). */
val AmountMedium = space(28, 36, tracking = -0.25)

/** Importe de fila (spec: `amountSmall`). */
val AmountSmall = space(18, 24)

/** Etiqueta en mayúsculas: «IMPORTE», «PERFIL», «CLAVE DE API» (spec: `overline`). */
val Overline = manrope(12, 16, FontWeight.SemiBold, tracking = 0.8)

val Typography = Typography(
    displayLarge = space(44, 52, tracking = -0.5),
    displayMedium = space(36, 44, tracking = -0.4),
    displaySmall = space(30, 38, tracking = -0.3),
    headlineLarge = space(32, 40, tracking = -0.3),
    headlineMedium = space(28, 36, tracking = -0.25),
    headlineSmall = space(24, 32, tracking = -0.25),
    titleLarge = space(22, 28, tracking = -0.25),
    titleMedium = manrope(16, 24, FontWeight.SemiBold),
    titleSmall = manrope(14, 20, FontWeight.SemiBold),
    bodyLarge = manrope(16, 24),
    bodyMedium = manrope(14, 20),
    bodySmall = manrope(12, 16),
    labelLarge = manrope(14, 20, FontWeight.SemiBold, tracking = 0.1),
    labelMedium = manrope(12, 16, FontWeight.Medium, tracking = 0.2),
    labelSmall = manrope(12, 16, FontWeight.Medium, tracking = 0.3)
)

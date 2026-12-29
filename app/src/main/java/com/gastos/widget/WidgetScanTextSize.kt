package com.gastos.widget

import android.content.Context
import android.graphics.Paint
import androidx.core.content.res.ResourcesCompat
import com.gastos.R

/** Formato de widget con su propio layout, ancho de referencia y límites de etiqueta. */
enum class WidgetSize { X2_1, X4_1 }

/** Cuerpo común (sp base) aplicado a las dos etiquetas del widget. */
internal data class WidgetCommonTextSize(
    val cameraSp: Float,
    val documentSp: Float
) {
    val baseSp: Int get() = cameraSp.toInt()
}

/**
 * Cálculo del cuerpo común de las etiquetas de ambos widgets (spec minimalista §5.2):
 * misma base 5..14 sp para las dos etiquetas del idioma activo, con límites de ancho y alto
 * propios de 2×1 y 4×1.
 */
internal object WidgetScanTextSize {
    const val FALLBACK_WIDTH_2X1_DP = 160f
    const val FALLBACK_WIDTH_4X1_DP = 360f
    const val FALLBACK_HEIGHT_DP = 56f
    const val MIN_BASE_SP = 5
    const val MAX_BASE_SP = 14

    // Medidas de respaldo de la spec minimalista (Manrope SemiBold, dp/sp).
    private val fallbackWidthsDpPerSp = mapOf(
        "Escanear" to 4.3987f,
        "Adjuntar" to 4.1509f,
        "Scan" to 2.3901f,
        "Attach" to 3.1960f
    )

    fun commonTextSizes(
        size: WidgetSize,
        widthDp: Float,
        heightDp: Float,
        fontScale: Float,
        labels: List<String>,
        widthDpPerSp: (String) -> Float
    ): WidgetCommonTextSize {
        val base = commonTextSizeSp(size, widthDp, heightDp, fontScale, labels, widthDpPerSp)
        return WidgetCommonTextSize(cameraSp = base.toFloat(), documentSp = base.toFloat())
    }

    fun commonTextSizeSp(
        size: WidgetSize,
        widthDp: Float,
        heightDp: Float,
        fontScale: Float,
        labels: List<String>,
        widthDpPerSp: (String) -> Float
    ): Int {
        val btnW = (widthDp - 14f) / 2f
        val btnH = (if (heightDp > 0) heightDp else FALLBACK_HEIGHT_DP) - 8f
        val (availW, availH) = when (size) {
            WidgetSize.X2_1 -> btnW to minOf(btnH - (if (heightDp < 56f) 2f else 22f), 26f)
            WidgetSize.X4_1 -> (btnW - 40f) to minOf(btnH - 8f, 40f)
        }
        val scale = if (fontScale > 0f) fontScale else 1f
        if (labels.isEmpty()) return MAX_BASE_SP
        for (base in MAX_BASE_SP downTo MIN_BASE_SP) {
            val effectiveSp = base * scale
            if (effectiveSp * 20f / 14f > availH + 0.001f) continue
            if (labels.maxOf { widthDpPerSp(it) * effectiveSp } <= availW - 0.5f) return base
        }
        return MIN_BASE_SP
    }

    fun fallbackWidthDp(size: WidgetSize): Float = when (size) {
        WidgetSize.X2_1 -> FALLBACK_WIDTH_2X1_DP
        WidgetSize.X4_1 -> FALLBACK_WIDTH_4X1_DP
    }

    /** Ancho real del widget en dp; si el host no da MIN_WIDTH, usa la referencia del formato. */
    fun widthDp(minWidthOption: Int, size: WidgetSize): Float =
        if (minWidthOption > 0) minWidthOption.toFloat() else fallbackWidthDp(size)

    /** Alto real del widget en dp; si el host no da MIN_HEIGHT, usa 56 dp de referencia. */
    fun heightDp(minHeightOption: Int): Float =
        if (minHeightOption > 0) minHeightOption.toFloat() else FALLBACK_HEIGHT_DP

    /** Ancho de la etiqueta en dp por sp con Manrope SemiBold; respaldo medido si falla. */
    fun widthDpPerSp(context: Context, label: String): Float {
        val measured = runCatching {
            val referencePx = context.resources.displayMetrics.density * 100f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = ResourcesCompat.getFont(context, R.font.manrope_semibold)
                textSize = referencePx
                letterSpacing = 0f
            }
            // A tamaño de fuente de 1 dp (pocos px) el hinting redondea y subestima el ancho.
            // Medir a 100 dp y normalizar por el tamaño de fuente da el mismo cociente exacto.
            paint.measureText(label) / referencePx
        }.getOrNull()
        return measured?.takeIf { it > 0f }
            ?: fallbackWidthsDpPerSp[label]
            ?: (label.length * 0.62f)
    }
}

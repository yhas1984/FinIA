package com.gastos

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

internal val FinAiAssistantAccentLight = Color(0xFF2FA36B)
internal val FinAiAssistantAccentDark = Color(0xFF8BD6B1)

internal data class FinAiAssistantMarkColors(
    val ink: Color,
    val accent: Color
)

/**
 * Resuelve los colores de la marca Ticket FinAI minimalista a partir de los tokens del FAB,
 * respondiendo también al modo claro/oscuro forzado en Ajustes y a los temas Reform y Legacy.
 */
internal fun resolveFinAiAssistantMarkColors(
    containerColor: Color,
    contentColor: Color
): FinAiAssistantMarkColors = FinAiAssistantMarkColors(
    ink = contentColor,
    accent = if (containerColor.luminance() < 0.5f) {
        FinAiAssistantAccentDark
    } else {
        FinAiAssistantAccentLight
    }
)

/**
 * Marca propia del botón flotante del asistente IA (Opción 03 · Ticket FinAI minimalista):
 * recibo dentado minimalista con corte superior derecho transparente alrededor del nodo verde,
 * evitando halos opacos sobre el estado pulsado o distintos fondos de tema.
 */
@Composable
internal fun FinAiAssistantMark(
    inkColor: Color,
    accentColor: Color,
    modifier: Modifier = Modifier.size(24.dp)
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val scale = minOf(size.width, size.height) / 24f
            val offsetX = (size.width - 24f * scale) / 2f
            val offsetY = (size.height - 24f * scale) / 2f
            fun px(x: Float) = offsetX + x * scale
            fun py(y: Float) = offsetY + y * scale

            val outlinePath = Path().apply {
                // Empieza en el lateral derecho, debajo del nodo verde (corte transparente en esquina sup. derecha)
                moveTo(px(16.75f), py(11.8f))
                lineTo(px(16.75f), py(19.6f))
                // Base dentada de 3 picos nítidos
                lineTo(px(14.77f), py(17.75f))
                lineTo(px(12.78f), py(19.6f))
                lineTo(px(10.80f), py(17.75f))
                lineTo(px(8.82f), py(19.6f))
                lineTo(px(6.83f), py(17.75f))
                lineTo(px(4.85f), py(19.6f))
                // Lateral izquierdo y esquina superior izquierda redondeada
                lineTo(px(4.85f), py(6.8f))
                quadraticTo(px(4.85f), py(4.2f), px(7.45f), py(4.2f))
                // Borde superior detenido antes del nodo verde
                lineTo(px(11.85f), py(4.2f))
            }

            val outlineStroke = Stroke(
                width = 2.1f * scale,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
            val lineStrokeWidth = 2.0f * scale
            val line1Start = Offset(px(7.95f), py(9.6f))
            val line1End = Offset(px(13.25f), py(9.6f))
            val line2Start = Offset(px(7.95f), py(13.2f))
            val line2End = Offset(px(11.75f), py(13.2f))
            val dotCenter = Offset(px(17.25f), py(6.2f))
            val dotRadius = 3.05f * scale

            onDrawBehind {
                drawPath(
                    path = outlinePath,
                    color = inkColor,
                    style = outlineStroke
                )
                drawLine(
                    color = inkColor,
                    start = line1Start,
                    end = line1End,
                    strokeWidth = lineStrokeWidth,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = inkColor,
                    start = line2Start,
                    end = line2End,
                    strokeWidth = lineStrokeWidth,
                    cap = StrokeCap.Round
                )
                drawCircle(
                    color = accentColor,
                    radius = dotRadius,
                    center = dotCenter
                )
            }
        }
    )
}

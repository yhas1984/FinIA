package com.gastos.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Estado visual del aviso del widget dentro de Inicio. */
enum class WidgetPromoUiState {
    HIDDEN,
    /** Tarjeta para añadir «Escanear documento» a la pantalla de inicio. */
    OFFER,
    /** Instrucciones manuales si el lanzador no admite el anclaje directo. */
    PIN_FALLBACK
}

/** A partir de 1,5× las acciones se apilan a ancho completo para no romper el texto. */
internal fun widgetPromoActionsStacked(fontScale: Float): Boolean = fontScale > 1.5f

/**
 * Tarjeta discreta en Inicio, en el mismo lenguaje A·Tinta del widget: superficie tonal, radio
 * 24 dp, sin borde ni sombra, icono de 20 dp en color primario y acciones con objetivo táctil de
 * al menos 48 dp. Se muestra una sola vez y no es modal ni atrapa el foco.
 */
@Composable
internal fun WidgetPromoCard(
    state: WidgetPromoUiState,
    onAddToHome: () -> Unit,
    onDismissOffer: () -> Unit,
    onDismissFallback: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state == WidgetPromoUiState.HIDDEN) return
    val stacked = widgetPromoActionsStacked(LocalDensity.current.fontScale)
    // En horizontal la tarjeta queda a la altura del FAB del asistente: se reserva su carril
    // para que no tape «Añadir a inicio» en pantallas bajas.
    val compactHeight = LocalConfiguration.current.screenHeightDp < 480
    Surface(
        modifier = modifier
            .then(if (compactHeight) Modifier.padding(end = 64.dp) else Modifier)
            .fillMaxWidth()
            .testTag(if (state == WidgetPromoUiState.OFFER) "widget_promo_card" else "widget_promo_fallback"),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state == WidgetPromoUiState.OFFER) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Widgets,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.widget_promo_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = stringResource(R.string.widget_promo_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                PromoActions(
                    stacked = stacked,
                    onAddToHome = onAddToHome,
                    onDismissOffer = onDismissOffer
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Widgets,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.widget_promo_fallback_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = stringResource(R.string.widget_promo_fallback_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(
                    onClick = onDismissFallback,
                    modifier = Modifier
                        .align(if (stacked) Alignment.Start else Alignment.End)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.widget_promo_fallback_dismiss))
                }
            }
        }
    }
}

@Composable
private fun PromoActions(
    stacked: Boolean,
    onAddToHome: () -> Unit,
    onDismissOffer: () -> Unit
) {
    if (stacked) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onAddToHome,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.widget_promo_add))
            }
            TextButton(
                onClick = onDismissOffer,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.widget_promo_dismiss))
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = onDismissOffer,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.widget_promo_dismiss))
            }
            Spacer(modifier = Modifier.width(4.dp))
            Button(
                onClick = onAddToHome,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.widget_promo_add))
            }
        }
    }
}

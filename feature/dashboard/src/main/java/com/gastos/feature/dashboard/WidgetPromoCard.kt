package com.gastos.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Estado visual del aviso del widget dentro de Inicio. */
enum class WidgetPromoUiState {
    HIDDEN,
    /** Tarjeta para añadir «Escanear documento» a la pantalla de inicio. */
    OFFER,
    /** Instrucciones manuales cuando el lanzador no admite el anclaje directo. */
    PIN_FALLBACK
}

/** A partir de 1,5× las acciones se apilan a ancho completo para no romper el texto. */
internal fun widgetPromoActionsStacked(fontScale: Float): Boolean = fontScale > 1.5f

/**
 * En horizontal/pantallas bajas (<480 dp de alto) y escala normal/130 % se usa la variante
 * compacta: texto a la izquierda y acciones apiladas a la derecha, de modo que la tarjeta completa
 * (incluidos ambos botones) quepa en el primer render sin necesidad de hacer scroll.
 */
internal fun shouldUseCompactHorizontalLayout(screenHeightDp: Int, fontScale: Float): Boolean =
    screenHeightDp < 480 && fontScale <= 1.3f

/**
 * Tarjeta discreta en Inicio, en el mismo lenguaje A·Tinta del widget: superficie tonal, radio
 * 24 dp, sin borde ni sombra, icono de cámara de 24 dp en color primario, título 16/24 SemiBold,
 * cuerpo 14/20 y acciones con objetivo táctil de al menos 48 dp. Sin adornos de promoción ni
 * botón X: «Ahora no» es el único descarte. No es modal ni atrapa el foco.
 */
@Composable
internal fun WidgetPromoCard(
    state: WidgetPromoUiState,
    onAddToHome: () -> Unit,
    onDismissOffer: () -> Unit,
    onDismissFallback: () -> Unit,
    modifier: Modifier = Modifier,
    onDisplayed: () -> Unit = {}
) {
    if (state == WidgetPromoUiState.HIDDEN) return
    // La impresión única se consume cuando la tarjeta entra de verdad en composición en Inicio
    // reanudado (el ítem solo existe en la lista en ese caso), nunca al guardar el escaneo.
    LaunchedEffect(state) { onDisplayed() }
    val density = LocalDensity.current
    val stacked = widgetPromoActionsStacked(density.fontScale)
    val compactHorizontal = shouldUseCompactHorizontalLayout(
        screenHeightDp = with(density) { LocalWindowInfo.current.containerSize.height.toDp().value.toInt() },
        fontScale = density.fontScale
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(if (state == WidgetPromoUiState.OFFER) "widget_promo_card" else "widget_promo_fallback"),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        if (compactHorizontal) {
            CompactHorizontalPromoContent(
                state = state,
                onAddToHome = onAddToHome,
                onDismissOffer = onDismissOffer,
                onDismissFallback = onDismissFallback
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                PromoHeading(state)
                Spacer(modifier = Modifier.height(12.dp))
                if (state == WidgetPromoUiState.OFFER) {
                    PromoActions(
                        stacked = stacked,
                        onAddToHome = onAddToHome,
                        onDismissOffer = onDismissOffer
                    )
                } else {
                    TextButton(
                        onClick = onDismissFallback,
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        modifier = Modifier
                            .then(if (stacked) Modifier.fillMaxWidth() else Modifier)
                            .heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.widget_promo_fallback_dismiss))
                    }
                }
            }
        }
    }
}

@Composable
private fun PromoHeading(state: WidgetPromoUiState, titleBodySpacer: Int = 6) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Default.PhotoCamera,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )
        Text(
            text = stringResource(
                if (state == WidgetPromoUiState.OFFER) R.string.widget_promo_title
                else R.string.widget_promo_fallback_title
            ),
            style = MaterialTheme.typography.titleMedium.copy(lineBreak = LineBreak.Heading),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() }
        )
    }
    Spacer(modifier = Modifier.height(titleBodySpacer.dp))
    Text(
        text = stringResource(
            if (state == WidgetPromoUiState.OFFER) R.string.widget_promo_body
            else R.string.widget_promo_fallback_body
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun CompactHorizontalPromoContent(
    state: WidgetPromoUiState,
    onAddToHome: () -> Unit,
    onDismissOffer: () -> Unit,
    onDismissFallback: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            PromoHeading(state = state, titleBodySpacer = 4)
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state == WidgetPromoUiState.OFFER) {
                Button(
                    onClick = onAddToHome,
                    shape = RoundedCornerShape(24.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.widget_promo_add), textAlign = TextAlign.Center)
                }
                TextButton(
                    onClick = onDismissOffer,
                    shape = RoundedCornerShape(24.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.widget_promo_dismiss))
                }
            } else {
                TextButton(
                    onClick = onDismissFallback,
                    shape = RoundedCornerShape(24.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.widget_promo_fallback_dismiss))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(R.string.widget_promo_add),
                    textAlign = TextAlign.Center
                )
            }
            TextButton(
                onClick = onDismissOffer,
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.widget_promo_dismiss))
            }
        }
    } else {
        // A 130–150 % los botones caben en fila si hay ancho; si no, FlowRow los apila sin cortar
        // el texto. Desde 1,5× se usa la columna a ancho completo de arriba.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = 2
        ) {
            Button(
                onClick = onAddToHome,
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.widget_promo_add))
            }
            TextButton(
                onClick = onDismissOffer,
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.widget_promo_dismiss))
            }
        }
    }
}

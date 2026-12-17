package com.gastos.widget

import com.gastos.domain.widget.WidgetPromoState

/**
 * Lógica pura de visibilidad y decisión del aviso del widget en Inicio. Separada de Compose y
 * Android para cubrir con tests arranque en frío, onboarding, widget ya colocado, flujo del widget
 * activo, lanzador sin anclaje y aviso ya mostrado.
 */
internal fun widgetPromoBaseReady(
    onboardingSeen: Boolean,
    profileSelected: Boolean,
    isLoading: Boolean,
    onDashboard: Boolean,
    isResumed: Boolean,
    widgetFlowActive: Boolean,
    snackbarVisible: Boolean = false
): Boolean =
    onboardingSeen &&
        profileSelected &&
        !isLoading &&
        onDashboard &&
        isResumed &&
        !widgetFlowActive &&
        !snackbarVisible

internal fun widgetPromoOfferEligible(
    baseReady: Boolean,
    captureSavedInSession: Boolean,
    promoState: WidgetPromoState?
): Boolean = baseReady && captureSavedInSession && promoState?.canOffer == true

/** Decisión única al llegar a Inicio tras la señal de contexto. */
internal enum class WidgetPromoDecision {
    NONE,
    /** El widget ya está colocado: no se muestra ni se gasta la impresión. */
    SKIP_PINNED,
    SHOW_OFFER,
    /** El lanzador no admite anclaje directo: se muestran las instrucciones sin CTA que fallaría. */
    SHOW_FALLBACK
}

internal fun decideWidgetPromoOnHome(
    eligible: Boolean,
    alreadyVisibleInVisit: Boolean,
    widgetAlreadyPinned: Boolean,
    pinSupported: Boolean
): WidgetPromoDecision = when {
    !eligible || alreadyVisibleInVisit -> WidgetPromoDecision.NONE
    widgetAlreadyPinned -> WidgetPromoDecision.SKIP_PINNED
    pinSupported -> WidgetPromoDecision.SHOW_OFFER
    else -> WidgetPromoDecision.SHOW_FALLBACK
}

internal enum class WidgetPromoCardKind {
    HIDDEN,
    OFFER,
    PIN_FALLBACK
}

internal fun widgetPromoCardKind(
    baseReady: Boolean,
    visibleInVisit: Boolean,
    fallbackInVisit: Boolean
): WidgetPromoCardKind = when {
    !baseReady || !visibleInVisit -> WidgetPromoCardKind.HIDDEN
    fallbackInVisit -> WidgetPromoCardKind.PIN_FALLBACK
    else -> WidgetPromoCardKind.OFFER
}
